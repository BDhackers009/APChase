#[cfg(test)]
use apu_core::campus::iso_time_slice;

use anyhow::Result;
use apu_core::{
    campus::{
        next_classroom_day, BlockFilter, CampusIndex, DurationFilter, RoomAvailability, RoomStatus,
    },
    config::{Config, ConfigStore},
    daily::{build_daily_snapshot, parse_exam, ApuClock, DailySnapshot, ExamEvent, Freshness},
    portal::{CampusFetchResult, ClassRow, Exam, PortalClient, ScheduledClass},
};
use chrono::{DateTime, Datelike, Duration, FixedOffset, NaiveDate, Timelike, Weekday};
use crossterm::event::{self, Event, KeyCode, KeyEventKind};
use ratatui::{
    layout::{Alignment, Constraint, Direction, Layout, Rect},
    style::{Color, Modifier, Style},
    text::{Line, Span},
    widgets::{
        Block, BorderType, Borders, Clear, List, ListItem, ListState, Paragraph, Row, Table,
        TableState, Tabs, Wrap,
    },
    DefaultTerminal, Frame,
};
use std::{
    collections::HashMap,
    sync::mpsc::{self, Receiver, Sender},
    thread,
    time::{Duration as StdDuration, Instant},
};

// ==============================================================================
// Classroom Finder Logic & Enums
// ==============================================================================

// ==============================================================================
// Background Messages
// ==============================================================================

type RequestId = u64;

#[derive(Clone, PartialEq, Eq, Hash, Debug)]
enum RequestKey {
    Profile {
        tp: String,
    },
    Timetable {
        intake: String,
        group: String,
        week: String,
    },
    Exams {
        intake: String,
    },
    Campus,
    QuickLookupProfile {
        tp: String,
    },
    QuickLookupExams {
        intake: String,
    },
}

enum WorkerPayload {
    FetchProfile { save: bool },
    FetchTimetable,
    FetchExams,
    FetchWeekTimetable { force_refresh: bool },
    QuickLookup { query: String },
}

struct WorkerRequest {
    request_id: RequestId,
    key: RequestKey,
    payload: WorkerPayload,
}

enum ResponseOutcome {
    ProfileLoaded {
        tp: String,
        intakes: Vec<String>,
        selected_intake: String,
        group: String,
        save: bool,
    },
    TimetableLoaded(Vec<ClassRow>),
    ExamsLoaded(Vec<Exam>),
    WeekTimetableLoaded(CampusFetchResult),
    QuickLookupProfile {
        intake: String,
        group: String,
    },
    QuickLookupExams(Vec<Exam>),
    Error(String),
}

struct WorkerResponse {
    request_id: RequestId,
    key: RequestKey,
    outcome: ResponseOutcome,
}

// ==============================================================================
// App State
// ==============================================================================

#[derive(PartialEq, Clone, Copy)]
enum Tab {
    Timetable = 0,
    Exams = 1,
    ClassroomFinder = 2,
    QuickLookup = 3,
    Profile = 4,
    Today = 5,
}

impl Tab {
    fn from_index(i: usize) -> Self {
        match i {
            0 => Tab::Timetable,
            1 => Tab::Exams,
            2 => Tab::ClassroomFinder,
            3 => Tab::QuickLookup,
            5 => Tab::Today,
            _ => Tab::Profile,
        }
    }
}

#[derive(Clone, PartialEq, Eq, Hash, Debug)]
struct TimetableKey {
    intake: String,
    group: String,
    week: String,
}

#[derive(Clone, Debug)]
struct CachedTimetable {
    classes: Vec<ClassRow>,
    refreshed_at: Option<DateTime<FixedOffset>>,
}

struct LookupIdentity {
    tp: Option<String>,
    intake: String,
    group: String,
}

struct App {
    tab: Tab,
    config: Config,
    config_store: ConfigStore,
    lookup: Option<LookupIdentity>,
    classes: Vec<ClassRow>,
    classes_cache: HashMap<TimetableKey, CachedTimetable>,
    exams: Vec<Exam>,
    timetable_refreshed_at: Option<DateTime<FixedOffset>>,
    exams_refreshed_at: Option<DateTime<FixedOffset>>,
    timetable_loading: bool,
    exams_loading: bool,
    timetable_error: Option<String>,
    exams_error: Option<String>,
    week_offset: i64,
    day_filter: Option<Weekday>,

    // Classroom Finder
    all_scheduled_classes: Vec<ScheduledClass>,
    campus_index: CampusIndex,
    room_availabilities: Vec<RoomAvailability>,
    campus_etag: Option<String>,
    campus_last_modified: Option<String>,
    campus_from_cache: bool,
    classroom_day: Option<Weekday>,
    block_filter: BlockFilter,
    duration_filter: DurationFilter,
    room_search: String,
    room_table_state: TableState,

    // UI Table States
    timetable_table_state: TableState,
    exams_table_state: TableState,
    intake_list_state: ListState,

    // Inputs & Modals
    input_buf: String,
    input_prompt: Option<String>,
    input_callback: Option<InputCallback>,

    // Status
    status: String,
    loading: bool,
    pending_requests: u32,
    next_request_id: RequestId,
    latest_timetable_request: Option<RequestId>,
    latest_exams_request: Option<RequestId>,
    latest_profile_request: Option<RequestId>,
    latest_campus_request: Option<RequestId>,
    latest_lookup_request: Option<RequestId>,
    desired_profile_key: Option<RequestKey>,
    desired_lookup_key: Option<RequestKey>,
    spinner_idx: usize,
    should_quit: bool,

    // Worker Channel
    req_tx: Sender<WorkerRequest>,
}

enum InputCallback {
    SetTp,
    QuickLookup,
    ManualDate,
    RoomSearch,
}

impl App {
    fn new(req_tx: Sender<WorkerRequest>) -> Self {
        let config_store =
            ConfigStore::new(dirs::home_dir().unwrap_or_default().join(".apu_tui.json"));
        let config = config_store.load();
        let mut app = Self::from_config(req_tx, config_store, config);
        if !app.config.intake.is_empty() {
            app.load_current_timetable();
            app.load_current_exams();
        }
        app.sync_intake_selection();
        app
    }

    fn from_config(
        req_tx: Sender<WorkerRequest>,
        config_store: ConfigStore,
        config: Config,
    ) -> Self {
        let status = if config.tp.is_empty() {
            "No saved profile. Switch to [5] Profile to configure.".into()
        } else {
            format!("Loaded profile {} ({})", config.tp, config.intake)
        };
        Self {
            tab: if config.tp.is_empty() {
                Tab::Profile
            } else {
                Tab::Today
            },
            config,
            config_store,
            lookup: None,
            classes: vec![],
            classes_cache: HashMap::new(),
            exams: vec![],
            timetable_refreshed_at: None,
            exams_refreshed_at: None,
            timetable_loading: false,
            exams_loading: false,
            timetable_error: None,
            exams_error: None,
            week_offset: 0,
            day_filter: None,
            all_scheduled_classes: vec![],
            campus_index: CampusIndex::build(&[]),
            room_availabilities: vec![],
            campus_etag: None,
            campus_last_modified: None,
            campus_from_cache: false,
            classroom_day: None,
            block_filter: BlockFilter::All,
            duration_filter: DurationFilter::All,
            room_search: String::new(),
            room_table_state: TableState::default(),
            timetable_table_state: TableState::default(),
            exams_table_state: TableState::default(),
            intake_list_state: ListState::default(),
            input_buf: String::new(),
            input_prompt: None,
            input_callback: None,
            status,
            loading: false,
            pending_requests: 0,
            next_request_id: 1,
            latest_timetable_request: None,
            latest_exams_request: None,
            latest_profile_request: None,
            latest_campus_request: None,
            latest_lookup_request: None,
            desired_profile_key: None,
            desired_lookup_key: None,
            spinner_idx: 0,
            should_quit: false,
            req_tx,
        }
    }

    fn sync_intake_selection(&mut self) {
        if let Some(pos) = self
            .config
            .available_intakes
            .iter()
            .position(|i| i == &self.config.intake)
        {
            self.intake_list_state.select(Some(pos));
        } else if !self.config.available_intakes.is_empty() {
            self.intake_list_state.select(Some(0));
        }
    }

    fn active_intake(&self) -> &str {
        self.lookup
            .as_ref()
            .map(|l| l.intake.as_str())
            .unwrap_or(&self.config.intake)
    }

    fn active_group(&self) -> &str {
        self.lookup
            .as_ref()
            .map(|l| l.group.as_str())
            .unwrap_or(&self.config.group)
    }

    fn active_tp(&self) -> &str {
        self.lookup
            .as_ref()
            .and_then(|l| l.tp.as_deref())
            .unwrap_or(&self.config.tp)
    }

    fn current_timetable_key(&self) -> RequestKey {
        RequestKey::Timetable {
            intake: self.active_intake().to_string(),
            group: self.active_group().to_string(),
            week: self.monday_of_offset().format("%Y-%m-%d").to_string(),
        }
    }

    fn current_exams_key(&self) -> RequestKey {
        RequestKey::Exams {
            intake: self.active_intake().to_string(),
        }
    }

    fn dispatch(&mut self, key: RequestKey, payload: WorkerPayload) {
        let request_id = self.next_request_id;
        self.next_request_id = self.next_request_id.saturating_add(1);
        let request = WorkerRequest {
            request_id,
            key: key.clone(),
            payload,
        };
        if self.req_tx.send(request).is_err() {
            self.status = "⚠ Worker channel closed; request was not sent".into();
            self.loading = self.pending_requests > 0;
            return;
        }

        match &key {
            RequestKey::Timetable { .. } => {
                self.latest_timetable_request = Some(request_id);
                self.timetable_loading = true;
                self.timetable_error = None;
            }
            RequestKey::Exams { .. } => {
                self.latest_exams_request = Some(request_id);
                self.exams_loading = true;
                self.exams_error = None;
            }
            RequestKey::Profile { .. } => {
                self.latest_profile_request = Some(request_id);
                self.desired_profile_key = Some(key.clone());
            }
            RequestKey::Campus => self.latest_campus_request = Some(request_id),
            RequestKey::QuickLookupProfile { .. } | RequestKey::QuickLookupExams { .. } => {
                self.latest_lookup_request = Some(request_id);
                self.desired_lookup_key = Some(key.clone());
            }
        }
        self.pending_requests += 1;
        self.loading = true;
    }

    fn begin_lookup(&mut self, query: String) {
        self.classes.clear();
        self.exams.clear();
        self.timetable_refreshed_at = None;
        self.exams_refreshed_at = None;
        self.timetable_loading = false;
        self.exams_loading = false;
        self.timetable_error = None;
        self.exams_error = None;
        self.desired_profile_key = None;
        self.latest_profile_request = None;
        let key = if query.to_uppercase().starts_with("TP") {
            RequestKey::QuickLookupProfile { tp: query.clone() }
        } else {
            RequestKey::QuickLookupExams {
                intake: query.to_uppercase(),
            }
        };
        self.lookup = Some(match &key {
            RequestKey::QuickLookupProfile { tp } => LookupIdentity {
                tp: Some(tp.clone()),
                intake: String::new(),
                group: String::new(),
            },
            RequestKey::QuickLookupExams { intake } => LookupIdentity {
                tp: None,
                intake: intake.clone(),
                group: String::new(),
            },
            _ => unreachable!("lookup key must be a lookup variant"),
        });
        self.status = format!("Looking up {query}...");
        self.dispatch(key, WorkerPayload::QuickLookup { query });
    }

    fn begin_profile_sync(&mut self, tp: String) {
        self.lookup = None;
        self.desired_lookup_key = None;
        self.latest_lookup_request = None;
        self.config.intake.clear();
        self.config.group.clear();
        self.config.available_intakes.clear();
        self.classes.clear();
        self.exams.clear();
        self.timetable_refreshed_at = None;
        self.exams_refreshed_at = None;
        self.timetable_loading = false;
        self.exams_loading = false;
        self.timetable_error = None;
        self.exams_error = None;
        self.status = format!("Syncing profile for {tp}...");
        self.dispatch(
            RequestKey::Profile { tp: tp.clone() },
            WorkerPayload::FetchProfile { save: true },
        );
    }

