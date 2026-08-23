# Ablage — Android app design

**Date:** 2026-08-23
**Status:** approved, ready for planning

## Relation to the main spec

This document refines the "Android app" section of
[`2026-08-21-ablage-design.md`](2026-08-21-ablage-design.md) now that the spike
has passed. The contract (repository layout, `item.json`, file names,
`inbox/<id>` staging) is unchanged and is still owned by the main spec. Where
the two documents describe the app differently, **this document wins**; the
differences are listed in "Departures from the main spec" and nowhere else, so
there is exactly one place to look.

## UX principles

**One destination, no browsing.** Exactly one remote URL is configured; sharing
always uses it. The app has no file picker and no item view — ever. The forge's
web UI browses; the CLI drains.

**The launcher is Setup.** Opening Ablage from the launcher shows the
Setup/status screen, headed by a short explanation: share anything with Ablage
from any app and it is stored in the configured git repository. That sentence is
the whole user manual.

**Sharing is an overlay, not a screen.** The share target is a dialog-themed
`ShareActivity` (translucent dialog theme, `windowIsFloating`) so the sharing
app stays visible and dimmed behind a Compose card. The user never feels they
left the app they were in.

**Saving is local; pushing is background.** Save finishes when the commit exists
on the phone. The network is somebody else's problem — `PushWorker`'s.

### The share card

| element | behaviour |
| --- | --- |
| preview | thumbnail for images, the link for a URL, the text for text; for several files a count and their names |
| comment field | optional, single field for the whole item |
| total size | always shown; above the threshold (default 25 MB) with a warning — **Save stays enabled** |
| Save | switches the card to a progress indicator while files stream from the content provider into the local bare repo (`OrphanCommitWriter.writeItem`); the overlay closes when the commit exists locally |
| Cancel | dismisses; nothing is written |

A share with nothing to store — no text, no url, no files — is refused with a
message and a Close button. That is the *only* refusal: nothing is ever refused
for configuration reasons.

**Design constraint.** The container is a thin wrapper around the content. The
`ShareScreen` content composable takes state and callbacks and knows nothing
about being in a dialog; the dialog card is one wrapper, and a bottom sheet is a
second one we may add later (see [`docs/future-additions.md`](../../future-additions.md)).
Nothing in the content composable may depend on the dialog.

### Pushing

A WorkManager one-shot `PushWorker` is enqueued after every save and by "Push
now", with
`setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)` — close in
time, but never blocking the UI and never failing when the expedited quota is
exhausted. `Constraints.NONE`; the worker checks connectivity itself, because a
WorkManager constraint defers silently and the user would see nothing.

### Notifications

All notifications live in one group, `ablage`, with a group summary.

| notification | channel | when |
| --- | --- | --- |
| "Pushed" + the item's comment, else url, else first file name (the same precedence as the commit subject) | results (default) | one per pushed item, so the user sees each share arrive |
| the mapped `SyncError` text + a **Retry** action | results (default) | one per failed item |
| "n items pending", ongoing | pending (low) | only while unpushed items exist |
| "Set up Ablage to push n pending items", opens Setup | results (default) | exactly one, while no remote is configured or the host key is not yet trusted |

Two channels: **results** at default importance, **pending** at low importance
so the ongoing indicator never makes a sound.

### Setup / status screen

- **queue status card**, always visible, the first element on the screen,
  above the explanation block: a large count — "n items waiting to be pushed"
  or, when zero, "Everything is pushed" — the time of the last successful push
  ("last push: 2 min ago" / "never"), the current state (idle / pushing… with
  the item being pushed / waiting for network / blocked: &lt;reason, e.g. set
  up the remote, host key changed&gt;), and the **Push now** button on the
  card itself, enabled only when the count is greater than zero and nothing is
  already pushing. The user must be able to open the app and see at a glance
  that nothing is lost — trust comes from the count, not from notifications.
- explanation block (as above)
- remote URL field
- the device's public key with a **Copy** button and a link to the forge's SSH
  key page (`KeySetupLinks` copied from Strohhalm, extended with a generic
  Forgejo entry)
- **Verify**: connect → trust-on-first-use host-key confirmation dialog showing
  the fingerprint → a dry-run push to check the remote accepts pushes
- status line: *unverified* / *verified on &lt;date&gt;* / *host key changed!*
- size-warning threshold, default 25 MB

The count is live: `SetupViewModel` reads `OrphanCommitWriter.pendingIds()` and
observes `PushWorker`'s state via WorkManager's
`getWorkInfosForUniqueWorkLiveData`/Flow, so the card updates while the screen
is open, and re-reads on resume.

