//! HTTP portal client with retries and durable snapshot caching.

use crate::{
    cache::{is_stale, CacheStore, ExamSnapshot, TimetableSnapshot},
    daily::{monday_of_apu_date, ApuClock},
    error::{CoreError, Result},
};
use anyhow::Context;
use apu_core::config::atomic_write;
use chrono::{FixedOffset, NaiveDate, Utc};
use reqwest::{
    blocking::{Client, Response},
    header::{
        HeaderMap, HeaderValue, ACCEPT, ACCEPT_ENCODING, ORIGIN, REFERER, RETRY_AFTER, USER_AGENT,
    },
};
use serde::{de::DeserializeOwned, Deserialize, Serialize};
#[cfg(feature = "snapshot-read")]
use std::time::Instant;
#[cfg(feature = "snapshot-read")]
use std::{collections::HashMap, sync::Mutex};
use std::{
    fs,
    path::{Path, PathBuf},
    thread,
    time::Duration as StdDuration,
};

const USER_AGENT_VALUE: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/158.0.0.0 Safari/537.36";
const APSPACE_ORIGIN: &str = "https://apspace.apu.edu.my";
const APSPACE_REFERER: &str = "https://apspace.apu.edu.my/";
const CAMPUS_URL: &str = "https://s3-ap-southeast-1.amazonaws.com/open-ws/weektimetable";
const TIMETABLE_ENDPOINT: &str = "https://api.apiit.edu.my/timetable-print/index.php";
const EXAMS_ENDPOINT: &str = "https://api.apiit.edu.my/examination";

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct ClassRow {
    pub date: String,
    pub time: String,
    pub room: String,
    pub loc: String,
    pub module: String,
    pub lecturer: String,
    pub weekday: String,
}

#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Exam {
    #[serde(default, rename = "endDate")]
    pub end_date: Option<String>,
    #[serde(default)]
    pub since: Option<String>,
    #[serde(default)]
    pub until: Option<String>,
    #[serde(default)]
    pub module: Option<String>,
    #[serde(default, rename = "subjectDescription")]
    pub subject: Option<String>,
    #[serde(default)]
    pub venue: Option<String>,
    #[serde(default, rename = "resultDate")]
    pub result_date: Option<String>,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct ScheduledClass {
    #[serde(default, rename = "INTAKE")]
    pub intake: Option<String>,
    #[serde(default, rename = "MODID")]
    pub modid: Option<String>,
    #[serde(default, rename = "MODULE_NAME")]
    pub module_name: Option<String>,
    #[serde(default, rename = "DAY")]
    pub day: Option<String>,
    #[serde(default, rename = "LOCATION")]
    pub location: Option<String>,
    #[serde(default, rename = "ROOM")]
    pub room: Option<String>,
    #[serde(default, rename = "LECTURER", alias = "NAME")]
    pub lecturer: Option<String>,
    #[serde(default, rename = "TIME_FROM")]
    pub time_from: Option<String>,
    #[serde(default, rename = "TIME_TO")]
    pub time_to: Option<String>,
    #[serde(default, rename = "TIME_FROM_ISO")]
    pub time_from_iso: Option<String>,
    #[serde(default, rename = "TIME_TO_ISO")]
    pub time_to_iso: Option<String>,
}

#[derive(Debug)]
pub struct ProfileData {
    pub intakes: Vec<String>,
    pub group: String,
}

#[derive(Debug)]
pub struct CampusFetchResult {
    pub classes: Vec<ScheduledClass>,
    pub etag: Option<String>,
    pub last_modified: Option<String>,
    pub from_cache: bool,
    pub cache_error: Option<String>,
}

const MAX_RETRY_AFTER: StdDuration = StdDuration::from_secs(5);

#[derive(Clone, Debug)]
pub struct RetryPolicy {
    pub max_retries: u32,
    pub base_delay: StdDuration,
}

impl Default for RetryPolicy {
    fn default() -> Self {
        Self {
            max_retries: 2,
            base_delay: StdDuration::from_millis(300),
        }
    }
}

/// Client for the APU portal, with retries and durable snapshot caching.
pub struct PortalClient {
    client: Client,
    retry_policy: RetryPolicy,
    timetable_endpoint: String,
    exams_endpoint: String,
    #[cfg(feature = "snapshot-read")]
    snapshot_base_url: Option<String>,
    #[cfg(feature = "snapshot-read")]
    snapshot_pointer_cache: Mutex<HashMap<(String, String), crate::snapshot::PointerCacheEntry>>,
    #[cfg(feature = "snapshot-read")]
    pub(crate) pointer_ttl: StdDuration,
    #[cfg(feature = "snapshot-read")]
    snapshot_cache_dir: Option<PathBuf>,
    /// Snapshot circuit breakers keyed by base URL. An entry means the
    /// breaker is open (opened at the recorded instant); success removes
    /// the entry. This client is effectively process-scoped (the engine
    /// owns one), so the map lives for the process lifetime in practice.
    #[cfg(feature = "snapshot-read")]
    snapshot_breakers: Mutex<HashMap<String, crate::snapshot::BreakerState>>,
    /// Resolved snapshot whole-request timeout (builder > env > default).
    #[cfg(feature = "snapshot-read")]
    pub(crate) snapshot_timeout: StdDuration,
    /// Resolved breaker TTL (builder > env > default). pub(crate) so tests
    /// can set zero TTL to force a trial, mirroring pointer_ttl.
    #[cfg(feature = "snapshot-read")]
    pub(crate) snapshot_breaker_ttl: StdDuration,
    /// The snapshot path's OWN blocking client (timeout = snapshot_timeout,
    /// single attempt per fetch, no retries). Never the portal client.
    /// None only if the client could not be built; snapshot HTTP then
    /// fails as a transport trip instead of panicking.
    #[cfg(feature = "snapshot-read")]
    snapshot_client: Option<Client>,
}

