//! Pure daily-snapshot derivation from timetable and exam rows.

use apu_core::portal::{ClassRow, Exam};
use chrono::{DateTime, Datelike, Duration, FixedOffset, NaiveDate, NaiveTime, TimeZone};

/// Fixed UTC+8 clock used for APU-local date and time derivation.
pub struct ApuClock;

impl ApuClock {
    pub fn offset() -> FixedOffset {
        FixedOffset::east_opt(8 * 3600).expect("UTC+8 is a valid fixed offset")
    }

    pub fn now() -> DateTime<FixedOffset> {
        chrono::Utc::now().with_timezone(&Self::offset())
    }

    fn at(date: NaiveDate, time: NaiveTime) -> DateTime<FixedOffset> {
        Self::offset()
            .from_local_datetime(&date.and_time(time))
            .single()
            .expect("APU local time is unambiguous")
    }
}

/// Monday of the APU week containing `today`.
pub(crate) fn monday_of_apu_date(today: NaiveDate) -> NaiveDate {
    let days_from_monday = today.weekday().num_days_from_monday() as i64;
    today - Duration::days(days_from_monday)
}

/// A class meeting with its resolved APU-local start and end.
#[derive(Clone, Debug)]
pub struct ClassEvent {
    pub start: DateTime<FixedOffset>,
    pub end: DateTime<FixedOffset>,
    pub room: String,
    pub module: String,
    pub lecturer: String,
}

/// An exam with a resolved APU-local start and display label.
#[derive(Clone, Debug)]
pub struct ExamEvent {
    pub starts_at: DateTime<FixedOffset>,
    pub date_only: bool,
    pub time_label: String,
    pub module: String,
    pub subject: String,
    pub venue: String,
}

/// Refresh timestamps used to label timetable and exam freshness.
#[derive(Clone, Debug, Default)]
pub struct Freshness {
    pub timetable: Option<DateTime<FixedOffset>>,
    pub exams: Option<DateTime<FixedOffset>>,
}

/// Today's classes plus the next class and exam.
#[derive(Clone, Debug)]
pub struct DailySnapshot {
    pub next_class: Option<ClassEvent>,
    pub today_classes: Vec<ClassEvent>,
    pub next_exam: Option<ExamEvent>,
    pub unknown_exams: usize,
    pub timetable_age: Option<Duration>,
    pub exam_age: Option<Duration>,
}

/// Derives the daily view from timetable and exam rows.
pub fn build_daily_snapshot(
    classes: &[ClassRow],
    exams: &[Exam],
    week: NaiveDate,
    now: DateTime<FixedOffset>,
    freshness: Freshness,
) -> DailySnapshot {
    let mut class_events: Vec<ClassEvent> = classes
        .iter()
        .filter_map(|class| parse_class_event(class, week))
        .collect();
    class_events.sort_by_key(|event| event.start);

    let today = now.date_naive();
    let today_classes = class_events
        .iter()
        .filter(|event| event.start.date_naive() == today && event.end > now)
        .cloned()
        .collect();
    let next_class = class_events.iter().find(|event| event.end > now).cloned();

    let mut exam_events = Vec::new();
    let mut unknown_exams = 0;
    for exam in exams {
        match parse_exam(exam) {
            Some(event) => exam_events.push(event),
            None => unknown_exams += 1,
        }
    }
    exam_events.sort_by_key(|event| event.starts_at);
    let next_exam = exam_events
        .iter()
        .find(|event| {
            if event.date_only {
                event.starts_at.date_naive() >= today
            } else {
                event.starts_at >= now
            }
        })
        .cloned();

    DailySnapshot {
        next_class,
        today_classes,
        next_exam,
        unknown_exams,
        timetable_age: freshness
            .timetable
            .map(|refreshed_at| now.signed_duration_since(refreshed_at)),
        exam_age: freshness
            .exams
            .map(|refreshed_at| now.signed_duration_since(refreshed_at)),
    }
}

