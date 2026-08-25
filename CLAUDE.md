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
| build or change the Android app | spec `docs/superpowers/specs/2026-08-23-ablage-app-design.md` — it wins over the main spec's "Android app" section |
| want to add a user-facing option that was postponed | `docs/future-additions.md` |
| touch SSH, keys, JGit or MINA | `android/app/src/main/java/de/nereide/ablage/domain/git/` and `~/Projects/strohhalm/CLAUDE.md` "Environment gotchas" |

The real data repo is `ssh://git@code.nereide.de/ThePixelPilgrim/ablage-dokumente.git`;
the repository is the current directory; `ablage init` or `ablage clone` first.

## Non-negotiable constraints

- Contract: `items/<YYYY>/<MM>/<id>/item.json`, `files/<NN>-<name>`, keys in order
  `id, created_at, source, title, url, text, comment, tags`, `null` never omitted.
- No HTTP transport. SSH + git only.
- Rust: `#![forbid(unsafe_code)]`, no `-sys` crates, clippy clean, git as a subprocess.
- Android: `de.nereide.ablage`, minSdk 26, targetSdk 35, `isMinifyEnabled = false`,
  `SshdEnvironment.install` first thing in `Application.onCreate`, `setTimeout(300)`
  on every JGit transport command, JGit/MINA imports only under `domain/git/`.
- Android: only `domain/git/*.kt` may import JGit or MINA; `SyncError` is produced
  there and nowhere else; every user-facing string is in `strings.xml`.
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
