use anyhow::{Context, Result};
use serde::{Deserialize, Serialize};
use std::{
    fs::{self, OpenOptions},
    io::Write,
    path::{Path, PathBuf},
    sync::atomic::{AtomicU64, Ordering},
    time::{SystemTime, UNIX_EPOCH},
};

static TEMP_COUNTER: AtomicU64 = AtomicU64::new(0);

#[derive(Default, Clone, Serialize, Deserialize)]
pub(crate) struct Config {
    pub(crate) tp: String,
    pub(crate) intake: String,
    pub(crate) group: String,
    #[serde(default)]
    pub(crate) available_intakes: Vec<String>,
}

impl Config {
    pub(crate) fn path() -> PathBuf {
        dirs::home_dir().unwrap_or_default().join(".apu_tui.json")
    }

    pub(crate) fn load() -> Self {
        fs::read_to_string(Self::path())
            .ok()
            .and_then(|text| serde_json::from_str(&text).ok())
            .unwrap_or_default()
    }

    pub(crate) fn save(&self) -> Result<()> {
        let bytes = serde_json::to_vec_pretty(self).context("serialize APU TUI configuration")?;
        atomic_write(&Self::path(), &bytes).context("save APU TUI configuration")
    }
}

pub(crate) fn atomic_write(path: &Path, bytes: &[u8]) -> Result<()> {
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
    use super::atomic_write;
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
