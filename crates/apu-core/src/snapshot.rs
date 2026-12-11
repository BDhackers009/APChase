//! Client-side reader for immutable per-(intake, group, week) timetable
//! snapshot objects published by the `apu-snapshot` producer crate.
//!
//! Everything in this module is behind the `snapshot-read` cargo feature
//! (default OFF). The reader fails open to the live path in exactly one
//! way: ANY failure (missing object, bad status, oversized or malformed
//! body, schema/version/week/hash mismatch, transport error) yields a
//! non-success outcome, and the caller silently falls back to the existing
//! timetable-print path. Snapshot data is only ever used after the full
//! acceptance validation in `fetch_snapshot_classes` passes.
//!
//! Latency bound + circuit breaker: snapshot HTTP uses its OWN blocking
//! client (whole-request timeout, single attempt, no retries — see
//! `portal.rs`), and failures are classified (see `SnapshotOutcome`):
//! a miss (pointer/slice 404, pointer week not covering) leaves the
//! breaker alone, a trip (transport, 5xx/401/403/429/other non-404
//! statuses, any invalid payload) opens it for the configured TTL, and
//! a validated success closes it. While open, snapshot reads are skipped
//! with ZERO snapshot HTTP attempts.
//!
//! Decision logging: every enabled timetable() snapshot attempt emits
//! exactly one decision line via log_snapshot_decision (Android logcat
//! tag APChaseSnapshot, stderr elsewhere) — a hit line, or a fallback
//! line carrying a pinned reason (see SnapshotFallbackReason). Lines
//! never contain URLs or bodies. Disabled/no-base attempts log nothing.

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

/// Environment variable naming the snapshot whole-request timeout in
/// milliseconds. Read ONCE at PortalClient construction (builder wins,
/// then env, then default). Invalid values (unparseable, overflow, zero)
/// fall back to the default with a one-time eprintln warning.
pub(crate) const SNAPSHOT_TIMEOUT_MS_ENV: &str = "APU_SNAPSHOT_TIMEOUT_MS";

/// Environment variable naming the circuit-breaker TTL in seconds.
/// Same resolution rules as APU_SNAPSHOT_TIMEOUT_MS.
pub(crate) const SNAPSHOT_BREAKER_SECONDS_ENV: &str = "APU_SNAPSHOT_BREAKER_SECONDS";

/// Default snapshot whole-request timeout (connect + read + body).
pub(crate) const DEFAULT_SNAPSHOT_TIMEOUT: StdDuration = StdDuration::from_millis(1500);

/// Default circuit-breaker TTL: after a tripping failure, snapshot reads
/// are skipped for this long before a single trial is allowed again.
pub(crate) const DEFAULT_SNAPSHOT_BREAKER_TTL: StdDuration = StdDuration::from_secs(300);

// --- Decision logging ------------------------------------------------------

/// Emits one snapshot decision line. On Android this is a direct
/// __android_log_print call (INFO, tag APChaseSnapshot) with no extra
/// dependency; elsewhere (desktop, tests) it goes to stderr. The caller
/// owns the format; lines must never contain URLs or bodies.
pub(crate) fn log_snapshot_decision(msg: String) {
    #[cfg(target_os = "android")]
    {
        android_log_snapshot_decision(&msg);
    }
    #[cfg(not(target_os = "android"))]
    {
        eprintln!("{msg}");
    }
}

#[cfg(target_os = "android")]
fn android_log_snapshot_decision(msg: &str) {
    use std::ffi::{c_char, c_int, CString};

    extern "C" {
        fn __android_log_print(prio: c_int, tag: *const c_char, fmt: *const c_char, ...) -> c_int;
    }

    const TAG: &[u8] = b"APChaseSnapshot\0";
    const FORMAT: &[u8] = b"%s\0";
    const PRIO_INFO: c_int = 4;
    // A message with an interior NUL is truncated at that point rather
    // than dropped outright.
    let truncated = match msg.find('\0') {
        Some(index) => &msg[..index],
        None => msg,
    };
    let Ok(c_msg) = CString::new(truncated) else {
        return;
    };
    // SAFETY: TAG and FORMAT are NUL-terminated byte-string literals and
    // c_msg is a NUL-terminated CString; the "%s" format consumes exactly
    // the one pointer vararg passed here.
    let _ = unsafe {
        __android_log_print(
            PRIO_INFO,
            TAG.as_ptr().cast::<c_char>(),
            FORMAT.as_ptr().cast::<c_char>(),
            c_msg.as_ptr(),
        )
    };
}

/// Logs the single HIT line for a validated snapshot read.
pub(crate) fn log_snapshot_hit(
    intake: &str,
    group: &str,
    week_start: &str,
    hash: &str,
    rows: usize,
) {
    let hash_prefix = hash.get(..12).unwrap_or(hash);
    log_snapshot_decision(format!(
        "snapshot hit: intake={intake} group={group} week={week_start} hash={hash_prefix} rows={rows}"
    ));
}