    fn monday_of_offset(&self) -> NaiveDate {
        monday_of_offset_at(self.week_offset, ApuClock::now().date_naive())
    }

    fn load_current_timetable(&mut self) {
        let intake = self.active_intake().to_string();
        let group = self.active_group().to_string();
        if intake.is_empty() || group.is_empty() {
            return;
        }
        let week = self.monday_of_offset().format("%Y-%m-%d").to_string();
        let key = TimetableKey {
            intake: intake.clone(),
            group: group.clone(),
            week: week.clone(),
        };

        if let Some(cached) = self.classes_cache.get(&key) {
            self.classes = cached.classes.clone();
            self.timetable_refreshed_at = cached.refreshed_at;
            self.timetable_loading = false;
            self.timetable_error = None;
            self.status = format!("Timetable for week {} (cached)", week);
            self.timetable_table_state
                .select(if self.classes.is_empty() {
                    None
                } else {
                    Some(0)
                });
            return;
        }

        self.classes.clear();
        self.timetable_refreshed_at = None;
        self.status = format!("Fetching timetable for week {}...", week);
        self.dispatch(
            RequestKey::Timetable {
                intake,
                group,
                week,
            },
            WorkerPayload::FetchTimetable,
        );
    }

    fn load_current_exams(&mut self) {
        let intake = self.active_intake().to_string();
        if intake.is_empty() {
            return;
        }
        self.exams.clear();
        self.exams_refreshed_at = None;
        self.status = format!("Fetching exams for {}...", intake);
        self.dispatch(RequestKey::Exams { intake }, WorkerPayload::FetchExams);
    }

    fn load_week_timetable(&mut self, force_refresh: bool) {
        self.status = if force_refresh {
            "Downloading fresh university classroom schedules from APU S3...".into()
        } else {
            "Loading university classroom schedules...".into()
        };
        self.dispatch(
            RequestKey::Campus,
            WorkerPayload::FetchWeekTimetable { force_refresh },
        );
    }

    fn filtered_classes(&self) -> Vec<&ClassRow> {
        self.classes
            .iter()
            .filter(|c| match self.day_filter {
                None => true,
                Some(d) => {
                    let wanted = match d {
                        Weekday::Mon => "Mon",
                        Weekday::Tue => "Tue",
                        Weekday::Wed => "Wed",
                        Weekday::Thu => "Thu",
                        Weekday::Fri => "Fri",
                        Weekday::Sat => "Sat",
                        Weekday::Sun => "Sun",
                    };
                    c.weekday.starts_with(wanted)
                }
            })
            .collect()
    }

    fn latest_request_for(&self, key: &RequestKey) -> Option<RequestId> {
        match key {
            RequestKey::Profile { .. } => self.latest_profile_request,
            RequestKey::Timetable { .. } => self.latest_timetable_request,
            RequestKey::Exams { .. } => self.latest_exams_request,
            RequestKey::Campus => self.latest_campus_request,
            RequestKey::QuickLookupProfile { .. } | RequestKey::QuickLookupExams { .. } => {
                self.latest_lookup_request
            }
        }
    }

    fn response_is_current(&self, request_id: RequestId, key: &RequestKey) -> bool {
        if self.latest_request_for(key) != Some(request_id) {
            return false;
        }
        match key {
            RequestKey::Timetable { .. } => key == &self.current_timetable_key(),
            RequestKey::Exams { .. } => key == &self.current_exams_key(),
            RequestKey::Profile { .. } => self.desired_profile_key.as_ref() == Some(key),
            RequestKey::Campus => true,
            RequestKey::QuickLookupProfile { .. } | RequestKey::QuickLookupExams { .. } => {
                self.desired_lookup_key.as_ref() == Some(key)
            }
        }
    }

    fn apply_response(&mut self, response: WorkerResponse) {
        self.pending_requests = self.pending_requests.saturating_sub(1);
        self.loading = self.pending_requests > 0;
        let WorkerResponse {
            request_id,
            key,
            outcome,
        } = response;
        let current = self.response_is_current(request_id, &key);

        match (key.clone(), outcome) {
            (
                RequestKey::Profile { .. },
                ResponseOutcome::ProfileLoaded {
                    tp,
                    intakes,
                    selected_intake,
                    group,
                    save,
                },
            ) => {
                if !current {
                    return;
                }
                self.lookup = None;
                self.config.tp = tp.clone();
                self.config.intake = selected_intake.clone();
                self.config.group = group;
                self.config.available_intakes = intakes;
                let save_result = if save {
                    Some(self.config_store.save(&self.config))
                } else {
                    None
                };
                self.desired_profile_key = None;
                self.latest_profile_request = None;
                self.sync_intake_selection();
                self.load_current_timetable();
                self.load_current_exams();
                self.status = match save_result {
                    Some(Err(err)) => {
                        format!("⚠ Loaded profile for {tp}, but config save failed: {err}")
                    }
                    _ => format!("Loaded profile for {tp} ({})", self.config.intake),
                };
            }
            (
                RequestKey::Timetable {
                    intake,
                    group,
                    week,
                },
                ResponseOutcome::TimetableLoaded(classes),
            ) => {
                let refreshed_at = Some(ApuClock::now());
                self.classes_cache.insert(
                    TimetableKey {
                        intake,
                        group,
                        week: week.clone(),
                    },
                    CachedTimetable {
                        classes: classes.clone(),
                        refreshed_at,
                    },
                );
                if current {
                    self.latest_timetable_request = None;
                    self.timetable_loading = false;
                    self.timetable_error = None;
                    self.status = format!("Loaded {} classes for week {week}", classes.len());
                    self.timetable_refreshed_at = refreshed_at;
                    self.classes = classes;
                    self.timetable_table_state
                        .select(if self.classes.is_empty() {
                            None
                        } else {
                            Some(0)
                        });
                }
            }
            (RequestKey::Exams { intake }, ResponseOutcome::ExamsLoaded(exams)) => {
                if current {
                    self.latest_exams_request = None;
                    self.exams_loading = false;
                    self.exams_error = None;
                    self.status = format!("Loaded {} exams for {intake}", exams.len());
                    self.exams_refreshed_at = Some(ApuClock::now());
                    self.exams = exams;
                    self.exams_table_state.select(if self.exams.is_empty() {
                        None
                    } else {
                        Some(0)
                    });
                }
            }
            (RequestKey::Campus, ResponseOutcome::WeekTimetableLoaded(result)) => {
                if current {
                    self.latest_campus_request = None;
                    let count = result.classes.len();
                    let source = if result.from_cache { "cache" } else { "APU" };
                    self.status = match &result.cache_error {
                        Some(error) => format!(
                            "Classroom schedule loaded from {source}: {count} classes; cache save failed: {error}"
                        ),
                        None => format!(
                            "Classroom schedule loaded from {source}: {count} total classes across campus"
                        ),
                    };
                    self.all_scheduled_classes = result.classes;
                    self.campus_index = CampusIndex::build(&self.all_scheduled_classes);
                    self.refresh_room_availabilities();
                    self.campus_etag = result.etag;
                    self.campus_last_modified = result.last_modified;
                    self.campus_from_cache = result.from_cache;
                    self.room_table_state.select(Some(0));
                }
            }
            (
                RequestKey::QuickLookupProfile { tp },
                ResponseOutcome::QuickLookupProfile { intake, group },
            ) => {
                if current {
                    self.desired_lookup_key = None;
                    self.latest_lookup_request = None;
                    self.status = format!("Lookup complete for {tp}: Intake {intake}");
                    self.lookup = Some(LookupIdentity {
                        tp: Some(tp),
                        intake: intake.clone(),
                        group,
                    });
                    self.tab = Tab::Timetable;
                    self.load_current_timetable();
                    self.load_current_exams();
                }
            }
            (RequestKey::QuickLookupExams { intake }, ResponseOutcome::QuickLookupExams(exams)) => {
                if current {
                    self.desired_lookup_key = None;
                    self.latest_lookup_request = None;
                    self.status =
                        format!("Lookup complete for intake {intake}: {} exams", exams.len());
                    self.lookup = Some(LookupIdentity {
                        tp: None,
                        intake,
                        group: String::new(),
                    });
                    self.exams_loading = false;
                    self.exams_error = None;
                    self.exams_refreshed_at = Some(ApuClock::now());
                    self.exams = exams;
                    self.exams_table_state.select(if self.exams.is_empty() {
                        None
                    } else {
                        Some(0)
                    });
                    self.tab = Tab::Exams;
                }
            }
            (_, ResponseOutcome::Error(message)) if current => {
                self.status = format!("⚠ {message}");
                if matches!(&key, RequestKey::Profile { .. }) {
                    self.desired_profile_key = None;
                    self.latest_profile_request = None;
                }
                if matches!(&key, RequestKey::Timetable { .. }) {
                    self.timetable_loading = false;
                    self.timetable_error = Some(message.clone());
                    self.latest_timetable_request = None;
                }
                if matches!(&key, RequestKey::Exams { .. }) {
                    self.exams_loading = false;
                    self.exams_error = Some(message.clone());
                    self.latest_exams_request = None;
                }
                if matches!(
                    &key,
                    RequestKey::QuickLookupProfile { .. } | RequestKey::QuickLookupExams { .. }
                ) {
                    self.desired_lookup_key = None;
                    self.latest_lookup_request = None;
                }
            }
            _ => {}
        }
    }

    fn refresh_room_availabilities(&mut self) {
        let now = ApuClock::now();
        let day = self.classroom_day.unwrap_or_else(|| now.weekday());
        self.room_availabilities = self.campus_index.availabilities(
            day,
            now.hour() * 60 + now.minute(),
            self.block_filter,
            self.duration_filter,
            &self.room_search,
        );
    }
}

fn monday_of_offset_at(offset: i64, today: NaiveDate) -> NaiveDate {
    let days_from_monday = today.weekday().num_days_from_monday() as i64;
    let this_monday = today - Duration::days(days_from_monday);
    this_monday + Duration::weeks(offset)
}

fn week_offset_for_date(target: NaiveDate, today: NaiveDate) -> i64 {
    let days_from_mon = today.weekday().num_days_from_monday() as i64;
    let this_mon = today - Duration::days(days_from_mon);
    (target - this_mon).num_days().div_euclid(7)
}

#[cfg(test)]
fn exam_date_label<'a>(since: Option<&'a str>, end_date: Option<&'a str>) -> &'a str {
    since
        .and_then(|s| s.get(..10))
        .or_else(|| end_date.filter(|s| !s.is_empty()))
        .unwrap_or("TBA")
}

#[cfg(test)]
fn exam_time_label(since: Option<&str>, until: Option<&str>) -> String {
    match (
        since.and_then(iso_time_slice),
        until.and_then(iso_time_slice),
    ) {
        (Some(start), Some(end)) => format!("{start} - {end}"),
        _ => "TBA".into(),
    }
}

// ==============================================================================
// Background Network Worker
// ==============================================================================

