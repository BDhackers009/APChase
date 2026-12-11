use chrono::{DateTime, Datelike, Duration, NaiveDate, NaiveTime, Utc, Weekday};
use serde::Serialize;
use sha2::{Digest, Sha256};
use std::{
    collections::{BTreeMap, BTreeSet},
    fmt,
    io::Read,
    path::PathBuf,
    time::{Duration as StdDuration, Instant},
};

pub use store::{LocalStore, S3Config, S3Store, SnapshotStore};

mod store;

/// The public campus week-timetable object. A run without `--in` performs exactly
/// one GET of this URL (no retries).
pub const CAMPUS_URL: &str = "https://s3-ap-southeast-1.amazonaws.com/open-ws/weektimetable";

/// Schema version stamped into every slice and pointer document.
pub const SCHEMA_VERSION: u32 = 1;

pub const USAGE: &str = "Usage: apu-snapshot run --week <YYYY-MM-DD> --dst <local:<path>|s3://<bucket>> [--in <file>] [--dry-run] [--limit-intakes <N>]

Options:
  --week <YYYY-MM-DD>   Monday of the target week (default: current Monday in UTC+8)
  --dst <destination>   local:<path> or s3://<bucket> (required)
  --in <file>           read the campus JSON payload from a file (plain or gzip);
                        without it, performs one GET to the campus weektimetable object
  --dry-run             perform no puts and create no directories; report the counts
  --limit-intakes <N>   process only the first N distinct intakes, sorted ascending
  --help                show this help

Exit codes: 0 ok, 1 data/store failure (fail-closed), 2 usage/config error.
S3 configuration comes from APU_SNAPSHOT_S3_ENDPOINT, APU_SNAPSHOT_S3_REGION,
APU_SNAPSHOT_S3_ACCESS_KEY and APU_SNAPSHOT_S3_SECRET_KEY; the bucket named by
--dst s3://<bucket> overrides APU_SNAPSHOT_S3_BUCKET when present.";

/// Failure classification. Usage errors exit 2; data and store errors exit 1.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ErrorKind {
    Usage,
    Data,
    Store,
}

impl ErrorKind {
    pub fn exit_code(self) -> i32 {
        match self {
            ErrorKind::Usage => 2,
            ErrorKind::Data | ErrorKind::Store => 1,
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SnapshotError {
    kind: ErrorKind,
    message: String,
}

impl SnapshotError {
    pub fn usage(message: impl Into<String>) -> Self {
        Self {
            kind: ErrorKind::Usage,
            message: message.into(),
        }
    }

    pub fn data(message: impl Into<String>) -> Self {
        Self {
            kind: ErrorKind::Data,
            message: message.into(),
        }
    }

    pub fn store(message: impl Into<String>) -> Self {
        Self {
            kind: ErrorKind::Store,
            message: message.into(),
        }
    }

    pub fn kind(&self) -> ErrorKind {
        self.kind
    }

    pub fn message(&self) -> &str {
        &self.message
    }
}

impl fmt::Display for SnapshotError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(&self.message)
    }
}

impl std::error::Error for SnapshotError {}

pub type Result<T> = std::result::Result<T, SnapshotError>;

pub fn sha256_hex(data: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(data);
    format!("{:x}", hasher.finalize())
}

/// Parses a strict `YYYY-MM-DD` date: exactly ten ASCII characters with dashes in
/// positions 4 and 7 and digits elsewhere, denoting a real calendar date.
pub fn parse_strict_date(value: &str) -> std::result::Result<NaiveDate, String> {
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
        return Err(format!("expected YYYY-MM-DD, got {value:?}"));
    }
    NaiveDate::parse_from_str(value, "%Y-%m-%d")
        .map_err(|error| format!("invalid calendar date {value:?}: {error}"))
}

/// Parses a `DATESTAMP_ISO` value. Takes the whole string when it is exactly ten
/// characters; when longer, takes the first ten characters only if the eleventh
/// character is `T` (the ISO timestamp separator). Anything else is rejected.
pub fn parse_datestamp_iso(value: &str) -> std::result::Result<NaiveDate, String> {
    let trimmed = value.trim();
    if !trimmed.is_ascii() {
        return Err(format!("value is not ASCII: {value:?}"));
    }
    let candidate = if trimmed.len() > 10 {
        if trimmed.as_bytes()[10] == b'T' {
            &trimmed[..10]
        } else {
            return Err(format!(
                "value must be YYYY-MM-DD optionally followed by T...: {value:?}"
            ));
        }
    } else {
        trimmed
    };
    parse_strict_date(candidate)
}

