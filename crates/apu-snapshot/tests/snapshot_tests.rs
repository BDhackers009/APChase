use apu_snapshot::{
    build_slices, decode_payload, intake_slug, load_snapshot_state, parse_cli_args, parse_rows,
    parse_strict_date, run_job, validate_coverage, write_snapshot_state_atomic, CountingStore, Dst,
    ErrorKind, JobOptions, LocalStore, NormalizedRow, Result, S3Config, SnapshotError,
    SnapshotState, SnapshotStateEntry, SnapshotStore, STATE_VERSION,
};
use chrono::{DateTime, NaiveDate, Utc};
use std::{
    collections::{BTreeMap, BTreeSet},
    fs,
    path::{Path, PathBuf},
    sync::{
        atomic::{AtomicUsize, Ordering},
        Mutex,
    },
    time::{SystemTime, UNIX_EPOCH},
};

fn week() -> NaiveDate {
    parse_strict_date("2026-12-07").expect("target Monday")
}

fn row(
    intake: &str,
    group: &str,
    date_iso: &str,
    start: &str,
    end: &str,
    modid: &str,
    room: &str,
) -> String {
    format!(
        "{{\"INTAKE\":\"{intake}\",\"GROUPING\":\"{group}\",\"DATESTAMP_ISO\":\"{date_iso}\",\"TIME_FROM\":\"{start}\",\"TIME_TO\":\"{end}\",\"MODID\":\"{modid}\",\"ROOM\":\"{room}\",\"MODULE_NAME\":\"Module {modid}\",\"LOCATION\":\"APU\",\"NAME\":\"Lecturer {modid}\",\"LECTID\":\"L-{modid}\",\"CLASS_CODE\":\"C-{modid}\",\"COLOR\":\"#abc123\"}}"
    )
}

fn payload(rows: &[String]) -> Vec<u8> {
    format!("[{}]", rows.join(",")).into_bytes()
}

fn parsed(rows: &[String]) -> Vec<NormalizedRow> {
    parse_rows(&payload(rows)).expect("synthetic rows parse")
}

/// Rows spanning the previous, target and next Mondays so coverage for the
/// 2026-12-07 week validates. Target week has three groups across two intakes.
fn run_rows() -> Vec<NormalizedRow> {
    parsed(&[
        row(
            "INTAKE_A",
            "G1",
            "2026-11-30T00:00:00",
            "09:00 AM",
            "10:00 AM",
            "MOD000",
            "R-00",
        ),
        row(
            "INTAKE_A",
            "G1",
            "2026-12-07T00:00:00",
            "09:00 AM",
            "10:00 AM",
            "MOD101",
            "R-01",
        ),
        row(
            "INTAKE_A",
            "G2",
            "2026-12-08",
            "10:00 AM",
            "11:00 AM",
            "MOD102",
            "R-02",
        ),
        row(
            "INTAKE_B",
            "G1",
            "2026-12-09T00:00:00",
            "11:00 AM",
            "12:00 PM",
            "MOD201",
            "R-01",
        ),
        row(
            "INTAKE_B",
            "G1",
            "2026-12-14T00:00:00",
            "09:00 AM",
            "10:00 AM",
            "MOD299",
            "R-09",
        ),
    ])
}

fn fixed_now() -> DateTime<Utc> {
    DateTime::parse_from_rfc3339("2026-12-11T02:03:04Z")
        .expect("fixed timestamp")
        .with_timezone(&Utc)
}

fn run_with(
    store: &dyn SnapshotStore,
    rows: &[NormalizedRow],
    dry_run: bool,
    limit_intakes: Option<usize>,
) -> apu_snapshot::RunOutcome {
    run_with_state(store, rows, dry_run, limit_intakes, None, false)
}

fn run_with_state(
    store: &dyn SnapshotStore,
    rows: &[NormalizedRow],
    dry_run: bool,
    limit_intakes: Option<usize>,
    state_path: Option<PathBuf>,
    reconcile: bool,
) -> apu_snapshot::RunOutcome {
    let options = JobOptions {
        week_start: week(),
        dry_run,
        limit_intakes,
        state_path,
        reconcile,
    };
    let now = || fixed_now();
    run_job(store, rows, &options, &now).expect("run completes")
}

fn state_entry_for(intake: &str, group: &str, hash: &str) -> SnapshotStateEntry {
    SnapshotStateEntry {
        intake: intake.to_owned(),
        group: group.to_owned(),
        week_start: "2026-12-07".to_owned(),
        hash: hash.to_owned(),
        pointer_written_at: "2026-12-11T02:03:04Z".to_owned(),
    }
}

fn load_state_entries(path: &Path) -> Vec<SnapshotStateEntry> {
    let loaded = load_snapshot_state(path);
    assert_eq!(loaded.warning, None, "state file must load cleanly");
    assert_eq!(loaded.state.state_version, STATE_VERSION);
    loaded.state.entries
}

#[derive(Default)]
struct FakeStore {
    map: Mutex<BTreeMap<String, Vec<u8>>>,
    ops: Mutex<Vec<String>>,
    fail_puts: Mutex<BTreeSet<String>>,
}

impl FakeStore {
    fn new() -> Self {
        Self::default()
    }

    fn seed(&self, key: &str, bytes: &[u8]) {
        self.map
            .lock()
            .expect("fake store lock")
            .insert(key.to_owned(), bytes.to_vec());
    }

    fn stored(&self, key: &str) -> Option<Vec<u8>> {
        self.map.lock().expect("fake store lock").get(key).cloned()
    }

    fn fail_put(&self, key: &str) {
        self.fail_puts
            .lock()
            .expect("fake store lock")
            .insert(key.to_owned());
    }

    fn clear_fail_puts(&self) {
        self.fail_puts.lock().expect("fake store lock").clear();
    }

    fn ops(&self) -> Vec<String> {
        self.ops.lock().expect("fake store lock").clone()
    }

    fn clear_ops(&self) {
        self.ops.lock().expect("fake store lock").clear();
    }
}

impl SnapshotStore for FakeStore {
    fn get(&self, key: &str) -> Result<Option<Vec<u8>>> {
        self.ops
            .lock()
            .expect("fake store lock")
            .push(format!("get {key}"));
        Ok(self.stored(key))
    }

    fn put(&self, key: &str, bytes: &[u8]) -> Result<()> {
        self.ops
            .lock()
            .expect("fake store lock")
            .push(format!("put {key}"));
        if self
            .fail_puts
            .lock()
            .expect("fake store lock")
            .contains(key)
        {
            return Err(SnapshotError::store("injected put failure"));
        }
        self.seed(key, bytes);
        Ok(())
    }
}