fn start_worker(req_rx: Receiver<WorkerRequest>, res_tx: Sender<WorkerResponse>) {
    thread::spawn(move || {
        let portal = match PortalClient::new() {
            Ok(portal) => portal,
            Err(error) => {
                let _ = res_tx.send(WorkerResponse {
                    request_id: 0,
                    key: RequestKey::Campus,
                    outcome: ResponseOutcome::Error(format!("Portal client error: {error}")),
                });
                return;
            }
        };

        while let Ok(request) = req_rx.recv() {
            let key = request.key.clone();
            let outcome = match request.payload {
                WorkerPayload::FetchProfile { save } => {
                    let RequestKey::Profile { tp } = key else {
                        unreachable!("profile payload requires a profile key");
                    };
                    match portal.profile(&tp) {
                        Ok(profile) => {
                            let selected = profile.intakes.last().cloned().unwrap_or_default();
                            ResponseOutcome::ProfileLoaded {
                                tp,
                                intakes: profile.intakes,
                                selected_intake: selected,
                                group: profile.group,
                                save,
                            }
                        }
                        Err(error) => ResponseOutcome::Error(format!("Profile error: {error}")),
                    }
                }
                WorkerPayload::FetchTimetable => {
                    let RequestKey::Timetable {
                        intake,
                        group,
                        week,
                    } = key
                    else {
                        unreachable!("timetable payload requires a timetable key");
                    };
                    match portal.timetable(&intake, &group, &week) {
                        Ok(classes) => ResponseOutcome::TimetableLoaded(classes),
                        Err(error) => ResponseOutcome::Error(format!("Timetable error: {error}")),
                    }
                }
                WorkerPayload::FetchExams => {
                    let RequestKey::Exams { intake } = key else {
                        unreachable!("exam payload requires an exam key");
                    };
                    match portal.exams(&intake) {
                        Ok(exams) => ResponseOutcome::ExamsLoaded(exams),
                        Err(error) => ResponseOutcome::Error(format!("Exam error: {error}")),
                    }
                }
                WorkerPayload::FetchWeekTimetable { force_refresh } => {
                    match portal.campus_schedule(force_refresh) {
                        Ok(result) => ResponseOutcome::WeekTimetableLoaded(result),
                        Err(error) => {
                            ResponseOutcome::Error(format!("Classroom schedule error: {error}"))
                        }
                    }
                }
                WorkerPayload::QuickLookup { query } => match key {
                    RequestKey::QuickLookupProfile { .. } => match portal.profile(&query) {
                        Ok(profile) => {
                            let intake = profile.intakes.last().cloned().unwrap_or_default();
                            ResponseOutcome::QuickLookupProfile {
                                intake,
                                group: profile.group,
                            }
                        }
                        Err(error) => ResponseOutcome::Error(format!("Lookup error: {error}")),
                    },
                    RequestKey::QuickLookupExams { .. } => match portal.exams(&query) {
                        Ok(exams) => ResponseOutcome::QuickLookupExams(exams),
                        Err(error) => ResponseOutcome::Error(format!("Lookup error: {error}")),
                    },
                    _ => unreachable!("lookup payload requires a lookup key"),
                },
            };
            let _ = res_tx.send(WorkerResponse {
                request_id: request.request_id,
                key: request.key,
                outcome,
            });
        }
    });
}

// ==============================================================================
// UI Rendering
// ==============================================================================

fn ui(f: &mut Frame, app: &mut App) {
    let footer_height = if app.status.chars().count() > (f.area().width as usize).saturating_sub(8)
    {
        5
    } else {
        3
    };
    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([
            Constraint::Length(3), // Top Tabs
            Constraint::Min(0),    // Main Workspace
            Constraint::Length(footer_height),
        ])
        .split(f.area());

    // 1. Top Header Tabs
    let titles = vec![
        Line::from(vec![
            Span::styled("[1] ", Style::default().fg(Color::Yellow)),
            Span::raw("Timetable"),
        ]),
        Line::from(vec![
            Span::styled("[2] ", Style::default().fg(Color::Yellow)),
            Span::raw("Exams"),
        ]),
        Line::from(vec![
            Span::styled("[3] ", Style::default().fg(Color::Yellow)),
            Span::raw("Classroom Finder"),
        ]),
        Line::from(vec![
            Span::styled("[4] ", Style::default().fg(Color::Yellow)),
            Span::raw("Quick Lookup"),
        ]),
        Line::from(vec![
            Span::styled("[5] ", Style::default().fg(Color::Yellow)),
            Span::raw("Profile & Intakes"),
        ]),
        Line::from(vec![
            Span::styled("[0] ", Style::default().fg(Color::Yellow)),
            Span::raw("Today / Next"),
        ]),
    ];

    let identity_label = if let Some(lookup) = &app.lookup {
        match &lookup.tp {
            Some(tp) => format!("Lookup {tp}"),
            None => format!("Lookup {}", lookup.intake),
        }
    } else if app.config.tp.is_empty() {
        "No TP".to_string()
    } else {
        app.active_tp().to_string()
    };

    let header_block = Block::bordered()
        .title(format!(
            " APU Student Portal • {} • {} ({}) ",
            identity_label,
            if app.active_intake().is_empty() {
                "No Intake"
            } else {
                app.active_intake()
            },
            app.active_group()
        ))
        .title_alignment(Alignment::Right)
        .border_type(BorderType::Rounded)
        .border_style(Style::default().fg(Color::Cyan));

    let tabs = Tabs::new(titles)
        .block(header_block)
        .select(app.tab as usize)
        .style(Style::default().fg(Color::White))
        .highlight_style(
            Style::default()
                .fg(Color::Black)
                .bg(Color::Cyan)
                .add_modifier(Modifier::BOLD),
        );
    f.render_widget(tabs, chunks[0]);

    // 2. Tab Contents
    match app.tab {
        Tab::Timetable => draw_timetable_tab(f, app, chunks[1]),
        Tab::Exams => draw_exams_tab(f, app, chunks[1]),
        Tab::ClassroomFinder => draw_classroom_finder_tab(f, app, chunks[1]),
        Tab::QuickLookup => draw_quick_lookup_tab(f, app, chunks[1]),
        Tab::Profile => draw_profile_tab(f, app, chunks[1]),
        Tab::Today => {
            let now = ApuClock::now();
            let snapshot = build_daily_snapshot(
                &app.classes,
                &app.exams,
                app.monday_of_offset(),
                now,
                Freshness {
                    timetable: app.timetable_refreshed_at,
                    exams: app.exams_refreshed_at,
                },
            );
            draw_today_tab(f, app, &snapshot, now, chunks[1]);
        }
    }

    // 3. Footer
    draw_footer(f, app, chunks[2]);

    // 4. Modal Overlays
    if app.input_prompt.is_some() {
        draw_input_modal(f, app);
    }
}

fn draw_today_tab(
    f: &mut Frame,
    app: &App,
    snapshot: &DailySnapshot,
    now: DateTime<FixedOffset>,
    area: Rect,
) {
    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(3), Constraint::Min(0)])
        .split(area);
    let heading = Paragraph::new(format!("Today / Next • {}", now.format("%A, %d %B %Y")))
        .alignment(Alignment::Center)
        .style(
            Style::default()
                .fg(Color::Cyan)
                .add_modifier(Modifier::BOLD),
        )
        .block(
            Block::bordered()
                .border_type(BorderType::Rounded)
                .border_style(Style::default().fg(Color::Cyan)),
        );
    f.render_widget(heading, chunks[0]);

    if chunks[1].width < 80 || chunks[1].height < 20 {
        let mut lines = Vec::new();
        if let Some(error) = &app.timetable_error {
            lines.push(Line::from(format!("CLASS ERROR: {error}")));
        } else if app.timetable_loading {
            lines.push(Line::from("CLASS: Loading..."));
        } else if let Some(class) = &snapshot.next_class {
            lines.push(Line::from(format!(
                "NEXT CLASS: {} • {}",
                class.module, class.room
            )));
            lines.push(Line::from(format!(
                "{} - {} • {}",
                class.start.format("%H:%M"),
                class.end.format("%H:%M"),
                class.lecturer
            )));
        } else {
            lines.push(Line::from("CLASS: No upcoming class loaded."));
        }
        if let Some(error) = &app.exams_error {
            lines.push(Line::from(format!("EXAM ERROR: {error}")));
        } else if app.exams_loading {
            lines.push(Line::from("EXAM: Loading..."));
        } else if let Some(exam) = &snapshot.next_exam {
            lines.push(Line::from(format!(
                "NEXT EXAM: {} • {}",
                exam.module,
                exam.starts_at.format("%d %b")
            )));
        } else {
            lines.push(Line::from("EXAM: No upcoming exam loaded."));
        }
        lines.push(Line::from(format!(
            "FRESHNESS • Timetable: {} • Exams: {}",
            format_age(snapshot.timetable_age),
            format_age(snapshot.exam_age)
        )));
        lines.push(Line::from("[r] Quick refresh"));
        let compact = Paragraph::new(lines).wrap(Wrap { trim: false }).block(
            Block::bordered()
                .title(" Today / Next ")
                .border_type(BorderType::Rounded)
                .border_style(Style::default().fg(Color::Cyan)),
        );
        f.render_widget(compact, chunks[1]);
        return;
    }

    let content = if chunks[1].width >= 100 {
        Layout::default()
            .direction(Direction::Horizontal)
            .constraints([Constraint::Percentage(55), Constraint::Percentage(45)])
            .split(chunks[1])
    } else {
        Layout::default()
            .direction(Direction::Vertical)
            .constraints([Constraint::Percentage(55), Constraint::Percentage(45)])
            .split(chunks[1])
    };

    let mut class_lines = vec![Line::from(vec![Span::styled(
        "NEXT CLASS",
        Style::default()
            .fg(Color::Yellow)
            .add_modifier(Modifier::BOLD),
    )])];
    if let Some(error) = &app.timetable_error {
        class_lines.push(Line::from(format!("Timetable error: {error}")));
    } else if app.timetable_loading {
        class_lines.push(Line::from("Loading timetable..."));
    } else if app.timetable_refreshed_at.is_none() {
        class_lines.push(Line::from("Timetable has not been loaded yet."));
    } else if let Some(class) = &snapshot.next_class {
        class_lines.push(Line::from(format!("{} • {}", class.module, class.room)));
        class_lines.push(Line::from(format!(
            "{} - {} • {}",
            class.start.format("%H:%M"),
            class.end.format("%H:%M"),
            class.lecturer
        )));
        class_lines.push(Line::from(format!(
            "Starts in {}",
            format_countdown(class.start.signed_duration_since(now))
        )));
    } else {
        class_lines.push(Line::from("No upcoming classes in the loaded week."));
    }
    class_lines.push(Line::from(""));
    class_lines.push(Line::from(vec![Span::styled(
        "TODAY'S REMAINING CLASSES",
        Style::default()
            .fg(Color::Yellow)
            .add_modifier(Modifier::BOLD),
    )]));
    if snapshot.today_classes.is_empty() {
        class_lines.push(Line::from("No more classes today."));
    } else {
        for class in snapshot.today_classes.iter().take(6) {
            class_lines.push(Line::from(format!(
                "{} - {} • {} • {}",
                class.start.format("%H:%M"),
                class.end.format("%H:%M"),
                class.module,
                class.room
            )));
        }
        if snapshot.today_classes.len() > 6 {
            class_lines.push(Line::from(format!(
                "… {} more today",
                snapshot.today_classes.len() - 6
            )));
        }
    }
    let class_panel = Paragraph::new(class_lines).block(
        Block::bordered()
            .title(" Schedule ")
            .border_type(BorderType::Rounded)
            .border_style(Style::default().fg(Color::Green)),
    );
    f.render_widget(class_panel, content[0]);

    let mut exam_lines = vec![Line::from(vec![Span::styled(
        "NEXT EXAM",
        Style::default()
            .fg(Color::Yellow)
            .add_modifier(Modifier::BOLD),
    )])];
    if let Some(error) = &app.exams_error {
        exam_lines.push(Line::from(format!("Exam error: {error}")));
    } else if app.exams_loading {
        exam_lines.push(Line::from("Loading exams..."));
    } else if app.exams_refreshed_at.is_none() {
        exam_lines.push(Line::from("Exams have not been loaded yet."));
    } else if let Some(exam) = &snapshot.next_exam {
        exam_lines.push(Line::from(format!("{} • {}", exam.module, exam.subject)));
        exam_lines.push(Line::from(format!(
            "{} • {}",
            exam.starts_at.format("%a, %d %b %Y"),
            exam.time_label
        )));
        exam_lines.push(Line::from(format!("Venue: {}", exam.venue)));
    } else {
        exam_lines.push(Line::from("No upcoming exam in the loaded data."));
    }
    if snapshot.unknown_exams > 0 {
        exam_lines.push(Line::from(format!(
            "{} exam record(s) have unknown dates.",
            snapshot.unknown_exams
        )));
    }
    exam_lines.push(Line::from(""));
    exam_lines.push(Line::from(vec![Span::styled(
        "FRESHNESS",
        Style::default()
            .fg(Color::Yellow)
            .add_modifier(Modifier::BOLD),
    )]));
    exam_lines.push(Line::from(format!(
        "Timetable: {}",
        format_age(snapshot.timetable_age)
    )));
    exam_lines.push(Line::from(format!(
        "Exams: {}",
        format_age(snapshot.exam_age)
    )));
    exam_lines.push(Line::from("[r] Quick refresh"));
    let exam_panel = Paragraph::new(exam_lines).block(
        Block::bordered()
            .title(" Exams & Refresh ")
            .border_type(BorderType::Rounded)
            .border_style(Style::default().fg(Color::Magenta)),
    );
    f.render_widget(exam_panel, content[1]);
}