fn parse_class_event(class: &ClassRow, week: NaiveDate) -> Option<ClassEvent> {
    let date = NaiveDate::parse_from_str(&class.date, "%a, %d-%b-%Y")
        .ok()
        .or_else(|| weekday_offset(&class.weekday).map(|offset| week + Duration::days(offset)))?;
    let (start, end) = parse_class_time_range(&class.time)?;
    Some(ClassEvent {
        start: ApuClock::at(date, start),
        end: ApuClock::at(date, end),
        room: class.room.clone(),
        module: class.module.clone(),
        lecturer: class.lecturer.clone(),
    })
}

fn parse_class_time_range(value: &str) -> Option<(NaiveTime, NaiveTime)> {
    let (start, end) = value.split_once(" - ")?;
    let start = parse_clock_time(start)?;
    let end = parse_clock_time(end)?;
    (end > start).then_some((start, end))
}

fn parse_clock_time(value: &str) -> Option<NaiveTime> {
    let value = value.trim();
    NaiveTime::parse_from_str(value, "%H:%M")
        .or_else(|_| NaiveTime::parse_from_str(value, "%I:%M %p"))
        .ok()
}

fn weekday_offset(value: &str) -> Option<i64> {
    match value.to_ascii_uppercase().as_str() {
        "MON" => Some(0),
        "TUE" => Some(1),
        "WED" => Some(2),
        "THU" => Some(3),
        "FRI" => Some(4),
        "SAT" => Some(5),
        "SUN" => Some(6),
        _ => None,
    }
}

/// Maps a raw exam row to an [`ExamEvent`], or `None` if unparseable.
pub fn parse_exam(exam: &Exam) -> Option<ExamEvent> {
    let since = exam
        .since
        .as_deref()
        .and_then(|value| DateTime::parse_from_rfc3339(value).ok());
    let until = exam
        .until
        .as_deref()
        .and_then(|value| DateTime::parse_from_rfc3339(value).ok());
    let end_date = exam
        .end_date
        .as_deref()
        .and_then(|value| NaiveDate::parse_from_str(value, "%Y-%m-%d").ok());
    let starts_at = since
        .map(|value| value.with_timezone(&ApuClock::offset()))
        .or_else(|| end_date.map(|date| ApuClock::at(date, NaiveTime::MIN)))?;
    let date_only = since.is_none();
    let time_label = match (since, until) {
        (Some(start), Some(end)) => format!(
            "{} - {}",
            start.with_timezone(&ApuClock::offset()).format("%H:%M"),
            end.with_timezone(&ApuClock::offset()).format("%H:%M")
        ),
        _ => "TBA".into(),
    };
    Some(ExamEvent {
        starts_at,
        date_only,
        time_label,
        module: exam.module.clone().unwrap_or_else(|| "TBA".into()),
        subject: exam.subject.clone().unwrap_or_else(|| "TBA".into()),
        venue: exam.venue.clone().unwrap_or_else(|| "TBA".into()),
    })
}

#[cfg(test)]
mod tests {
    use super::{build_daily_snapshot, parse_exam, ApuClock, Freshness};
    use apu_core::portal::{ClassRow, Exam};
    use chrono::{FixedOffset, NaiveDate, TimeZone, Timelike};

    fn apu_time(hour: u32, minute: u32) -> chrono::DateTime<FixedOffset> {
        FixedOffset::east_opt(8 * 3600)
            .expect("UTC+8")
            .with_ymd_and_hms(2026, 11, 23, hour, minute, 0)
            .single()
            .expect("valid APU time")
    }

    fn class(date: &str, weekday: &str, time: &str, room: &str, module: &str) -> ClassRow {
        ClassRow {
            date: date.into(),
            time: time.into(),
            room: room.into(),
            loc: "APU CAMPUS".into(),
            module: module.into(),
            lecturer: "Test Lecturer".into(),
            weekday: weekday.into(),
        }
    }

    fn exam(since: Option<&str>, end_date: Option<&str>, module: &str) -> Exam {
        Exam {
            end_date: end_date.map(str::to_owned),
            since: since.map(str::to_owned),
            until: since.map(str::to_owned),
            module: Some(module.into()),
            subject: Some("Test Subject".into()),
            venue: Some("Test Venue".into()),
            result_date: None,
        }
    }

