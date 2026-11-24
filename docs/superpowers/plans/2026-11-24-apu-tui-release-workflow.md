# apu-tui Release Workflow Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Publish direct Windows, Linux, and Android executables through GitHub Actions and GitHub Releases.

**Architecture:** A tag-triggered workflow builds desktop targets in a matrix, cross-compiles Android ARM binaries with the NDK and cargo-ndk, collects all assets, writes checksums, and publishes a GitHub Release. Manual dispatch builds artifacts without publishing.

**Tech Stack:** GitHub Actions, Rust/Cargo, musl-tools, Android NDK, cargo-ndk, GitHub CLI.

**Spec:** User request from 2026-11-24: push local commits, build executables through workflows, and provide the Android executable link.

## Global Constraints

- Push only the existing `master` branch to `origin`.
- Do not include credentials, tokens, personal data, or captured API responses.
- Build with `--locked`.
- Android assets must include `arm64-v8a` and `armeabi-v7a`.
- Desktop assets must include Windows x86_64, Linux x86_64 glibc, and Linux x86_64 musl.
- No release is published from a manual workflow dispatch.

## Review Focus

- A failed desktop target must fail the release rather than publish partial assets.
- A failed Android ABI must fail the release rather than publish only one phone binary.
- Manual dispatch must not create or overwrite a GitHub Release.
- Asset names must be unique so merged artifact downloads cannot overwrite each other.
- The release checksum file must cover every published executable.

---

### Task 1: Add the release workflow

**Files:**
- Create: `.github/workflows/release.yml`

**Interfaces:**
- Consumes: GitHub tag refs matching `v*`, repository `GITHUB_TOKEN`, Cargo project at repository root.
- Produces: workflow named `release`, jobs `desktop`, `android`, and `release`, release assets named `apu-tui-*`.

- [ ] **Step 1: Define triggers and permissions**

Trigger on `v*` tags and `workflow_dispatch`. Grant `contents: write` only to the publishing job.

- [ ] **Step 2: Define the desktop matrix**

Build `x86_64-pc-windows-msvc` on Windows, `x86_64-unknown-linux-gnu` on Ubuntu 22.04, and `x86_64-unknown-linux-musl` on Ubuntu 22.04 with `musl-tools`.

- [ ] **Step 3: Define the Android job**

Install NDK r27d, Rust Android targets, and cargo-ndk. Build `arm64-v8a` and `armeabi-v7a` at API 24.

- [ ] **Step 4: Package and upload uniquely named assets**

Copy each binary to `dist/` under a stable asset name and upload it as an artifact.

- [ ] **Step 5: Publish tagged releases**

On tag refs only, download every `apu-tui-*` artifact into one directory, generate `SHA256SUMS`, and create a GitHub Release with `gh release create`.

- [ ] **Step 6: Validate workflow syntax**

Run a YAML parse check locally, then rely on the first GitHub Actions run for platform validation.

### Task 2: Commit, push, tag, and verify

**Files:**
- Modify: `.github/workflows/release.yml`
- Create: Git tag `v0.1.0`

**Interfaces:**
- Consumes: committed workflow and existing local `master` history.
- Produces: pushed `master`, pushed tag `v0.1.0`, GitHub Actions run, GitHub Release assets.

- [ ] **Step 1: Run local repository checks**

Run `cargo fmt --check`, `cargo test --locked`, strict Clippy, release build, and `git diff --check`.

- [ ] **Step 2: Commit the workflow and plan**

Commit the new workflow and this plan.

- [ ] **Step 3: Push master and the tag**

Push `master` and `v0.1.0` to `origin`.

- [ ] **Step 4: Watch the workflow run**

Watch the triggered run until completion and inspect any failure.

- [ ] **Step 5: Verify release assets**

Confirm the GitHub Release contains all desktop binaries, both Android binaries, and `SHA256SUMS`.

- [ ] **Step 6: Report the Android arm64 download URL**

Return the direct GitHub Release asset URL for `apu-tui-aarch64-android`.