fn format_countdown(duration: Duration) -> String {
    let seconds = duration.num_seconds().max(0);
    if seconds == 0 {
        return "now".into();
    }
    let days = seconds / 86_400;
    let hours = (seconds % 86_400) / 3_600;
    let minutes = (seconds % 3_600) / 60;
    match (days, hours, minutes) {
        (0, 0, minutes) => format!("{minutes}m"),
        (0, hours, _) => format!("{hours}h {minutes}m"),
        (days, _, _) => format!("{days}d {hours}h"),
    }
}

fn format_age(age: Option<Duration>) -> String {
    let Some(age) = age else {
        return "unknown".into();
    };
    let minutes = age.num_minutes();
    if minutes < 1 {
        "just now".into()
    } else if minutes < 60 {
        format!("{minutes}m ago")
    } else if minutes < 1_440 {
        format!("{}h ago", minutes / 60)
    } else {
        format!("{}d ago", minutes / 1_440)
    }
}

fn draw_timetable_tab(f: &mut Frame, app: &mut App, area: Rect) {
    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(3), Constraint::Min(0)])
        .split(area);

    let mon = app.monday_of_offset();
    let filter_str = app
        .day_filter
        .map(|d| format!("{:?}", d))
        .unwrap_or_else(|| "All Days".into());

    let header_info = Paragraph::new(Line::from(vec![
        Span::styled("Week Starting: ", Style::default().fg(Color::DarkGray)),
        Span::styled(
            mon.format("%Y-%m-%d").to_string(),
            Style::default()
                .fg(Color::Green)
                .add_modifier(Modifier::BOLD),
        ),
        Span::raw("   |   "),
        Span::styled("Offset: ", Style::default().fg(Color::DarkGray)),
        Span::styled(
            format!("{:+}", app.week_offset),
            Style::default().fg(Color::Yellow),
        ),
        Span::raw("   |   "),
        Span::styled("Filter: ", Style::default().fg(Color::DarkGray)),
        Span::styled(
            filter_str,
            Style::default()
                .fg(Color::Cyan)
                .add_modifier(Modifier::BOLD),
        ),
        Span::raw("   |   "),
        Span::styled("Classes: ", Style::default().fg(Color::DarkGray)),
        Span::styled(
            app.filtered_classes().len().to_string(),
            Style::default().fg(Color::White),
        ),
    ]))
    .block(
        Block::bordered()
            .title(" Schedule Scope ")
            .border_type(BorderType::Rounded)
            .border_style(Style::default().fg(Color::Green)),
    );
    f.render_widget(header_info, chunks[0]);

    let classes = app.filtered_classes();
    if classes.is_empty() {
        let msg = if app.loading {
            "Fetching timetable from APU server..."
        } else {
            "No classes scheduled or timetable not published for this week."
        };
        let p = Paragraph::new(msg)
            .alignment(Alignment::Center)
            .style(Style::default().fg(Color::Yellow))
            .block(
                Block::bordered()
                    .border_type(BorderType::Rounded)
                    .title(" Classes "),
            );
        f.render_widget(p, chunks[1]);
        return;
    }

    let today = ApuClock::now().date_naive();
    let today_str = today.format("%d-%b-%Y").to_string();

    let rows: Vec<Row> = classes
        .iter()
        .map(|c| {
            let is_today = c.date.contains(&today_str);
            let mut style = Style::default();
            if is_today {
                style = style.fg(Color::Cyan).add_modifier(Modifier::BOLD);
            }

            Row::new(vec![
                c.weekday.clone(),
                c.date.clone(),
                c.time.clone(),
                c.room.clone(),
                c.loc.clone(),
                c.module.clone(),
                c.lecturer.clone(),
            ])
            .style(style)
        })
        .collect();

    let table = Table::new(
        rows,
        [
            Constraint::Length(5),  // Day
            Constraint::Length(16), // Date
            Constraint::Length(13), // Time
            Constraint::Length(30), // Classroom (API values reach 30 chars)
            Constraint::Length(10), // Location
            Constraint::Min(18),    // Module
            Constraint::Min(18),    // Lecturer
        ],
    )
    .header(
        Row::new([
            "DAY",
            "DATE",
            "TIME",
            "CLASSROOM",
            "LOCATION",
            "SUBJECT / MODULE",
            "LECTURER",
        ])
        .style(
            Style::default()
                .fg(Color::Yellow)
                .add_modifier(Modifier::BOLD),
        )
        .bottom_margin(1),
    )
    .block(
        Block::bordered()
            .title(" Weekly Classes (Scroll: j/k) ")
            .border_type(BorderType::Rounded)
            .border_style(Style::default().fg(Color::Cyan)),
    )
    .row_highlight_style(
        Style::default()
            .bg(Color::Rgb(40, 40, 60))
            .add_modifier(Modifier::BOLD),
    )
    .highlight_symbol("▶ ");

    f.render_stateful_widget(table, chunks[1], &mut app.timetable_table_state);
}

fn draw_exams_tab(f: &mut Frame, app: &mut App, area: Rect) {
    if app.exams.is_empty() {
        let msg = if app.loading {
            "Loading exam schedules from APU..."
        } else {
            "No examinations scheduled for this intake."
        };
        let p = Paragraph::new(msg)
            .alignment(Alignment::Center)
            .style(Style::default().fg(Color::Yellow))
            .block(
                Block::bordered()
                    .title(format!(" Examinations • {} ", app.active_intake()))
                    .border_type(BorderType::Rounded)
                    .border_style(Style::default().fg(Color::Magenta)),
            );
        f.render_widget(p, area);
        return;
    }

    let today = ApuClock::now().date_naive();
    let mut parsed: Vec<(ExamEvent, &Exam)> = app
        .exams
        .iter()
        .filter_map(|exam| parse_exam(exam).map(|event| (event, exam)))
        .collect();
    parsed.sort_by_key(|(event, _)| event.starts_at);

    let mut rows: Vec<Row> = parsed
        .into_iter()
        .map(|(event, exam)| {
            let exam_date = event.starts_at.format("%Y-%m-%d").to_string();
            let (status_text, style) = if event.starts_at.date_naive() < today {
                ("[DONE]", Style::default().fg(Color::DarkGray))
            } else if event.starts_at.date_naive() == today {
                (
                    "[TODAY]",
                    Style::default().fg(Color::Red).add_modifier(Modifier::BOLD),
                )
            } else {
                (
                    "[UPCOMING]",
                    Style::default()
                        .fg(Color::Green)
                        .add_modifier(Modifier::BOLD),
                )
            };
            Row::new(vec![
                status_text.to_string(),
                exam_date,
                event.time_label,
                event.module,
                event.subject,
                event.venue,
                exam.result_date.clone().unwrap_or_else(|| "TBA".into()),
            ])
            .style(style)
        })
        .collect();

    for exam in app.exams.iter().filter(|exam| parse_exam(exam).is_none()) {
        rows.push(
            Row::new(vec![
                "[UNKNOWN]".to_string(),
                "TBA".to_string(),
                "TBA".to_string(),
                exam.module.clone().unwrap_or_else(|| "N/A".into()),
                exam.subject.clone().unwrap_or_else(|| "N/A".into()),
                exam.venue.clone().unwrap_or_else(|| "TBA".into()),
                exam.result_date.clone().unwrap_or_else(|| "TBA".into()),
            ])
            .style(Style::default().fg(Color::Yellow)),
        );
    }

    let table = Table::new(
        rows,
        [
            Constraint::Length(12), // Status
            Constraint::Length(12), // Date
            Constraint::Length(15), // Time
            Constraint::Length(18), // Module
            Constraint::Min(35),    // Subject
            Constraint::Min(25),    // Venue
            Constraint::Length(14), // Result Date
        ],
    )
    .header(
        Row::new([
            "STATUS",
            "DATE",
            "TIME",
            "MODULE",
            "SUBJECT DESCRIPTION",
            "VENUE",
            "RESULT DATE",
        ])
        .style(
            Style::default()
                .fg(Color::Yellow)
                .add_modifier(Modifier::BOLD),
        )
        .bottom_margin(1),
    )
    .block(
        Block::bordered()
            .title(format!(
                " Examinations • {} ({} Scheduled) ",
                app.active_intake(),
                app.exams.len()
            ))
            .border_type(BorderType::Rounded)
            .border_style(Style::default().fg(Color::Magenta)),
    )
    .row_highlight_style(
        Style::default()
            .bg(Color::Rgb(50, 20, 50))
            .add_modifier(Modifier::BOLD),
    )
    .highlight_symbol("▶ ");

    f.render_stateful_widget(table, area, &mut app.exams_table_state);
}

// ==============================================================================
// Classroom Finder UI
// ==============================================================================