/// Normalises a time to 24-hour `HH:MM`. Accepts `%I:%M %p` (after trimming and
/// upper-casing, so `12:00 AM` becomes `00:00` and `12:00 PM` becomes `12:00`) or
/// `%H:%M` (passed through, zero-padded).
pub fn parse_time_to_hhmm(value: &str) -> std::result::Result<String, String> {
    let normalized = value.trim().to_uppercase();
    if let Ok(time) = NaiveTime::parse_from_str(&normalized, "%I:%M %p") {
        return Ok(time.format("%H:%M").to_string());
    }
    if let Ok(time) = NaiveTime::parse_from_str(&normalized, "%H:%M") {
        return Ok(time.format("%H:%M").to_string());
    }
    Err(format!("unparseable time {value:?}"))
}

/// Monday of the week containing `date` (Monday = 0 offset).
pub fn monday_of(date: NaiveDate) -> NaiveDate {
    date - Duration::days(date.weekday().num_days_from_monday() as i64)
}

/// Current APU week Monday for a UTC instant: shift to UTC+8, then take that
/// date's Monday. The CLI uses `Utc::now()`; tests pin fixed instants.
pub fn apu_week_monday_from_utc(now_utc: DateTime<Utc>) -> NaiveDate {
    monday_of((now_utc + Duration::hours(8)).date_naive())
}

/// Decodes a campus payload: gzip when the bytes start with the `1f 8b` magic,
/// otherwise the bytes are returned unchanged. The workspace reqwest config has
/// no gzip decoding feature, so decompression happens here for both fetched and
/// `--in` inputs.
pub fn decode_payload(bytes: &[u8]) -> Result<Vec<u8>> {
    if bytes.starts_with(&[0x1f, 0x8b]) {
        let mut decoder = flate2::read::GzDecoder::new(bytes);
        let mut decoded = Vec::new();
        decoder
            .read_to_end(&mut decoded)
            .map_err(|error| SnapshotError::data(format!("gzip payload decode failed: {error}")))?;
        Ok(decoded)
    } else {
        Ok(bytes.to_vec())
    }
}

/// Fetches the campus week-timetable payload with exactly one GET and returns the
/// decoded JSON bytes. There are deliberately no retries: a retry would be a
/// second request against the one-GET budget of a live run.
pub fn fetch_campus_payload() -> Result<Vec<u8>> {
    let client = reqwest::blocking::Client::builder()
        .timeout(StdDuration::from_secs(30))
        .build()
        .map_err(|error| SnapshotError::store(format!("failed to build HTTP client: {error}")))?;
    // The server need not be asked for gzip (decode_payload handles the magic),
    // but advertising it keeps the transfer near the measured ~1.3 MB gzipped size
    // instead of the ~19 MB decoded JSON when the object is served encoded.
    let response = client
        .get(CAMPUS_URL)
        .header(reqwest::header::ACCEPT_ENCODING, "gzip")
        .header(reqwest::header::USER_AGENT, "apu-snapshot/0.1.0")
        .send()
        .map_err(|error| SnapshotError::store(format!("campus fetch failed: {error}")))?;
    let status = response.status();
    if !status.is_success() {
        return Err(SnapshotError::store(format!(
            "campus fetch failed: HTTP {}",
            status.as_u16()
        )));
    }
    let bytes = response
        .bytes()
        .map_err(|error| SnapshotError::store(format!("campus fetch failed: {error}")))?;
    decode_payload(&bytes)
}

/// One strictly validated input row, with times already normalised to `HH:MM`.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct NormalizedRow {
    pub intake: String,
    pub group: String,
    pub date: NaiveDate,
    pub start: String,
    pub end: String,
    pub modid: String,
    pub module_name: String,
    pub room: String,
    pub location: String,
    pub lecturer_name: String,
    pub lectid: String,
    pub class_code: String,
    pub color: String,
}

fn field_string(
    object: &serde_json::Map<String, serde_json::Value>,
    key: &str,
    row_index: usize,
) -> Result<Option<String>> {
    match object.get(key) {
        None | Some(serde_json::Value::Null) => Ok(None),
        Some(serde_json::Value::String(value)) => Ok(Some(value.clone())),
        Some(_) => Err(SnapshotError::data(format!(
            "row index {row_index}: field {key} must be a string"
        ))),
    }
}

