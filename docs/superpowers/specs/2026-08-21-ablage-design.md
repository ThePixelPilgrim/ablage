# Ablage — Design

**Date:** 2026-08-21
**Status:** approved, ready for planning

## Purpose

Ablage is the ingress path into a personal knowledge base. From any Android app
the user shares a link, text, images, or arbitrary files, adds an optional
comment, and taps Save. The item lands as a directory in a git repository and is
pushed over SSH to a remote (Forgejo today; any SSH git remote tomorrow). On the
computer that hosts the knowledge base, a Rust CLI pulls the repository and
exposes the items as a queue that several consumers can drain independently.

A *consumer* is any process that reads items — a knowledge-base ingest
script, an agent, a backup job. Each consumer identifies itself by a name it
chooses freely (`kb-ingest` is used as the example throughout) and keeps its
own cursor, so two consumers never interfere.

There is no server component of our own. The remote git repository *is* the
server; TLS, authentication, token revocation, browsing, history and backup come
from the forge for free.

### Success criteria

- Sharing from any app to Ablage, typing a comment and tapping Save takes under
  five seconds and works without network. The item is pushed automatically
  once the phone is online.
- On the computer, `ablage pull && ablage next kb-ingest` yields the next item
  the consumer named `kb-ingest` has not processed; `ablage ack` advances only
  that consumer's cursor.
- A second consumer with its own name sees every item independently.
- Every item produced by the app is byte-for-byte reproducible by
  `ablage post` and vice versa; both are validated against one fixture set.
- An agent can drain the queue into the knowledge base by following
  `skills/ablage/SKILL.md` without reading code.

### Non-goals

- An HTTP/HTTPS transport or a forge-specific API. SSH + git only. If the git
  library fails on-device the fallback is our own `receive-pack` client, not HTTP.
- Editing or deleting items from the phone. Items are immutable; corrections are
  new items.
- Per-file comments. One share is one item; the comment applies to the set.
- Browsing items on the phone. The forge's web UI is the browser.
- Multiple remotes per install.
- Image downscaling or transcoding. Files are stored as shared.

## Repository layout (the contract)

All producers write, and all consumers read, this layout. It is the only
interface between the three components.

```
items/<YYYY>/<MM>/<id>/item.json
items/<YYYY>/<MM>/<id>/files/<NN>-<name>      (directory absent when no files)
```

- `id` = `<UTC yyyyMMdd'T'HHmmss'Z'>-<4 lowercase hex chars, random>`, e.g.
  `20260821T141503Z-7f3a`. Lexical order of ids — and of full paths, because the
  shard is derived from the id — is arrival order. An id alone determines its
  path.
- The shard is by month. At a few shares per day that is ~100 entries per
  directory and 12 per year. The reason is not the filesystem (modern
  filesystems handle large directories) but git, which rewrites the parent tree
  object on every commit, and the forge UI, which renders a directory listing
  in one page with a last-commit lookup per entry.
- One item = one commit. A consumer doing `git pull` sees either the whole item
  or nothing. Commit message: `ablage: <id> <first 60 chars of comment, else
  url, else first file name>`.
- Nothing else lives in the repository. No cursors, no consumer state, no
  configuration. Consumer state is local to each consumer.

### Two stages: `inbox/<id>` branches and `main`

Producers on the phone do not know the remote's state. Each item is pushed as a
**parentless commit** whose tree contains only `items/<YYYY>/<MM>/<id>/…`, to
the branch **`refs/heads/inbox/<id>`**. Pushing a new ref can never be
rejected as non-fast-forward, needs no fetch, and no rebase.

Integration onto `main` is the CLI's job (`ablage pull`): fetch `inbox/*`,
cherry-pick each root commit onto `main` (author, date and message preserved;
paths are unique per item, so a cherry-pick cannot conflict), push `main`, then
delete the integrated `inbox/<id>` branches on the remote. `main` therefore
has exactly the linear one-commit-per-item history described above; it is
simply assembled on the computer rather than on the phone.

