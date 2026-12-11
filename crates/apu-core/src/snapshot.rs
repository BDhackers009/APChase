//! Client-side reader for immutable per-(intake, group, week) timetable
//! snapshot objects published by the `apu-snapshot` producer crate.
//!
//! Everything in this module is behind the `snapshot-read` cargo feature
//! (default OFF). The reader fails open to the live path in exactly one
//! way: ANY failure (missing object, bad status, oversized or malformed
//! body, schema/version/week/hash mismatch, transport error) yields
//! `None`, and the caller silently falls back to the existing
//! timetable-print path. Snapshot data is only ever used after the full
//! acceptance validation in `fetch_snapshot_classes` passes.

use crate::{cache::CacheStore, config::atomic_write, portal::ClassRow};
use chrono::{Datelike, Duration, NaiveDate};
use serde::Deserialize;
use sha2::{Digest, Sha256};
use std::{
    collections::HashMap,
    fs,
    path::PathBuf,
    sync::Mutex,
    time::{Duration as StdDuration, Instant},
};

/// Environment variable naming the snapshot bucket base URL. Read ONCE at
/// `PortalClient` construction (see `portal.rs`); absent or empty disables
/// snapshot reads even when the feature is compiled in.
pub(crate) const SNAPSHOT_BASE_URL_ENV: &str = "APU_SNAPSHOT_BASE_URL";

/// Hard body-size bounds (acceptance rule R7). Bodies larger than this are
/// rejected before parsing.
pub(crate) const MAX_POINTER_BYTES: usize = 64 * 1024;
pub(crate) const MAX_SLICE_BYTES: usize = 512 * 1024;

/// Default in-memory pointer TTL. Within the TTL a cached pointer is reused
/// without any HTTP request; after it, the pointer is revalidated with
/// `If-None-Match` (304 reuses the cached pointer and refreshes the instant).
pub(crate) const DEFAULT_POINTER_TTL: StdDuration = StdDuration::from_secs(180);

pub(crate) fn sha256_hex(data: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(data);
    format!("{:x}", hasher.finalize())
}

/// Parses a strict `YYYY-MM-DD` date (mirrors the producer's
/// `parse_strict_date`): exactly ten ASCII characters, dashes at positions
/// 4 and 7, digits elsewhere, denoting a real calendar date.
pub(crate) fn parse_strict_date(value: &str) -> Option<NaiveDate> {
    let bytes = value.as_bytes();
    let well_formed = value.len() == 10
        && value.is_ascii()
        && bytes[4] == b'-'
        && bytes[7] == b'-'
        && bytes
            .iter()
            .enumerate()
            .all(|(index, byte)| index == 4 || index == 7 || byte.is_ascii_digit());
    if !well_formed {
        return None;
    }
    NaiveDate::parse_from_str(value, "%Y-%m-%d").ok()
}

/// Monday of the week containing `date` (mirrors the producer's `monday_of`).
pub(crate) fn monday_of(date: NaiveDate) -> NaiveDate {
    date - Duration::days(date.weekday().num_days_from_monday() as i64)
}

// --- Slug construction -----------------------------------------------------
// NOTE: duplicated from the `apu-snapshot` producer crate
// (`escape_slug_component` / `intake_slug` / `group_slug`). The algorithm is
// copied, not shared, because apu-core must not depend on the producer
// binary crate. Keep in sync with the producer: escape `_` -> `__` first,
// then any character outside [A-Za-z0-9._-] -> `_`; intake slugs append
// `-` plus the first 12 hex chars of sha256(intake).

/// Escapes one slug component: `_` becomes `__`, then any character outside
/// `[A-Za-z0-9._-]` becomes `_`.
pub(crate) fn escape_slug_component(value: &str) -> String {
    let mut escaped = String::with_capacity(value.len());
    for character in value.chars() {
        match character {
            '_' => escaped.push_str("__"),
            'A'..='Z' | 'a'..='z' | '0'..='9' | '.' | '-' => escaped.push(character),
            _ => escaped.push('_'),
        }
    }
    escaped
}

/// Intake slug: escaped intake plus `-` and the first 12 hex characters of
/// `sha256(intake)`.
pub(crate) fn intake_slug(intake: &str) -> String {
    format!(
        "{}-{}",
        escape_slug_component(intake),
        &sha256_hex(intake.as_bytes())[..12]
    )
}

/// Group slug: the same escaping without a hash suffix.
pub(crate) fn group_slug(group: &str) -> String {
    escape_slug_component(group)
}

/// `pointers/{intake_slug}/{group_slug}/latest.json` under `base`.
pub(crate) fn pointer_url(base: &str, intake: &str, group: &str) -> String {
    format!(
        "{}/pointers/{}/{}/latest.json",
        base.trim_end_matches('/'),
        intake_slug(intake),
        group_slug(group)
    )
}

/// `slices/{intake_slug}/{group_slug}/{week_start}/{hash}.json` under `base`.
/// `week_start` and `hash` always come from the validated pointer, never
/// from a client-constructed hash.
pub(crate) fn slice_url(
    base: &str,
    intake: &str,
    group: &str,
    week_start: &str,
    hash: &str,
) -> String {
    format!(
        "{}/slices/{}/{}/{}/{}.json",
        base.trim_end_matches('/'),
        intake_slug(intake),
        group_slug(group),
        week_start,
        hash
    )
}

// --- Wire schema -----------------------------------------------------------
// Field names mirror the producer's JSON exactly (snake_case). Fields that
// the client does not consume (`generated_at`, `row_count`, and the extra
// slice-row fields) are mirrored for schema fidelity only.