/// Logs the single FALLBACK line for a snapshot attempt that did not
/// produce validated classes. requested_monday is the normalised
/// Monday of the requested week.
pub(crate) fn log_snapshot_fallback(
    reason: SnapshotFallbackReason,
    intake: &str,
    group: &str,
    requested_monday: NaiveDate,
) {
    log_snapshot_decision(format!(
        "snapshot fallback: reason={reason} intake={intake} group={group} week={requested_monday}"
    ));
}

/// Resolves the snapshot timeout from an env value: a valid u64 ms wins,
/// absent uses the default silently, and invalid (unparseable,
/// overflowing, or zero) uses the default with a warning. Zero is
/// treated as invalid: a zero timeout would fail every snapshot request
/// instantly, which is never the intent of setting the variable.
pub(crate) fn resolve_snapshot_timeout_ms(value: Option<&str>) -> StdDuration {
    match parse_positive_u64(value) {
        PositiveParse::Absent => DEFAULT_SNAPSHOT_TIMEOUT,
        PositiveParse::Valid(milliseconds) => StdDuration::from_millis(milliseconds),
        PositiveParse::Invalid => {
            eprintln!(
                "warning: ignoring invalid {SNAPSHOT_TIMEOUT_MS_ENV}; using default {}ms",
                DEFAULT_SNAPSHOT_TIMEOUT.as_millis()
            );
            DEFAULT_SNAPSHOT_TIMEOUT
        }
    }
}

/// Resolves the breaker TTL from an env value in seconds; same rules as
/// resolve_snapshot_timeout_ms.
pub(crate) fn resolve_snapshot_breaker_seconds(value: Option<&str>) -> StdDuration {
    match parse_positive_u64(value) {
        PositiveParse::Absent => DEFAULT_SNAPSHOT_BREAKER_TTL,
        PositiveParse::Valid(seconds) => StdDuration::from_secs(seconds),
        PositiveParse::Invalid => {
            eprintln!(
                "warning: ignoring invalid {SNAPSHOT_BREAKER_SECONDS_ENV}; using default {}s",
                DEFAULT_SNAPSHOT_BREAKER_TTL.as_secs()
            );
            DEFAULT_SNAPSHOT_BREAKER_TTL
        }
    }
}

/// Reads APU_SNAPSHOT_TIMEOUT_MS and resolves it. Called once at
/// PortalClient::new() construction.
pub(crate) fn snapshot_timeout_from_env() -> StdDuration {
    resolve_snapshot_timeout_ms(std::env::var(SNAPSHOT_TIMEOUT_MS_ENV).ok().as_deref())
}

/// Reads APU_SNAPSHOT_BREAKER_SECONDS and resolves it. Called once at
/// PortalClient::new() construction.
pub(crate) fn snapshot_breaker_ttl_from_env() -> StdDuration {
    resolve_snapshot_breaker_seconds(std::env::var(SNAPSHOT_BREAKER_SECONDS_ENV).ok().as_deref())
}

enum PositiveParse {
    Absent,
    Valid(u64),
    Invalid,
}

fn parse_positive_u64(value: Option<&str>) -> PositiveParse {
    let Some(value) = value else {
        return PositiveParse::Absent;
    };
    // u64 parse rejects negatives (leading '-') and overflow by itself.
    match value.trim().parse::<u64>() {
        Ok(0) => PositiveParse::Invalid,
        Ok(parsed) => PositiveParse::Valid(parsed),
        Err(_) => PositiveParse::Invalid,
    }
}

// --- Circuit breaker (pure logic, injectable clock) ------------------------

/// Open-breaker state for one snapshot base URL: when the tripping
/// failure was recorded. There is no explicit half-open state: once the
/// TTL has elapsed the next read is the trial; success closes the
/// breaker (state removed), failure reopens it with a fresh instant.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) struct BreakerState {
    pub(crate) opened_at: Instant,
}

/// Whether a read must skip the snapshot path entirely right now: the
/// breaker is open and less than ttl has elapsed since it opened.
/// At exactly ttl the trial is allowed.
pub(crate) fn breaker_should_skip(
    state: Option<&BreakerState>,
    now: Instant,
    ttl: StdDuration,
) -> bool {
    match state {
        None => false,
        Some(state) => now
            .checked_duration_since(state.opened_at)
            .is_none_or(|elapsed| elapsed < ttl),
    }
}

/// Records a tripping failure at now: the breaker opens (or reopens)
/// with that instant.
pub(crate) fn breaker_record_failure(now: Instant) -> BreakerState {
    BreakerState { opened_at: now }
}