impl PortalClient {
    pub fn new() -> Result<Self> {
        let client = Client::builder()
            .timeout(StdDuration::from_secs(15))
            .build()
            .map_err(|_| CoreError::Network)?;
        #[allow(unused_mut)]
        let mut portal = Self::with_endpoints(client, TIMETABLE_ENDPOINT, EXAMS_ENDPOINT);
        // Snapshot config resolution (feature `snapshot-read` only): the
        // APU_SNAPSHOT_BASE_URL env var is read ONCE here, at construction.
        // Absent/empty means disabled. An explicit builder call
        // (`with_snapshot_base_url`) applied afterwards always wins.
        #[cfg(feature = "snapshot-read")]
        {
            portal.snapshot_base_url = snapshot_base_url_from_env();
            portal.snapshot_timeout = crate::snapshot::snapshot_timeout_from_env();
            portal.snapshot_breaker_ttl = crate::snapshot::snapshot_breaker_ttl_from_env();
            portal.snapshot_client = build_snapshot_client(portal.snapshot_timeout);
        }
        Ok(portal)
    }

    /// Constructs a client (real portal endpoints) with the snapshot read
    /// path explicitly pointed at `base_url`. Overrides any env config.
    #[cfg(feature = "snapshot-read")]
    pub fn new_with_snapshot_base_url(base_url: impl Into<String>) -> Result<Self> {
        Ok(Self::new()?.with_snapshot_base_url(base_url))
    }

    /// Enables (or, with an empty string, disables) the snapshot read path
    /// for this client. Explicit parameter always wins over the
    /// construction-time env resolution in `new()`.
    #[cfg(feature = "snapshot-read")]
    pub fn with_snapshot_base_url(mut self, base_url: impl Into<String>) -> Self {
        self.snapshot_base_url = normalize_snapshot_base_url(&base_url.into());
        self
    }

    /// Sets the root directory for the raw slice disk cache
    /// (`snapshots/{hash}.json` under it). Defaults to the shared
    /// `dirs::cache_dir()/apu-tui` used by the campus cache.
    #[cfg(feature = "snapshot-read")]
    pub fn with_snapshot_cache_dir(mut self, dir: impl Into<PathBuf>) -> Self {
        self.snapshot_cache_dir = Some(dir.into());
        self
    }

    /// Sets the snapshot whole-request timeout in milliseconds (connect +
    /// read + body; single attempt, no retries on the snapshot path).
    /// Builder wins over APU_SNAPSHOT_TIMEOUT_MS. Zero is treated as
    /// invalid and resolves to the 1500ms default. Rebuilds the snapshot
    /// HTTP client; if that build fails the previous client is kept.
    #[cfg(feature = "snapshot-read")]
    pub fn with_snapshot_timeout_ms(mut self, milliseconds: u64) -> Self {
        self.snapshot_timeout = if milliseconds == 0 {
            crate::snapshot::DEFAULT_SNAPSHOT_TIMEOUT
        } else {
            StdDuration::from_millis(milliseconds)
        };
        if let Some(client) = build_snapshot_client(self.snapshot_timeout) {
            self.snapshot_client = Some(client);
        }
        self
    }

    /// Sets the snapshot circuit-breaker TTL in seconds: after a tripping
    /// failure, snapshot reads are skipped (zero snapshot HTTP) for this
    /// long before a single trial read is allowed again. Builder wins over
    /// APU_SNAPSHOT_BREAKER_SECONDS. Zero is treated as invalid and
    /// resolves to the 300s default.
    #[cfg(feature = "snapshot-read")]
    pub fn with_snapshot_breaker_seconds(mut self, seconds: u64) -> Self {
        self.snapshot_breaker_ttl = if seconds == 0 {
            crate::snapshot::DEFAULT_SNAPSHOT_BREAKER_TTL
        } else {
            StdDuration::from_secs(seconds)
        };
        self
    }

    pub(crate) fn with_endpoints(
        client: Client,
        timetable_endpoint: impl Into<String>,
        exams_endpoint: impl Into<String>,
    ) -> Self {
        Self {
            client,
            retry_policy: RetryPolicy::default(),
            timetable_endpoint: timetable_endpoint.into(),
            exams_endpoint: exams_endpoint.into(),
            #[cfg(feature = "snapshot-read")]
            snapshot_base_url: None,
            #[cfg(feature = "snapshot-read")]
            snapshot_pointer_cache: Mutex::new(HashMap::new()),
            #[cfg(feature = "snapshot-read")]
            pointer_ttl: crate::snapshot::DEFAULT_POINTER_TTL,
            #[cfg(feature = "snapshot-read")]
            snapshot_cache_dir: None,
            #[cfg(feature = "snapshot-read")]
            snapshot_breakers: Mutex::new(HashMap::new()),
            #[cfg(feature = "snapshot-read")]
            snapshot_timeout: crate::snapshot::DEFAULT_SNAPSHOT_TIMEOUT,
            #[cfg(feature = "snapshot-read")]
            snapshot_breaker_ttl: crate::snapshot::DEFAULT_SNAPSHOT_BREAKER_TTL,
            #[cfg(feature = "snapshot-read")]
            snapshot_client: build_snapshot_client(crate::snapshot::DEFAULT_SNAPSHOT_TIMEOUT),
        }
    }

    pub fn profile(&self, tp: &str) -> Result<ProfileData> {
        let url = format!(
            "https://s3-ap-southeast-1.amazonaws.com/apspace-user-settings-sync/{}",
            tp.to_lowercase()
        );
        let data: ProfileResponse =
            get_json_with_retry(&self.client, &url, &portal_headers(), &self.retry_policy)
                .map_err(CoreError::from_anyhow)?;
        let intakes = data
            .intake_history
            .map(|history| history.data)
            .unwrap_or_default();
        let group = data
            .intake_group
            .and_then(|group| group.data)
            .unwrap_or_else(|| "G1".into());
        if intakes.is_empty() {
            return Err(CoreError::Parse);
        }
        Ok(ProfileData { intakes, group })
    }