/// The `latest.json` pointer document for one (intake, group).
#[derive(Clone, Debug, PartialEq, Eq, Deserialize)]
#[allow(dead_code)]
pub(crate) struct PointerDoc {
    pub(crate) schema_version: u32,
    pub(crate) intake: String,
    pub(crate) group: String,
    pub(crate) week_start: String,
    pub(crate) week_end: String,
    pub(crate) generated_at: String,
    pub(crate) hash: String,
    pub(crate) row_count: usize,
}

/// One row of a slice document.
#[derive(Clone, Debug, PartialEq, Eq, Deserialize)]
#[allow(dead_code)]
pub(crate) struct SliceRow {
    pub(crate) date: String,
    pub(crate) start: String,
    pub(crate) end: String,
    pub(crate) modid: String,
    pub(crate) module_name: String,
    pub(crate) room: String,
    pub(crate) location: String,
    pub(crate) lecturer_name: String,
    pub(crate) lectid: String,
    pub(crate) class_code: String,
    pub(crate) color: String,
}

/// The deterministic slice document stored at a content-addressed key.
#[derive(Clone, Debug, PartialEq, Eq, Deserialize)]
#[allow(dead_code)]
pub(crate) struct SliceDoc {
    pub(crate) schema_version: u32,
    pub(crate) intake: String,
    pub(crate) group: String,
    pub(crate) week_start: String,
    pub(crate) week_end: String,
    pub(crate) rows: Vec<SliceRow>,
}

// --- Acceptance validation (pure functions) --------------------------------

fn is_lowercase_hex_hash(value: &str) -> bool {
    value.len() == 64
        && value
            .bytes()
            .all(|byte| byte.is_ascii_digit() || (b'a'..=b'f').contains(&byte))
}

/// Identity-level pointer checks that do not depend on the requested week:
/// schema version 1 (R1), exact intake/group match (R2), well-formed
/// lowercase hex hash, and parseable week bounds. Returns the parsed week.
fn pointer_identity_week(
    pointer: &PointerDoc,
    intake: &str,
    group: &str,
) -> Option<(NaiveDate, NaiveDate)> {
    if pointer.schema_version != 1 || pointer.intake != intake || pointer.group != group {
        return None;
    }
    if !is_lowercase_hex_hash(&pointer.hash) {
        return None;
    }
    let week_start = parse_strict_date(&pointer.week_start)?;
    let week_end = parse_strict_date(&pointer.week_end)?;
    Some((week_start, week_end))
}

/// Full pointer validation (R1-R3 plus hash shape). Returns the pointer
/// week `(week_start, week_end)` when the pointer covers `requested_monday`.
pub(crate) fn validate_pointer(
    pointer: &PointerDoc,
    intake: &str,
    group: &str,
    requested_monday: NaiveDate,
) -> Option<(NaiveDate, NaiveDate)> {
    let week = pointer_identity_week(pointer, intake, group)?;
    (week.0 <= requested_monday && requested_monday <= week.1).then_some(week)
}

/// Slice validation and row mapping (R5, R6). The slice's own week fields
/// must equal the pointer's (already parsed) week, and every row date must
/// parse strictly and fall inside that week. Rows are mapped onto
/// `ClassRow` in the exact formats the timetable-print HTML parser
/// produces: date `"%a, %d-%b-%Y"`, time `"{start} - {end}"`, weekday the
/// 3-letter English abbreviation (`Mon`..`Sun`, title case as in
/// `parse_timetable_html`).
pub(crate) fn validated_slice_classes(
    slice: &SliceDoc,
    pointer_week: (NaiveDate, NaiveDate),
    intake: &str,
    group: &str,
) -> Option<Vec<ClassRow>> {
    if slice.schema_version != 1 || slice.intake != intake || slice.group != group {
        return None;
    }
    if parse_strict_date(&slice.week_start)? != pointer_week.0
        || parse_strict_date(&slice.week_end)? != pointer_week.1
    {
        return None;
    }
    let mut classes = Vec::with_capacity(slice.rows.len());
    for row in &slice.rows {
        let date = parse_strict_date(&row.date)?;
        if date < pointer_week.0 || date > pointer_week.1 {
            return None;
        }
        classes.push(ClassRow {
            date: date.format("%a, %d-%b-%Y").to_string(),
            time: format!("{} - {}", row.start, row.end),
            room: row.room.clone(),
            loc: row.location.clone(),
            module: row.modid.clone(),
            lecturer: row.lecturer_name.clone(),
            weekday: date.format("%a").to_string(),
        });
    }
    Some(classes)
}

// --- HTTP seam -------------------------------------------------------------

/// One HTTP GET result from the snapshot HTTP seam. `None` from
/// `SnapshotHttp::get` means transport failure (any error); the caller
/// treats both as a silent fallback signal.
pub(crate) struct HttpResponse {
    pub(crate) status: u16,
    pub(crate) etag: Option<String>,
    pub(crate) body: Vec<u8>,
}

/// Minimal GET surface the snapshot reader needs. Production code backs
/// this with the portal's existing blocking reqwest client and retry
/// policy; tests fake it without any network.
pub(crate) trait SnapshotHttp {
    /// GET `url`, sending `If-None-Match: <etag>` when given. Bodies larger
    /// than `max_body_bytes` must not be returned as a 200 body.
    fn get(
        &self,
        url: &str,
        if_none_match: Option<&str>,
        max_body_bytes: usize,
    ) -> Option<HttpResponse>;
}

