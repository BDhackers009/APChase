use crate::{
    cache::{is_stale, CacheStore, ExamSnapshot, TimetableSnapshot},
    config::ConfigStore,
    daily::{build_daily_snapshot, ApuClock, ClassEvent},
    error::Result,
    portal::{CampusFetchResult, ClassRow, Exam, PortalClient, ProfileData},
};
use chrono::{DateTime, Datelike, Duration, FixedOffset, NaiveDate};
use std::{
    path::{Path, PathBuf},
    sync::Arc,
};

/// Construction-time paths and snapshot plumbing for `Engine::new`.
///
/// The snapshot fields are additive and default to disabled (`None`):
/// `snapshot_base_url = None` means no snapshot reads even when the
/// `snapshot-read` feature is compiled in, and `snapshot_cache_dir`
/// falls back to the PortalClient default (`dirs::cache_dir()/apu-tui`,
/// i.e. slices at `snapshots/{hash}.json` under it). Without the
/// `snapshot-read` feature the fields are accepted and ignored — the
/// snapshot code is not compiled in at all, so feature-off builds behave
/// exactly as before.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct EnginePaths {
    pub config_path: PathBuf,
    pub cache_dir: PathBuf,
    pub snapshot_base_url: Option<String>,
    pub snapshot_cache_dir: Option<PathBuf>,
}

impl EnginePaths {
    /// Paths with snapshot reads disabled (the previous behaviour).
    pub fn new(config_path: impl Into<PathBuf>, cache_dir: impl Into<PathBuf>) -> Self {
        Self {
            config_path: config_path.into(),
            cache_dir: cache_dir.into(),
            snapshot_base_url: None,
            snapshot_cache_dir: None,
        }
    }
}

pub(crate) trait PortalSource: Send + Sync {
    fn profile(&self, tp: &str) -> Result<ProfileData>;
    fn timetable(&self, intake: &str, group: &str, week: &str) -> Result<Vec<ClassRow>>;
    fn exams(&self, intake: &str) -> Result<Vec<Exam>>;
    fn campus_schedule(&self, cache_dir: &Path, force_refresh: bool) -> Result<CampusFetchResult>;
}

impl PortalSource for PortalClient {
    fn profile(&self, tp: &str) -> Result<ProfileData> {
        PortalClient::profile(self, tp)
    }

    fn timetable(&self, intake: &str, group: &str, week: &str) -> Result<Vec<ClassRow>> {
        PortalClient::timetable(self, intake, group, week)
    }

    fn exams(&self, intake: &str) -> Result<Vec<Exam>> {
        PortalClient::exams(self, intake)
    }

    fn campus_schedule(&self, cache_dir: &Path, force_refresh: bool) -> Result<CampusFetchResult> {
        PortalClient::campus_schedule_in(self, cache_dir, force_refresh)
    }
}

#[derive(Clone)]
pub struct Engine {
    config: ConfigStore,
    cache: CacheStore,
    portal: Arc<dyn PortalSource + Send + Sync>,
}

impl Engine {
    pub fn new(paths: EnginePaths) -> Result<Self> {
        let portal = PortalClient::new()?;
        #[allow(unused_mut)]
        let mut portal = portal;
        // Snapshot plumbing (feature `snapshot-read` only): construction
        // fields win over the persisted EngineConfig mirror, which wins
        // over the env resolution already done in PortalClient::new().
        // Without the feature both field sets are ignored and nothing
        // here is compiled in.
        #[cfg(feature = "snapshot-read")]
        {
            let persisted = ConfigStore::new(paths.config_path.clone()).load();
            let base_url = paths
                .snapshot_base_url
                .clone()
                .or(persisted.snapshot_base_url);
            if let Some(base_url) = base_url {
                portal = portal.with_snapshot_base_url(base_url);
            }
            let cache_dir = paths
                .snapshot_cache_dir
                .clone()
                .or_else(|| persisted.snapshot_cache_dir.map(PathBuf::from));
            if let Some(cache_dir) = cache_dir {
                portal = portal.with_snapshot_cache_dir(cache_dir);
            }
        }
        Ok(Self::with_source(paths, portal))
    }

    fn with_source(paths: EnginePaths, source: impl PortalSource + 'static) -> Self {
        Self {
            config: ConfigStore::new(paths.config_path),
            cache: CacheStore::new(paths.cache_dir),
            portal: Arc::new(source),
        }
    }

