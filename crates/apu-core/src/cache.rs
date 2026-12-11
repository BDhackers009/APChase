//! Durable, regenerable portal snapshots stored under a caller-supplied cache directory.

use crate::{
    config::atomic_write,
    error::Result,
    portal::{ClassRow, Exam},
};
use chrono::{DateTime, Duration, FixedOffset};
use serde::{de::DeserializeOwned, Deserialize, Serialize};
use std::{
    fs,
    path::{Path, PathBuf},
};

const CACHE_VERSION: u32 = 1;
const STALE_AFTER: Duration = Duration::hours(24);

/// Owns the directory used for regenerable portal snapshots.
#[derive(Clone, Debug)]
pub struct CacheStore {
    cache_dir: PathBuf,
}

/// Timetable data and the APU-local time at which it was fetched.
#[derive(Clone, Debug)]
pub struct TimetableSnapshot {
    pub classes: Vec<ClassRow>,
    pub refreshed_at: DateTime<FixedOffset>,
    pub from_cache: bool,
    pub stale: bool,
}

/// Exam data and the APU-local time at which it was fetched.
#[derive(Clone, Debug)]
pub struct ExamSnapshot {
    pub exams: Vec<Exam>,
    pub refreshed_at: DateTime<FixedOffset>,
    pub from_cache: bool,
    pub stale: bool,
}

#[derive(Deserialize, Serialize)]
pub(crate) struct StoredSnapshot<T> {
    version: u32,
    pub(crate) fetched_at: DateTime<FixedOffset>,
    pub(crate) data: T,
}

impl CacheStore {
    /// Constructs a store rooted at `cache_dir`.
    pub fn new(cache_dir: PathBuf) -> Self {
        Self { cache_dir }
    }

    pub(crate) fn dir(&self) -> &Path {
        &self.cache_dir
    }

    pub(crate) fn timetable_path(&self, intake: &str, group: &str, week: &str) -> PathBuf {
        self.cache_dir.join(format!(
            "timetable-v{CACHE_VERSION}-{}-{}-{}.json",
            percent_encode(intake),
            percent_encode(group),
            percent_encode(week)
        ))
    }

    #[cfg(feature = "snapshot-read")]
    /// Raw slice-byte cache path for one content hash:
    /// `snapshots/{hash}.json` under the cache dir. The hash is validated
    /// (64 lowercase hex) by the snapshot reader before use.
    pub(crate) fn snapshot_slice_path(&self, hash: &str) -> PathBuf {
        self.cache_dir
            .join("snapshots")
            .join(format!("{hash}.json"))
    }

    pub(crate) fn exams_path(&self, intake: &str) -> PathBuf {
        self.cache_dir.join(format!(
            "exams-v{CACHE_VERSION}-{}.json",
            percent_encode(intake)
        ))
    }

    pub(crate) fn read<T: DeserializeOwned>(
        &self,
        path: &Path,
    ) -> Result<Option<StoredSnapshot<T>>> {
        let bytes = match fs::read(path) {
            Ok(bytes) => bytes,
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(None),
            Err(_) => return Err(crate::error::CoreError::Cache),
        };
        let Ok(text) = String::from_utf8(bytes) else {
            return Ok(None);
        };
        let Ok(stored) = serde_json::from_str::<StoredSnapshot<T>>(&text) else {
            return Ok(None);
        };
        Ok((stored.version == CACHE_VERSION).then_some(stored))
    }

    pub(crate) fn write<T: Serialize>(
        &self,
        path: &Path,
        fetched_at: DateTime<FixedOffset>,
        data: &T,
    ) -> Result<()> {
        let stored = StoredSnapshot {
            version: CACHE_VERSION,
            fetched_at,
            data,
        };
        let bytes = serde_json::to_vec(&stored).map_err(|_| crate::error::CoreError::Parse)?;
        atomic_write(path, &bytes).map_err(|_| crate::error::CoreError::Cache)
    }
}

pub(crate) fn is_stale(fetched_at: DateTime<FixedOffset>, now: DateTime<FixedOffset>) -> bool {
    now.signed_duration_since(fetched_at) >= STALE_AFTER
}