// --- Slice disk-cache seam -------------------------------------------------

/// Raw slice-byte cache keyed by content hash. Implementations store the
/// exact slice bytes; the reader re-verifies `sha256(bytes) == hash`
/// before trusting cached bytes.
pub(crate) trait SliceCache {
    fn get(&self, hash: &str) -> Option<Vec<u8>>;
    fn put(&self, hash: &str, bytes: &[u8]);
}

/// `SliceCache` rooted at a `CacheStore` directory: slices live at
/// `snapshots/{hash}.json` (see `CacheStore::snapshot_slice_path`) and are
/// written with the existing atomic write helper. Retention is indefinite,
/// alongside the week timetable cache.
pub(crate) struct DiskSliceCache {
    store: CacheStore,
}

impl DiskSliceCache {
    pub(crate) fn new(cache_dir: PathBuf) -> Self {
        Self {
            store: CacheStore::new(cache_dir),
        }
    }
}

impl SliceCache for DiskSliceCache {
    fn get(&self, hash: &str) -> Option<Vec<u8>> {
        fs::read(self.store.snapshot_slice_path(hash)).ok()
    }

    fn put(&self, hash: &str, bytes: &[u8]) {
        // Best-effort: a cache-write failure never fails the read; the next
        // call simply refetches the (immutable) slice.
        let _ = atomic_write(&self.store.snapshot_slice_path(hash), bytes);
    }
}

// --- Pointer memory cache --------------------------------------------------

/// One cached pointer: when it was fetched, the ETag it arrived with, and
/// the pointer document itself (already identity-validated).
pub(crate) struct PointerCacheEntry {
    pub(crate) fetched_at: Instant,
    pub(crate) etag: Option<String>,
    pub(crate) pointer: PointerDoc,
}

fn lock_pointer_cache(
    cache: &Mutex<HashMap<(String, String), PointerCacheEntry>>,
) -> std::sync::MutexGuard<'_, HashMap<(String, String), PointerCacheEntry>> {
    cache
        .lock()
        .unwrap_or_else(|poisoned| poisoned.into_inner())
}

// --- Fetch pipeline --------------------------------------------------------

/// Resolves the pointer for (intake, group), honouring the in-memory TTL:
/// a fresh entry is reused with no HTTP request; a stale entry is
/// revalidated with `If-None-Match` (304 refreshes the instant and reuses
/// the entry; 200 replaces it). Only identity-valid pointers (schema,
/// intake/group, hash shape, parseable weeks) are cached; week coverage
/// for the requested Monday is checked by the caller on every call.
/// Returns `None` on any failure (wrong status, oversized/empty/malformed
/// body, transport error), which the caller turns into a live fallback.
fn fetch_pointer(
    http: &dyn SnapshotHttp,
    base_url: &str,
    pointer_cache: &Mutex<HashMap<(String, String), PointerCacheEntry>>,
    pointer_ttl: StdDuration,
    intake: &str,
    group: &str,
) -> Option<PointerDoc> {
    let key = (intake.to_owned(), group.to_owned());
    let cached = {
        let guard = lock_pointer_cache(pointer_cache);
        guard.get(&key).map(|entry| PointerCacheEntry {
            fetched_at: entry.fetched_at,
            etag: entry.etag.clone(),
            pointer: entry.pointer.clone(),
        })
    };
    if let Some(entry) = &cached {
        if entry.fetched_at.elapsed() < pointer_ttl {
            return Some(entry.pointer.clone());
        }
    }

    let if_none_match = cached.as_ref().and_then(|entry| entry.etag.as_deref());
    let url = pointer_url(base_url, intake, group);
    let response = http.get(&url, if_none_match, MAX_POINTER_BYTES)?;

    match response.status {
        200 => {
            if response.body.is_empty() || response.body.len() > MAX_POINTER_BYTES {
                return None;
            }
            let pointer: PointerDoc = serde_json::from_slice(&response.body).ok()?;
            pointer_identity_week(&pointer, intake, group)?;
            let entry = PointerCacheEntry {
                fetched_at: Instant::now(),
                etag: response.etag.clone(),
                pointer: pointer.clone(),
            };
            lock_pointer_cache(pointer_cache).insert(key, entry);
            Some(pointer)
        }
        304 => {
            let entry = cached?;
            let refreshed = PointerCacheEntry {
                fetched_at: Instant::now(),
                etag: response.etag.or_else(|| entry.etag.clone()),
                pointer: entry.pointer.clone(),
            };
            let pointer = refreshed.pointer.clone();
            lock_pointer_cache(pointer_cache).insert(key, refreshed);
            Some(pointer)
        }
        // 404/429/other 4xx and exhausted 5xx: fallback signal, no retry
        // beyond the shared retry policy already applied by the HTTP seam.
        _ => None,
    }
}

/// Slice bytes pass the size bounds (R7) and hash check (R4) exactly when
/// `sha256(bytes)` equals the pointer hash (lowercase hex compare).
fn slice_bytes_trusted(bytes: &[u8], pointer_hash: &str) -> bool {
    !bytes.is_empty() && bytes.len() <= MAX_SLICE_BYTES && sha256_hex(bytes) == pointer_hash
}

