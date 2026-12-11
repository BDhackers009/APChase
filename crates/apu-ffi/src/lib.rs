//! Synchronous UniFFI boundary for the Android companion.

// UniFFI generates a large metadata constant in the included scaffolding.
#![allow(clippy::large_const_arrays)]

use apu_core::{
    campus::{BlockFilter, CampusIndex, DurationFilter, RoomStatus},
    daily::{
        build_daily_snapshot, ClassEvent as CoreClassEvent, ExamEvent as CoreExamEvent,
        Freshness as CoreFreshness,
    },
    portal::{
        CampusFetchResult, ClassRow as CoreClassRow, Exam as CoreExam, ProfileData,
        ScheduledClass as CoreScheduledClass,
    },
    Config as CoreConfig, CoreError, Engine, EnginePaths,
};
use chrono::{DateTime, FixedOffset, NaiveDate, Weekday};
use std::{
    panic::{catch_unwind, AssertUnwindSafe},
    path::PathBuf,
    sync::atomic::{AtomicBool, Ordering},
    sync::{Arc, Mutex, MutexGuard},
};

uniffi::include_scaffolding!("apu");

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct EngineConfig {
    pub tp: String,
    pub intake: String,
    pub group: String,
    pub available_intakes: Vec<String>,
    pub snapshot_base_url: Option<String>,
    pub snapshot_cache_dir: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Profile {
    pub intakes: Vec<String>,
    pub group: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TimetableClass {
    pub date: String,
    pub time: String,
    pub room: String,
    pub loc: String,
    pub module: String,
    pub lecturer: String,
    pub weekday: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Exam {
    pub end_date: Option<String>,
    pub since: Option<String>,
    pub until: Option<String>,
    pub module: Option<String>,
    pub subject: Option<String>,
    pub venue: Option<String>,
    pub result_date: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct TimetableSnapshot {
    pub classes: Vec<TimetableClass>,
    pub refreshed_at: String,
    pub from_cache: bool,
    pub stale: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ExamSnapshot {
    pub exams: Vec<Exam>,
    pub refreshed_at: String,
    pub from_cache: bool,
    pub stale: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CampusClass {
    pub intake: Option<String>,
    pub modid: Option<String>,
    pub module_name: Option<String>,
    pub day: Option<String>,
    pub location: Option<String>,
    pub room: Option<String>,
    pub lecturer: Option<String>,
    pub time_from: Option<String>,
    pub time_to: Option<String>,
    pub time_from_iso: Option<String>,
    pub time_to_iso: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct CampusSnapshot {
    pub classes: Vec<CampusClass>,
    pub etag: Option<String>,
    pub last_modified: Option<String>,
    pub from_cache: bool,
    pub cache_error: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Freshness {
    pub timetable: Option<String>,
    pub exams: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ClassEvent {
    pub start: String,
    pub end: String,
    pub room: String,
    pub module: String,
    pub lecturer: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct ExamEvent {
    pub starts_at: String,
    pub date_only: bool,
    pub time_label: String,
    pub module: String,
    pub subject: String,
    pub venue: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct DailySnapshot {
    pub next_class: Option<ClassEvent>,
    pub today_classes: Vec<ClassEvent>,
    pub next_exam: Option<ExamEvent>,
    pub unknown_exams: u32,
    pub timetable_age_seconds: Option<i64>,
    pub exam_age_seconds: Option<i64>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RoomClass {
    pub start_min: u32,
    pub end_min: u32,
    pub module: String,
    pub lecturer: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RoomAvailability {
    pub room: String,
    pub status: String,
    pub until_min: Option<u32>,
    pub duration_minutes: Option<u32>,
    pub current_module: Option<String>,
    pub lecturer: Option<String>,
    pub classes: Vec<RoomClass>,
}

#[derive(Debug)]
pub struct EngineError {
    code: String,
    message: String,
}

impl EngineError {
    /// Stable machine-readable error category.
    pub fn code(&self) -> String {
        self.code.clone()
    }

    /// Fixed user-facing message with no upstream details.
    pub fn message(&self) -> String {
        self.message.clone()
    }

    fn closed() -> Arc<Self> {
        Arc::new(Self {
            code: "closed".into(),
            message: "engine is closed".into(),
        })
    }

    fn unknown() -> Arc<Self> {
        Arc::new(Self::from(CoreError::Unknown))
    }
}

impl From<CoreError> for EngineError {
    fn from(error: CoreError) -> Self {
        Self {
            code: error.code().into(),
            message: error.message().into(),
        }
    }
}

impl std::fmt::Display for EngineError {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str(&self.message)
    }
}

impl std::error::Error for EngineError {}

/// Application-scoped synchronous engine handle.
pub struct ApuEngine {
    engine: Mutex<Option<Engine>>,
    closed: AtomicBool,
}

impl ApuEngine {
    pub fn new(
        config_dir: String,
        cache_dir: String,
        snapshot_base_url: Option<String>,
        snapshot_cache_dir: Option<String>,
    ) -> Result<Self, Arc<EngineError>> {
        catch_ffi(
            || {
                let engine = Engine::new(EnginePaths {
                    config_path: PathBuf::from(config_dir).join("config.json"),
                    cache_dir: PathBuf::from(cache_dir),
                    snapshot_base_url,
                    snapshot_cache_dir: snapshot_cache_dir.map(PathBuf::from),
                })
                .map_err(|error| Arc::new(EngineError::from(error)))?;
                Ok(Self {
                    engine: Mutex::new(Some(engine)),
                    closed: AtomicBool::new(false),
                })
            },
            || {},
        )
    }

    pub fn load_config(&self) -> Result<EngineConfig, Arc<EngineError>> {
        self.catch_ffi(|| self.with_engine(|engine| engine.load_config().map(EngineConfig::from)))
    }

    pub fn save_config(&self, config: EngineConfig) -> Result<(), Arc<EngineError>> {
        self.catch_ffi(|| self.with_engine(|engine| engine.save_config(&CoreConfig::from(config))))
    }

    pub fn sync_profile(&self, tp: String) -> Result<Profile, Arc<EngineError>> {
        self.catch_ffi(|| self.with_engine(|engine| engine.sync_profile(&tp).map(Profile::from)))
    }

    pub fn cached_timetable(
        &self,
        intake: String,
        group: String,
        week: String,
    ) -> Result<Option<TimetableSnapshot>, Arc<EngineError>> {
        self.catch_ffi(|| {
            self.with_engine(|engine| {
                engine
                    .cached_timetable(&intake, &group, &week)
                    .map(|snapshot| snapshot.map(TimetableSnapshot::from))
            })
        })
    }

    pub fn refresh_timetable(
        &self,
        intake: String,
        group: String,
        week: String,
    ) -> Result<TimetableSnapshot, Arc<EngineError>> {
        self.catch_ffi(|| {
            self.with_engine(|engine| {
                engine
                    .refresh_timetable(&intake, &group, &week)
                    .map(TimetableSnapshot::from)
            })
        })
    }

    pub fn cached_exams(&self, intake: String) -> Result<Option<ExamSnapshot>, Arc<EngineError>> {
        self.catch_ffi(|| {
            self.with_engine(|engine| {
                engine
                    .cached_exams(&intake)
                    .map(|snapshot| snapshot.map(ExamSnapshot::from))
            })
        })
    }

    pub fn refresh_exams(&self, intake: String) -> Result<ExamSnapshot, Arc<EngineError>> {
        self.catch_ffi(|| {
            self.with_engine(|engine| engine.refresh_exams(&intake).map(ExamSnapshot::from))
        })
    }

    pub fn campus_schedule(&self, force_refresh: bool) -> Result<CampusSnapshot, Arc<EngineError>> {
        self.catch_ffi(|| {
            self.with_engine(|engine| {
                engine
                    .campus_schedule(force_refresh)
                    .map(CampusSnapshot::from)
            })
        })
    }

    pub fn daily_snapshot(
        &self,
        classes: Vec<TimetableClass>,
        exams: Vec<Exam>,
        week: String,
        now: String,
        freshness: Freshness,
    ) -> Result<DailySnapshot, Arc<EngineError>> {
        self.catch_ffi(|| {
            self.with_engine(|_| {
                let week = parse_date(&week)?;
                let now = parse_timestamp(&now)?;
                let freshness = CoreFreshness {
                    timetable: freshness
                        .timetable
                        .as_deref()
                        .map(parse_timestamp)
                        .transpose()?,
                    exams: freshness
                        .exams
                        .as_deref()
                        .map(parse_timestamp)
                        .transpose()?,
                };
                let classes: Vec<CoreClassRow> =
                    classes.into_iter().map(CoreClassRow::from).collect();
                let exams: Vec<CoreExam> = exams.into_iter().map(CoreExam::from).collect();
                let snapshot = build_daily_snapshot(&classes, &exams, week, now, freshness);
                Ok(DailySnapshot::from(snapshot))
            })
        })
    }

    pub fn room_availabilities(
        &self,
        day: String,
        now_minute: u32,
        block: String,
        duration: String,
        query: String,
    ) -> Result<Vec<RoomAvailability>, Arc<EngineError>> {
        self.catch_ffi(|| {
            self.with_engine(|engine| {
                let day = parse_day(&day)?;
                if now_minute >= 24 * 60 {
                    return Err(CoreError::Parse);
                }
                let block = parse_block(&block)?;
                let duration = parse_duration(&duration)?;
                let schedule = engine.campus_schedule(false)?;
                let mut index = CampusIndex::build(&schedule.classes);
                Ok(index
                    .availabilities(day, now_minute, block, duration, &query)
                    .into_iter()
                    .map(RoomAvailability::from)
                    .collect())
            })
        })
    }

    pub fn next_class(&self, now: String) -> Result<Option<ClassEvent>, Arc<EngineError>> {
        self.catch_ffi(|| {
            self.with_engine(|engine| {
                let config = engine.load_config()?;
                let now = parse_timestamp(&now)?;
                engine
                    .next_class(&config, now)
                    .map(|event| event.map(ClassEvent::from))
            })
        })
    }

    pub fn shutdown(&self) -> Result<(), Arc<EngineError>> {
        self.catch_ffi(|| {
            let already_closed = self.closed.swap(true, Ordering::SeqCst);
            let mut engine = self.lock_engine_recovering_poison();
            let had_engine = engine.take().is_some();
            if already_closed || !had_engine {
                return Err(EngineError::closed());
            }
            Ok(())
        })
    }

    fn with_engine<T>(
        &self,
        operation: impl FnOnce(&Engine) -> apu_core::Result<T>,
    ) -> Result<T, Arc<EngineError>> {
        if self.closed.load(Ordering::SeqCst) {
            return Err(EngineError::closed());
        }
        let engine = match self.engine.lock() {
            Ok(engine) => engine,
            Err(_) => {
                self.closed.store(true, Ordering::SeqCst);
                return Err(EngineError::closed());
            }
        };
        let engine = engine.as_ref().ok_or_else(EngineError::closed)?;
        operation(engine).map_err(|error| Arc::new(EngineError::from(error)))
    }

    fn catch_ffi<T>(
        &self,
        operation: impl FnOnce() -> Result<T, Arc<EngineError>>,
    ) -> Result<T, Arc<EngineError>> {
        catch_ffi(operation, || self.mark_closed())
    }

    fn mark_closed(&self) {
        self.closed.store(true, Ordering::SeqCst);
    }

    fn lock_engine_recovering_poison(&self) -> MutexGuard<'_, Option<Engine>> {
        match self.engine.lock() {
            Ok(engine) => engine,
            Err(poisoned) => poisoned.into_inner(),
        }
    }
}

fn catch_ffi<T>(
    operation: impl FnOnce() -> Result<T, Arc<EngineError>>,
    on_panic: impl FnOnce(),
) -> Result<T, Arc<EngineError>> {
    match catch_unwind(AssertUnwindSafe(operation)) {
        Ok(result) => result,
        Err(_) => {
            on_panic();
            Err(EngineError::unknown())
        }
    }
}

fn parse_date(value: &str) -> apu_core::Result<NaiveDate> {
    NaiveDate::parse_from_str(value, "%Y-%m-%d").map_err(|_| CoreError::Parse)
}

fn parse_timestamp(value: &str) -> apu_core::Result<DateTime<FixedOffset>> {
    DateTime::parse_from_rfc3339(value).map_err(|_| CoreError::Parse)
}

fn normalize_timestamp(value: Option<String>) -> Option<String> {
    value.and_then(|value| {
        DateTime::parse_from_rfc3339(&value)
            .ok()
            .map(|timestamp| timestamp.to_rfc3339())
    })
}

fn parse_day(value: &str) -> apu_core::Result<Weekday> {
    match value.to_ascii_lowercase().as_str() {
        "mon" | "monday" => Ok(Weekday::Mon),
        "tue" | "tuesday" => Ok(Weekday::Tue),
        "wed" | "wednesday" => Ok(Weekday::Wed),
        "thu" | "thursday" => Ok(Weekday::Thu),
        "fri" | "friday" => Ok(Weekday::Fri),
        "sat" | "saturday" => Ok(Weekday::Sat),
        "sun" | "sunday" => Ok(Weekday::Sun),
        _ => Err(CoreError::Parse),
    }
}

fn parse_block(value: &str) -> apu_core::Result<BlockFilter> {
    match value.to_ascii_lowercase().as_str() {
        "all" => Ok(BlockFilter::All),
        "block_a" => Ok(BlockFilter::BlockA),
        "block_b" => Ok(BlockFilter::BlockB),
        "block_c" => Ok(BlockFilter::BlockC),
        "block_d" => Ok(BlockFilter::BlockD),
        "block_e" => Ok(BlockFilter::BlockE),
        "spine" => Ok(BlockFilter::Spine),
        "auditorium" => Ok(BlockFilter::Auditorium),
        "labs" => Ok(BlockFilter::Labs),
        _ => Err(CoreError::Parse),
    }
}

fn parse_duration(value: &str) -> apu_core::Result<DurationFilter> {
    match value.to_ascii_lowercase().as_str() {
        "all" => Ok(DurationFilter::All),
        "min_1_hour" => Ok(DurationFilter::Min1Hour),
        "min_2_hours" => Ok(DurationFilter::Min2Hours),
        "min_3_hours" => Ok(DurationFilter::Min3Hours),
        "rest_of_day" => Ok(DurationFilter::RestOfDay),
        _ => Err(CoreError::Parse),
    }
}

impl From<CoreConfig> for EngineConfig {
    fn from(config: CoreConfig) -> Self {
        Self {
            tp: config.tp,
            intake: config.intake,
            group: config.group,
            available_intakes: config.available_intakes,
            snapshot_base_url: config.snapshot_base_url,
            snapshot_cache_dir: config.snapshot_cache_dir,
        }
    }
}

impl From<EngineConfig> for CoreConfig {
    fn from(config: EngineConfig) -> Self {
        Self {
            tp: config.tp,
            intake: config.intake,
            group: config.group,
            available_intakes: config.available_intakes,
            snapshot_base_url: config.snapshot_base_url,
            snapshot_cache_dir: config.snapshot_cache_dir,
        }
    }
}

impl From<ProfileData> for Profile {
    fn from(profile: ProfileData) -> Self {
        Self {
            intakes: profile.intakes,
            group: profile.group,
        }
    }
}

impl From<CoreClassRow> for TimetableClass {
    fn from(class: CoreClassRow) -> Self {
        Self {
            date: class.date,
            time: class.time,
            room: class.room,
            loc: class.loc,
            module: class.module,
            lecturer: class.lecturer,
            weekday: class.weekday,
        }
    }
}

impl From<TimetableClass> for CoreClassRow {
    fn from(class: TimetableClass) -> Self {
        Self {
            date: class.date,
            time: class.time,
            room: class.room,
            loc: class.loc,
            module: class.module,
            lecturer: class.lecturer,
            weekday: class.weekday,
        }
    }
}

impl From<CoreExam> for Exam {
    fn from(exam: CoreExam) -> Self {
        Self {
            end_date: exam.end_date,
            since: normalize_timestamp(exam.since),
            until: normalize_timestamp(exam.until),
            module: exam.module,
            subject: exam.subject,
            venue: exam.venue,
            result_date: exam.result_date,
        }
    }
}

impl From<Exam> for CoreExam {
    fn from(exam: Exam) -> Self {
        Self {
            end_date: exam.end_date,
            since: normalize_timestamp(exam.since),
            until: normalize_timestamp(exam.until),
            module: exam.module,
            subject: exam.subject,
            venue: exam.venue,
            result_date: exam.result_date,
        }
    }
}

impl From<apu_core::TimetableSnapshot> for TimetableSnapshot {
    fn from(snapshot: apu_core::TimetableSnapshot) -> Self {
        Self {
            classes: snapshot
                .classes
                .into_iter()
                .map(TimetableClass::from)
                .collect(),
            refreshed_at: snapshot.refreshed_at.to_rfc3339(),
            from_cache: snapshot.from_cache,
            stale: snapshot.stale,
        }
    }
}

impl From<apu_core::ExamSnapshot> for ExamSnapshot {
    fn from(snapshot: apu_core::ExamSnapshot) -> Self {
        Self {
            exams: snapshot.exams.into_iter().map(Exam::from).collect(),
            refreshed_at: snapshot.refreshed_at.to_rfc3339(),
            from_cache: snapshot.from_cache,
            stale: snapshot.stale,
        }
    }
}

impl From<CoreScheduledClass> for CampusClass {
    fn from(class: CoreScheduledClass) -> Self {
        Self {
            intake: class.intake,
            modid: class.modid,
            module_name: class.module_name,
            day: class.day,
            location: class.location,
            room: class.room,
            lecturer: class.lecturer,
            time_from: class.time_from,
            time_to: class.time_to,
            time_from_iso: normalize_timestamp(class.time_from_iso),
            time_to_iso: normalize_timestamp(class.time_to_iso),
        }
    }
}

impl From<CampusFetchResult> for CampusSnapshot {
    fn from(result: CampusFetchResult) -> Self {
        Self {
            classes: result.classes.into_iter().map(CampusClass::from).collect(),
            etag: result.etag,
            last_modified: result.last_modified,
            from_cache: result.from_cache,
            cache_error: result.cache_error,
        }
    }
}

impl From<CoreClassEvent> for ClassEvent {
    fn from(event: CoreClassEvent) -> Self {
        Self {
            start: event.start.to_rfc3339(),
            end: event.end.to_rfc3339(),
            room: event.room,
            module: event.module,
            lecturer: event.lecturer,
        }
    }
}

impl From<CoreExamEvent> for ExamEvent {
    fn from(event: CoreExamEvent) -> Self {
        Self {
            starts_at: event.starts_at.to_rfc3339(),
            date_only: event.date_only,
            time_label: event.time_label,
            module: event.module,
            subject: event.subject,
            venue: event.venue,
        }
    }
}

impl From<apu_core::daily::DailySnapshot> for DailySnapshot {
    fn from(snapshot: apu_core::daily::DailySnapshot) -> Self {
        Self {
            next_class: snapshot.next_class.map(ClassEvent::from),
            today_classes: snapshot
                .today_classes
                .into_iter()
                .map(ClassEvent::from)
                .collect(),
            next_exam: snapshot.next_exam.map(ExamEvent::from),
            unknown_exams: u32::try_from(snapshot.unknown_exams).unwrap_or(u32::MAX),
            timetable_age_seconds: snapshot.timetable_age.map(|age| age.num_seconds()),
            exam_age_seconds: snapshot.exam_age.map(|age| age.num_seconds()),
        }
    }
}

impl From<apu_core::campus::RoomDayClass> for RoomClass {
    fn from(class: apu_core::campus::RoomDayClass) -> Self {
        Self {
            start_min: class.start_min,
            end_min: class.end_min,
            module: class.module,
            lecturer: class.lecturer,
        }
    }
}

impl From<apu_core::RoomAvailability> for RoomAvailability {
    fn from(availability: apu_core::RoomAvailability) -> Self {
        let (status, until_min, duration_minutes, current_module, lecturer) =
            match availability.status {
                RoomStatus::VacantAllDay => ("vacant_all_day", None, None, None, None),
                RoomStatus::VacantNow {
                    until_min,
                    dur_mins,
                } => ("vacant_now", Some(until_min), Some(dur_mins), None, None),
                RoomStatus::OccupiedNow {
                    until_min,
                    current_module,
                    lecturer,
                } => (
                    "occupied_now",
                    Some(until_min),
                    None,
                    Some(current_module),
                    Some(lecturer),
                ),
                RoomStatus::Unknown => ("unknown", None, None, None, None),
            };
        Self {
            room: availability.room,
            status: status.into(),
            until_min,
            duration_minutes,
            current_module,
            lecturer,
            classes: availability
                .classes
                .into_iter()
                .map(RoomClass::from)
                .collect(),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::{
        fs,
        sync::atomic::{AtomicUsize, Ordering},
        time::{SystemTime, UNIX_EPOCH},
    };

    fn create_test_engine(
        config_dir: String,
        cache_dir: String,
    ) -> Result<ApuEngine, Arc<EngineError>> {
        ApuEngine::new(config_dir, cache_dir, None, None)
    }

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
                "apu-ffi-test-{}-{nonce}-{sequence}",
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

    #[test]
    fn config_round_trips_through_the_public_ffi_api() {
        let dir = TestDir::new();
        let config_dir = dir.0.join("config");
        let cache_dir = dir.0.join("cache");
        let engine = create_test_engine(
            config_dir.to_string_lossy().into_owned(),
            cache_dir.to_string_lossy().into_owned(),
        )
        .expect("create engine");
        let config = EngineConfig {
            tp: "TPTEST".into(),
            intake: "INTAKE-A".into(),
            group: "GROUP-A".into(),
            available_intakes: vec!["INTAKE-A".into(), "INTAKE-B".into()],
            snapshot_base_url: Some("https://snapshot.example.invalid".into()),
            snapshot_cache_dir: Some("cache-dir/snapshots".into()),
        };

        engine.save_config(config.clone()).expect("save config");

        assert_eq!(engine.load_config().expect("load config"), config);
        assert!(config_dir.join("config.json").exists());
    }

    #[test]
    fn shutdown_marks_the_engine_closed_for_every_later_call() {
        let dir = TestDir::new();
        let engine = create_test_engine(
            dir.0.join("config").to_string_lossy().into_owned(),
            dir.0.join("cache").to_string_lossy().into_owned(),
        )
        .expect("create engine");

        engine.shutdown().expect("shut down engine");
        let load_error = engine
            .load_config()
            .expect_err("closed engine must reject loads");
        let shutdown_error = engine
            .shutdown()
            .expect_err("closed engine must reject another shutdown");

        assert_eq!(load_error.code(), "closed");
        assert_eq!(load_error.message(), "engine is closed");
        assert_eq!(shutdown_error.code(), "closed");
        assert_eq!(shutdown_error.message(), "engine is closed");
    }

    #[test]
    fn caught_panic_fails_closed_and_shutdown_remains_reliable() {
        let dir = TestDir::new();
        let engine = create_test_engine(
            dir.0.join("config").to_string_lossy().into_owned(),
            dir.0.join("cache").to_string_lossy().into_owned(),
        )
        .expect("create engine");

        let panic_error = engine
            .catch_ffi(|| -> Result<(), Arc<EngineError>> {
                let _guard = engine.engine.lock().expect("lock engine inside panic test");
                panic!("synthetic panic while the engine mutex is held")
            })
            .expect_err("panic must be caught at the instance boundary");
        let load_error = engine
            .load_config()
            .expect_err("engine must fail closed after a caught panic");
        let shutdown_error = engine
            .shutdown()
            .expect_err("shutdown must report the already closed engine");

        assert_eq!(panic_error.code(), "unknown");
        assert_eq!(load_error.code(), "closed");
        assert_eq!(load_error.message(), "engine is closed");
        assert_eq!(shutdown_error.code(), "closed");
        assert_eq!(shutdown_error.message(), "engine is closed");
    }

    #[test]
    fn poisoned_engine_mutex_fails_closed_instead_of_unknown() {
        let dir = TestDir::new();
        let engine = create_test_engine(
            dir.0.join("config").to_string_lossy().into_owned(),
            dir.0.join("cache").to_string_lossy().into_owned(),
        )
        .expect("create engine");
        let poison = std::panic::catch_unwind(AssertUnwindSafe(|| {
            let _guard = engine.engine.lock().expect("lock engine for poison test");
            panic!("synthetic panic while the engine mutex is held");
        }));
        assert!(poison.is_err());

        let load_error = engine
            .load_config()
            .expect_err("poisoned engine must fail closed");
        let shutdown_error = engine
            .shutdown()
            .expect_err("shutdown must recover the poisoned lock and report closed");

        assert_eq!(load_error.code(), "closed");
        assert_eq!(load_error.message(), "engine is closed");
        assert_eq!(shutdown_error.code(), "closed");
        assert_eq!(shutdown_error.message(), "engine is closed");
    }

    #[test]
    fn core_errors_map_to_stable_safe_ffi_errors() {
        let cases = [
            (
                apu_core::CoreError::Network,
                "network",
                "network request failed",
            ),
            (
                apu_core::CoreError::Parse,
                "parse",
                "data could not be parsed",
            ),
            (
                apu_core::CoreError::Cache,
                "cache",
                "cache operation failed",
            ),
            (
                apu_core::CoreError::Config,
                "config",
                "configuration operation failed",
            ),
            (
                apu_core::CoreError::Unknown,
                "unknown",
                "engine operation failed",
            ),
        ];

        for (core, code, message) in cases {
            let error = EngineError::from(core);
            assert_eq!(error.code(), code);
            assert_eq!(error.message(), message);
        }
    }

    #[test]
    fn corrupt_config_maps_to_parse_and_unreadable_config_maps_to_config() {
        let dir = TestDir::new();
        let config_dir = dir.0.join("config");
        let cache_dir = dir.0.join("cache");
        fs::create_dir_all(&config_dir).expect("create config directory");
        let engine = create_test_engine(
            config_dir.to_string_lossy().into_owned(),
            cache_dir.to_string_lossy().into_owned(),
        )
        .expect("create engine");
        fs::write(config_dir.join("config.json"), b"{not-json").expect("write corrupt config");

        let parse_error = engine.load_config().expect_err("corrupt config must fail");
        fs::remove_file(config_dir.join("config.json")).expect("remove corrupt config");
        fs::create_dir(config_dir.join("config.json")).expect("create directory at config path");
        let config_error = engine
            .load_config()
            .expect_err("unreadable config must fail");

        assert_eq!(parse_error.code(), "parse");
        assert_eq!(config_error.code(), "config");
    }

    #[test]
    fn cached_snapshots_map_optional_values_and_rfc3339_timestamps() {
        let dir = TestDir::new();
        let cache_dir = dir.0.join("cache");
        fs::create_dir_all(&cache_dir).expect("create cache directory");
        let refreshed_at = "2026-11-24T01:00:00+08:00";
        fs::write(
            cache_dir.join("timetable-v1-INTAKE%2DA-GROUP%2DA-2026%2D11%2D23.json"),
            format!(
                r#"{{"version":1,"fetched_at":"{refreshed_at}","data":[{{"date":"Mon, 23-Nov-2026","time":"09:00 - 10:00","room":"E-05-01","loc":"APU","module":"TEST101","lecturer":"Synthetic Lecturer","weekday":"Mon"}}]}}"#
            ),
        )
        .expect("write timetable cache");
        fs::write(
            cache_dir.join("exams-v1-INTAKE%2DA.json"),
            format!(
                r#"{{"version":1,"fetched_at":"{refreshed_at}","data":[{{"endDate":"2026-12-01","since":"2026-12-01T09:00:00+08:00","until":null,"module":"TEST201","subjectDescription":null,"venue":"E-05-02","resultDate":null}}]}}"#
            ),
        )
        .expect("write exam cache");
        let engine = create_test_engine(
            dir.0.join("config").to_string_lossy().into_owned(),
            cache_dir.to_string_lossy().into_owned(),
        )
        .expect("create engine");

        let timetable = engine
            .cached_timetable("INTAKE-A".into(), "GROUP-A".into(), "2026-11-23".into())
            .expect("read timetable")
            .expect("cached timetable");
        let exams = engine
            .cached_exams("INTAKE-A".into())
            .expect("read exams")
            .expect("cached exams");

        assert_eq!(timetable.refreshed_at, refreshed_at);
        assert!(timetable.from_cache);
        assert_eq!(timetable.classes[0].module, "TEST101");
        assert_eq!(exams.refreshed_at, refreshed_at);
        assert!(exams.from_cache);
        assert_eq!(exams.exams[0].until, None);
        assert_eq!(exams.exams[0].subject, None);
        assert_eq!(exams.exams[0].result_date, None);
    }

    #[test]
    fn exam_timestamps_are_normalized_or_dropped_at_the_ffi_boundary() {
        let dir = TestDir::new();
        let cache_dir = dir.0.join("cache");
        fs::create_dir_all(&cache_dir).expect("create cache directory");
        fs::write(
            cache_dir.join("exams-v1-INTAKE%2DA.json"),
            r#"{"version":1,"fetched_at":"2026-11-24T01:00:00+08:00","data":[{"since":"2026-12-01T01:00:00Z","until":"2026-12-01T03:00:00+08:00"},{"since":"TBA","until":"not-a-timestamp"}]}"#,
        )
        .expect("write exam cache");
        let engine = create_test_engine(
            dir.0.join("config").to_string_lossy().into_owned(),
            cache_dir.to_string_lossy().into_owned(),
        )
        .expect("create engine");

        let exams = engine
            .cached_exams("INTAKE-A".into())
            .expect("read exams")
            .expect("cached exams");

        assert_eq!(
            exams.exams[0].since.as_deref(),
            Some("2026-12-01T01:00:00+00:00")
        );
        assert_eq!(
            exams.exams[0].until.as_deref(),
            Some("2026-12-01T03:00:00+08:00")
        );
        assert_eq!(exams.exams[1].since, None);
        assert_eq!(exams.exams[1].until, None);

        let core = CoreExam::from(Exam {
            end_date: None,
            since: Some("2026-12-01T01:00:00Z".into()),
            until: Some("TBA".into()),
            module: None,
            subject: None,
            venue: None,
            result_date: None,
        });
        assert_eq!(core.since.as_deref(), Some("2026-12-01T01:00:00+00:00"));
        assert_eq!(core.until, None);
    }

    #[test]
    fn daily_snapshot_maps_dates_and_preserves_unknown_freshness() {
        let dir = TestDir::new();
        let engine = create_test_engine(
            dir.0.join("config").to_string_lossy().into_owned(),
            dir.0.join("cache").to_string_lossy().into_owned(),
        )
        .expect("create engine");
        let classes = vec![TimetableClass {
            date: "Mon, 23-Nov-2026".into(),
            time: "09:00 - 10:00".into(),
            room: "E-05-01".into(),
            loc: "APU".into(),
            module: "TEST101".into(),
            lecturer: "Synthetic Lecturer".into(),
            weekday: "Mon".into(),
        }];
        let exams = vec![Exam {
            end_date: Some("2026-12-01".into()),
            since: Some("2026-12-01T09:00:00+08:00".into()),
            until: Some("2026-12-01T11:00:00+08:00".into()),
            module: Some("TEST201".into()),
            subject: Some("Synthetic Subject".into()),
            venue: Some("E-05-02".into()),
            result_date: None,
        }];

        let snapshot = engine
            .daily_snapshot(
                classes,
                exams,
                "2026-11-23".into(),
                "2026-11-23T08:00:00+08:00".into(),
                Freshness {
                    timetable: None,
                    exams: None,
                },
            )
            .expect("daily snapshot");

        let next = snapshot.next_class.expect("next class");
        assert_eq!(next.start, "2026-11-23T09:00:00+08:00");
        assert_eq!(next.end, "2026-11-23T10:00:00+08:00");
        assert_eq!(snapshot.today_classes.len(), 1);
        assert_eq!(
            snapshot.next_exam.expect("next exam").starts_at,
            "2026-12-01T09:00:00+08:00"
        );
        assert_eq!(snapshot.timetable_age_seconds, None);
        assert_eq!(snapshot.exam_age_seconds, None);
    }

    #[test]
    fn invalid_ffi_dates_return_parse_errors() {
        let dir = TestDir::new();
        let engine = create_test_engine(
            dir.0.join("config").to_string_lossy().into_owned(),
            dir.0.join("cache").to_string_lossy().into_owned(),
        )
        .expect("create engine");

        let error = engine
            .daily_snapshot(
                Vec::new(),
                Vec::new(),
                "not-a-date".into(),
                "not-a-timestamp".into(),
                Freshness {
                    timetable: None,
                    exams: None,
                },
            )
            .expect_err("invalid dates must fail");

        assert_eq!(error.code(), "parse");
    }

    #[test]
    fn room_availabilities_map_status_strings_from_the_cached_campus_schedule() {
        let dir = TestDir::new();
        let cache_dir = dir.0.join("cache");
        fs::create_dir_all(&cache_dir).expect("create cache directory");
        let monday = apu_monday();
        fs::write(
            cache_dir.join(format!("weektimetable-{monday}.json")),
            r#"[
                {"ROOM":"E-05-01","DAY":"MON","TIME_FROM_ISO":"2026-11-23T09:00:00+08:00","TIME_TO_ISO":"2026-11-23T10:00:00+08:00","MODULE_NAME":"TEST101","LECTURER":"Synthetic Lecturer"},
                {"ROOM":"E-05-02","DAY":"MON","TIME_FROM_ISO":"bad","TIME_TO_ISO":"bad"}
            ]"#,
        )
        .expect("write campus cache");
        let engine = create_test_engine(
            dir.0.join("config").to_string_lossy().into_owned(),
            cache_dir.to_string_lossy().into_owned(),
        )
        .expect("create engine");

        let rooms = engine
            .room_availabilities("mon".into(), 540, "all".into(), "all".into(), "".into())
            .expect("room availabilities");

        assert_eq!(rooms.len(), 2);
        let occupied = rooms
            .iter()
            .find(|room| room.room == "E-05-01")
            .expect("occupied room");
        assert_eq!(occupied.status, "occupied_now");
        assert_eq!(occupied.until_min, Some(600));
        assert_eq!(occupied.current_module.as_deref(), Some("TEST101"));
        let unknown = rooms
            .iter()
            .find(|room| room.room == "E-05-02")
            .expect("unknown room");
        assert_eq!(unknown.status, "unknown");
    }

    #[test]
    fn campus_iso_timestamps_are_normalized_or_dropped_at_the_ffi_boundary() {
        let dir = TestDir::new();
        let cache_dir = dir.0.join("cache");
        fs::create_dir_all(&cache_dir).expect("create cache directory");
        fs::write(
            cache_dir.join(format!("weektimetable-{}.json", apu_monday())),
            r#"[
                {"ROOM":"E-05-01","TIME_FROM_ISO":"2026-11-23T01:00:00Z","TIME_TO_ISO":"2026-11-23T10:00:00+08:00"},
                {"ROOM":"E-05-02","TIME_FROM_ISO":"TBA","TIME_TO_ISO":"2026-11-23T10:00:00"},
                {"ROOM":"E-05-03","TIME_FROM_ISO":"2026-11-23T09:00:00+08:00","TIME_TO_ISO":"bad"}
            ]"#,
        )
        .expect("write campus cache");
        let engine = create_test_engine(
            dir.0.join("config").to_string_lossy().into_owned(),
            cache_dir.to_string_lossy().into_owned(),
        )
        .expect("create engine");

        let schedule = engine.campus_schedule(false).expect("campus schedule");
        let first = schedule
            .classes
            .iter()
            .find(|class| class.room.as_deref() == Some("E-05-01"))
            .expect("first class");
        let second = schedule
            .classes
            .iter()
            .find(|class| class.room.as_deref() == Some("E-05-02"))
            .expect("second class");
        let third = schedule
            .classes
            .iter()
            .find(|class| class.room.as_deref() == Some("E-05-03"))
            .expect("third class");

        assert_eq!(
            first.time_from_iso.as_deref(),
            Some("2026-11-23T01:00:00+00:00")
        );
        assert_eq!(
            first.time_to_iso.as_deref(),
            Some("2026-11-23T10:00:00+08:00")
        );
        assert_eq!(second.time_from_iso, None);
        assert_eq!(second.time_to_iso, None);
        assert_eq!(
            third.time_from_iso.as_deref(),
            Some("2026-11-23T09:00:00+08:00")
        );
        assert_eq!(third.time_to_iso, None);
    }

    #[test]
    fn next_class_uses_saved_config_and_returns_rfc3339() {
        let dir = TestDir::new();
        let cache_dir = dir.0.join("cache");
        fs::create_dir_all(&cache_dir).expect("create cache directory");
        fs::write(
            cache_dir.join("timetable-v1-INTAKE%2DA-GROUP%2DA-2026%2D11%2D23.json"),
            r#"{"version":1,"fetched_at":"2026-11-23T08:00:00+08:00","data":[{"date":"Mon, 23-Nov-2026","time":"10:00 - 11:00","room":"E-05-01","loc":"APU","module":"TEST101","lecturer":"Synthetic Lecturer","weekday":"Mon"}]}"#,
        )
        .expect("write timetable cache");
        let engine = create_test_engine(
            dir.0.join("config").to_string_lossy().into_owned(),
            cache_dir.to_string_lossy().into_owned(),
        )
        .expect("create engine");
        engine
            .save_config(EngineConfig {
                tp: "TPTEST".into(),
                intake: "INTAKE-A".into(),
                group: "GROUP-A".into(),
                available_intakes: vec!["INTAKE-A".into()],
                snapshot_base_url: None,
                snapshot_cache_dir: None,
            })
            .expect("save config");

        let next = engine
            .next_class("2026-11-23T09:30:00+08:00".into())
            .expect("next class")
            .expect("upcoming class");

        assert_eq!(next.start, "2026-11-23T10:00:00+08:00");
        assert_eq!(next.module, "TEST101");
    }

    #[test]
    fn invalid_room_filters_return_parse_errors() {
        let dir = TestDir::new();
        let engine = create_test_engine(
            dir.0.join("config").to_string_lossy().into_owned(),
            dir.0.join("cache").to_string_lossy().into_owned(),
        )
        .expect("create engine");

        let day_error = engine
            .room_availabilities("someday".into(), 540, "all".into(), "all".into(), "".into())
            .expect_err("invalid day must fail");
        let minute_error = engine
            .room_availabilities("mon".into(), 1440, "all".into(), "all".into(), "".into())
            .expect_err("invalid minute must fail");
        let block_error = engine
            .room_availabilities("mon".into(), 540, "invalid".into(), "all".into(), "".into())
            .expect_err("invalid block must fail");
        let duration_error = engine
            .room_availabilities("mon".into(), 540, "all".into(), "invalid".into(), "".into())
            .expect_err("invalid duration must fail");

        for error in [day_error, minute_error, block_error, duration_error] {
            assert_eq!(error.code(), "parse");
        }
    }

    #[test]
    fn ffi_boundary_catches_panics_as_unknown_errors() {
        let error = catch_ffi(
            || -> Result<(), Arc<EngineError>> { panic!("synthetic panic") },
            || {},
        )
        .expect_err("panic must become an error");

        assert_eq!(error.code(), "unknown");
        assert_eq!(error.message(), "engine operation failed");
    }

    fn apu_monday() -> String {
        use chrono::{Datelike, Duration, FixedOffset};
        let now =
            chrono::Utc::now().with_timezone(&FixedOffset::east_opt(8 * 3600).expect("UTC+8"));
        (now.date_naive() - Duration::days(now.weekday().num_days_from_monday() as i64))
            .format("%Y-%m-%d")
            .to_string()
    }
}