fn draw_classroom_finder_tab(f: &mut Frame, app: &mut App, area: Rect) {
    if app.all_scheduled_classes.is_empty() {
        let msg = if app.loading {
            "Fetching university weekly timetable dataset from S3... (1.8MB)"
        } else {
            "Classroom dataset not loaded. Press [r] to fetch/refresh."
        };
        let p = Paragraph::new(msg)
            .alignment(Alignment::Center)
            .style(Style::default().fg(Color::Yellow))
            .block(
                Block::bordered()
                    .title(" Classroom Finder ")
                    .border_type(BorderType::Rounded)
                    .border_style(Style::default().fg(Color::Green)),
            );
        f.render_widget(p, area);
        return;
    }

    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([Constraint::Length(3), Constraint::Min(0)])
        .split(area);

    app.refresh_room_availabilities();
    let rooms = app.room_availabilities.clone();

    // 1. Controls Filter Header
    let day_name = match app.classroom_day {
        None => format!("{:?} (Today)", ApuClock::now().weekday()),
        Some(d) => format!("{:?}", d),
    };

    let filter_line = Line::from(vec![
        Span::styled("Day: ", Style::default().fg(Color::DarkGray)),
        Span::styled(
            day_name,
            Style::default()
                .fg(Color::Green)
                .add_modifier(Modifier::BOLD),
        ),
        Span::raw("  [d] | "),
        Span::styled("Block: ", Style::default().fg(Color::DarkGray)),
        Span::styled(
            app.block_filter.name(),
            Style::default()
                .fg(Color::Cyan)
                .add_modifier(Modifier::BOLD),
        ),
        Span::raw("  [b] | "),
        Span::styled("Duration: ", Style::default().fg(Color::DarkGray)),
        Span::styled(
            app.duration_filter.name(),
            Style::default()
                .fg(Color::Yellow)
                .add_modifier(Modifier::BOLD),
        ),
        Span::raw("  [u] | "),
        Span::styled("Search: ", Style::default().fg(Color::DarkGray)),
        Span::styled(
            if app.room_search.is_empty() {
                "None [/]"
            } else {
                &app.room_search
            },
            Style::default().fg(Color::White),
        ),
        Span::raw(" | "),
        Span::styled(
            format!("{} Rooms Matching", rooms.len()),
            Style::default().fg(Color::Magenta),
        ),
    ]);

    let filter_header = Paragraph::new(filter_line).block(
        Block::bordered()
            .title(" Classroom Finder Filters ")
            .border_type(BorderType::Rounded)
            .border_style(Style::default().fg(Color::Green)),
    );
    f.render_widget(filter_header, chunks[0]);

    // 2. Split Content: Left = Rooms List, Right = Selected Room Daily Schedule
    let content_chunks = Layout::default()
        .direction(Direction::Horizontal)
        .constraints([Constraint::Percentage(50), Constraint::Percentage(50)])
        .split(chunks[1]);

    let selected_idx = app.room_table_state.selected().unwrap_or(0);
    let selected_room = rooms.get(selected_idx).cloned();

    // Left Table: Rooms
    let rows: Vec<Row> = rooms
        .iter()
        .map(|r| {
            let (status_badge, status_detail, style) = match &r.status {
                RoomStatus::VacantAllDay => (
                    "[FREE ALL DAY]",
                    "No classes today".to_string(),
                    Style::default()
                        .fg(Color::Green)
                        .add_modifier(Modifier::BOLD),
                ),
                RoomStatus::VacantNow {
                    until_min,
                    dur_mins,
                } => {
                    let h = dur_mins / 60;
                    let m = dur_mins % 60;
                    let dur_str = if h > 0 {
                        format!("{}h {}m", h, m)
                    } else {
                        format!("{}m", m)
                    };
                    let detail = if *until_min >= 18 * 60 + 30 {
                        if *dur_mins > 0 {
                            format!("Free for {} (until 18:30)", dur_str)
                        } else {
                            "Free (Rest of day)".to_string()
                        }
                    } else {
                        format!(
                            "Free for {} (until {:02}:{:02})",
                            dur_str,
                            until_min / 60,
                            until_min % 60
                        )
                    };
                    (
                        "[VACANT NOW]",
                        detail,
                        Style::default()
                            .fg(Color::Cyan)
                            .add_modifier(Modifier::BOLD),
                    )
                }
                RoomStatus::OccupiedNow { until_min, .. } => (
                    "[OCCUPIED]",
                    format!("Occupied until {:02}:{:02}", until_min / 60, until_min % 60),
                    Style::default().fg(Color::Red),
                ),
                RoomStatus::Unknown => (
                    "[UNKNOWN]",
                    "Schedule times could not be validated".to_string(),
                    Style::default().fg(Color::Yellow),
                ),
            };

            Row::new(vec![
                status_badge.to_string(),
                r.room.clone(),
                status_detail,
            ])
            .style(style)
        })
        .collect();

    let table = Table::new(
        rows,
        [
            Constraint::Length(15), // Availability Badge
            Constraint::Length(30), // Room (Expanded to 30 to prevent cut off)
            Constraint::Min(20),    // Timing Details
        ],
    )
    .header(
        Row::new(["AVAILABILITY", "ROOM", "TIMING DETAILS"])
            .style(
                Style::default()
                    .fg(Color::Yellow)
                    .add_modifier(Modifier::BOLD),
            )
            .bottom_margin(1),
    )
    .block(
        Block::bordered()
            .title(" Available Classrooms (j/k to select) ")
            .border_type(BorderType::Rounded)
            .border_style(Style::default().fg(Color::Cyan)),
    )
    .row_highlight_style(
        Style::default()
            .bg(Color::Rgb(40, 50, 40))
            .add_modifier(Modifier::BOLD),
    )
    .highlight_symbol("▶ ");

    if rooms.is_empty() {
        let msg = if !app.room_search.is_empty() {
            format!(
                "No rooms matching '{}'.\n\nTips:\n• Search by Block (e.g. 'E-05', 'B-02')\n• Search by Room Name (e.g. 'Lab', 'Studio', 'Auditorium')\n• Press [c] to clear search",
                app.room_search
            )
        } else {
            "No classrooms match the selected filters.".into()
        };
        let p = Paragraph::new(msg)
            .alignment(Alignment::Center)
            .style(Style::default().fg(Color::Yellow))
            .block(
                Block::bordered()
                    .title(" Available Classrooms ")
                    .border_type(BorderType::Rounded)
                    .border_style(Style::default().fg(Color::Cyan)),
            );
        f.render_widget(p, content_chunks[0]);
    } else {
        f.render_stateful_widget(table, content_chunks[0], &mut app.room_table_state);
    }

    // Right Pane: Room Day Timeline
    if let Some(r) = selected_room {
        draw_room_timeline(f, &r, content_chunks[1]);
    } else {
        let p = Paragraph::new("Select a room to view its schedule.")
            .alignment(Alignment::Center)
            .block(
                Block::bordered()
                    .border_type(BorderType::Rounded)
                    .title(" Room Day Schedule "),
            );
        f.render_widget(p, content_chunks[1]);
    }
}

fn draw_room_timeline(f: &mut Frame, room: &RoomAvailability, area: Rect) {
    let day_start = 8 * 60 + 30; // 08:30

    let mut timeline_lines = Vec::new();

    timeline_lines.push(Line::from(vec![
        Span::styled("Room: ", Style::default().fg(Color::DarkGray)),
        Span::styled(
            &room.room,
            Style::default()
                .fg(Color::Cyan)
                .add_modifier(Modifier::BOLD),
        ),
    ]));

    let current_status_desc = match &room.status {
        RoomStatus::VacantAllDay => Span::styled(
            "🟢 VACANT ALL DAY",
            Style::default()
                .fg(Color::Green)
                .add_modifier(Modifier::BOLD),
        ),
        RoomStatus::VacantNow {
            dur_mins,
            until_min,
        } => {
            if *until_min >= 18 * 60 + 30 {
                if *dur_mins > 0 {
                    Span::styled(
                        format!(
                            "🟢 VACANT NOW (Free for {}h {}m until 18:30)",
                            dur_mins / 60,
                            dur_mins % 60
                        ),
                        Style::default()
                            .fg(Color::Cyan)
                            .add_modifier(Modifier::BOLD),
                    )
                } else {
                    Span::styled(
                        "🟢 VACANT NOW (Rest of day)",
                        Style::default()
                            .fg(Color::Cyan)
                            .add_modifier(Modifier::BOLD),
                    )
                }
            } else {
                Span::styled(
                    format!(
                        "🟢 VACANT NOW (Free for {}h {}m until {:02}:{:02})",
                        dur_mins / 60,
                        dur_mins % 60,
                        until_min / 60,
                        until_min % 60
                    ),
                    Style::default()
                        .fg(Color::Cyan)
                        .add_modifier(Modifier::BOLD),
                )
            }
        }
        RoomStatus::OccupiedNow {
            until_min,
            current_module,
            lecturer,
        } => Span::styled(
            format!(
                "🔴 OCCUPIED NOW (until {:02}:{:02}) - {} ({})",
                until_min / 60,
                until_min % 60,
                current_module,
                lecturer
            ),
            Style::default().fg(Color::Red).add_modifier(Modifier::BOLD),
        ),
        RoomStatus::Unknown => Span::styled(
            "⚠ UNKNOWN — schedule times could not be validated",
            Style::default()
                .fg(Color::Yellow)
                .add_modifier(Modifier::BOLD),
        ),
    };

    timeline_lines.push(Line::from(vec![
        Span::styled("Status: ", Style::default().fg(Color::DarkGray)),
        current_status_desc,
    ]));
    timeline_lines.push(Line::from(
        "─".repeat(area.width.saturating_sub(4) as usize),
    ));

    if matches!(room.status, RoomStatus::Unknown) {
        timeline_lines.push(Line::from(""));
        timeline_lines.push(Line::from(Span::styled(
            "Known intervals are incomplete; do not assume gaps are free.",
            Style::default()
                .fg(Color::Yellow)
                .add_modifier(Modifier::BOLD),
        )));
        if room.classes.is_empty() {
            timeline_lines.push(Line::from("No validated class intervals are available."));
        } else {
            timeline_lines.push(Line::from(Span::styled(
                "KNOWN CLASSES (INCOMPLETE)",
                Style::default()
                    .fg(Color::Yellow)
                    .add_modifier(Modifier::BOLD),
            )));
            for class in &room.classes {
                timeline_lines.push(Line::from(format!(
                    "{:02}:{:02} - {:02}:{:02} • {}",
                    class.start_min / 60,
                    class.start_min % 60,
                    class.end_min / 60,
                    class.end_min % 60,
                    class.module
                )));
                timeline_lines.push(Line::from(format!("    {}", class.lecturer)));
            }
        }
    } else if room.classes.is_empty() {
        timeline_lines.push(Line::from(""));
        timeline_lines.push(Line::from(Span::styled(
            "No classes scheduled in this room today.",
            Style::default().fg(Color::Green),
        )));
        timeline_lines.push(Line::from(Span::styled(
            "Feel free to use it anytime!",
            Style::default().fg(Color::DarkGray),
        )));
    } else {
        let mut cur = day_start;

        for c in &room.classes {
            if c.start_min > cur {
                let dur = c.start_min - cur;
                let dur_str = format!("{}h {}m", dur / 60, dur % 60);
                timeline_lines.push(Line::from(vec![
                    Span::styled(
                        format!(
                            "🟢 {:02}:{:02} - {:02}:{:02} ",
                            cur / 60,
                            cur % 60,
                            c.start_min / 60,
                            c.start_min % 60
                        ),
                        Style::default()
                            .fg(Color::Green)
                            .add_modifier(Modifier::BOLD),
                    ),
                    Span::styled(
                        format!("VACANT ({})", dur_str),
                        Style::default().fg(Color::Green),
                    ),
                ]));
                timeline_lines.push(Line::from(""));
            }

            timeline_lines.push(Line::from(vec![
                Span::styled(
                    format!(
                        "🔴 {:02}:{:02} - {:02}:{:02} ",
                        c.start_min / 60,
                        c.start_min % 60,
                        c.end_min / 60,
                        c.end_min % 60
                    ),
                    Style::default().fg(Color::Red).add_modifier(Modifier::BOLD),
                ),
                Span::styled(
                    &c.module,
                    Style::default()
                        .fg(Color::White)
                        .add_modifier(Modifier::BOLD),
                ),
            ]));
            timeline_lines.push(Line::from(vec![
                Span::raw("    Lecturer: "),
                Span::styled(&c.lecturer, Style::default().fg(Color::Yellow)),
            ]));
            timeline_lines.push(Line::from(""));

            cur = cur.max(c.end_min);
        }

        // After last class until campus closing time (18:30)
        let campus_end = 18 * 60 + 30;
        if cur < campus_end {
            let dur = campus_end - cur;
            let dur_str = format!("{}h {}m", dur / 60, dur % 60);
            timeline_lines.push(Line::from(vec![
                Span::styled(
                    format!("🟢 {:02}:{:02} - 18:30 ", cur / 60, cur % 60),
                    Style::default()
                        .fg(Color::Green)
                        .add_modifier(Modifier::BOLD),
                ),
                Span::styled(
                    format!("VACANT ({})", dur_str),
                    Style::default().fg(Color::Green),
                ),
            ]));
        } else {
            timeline_lines.push(Line::from(vec![
                Span::styled(
                    format!("🟢 {:02}:{:02} onwards ", cur / 60, cur % 60),
                    Style::default()
                        .fg(Color::Green)
                        .add_modifier(Modifier::BOLD),
                ),
                Span::styled("VACANT (Rest of Day)", Style::default().fg(Color::Green)),
            ]));
        }
    }

    let p = Paragraph::new(timeline_lines).block(
        Block::bordered()
            .title(format!(" Full Day Schedule • {} ", room.room))
            .border_type(BorderType::Rounded)
            .border_style(Style::default().fg(Color::Yellow)),
    );
    f.render_widget(p, area);
}

// ==============================================================================
// Quick Lookup & Profile Tabs
// ==============================================================================