/// Closes the breaker after a validated success.
pub(crate) fn breaker_record_success(state: &mut Option<BreakerState>) {
    *state = None;
}

/// Classified outcome of one snapshot read attempt. The caller
/// (PortalClient) maps it onto the breaker: Success closes, Trip opens,
/// Miss leaves the breaker untouched.
///
/// Classification pins (see README-snapshot.md for the full table):
/// - Success: every acceptance rule held, validated classes returned.
/// - Miss: pointer 404, slice 404, or pointer week not covering the
///   requested Monday (R3).
/// - Trip: everything else that fails: transport errors (timeout,
///   connect, DNS, TLS, body read, oversized), HTTP 401/403/429/5xx and
///   any other non-404 status, malformed pointer/slice JSON,
///   schema/identity/hash-shape failures (R1/R2), hash mismatch (R4),
///   and slice validation failures (R5/R6).
#[derive(Debug, PartialEq)]
pub(crate) enum SnapshotOutcome {
    Success(Vec<ClassRow>),
    Miss,
    Trip,
}

/// Pinned fallback-reason vocabulary for the FALLBACK decision line.
/// The string forms are stable (see README-snapshot.md):
/// breaker-open (portal skip), pointer-404, slice-404,
/// week-not-covered (R3), hash-mismatch (R4), pointer-invalid
/// (R1/R2/R7 pointer failures), slice-invalid (R5/R6/R7 slice
/// failures), transport, timeout, and http-<status> for any
/// other non-404 HTTP status on the pointer or slice fetch.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum SnapshotFallbackReason {
    BreakerOpen,
    Pointer404,
    Slice404,
    WeekNotCovered,
    HashMismatch,
    PointerInvalid,
    SliceInvalid,
    Transport,
    Timeout,
    Http(u16),
}

impl std::fmt::Display for SnapshotFallbackReason {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let text = match self {
            Self::BreakerOpen => "breaker-open",
            Self::Pointer404 => "pointer-404",
            Self::Slice404 => "slice-404",
            Self::WeekNotCovered => "week-not-covered",
            Self::HashMismatch => "hash-mismatch",
            Self::PointerInvalid => "pointer-invalid",
            Self::SliceInvalid => "slice-invalid",
            Self::Transport => "transport",
            Self::Timeout => "timeout",
            Self::Http(status) => return write!(formatter, "http-{status}"),
        };
        formatter.write_str(text)
    }
}

/// Pointer facts needed for the HIT line: the pointer's own week start
/// and full content hash (only the first 12 hex chars are logged).
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct SnapshotHitInfo {
    pub(crate) week_start: String,
    pub(crate) hash: String,
}

/// Detailed result of one snapshot attempt: the breaker-facing
/// SnapshotOutcome plus, for logging, the hit facts on success or
/// the pinned fallback reason on failure. fallback_reason is Some
/// for every Miss/Trip produced from an enabled attempt; the defensive
/// empty-base trip in fetch_snapshot_classes_detailed carries None
/// (disabled attempts never reach the logger).
#[derive(Debug, PartialEq)]
pub(crate) struct SnapshotDetailedOutcome {
    pub(crate) outcome: SnapshotOutcome,
    pub(crate) hit: Option<SnapshotHitInfo>,
    pub(crate) fallback_reason: Option<SnapshotFallbackReason>,
}

impl SnapshotDetailedOutcome {
    fn success(classes: Vec<ClassRow>, hit: SnapshotHitInfo) -> Self {
        Self {
            outcome: SnapshotOutcome::Success(classes),
            hit: Some(hit),
            fallback_reason: None,
        }
    }

    fn miss(reason: SnapshotFallbackReason) -> Self {
        Self {
            outcome: SnapshotOutcome::Miss,
            hit: None,
            fallback_reason: Some(reason),
        }
    }

    fn trip(reason: SnapshotFallbackReason) -> Self {
        Self {
            outcome: SnapshotOutcome::Trip,
            hit: None,
            fallback_reason: Some(reason),
        }
    }
}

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

/// One HTTP GET result from the snapshot HTTP seam.
pub(crate) struct HttpResponse {
    pub(crate) status: u16,
    pub(crate) etag: Option<String>,
    pub(crate) body: Vec<u8>,
}

/// Transport failure of one snapshot GET, split only on timeout so the
/// decision line can distinguish it: Timeout is a whole-request timeout
/// from the snapshot client; Transport covers everything else (connect,
/// DNS, TLS, oversized Content-Length, body-read errors, or no client).
/// Both classify as breaker trips.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum SnapshotTransportError {
    Transport,
    Timeout,
}

impl From<SnapshotTransportError> for SnapshotFallbackReason {
    fn from(error: SnapshotTransportError) -> Self {
        match error {
            SnapshotTransportError::Transport => Self::Transport,
            SnapshotTransportError::Timeout => Self::Timeout,
        }
    }
}

