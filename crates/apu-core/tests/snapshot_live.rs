//! Live smoke tests for the snapshot read path (`snapshot-read` feature).
//!
//! Ignored by default: run explicitly with
//! `cargo test -p apu-core --features snapshot-read --test snapshot_live -- --ignored --nocapture`
//!
//! For the three uploaded sample intakes (G1, week 2026-12-07) this compares
//! snapshot-backed `timetable()` against the live timetable-print path and
//! asserts the class rows are identical. A second test proves a refused
//! snapshot base silently falls back to live classes.

#![cfg(feature = "snapshot-read")]

use apu_core::PortalClient;
use std::{
    fs,
    path::{Path, PathBuf},
    time::{Instant, SystemTime, UNIX_EPOCH},
};

const BASE: &str =
    "https://objectstorage.ap-singapore-1.oraclecloud.com/n/ax9oxhda7yii/b/apchase-snapshots/o";
const WEEK: &str = "2026-12-07";
const GROUP: &str = "G1";
const INTAKES: &[&str] = &["AFCF2509BA", "AFCF2511BA", "AFCF2511ICT"];

fn fresh_cache_dir(label: &str) -> PathBuf {
    let nonce = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .expect("system clock is after the Unix epoch")
        .as_nanos();
    let path = std::env::temp_dir().join(format!(
        "apu-core-snapshot-live-{label}-{}-{nonce}",
        std::process::id()
    ));
    fs::create_dir_all(&path).expect("create live smoke cache dir");
    path
}

fn slice_sizes(cache_dir: &Path) -> Vec<u64> {
    let Ok(entries) = fs::read_dir(cache_dir.join("snapshots")) else {
        return Vec::new();
    };
    let mut sizes: Vec<u64> = entries
        .filter_map(|entry| entry.ok())
        .filter_map(|entry| entry.metadata().ok())
        .map(|metadata| metadata.len())
        .collect();
    sizes.sort_unstable();
    sizes
}

/// The disabled-live client must not pick up any ambient env config.
fn disabled_client() -> PortalClient {
    std::env::remove_var("APU_SNAPSHOT_BASE_URL");
    PortalClient::new().expect("live client")
}

#[test]
#[ignore = "live network smoke test; run explicitly with --ignored"]
fn live_snapshot_matches_live_timetable_for_sample_intakes() {
    for intake in INTAKES {
        let cache_dir = fresh_cache_dir(intake);
        let snapshot_client = PortalClient::new_with_snapshot_base_url(BASE)
            .expect("snapshot client")
            .with_snapshot_cache_dir(cache_dir.clone());

        let started = Instant::now();
        let snapshot_classes = snapshot_client
            .timetable(intake, GROUP, WEEK)
            .expect("snapshot timetable");
        let snapshot_elapsed = started.elapsed();

        let live_client = disabled_client();
        let started = Instant::now();
        let live_classes = live_client
            .timetable(intake, GROUP, WEEK)
            .expect("live timetable");
        let live_elapsed = started.elapsed();

        let sizes = slice_sizes(&cache_dir);
        println!(
            "{intake}/{GROUP} week={WEEK} rows snapshot={} live={} \
             snapshot_ms={} live_ms={} slice_bytes={sizes:?} equal={}",
            snapshot_classes.len(),
            live_classes.len(),
            snapshot_elapsed.as_millis(),
            live_elapsed.as_millis(),
            snapshot_classes == live_classes,
        );
        let _ = fs::remove_dir_all(&cache_dir);

        assert_eq!(
            snapshot_classes, live_classes,
            "snapshot rows must equal live rows for {intake}/{GROUP} week {WEEK}"
        );
    }
}

#[test]
#[ignore = "live network smoke test; run explicitly with --ignored"]
fn refused_snapshot_base_falls_back_to_live() {
    let intake = INTAKES[0];
    let cache_dir = fresh_cache_dir("refused");
    let refused_client = PortalClient::new_with_snapshot_base_url("http://127.0.0.1:1")
        .expect("refused-base client")
        .with_snapshot_cache_dir(cache_dir.clone());

    let started = Instant::now();
    let refused_classes = refused_client
        .timetable(intake, GROUP, WEEK)
        .expect("refused base must fall back to live");
    let refused_elapsed = started.elapsed();

    let live_client = disabled_client();
    let started = Instant::now();
    let live_classes = live_client
        .timetable(intake, GROUP, WEEK)
        .expect("live timetable");
    let live_elapsed = started.elapsed();

    println!(
        "{intake}/{GROUP} week={WEEK} refused_rows={} live_rows={} \
         refused_ms={} live_ms={} equal={}",
        refused_classes.len(),
        live_classes.len(),
        refused_elapsed.as_millis(),
        live_elapsed.as_millis(),
        refused_classes == live_classes,
    );
    let _ = fs::remove_dir_all(&cache_dir);

    assert_eq!(refused_classes, live_classes);
}