fn draw_quick_lookup_tab(f: &mut Frame, _app: &App, area: Rect) {
    let instructions = vec![
        Line::from(vec![
            Span::styled("Quick Lookup Mode", Style::default().fg(Color::Cyan).add_modifier(Modifier::BOLD)),
        ]),
        Line::from(""),
        Line::from("Quickly check any student's timetable or exam schedule without overwriting your profile:"),
        Line::from(""),
        Line::from(vec![
            Span::styled(" • Press ", Style::default().fg(Color::DarkGray)),
            Span::styled("s", Style::default().fg(Color::Yellow).add_modifier(Modifier::BOLD)),
            Span::styled(" to enter any TP number (e.g., tp012345) or Intake code (e.g., UCFF2511CT)", Style::default().fg(Color::White)),
        ]),
        Line::from(vec![
            Span::styled(" • Press ", Style::default().fg(Color::DarkGray)),
            Span::styled("Tab", Style::default().fg(Color::Yellow).add_modifier(Modifier::BOLD)),
            Span::styled(" to navigate between views once loaded", Style::default().fg(Color::White)),
        ]),
    ];

    let p = Paragraph::new(instructions)
        .block(
            Block::bordered()
                .title(" Instant Lookup ")
                .border_type(BorderType::Rounded)
                .border_style(Style::default().fg(Color::Yellow)),
        )
        .alignment(Alignment::Left);
    f.render_widget(p, area);
}

fn draw_profile_tab(f: &mut Frame, app: &mut App, area: Rect) {
    let chunks = Layout::default()
        .direction(Direction::Horizontal)
        .constraints([Constraint::Percentage(45), Constraint::Percentage(55)])
        .split(area);

    let profile_lines = vec![
        Line::from(vec![
            Span::styled("Student TP: ", Style::default().fg(Color::DarkGray)),
            Span::styled(
                &app.config.tp,
                Style::default()
                    .fg(Color::Cyan)
                    .add_modifier(Modifier::BOLD),
            ),
        ]),
        Line::from(vec![
            Span::styled("Active Intake: ", Style::default().fg(Color::DarkGray)),
            Span::styled(
                &app.config.intake,
                Style::default()
                    .fg(Color::Green)
                    .add_modifier(Modifier::BOLD),
            ),
        ]),
        Line::from(vec![
            Span::styled("Intake Group: ", Style::default().fg(Color::DarkGray)),
            Span::styled(&app.config.group, Style::default().fg(Color::Yellow)),
        ]),
        Line::from(""),
        Line::from(vec![
            Span::styled("Press ", Style::default().fg(Color::DarkGray)),
            Span::styled(
                "e",
                Style::default()
                    .fg(Color::Yellow)
                    .add_modifier(Modifier::BOLD),
            ),
            Span::styled(
                " to change TP number & sync profile",
                Style::default().fg(Color::White),
            ),
        ]),
        Line::from(vec![
            Span::styled("Press ", Style::default().fg(Color::DarkGray)),
            Span::styled(
                "Enter",
                Style::default()
                    .fg(Color::Yellow)
                    .add_modifier(Modifier::BOLD),
            ),
            Span::styled(
                " on the right to activate selected intake",
                Style::default().fg(Color::White),
            ),
        ]),
    ];

    let profile_card = Paragraph::new(profile_lines).block(
        Block::bordered()
            .title(" Active Profile ")
            .border_type(BorderType::Rounded)
            .border_style(Style::default().fg(Color::Cyan)),
    );
    f.render_widget(profile_card, chunks[0]);

    let items: Vec<ListItem> = app
        .config
        .available_intakes
        .iter()
        .map(|code| {
            let is_active = code == &app.config.intake;
            let text = if is_active {
                format!("★ {} (Active)", code)
            } else {
                format!("  {}", code)
            };
            ListItem::new(text).style(if is_active {
                Style::default()
                    .fg(Color::Green)
                    .add_modifier(Modifier::BOLD)
            } else {
                Style::default().fg(Color::White)
            })
        })
        .collect();

    let list = List::new(items)
        .block(
            Block::bordered()
                .title(" Switch Intake History ")
                .border_type(BorderType::Rounded)
                .border_style(Style::default().fg(Color::Green)),
        )
        .highlight_style(
            Style::default()
                .bg(Color::Green)
                .fg(Color::Black)
                .add_modifier(Modifier::BOLD),
        )
        .highlight_symbol("▶ ");

    f.render_stateful_widget(list, chunks[1], &mut app.intake_list_state);
}

fn draw_footer(f: &mut Frame, app: &App, area: Rect) {
    let spinners = ["⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏"];
    let spinner = if app.loading {
        spinners[app.spinner_idx % spinners.len()]
    } else {
        "●"
    };

    let key_hints = match app.tab {
        Tab::Timetable => "[1-5/Tab] Tab  [←/→] Week  [d] Day  [m] Date  [r] Refresh  [j/k] Scroll  [q] Quit",
        Tab::Exams => "[1-5/Tab] Tab  [r] Refresh  [j/k] Scroll  [q] Quit",
        Tab::ClassroomFinder => "[1-5/Tab] Tab  [b] Block  [u] Duration  [d] Day  [/] Search  [c] Clear  [r] Refresh  [j/k] Scroll  [q] Quit",
        Tab::QuickLookup => "[1-5/Tab] Tab  [s] Search Query  [q] Quit",
        Tab::Profile => "[1-5/Tab] Tab  [j/k] Choose Intake  [Enter] Set Active  [e] New TP  [q] Quit",
        Tab::Today => "[0-5/Tab] Tab  [r] Quick Refresh  [q] Quit",
    };

    let spinner_span = Span::styled(
        format!(" {} ", spinner),
        if app.loading {
            Style::default()
                .fg(Color::Yellow)
                .add_modifier(Modifier::BOLD)
        } else {
            Style::default().fg(Color::Green)
        },
    );
    let status_line = if area.width < 60 || app.status.chars().count() > 60 {
        Line::from(vec![
            spinner_span,
            Span::styled(&app.status, Style::default().fg(Color::White)),
        ])
    } else {
        Line::from(vec![
            spinner_span,
            Span::styled(&app.status, Style::default().fg(Color::White)),
            Span::raw("  |  "),
            Span::styled(key_hints, Style::default().fg(Color::DarkGray)),
        ])
    };

    let p = Paragraph::new(status_line)
        .wrap(Wrap { trim: false })
        .block(
            Block::default()
                .borders(Borders::ALL)
                .border_type(BorderType::Rounded)
                .border_style(Style::default().fg(Color::DarkGray)),
        );
    f.render_widget(p, area);
}

fn draw_input_modal(f: &mut Frame, app: &App) {
    let area = centered_rect(60, 20, f.area());
    f.render_widget(Clear, area);

    let prompt = app.input_prompt.as_deref().unwrap_or("Enter value:");
    let input_widget = Paragraph::new(app.input_buf.as_str())
        .style(
            Style::default()
                .fg(Color::Yellow)
                .add_modifier(Modifier::BOLD),
        )
        .block(
            Block::bordered()
                .title(format!(
                    " {} (Press Enter to submit, Esc to cancel) ",
                    prompt
                ))
                .border_type(BorderType::Double)
                .border_style(Style::default().fg(Color::Cyan)),
        );
    f.render_widget(input_widget, area);
}

fn centered_rect(percent_x: u16, percent_y: u16, r: Rect) -> Rect {
    let popup_layout = Layout::default()
        .direction(Direction::Vertical)
        .constraints([
            Constraint::Percentage((100 - percent_y) / 2),
            Constraint::Percentage(percent_y),
            Constraint::Percentage((100 - percent_y) / 2),
        ])
        .split(r);

    Layout::default()
        .direction(Direction::Horizontal)
        .constraints([
            Constraint::Percentage((100 - percent_x) / 2),
            Constraint::Percentage(percent_x),
            Constraint::Percentage((100 - percent_x) / 2),
        ])
        .split(popup_layout[1])[1]
}

// ==============================================================================
// Event Loop & Input Handling
// ==============================================================================

fn run(
    terminal: &mut DefaultTerminal,
    mut app: App,
    res_rx: Receiver<WorkerResponse>,
) -> Result<()> {
    let mut last_tick = Instant::now();
    let tick_rate = StdDuration::from_millis(50);

    loop {
        while let Ok(res) = res_rx.try_recv() {
            app.apply_response(res);
        }

        terminal.draw(|f| ui(f, &mut app))?;

        if app.should_quit {
            break;
        }

        let timeout = tick_rate.saturating_sub(last_tick.elapsed());
        if event::poll(timeout)? {
            if let Event::Key(key) = event::read()? {
                if key.kind == KeyEventKind::Press {
                    handle_key(&mut app, key.code)?;
                }
            }
        }

        if last_tick.elapsed() >= tick_rate {
            app.spinner_idx = app.spinner_idx.wrapping_add(1);
            last_tick = Instant::now();
        }
    }

    Ok(())
}