A changed host key blocks pushing; the failure notification offers re-trust,
which opens Setup at the confirmation dialog.

No hardcoded user-facing strings in Compose; everything through `strings.xml`.

## Architecture

Package layout as in the main spec. The rule that only `domain/git/*.kt` may
import JGit or MINA in `src/main` stands, and library exceptions never leave
that package — they are mapped to `SyncError` there.

### Kept from the spike, verbatim

These names are already device-proven and are reused unchanged:

- `de.nereide.ablage.domain.git.OrphanCommitWriter` — `writeItem`, `pendingIds`,
  `forget`
- `de.nereide.ablage.domain.git.InboxPusher.push` → `PushOutcome`
  (`Pushed` / `AlreadyThere` / `Rejected`)
- `de.nereide.ablage.domain.git.SshTransport.install`
- `de.nereide.ablage.domain.git.SshdEnvironment`, `AndroidSystemReader`
- `de.nereide.ablage.domain.ssh.*` — `EncryptedSshKeyStore`, `SshKeyStore`,
  `KeystoreCipher`, `OpenSshPublicKey`, `HostKeyVerifier`

One signature change: `writeItem`'s file map currently holds `ByteArray`. It
takes a stream provider instead, so a 300 MB video is never resident in memory;
the name, the `refs/pending/<id>` semantics and the tree/commit bytes are
unchanged.

### Spike-only code to delete

| file / thing | replaced by |
| --- | --- |
| `domain/git/LoggingHostKeys.kt` | `domain/ssh/HostKeyVerifier` with the pinned key from `SettingsRepository` |
| the spike UI in `MainActivity.kt` | `MainActivity` becomes the host of `SetupScreen` |
| the `spike` `SharedPreferences` | `SettingsRepository` (DataStore) |
| `spike_*` strings in `strings.xml`, `main_placeholder` | the real strings |

### New components

| component | responsibility |
| --- | --- |
| `data/SettingsRepository` | DataStore: `remoteUrl`, `sizeWarnBytes`, `pinnedHostKey`, `verifiedAt`, `lastPushAt` (epoch millis, nullable). Exposes a `Flow<Settings>` and suspend setters |
| `domain/item/ItemJson` | serialise `item.json` — key order, two-space indent, UTF-8, trailing newline, `null` never omitted |
| `domain/item/FileNaming` | `files/<NN>-<name>` from display name and MIME type, per the contract's rules |
| `domain/item/ItemId` | `<UTC stamp>-<4 hex>`, and the commit subject's `comment → url → first file name` precedence |
| `domain/SyncError` | sealed hierarchy of failure causes; **produced only inside `domain/git`**, never carrying a library exception |
| `ui/common/SyncErrorText` | maps `SyncError` to a string resource; the only place error text exists |
| `work/PushWorker` | for each pending id: push, notify, prune. Idempotent. Writes `lastPushAt` to `SettingsRepository` after each successful push |
| `work/PushNotifier` | builds the four notification kinds and the group summary; owns the channels |
| `work/NotificationIds` | stable ids, one per item derived from the item id, plus the fixed summary/pending/setup ids |
| `ui/share/ShareActivity` | parses `ACTION_SEND` / `ACTION_SEND_MULTIPLE` for `*/*`, hosts `ShareScreen` in the dialog theme |
| `ui/share/ShareScreen` | container wrapper + a container-agnostic content composable |
| `ui/share/ShareViewModel`, `ShareState` | `Editing` / `Saving` / `Saved` / `Nothing to store`; performs the save off the main thread |
| `ui/setup/MainActivity` | launcher, hosts `SetupScreen` |
| `ui/setup/SetupScreen`, `SetupViewModel`, `SetupState` | settings, key, Verify, status; `SetupState` carries `pendingCount`, `lastPushAt`, `pushState` for the queue status card, plus Push now |
| `AppContainer` | manual DI: settings, key store, `OrphanCommitWriter`, `InboxPusher`, notifier, view-model factories |

`ItemJson` and `FileNaming` are genuinely new: `OrphanCommitWriter` takes a map
of relative path → content and knows nothing about item semantics. Nothing moves
out of it; the new classes sit above it and produce the map it consumes.

### Data flow

```
share intent
  → ShareViewModel: read title/text/uris, resolve names, sizes, MIME types
  → Save: ItemId + ItemJson + FileNaming  →  OrphanCommitWriter.writeItem
                                             (streams from the ContentResolver,
                                              commit recorded at refs/pending/<id>)
  → overlay closes; PushWorker enqueued (expedited-or-not)
  → PushWorker: for each pendingIds():
        no remote / untrusted host key → setup notification, stop
        InboxPusher.push(remoteUrl, id)
          Pushed | AlreadyThere → forget(id), prune, "Pushed …" notification
          Rejected              → SyncError notification + Retry, backoff retry
  → pending indicator updated; removed when pendingIds() is empty
```

