use anyhow::Result;
use chrono::{Datelike, Duration, Local, NaiveDate, Timelike, Weekday};
use crossterm::event::{self, Event, KeyCode, KeyEventKind};
use ratatui::{
    layout::{Alignment, Constraint, Direction, Layout, Rect},
    style::{Color, Modifier, Style},
    text::{Line, Span},
    widgets::{
        Block, BorderType, Borders, Clear, List, ListItem, ListState, Paragraph, Row, Table,
        TableState, Tabs,
    },
    DefaultTerminal, Frame,
};
use serde::{Deserialize, Serialize};
use std::{
    collections::{HashMap, HashSet},
    fs,
    path::PathBuf,
    sync::mpsc::{self, Receiver, Sender},
    thread,
    time::{Duration as StdDuration, Instant},
};

// ==============================================================================
// Configuration
// ==============================================================================

#[derive(Default, Clone, Serialize, Deserialize)]
struct Config {
    tp: String,
    intake: String,
    group: String,
    #[serde(default)]
    available_intakes: Vec<String>,
}

impl Config {
    fn path() -> PathBuf {
        dirs::home_dir().unwrap_or_default().join(".apu_tui.json")
    }

    fn load() -> Self {
        fs::read_to_string(Self::path())
            .ok()
            .and_then(|s| serde_json::from_str(&s).ok())
            .unwrap_or_default()
    }

    fn save(&self) {
        let _ = fs::write(
            Self::path(),
            serde_json::to_string_pretty(self).unwrap_or_default(),
        );
    }
}

// ==============================================================================
// Data Models
// ==============================================================================

#[derive(Clone, Debug)]
struct ClassRow {
    date: String,
    time: String,
    room: String,
    loc: String,
    module: String,
    lecturer: String,
    weekday: String,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
struct Exam {
    #[serde(default, rename = "endDate")]
    end_date: Option<String>,
    #[serde(default)]
    since: Option<String>,
    #[serde(default)]
    until: Option<String>,
    #[serde(default)]
    module: Option<String>,
    #[serde(default, rename = "subjectDescription")]
    subject: Option<String>,
    #[serde(default)]
    venue: Option<String>,
    #[serde(default, rename = "resultDate")]
    result_date: Option<String>,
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

// ==============================================================================
// Classroom Finder Logic & Enums
// ==============================================================================

#[derive(Clone, Debug)]
struct RoomDayClass {
    start_min: u32,
    end_min: u32,
    module: String,
    lecturer: String,
}

#[derive(Clone, Debug)]
enum RoomStatus {
    VacantAllDay,
    VacantNow {
        until_min: u32,
        dur_mins: u32,
    },
    OccupiedNow {
        until_min: u32,
        current_module: String,
        lecturer: String,
    },
}

#[derive(Clone, Debug)]
struct RoomAvailability {
    room: String,
    status: RoomStatus,
    classes: Vec<RoomDayClass>,
}

#[derive(PartialEq, Clone, Copy, Debug)]
enum BlockFilter {
    All,
    BlockA,
    BlockB,
    BlockC,
    BlockD,
    BlockE,
    Spine,
    Auditorium,
    Labs,
}

impl BlockFilter {
    fn name(&self) -> &'static str {
        match self {
            BlockFilter::All => "All Blocks",
            BlockFilter::BlockA => "Block A",
            BlockFilter::BlockB => "Block B",
            BlockFilter::BlockC => "Block C",
            BlockFilter::BlockD => "Block D",
            BlockFilter::BlockE => "Block E",
            BlockFilter::Spine => "Spine",
            BlockFilter::Auditorium => "Auditoriums",
            BlockFilter::Labs => "Labs & Studios",
        }
    }

    fn next(&self) -> Self {
        match self {
            BlockFilter::All => BlockFilter::BlockA,
            BlockFilter::BlockA => BlockFilter::BlockB,
            BlockFilter::BlockB => BlockFilter::BlockC,
            BlockFilter::BlockC => BlockFilter::BlockD,
            BlockFilter::BlockD => BlockFilter::BlockE,
            BlockFilter::BlockE => BlockFilter::Spine,
            BlockFilter::Spine => BlockFilter::Auditorium,
            BlockFilter::Auditorium => BlockFilter::Labs,
            BlockFilter::Labs => BlockFilter::All,
        }
    }

