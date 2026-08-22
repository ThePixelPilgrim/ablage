# Ablage — Spike, Contract, CLI and Skill Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Prove that a phone can push parentless item commits over SSH (the spike), pin the item contract down in shared fixtures, and ship the Rust `ablage` CLI plus the agent skill that drain those items into the knowledge base.

**Architecture:** The git remote is the server. Producers write `items/<YYYY>/<MM>/<id>/item.json` (+ `files/<NN>-<name>`). The phone pushes each item as an orphan commit to `refs/heads/inbox/<id>`; the CLI's `pull` cherry-picks those onto `main` and deletes the branches; consumers drain `main` with `next`/`ack` against a local cursor. This plan covers everything except the Android app proper (Share and Setup screens, push worker) — that plan is written after Task 5 (device spike) has passed.

**Tech Stack:** Rust 1.97 (`clap`, `serde`, `serde_json`, `chrono`, `anyhow`, `rand`; git as a subprocess) · Kotlin 2.0.21 / AGP 8.7.3 / Gradle 8.9 · JGit 6.10.1 + Apache MINA SSHD 2.14 + `eddsa` 0.3 · JUnit 4.

**Spec:** `docs/superpowers/specs/2026-08-21-ablage-design.md`. Read the "Repository layout (the contract)" section before Tasks 2–12.

## Global Constraints

- Repository root is `~/Projects/ablage`. Android lives in `android/`, Rust in `cli/`, the skill in `skills/ablage/`.
- **Contract:** `items/<YYYY>/<MM>/<id>/item.json`; `files/<NN>-<name>` in share order; `id` = `<UTC yyyyMMdd'T'HHmmss'Z'>-<4 lowercase hex>`; `item.json` keys in this exact order: `id, created_at, source, title, url, text, comment, tags`; absent values are `null`, never omitted; two-space indent, trailing newline; no file manifest in `item.json`.
- Commit message: `ablage: <id> <first 60 chars of comment, else url, else first file name>`.
- An item with `text`, `url`, `comment` all `null` and no files is invalid; producers refuse it.
- **Rust:** `#![forbid(unsafe_code)]`; pure Rust, no `-sys` crates; `cargo clippy -- -D warnings` clean; `cargo tree | rg -E 'openssl|native-tls|-sys'` empty; git is invoked as a subprocess, never linked.
- **CLI exit codes:** 0 ok · 1 drained / not found · 2 usage · 3 git failure.
- **Android:** package `de.nereide.ablage`; `minSdk 26`, `compileSdk`/`targetSdk 35`, Java 17; `isMinifyEnabled = false` (never "fix" with keep rules); `SshdEnvironment.install(filesDir)` and `AndroidSystemReader.install()` run in `Application.onCreate` before anything else; every JGit transport command calls `setTimeout(300)`; `versionName` lives only in `version.properties`; no hardcoded user-facing strings in Compose.
- **Only `android/app/src/main/java/de/nereide/ablage/domain/git/*.kt` may import JGit or MINA SSHD** in `src/main`. Tests may import both.
- Files copied from Strohhalm are copied, never shared as a module. Source: `~/Projects/strohhalm`.
- Every Gradle call: `export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk`. Run tests with `--rerun` and read the per-class counts; `UP-TO-DATE` is not evidence.
- No HTTP transport. If the spike fails, the fallback is a Kotlin `receive-pack` client, not HTTP.
- Commit per task, conventional-commit style: `feat(cli):`, `test(android):`, `docs:`, `chore:`.

---

### Task 1: Repository scaffold and Rust crate

**Files:**
- Create: `CLAUDE.md`, `.gitignore`, `cli/Cargo.toml`, `cli/src/main.rs`, `cli/tests/cli.rs`
- Modify: `README.md`

**Interfaces:**
- Produces: binary `ablage` with `--help`/`--version`; the integration-test entry point `cli/tests/cli.rs` that later tasks extend.

- [ ] **Step 1: Write the repo's CLAUDE.md**

```markdown
# Ablage — agent guide

Share anything from Android into a git repository; drain it on a computer with
the `ablage` CLI. The git remote is the server. Three components:

| dir | what | stack |
| --- | --- | --- |
| `android/` | share-target app, pushes orphan commits to `inbox/<id>` | Kotlin, Compose, JGit + MINA SSHD |
| `cli/` | `ablage` — pull/ls/show/next/ack/post/doctor | Rust, git as subprocess |
| `skills/ablage/` | how an agent drains the queue into a knowledge base | Markdown |

## Read this before you touch anything

| If you are about to… | Read first |
| --- | --- |
| change the item layout or `item.json` | spec §"Repository layout (the contract)" and `cli/tests/fixtures/` — fixtures change first |
| implement a numbered task | the plan in `docs/superpowers/plans/` — that task only |
| ask why something is designed this way | `docs/superpowers/specs/2026-08-21-ablage-design.md` — "Settled decisions" and the rejected alternatives |
| touch SSH, keys, JGit or MINA | `android/app/src/main/java/de/nereide/ablage/domain/git/` and `~/Projects/strohhalm/CLAUDE.md` "Environment gotchas" |

## Non-negotiable constraints

- Contract: `items/<YYYY>/<MM>/<id>/item.json`, `files/<NN>-<name>`, keys in order
  `id, created_at, source, title, url, text, comment, tags`, `null` never omitted.
- No HTTP transport. SSH + git only.
- Rust: `#![forbid(unsafe_code)]`, no `-sys` crates, clippy clean, git as a subprocess.
- Android: `de.nereide.ablage`, minSdk 26, targetSdk 35, `isMinifyEnabled = false`,
  `SshdEnvironment.install` first thing in `Application.onCreate`, `setTimeout(300)`
  on every JGit transport command, JGit/MINA imports only under `domain/git/`.
- Strohhalm files are copied, never shared.

## Commands

```bash
# Rust
cd cli && cargo test && cargo clippy -- -D warnings

# Android
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd android && ./gradlew :app:testDebugUnitTest --rerun
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-*.xml
./gradlew installDebug
```

`gh` needs `DBUS_SESSION_BUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/bus"` in shells
without a session bus.
```

- [ ] **Step 2: Write `.gitignore`**

```gitignore
# Rust
cli/target/

# Android / Gradle
android/.gradle/
android/build/
android/*/build/
android/local.properties
android/.kotlin/
*.iml
.idea/

# Signing secrets (never commit)
keystore.properties
*.jks
*.keystore

# Live tests name a real remote and a real key; never committed
android/app/src/test/java/**/Live*Test.kt
```

- [ ] **Step 3: Create the crate**

```toml
# cli/Cargo.toml
[package]
name = "ablage"
version = "0.1.0"
edition = "2024"
description = "Drain items shared from a phone into a git repository"

[dependencies]
anyhow = "1.0"
chrono = { version = "0.4", default-features = false, features = ["clock", "std"] }
clap = { version = "4.5", features = ["derive"] }
rand = "0.9"
serde = { version = "1.0", features = ["derive"] }
serde_json = "1.0"
```

```rust
// cli/src/main.rs
#![forbid(unsafe_code)]

use clap::Parser;

#[derive(Parser)]
#[command(name = "ablage", version, about = "Drain items shared from a phone into a git repository")]
struct Cli {}

fn main() {
    let _cli = Cli::parse();
}
```

- [ ] **Step 4: Write the failing integration test**

```rust
// cli/tests/cli.rs
use std::process::Command;

fn ablage() -> Command {
    Command::new(env!("CARGO_BIN_EXE_ablage"))
}

#[test]
fn version_prints_crate_version() {
    let out = ablage().arg("--version").output().unwrap();
    assert!(out.status.success());
    let text = String::from_utf8(out.stdout).unwrap();
    assert!(text.starts_with("ablage 0.1.0"), "got {text:?}");
}
```

- [ ] **Step 5: Run, expect pass (clap provides --version), then clippy**

Run: `cd ~/Projects/ablage/cli && cargo test && cargo clippy -- -D warnings && cargo tree | grep -E 'openssl|native-tls|-sys' ; echo "grep exit $?"`
Expected: `test version_prints_crate_version ... ok`; clippy clean; `grep exit 1` (nothing matched).

- [ ] **Step 6: Update README.md status line and commit**

Replace the "Design phase" paragraph with:

```markdown
## Status

Spec approved; implementation follows
[`docs/superpowers/plans/2026-08-22-ablage-spike-cli-skill.md`](docs/superpowers/plans/2026-08-22-ablage-spike-cli-skill.md).
```

```bash
cd ~/Projects/ablage && git add -A && git commit -m "chore: repo scaffold and empty ablage crate"
```

---

### Task 2: Contract fixtures

The fixtures are the executable form of the spec's contract. Both the CLI (this plan) and the app (next plan) must reproduce them byte for byte.

**Files:**
- Create: `cli/tests/fixtures/README.md`, `cli/tests/fixtures/<case>/input.json`, `cli/tests/fixtures/<case>/expected/item.json`, `cli/tests/fixtures/<case>/expected/files.txt`, `cli/tests/fixtures/<case>/expected/subject.txt` (or `expected/invalid` for the invalid case)

**Interfaces:**
- Produces: the fixture format below, consumed by `cli/tests/contract.rs` (Task 3) and the Android unit tests (next plan).

- [ ] **Step 1: Write the fixture README**

```markdown
# Contract fixtures

One directory per case. `input.json` describes what a producer received;
`expected/` is what it must write.

input.json
  id            fixed id (producers normally generate one)
  source        "ablage-cli" | "ablage-android"
  title, text, comment, url   string or null; `url` null means "derive from text"
  files[]       { display_name: string|null, mime: string|null, content: string }
                content is the file's bytes as UTF-8 text (fixtures never need binary)

