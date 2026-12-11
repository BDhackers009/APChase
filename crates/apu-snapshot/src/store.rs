use crate::{sha256_hex, Result, SnapshotError};
use chrono::{DateTime, Utc};
use hmac::{Hmac, Mac};
use sha2::Sha256;
use std::{
    fs,
    io::Write,
    path::{Path, PathBuf},
    sync::atomic::{AtomicU64, Ordering},
    time::{Duration as StdDuration, SystemTime, UNIX_EPOCH},
};

/// Blocking object storage used by the snapshot job.
///
/// Object keys are slash-separated (for example `slices/<slug>/<group>/<week>/<hash>.json`).
/// Implementations must return `Ok(None)` from `get` only when the object is absent; any
/// other failure (including an unreadable object) must be an error so the caller can
/// fail closed for that group instead of treating the object as missing.
pub trait SnapshotStore {
    fn get(&self, key: &str) -> Result<Option<Vec<u8>>>;
    fn put(&self, key: &str, bytes: &[u8]) -> Result<()>;
}

/// Decorator counting every attempted get/put at the store boundary.
///
/// The run engine wraps its store in this type so the summary can report the
/// actual number of object requests issued by that run (object_gets /
/// object_puts). Attempts are counted before delegating, so a failed call
/// still counts as a boundary call.
pub struct CountingStore<'a> {
    inner: &'a dyn SnapshotStore,
    gets: AtomicU64,
    puts: AtomicU64,
}

impl<'a> CountingStore<'a> {
    pub fn new(inner: &'a dyn SnapshotStore) -> Self {
        Self {
            inner,
            gets: AtomicU64::new(0),
            puts: AtomicU64::new(0),
        }
    }

    pub fn gets(&self) -> u64 {
        self.gets.load(Ordering::Relaxed)
    }

    pub fn puts(&self) -> u64 {
        self.puts.load(Ordering::Relaxed)
    }
}

impl SnapshotStore for CountingStore<'_> {
    fn get(&self, key: &str) -> Result<Option<Vec<u8>>> {
        self.gets.fetch_add(1, Ordering::Relaxed);
        self.inner.get(key)
    }

    fn put(&self, key: &str, bytes: &[u8]) -> Result<()> {
        self.puts.fetch_add(1, Ordering::Relaxed);
        self.inner.put(key, bytes)
    }
}

/// Filesystem-backed store rooted at a local directory.
///
/// `put` writes a temporary file in the destination directory and renames it over the
/// target, so a reader never observes a partially written object and the replace is
/// atomic on the same filesystem.
#[derive(Clone, Debug)]
pub struct LocalStore {
    root: PathBuf,
}

impl LocalStore {
    pub fn new(root: impl Into<PathBuf>) -> Self {
        Self { root: root.into() }
    }

    pub fn root(&self) -> &Path {
        &self.root
    }

    fn resolve(&self, key: &str) -> Result<PathBuf> {
        if key.is_empty() {
            return Err(SnapshotError::store("empty object key"));
        }
        let mut path = self.root.clone();
        for component in key.split('/') {
            if component.is_empty()
                || component == "."
                || component == ".."
                || component.contains('\\')
                || component.contains(':')
            {
                return Err(SnapshotError::store(format!("invalid object key {key:?}")));
            }
            path.push(component);
        }
        Ok(path)
    }
}

impl SnapshotStore for LocalStore {
    fn get(&self, key: &str) -> Result<Option<Vec<u8>>> {
        let path = self.resolve(key)?;
        match fs::read(&path) {
            Ok(bytes) => Ok(Some(bytes)),
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(None),
            Err(error) => Err(SnapshotError::store(format!(
                "local get {key} failed: {error}"
            ))),
        }
    }

    fn put(&self, key: &str, bytes: &[u8]) -> Result<()> {
        let path = self.resolve(key)?;
        let parent = path.parent().ok_or_else(|| {
            SnapshotError::store(format!("object key {key:?} has no parent directory"))
        })?;
        fs::create_dir_all(parent).map_err(|error| {
            SnapshotError::store(format!("local put {key}: cannot create directory: {error}"))
        })?;

        static TEMP_COUNTER: AtomicU64 = AtomicU64::new(0);
        let sequence = TEMP_COUNTER.fetch_add(1, Ordering::Relaxed);
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|duration| duration.as_nanos())
            .unwrap_or(0);
        let temp_name = format!(".tmp-{}-{sequence}-{nanos}", std::process::id());
        let temp_path = parent.join(temp_name);