    fn matches(&self, room: &str) -> bool {
        let r = room.to_uppercase();
        match self {
            BlockFilter::All => true,
            BlockFilter::BlockA => r.starts_with("A-"),
            BlockFilter::BlockB => r.starts_with("B-"),
            BlockFilter::BlockC => r.starts_with("C-"),
            BlockFilter::BlockD => r.starts_with("D-"),
            BlockFilter::BlockE => r.starts_with("E-"),
            BlockFilter::Spine => r.contains("SPINE") || r.starts_with("S-"),
            BlockFilter::Auditorium => r.contains("AUDITORIUM") || r.starts_with("AUD"),
            BlockFilter::Labs => {
                r.contains("LAB") || r.contains("WORKSHOP") || r.contains("STUDIO")
            }
        }
    }
}

#[derive(PartialEq, Clone, Copy, Debug)]
enum DurationFilter {
    All,
    Min1Hour,
    Min2Hours,
    Min3Hours,
    RestOfDay,
}

impl DurationFilter {
    fn name(&self) -> &'static str {
        match self {
            DurationFilter::All => "Any Duration",
            DurationFilter::Min1Hour => "≥ 1 Hour Free",
            DurationFilter::Min2Hours => "≥ 2 Hours Free",
            DurationFilter::Min3Hours => "≥ 3 Hours Free",
            DurationFilter::RestOfDay => "Free Rest of Day",
        }
    }

    fn next(&self) -> Self {
        match self {
            DurationFilter::All => DurationFilter::Min1Hour,
            DurationFilter::Min1Hour => DurationFilter::Min2Hours,
            DurationFilter::Min2Hours => DurationFilter::Min3Hours,
            DurationFilter::Min3Hours => DurationFilter::RestOfDay,
            DurationFilter::RestOfDay => DurationFilter::All,
        }
    }
}

// ==============================================================================
// Background Messages
// ==============================================================================

enum WorkerRequest {
    FetchProfile {
        tp: String,
        save: bool,
    },
    FetchTimetable {
        intake: String,
        group: String,
        week: String,
    },
    FetchExams {
        intake: String,
    },
    FetchWeekTimetable {
        force_refresh: bool,
    },
    QuickLookup {
        query: String,
    },
}

enum WorkerResponse {
    ProfileLoaded {
        tp: String,
        intakes: Vec<String>,
        selected_intake: String,
        group: String,
        save: bool,
    },
    TimetableLoaded {
        intake: String,
        group: String,
        week: String,
        classes: Vec<ClassRow>,
    },
    ExamsLoaded {
        intake: String,
        exams: Vec<Exam>,
    },
    WeekTimetableLoaded(Vec<ScheduledClass>),
    QuickLookupProfile {
        tp: String,
        intake: String,
        group: String,
    },
    QuickLookupExams {
        intake: String,
        exams: Vec<Exam>,
    },
    Error(String),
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
}