/// Strictly parses the decoded campus JSON payload.
///
/// Every row must be an object with non-empty (after trimming) `INTAKE`,
/// `GROUPING`, `MODID` and `ROOM`, a `DATESTAMP_ISO` accepted by
/// [`parse_datestamp_iso`], and `TIME_FROM`/`TIME_TO` accepted by
/// [`parse_time_to_hhmm`] with end strictly after start. The optional fields
/// `MODULE_NAME`, `LOCATION`, `NAME` (as lecturer name), `LECTID`, `CLASS_CODE`
/// and `COLOR` default to `""` when missing or null. Any malformed row aborts
/// the whole parse; the error identifies the 0-based row index and the field,
/// and never includes row payloads beyond the offending time value.
pub fn parse_rows(bytes: &[u8]) -> Result<Vec<NormalizedRow>> {
    let value: serde_json::Value = serde_json::from_slice(bytes)
        .map_err(|error| SnapshotError::data(format!("input is not valid JSON: {error}")))?;
    let array = value.as_array().ok_or_else(|| {
        SnapshotError::data("top-level JSON value must be an array of row objects")
    })?;

    let mut rows = Vec::with_capacity(array.len());
    for (row_index, item) in array.iter().enumerate() {
        let object = item.as_object().ok_or_else(|| {
            SnapshotError::data(format!("row index {row_index}: row must be a JSON object"))
        })?;

        let required = |key: &str| -> Result<String> {
            let raw = field_string(object, key, row_index)?.ok_or_else(|| {
                SnapshotError::data(format!("row index {row_index}: field {key} is required"))
            })?;
            let trimmed = raw.trim().to_owned();
            if trimmed.is_empty() {
                return Err(SnapshotError::data(format!(
                    "row index {row_index}: field {key} must be non-empty"
                )));
            }
            Ok(trimmed)
        };
        let optional = |key: &str| -> Result<String> {
            Ok(field_string(object, key, row_index)?.unwrap_or_default())
        };

        let intake = required("INTAKE")?;
        let group = required("GROUPING")?;
        let modid = required("MODID")?;
        let room = required("ROOM")?;

        let datestamp_raw = field_string(object, "DATESTAMP_ISO", row_index)?.ok_or_else(|| {
            SnapshotError::data(format!(
                "row index {row_index}: field DATESTAMP_ISO is required"
            ))
        })?;
        let date = parse_datestamp_iso(&datestamp_raw).map_err(|reason| {
            SnapshotError::data(format!(
                "row index {row_index}: field DATESTAMP_ISO: {reason}"
            ))
        })?;

        let parse_time_field = |key: &str| -> Result<String> {
            let raw = field_string(object, key, row_index)?.ok_or_else(|| {
                SnapshotError::data(format!("row index {row_index}: field {key} is required"))
            })?;
            parse_time_to_hhmm(&raw).map_err(|reason| {
                SnapshotError::data(format!("row index {row_index}: field {key}: {reason}"))
            })
        };
        let start = parse_time_field("TIME_FROM")?;
        let end = parse_time_field("TIME_TO")?;
        if end <= start {
            return Err(SnapshotError::data(format!(
                "row index {row_index}: TIME_TO ({end}) must be after TIME_FROM ({start})"
            )));
        }

        rows.push(NormalizedRow {
            intake,
            group,
            date,
            start,
            end,
            modid,
            module_name: optional("MODULE_NAME")?,
            room,
            location: optional("LOCATION")?,
            lecturer_name: optional("NAME")?,
            lectid: optional("LECTID")?,
            class_code: optional("CLASS_CODE")?,
            color: optional("COLOR")?,
        });
    }
    Ok(rows)
}