    pub fn load_config(&self) -> Result<crate::Config> {
        self.config.load_result()
    }

    pub fn save_config(&self, config: &crate::Config) -> Result<()> {
        self.config.save(config)
    }

    pub fn sync_profile(&self, tp: &str) -> Result<ProfileData> {
        self.portal.profile(tp)
    }

    pub fn cached_timetable(
        &self,
        intake: &str,
        group: &str,
        week: &str,
    ) -> Result<Option<TimetableSnapshot>> {
        let path = self.cache.timetable_path(intake, group, week);
        let Some(stored) = self.cache.read(&path)? else {
            return Ok(None);
        };
        Ok(Some(TimetableSnapshot {
            classes: stored.data,
            refreshed_at: stored.fetched_at,
            from_cache: true,
            stale: is_stale(stored.fetched_at, ApuClock::now()),
        }))
    }

    pub fn refresh_timetable(
        &self,
        intake: &str,
        group: &str,
        week: &str,
    ) -> Result<TimetableSnapshot> {
        let classes = self.portal.timetable(intake, group, week)?;
        let refreshed_at = ApuClock::now();
        self.cache.write(
            &self.cache.timetable_path(intake, group, week),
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

    pub fn cached_exams(&self, intake: &str) -> Result<Option<ExamSnapshot>> {
        let path = self.cache.exams_path(intake);
        let Some(stored) = self.cache.read(&path)? else {
            return Ok(None);
        };
        Ok(Some(ExamSnapshot {
            exams: stored.data,
            refreshed_at: stored.fetched_at,
            from_cache: true,
            stale: is_stale(stored.fetched_at, ApuClock::now()),
        }))
    }

    pub fn refresh_exams(&self, intake: &str) -> Result<ExamSnapshot> {
        let exams = self.portal.exams(intake)?;
        let refreshed_at = ApuClock::now();
        self.cache
            .write(&self.cache.exams_path(intake), refreshed_at, &exams)?;
        Ok(ExamSnapshot {
            exams,
            refreshed_at,
            from_cache: false,
            stale: false,
        })
    }

    /// Fetches the weekly campus schedule using the engine's injected cache directory.
    pub fn campus_schedule(&self, force_refresh: bool) -> Result<CampusFetchResult> {
        self.portal.campus_schedule(self.cache.dir(), force_refresh)
    }

    pub fn next_class(
        &self,
        config: &crate::Config,
        now: DateTime<FixedOffset>,
    ) -> Result<Option<ClassEvent>> {
        let now = now.with_timezone(&ApuClock::offset());
        let current_week = monday_of_apu_date(now.date_naive());
        let next_week = current_week + Duration::days(7);

        if let Some(event) = self.next_class_in_week(config, current_week, now)? {
            return Ok(Some(event));
        }
        self.next_class_in_week(config, next_week, now)
    }

    fn next_class_in_week(
        &self,
        config: &crate::Config,
        week: NaiveDate,
        now: DateTime<FixedOffset>,
    ) -> Result<Option<ClassEvent>> {
        let week_key = week.format("%Y-%m-%d").to_string();
        if let Some(snapshot) = self.cached_timetable(&config.intake, &config.group, &week_key)? {
            if let Some(event) = next_class_from_rows(&snapshot.classes, week, now) {
                return Ok(Some(event));
            }
        }

        let snapshot = self.refresh_timetable(&config.intake, &config.group, &week_key)?;
        Ok(next_class_from_rows(&snapshot.classes, week, now))
    }
}

fn next_class_from_rows(
    classes: &[ClassRow],
    week: NaiveDate,
    now: DateTime<FixedOffset>,
) -> Option<ClassEvent> {
    build_daily_snapshot(classes, &[], week, now, Default::default()).next_class
}

fn monday_of_apu_date(today: NaiveDate) -> NaiveDate {
    let days_from_monday = today.weekday().num_days_from_monday() as i64;
    today - Duration::days(days_from_monday)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::{
        cache::{ExamSnapshot, TimetableSnapshot},
        daily::{ApuClock, ClassEvent},
        error::CoreError,
        portal::{CampusFetchResult, ClassRow, Exam, ProfileData},
        Config,
    };
    use chrono::{DateTime, FixedOffset, TimeZone};
    use std::{
        collections::{HashMap, HashSet},
        fs,
        path::PathBuf,
        sync::{
            atomic::{AtomicBool, Ordering},
            Arc, Mutex,
        },
        time::{SystemTime, UNIX_EPOCH},
    };

    const INTAKE: &str = "INTAKE-A";
    const GROUP: &str = "GROUP-A";
    const CURRENT_WEEK: &str = "2026-11-23";
    const NEXT_WEEK: &str = "2026-11-30";

    #[derive(Clone, Debug, PartialEq, Eq)]
    struct TimetableCall {
        intake: String,
        group: String,
        week: String,
    }

    struct SyntheticPortal {
        timetables: HashMap<String, Vec<ClassRow>>,
        failed_weeks: Arc<Mutex<HashSet<String>>>,
        exams: Vec<Exam>,
        profile_intakes: Vec<String>,
        profile_group: String,
        failed_profile: AtomicBool,
        failed_exams: AtomicBool,
        timetable_calls: Arc<Mutex<Vec<TimetableCall>>>,
        exam_calls: Arc<Mutex<Vec<String>>>,
        profile_calls: Arc<Mutex<Vec<String>>>,
        campus_calls: Arc<Mutex<Vec<(PathBuf, bool)>>>,
    }

    impl SyntheticPortal {
        fn new(timetables: HashMap<&'static str, Vec<ClassRow>>) -> Self {
            let timetables = timetables
                .into_iter()
                .map(|(week, classes)| (week.to_owned(), classes))
                .collect();
            Self {
                timetables,
                failed_weeks: Arc::new(Mutex::new(HashSet::new())),
                exams: Vec::new(),
                profile_intakes: vec!["INTAKE-A".into(), "INTAKE-B".into()],
                profile_group: "GROUP-A".into(),
                failed_profile: AtomicBool::new(false),
                failed_exams: AtomicBool::new(false),
                timetable_calls: Arc::new(Mutex::new(Vec::new())),
                exam_calls: Arc::new(Mutex::new(Vec::new())),
                profile_calls: Arc::new(Mutex::new(Vec::new())),
                campus_calls: Arc::new(Mutex::new(Vec::new())),
            }
        }
    }

    impl PortalSource for SyntheticPortal {
        fn profile(&self, tp: &str) -> crate::error::Result<ProfileData> {
            self.profile_calls
                .lock()
                .expect("profile call lock")
                .push(tp.to_owned());
            if self.failed_profile.load(Ordering::SeqCst) {
                return Err(CoreError::Network);
            }
            Ok(ProfileData {
                intakes: self.profile_intakes.clone(),
                group: self.profile_group.clone(),
            })
        }

        fn timetable(
            &self,
            intake: &str,
            group: &str,
            week: &str,
        ) -> crate::error::Result<Vec<ClassRow>> {
            self.timetable_calls
                .lock()
                .expect("timetable call lock")
                .push(TimetableCall {
                    intake: intake.into(),
                    group: group.into(),
                    week: week.into(),
                });
            if self
                .failed_weeks
                .lock()
                .expect("failed weeks lock")
                .contains(week)
            {
                return Err(CoreError::Network);
            }
            Ok(self.timetables.get(week).cloned().unwrap_or_default())
        }

        fn exams(&self, intake: &str) -> crate::error::Result<Vec<Exam>> {
            self.exam_calls
                .lock()
                .expect("exam call lock")
                .push(intake.into());
            if self.failed_exams.load(Ordering::SeqCst) {
                Err(CoreError::Network)
            } else {
                Ok(self.exams.clone())
            }
        }

        fn campus_schedule(
            &self,
            cache_dir: &Path,
            force_refresh: bool,
        ) -> crate::error::Result<CampusFetchResult> {
            self.campus_calls
                .lock()
                .expect("campus call lock")
                .push((cache_dir.to_owned(), force_refresh));
            Ok(CampusFetchResult {
                classes: Vec::new(),
                etag: None,
                last_modified: None,
                from_cache: true,
                cache_error: None,
            })
        }
    }

    struct TestDir(PathBuf);

    impl TestDir {
        fn new() -> Self {
            static NEXT: std::sync::atomic::AtomicUsize = std::sync::atomic::AtomicUsize::new(0);
            let nonce = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .expect("system clock is after the Unix epoch")
                .as_nanos();
            let sequence = NEXT.fetch_add(1, Ordering::Relaxed);
            let path = std::env::temp_dir().join(format!(
                "apu-core-engine-test-{}-{nonce}-{sequence}",
                std::process::id()
            ));
            fs::create_dir_all(&path).expect("create test directory");
            Self(path)
        }

        fn paths(&self) -> EnginePaths {
            EnginePaths {
                config_path: self.0.join("config.json"),
                cache_dir: self.0.join("cache"),
                snapshot_base_url: None,
                snapshot_cache_dir: None,
            }
        }
    }

    impl Drop for TestDir {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    fn test_engine(source: SyntheticPortal) -> (Engine, TestDir, Arc<Mutex<Vec<TimetableCall>>>) {
        let dir = TestDir::new();
        let calls = Arc::clone(&source.timetable_calls);
        let engine = Engine::with_source(dir.paths(), source);
        (engine, dir, calls)
    }

    fn config() -> Config {
        Config {
            tp: "TPTEST".into(),
            intake: INTAKE.into(),
            group: GROUP.into(),
            available_intakes: vec![INTAKE.into()],
            snapshot_base_url: None,
            snapshot_cache_dir: None,
        }
    }

    fn apu_time(year: i32, month: u32, day: u32, hour: u32, minute: u32) -> DateTime<FixedOffset> {
        ApuClock::offset()
            .with_ymd_and_hms(year, month, day, hour, minute, 0)
            .single()
            .expect("valid APU time")
    }

    fn class(date: &str, weekday: &str, time: &str, module: &str) -> ClassRow {
        ClassRow {
            date: date.into(),
            time: time.into(),
            room: "E-05-01".into(),
            loc: "APU".into(),
            module: module.into(),
            lecturer: "Test Lecturer".into(),
            weekday: weekday.into(),
        }
    }

    fn exam() -> Exam {
        Exam {
            end_date: Some("2026-12-01".into()),
            since: Some("2026-12-01T09:00:00+08:00".into()),
            until: Some("2026-12-01T11:00:00+08:00".into()),
            module: Some("TEST201".into()),
            subject: Some("Test Subject".into()),
            venue: Some("E-05-02".into()),
            result_date: None,
        }
    }

    fn call(week: &str) -> TimetableCall {
        TimetableCall {
            intake: INTAKE.into(),
            group: GROUP.into(),
            week: week.into(),
        }
    }

    fn cache_weeks(engine: &Engine, config: &Config, weeks: &[&str]) {
        for week in weeks {
            engine
                .refresh_timetable(&config.intake, &config.group, week)
                .expect("seed timetable cache");
        }
    }

    fn assert_next_class(next: Option<ClassEvent>, module: &str, date: (i32, u32, u32)) {
        let next = next.expect("next class");
        assert_eq!(next.module, module);
        assert_eq!(
            next.start.date_naive(),
            chrono::NaiveDate::from_ymd_opt(date.0, date.1, date.2).expect("valid class date")
        );
        assert_eq!(next.start.offset().local_minus_utc(), 8 * 3600);
        assert_eq!(next.end.offset().local_minus_utc(), 8 * 3600);
    }

    #[test]
    fn next_class_uses_the_earliest_later_class_from_the_current_week_cache() {
        let source = SyntheticPortal::new(HashMap::from([(
            CURRENT_WEEK,
            vec![
                class("Mon, 23-Nov-2026", "Mon", "12:00 - 13:00", "LATER"),
                class("Mon, 23-Nov-2026", "Mon", "08:00 - 09:00", "PAST"),
                class("Mon, 23-Nov-2026", "Mon", "10:00 - 11:00", "EARLIEST"),
            ],
        )]));
        let (engine, _dir, calls) = test_engine(source);
        let config = config();
        cache_weeks(&engine, &config, &[CURRENT_WEEK]);
        calls.lock().expect("timetable calls").clear();

        let next = engine
            .next_class(&config, apu_time(2026, 11, 23, 9, 30))
            .expect("next class");

        assert_next_class(next, "EARLIEST", (2026, 11, 23));
        assert!(calls.lock().expect("timetable calls").is_empty());
    }

    #[test]
    fn next_class_refreshes_an_exhausted_current_week_before_using_next_week_cache() {
        let source = SyntheticPortal::new(HashMap::from([
            (
                CURRENT_WEEK,
                vec![class("Mon, 23-Nov-2026", "Mon", "09:00 - 10:00", "PAST")],
            ),
            (NEXT_WEEK, vec![class("", "Mon", "09:00 - 10:00", "NEXT")]),
        ]));
        let (engine, _dir, calls) = test_engine(source);
        let config = config();
        cache_weeks(&engine, &config, &[CURRENT_WEEK, NEXT_WEEK]);
        calls.lock().expect("timetable calls").clear();

        let next = engine
            .next_class(&config, apu_time(2026, 11, 23, 12, 0))
            .expect("next class");

        assert_next_class(next, "NEXT", (2026, 11, 30));
        assert_eq!(
            *calls.lock().expect("timetable calls"),
            vec![call(CURRENT_WEEK)]
        );
    }

    #[test]
    fn next_class_returns_none_only_after_both_weeks_are_known_empty() {
        let (engine, _dir, calls) = test_engine(SyntheticPortal::new(HashMap::new()));
        let config = config();

        let next = engine
            .next_class(&config, apu_time(2026, 11, 23, 12, 0))
            .expect("empty adjacent weeks");

        assert!(next.is_none());
        assert_eq!(
            *calls.lock().expect("timetable calls"),
            vec![call(CURRENT_WEEK), call(NEXT_WEEK)]
        );
    }

    #[test]
    fn next_class_uses_apu_week_boundaries_instead_of_the_supplied_host_offset() {
        let source = SyntheticPortal::new(HashMap::from([
            (
                "2026-11-16",
                vec![class("Mon, 16-Nov-2026", "Mon", "09:00 - 10:00", "WRONG")],
            ),
            (
                CURRENT_WEEK,
                vec![class("Mon, 23-Nov-2026", "Mon", "09:00 - 10:00", "APU")],
            ),
        ]));
        let (engine, _dir, calls) = test_engine(source);
        let now = DateTime::parse_from_rfc3339("2026-11-22T16:30:00Z")
            .expect("valid instant")
            .with_timezone(&FixedOffset::east_opt(-12 * 3600).expect("valid host offset"));

        let next = engine.next_class(&config(), now).expect("next class");

        assert_next_class(next, "APU", (2026, 11, 23));
        assert_eq!(
            *calls.lock().expect("timetable calls"),
            vec![call(CURRENT_WEEK)]
        );
    }

    #[test]
    fn next_class_returns_error_when_the_current_week_cannot_be_obtained() {
        let source = SyntheticPortal::new(HashMap::from([(
            NEXT_WEEK,
            vec![class("Mon, 30-Nov-2026", "Mon", "09:00 - 10:00", "NEXT")],
        )]));
        source
            .failed_weeks
            .lock()
            .expect("failed weeks lock")
            .insert(CURRENT_WEEK.into());
        let (engine, _dir, calls) = test_engine(source);

        let error = engine
            .next_class(&config(), apu_time(2026, 11, 23, 12, 0))
            .expect_err("missing current week must be an error");

        assert_eq!(error, CoreError::Network);
        assert_eq!(
            *calls.lock().expect("timetable calls"),
            vec![call(CURRENT_WEEK)]
        );
    }

    #[test]
    fn next_class_does_not_fall_back_when_required_current_week_refresh_fails() {
        let source = SyntheticPortal::new(HashMap::from([
            (
                CURRENT_WEEK,
                vec![class("Mon, 23-Nov-2026", "Mon", "09:00 - 10:00", "PAST")],
            ),
            (
                NEXT_WEEK,
                vec![class("Mon, 30-Nov-2026", "Mon", "09:00 - 10:00", "NEXT")],
            ),
        ]));
        let failed_weeks = Arc::clone(&source.failed_weeks);
        let (engine, _dir, calls) = test_engine(source);
        let config = config();
        cache_weeks(&engine, &config, &[CURRENT_WEEK, NEXT_WEEK]);
        calls.lock().expect("timetable calls").clear();
        failed_weeks
            .lock()
            .expect("failed weeks lock")
            .insert(CURRENT_WEEK.into());

        let error = engine
            .next_class(&config, apu_time(2026, 11, 23, 12, 0))
            .expect_err("failed current refresh must not fall back to next week");

        assert_eq!(error, CoreError::Network);
        assert_eq!(
            *calls.lock().expect("timetable calls"),
            vec![call(CURRENT_WEEK)]
        );
    }

    #[test]
    fn next_class_returns_error_when_the_next_week_cannot_be_obtained() {
        let source = SyntheticPortal::new(HashMap::new());
        source
            .failed_weeks
            .lock()
            .expect("failed weeks lock")
            .insert(NEXT_WEEK.into());
        let (engine, _dir, calls) = test_engine(source);

        let error = engine
            .next_class(&config(), apu_time(2026, 11, 23, 12, 0))
            .expect_err("missing next week must be an error");

        assert_eq!(error, CoreError::Network);
        assert_eq!(
            *calls.lock().expect("timetable calls"),
            vec![call(CURRENT_WEEK), call(NEXT_WEEK)]
        );
    }

    #[test]
    fn engine_campus_schedule_uses_the_injected_cache_directory() {
        let source = SyntheticPortal::new(HashMap::new());
        let campus_calls = Arc::clone(&source.campus_calls);
        let (engine, dir, _calls) = test_engine(source);

        let result = engine.campus_schedule(false).expect("campus schedule");

        assert!(result.classes.is_empty());
        assert!(result.from_cache);
        assert_eq!(
            *campus_calls.lock().expect("campus calls"),
            vec![(dir.paths().cache_dir, false)]
        );
    }

    #[test]
    fn engine_loads_and_saves_config_through_its_explicit_paths() {
        let (engine, dir, _calls) = test_engine(SyntheticPortal::new(HashMap::new()));
        let config = config();

        assert_eq!(
            engine.load_config().expect("missing config"),
            Config::default()
        );
        engine.save_config(&config).expect("save config");
        assert_eq!(engine.load_config().expect("load saved config"), config);
        assert!(dir.paths().config_path.exists());
    }

    #[test]
    fn engine_load_config_reports_corrupt_json() {
        let (engine, dir, _calls) = test_engine(SyntheticPortal::new(HashMap::new()));
        fs::create_dir_all(dir.paths().config_path.parent().expect("config parent"))
            .expect("create config directory");
        fs::write(&dir.paths().config_path, b"{not-json").expect("write corrupt config");

        assert_eq!(
            engine.load_config().expect_err("corrupt config"),
            CoreError::Parse
        );
    }

    #[test]
    fn engine_sync_profile_returns_the_injected_profile() {
        let source = SyntheticPortal::new(HashMap::new());
        let profile_calls = Arc::clone(&source.profile_calls);
        let (engine, _dir, _calls) = test_engine(source);

        let profile = engine.sync_profile("TPTEST").expect("sync profile");

        assert_eq!(profile.intakes, vec!["INTAKE-A", "INTAKE-B"]);
        assert_eq!(profile.group, "GROUP-A");
        assert_eq!(
            *profile_calls.lock().expect("profile calls"),
            vec!["TPTEST"]
        );
    }

    #[test]
    fn engine_snapshot_methods_persist_and_reuse_timetable_and_exam_data() {
        let mut source = SyntheticPortal::new(HashMap::from([(
            CURRENT_WEEK,
            vec![class("Mon, 23-Nov-2026", "Mon", "09:00 - 10:00", "TEST101")],
        )]));
        source.exams = vec![exam()];
        let exam_calls = Arc::clone(&source.exam_calls);
        let (engine, _dir, calls) = test_engine(source);

        let refreshed_timetable: TimetableSnapshot = engine
            .refresh_timetable(INTAKE, GROUP, CURRENT_WEEK)
            .expect("refresh timetable");
        let refreshed_exams: ExamSnapshot = engine.refresh_exams(INTAKE).expect("refresh exams");
        let cached_timetable = engine
            .cached_timetable(INTAKE, GROUP, CURRENT_WEEK)
            .expect("read timetable")
            .expect("cached timetable");
        let cached_exams = engine
            .cached_exams(INTAKE)
            .expect("read exams")
            .expect("cached exams");

        assert_eq!(cached_timetable.classes, refreshed_timetable.classes);
        assert!(cached_timetable.from_cache);
        assert_eq!(cached_exams.exams, refreshed_exams.exams);
        assert!(cached_exams.from_cache);
        assert_eq!(
            *calls.lock().expect("timetable calls"),
            vec![call(CURRENT_WEEK)]
        );
        assert_eq!(*exam_calls.lock().expect("exam calls"), vec![INTAKE]);
    }
}