impl Tab {
    fn from_index(i: usize) -> Self {
        match i {
            0 => Tab::Timetable,
            1 => Tab::Exams,
            2 => Tab::ClassroomFinder,
            3 => Tab::QuickLookup,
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

struct LookupIdentity {
    tp: Option<String>,
    intake: String,
    group: String,
}

struct App {
    tab: Tab,
    config: Config,
    lookup: Option<LookupIdentity>,
    classes: Vec<ClassRow>,
    classes_cache: HashMap<TimetableKey, Vec<ClassRow>>,
    exams: Vec<Exam>,
    week_offset: i64,
    day_filter: Option<Weekday>,

    // Classroom Finder
    all_scheduled_classes: Vec<ScheduledClass>,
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
        let config = Config::load();
        let status = if config.tp.is_empty() {
            "No saved profile. Switch to [5] Profile to configure.".into()
        } else {
            format!("Loaded profile {} ({})", config.tp, config.intake)
        };

        let mut app = Self {
            tab: if config.tp.is_empty() {
                Tab::Profile
            } else {
                Tab::Timetable
            },
            config,
            lookup: None,
            classes: vec![],
            classes_cache: HashMap::new(),
            exams: vec![],
            week_offset: 0,
            day_filter: None,
            all_scheduled_classes: vec![],
            classroom_day: None, // Defaults to Today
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
            spinner_idx: 0,
            should_quit: false,
            req_tx,
        };

        if !app.config.intake.is_empty() {
            app.load_current_timetable();
            app.load_current_exams();
        }

        app.sync_intake_selection();
        app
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

    fn dispatch(&mut self, req: WorkerRequest) {
        if self.req_tx.send(req).is_ok() {
            self.pending_requests += 1;
            self.loading = true;
        }
    }

    fn monday_of_offset(&self) -> NaiveDate {
        let today = Local::now().date_naive();
        let days_from_mon = today.weekday().num_days_from_monday() as i64;
        let this_mon = today - Duration::days(days_from_mon);
        this_mon + Duration::weeks(self.week_offset)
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
            self.classes = cached.clone();
            self.status = format!("Timetable for week {} (cached)", week);
            self.timetable_table_state
                .select(if self.classes.is_empty() {
                    None
                } else {
                    Some(0)
                });
            return;
        }

        self.status = format!("Fetching timetable for week {}...", week);
        self.dispatch(WorkerRequest::FetchTimetable {
            intake,
            group,
            week,
        });
    }

    fn load_current_exams(&mut self) {
        let intake = self.active_intake().to_string();
        if intake.is_empty() {
            return;
        }
        self.status = format!("Fetching exams for {}...", intake);
        self.dispatch(WorkerRequest::FetchExams { intake });
    }

    fn load_week_timetable(&mut self, force_refresh: bool) {
        self.status = if force_refresh {
            "Downloading fresh university classroom schedules from APU S3...".into()
        } else {
            "Loading university classroom schedules...".into()
        };
        self.dispatch(WorkerRequest::FetchWeekTimetable { force_refresh });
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

    fn calculate_room_availabilities(&self) -> Vec<RoomAvailability> {
        let now = Local::now();
        let current_weekday = self.classroom_day.unwrap_or_else(|| now.weekday());
        let target_day_code = match current_weekday {
            Weekday::Mon => "MON",
            Weekday::Tue => "TUE",
            Weekday::Wed => "WED",
            Weekday::Thu => "THU",
            Weekday::Fri => "FRI",
            Weekday::Sat => "SAT",
            Weekday::Sun => "SUN",
        };

        let now_mins = now.hour() * 60 + now.minute();

        let mut rooms_map: HashMap<String, Vec<RoomDayClass>> = HashMap::new();
        let mut all_unique_rooms: HashSet<String> = HashSet::new();

        for c in &self.all_scheduled_classes {
            let r = match &c.room {
                Some(rm) if !rm.trim().is_empty() => rm.trim().to_string(),
                _ => continue,
            };

            // Skip online / virtual rooms
            let ru = r.to_uppercase();
            if ru.contains("ONLINE")
                || ru.starts_with("ONL")
                || ru.starts_with("ONLM")
                || ru.contains("VIRTUAL")
            {
                continue;
            }

            all_unique_rooms.insert(r.clone());

            let day_matches = c
                .day
                .as_deref()
                .map(|d| d.eq_ignore_ascii_case(target_day_code))
                .unwrap_or(false);
            if !day_matches {
                continue;
            }

            let start_min =
                parse_time_to_minutes(c.time_from_iso.as_deref(), c.time_from.as_deref());
            let end_min = parse_time_to_minutes(c.time_to_iso.as_deref(), c.time_to.as_deref());

            if let (Some(s), Some(e)) = (start_min, end_min) {
                let module = c
                    .module_name
                    .clone()
                    .or_else(|| c.modid.clone())
                    .unwrap_or_else(|| "Class".into());
                let lecturer = c.lecturer.clone().unwrap_or_else(|| "TBA".into());

                rooms_map.entry(r).or_default().push(RoomDayClass {
                    start_min: s,
                    end_min: e,
                    module,
                    lecturer,
                });
            }
        }

        let mut results = Vec::new();

        for room in all_unique_rooms {
            if !self.block_filter.matches(&room) {
                continue;
            }
            if !room_search_matches(&room, &self.room_search) {
                continue;
            }

            let mut classes = rooms_map.remove(&room).unwrap_or_default();
            classes.sort_by_key(|c| (c.start_min, c.end_min));

            // Dedupe identical slots (same start/end/module)
            let mut deduped: Vec<RoomDayClass> = Vec::new();
            for c in classes {
                if let Some(last) = deduped.last() {
                    if last.start_min == c.start_min
                        && last.end_min == c.end_min
                        && last.module == c.module
                    {
                        continue;
                    }
                }
                deduped.push(c);
            }
            let classes = deduped;

            let status = if classes.is_empty() {
                RoomStatus::VacantAllDay
            } else {
                let mut occupied = None;
                for c in &classes {
                    if c.start_min <= now_mins && now_mins < c.end_min {
                        occupied = Some(c.clone());
                        break;
                    }
                }

                if let Some(c) = occupied {
                    RoomStatus::OccupiedNow {
                        until_min: c.end_min,
                        current_module: c.module,
                        lecturer: c.lecturer,
                    }
                } else {
                    let next_start = classes
                        .iter()
                        .find(|c| c.start_min > now_mins)
                        .map(|c| c.start_min);
                    match next_start {
                        Some(nxt) => RoomStatus::VacantNow {
                            until_min: nxt,
                            dur_mins: nxt.saturating_sub(now_mins),
                        },
                        // No more classes today → free for the rest of the day
                        // Use a high sentinel so duration filters treat it as "long free"
                        None => RoomStatus::VacantNow {
                            until_min: 18 * 60 + 30,
                            dur_mins: (18u32 * 60 + 30).saturating_sub(now_mins),
                        },
                    }
                }
            };

            match (&self.duration_filter, &status) {
                (DurationFilter::Min1Hour, RoomStatus::VacantNow { dur_mins, .. })
                    if *dur_mins < 60 =>
                {
                    continue
                }
                (DurationFilter::Min2Hours, RoomStatus::VacantNow { dur_mins, .. })
                    if *dur_mins < 120 =>
                {
                    continue
                }
                (DurationFilter::Min3Hours, RoomStatus::VacantNow { dur_mins, .. })
                    if *dur_mins < 180 =>
                {
                    continue
                }
                // Rest of day = no more classes after now
                (DurationFilter::RestOfDay, RoomStatus::VacantNow { until_min, .. })
                    if *until_min < 18 * 60 + 30 =>
                {
                    continue
                }
                (
                    DurationFilter::Min1Hour
                    | DurationFilter::Min2Hours
                    | DurationFilter::Min3Hours
                    | DurationFilter::RestOfDay,
                    RoomStatus::OccupiedNow { .. },
                ) => continue,
                _ => {}
            }

            results.push(RoomAvailability {
                room,
                status,
                classes,
            });
        }

        // Sort: Vacant rooms with longest free duration first
        results.sort_by(|a, b| {
            let score_a = match a.status {
                RoomStatus::VacantAllDay => 10000,
                RoomStatus::VacantNow { dur_mins, .. } => dur_mins as i32 + 1000,
                RoomStatus::OccupiedNow { until_min, .. } => -(until_min as i32),
            };
            let score_b = match b.status {
                RoomStatus::VacantAllDay => 10000,
                RoomStatus::VacantNow { dur_mins, .. } => dur_mins as i32 + 1000,
                RoomStatus::OccupiedNow { until_min, .. } => -(until_min as i32),
            };
            score_b.cmp(&score_a).then_with(|| a.room.cmp(&b.room))
        });

        results
    }
}

fn room_search_matches(room: &str, query: &str) -> bool {
    let trimmed = query.trim();
    if trimmed.is_empty() {
        return true;
    }
    let raw_room = room.to_uppercase();
    let raw_query = trimmed.to_uppercase();

    // 1. Direct substring match
    if raw_room.contains(&raw_query) {
        return true;
    }

    // 2. Normalized alphanumeric match (ignores hyphens, spaces, symbols)
    let norm_room: String = room
        .chars()
        .filter(|c| c.is_alphanumeric())
        .collect::<String>()
        .to_uppercase();
    let norm_query: String = trimmed
        .chars()
        .filter(|c| c.is_alphanumeric())
        .collect::<String>()
        .to_uppercase();
    if !norm_query.is_empty() && norm_room.contains(&norm_query) {
        return true;
    }

    // 3. Term-by-term match (e.g. "E 5 1" or "E-05-01")
    let terms: Vec<&str> = trimmed
        .split(|c: char| !c.is_alphanumeric())
        .filter(|t| !t.is_empty())
        .collect();
    if !terms.is_empty() {
        let all_terms_match = terms.iter().all(|term| {
            let term_up = term.to_uppercase();
            if raw_room.contains(&term_up) {
                true
            } else if let Ok(num) = term.parse::<u32>() {
                let padded = format!("{:02}", num);
                let unpadded = format!("{}", num);
                raw_room.contains(&padded) || raw_room.contains(&unpadded)
            } else {
                false
            }
        });
        if all_terms_match {
            return true;
        }
    }

    false
}

fn iso_time_slice(s: &str) -> Option<&str> {
    let slice = s.get(11..16)?;
    let bytes = slice.as_bytes();
    if bytes.len() == 5
        && bytes[0].is_ascii_digit()
        && bytes[1].is_ascii_digit()
        && bytes[2] == b':'
        && bytes[3].is_ascii_digit()
        && bytes[4].is_ascii_digit()
    {
        Some(slice)
    } else {
        None
    }
}

fn parse_time_to_minutes(iso: Option<&str>, plain: Option<&str>) -> Option<u32> {
    if let Some(s) = iso {
        let time = iso_time_slice(s)?;
        let h: u32 = time[0..2].parse().ok()?;
        let m: u32 = time[3..5].parse().ok()?;
        return Some(h * 60 + m);
    }
    if let Some(p) = plain {
        let parts: Vec<&str> = p.split_whitespace().collect();
        if parts.len() == 2 {
            let time_parts: Vec<&str> = parts[0].split(':').collect();
            if time_parts.len() == 2 {
                let mut h: u32 = time_parts[0].parse().ok()?;
                let m: u32 = time_parts[1].parse().ok()?;
                let is_pm = parts
                    .get(1)
                    .map(|s| s.eq_ignore_ascii_case("PM"))
                    .unwrap_or(false);
                if is_pm && h < 12 {
                    h += 12;
                } else if !is_pm && h == 12 {
                    h = 0;
                }
                return Some(h * 60 + m);
            }
        }
    }
    None
}

fn week_offset_for_date(target: NaiveDate, today: NaiveDate) -> i64 {
    let days_from_mon = today.weekday().num_days_from_monday() as i64;
    let this_mon = today - Duration::days(days_from_mon);
    (target - this_mon).num_days().div_euclid(7)
}

fn next_classroom_day(current: Option<Weekday>) -> Option<Weekday> {
    match current {
        None => Some(Weekday::Mon),
        Some(Weekday::Mon) => Some(Weekday::Tue),
        Some(Weekday::Tue) => Some(Weekday::Wed),
        Some(Weekday::Wed) => Some(Weekday::Thu),
        Some(Weekday::Thu) => Some(Weekday::Fri),
        Some(Weekday::Fri) => Some(Weekday::Sat),
        Some(Weekday::Sat) => Some(Weekday::Sun),
        Some(Weekday::Sun) => None,
    }
}

fn exam_date_label<'a>(since: Option<&'a str>, end_date: Option<&'a str>) -> &'a str {
    since
        .and_then(|s| s.get(..10))
        .or_else(|| end_date.filter(|s| !s.is_empty()))
        .unwrap_or("TBA")
}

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
        let client = reqwest::blocking::Client::builder()
            .timeout(StdDuration::from_secs(15))
            .danger_accept_invalid_certs(true)
            .build()
            .unwrap_or_else(|_| reqwest::blocking::Client::new());

        while let Ok(req) = req_rx.recv() {
            match req {
                WorkerRequest::FetchProfile { tp, save } => {
                    match fetch_profile_sync(&client, &tp) {
                        Ok((intakes, group)) => {
                            let selected = intakes.last().cloned().unwrap_or_default();
                            let _ = res_tx.send(WorkerResponse::ProfileLoaded {
                                tp,
                                intakes,
                                selected_intake: selected,
                                group,
                                save,
                            });
                        }
                        Err(e) => {
                            let _ =
                                res_tx.send(WorkerResponse::Error(format!("Profile error: {e}")));
                        }
                    }
                }
                WorkerRequest::FetchTimetable {
                    intake,
                    group,
                    week,
                } => match fetch_timetable_sync(&client, &intake, &group, &week) {
                    Ok(classes) => {
                        let _ = res_tx.send(WorkerResponse::TimetableLoaded {
                            intake,
                            group,
                            week,
                            classes,
                        });
                    }
                    Err(e) => {
                        let _ = res_tx.send(WorkerResponse::Error(format!("Timetable error: {e}")));
                    }
                },
                WorkerRequest::FetchExams { intake } => match fetch_exams_sync(&client, &intake) {
                    Ok(exams) => {
                        let _ = res_tx.send(WorkerResponse::ExamsLoaded { intake, exams });
                    }
                    Err(e) => {
                        let _ = res_tx.send(WorkerResponse::Error(format!("Exam error: {e}")));
                    }
                },
                WorkerRequest::FetchWeekTimetable { force_refresh } => {
                    match fetch_weekntimetable_sync(&client, force_refresh) {
                        Ok(list) => {
                            let _ = res_tx.send(WorkerResponse::WeekTimetableLoaded(list));
                        }
                        Err(e) => {
                            let _ = res_tx.send(WorkerResponse::Error(format!(
                                "Classroom schedule error: {e}"
                            )));
                        }
                    }
                }
                WorkerRequest::QuickLookup { query } => {
                    if query.to_uppercase().starts_with("TP") {
                        match fetch_profile_sync(&client, &query) {
                            Ok((intakes, group)) => {
                                let intake = intakes.last().cloned().unwrap_or_default();
                                let _ = res_tx.send(WorkerResponse::QuickLookupProfile {
                                    tp: query,
                                    intake,
                                    group,
                                });
                            }
                            Err(e) => {
                                let _ = res_tx
                                    .send(WorkerResponse::Error(format!("Lookup error: {e}")));
                            }
                        }
                    } else {
                        let intake = query.to_uppercase();
                        match fetch_exams_sync(&client, &intake) {
                            Ok(exams) => {
                                let _ =
                                    res_tx.send(WorkerResponse::QuickLookupExams { intake, exams });
                            }
                            Err(e) => {
                                let _ = res_tx
                                    .send(WorkerResponse::Error(format!("Lookup error: {e}")));
                            }
                        }
                    }
                }
            }
        }
    });
}