/// Escapes one slug component: `_` becomes `__` first, then any character outside
/// `[A-Za-z0-9._-]` becomes `_`.
pub fn escape_slug_component(value: &str) -> String {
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

/// Intake slug: the escaped intake plus `-` and the first 12 hex characters of
/// `sha256(intake)`. The suffix keeps distinct intakes distinct even when the
/// escaping maps two different raw strings onto the same escaped form.
pub fn intake_slug(intake: &str) -> String {
    format!(
        "{}-{}",
        escape_slug_component(intake),
        &sha256_hex(intake.as_bytes())[..12]
    )
}

/// Group slug: the same escaping as [`escape_slug_component`] without a hash
/// suffix (groups are short codes such as `G1`). Two exotic group strings that
/// differ only at characters replaced by `_` could collide; see the crate README.
pub fn group_slug(group: &str) -> String {
    escape_slug_component(group)
}

/// One row of a slice document. Field order is the serialisation order.
#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
pub struct SliceRow {
    pub date: String,
    pub start: String,
    pub end: String,
    pub modid: String,
    pub module_name: String,
    pub room: String,
    pub location: String,
    pub lecturer_name: String,
    pub lectid: String,
    pub class_code: String,
    pub color: String,
}

/// The deterministic slice document stored at a content-addressed key.
#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
pub struct SliceDoc {
    pub schema_version: u32,
    pub intake: String,
    pub group: String,
    pub week_start: String,
    pub week_end: String,
    pub rows: Vec<SliceRow>,
}

/// The `latest.json` pointer document for one (intake, group).
#[derive(Clone, Debug, PartialEq, Eq, Serialize)]
pub struct PointerDoc {
    pub schema_version: u32,
    pub intake: String,
    pub group: String,
    pub week_start: String,
    pub week_end: String,
    pub generated_at: String,
    pub hash: String,
    pub row_count: usize,
}

/// A fully computed slice ready to be compared with and written to a store.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ComputedSlice {
    pub intake: String,
    pub group: String,
    pub week_start: NaiveDate,
    pub week_end: NaiveDate,
    pub hash: String,
    pub slice_bytes: Vec<u8>,
    pub slice_key: String,
    pub pointer_key: String,
    pub row_count: usize,
    pub dropped_dedupe: usize,
}

/// Validates source coverage for the target week and returns the week end
/// (Sunday). Fails closed unless the source max date is on/after the week end,
/// the source min date is on/before the week start, and at least one row falls
/// in the target week. Runs before any store access.
pub fn validate_coverage(rows: &[NormalizedRow], week_start: NaiveDate) -> Result<NaiveDate> {
    let week_end = week_start + Duration::days(6);
    let Some(min_date) = rows.iter().map(|row| row.date).min() else {
        return Err(SnapshotError::data(
            "source coverage is empty: no input rows",
        ));
    };
    let max_date = rows
        .iter()
        .map(|row| row.date)
        .max()
        .expect("non-empty check above");
    if max_date < week_end {
        return Err(SnapshotError::data(format!(
            "source coverage ends {max_date} before target week end {week_end}"
        )));
    }
    if min_date > week_start {
        return Err(SnapshotError::data(format!(
            "source coverage starts {min_date} after target week start {week_start}"
        )));
    }
    if !rows
        .iter()
        .any(|row| row.date >= week_start && row.date <= week_end)
    {
        return Err(SnapshotError::data(format!(
            "no source rows in target week {week_start}..={week_end}"
        )));
    }
    Ok(week_end)
}

