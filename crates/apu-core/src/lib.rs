extern crate self as apu_core;

pub mod cache;
pub mod campus;
pub mod config;
pub mod daily;
pub mod engine;
pub mod error;
pub mod portal;
#[cfg(feature = "snapshot-read")]
pub(crate) mod snapshot;

pub use cache::{CacheStore, ExamSnapshot, TimetableSnapshot};
pub use campus::{BlockFilter, CampusIndex, DurationFilter, RoomAvailability, RoomStatus};
pub use config::{Config, ConfigStore};
pub use daily::{build_daily_snapshot, parse_exam, ApuClock, ClassEvent};
pub use engine::{Engine, EnginePaths};
pub use error::{CoreError, Result};
pub use portal::{CampusFetchResult, ClassRow, Exam, PortalClient, ProfileData, ScheduledClass};