fn fetch_profile_sync(
    client: &reqwest::blocking::Client,
    tp: &str,
) -> Result<(Vec<String>, String)> {
    let url = format!(
        "https://s3-ap-southeast-1.amazonaws.com/apspace-user-settings-sync/{}",
        tp.to_lowercase()
    );
    let res = client
        .get(&url)
        .header("Origin", "https://apspace.apu.edu.my")
        .header("Referer", "https://apspace.apu.edu.my/")
        .send()?;

    let data: ProfileResponse = res.json()?;
    let intakes = data.intake_history.map(|h| h.data).unwrap_or_default();
    let group = data
        .intake_group
        .and_then(|g| g.data)
        .unwrap_or_else(|| "G1".into());

    if intakes.is_empty() {
        anyhow::bail!("No intake history found for {tp}");
    }
    Ok((intakes, group))
}

fn fetch_timetable_sync(
    client: &reqwest::blocking::Client,
    intake: &str,
    group: &str,
    week: &str,
) -> Result<Vec<ClassRow>> {
    let url = format!(
        "https://api.apiit.edu.my/timetable-print/index.php?Week={}&Intake={}&Intake_Group={}&print_request=print_tt",
        week, intake, group
    );
    let html = client
        .get(&url)
        .header("Referer", "https://apspace.apu.edu.my/")
        .send()?
        .text()?;

    Ok(parse_timetable_html(&html))
}