        let write_result = (|| -> std::io::Result<()> {
            let mut file = fs::File::create(&temp_path)?;
            file.write_all(bytes)?;
            file.sync_all()?;
            Ok(())
        })();
        if let Err(error) = write_result {
            let _ = fs::remove_file(&temp_path);
            return Err(SnapshotError::store(format!(
                "local put {key}: cannot write temporary file: {error}"
            )));
        }
        fs::rename(&temp_path, &path).map_err(|error| {
            let _ = fs::remove_file(&temp_path);
            SnapshotError::store(format!(
                "local put {key}: cannot rename into place: {error}"
            ))
        })
    }
}

/// Configuration for [`S3Store`], sourced only from environment variables (plus the
/// bucket named by `--dst s3://<bucket>`, which overrides `APU_SNAPSHOT_S3_BUCKET`).
#[derive(Clone, Debug)]
pub struct S3Config {
    pub endpoint: String,
    pub region: String,
    pub bucket: String,
    pub access_key: String,
    pub secret_key: String,
}

impl S3Config {
    /// Reads the endpoint/region/credentials from the environment. The bucket comes
    /// from `dst_bucket` when the caller supplies one (`--dst s3://<bucket>`); the
    /// environment bucket is used only when no `--dst` bucket was given. The four
    /// remaining variables are always required and their absence is a usage error
    /// (exit 2) raised before any network request. Variable values are never printed.
    pub fn from_env(dst_bucket: Option<&str>) -> Result<Self> {
        fn env_value(name: &str) -> Option<String> {
            std::env::var(name)
                .ok()
                .filter(|value| !value.trim().is_empty())
        }

        let endpoint = env_value("APU_SNAPSHOT_S3_ENDPOINT");
        let region = env_value("APU_SNAPSHOT_S3_REGION");
        let access_key = env_value("APU_SNAPSHOT_S3_ACCESS_KEY");
        let secret_key = env_value("APU_SNAPSHOT_S3_SECRET_KEY");
        let bucket = dst_bucket
            .filter(|value| !value.trim().is_empty())
            .map(str::to_owned)
            .or_else(|| env_value("APU_SNAPSHOT_S3_BUCKET"));

        let mut missing: Vec<&'static str> = Vec::new();
        if endpoint.is_none() {
            missing.push("APU_SNAPSHOT_S3_ENDPOINT");
        }
        if region.is_none() {
            missing.push("APU_SNAPSHOT_S3_REGION");
        }
        if access_key.is_none() {
            missing.push("APU_SNAPSHOT_S3_ACCESS_KEY");
        }
        if secret_key.is_none() {
            missing.push("APU_SNAPSHOT_S3_SECRET_KEY");
        }
        if bucket.is_none() {
            missing.push("APU_SNAPSHOT_S3_BUCKET");
        }
        if !missing.is_empty() {
            return Err(SnapshotError::usage(format!(
                "missing required environment variables: {}",
                missing.join(", ")
            )));
        }

        let endpoint = endpoint
            .expect("checked above")
            .trim_end_matches('/')
            .to_owned();
        if !endpoint.starts_with("http://") && !endpoint.starts_with("https://") {
            return Err(SnapshotError::usage(
                "APU_SNAPSHOT_S3_ENDPOINT must be an http(s) URL",
            ));
        }

        Ok(Self {
            endpoint,
            region: region.expect("checked above"),
            bucket: bucket.expect("checked above"),
            access_key: access_key.expect("checked above"),
            secret_key: secret_key.expect("checked above"),
        })
    }
}

/// Minimal hand-rolled SigV4 S3 client (path-style addressing).
///
/// The endpoint is used exactly as given: `PUT`/`GET` requests go to
/// `{endpoint}/{bucket}/{key}`. Point `APU_SNAPSHOT_S3_ENDPOINT` at a plain S3
/// regional endpoint (or MinIO/R2-compatible gateway) without a bucket suffix.
/// This backend has only been compile- and unit-tested; it has never been run
/// against live credentials.
pub struct S3Store {
    config: S3Config,
    client: reqwest::blocking::Client,
}

impl S3Store {
    pub fn new(config: S3Config) -> Result<Self> {
        let client = reqwest::blocking::Client::builder()
            .timeout(StdDuration::from_secs(30))
            .build()
            .map_err(|error| {
                SnapshotError::store(format!("failed to build HTTP client: {error}"))
            })?;
        Ok(Self { config, client })
    }