fn handle_key(app: &mut App, code: KeyCode) -> Result<()> {
    if app.input_prompt.is_some() {
        match code {
            KeyCode::Esc => {
                app.input_prompt = None;
                app.input_callback = None;
                app.input_buf.clear();
            }
            KeyCode::Char(c) => app.input_buf.push(c),
            KeyCode::Backspace => {
                app.input_buf.pop();
            }
            KeyCode::Enter => {
                let val = app.input_buf.trim().to_string();
                if let Some(cb) = app.input_callback.take() {
                    match cb {
                        InputCallback::SetTp => {
                            if !val.is_empty() {
                                app.begin_profile_sync(val);
                            }
                        }
                        InputCallback::QuickLookup => {
                            if !val.is_empty() {
                                app.begin_lookup(val);
                            }
                        }
                        InputCallback::ManualDate => {
                            if let Ok(target) = NaiveDate::parse_from_str(&val, "%Y-%m-%d") {
                                let today = ApuClock::now().date_naive();
                                app.week_offset = week_offset_for_date(target, today);
                                app.load_current_timetable();
                            } else {
                                app.status = "Invalid date format. Expected YYYY-MM-DD.".into();
                            }
                        }
                        InputCallback::RoomSearch => {
                            app.room_search = val;
                            app.room_table_state.select(Some(0));
                        }
                    }
                }
                app.input_prompt = None;
                app.input_buf.clear();
            }
            _ => {}
        }
        return Ok(());
    }

    // Global Hotkeys
    match code {
        KeyCode::Char('q') => {
            app.should_quit = true;
            return Ok(());
        }
        KeyCode::Tab => {
            let next_idx = (app.tab as usize + 1) % 6;
            app.tab = Tab::from_index(next_idx);
            if app.tab == Tab::ClassroomFinder && app.all_scheduled_classes.is_empty() {
                app.load_week_timetable(false);
            }
            return Ok(());
        }
        KeyCode::BackTab => {
            let prev_idx = if app.tab as usize == 0 {
                5
            } else {
                app.tab as usize - 1
            };
            app.tab = Tab::from_index(prev_idx);
            if app.tab == Tab::ClassroomFinder && app.all_scheduled_classes.is_empty() {
                app.load_week_timetable(false);
            }
            return Ok(());
        }
        KeyCode::Char('1') => {
            app.tab = Tab::Timetable;
            return Ok(());
        }
        KeyCode::Char('2') => {
            app.tab = Tab::Exams;
            return Ok(());
        }
        KeyCode::Char('3') => {
            app.tab = Tab::ClassroomFinder;
            if app.all_scheduled_classes.is_empty() {
                app.load_week_timetable(false);
            }
            return Ok(());
        }
        KeyCode::Char('4') => {
            app.tab = Tab::QuickLookup;
            return Ok(());
        }
        KeyCode::Char('5') => {
            app.tab = Tab::Profile;
            return Ok(());
        }
        KeyCode::Char('0') => {
            app.tab = Tab::Today;
            return Ok(());
        }
        _ => {}
    }

    // Tab-Specific Keybinds
    match app.tab {
        Tab::Timetable => match code {
            KeyCode::Left | KeyCode::Char('h') => {
                app.week_offset -= 1;
                app.load_current_timetable();
            }
            KeyCode::Right | KeyCode::Char('l') => {
                app.week_offset += 1;
                app.load_current_timetable();
            }
            KeyCode::Char('r') => {
                let key = TimetableKey {
                    intake: app.active_intake().to_string(),
                    group: app.active_group().to_string(),
                    week: app.monday_of_offset().format("%Y-%m-%d").to_string(),
                };
                app.classes_cache.remove(&key);
                app.load_current_timetable();
            }
            KeyCode::Char('d') => {
                app.day_filter = match app.day_filter {
                    None => Some(Weekday::Mon),
                    Some(Weekday::Mon) => Some(Weekday::Tue),
                    Some(Weekday::Tue) => Some(Weekday::Wed),
                    Some(Weekday::Wed) => Some(Weekday::Thu),
                    Some(Weekday::Thu) => Some(Weekday::Fri),
                    Some(Weekday::Fri) => Some(Weekday::Sat),
                    Some(Weekday::Sat) => Some(Weekday::Sun),
                    Some(Weekday::Sun) => None,
                };
            }
            KeyCode::Char('m') => {
                app.input_prompt = Some("Enter Week Date (YYYY-MM-DD)".into());
                app.input_callback = Some(InputCallback::ManualDate);
            }
            KeyCode::Down | KeyCode::Char('j') => {
                let len = app.filtered_classes().len();
                if len > 0 {
                    let i = app.timetable_table_state.selected().unwrap_or(0);
                    app.timetable_table_state.select(Some((i + 1) % len));
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                let len = app.filtered_classes().len();
                if len > 0 {
                    let i = app.timetable_table_state.selected().unwrap_or(0);
                    app.timetable_table_state
                        .select(Some(if i == 0 { len - 1 } else { i - 1 }));
                }
            }
            _ => {}
        },
        Tab::Exams => match code {
            KeyCode::Char('r') => {
                app.load_current_exams();
            }
            KeyCode::Down | KeyCode::Char('j') => {
                let len = app.exams.len();
                if len > 0 {
                    let i = app.exams_table_state.selected().unwrap_or(0);
                    app.exams_table_state.select(Some((i + 1) % len));
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                let len = app.exams.len();
                if len > 0 {
                    let i = app.exams_table_state.selected().unwrap_or(0);
                    app.exams_table_state
                        .select(Some(if i == 0 { len - 1 } else { i - 1 }));
                }
            }
            _ => {}
        },
        Tab::ClassroomFinder => match code {
            KeyCode::Char('b') => {
                app.block_filter = app.block_filter.next();
                app.room_table_state.select(Some(0));
            }
            KeyCode::Char('u') => {
                app.duration_filter = app.duration_filter.next();
                app.room_table_state.select(Some(0));
            }
            KeyCode::Char('d') => {
                app.classroom_day = next_classroom_day(app.classroom_day);
                app.room_table_state.select(Some(0));
            }
            KeyCode::Char('/') => {
                app.input_prompt = Some("Search Room Name/Code (e.g. E-05, AUD)".into());
                app.input_callback = Some(InputCallback::RoomSearch);
            }
            KeyCode::Char('c') => {
                app.room_search.clear();
                app.room_table_state.select(Some(0));
            }
            KeyCode::Char('r') => {
                app.load_week_timetable(true);
            }
            KeyCode::Down | KeyCode::Char('j') => {
                app.refresh_room_availabilities();
                let len = app.room_availabilities.len();
                if len > 0 {
                    let i = app.room_table_state.selected().unwrap_or(0);
                    app.room_table_state.select(Some((i + 1) % len));
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                app.refresh_room_availabilities();
                let len = app.room_availabilities.len();
                if len > 0 {
                    let i = app.room_table_state.selected().unwrap_or(0);
                    app.room_table_state
                        .select(Some(if i == 0 { len - 1 } else { i - 1 }));
                }
            }
            _ => {}
        },
        Tab::QuickLookup => {
            if let KeyCode::Char('s') = code {
                app.input_prompt = Some("Enter TP Number or Intake Code".into());
                app.input_callback = Some(InputCallback::QuickLookup);
            }
        }
        Tab::Profile => match code {
            KeyCode::Char('e') => {
                app.input_prompt = Some("Enter your TP number (e.g. tp050223)".into());
                app.input_callback = Some(InputCallback::SetTp);
            }
            KeyCode::Down | KeyCode::Char('j') => {
                let len = app.config.available_intakes.len();
                if len > 0 {
                    let i = app.intake_list_state.selected().unwrap_or(0);
                    app.intake_list_state.select(Some((i + 1) % len));
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                let len = app.config.available_intakes.len();
                if len > 0 {
                    let i = app.intake_list_state.selected().unwrap_or(0);
                    app.intake_list_state
                        .select(Some(if i == 0 { len - 1 } else { i - 1 }));
                }
            }
            KeyCode::Enter => {
                if let Some(selected_idx) = app.intake_list_state.selected() {
                    if let Some(intake) = app.config.available_intakes.get(selected_idx).cloned() {
                        app.lookup = None;
                        app.desired_lookup_key = None;
                        app.latest_lookup_request = None;
                        app.config.intake = intake.clone();
                        let save_result = app.config_store.save(&app.config);
                        app.load_current_timetable();
                        app.load_current_exams();
                        app.status = match save_result {
                            Ok(()) => format!("Active intake switched to {intake}"),
                            Err(err) => format!(
                                "⚠ Intake switched for this session, but config save failed: {err}"
                            ),
                        };
                    }
                }
            }
            _ => {}
        },
        Tab::Today => {
            if let KeyCode::Char('r') = code {
                let key = TimetableKey {
                    intake: app.active_intake().to_string(),
                    group: app.active_group().to_string(),
                    week: app.monday_of_offset().format("%Y-%m-%d").to_string(),
                };
                app.classes_cache.remove(&key);
                app.load_current_timetable();
                app.load_current_exams();
            }
        }
    }

    Ok(())
}

fn main() -> Result<()> {
    let (req_tx, req_rx) = mpsc::channel();
    let (res_tx, res_rx) = mpsc::channel();

    start_worker(req_rx, res_tx);

    let mut terminal = ratatui::init();
    let app = App::new(req_tx);
    let res = run(&mut terminal, app, res_rx);
    ratatui::restore();
    res
}

#[cfg(test)]
mod tests {
    use super::*;
    use apu_core::campus::{next_classroom_day, parse_time_to_minutes, room_search_matches};
    use apu_core::portal::parse_timetable_html;
    use chrono::TimeZone;

    fn test_config_store() -> ConfigStore {
        ConfigStore::new(std::env::temp_dir().join("apu-tui-test-config.json"))
    }

    fn test_app() -> (App, Receiver<WorkerRequest>) {
        let (tx, rx) = mpsc::channel();
        let app = App::from_config(
            tx,
            test_config_store(),
            Config {
                tp: "TPTEST".into(),
                intake: "INTAKE-A".into(),
                group: "G1".into(),
                available_intakes: vec!["INTAKE-A".into(), "INTAKE-B".into()],
            },
        );
        (app, rx)
    }

    fn class_row(module: &str) -> ClassRow {
        ClassRow {
            date: "Mon, 23-Nov-2026".into(),
            time: "09:00 - 10:00".into(),
            room: "E-05-01".into(),
            loc: "APU CAMPUS".into(),
            module: module.into(),
            lecturer: "Test Lecturer".into(),
            weekday: "Mon".into(),
        }
    }

    fn exam(module: &str) -> Exam {
        Exam {
            end_date: Some("2026-12-01".into()),
            since: Some("2026-12-01T09:00:00+08:00".into()),
            until: Some("2026-12-01T10:00:00+08:00".into()),
            module: Some(module.into()),
            subject: Some("Test Subject".into()),
            venue: Some("Test Venue".into()),
            result_date: None,
        }
    }

    fn buffer_text(terminal: &ratatui::Terminal<ratatui::backend::TestBackend>) -> String {
        let buffer = terminal.backend().buffer();
        let mut output = String::new();
        for y in 0..buffer.area.height {
            for x in 0..buffer.area.width {
                output.push_str(buffer[(x, y)].symbol());
            }
            output.push('\n');
        }
        output
    }

    fn render_app(app: &mut App, width: u16, height: u16) -> String {
        let backend = ratatui::backend::TestBackend::new(width, height);
        let mut terminal = ratatui::Terminal::new(backend).expect("create test terminal");
        terminal.draw(|frame| ui(frame, app)).expect("draw test UI");
        buffer_text(&terminal)
    }

    fn render_today_snapshot(
        app: &mut App,
        snapshot: &DailySnapshot,
        now: chrono::DateTime<chrono::FixedOffset>,
        width: u16,
        height: u16,
    ) -> String {
        let backend = ratatui::backend::TestBackend::new(width, height);
        let mut terminal = ratatui::Terminal::new(backend).expect("create test terminal");
        terminal
            .draw(|frame| draw_today_tab(frame, app, snapshot, now, frame.area()))
            .expect("draw Today / Next test UI");
        buffer_text(&terminal)
    }

    fn render_room_timeline(room: &RoomAvailability, width: u16, height: u16) -> String {
        let backend = ratatui::backend::TestBackend::new(width, height);
        let mut terminal = ratatui::Terminal::new(backend).expect("create test terminal");
        terminal
            .draw(|frame| draw_room_timeline(frame, room, frame.area()))
            .expect("draw room timeline test UI");
        buffer_text(&terminal)
    }

    #[test]
    fn unknown_room_timeline_warns_instead_of_claiming_free() {
        let room = RoomAvailability {
            room: "E-05-01".into(),
            status: RoomStatus::Unknown,
            classes: vec![],
        };

        let output = render_room_timeline(&room, 80, 30);

        assert!(output.contains("UNKNOWN"));
        assert!(output.contains("do not assume"));
        assert!(!output.contains("feel free"));
    }

    #[test]
    fn today_tab_renders_next_class_exam_and_freshness_on_wide_terminal() {
        let (mut app, _rx) = test_app();
        app.tab = Tab::Today;
        app.classes = vec![class_row("TEST101")];
        app.exams = vec![exam("VALID")];
        app.timetable_refreshed_at = Some(ApuClock::now());
        app.exams_refreshed_at = Some(ApuClock::now());
        let week = NaiveDate::from_ymd_opt(2026, 11, 23).expect("valid week");
        let now = chrono::FixedOffset::east_opt(8 * 3600)
            .expect("UTC+8")
            .with_ymd_and_hms(2026, 11, 23, 8, 0, 0)
            .single()
            .expect("valid APU time");
        let freshness = Freshness {
            timetable: Some(now - chrono::Duration::minutes(5)),
            exams: Some(now - chrono::Duration::minutes(12)),
        };
        let snapshot = build_daily_snapshot(&app.classes, &app.exams, week, now, freshness);

        let output = render_today_snapshot(&mut app, &snapshot, now, 120, 40);

        assert!(output.contains("NEXT CLASS"));
        assert!(output.contains("TEST101"));
        assert!(output.contains("E-05-01"));
        assert!(output.contains("NEXT EXAM"));
        assert!(output.contains("VALID"));
        assert!(output.contains("5m ago"));
        assert!(snapshot.next_class.is_some());
    }

    #[test]
    fn timetable_error_survives_exam_success_and_renders() {
        let (mut app, _rx) = test_app();
        app.tab = Tab::Today;
        app.latest_timetable_request = Some(1);
        app.latest_exams_request = Some(2);
        let timetable_key = app.current_timetable_key();
        let exams_key = app.current_exams_key();

        app.apply_response(WorkerResponse {
            request_id: 1,
            key: timetable_key,
            outcome: ResponseOutcome::Error("synthetic timetable failure".into()),
        });
        app.apply_response(WorkerResponse {
            request_id: 2,
            key: exams_key,
            outcome: ResponseOutcome::ExamsLoaded(vec![exam("VALID")]),
        });

        assert_eq!(
            app.timetable_error.as_deref(),
            Some("synthetic timetable failure")
        );
        assert!(app.exams_error.is_none());
        let output = render_app(&mut app, 100, 30);
        assert!(output.contains("synthetic timetable failure"));
        assert!(!output.contains("No upcoming classes in the loaded week."));
    }

    #[test]
    fn today_tab_keeps_critical_status_on_narrow_terminal() {
        let (mut app, _rx) = test_app();
        app.tab = Tab::Today;
        app.status = "⚠ synthetic refresh error".into();

        let output = render_app(&mut app, 60, 20);

        assert!(output.contains("Today / Next"));
        assert!(output.contains("⚠ synthetic refresh error"));
    }

    #[test]
    fn today_tab_compact_layout_keeps_freshness_and_refresh() {
        let (mut app, _rx) = test_app();
        app.tab = Tab::Today;
        app.timetable_refreshed_at = Some(ApuClock::now());
        app.exams_refreshed_at = Some(ApuClock::now());

        for (width, height) in [(60, 20), (40, 20)] {
            let output = render_app(&mut app, width, height);
            assert!(output.contains("FRESHNESS"), "width {width}");
            assert!(output.contains("[r] Quick refresh"), "width {width}");
        }
    }

    #[test]
    fn footer_wraps_long_error_before_key_hints() {
        let (mut app, _rx) = test_app();
        app.tab = Tab::Today;
        app.status =
            "⚠ synthetic timetable failure: complete error text that must remain visible".into();

        for (width, height) in [(60, 20), (40, 20)] {
            let output = render_app(&mut app, width, height);
            assert!(output.contains("synthetic timetable"), "width {width}");
            assert!(output.contains("complete error text"), "width {width}");
        }
    }

    #[test]
    fn response_reducer_rejects_stale_timetable_but_keeps_keyed_cache() {
        let (mut app, _rx) = test_app();
        app.classes = vec![class_row("visible")];
        app.latest_timetable_request = Some(1);
        app.config.intake = "INTAKE-B".into();
        let stale_key = RequestKey::Timetable {
            intake: "INTAKE-A".into(),
            group: "G1".into(),
            week: "2026-11-23".into(),
        };

        app.apply_response(WorkerResponse {
            request_id: 1,
            key: stale_key.clone(),
            outcome: ResponseOutcome::TimetableLoaded(vec![class_row("fresh")]),
        });

        assert_eq!(app.classes[0].module, "visible");
        let RequestKey::Timetable {
            intake,
            group,
            week,
        } = stale_key
        else {
            panic!("expected timetable key");
        };
        assert_eq!(
            app.classes_cache
                .get(&TimetableKey {
                    intake,
                    group,
                    week
                })
                .expect("stale response still populates its keyed cache")
                .classes[0]
                .module,
            "fresh"
        );
    }

    #[test]
    fn response_reducer_rejects_stale_exams_after_intake_switch() {
        let (mut app, _rx) = test_app();
        app.exams = vec![exam("visible")];
        app.latest_exams_request = Some(2);
        app.config.intake = "INTAKE-B".into();

        app.apply_response(WorkerResponse {
            request_id: 2,
            key: RequestKey::Exams {
                intake: "INTAKE-A".into(),
            },
            outcome: ResponseOutcome::ExamsLoaded(vec![exam("stale")]),
        });

        assert_eq!(app.exams[0].module.as_deref(), Some("visible"));
    }

    fn current_cache_key(app: &App) -> TimetableKey {
        let RequestKey::Timetable {
            intake,
            group,
            week,
        } = app.current_timetable_key()
        else {
            panic!("expected timetable key");
        };
        TimetableKey {
            intake,
            group,
            week,
        }
    }

    #[test]
    fn timetable_cache_hit_preserves_original_refresh_time() {
        let (mut app, _rx) = test_app();
        let refreshed_at = ApuClock::now() - chrono::Duration::hours(2);
        app.classes_cache.insert(
            current_cache_key(&app),
            CachedTimetable {
                classes: vec![class_row("cached")],
                refreshed_at: Some(refreshed_at),
            },
        );

        app.load_current_timetable();

        assert_eq!(app.timetable_refreshed_at, Some(refreshed_at));
        assert_eq!(app.classes[0].module, "cached");
    }

    #[test]
    fn new_week_request_clears_previous_freshness() {
        let (mut app, _rx) = test_app();
        app.timetable_refreshed_at = Some(ApuClock::now());
        app.week_offset += 1;

        app.load_current_timetable();

        assert!(app.timetable_refreshed_at.is_none());
    }

    #[test]
    fn starting_new_timetable_request_clears_old_visible_rows() {
        let (mut app, rx) = test_app();
        app.classes = vec![class_row("old")];

        app.load_current_timetable();

        assert!(app.classes.is_empty());
        assert!(app.loading);
        let request = rx.recv().expect("timetable request");
        assert!(matches!(request.key, RequestKey::Timetable { .. }));
    }

    #[test]
    fn beginning_lookup_makes_old_timetable_response_stale() {
        let (mut app, rx) = test_app();
        app.load_current_timetable();
        let old_request = rx.recv().expect("old timetable request");

        app.begin_lookup("INTLOOK".into());
        app.apply_response(WorkerResponse {
            request_id: old_request.request_id,
            key: old_request.key,
            outcome: ResponseOutcome::TimetableLoaded(vec![class_row("stale")]),
        });

        assert!(app.classes.is_empty());
    }

    #[test]
    fn beginning_profile_sync_makes_old_lookup_response_stale() {
        let (mut app, rx) = test_app();
        app.begin_lookup("INTLOOK".into());
        let old_request = rx.recv().expect("old lookup request");

        app.begin_profile_sync("TPNEW".into());
        app.apply_response(WorkerResponse {
            request_id: old_request.request_id,
            key: old_request.key,
            outcome: ResponseOutcome::QuickLookupExams(vec![exam("stale")]),
        });

        assert!(app.exams.is_empty());
        assert!(app.lookup.is_none());
    }

    #[test]
    fn beginning_lookup_clears_stale_timetable_and_exam_rows() {
        let (mut app, rx) = test_app();
        app.classes = vec![class_row("old")];
        app.exams = vec![exam("old")];

        app.begin_lookup("INTLOOK".into());

        assert!(app.classes.is_empty());
        assert!(app.exams.is_empty());
        let request = rx.recv().expect("lookup request");
        assert!(matches!(request.payload, WorkerPayload::QuickLookup { .. }));
    }

    fn date(y: i32, m: u32, d: u32) -> NaiveDate {
        NaiveDate::from_ymd_opt(y, m, d).expect("valid test date")
    }

    #[test]
    fn exam_date_label_falls_back_when_since_is_shorter_than_ten_bytes() {
        let label = exam_date_label(Some("TBA"), Some("2026-12-01"));
        assert_eq!(label, "2026-12-01");
    }

    #[test]
    fn exam_date_label_returns_tba_when_neither_date_is_usable() {
        assert_eq!(exam_date_label(Some("TBA"), Some("")), "TBA");
    }

    #[test]
    fn exam_date_label_extracts_ten_byte_date_from_iso_string() {
        assert_eq!(
            exam_date_label(Some("2026-12-01T08:30:00"), None),
            "2026-12-01"
        );
    }

    #[test]
    fn exam_time_label_returns_tba_for_short_or_multibyte_input() {
        assert_eq!(exam_time_label(Some("TBA"), Some("12:00")), "TBA");
        assert_eq!(
            exam_time_label(Some("2026-12-01T😀:30:00"), Some("2026-12-01T10:30:00")),
            "TBA"
        );
    }

    #[test]
    fn exam_time_label_formats_valid_time_range() {
        assert_eq!(
            exam_time_label(Some("2026-12-01T08:30:00"), Some("2026-12-01T10:30:00")),
            "08:30 - 10:30"
        );
    }

    #[test]
    fn parse_time_to_minutes_accepts_iso_and_plain_times() {
        assert_eq!(
            parse_time_to_minutes(Some("2026-12-01T08:30:00"), None),
            Some(510)
        );
        assert_eq!(parse_time_to_minutes(None, Some("02:30 PM")), Some(870));
        assert_eq!(parse_time_to_minutes(None, Some("12:00 AM")), Some(0));
    }

    #[test]
    fn parse_time_to_minutes_returns_none_for_short_or_multibyte_iso() {
        assert_eq!(parse_time_to_minutes(Some("TBA"), None), None);
        assert_eq!(
            parse_time_to_minutes(Some("2026-12-01T😀:30:00"), None),
            None
        );
    }

    #[test]
    fn monday_of_offset_uses_injected_apu_date() {
        let apu_monday = NaiveDate::from_ymd_opt(2026, 11, 23).expect("valid APU Monday");
        assert_eq!(monday_of_offset_at(0, apu_monday), apu_monday);
        assert_eq!(
            monday_of_offset_at(-1, apu_monday),
            NaiveDate::from_ymd_opt(2026, 11, 16).unwrap()
        );
    }

    #[test]
    fn week_offset_for_date_floors_instead_of_truncating_toward_zero() {
        let today = date(2026, 11, 23);
        assert_eq!(week_offset_for_date(date(2026, 11, 22), today), -1);
        assert_eq!(week_offset_for_date(date(2026, 11, 25), today), 0);
        assert_eq!(week_offset_for_date(date(2026, 11, 30), today), 1);
    }

    #[test]
    fn lookup_identity_overrides_profile_identity_for_data_views() {
        let (tx, _rx) = mpsc::channel();
        let mut app = App::from_config(tx, test_config_store(), Config::default());

        app.lookup = Some(LookupIdentity {
            tp: Some("TP999999".into()),
            intake: "INTLOOK".into(),
            group: "G9".into(),
        });

        assert_eq!(app.active_intake(), "INTLOOK");
        assert_eq!(app.active_group(), "G9");
        assert_eq!(app.active_tp(), "TP999999");
    }

    #[test]
    fn timetable_key_separates_intake_group_and_week() {
        let base = TimetableKey {
            intake: "UCFF2511CT".into(),
            group: "G1".into(),
            week: "2026-11-23".into(),
        };
        let other_intake = TimetableKey {
            intake: "UCFF2512CT".into(),
            ..base.clone()
        };
        let other_group = TimetableKey {
            group: "G2".into(),
            ..base.clone()
        };
        let other_week = TimetableKey {
            week: "2026-11-30".into(),
            ..base.clone()
        };

        assert_ne!(base, other_intake);
        assert_ne!(base, other_group);
        assert_ne!(base, other_week);
    }

    #[test]
    fn next_classroom_day_includes_sunday_before_wrapping() {
        assert_eq!(next_classroom_day(None), Some(Weekday::Mon));
        assert_eq!(next_classroom_day(Some(Weekday::Sat)), Some(Weekday::Sun));
        assert_eq!(next_classroom_day(Some(Weekday::Sun)), None);
    }

    #[test]
    fn room_search_matches_accepts_normalized_and_shorthand_codes() {
        assert!(room_search_matches("E-05-01", "E0501"));
        assert!(room_search_matches("E-05-01", "E-5-1"));
        assert!(room_search_matches("E-05-01", ""));
        assert!(!room_search_matches("E-05-01", "AUD"));
    }

    #[test]
    fn block_filter_matches_expected_room_prefixes() {
        assert!(BlockFilter::BlockE.matches("E-05-01"));
        assert!(BlockFilter::Auditorium.matches("AUDITORIUM"));
        assert!(BlockFilter::Labs.matches("Tech Lab"));
        assert!(!BlockFilter::BlockA.matches("E-05-01"));
    }

    #[test]
    fn parse_timetable_html_skips_header_and_extracts_rows() {
        let html = concat!(
            "<table>",
            "<tr><td>DATE</td><td>TIME</td><td>ROOM</td><td>LOC</td><td>MODULE</td><td>LECTURER</td></tr>",
            "<tr><td>Mon 23 Nov</td><td>08:30 AM</td><td><b>E-05-01</b></td>",
            "<td>Block E</td><td>CS101</td><td>Ali &amp; Abu</td></tr>",
            "</table>",
        );

        let rows = parse_timetable_html(html).expect("parse synthetic timetable");

        assert_eq!(rows.len(), 1);
        assert_eq!(rows[0].room, "E-05-01");
        assert_eq!(rows[0].lecturer, "Ali & Abu");
        assert_eq!(rows[0].weekday, "Mon");
    }
}