/// Validates that `week_start` is a Monday, validates coverage, then computes
/// every (intake, group) slice for the week: rows are kept when their
/// DATESTAMP_ISO Monday equals `week_start`, sorted within the group by
/// (date, start, end, modid, room, lecturer_name, class_code) with the remaining
/// fields appended as deterministic tie-breakers, and de-duplicated on adjacent
/// (date, start, modid) keys keeping the first row in that order. Returns the
/// slices in (intake, group) order plus the total number of dropped duplicates
/// across all groups (before any `--limit-intakes` filtering).
pub fn build_slices(
    rows: &[NormalizedRow],
    week_start: NaiveDate,
) -> Result<(Vec<ComputedSlice>, usize)> {
    if week_start.weekday() != Weekday::Mon {
        return Err(SnapshotError::usage(format!(
            "--week {week_start} is not a Monday"
        )));
    }
    let week_end = validate_coverage(rows, week_start)?;

    let mut grouped: BTreeMap<(String, String), Vec<NormalizedRow>> = BTreeMap::new();
    for row in rows {
        if monday_of(row.date) == week_start {
            grouped
                .entry((row.intake.clone(), row.group.clone()))
                .or_default()
                .push(row.clone());
        }
    }

    let week_start_text = week_start.format("%Y-%m-%d").to_string();
    let week_end_text = week_end.format("%Y-%m-%d").to_string();
    let mut slices = Vec::with_capacity(grouped.len());
    let mut total_dropped = 0usize;

    for ((intake, group), mut group_rows) in grouped {
        group_rows.sort_by(|left, right| {
            (
                left.date,
                &left.start,
                &left.end,
                &left.modid,
                &left.room,
                &left.lecturer_name,
                &left.class_code,
                // Extra tie-breakers after the specified sort key keep the output
                // identical for any input row order even when the specified keys tie.
                &left.module_name,
                &left.location,
                &left.lectid,
                &left.color,
            )
                .cmp(&(
                    right.date,
                    &right.start,
                    &right.end,
                    &right.modid,
                    &right.room,
                    &right.lecturer_name,
                    &right.class_code,
                    &right.module_name,
                    &right.location,
                    &right.lectid,
                    &right.color,
                ))
        });

        let mut slice_rows: Vec<SliceRow> = Vec::with_capacity(group_rows.len());
        let mut dropped = 0usize;
        let mut previous_key: Option<(NaiveDate, String, String)> = None;
        for row in group_rows {
            let key = (row.date, row.start.clone(), row.modid.clone());
            if previous_key.as_ref() == Some(&key) {
                dropped += 1;
                continue;
            }
            previous_key = Some(key);
            slice_rows.push(SliceRow {
                date: row.date.format("%Y-%m-%d").to_string(),
                start: row.start,
                end: row.end,
                modid: row.modid,
                module_name: row.module_name,
                room: row.room,
                location: row.location,
                lecturer_name: row.lecturer_name,
                lectid: row.lectid,
                class_code: row.class_code,
                color: row.color,
            });
        }
        total_dropped += dropped;

        let document = SliceDoc {
            schema_version: SCHEMA_VERSION,
            intake: intake.clone(),
            group: group.clone(),
            week_start: week_start_text.clone(),
            week_end: week_end_text.clone(),
            rows: slice_rows,
        };
        let slice_bytes = serde_json::to_vec(&document)
            .map_err(|error| SnapshotError::data(format!("slice serialisation failed: {error}")))?;
        let hash = sha256_hex(&slice_bytes);
        let intake_slug = intake_slug(&intake);
        let group_slug = group_slug(&group);
        slices.push(ComputedSlice {
            row_count: document.rows.len(),
            slice_key: format!("slices/{intake_slug}/{group_slug}/{week_start_text}/{hash}.json"),
            pointer_key: format!("pointers/{intake_slug}/{group_slug}/latest.json"),
            intake,
            group,
            week_start,
            week_end,
            hash,
            slice_bytes,
            dropped_dedupe: dropped,
        });
    }

    Ok((slices, total_dropped))
}

/// Options for one run.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct JobOptions {
    pub week_start: NaiveDate,
    pub dry_run: bool,
    pub limit_intakes: Option<usize>,
}

/// Deterministic run summary. Slice counters classify each processed group by
/// what the slice `get` observed: `slices_new` = object absent, `slices_changed`
/// = object present with different bytes under the same content-addressed key
/// (only possible after corruption, counted rather than trusted),
/// `slices_unchanged` = object present with identical bytes. `pointers_written`
/// counts actual pointer puts, so it is always 0 on a dry run;
/// `pointers_unchanged` counts pointers whose week_start and hash already match.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Summary {
    pub rows_in: usize,
    pub rows_dropped_dedupe: usize,
    pub slices_new: usize,
    pub slices_changed: usize,
    pub slices_unchanged: usize,
    pub pointers_written: usize,
    pub pointers_unchanged: usize,
    pub dry_run: bool,
    pub wall_seconds: f64,
}

impl fmt::Display for Summary {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(
            formatter,
            "rows_in={}\nrows_dropped_dedupe={}\nslices_new={}\nslices_changed={}\nslices_unchanged={}\npointers_written={}\npointers_unchanged={}\ndry_run={}\nwall_seconds={:.3}",
            self.rows_in,
            self.rows_dropped_dedupe,
            self.slices_new,
            self.slices_changed,
            self.slices_unchanged,
            self.pointers_written,
            self.pointers_unchanged,
            self.dry_run,
            self.wall_seconds
        )
    }
}

/// Outcome of a run that reached the store phase. Per-group failures are
/// collected in `group_errors` (one entry per failed group, prefixed with its
/// intake/group); the caller exits 1 when the list is non-empty.
#[derive(Clone, Debug, PartialEq)]
pub struct RunOutcome {
    pub summary: Summary,
    pub group_errors: Vec<String>,
}

fn pointer_matches(bytes: &[u8], week_start: &str, hash: &str) -> bool {
    let Ok(value) = serde_json::from_slice::<serde_json::Value>(bytes) else {
        return false;
    };
    value.get("week_start").and_then(serde_json::Value::as_str) == Some(week_start)
        && value.get("hash").and_then(serde_json::Value::as_str) == Some(hash)
}