    /// Returns `(url, canonical_uri, host)` for an object key under path-style addressing.
    fn object_url(&self, key: &str) -> (String, String, String) {
        let canonical_uri = format!(
            "/{}/{}",
            encode_path_segment(&self.config.bucket),
            key.split('/')
                .map(encode_path_segment)
                .collect::<Vec<_>>()
                .join("/")
        );
        let host = endpoint_host(&self.config.endpoint).to_owned();
        let url = format!("{}{canonical_uri}", self.config.endpoint);
        (url, canonical_uri, host)
    }

    fn signed_headers(
        &self,
        method: &str,
        canonical_uri: &str,
        host: &str,
        payload_hash: &str,
        content_type: Option<&str>,
        now: DateTime<Utc>,
    ) -> Vec<(String, String)> {
        let amz_date = now.format("%Y%m%dT%H%M%SZ").to_string();
        let date_stamp = now.format("%Y%m%d").to_string();

        let mut canonical_headers: Vec<(String, String)> = Vec::new();
        if let Some(content_type) = content_type {
            canonical_headers.push(("content-type".to_owned(), content_type.to_owned()));
        }
        canonical_headers.push(("host".to_owned(), host.to_owned()));
        canonical_headers.push(("x-amz-content-sha256".to_owned(), payload_hash.to_owned()));
        canonical_headers.push(("x-amz-date".to_owned(), amz_date.clone()));
        canonical_headers.sort_by(|left, right| left.0.cmp(&right.0));

        let signed_headers = canonical_headers
            .iter()
            .map(|(name, _)| name.as_str())
            .collect::<Vec<_>>()
            .join(";");
        let canonical_headers_block = canonical_headers
            .iter()
            .map(|(name, value)| format!("{name}:{value}\n"))
            .collect::<String>();
        let canonical_request = format!(
            "{method}\n{canonical_uri}\n\n{canonical_headers_block}\n{signed_headers}\n{payload_hash}"
        );
        let scope = format!("{date_stamp}/{}/s3/aws4_request", self.config.region);
        let string_to_sign = format!(
            "AWS4-HMAC-SHA256\n{amz_date}\n{scope}\n{}",
            sha256_hex(canonical_request.as_bytes())
        );
        let signing_key = signing_key(&self.config.secret_key, &date_stamp, &self.config.region);
        let signature = to_hex(&hmac_sha256(&signing_key, string_to_sign.as_bytes()));
        let authorization = format!(
            "AWS4-HMAC-SHA256 Credential={}/{scope}, SignedHeaders={signed_headers}, Signature={signature}",
            self.config.access_key
        );

        let mut headers = canonical_headers;
        headers.push(("authorization".to_owned(), authorization));
        headers
    }

    fn request(
        &self,
        method: reqwest::Method,
        key: &str,
        body: Option<&[u8]>,
    ) -> Result<reqwest::blocking::Response> {
        let (url, canonical_uri, host) = self.object_url(key);
        let payload_hash = sha256_hex(body.unwrap_or(&[]));
        let content_type = if body.is_some() {
            Some("application/json")
        } else {
            None
        };
        let headers = self.signed_headers(
            method.as_str(),
            &canonical_uri,
            &host,
            &payload_hash,
            content_type,
            Utc::now(),
        );

        let mut request = self.client.request(method.clone(), &url);
        for (name, value) in &headers {
            request = request.header(name.as_str(), value.as_str());
        }
        if let Some(bytes) = body {
            request = request.body(bytes.to_vec());
        }
        let verb = method.as_str().to_lowercase();
        request.send().map_err(|error| {
            SnapshotError::store(format!("s3 {verb} failed for key {key}: {error}"))
        })
    }
}

impl SnapshotStore for S3Store {
    fn get(&self, key: &str) -> Result<Option<Vec<u8>>> {
        let response = self.request(reqwest::Method::GET, key, None)?;
        let status = response.status();
        if status == reqwest::StatusCode::NOT_FOUND {
            return Ok(None);
        }
        if !status.is_success() {
            return Err(SnapshotError::store(format!(
                "s3 get failed for key {key}: HTTP {}",
                status.as_u16()
            )));
        }
        response
            .bytes()
            .map(|bytes| Some(bytes.to_vec()))
            .map_err(|error| SnapshotError::store(format!("s3 get failed for key {key}: {error}")))
    }

    fn put(&self, key: &str, bytes: &[u8]) -> Result<()> {
        let response = self.request(reqwest::Method::PUT, key, Some(bytes))?;
        let status = response.status();
        if status.is_success() {
            Ok(())
        } else {
            Err(SnapshotError::store(format!(
                "s3 put failed for key {key}: HTTP {}",
                status.as_u16()
            )))
        }
    }
}