Consequence: until someone runs `ablage pull`, an item exists only as an
`inbox/<id>` branch. Forgejo shows those as branches immediately, so nothing is
invisible; consumers always start with `pull` anyway. `ablage post` on the
computer writes to `main` directly — it has the repository.

### `item.json`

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

| field | meaning |
| --- | --- |
| `id` | as above |
| `created_at` | RFC 3339, UTC, second precision; equals the id's timestamp |
| `source` | `ablage-android` or `ablage-cli`; free string for future producers |
| `title` | Android `EXTRA_SUBJECT` / CLI `--title`, else `null` |
| `url` | first `http(s)://` URL found in `text`, or `--url`, else `null` |
| `text` | the shared text verbatim, else `null` |
| `comment` | the user's comment, else `null` |
| `tags` | always `[]` in v1; reserved for consumers' conventions |

Rules:

- Absent values are `null`, never omitted, so `jq` filters stay simple.
- Keys are written in the order above; two-space indentation; UTF-8; trailing
  newline. This makes the app and the CLI output byte-identical.
- `item.json` carries no file manifest. The `files/` directory is the
  manifest: order, name and type are in the filenames, size and content hash
  come from git (`git ls-tree -l`). A second copy would have to be kept in
  sync on every `git rm`, for no information gain.
- An item with `text`, `url`, `comment` all `null` and no `files/` directory is
  invalid. Producers refuse to create it.
- Field names follow the W3C Web Share Target vocabulary (`title`, `text`,
  `url`), which maps one-to-one onto Android's `EXTRA_SUBJECT`/`EXTRA_TEXT`;
  `EXTRA_STREAM` maps onto `files/`.

JSON was chosen over YAML/Markdown-with-frontmatter because it has the broadest
tooling with the fewest dependencies: `org.json` ships in Android, `jq` is
ubiquitous, `serde_json` is standard, and JSON cannot be mis-parsed by an
indentation slip.

### File names

`files/<NN>-<name>`, e.g. `files/01-IMG_2041.jpg`, `files/02-IMG_2042.jpg`.

1. `NN` is the 1-based position in share order, two digits (three from the
   100th file on). Sorting `files/` by name is share order; the prefix also
   makes collisions impossible.
2. `name` is the provider's display name, with every character outside
   `[A-Za-z0-9._-]` replaced by `_`, leading dots stripped, capped at 100
   characters keeping the extension.
3. If the provider gives no display name (common for `content://…/media/1234`),
   `name` is `file.<ext>` with `ext` derived from the MIME type (`bin` if
   unknown). If it gives a name without an extension but a known MIME type,
   the extension is appended. The type therefore always survives in the name.

## Architecture

```
phone (Ablage app) ──git push over SSH──▶  remote repo "ablage"  ◀──git pull──  computer
                                                                         │
                                                        ablage CLI: pull / ls / show / next / ack / post
                                                                         │
                                                        consumers, one cursor each: kb-ingest, …
```

Three components in one repository, `~/Projects/ablage`:

```
ablage/
├── android/          Gradle root, package de.nereide.ablage
├── cli/              Rust crate `ablage`, binary `ablage`
├── skills/ablage/    SKILL.md + references/ for agents operating the queue
├── docs/superpowers/{specs,plans}/
├── CLAUDE.md
└── README.md
```

## Android app

### Technology

Kotlin · Jetpack Compose + Material 3 · DataStore · WorkManager · JGit +
Apache MINA SSHD. Same stack as Strohhalm, and most of the plumbing is copied
from it (see "Reuse from Strohhalm").