expected/item.json      exact bytes of item.json
expected/files.txt      on-disk names under files/, one per line, share order; empty file = no files/ dir
expected/subject.txt    exact commit message
expected/invalid        present instead of the above when the producer must refuse
```

- [ ] **Step 2: Write the cases** (create each file with exactly this content; `item.json` files end with a newline)

`link-with-comment/input.json`
```json
{"id":"20260821T141503Z-7f3a","source":"ablage-android","title":"Using AI to write better code more slowly","text":"Using AI to write better code more slowly | Read the Tea Leaves\nhttps://nolanlawson.com/2026/05/25/using-ai-to-write-better-code-more-slowly/","comment":"Worth cross-referencing with the slow-is-smooth note.","url":null,"files":[]}
```
`link-with-comment/expected/item.json`
```json
{
  "id": "20260821T141503Z-7f3a",
  "created_at": "2026-08-21T14:15:03Z",
  "source": "ablage-android",
  "title": "Using AI to write better code more slowly",
  "url": "https://nolanlawson.com/2026/05/25/using-ai-to-write-better-code-more-slowly/",
  "text": "Using AI to write better code more slowly | Read the Tea Leaves\nhttps://nolanlawson.com/2026/05/25/using-ai-to-write-better-code-more-slowly/",
  "comment": "Worth cross-referencing with the slow-is-smooth note.",
  "tags": []
}
```
`link-with-comment/expected/files.txt`: empty file.
`link-with-comment/expected/subject.txt` (no trailing newline):
```
ablage: 20260821T141503Z-7f3a Worth cross-referencing with the slow-is-smooth note.
```

`text-only/input.json`
```json
{"id":"20260821T150011Z-c01e","source":"ablage-cli","title":null,"text":"Call the tax office about the 2025 return.\nSecond line.","comment":null,"url":null,"files":[]}
```
`text-only/expected/item.json`
```json
{
  "id": "20260821T150011Z-c01e",
  "created_at": "2026-08-21T15:00:11Z",
  "source": "ablage-cli",
  "title": null,
  "url": null,
  "text": "Call the tax office about the 2025 return.\nSecond line.",
  "comment": null,
  "tags": []
}
```
`text-only/expected/files.txt`: empty. `text-only/expected/subject.txt`:
```
ablage: 20260821T150011Z-c01e
```
(No comment, no url, no file → the subject is just the prefix and id, no trailing space.)

`url-trailing-punct/input.json`
```json
{"id":"20260822T080000Z-0001","source":"ablage-android","title":null,"text":"see (https://example.com/a/b?q=1). then http://second.example/ too","comment":"a comment\nwith a second line that is long enough to be cut off at sixty characters","url":null,"files":[]}
```
`url-trailing-punct/expected/item.json`
```json
{
  "id": "20260822T080000Z-0001",
  "created_at": "2026-08-22T08:00:00Z",
  "source": "ablage-android",
  "title": null,
  "url": "https://example.com/a/b?q=1",
  "text": "see (https://example.com/a/b?q=1). then http://second.example/ too",
  "comment": "a comment\nwith a second line that is long enough to be cut off at sixty characters",
  "tags": []
}
```
`url-trailing-punct/expected/files.txt`: empty. `url-trailing-punct/expected/subject.txt`:
```
ablage: 20260822T080000Z-0001 a comment with a second line that is long enough to be cut o
```
(Newlines become spaces, the first 60 characters are taken, trailing whitespace
is trimmed. Mid-word cuts are accepted; the rule is deterministic, not pretty.)

`explicit-url/input.json`
```json
{"id":"20260822T080100Z-0002","source":"ablage-cli","title":null,"text":null,"comment":null,"url":"https://forgejo.org/","files":[]}
```
`explicit-url/expected/item.json`
```json
{
  "id": "20260822T080100Z-0002",
  "created_at": "2026-08-22T08:01:00Z",
  "source": "ablage-cli",
  "title": null,
  "url": "https://forgejo.org/",
  "text": null,
  "comment": null,
  "tags": []
}
```
`explicit-url/expected/files.txt`: empty. `explicit-url/expected/subject.txt`:
```
ablage: 20260822T080100Z-0002 https://forgejo.org/
```

`multi-files/input.json`
```json
{"id":"20260822T081500Z-1a2b","source":"ablage-android","title":null,"text":null,"comment":null,"url":null,"files":[{"display_name":"IMG_2041.jpg","mime":"image/jpeg","content":"one"},{"display_name":"IMG_2042.jpg","mime":"image/jpeg","content":"two"},{"display_name":"IMG_2042.jpg","mime":"image/jpeg","content":"three"}]}
```
`multi-files/expected/item.json`
```json
{
  "id": "20260822T081500Z-1a2b",
  "created_at": "2026-08-22T08:15:00Z",
  "source": "ablage-android",
  "title": null,
  "url": null,
  "text": null,
  "comment": null,
  "tags": []
}
```
`multi-files/expected/files.txt`
```
01-IMG_2041.jpg
02-IMG_2042.jpg
03-IMG_2042.jpg
```
`multi-files/expected/subject.txt`
```
ablage: 20260822T081500Z-1a2b 01-IMG_2041.jpg
```

`odd-names/input.json`
```json
{"id":"20260822T082000Z-beef","source":"ablage-cli","title":null,"text":null,"comment":"names","url":null,"files":[{"display_name":null,"mime":"image/png","content":"a"},{"display_name":"Bericht Q3 (final).PDF","mime":"application/pdf","content":"b"},{"display_name":".hidden","mime":null,"content":"c"},{"display_name":"noext","mime":"application/pdf","content":"d"},{"display_name":"Äpfel & Birnen.txt","mime":"text/plain","content":"e"},{"display_name":null,"mime":"application/x-unknown-thing","content":"f"},{"display_name":"","mime":null,"content":"g"}]}
```
`odd-names/expected/item.json`
```json
{
  "id": "20260822T082000Z-beef",
  "created_at": "2026-08-22T08:20:00Z",
  "source": "ablage-cli",
  "title": null,
  "url": null,
  "text": null,
  "comment": "names",
  "tags": []
}
```
`odd-names/expected/files.txt`
```
01-file.png
02-Bericht_Q3__final_.PDF
03-hidden
04-noext.pdf
05-_pfel___Birnen.txt
06-file.bin
07-file.bin
```
`odd-names/expected/subject.txt`
```
ablage: 20260822T082000Z-beef names
```

`long-name/input.json` — the display name is the letter `a` repeated 150 times followed by `.jpg`:
```json
{"id":"20260822T083000Z-0ff0","source":"ablage-android","title":null,"text":null,"comment":null,"url":null,"files":[{"display_name":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.jpg","mime":"image/jpeg","content":"x"}]}
```
`long-name/expected/files.txt` — `01-` + 96 × `a` + `.jpg` (the name without prefix is exactly 100 characters):
```
01-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.jpg
```
`long-name/expected/item.json`
```json
{
  "id": "20260822T083000Z-0ff0",
  "created_at": "2026-08-22T08:30:00Z",
  "source": "ablage-android",
  "title": null,
  "url": null,
  "text": null,
  "comment": null,
  "tags": []
}
```
`long-name/expected/subject.txt` — `ablage: 20260822T083000Z-0ff0 ` followed by the first 60 characters of the file name (`01-` + 57 × `a`):
```
ablage: 20260822T083000Z-0ff0 01-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
```

`empty-invalid/input.json`
```json
{"id":"20260822T084000Z-dead","source":"ablage-cli","title":"only a title","text":null,"comment":null,"url":null,"files":[]}
```
`empty-invalid/expected/invalid`: empty file. (A title alone is not content.)

- [ ] **Step 3: Sanity-check the fixture tree and commit**

Run: `cd ~/Projects/ablage/cli/tests/fixtures && ls -R | head -40 && wc -c long-name/expected/files.txt`
Expected: 8 case directories; `files.txt` of `long-name` is 104 bytes (103 chars + newline).

```bash
cd ~/Projects/ablage && git add cli/tests/fixtures && git commit -m "test(cli): contract fixtures for item layout, naming and commit subject"
```

---

### Task 3: Contract modules — `item` and `naming`

**Files:**
- Create: `cli/src/item.rs`, `cli/src/naming.rs`, `cli/src/lib.rs`, `cli/tests/contract.rs`
- Modify: `cli/src/main.rs` (use the library crate)

**Interfaces:**
- Produces (in `ablage` lib crate):
  - `item::ItemId` — `ItemId::generate(now: DateTime<Utc>) -> ItemId`, `ItemId::parse(&str) -> Result<ItemId>`, `fn as_str(&self) -> &str`, `fn created_at(&self) -> DateTime<Utc>`, `fn relative_dir(&self) -> PathBuf` (= `items/YYYY/MM/<id>`). `ItemId: Ord` by string.
  - `item::Item { id: ItemId, created_at, source: String, title: Option<String>, url: Option<String>, text: Option<String>, comment: Option<String>, tags: Vec<String> }` with `Item::new(id, source, title, url, text, comment) -> Item` (derives `url` from `text` when `url` is `None`), `fn to_json(&self) -> String` (exact contract bytes), `fn from_json(&str) -> Result<Item>`, `fn is_valid(&self, has_files: bool) -> bool`, `fn commit_subject(&self, first_file: Option<&str>) -> String`.
  - `item::first_url(text: &str) -> Option<String>`.
  - `naming::file_name(position: usize, total: usize, display_name: Option<&str>, mime: Option<&str>) -> String`.
  - `naming::extension_for_mime(mime: &str) -> Option<&'static str>`.

- [ ] **Step 1: Write the failing contract test**

```rust
// cli/tests/contract.rs
use ablage::item::{Item, ItemId};
use ablage::naming::file_name;
use serde::Deserialize;
use std::fs;
use std::path::{Path, PathBuf};

#[derive(Deserialize)]
struct Input {
    id: String,
    source: String,
    title: Option<String>,
    text: Option<String>,
    comment: Option<String>,
    url: Option<String>,
    files: Vec<InputFile>,
}

#[derive(Deserialize)]
struct InputFile {
    display_name: Option<String>,
    mime: Option<String>,
    #[allow(dead_code)]
    content: String,
}

fn fixtures() -> Vec<PathBuf> {
    let root = Path::new(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures");
    let mut dirs: Vec<PathBuf> = fs::read_dir(&root)
        .unwrap()
        .map(|e| e.unwrap().path())
        .filter(|p| p.is_dir())
        .collect();
    dirs.sort();
    assert!(dirs.len() >= 8, "expected the fixture cases, found {}", dirs.len());
    dirs
}

#[test]
fn every_fixture_reproduces_item_json_names_and_subject() {
    for case in fixtures() {
        let name = case.file_name().unwrap().to_string_lossy().to_string();
        let input: Input =
            serde_json::from_str(&fs::read_to_string(case.join("input.json")).unwrap()).unwrap();
        let id = ItemId::parse(&input.id).unwrap();
        let item = Item::new(id, input.source, input.title, input.url, input.text, input.comment);

        let names: Vec<String> = input
            .files
            .iter()
            .enumerate()
            .map(|(i, f)| file_name(i + 1, input.files.len(), f.display_name.as_deref(), f.mime.as_deref()))
            .collect();

        if case.join("expected/invalid").exists() {
            assert!(!item.is_valid(!names.is_empty()), "{name}: must be invalid");
            continue;
        }
        assert!(item.is_valid(!names.is_empty()), "{name}: must be valid");

        let expected_json = fs::read_to_string(case.join("expected/item.json")).unwrap();
        assert_eq!(item.to_json(), expected_json, "{name}: item.json");

        let expected_names: Vec<String> = fs::read_to_string(case.join("expected/files.txt"))
            .unwrap()
            .lines()
            .map(str::to_string)
            .collect();
        assert_eq!(names, expected_names, "{name}: file names");

        let expected_subject = fs::read_to_string(case.join("expected/subject.txt")).unwrap();
        assert_eq!(
            item.commit_subject(names.first().map(String::as_str)),
            expected_subject.trim_end_matches('\n'),
            "{name}: commit subject"
        );

        // Round trip: parsing our own output yields the same bytes again.
        assert_eq!(Item::from_json(&item.to_json()).unwrap().to_json(), expected_json);
    }
}

#[test]
fn id_generation_and_parsing() {
    use chrono::{TimeZone, Utc};
    let now = Utc.with_ymd_and_hms(2026, 8, 21, 14, 15, 3).unwrap();
    let id = ItemId::generate(now);
    let s = id.as_str();
    assert_eq!(&s[..16], "20260821T141503Z");
    assert_eq!(s.len(), 21);
    assert!(s[17..].chars().all(|c| c.is_ascii_hexdigit() && !c.is_ascii_uppercase()));
    let parsed = ItemId::parse(s).unwrap();
    assert_eq!(parsed.created_at(), now);
    assert_eq!(parsed.relative_dir(), std::path::PathBuf::from(format!("items/2026/08/{s}")));
    assert!(ItemId::parse("2026-08-21-nope").is_err());
    assert!(ItemId::parse("20260821T141503Z-7F3A").is_err(), "uppercase hex is rejected");
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `cd ~/Projects/ablage/cli && cargo test --test contract 2>&1 | head -5`
Expected: compile error `unresolved import ablage::item` (no lib crate yet).

- [ ] **Step 3: Implement `lib.rs`, `item.rs`, `naming.rs`**

```rust
// cli/src/lib.rs
#![forbid(unsafe_code)]

pub mod item;
pub mod naming;
```

```rust
// cli/src/item.rs
use anyhow::{bail, Context, Result};
use chrono::{DateTime, NaiveDateTime, Utc};
use rand::Rng;
use serde::{Deserialize, Serialize};
use std::path::PathBuf;

/// `<UTC yyyyMMdd'T'HHmmss'Z'>-<4 lowercase hex>`. Lexical order is arrival order.
#[derive(Clone, Debug, PartialEq, Eq, PartialOrd, Ord, Hash, Serialize, Deserialize)]
#[serde(transparent)]
pub struct ItemId(String);

const STAMP_LEN: usize = 16; // 20260821T141503Z
const ID_LEN: usize = STAMP_LEN + 1 + 4;

impl ItemId {
    pub fn generate(now: DateTime<Utc>) -> ItemId {
        let suffix: u16 = rand::rng().random();
        ItemId(format!("{}-{:04x}", now.format("%Y%m%dT%H%M%SZ"), suffix))
    }

    pub fn parse(s: &str) -> Result<ItemId> {
        if s.len() != ID_LEN || s.as_bytes()[STAMP_LEN] != b'-' {
            bail!("not an item id: {s:?}");
        }
        let hex = &s[STAMP_LEN + 1..];
        if !hex.chars().all(|c| c.is_ascii_digit() || ('a'..='f').contains(&c)) {
            bail!("not an item id (suffix must be 4 lowercase hex chars): {s:?}");
        }
        NaiveDateTime::parse_from_str(&s[..STAMP_LEN], "%Y%m%dT%H%M%SZ")
            .with_context(|| format!("not an item id (bad timestamp): {s:?}"))?;
        Ok(ItemId(s.to_string()))
    }

    pub fn as_str(&self) -> &str {
        &self.0
    }

    pub fn created_at(&self) -> DateTime<Utc> {
        NaiveDateTime::parse_from_str(&self.0[..STAMP_LEN], "%Y%m%dT%H%M%SZ")
            .expect("validated in parse/generate")
            .and_utc()
    }

    /// `items/YYYY/MM/<id>` — the shard is derived from the id.
    pub fn relative_dir(&self) -> PathBuf {
        PathBuf::from("items")
            .join(&self.0[..4])
            .join(&self.0[4..6])
            .join(&self.0)
    }
}

impl std::fmt::Display for ItemId {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

/// `item.json`. Field order here IS the contract's key order.
#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
pub struct Item {
    pub id: ItemId,
    pub created_at: String,
    pub source: String,
    pub title: Option<String>,
    pub url: Option<String>,
    pub text: Option<String>,
    pub comment: Option<String>,
    pub tags: Vec<String>,
}

impl Item {
    pub fn new(
        id: ItemId,
        source: String,
        title: Option<String>,
        url: Option<String>,
        text: Option<String>,
        comment: Option<String>,
    ) -> Item {
        let url = url.or_else(|| text.as_deref().and_then(first_url));
        let created_at = id.created_at().format("%Y-%m-%dT%H:%M:%SZ").to_string();
        Item { id, created_at, source, title, url, text, comment, tags: Vec::new() }
    }

    /// Exact contract bytes: two-space indent, key order as declared, trailing newline.
    pub fn to_json(&self) -> String {
        let mut s = serde_json::to_string_pretty(self).expect("Item always serialises");
        s.push('\n');
        s
    }

    pub fn from_json(s: &str) -> Result<Item> {
        serde_json::from_str(s).context("item.json does not parse")
    }

    /// A title alone is not content.
    pub fn is_valid(&self, has_files: bool) -> bool {
        has_files || self.text.is_some() || self.url.is_some() || self.comment.is_some()
    }

    /// `ablage: <id> <first 60 chars of comment, else url, else first file name>`.
    /// Newlines become spaces; trailing whitespace is trimmed; no detail → no trailing space.
    pub fn commit_subject(&self, first_file: Option<&str>) -> String {
        let detail = self
            .comment
            .as_deref()
            .or(self.url.as_deref())
            .or(first_file)
            .map(|d| d.replace(['\n', '\r'], " "))
            .map(|d| d.chars().take(60).collect::<String>().trim_end().to_string())
            .filter(|d| !d.is_empty());
        match detail {
            Some(d) => format!("ablage: {} {}", self.id, d),
            None => format!("ablage: {}", self.id),
        }
    }
}

/// First whitespace-separated token that starts with `http://` or `https://`,
/// with enclosing punctuation stripped. Deliberately not a URL parser.
pub fn first_url(text: &str) -> Option<String> {
    const LEADING: &[char] = &['(', '<', '[', '{', '"', '\''];
    const TRAILING: &[char] = &['.', ',', ';', ':', '!', '?', ')', ']', '}', '>', '"', '\''];
    text.split_whitespace()
        .map(|tok| tok.trim_start_matches(LEADING))
        .find(|tok| tok.starts_with("http://") || tok.starts_with("https://"))
        .map(|tok| tok.trim_end_matches(TRAILING).to_string())
        .filter(|u| u.len() > "https://".len())
}
```

```rust
// cli/src/naming.rs

/// `<NN>-<name>`: NN is the 1-based share position, two digits, widening to
/// three from the 100th file on (so a share of 150 files sorts correctly).
pub fn file_name(position: usize, total: usize, display_name: Option<&str>, mime: Option<&str>) -> String {
    let width = if total >= 100 { 3 } else { 2 };
    format!("{position:0width$}-{}", base_name(display_name, mime))
}

const MAX_NAME: usize = 100;

fn base_name(display_name: Option<&str>, mime: Option<&str>) -> String {
    let sanitised = display_name.map(sanitise).filter(|s| !s.is_empty());
    let mime_ext = mime.and_then(extension_for_mime);
    let name = match sanitised {
        None => format!("file.{}", mime_ext.unwrap_or("bin")),
        Some(s) => match (split_extension(&s), mime_ext) {
            (None, Some(ext)) => format!("{s}.{ext}"),
            _ => s,
        },
    };
    cap(&name)
}

/// Every character outside `[A-Za-z0-9._-]` becomes `_`; leading dots are stripped.
fn sanitise(name: &str) -> String {
    name.chars()
        .map(|c| if c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-') { c } else { '_' })
        .collect::<String>()
        .trim_start_matches('.')
        .to_string()
}

/// `("stem", "ext")` when the name has a non-empty extension.
fn split_extension(name: &str) -> Option<(&str, &str)> {
    let dot = name.rfind('.')?;
    let (stem, ext) = (&name[..dot], &name[dot + 1..]);
    if stem.is_empty() || ext.is_empty() { None } else { Some((stem, ext)) }
}

/// Cap at 100 characters, keeping the extension.
fn cap(name: &str) -> String {
    if name.chars().count() <= MAX_NAME {
        return name.to_string();
    }
    match split_extension(name) {
        Some((stem, ext)) if ext.len() + 1 < MAX_NAME => {
            let keep = MAX_NAME - ext.len() - 1;
            format!("{}.{ext}", stem.chars().take(keep).collect::<String>())
        }
        _ => name.chars().take(MAX_NAME).collect(),
    }
}

/// The same table must exist in the Android app. Unknown → `None` → `bin`.
pub fn extension_for_mime(mime: &str) -> Option<&'static str> {
    Some(match mime.to_ascii_lowercase().as_str() {
        "image/jpeg" => "jpg",
        "image/png" => "png",
        "image/gif" => "gif",
        "image/webp" => "webp",
        "image/heic" => "heic",
        "image/heif" => "heif",
        "image/svg+xml" => "svg",
        "application/pdf" => "pdf",
        "text/plain" => "txt",
        "text/html" => "html",
        "text/markdown" => "md",
        "text/csv" => "csv",
        "application/json" => "json",
        "application/zip" => "zip",
        "video/mp4" => "mp4",
        "video/quicktime" => "mov",
        "video/webm" => "webm",
        "audio/mpeg" => "mp3",
        "audio/mp4" => "m4a",
        "audio/ogg" => "ogg",
        "audio/wav" | "audio/x-wav" => "wav",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" => "docx",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" => "xlsx",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" => "pptx",
        "application/vnd.oasis.opendocument.text" => "odt",
        "application/epub+zip" => "epub",
        _ => return None,
    })
}
```

In `cli/src/main.rs` add `use ablage as _;` is unnecessary — the binary simply does not use the lib yet. Leave `main.rs` unchanged.

- [ ] **Step 4: Run the contract tests**

Run: `cd ~/Projects/ablage/cli && cargo test --test contract`
Expected: `test every_fixture_reproduces_item_json_names_and_subject ... ok`, `test id_generation_and_parsing ... ok`. (`rand` 0.9 API: `rand::rng()` and `Rng::random()`; the 0.8 names `thread_rng`/`gen` are gone.)

- [ ] **Step 5: Clippy, commit**

Run: `cargo clippy --all-targets -- -D warnings`
Expected: clean.

```bash
cd ~/Projects/ablage && git add cli && git commit -m "feat(cli): item id, item.json and file naming per contract fixtures"
```

---

### Task 4: `git` wrapper, repository access, and `ablage post`

**Files:**
- Create: `cli/src/git.rs`, `cli/src/repo.rs`, `cli/src/exit.rs`, `cli/src/cmd/mod.rs`, `cli/src/cmd/post.rs`, `cli/tests/common/mod.rs`
- Modify: `cli/src/lib.rs`, `cli/src/main.rs`, `cli/tests/cli.rs`

**Interfaces:**
- Consumes: `item::{Item, ItemId}`, `naming::file_name` (Task 3).
- Produces:
  - `exit::Failure { code: i32, message: String }` with constructors `Failure::not_found(msg)` (1), `Failure::usage(msg)` (2), `Failure::git(msg)` (3), `Failure::other(anyhow::Error)` (3); `type CmdResult = Result<(), Failure>`.
  - `git::Git { dir: PathBuf }` — `Git::new(dir)`, `fn run(&self, args: &[&str]) -> Result<String, Failure>` (stdout, trimmed; non-zero exit → `Failure::git` carrying stderr), `Git::preflight() -> Result<String, Failure>` (`git --version`, hint on missing).
  - `repo::Repo { root: PathBuf, git: Git }` — `Repo::open(root: Option<PathBuf>) -> Result<Repo, Failure>` (arg → `$ABLAGE_DIR` → `~/ablage`; must contain `.git`), `fn item_dir(&self, id: &ItemId) -> PathBuf`, `fn list_ids(&self) -> Result<Vec<ItemId>, Failure>` (sorted, from `items/*/*/*/item.json`), `fn read_item(&self, id) -> Result<Item, Failure>`, `fn write_item(&self, item: &Item, files: &[(String, Vec<u8>)]) -> Result<(), Failure>` (names already final), `fn commit_item(&self, item: &Item, first_file: Option<&str>) -> Result<String, Failure>` (`git add` + `git commit`, returns sha).
  - CLI: `ablage post [-c COMMENT] [-u URL] [-t TITLE] [--text TEXT] [--no-push] [FILE…]`, global `--repo PATH`.
  - Test helper `common::Remote` (temp bare remote with `main`) and `common::ablage(remote_clone, state_dir) -> Command`.

- [ ] **Step 1: Write the failing integration test**

```rust
// cli/tests/common/mod.rs
#![allow(dead_code)]
use std::fs;
use std::path::{Path, PathBuf};
use std::process::{Command, Output};

pub struct Sandbox {
    pub tmp: PathBuf,
    pub remote: PathBuf, // bare
    pub clone: PathBuf,  // working clone the CLI operates on
    pub state: PathBuf,  // cursor dir
}

fn git(cwd: &Path, args: &[&str]) -> String {
    let out = Command::new("git")
        .args(args)
        .current_dir(cwd)
        .env("GIT_AUTHOR_NAME", "Test")
        .env("GIT_AUTHOR_EMAIL", "test@example.invalid")
        .env("GIT_COMMITTER_NAME", "Test")
        .env("GIT_COMMITTER_EMAIL", "test@example.invalid")
        .output()
        .expect("git runs");
    assert!(out.status.success(), "git {args:?} failed: {}", String::from_utf8_lossy(&out.stderr));
    String::from_utf8(out.stdout).unwrap().trim().to_string()
}

impl Sandbox {
    /// A bare remote whose `main` has one empty commit, a clone of it, and an empty state dir.
    pub fn new(tag: &str) -> Sandbox {
        let tmp = std::env::temp_dir().join(format!("ablage-test-{tag}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&tmp);
        fs::create_dir_all(&tmp).unwrap();
        let remote = tmp.join("remote.git");
        git(&tmp, &["init", "--bare", "-b", "main", remote.to_str().unwrap()]);
        let seed = tmp.join("seed");
        git(&tmp, &["clone", "-q", remote.to_str().unwrap(), seed.to_str().unwrap()]);
        git(&seed, &["commit", "-q", "--allow-empty", "-m", "init"]);
        git(&seed, &["push", "-q", "origin", "main"]);
        let clone = tmp.join("clone");
        git(&tmp, &["clone", "-q", remote.to_str().unwrap(), clone.to_str().unwrap()]);
        let state = tmp.join("state");
        fs::create_dir_all(&state).unwrap();
        Sandbox { tmp, remote, clone, state }
    }

    pub fn ablage(&self) -> Command {
        let mut c = Command::new(env!("CARGO_BIN_EXE_ablage"));
        c.env("ABLAGE_DIR", &self.clone)
            .env("ABLAGE_STATE_DIR", &self.state)
            .env("GIT_AUTHOR_NAME", "Test")
            .env("GIT_AUTHOR_EMAIL", "test@example.invalid")
            .env("GIT_COMMITTER_NAME", "Test")
            .env("GIT_COMMITTER_EMAIL", "test@example.invalid")
            .env_remove("HOME"); // the CLI must not fall back to ~/ablage in tests
        c
    }

    pub fn run(&self, args: &[&str]) -> Output {
        self.ablage().args(args).output().expect("ablage runs")
    }

    pub fn ok(&self, args: &[&str]) -> String {
        let out = self.run(args);
        assert!(out.status.success(), "ablage {args:?} failed:\n{}", String::from_utf8_lossy(&out.stderr));
        String::from_utf8(out.stdout).unwrap()
    }

    pub fn git_remote(&self, args: &[&str]) -> String {
        git(&self.remote, args)
    }

    pub fn git_clone(&self, args: &[&str]) -> String {
        git(&self.clone, args)
    }

    /// A fresh clone of the remote, for asserting what was pushed.
    pub fn fresh_clone(&self, name: &str) -> PathBuf {
        let dir = self.tmp.join(name);
        git(&self.tmp, &["clone", "-q", self.remote.to_str().unwrap(), dir.to_str().unwrap()]);
        dir
    }
}
```

```rust
// cli/tests/cli.rs  — replace the whole file
mod common;
use common::Sandbox;
use std::fs;

#[test]
fn version_prints_crate_version() {
    let sb = Sandbox::new("version");
    let text = sb.ok(&["--version"]);
    assert!(text.starts_with("ablage 0.1.0"), "got {text:?}");
}

#[test]
fn post_writes_item_commits_and_pushes() {
    let sb = Sandbox::new("post");
    let attachment = sb.tmp.join("IMG_2041.jpg");
    fs::write(&attachment, b"jpeg-bytes").unwrap();

    let stdout = sb.ok(&["post", "-c", "a comment", "--text", "see https://example.com/x.", attachment.to_str().unwrap()]);
    let id = stdout.trim();
    assert_eq!(id.len(), 21, "post prints the new id, got {stdout:?}");

    let verify = sb.fresh_clone("verify");
    let dir = verify.join("items").join(&id[..4]).join(&id[4..6]).join(id);
    let json = fs::read_to_string(dir.join("item.json")).unwrap();
    assert!(json.contains("\"comment\": \"a comment\""));
    assert!(json.contains("\"url\": \"https://example.com/x\""));
    assert!(json.contains("\"source\": \"ablage-cli\""));
    assert_eq!(fs::read(dir.join("files/01-IMG_2041.jpg")).unwrap(), b"jpeg-bytes");

    let subject = common_git_log_subject(&verify);
    assert_eq!(subject, format!("ablage: {id} a comment"));
}

#[test]
fn post_refuses_an_empty_item_with_exit_2() {
    let sb = Sandbox::new("post-empty");
    let out = sb.run(&["post", "-t", "title only"]);
    assert_eq!(out.status.code(), Some(2));
    assert!(String::from_utf8_lossy(&out.stderr).contains("nothing to store"));
    assert_eq!(sb.git_clone(&["status", "--porcelain"]), "", "no stray files");
}

#[test]
fn post_without_push_leaves_the_remote_untouched() {
    let sb = Sandbox::new("post-nopush");
    let before = sb.git_remote(&["rev-parse", "main"]);
    sb.ok(&["post", "--no-push", "-c", "local only"]);
    assert_eq!(sb.git_remote(&["rev-parse", "main"]), before);
    assert_ne!(sb.git_clone(&["rev-parse", "HEAD"]), before);
}

fn common_git_log_subject(dir: &std::path::Path) -> String {
    let out = std::process::Command::new("git")
        .args(["log", "-1", "--format=%s"])
        .current_dir(dir)
        .output()
        .unwrap();
    String::from_utf8(out.stdout).unwrap().trim().to_string()
}
```

- [ ] **Step 2: Run to verify it fails**

Run: `cd ~/Projects/ablage/cli && cargo test --test cli 2>&1 | tail -5`
Expected: `post_*` tests fail — `ablage post` is an unknown subcommand (exit 2, stderr from clap).

- [ ] **Step 3: Implement exit codes, git wrapper, repo, post**

```rust
// cli/src/exit.rs
use std::fmt;

/// 0 ok · 1 drained / not found · 2 usage · 3 git failure.
#[derive(Debug)]
pub struct Failure {
    pub code: i32,
    pub message: String,
}

pub type CmdResult = Result<(), Failure>;

impl Failure {
    pub fn not_found(m: impl Into<String>) -> Failure { Failure { code: 1, message: m.into() } }
    pub fn usage(m: impl Into<String>) -> Failure { Failure { code: 2, message: m.into() } }
    pub fn git(m: impl Into<String>) -> Failure { Failure { code: 3, message: m.into() } }
    pub fn other(e: anyhow::Error) -> Failure { Failure { code: 3, message: format!("{e:#}") } }
}

impl fmt::Display for Failure {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result { f.write_str(&self.message) }
}

impl From<anyhow::Error> for Failure {
    fn from(e: anyhow::Error) -> Failure { Failure::other(e) }
}

impl From<std::io::Error> for Failure {
    fn from(e: std::io::Error) -> Failure { Failure::other(e.into()) }
}
```

```rust
// cli/src/git.rs
use crate::exit::Failure;
use std::path::{Path, PathBuf};
use std::process::Command;

/// `git` as a subprocess. Never linked.
#[derive(Clone, Debug)]
pub struct Git {
    pub dir: PathBuf,
}

impl Git {
    pub fn new(dir: impl Into<PathBuf>) -> Git {
        Git { dir: dir.into() }
    }

    /// `git --version`, or a failure with an install hint.
    pub fn preflight() -> Result<String, Failure> {
        match Command::new("git").arg("--version").output() {
            Ok(out) if out.status.success() => Ok(String::from_utf8_lossy(&out.stdout).trim().to_string()),
            Ok(out) => Err(Failure::git(format!("git --version failed: {}", String::from_utf8_lossy(&out.stderr)))),
            Err(e) => Err(Failure::git(format!(
                "git is not installed or not on PATH ({e}); install it with your package manager (e.g. `dnf install git`)"
            ))),
        }
    }

    /// Runs git in `dir`; trimmed stdout on success, `Failure::git` with stderr otherwise.
    pub fn run(&self, args: &[&str]) -> Result<String, Failure> {
        let out = self.spawn(args)?;
        if out.status.success() {
            Ok(String::from_utf8_lossy(&out.stdout).trim().to_string())
        } else {
            Err(Failure::git(format!(
                "git {} failed (exit {}):\n{}",
                args.join(" "),
                out.status.code().unwrap_or(-1),
                String::from_utf8_lossy(&out.stderr).trim()
            )))
        }
    }

    fn spawn(&self, args: &[&str]) -> Result<std::process::Output, Failure> {
        Command::new("git")
            .args(args)
            .current_dir(&self.dir)
            .output()
            .map_err(|e| Failure::git(format!("cannot run git in {}: {e}", self.dir.display())))
    }

    pub fn dir(&self) -> &Path {
        &self.dir
    }
}
```

```rust
// cli/src/repo.rs
use crate::exit::Failure;
use crate::git::Git;
use crate::item::{Item, ItemId};
use std::fs;
use std::path::{Path, PathBuf};

/// The local clone of the ablage repository.
pub struct Repo {
    pub root: PathBuf,
    pub git: Git,
}

impl Repo {
    /// `--repo` → `$ABLAGE_DIR` → `~/ablage`. Must be a git working tree.
    pub fn open(explicit: Option<PathBuf>) -> Result<Repo, Failure> {
        let root = explicit
            .or_else(|| std::env::var_os("ABLAGE_DIR").map(PathBuf::from))
            .or_else(|| std::env::var_os("HOME").map(|h| PathBuf::from(h).join("ablage")))
            .ok_or_else(|| Failure::usage("no repository: pass --repo, set ABLAGE_DIR, or have a HOME"))?;
        if !root.join(".git").exists() {
            return Err(Failure::usage(format!(
                "{} is not a git working tree; clone the ablage repository there or pass --repo",
                root.display()
            )));
        }
        Ok(Repo { git: Git::new(&root), root })
    }

    pub fn item_dir(&self, id: &ItemId) -> PathBuf {
        self.root.join(id.relative_dir())
    }

    /// Every id under `items/*/*/*/item.json`, sorted (= arrival order).
    pub fn list_ids(&self) -> Result<Vec<ItemId>, Failure> {
        let mut ids = Vec::new();
        let items = self.root.join("items");
        if !items.is_dir() {
            return Ok(ids);
        }
        for year in dirs(&items)? {
            for month in dirs(&year)? {
                for item in dirs(&month)? {
                    if item.join("item.json").is_file() {
                        let name = item.file_name().unwrap().to_string_lossy();
                        if let Ok(id) = ItemId::parse(&name) {
                            ids.push(id);
                        }
                    }
                }
            }
        }
        ids.sort();
        Ok(ids)
    }

    pub fn read_item(&self, id: &ItemId) -> Result<Item, Failure> {
        let path = self.item_dir(id).join("item.json");
        let text = fs::read_to_string(&path)
            .map_err(|_| Failure::not_found(format!("no item {id} ({} missing)", path.display())))?;
        Item::from_json(&text).map_err(Failure::other)
    }

    /// Writes `item.json` and `files/<name>` (names already final). Fails if the directory exists.
    pub fn write_item(&self, item: &Item, files: &[(String, Vec<u8>)]) -> Result<(), Failure> {
        let dir = self.item_dir(&item.id);
        if dir.exists() {
            return Err(Failure::usage(format!("item directory already exists: {}", dir.display())));
        }
        fs::create_dir_all(&dir)?;
        fs::write(dir.join("item.json"), item.to_json())?;
        if !files.is_empty() {
            let files_dir = dir.join("files");
            fs::create_dir(&files_dir)?;
            for (name, bytes) in files {
                fs::write(files_dir.join(name), bytes)?;
            }
        }
        Ok(())
    }

    /// `git add <item dir> && git commit`; returns the new commit sha.
    pub fn commit_item(&self, item: &Item, first_file: Option<&str>) -> Result<String, Failure> {
        let rel = item.id.relative_dir();
        let rel = rel.to_str().expect("ascii path");
        self.git.run(&["add", "--", rel])?;
        self.git.run(&["commit", "-q", "-m", &item.commit_subject(first_file), "--", rel])?;
        self.git.run(&["rev-parse", "HEAD"])
    }
}

fn dirs(parent: &Path) -> Result<Vec<PathBuf>, Failure> {
    let mut v: Vec<PathBuf> = fs::read_dir(parent)?
        .filter_map(|e| e.ok().map(|e| e.path()))
        .filter(|p| p.is_dir())
        .collect();
    v.sort();
    Ok(v)
}
```

```rust
// cli/src/cmd/mod.rs
pub mod post;
```

```rust
// cli/src/cmd/post.rs
use crate::exit::{CmdResult, Failure};
use crate::item::{Item, ItemId};
use crate::naming::file_name;
use crate::repo::Repo;
use std::fs;
use std::path::PathBuf;

pub struct PostArgs {
    pub comment: Option<String>,
    pub url: Option<String>,
    pub title: Option<String>,
    pub text: Option<String>,
    pub files: Vec<PathBuf>,
    pub no_push: bool,
}

/// Creates an item exactly as the app would, commits on the current branch, pushes.
/// Prints the new id on stdout.
pub fn run(repo: &Repo, args: PostArgs) -> CmdResult {
    let mut files: Vec<(String, Vec<u8>)> = Vec::with_capacity(args.files.len());
    let total = args.files.len();
    for (i, path) in args.files.iter().enumerate() {
        let bytes = fs::read(path)
            .map_err(|e| Failure::usage(format!("cannot read {}: {e}", path.display())))?;
        let display = path.file_name().map(|n| n.to_string_lossy().to_string());
        files.push((file_name(i + 1, total, display.as_deref(), None), bytes));
    }

    let id = ItemId::generate(chrono::Utc::now());
    let item = Item::new(id, "ablage-cli".to_string(), args.title, args.url, args.text, args.comment);
    if !item.is_valid(!files.is_empty()) {
        return Err(Failure::usage("nothing to store: give --text, --url, -c/--comment, or at least one FILE"));
    }

    repo.write_item(&item, &files)?;
    repo.commit_item(&item, files.first().map(|(n, _)| n.as_str()))?;
    if !args.no_push {
        repo.git.run(&["push", "-q", "origin", "HEAD"])?;
    }
    println!("{}", item.id);
    Ok(())
}
```

```rust
// cli/src/lib.rs — replace
#![forbid(unsafe_code)]

pub mod cmd;
pub mod exit;
pub mod git;
pub mod item;
pub mod naming;
pub mod repo;
```

```rust
// cli/src/main.rs — replace
#![forbid(unsafe_code)]

use ablage::cmd;
use ablage::exit::{CmdResult, Failure};
use ablage::git::Git;
use ablage::repo::Repo;
use clap::{Parser, Subcommand};
use std::path::PathBuf;

#[derive(Parser)]
#[command(name = "ablage", version, about = "Drain items shared from a phone into a git repository")]
struct Cli {
    /// Path of the local clone (default: $ABLAGE_DIR, then ~/ablage)
    #[arg(long, global = true)]
    repo: Option<PathBuf>,
    #[command(subcommand)]
    command: Command,
}

#[derive(Subcommand)]
enum Command {
    /// Create an item exactly as the app would, commit, push
    Post {
        #[arg(short, long)]
        comment: Option<String>,
        #[arg(short, long)]
        url: Option<String>,
        #[arg(short, long)]
        title: Option<String>,
        #[arg(long)]
        text: Option<String>,
        /// Commit locally only
        #[arg(long)]
        no_push: bool,
        /// Files to attach, in order
        files: Vec<PathBuf>,
    },
}

fn run(cli: Cli) -> CmdResult {
    Git::preflight()?;
    let repo = Repo::open(cli.repo)?;
    match cli.command {
        Command::Post { comment, url, title, text, no_push, files } => cmd::post::run(
            &repo,
            cmd::post::PostArgs { comment, url, title, text, files, no_push },
        ),
    }
}

fn main() {
    let cli = Cli::parse();
    if let Err(Failure { code, message }) = run(cli) {
        if !message.is_empty() {
            eprintln!("ablage: {message}");
        }
        std::process::exit(code);
    }
}
```

- [ ] **Step 4: Run the tests**

Run: `cd ~/Projects/ablage/cli && cargo test 2>&1 | grep -E "^test |test result"`
Expected: all of `version_prints_crate_version`, `post_writes_item_commits_and_pushes`, `post_refuses_an_empty_item_with_exit_2`, `post_without_push_leaves_the_remote_untouched`, and the two contract tests `ok`.

- [ ] **Step 5: Clippy and commit**

Run: `cargo clippy --all-targets -- -D warnings`

```bash
cd ~/Projects/ablage && git add cli && git commit -m "feat(cli): git subprocess wrapper, repo access, ablage post"
```

---

### Task 5: `ablage ls` and `ablage show`

**Files:**
- Create: `cli/src/cmd/ls.rs`, `cli/src/cmd/show.rs`
- Modify: `cli/src/cmd/mod.rs`, `cli/src/main.rs`, `cli/src/repo.rs`, `cli/tests/cli.rs`

**Interfaces:**
- Consumes: `Repo::{list_ids, read_item, item_dir}`, `Git::run`.
- Produces:
  - `repo::FileEntry { name: String, path: PathBuf, size: u64, blob: String }` and `Repo::list_files(&self, id) -> Result<Vec<FileEntry>, Failure>` (from `git ls-tree -l HEAD -- <dir>/files/`, sorted by name).
  - CLI `ls [--after ID] [--json]`: one id per line; `--json` → one compact `item.json` object per line.
  - CLI `show ID [--json]`: human: the pretty `item.json` then `files:` lines `  <name>  <size> B  <blob>  <abs path>`; `--json`: `{"item": {...}, "dir": "<abs>", "files": [{"name","path","size","blob"}]}`.

- [ ] **Step 1: Write the failing tests** (append to `cli/tests/cli.rs`)

```rust
#[test]
fn ls_lists_ids_in_order_and_after_filters() {
    let sb = Sandbox::new("ls");
    let a = sb.ok(&["post", "--no-push", "-c", "first"]).trim().to_string();
    std::thread::sleep(std::time::Duration::from_millis(1100)); // ids have second precision
    let b = sb.ok(&["post", "--no-push", "-c", "second"]).trim().to_string();
    assert!(a < b);

    assert_eq!(sb.ok(&["ls"]), format!("{a}\n{b}\n"));
    assert_eq!(sb.ok(&["ls", "--after", &a]), format!("{b}\n"));
    assert_eq!(sb.ok(&["ls", "--after", &b]), "");

    let json = sb.ok(&["ls", "--json"]);
    let lines: Vec<&str> = json.lines().collect();
    assert_eq!(lines.len(), 2);
    let first: serde_json::Value = serde_json::from_str(lines[0]).unwrap();
    assert_eq!(first["id"], a);
    assert_eq!(first["comment"], "first");
}

#[test]
fn show_prints_item_and_files_with_size_and_blob() {
    let sb = Sandbox::new("show");
    let f = sb.tmp.join("note.txt");
    fs::write(&f, b"hello\n").unwrap();
    let id = sb.ok(&["post", "--no-push", "-c", "c", f.to_str().unwrap()]).trim().to_string();

    let human = sb.ok(&["show", &id]);
    assert!(human.contains("\"comment\": \"c\""));
    assert!(human.contains("01-note.txt"));
    assert!(human.contains("6 B"));

    let json: serde_json::Value = serde_json::from_str(&sb.ok(&["show", &id, "--json"])).unwrap();
    assert_eq!(json["item"]["id"], id);
    assert_eq!(json["files"][0]["name"], "01-note.txt");
    assert_eq!(json["files"][0]["size"], 6);
    // `git hash-object` of "hello\n" is a well-known sha
    assert_eq!(json["files"][0]["blob"], "ce013625030ba8dba906f756967f9e9ca394464a");
    let path = json["files"][0]["path"].as_str().unwrap();
    assert!(std::path::Path::new(path).is_absolute() && path.ends_with("01-note.txt"));
    assert!(json["dir"].as_str().unwrap().ends_with(&id));
}

#[test]
fn show_unknown_id_exits_1() {
    let sb = Sandbox::new("show-missing");
    let out = sb.run(&["show", "20260101T000000Z-0000"]);
    assert_eq!(out.status.code(), Some(1));
}
```

Add `serde_json = "1.0"` under `[dev-dependencies]` in `cli/Cargo.toml`.

- [ ] **Step 2: Run to verify failure**

Run: `cd ~/Projects/ablage/cli && cargo test --test cli ls_ show_ 2>&1 | tail -5`
Expected: the three new tests fail (unknown subcommand).

- [ ] **Step 3: Implement**

Add to `cli/src/repo.rs`:

```rust
#[derive(Debug, serde::Serialize)]
pub struct FileEntry {
    pub name: String,
    pub path: PathBuf,
    pub size: u64,
    pub blob: String,
}

impl Repo {
    /// Files of an item as committed at HEAD: `git ls-tree -l` gives size and blob id for free.
    pub fn list_files(&self, id: &ItemId) -> Result<Vec<FileEntry>, Failure> {
        let rel = id.relative_dir().join("files");
        let rel = rel.to_str().expect("ascii path").to_string();
        let abs_dir = self.root.join(&rel);
        if !abs_dir.is_dir() {
            return Ok(Vec::new());
        }
        // Lines: `100644 blob <sha> <size>\t<path>`
        let out = self.git.run(&["ls-tree", "-l", "HEAD", "--", &format!("{rel}/")])?;
        let mut entries = Vec::new();
        for line in out.lines() {
            let (meta, path) = match line.split_once('\t') {
                Some(x) => x,
                None => continue,
            };
            let cols: Vec<&str> = meta.split_whitespace().collect();
            if cols.len() != 4 || cols[1] != "blob" {
                continue;
            }
            let name = path.rsplit('/').next().unwrap_or(path).to_string();
            entries.push(FileEntry {
                path: self.root.join(path),
                name,
                size: cols[3].parse().unwrap_or(0),
                blob: cols[2].to_string(),
            });
        }
        entries.sort_by(|a, b| a.name.cmp(&b.name));
        Ok(entries)
    }
}
```

```rust
// cli/src/cmd/ls.rs
use crate::exit::CmdResult;
use crate::item::ItemId;
use crate::repo::Repo;

pub fn run(repo: &Repo, after: Option<ItemId>, json: bool) -> CmdResult {
    for id in repo.list_ids()? {
        if after.as_ref().is_some_and(|a| id <= *a) {
            continue;
        }
        if json {
            let item = repo.read_item(&id)?;
            println!("{}", serde_json::to_string(&item).expect("Item serialises"));
        } else {
            println!("{id}");
        }
    }
    Ok(())
}
```

```rust
// cli/src/cmd/show.rs
use crate::exit::CmdResult;
use crate::item::ItemId;
use crate::repo::Repo;

pub fn run(repo: &Repo, id: &ItemId, json: bool) -> CmdResult {
    let item = repo.read_item(id)?;
    let files = repo.list_files(id)?;
    let dir = repo.item_dir(id);
    if json {
        let doc = serde_json::json!({ "item": item, "dir": dir, "files": files });
        println!("{}", serde_json::to_string(&doc).expect("serialises"));
        return Ok(());
    }
    print!("{}", item.to_json());
    if !files.is_empty() {
        println!("files:");
        for f in &files {
            println!("  {}  {} B  {}  {}", f.name, f.size, f.blob, f.path.display());
        }
    }
    Ok(())
}
```

In `cli/src/cmd/mod.rs` add `pub mod ls; pub mod show;`. In `cli/src/main.rs` add the variants and dispatch:

```rust
    /// List item ids in arrival order
    Ls {
        /// Only ids greater than this one
        #[arg(long)]
        after: Option<String>,
        /// One item.json object per line
        #[arg(long)]
        json: bool,
    },
    /// Show one item and its files
    Show {
        id: String,
        #[arg(long)]
        json: bool,
    },
```

```rust
        Command::Ls { after, json } => {
            let after = after.map(|a| ItemId::parse(&a).map_err(|e| Failure::usage(e.to_string()))).transpose()?;
            cmd::ls::run(&repo, after, json)
        }
        Command::Show { id, json } => {
            let id = ItemId::parse(&id).map_err(|e| Failure::usage(e.to_string()))?;
            cmd::show::run(&repo, &id, json)
        }
```

with `use ablage::item::ItemId;` at the top of `main.rs`. `serde_json` is already a dependency; `FileEntry` derives `serde::Serialize` above, and `ItemId`/`Item` already do.

- [ ] **Step 4: Run tests, clippy, commit**

Run: `cd ~/Projects/ablage/cli && cargo test 2>&1 | grep -E "^test |test result" && cargo clippy --all-targets -- -D warnings`
Expected: all tests `ok`, including the three new ones; clippy clean.

```bash
cd ~/Projects/ablage && git add cli && git commit -m "feat(cli): ablage ls and show"
```

---

### Task 6: Cursors — `ablage next` and `ablage ack`

**Files:**
- Create: `cli/src/cursor.rs`, `cli/src/cmd/next.rs`, `cli/src/cmd/ack.rs`
- Modify: `cli/src/lib.rs`, `cli/src/cmd/mod.rs`, `cli/src/main.rs`, `cli/tests/cli.rs`

**Interfaces:**
- Produces:
  - `cursor::CursorStore` — `CursorStore::open() -> Result<CursorStore, Failure>` (dir = `$ABLAGE_STATE_DIR` → `$XDG_STATE_HOME/ablage/cursors` → `~/.local/state/ablage/cursors`), `fn get(&self, consumer: &str) -> Result<Option<ItemId>, Failure>`, `fn set(&self, consumer: &str, id: &ItemId) -> Result<(), Failure>`, `fn list(&self) -> Result<Vec<(String, ItemId)>, Failure>`, `fn validate_name(consumer: &str) -> Result<(), Failure>` (`[A-Za-z0-9_-]{1,64}`).
  - CLI `next CONSUMER [--json]`: prints the first id greater than the cursor (or the item JSON with `--json`); exit 1, nothing on stdout, when drained.
  - CLI `ack CONSUMER ID [--force]`: writes the cursor; exit 2 when `ID` is not greater than the current cursor unless `--force`; exit 1 when the item does not exist.

- [ ] **Step 1: Write the failing tests** (append to `cli/tests/cli.rs`)

```rust
#[test]
fn next_and_ack_walk_the_queue_per_consumer() {
    let sb = Sandbox::new("next");
    let a = sb.ok(&["post", "--no-push", "-c", "a"]).trim().to_string();
    std::thread::sleep(std::time::Duration::from_millis(1100));
    let b = sb.ok(&["post", "--no-push", "-c", "b"]).trim().to_string();

    assert_eq!(sb.ok(&["next", "kb-ingest"]).trim(), a);
    assert_eq!(sb.ok(&["next", "kb-ingest"]).trim(), a, "next is idempotent until ack");
    sb.ok(&["ack", "kb-ingest", &a]);
    assert_eq!(sb.ok(&["next", "kb-ingest"]).trim(), b);
    sb.ok(&["ack", "kb-ingest", &b]);

    let drained = sb.run(&["next", "kb-ingest"]);
    assert_eq!(drained.status.code(), Some(1));
    assert_eq!(String::from_utf8_lossy(&drained.stdout), "");

    // A second consumer is unaffected.
    assert_eq!(sb.ok(&["next", "backup"]).trim(), a);

    // --json yields the item.
    let json: serde_json::Value = serde_json::from_str(&sb.ok(&["next", "backup", "--json"])).unwrap();
    assert_eq!(json["comment"], "a");

    // Cursor file is one line with the id, where ABLAGE_STATE_DIR points.
    assert_eq!(fs::read_to_string(sb.state.join("kb-ingest")).unwrap(), format!("{b}\n"));
}

#[test]
fn ack_refuses_to_move_backwards_unless_forced() {
    let sb = Sandbox::new("ack-back");
    let a = sb.ok(&["post", "--no-push", "-c", "a"]).trim().to_string();
    std::thread::sleep(std::time::Duration::from_millis(1100));
    let b = sb.ok(&["post", "--no-push", "-c", "b"]).trim().to_string();
    sb.ok(&["ack", "kb-ingest", &b]);
    assert_eq!(sb.run(&["ack", "kb-ingest", &a]).status.code(), Some(2));
    sb.ok(&["ack", "kb-ingest", &a, "--force"]);
    assert_eq!(sb.ok(&["next", "kb-ingest"]).trim(), b);
}

#[test]
fn ack_of_unknown_item_exits_1_and_bad_consumer_name_exits_2() {
    let sb = Sandbox::new("ack-bad");
    assert_eq!(sb.run(&["ack", "kb-ingest", "20260101T000000Z-0000"]).status.code(), Some(1));
    assert_eq!(sb.run(&["next", "../etc"]).status.code(), Some(2));
}
```

- [ ] **Step 2: Run to verify failure**

Run: `cd ~/Projects/ablage/cli && cargo test --test cli next_ ack_ 2>&1 | tail -5`
Expected: three failures, unknown subcommand.

- [ ] **Step 3: Implement**

```rust
// cli/src/cursor.rs
use crate::exit::Failure;
use crate::item::ItemId;
use std::fs;
use std::path::PathBuf;

/// One file per consumer, one line: the last acked id. Missing file = nothing acked.
pub struct CursorStore {
    pub dir: PathBuf,
}

impl CursorStore {
    /// `$ABLAGE_STATE_DIR` → `$XDG_STATE_HOME/ablage/cursors` → `~/.local/state/ablage/cursors`.
    pub fn open() -> Result<CursorStore, Failure> {
        let dir = std::env::var_os("ABLAGE_STATE_DIR")
            .map(PathBuf::from)
            .or_else(|| std::env::var_os("XDG_STATE_HOME").map(|x| PathBuf::from(x).join("ablage/cursors")))
            .or_else(|| std::env::var_os("HOME").map(|h| PathBuf::from(h).join(".local/state/ablage/cursors")))
            .ok_or_else(|| Failure::usage("no cursor directory: set ABLAGE_STATE_DIR or XDG_STATE_HOME"))?;
        fs::create_dir_all(&dir)?;
        Ok(CursorStore { dir })
    }

    /// Consumer names are file names; keep them boring.
    pub fn validate_name(consumer: &str) -> Result<(), Failure> {
        let ok = !consumer.is_empty()
            && consumer.len() <= 64
            && consumer.chars().all(|c| c.is_ascii_alphanumeric() || c == '_' || c == '-');
        if ok { Ok(()) } else { Err(Failure::usage(format!("consumer name must match [A-Za-z0-9_-]{{1,64}}: {consumer:?}"))) }
    }

    pub fn get(&self, consumer: &str) -> Result<Option<ItemId>, Failure> {
        Self::validate_name(consumer)?;
        match fs::read_to_string(self.dir.join(consumer)) {
            Ok(s) => ItemId::parse(s.trim()).map(Some).map_err(Failure::other),
            Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
            Err(e) => Err(e.into()),
        }
    }

    pub fn set(&self, consumer: &str, id: &ItemId) -> Result<(), Failure> {
        Self::validate_name(consumer)?;
        let path = self.dir.join(consumer);
        let tmp = self.dir.join(format!("{consumer}.tmp"));
        fs::write(&tmp, format!("{id}\n"))?;
        fs::rename(&tmp, &path)?;
        Ok(())
    }

    pub fn list(&self) -> Result<Vec<(String, ItemId)>, Failure> {
        let mut v = Vec::new();
        for entry in fs::read_dir(&self.dir)? {
            let entry = entry?;
            let name = entry.file_name().to_string_lossy().to_string();
            if name.ends_with(".tmp") || Self::validate_name(&name).is_err() {
                continue;
            }
            if let Some(id) = self.get(&name)? {
                v.push((name, id));
            }
        }
        v.sort();
        Ok(v)
    }
}
```

```rust
// cli/src/cmd/next.rs
use crate::cursor::CursorStore;
use crate::exit::{CmdResult, Failure};
use crate::repo::Repo;

/// First id greater than the consumer's cursor. Exit 1, silent, when drained.
pub fn run(repo: &Repo, cursors: &CursorStore, consumer: &str, json: bool) -> CmdResult {
    let cursor = cursors.get(consumer)?;
    let next = repo
        .list_ids()?
        .into_iter()
        .find(|id| cursor.as_ref().is_none_or(|c| id > c));
    match next {
        None => Err(Failure::not_found("")),
        Some(id) => {
            if json {
                println!("{}", serde_json::to_string(&repo.read_item(&id)?).expect("serialises"));
            } else {
                println!("{id}");
            }
            Ok(())
        }
    }
}
```

```rust
// cli/src/cmd/ack.rs
use crate::cursor::CursorStore;
use crate::exit::{CmdResult, Failure};
use crate::item::ItemId;
use crate::repo::Repo;

pub fn run(repo: &Repo, cursors: &CursorStore, consumer: &str, id: &ItemId, force: bool) -> CmdResult {
    repo.read_item(id)?; // exit 1 if the item does not exist
    if let Some(current) = cursors.get(consumer)? {
        if *id <= current && !force {
            return Err(Failure::usage(format!(
                "cursor for {consumer} is already at {current}; {id} is not newer (use --force to move it back)"
            )));
        }
    }
    cursors.set(consumer, id)
}
```

`cli/src/lib.rs`: add `pub mod cursor;`. `cli/src/cmd/mod.rs`: add `pub mod next; pub mod ack;`. `main.rs` variants:

```rust
    /// Print the next item a consumer has not acked (exit 1 when drained)
    Next {
        consumer: String,
        /// Print the item.json object instead of the id
        #[arg(long)]
        json: bool,
    },
    /// Record that a consumer has processed an item
    Ack {
        consumer: String,
        id: String,
        /// Allow moving the cursor backwards
        #[arg(long)]
        force: bool,
    },
```

```rust
        Command::Next { consumer, json } => cmd::next::run(&repo, &CursorStore::open()?, &consumer, json),
        Command::Ack { consumer, id, force } => {
            let id = ItemId::parse(&id).map_err(|e| Failure::usage(e.to_string()))?;
            cmd::ack::run(&repo, &CursorStore::open()?, &consumer, &id, force)
        }
```

with `use ablage::cursor::CursorStore;`. Note `Failure::not_found("")` prints nothing: `main` already skips empty messages.

- [ ] **Step 4: Run tests, clippy, commit**

Run: `cd ~/Projects/ablage/cli && cargo test 2>&1 | grep -E "^test |test result" && cargo clippy --all-targets -- -D warnings`
Expected: all `ok`; clippy clean.

```bash
cd ~/Projects/ablage && git add cli && git commit -m "feat(cli): per-consumer cursors with next and ack"
```

---

### Task 7: `ablage pull` — integrate `inbox/*` onto `main`

This is the only place the two-stage design (phone → `inbox/<id>` branches, computer → `main`) is stitched together. Verified by hand on git 2.53: `git cherry-pick <root-commit-sha>` grafts a parentless commit onto `main` as an ordinary linear commit with its message preserved; `git push origin --delete inbox/<id>` removes the branch. `git cherry-pick` has **no** `-q` flag.

**Files:**
- Create: `cli/src/cmd/pull.rs`
- Modify: `cli/src/cmd/mod.rs`, `cli/src/main.rs`, `cli/tests/common/mod.rs`, `cli/tests/cli.rs`

**Interfaces:**
- Consumes: `Git::run`, `ItemId::{parse, relative_dir}`.
- Produces: CLI `pull` — prints `integrated <id>` per item and `up to date` when nothing happened; exit 3 on unrecoverable git failure. Test helper `Sandbox::push_orphan(&self, id: &str, comment: &str, files: &[(&str, &[u8])])`.

Algorithm (each step is idempotent, so re-running after a partial failure finishes the job):

1. `git pull -q --ff-only origin main`
2. `git fetch -q --prune origin +refs/heads/inbox/*:refs/remotes/origin/inbox/*`
3. `git for-each-ref --format=%(refname:short) %(objectname) refs/remotes/origin/inbox/` → `(id, sha)` pairs, sorted by id; skip refs whose suffix is not a valid id (warn on stderr).
4. For each pair in order: if `git ls-tree HEAD -- items/YYYY/MM/<id>/item.json` prints nothing (the path is absent at HEAD; `cat-file -e` is unsuitable because it exits 128 for a missing path) → `git cherry-pick <sha>`. Record the id as integrated either way (already-on-main counts).
5. If anything was cherry-picked: `git push -q origin main`. On failure: `git pull -q --rebase origin main` (a concurrent integrator's commits come in; duplicates of the same item are dropped by rebase's patch-id check), then push once more; a second failure is exit 3.
6. `git push -q origin --delete inbox/<id>…` for every integrated id (one invocation, all branches) — only after `main` is pushed, so a crash never loses an item.

- [ ] **Step 1: Add the orphan-push helper to `cli/tests/common/mod.rs`**

```rust
impl Sandbox {
    /// What the phone does: a parentless commit containing only this item, pushed to inbox/<id>.
    pub fn push_orphan(&self, id: &str, comment: &str, files: &[(&str, &[u8])]) {
        let phone = self.tmp.join(format!("phone-{id}"));
        git(&self.tmp, &["clone", "-q", self.remote.to_str().unwrap(), phone.to_str().unwrap()]);
        git(&phone, &["checkout", "-q", "--orphan", "tmp"]);
        let _ = Command::new("git").args(["rm", "-rfq", "."]).current_dir(&phone).output();
        let dir = phone.join("items").join(&id[..4]).join(&id[4..6]).join(id);
        fs::create_dir_all(&dir).unwrap();
        fs::write(
            dir.join("item.json"),
            format!("{{\n  \"id\": \"{id}\",\n  \"created_at\": \"2026-08-22T00:00:00Z\",\n  \"source\": \"ablage-android\",\n  \"title\": null,\n  \"url\": null,\n  \"text\": null,\n  \"comment\": \"{comment}\",\n  \"tags\": []\n}}\n"),
        )
        .unwrap();
        if !files.is_empty() {
            fs::create_dir(dir.join("files")).unwrap();
            for (name, bytes) in files {
                fs::write(dir.join("files").join(name), bytes).unwrap();
            }
        }
        git(&phone, &["add", "."]);
        git(&phone, &["commit", "-q", "-m", &format!("ablage: {id} {comment}")]);
        git(&phone, &["push", "-q", "origin", &format!("HEAD:refs/heads/inbox/{id}")]);
    }

    pub fn remote_branches(&self) -> Vec<String> {
        self.git_remote(&["for-each-ref", "--format=%(refname:short)", "refs/heads/"])
            .lines()
            .map(str::to_string)
            .collect()
    }
}
```

- [ ] **Step 2: Write the failing tests** (append to `cli/tests/cli.rs`)

```rust
#[test]
fn pull_integrates_inbox_branches_in_id_order_and_deletes_them() {
    let sb = Sandbox::new("pull");
    sb.push_orphan("20260822T100000Z-bbbb", "second", &[("01-b.txt", b"b")]);
    sb.push_orphan("20260822T090000Z-aaaa", "first", &[]);
    assert_eq!(sb.remote_branches().len(), 3);

    let out = sb.ok(&["pull"]);
    assert_eq!(out, "integrated 20260822T090000Z-aaaa\nintegrated 20260822T100000Z-bbbb\n");

    assert_eq!(sb.remote_branches(), vec!["main".to_string()]);
    assert_eq!(sb.ok(&["ls"]), "20260822T090000Z-aaaa\n20260822T100000Z-bbbb\n");

    // Linear history, one commit per item, messages preserved, pushed to the remote.
    let log = sb.git_remote(&["log", "--format=%s", "main"]);
    assert_eq!(log, "ablage: 20260822T100000Z-bbbb second\nablage: 20260822T090000Z-aaaa first\ninit");
    assert_eq!(sb.git_remote(&["rev-list", "--count", "--merges", "main"]), "0");

    // Idempotent.
    assert_eq!(sb.ok(&["pull"]), "up to date\n");
}

#[test]
fn pull_survives_a_concurrent_integration_from_another_machine() {
    let sb = Sandbox::new("pull-race");
    sb.push_orphan("20260822T110000Z-cccc", "c", &[]);
    // Another machine integrates the same branch first but does not delete it.
    let other = sb.fresh_clone("other");
    let git_other = |args: &[&str]| {
        let out = std::process::Command::new("git").args(args).current_dir(&other)
            .env("GIT_AUTHOR_NAME", "O").env("GIT_AUTHOR_EMAIL", "o@x")
            .env("GIT_COMMITTER_NAME", "O").env("GIT_COMMITTER_EMAIL", "o@x")
            .output().unwrap();
        assert!(out.status.success(), "{}", String::from_utf8_lossy(&out.stderr));
    };
    git_other(&["fetch", "-q", "origin", "+refs/heads/inbox/*:refs/remotes/origin/inbox/*"]);
    git_other(&["cherry-pick", "origin/inbox/20260822T110000Z-cccc"]);
    git_other(&["push", "-q", "origin", "main"]);

    // Our clone is now behind, and the branch still exists: pull must end with one commit for the item.
    assert_eq!(sb.ok(&["pull"]), "integrated 20260822T110000Z-cccc\n");
    assert_eq!(sb.remote_branches(), vec!["main".to_string()]);
    assert_eq!(sb.git_remote(&["rev-list", "--count", "main"]), "2");
}

#[test]
fn pull_ignores_inbox_refs_that_are_not_item_ids() {
    let sb = Sandbox::new("pull-junk");
    sb.git_clone(&["push", "-q", "origin", "main:refs/heads/inbox/not-an-id"]);
    let out = sb.run(&["pull"]);
    assert!(out.status.success());
    assert!(String::from_utf8_lossy(&out.stderr).contains("not-an-id"));
    assert!(sb.remote_branches().contains(&"inbox/not-an-id".to_string()), "junk is left alone");
}
```

- [ ] **Step 3: Run to verify failure**

Run: `cd ~/Projects/ablage/cli && cargo test --test cli pull_ 2>&1 | tail -5`
Expected: three failures, unknown subcommand.

- [ ] **Step 4: Implement**

```rust
// cli/src/cmd/pull.rs
use crate::exit::{CmdResult, Failure};
use crate::item::ItemId;
use crate::repo::Repo;

const INBOX_REFSPEC: &str = "+refs/heads/inbox/*:refs/remotes/origin/inbox/*";

pub fn run(repo: &Repo) -> CmdResult {
    let git = &repo.git;
    git.run(&["pull", "-q", "--ff-only", "origin", "main"])?;
    git.run(&["fetch", "-q", "--prune", "origin", INBOX_REFSPEC])?;

    let mut pending: Vec<(ItemId, String)> = Vec::new();
    let refs = git.run(&["for-each-ref", "--format=%(refname:short) %(objectname)", "refs/remotes/origin/inbox/"])?;
    for line in refs.lines() {
        let Some((name, sha)) = line.split_once(' ') else { continue };
        let suffix = name.rsplit('/').next().unwrap_or(name);
        match ItemId::parse(suffix) {
            Ok(id) => pending.push((id, sha.to_string())),
            Err(_) => eprintln!("ablage: ignoring {name}: not an item id"),
        }
    }
    pending.sort();

    let mut integrated: Vec<ItemId> = Vec::new();
    let mut picked = false;
    for (id, sha) in &pending {
        if !on_main(repo, id)? {
            git.run(&["cherry-pick", sha])?;
            picked = true;
        }
        integrated.push(id.clone());
    }

    if picked {
        if git.run(&["push", "-q", "origin", "main"]).is_err() {
            // Someone else pushed meanwhile. Replay on top of them; commits that
            // already landed upstream (same item integrated twice) are dropped by
            // rebase's patch-id comparison.
            git.run(&["pull", "-q", "--rebase", "origin", "main"])?;
            git.run(&["push", "-q", "origin", "main"])?;
        }
    }

    if integrated.is_empty() {
        println!("up to date");
        return Ok(());
    }
    // Only after main is safely pushed.
    let mut args: Vec<String> = vec!["push".into(), "-q".into(), "origin".into(), "--delete".into()];
    args.extend(integrated.iter().map(|id| format!("inbox/{id}")));
    let args: Vec<&str> = args.iter().map(String::as_str).collect();
    git.run(&args).map_err(|e| Failure::git(format!("main is pushed, but deleting inbox branches failed; re-run pull.\n{e}")))?;
    for id in &integrated {
        println!("integrated {id}");
    }
    Ok(())
}

/// `ls-tree` prints nothing for an absent path and still exits 0 — unlike
/// `cat-file -e`, which exits 128 and would be indistinguishable from a real error.
fn on_main(repo: &Repo, id: &ItemId) -> Result<bool, Failure> {
    let path = id.relative_dir().join("item.json");
    let out = repo.git.run(&["ls-tree", "HEAD", "--", path.to_str().expect("ascii")])?;
    Ok(!out.is_empty())
}
```

`cli/src/cmd/mod.rs`: `pub mod pull;`. `main.rs`:

```rust
    /// Pull main, integrate inbox/<id> branches onto main, push, delete them
    Pull,
```
```rust
        Command::Pull => cmd::pull::run(&repo),
```

- [ ] **Step 5: Run tests, clippy, commit**

Run: `cd ~/Projects/ablage/cli && cargo test 2>&1 | grep -E "^test |test result" && cargo clippy --all-targets -- -D warnings`
Expected: all `ok`, including the three `pull_*` tests.

```bash
cd ~/Projects/ablage && git add cli && git commit -m "feat(cli): pull integrates inbox branches onto main"
```

---

### Task 8: `ablage doctor`

**Files:**
- Create: `cli/src/cmd/doctor.rs`
- Modify: `cli/src/cmd/mod.rs`, `cli/src/main.rs`, `cli/tests/cli.rs`

**Interfaces:**
- Consumes: `Git::preflight`, `Repo::open`, `CursorStore::{open, list}`.
- Produces: CLI `doctor` — prints one `ok`/`warn`/`fail` line per check; exit 0 if no `fail`, else 3. `doctor` must work even when the repo is missing (it reports that as a `fail` instead of dying in `Repo::open`), so it is dispatched *before* `Repo::open` in `main`.

- [ ] **Step 1: Write the failing tests** (append to `cli/tests/cli.rs`)

```rust
#[test]
fn doctor_reports_green_on_a_healthy_setup() {
    let sb = Sandbox::new("doctor");
    sb.push_orphan("20260822T120000Z-dddd", "pending", &[]);
    let out = sb.ok(&["doctor"]);
    assert!(out.contains("ok   git "), "{out}");
    assert!(out.contains("ok   repo "), "{out}");
    assert!(out.contains("ok   remote "), "{out}");
    assert!(out.contains("warn inbox 1 branch(es) not yet integrated"), "{out}");
    assert!(out.contains("ok   cursors "), "{out}");
}

#[test]
fn doctor_fails_without_a_repo() {
    let sb = Sandbox::new("doctor-norepo");
    let out = sb.ablage().env("ABLAGE_DIR", sb.tmp.join("nowhere")).arg("doctor").output().unwrap();
    assert_eq!(out.status.code(), Some(3));
    assert!(String::from_utf8_lossy(&out.stdout).contains("fail repo "));
}
```

- [ ] **Step 2: Run to verify failure**

Run: `cd ~/Projects/ablage/cli && cargo test --test cli doctor_ 2>&1 | tail -4`
Expected: two failures.

- [ ] **Step 3: Implement**

```rust
// cli/src/cmd/doctor.rs
use crate::cursor::CursorStore;
use crate::exit::{CmdResult, Failure};
use crate::git::Git;
use crate::repo::Repo;
use std::path::PathBuf;

pub fn run(repo_arg: Option<PathBuf>) -> CmdResult {
    let mut failed = false;
    let mut report = |level: &str, what: &str, detail: String| {
        if level == "fail" {
            failed = true;
        }
        println!("{level:<4} {what} {detail}");
    };

    match Git::preflight() {
        Ok(v) => report("ok", "git", v),
        Err(e) => report("fail", "git", e.message),
    }

    let repo = match Repo::open(repo_arg) {
        Ok(r) => {
            report("ok", "repo", r.root.display().to_string());
            Some(r)
        }
        Err(e) => {
            report("fail", "repo", e.message);
            None
        }
    };

    if let Some(repo) = &repo {
        match repo.git.run(&["ls-remote", "--heads", "origin"]) {
            Ok(out) => {
                report("ok", "remote", repo.git.run(&["remote", "get-url", "origin"]).unwrap_or_default());
                let inbox = out.lines().filter(|l| l.contains("\trefs/heads/inbox/")).count();
                if inbox > 0 {
                    report("warn", "inbox", format!("{inbox} branch(es) not yet integrated — run `ablage pull`"));
                } else {
                    report("ok", "inbox", "nothing pending".into());
                }
            }
            Err(e) => report("fail", "remote", e.message),
        }
        match repo.list_ids() {
            Ok(ids) => report("ok", "items", format!("{} on main", ids.len())),
            Err(e) => report("fail", "items", e.message),
        }
    }

    match CursorStore::open().and_then(|c| c.list().map(|l| (c.dir, l))) {
        Ok((dir, list)) => {
            let summary = if list.is_empty() {
                "none yet".to_string()
            } else {
                list.iter().map(|(c, id)| format!("{c}={id}")).collect::<Vec<_>>().join(" ")
            };
            report("ok", "cursors", format!("{} ({summary})", dir.display()));
        }
        Err(e) => report("fail", "cursors", e.message),
    }

    if failed { Err(Failure::git("")) } else { Ok(()) }
}
```

`cli/src/cmd/mod.rs`: `pub mod doctor;`. In `main.rs`, add the variant `/// Check git, repo, remote, pending inbox branches and cursors` `Doctor,` and dispatch it **before** `Repo::open`:

```rust
fn run(cli: Cli) -> CmdResult {
    if let Command::Doctor = cli.command {
        return cmd::doctor::run(cli.repo);
    }
    Git::preflight()?;
    let repo = Repo::open(cli.repo)?;
    match cli.command {
        Command::Doctor => unreachable!(),
        // … existing arms …
    }
}
```

- [ ] **Step 4: Run all tests, clippy, commit**

Run: `cd ~/Projects/ablage/cli && cargo test 2>&1 | grep -E "test result" && cargo clippy --all-targets -- -D warnings && cargo tree | grep -E 'openssl|native-tls|-sys'; echo "grep exit $?"`
Expected: every `test result: ok`; clippy clean; `grep exit 1`.

```bash
cd ~/Projects/ablage && git add cli && git commit -m "feat(cli): doctor"
```

---

### Task 9: Android scaffold, copied from Strohhalm

Everything here is a copy of `~/Projects/strohhalm` with the name changed and Room/KSP/Navigation dropped (Ablage has no database and two independent activities). The deliverable is a building, installable, empty app plus the four environment files the spike needs.

**Files:**
- Create: `android/settings.gradle.kts`, `android/build.gradle.kts`, `android/gradle.properties`, `android/version.properties`, `android/gradle/libs.versions.toml`, `android/gradle/wrapper/*`, `android/gradlew`, `android/gradlew.bat`, `android/app/build.gradle.kts`, `android/app/proguard-rules.pro`, `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/res/values/{strings,colors,themes}.xml`, `android/app/src/main/res/xml/{backup_rules,data_extraction_rules}.xml`, `android/app/src/main/res/mipmap-anydpi-v26/*`, `android/app/src/main/res/drawable/ic_launcher_foreground.xml`, `android/app/src/main/java/de/nereide/ablage/AblageApp.kt`, `android/app/src/main/java/de/nereide/ablage/MainActivity.kt`, `android/app/src/main/java/de/nereide/ablage/domain/git/SshdEnvironment.kt`, `android/app/src/main/java/de/nereide/ablage/domain/git/AndroidSystemReader.kt`, `android/app/src/test/java/de/nereide/ablage/domain/git/SshdEnvironmentTest.kt`

**Interfaces:**
- Produces: `SshdEnvironment.install(filesDir)` / `SshdEnvironment.homeDir()`, `AndroidSystemReader.install()` in package `de.nereide.ablage.domain.git`; `AblageApp` calling both first in `onCreate`.

- [ ] **Step 1: Copy the build scaffold**

```bash
S=~/Projects/strohhalm; A=~/Projects/ablage/android
mkdir -p $A/app/src/main/java/de/nereide/ablage/domain/git $A/app/src/test/java/de/nereide/ablage/domain/git \
         $A/app/src/main/res/values $A/app/src/main/res/xml $A/app/src/main/res/mipmap-anydpi-v26 $A/app/src/main/res/drawable
cp -r $S/gradle $A/gradle
cp $S/gradlew $S/gradlew.bat $S/gradle.properties $S/build.gradle.kts $A/
cp $S/app/proguard-rules.pro $A/app/
cp $S/app/src/main/res/xml/backup_rules.xml $S/app/src/main/res/xml/data_extraction_rules.xml $A/app/src/main/res/xml/
cp $S/app/src/main/res/mipmap-anydpi-v26/* $A/app/src/main/res/mipmap-anydpi-v26/
cp $S/app/src/main/res/drawable/ic_launcher_foreground.xml $A/app/src/main/res/drawable/
sed 's/rootProject.name = "Strohhalm"/rootProject.name = "Ablage"/' $S/settings.gradle.kts > $A/settings.gradle.kts
printf '# Single source of truth for the app version. versionCode is derived in\n# app/build.gradle.kts as major*10000 + minor*100 + patch.\nversionName=0.1.0\n' > $A/version.properties
echo "sdk.dir=/home/christoph/Android/Sdk" > $A/local.properties
```

- [ ] **Step 2: Trim the version catalog**

Edit `android/gradle/libs.versions.toml`: delete the `room`, `ksp`, `navigationCompose` versions, the `androidx-room-*` and `androidx-navigation-compose` libraries, and the `ksp` plugin. Everything else stays (JGit `6.10.1.202505221210-r`, sshd `2.14.0`, eddsa `0.3.0`, work, datastore, compose BOM, turbine, junit, coroutines-test, test runner).

Edit `android/build.gradle.kts`: remove the `alias(libs.plugins.ksp) apply false` line.

- [ ] **Step 3: Write `android/app/build.gradle.kts`**

Start from `~/Projects/strohhalm/app/build.gradle.kts` and apply exactly these changes:
- plugins: remove `alias(libs.plugins.ksp)`
- `namespace` and `applicationId` → `"de.nereide.ablage"`
- delete the `ksp { arg("room.schemaLocation", …) }` block
- dependencies: delete the three `room` lines and `androidx.navigation.compose`; delete `androidTestImplementation(libs.androidx.room.testing)`; **add** `testImplementation(libs.jgit.ssh.apache)` and `testImplementation(libs.sshd.osgi)` (the spike test runs an in-process SSH server).

Keep verbatim: versionCode derivation, optional `app/keystore.properties` signing block with v2+v3 only, `isMinifyEnabled = false` with its comment, Java 17, compose, the `packaging.resources.excludes` set with its comment about `META-INF/services/**`.

- [ ] **Step 4: Resources and manifest**

`android/app/src/main/res/values/strings.xml`
```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="app_name">Ablage</string>
    <string name="main_placeholder">Ablage — nothing to see yet</string>
</resources>
```

`android/app/src/main/res/values/colors.xml`
```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_launcher_background">#2E7D32</color>
    <color name="ic_launcher_foreground">#FFFFFF</color>
    <color name="ablage_primary">#2E7D32</color>
</resources>
```

`android/app/src/main/res/values/themes.xml`
```xml
<?xml version="1.0" encoding="utf-8"?>
<resources>
    <style name="Theme.Ablage" parent="Theme.Material3.DayNight.NoActionBar">
        <item name="android:statusBarColor">@color/ablage_primary</item>
        <item name="android:windowLightStatusBar">false</item>
    </style>
</resources>
```

`android/app/src/main/AndroidManifest.xml`
```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <uses-permission android:name="android.permission.INTERNET" />
    <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />

    <application
        android:name=".AblageApp"
        android:allowBackup="false"
        android:fullBackupContent="@xml/backup_rules"
        android:dataExtractionRules="@xml/data_extraction_rules"
        android:icon="@mipmap/ic_launcher"
        android:label="@string/app_name"
        android:roundIcon="@mipmap/ic_launcher_round"
        android:supportsRtl="true"
        android:theme="@style/Theme.Ablage">

        <activity
            android:name=".MainActivity"
            android:exported="true"
            android:launchMode="singleTop">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>

    </application>

</manifest>
```

- [ ] **Step 5: Copy the two environment files and write the app class**

```bash
S=~/Projects/strohhalm/app/src/main/java/de/nereide/strohhalm/domain; A=~/Projects/ablage/android/app/src/main/java/de/nereide/ablage/domain/git
sed 's/^package de.nereide.strohhalm.domain$/package de.nereide.ablage.domain.git/' $S/SshdEnvironment.kt > $A/SshdEnvironment.kt
sed 's/^package de.nereide.strohhalm.domain$/package de.nereide.ablage.domain.git/' $S/AndroidSystemReader.kt > $A/AndroidSystemReader.kt
sed 's/^package de.nereide.strohhalm.domain$/package de.nereide.ablage.domain.git/' ~/Projects/strohhalm/app/src/test/java/de/nereide/strohhalm/domain/SshdEnvironmentTest.kt > ~/Projects/ablage/android/app/src/test/java/de/nereide/ablage/domain/git/SshdEnvironmentTest.kt
grep -n "strohhalm" $A/*.kt ~/Projects/ablage/android/app/src/test/java/de/nereide/ablage/domain/git/SshdEnvironmentTest.kt
```
The final `grep` must print nothing; if it does, fix those references by hand (a KDoc mention of `StrohhalmApp` becomes `AblageApp`).

```kotlin
// android/app/src/main/java/de/nereide/ablage/AblageApp.kt
package de.nereide.ablage

import android.app.Application
import de.nereide.ablage.domain.git.AndroidSystemReader
import de.nereide.ablage.domain.git.SshdEnvironment

class AblageApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Before anything else. MINA SSHD resolves `~` in static initialisers and
        // Android has no user.home; if those holders run first they fail permanently
        // for the life of the process (NoClassDefFoundError on every later attempt).
        SshdEnvironment.install(filesDir)
        AndroidSystemReader.install()
    }
}
```

```kotlin
// android/app/src/main/java/de/nereide/ablage/MainActivity.kt
package de.nereide.ablage

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface { Text(stringResource(R.string.main_placeholder)) }
            }
        }
    }
}
```

- [ ] **Step 6: Build and run the copied unit test**

Run:
```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew assembleDebug :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' app/build/test-results/testDebugUnitTest/TEST-*.xml
```
Expected: `BUILD SUCCESSFUL`; `TEST-de.nereide.ablage.domain.git.SshdEnvironmentTest.xml` with `failures="0" errors="0"` and `tests` ≥ 1.

- [ ] **Step 7: Commit**

```bash
cd ~/Projects/ablage && git add android && git commit -m "chore(android): scaffold copied from strohhalm, without Room and navigation"
```

---

### Task 10: Spike (JVM) — orphan commit via JGit's object layer, pushed over SSH to `inbox/<id>`

The gate for all Android work. Two classes that stay in the app, plus a test that proves the mechanism against real `git receive-pack`.

**Files:**
- Create: `android/app/src/main/java/de/nereide/ablage/domain/git/OrphanCommitWriter.kt`, `android/app/src/main/java/de/nereide/ablage/domain/git/InboxPusher.kt`, `android/app/src/main/java/de/nereide/ablage/domain/git/SshTransport.kt`, `android/app/src/test/java/de/nereide/ablage/domain/git/ReceivePackServer.kt`, `android/app/src/test/java/de/nereide/ablage/domain/git/OrphanCommitPushTest.kt`

**Interfaces:**
- Consumes: `SshdEnvironment`, `AndroidSystemReader` (Task 9).
- Produces:
  - `OrphanCommitWriter(gitDir: File)` — `fun writeItem(id: String, files: Map<String, ByteArray>, author: PersonIdent, message: String): ObjectId` where `files` keys are paths relative to the item directory (`"item.json"`, `"files/01-a.jpg"`); builds `items/YYYY/MM/<id>/…` trees, a parentless commit, and sets `refs/pending/<id>`. `fun pendingIds(): List<String>`, `fun forget(id: String)` (deletes `refs/pending/<id>`), `fun close()`.
  - `InboxPusher(gitDir: File)` — `fun push(remoteUrl: String, id: String): PushOutcome` with `sealed class PushOutcome { object Pushed; object AlreadyThere; data class Rejected(val status: String, val message: String?) }`.
  - `SshTransport.install(keyPair: KeyPair, hostKeys: ServerKeyDatabase)` — builds the `SshdSessionFactory` once and registers it with JGit.
  - Test helper `ReceivePackServer(tmp: TemporaryFolder)` — `start(): Int` (port), `stop()`, `url(path: File): String`.

- [ ] **Step 1: Write the test harness** (a copy of Strohhalm's `UploadPackCommandFactory`, running `receive-pack`)

```kotlin
// android/app/src/test/java/de/nereide/ablage/domain/git/ReceivePackServer.kt
package de.nereide.ablage.domain.git

import org.apache.sshd.server.Environment
import org.apache.sshd.server.ExitCallback
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.auth.pubkey.AcceptAllPublickeyAuthenticator
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.server.command.CommandFactory
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * An in-process SSH server that execs the real `git receive-pack` for whatever
 * path the client names. Copied from Strohhalm's MirrorEndToEndTest, which did the
 * same for upload-pack; the quoting and flush-per-chunk notes there still apply.
 */
class ReceivePackServer(private val tmp: TemporaryFolder) {
    private lateinit var server: SshServer

    fun start(): Int {
        server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider(File(tmp.newFolder("hostkey"), "host.ser").toPath())
            publickeyAuthenticator = AcceptAllPublickeyAuthenticator.INSTANCE
            setCommandFactory(GitCommandFactory())
            start()
        }
        return server.port
    }

    fun stop() {
        if (::server.isInitialized) server.stop(true)
    }

    fun url(repo: File): String = "ssh://git@127.0.0.1:${server.port}${repo.absolutePath}"

    /** `git-receive-pack '<path>'` arrives single-quoted, exactly as git sends it. */
    private class GitCommandFactory : CommandFactory {
        override fun createCommand(channel: ChannelSession, command: String): Command = object : Command {
            private lateinit var out: OutputStream
            private lateinit var err: OutputStream
            private lateinit var input: InputStream
            private var callback: ExitCallback? = null
            private var process: Process? = null

            override fun setInputStream(value: InputStream) { input = value }
            override fun setOutputStream(value: OutputStream) { out = value }
            override fun setErrorStream(value: OutputStream) { err = value }
            override fun setExitCallback(value: ExitCallback) { callback = value }

            override fun start(session: ChannelSession, env: Environment) {
                val verb = command.substringBefore(' ').removePrefix("git-")
                require(verb == "receive-pack" || verb == "upload-pack") { "unexpected command $command" }
                val path = command.substringAfter(' ').trim().trim('\'')
                val started = ProcessBuilder("git", verb, path).apply {
                    env.env["GIT_PROTOCOL"]?.let { environment()["GIT_PROTOCOL"] = it }
                }.start()
                process = started
                pump(input, started.outputStream, closeTarget = true)
                pump(started.inputStream, out, closeTarget = false)
                pump(started.errorStream, err, closeTarget = false)
                Thread {
                    val code = started.waitFor()
                    runCatching { out.flush() }
                    callback?.onExit(code)
                }.apply { isDaemon = true }.start()
            }

            override fun destroy(session: ChannelSession) { process?.destroy() }

            private fun pump(from: InputStream, to: OutputStream, closeTarget: Boolean) {
                Thread {
                    runCatching {
                        val buffer = ByteArray(8192)
                        while (true) {
                            val n = from.read(buffer)
                            if (n < 0) break
                            to.write(buffer, 0, n)
                            to.flush() // sshd and the process both buffer; copyTo would stall
                        }
                        to.flush()
                        if (closeTarget) to.close()
                    }
                }.apply { isDaemon = true }.start()
            }
        }
    }
}
```

- [ ] **Step 2: Write the failing test**

```kotlin
// android/app/src/test/java/de/nereide/ablage/domain/git/OrphanCommitPushTest.kt
package de.nereide.ablage.domain.git

import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.transport.sshd.ServerKeyDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPairGenerator

class OrphanCommitPushTest {

    @get:Rule val tmp = TemporaryFolder()

    private val server = ReceivePackServer(tmp)
    private lateinit var remote: File

    // SshdEnvironment is a process-wide latch that SshdEnvironmentTest asserts on;
    // save and restore instead of claiming the slot (same trick as Strohhalm).
    private var previousHome: Any? = null
    private val homeField = SshdEnvironment::class.java.getDeclaredField("home").apply { isAccessible = true }

    private fun git(vararg args: String, cwd: File): String {
        val p = ProcessBuilder("git", *args).directory(cwd).redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals("git ${args.joinToString(" ")} failed:\n$out", 0, p.waitFor())
        return out.trim()
    }

    @Before
    fun setUp() {
        AndroidSystemReader.install()
        previousHome = homeField.get(SshdEnvironment)
        homeField.set(SshdEnvironment, null)
        SshdEnvironment.install(tmp.newFolder("sshd-home"))

        remote = tmp.newFolder("remote.git")
        git("init", "--bare", "-b", "main", remote.absolutePath, cwd = tmp.root)
        server.start()

        // RSA: sshd 2.14 handles Ed25519 only via the net.i2p provider (the app's
        // real keys); JDK EdEC keys arrive in 2.15. Same as Strohhalm's tests.
        val clientKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        SshTransport.install(clientKey, AcceptAnyHostKey)
    }

    @After
    fun tearDown() {
        server.stop()
        homeField.set(SshdEnvironment, previousHome)
    }

    @Test
    fun `an item becomes a parentless commit on inbox slash id and survives git fsck`() {
        val id = "20260822T140000Z-7f3a"
        val gitDir = File(tmp.root, "phone.git")
        val json = "{\n  \"id\": \"$id\",\n  \"tags\": []\n}\n".toByteArray()
        val writer = OrphanCommitWriter(gitDir)
        val commit = writer.writeItem(
            id = id,
            files = mapOf("item.json" to json, "files/01-a.txt" to "hello\n".toByteArray(), "files/02-b.bin" to byteArrayOf(0, 1, 2)),
            author = PersonIdent("Ablage", "ablage@test"),
            message = "ablage: $id hello",
        )
        assertEquals(listOf(id), writer.pendingIds())

        val outcome = InboxPusher(gitDir).push(server.url(remote), id)
        assertEquals(PushOutcome.Pushed, outcome)

        val files = git("ls-tree", "-r", "--name-only", "inbox/$id", cwd = remote)
        assertEquals(
            "items/2026/08/$id/files/01-a.txt\nitems/2026/08/$id/files/02-b.bin\nitems/2026/08/$id/item.json",
            files,
        )
        assertEquals(String(json), git("cat-file", "-p", "inbox/$id:items/2026/08/$id/item.json", cwd = remote) + "\n")
        assertEquals("must be parentless", "", git("log", "-1", "--format=%P", "inbox/$id", cwd = remote))
        assertEquals("ablage: $id hello", git("log", "-1", "--format=%s", "inbox/$id", cwd = remote))
        assertEquals(commit.name, git("rev-parse", "inbox/$id", cwd = remote))
        git("fsck", "--strict", cwd = remote)

        // Pushing the same item again is not an error (acknowledgement lost, retried).
        assertEquals(PushOutcome.AlreadyThere, InboxPusher(gitDir).push(server.url(remote), id))

        writer.forget(id)
        assertTrue(writer.pendingIds().isEmpty())
        writer.close()
    }

    @Test
    fun `a different commit under the same id is rejected, not overwritten`() {
        val id = "20260822T140100Z-0001"
        val gitDir = File(tmp.root, "phone.git")
        val writer = OrphanCommitWriter(gitDir)
        writer.writeItem(id, mapOf("item.json" to "a".toByteArray()), PersonIdent("A", "a@x"), "one")
        assertEquals(PushOutcome.Pushed, InboxPusher(gitDir).push(server.url(remote), id))
        writer.forget(id)
        writer.writeItem(id, mapOf("item.json" to "b".toByteArray()), PersonIdent("A", "a@x"), "two")
        val outcome = InboxPusher(gitDir).push(server.url(remote), id)
        assertTrue("got $outcome", outcome is PushOutcome.Rejected)
        assertEquals("a", git("cat-file", "-p", "inbox/$id:items/2026/08/$id/item.json", cwd = remote))
        writer.close()
    }
}

/** Test-only: trust every host key. The app pins; that is the next plan's work. */
object AcceptAnyHostKey : ServerKeyDatabase {
    override fun lookup(connectAddress: String?, remoteAddress: java.net.InetSocketAddress?, config: ServerKeyDatabase.Configuration?) =
        emptyList<java.security.PublicKey>()
    override fun accept(connectAddress: String?, remoteAddress: java.net.InetSocketAddress?, serverKey: java.security.PublicKey?, config: ServerKeyDatabase.Configuration?, provider: org.eclipse.jgit.transport.CredentialsProvider?) = true
}
```

- [ ] **Step 3: Run to verify it fails to compile**

Run: `export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk; cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | grep -E "Unresolved reference|error:" | head -5`
Expected: unresolved `OrphanCommitWriter`, `InboxPusher`, `SshTransport`, `PushOutcome`.

- [ ] **Step 4: Implement the three production classes**

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/git/OrphanCommitWriter.kt
package de.nereide.ablage.domain.git

import org.eclipse.jgit.lib.CommitBuilder
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.FileMode
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.ObjectInserter
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.RefUpdate
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.lib.TreeFormatter
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import java.io.File
import java.util.TreeMap

/**
 * Writes one item as a parentless commit straight into a bare object database —
 * no working tree, no index, no knowledge of the remote. The commit is kept under
 * `refs/pending/<id>` until [InboxPusher] has pushed it and the caller [forget]s it.
 */
class OrphanCommitWriter(gitDir: File) : AutoCloseable {

    private val repo: Repository = FileRepositoryBuilder().setGitDir(gitDir).setBare().build().also {
        if (!it.objectDatabase.exists()) it.create(true)
    }

    /**
     * @param files paths relative to the item directory (`item.json`, `files/01-x.jpg`)
     *   with their bytes. Streams are the caller's problem; the app reads each content
     *   URI into a temp file or memory before calling this.
     */
    fun writeItem(id: String, files: Map<String, ByteArray>, author: PersonIdent, message: String): ObjectId {
        require(files.containsKey("item.json")) { "an item needs item.json" }
        val itemDir = "items/${id.substring(0, 4)}/${id.substring(4, 6)}/$id"
        repo.newObjectInserter().use { ins ->
            val root = Node()
            for ((rel, bytes) in files) {
                val blob = ins.insert(Constants.OBJ_BLOB, bytes)
                root.put("$itemDir/$rel".split('/'), blob)
            }
            val tree = root.insert(ins)
            val commit = CommitBuilder().apply {
                setTreeId(tree)
                setAuthor(author)
                setCommitter(author)
                setMessage(message)
            }
            val commitId = ins.insert(commit)
            ins.flush()
            val update = repo.updateRef(pendingRef(id))
            update.setNewObjectId(commitId)
            update.isForceUpdate = true
            when (val result = update.update()) {
                RefUpdate.Result.NEW, RefUpdate.Result.FORCED, RefUpdate.Result.FAST_FORWARD, RefUpdate.Result.NO_CHANGE -> Unit
                else -> error("could not record pending item $id: $result")
            }
            return commitId
        }
    }

    fun pendingIds(): List<String> =
        repo.refDatabase.getRefsByPrefix(PENDING_PREFIX).map { it.name.removePrefix(PENDING_PREFIX) }.sorted()

    fun forget(id: String) {
        val update = repo.updateRef(pendingRef(id))
        update.isForceUpdate = true
        update.delete()
    }

    override fun close() = repo.close()

    /** A directory being assembled; children are inserted bottom-up in git's sort order. */
    private class Node {
        val files = TreeMap<String, ObjectId>()
        val dirs = TreeMap<String, Node>()

        fun put(path: List<String>, blob: ObjectId) {
            if (path.size == 1) files[path[0]] = blob
            else dirs.getOrPut(path[0]) { Node() }.put(path.drop(1), blob)
        }

        fun insert(ins: ObjectInserter): ObjectId {
            val entries = files.map { Entry(it.key, FileMode.REGULAR_FILE, it.value) } +
                dirs.map { Entry(it.key, FileMode.TREE, it.value.insert(ins)) }
            // git orders tree entries by name bytes, with a directory compared as
            // if its name ended in '/'. TreeFormatter does not sort for you.
            val sorted = entries.sortedWith { a, b -> compareBytes(sortKey(a), sortKey(b)) }
            val tf = TreeFormatter()
            sorted.forEach { tf.append(it.name, it.mode, it.id) }
            return ins.insert(tf)
        }

        private fun sortKey(e: Entry): ByteArray =
            (if (e.mode == FileMode.TREE) e.name + "/" else e.name).toByteArray(Charsets.UTF_8)

        private fun compareBytes(a: ByteArray, b: ByteArray): Int {
            val n = minOf(a.size, b.size)
            for (i in 0 until n) {
                val d = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
                if (d != 0) return d
            }
            return a.size - b.size
        }
    }

    companion object {
        const val PENDING_PREFIX = "refs/pending/"
        fun pendingRef(id: String) = PENDING_PREFIX + id
    }
}

/** One tree entry awaiting insertion. */
private class Entry(val name: String, val mode: FileMode, val id: ObjectId)
```

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/git/InboxPusher.kt
package de.nereide.ablage.domain.git

import org.eclipse.jgit.api.Git
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.RemoteRefUpdate
import java.io.File

sealed class PushOutcome {
    /** The branch was created. */
    data object Pushed : PushOutcome()
    /** The branch already points at this commit: a previous push succeeded but its result was lost. */
    data object AlreadyThere : PushOutcome()
    /** Anything else. `status` is JGit's RemoteRefUpdate.Status name. */
    data class Rejected(val status: String, val message: String?) : PushOutcome()
}

/** Pushes `refs/pending/<id>` to `refs/heads/inbox/<id>`. Never force; never fetches. */
class InboxPusher(private val gitDir: File) {

    fun push(remoteUrl: String, id: String): PushOutcome {
        val target = "refs/heads/inbox/$id"
        FileRepositoryBuilder().setGitDir(gitDir).setBare().build().use { repo ->
            val results = Git(repo).push()
                .setRemote(remoteUrl)
                .setRefSpecs(RefSpec("${OrphanCommitWriter.pendingRef(id)}:$target"))
                .setTimeout(TRANSPORT_TIMEOUT_SECONDS)
                .call()
            val update = results.firstOrNull()?.getRemoteUpdate(target)
                ?: return PushOutcome.Rejected("NO_RESULT", "the server returned no status for $target")
            return when (update.status) {
                RemoteRefUpdate.Status.OK -> PushOutcome.Pushed
                RemoteRefUpdate.Status.UP_TO_DATE -> PushOutcome.AlreadyThere
                else -> PushOutcome.Rejected(update.status.name, update.message)
            }
        }
    }

    private companion object {
        /** JGit installs no read timeout unless asked; a dropped connection then blocks forever. */
        const val TRANSPORT_TIMEOUT_SECONDS = 300
    }
}
```

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/git/SshTransport.kt
package de.nereide.ablage.domain.git

import org.eclipse.jgit.transport.SshSessionFactory
import org.eclipse.jgit.transport.sshd.ServerKeyDatabase
import org.eclipse.jgit.transport.sshd.SshdSessionFactoryBuilder
import java.io.File
import java.security.KeyPair

/**
 * Registers JGit's MINA-backed SSH transport with the app's in-memory key and a
 * host-key policy. The factory is built once; JGit caches it process-wide.
 * Call after [SshdEnvironment.install].
 */
object SshTransport {
    @Synchronized
    fun install(keyPair: KeyPair, hostKeys: ServerKeyDatabase) {
        val home = SshdEnvironment.homeDir()
        val factory = SshdSessionFactoryBuilder()
            .setPreferredAuthentications("publickey")
            .setHomeDirectory(home)
            .setSshDirectory(File(home, ".ssh"))
            .setDefaultKeysProvider { listOf(keyPair) }
            .setServerKeyDatabase { _, _ -> hostKeys }
            .build(null)
        SshSessionFactory.setInstance(factory)
    }
}
```

- [ ] **Step 5: Run the tests and read the counts**

Run:
```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -3
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' app/build/test-results/testDebugUnitTest/TEST-*.xml
```
Expected: `OrphanCommitPushTest` with `tests="2" … failures="0" errors="0"`; `SshdEnvironmentTest` still green.

If the first test fails at the push with an EOF or a hang: read `app/build/test-results/testDebugUnitTest/TEST-…OrphanCommitPushTest.xml` for the exception chain *before* changing anything; the likely culprits, in order, are the command factory not flushing, `GIT_PROTOCOL` handling, and the ref name in `getRemoteUpdate`.

- [ ] **Step 6: Commit**

```bash
cd ~/Projects/ablage && git add android && git commit -m "feat(android): orphan item commits via JGit object layer, pushed to inbox/<id> over SSH"
```

---

### Task 11: Spike (device) — push a real item to Forgejo from the phone

**This task cannot be automated.** It needs a physical device, the real Forgejo, and a human to paste a public key. Do not fake it or mark it done without the evidence in Step 6. The code it adds is the seed of the Setup screen; the parts marked *spike-only* are deleted by the app plan.

**Files:**
- Create (copied from Strohhalm, package changed): `android/app/src/main/java/de/nereide/ablage/domain/ssh/{SshKeyStore,EncryptedSshKeyStore,KeystoreCipher,OpenSshPublicKey,HostKeyVerifier}.kt` and the tests `android/app/src/test/java/de/nereide/ablage/domain/ssh/{HostKeyVerifierTest,OpenSshPublicKeyTest}.kt`
- Create: `android/app/src/main/java/de/nereide/ablage/domain/git/LoggingHostKeys.kt` (*spike-only*)
- Modify: `android/app/src/main/java/de/nereide/ablage/MainActivity.kt` (*spike-only UI*), `android/app/src/main/res/values/strings.xml`

**Interfaces:**
- Consumes: `OrphanCommitWriter`, `InboxPusher`, `SshTransport` (Task 10).
- Produces: `de.nereide.ablage.domain.ssh.SshKeyStore` (interface: `hasKey()`, `suspend keyPair()`, `suspend publicKeyLine()`, `suspend regenerate()`), `EncryptedSshKeyStore(filesDir)`, `HostKeyVerifier.verify(stored: String?, presented: String): HostKeyDecision`.

- [ ] **Step 1: Copy the key stack**

```bash
S=~/Projects/strohhalm/app/src; A=~/Projects/ablage/android/app/src
mkdir -p $A/main/java/de/nereide/ablage/domain/ssh $A/test/java/de/nereide/ablage/domain/ssh
for f in SshKeyStore EncryptedSshKeyStore KeystoreCipher OpenSshPublicKey HostKeyVerifier; do
  sed 's/^package de.nereide.strohhalm.domain$/package de.nereide.ablage.domain.ssh/' $S/main/java/de/nereide/strohhalm/domain/$f.kt > $A/main/java/de/nereide/ablage/domain/ssh/$f.kt
done
for f in HostKeyVerifierTest OpenSshPublicKeyTest; do
  sed 's/^package de.nereide.strohhalm.domain$/package de.nereide.ablage.domain.ssh/' $S/test/java/de/nereide/strohhalm/domain/$f.kt > $A/test/java/de/nereide/ablage/domain/ssh/$f.kt
done
sed -i 's/"strohhalm@\${Build.MODEL ?: "android"}"/"ablage@${Build.MODEL ?: "android"}"/; s/strohhalm/ablage/g' $A/main/java/de/nereide/ablage/domain/ssh/EncryptedSshKeyStore.kt
grep -rn "strohhalm" $A/main/java/de/nereide/ablage/domain/ssh $A/test/java/de/nereide/ablage/domain/ssh
```
The last `grep` must print nothing. Check `KeystoreCipher`'s `KEY_ALIAS` constant (in `EncryptedSshKeyStore`) now reads `ablage…` so the two apps never share a keystore alias.

- [ ] **Step 2: Run the copied unit tests**

Run: `export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk; cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -3 && grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' app/build/test-results/testDebugUnitTest/TEST-*ssh*.xml`
Expected: both copied test classes green.

- [ ] **Step 3: Spike-only host-key policy**

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/git/LoggingHostKeys.kt
package de.nereide.ablage.domain.git

import android.util.Log
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.digest.BuiltinDigests
import org.eclipse.jgit.transport.CredentialsProvider
import org.eclipse.jgit.transport.sshd.ServerKeyDatabase
import java.net.InetSocketAddress
import java.security.PublicKey

/**
 * SPIKE ONLY — trusts every host key and logs its fingerprint. The real app pins
 * on first use via HostKeyVerifier; this class is deleted by the app plan.
 */
object LoggingHostKeys : ServerKeyDatabase {
    @Volatile var lastFingerprint: String? = null

    override fun lookup(connectAddress: String?, remoteAddress: InetSocketAddress?, config: ServerKeyDatabase.Configuration?): List<PublicKey> = emptyList()

    override fun accept(connectAddress: String?, remoteAddress: InetSocketAddress?, serverKey: PublicKey?, config: ServerKeyDatabase.Configuration?, provider: CredentialsProvider?): Boolean {
        val fp = KeyUtils.getFingerPrint(BuiltinDigests.sha256, serverKey)
        lastFingerprint = fp
        Log.w("AblageSpike", "accepting host $connectAddress with key $fp (SPIKE: no pinning)")
        return true
    }
}
```

- [ ] **Step 4: Spike-only screen**

Add to `strings.xml`:
```xml
    <string name="spike_public_key">This device\'s public key (add it to Forgejo → Settings → SSH Keys):</string>
    <string name="spike_copy_key">Copy key</string>
    <string name="spike_remote_label">Remote URL (ssh://git@host/user/ablage.git)</string>
    <string name="spike_push">Push a test item</string>
    <string name="spike_idle">Idle</string>
```

Replace `MainActivity.kt`:

```kotlin
package de.nereide.ablage

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import de.nereide.ablage.domain.git.InboxPusher
import de.nereide.ablage.domain.git.LoggingHostKeys
import de.nereide.ablage.domain.git.OrphanCommitWriter
import de.nereide.ablage.domain.git.PushOutcome
import de.nereide.ablage.domain.git.SshTransport
import de.nereide.ablage.domain.ssh.EncryptedSshKeyStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eclipse.jgit.lib.PersonIdent
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** SPIKE ONLY — replaced by the Setup screen in the app plan. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val keys = EncryptedSshKeyStore(filesDir)
        val prefs = getSharedPreferences("spike", Context.MODE_PRIVATE)
        setContent {
            MaterialTheme {
                Surface {
                    val scope = rememberCoroutineScope()
                    var publicKey by remember { mutableStateOf("…") }
                    var remote by remember { mutableStateOf(prefs.getString("remote", "") ?: "") }
                    var status by remember { mutableStateOf(getString(R.string.spike_idle)) }
                    androidx.compose.runtime.LaunchedEffect(Unit) { publicKey = keys.publicKeyLine() }

                    Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
                        Text(stringResource(R.string.spike_public_key))
                        Text(publicKey, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        Button(onClick = {
                            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("ablage public key", publicKey))
                        }) { Text(stringResource(R.string.spike_copy_key)) }

                        OutlinedTextField(
                            value = remote,
                            onValueChange = { remote = it; prefs.edit().putString("remote", it).apply() },
                            label = { Text(stringResource(R.string.spike_remote_label)) },
                            singleLine = true,
                        )
                        Button(onClick = {
                            scope.launch {
                                status = "pushing…"
                                status = withContext(Dispatchers.IO) {
                                    runCatching { pushTestItem(keys, remote) }
                                        .getOrElse { e -> "FAILED: ${e::class.simpleName}: ${e.message}\n${e.cause?.let { c -> "cause: ${c::class.simpleName}: ${c.message}" } ?: ""}" }
                                }
                            }
                        }) { Text(stringResource(R.string.spike_push)) }
                        Text(status, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
    }

    private suspend fun pushTestItem(keys: EncryptedSshKeyStore, remote: String): String {
        SshTransport.install(keys.keyPair(), LoggingHostKeys)
        val now = Instant.now()
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC).format(now)
        val id = "$stamp-%04x".format((0..0xffff).random())
        val createdAt = DateTimeFormatter.ISO_INSTANT.format(now.truncatedTo(java.time.temporal.ChronoUnit.SECONDS))
        val json = """
            {
              "id": "$id",
              "created_at": "$createdAt",
              "source": "ablage-android",
              "title": null,
              "url": null,
              "text": null,
              "comment": "spike push from ${android.os.Build.MODEL}",
              "tags": []
            }
        """.trimIndent() + "\n"
        val gitDir = File(filesDir, "ablage.git")
        OrphanCommitWriter(gitDir).use { writer ->
            writer.writeItem(
                id = id,
                files = mapOf("item.json" to json.toByteArray(), "files/01-hello.txt" to "hello from the phone\n".toByteArray()),
                author = PersonIdent("Ablage", "ablage@${android.os.Build.MODEL}"),
                message = "ablage: $id spike push from ${android.os.Build.MODEL}",
            )
            val outcome = InboxPusher(gitDir).push(remote, id)
            if (outcome is PushOutcome.Pushed) writer.forget(id)
            return "$outcome\nid=$id\nhost key: ${LoggingHostKeys.lastFingerprint}\npending: ${writer.pendingIds()}"
        }
    }
}
```

- [ ] **Step 5: Build, install, and run the spike by hand**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew installDebug 2>&1 | tail -2
```

On Forgejo: create an empty repository `ablage` (no README), then give it a `main` from the computer so the CLI's `pull` has something to fast-forward:

```bash
git init -b main ~/ablage && cd ~/ablage && git commit --allow-empty -m init \
  && git remote add origin ssh://git@<forgejo-host>/<user>/ablage.git && git push -u origin main
```

Add the phone's public key under Forgejo → Settings → SSH Keys. On the phone: paste the same `ssh://` URL, tap **Push a test item**.

- [ ] **Step 6: Record the evidence**

Expected on the phone: `Pushed`, an id, the host fingerprint, `pending: []`. On the computer:

```bash
cd ~/ablage && git ls-remote --heads origin           # shows refs/heads/inbox/<id>
~/Projects/ablage/cli/target/debug/ablage pull         # integrated <id>
~/Projects/ablage/cli/target/debug/ablage show <id>    # item.json + files/01-hello.txt  21 B
```

Paste the phone's status text and the three command outputs into `docs/superpowers/specs/2026-08-21-ablage-design.md` under a new heading `## Spike result (2026-MM-DD)` together with the device model and Android version, and flip the "Open risk" paragraph in "Local repository" to state the result. Then:

```bash
cd ~/Projects/ablage && git add -A && git commit -m "feat(android): spike — orphan commit pushed to Forgejo from a device; key stack copied from strohhalm"
```

If the push fails on device but passed on the JVM (Task 10): capture the full cause chain from the status text and `adb logcat -s AblageSpike JGit`, add it to the spec under the same heading, and stop — the next step is a design decision (Kotlin `receive-pack` client), not a retry.

---

### Task 12: The `ablage` skill

**Files:**
- Create: `skills/ablage/SKILL.md`, `skills/ablage/references/item-schema.md`, `skills/ablage/references/consumers.md`, `skills/ablage/references/recovery.md`

**Interfaces:**
- Consumes: the CLI's commands and exit codes (Tasks 4–8).
- Produces: a skill an agent can follow to drain the queue without reading code.

- [ ] **Step 1: Write SKILL.md**

```markdown
---
name: ablage
description: Drain items shared from the phone (links, text, images, files + a comment) out of the ablage git repository into a knowledge base, or post new items from the CLI. Use when asked to "drain ablage", "ingest what I shared", "what did I share", "post to ablage".
user_invocable: true
---

# Ablage

Items shared from Android land in a git repository as `items/<YYYY>/<MM>/<id>/`.
The `ablage` CLI turns that into a queue with one cursor per *consumer* — a name
you choose (`kb-ingest` below). Two consumers never interfere.

## Setup check

```bash
ablage doctor
```
All lines `ok` or `warn`. A `fail` on `repo` means the clone is missing: `git clone ssh://git@<forgejo>/<user>/ablage.git ~/ablage`. A `warn inbox N branch(es)` just means `pull` has work to do.

## Drain the queue

```bash
ablage pull                               # fetch inbox/* branches, graft onto main, push, delete them
while id=$(ablage next kb-ingest); do      # exit 1 = drained; the loop ends by itself
  ablage show "$id" --json                 # item + files with absolute paths, size, blob id
  # … do the knowledge-base action (see below) …
  ablage ack kb-ingest "$id"               # only after the action succeeded
done
```

Never `ack` before the action is durable. Never share a cursor name between two
purposes. Re-running the loop after a crash resumes at the first un-acked item.

## Deciding what to do with an item

`ablage show ID --json` → `{ "item": {id, created_at, source, title, url, text, comment, tags}, "dir": "…", "files": [{name, path, size, blob}] }`.

| item looks like | do |
| --- | --- |
| `url` set | the link is the payload; `comment` is the user's note about it. Route like the Telegram bot did: media hosts → media inbox, else web inbox; carry the comment along |
| `files` non-empty, images | screenshots/photos; `comment` says why they matter. Copy to `sources/<type>/`, keep the id in the target's frontmatter |
| `files` non-empty, PDF/doc | a document source; same as above |
| only `text`/`comment` | a note; treat `comment` as the note and `text` as quoted material |

The item directory is immutable history. Copy out of it; never edit inside it.

## Post from the CLI

```bash
ablage post -c "why this matters" -u https://example.com
ablage post -c "scan" ~/Downloads/invoice.pdf
ablage post --text "a thought" --no-push     # commit locally only
```
Prints the new id. `post` goes straight to `main` (the computer has the repository).

## Exit codes

0 ok · 1 drained / not found · 2 usage · 3 git failure (message on stderr).

## References

- `references/item-schema.md` — the contract, field by field
- `references/consumers.md` — naming consumers, cursors, multiple machines
- `references/recovery.md` — push rejected, host key changed, stale `inbox/*` branches
```

- [ ] **Step 2: Write the three references**

`references/item-schema.md`: copy the spec's "Repository layout (the contract)" section verbatim (from `### Repository layout` through the end of `### File names`), preceded by one line: `Copied from docs/superpowers/specs/2026-08-21-ablage-design.md; the spec wins on conflict.`

`references/consumers.md`:
```markdown
# Consumers and cursors

- A consumer is a name: `[A-Za-z0-9_-]{1,64}`. Pick one per *purpose*
  (`kb-ingest`, `backup`, `review`), not per machine or per session.
- The cursor is one file, `$XDG_STATE_HOME/ablage/cursors/<name>`
  (`~/.local/state/…`), containing the last acked id. It is local to the
  machine. Two machines draining with the same consumer name will each process
  every item once — usually wrong; give them different names or drain from one.
- `ablage ack` refuses to move backwards; `--force` re-queues everything after
  the given id for that consumer. To replay from the start, delete the file.
- Cursors are never in the repository. Nothing you do with cursors changes git.
```

`references/recovery.md`:
```markdown
# Recovery

## `ablage pull` exits 3 with "push … rejected"
Another machine pushed `main` in between. `pull` already retried once with a
rebase. Run `ablage pull` again; if it still fails, `cd ~/ablage && git status`
— a cherry-pick in progress means a conflict, which the layout makes impossible
unless someone hand-edited `main`. `git cherry-pick --abort`, then `pull`.

## "main is pushed, but deleting inbox branches failed"
Harmless. `main` is correct; re-run `ablage pull` and the branches go away
(already-integrated items are recognised and skipped).

## Host key changed (on the phone)
The app refuses to push and says so. If the server really changed its key,
re-trust in the app's setup screen. If it did not, stop and find out why.

## `inbox/*` branches that are not item ids
`pull` warns and ignores them. Delete by hand if they are junk:
`git push origin --delete inbox/<name>`.

## The phone shows items pending for a long time
It has no network, or the key was removed from the forge. `ablage doctor` on
the computer shows whether `inbox/*` branches are arriving. The phone keeps
every unpushed item until it succeeds; nothing is lost by waiting.
```

- [ ] **Step 3: Check the skill loads and commit**

Run: `ls ~/Projects/ablage/skills/ablage ~/Projects/ablage/skills/ablage/references && head -5 ~/Projects/ablage/skills/ablage/SKILL.md`
Expected: `SKILL.md` with the frontmatter above; three reference files.

```bash
cd ~/Projects/ablage && git add skills && git commit -m "docs(skill): ablage skill for draining the queue into a knowledge base"
```

---

### Task 13: Route the knowledge base to the skill

**Files:**
- Modify: `~/Projects/knowledge-base/CLAUDE.md` (one table row)

- [ ] **Step 1: Add the routing line**

In `~/Projects/knowledge-base/CLAUDE.md`, find the "When → Then" style table nearest the top that routes agents to sub-project docs (search for `kb-ingres-bot`); add one row after it:

```markdown
| Drain items shared from the phone (links, images, files + comment) into the wiki, or ask "what did I share" | `~/Projects/ablage/skills/ablage/SKILL.md` — the Ablage queue; the Telegram bot stays the URL-only path |
```

If the file has no such table, add a short section `## Ablage` directly above `## Layers` with the same sentence.

- [ ] **Step 2: Commit in the knowledge base**

```bash
cd ~/Projects/knowledge-base && git add CLAUDE.md && git commit -m "docs: route phone-shared items to the ablage skill"
```

---

## Self-review notes

- Spec coverage: contract → Tasks 2–3; CLI commands `pull/ls/show/next/ack/post/doctor` → Tasks 4–8; fixtures shared with the app → Task 2 (the app's reading of them is in the next plan); spike (a) JVM → Task 10, (b) device → Task 11; key stack copied → Task 11; skill and KB routing line → Tasks 12–13. Not in this plan, by design: Share and Setup screens, `PushWorker`, host-key pinning in the app, signing key and release — the app plan, written after Task 11's result.
- The app plan must reuse exactly these names: `OrphanCommitWriter.writeItem/pendingIds/forget`, `InboxPusher.push` → `PushOutcome`, `SshTransport.install`, `de.nereide.ablage.domain.ssh.*`.