fn endpoint_host(endpoint: &str) -> &str {
    let after_scheme = endpoint
        .split_once("://")
        .map(|(_, rest)| rest)
        .unwrap_or(endpoint);
    after_scheme.split('/').next().unwrap_or(after_scheme)
}

/// Percent-encodes one URI path segment, keeping RFC 3986 unreserved characters.
fn encode_path_segment(segment: &str) -> String {
    let mut encoded = String::with_capacity(segment.len());
    for byte in segment.bytes() {
        match byte {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'.' | b'_' | b'~' => {
                encoded.push(byte as char)
            }
            _ => encoded.push_str(&format!("%{byte:02X}")),
        }
    }
    encoded
}

fn hmac_sha256(key: &[u8], data: &[u8]) -> Vec<u8> {
    let mut mac = Hmac::<Sha256>::new_from_slice(key).expect("HMAC accepts keys of any length");
    mac.update(data);
    mac.finalize().into_bytes().to_vec()
}

fn signing_key(secret_key: &str, date_stamp: &str, region: &str) -> Vec<u8> {
    let k_date = hmac_sha256(
        format!("AWS4{secret_key}").as_bytes(),
        date_stamp.as_bytes(),
    );
    let k_region = hmac_sha256(&k_date, region.as_bytes());
    let k_service = hmac_sha256(&k_region, b"s3");
    hmac_sha256(&k_service, b"aws4_request")
}

fn to_hex(bytes: &[u8]) -> String {
    let mut hex = String::with_capacity(bytes.len() * 2);
    for byte in bytes {
        hex.push_str(&format!("{byte:02x}"));
    }
    hex
}

#[cfg(test)]
mod tests {
    use super::{encode_path_segment, endpoint_host, S3Config, S3Store};
    use chrono::DateTime;

    fn test_store() -> S3Store {
        S3Store::new(S3Config {
            endpoint: "https://s3.example.test".to_owned(),
            region: "ap-southeast-1".to_owned(),
            bucket: "snapshot-bucket".to_owned(),
            access_key: "AKIDEXAMPLE".to_owned(),
            secret_key: "unit-test-secret".to_owned(),
        })
        .expect("test store builds")
    }

    #[test]
    fn percent_encoding_keeps_unreserved_characters() {
        assert_eq!(encode_path_segment("abc-._~019"), "abc-._~019");
        assert_eq!(encode_path_segment("a b/c+d"), "a%20b%2Fc%2Bd");
        assert_eq!(endpoint_host("http://127.0.0.1:9000"), "127.0.0.1:9000");
        assert_eq!(endpoint_host("https://s3.example.test/"), "s3.example.test");
    }

    #[test]
    fn signing_is_deterministic_and_body_sensitive() {
        let store = test_store();
        let now = DateTime::parse_from_rfc3339("2024-01-02T03:04:05Z")
            .expect("fixed timestamp")
            .with_timezone(&chrono::Utc);
        let hash_a = crate::sha256_hex(b"first");
        let hash_b = crate::sha256_hex(b"second");

        let first = store.signed_headers(
            "PUT",
            "/snapshot-bucket/slices/x/y.json",
            "s3.example.test",
            &hash_a,
            Some("application/json"),
            now,
        );
        let again = store.signed_headers(
            "PUT",
            "/snapshot-bucket/slices/x/y.json",
            "s3.example.test",
            &hash_a,
            Some("application/json"),
            now,
        );
        assert_eq!(first, again, "same inputs must sign identically");

        let different = store.signed_headers(
            "PUT",
            "/snapshot-bucket/slices/x/y.json",
            "s3.example.test",
            &hash_b,
            Some("application/json"),
            now,
        );
        assert_ne!(
            first, different,
            "a different payload hash must change the signature"
        );

        let authorization = first
            .iter()
            .find(|(name, _)| name == "authorization")
            .map(|(_, value)| value.as_str())
            .expect("authorization header present");
        assert!(authorization.starts_with(
            "AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20240102/ap-southeast-1/s3/aws4_request, "
        ));
        assert!(authorization
            .contains("SignedHeaders=content-type;host;x-amz-content-sha256;x-amz-date"));
        let signature = authorization
            .rsplit("Signature=")
            .next()
            .expect("signature field present");
        assert_eq!(signature.len(), 64);
        assert!(signature
            .chars()
            .all(|character| character.is_ascii_hexdigit()));
    }
}