/// Runs one snapshot job against `store`.
///
/// Order of operations is part of the safety contract: the week Monday check,
/// coverage validation and slice computation all happen before the first store
/// call, so a fail-closed error writes nothing. `--limit-intakes` keeps the
/// first N distinct intakes (sorted ascending, among the computed slices) and
/// `rows_dropped_dedupe` counts only duplicates dropped inside retained slices.
/// Per group, the slice is put first (when absent or different) and the pointer
/// is compared and put only after the slice put succeeds; a slice failure skips
/// that group's pointer, records an error, and processing continues with the
/// next group. On a dry run no `put` is issued and no directory is created
/// (store `get`s are still performed to compute the counts). `now` supplies the
/// pointer `generated_at` timestamp; the CLI passes `Utc::now`.
pub fn run_job(
    store: &dyn SnapshotStore,
    rows: &[NormalizedRow],
    opts: &JobOptions,
    now: &dyn Fn() -> DateTime<Utc>,
) -> Result<RunOutcome> {
    let started = Instant::now();

    let (mut slices, _dropped_all) = build_slices(rows, opts.week_start)?;

    if let Some(limit) = opts.limit_intakes {
        if limit == 0 {
            return Err(SnapshotError::usage("--limit-intakes must be at least 1"));
        }
        let distinct: BTreeSet<String> = slices.iter().map(|slice| slice.intake.clone()).collect();
        let allowed: BTreeSet<String> = distinct.into_iter().take(limit).collect();
        slices.retain(|slice| allowed.contains(&slice.intake));
    }

    let mut summary = Summary {
        rows_in: rows.len(),
        rows_dropped_dedupe: slices.iter().map(|slice| slice.dropped_dedupe).sum(),
        dry_run: opts.dry_run,
        ..Summary::default()
    };
    let mut group_errors: Vec<String> = Vec::new();

    for slice in &slices {
        let label = format!("{}/{}", slice.intake, slice.group);
        let week_start_text = slice.week_start.format("%Y-%m-%d").to_string();

        let existing_slice = match store.get(&slice.slice_key) {
            Ok(existing) => existing,
            Err(error) => {
                group_errors.push(format!("{label}: slice get failed: {error}"));
                continue;
            }
        };

        let needs_put = match &existing_slice {
            None => {
                summary.slices_new += 1;
                true
            }
            Some(bytes) if *bytes == slice.slice_bytes => {
                summary.slices_unchanged += 1;
                false
            }
            Some(_) => {
                summary.slices_changed += 1;
                true
            }
        };

        if needs_put && !opts.dry_run {
            if let Err(error) = store.put(&slice.slice_key, &slice.slice_bytes) {
                group_errors.push(format!("{label}: slice put failed: {error}"));
                continue;
            }
        }

        let existing_pointer = match store.get(&slice.pointer_key) {
            Ok(existing) => existing,
            Err(error) => {
                group_errors.push(format!("{label}: pointer get failed: {error}"));
                continue;
            }
        };

        let unchanged = existing_pointer
            .as_deref()
            .is_some_and(|bytes| pointer_matches(bytes, &week_start_text, &slice.hash));
        if unchanged {
            summary.pointers_unchanged += 1;
            continue;
        }

        if !opts.dry_run {
            let pointer = PointerDoc {
                schema_version: SCHEMA_VERSION,
                intake: slice.intake.clone(),
                group: slice.group.clone(),
                week_start: week_start_text,
                week_end: slice.week_end.format("%Y-%m-%d").to_string(),
                generated_at: now().format("%Y-%m-%dT%H:%M:%SZ").to_string(),
                hash: slice.hash.clone(),
                row_count: slice.row_count,
            };
            let pointer_bytes = match serde_json::to_vec(&pointer) {
                Ok(bytes) => bytes,
                Err(error) => {
                    group_errors.push(format!("{label}: pointer serialisation failed: {error}"));
                    continue;
                }
            };
            if let Err(error) = store.put(&slice.pointer_key, &pointer_bytes) {
                group_errors.push(format!("{label}: pointer put failed: {error}"));
                continue;
            }
            summary.pointers_written += 1;
        }
    }

    summary.wall_seconds = started.elapsed().as_secs_f64();
    Ok(RunOutcome {
        summary,
        group_errors,
    })
}

/// Destination parsed from `--dst`.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Dst {
    Local(PathBuf),
    S3(String),
}