/// Minimal GET surface the snapshot reader needs. Production code backs
/// this with the snapshot path's OWN blocking reqwest client (resolved
/// whole-request timeout, single attempt, no retries — never the portal
/// client or its retry policy); tests fake it without any network.
pub(crate) trait SnapshotHttp {
    /// GET `url`, sending `If-None-Match: <etag>` when given. Bodies larger
    /// than `max_body_bytes` must not be returned as a 200 body. Err is a
    /// transport failure (see SnapshotTransportError).
    fn get(
        &self,
        url: &str,
        if_none_match: Option<&str>,
        max_body_bytes: usize,
    ) -> Result<HttpResponse, SnapshotTransportError>;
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

/// Pointer fetch outcome, classified for the breaker (see
/// `SnapshotOutcome`): an identity-valid pointer, a miss (404), or a trip.
/// The Miss/Trip arms carry the pinned fallback reason for the decision
/// line; the breaker still sees only Miss vs Trip.
enum PointerFetch {
    Ready(PointerDoc),
    Miss(SnapshotFallbackReason),
    Trip(SnapshotFallbackReason),
}

/// HTTP status classification shared by pointer and slice fetches:
/// 404 is the only miss status; 401/403/429 (server/config failure —
/// the bucket is meant to be public-read), 5xx, and every other
/// non-200/304 status trip the breaker.
fn status_is_miss(status: u16) -> bool {
    status == 404
}

/// Resolves the pointer for (intake, group), honouring the in-memory TTL:
/// a fresh entry is reused with no HTTP request; a stale entry is
/// revalidated with `If-None-Match` (304 refreshes the instant and reuses
/// the entry; 200 replaces it). Only identity-valid pointers (schema,
/// intake/group, hash shape, parseable weeks) are cached; week coverage
/// for the requested Monday is checked by the caller on every call.
/// Failures are classified: 404 is a miss, transport errors and every
/// invalid payload/status trip the breaker.
fn fetch_pointer(
    http: &dyn SnapshotHttp,
    base_url: &str,
    pointer_cache: &Mutex<HashMap<(String, String), PointerCacheEntry>>,
    pointer_ttl: StdDuration,
    intake: &str,
    group: &str,
) -> PointerFetch {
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
            return PointerFetch::Ready(entry.pointer.clone());
        }
    }

    let if_none_match = cached.as_ref().and_then(|entry| entry.etag.as_deref());
    let url = pointer_url(base_url, intake, group);
    let response = match http.get(&url, if_none_match, MAX_POINTER_BYTES) {
        Ok(response) => response,
        Err(error) => return PointerFetch::Trip(error.into()),
    };

    match response.status {
        200 => {
            if response.body.is_empty() || response.body.len() > MAX_POINTER_BYTES {
                return PointerFetch::Trip(SnapshotFallbackReason::PointerInvalid);
            }
            let Ok(pointer) = serde_json::from_slice::<PointerDoc>(&response.body) else {
                return PointerFetch::Trip(SnapshotFallbackReason::PointerInvalid);
            };
            if pointer_identity_week(&pointer, intake, group).is_none() {
                return PointerFetch::Trip(SnapshotFallbackReason::PointerInvalid);
            }
            let entry = PointerCacheEntry {
                fetched_at: Instant::now(),
                etag: response.etag.clone(),
                pointer: pointer.clone(),
            };
            lock_pointer_cache(pointer_cache).insert(key, entry);
            PointerFetch::Ready(pointer)
        }
        304 => {
            let Some(entry) = cached else {
                // 304 without a cached entry to reuse is an invalid payload.
                return PointerFetch::Trip(SnapshotFallbackReason::PointerInvalid);
            };
            let refreshed = PointerCacheEntry {
                fetched_at: Instant::now(),
                etag: response.etag.or_else(|| entry.etag.clone()),
                pointer: entry.pointer.clone(),
            };
            let pointer = refreshed.pointer.clone();
            lock_pointer_cache(pointer_cache).insert(key, refreshed);
            PointerFetch::Ready(pointer)
        }
        status if status_is_miss(status) => PointerFetch::Miss(SnapshotFallbackReason::Pointer404),
        status => PointerFetch::Trip(SnapshotFallbackReason::Http(status)),
    }
}

/// Slice bytes pass the size bounds (R7) and hash check (R4) exactly when
/// `sha256(bytes)` equals the pointer hash (lowercase hex compare).
fn slice_bytes_trusted(bytes: &[u8], pointer_hash: &str) -> bool {
    !bytes.is_empty() && bytes.len() <= MAX_SLICE_BYTES && sha256_hex(bytes) == pointer_hash
}

