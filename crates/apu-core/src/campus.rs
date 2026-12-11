//! Room-availability index over the parsed campus schedule.

use apu_core::portal::ScheduledClass;
use chrono::Weekday;
use std::{collections::HashMap, error::Error, fmt};

/// Minute-of-day range of a class within a single day.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Interval {
    pub start_minute: u32,
    pub end_minute: u32,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum TimeParseError {
    InvalidStart,
    InvalidEnd,
    Reversed,
}

impl fmt::Display for TimeParseError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::InvalidStart => formatter.write_str("invalid start time"),
            Self::InvalidEnd => formatter.write_str("invalid end time"),
            Self::Reversed => formatter.write_str("start time must be before end time"),
        }
    }
}

impl Error for TimeParseError {}

pub fn parse_interval(
    start_iso: Option<&str>,
    start_plain: Option<&str>,
    end_iso: Option<&str>,
    end_plain: Option<&str>,
) -> std::result::Result<Interval, TimeParseError> {
    let start_minute =
        parse_time_to_minutes(start_iso, start_plain).ok_or(TimeParseError::InvalidStart)?;
    let end_minute = parse_time_to_minutes(end_iso, end_plain).ok_or(TimeParseError::InvalidEnd)?;
    if start_minute >= end_minute {
        return Err(TimeParseError::Reversed);
    }
    Ok(Interval {
        start_minute,
        end_minute,
    })
}