/// Tries to read the timetable for (intake, group, requested week Monday)
/// from the snapshot bucket. Returns the mapped classes only when EVERY
/// acceptance rule holds (R1 schema, R2/R6 identity, R3 week coverage,
/// R4 hash, R5 slice schema/week/row dates, R7 size bounds and HTTP 200);
/// any failure returns `None` and the caller MUST fall back to the live
/// timetable-print path silently.
/// Parameters for one snapshot read attempt.
pub(crate) struct SnapshotFetch<'a> {
    pub(crate) http: &'a dyn SnapshotHttp,
    pub(crate) base_url: &'a str,
    pub(crate) slice_cache: &'a dyn SliceCache,
    pub(crate) pointer_cache: &'a Mutex<HashMap<(String, String), PointerCacheEntry>>,
    pub(crate) pointer_ttl: StdDuration,
    pub(crate) intake: &'a str,
    pub(crate) group: &'a str,
    pub(crate) requested_monday: NaiveDate,
}

pub(crate) fn fetch_snapshot_classes(request: SnapshotFetch<'_>) -> Option<Vec<ClassRow>> {
    let SnapshotFetch {
        http,
        base_url,
        slice_cache,
        pointer_cache,
        pointer_ttl,
        intake,
        group,
        requested_monday,
    } = request;
    let base = base_url.trim_end_matches('/');
    if base.is_empty() {
        return None;
    }

    let pointer = fetch_pointer(http, base, pointer_cache, pointer_ttl, intake, group)?;
    let pointer_week = validate_pointer(&pointer, intake, group, requested_monday)?;

    // Slice bytes: disk cache first (re-validated against the hash before
    // use), otherwise fetch the pointer-addressed URL. A cache miss or a
    // cache entry whose bytes no longer hash to its name refetches.
    let slice_bytes = match slice_cache.get(&pointer.hash) {
        Some(bytes) if slice_bytes_trusted(&bytes, &pointer.hash) => bytes,
        _ => {
            let url = slice_url(base, intake, group, &pointer.week_start, &pointer.hash);
            let response = http.get(&url, None, MAX_SLICE_BYTES)?;
            if response.status != 200 || !slice_bytes_trusted(&response.body, &pointer.hash) {
                return None;
            }
            slice_cache.put(&pointer.hash, &response.body);
            response.body
        }
    };

    let slice: SliceDoc = serde_json::from_slice(&slice_bytes).ok()?;
    validated_slice_classes(&slice, pointer_week, intake, group)
}

#[cfg(test)]
mod tests {
    use super::{
        fetch_snapshot_classes, group_slug, intake_slug, monday_of, parse_strict_date, sha256_hex,
        validate_pointer, DiskSliceCache, HttpResponse, PointerCacheEntry, PointerDoc, SliceCache,
        SliceDoc, SnapshotFetch, SnapshotHttp, MAX_SLICE_BYTES,
    };
    use crate::portal::{ClassRow, PortalClient};
    use chrono::NaiveDate;
    use reqwest::blocking::Client;
    use serde_json::{json, Value};
    use std::{
        collections::HashMap,
        fs,
        io::{Read, Write},
        net::TcpListener,
        path::PathBuf,
        sync::{
            atomic::{AtomicBool, AtomicUsize, Ordering},
            Arc, Mutex,
        },
        thread::{self, JoinHandle},
        time::{Duration, Instant, SystemTime, UNIX_EPOCH},
    };

    const INTAKE: &str = "AFCF2509BA";
    const GROUP: &str = "G1";
    const WEEK_START: &str = "2026-12-07";
    const WEEK_END: &str = "2026-12-13";
    const WEEK: &str = "2026-12-07";
    const ETAG: &str = "\"snapshot-test-etag\"";

    const LIVE_HTML: &str = concat!(
        "<table>",
        "<tr><td>DATE</td><td>TIME</td><td>CLASSROOM</td><td>LOCATION</td><td>MODULE</td><td>LECTURER</td></tr>",
        "<tr><td>Mon, 07-Dec-2026</td><td>11:00 - 12:00</td><td>L-99-99</td><td>APU</td><td>LIVE101</td><td>Live Lecturer</td></tr>",
        "</table>",
    );

    fn expected_snapshot_class() -> ClassRow {
        ClassRow {
            date: "Mon, 07-Dec-2026".into(),
            time: "09:00 - 10:00".into(),
            room: "E-05-01".into(),
            loc: "APU".into(),
            module: "TEST101".into(),
            lecturer: "Synthetic Lecturer".into(),
            weekday: "Mon".into(),
        }
    }

    fn expected_live_class() -> ClassRow {
        ClassRow {
            date: "Mon, 07-Dec-2026".into(),
            time: "11:00 - 12:00".into(),
            room: "L-99-99".into(),
            loc: "APU".into(),
            module: "LIVE101".into(),
            lecturer: "Live Lecturer".into(),
            weekday: "Mon".into(),
        }
    }

    fn sample_row() -> Value {
        json!({
            "date": "2026-12-07",
            "start": "09:00",
            "end": "10:00",
            "modid": "TEST101",
            "module_name": "Synthetic Module",
            "room": "E-05-01",
            "location": "APU",
            "lecturer_name": "Synthetic Lecturer",
            "lectid": "",
            "class_code": "",
            "color": ""
        })
    }

    fn slice_value(rows: Value) -> Value {
        json!({
            "schema_version": 1,
            "intake": INTAKE,
            "group": GROUP,
            "week_start": WEEK_START,
            "week_end": WEEK_END,
            "rows": rows
        })
    }

    fn slice_bytes() -> Vec<u8> {
        serde_json::to_vec(&slice_value(json!([sample_row()]))).expect("serialize slice")
    }