struct TestDir(PathBuf);

impl TestDir {
    fn new() -> Self {
        static NEXT: AtomicUsize = AtomicUsize::new(0);
        let nonce = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .expect("system clock after epoch")
            .as_nanos();
        let sequence = NEXT.fetch_add(1, Ordering::Relaxed);
        let path = std::env::temp_dir().join(format!(
            "apu-snapshot-test-{}-{nonce}-{sequence}",
            std::process::id()
        ));
        fs::create_dir_all(&path).expect("create test dir");
        Self(path)
    }
}

impl Drop for TestDir {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

fn args(values: &[&str]) -> Vec<String> {
    values.iter().map(|value| (*value).to_owned()).collect()
}

#[test]
fn fixture_rows_slice_with_dedupe_and_time_normalisation() {
    let bytes = decode_payload(include_bytes!("fixtures/sample.json")).expect("fixture decodes");
    let rows = parse_rows(&bytes).expect("fixture parses");
    assert_eq!(rows.len(), 8);

    // Optional fields missing on the MOD103 row default to empty strings.
    let sparse = rows
        .iter()
        .find(|row| row.modid == "MOD103")
        .expect("sparse fixture row");
    assert_eq!(sparse.module_name, "");
    assert_eq!(sparse.lecturer_name, "");
    assert_eq!(sparse.location, "");

    let (slices, dropped_total) = build_slices(&rows, week()).expect("fixture slices build");
    assert_eq!(slices.len(), 3);
    assert_eq!(dropped_total, 1);
    let lengths: Vec<usize> = slices.iter().map(|slice| slice.row_count).collect();
    assert_eq!(lengths, vec![2, 1, 2]);

    let first = String::from_utf8(slices[0].slice_bytes.clone()).expect("slice is utf8");
    assert!(first.starts_with("{\"schema_version\":1,\"intake\":\"INTAKE_A\",\"group\":\"G1\","));
    assert!(first.contains("\"week_start\":\"2026-12-07\",\"week_end\":\"2026-12-13\""));
    assert!(
        first.contains("\"start\":\"00:00\""),
        "12:00 AM becomes 00:00: {first}"
    );
    assert!(
        first.contains("\"start\":\"14:45\""),
        "02:45 PM becomes 14:45: {first}"
    );
    assert_eq!(slices[0].hash.len(), 64);
    assert!(slices[0].slice_key.starts_with("slices/INTAKE__A-"));
    assert!(slices[0]
        .slice_key
        .ends_with(&format!("/{}.json", slices[0].hash)));
    assert!(slices[0].pointer_key.ends_with("/latest.json"));
}

#[test]
fn dedupe_keeps_first_row_in_sorted_order_and_counts_the_drop() {
    let rows = parsed(&[
        row(
            "INTAKE_A",
            "G1",
            "2026-11-30",
            "09:00 AM",
            "10:00 AM",
            "MOD000",
            "R-00",
        ),
        row(
            "INTAKE_A",
            "G1",
            "2026-12-07",
            "09:00 AM",
            "11:00 AM",
            "MOD101",
            "R-01",
        ),
        row(
            "INTAKE_A",
            "G1",
            "2026-12-07",
            "09:00 AM",
            "10:00 AM",
            "MOD101",
            "R-01",
        ),
        row(
            "INTAKE_A",
            "G1",
            "2026-12-14",
            "09:00 AM",
            "10:00 AM",
            "MOD299",
            "R-09",
        ),
    ]);
    let (slices, dropped) = build_slices(&rows, week()).expect("slices build");
    assert_eq!(dropped, 1);
    assert_eq!(slices.len(), 1);
    assert_eq!(slices[0].row_count, 1);
    let text = String::from_utf8(slices[0].slice_bytes.clone()).expect("slice utf8");
    assert!(
        text.contains("\"end\":\"10:00\""),
        "earlier end sorts first: {text}"
    );
    assert!(!text.contains("\"end\":\"11:00\""));
}

#[test]
fn shuffled_input_produces_identical_slice_bytes_and_hashes() {
    let rows = run_rows();
    let (expected, _) = build_slices(&rows, week()).expect("ordered build");

    let mut shuffled = rows.clone();
    shuffled.reverse();
    shuffled.rotate_left(2);
    let (actual, _) = build_slices(&shuffled, week()).expect("shuffled build");

    assert_eq!(actual, expected);
    for (left, right) in expected.iter().zip(actual.iter()) {
        assert_eq!(left.slice_bytes, right.slice_bytes);
        assert_eq!(left.hash, right.hash);
        assert_eq!(left.slice_key, right.slice_key);
    }
}

#[test]
fn malformed_rows_abort_the_whole_parse_with_row_index() {
    let good = row(
        "INTAKE_A",
        "G1",
        "2026-11-30",
        "09:00 AM",
        "10:00 AM",
        "MOD000",
        "R-00",
    );

    let bad_date = row(
        "INTAKE_A",
        "G1",
        "2026-13-40T00:00:00",
        "09:00 AM",
        "10:00 AM",
        "MOD101",
        "R-01",
    );
    let error = parse_rows(&payload(&[good.clone(), bad_date]))
        .expect_err("unparseable DATESTAMP_ISO must fail");
    assert_eq!(error.kind(), ErrorKind::Data);
    assert!(
        error.message().contains("row index 1"),
        "{}",
        error.message()
    );
    assert!(
        error.message().contains("DATESTAMP_ISO"),
        "{}",
        error.message()
    );

    let empty_room = row(
        "INTAKE_A",
        "G1",
        "2026-12-07",
        "09:00 AM",
        "10:00 AM",
        "MOD101",
        "",
    );
    let error =
        parse_rows(&payload(&[good.clone(), empty_room])).expect_err("empty ROOM must fail");
    assert!(
        error.message().contains("row index 1"),
        "{}",
        error.message()
    );
    assert!(error.message().contains("ROOM"), "{}", error.message());

    let backwards = row(
        "INTAKE_A",
        "G1",
        "2026-12-07",
        "10:00 AM",
        "09:00 AM",
        "MOD101",
        "R-01",
    );
    let error =
        parse_rows(&payload(&[good.clone(), backwards])).expect_err("end before start must fail");
    assert!(
        error.message().contains("row index 1"),
        "{}",
        error.message()
    );
    assert!(error.message().contains("TIME_TO"), "{}", error.message());

    let equal_times = row(
        "INTAKE_A",
        "G1",
        "2026-12-07",
        "10:00 AM",
        "10:00 AM",
        "MOD101",
        "R-01",
    );
    assert!(
        parse_rows(&payload(&[equal_times])).is_err(),
        "end == start must fail"
    );

    let numeric_time = r#"{"INTAKE":"I","GROUPING":"G1","MODID":"M1","ROOM":"R1","DATESTAMP_ISO":"2026-12-07","TIME_FROM":900,"TIME_TO":"10:00 AM"}"#;
    let error = parse_rows(payload(&[numeric_time.to_owned()]).as_slice())
        .expect_err("numeric TIME_FROM must fail");
    assert!(
        error.message().contains("row index 0"),
        "{}",
        error.message()
    );

    let missing_intake = r#"{"GROUPING":"G1","MODID":"M1","ROOM":"R1","DATESTAMP_ISO":"2026-12-07","TIME_FROM":"09:00 AM","TIME_TO":"10:00 AM"}"#;
    assert!(parse_rows(payload(&[missing_intake.to_owned()]).as_slice()).is_err());

    assert!(
        parse_rows(b"[\"oops\"]").is_err(),
        "non-object row must fail"
    );
    assert!(
        parse_rows(b"{\"not\":\"an array\"}").is_err(),
        "non-array top level must fail"
    );
    assert!(parse_rows(b"not json").is_err(), "invalid JSON must fail");
    let _ = good;
}

#[test]
fn coverage_validation_fails_closed_before_any_write() {
    let rows = run_rows();

    // Target week entirely beyond the source max date.
    let beyond = parse_strict_date("2026-12-21").expect("monday");
    let error = build_slices(&rows, beyond).expect_err("beyond coverage must fail");
    assert_eq!(error.kind(), ErrorKind::Data);
    assert!(
        error.message().contains("before target week end"),
        "{}",
        error.message()
    );

    // Partial week: source ends Friday, before the Sunday week end.
    let partial = parsed(&[
        row(
            "INTAKE_A",
            "G1",
            "2026-11-30",
            "09:00 AM",
            "10:00 AM",
            "MOD000",
            "R-00",
        ),
        row(
            "INTAKE_A",
            "G1",
            "2026-12-07",
            "09:00 AM",
            "10:00 AM",
            "MOD101",
            "R-01",
        ),
        row(
            "INTAKE_A",
            "G1",
            "2026-12-11",
            "09:00 AM",
            "10:00 AM",
            "MOD102",
            "R-01",
        ),
    ]);
    let error = validate_coverage(&partial, week()).expect_err("partial week must fail");
    assert_eq!(error.kind(), ErrorKind::Data);

    // Source starts after the week start.
    let late_start = parsed(&[
        row(
            "INTAKE_A",
            "G1",
            "2026-12-08",
            "09:00 AM",
            "10:00 AM",
            "MOD101",
            "R-01",
        ),
        row(
            "INTAKE_A",
            "G1",
            "2026-12-14",
            "09:00 AM",
            "10:00 AM",
            "MOD102",
            "R-01",
        ),
    ]);
    assert!(validate_coverage(&late_start, week()).is_err());

    // No rows at all in the target week (gap week inside coverage).
    let gap = parsed(&[
        row(
            "INTAKE_A",
            "G1",
            "2026-11-30",
            "09:00 AM",
            "10:00 AM",
            "MOD000",
            "R-00",
        ),
        row(
            "INTAKE_A",
            "G1",
            "2026-12-14",
            "09:00 AM",
            "10:00 AM",
            "MOD299",
            "R-09",
        ),
    ]);
    let error = build_slices(&gap, week()).expect_err("gap week has no target rows");
    assert_eq!(error.kind(), ErrorKind::Data);
    assert!(
        error.message().contains("no source rows"),
        "{}",
        error.message()
    );

    // The run-level path must not touch the store when coverage fails.
    let store = FakeStore::new();
    let options = JobOptions {
        week_start: beyond,
        dry_run: false,
        limit_intakes: None,
        state_path: None,
        reconcile: false,
    };
    let now = || fixed_now();
    let error = run_job(&store, &rows, &options, &now).expect_err("coverage failure");
    assert_eq!(error.kind(), ErrorKind::Data);
    assert!(
        store.ops().is_empty(),
        "no store calls before coverage passes"
    );
}

#[test]
fn non_monday_week_is_a_usage_error_at_run_level() {
    let store = FakeStore::new();
    let wednesday = parse_strict_date("2026-12-09").expect("wednesday");
    let options = JobOptions {
        week_start: wednesday,
        dry_run: false,
        limit_intakes: None,
        state_path: None,
        reconcile: false,
    };
    let now = || fixed_now();
    let error = run_job(&store, &run_rows(), &options, &now).expect_err("non-monday must fail");
    assert_eq!(error.kind(), ErrorKind::Usage);
    assert_eq!(error.kind().exit_code(), 2);
    assert!(store.ops().is_empty());
}

#[test]
fn slice_put_precedes_pointer_put_and_second_run_is_unchanged() {
    let rows = run_rows();
    let (slices, _) = build_slices(&rows, week()).expect("slices build");
    assert_eq!(slices.len(), 3);

    let store = FakeStore::new();
    let outcome = run_with(&store, &rows, false, None);
    assert!(
        outcome.group_errors.is_empty(),
        "{:?}",
        outcome.group_errors
    );
    assert_eq!(outcome.summary.rows_in, 5);
    assert_eq!(outcome.summary.rows_dropped_dedupe, 0);
    assert_eq!(outcome.summary.slices_new, 3);
    assert_eq!(outcome.summary.slices_changed, 0);
    assert_eq!(outcome.summary.slices_unchanged, 0);
    assert_eq!(outcome.summary.pointers_written, 3);
    assert_eq!(outcome.summary.pointers_unchanged, 0);
    assert_eq!(
        outcome.summary.object_gets, 6,
        "3 slice gets + 3 pointer gets"
    );
    assert_eq!(
        outcome.summary.object_puts, 6,
        "3 slice puts + 3 pointer puts"
    );
    assert!(!outcome.summary.dry_run);

    let ops = store.ops();
    for slice in &slices {
        let slice_put = format!("put {}", slice.slice_key);
        let pointer_put = format!("put {}", slice.pointer_key);
        let slice_pos = ops
            .iter()
            .position(|op| op == &slice_put)
            .expect("slice put recorded");
        let pointer_pos = ops
            .iter()
            .position(|op| op == &pointer_put)
            .expect("pointer put recorded");
        assert!(
            slice_pos < pointer_pos,
            "slice must be stored before its pointer"
        );

        let pointer_bytes = store.stored(&slice.pointer_key).expect("pointer stored");
        let pointer: serde_json::Value =
            serde_json::from_slice(&pointer_bytes).expect("pointer is json");
        assert_eq!(pointer["schema_version"], 1);
        assert_eq!(pointer["week_start"], "2026-12-07");
        assert_eq!(pointer["week_end"], "2026-12-13");
        assert_eq!(pointer["generated_at"], "2026-12-11T02:03:04Z");
        assert_eq!(pointer["hash"], slice.hash.as_str());
        assert_eq!(pointer["row_count"], slice.row_count);
    }

    store.clear_ops();
    let second = run_with(&store, &rows, false, None);
    assert!(second.group_errors.is_empty());
    assert_eq!(second.summary.slices_new, 0);
    assert_eq!(second.summary.slices_unchanged, 3);
    assert_eq!(second.summary.pointers_written, 0);
    assert_eq!(second.summary.pointers_unchanged, 3);
    assert_eq!(second.summary.object_gets, 6);
    assert_eq!(second.summary.object_puts, 0);
    assert!(
        !store.ops().iter().any(|op| op.starts_with("put ")),
        "unchanged rerun must not put: {:?}",
        store.ops()
    );
}

#[test]
fn slice_put_failure_skips_only_that_groups_pointer() {
    let rows = run_rows();
    let (slices, _) = build_slices(&rows, week()).expect("slices build");
    let failed = &slices[0];

    let store = FakeStore::new();
    store.fail_put(&failed.slice_key);
    let outcome = run_with(&store, &rows, false, None);

    assert_eq!(outcome.group_errors.len(), 1);
    assert!(
        outcome.group_errors[0].contains("INTAKE_A/G1"),
        "{}",
        outcome.group_errors[0]
    );
    assert_eq!(outcome.summary.pointers_written, 2);
    assert!(store.stored(&failed.slice_key).is_none());
    assert!(store.stored(&failed.pointer_key).is_none());
    assert!(
        !store
            .ops()
            .iter()
            .any(|op| op == &format!("put {}", failed.pointer_key)),
        "no pointer put may follow a failed slice put"
    );
    for other in &slices[1..] {
        assert!(
            store.stored(&other.pointer_key).is_some(),
            "other groups still publish"
        );
    }
}

#[test]
fn corrupted_slice_bytes_are_counted_changed_and_rewritten() {
    let rows = run_rows();
    let (slices, _) = build_slices(&rows, week()).expect("slices build");

    let store = FakeStore::new();
    run_with(&store, &rows, false, None);
    store.seed(&slices[0].slice_key, b"corrupt-bytes");
    store.clear_ops();

    let outcome = run_with(&store, &rows, false, None);
    assert!(outcome.group_errors.is_empty());
    assert_eq!(outcome.summary.slices_changed, 1);
    assert_eq!(outcome.summary.slices_unchanged, 2);
    assert_eq!(
        outcome.summary.pointers_written, 0,
        "pointers already match week+hash"
    );
    assert_eq!(outcome.summary.pointers_unchanged, 3);
    assert_eq!(
        store.stored(&slices[0].slice_key),
        Some(slices[0].slice_bytes.clone()),
        "corrupted slice is rewritten with the correct bytes"
    );
    assert_eq!(outcome.summary.object_gets, 6);
    assert_eq!(
        outcome.summary.object_puts, 1,
        "only the corrupted slice is rewritten"
    );
}

#[test]
fn dry_run_puts_nothing_and_limit_intakes_keeps_deterministic_prefix() {
    let rows = run_rows();
    let store = FakeStore::new();
    let outcome = run_with(&store, &rows, true, None);
    assert!(outcome.group_errors.is_empty());
    assert!(outcome.summary.dry_run);
    assert_eq!(outcome.summary.slices_new, 3);
    assert_eq!(outcome.summary.pointers_written, 0);
    assert_eq!(
        outcome.summary.object_gets, 6,
        "dry run still gets slice+pointer per pair"
    );
    assert_eq!(outcome.summary.object_puts, 0, "dry run puts are always 0");
    assert!(
        !store.ops().iter().any(|op| op.starts_with("put ")),
        "dry run must not put: {:?}",
        store.ops()
    );
    assert!(store.ops().iter().all(|op| op.starts_with("get ")));

    let limited_store = FakeStore::new();
    let limited = run_with(&limited_store, &rows, false, Some(1));
    assert_eq!(
        limited.summary.slices_new, 2,
        "only the first sorted intake (its two groups) is processed"
    );
    assert_eq!(limited.summary.pointers_written, 2);
    let ops = limited_store.ops();
    let first_intake = intake_slug("INTAKE_A");
    let second_intake = intake_slug("INTAKE_B");
    assert!(ops.iter().any(|op| op.contains(&first_intake)));
    assert!(!ops.iter().any(|op| op.contains(&second_intake)));

    let zero_store = FakeStore::new();
    let options = JobOptions {
        week_start: week(),
        dry_run: false,
        limit_intakes: Some(0),
        state_path: None,
        reconcile: false,
    };
    let now = || fixed_now();
    let error = run_job(&zero_store, &rows, &options, &now).expect_err("limit 0 is usage");
    assert_eq!(error.kind(), ErrorKind::Usage);
    assert!(zero_store.ops().is_empty());
}

#[test]
fn local_store_round_trips_overwrites_atomically_and_rejects_traversal() {
    let dir = TestDir::new();
    let root = dir.0.join("store");
    let store = LocalStore::new(root.clone());

    assert_eq!(store.get("slices/a/b.json").expect("missing get"), None);
    store.put("slices/a/b.json", b"one").expect("first put");
    assert_eq!(
        store.get("slices/a/b.json").expect("get"),
        Some(b"one".to_vec())
    );
    store.put("slices/a/b.json", b"two").expect("overwrite put");
    assert_eq!(
        store.get("slices/a/b.json").expect("get after overwrite"),
        Some(b"two".to_vec())
    );

    let parent = root.join("slices").join("a");
    let leftovers: Vec<String> = fs::read_dir(&parent)
        .expect("read parent")
        .flatten()
        .map(|entry| entry.file_name().to_string_lossy().into_owned())
        .filter(|name| name.starts_with(".tmp-"))
        .collect();
    assert!(leftovers.is_empty(), "temp files cleaned up: {leftovers:?}");

    assert!(store.put("../escape.txt", b"nope").is_err());
    assert!(!dir.0.join("escape.txt").exists());
    assert!(store.get("slices/../escape.txt").is_err());
}

#[test]
fn dry_run_with_local_store_creates_no_directories() {
    let dir = TestDir::new();
    let root = dir.0.join("absent-store");
    let store = LocalStore::new(root.clone());
    let outcome = run_with(&store, &run_rows(), true, None);
    assert!(outcome.group_errors.is_empty());
    assert_eq!(outcome.summary.slices_new, 3);
    assert_eq!(outcome.summary.pointers_written, 0);
    assert!(
        !root.exists(),
        "dry run must not create the store directory"
    );
}

#[test]
fn cli_argument_parsing_covers_dst_week_and_limits() {
    let cli = parse_cli_args(&args(&[
        "--week",
        "2026-12-07",
        "--dst",
        "local:out/dir",
        "--in",
        "campus.json",
        "--dry-run",
        "--limit-intakes",
        "3",
    ]))
    .expect("valid cli");
    assert_eq!(cli.week, Some(week()));
    assert_eq!(cli.dst, Dst::Local(PathBuf::from("out/dir")));
    assert_eq!(cli.input, Some(PathBuf::from("campus.json")));
    assert!(cli.dry_run);
    assert_eq!(cli.limit_intakes, Some(3));

    let inline =
        parse_cli_args(&args(&["--week=2026-12-07", "--dst=s3://bucket-x"])).expect("inline form");
    assert_eq!(inline.week, Some(week()));
    assert_eq!(inline.dst, Dst::S3("bucket-x".to_owned()));
    assert!(!inline.dry_run);
    assert_eq!(inline.input, None);
    assert_eq!(inline.state_path, None);
    assert!(!inline.reconcile);

    let with_state = parse_cli_args(&args(&[
        "--dst",
        "local:x",
        "--state",
        "state/apu-state.json",
        "--reconcile",
    ]))
    .expect("state and reconcile flags parse");
    assert_eq!(
        with_state.state_path,
        Some(PathBuf::from("state/apu-state.json"))
    );
    assert!(with_state.reconcile);

    let inline_state = parse_cli_args(&args(&["--dst", "local:x", "--state=inline-state.json"]))
        .expect("inline --state parses");
    assert_eq!(
        inline_state.state_path,
        Some(PathBuf::from("inline-state.json"))
    );

    let reconcile_value =
        parse_cli_args(&args(&["--dst", "local:x", "--reconcile=yes"])).expect_err("no value");
    assert_eq!(reconcile_value.kind(), ErrorKind::Usage);

    let missing_state = parse_cli_args(&args(&["--dst", "local:x", "--state"]))
        .expect_err("state requires a value");
    assert_eq!(missing_state.kind(), ErrorKind::Usage);

    let empty_state = parse_cli_args(&args(&["--dst", "local:x", "--state="]))
        .expect_err("empty state path is a usage error");
    assert_eq!(empty_state.kind(), ErrorKind::Usage);

    // A Wednesday parses here; the Monday check is a run-level usage error.
    let wednesday = parse_cli_args(&args(&["--week", "2026-12-09", "--dst", "local:x"]))
        .expect("any date parses");
    assert_eq!(wednesday.week, parse_strict_date("2026-12-09").ok());

    let missing_dst = parse_cli_args(&args(&["--week", "2026-12-07"])).expect_err("dst required");
    assert_eq!(missing_dst.kind(), ErrorKind::Usage);

    let bad_week =
        parse_cli_args(&args(&["--week", "07-12-2026", "--dst", "local:x"])).expect_err("bad week");
    assert_eq!(bad_week.kind(), ErrorKind::Usage);

    let zero_limit = parse_cli_args(&args(&["--dst", "local:x", "--limit-intakes", "0"]))
        .expect_err("zero limit");
    assert_eq!(zero_limit.kind(), ErrorKind::Usage);

    let unknown =
        parse_cli_args(&args(&["--dst", "local:x", "--bogus"])).expect_err("unknown flag");
    assert_eq!(unknown.kind(), ErrorKind::Usage);

    let bad_dst = parse_cli_args(&args(&["--dst", "ftp://x"])).expect_err("bad dst scheme");
    assert_eq!(bad_dst.kind(), ErrorKind::Usage);

    let missing_value = parse_cli_args(&args(&["--week"])).expect_err("missing value");
    assert_eq!(missing_value.kind(), ErrorKind::Usage);
}

#[test]
fn s3_env_configuration_requires_credentials_before_network() {
    for name in [
        "APU_SNAPSHOT_S3_ENDPOINT",
        "APU_SNAPSHOT_S3_REGION",
        "APU_SNAPSHOT_S3_ACCESS_KEY",
        "APU_SNAPSHOT_S3_SECRET_KEY",
        "APU_SNAPSHOT_S3_BUCKET",
    ] {
        std::env::remove_var(name);
    }
    std::env::set_var("APU_SNAPSHOT_S3_ENDPOINT", "https://s3.example.test");
    std::env::set_var("APU_SNAPSHOT_S3_REGION", "ap-southeast-1");
    std::env::set_var("APU_SNAPSHOT_S3_ACCESS_KEY", "test-access-key");
    std::env::set_var("APU_SNAPSHOT_S3_SECRET_KEY", "test-secret-never-printed");

    let config = S3Config::from_env(Some("dst-bucket")).expect("dst bucket supplies bucket");
    assert_eq!(config.bucket, "dst-bucket");
    assert_eq!(config.endpoint, "https://s3.example.test");

    std::env::set_var("APU_SNAPSHOT_S3_BUCKET", "env-bucket");
    let overridden = S3Config::from_env(Some("dst-bucket")).expect("dst bucket overrides env");
    assert_eq!(overridden.bucket, "dst-bucket");
    let env_only = S3Config::from_env(None).expect("env bucket fallback");
    assert_eq!(env_only.bucket, "env-bucket");

    std::env::remove_var("APU_SNAPSHOT_S3_ACCESS_KEY");
    let error = S3Config::from_env(Some("dst-bucket")).expect_err("missing access key");
    assert_eq!(error.kind(), ErrorKind::Usage);
    assert_eq!(error.kind().exit_code(), 2);
    assert!(
        error.message().contains("APU_SNAPSHOT_S3_ACCESS_KEY"),
        "{}",
        error.message()
    );
    assert!(!error.message().contains("test-secret-never-printed"));

    for name in [
        "APU_SNAPSHOT_S3_ENDPOINT",
        "APU_SNAPSHOT_S3_REGION",
        "APU_SNAPSHOT_S3_ACCESS_KEY",
        "APU_SNAPSHOT_S3_SECRET_KEY",
        "APU_SNAPSHOT_S3_BUCKET",
    ] {
        std::env::remove_var(name);
    }
}

#[test]
fn counting_decorator_tallies_attempted_gets_and_puts() {
    let store = FakeStore::new();
    store.seed("k", b"v");
    store.fail_put("bad");
    let inner: &dyn SnapshotStore = &store;
    let counting = CountingStore::new(inner);

    assert_eq!(counting.get("k").expect("hit"), Some(b"v".to_vec()));
    assert_eq!(counting.get("missing").expect("miss"), None);
    counting.put("k2", b"v2").expect("put works");
    assert!(counting.put("bad", b"x").is_err(), "injected failure");

    assert_eq!(counting.gets(), 2);
    assert_eq!(counting.puts(), 2, "failed attempts still hit the boundary");
    assert_eq!(store.ops().len(), 4);
}

#[test]
fn missing_state_file_full_checks_then_writes_loadable_state() {
    let rows = run_rows();
    let (slices, _) = build_slices(&rows, week()).expect("slices build");
    assert_eq!(slices.len(), 3);

    let dir = TestDir::new();
    let state_path = dir.0.join("apu-state.json");
    assert!(!state_path.exists());

    let store = FakeStore::new();
    let outcome = run_with_state(&store, &rows, false, None, Some(state_path.clone()), false);
    assert!(
        outcome.group_errors.is_empty(),
        "{:?}",
        outcome.group_errors
    );
    assert_eq!(
        outcome.summary.object_gets, 6,
        "3 pairs x (slice get + pointer get)"
    );
    assert_eq!(
        outcome.summary.object_puts, 6,
        "3 slice puts + 3 pointer puts"
    );
    assert_eq!(outcome.summary.slices_new, 3);

    let entries = load_state_entries(&state_path);
    assert_eq!(entries.len(), 3);
    let keys: Vec<(&str, &str)> = entries
        .iter()
        .map(|entry| (entry.intake.as_str(), entry.group.as_str()))
        .collect();
    assert_eq!(
        keys,
        vec![("INTAKE_A", "G1"), ("INTAKE_A", "G2"), ("INTAKE_B", "G1")],
        "entries sorted by (intake, group)"
    );
    for (entry, slice) in entries.iter().zip(slices.iter()) {
        assert_eq!(entry.hash, slice.hash);
        assert_eq!(entry.week_start, "2026-12-07");
        assert_eq!(entry.pointer_written_at, "2026-12-11T02:03:04Z");
    }

    let bytes = fs::read_to_string(&state_path).expect("state is utf8");
    assert!(
        bytes.starts_with(
            "{\"state_version\":1,\"entries\":[{\"intake\":\"INTAKE_A\",\"group\":\"G1\",\"week_start\":\"2026-12-07\",\"hash\":\""
        ),
        "deterministic minified schema order: {bytes}"
    );
}

#[test]
fn unchanged_state_costs_zero_object_requests() {
    let rows = run_rows();
    let (slices, _) = build_slices(&rows, week()).expect("slices build");

    let dir = TestDir::new();
    let state_path = dir.0.join("apu-state.json");
    let store = FakeStore::new();
    run_with_state(&store, &rows, false, None, Some(state_path.clone()), false);

    let before: Vec<(Vec<u8>, Vec<u8>)> = slices
        .iter()
        .map(|slice| {
            (
                store.stored(&slice.slice_key).expect("slice stored"),
                store.stored(&slice.pointer_key).expect("pointer stored"),
            )
        })
        .collect();
    let state_bytes_before = fs::read(&state_path).expect("state bytes");
    store.clear_ops();

    let outcome = run_with_state(&store, &rows, false, None, Some(state_path.clone()), false);
    assert!(outcome.group_errors.is_empty());
    assert_eq!(outcome.summary.object_gets, 0);
    assert_eq!(outcome.summary.object_puts, 0);
    assert!(
        store.ops().is_empty(),
        "no-op run makes no store calls: {:?}",
        store.ops()
    );
    assert_eq!(outcome.summary.slices_unchanged, 3);
    assert_eq!(outcome.summary.pointers_unchanged, 3);
    assert_eq!(outcome.summary.slices_new, 0);
    assert_eq!(outcome.summary.slices_changed, 0);
    assert_eq!(outcome.summary.pointers_written, 0);

    for (slice, (slice_bytes, pointer_bytes)) in slices.iter().zip(before.iter()) {
        assert_eq!(&store.stored(&slice.slice_key), &Some(slice_bytes.clone()));
        assert_eq!(
            &store.stored(&slice.pointer_key),
            &Some(pointer_bytes.clone())
        );
    }
    assert_eq!(
        fs::read(&state_path).expect("state bytes after"),
        state_bytes_before,
        "unchanged state set is not rewritten"
    );
}

#[test]
fn changed_hash_republishes_slice_and_pointer_with_zero_gets() {
    let rows = run_rows();
    let (slices, _) = build_slices(&rows, week()).expect("slices build");

    let dir = TestDir::new();
    let state_path = dir.0.join("apu-state.json");
    let store = FakeStore::new();
    run_with_state(&store, &rows, false, None, Some(state_path.clone()), false);

    let mut state = SnapshotState {
        state_version: STATE_VERSION,
        entries: load_state_entries(&state_path),
    };
    state.entries[0].hash = "0".repeat(64);
    write_snapshot_state_atomic(&state_path, &state).expect("write tampered state");
    store.clear_ops();

    let outcome = run_with_state(&store, &rows, false, None, Some(state_path.clone()), false);
    assert!(
        outcome.group_errors.is_empty(),
        "{:?}",
        outcome.group_errors
    );
    assert_eq!(outcome.summary.object_gets, 0);
    assert_eq!(outcome.summary.object_puts, 2);
    assert_eq!(
        store.ops(),
        vec![
            format!("put {}", slices[0].slice_key),
            format!("put {}", slices[0].pointer_key),
        ],
        "exactly slice PUT + pointer PUT for the changed pair, no gets"
    );
    assert_eq!(outcome.summary.slices_changed, 1);
    assert_eq!(outcome.summary.slices_unchanged, 2);
    assert_eq!(outcome.summary.pointers_written, 1);
    assert_eq!(outcome.summary.pointers_unchanged, 2);

    let entries = load_state_entries(&state_path);
    assert_eq!(entries[0].hash, slices[0].hash, "state entry repaired");
}

#[test]
fn corrupt_and_wrong_version_state_full_check_and_rewrite() {
    let rows = run_rows();

    // Corrupt JSON.
    let dir = TestDir::new();
    let corrupt_path = dir.0.join("corrupt-state.json");
    fs::write(&corrupt_path, b"not json {{{").expect("write corrupt state");
    let store = FakeStore::new();
    let outcome = run_with_state(
        &store,
        &rows,
        false,
        None,
        Some(corrupt_path.clone()),
        false,
    );
    assert!(
        outcome.group_errors.is_empty(),
        "corrupt state never aborts"
    );
    assert_eq!(outcome.summary.object_gets, 6);
    assert_eq!(outcome.summary.object_puts, 6);
    assert_eq!(
        load_state_entries(&corrupt_path).len(),
        3,
        "rewritten valid"
    );

    // Wrong state_version with otherwise valid shape.
    let version_path = dir.0.join("version-state.json");
    let wrong = SnapshotState {
        state_version: 99,
        entries: vec![state_entry_for("INTAKE_A", "G1", &"0".repeat(64))],
    };
    fs::write(
        &version_path,
        serde_json::to_vec(&wrong).expect("serialise wrong-version state"),
    )
    .expect("write wrong-version state");
    let store = FakeStore::new();
    let outcome = run_with_state(
        &store,
        &rows,
        false,
        None,
        Some(version_path.clone()),
        false,
    );
    assert!(
        outcome.group_errors.is_empty(),
        "wrong version never aborts"
    );
    assert_eq!(
        outcome.summary.object_gets, 6,
        "wrong-version forces full check"
    );
    assert_eq!(outcome.summary.object_puts, 6);
    let entries = load_state_entries(&version_path);
    assert_eq!(entries.len(), 3);
    assert!(entries
        .iter()
        .all(|entry| entry.hash.len() == 64 && entry.hash != "0".repeat(64)));
}

#[test]
fn reconcile_with_matching_state_gets_slice_and_pointer_per_pair() {
    let rows = run_rows();

    let dir = TestDir::new();
    let state_path = dir.0.join("apu-state.json");
    let store = FakeStore::new();
    run_with_state(&store, &rows, false, None, Some(state_path.clone()), false);
    store.clear_ops();

    let outcome = run_with_state(&store, &rows, false, None, Some(state_path.clone()), true);
    assert!(outcome.group_errors.is_empty());
    assert_eq!(
        outcome.summary.object_gets, 6,
        "3 pairs x (slice get + pointer get)"
    );
    assert_eq!(outcome.summary.object_puts, 0, "no drift, so no puts");
    assert_eq!(outcome.summary.slices_unchanged, 3);
    assert_eq!(outcome.summary.pointers_unchanged, 3);
    assert!(store.ops().iter().all(|op| op.starts_with("get ")));
}

#[test]
fn pointer_drift_is_invisible_to_fast_path_but_corrected_by_reconcile() {
    let rows = run_rows();
    let (slices, _) = build_slices(&rows, week()).expect("slices build");

    let dir = TestDir::new();
    let state_path = dir.0.join("apu-state.json");
    let store = FakeStore::new();
    run_with_state(&store, &rows, false, None, Some(state_path.clone()), false);

    // Tamper only the bucket pointer hash; the state file still matches.
    let mut pointer: serde_json::Value =
        serde_json::from_slice(&store.stored(&slices[1].pointer_key).expect("pointer"))
            .expect("pointer json");
    pointer["hash"] = serde_json::Value::String("0".repeat(64));
    store.seed(
        &slices[1].pointer_key,
        &serde_json::to_vec(&pointer).expect("tampered pointer bytes"),
    );
    store.clear_ops();

    let fast = run_with_state(&store, &rows, false, None, Some(state_path.clone()), false);
    assert!(fast.group_errors.is_empty());
    assert_eq!(
        fast.summary.object_gets, 0,
        "documented trust-state trade-off"
    );
    assert_eq!(fast.summary.object_puts, 0);
    assert!(store.ops().is_empty());
    let still_tampered: serde_json::Value =
        serde_json::from_slice(&store.stored(&slices[1].pointer_key).expect("pointer"))
            .expect("pointer json");
    assert_eq!(
        still_tampered["hash"],
        "0".repeat(64),
        "fast path cannot see drift"
    );

    store.clear_ops();
    let reconciled = run_with_state(&store, &rows, false, None, Some(state_path.clone()), true);
    assert!(reconciled.group_errors.is_empty());
    assert_eq!(reconciled.summary.object_gets, 6);
    assert_eq!(
        reconciled.summary.object_puts, 1,
        "only the drifted pointer is rewritten"
    );
    assert_eq!(reconciled.summary.pointers_written, 1);
    let repaired: serde_json::Value =
        serde_json::from_slice(&store.stored(&slices[1].pointer_key).expect("pointer"))
            .expect("pointer json");
    assert_eq!(repaired["hash"], slices[1].hash.as_str());

    // Slice drift under a content-addressed key is likewise repaired by reconcile.
    store.seed(&slices[2].slice_key, b"corrupt-bytes");
    store.clear_ops();
    let reconciled = run_with_state(&store, &rows, false, None, Some(state_path.clone()), true);
    assert!(reconciled.group_errors.is_empty());
    assert_eq!(reconciled.summary.object_gets, 6);
    assert_eq!(
        reconciled.summary.object_puts, 1,
        "only the drifted slice is rewritten"
    );
    assert_eq!(reconciled.summary.slices_changed, 1);
    assert_eq!(
        store.stored(&slices[2].slice_key),
        Some(slices[2].slice_bytes.clone())
    );
}

#[test]
fn pointer_put_failure_keeps_previous_state_and_retry_republishes() {
    let rows = run_rows();
    let (slices, _) = build_slices(&rows, week()).expect("slices build");
    let failed = &slices[0];

    let dir = TestDir::new();
    let state_path = dir.0.join("apu-state.json");
    let store = FakeStore::new();
    store.fail_put(&failed.pointer_key);

    let outcome = run_with_state(&store, &rows, false, None, Some(state_path.clone()), false);
    assert_eq!(
        outcome.group_errors.len(),
        1,
        "run exits nonzero (group error)"
    );
    assert!(
        outcome.group_errors[0].contains("INTAKE_A/G1"),
        "{}",
        outcome.group_errors[0]
    );
    assert!(
        store.stored(&failed.slice_key).is_some(),
        "slice PUT succeeded before the pointer failure"
    );
    assert!(store.stored(&failed.pointer_key).is_none());

    let entries = load_state_entries(&state_path);
    assert_eq!(entries.len(), 2, "only the two completed pairs persist");
    assert!(
        !entries
            .iter()
            .any(|entry| entry.intake == failed.intake && entry.group == failed.group),
        "failed pair keeps its previous state (absence)"
    );

    store.clear_fail_puts();
    store.clear_ops();
    let retry = run_with_state(&store, &rows, false, None, Some(state_path.clone()), false);
    assert!(retry.group_errors.is_empty(), "{:?}", retry.group_errors);
    assert_eq!(retry.summary.object_gets, 0);
    assert_eq!(
        retry.summary.object_puts, 2,
        "idempotent slice re-PUT + pointer PUT"
    );
    assert_eq!(
        store.ops(),
        vec![
            format!("put {}", failed.slice_key),
            format!("put {}", failed.pointer_key),
        ]
    );

    let entries = load_state_entries(&state_path);
    assert_eq!(entries.len(), 3);
    let pointer: serde_json::Value =
        serde_json::from_slice(&store.stored(&failed.pointer_key).expect("pointer"))
            .expect("pointer json");
    assert_eq!(pointer["hash"], failed.hash.as_str());
    assert_eq!(
        store.stored(&failed.slice_key),
        Some(failed.slice_bytes.clone()),
        "final pointer references the existing slice object"
    );
}

#[test]
fn limit_intakes_preserves_state_entries_outside_the_limit() {
    let rows = run_rows();

    let dir = TestDir::new();
    let state_path = dir.0.join("apu-state.json");
    let store = FakeStore::new();
    run_with_state(&store, &rows, false, None, Some(state_path.clone()), false);
    let seeded = load_state_entries(&state_path);
    let preserved_b = seeded
        .iter()
        .find(|entry| entry.intake == "INTAKE_B")
        .expect("INTAKE_B entry")
        .clone();

    // Drop INTAKE_A/G1 from state so a limited run must republish it and rewrite.
    let trimmed = SnapshotState {
        state_version: STATE_VERSION,
        entries: seeded
            .iter()
            .filter(|entry| !(entry.intake == "INTAKE_A" && entry.group == "G1"))
            .cloned()
            .collect(),
    };
    write_snapshot_state_atomic(&state_path, &trimmed).expect("write trimmed state");
    store.clear_ops();

    let outcome = run_with_state(
        &store,
        &rows,
        false,
        Some(1),
        Some(state_path.clone()),
        false,
    );
    assert!(outcome.group_errors.is_empty());
    assert_eq!(
        outcome.summary.object_puts, 2,
        "only INTAKE_A/G1 republishes"
    );
    assert_eq!(outcome.summary.object_gets, 0);

    let entries = load_state_entries(&state_path);
    assert_eq!(
        entries.len(),
        3,
        "non-processed INTAKE_B entry survives the merge"
    );
    let after_b = entries
        .iter()
        .find(|entry| entry.intake == "INTAKE_B")
        .expect("INTAKE_B entry after");
    assert_eq!(after_b, &preserved_b, "preserved entry is untouched");
}

#[test]
fn dry_run_with_state_applies_fast_path_counts_and_writes_nothing() {
    let rows = run_rows();

    let dir = TestDir::new();
    let state_path = dir.0.join("apu-state.json");
    let store = FakeStore::new();
    run_with_state(&store, &rows, false, None, Some(state_path.clone()), false);

    let mut state = SnapshotState {
        state_version: STATE_VERSION,
        entries: load_state_entries(&state_path),
    };
    state
        .entries
        .retain(|entry| entry.group != "G2" || entry.intake != "INTAKE_A");
    write_snapshot_state_atomic(&state_path, &state).expect("write trimmed state");
    let state_bytes_before = fs::read(&state_path).expect("state bytes");
    store.clear_ops();

    let outcome = run_with_state(&store, &rows, true, None, Some(state_path.clone()), false);
    assert!(outcome.group_errors.is_empty());
    assert!(outcome.summary.dry_run);
    assert_eq!(
        outcome.summary.object_gets, 0,
        "fast pairs and dry changed path get nothing"
    );
    assert_eq!(outcome.summary.object_puts, 0);
    assert!(store.ops().is_empty());
    assert_eq!(
        outcome.summary.slices_changed, 1,
        "the entry-less pair is a changed path"
    );
    assert_eq!(outcome.summary.slices_unchanged, 2);
    assert_eq!(outcome.summary.pointers_written, 0);
    assert_eq!(outcome.summary.pointers_unchanged, 2);
    assert_eq!(
        fs::read(&state_path).expect("state bytes after"),
        state_bytes_before,
        "dry run never writes the state file"
    );
}

#[test]
fn garbage_temp_file_alongside_state_is_ignored_and_original_intact() {
    let dir = TestDir::new();
    let state_path = dir.0.join("apu-state.json");
    let state = SnapshotState {
        state_version: STATE_VERSION,
        entries: vec![state_entry_for("INTAKE_A", "G1", &"a".repeat(64))],
    };
    write_snapshot_state_atomic(&state_path, &state).expect("write state");

    // Simulate an interrupted earlier write: a garbage temp file in the same
    // directory. Load must ignore it and return the intact original. (The
    // pre-rename interruption itself is covered by the lib unit test using
    // fault injection, which is unreliable to stage portably otherwise.)
    fs::write(dir.0.join(".tmp-state-999999-0-0"), b"garbage {{{").expect("write garbage temp");

    let loaded = load_snapshot_state(&state_path);
    assert_eq!(loaded.warning, None);
    assert_eq!(loaded.state.entries, state.entries);

    let replacement = SnapshotState {
        state_version: STATE_VERSION,
        entries: vec![
            state_entry_for("INTAKE_B", "G1", &"b".repeat(64)),
            state_entry_for("INTAKE_A", "G1", &"a".repeat(64)),
        ],
    };
    write_snapshot_state_atomic(&state_path, &replacement).expect("rewrite state");
    let entries = load_state_entries(&state_path);
    assert_eq!(entries.len(), 2);
    assert_eq!(
        entries[0].intake, "INTAKE_A",
        "write sorts entries deterministically"
    );
    assert_eq!(entries[1].intake, "INTAKE_B");
}