pub fn iso_time_slice(value: &str) -> Option<&str> {
    let slice = value.get(11..16)?;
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

pub fn parse_time_to_minutes(iso: Option<&str>, plain: Option<&str>) -> Option<u32> {
    if let Some(time) = iso.and_then(iso_time_slice) {
        if let Some(minutes) = parse_hh_mm(time) {
            return Some(minutes);
        }
    }
    plain.and_then(parse_plain_time)
}

fn parse_hh_mm(value: &str) -> Option<u32> {
    let hour: u32 = value.get(0..2)?.parse().ok()?;
    let minute: u32 = value.get(3..5)?.parse().ok()?;
    validate_time(hour, minute)
}

fn parse_plain_time(value: &str) -> Option<u32> {
    let mut parts = value.split_whitespace();
    let time = parts.next()?;
    let period = parts.next()?;
    if parts.next().is_some() {
        return None;
    }
    let mut time_parts = time.split(':');
    let mut hour: u32 = time_parts.next()?.parse().ok()?;
    let minute: u32 = time_parts.next()?.parse().ok()?;
    if time_parts.next().is_some() {
        return None;
    }
    let is_pm = period.eq_ignore_ascii_case("PM");
    let is_am = period.eq_ignore_ascii_case("AM");
    if !is_pm && !is_am {
        return None;
    }
    if is_pm && hour < 12 {
        hour += 12;
    } else if is_am && hour == 12 {
        hour = 0;
    }
    validate_time(hour, minute)
}

fn validate_time(hour: u32, minute: u32) -> Option<u32> {
    if hour < 24 && minute < 60 {
        Some(hour * 60 + minute)
    } else {
        None
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RoomDayClass {
    pub start_min: u32,
    pub end_min: u32,
    pub module: String,
    pub lecturer: String,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum RoomStatus {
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
    Unknown,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct RoomAvailability {
    pub room: String,
    pub status: RoomStatus,
    pub classes: Vec<RoomDayClass>,
}

/// Filters room names by campus block or area.
#[derive(PartialEq, Eq, Clone, Copy, Debug, Hash)]
pub enum BlockFilter {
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
    pub fn name(&self) -> &'static str {
        match self {
            Self::All => "All Blocks",
            Self::BlockA => "Block A",
            Self::BlockB => "Block B",
            Self::BlockC => "Block C",
            Self::BlockD => "Block D",
            Self::BlockE => "Block E",
            Self::Spine => "Spine",
            Self::Auditorium => "Auditoriums",
            Self::Labs => "Labs & Studios",
        }
    }

    pub fn next(&self) -> Self {
        match self {
            Self::All => Self::BlockA,
            Self::BlockA => Self::BlockB,
            Self::BlockB => Self::BlockC,
            Self::BlockC => Self::BlockD,
            Self::BlockD => Self::BlockE,
            Self::BlockE => Self::Spine,
            Self::Spine => Self::Auditorium,
            Self::Auditorium => Self::Labs,
            Self::Labs => Self::All,
        }
    }

    pub fn matches(&self, room: &str) -> bool {
        let room = room.to_uppercase();
        match self {
            Self::All => true,
            Self::BlockA => room.starts_with("A-"),
            Self::BlockB => room.starts_with("B-"),
            Self::BlockC => room.starts_with("C-"),
            Self::BlockD => room.starts_with("D-"),
            Self::BlockE => room.starts_with("E-"),
            Self::Spine => room.contains("SPINE") || room.starts_with("S-"),
            Self::Auditorium => room.contains("AUDITORIUM") || room.starts_with("AUD"),
            Self::Labs => {
                room.contains("LAB") || room.contains("WORKSHOP") || room.contains("STUDIO")
            }
        }
    }
}

/// Filters rooms by how long they remain free.
#[derive(PartialEq, Eq, Clone, Copy, Debug, Hash)]
pub enum DurationFilter {
    All,
    Min1Hour,
    Min2Hours,
    Min3Hours,
    RestOfDay,
}

impl DurationFilter {
    pub fn name(&self) -> &'static str {
        match self {
            Self::All => "Any Duration",
            Self::Min1Hour => "≥ 1 Hour Free",
            Self::Min2Hours => "≥ 2 Hours Free",
            Self::Min3Hours => "≥ 3 Hours Free",
            Self::RestOfDay => "Free Rest of Day",
        }
    }

    pub fn next(&self) -> Self {
        match self {
            Self::All => Self::Min1Hour,
            Self::Min1Hour => Self::Min2Hours,
            Self::Min2Hours => Self::Min3Hours,
            Self::Min3Hours => Self::RestOfDay,
            Self::RestOfDay => Self::All,
        }
    }
}

pub fn room_search_matches(room: &str, query: &str) -> bool {
    let trimmed = query.trim();
    if trimmed.is_empty() {
        return true;
    }
    let raw_room = room.to_uppercase();
    let raw_query = trimmed.to_uppercase();
    if raw_room.contains(&raw_query) {
        return true;
    }

    let normalized_room: String = room
        .chars()
        .filter(|character| character.is_alphanumeric())
        .collect::<String>()
        .to_uppercase();
    let normalized_query: String = trimmed
        .chars()
        .filter(|character| character.is_alphanumeric())
        .collect::<String>()
        .to_uppercase();
    if !normalized_query.is_empty() && normalized_room.contains(&normalized_query) {
        return true;
    }

    let terms: Vec<&str> = trimmed
        .split(|character: char| !character.is_alphanumeric())
        .filter(|term| !term.is_empty())
        .collect();
    !terms.is_empty()
        && terms.iter().all(|term| {
            let term = term.to_uppercase();
            if raw_room.contains(&term) {
                true
            } else if let Ok(number) = term.parse::<u32>() {
                raw_room.contains(&format!("{number:02}")) || raw_room.contains(&number.to_string())
            } else {
                false
            }
        })
}

pub fn next_classroom_day(current: Option<Weekday>) -> Option<Weekday> {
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

#[derive(Clone, Debug)]
struct DaySchedule {
    classes: Vec<RoomDayClass>,
    malformed: bool,
}

#[derive(Clone, Debug, Default)]
struct RoomSchedule {
    days: HashMap<Weekday, DaySchedule>,
}

#[derive(Clone, Debug, PartialEq, Eq, Hash)]
struct AvailabilityKey {
    day: Weekday,
    now_minute: u32,
    block: BlockFilter,
    duration: DurationFilter,
    query: String,
}

/// Indexes scheduled classes by room and day for availability queries.
pub struct CampusIndex {
    rooms: HashMap<String, RoomSchedule>,
    cache_key: Option<AvailabilityKey>,
    cached: Vec<RoomAvailability>,
    recomputations: usize,
}

impl CampusIndex {
    pub fn build(records: &[ScheduledClass]) -> Self {
        let mut rooms: HashMap<String, RoomSchedule> = HashMap::new();
        for record in records {
            let Some(room) = record
                .room
                .as_deref()
                .map(str::trim)
                .filter(|room| !room.is_empty())
            else {
                continue;
            };
            if is_online_room(room) {
                continue;
            }
            let Some(day) = record.day.as_deref().and_then(parse_weekday) else {
                continue;
            };
            let schedule = rooms.entry(room.to_owned()).or_default();
            let day_schedule = schedule.days.entry(day).or_insert_with(|| DaySchedule {
                classes: Vec::new(),
                malformed: false,
            });
            match parse_interval(
                record.time_from_iso.as_deref(),
                record.time_from.as_deref(),
                record.time_to_iso.as_deref(),
                record.time_to.as_deref(),
            ) {
                Ok(interval) => day_schedule.classes.push(RoomDayClass {
                    start_min: interval.start_minute,
                    end_min: interval.end_minute,
                    module: record
                        .module_name
                        .clone()
                        .or_else(|| record.modid.clone())
                        .unwrap_or_else(|| "Class".into()),
                    lecturer: record.lecturer.clone().unwrap_or_else(|| "TBA".into()),
                }),
                Err(_) => day_schedule.malformed = true,
            }
        }
        for schedule in rooms.values_mut() {
            for day_schedule in schedule.days.values_mut() {
                day_schedule
                    .classes
                    .sort_by_key(|class| (class.start_min, class.end_min));
                day_schedule.classes.dedup_by(|left, right| {
                    left.start_min == right.start_min
                        && left.end_min == right.end_min
                        && left.module == right.module
                });
            }
        }
        Self {
            rooms,
            cache_key: None,
            cached: Vec::new(),
            recomputations: 0,
        }
    }

    pub fn availabilities(
        &mut self,
        day: Weekday,
        now_minute: u32,
        block: BlockFilter,
        duration: DurationFilter,
        query: &str,
    ) -> Vec<RoomAvailability> {
        let key = AvailabilityKey {
            day,
            now_minute,
            block,
            duration,
            query: query.to_owned(),
        };
        if self.cache_key.as_ref() == Some(&key) {
            return self.cached.clone();
        }

        let mut results = Vec::new();
        for (room, schedule) in &self.rooms {
            if !block.matches(room) || !room_search_matches(room, query) {
                continue;
            }
            let day_schedule = schedule.days.get(&day);
            let classes = day_schedule
                .map(|schedule| schedule.classes.clone())
                .unwrap_or_default();
            let malformed = day_schedule
                .map(|schedule| schedule.malformed)
                .unwrap_or(false);
            let status = if malformed {
                RoomStatus::Unknown
            } else if classes.is_empty() {
                RoomStatus::VacantAllDay
            } else {
                occupancy_status(&classes, now_minute)
            };
            if !duration.matches(&status) {
                continue;
            }
            results.push(RoomAvailability {
                room: room.clone(),
                status,
                classes,
            });
        }
        results.sort_by(|left, right| {
            status_score(&right.status)
                .cmp(&status_score(&left.status))
                .then_with(|| left.room.cmp(&right.room))
        });
        self.recomputations += 1;
        self.cache_key = Some(key);
        self.cached = results.clone();
        results
    }

    #[cfg(test)]
    pub fn recomputations(&self) -> usize {
        self.recomputations
    }
}

impl DurationFilter {
    fn matches(&self, status: &RoomStatus) -> bool {
        match (self, status) {
            (Self::All, _) => true,
            (Self::Min1Hour, RoomStatus::VacantNow { dur_mins, .. }) => *dur_mins >= 60,
            (Self::Min2Hours, RoomStatus::VacantNow { dur_mins, .. }) => *dur_mins >= 120,
            (Self::Min3Hours, RoomStatus::VacantNow { dur_mins, .. }) => *dur_mins >= 180,
            (Self::RestOfDay, RoomStatus::VacantNow { until_min, .. }) => {
                *until_min >= 18 * 60 + 30
            }
            _ => false,
        }
    }
}

fn occupancy_status(classes: &[RoomDayClass], now_minute: u32) -> RoomStatus {
    if let Some(class) = classes
        .iter()
        .find(|class| class.start_min <= now_minute && now_minute < class.end_min)
    {
        return RoomStatus::OccupiedNow {
            until_min: class.end_min,
            current_module: class.module.clone(),
            lecturer: class.lecturer.clone(),
        };
    }
    let until_minute = classes
        .iter()
        .find(|class| class.start_min > now_minute)
        .map(|class| class.start_min)
        .unwrap_or(18 * 60 + 30);
    RoomStatus::VacantNow {
        until_min: until_minute,
        dur_mins: until_minute.saturating_sub(now_minute),
    }
}

fn status_score(status: &RoomStatus) -> i32 {
    match status {
        RoomStatus::VacantAllDay => 10_000,
        RoomStatus::VacantNow { dur_mins, .. } => *dur_mins as i32 + 1_000,
        RoomStatus::OccupiedNow { until_min, .. } => -(*until_min as i32),
        RoomStatus::Unknown => -2_000,
    }
}

fn is_online_room(room: &str) -> bool {
    let room = room.to_uppercase();
    room.contains("ONLINE") || room.starts_with("ONL") || room.contains("VIRTUAL")
}

pub(crate) fn parse_weekday(value: &str) -> Option<Weekday> {
    match value.to_ascii_uppercase().as_str() {
        "MON" => Some(Weekday::Mon),
        "TUE" => Some(Weekday::Tue),
        "WED" => Some(Weekday::Wed),
        "THU" => Some(Weekday::Thu),
        "FRI" => Some(Weekday::Fri),
        "SAT" => Some(Weekday::Sat),
        "SUN" => Some(Weekday::Sun),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::{parse_interval, BlockFilter, CampusIndex, DurationFilter, RoomStatus};
    use apu_core::portal::ScheduledClass;
    use chrono::Weekday;

    fn scheduled(
        room: &str,
        day: &str,
        from_iso: Option<&str>,
        from_plain: Option<&str>,
        to_iso: Option<&str>,
        to_plain: Option<&str>,
    ) -> ScheduledClass {
        ScheduledClass {
            intake: None,
            modid: Some("TEST".into()),
            module_name: Some("Test Module".into()),
            day: Some(day.into()),
            location: Some("APU CAMPUS".into()),
            room: Some(room.into()),
            lecturer: Some("Test Lecturer".into()),
            time_from: from_plain.map(str::to_owned),
            time_to: to_plain.map(str::to_owned),
            time_from_iso: from_iso.map(str::to_owned),
            time_to_iso: to_iso.map(str::to_owned),
        }
    }

    #[test]
    fn malformed_iso_falls_back_to_valid_plain_time() {
        let interval = parse_interval(Some("bad"), Some("08:30 AM"), Some("bad"), Some("10:00 AM"))
            .expect("plain time fallback");

        assert_eq!(interval.start_minute, 510);
        assert_eq!(interval.end_minute, 600);
    }

    #[test]
    fn invalid_ranges_and_reversed_intervals_are_errors() {
        assert!(parse_interval(None, Some("25:00"), None, Some("26:00")).is_err());
        assert!(parse_interval(None, Some("10:00"), None, Some("09:00")).is_err());
    }

    #[test]
    fn malformed_only_room_is_unknown_not_vacant_all_day() {
        let records = vec![scheduled(
            "E-05-01",
            "MON",
            Some("bad"),
            Some("bad"),
            Some("bad"),
            Some("bad"),
        )];
        let mut index = CampusIndex::build(&records);

        let results =
            index.availabilities(Weekday::Mon, 540, BlockFilter::All, DurationFilter::All, "");

        assert_eq!(results.len(), 1);
        assert!(matches!(results[0].status, RoomStatus::Unknown));
    }

    #[test]
    fn mixed_valid_and_malformed_records_force_unknown() {
        let records = vec![
            scheduled(
                "E-05-01",
                "MON",
                None,
                Some("08:00 AM"),
                None,
                Some("10:00 AM"),
            ),
            scheduled(
                "E-05-01",
                "MON",
                Some("bad"),
                Some("bad"),
                Some("bad"),
                Some("bad"),
            ),
        ];
        let mut index = CampusIndex::build(&records);

        let results =
            index.availabilities(Weekday::Mon, 540, BlockFilter::All, DurationFilter::All, "");

        assert_eq!(results.len(), 1);
        assert!(matches!(results[0].status, RoomStatus::Unknown));
        assert_eq!(results[0].classes.len(), 1);
    }

    #[test]
    fn identical_queries_reuse_cached_availability() {
        let records = vec![scheduled(
            "E-05-01",
            "MON",
            None,
            Some("08:00 AM"),
            None,
            Some("10:00 AM"),
        )];
        let mut index = CampusIndex::build(&records);

        index.availabilities(Weekday::Mon, 540, BlockFilter::All, DurationFilter::All, "");
        index.availabilities(Weekday::Mon, 540, BlockFilter::All, DurationFilter::All, "");

        assert_eq!(index.recomputations(), 1);
    }
}