    fn pointer_value(hash: &str) -> Value {
        json!({
            "schema_version": 1,
            "intake": INTAKE,
            "group": GROUP,
            "week_start": WEEK_START,
            "week_end": WEEK_END,
            "generated_at": "2026-12-11T00:00:00Z",
            "hash": hash,
            "row_count": 1
        })
    }

    fn pointer_bytes(hash: &str) -> Vec<u8> {
        serde_json::to_vec(&pointer_value(hash)).expect("serialize pointer")
    }

    fn monday() -> NaiveDate {
        NaiveDate::from_ymd_opt(2026, 12, 7).expect("valid date")
    }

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
                "apu-core-snapshot-test-{}-{nonce}-{sequence}",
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

    struct RouteConfig {
        pointer_status: u16,
        pointer_body: Vec<u8>,
        pointer_etag: Option<String>,
        pointer_delay: Duration,
        slice_status: u16,
        slice_body: Vec<u8>,
        live_body: String,
    }

    #[derive(Default)]
    struct ServerCounts {
        pointer: AtomicUsize,
        slice: AtomicUsize,
        live: AtomicUsize,
        last_if_none_match: Mutex<Option<String>>,
    }

    struct TestServer {
        url: String,
        counts: Arc<ServerCounts>,
        stop: Arc<AtomicBool>,
        handle: Option<JoinHandle<()>>,
    }

    impl TestServer {
        fn spawn(config: RouteConfig) -> Self {
            let listener = TcpListener::bind("127.0.0.1:0").expect("bind synthetic server");
            listener
                .set_nonblocking(true)
                .expect("nonblocking listener");
            let address = listener.local_addr().expect("server address");
            let counts = Arc::new(ServerCounts::default());
            let stop = Arc::new(AtomicBool::new(false));
            let config = Arc::new(config);
            let server_counts = Arc::clone(&counts);
            let server_stop = Arc::clone(&stop);
            let handle = thread::spawn(move || loop {
                if server_stop.load(Ordering::SeqCst) {
                    break;
                }
                match listener.accept() {
                    Ok((stream, _)) => {
                        let handler_counts = Arc::clone(&server_counts);
                        let handler_config = Arc::clone(&config);
                        thread::spawn(move || {
                            handle_connection(stream, handler_config, handler_counts);
                        });
                    }
                    Err(error) if error.kind() == std::io::ErrorKind::WouldBlock => {
                        thread::sleep(Duration::from_millis(2));
                    }
                    Err(_) => break,
                }
            });
            Self {
                url: format!("http://{address}"),
                counts,
                stop,
                handle: Some(handle),
            }
        }

        fn finish(mut self) {
            self.stop.store(true, Ordering::SeqCst);
            if let Some(handle) = self.handle.take() {
                let _ = handle.join();
            }
        }
    }

    fn handle_connection(
        mut stream: std::net::TcpStream,
        config: Arc<RouteConfig>,
        counts: Arc<ServerCounts>,
    ) {
        // Accepted sockets can inherit the listener's non-blocking mode
        // (observed on Windows): force blocking reads and retry on
        // WouldBlock instead of treating a not-yet-sent request as empty.
        let _ = stream.set_nonblocking(false);
        let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
        let mut buffer = [0_u8; 8192];
        let mut request = Vec::new();
        let deadline = Instant::now() + Duration::from_secs(5);
        while Instant::now() < deadline {
            if request.windows(4).any(|window| window == b"\r\n\r\n") {
                break;
            }
            match stream.read(&mut buffer) {
                Ok(0) => break,
                Ok(read) => request.extend_from_slice(&buffer[..read]),
                Err(error) if error.kind() == std::io::ErrorKind::WouldBlock => {
                    thread::sleep(Duration::from_millis(2));
                }
                Err(_) => break,
            }
        }
        let text = String::from_utf8_lossy(&request);
        let path = text
            .lines()
            .next()
            .and_then(|line| line.split_whitespace().nth(1))
            .unwrap_or("")
            .to_owned();
        let if_none_match = text.lines().find_map(|line| {
            let lower = line.to_ascii_lowercase();
            lower
                .strip_prefix("if-none-match:")
                .map(|value| value.trim().to_owned())
        });

        if path.starts_with("/pointers/") {
            counts.pointer.fetch_add(1, Ordering::SeqCst);
            *counts.last_if_none_match.lock().expect("counts lock") = if_none_match.clone();
            if !config.pointer_delay.is_zero() {
                thread::sleep(config.pointer_delay);
            }
            let etag_matches = config
                .pointer_etag
                .as_deref()
                .is_some_and(|etag| if_none_match.as_deref() == Some(etag));
            if etag_matches {
                respond(&mut stream, 304, b"", config.pointer_etag.as_deref());
            } else {
                respond(
                    &mut stream,
                    config.pointer_status,
                    &config.pointer_body,
                    config.pointer_etag.as_deref(),
                );
            }
        } else if path.starts_with("/slices/") {
            counts.slice.fetch_add(1, Ordering::SeqCst);
            respond(&mut stream, config.slice_status, &config.slice_body, None);
        } else {
            counts.live.fetch_add(1, Ordering::SeqCst);
            respond(&mut stream, 200, config.live_body.as_bytes(), None);
        }
    }

