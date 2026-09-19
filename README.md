# 🎓 APU Student Portal TUI (`apu-tui`)

A high-performance, terminal user interface (TUI) built in **Rust** for Asia Pacific University (**APU / APIIT**) students. Designed for speed, responsiveness, and seamless navigation with zero terminal freezing.

![Rust](https://img.shields.io/badge/Rust-2021-orange.svg)
![Ratatui](https://img.shields.io/badge/Ratatui-v0.30.2-blue.svg)
![License](https://img.shields.io/badge/License-MIT-green.svg)

---

## 🚀 Key Features

### 📅 1. Personal Weekly Timetable
* **Live Class Schedule**: View weekly class schedules parsed directly from APU's timetable API.
* **Week Navigation**: Effortlessly navigate past/future weeks (`←` / `→` or `h` / `l`).
* **Day Filter & Custom Date**: Filter classes by specific weekday (`d`) or jump to a specific date (`m`).
* **Today Highlighting**: Automatically highlights current day classes in vibrant colors.
* **Fast Caching**: Caches weekly schedules locally in memory to eliminate redundant requests.

### 📝 2. Examination Tracker
* **Chronological Exam List**: View all upcoming and past module examinations for your active intake.
* **Status Badges**: Real-time badges for `[DONE]`, `[TODAY]`, and `[UPCOMING]` exams.
* **Comprehensive Details**: Displays exam dates, time slots, subject descriptions, exam venues, and official result release dates.

### 🏫 3. Real-Time Classroom Finder
* **Campus Vacancy Engine**: Processes over **18,000+ classes** across campus to calculate vacant classrooms in real-time based on local clock.
* **Smart Fuzzy Room Search**: Flexible matching engine (`/`) supporting exact names, normalized codes, or shorthands (e.g., `E0501`, `E-5-1`, `E-05-01`, `Tech Lab`, `Auditorium`).
* **Multi-Criteria Filters**:
  * **Block Filter (`b`)**: Filter by campus building (Block A, B, C, D, E, Spine, Auditoriums, Labs & Studios).
  * **Duration Filter (`u`)**: Filter by available free duration (≥1h, ≥2h, ≥3h, Rest of Day).
  * **Day Selector (`d`)**: Check room vacancy for any day of the week.
* **Full Day Room Timeline**: Selecting a room shows its complete 08:30 to 18:30 schedule breakdown with green vacant intervals and red occupied class slots with lecturer info.
* **Smart Campus Closing Math**: Accurately calculates vacant durations against APU's official 18:30 campus end time.
* **Automatic Weekly Caching & Force Refresh**: Caches compressed campus datasets locally at `~/.cache/apu-tui/weektimetable-YYYY-MM-DD.json` and supports force refresh (`r`).

### 🔍 4. Quick Lookup
* **Instant Inspection**: Look up any arbitrary TP number or Intake code (e.g., `UCFF2511CT`) without modifying saved local settings.

### 👤 5. Profile & Intake Management
* **Multi-Intake Switching**: Seamlessly switch between active and historical intake codes (`j`/`k` + `Enter`).
* **TP Sync**: Enter a new TP number (`e`) to auto-sync historical intake groups via APSpace S3 sync endpoints.
* **Persistent Configuration**: Saved automatically to `~/.apu_tui.json`.

---

## ⌨️ Keyboard Shortcuts & Controls

### Global Keybindings
| Key | Action |
| --- | --- |
| `1` – `5` | Jump directly to Tab 1–5 |
| `Tab` / `Shift+Tab` | Cycle forward / backward through tabs |
| `q` | Quit application |
| `Esc` | Cancel current modal prompt |

### Tab-Specific Controls

#### `[1] Timetable`
* `h` / `←` : Previous week
* `l` / `→` : Next week
* `d` : Cycle weekday filter (Mon → Sun → All)
* `m` : Enter manual week date (`YYYY-MM-DD`)
* `r` : Refresh current week timetable
* `j` / `k` : Scroll class list

#### `[2] Exams`
* `r` : Refresh exam list
* `j` / `k` : Scroll exam list

#### `[3] Classroom Finder`
* `b` : Cycle campus block filter
* `u` : Cycle minimum vacant duration filter
* `d` : Cycle weekday
* `/` : Search room code/name
* `c` : Clear active room search
* `r` : Force refresh & redownload weekly campus dataset
* `j` / `k` : Select room to view schedule timeline

#### `[4] Quick Lookup`
* `s` : Open lookup query prompt (Enter TP number or Intake)

#### `[5] Profile & Intakes`
* `e` : Edit & sync TP number
* `j` / `k` : Select intake from history
* `Enter` : Set selected intake as active

---

## 🛠️ Tech Stack & Architecture

* **Language**: Rust (Edition 2021)
* **TUI Framework**: `ratatui` (v0.30.2) + `crossterm` (v0.29)
* **Networking**: `reqwest` (v0.12 with `rustls-tls`, pure Rust TLS without OpenSSL dependencies)
* **Serialization & Compressed Data**: `serde`, `serde_json`, `flate2` (gzip decompression for S3 datasets), `chrono`
* **Concurrency**: Dedicated background worker thread via `std::sync::mpsc` channels (`WorkerRequest` / `WorkerResponse`) ensuring 60 FPS rendering with zero UI lockups during network fetch.

---

## 📦 Installation & Running

### Prerequisites
* [Rust & Cargo](https://rustup.rs/) (v1.70 or newer)

### Build & Run from Source

```bash
# Clone the repository
git clone https://github.com/BDhackers009/apu-tui.git
cd apu-tui

# Build in release mode
cargo build --release

# Run the TUI
./target/release/apu-tui
```

---

## 📄 Configuration & Cache Locations

* **User Config**: `~/.apu_tui.json` (Stores TP, active intake, and intake history)
* **Campus Dataset Cache**: `~/.cache/apu-tui/weektimetable-YYYY-MM-DD.json`

---

## 🤝 Contributing & Support

Created for APU / APIIT students. Contributions and feedback are welcome!