    pub fn timetable(&self, intake: &str, group: &str, week: &str) -> Result<Vec<ClassRow>> {
        // Snapshot read path (feature `snapshot-read`, opt-in per client):
        // validated snapshot classes win; ANY snapshot failure silently
        // falls through to the timetable-print fetch below, unchanged.
        #[cfg(feature = "snapshot-read")]
        if let Some(classes) = self.snapshot_classes(intake, group, week) {
            return Ok(classes);
        }
        let url = format!(
            "{}?Week={week}&Intake={intake}&Intake_Group={group}&print_request=print_tt",
            self.timetable_endpoint
        );
        let response = get_with_retry(&self.client, &url, &portal_headers(), &self.retry_policy)
            .map_err(CoreError::from_anyhow)?
            .error_for_status()
            .map_err(|_| CoreError::Network)?;
        let html = response.text().map_err(|_| CoreError::Network)?;
        parse_timetable_html(&html)
    }

    /// Tries the snapshot bucket for this (intake, group, week). Returns
    /// `None` on every failure mode (see `crate::snapshot`); the caller
    /// then runs the existing timetable-print path untouched.
    #[cfg(feature = "snapshot-read")]
    fn snapshot_classes(&self, intake: &str, group: &str, week: &str) -> Option<Vec<ClassRow>> {
        let base_url = self.snapshot_base_url.as_deref()?;
        // An unparseable week is a caller input problem, not a snapshot
        // failure: fall back to live without touching the breaker.
        let requested_monday =
            crate::snapshot::monday_of(crate::snapshot::parse_strict_date(week)?);

        // Circuit breaker, keyed by base URL: while open and within its
        // TTL the snapshot path is skipped entirely (zero snapshot HTTP
        // attempts), straight to live. After the TTL this read is the
        // single trial: success closes, a trip reopens with a fresh
        // instant, a miss leaves the (expired) state untouched so the
        // next read also trials.
        {
            let breakers = lock_snapshot_breakers(&self.snapshot_breakers);
            let state = breakers.get(base_url);
            if crate::snapshot::breaker_should_skip(
                state,
                Instant::now(),
                self.snapshot_breaker_ttl,
            ) {
                crate::snapshot::log_snapshot_fallback(
                    crate::snapshot::SnapshotFallbackReason::BreakerOpen,
                    intake,
                    group,
                    requested_monday,
                );
                return None;
            }
        }

        let http = ReqwestSnapshotHttp {
            client: self.snapshot_client.as_ref(),
        };
        let cache_dir = self.snapshot_cache_dir.clone().unwrap_or_else(|| {
            dirs::cache_dir()
                .unwrap_or_else(|| PathBuf::from("."))
                .join("apu-tui")
        });
        let cache = crate::snapshot::DiskSliceCache::new(cache_dir);
        let detailed =
            crate::snapshot::fetch_snapshot_classes_detailed(crate::snapshot::SnapshotFetch {
                http: &http,
                base_url,
                slice_cache: &cache,
                pointer_cache: &self.snapshot_pointer_cache,
                pointer_ttl: self.pointer_ttl,
                intake,
                group,
                requested_monday,
            });
        let hit = detailed.hit;
        let fallback_reason = detailed.fallback_reason;
        match detailed.outcome {
            crate::snapshot::SnapshotOutcome::Success(classes) => {
                // Exactly one decision line per enabled attempt. The
                // defensive fallback here is unreachable: a detailed
                // success always carries its hit facts.
                if let Some(hit) = &hit {
                    crate::snapshot::log_snapshot_hit(
                        intake,
                        group,
                        &hit.week_start,
                        &hit.hash,
                        classes.len(),
                    );
                } else {
                    crate::snapshot::log_snapshot_fallback(
                        crate::snapshot::SnapshotFallbackReason::Transport,
                        intake,
                        group,
                        requested_monday,
                    );
                }
                let mut breakers = lock_snapshot_breakers(&self.snapshot_breakers);
                let mut state = breakers.get(base_url).copied();
                crate::snapshot::breaker_record_success(&mut state);
                if state.is_none() {
                    breakers.remove(base_url);
                }
                Some(classes)
            }
            crate::snapshot::SnapshotOutcome::Miss => {
                crate::snapshot::log_snapshot_fallback(
                    fallback_reason.unwrap_or(crate::snapshot::SnapshotFallbackReason::Transport),
                    intake,
                    group,
                    requested_monday,
                );
                None
            }
            crate::snapshot::SnapshotOutcome::Trip => {
                crate::snapshot::log_snapshot_fallback(
                    fallback_reason.unwrap_or(crate::snapshot::SnapshotFallbackReason::Transport),
                    intake,
                    group,
                    requested_monday,
                );
                let mut breakers = lock_snapshot_breakers(&self.snapshot_breakers);
                breakers.insert(
                    base_url.to_owned(),
                    crate::snapshot::breaker_record_failure(Instant::now()),
                );
                None
            }
        }
    }

    /// Reads the durable timetable snapshot without contacting the portal.
    /// Missing, corrupt, or unsupported snapshots return `None`.
    pub fn cached_timetable(
        &self,
        cache: &CacheStore,
        intake: &str,
        group: &str,
        week: &str,
    ) -> Result<Option<TimetableSnapshot>> {
        let path = cache.timetable_path(intake, group, week);
        let Some(stored) = cache.read(&path)? else {
            return Ok(None);
        };
        Ok(Some(TimetableSnapshot {
            classes: stored.data,
            refreshed_at: stored.fetched_at,
            from_cache: true,
            stale: is_stale(stored.fetched_at, ApuClock::now()),
        }))
    }