    fn respond(stream: &mut std::net::TcpStream, status: u16, body: &[u8], etag: Option<&str>) {
        let reason = match status {
            200 => "OK",
            304 => "Not Modified",
            400 => "Bad Request",
            404 => "Not Found",
            429 => "Too Many Requests",
            503 => "Service Unavailable",
            _ => "Error",
        };
        let mut head = format!(
            "HTTP/1.1 {status} {reason}\r\nContent-Type: application/json\r\nContent-Length: {}\r\nConnection: close\r\n",
            body.len()
        );
        if let Some(etag) = etag {
            head.push_str(&format!("ETag: {etag}\r\n"));
        }
        head.push_str("\r\n");
        let _ = stream.write_all(head.as_bytes());
        let _ = stream.write_all(body);
        let _ = stream.flush();
    }

    struct Harness {
        server: TestServer,
        client: PortalClient,
        _dir: TestDir,
    }

    impl Harness {
        fn new(config: RouteConfig) -> Self {
            Self::with_client(config, Client::new(), true)
        }

        fn new_disabled(config: RouteConfig) -> Self {
            Self::with_client(config, Client::new(), false)
        }

        fn with_client(config: RouteConfig, http_client: Client, snapshot: bool) -> Self {
            let dir = TestDir::new();
            let server = TestServer::spawn(config);
            let mut client =
                PortalClient::with_endpoints(http_client, server.url.clone(), server.url.clone());
            if snapshot {
                client = client
                    .with_snapshot_base_url(server.url.clone())
                    .with_snapshot_cache_dir(dir.0.clone());
            }
            Self {
                server,
                client,
                _dir: dir,
            }
        }

        fn timetable(&self) -> Vec<ClassRow> {
            self.client
                .timetable(INTAKE, GROUP, WEEK)
                .expect("timetable")
        }

        fn counts(&self) -> (usize, usize, usize) {
            (
                self.server.counts.pointer.load(Ordering::SeqCst),
                self.server.counts.slice.load(Ordering::SeqCst),
                self.server.counts.live.load(Ordering::SeqCst),
            )
        }

        fn finish(self) {
            self.server.finish();
        }
    }

    fn happy_config() -> RouteConfig {
        let slice = slice_bytes();
        let hash = sha256_hex(&slice);
        RouteConfig {
            pointer_status: 200,
            pointer_body: pointer_bytes(&hash),
            pointer_etag: Some(ETAG.into()),
            pointer_delay: Duration::ZERO,
            slice_status: 200,
            slice_body: slice,
            live_body: LIVE_HTML.into(),
        }
    }

    #[test]
    fn slugs_match_producer_vectors() {
        assert_eq!(intake_slug("INTAKE_A"), "INTAKE__A-64d7274a4394");
        assert_eq!(intake_slug("AFCF2509BA"), "AFCF2509BA-439424c8bc9f");
        assert_eq!(intake_slug("AB_C/D"), "AB__C_D-2eaae585409c");
        assert_eq!(group_slug("G1"), "G1");
        assert_eq!(group_slug("G_1"), "G__1");
        assert_eq!(group_slug("G/1"), "G_1");
    }

    #[test]
    fn strict_date_and_monday_match_producer_rules() {
        assert!(parse_strict_date("2026-12-07").is_some());
        assert!(parse_strict_date("2026-12-7").is_none());
        assert!(parse_strict_date("2026-13-01").is_none());
        assert_eq!(
            monday_of(parse_strict_date("2026-12-13").expect("date")),
            monday()
        );
        assert_eq!(monday_of(monday()), monday());
    }

    #[test]
    fn validate_pointer_rejects_group_mismatch_and_non_lowercase_hash() {
        let hash = sha256_hex(&slice_bytes());
        let pointer: PointerDoc =
            serde_json::from_value(pointer_value(&hash)).expect("pointer value");
        assert!(validate_pointer(&pointer, INTAKE, GROUP, monday()).is_some());
        assert!(validate_pointer(&pointer, INTAKE, "G2", monday()).is_none());

        let mut upper = pointer.clone();
        upper.hash = upper.hash.to_uppercase();
        assert!(validate_pointer(&upper, INTAKE, GROUP, monday()).is_none());

        let mut bad_hash = pointer;
        bad_hash.hash = "../escape".into();
        assert!(validate_pointer(&bad_hash, INTAKE, GROUP, monday()).is_none());
    }

    #[test]
    fn sunday_row_maps_to_sun_weekday_and_date() {
        let mut row = sample_row();
        row["date"] = json!("2026-12-13");
        let slice: SliceDoc =
            serde_json::from_value(slice_value(json!([row]))).expect("slice value");
        let week = (monday(), parse_strict_date(WEEK_END).expect("week end"));
        let classes =
            super::validated_slice_classes(&slice, week, INTAKE, GROUP).expect("valid slice");
        assert_eq!(classes.len(), 1);
        assert_eq!(classes[0].date, "Sun, 13-Dec-2026");
        assert_eq!(classes[0].weekday, "Sun");
    }

    struct FakeHttp {
        pointer_status: u16,
        pointer_body: Vec<u8>,
        slice_status: u16,
        slice_body: Vec<u8>,
        counts: Mutex<(usize, usize)>,
    }

    impl SnapshotHttp for FakeHttp {
        fn get(
            &self,
            url: &str,
            _if_none_match: Option<&str>,
            _max_body_bytes: usize,
        ) -> Option<HttpResponse> {
            let mut counts = self.counts.lock().expect("fake counts lock");
            if url.contains("/pointers/") {
                counts.0 += 1;
                Some(HttpResponse {
                    status: self.pointer_status,
                    etag: None,
                    body: self.pointer_body.clone(),
                })
            } else {
                counts.1 += 1;
                Some(HttpResponse {
                    status: self.slice_status,
                    etag: None,
                    body: self.slice_body.clone(),
                })
            }
        }
    }

