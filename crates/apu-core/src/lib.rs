extern crate self as apu_core;

pub mod campus;
pub mod config;
pub mod daily;
pub mod error;
pub mod portal;

pub use campus::{BlockFilter, CampusIndex, DurationFilter, RoomAvailability, RoomStatus};
pub use config::{Config, ConfigStore};
pub use daily::{build_daily_snapshot, parse_exam, ApuClock};
pub use portal::{CampusFetchResult, ClassRow, Exam, PortalClient, ProfileData, ScheduledClass};