fn parse_timetable_html(html: &str) -> Vec<ClassRow> {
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
                    for c in raw.chars() {
                        match c {
                            '<' => in_tag = true,
                            '>' => in_tag = false,
                            _ if !in_tag => clean.push(c),
                            _ => {}
                        }
                    }
                    let cleaned = clean
                        .replace("&amp;", "&")
                        .replace("&nbsp;", " ")
                        .replace('\n', " ")
                        .trim()
                        .to_string();

                    cells.push(cleaned);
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
                "Mon".into()
            } else if date_raw.contains("Tue") {
                "Tue".into()
            } else if date_raw.contains("Wed") {
                "Wed".into()
            } else if date_raw.contains("Thu") {
                "Thu".into()
            } else if date_raw.contains("Fri") {
                "Fri".into()
            } else if date_raw.contains("Sat") {
                "Sat".into()
            } else if date_raw.contains("Sun") {
                "Sun".into()
            } else {
                "???".into()
            };

            rows.push(ClassRow {
                date: cells[0].clone(),
                time: cells[1].clone(),
                room: cells[2].clone(),
                loc: cells[3].clone(),
                module: cells[4].clone(),
                lecturer: cells[5].clone(),
                weekday,
            });
        }
    }

    rows
}

fn fetch_exams_sync(client: &reqwest::blocking::Client, intake: &str) -> Result<Vec<Exam>> {
    let url = format!("https://api.apiit.edu.my/examination/{}", intake);
    let mut exams: Vec<Exam> = client
        .get(&url)
        .header("Accept", "application/json")
        .header("Origin", "https://apspace.apu.edu.my")
        .header("Referer", "https://apspace.apu.edu.my/")
        .send()?
        .json()?;

    exams.sort_by(|a, b| {
        let a_date = a.since.as_ref().or(a.end_date.as_ref());
        let b_date = b.since.as_ref().or(b.end_date.as_ref());
        a_date.cmp(&b_date)
    });

    Ok(exams)
}