    #[derive(Default)]
    struct MemoryCache {
        entries: Mutex<HashMap<String, Vec<u8>>>,
    }

    impl SliceCache for MemoryCache {
        fn get(&self, hash: &str) -> Option<Vec<u8>> {
            self.entries
                .lock()
                .expect("memory cache")
                .get(hash)
                .cloned()
        }

        fn put(&self, hash: &str, bytes: &[u8]) {
            self.entries
                .lock()
                .expect("memory cache")
                .insert(hash.to_owned(), bytes.to_vec());
        }
    }

    #[test]
    fn fake_http_corrupt_disk_entry_is_refetched_and_oversized_slice_rejected() {
        let slice = slice_bytes();
        let hash = sha256_hex(&slice);
        let http = FakeHttp {
            pointer_status: 200,
            pointer_body: pointer_bytes(&hash),
            slice_status: 200,
            slice_body: slice.clone(),
            counts: Mutex::new((0, 0)),
        };
        let cache = MemoryCache::default();
        cache.put(&hash, b"corrupt bytes that no longer hash to the name");
        let pointer_cache: Mutex<HashMap<(String, String), PointerCacheEntry>> =
            Mutex::new(HashMap::new());

        let classes = fetch_snapshot_classes(SnapshotFetch {
            http: &http,
            base_url: "http://snapshot.invalid",
            slice_cache: &cache,
            pointer_cache: &pointer_cache,
            pointer_ttl: Duration::from_secs(180),
            intake: INTAKE,
            group: GROUP,
            requested_monday: monday(),
        })
        .expect("valid snapshot after refetch");
        assert_eq!(classes, vec![expected_snapshot_class()]);
        assert_eq!(*http.counts.lock().expect("counts"), (1, 1));

        let mut padded_row = sample_row();
        padded_row["module_name"] = json!("x".repeat(MAX_SLICE_BYTES));
        let padded =
            serde_json::to_vec(&slice_value(json!([padded_row]))).expect("serialize padded slice");
        assert!(padded.len() > MAX_SLICE_BYTES);
        let padded_http = FakeHttp {
            pointer_status: 200,
            pointer_body: pointer_bytes(&sha256_hex(&padded)),
            slice_status: 200,
            slice_body: padded,
            counts: Mutex::new((0, 0)),
        };
        let fresh_cache: Mutex<HashMap<(String, String), PointerCacheEntry>> =
            Mutex::new(HashMap::new());
        assert!(fetch_snapshot_classes(SnapshotFetch {
            http: &padded_http,
            base_url: "http://snapshot.invalid",
            slice_cache: &MemoryCache::default(),
            pointer_cache: &fresh_cache,
            pointer_ttl: Duration::from_secs(180),
            intake: INTAKE,
            group: GROUP,
            requested_monday: monday(),
        })
        .is_none());
    }

    #[test]
    fn happy_path_uses_snapshot_and_never_hits_live() {
        let harness = Harness::new(happy_config());
        assert_eq!(harness.timetable(), vec![expected_snapshot_class()]);
        assert_eq!(harness.counts(), (1, 1, 0));
        harness.finish();
    }