    #[test]
    fn next_class_today_exposes_start_room_and_lecturer() {
        let week = NaiveDate::from_ymd_opt(2026, 11, 23).expect("valid week");
        let now = apu_time(8, 0);
        let classes = vec![class(
            "Mon, 23-Nov-2026",
            "Mon",
            "09:00 - 10:00",
            "E-05-01",
            "TEST101",
        )];

        let snapshot = build_daily_snapshot(&classes, &[], week, now, Freshness::default());

        let next = snapshot.next_class.expect("next class");
        assert_eq!(next.start.hour(), 9);
        assert_eq!(next.room, "E-05-01");
        assert_eq!(next.lecturer, "Test Lecturer");
        assert_eq!(snapshot.today_classes.len(), 1);
    }

    #[test]
    fn tomorrow_class_is_selected_when_today_has_no_later_class() {
        let week = NaiveDate::from_ymd_opt(2026, 11, 23).expect("valid week");
        let now = apu_time(12, 0);
        let classes = vec![class(
            "Tue, 24-Nov-2026",
            "Tue",
            "08:00 - 10:00",
            "D-07-07",
            "TEST102",
        )];

        let snapshot = build_daily_snapshot(&classes, &[], week, now, Freshness::default());

        let next = snapshot.next_class.expect("tomorrow class");
        assert_eq!(
            next.start.date_naive(),
            NaiveDate::from_ymd_opt(2026, 11, 24).unwrap()
        );
        assert!(snapshot.today_classes.is_empty());
    }

    #[test]
    fn no_classes_returns_explicit_empty_state() {
        let week = NaiveDate::from_ymd_opt(2026, 11, 23).expect("valid week");
        let snapshot = build_daily_snapshot(&[], &[], week, apu_time(8, 0), Freshness::default());

        assert!(snapshot.next_class.is_none());
        assert!(snapshot.today_classes.is_empty());
        assert!(snapshot.next_exam.is_none());
    }

    #[test]
    fn non_positive_class_intervals_are_ignored() {
        let week = NaiveDate::from_ymd_opt(2026, 11, 23).expect("valid week");
        let classes = vec![
            class(
                "Mon, 23-Nov-2026",
                "Mon",
                "10:00 - 09:00",
                "E-05-01",
                "REVERSED",
            ),
            class(
                "Mon, 23-Nov-2026",
                "Mon",
                "11:00 - 11:00",
                "E-05-02",
                "ZERO_LENGTH",
            ),
            class(
                "Mon, 23-Nov-2026",
                "Mon",
                "12:00 - 13:00",
                "E-05-03",
                "VALID",
            ),
        ];

        let snapshot =
            build_daily_snapshot(&classes, &[], week, apu_time(8, 0), Freshness::default());

        assert_eq!(snapshot.next_class.expect("valid class").module, "VALID");
        assert_eq!(snapshot.today_classes.len(), 1);
        assert_eq!(snapshot.today_classes[0].module, "VALID");
    }

    #[test]
    fn next_exam_uses_validated_datetime_and_counts_unknown() {
        let week = NaiveDate::from_ymd_opt(2026, 11, 23).expect("valid week");
        let exams = vec![
            exam(Some("2026-12-01T09:00:00+08:00"), None, "VALID"),
            exam(None, Some("2026-99-99"), "INVALID"),
            exam(Some("TBA"), Some(""), "TBA"),
        ];

        let snapshot =
            build_daily_snapshot(&[], &exams, week, apu_time(8, 0), Freshness::default());

        assert_eq!(snapshot.next_exam.expect("valid exam").module, "VALID");
        assert_eq!(snapshot.unknown_exams, 2);
    }

    #[test]
    fn invalid_ten_byte_date_is_not_a_valid_exam() {
        assert!(parse_exam(&exam(None, Some("2026-99-99"), "INVALID")).is_none());
    }

    #[test]
    fn apu_clock_is_fixed_to_utc_plus_eight() {
        assert_eq!(ApuClock::offset().local_minus_utc(), 8 * 3600);
    }

    #[test]
    fn missing_freshness_is_unknown() {
        let week = NaiveDate::from_ymd_opt(2026, 11, 23).expect("valid week");
        let snapshot = build_daily_snapshot(&[], &[], week, apu_time(8, 0), Freshness::default());

        assert!(snapshot.timetable_age.is_none());
        assert!(snapshot.exam_age.is_none());
    }
}
