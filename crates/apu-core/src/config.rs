//! Persistent client configuration and atomic JSON writes.

use crate::error::Result;
use anyhow::Context;
use serde::{Deserialize, Serialize};
use std::{
    fs::{self, OpenOptions},
    io::Write,
    path::{Path, PathBuf},
    sync::atomic::{AtomicU64, Ordering},
    time::{SystemTime, UNIX_EPOCH},
};

static TEMP_COUNTER: AtomicU64 = AtomicU64::new(0);

/// Persisted client settings; snapshot fields are optional mirrors.
#[derive(Default, Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Config {
    pub tp: String,
    pub intake: String,
    pub group: String,
    #[serde(default)]
    pub available_intakes: Vec<String>,
    /// Optional snapshot bucket base URL (persisted mirror of the engine
    /// construction snapshot config; see EnginePaths). None = disabled.
    /// Skipped when serializing so configs without snapshot settings keep
    /// their exact previous JSON shape.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub snapshot_base_url: Option<String>,
    /// Optional snapshot slice-cache directory (persisted mirror, as
    /// above). None = the default cache dir.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub snapshot_cache_dir: Option<String>,
}

/// Reads and writes a [`Config`] at a caller-supplied path.
#[derive(Clone, Debug)]
pub struct ConfigStore {
    path: PathBuf,
}

impl ConfigStore {
    pub fn new(path: impl Into<PathBuf>) -> Self {
        Self { path: path.into() }
    }

    pub fn load_result(&self) -> Result<Config> {
        let text = match fs::read_to_string(&self.path) {
            Ok(text) => text,
            Err(error) if error.kind() == std::io::ErrorKind::NotFound => {
                return Ok(Config::default());
            }
            Err(_) => return Err(crate::error::CoreError::Config),
        };
        serde_json::from_str(&text).map_err(|_| crate::error::CoreError::Parse)
    }

    pub fn load(&self) -> Config {
        self.load_result().unwrap_or_default()
    }

    pub fn save(&self, config: &Config) -> Result<()> {
        let bytes =
            serde_json::to_vec_pretty(config).map_err(|_| crate::error::CoreError::Parse)?;
        atomic_write(&self.path, &bytes).map_err(|_| crate::error::CoreError::Config)
    }
}

/// Writes `bytes` to `path` atomically so readers never see a partial file.
pub fn atomic_write(path: &Path, bytes: &[u8]) -> anyhow::Result<()> {
    let parent = path
        .parent()
        .filter(|parent| !parent.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));
    fs::create_dir_all(parent)
        .with_context(|| format!("create parent directory for {}", path.display()))?;

    let file_name = path
        .file_name()
        .context("atomic write destination has no file name")?;
    let nonce = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .context("system clock is before the Unix epoch")?
        .as_nanos();
    let counter = TEMP_COUNTER.fetch_add(1, Ordering::Relaxed);
    let temp_path = parent.join(format!(
        ".{}.{}.{}.{}.tmp",
        file_name.to_string_lossy(),
        std::process::id(),
        nonce,
        counter
    ));

    let write_result = (|| {
        let mut file = OpenOptions::new()
            .write(true)
            .create_new(true)
            .open(&temp_path)
            .with_context(|| format!("create temporary file {}", temp_path.display()))?;
        file.write_all(bytes)
            .with_context(|| format!("write temporary file {}", temp_path.display()))?;
        file.sync_all().context("flush temporary file to disk")?;
        drop(file);
        fs::rename(&temp_path, path).with_context(|| format!("replace {}", path.display()))?;
        Ok(())
    })();

    if write_result.is_err() {
        let _ = fs::remove_file(&temp_path);
    }
    write_result
}

#[cfg(test)]
mod tests {
    use super::{atomic_write, Config, ConfigStore};
    use std::{
        fs,
        path::{Path, PathBuf},
        time::{SystemTime, UNIX_EPOCH},
    };

    fn test_dir() -> PathBuf {
        let nonce = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .expect("system clock is after the Unix epoch")
            .as_nanos();
        std::env::temp_dir().join(format!(
            "apu-tui-config-test-{}-{nonce}",
            std::process::id()
        ))
    }

    fn assert_only_file(path: &Path, expected: &[u8]) {
        let entries = fs::read_dir(path.parent().expect("test path has a parent"))
            .expect("read test directory")
            .collect::<Result<Vec<_>, _>>()
            .expect("collect test directory entries");
        assert_eq!(entries.len(), 1, "atomic write must not leave temp files");
        assert_eq!(fs::read(path).expect("read final file"), expected);
    }

    #[test]
    fn config_store_loads_from_explicit_path() {
        let dir = test_dir();
        fs::create_dir_all(&dir).expect("create test directory");
        let path = dir.join("config.json");
        fs::write(&path, r#"{"tp":"TPTEST","intake":"INTAKE-A","group":"G1"}"#)
            .expect("write test config");

        let config = ConfigStore::new(path).load();

        assert_eq!(config.tp, "TPTEST");
        assert_eq!(config.intake, "INTAKE-A");
        fs::remove_dir_all(dir).expect("remove test directory");
    }

    #[test]
    fn missing_config_load_result_returns_default() {
        let dir = test_dir();
        fs::create_dir_all(&dir).expect("create test directory");
        let path = dir.join("missing.json");

        let config = ConfigStore::new(path)
            .load_result()
            .expect("missing config");

        assert_eq!(config, Config::default());
        fs::remove_dir_all(dir).expect("remove test directory");
    }

    #[test]
    fn corrupt_config_load_result_errors_while_load_keeps_the_tui_fallback() {
        let dir = test_dir();
        fs::create_dir_all(&dir).expect("create test directory");
        let path = dir.join("config.json");
        fs::write(&path, b"{not-json").expect("write corrupt config");
        let store = ConfigStore::new(path);

        assert_eq!(
            store.load_result().expect_err("corrupt config"),
            crate::error::CoreError::Parse
        );
        assert_eq!(store.load(), Config::default());

        fs::remove_dir_all(dir).expect("remove test directory");
    }

    #[test]
    fn unreadable_config_load_result_returns_error() {
        let dir = test_dir();
        fs::create_dir_all(&dir).expect("create test directory");
        let path = dir.join("config.json");
        fs::create_dir(&path).expect("create directory at config path");

        assert_eq!(
            ConfigStore::new(path)
                .load_result()
                .expect_err("unreadable config"),
            crate::error::CoreError::Config
        );

        fs::remove_dir_all(dir).expect("remove test directory");
    }

    #[test]
    fn atomic_write_replaces_existing_file_without_leaking_temp_files() {
        let dir = test_dir();
        fs::create_dir_all(&dir).expect("create test directory");
        let path = dir.join("config.json");

        atomic_write(&path, b"old").expect("first atomic write");
        atomic_write(&path, b"new").expect("replacement atomic write");

        assert_only_file(&path, b"new");
        fs::remove_dir_all(dir).expect("remove test directory");
    }

    #[test]
    fn atomic_write_returns_error_when_destination_is_a_directory() {
        let dir = test_dir();
        fs::create_dir_all(&dir).expect("create test directory");
        let destination = dir.join("destination");
        fs::create_dir(&destination).expect("create destination directory");

        assert!(atomic_write(&destination, b"data").is_err());

        fs::remove_dir_all(dir).expect("remove test directory");
    }
}