    /// Fetches and atomically replaces the durable timetable snapshot.
    /// Fetch or parse failure leaves the existing snapshot untouched.
    pub fn refresh_timetable(
        &self,
        cache: &CacheStore,
        intake: &str,
        group: &str,
        week: &str,
    ) -> Result<TimetableSnapshot> {
        let classes = self.timetable(intake, group, week)?;
        let refreshed_at = ApuClock::now();
        cache.write(
            &cache.timetable_path(intake, group, week),
            refreshed_at,
            &classes,
        )?;
        Ok(TimetableSnapshot {
            classes,
            refreshed_at,
            from_cache: false,
            stale: false,
        })
    }

    pub fn exams(&self, intake: &str) -> Result<Vec<Exam>> {
        let url = format!("{}/{intake}", self.exams_endpoint);
        let mut headers = portal_headers();
        headers.insert(ACCEPT, HeaderValue::from_static("application/json"));
        let exams: Vec<Exam> =
            get_json_with_retry(&self.client, &url, &headers, &self.retry_policy)
                .map_err(CoreError::from_anyhow)?;
        Ok(exams)
    }

    /// Reads the durable exam snapshot without contacting the portal.
    /// Missing, corrupt, or unsupported snapshots return `None`.
    pub fn cached_exams(&self, cache: &CacheStore, intake: &str) -> Result<Option<ExamSnapshot>> {
        let path = cache.exams_path(intake);
        let Some(stored) = cache.read(&path)? else {
            return Ok(None);
        };
        Ok(Some(ExamSnapshot {
            exams: stored.data,
            refreshed_at: stored.fetched_at,
            from_cache: true,
            stale: is_stale(stored.fetched_at, ApuClock::now()),
        }))
    }

    /// Fetches and atomically replaces the durable exam snapshot.
    /// Fetch or parse failure leaves the existing snapshot untouched.
    pub fn refresh_exams(&self, cache: &CacheStore, intake: &str) -> Result<ExamSnapshot> {
        let exams = self.exams(intake)?;
        let refreshed_at = ApuClock::now();
        cache.write(&cache.exams_path(intake), refreshed_at, &exams)?;
        Ok(ExamSnapshot {
            exams,
            refreshed_at,
            from_cache: false,
            stale: false,
        })
    }

    pub fn campus_schedule(&self, force_refresh: bool) -> Result<CampusFetchResult> {
        let cache_dir = dirs::cache_dir()
            .unwrap_or_else(|| PathBuf::from("."))
            .join("apu-tui");
        self.campus_schedule_in(&cache_dir, force_refresh)
    }

    /// Fetches the weekly campus schedule, storing its cache in `cache_dir`.
    pub fn campus_schedule_in(
        &self,
        cache_dir: &Path,
        force_refresh: bool,
    ) -> Result<CampusFetchResult> {
        let week_mon = monday_of_current_week().format("%Y-%m-%d").to_string();
        let cache_path = cache_dir.join(format!("weektimetable-{week_mon}.json"));

        cleanup_old_caches(cache_dir, &cache_path);

        if !force_refresh && cache_path.exists() {
            if let Ok(text) = fs::read_to_string(&cache_path) {
                if let Ok(classes) = serde_json::from_str::<Vec<ScheduledClass>>(&text) {
                    if !classes.is_empty() {
                        return Ok(CampusFetchResult {
                            classes,
                            etag: None,
                            last_modified: None,
                            from_cache: true,
                            cache_error: None,
                        });
                    }
                }
            }
        }

        let mut headers = portal_headers();
        headers.insert(
            ACCEPT,
            HeaderValue::from_static("application/json, text/plain, */*"),
        );
        headers.insert(ACCEPT_ENCODING, HeaderValue::from_static("gzip, deflate"));
        headers.insert("x-refresh", HeaderValue::from_static(""));
        let response = get_with_retry(&self.client, CAMPUS_URL, &headers, &self.retry_policy)
            .map_err(CoreError::from_anyhow)?
            .error_for_status()
            .map_err(|_| CoreError::Network)?;
        let etag = response
            .headers()
            .get("etag")
            .and_then(|value| value.to_str().ok())
            .map(str::to_owned);
        let last_modified = response
            .headers()
            .get("last-modified")
            .and_then(|value| value.to_str().ok())
            .map(str::to_owned);
        let bytes = response.bytes().map_err(|_| CoreError::Network)?;
        let text = decode_campus_payload(&bytes);
        let classes = parse_campus_json(&text)?;
        if classes.is_empty() {
            return Err(CoreError::Parse);
        }

        let cache_error = match serde_json::to_vec(&classes) {
            Ok(bytes) => atomic_write(&cache_path, &bytes)
                .err()
                .map(|_| CoreError::Cache.message().to_owned()),
            Err(_) => Some(CoreError::Parse.message().to_owned()),
        };

        Ok(CampusFetchResult {
            classes,
            etag,
            last_modified,
            from_cache: false,
            cache_error,
        })
    }
}

#[cfg(feature = "snapshot-read")]
fn normalize_snapshot_base_url(value: &str) -> Option<String> {
    let trimmed = value.trim().trim_end_matches('/');
    (!trimmed.is_empty()).then(|| trimmed.to_owned())
}

#[cfg(feature = "snapshot-read")]
fn snapshot_base_url_from_env() -> Option<String> {
    std::env::var(crate::snapshot::SNAPSHOT_BASE_URL_ENV)
        .ok()
        .and_then(|value| normalize_snapshot_base_url(&value))
}

/// Builds the snapshot path's own blocking client: whole-request
/// timeout only (connect + read + body), no other tuning. `None` if the
/// build fails; snapshot HTTP then fails as a transport trip.
#[cfg(feature = "snapshot-read")]
fn build_snapshot_client(timeout: StdDuration) -> Option<Client> {
    Client::builder().timeout(timeout).build().ok()
}