/// Tries to read the timetable for (intake, group, requested week Monday)
/// from the snapshot bucket. Returns `SnapshotOutcome::Success` with the
/// mapped classes only when EVERY acceptance rule holds (R1 schema,
/// R2/R6 identity, R3 week coverage, R4 hash, R5 slice schema/week/row
/// dates, R7 size bounds and HTTP 200); any other result (Miss or Trip,
/// see `SnapshotOutcome`) makes the caller fall back to the live
/// timetable-print path silently and records the breaker accordingly.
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

/// Breaker-facing wrapper: the detailed outcome's SnapshotOutcome.
/// Test-only: production code (portal.rs) uses the detailed variant so
/// it can emit the one decision line; existing tests that only need
/// the classification (Success/Miss/Trip) keep calling this.
#[cfg(test)]
pub(crate) fn fetch_snapshot_classes(request: SnapshotFetch<'_>) -> SnapshotOutcome {
    fetch_snapshot_classes_detailed(request).outcome
}

/// Detailed variant of fetch_snapshot_classes: same acceptance rules and
/// the same Success/Miss/Trip classification, plus the hit facts or the
/// pinned fallback reason the caller needs for the one decision line.
pub(crate) fn fetch_snapshot_classes_detailed(
    request: SnapshotFetch<'_>,
) -> SnapshotDetailedOutcome {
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
        // Disabled snapshot path; the caller never records this against
        // the breaker (it checks for a configured base first) and never
        // logs it (no enabled attempt happened), hence no reason.
        return SnapshotDetailedOutcome {
            outcome: SnapshotOutcome::Trip,
            hit: None,
            fallback_reason: None,
        };
    }

    let pointer = match fetch_pointer(http, base, pointer_cache, pointer_ttl, intake, group) {
        PointerFetch::Ready(pointer) => pointer,
        PointerFetch::Miss(reason) => return SnapshotDetailedOutcome::miss(reason),
        PointerFetch::Trip(reason) => return SnapshotDetailedOutcome::trip(reason),
    };
    // Identity was already validated when the pointer was cached/fetched;
    // a failure here is defensive. Coverage (R3) is a miss, not a trip:
    // the bucket is healthy, it just does not cover this week.
    if pointer_identity_week(&pointer, intake, group).is_none() {
        return SnapshotDetailedOutcome::trip(SnapshotFallbackReason::PointerInvalid);
    }
    let Some(pointer_week) = validate_pointer(&pointer, intake, group, requested_monday) else {
        return SnapshotDetailedOutcome::miss(SnapshotFallbackReason::WeekNotCovered);
    };

    // Slice bytes: disk cache first (re-validated against the hash before
    // use), otherwise fetch the pointer-addressed URL. A cache miss or a
    // cache entry whose bytes no longer hash to its name refetches.
    let slice_bytes = match slice_cache.get(&pointer.hash) {
        Some(bytes) if slice_bytes_trusted(&bytes, &pointer.hash) => bytes,
        _ => {
            let url = slice_url(base, intake, group, &pointer.week_start, &pointer.hash);
            let response = match http.get(&url, None, MAX_SLICE_BYTES) {
                Ok(response) => response,
                Err(error) => return SnapshotDetailedOutcome::trip(error.into()),
            };
            if status_is_miss(response.status) {
                return SnapshotDetailedOutcome::miss(SnapshotFallbackReason::Slice404);
            }
            if response.status != 200 {
                return SnapshotDetailedOutcome::trip(SnapshotFallbackReason::Http(
                    response.status,
                ));
            }
            if response.body.is_empty() || response.body.len() > MAX_SLICE_BYTES {
                return SnapshotDetailedOutcome::trip(SnapshotFallbackReason::SliceInvalid);
            }
            if !slice_bytes_trusted(&response.body, &pointer.hash) {
                return SnapshotDetailedOutcome::trip(SnapshotFallbackReason::HashMismatch);
            }
            slice_cache.put(&pointer.hash, &response.body);
            response.body
        }
    };

    let Ok(slice) = serde_json::from_slice::<SliceDoc>(&slice_bytes) else {
        return SnapshotDetailedOutcome::trip(SnapshotFallbackReason::SliceInvalid);
    };
    match validated_slice_classes(&slice, pointer_week, intake, group) {
        Some(classes) => SnapshotDetailedOutcome::success(
            classes,
            SnapshotHitInfo {
                week_start: pointer.week_start.clone(),
                hash: pointer.hash.clone(),
            },
        ),
        None => SnapshotDetailedOutcome::trip(SnapshotFallbackReason::SliceInvalid),
    }
}