Git engine: **plain JGit's object layer plus `PushCommand`** — `ObjectInserter`
for blobs, `TreeFormatter` for trees, `CommitBuilder` for the commit, and
`PushCommand` over JGit's `SshdSessionFactory`. No `CloneCommand`, no working
tree, no index: files go straight from the content provider stream into the
object database. JGit is the only push-capable library in the proven dependency
set, and its SSH wiring is device-verified in Strohhalm. The repository is
SHA-1 (JGit's limitation); Ablage creates the repository, so this is
acceptable.

Rejected alternatives:

- **A working-tree clone on the phone** (`clone --depth 1`, `add`, `commit`,
  `push`, rebase on rejection) — grows with every file ever shared, needs a
  fetch before every push, and carries a rebase path. Replaced by the
  orphan-commit design; see "Two stages".
- **Grafting onto `main` on the phone** with a `filter=blob:none` partial fetch
  — keeps the contract single-stage but depends on partial-clone support in the
  client, which is unverified on Android, and keeps the fetch-and-rebase path.
- **Forge REST API (Forgejo contents endpoint)** — no server of our own either,
  but base64 uploads, request-size caps, one forge only. Provider independence
  and offline capture decided against it.
- **Our own server** — the thing the project exists to avoid.
- **Strohhalm's Kotlin protocol engine** — fetch-only; it has no pack writer,
  object serialiser, or `receive-pack` client. Extending it is the designated
  fallback if JGit push fails on-device, not the first choice.
- **HTTPS + token** — zero code, zero tests exist for JGit's HTTP transport on
  this stack, while SSH key generation, encrypted storage, host-key pinning and
  the key-setup UI are done. Excluded by decision, not merely deferred.

### Screens

Exactly two.

1. **Share** — the `ACTION_SEND` / `ACTION_SEND_MULTIPLE` target for `*/*`.
   Shows what was received (thumbnail, link, or text), a comment field, the
   total size, and Save. Above 25 MB (adjustable in setup) a warning is shown;
   Save stays enabled. Save streams the files into the local object database,
   writes `item.json` as a blob, builds the trees and the parentless commit,
   records the pending push, and finishes. No network on this path.
   A share with no text and no files is refused with a message.
2. **Setup / status** — the launcher activity. Remote URL; the device's public
   key with a copy button and a link to the forge's key page; a Verify button
   that probes the host (trust-on-first-use host-key confirmation) and checks
   that the remote accepts pushes (a dry-run push); the number of unpushed
   items; Push now; the size-warning threshold.

No hardcoded user-facing strings in Compose; everything via `strings.xml`.

### Push worker

- A WorkManager one-shot `PushWorker` is enqueued after every commit and by
  Push now. It registers with `Constraints.NONE` (a WorkManager constraint
  defers silently) and checks connectivity itself.
- For every pending item, push `<commit sha>:refs/heads/inbox/<id>`. A ref
  that already exists with the same sha (push succeeded, acknowledgement lost)
  counts as success. Any other rejection is an error; there is no
  fast-forward case because each item has its own branch.
- After a successful push the item's objects are no longer needed on the
  phone: the worker deletes `refs/pending/<id>` and prunes unreachable objects.
  Growth is bounded by what has not been pushed yet.
- Failure → a notification with the mapped error and a retry with exponential
  backoff; also retried on the next share. Success is silent. A low-priority
  "n items pending" notification is shown only while unpushed items exist.
- Every JGit command gets `setTimeout()`. Cancellation via `runInterruptible`.

### Local repository

A bare JGit repository in `filesDir` — no storage permission, no working tree,
no remote-tracking refs, no history. It contains exactly the objects of items
not yet pushed, plus one local ref per pending item (`refs/pending/<id>`) so a
crash between commit and push loses nothing. The remote's contents are never
fetched. Writing an item is: insert file blobs while streaming from the content
provider, insert the `item.json` blob, build `files/` → `<id>/` → `<MM>/` → `<YYYY>/` → `items/` →
root trees, build a commit with no parent, update `refs/pending/<id>`.

**Resolved (spike, 2026-08-23):** JGit `PushCommand` from a bare repository to
a new ref over the Strohhalm SSH stack works on a real device against
Forgejo — a parentless commit pushed to `inbox/<id>` and drained by the CLI's
`pull`. No Kotlin `receive-pack` fallback is needed. See "Spike result
(2026-08-23)" below for the evidence.

### Authentication

SSH only. Ed25519 key generated on first launch, seed encrypted with AES-GCM
under the Android Keystore, never written outside internal storage. Host key
pinned on first verified connection; a changed host key blocks the push with a
notification that offers re-trust. All of this is Strohhalm code, copied.

### Reuse from Strohhalm

Files are **copied**, not shared as a module; the apps must not be coupled.

| piece | Strohhalm file(s) |
| --- | --- |
| Build scaffold, version catalog, `versionCode` derivation, `isMinifyEnabled = false`, META-INF excludes | `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `app/build.gradle.kts`, `app/proguard-rules.pro` |
| MINA bootstrap (must run in `Application.onCreate`) | `domain/SshdEnvironment.kt` |
| JGit on Android | `domain/AndroidSystemReader.kt` |
| Key store | `domain/EncryptedSshKeyStore.kt`, `KeystoreCipher.kt`, `SshKeyStore.kt`, `OpenSshPublicKey.kt` |
| Host-key pinning | `domain/HostKeyVerifier.kt` |
| JGit-over-SSHD session factory, in-memory keys, rejection side-channel | `domain/JGitMirror.kt:367-461` |
| Progress / cancel bridge | `domain/JGitMirror.kt:280-321` |
| Error mapping pattern (extended with push codes) | `domain/SyncError.kt`, `ui/common/SyncErrorText.kt` |
| DI, settings, view-model factories | `AppContainer.kt`, `data/SettingsRepository.kt`, `ui/common/ViewModelFactories.kt` |
| Notifications | `work/SyncNotifier.kt`, `work/NotificationIds.kt` |
| Forge key-page links (add generic Forgejo) | `domain/KeySetupLinks.kt` |
| JVM test harness: in-process `SshServer` exec'ing real `git` | `test/…/git/MirrorEndToEndTest.kt:344-468`, `JGitMirrorDiagnosticHangTest.kt` |

Constraints inherited verbatim: `isMinifyEnabled = false` with no keep-rule
"fixes" (JGit and MINA resolve via `ServiceLoader`); `SshdEnvironment.install`
before any SSHD class loads; `setTimeout()` on every JGit command; sshd 2.14
cannot use JDK EdEC keys (use the `eddsa` library; RSA for test fixtures);
`JAVA_HOME` = Temurin 17 for Gradle 8.9; `versionName` lives only in
`version.properties`.

Must be new: the object-layer item writer (`ObjectInserter`, `TreeFormatter`,
`CommitBuilder`), `PushCommand` use, the share-target activity and stream
copying, size warning, `PushWorker` (Strohhalm declares WorkManager but never
wrote a worker), a new signing key `ablage` per
`~/Projects/android-signing-backup/README.md`.

### Package layout

```
de.nereide.ablage
├── AblageApp.kt              Application: SshdEnvironment.install, AppContainer
├── data/                     SettingsRepository (DataStore)
├── domain/
│   ├── item/                 ItemId, FileNaming, ItemJson (writer), ItemWriter (pure, testable)
│   ├── git/                  AblageRepo: write item objects / push pending / prune (only file importing JGit/MINA)
│   ├── ssh/                  copied key store, host-key verifier, SshdEnvironment
│   └── SyncError.kt
├── work/                     PushWorker, PushNotifier, NotificationIds
└── ui/
    ├── share/                ShareActivity, ShareScreen, ShareViewModel, ShareState
    └── setup/                MainActivity, SetupScreen, SetupViewModel
```

`domain/git/AblageRepo.kt` is the only `src/main` file that may import JGit or
MINA. Library exceptions never leave it; they are mapped to `SyncError`.

## Rust CLI

Crate `cli/`, binary `ablage`. Rules as in the knowledge base's `kb-ingres-bot`:
pure Rust, no `-sys` crates, external tools as subprocesses.

- **Git via the `git` subprocess.** Not `git2` (libgit2, C) and not `gix`
  (pure Rust but a large dependency for `pull`/`add`/`commit`/`push`). `ablage
  doctor` and every command preflight for `git` and fail with an install hint.
- Crates: `clap` (derive), `serde`, `serde_json`, `chrono` (serde, clock),
  `anyhow`, `sha2`, `rand`. Nothing else without a stated reason.
- Repository path and cursor storage: superseded by
  [`2026-08-25-ablage-cli-cwd-design.md`](2026-08-25-ablage-cli-cwd-design.md)
  — the repository is the current directory (`git rev-parse --show-toplevel`,
  marked by `ablage init`/`ablage clone`), cursors live in
  `.ablage/cursors/<consumer>`, tracked by git.

| command | behaviour |
| --- | --- |
| `ablage pull` | `git pull --ff-only`; fetch `inbox/*`; cherry-pick every `inbox/<id>` whose item is not on `main`, in id order; push `main`; delete the integrated `inbox/*` branches on the remote. On a rejected push of `main` (another machine integrated concurrently): pull and retry once. Idempotent: re-running after a partial failure finishes the job |
| `ablage ls [--after ID] [--json]` | ids in order, optionally as JSON lines of `item.json` |
| `ablage show ID [--json]` | the item; `item.json` plus, per file, its absolute path, size and git blob id (from `git ls-tree -l`), computed on the fly |
| `ablage next CONSUMER [--json]` | first id greater than the cursor, or exit 1 with nothing printed when drained |
| `ablage ack CONSUMER ID` | write cursor; refuses to move it backwards unless `--force` |
| `ablage post [-c COMMENT] [-u URL] [-t TITLE] [--text TEXT] [FILE…] [--no-push]` | create an item exactly as the app would, commit on `main`, push |
| `ablage doctor` | checks `git`, repo, remote reachability, cursor dir, leftover `inbox/*` branches |

Exit codes: 0 ok, 1 drained / not found, 2 usage, 3 git failure. `--json`
output is meant for agents and scripts; default output is human-readable.

Ids generated by the CLI use the same format; `source` is `ablage-cli`.

### Shared fixtures

`cli/tests/fixtures/` holds a set of input descriptions (text, title, files,
comment) with the expected `item.json` and file names. The CLI's tests and the
app's JVM unit tests both read this directory. Any change to the contract
changes the fixtures first.

## Skill

`skills/ablage/SKILL.md`, triggered by "drain ablage", "ingest what I shared",
"what did I share", "post to ablage". It documents the procedure

```
ablage pull
while id=$(ablage next kb-ingest); do
  ablage show "$id" --json   → decide: URL → web/media inbox, files → sources/<type>/, text → note
  ablage ack kb-ingest "$id"
done
```

with `references/item-schema.md` (this spec's contract section), `references/
consumers.md` (naming consumers; one cursor per purpose; never share a cursor),
and `references/recovery.md` (push rejected, host key changed, stale `inbox/*` branches).

The knowledge base's root `CLAUDE.md` gets one routing line pointing at this
skill. Nothing else in the knowledge base changes; the Telegram bot stays.

## Error handling

| condition | app | CLI |
| --- | --- | --- |
| no network | commit succeeds, push deferred, "n pending" | `post` commits; push fails with exit 3 and says so; `--no-push` to be explicit |
| push rejected | same sha already on remote → success; otherwise notify, retry with backoff | `pull`: re-pull and retry once, then exit 3 with git's output |
| host key changed | push blocked, notification offers re-trust | n/a (system ssh) |
| auth failure | notification linking to key setup | git's message, exit 3 |
| invalid share (nothing to store) | refused with message | `post` with no inputs: exit 2 |
| share > threshold | warning, Save allowed | `--warn-above` not needed; prints size |
| local repo corrupt | app lists the lost pending ids in a notification and resets the repo; the source streams are gone, so they cannot be re-created | `doctor` reports; user re-clones |

## Testing

- **App**: JVM unit tests for `ItemId`, `FileNaming`, `ItemJson` against the
  shared fixtures; `AblageRepo` writes an item into a temp bare repo and
  `git ls-tree -r` / `git cat-file` confirm the tree and commit equal what
  `ablage post` produces; push against an in-process SSH server running
  `git receive-pack` (Strohhalm harness); `PushWorker` with a fake repo.
  Instrumented tests only for the Keystore path, as in Strohhalm.
- **CLI**: integration tests that create a temp bare remote, `post`, clone
  elsewhere, `ls`/`next`/`ack`; an `inbox/<id>` orphan commit pushed by a test
  helper is integrated by `pull` and the branch deleted; fixture tests for
  `item.json`.
- **Contract**: the fixture directory is the single source of truth for both.

## Risks and order of work

0. **Spike (gate for everything Android):**
   a. JVM: build an orphan commit with JGit's object layer in a bare repo and
      push it to `refs/heads/inbox/<id>` on an in-process SSH server running
      `git receive-pack`.
   b. Device: throwaway activity does the same against the real Forgejo over
      the copied SSH stack.
   If (a) or (b) fails: extend the Kotlin protocol stack with `receive-pack`,
   a pack writer and object hashing. No HTTP.
1. Contract: fixtures, then the CLI (needs no phone).
2. App: `domain/item` → `domain/git` → `PushWorker` → Share screen → Setup
   screen → signing key and first release.
3. Skill, and the one routing line in the knowledge base.

## Settled decisions

Reopen only on explicit request.

- Repository as the server; no HTTP transport, ever.
- SSH first, copying Strohhalm's key and host-key stack.
- JSON, not YAML or Markdown frontmatter.
- One directory per share; month shard; ids in UTC.
- Phone pushes parentless commits to `inbox/<id>`; no checkout, no clone, no
  fetch on the phone. The CLI integrates onto `main`.
- Everything is shareable; size warning, no refusal, no downscaling.
- Comment optional; items immutable; no phone-side browsing.
- One remote per install; branch `main`.
- Git identity `Ablage <ablage@<device model>>`.
- CLI in Rust in this repository, git as a subprocess, cursors in XDG state.
- Files copied from Strohhalm, no shared module.

## Spike result (2026-08-23)

Passed. JGit's object layer plus MINA SSHD pushed a parentless commit from a
real device to `inbox/<id>` on the Forgejo remote, and the Rust CLI drained it
onto `main`. No Kotlin `receive-pack` fallback is needed.

Device: Motorola Edge 60, Android (version not recorded). App build: GitHub
prerelease v0.1.0-spike, installed via Obtainium. Remote:
`ssh://git@code.nereide.de/ThePixelPilgrim/ablage-dokumente.git`.

Phone status text after tapping "Push a test item":

```
Pushed
id=20260823T150026Z-d874
host key: SHA256:lDV8oZpU8KbMp5Z2ddXkRQVSw5b30cSyHzIoE41Arbo
pending: []
```

Computer (`cd ~/ablage`):

```
$ git ls-remote --heads origin
1723fb9e6a8107a511d0fceb9f99d0acb9b948f2	refs/heads/inbox/20260823T150026Z-d874
a58ade821c8aa045e10452f94d9447bacbde2ca5	refs/heads/main

$ ablage pull
integrated 20260823T150026Z-d874

$ ablage show 20260823T150026Z-d874
{
  "id": "20260823T150026Z-d874",
  "created_at": "2026-08-23T15:00:26Z",
  "source": "ablage-android",
  "title": null,
  "url": null,
  "text": null,
  "comment": "spike push from motorola edge 60",
  "tags": []
}
files:
  01-hello.txt  21 B  cec8babfd939f23a6e153164f133054d006e7eea  /home/christoph/ablage/items/2026/08/20260823T150026Z-d874/files/01-hello.txt
```

Afterwards, `git log --oneline` on `main` showed
`7de452e ablage: 20260823T150026Z-d874 spike push from motorola edge 60` on
top of `a58ade8 Initial commit`; `git ls-remote --heads origin` showed only
`refs/heads/main` at `7de452e` — the inbox branch was gone.