#[cfg(feature = "snapshot-read")]
fn lock_snapshot_breakers(
    breakers: &Mutex<HashMap<String, crate::snapshot::BreakerState>>,
) -> std::sync::MutexGuard<'_, HashMap<String, crate::snapshot::BreakerState>> {
    breakers
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

/// Production SnapshotHttp: the snapshot path's OWN blocking client
/// (built by `build_snapshot_client` with the resolved timeout) and a
/// SINGLE attempt per fetch — no `get_with_retry`, no portal client.
/// The live timetable-print path keeps its client and retry policy
/// byte-for-byte; only snapshot GETs changed. Any reqwest error is a
/// transport trip, classified by the caller (timeouts are split out so
/// the decision line can say `timeout`); a non-200/304 status is
/// returned for classification.
#[cfg(feature = "snapshot-read")]
struct ReqwestSnapshotHttp<'a> {
    client: Option<&'a Client>,
}

#[cfg(feature = "snapshot-read")]
impl crate::snapshot::SnapshotHttp for ReqwestSnapshotHttp<'_> {
    fn get(
        &self,
        url: &str,
        if_none_match: Option<&str>,
        max_body_bytes: usize,
    ) -> std::result::Result<crate::snapshot::HttpResponse, crate::snapshot::SnapshotTransportError>
    {
        use crate::snapshot::SnapshotTransportError;
        let client = self.client.ok_or(SnapshotTransportError::Transport)?;
        let mut headers = portal_headers();
        if let Some(etag) = if_none_match {
            if let Ok(value) = HeaderValue::from_str(etag) {
                headers.insert(reqwest::header::IF_NONE_MATCH, value);
            }
        }
        let response = match client.get(url).headers(headers).send() {
            Ok(response) => response,
            Err(error) if error.is_timeout() => return Err(SnapshotTransportError::Timeout),
            Err(_) => return Err(SnapshotTransportError::Transport),
        };
        let status = response.status().as_u16();
        let etag = response
            .headers()
            .get(reqwest::header::ETAG)
            .and_then(|value| value.to_str().ok())
            .map(str::to_owned);
        if status != 200 && status != 304 {
            return Ok(crate::snapshot::HttpResponse {
                status,
                etag,
                body: Vec::new(),
            });
        }
        if let Some(content_length) = response.content_length() {
            if content_length > max_body_bytes as u64 {
                return Err(SnapshotTransportError::Transport);
            }
        }
        let body = match response.bytes() {
            Ok(bytes) => bytes.to_vec(),
            Err(error) if error.is_timeout() => return Err(SnapshotTransportError::Timeout),
            Err(_) => return Err(SnapshotTransportError::Transport),
        };
        Ok(crate::snapshot::HttpResponse { status, etag, body })
    }
}
fn portal_headers() -> HeaderMap {
    let mut headers = HeaderMap::new();
    headers.insert(USER_AGENT, HeaderValue::from_static(USER_AGENT_VALUE));
    headers.insert(ORIGIN, HeaderValue::from_static(APSPACE_ORIGIN));
    headers.insert(REFERER, HeaderValue::from_static(APSPACE_REFERER));
    headers
}

fn monday_of_current_week() -> NaiveDate {
    let offset = FixedOffset::east_opt(8 * 3600).expect("UTC+8 is a valid fixed offset");
    monday_of_apu_date(Utc::now().with_timezone(&offset).date_naive())
}

fn cleanup_old_caches(cache_dir: &std::path::Path, current_path: &std::path::Path) {
    let Ok(entries) = fs::read_dir(cache_dir) else {
        return;
    };
    let current_name = current_path.file_name().and_then(|name| name.to_str());
    for entry in entries.flatten() {
        let path = entry.path();
        let Some(name) = path.file_name().and_then(|name| name.to_str()) else {
            continue;
        };
        if name.starts_with("weektimetable-")
            && name.ends_with(".json")
            && Some(name) != current_name
        {
            let _ = fs::remove_file(path);
        }
    }
}

fn decode_campus_payload(bytes: &[u8]) -> String {
    use std::io::Read;

    let mut decoder = flate2::read::GzDecoder::new(bytes);
    let mut decompressed = String::new();
    if decoder.read_to_string(&mut decompressed).is_ok()
        && decompressed.trim_start().starts_with('[')
    {
        decompressed
    } else {
        String::from_utf8_lossy(bytes).into_owned()
    }
}

fn parse_campus_json(text: &str) -> Result<Vec<ScheduledClass>> {
    if text.trim_start().starts_with('<') {
        return Err(CoreError::Parse);
    }
    match serde_json::from_str::<Vec<ScheduledClass>>(text) {
        Ok(classes) => {
            // Type-valid records can still be semantically unattributable (blank
            // ROOM / unrecognised DAY): CampusIndex would silently skip them and
            // the room could then read vacant. Fail the whole load closed instead.
            for klass in &classes {
                let room_ok = klass
                    .room
                    .as_deref()
                    .map(str::trim)
                    .is_some_and(|room| !room.is_empty());
                let day_ok = klass
                    .day
                    .as_deref()
                    .is_some_and(|day| crate::campus::parse_weekday(day).is_some());
                if !room_ok || !day_ok {
                    return Err(CoreError::Parse);
                }
            }
            Ok(classes)
        }
        Err(_) => match serde_json::from_str::<Vec<serde_json::Value>>(text) {
            Ok(raw) => raw
                .into_iter()
                .map(|value| salvage_campus_record(&value))
                .collect::<Result<Vec<ScheduledClass>>>(),
            Err(_) => Err(CoreError::Parse),
        },
    }
}

