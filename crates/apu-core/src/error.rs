//! Stable, user-safe errors shared by core operations and FFI callers.

use std::fmt;

/// Error categories that may safely cross the engine boundary.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum CoreError {
    /// Network transport or HTTP failure.
    Network,
    /// Upstream data could not be parsed.
    Parse,
    /// Cache read or write failure.
    Cache,
    /// Configuration read or write failure.
    Config,
    /// Unclassified failure; never exposes upstream text.
    Unknown,
}

impl CoreError {
    /// Stable machine-readable category safe to expose across FFI.
    pub fn code(self) -> &'static str {
        match self {
            Self::Network => "network",
            Self::Parse => "parse",
            Self::Cache => "cache",
            Self::Config => "config",
            Self::Unknown => "unknown",
        }
    }

    /// Fixed user-facing message without URLs, identities, or upstream bodies.
    pub fn message(self) -> &'static str {
        match self {
            Self::Network => "network request failed",
            Self::Parse => "data could not be parsed",
            Self::Cache => "cache operation failed",
            Self::Config => "configuration operation failed",
            Self::Unknown => "engine operation failed",
        }
    }

    pub(crate) fn from_anyhow(error: anyhow::Error) -> Self {
        for cause in error.chain() {
            if cause.downcast_ref::<serde_json::Error>().is_some() {
                return Self::Parse;
            }
        }
        for cause in error.chain() {
            if cause.downcast_ref::<reqwest::Error>().is_some() {
                return Self::Network;
            }
        }

        let message = error.to_string();
        if message.starts_with("read APU snapshot cache")
            || message.starts_with("write APU snapshot cache")
            || message.starts_with("save APU campus schedule cache")
        {
            Self::Cache
        } else if message.starts_with("read APU TUI configuration")
            || message.starts_with("save APU TUI configuration")
            || message.starts_with("serialize APU TUI configuration")
        {
            Self::Config
        } else if message.starts_with("parse APU")
            || message.starts_with("APU timetable response")
            || message.starts_with("APU timetable table")
            || message.starts_with("APU campus schedule")
            || message.starts_with("no intake history found")
        {
            Self::Parse
        } else {
            Self::Unknown
        }
    }
}

impl fmt::Display for CoreError {
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter.write_str(self.message())
    }
}

impl std::error::Error for CoreError {}

/// Shared result type for fallible core operations.
pub type Result<T> = std::result::Result<T, CoreError>;

#[cfg(test)]
mod tests {
    use super::*;

    fn reqwest_error() -> reqwest::Error {
        reqwest::blocking::Client::new()
            .get("not a valid URL")
            .send()
            .expect_err("invalid URL must fail before networking")
    }

    #[test]
    fn reqwest_errors_are_network_even_under_context() {
        let error = anyhow::Error::new(reqwest_error()).context("fetch synthetic data");

        assert_eq!(CoreError::from_anyhow(error), CoreError::Network);
    }

    #[test]
    fn serde_errors_are_parse_even_under_context() {
        let error = anyhow::Error::new(serde_json::from_str::<serde_json::Value>("{").unwrap_err())
            .context("decode synthetic data");

        assert_eq!(CoreError::from_anyhow(error), CoreError::Parse);
    }

    #[test]
    fn sanitized_cache_and_config_prefixes_keep_their_codes() {
        assert_eq!(
            CoreError::from_anyhow(anyhow::anyhow!("read APU snapshot cache")),
            CoreError::Cache
        );
        assert_eq!(
            CoreError::from_anyhow(anyhow::anyhow!("write APU snapshot cache")),
            CoreError::Cache
        );
        assert_eq!(
            CoreError::from_anyhow(anyhow::anyhow!("read APU TUI configuration failed")),
            CoreError::Config
        );
        assert_eq!(
            CoreError::from_anyhow(anyhow::anyhow!("save APU TUI configuration failed")),
            CoreError::Config
        );
        assert_eq!(
            CoreError::from_anyhow(anyhow::anyhow!("parse APU timetable response")),
            CoreError::Parse
        );
    }

    #[test]
    fn unknown_errors_never_expose_the_original_text() {
        let private = "sensitive-upstream-value";
        let error = CoreError::from_anyhow(anyhow::anyhow!("request failed: {private}"));

        assert_eq!(error, CoreError::Unknown);
        assert_eq!(error.code(), "unknown");
        assert_eq!(error.message(), "engine operation failed");
        assert!(!error.to_string().contains(private));
    }

    #[test]
    fn stable_codes_and_messages_cover_every_category() {
        let cases = [
            (CoreError::Network, "network", "network request failed"),
            (CoreError::Parse, "parse", "data could not be parsed"),
            (CoreError::Cache, "cache", "cache operation failed"),
            (
                CoreError::Config,
                "config",
                "configuration operation failed",
            ),
            (CoreError::Unknown, "unknown", "engine operation failed"),
        ];

        for (error, code, message) in cases {
            assert_eq!(error.code(), code);
            assert_eq!(error.message(), message);
            assert_eq!(error.to_string(), message);
        }
    }
}
