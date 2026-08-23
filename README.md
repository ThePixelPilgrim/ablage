# Ablage

Share anything from Android into a git repository; drain it on your computer
with a CLI. The ingress path of a personal knowledge base, with no server of
its own — the git remote is the server.

## Status

Spec approved; the Rust CLI and the JVM (in-process SSH) spike are implemented.
The device spike — pushing an orphan commit from a phone to the real Forgejo —
has passed (2026-08-23). Next is the Android app: Share and Setup screens, push
worker. Implementation follows
[`docs/superpowers/plans/2026-08-22-ablage-spike-cli-skill.md`](docs/superpowers/plans/2026-08-22-ablage-spike-cli-skill.md).
The app's design is
[`docs/superpowers/specs/2026-08-23-ablage-app-design.md`](docs/superpowers/specs/2026-08-23-ablage-app-design.md);
user-facing options considered but postponed are in
[`docs/future-additions.md`](docs/future-additions.md).

## Deployment

- Source: [`ThePixelPilgrim/ablage`](https://github.com/ThePixelPilgrim/ablage) on GitHub.
- Data repo (the server): `ssh://git@code.nereide.de/ThePixelPilgrim/ablage-dokumente.git` (Forgejo).
- CLI: `cd cli && cargo build`, binary at `cli/target/debug/ablage`. Default
  repo dir is `~/ablage` (clone the data repo there), overridable with `$ABLAGE_DIR`.
- App (testing): installed on the phone via Obtainium, pointed at GitHub
  prereleases for this repo with "include prereleases" enabled.