/// Keeps a record that failed strict deserialisation attributable to its room and day,
/// with no usable times, so `CampusIndex` marks that room `Unknown` instead of the
/// record vanishing and the room reading as vacant. A record whose room or day cannot
/// be read as a real campus room/day cannot be attributed at all, so the whole load
/// fails closed with `CoreError::Parse` (the existing Rooms load-error surface).
fn salvage_campus_record(value: &serde_json::Value) -> Result<ScheduledClass> {
    match serde_json::from_value::<ScheduledClass>(value.clone()) {
        Ok(class) => Ok(class),
        Err(_) => {
            let object = value.as_object().ok_or(CoreError::Parse)?;
            let string_field = |key: &str| {
                object
                    .get(key)
                    .and_then(serde_json::Value::as_str)
                    .map(str::to_owned)
            };
            let room = string_field("ROOM")
                .filter(|room| !room.trim().is_empty())
                .ok_or(CoreError::Parse)?;
            let day = string_field("DAY")
                .filter(|day| crate::campus::parse_weekday(day).is_some())
                .ok_or(CoreError::Parse)?;
            Ok(ScheduledClass {
                intake: string_field("INTAKE"),
                modid: string_field("MODID"),
                module_name: string_field("MODULE_NAME"),
                day: Some(day),
                location: string_field("LOCATION"),
                room: Some(room),
                lecturer: string_field("LECTURER").or_else(|| string_field("NAME")),
                // No usable times: CampusIndex treats the unparseable interval as
                // malformed occupancy (Unknown), never as a free room.
                time_from: None,
                time_to: None,
                time_from_iso: None,
                time_to_iso: None,
            })
        }
    }
}

fn get_with_retry(
    client: &Client,
    url: &str,
    headers: &HeaderMap,
    policy: &RetryPolicy,
) -> anyhow::Result<Response> {
    let mut retries = 0;
    loop {
        match client.get(url).headers(headers.clone()).send() {
            Ok(response) if response.status().is_server_error() => {
                if retries >= policy.max_retries {
                    return Ok(response);
                }
                let delay = retry_after(response.headers())
                    .unwrap_or_else(|| policy.base_delay * 2_u32.saturating_pow(retries));
                drop(response);
                thread::sleep(delay);
                retries += 1;
            }
            Ok(response) => return Ok(response),
            Err(error) if retries < policy.max_retries && is_transient_error(&error) => {
                thread::sleep(policy.base_delay * 2_u32.saturating_pow(retries));
                retries += 1;
            }
            Err(error) => return Err(error.into()),
        }
    }
}

fn is_transient_error(error: &reqwest::Error) -> bool {
    error.is_timeout() || error.is_connect()
}

fn retry_after(headers: &HeaderMap) -> Option<StdDuration> {
    headers
        .get(RETRY_AFTER)
        .and_then(|value| value.to_str().ok())
        .and_then(|value| value.parse::<u64>().ok())
        .map(|seconds| StdDuration::from_secs(seconds).min(MAX_RETRY_AFTER))
}

fn get_json_with_retry<T: DeserializeOwned>(
    client: &Client,
    url: &str,
    headers: &HeaderMap,
    policy: &RetryPolicy,
) -> anyhow::Result<T> {
    let response = get_with_retry(client, url, headers, policy)?
        .error_for_status()
        .with_context(|| format!("request {url}"))?;
    response
        .json::<T>()
        .with_context(|| format!("decode JSON response from {url}"))
}

#[derive(Deserialize)]
struct ProfileResponse {
    #[serde(rename = "intakeHistory")]
    intake_history: Option<IntakeHistory>,
    #[serde(rename = "intakeGroup")]
    intake_group: Option<IntakeGroup>,
}

#[derive(Deserialize)]
struct IntakeHistory {
    #[serde(default)]
    data: Vec<String>,
}

#[derive(Deserialize)]
struct IntakeGroup {
    #[serde(default)]
    data: Option<String>,
}

/// Parses timetable-print HTML into normalized class rows.
pub fn parse_timetable_html(html: &str) -> Result<Vec<ClassRow>> {
    let lowercase = html.to_ascii_lowercase();
    if lowercase.contains("no available information") {
        return Ok(Vec::new());
    }
    if !lowercase.contains("<table") {
        return Err(CoreError::Parse);
    }
    let has_expected_header = ["date", "time", "lecturer"]
        .iter()
        .all(|keyword| lowercase.contains(keyword))
        && (lowercase.contains("classroom") || lowercase.contains("room"));
    if !has_expected_header {
        return Err(CoreError::Parse);
    }

    let mut rows = Vec::new();
    let mut rest = html;

    while let Some(tr_start) = rest.find("<tr") {
        rest = &rest[tr_start..];
        let tr_end = match rest.find("</tr>") {
            Some(end) => end,
            None => break,
        };
        let tr_content = &rest[..tr_end];
        rest = &rest[tr_end + 5..];

        let mut cells = Vec::new();
        let mut td_rest = tr_content;
        while let Some(td_start) = td_rest.find("<td") {
            td_rest = &td_rest[td_start..];
            if let Some(gt) = td_rest.find('>') {
                td_rest = &td_rest[gt + 1..];
                if let Some(td_end) = td_rest.find("</td>") {
                    let raw = &td_rest[..td_end];
                    let mut clean = String::new();
                    let mut in_tag = false;
                    for character in raw.chars() {
                        match character {
                            '<' => in_tag = true,
                            '>' => in_tag = false,
                            _ if !in_tag => clean.push(character),
                            _ => {}
                        }
                    }
                    cells.push(
                        clean
                            .replace("&amp;", "&")
                            .replace("&nbsp;", " ")
                            .replace('\n', " ")
                            .trim()
                            .to_string(),
                    );
                    td_rest = &td_rest[td_end + 5..];
                } else {
                    break;
                }
            } else {
                break;
            }
        }

        if cells.len() == 6 {
            let date_raw = &cells[0];
            let time_raw = &cells[1];
            if date_raw.to_uppercase().contains("DATE") || time_raw.to_uppercase().contains("TIME")
            {
                continue;
            }
            let weekday = if date_raw.contains("Mon") {
                "Mon"
            } else if date_raw.contains("Tue") {
                "Tue"
            } else if date_raw.contains("Wed") {
                "Wed"
            } else if date_raw.contains("Thu") {
                "Thu"
            } else if date_raw.contains("Fri") {
                "Fri"
            } else if date_raw.contains("Sat") {
                "Sat"
            } else if date_raw.contains("Sun") {
                "Sun"
            } else {
                "???"
            };
            rows.push(ClassRow {
                date: cells[0].clone(),
                time: cells[1].clone(),
                room: cells[2].clone(),
                loc: cells[3].clone(),
                module: cells[4].clone(),
                lecturer: cells[5].clone(),
                weekday: weekday.into(),
            });
        }
    }
    Ok(rows)
}