pub fn parse_dst(value: &str) -> Result<Dst> {
    if let Some(path) = value.strip_prefix("local:") {
        if path.is_empty() {
            return Err(SnapshotError::usage(
                "--dst local:<path> requires a non-empty path",
            ));
        }
        return Ok(Dst::Local(PathBuf::from(path)));
    }
    if let Some(bucket) = value.strip_prefix("s3://") {
        let bucket = bucket.trim_end_matches('/');
        if bucket.is_empty() || bucket.contains('/') {
            return Err(SnapshotError::usage(format!(
                "invalid --dst {value:?}: expected s3://<bucket>"
            )));
        }
        return Ok(Dst::S3(bucket.to_owned()));
    }
    Err(SnapshotError::usage(format!(
        "invalid --dst {value:?}: expected local:<path> or s3://<bucket>"
    )))
}

/// Parsed command-line arguments for the `run` subcommand (Monday validation of
/// `--week` happens in the run itself, so this parser accepts any well-formed date).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CliArgs {
    pub week: Option<NaiveDate>,
    pub dst: Dst,
    pub input: Option<PathBuf>,
    pub dry_run: bool,
    pub limit_intakes: Option<usize>,
}

pub fn parse_cli_args(args: &[String]) -> Result<CliArgs> {
    let mut week: Option<NaiveDate> = None;
    let mut dst: Option<Dst> = None;
    let mut input: Option<PathBuf> = None;
    let mut dry_run = false;
    let mut limit_intakes: Option<usize> = None;

    let mut index = 0usize;
    while index < args.len() {
        let arg = &args[index];
        let (flag, inline_value) = match arg.split_once('=') {
            Some((name, value)) if name.starts_with("--") => {
                (name.to_owned(), Some(value.to_owned()))
            }
            _ => (arg.clone(), None),
        };
        let mut take_value = |flag_name: &str| -> Result<String> {
            if let Some(value) = &inline_value {
                return Ok(value.clone());
            }
            index += 1;
            args.get(index)
                .cloned()
                .ok_or_else(|| SnapshotError::usage(format!("{flag_name} requires a value")))
        };

        match flag.as_str() {
            "--week" => {
                let value = take_value("--week")?;
                week = Some(parse_strict_date(&value).map_err(|reason| {
                    SnapshotError::usage(format!("invalid --week {value:?}: {reason}"))
                })?);
            }
            "--dst" => {
                let value = take_value("--dst")?;
                dst = Some(parse_dst(&value)?);
            }
            "--in" => {
                let value = take_value("--in")?;
                input = Some(PathBuf::from(value));
            }
            "--limit-intakes" => {
                let value = take_value("--limit-intakes")?;
                let parsed: usize = value.parse().map_err(|_| {
                    SnapshotError::usage(format!(
                        "invalid --limit-intakes {value:?}: expected a positive integer"
                    ))
                })?;
                if parsed == 0 {
                    return Err(SnapshotError::usage("--limit-intakes must be at least 1"));
                }
                limit_intakes = Some(parsed);
            }
            "--dry-run" => {
                if inline_value.is_some() {
                    return Err(SnapshotError::usage("--dry-run takes no value"));
                }
                dry_run = true;
            }
            "--help" | "-h" => {
                return Err(SnapshotError::usage(
                    "--help is handled by the CLI entry point",
                ));
            }
            other => {
                return Err(SnapshotError::usage(format!(
                    "unexpected argument {other:?}"
                )));
            }
        }
        index += 1;
    }

    let dst = dst.ok_or_else(|| SnapshotError::usage("--dst is required"))?;
    Ok(CliArgs {
        week,
        dst,
        input,
        dry_run,
        limit_intakes,
    })
}

#[cfg(test)]
mod tests {
    use super::{
        apu_week_monday_from_utc, decode_payload, escape_slug_component, group_slug, intake_slug,
        monday_of, parse_datestamp_iso, parse_strict_date, parse_time_to_hhmm, sha256_hex,
    };
    use chrono::NaiveDate;

    fn date(year: i32, month: u32, day: u32) -> NaiveDate {
        NaiveDate::from_ymd_opt(year, month, day).expect("valid test date")
    }

    #[test]
    fn monday_derivation_covers_sunday_monday_and_wednesday() {
        // Sunday 2026-12-06 belongs to the week starting Monday 2026-11-30.
        assert_eq!(monday_of(date(2026, 12, 6)), date(2026, 11, 30));
        assert_eq!(monday_of(date(2026, 11, 30)), date(2026, 11, 30));
        assert_eq!(monday_of(date(2026, 12, 9)), date(2026, 12, 7));
        assert_eq!(monday_of(date(2026, 12, 7)), date(2026, 12, 7));
    }