fn fetch_weekntimetable_sync(
    client: &reqwest::blocking::Client,
    force_refresh: bool,
) -> Result<Vec<ScheduledClass>> {
    // Disk cache (valid for current calendar week)
    let cache_dir = dirs::cache_dir()
        .unwrap_or_else(|| PathBuf::from("."))
        .join("apu-tui");
    let _ = fs::create_dir_all(&cache_dir);

    let today = Local::now().date_naive();
    let days_from_mon = today.weekday().num_days_from_monday() as i64;
    let week_mon = (today - Duration::days(days_from_mon))
        .format("%Y-%m-%d")
        .to_string();
    let cache_path = cache_dir.join(format!("weektimetable-{week_mon}.json"));

    // Clean up old cache files from previous weeks
    if let Ok(entries) = fs::read_dir(&cache_dir) {
        for entry in entries.flatten() {
            let path = entry.path();
            if let Some(filename) = path.file_name().and_then(|n| n.to_str()) {
                if filename.starts_with("weektimetable-") && filename.ends_with(".json") {
                    let current_filename = format!("weektimetable-{week_mon}.json");
                    if filename != current_filename {
                        let _ = fs::remove_file(&path);
                    }
                }
            }
        }
    }

    if !force_refresh && cache_path.exists() {
        if let Ok(text) = fs::read_to_string(&cache_path) {
            if let Ok(list) = serde_json::from_str::<Vec<ScheduledClass>>(&text) {
                if !list.is_empty() {
                    return Ok(list);
                }
            }
        }
    }

    let urls = [
        "https://s3-ap-southeast-1.amazonaws.com/open-ws/weektimetable",
        "https://s3-ap-southeast-1.amazonaws.com/open-ws/weekntimetable",
    ];

    let mut last_err = String::new();

    for url in urls {
        let res = client
            .get(url)
            .header("Referer", "https://apspace.apu.edu.my/")
            .header("Origin", "https://apspace.apu.edu.my")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/153.0.0.0 Safari/537.36")
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Encoding", "gzip, deflate")
            .header("x-refresh", "")
            .send();

        match res {
            Ok(resp) => {
                let status = resp.status();
                if !status.is_success() {
                    last_err = format!("HTTP {status} from {url}");
                    continue;
                }

                let bytes = resp.bytes()?;
                // Try gzip first, then plain
                let text = {
                    use std::io::Read;
                    let mut decoder = flate2::read::GzDecoder::new(&bytes[..]);
                    let mut decompressed = String::new();
                    if decoder.read_to_string(&mut decompressed).is_ok()
                        && decompressed.trim_start().starts_with('[')
                    {
                        decompressed
                    } else {
                        String::from_utf8_lossy(&bytes).into_owned()
                    }
                };

                if text.trim_start().starts_with('<') {
                    last_err = format!(
                        "S3 returned XML: {}",
                        text.chars().take(80).collect::<String>()
                    );
                    continue;
                }

                let list: Vec<ScheduledClass> = match serde_json::from_str(&text) {
                    Ok(l) => l,
                    Err(e) => {
                        // fallback: parse as Value array then convert
                        match serde_json::from_str::<Vec<serde_json::Value>>(&text) {
                            Ok(raw) => raw
                                .into_iter()
                                .filter_map(|v| serde_json::from_value(v).ok())
                                .collect(),
                            Err(_) => {
                                last_err = format!("JSON parse error: {e}");
                                continue;
                            }
                        }
                    }
                };

                if !list.is_empty() {
                    // write cache
                    if let Ok(pretty) = serde_json::to_string(&list) {
                        let _ = fs::write(&cache_path, pretty);
                    }
                    return Ok(list);
                }
                last_err = "empty list".into();
            }
            Err(e) => {
                last_err = e.to_string();
            }
        }
    }

    anyhow::bail!("{last_err}")
}