**Crash safety.** The item is durable as soon as `writeItem` returns: the
objects are in the bare repository and `refs/pending/<id>` keeps them reachable.
A crash between save and push loses nothing — the next `PushWorker` run picks
the id up from `pendingIds()`. A crash between a successful push and `forget`
loses nothing either: the retry pushes the same sha, the remote already has it,
and `AlreadyThere` counts as success. Objects are pruned only after `forget`, so
growth is bounded by what has not been pushed.

## Error handling

Consistent with the main spec's table; this is the app column in full.

| condition | behaviour |
| --- | --- |
| no network | save succeeds; `PushWorker` detects it, retries with exponential backoff and on the next share; pending indicator shown; no failure notification for the first attempt |
| push rejected | same sha already on the remote → success (`AlreadyThere`); anything else → per-item failure notification with the mapped text and Retry, backoff retry |
| host key changed | push blocked for all items; one failure notification that opens Setup for re-trust; nothing is pushed until re-trusted |
| auth failure | failure notification linking to Setup, whose key block links to the forge's SSH-key page |
| unconfigured (no remote, or host key never trusted) | the share is **saved**; one "Set up Ablage to push n pending items" notification opening Setup |
| invalid share (no text, no url, no files) | refused in the overlay with a message and Close; nothing written |
| share over the size threshold | warning in the card; Save enabled; no other effect |
| local repo corrupt | the pending ids that cannot be read are listed in a notification, the bare repo is reset, and Setup shows the loss. The source streams are gone and the items cannot be re-created |

## Testing

JVM unit tests only; the tested surface is deliberately Android-free.

- `ItemJson`, `FileNaming`, `ItemId` against `cli/tests/fixtures/` — the same
  directory the CLI's tests read. Byte-for-byte, including the commit subject.
- `OrphanCommitWriter`: write an item into a temp bare repo, compare tree and
  commit with what `ablage post` produces for the same fixture.
- Push against the in-process `receive-pack` server already in
  `app/src/test/.../git/ReceivePackServer.kt`.
- `PushWorker` with a fake pusher: success, already-on-remote, rejection,
  unconfigured, host-key-changed — each asserting the notifications raised and
  whether `forget` was called.
- `ShareViewModel` and `SetupViewModel` state transitions with fakes.
- `SetupViewModel` shows the pending count from a fake `OrphanCommitWriter` and
  updates it when the fake's pending set changes.

No instrumented UI tests. Instrumented tests stay limited to the Keystore path,
as in Strohhalm. Every release gets one manual device check: share a link, share
three photos, share with the network off, share while unconfigured.

## Release

- `versionName=0.2.0` in `version.properties` (`versionCode` derived as before).
- GitHub prerelease `v0.2.0`, signed with the existing **Ablage** release key —
  the same key as `v0.1.0-spike`, so Obtainium upgrades in place instead of
  demanding an uninstall.
- Installed via Obtainium from the GitHub releases of this repository, with
  prereleases included.

## Non-goals

Explicitly out of scope, not merely deferred:

- a file picker in the app
- browsing, viewing or editing stored items
- editing a comment after Save (items are immutable; a correction is a new item)
- more than one remote
- any HTTP transport

## Departures from the main spec

| main spec | this document |
| --- | --- |
| "Screens. Exactly two." — Share is a screen | Share is a dialog overlay over the sharing app; Setup is the only full screen |
| `domain/git/AblageRepo.kt` is the single JGit/MINA file | the spike's split stands: `OrphanCommitWriter`, `InboxPusher`, `SshTransport`, `SshdEnvironment`, `AndroidSystemReader`. The rule is *only files under `domain/git/`*, not one file |
| `SshdEnvironment` listed under `domain/ssh/` | it lives in `domain/git/` with the other MINA-importing code; `domain/ssh/` holds the key store and host-key verifier |
| `domain/item/ItemWriter` | the same job, split into `ItemId` + `FileNaming` + `ItemJson`; there is no `ItemWriter` class |
| "Success is silent" | one notification per pushed item, grouped under `ablage`. The user asked to see each share arrive |
| a share with "no text and no files" is refused | refused when there is no text **and no url** and no files |
| nothing said about an unconfigured app | the share is saved and one setup notification is raised; configuration never blocks capture |
| `PushWorker` enqueued plainly | enqueued expedited with `RUN_AS_NON_EXPEDITED_WORK_REQUEST` |