    #[test]
    fn pointer_404_falls_back_to_live() {
        let mut config = happy_config();
        config.pointer_status = 404;
        let harness = Harness::new(config);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.counts(), (1, 0, 1));
        harness.finish();
    }

    #[test]
    fn pointer_week_not_covering_requested_monday_falls_back() {
        let mut config = happy_config();
        let mut pointer = pointer_value(&sha256_hex(&config.slice_body));
        pointer["week_start"] = json!("2026-11-30");
        pointer["week_end"] = json!("2026-12-06");
        config.pointer_body =
            serde_json::to_vec(&pointer).expect("serialize previous-week pointer");
        let harness = Harness::new(config);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.counts(), (1, 0, 1));
        harness.finish();
    }

    #[test]
    fn hash_mismatch_falls_back_to_live() {
        let mut config = happy_config();
        config.pointer_body = pointer_bytes(&"0".repeat(64));
        let harness = Harness::new(config);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.counts(), (1, 1, 1));
        harness.finish();
    }

    #[test]
    fn slice_404_falls_back_to_live() {
        let mut config = happy_config();
        config.slice_status = 404;
        let harness = Harness::new(config);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.counts(), (1, 1, 1));
        harness.finish();
    }

    #[test]
    fn malformed_slice_json_falls_back_to_live() {
        let mut config = happy_config();
        config.slice_body = b"{not json".to_vec();
        config.pointer_body = pointer_bytes(&sha256_hex(&config.slice_body));
        let harness = Harness::new(config);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.counts(), (1, 1, 1));
        harness.finish();
    }

    #[test]
    fn pointer_schema_version_2_falls_back_to_live() {
        let mut config = happy_config();
        let mut pointer = pointer_value(&sha256_hex(&config.slice_body));
        pointer["schema_version"] = json!(2);
        config.pointer_body = serde_json::to_vec(&pointer).expect("serialize v2 pointer");
        let harness = Harness::new(config);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.counts(), (1, 0, 1));
        harness.finish();
    }

    #[test]
    fn slice_schema_version_2_falls_back_to_live() {
        let mut config = happy_config();
        let mut slice = slice_value(json!([sample_row()]));
        slice["schema_version"] = json!(2);
        config.slice_body = serde_json::to_vec(&slice).expect("serialize v2 slice");
        config.pointer_body = pointer_bytes(&sha256_hex(&config.slice_body));
        let harness = Harness::new(config);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.counts(), (1, 1, 1));
        harness.finish();
    }

    #[test]
    fn slice_row_date_outside_slice_week_falls_back_to_live() {
        let mut config = happy_config();
        let mut row = sample_row();
        row["date"] = json!("2026-12-14");
        config.slice_body =
            serde_json::to_vec(&slice_value(json!([row]))).expect("serialize slice");
        config.pointer_body = pointer_bytes(&sha256_hex(&config.slice_body));
        let harness = Harness::new(config);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.counts(), (1, 1, 1));
        harness.finish();
    }

    #[test]
    fn pointer_intake_mismatch_falls_back_to_live() {
        let mut config = happy_config();
        let mut pointer = pointer_value(&sha256_hex(&config.slice_body));
        pointer["intake"] = json!("OTHERINTAKE");
        config.pointer_body = serde_json::to_vec(&pointer).expect("serialize pointer");
        let harness = Harness::new(config);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.counts(), (1, 0, 1));
        harness.finish();
    }

    #[test]
    fn oversized_pointer_falls_back_to_live() {
        let mut config = happy_config();
        let mut pointer = pointer_value(&sha256_hex(&config.slice_body));
        pointer["generated_at"] = json!("x".repeat(70 * 1024));
        config.pointer_body = serde_json::to_vec(&pointer).expect("serialize oversized pointer");
        assert!(config.pointer_body.len() > 64 * 1024);
        let harness = Harness::new(config);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.counts().2, 1);
        harness.finish();
    }

    #[test]
    fn snapshot_disabled_uses_live_only() {
        let harness = Harness::new_disabled(happy_config());
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.counts(), (0, 0, 1));
        harness.finish();
    }

    #[test]
    fn pointer_ttl_and_etag_revalidation_avoid_repeat_fetches() {
        let mut harness = Harness::new(happy_config());
        assert_eq!(harness.timetable(), vec![expected_snapshot_class()]);
        assert_eq!(harness.counts(), (1, 1, 0));

        assert_eq!(harness.timetable(), vec![expected_snapshot_class()]);
        assert_eq!(harness.counts(), (1, 1, 0));

        harness.client.pointer_ttl = Duration::ZERO;
        assert_eq!(harness.timetable(), vec![expected_snapshot_class()]);
        assert_eq!(harness.counts(), (2, 1, 0));
        assert_eq!(
            harness
                .server
                .counts
                .last_if_none_match
                .lock()
                .expect("inm lock")
                .as_deref(),
            Some(ETAG)
        );
        harness.finish();
    }

    #[test]
    fn slice_disk_cache_hit_skips_slice_http_for_a_fresh_client() {
        let dir = TestDir::new();
        let config = happy_config();
        let server = TestServer::spawn(config);
        let cache_dir = dir.0.clone();

        let first =
            PortalClient::with_endpoints(Client::new(), server.url.clone(), server.url.clone())
                .with_snapshot_base_url(server.url.clone())
                .with_snapshot_cache_dir(cache_dir.clone());
        assert_eq!(
            first.timetable(INTAKE, GROUP, WEEK).expect("first"),
            vec![expected_snapshot_class()]
        );
        assert_eq!(server.counts.slice.load(Ordering::SeqCst), 1);

        let second =
            PortalClient::with_endpoints(Client::new(), server.url.clone(), server.url.clone())
                .with_snapshot_base_url(server.url.clone())
                .with_snapshot_cache_dir(cache_dir);
        assert_eq!(
            second.timetable(INTAKE, GROUP, WEEK).expect("second"),
            vec![expected_snapshot_class()]
        );
        assert_eq!(server.counts.slice.load(Ordering::SeqCst), 1);
        assert_eq!(server.counts.live.load(Ordering::SeqCst), 0);
        server.finish();
    }

    #[test]
    fn connection_refused_snapshot_base_falls_back_to_live() {
        let dir = TestDir::new();
        let server = TestServer::spawn(happy_config());
        let client =
            PortalClient::with_endpoints(Client::new(), server.url.clone(), server.url.clone())
                .with_snapshot_base_url("http://127.0.0.1:1")
                .with_snapshot_cache_dir(dir.0.clone());
        assert_eq!(
            client
                .timetable(INTAKE, GROUP, WEEK)
                .expect("live fallback"),
            vec![expected_live_class()]
        );
        assert_eq!(server.counts.live.load(Ordering::SeqCst), 1);
        assert_eq!(server.counts.pointer.load(Ordering::SeqCst), 0);
        server.finish();
    }

    #[test]
    fn pointer_timeout_falls_back_to_live() {
        let mut config = happy_config();
        config.pointer_delay = Duration::from_millis(600);
        let timed_client = Client::builder()
            .timeout(Duration::from_millis(100))
            .build()
            .expect("timed client");
        let harness = Harness::with_client(config, timed_client, true);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        let (pointer_hits, _slice_hits, live_hits) = harness.counts();
        assert!(pointer_hits >= 1, "pointer attempted");
        assert_eq!(live_hits, 1);
        harness.finish();
    }

    #[test]
    fn disk_slice_cache_roundtrip_uses_snapshots_subdir() {
        let dir = TestDir::new();
        let cache = DiskSliceCache::new(dir.0.clone());
        assert!(cache.get("abc123").is_none());
        cache.put("abc123", b"slice-bytes");
        assert_eq!(cache.get("abc123"), Some(b"slice-bytes".to_vec()));
        assert!(dir.0.join("snapshots").join("abc123.json").is_file());
    }
}