    #[test]
    fn apu_default_week_uses_utc_plus_8() {
        let utc = |text: &str| {
            chrono::DateTime::parse_from_rfc3339(text)
                .expect("fixed timestamp")
                .with_timezone(&chrono::Utc)
        };
        // 16:30Z Sunday is already 00:30 Monday in UTC+8.
        assert_eq!(
            apu_week_monday_from_utc(utc("2026-12-06T16:30:00Z")),
            date(2026, 12, 7)
        );
        // 15:59Z Monday is still Monday evening in UTC+8.
        assert_eq!(
            apu_week_monday_from_utc(utc("2026-12-07T15:59:00Z")),
            date(2026, 12, 7)
        );
        // 16:00Z Sunday rolls into the next APU Monday.
        assert_eq!(
            apu_week_monday_from_utc(utc("2026-12-13T16:00:00Z")),
            date(2026, 12, 14)
        );
    }

    #[test]
    fn time_normalisation_handles_12_hour_edge_cases_and_24_hour_passthrough() {
        assert_eq!(parse_time_to_hhmm("12:00 AM").expect("12AM"), "00:00");
        assert_eq!(parse_time_to_hhmm("12:00 PM").expect("12PM"), "12:00");
        assert_eq!(parse_time_to_hhmm("02:45 PM").expect("pm"), "14:45");
        assert_eq!(parse_time_to_hhmm("14:45").expect("24h"), "14:45");
        assert_eq!(parse_time_to_hhmm(" 9:05 am ").expect("trim/case"), "09:05");
        assert_eq!(parse_time_to_hhmm("00:30").expect("midnight 24h"), "00:30");
        assert!(parse_time_to_hhmm("25:00").is_err());
        assert!(
            parse_time_to_hhmm("9:00").is_ok(),
            "single-digit 24h hour is accepted"
        );
        assert!(parse_time_to_hhmm("13:00 PM").is_err());
        assert!(parse_time_to_hhmm("noon").is_err());
        assert!(parse_time_to_hhmm("").is_err());
    }

    #[test]
    fn sha256_hex_matches_the_abc_test_vector() {
        assert_eq!(
            sha256_hex(b"abc"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
    }

    #[test]
    fn slug_escaping_pins_escape_first_then_replace() {
        assert_eq!(escape_slug_component("AB_C/D E.F-G"), "AB__C_D_E.F-G");
        assert_eq!(
            escape_slug_component("already__double"),
            "already____double"
        );
        assert_eq!(group_slug("G1"), "G1");
        assert_eq!(group_slug("G_1"), "G__1");
        assert_eq!(group_slug("G/1"), "G_1");

        let intake = "AB_C/D";
        let slug = intake_slug(intake);
        let expected_suffix = &sha256_hex(intake.as_bytes())[..12];
        assert_eq!(slug, format!("AB__C_D-{expected_suffix}"));
        assert_eq!(expected_suffix.len(), 12);
        assert!(expected_suffix.chars().all(|c| c.is_ascii_hexdigit()));
    }

    #[test]
    fn strict_date_and_datestamp_prefix_rules() {
        assert_eq!(
            parse_strict_date("2026-12-07").expect("date"),
            date(2026, 12, 7)
        );
        assert!(parse_strict_date("2026-12-7").is_err());
        assert!(parse_strict_date("2026-13-01").is_err());
        assert!(parse_strict_date("2026/12/07").is_err());

        assert_eq!(
            parse_datestamp_iso("2026-12-07").expect("plain"),
            date(2026, 12, 7)
        );
        assert_eq!(
            parse_datestamp_iso("2026-12-07T09:00:00").expect("tolerant prefix"),
            date(2026, 12, 7)
        );
        assert!(parse_datestamp_iso("2026-12-07 09:00").is_err());
        assert!(parse_datestamp_iso("2026-12-07X09:00").is_err());
        assert!(parse_datestamp_iso("").is_err());
    }

    #[test]
    fn gzip_payload_is_detected_by_magic_bytes() {
        use flate2::{write::GzEncoder, Compression};
        use std::io::Write as _;

        let plain = br#"[{"INTAKE":"A"}]"#;
        let mut encoder = GzEncoder::new(Vec::new(), Compression::default());
        encoder.write_all(plain).expect("write gzip fixture");
        let gzipped = encoder.finish().expect("finish gzip fixture");
        assert!(gzipped.starts_with(&[0x1f, 0x8b]));

        assert_eq!(decode_payload(&gzipped).expect("decode"), plain.as_slice());
        assert_eq!(
            decode_payload(plain).expect("plain passthrough"),
            plain.as_slice()
        );
    }
}