// ==============================================================================
// UI Rendering
// ==============================================================================

fn ui(f: &mut Frame, app: &mut App) {
    let chunks = Layout::default()
        .direction(Direction::Vertical)
        .constraints([
            Constraint::Length(3), // Top Tabs
            Constraint::Min(0),    // Main Workspace
            Constraint::Length(3), // Bottom Status/Footer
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
    }

    // 3. Footer
    draw_footer(f, app, chunks[2]);

    // 4. Modal Overlays
    if app.input_prompt.is_some() {
        draw_input_modal(f, app);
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

    let today = Local::now().date_naive();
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

    let today = Local::now().date_naive();
    let today_ymd = today.format("%Y-%m-%d").to_string();

    let rows: Vec<Row> = app
        .exams
        .iter()
        .map(|e| {
            let exam_date = exam_date_label(e.since.as_deref(), e.end_date.as_deref());
            let time_range = exam_time_label(e.since.as_deref(), e.until.as_deref());

            let (status_text, style) = if exam_date < today_ymd.as_str() {
                ("[DONE]", Style::default().fg(Color::DarkGray))
            } else if exam_date == today_ymd.as_str() {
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
                exam_date.to_string(),
                time_range,
                e.module.clone().unwrap_or_else(|| "N/A".into()),
                e.subject.clone().unwrap_or_else(|| "N/A".into()),
                e.venue.clone().unwrap_or_else(|| "TBA".into()),
                e.result_date.clone().unwrap_or_else(|| "TBA".into()),
            ])
            .style(style)
        })
        .collect();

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

    let rooms = app.calculate_room_availabilities();

    // 1. Controls Filter Header
    let day_name = match app.classroom_day {
        None => format!("{:?} (Today)", Local::now().weekday()),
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
    };

    timeline_lines.push(Line::from(vec![
        Span::styled("Status: ", Style::default().fg(Color::DarkGray)),
        current_status_desc,
    ]));
    timeline_lines.push(Line::from(
        "─".repeat(area.width.saturating_sub(4) as usize),
    ));

    if room.classes.is_empty() {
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
    };

    let status_line = Line::from(vec![
        Span::styled(
            format!(" {} ", spinner),
            if app.loading {
                Style::default()
                    .fg(Color::Yellow)
                    .add_modifier(Modifier::BOLD)
            } else {
                Style::default().fg(Color::Green)
            },
        ),
        Span::styled(&app.status, Style::default().fg(Color::White)),
        Span::raw("  |  "),
        Span::styled(key_hints, Style::default().fg(Color::DarkGray)),
    ]);

    let p = Paragraph::new(status_line).block(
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
            app.pending_requests = app.pending_requests.saturating_sub(1);
            app.loading = app.pending_requests > 0;
            match res {
                WorkerResponse::ProfileLoaded {
                    tp,
                    intakes,
                    selected_intake,
                    group,
                    save,
                } => {
                    app.lookup = None;
                    app.config.tp = tp.clone();
                    app.config.intake = selected_intake.clone();
                    app.config.group = group;
                    app.config.available_intakes = intakes;
                    if save {
                        app.config.save();
                    }
                    app.status = format!("Loaded profile for {tp} ({})", app.config.intake);
                    app.sync_intake_selection();
                    app.load_current_timetable();
                    app.load_current_exams();
                }
                WorkerResponse::TimetableLoaded {
                    intake,
                    group,
                    week,
                    classes,
                } => {
                    app.status = format!("Loaded {} classes for week {}", classes.len(), week);
                    app.classes_cache.insert(
                        TimetableKey {
                            intake,
                            group,
                            week,
                        },
                        classes.clone(),
                    );
                    app.classes = classes;
                    app.timetable_table_state.select(if app.classes.is_empty() {
                        None
                    } else {
                        Some(0)
                    });
                }
                WorkerResponse::ExamsLoaded { intake, exams } => {
                    app.status = format!("Loaded {} exams for {}", exams.len(), intake);
                    app.exams = exams;
                    app.exams_table_state
                        .select(if app.exams.is_empty() { None } else { Some(0) });
                }
                WorkerResponse::WeekTimetableLoaded(list) => {
                    app.status = format!(
                        "Classroom schedule loaded: {} total classes across campus",
                        list.len()
                    );
                    app.all_scheduled_classes = list;
                    app.room_table_state.select(Some(0));
                }
                WorkerResponse::QuickLookupProfile {
                    tp, intake, group, ..
                } => {
                    app.status = format!("Lookup complete for {tp}: Intake {intake}");
                    app.lookup = Some(LookupIdentity {
                        tp: Some(tp),
                        intake: intake.clone(),
                        group,
                    });
                    app.tab = Tab::Timetable;
                    app.load_current_timetable();
                    app.load_current_exams();
                }
                WorkerResponse::QuickLookupExams { intake, exams } => {
                    app.status =
                        format!("Lookup complete for intake {intake}: {} exams", exams.len());
                    app.lookup = Some(LookupIdentity {
                        tp: None,
                        intake,
                        group: String::new(),
                    });
                    app.exams = exams;
                    app.exams_table_state
                        .select(if app.exams.is_empty() { None } else { Some(0) });
                    app.tab = Tab::Exams;
                }
                WorkerResponse::Error(err) => {
                    app.status = format!("⚠ {err}");
                }
            }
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
                                app.lookup = None;
                                app.status = format!("Syncing profile for {}...", val);
                                app.dispatch(WorkerRequest::FetchProfile {
                                    tp: val,
                                    save: true,
                                });
                            }
                        }
                        InputCallback::QuickLookup => {
                            if !val.is_empty() {
                                app.status = format!("Looking up {}...", val);
                                app.dispatch(WorkerRequest::QuickLookup { query: val });
                            }
                        }
                        InputCallback::ManualDate => {
                            if let Ok(target) = NaiveDate::parse_from_str(&val, "%Y-%m-%d") {
                                let today = Local::now().date_naive();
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
            let next_idx = (app.tab as usize + 1) % 5;
            app.tab = Tab::from_index(next_idx);
            if app.tab == Tab::ClassroomFinder && app.all_scheduled_classes.is_empty() {
                app.load_week_timetable(false);
            }
            return Ok(());
        }
        KeyCode::BackTab => {
            let prev_idx = if app.tab as usize == 0 {
                4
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
                let len = app.calculate_room_availabilities().len();
                if len > 0 {
                    let i = app.room_table_state.selected().unwrap_or(0);
                    app.room_table_state.select(Some((i + 1) % len));
                }
            }
            KeyCode::Up | KeyCode::Char('k') => {
                let len = app.calculate_room_availabilities().len();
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
                        app.config.intake = intake.clone();
                        app.config.save();
                        app.status = format!("Active intake switched to {intake}");
                        app.load_current_timetable();
                        app.load_current_exams();
                    }
                }
            }
            _ => {}
        },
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
    fn week_offset_for_date_floors_instead_of_truncating_toward_zero() {
        let today = date(2026, 11, 23);
        assert_eq!(week_offset_for_date(date(2026, 11, 22), today), -1);
        assert_eq!(week_offset_for_date(date(2026, 11, 25), today), 0);
        assert_eq!(week_offset_for_date(date(2026, 11, 30), today), 1);
    }

    #[test]
    fn lookup_identity_overrides_profile_identity_for_data_views() {
        let (tx, _rx) = mpsc::channel();
        let mut app = App::new(tx);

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

        let rows = parse_timetable_html(html);

        assert_eq!(rows.len(), 1);
        assert_eq!(rows[0].room, "E-05-01");
        assert_eq!(rows[0].lecturer, "Ali & Abu");
        assert_eq!(rows[0].weekday, "Mon");
    }
}