fn percent_encode(value: &str) -> String {
    let mut encoded = String::with_capacity(value.len());
    for byte in value.bytes() {
        if byte.is_ascii_alphanumeric() {
            encoded.push(char::from(byte));
        } else {
            // Encoding separators too prevents ambiguous identity boundaries.
            // Write the two uppercase hex digits directly: format! would
            // allocate a temporary String for every non-alphanumeric byte.
            encoded.push('%');
            encoded.push(char::from(b"0123456789ABCDEF"[usize::from(byte >> 4)]));
            encoded.push(char::from(b"0123456789ABCDEF"[usize::from(byte & 0x0f)]));
        }
    }
    encoded
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{
        daily::ApuClock,
        portal::{ClassRow, Exam, PortalClient},
    };
    use chrono::{DateTime, Duration, FixedOffset};
    use serde_json::{json, Value};
    use std::{
        fs,
        io::{Read, Write},
        net::TcpListener,
        path::{Path, PathBuf},
        sync::{
            atomic::{AtomicUsize, Ordering},
            Arc,
        },
        thread::{self, JoinHandle},
        time::{SystemTime, UNIX_EPOCH},
    };

    const INTAKE: &str = "APU/2026 ?";
    const GROUP: &str = "G/1";
    const WEEK: &str = "2026-11-23";
    const TIMETABLE_FILE: &str = "timetable-v1-APU%2F2026%20%3F-G%2F1-2026%2D11%2D23.json";
    const EXAMS_FILE: &str = "exams-v1-APU%2F2026%20%3F.json";
    const PRIVATE_BODY: &str = "synthetic-private-detail";
    const TIMETABLE_HTML: &str = concat!(
        "<table>",
        "<tr><td>DATE</td><td>TIME</td><td>CLASSROOM</td><td>LOCATION</td><td>MODULE</td><td>LECTURER</td></tr>",
        "<tr><td>Mon, 23-Nov-2026</td><td>09:00 - 10:00</td><td>E-05-01</td><td>APU</td><td>TEST101</td><td>Synthetic Lecturer</td></tr>",
        "</table>",
    );
    const EXAMS_JSON: &str = r#"[
        {
            "endDate": "2026-12-01",
            "since": "2026-12-01T09:00:00+08:00",
            "until": "2026-12-01T11:00:00+08:00",
            "module": "TEST201",
            "subjectDescription": "Synthetic Subject",
            "venue": "E-05-02",
            "resultDate": "2026-12-15"
        }
    ]"#;

    struct TestDir(PathBuf);

    impl TestDir {
        fn new() -> Self {
            static NEXT: AtomicUsize = AtomicUsize::new(0);
            let nonce = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .expect("system clock is after the Unix epoch")
                .as_nanos();
            let sequence = NEXT.fetch_add(1, Ordering::Relaxed);
            let path = std::env::temp_dir().join(format!(
                "apu-core-cache-test-{}-{nonce}-{sequence}",
                std::process::id()
            ));
            fs::create_dir_all(&path).expect("create test directory");
            Self(path)
        }
    }

    impl Drop for TestDir {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    struct MockServer {
        url: String,
        requests: Arc<AtomicUsize>,
        handle: JoinHandle<()>,
    }

    impl MockServer {
        fn spawn(responses: Vec<(u16, &'static str)>) -> Self {
            let listener = TcpListener::bind("127.0.0.1:0").expect("bind synthetic server");
            let address = listener.local_addr().expect("server address");
            let requests = Arc::new(AtomicUsize::new(0));
            let server_requests = Arc::clone(&requests);
            let handle = thread::spawn(move || {
                for (status, body) in responses {
                    let (mut stream, _) = listener.accept().expect("accept request");
                    server_requests.fetch_add(1, Ordering::SeqCst);
                    let mut buffer = [0_u8; 4096];
                    let _ = stream.read(&mut buffer);
                    let reason = match status {
                        200 => "OK",
                        400 => "Bad Request",
                        404 => "Not Found",
                        503 => "Service Unavailable",
                        _ => "Error",
                    };
                    write!(
                        stream,
                        "HTTP/1.1 {status} {reason}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
                        body.len()
                    )
                    .expect("write synthetic response");
                }
            });
            Self {
                url: format!("http://{address}"),
                requests,
                handle,
            }
        }

        fn client(&self) -> PortalClient {
            PortalClient::with_endpoints(
                reqwest::blocking::Client::new(),
                self.url.clone(),
                self.url.clone(),
            )
        }

        fn finish(self) {
            self.handle.join().expect("server thread");
        }
    }

    fn expected_class() -> ClassRow {
        ClassRow {
            date: "Mon, 23-Nov-2026".into(),
            time: "09:00 - 10:00".into(),
            room: "E-05-01".into(),
            loc: "APU".into(),
            module: "TEST101".into(),
            lecturer: "Synthetic Lecturer".into(),
            weekday: "Mon".into(),
        }
    }

    fn expected_class_json() -> Value {
        json!({
            "date": "Mon, 23-Nov-2026",
            "time": "09:00 - 10:00",
            "room": "E-05-01",
            "loc": "APU",
            "module": "TEST101",
            "lecturer": "Synthetic Lecturer",
            "weekday": "Mon",
        })
    }

    fn expected_exam() -> Exam {
        Exam {
            end_date: Some("2026-12-01".into()),
            since: Some("2026-12-01T09:00:00+08:00".into()),
            until: Some("2026-12-01T11:00:00+08:00".into()),
            module: Some("TEST201".into()),
            subject: Some("Synthetic Subject".into()),
            venue: Some("E-05-02".into()),
            result_date: Some("2026-12-15".into()),
        }
    }

    fn expected_exam_json() -> Value {
        json!({
            "endDate": "2026-12-01",
            "since": "2026-12-01T09:00:00+08:00",
            "until": "2026-12-01T11:00:00+08:00",
            "module": "TEST201",
            "subjectDescription": "Synthetic Subject",
            "venue": "E-05-02",
            "resultDate": "2026-12-15",
        })
    }

    fn write_snapshot(path: &Path, fetched_at: DateTime<FixedOffset>, data: Value) {
        fs::create_dir_all(path.parent().expect("snapshot parent"))
            .expect("create cache directory");
        let bytes = serde_json::to_vec(&json!({
            "version": 1,
            "fetched_at": fetched_at,
            "data": data,
        }))
        .expect("serialize test snapshot");
        fs::write(path, bytes).expect("write test snapshot");
    }

    fn assert_safe_error(error: &crate::error::CoreError, server: &MockServer) {
        let message = error.message();
        assert!(matches!(
            error,
            crate::error::CoreError::Network | crate::error::CoreError::Parse
        ));
        assert!(!message.contains(INTAKE), "error exposed intake: {message}");
        assert!(!message.contains(GROUP), "error exposed group: {message}");
        assert!(!message.contains(WEEK), "error exposed week: {message}");
        assert!(
            !message.contains(PRIVATE_BODY),
            "error exposed upstream body: {message}"
        );
        assert!(
            !message.contains(&server.url),
            "error exposed request URL: {message}"
        );
    }

    #[test]
    fn refresh_timetable_persists_a_versioned_snapshot_with_a_safe_key() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        let server = MockServer::spawn(vec![(200, TIMETABLE_HTML)]);
        let portal = server.client();

        let snapshot = portal
            .refresh_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect("refresh timetable");

        assert_eq!(snapshot.classes, vec![expected_class()]);
        assert!(!snapshot.from_cache);
        assert!(!snapshot.stale);
        assert_eq!(snapshot.refreshed_at.offset().local_minus_utc(), 8 * 3600);
        assert_eq!(server.requests.load(Ordering::SeqCst), 1);

        let entries = fs::read_dir(&dir.0)
            .expect("read cache directory")
            .collect::<std::result::Result<Vec<_>, _>>()
            .expect("collect cache entries");
        assert_eq!(entries.len(), 1, "atomic write must leave one snapshot");
        let path = entries[0].path();
        assert_eq!(
            path.file_name().and_then(|name| name.to_str()),
            Some(TIMETABLE_FILE)
        );
        let stored: Value =
            serde_json::from_slice(&fs::read(path).expect("read snapshot")).expect("snapshot JSON");
        assert_eq!(stored["version"], 1);
        assert_eq!(stored["fetched_at"], snapshot.refreshed_at.to_rfc3339());
        assert_eq!(stored["data"], json!([expected_class_json()]));
        server.finish();
    }

    #[test]
    fn cached_timetable_reads_the_snapshot_without_a_network_request() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        let server = MockServer::spawn(vec![(200, TIMETABLE_HTML)]);
        let portal = server.client();
        let refreshed = portal
            .refresh_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect("refresh timetable");

        let cached = portal
            .cached_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect("read timetable cache")
            .expect("cached timetable");

        assert_eq!(cached.classes, refreshed.classes);
        assert_eq!(cached.refreshed_at, refreshed.refreshed_at);
        assert!(cached.from_cache);
        assert!(!cached.stale);
        assert_eq!(server.requests.load(Ordering::SeqCst), 1);
        server.finish();
    }

    #[test]
    fn failed_timetable_refresh_preserves_the_valid_cached_snapshot() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        let path = dir.0.join(TIMETABLE_FILE);
        let server = MockServer::spawn(vec![(200, TIMETABLE_HTML), (400, PRIVATE_BODY)]);
        let portal = server.client();
        portal
            .refresh_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect("initial refresh");
        let original = fs::read(&path).expect("read valid snapshot");

        let error = portal
            .refresh_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect_err("failed refresh must return an error");

        assert_safe_error(&error, &server);
        assert_eq!(error, crate::error::CoreError::Network);
        assert_eq!(fs::read(&path).expect("read preserved snapshot"), original);
        let cached = portal
            .cached_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect("read preserved cache")
            .expect("valid cache remains");
        assert_eq!(cached.classes, vec![expected_class()]);
        assert!(cached.from_cache);
        assert_eq!(server.requests.load(Ordering::SeqCst), 2);
        server.finish();
    }

    #[test]
    fn timetable_cache_older_than_24_hours_is_stale_without_a_refresh() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        write_snapshot(
            &dir.0.join(TIMETABLE_FILE),
            ApuClock::now() - Duration::hours(25),
            json!([expected_class_json()]),
        );
        let server = MockServer::spawn(vec![]);
        let portal = server.client();

        let cached = portal
            .cached_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect("read old cache")
            .expect("old timetable");

        assert_eq!(cached.classes, vec![expected_class()]);
        assert!(cached.from_cache);
        assert!(cached.stale);
        assert_eq!(server.requests.load(Ordering::SeqCst), 0);
        server.finish();
    }

    #[test]
    fn missing_timetable_and_exam_caches_return_none() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        let server = MockServer::spawn(vec![]);
        let portal = server.client();

        assert!(portal
            .cached_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect("read missing timetable")
            .is_none());
        assert!(portal
            .cached_exams(&cache, INTAKE)
            .expect("read missing exams")
            .is_none());
        assert_eq!(server.requests.load(Ordering::SeqCst), 0);
        server.finish();
    }

    #[test]
    fn corrupt_caches_are_ignored_and_failed_refreshes_return_safe_errors() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        let timetable_path = dir.0.join(TIMETABLE_FILE);
        let exams_path = dir.0.join(EXAMS_FILE);
        fs::write(&timetable_path, b"{not-json").expect("write corrupt timetable");
        fs::write(&exams_path, b"{not-json").expect("write corrupt exams");
        let server = MockServer::spawn(vec![(400, PRIVATE_BODY), (400, PRIVATE_BODY)]);
        let portal = server.client();

        assert!(portal
            .cached_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect("read corrupt timetable")
            .is_none());
        assert!(portal
            .cached_exams(&cache, INTAKE)
            .expect("read corrupt exams")
            .is_none());

        let timetable_error = portal
            .refresh_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect_err("timetable refresh must fail");
        let exams_error = portal
            .refresh_exams(&cache, INTAKE)
            .expect_err("exam refresh must fail");

        assert_safe_error(&timetable_error, &server);
        assert_safe_error(&exams_error, &server);
        assert_eq!(timetable_error, crate::error::CoreError::Network);
        assert_eq!(exams_error, crate::error::CoreError::Network);
        assert_eq!(
            fs::read(&timetable_path).expect("read corrupt timetable"),
            b"{not-json"
        );
        assert_eq!(
            fs::read(&exams_path).expect("read corrupt exams"),
            b"{not-json"
        );
        assert_eq!(server.requests.load(Ordering::SeqCst), 2);
        server.finish();
    }

    #[test]
    fn refresh_exams_persists_a_versioned_snapshot_with_a_safe_key() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        let server = MockServer::spawn(vec![(200, EXAMS_JSON)]);
        let portal = server.client();

        let snapshot = portal.refresh_exams(&cache, INTAKE).expect("refresh exams");

        assert_eq!(snapshot.exams, vec![expected_exam()]);
        assert!(!snapshot.from_cache);
        assert!(!snapshot.stale);
        assert_eq!(snapshot.refreshed_at.offset().local_minus_utc(), 8 * 3600);
        assert_eq!(server.requests.load(Ordering::SeqCst), 1);
        let entries = fs::read_dir(&dir.0)
            .expect("read cache directory")
            .collect::<std::result::Result<Vec<_>, _>>()
            .expect("collect cache entries");
        assert_eq!(entries.len(), 1);
        let path = entries[0].path();
        assert_eq!(
            path.file_name().and_then(|name| name.to_str()),
            Some(EXAMS_FILE)
        );
        let stored: Value =
            serde_json::from_slice(&fs::read(path).expect("read snapshot")).expect("snapshot JSON");
        assert_eq!(stored["version"], 1);
        assert_eq!(stored["fetched_at"], snapshot.refreshed_at.to_rfc3339());
        assert_eq!(stored["data"], json!([expected_exam_json()]));
        server.finish();
    }

    #[test]
    fn cached_exams_reads_the_snapshot_without_a_network_request() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        let server = MockServer::spawn(vec![(200, EXAMS_JSON)]);
        let portal = server.client();
        let refreshed = portal.refresh_exams(&cache, INTAKE).expect("refresh exams");

        let cached = portal
            .cached_exams(&cache, INTAKE)
            .expect("read exam cache")
            .expect("cached exams");

        assert_eq!(cached.exams, refreshed.exams);
        assert_eq!(cached.refreshed_at, refreshed.refreshed_at);
        assert!(cached.from_cache);
        assert!(!cached.stale);
        assert_eq!(server.requests.load(Ordering::SeqCst), 1);
        server.finish();
    }

    #[test]
    fn failed_exam_refresh_preserves_the_valid_cached_snapshot() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        let path = dir.0.join(EXAMS_FILE);
        let server = MockServer::spawn(vec![(200, EXAMS_JSON), (400, PRIVATE_BODY)]);
        let portal = server.client();
        portal
            .refresh_exams(&cache, INTAKE)
            .expect("initial refresh");
        let original = fs::read(&path).expect("read valid snapshot");

        let error = portal
            .refresh_exams(&cache, INTAKE)
            .expect_err("failed refresh must return an error");

        assert_safe_error(&error, &server);
        assert_eq!(error, crate::error::CoreError::Network);
        assert_eq!(fs::read(&path).expect("read preserved snapshot"), original);
        let cached = portal
            .cached_exams(&cache, INTAKE)
            .expect("read preserved cache")
            .expect("valid cache remains");
        assert_eq!(cached.exams, vec![expected_exam()]);
        assert!(cached.from_cache);
        assert_eq!(server.requests.load(Ordering::SeqCst), 2);
        server.finish();
    }

    #[test]
    fn exam_cache_older_than_24_hours_is_stale_without_a_refresh() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        write_snapshot(
            &dir.0.join(EXAMS_FILE),
            ApuClock::now() - Duration::hours(25),
            json!([]),
        );
        let server = MockServer::spawn(vec![]);
        let portal = server.client();

        let cached = portal
            .cached_exams(&cache, INTAKE)
            .expect("read old cache")
            .expect("old exams");

        assert!(cached.exams.is_empty());
        assert!(cached.from_cache);
        assert!(cached.stale);
        assert_eq!(server.requests.load(Ordering::SeqCst), 0);
        server.finish();
    }

    #[test]
    fn parse_failures_do_not_replace_valid_cached_snapshots() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        let timetable_path = dir.0.join(TIMETABLE_FILE);
        let exams_path = dir.0.join(EXAMS_FILE);
        let server = MockServer::spawn(vec![
            (200, TIMETABLE_HTML),
            (200, EXAMS_JSON),
            (200, PRIVATE_BODY),
            (200, PRIVATE_BODY),
        ]);
        let portal = server.client();
        portal
            .refresh_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect("initial timetable refresh");
        portal
            .refresh_exams(&cache, INTAKE)
            .expect("initial exam refresh");
        let original_timetable = fs::read(&timetable_path).expect("read timetable snapshot");
        let original_exams = fs::read(&exams_path).expect("read exam snapshot");

        let timetable_error = portal
            .refresh_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect_err("invalid timetable must fail");
        let exams_error = portal
            .refresh_exams(&cache, INTAKE)
            .expect_err("invalid exams must fail");

        assert_safe_error(&timetable_error, &server);
        assert_safe_error(&exams_error, &server);
        assert_eq!(timetable_error, crate::error::CoreError::Parse);
        assert_eq!(exams_error, crate::error::CoreError::Parse);
        assert_eq!(
            fs::read(&timetable_path).expect("read timetable"),
            original_timetable
        );
        assert_eq!(fs::read(&exams_path).expect("read exams"), original_exams);
        assert_eq!(server.requests.load(Ordering::SeqCst), 4);
        server.finish();
    }

    #[test]
    fn non_utf8_cache_is_treated_as_corrupt() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        fs::write(dir.0.join(TIMETABLE_FILE), [0xff, 0xfe]).expect("write non-UTF-8 cache");
        let server = MockServer::spawn(vec![]);
        let portal = server.client();

        assert!(portal
            .cached_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect("read non-UTF-8 cache")
            .is_none());
        server.finish();
    }

    #[test]
    fn unsupported_snapshot_versions_are_ignored() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        let path = dir.0.join(TIMETABLE_FILE);
        write_snapshot(&path, ApuClock::now(), json!([expected_class_json()]));
        let mut stored: Value = serde_json::from_slice(&fs::read(&path).expect("read snapshot"))
            .expect("snapshot JSON");
        stored["version"] = json!(999);
        fs::write(
            &path,
            serde_json::to_vec(&stored).expect("serialize snapshot"),
        )
        .expect("write unsupported snapshot");
        let server = MockServer::spawn(vec![]);
        let portal = server.client();

        assert!(portal
            .cached_timetable(&cache, INTAKE, GROUP, WEEK)
            .expect("read unsupported snapshot")
            .is_none());
        server.finish();
    }

    #[test]
    fn encoded_identity_components_cannot_collide_on_the_filename_separator() {
        let dir = TestDir::new();
        let cache = CacheStore::new(dir.0.clone());
        let server = MockServer::spawn(vec![(200, TIMETABLE_HTML), (200, TIMETABLE_HTML)]);
        let portal = server.client();

        portal
            .refresh_timetable(&cache, "A-B", "C", WEEK)
            .expect("refresh first identity");
        portal
            .refresh_timetable(&cache, "A", "B-C", WEEK)
            .expect("refresh second identity");

        let first = portal
            .cached_timetable(&cache, "A-B", "C", WEEK)
            .expect("read first identity")
            .expect("first snapshot");
        let second = portal
            .cached_timetable(&cache, "A", "B-C", WEEK)
            .expect("read second identity")
            .expect("second snapshot");
        assert_eq!(first.classes, vec![expected_class()]);
        assert_eq!(second.classes, vec![expected_class()]);
        let count = fs::read_dir(&dir.0)
            .expect("read cache directory")
            .filter_map(|entry| entry.ok())
            .count();
        assert_eq!(count, 2);
        assert_eq!(server.requests.load(Ordering::SeqCst), 2);
        server.finish();
    }

    #[test]
    fn staleness_boundary_is_exactly_24_apu_hours() {
        let now = ApuClock::now();

        assert!(!is_stale(
            now - Duration::hours(24) + Duration::seconds(1),
            now
        ));
        assert!(is_stale(now - Duration::hours(24), now));
        assert!(is_stale(now - Duration::hours(25), now));
    }
}