#[cfg(test)]
mod tests {
    use super::{get_json_with_retry, monday_of_current_week, PortalClient, RetryPolicy};
    use apu_core::portal::ScheduledClass;
    use reqwest::blocking::Client;
    use std::{
        fs,
        io::{Read, Write},
        net::TcpListener,
        sync::{
            atomic::{AtomicUsize, Ordering},
            Arc,
        },
        thread::{self, JoinHandle},
        time::{Duration, SystemTime, UNIX_EPOCH},
    };

    struct TestDir(std::path::PathBuf);

    impl TestDir {
        fn new() -> Self {
            static NEXT: AtomicUsize = AtomicUsize::new(0);
            let nonce = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .expect("system clock is after the Unix epoch")
                .as_nanos();
            let sequence = NEXT.fetch_add(1, Ordering::Relaxed);
            let path = std::env::temp_dir().join(format!(
                "apu-portal-campus-test-{}-{nonce}-{sequence}",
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

    fn spawn_server(
        responses: Vec<(u16, &'static str)>,
    ) -> (String, Arc<AtomicUsize>, JoinHandle<()>) {
        let listener = TcpListener::bind("127.0.0.1:0").expect("bind synthetic server");
        let address = listener.local_addr().expect("server address");
        let count = Arc::new(AtomicUsize::new(0));
        let server_count = Arc::clone(&count);
        let handle = thread::spawn(move || {
            for (status, body) in responses {
                let (mut stream, _) = listener.accept().expect("accept request");
                server_count.fetch_add(1, Ordering::SeqCst);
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
        (format!("http://{address}"), count, handle)
    }

    fn fast_policy() -> RetryPolicy {
        RetryPolicy {
            max_retries: 2,
            base_delay: Duration::ZERO,
        }
    }

    #[test]
    fn non_2xx_with_valid_json_is_an_error() {
        let (url, count, handle) = spawn_server(vec![(400, "[]")]);
        let client = Client::new();
        let result = get_json_with_retry::<Vec<serde_json::Value>>(
            &client,
            &url,
            &Default::default(),
            &fast_policy(),
        );
        assert!(result.is_err());
        assert_eq!(count.load(Ordering::SeqCst), 1);
        handle.join().expect("server thread");
    }

    #[test]
    fn empty_exam_array_is_valid_empty_data() {
        let (url, count, handle) = spawn_server(vec![(200, "[]")]);
        let client = Client::new();
        let result = get_json_with_retry::<Vec<serde_json::Value>>(
            &client,
            &url,
            &Default::default(),
            &fast_policy(),
        );
        assert_eq!(
            result.expect("empty array is valid"),
            Vec::<serde_json::Value>::new()
        );
        assert_eq!(count.load(Ordering::SeqCst), 1);
        handle.join().expect("server thread");
    }

    #[test]
    fn transient_503_then_200_succeeds_within_retry_bound() {
        let (url, count, handle) = spawn_server(vec![(503, "{}"), (200, "[]")]);
        let client = Client::new();
        let result = get_json_with_retry::<Vec<serde_json::Value>>(
            &client,
            &url,
            &Default::default(),
            &fast_policy(),
        );
        assert!(result.is_ok());
        assert_eq!(count.load(Ordering::SeqCst), 2);
        handle.join().expect("server thread");
    }

    #[test]
    fn permanent_404_is_not_retried() {
        let (url, count, handle) = spawn_server(vec![(404, "[]")]);
        let client = Client::new();
        let result = get_json_with_retry::<Vec<serde_json::Value>>(
            &client,
            &url,
            &Default::default(),
            &fast_policy(),
        );
        assert!(result.is_err());
        assert_eq!(count.load(Ordering::SeqCst), 1);
        handle.join().expect("server thread");
    }

    #[test]
    fn retry_after_is_capped_to_avoid_stalling_the_worker() {
        let mut headers = reqwest::header::HeaderMap::new();
        headers.insert(
            reqwest::header::RETRY_AFTER,
            "999999".parse().expect("valid header value"),
        );

        assert_eq!(super::retry_after(&headers), Some(Duration::from_secs(5)));
    }

    #[test]
    fn html_error_page_is_not_an_empty_timetable() {
        assert!(super::parse_timetable_html("<html><body>upstream error</body></html>").is_err());
    }

    #[test]
    fn no_available_information_is_a_valid_empty_timetable() {
        let html = "<html><body><p>No available information</p></body></html>";
        assert_eq!(
            super::parse_timetable_html(html).expect("legitimate empty week"),
            Vec::<super::ClassRow>::new()
        );
    }

    #[test]
    fn valid_empty_timetable_table_is_ok() {
        let html = concat!(
            "<table>",
            "<tr><td>DATE</td><td>TIME</td><td>CLASSROOM</td><td>LOCATION</td><td>MODULE</td><td>LECTURER</td></tr>",
            "</table>",
        );

        assert_eq!(
            super::parse_timetable_html(html).expect("valid empty timetable"),
            Vec::<super::ClassRow>::new()
        );
    }

    #[test]
    fn changed_table_without_expected_header_is_an_error() {
        let html = concat!(
            "<table>",
            "<tr><td>alpha</td><td>beta</td><td>gamma</td><td>delta</td><td>epsilon</td><td>zeta</td></tr>",
            "</table>",
        );

        assert!(super::parse_timetable_html(html).is_err());
    }

    #[test]
    fn campus_xml_error_does_not_expose_upstream_body() {
        let error =
            super::parse_campus_json("<Error><Message>synthetic-private-detail</Message></Error>")
                .expect_err("XML must remain an error");

        assert!(!error.to_string().contains("synthetic-private-detail"));
    }

    #[test]
    fn campus_numeric_time_record_is_preserved_as_unknown_not_dropped() {
        let payload = r#"[
            {"ROOM":"E-05-01","DAY":"MON","TIME_FROM":"09:00 AM","TIME_TO":"10:00 AM","MODULE_NAME":"Good"},
            {"ROOM":"E-05-02","DAY":"MON","TIME_FROM":900,"TIME_TO":"11:00 AM","MODULE_NAME":"Bad"}
        ]"#;

        let classes = super::parse_campus_json(payload).expect("salvageable payload");

        assert_eq!(classes.len(), 2);
        let bad = classes
            .iter()
            .find(|record| record.room.as_deref() == Some("E-05-02"))
            .expect("malformed record must be preserved");
        assert_eq!(bad.day.as_deref(), Some("MON"));

        let mut index = crate::campus::CampusIndex::build(&classes);
        let results = index.availabilities(
            chrono::Weekday::Mon,
            540,
            crate::campus::BlockFilter::All,
            crate::campus::DurationFilter::All,
            "",
        );
        let room = results
            .iter()
            .find(|result| result.room == "E-05-02")
            .expect("malformed room must still appear");
        assert!(matches!(room.status, crate::campus::RoomStatus::Unknown));
        let good = results
            .iter()
            .find(|result| result.room == "E-05-01")
            .expect("good room must appear");
        assert!(!matches!(good.status, crate::campus::RoomStatus::Unknown));
    }

    #[test]
    fn campus_record_without_attributable_room_or_day_fails_closed() {
        assert!(
            super::parse_campus_json(r#"[{"ROOM":505,"DAY":"MON","TIME_FROM":"09:00 AM"}]"#)
                .is_err()
        );
        assert!(
            super::parse_campus_json(r#"[{"ROOM":"E-05-02","DAY":1,"TIME_FROM":"09:00 AM"}]"#)
                .is_err()
        );
        assert!(super::parse_campus_json(r#"["oops"]"#).is_err());
        // Type-valid but semantically unattributable records also fail closed:
        // CampusIndex would silently skip them and the room could read vacant.
        assert!(super::parse_campus_json(
            r#"[{"ROOM":"E-05-02","DAY":"FUNDAY","TIME_FROM":"09:00 AM","TIME_TO":"10:00 AM"}]"#
        )
        .is_err());
        assert!(super::parse_campus_json(
            r#"[{"ROOM":"","DAY":"MON","TIME_FROM":"09:00 AM","TIME_TO":"10:00 AM"}]"#
        )
        .is_err());
        assert!(super::parse_campus_json(
            r#"[{"ROOM":"E-05-02","TIME_FROM":"09:00 AM","TIME_TO":"10:00 AM"}]"#
        )
        .is_err());
    }

    #[test]
    fn campus_schedule_in_uses_only_the_injected_cache_directory() {
        let dir = TestDir::new();
        let current_name = format!(
            "weektimetable-{}.json",
            monday_of_current_week().format("%Y-%m-%d")
        );
        let classes = vec![ScheduledClass {
            intake: None,
            modid: Some("TEST".into()),
            module_name: Some("Test Module".into()),
            day: Some("MON".into()),
            location: Some("APU".into()),
            room: Some("E-05-01".into()),
            lecturer: Some("Synthetic Lecturer".into()),
            time_from: Some("09:00 AM".into()),
            time_to: Some("10:00 AM".into()),
            time_from_iso: None,
            time_to_iso: None,
        }];
        fs::write(
            dir.0.join(&current_name),
            serde_json::to_vec(&classes).expect("serialize campus cache"),
        )
        .expect("write current campus cache");
        fs::write(dir.0.join("weektimetable-2000-01-03.json"), b"[]")
            .expect("write old campus cache");
        let client = PortalClient::new().expect("portal client");

        let result = client
            .campus_schedule_in(&dir.0, false)
            .expect("cached campus schedule");

        assert_eq!(result.classes.len(), 1);
        assert_eq!(result.classes[0].room.as_deref(), Some("E-05-01"));
        assert_eq!(
            result.classes[0].module_name.as_deref(),
            Some("Test Module")
        );
        assert!(result.from_cache);
        assert!(dir.0.join(current_name).exists());
        assert!(!dir.0.join("weektimetable-2000-01-03.json").exists());
    }

    #[test]
    fn campus_cache_week_uses_injected_apu_date() {
        let monday = chrono::NaiveDate::from_ymd_opt(2026, 11, 23).expect("valid Monday");
        let sunday = chrono::NaiveDate::from_ymd_opt(2026, 11, 29).expect("valid Sunday");

        assert_eq!(super::monday_of_apu_date(monday), monday);
        assert_eq!(super::monday_of_apu_date(sunday), monday);
    }

    #[test]
    fn client_construction_does_not_disable_tls_verification() {
        let source = include_str!("portal.rs");
        let forbidden = ["danger_accept", "_invalid_certs"].concat();
        assert!(!source.contains(&forbidden));
    }
}