#[cfg(test)]
mod tests {
    use super::{
        breaker_record_failure, breaker_record_success, breaker_should_skip,
        fetch_snapshot_classes, fetch_snapshot_classes_detailed, group_slug, intake_slug,
        monday_of, parse_strict_date, resolve_snapshot_breaker_seconds,
        resolve_snapshot_timeout_ms, sha256_hex, validate_pointer, BreakerState, DiskSliceCache,
        HttpResponse, PointerCacheEntry, PointerDoc, SliceCache, SliceDoc, SnapshotFallbackReason,
        SnapshotFetch, SnapshotHttp, SnapshotOutcome, SnapshotTransportError,
        DEFAULT_SNAPSHOT_BREAKER_TTL, DEFAULT_SNAPSHOT_TIMEOUT, MAX_SLICE_BYTES,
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
            atomic::{AtomicBool, AtomicU64, AtomicUsize, Ordering},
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
        // 0 = use the configured pointer status; otherwise overrides it,
        // so a test can flip 503 -> 200 mid-run on the same server.
        pointer_status_override: AtomicU64,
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
            let pointer_status = {
                let override_status = counts.pointer_status_override.load(Ordering::SeqCst);
                if override_status == 0 {
                    config.pointer_status
                } else {
                    u16::try_from(override_status).expect("valid HTTP status override")
                }
            };
            if etag_matches {
                respond(&mut stream, 304, b"", config.pointer_etag.as_deref());
            } else {
                respond(
                    &mut stream,
                    pointer_status,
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
    fn fallback_reason_vocabulary_is_pinned() {
        assert_eq!(
            SnapshotFallbackReason::BreakerOpen.to_string(),
            "breaker-open"
        );
        assert_eq!(
            SnapshotFallbackReason::Pointer404.to_string(),
            "pointer-404"
        );
        assert_eq!(SnapshotFallbackReason::Slice404.to_string(), "slice-404");
        assert_eq!(
            SnapshotFallbackReason::WeekNotCovered.to_string(),
            "week-not-covered"
        );
        assert_eq!(
            SnapshotFallbackReason::HashMismatch.to_string(),
            "hash-mismatch"
        );
        assert_eq!(
            SnapshotFallbackReason::PointerInvalid.to_string(),
            "pointer-invalid"
        );
        assert_eq!(
            SnapshotFallbackReason::SliceInvalid.to_string(),
            "slice-invalid"
        );
        assert_eq!(SnapshotFallbackReason::Transport.to_string(), "transport");
        assert_eq!(SnapshotFallbackReason::Timeout.to_string(), "timeout");
        assert_eq!(SnapshotFallbackReason::Http(503).to_string(), "http-503");
        assert_eq!(
            SnapshotFallbackReason::from(SnapshotTransportError::Timeout),
            SnapshotFallbackReason::Timeout
        );
        assert_eq!(
            SnapshotFallbackReason::from(SnapshotTransportError::Transport),
            SnapshotFallbackReason::Transport
        );
    }

    #[test]
    fn detailed_pointer_404_carries_pinned_reason() {
        let http = FakeHttp {
            pointer_status: 404,
            pointer_body: Vec::new(),
            slice_status: 200,
            slice_body: Vec::new(),
            counts: Mutex::new((0, 0)),
        };
        let pointer_cache: Mutex<HashMap<(String, String), PointerCacheEntry>> =
            Mutex::new(HashMap::new());
        let outcome = fetch_snapshot_classes_detailed(SnapshotFetch {
            http: &http,
            base_url: "http://snapshot.invalid",
            slice_cache: &MemoryCache::default(),
            pointer_cache: &pointer_cache,
            pointer_ttl: Duration::from_secs(180),
            intake: INTAKE,
            group: GROUP,
            requested_monday: monday(),
        });
        assert_eq!(outcome.outcome, SnapshotOutcome::Miss);
        assert_eq!(
            outcome.fallback_reason,
            Some(SnapshotFallbackReason::Pointer404)
        );
        assert!(outcome.hit.is_none());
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
        ) -> Result<HttpResponse, SnapshotTransportError> {
            let mut counts = self.counts.lock().expect("fake counts lock");
            if url.contains("/pointers/") {
                counts.0 += 1;
                Ok(HttpResponse {
                    status: self.pointer_status,
                    etag: None,
                    body: self.pointer_body.clone(),
                })
            } else {
                counts.1 += 1;
                Ok(HttpResponse {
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

        let outcome = fetch_snapshot_classes(SnapshotFetch {
            http: &http,
            base_url: "http://snapshot.invalid",
            slice_cache: &cache,
            pointer_cache: &pointer_cache,
            pointer_ttl: Duration::from_secs(180),
            intake: INTAKE,
            group: GROUP,
            requested_monday: monday(),
        });
        assert_eq!(
            outcome,
            SnapshotOutcome::Success(vec![expected_snapshot_class()])
        );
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
        assert_eq!(
            fetch_snapshot_classes(SnapshotFetch {
                http: &padded_http,
                base_url: "http://snapshot.invalid",
                slice_cache: &MemoryCache::default(),
                pointer_cache: &fresh_cache,
                pointer_ttl: Duration::from_secs(180),
                intake: INTAKE,
                group: GROUP,
                requested_monday: monday(),
            }),
            SnapshotOutcome::Trip
        );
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
        // Snapshot HTTP now uses its own client: the 100ms bound comes
        // from the snapshot timeout builder, not the portal client.
        let mut harness = Harness::with_client(config, Client::new(), true);
        harness.client = harness.client.with_snapshot_timeout_ms(100);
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

    #[test]
    fn breaker_pure_logic_skip_trial_success_and_reopen() {
        let t0 = Instant::now();
        let ttl = Duration::from_secs(300);
        let mut state: Option<BreakerState> = None;
        assert!(!breaker_should_skip(state.as_ref(), t0, ttl));

        state = Some(breaker_record_failure(t0));
        assert!(breaker_should_skip(state.as_ref(), t0, ttl));
        assert!(breaker_should_skip(
            state.as_ref(),
            t0 + Duration::from_secs(299),
            ttl
        ));
        // At exactly ttl the trial is allowed (no half-open state).
        assert!(!breaker_should_skip(state.as_ref(), t0 + ttl, ttl));
        assert!(!breaker_should_skip(
            state.as_ref(),
            t0 + Duration::from_secs(301),
            ttl
        ));

        breaker_record_success(&mut state);
        assert_eq!(state, None);
        assert!(!breaker_should_skip(
            state.as_ref(),
            t0 + Duration::from_secs(1),
            ttl
        ));

        // A fresh failure reopens with its own instant.
        let reopened_at = t0 + Duration::from_secs(400);
        state = Some(breaker_record_failure(reopened_at));
        assert!(breaker_should_skip(
            state.as_ref(),
            reopened_at + Duration::from_secs(10),
            ttl
        ));
        assert!(!breaker_should_skip(state.as_ref(), reopened_at + ttl, ttl));
    }

    #[test]
    fn snapshot_env_resolution_defaults_and_invalid_values() {
        // Timeout: absent/reset is silent default; valid wins; zero,
        // negative, garbage, empty, and overflow are invalid -> default.
        assert_eq!(
            resolve_snapshot_timeout_ms(None),
            Duration::from_millis(1500)
        );
        assert_eq!(
            resolve_snapshot_timeout_ms(Some("2500")),
            Duration::from_millis(2500)
        );
        assert_eq!(
            resolve_snapshot_timeout_ms(Some(" 2500 ")),
            Duration::from_millis(2500)
        );
        for invalid in ["0", "-1", "abc", "", "99999999999999999999999999"] {
            assert_eq!(
                resolve_snapshot_timeout_ms(Some(invalid)),
                DEFAULT_SNAPSHOT_TIMEOUT,
                "value {invalid:?}"
            );
        }
        // Breaker TTL: same rules in seconds.
        assert_eq!(
            resolve_snapshot_breaker_seconds(None),
            Duration::from_secs(300)
        );
        assert_eq!(
            resolve_snapshot_breaker_seconds(Some("60")),
            Duration::from_secs(60)
        );
        for invalid in ["0", "-5", "soon", "", "99999999999999999999999999"] {
            assert_eq!(
                resolve_snapshot_breaker_seconds(Some(invalid)),
                DEFAULT_SNAPSHOT_BREAKER_TTL,
                "value {invalid:?}"
            );
        }
        // Builders: zero resolves to the default, positive wins.
        let client = PortalClient::with_endpoints(
            Client::new(),
            "http://live.invalid",
            "http://live.invalid",
        )
        .with_snapshot_timeout_ms(0)
        .with_snapshot_breaker_seconds(0);
        assert_eq!(client.snapshot_timeout, DEFAULT_SNAPSHOT_TIMEOUT);
        assert_eq!(client.snapshot_breaker_ttl, DEFAULT_SNAPSHOT_BREAKER_TTL);
        let client = PortalClient::with_endpoints(
            Client::new(),
            "http://live.invalid",
            "http://live.invalid",
        )
        .with_snapshot_timeout_ms(250)
        .with_snapshot_breaker_seconds(45);
        assert_eq!(client.snapshot_timeout, Duration::from_millis(250));
        assert_eq!(client.snapshot_breaker_ttl, Duration::from_secs(45));
    }

    #[test]
    fn refused_host_default_timeout_returns_live_within_bound() {
        let dir = TestDir::new();
        let server = TestServer::spawn(happy_config());
        let client =
            PortalClient::with_endpoints(Client::new(), server.url.clone(), server.url.clone())
                .with_snapshot_base_url("http://127.0.0.1:1")
                .with_snapshot_cache_dir(dir.0.clone());
        assert_eq!(client.snapshot_timeout, DEFAULT_SNAPSHOT_TIMEOUT);
        let started = Instant::now();
        let rows = client
            .timetable(INTAKE, GROUP, WEEK)
            .expect("live fallback");
        let elapsed = started.elapsed();
        println!("refused_host_default_timeout_ms={}", elapsed.as_millis());
        assert_eq!(rows, vec![expected_live_class()]);
        assert!(
            elapsed < Duration::from_millis(2500),
            "refused snapshot must be bounded, took {elapsed:?}"
        );
        assert_eq!(server.counts.live.load(Ordering::SeqCst), 1);
        server.finish();
    }

    #[test]
    fn blackhole_host_respects_deadline_and_returns_live() {
        let dir = TestDir::new();
        let server = TestServer::spawn(happy_config());
        let client =
            PortalClient::with_endpoints(Client::new(), server.url.clone(), server.url.clone())
                .with_snapshot_base_url("http://10.255.255.1:81")
                .with_snapshot_cache_dir(dir.0.clone());
        let started = Instant::now();
        let rows = client
            .timetable(INTAKE, GROUP, WEEK)
            .expect("live fallback");
        let elapsed = started.elapsed();
        println!("blackhole_host_ms={}", elapsed.as_millis());
        assert_eq!(rows, vec![expected_live_class()]);
        assert!(
            elapsed < Duration::from_millis(2500),
            "blackhole snapshot must respect the 1500ms deadline, took {elapsed:?}"
        );
        assert_eq!(server.counts.live.load(Ordering::SeqCst), 1);
        server.finish();
    }

    #[test]
    fn breaker_opens_after_one_transport_failure_and_skips_next_call() {
        let mut config = happy_config();
        config.pointer_delay = Duration::from_millis(600);
        let mut harness = Harness::with_client(config, Client::new(), true);
        harness.client = harness.client.with_snapshot_timeout_ms(100);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        let (pointer_after_first, _s, live_after_first) = harness.counts();
        assert!(pointer_after_first >= 1, "pointer attempted once");
        assert_eq!(live_after_first, 1);
        // Breaker open: second call makes ZERO snapshot HTTP attempts.
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        let (pointer_after_second, _s2, live_after_second) = harness.counts();
        assert_eq!(pointer_after_second, pointer_after_first);
        assert_eq!(live_after_second, 2);
        harness.finish();
    }

    #[test]
    fn pointer_404_does_not_trip_breaker() {
        let mut config = happy_config();
        config.pointer_status = 404;
        let mut harness = Harness::new(config);
        harness.client.pointer_ttl = Duration::ZERO;
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        let (pointer_hits, _slice_hits, live_hits) = harness.counts();
        assert_eq!(pointer_hits, 2, "both calls must attempt the pointer fetch");
        assert_eq!(live_hits, 2);
        harness.finish();
    }

    #[test]
    fn slice_404_does_not_trip_breaker() {
        let mut config = happy_config();
        config.slice_status = 404;
        let mut harness = Harness::new(config);
        harness.client.pointer_ttl = Duration::ZERO;
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        let (pointer_hits, slice_hits, live_hits) = harness.counts();
        assert_eq!(pointer_hits, 2);
        assert_eq!(slice_hits, 2);
        assert_eq!(live_hits, 2);
        harness.finish();
    }

    #[test]
    fn success_after_trial_closes_breaker() {
        let mut harness = Harness::new(happy_config());
        harness.client.pointer_ttl = Duration::ZERO;
        // 503 pointer: one trip opens the breaker.
        harness
            .server
            .counts
            .pointer_status_override
            .store(503, Ordering::SeqCst);
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.counts(), (1, 0, 1));
        // Open breaker within TTL: zero new snapshot attempts.
        assert_eq!(harness.timetable(), vec![expected_live_class()]);
        assert_eq!(harness.counts(), (1, 0, 2));
        // Server recovers; TTL=0 lets the next call trial (test seam).
        harness
            .server
            .counts
            .pointer_status_override
            .store(0, Ordering::SeqCst);
        harness.client.snapshot_breaker_ttl = Duration::ZERO;
        assert_eq!(harness.timetable(), vec![expected_snapshot_class()]);
        assert_eq!(harness.counts(), (2, 1, 2));
        // Success closed the breaker: with a real TTL restored, the next
        // call still uses the snapshot instead of skipping to live.
        harness.client.snapshot_breaker_ttl = Duration::from_secs(60);
        assert_eq!(harness.timetable(), vec![expected_snapshot_class()]);
        let (_pointer_hits, _slice_hits, live_hits) = harness.counts();
        assert_eq!(live_hits, 2);
        harness.finish();
    }
}
