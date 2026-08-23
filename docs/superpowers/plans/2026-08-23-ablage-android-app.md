# Ablage — Android App Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Turn the proven spike into the shipping Ablage app: share anything from any Android app into a dialog overlay, save it locally as an orphan commit, and push it to `inbox/<id>` in the background with grouped notifications and a Setup screen that always shows the queue.

**Architecture:** Capture is local and always succeeds; the network is `PushWorker`'s problem. `ShareActivity` (a translucent dialog) collects the share, `domain/item` turns it into contract bytes, `OrphanCommitWriter` streams those into a bare JGit repository under `refs/pending/<id>`, and `PushCycle` — pure Kotlin, driven by `PushWorker` — pushes each pending id to `refs/heads/inbox/<id>`, notifies, forgets and prunes. Everything that imports JGit or MINA lives under `domain/git/`; everything above it speaks `SyncError`, `PendingItems` and `PushOutcome`.

**Tech Stack:** Kotlin 2.0.21 · AGP 8.7.3 / Gradle 8.9 / Java 17 (Temurin) · Jetpack Compose + Material 3 (BOM 2024.12.01) · DataStore Preferences 1.1.1 · WorkManager 2.9.1 · JGit 6.10.1 + Apache MINA SSHD 2.14 + `eddsa` 0.3 · JUnit 4, `kotlinx-coroutines-test`, Turbine, `org.json` (JVM, tests only).

**Specs:** `docs/superpowers/specs/2026-08-23-ablage-app-design.md` is the authority for this plan and wins over the "Android app" section of `docs/superpowers/specs/2026-08-21-ablage-design.md`, which still owns the contract ("Repository layout (the contract)"). Read both before Task 1.

**Starting point:** the spike is merged. `OrphanCommitWriter`, `InboxPusher`, `SshTransport`, `SshdEnvironment`, `AndroidSystemReader`, `domain/ssh/*`, `ReceivePackServer` and `OrphanCommitPushTest` already exist and are device-proven; this plan changes exactly one of their signatures (`writeItem`) and deletes exactly the spike-only code named in Task 5 and Task 9.

## Global Constraints

- Repository root is `~/Projects/ablage`; the app is `android/`, package `de.nereide.ablage`, application id `de.nereide.ablage`.
- **Contract (unchanged, owned by the main spec):** `items/<YYYY>/<MM>/<id>/item.json`, `files/<NN>-<name>` in share order; `id` = `<UTC yyyyMMdd'T'HHmmss'Z'>-<4 lowercase hex>`; `item.json` keys in this exact order — `id, created_at, source, title, url, text, comment, tags`; absent values are `null`, never omitted; two-space indent, UTF-8, trailing newline; no file manifest in `item.json`.
- Commit message: `ablage: <id> <first 60 chars of comment, else url, else first file name>` with newlines turned into spaces, trailing whitespace trimmed, and **no trailing space** when there is no detail.
- An item with `text`, `url`, `comment` all `null` and no files is invalid and is refused in the overlay. That is the only refusal; nothing is ever refused for configuration reasons.
- `minSdk 26`, `compileSdk`/`targetSdk 35`, Java 17, `isMinifyEnabled = false` (never "fix" with keep rules — JGit and MINA resolve via `ServiceLoader`).
- `SshdEnvironment.install(filesDir)` and `AndroidSystemReader.install()` run first in `AblageApp.onCreate`, before anything else.
- Every JGit transport command calls `setTimeout(300)`.
- **Only files under `android/app/src/main/java/de/nereide/ablage/domain/git/` may import JGit or MINA SSHD** in `src/main`. Library exceptions never leave that package; they are mapped to `SyncError` there. Tests may import both.
- `domain/SyncError` is, in the spec's exact words, "**produced only inside `domain/git`**, never carrying a library exception". The one sanctioned exception is `SyncError`'s own companion object in `domain/SyncError.kt`: it offers named factories — `SyncError.notConfigured()` and `SyncError.hostKeyChanged()` — for the two conditions the app diagnoses without a library ever being involved. `work/` and `ui/` call those factories; they never call the `SyncError` constructor and never name a `SyncErrorCode` to build one. Tests may call the constructor: they stand in for what `domain/git` would have produced, exactly as they may import JGit and MINA.
- No HTTP transport. SSH + git only.
- No hardcoded user-facing strings in Compose or in notifications; everything through `res/values/strings.xml`.
- JVM unit tests only. No instrumented UI tests; instrumented tests stay limited to the Keystore path. The tested surface is deliberately Android-free: pure classes plus fakes.
- Files copied from Strohhalm (`~/Projects/strohhalm`) are **copied, never shared as a module**, and every `strohhalm` identifier is renamed.
- `versionName` lives only in `android/version.properties`; `versionCode` is derived in `app/build.gradle.kts`.
- Every Gradle call: `export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk`. Always run tests with `--rerun` and read the per-class XML counts; `UP-TO-DATE` is not evidence.
- Commit once per task, conventional-commit style: `feat(android):`, `test(android):`, `refactor(android):`, `docs:`, `chore(android):`.

## File Structure

New and changed files, and what each is responsible for. Package root is `android/app/src/main/java/de/nereide/ablage/`.

| file | responsibility |
| --- | --- |
| `domain/item/ItemId.kt` | the id: generate, parse, `createdAt`, `relativeDir` |
| `domain/item/Item.kt` | the item's fields, url derivation, validity, commit subject |
| `domain/item/ItemJson.kt` | the exact `item.json` bytes |
| `domain/item/FileNaming.kt` | `<NN>-<name>` and the MIME→extension table |
| `domain/item/Text.kt` | code-point-aware helpers shared by the above |
| `domain/SyncError.kt` | `SyncErrorCode` + `SyncError`; no library types |
| `domain/git/GitErrors.kt` | the only place JGit/MINA exceptions are inspected |
| `domain/git/PendingItems.kt` | `StreamSource` + the interface the app above `domain/git` sees |
| `domain/git/OrphanCommitWriter.kt` | *(modified)* implements `PendingItems`, streams blobs |
| `domain/git/InboxPusher.kt` | *(modified)* `PushOutcome.Rejected` now carries a `SyncError` |
| `domain/git/PinnedHostKeys.kt` | trust-on-first-use `ServerKeyDatabase` built on `HostKeyVerifier` |
| `domain/git/RemoteProbe.kt` | Verify: connect, capture the fingerprint, dry-run push |
| `domain/git/LoggingHostKeys.kt` | *(deleted in Task 5)* |
| `data/SettingsRepository.kt` | DataStore: remote, threshold, pinned key, verifiedAt, lastPushAt |
| `work/PushCycle.kt` | pure push loop: push → notify → forget → prune |
| `work/PushEvents.kt` | what the cycle reports; implemented by `PushNotifier` |
| `work/PushWorker.kt` | thin WorkManager wrapper: connectivity, wiring, retry |
| `work/PushNotifier.kt` | the four notification kinds, the group summary, the channels |
| `work/NotificationIds.kt` | stable notification ids |
| `work/RetryReceiver.kt` | the Retry action's broadcast target |
| `work/PushStatus.kt` | `PushRunState` + the WorkManager-backed source the UI observes |
| `ui/common/SyncErrorText.kt` | `SyncErrorCode` → string resource, the only error-text mapping |
| `ui/common/ViewModelFactories.kt` | `CreationExtras.appContainer()` |
| `ui/share/ShareIntent.kt` | pure parsing of the share extras |
| `ui/share/ContentSource.kt` | describe/open a content URI; fake-able |
| `ui/share/ShareViewModel.kt` | `ShareState` machine, saving off the main thread |
| `ui/share/ShareScreen.kt` | container-agnostic content + the dialog card wrapper |
| `ui/share/ShareActivity.kt` | the `ACTION_SEND` target, dialog-themed |
| `ui/setup/SetupViewModel.kt` | queue card state, Verify, settings |
| `ui/setup/SetupScreen.kt` | the one full screen |
| `ui/setup/MainActivity.kt` | *(moved from `MainActivity.kt`)* launcher, hosts `SetupScreen` |
| `AppContainer.kt` | manual DI |
| `AblageApp.kt` | *(modified)* owns the container |

---

### Task 1: The contract in Kotlin — `ItemId`, `Item`, `ItemJson`, `FileNaming`

The app and the CLI must produce byte-identical items. The fixtures in `cli/tests/fixtures/` are the single source of truth for both; the Rust side already passes them (`cli/tests/contract.rs`). This task makes the Kotlin side pass the *same directory*, so a change to the contract breaks both at once.

Read `cli/tests/fixtures/README.md` and `cli/src/item.rs` + `cli/src/naming.rs` before writing code: the Kotlin here is a deliberate transliteration of that Rust, and any deviation is a bug.

**Files:**
- Create: `android/app/src/main/java/de/nereide/ablage/domain/item/{ItemId,Item,ItemJson,FileNaming,Text}.kt`
- Test: `android/app/src/test/java/de/nereide/ablage/domain/item/{ContractFixturesTest,ItemIdTest}.kt`
- Modify: `android/gradle/libs.versions.toml`, `android/app/build.gradle.kts`

**Interfaces:**
- Produces:
  - `de.nereide.ablage.domain.item.ItemId(value: String)` — `val value: String`, `val createdAt: String` (`2026-08-21T14:15:03Z`), `val relativeDir: String` (`items/2026/08/<id>`); `ItemId.generate(now: Instant, random: Random = Random.Default): ItemId`; `ItemId.parse(s: String): ItemId?` (null when malformed).
  - `Item(id: ItemId, source: String, title: String?, url: String?, text: String?, comment: String?)` with `Item.create(id, source, title, url, text, comment): Item` (derives `url` from `text` when `url` is null), `fun isValid(hasFiles: Boolean): Boolean`, `fun commitSubject(firstFileName: String?): String`, `Item.firstUrl(text: String?): String?`.
  - `ItemJson.render(item: Item): String` — the exact bytes of `item.json`, trailing newline included.
  - `FileNaming.fileName(position: Int, total: Int, displayName: String?, mime: String?): String` and `FileNaming.extensionForMime(mime: String): String?`.
- Consumes: nothing.

- [ ] **Step 1: Add `org.json` as a test-only dependency**

The fixtures' `input.json` must be parsed in tests. Android's `org.json` is a stub in unit tests (every method throws "not mocked"), so the real implementation goes on the test classpath only.

In `android/gradle/libs.versions.toml`, add to `[versions]`:
```toml
orgJson = "20240303"
```
and to `[libraries]`:
```toml
org-json = { group = "org.json", name = "json", version.ref = "orgJson" }
```

In `android/app/build.gradle.kts`, in `dependencies`, directly after `testImplementation(libs.junit)`:
```kotlin
    // The real org.json for tests; the platform's is a throwing stub in unit tests.
    testImplementation(libs.org.json)
```

- [ ] **Step 2: Write the failing fixture test**

```kotlin
// android/app/src/test/java/de/nereide/ablage/domain/item/ContractFixturesTest.kt
package de.nereide.ablage.domain.item

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The fixtures under cli/tests/fixtures are the contract, and the Rust CLI's
 * tests read the very same directory. Two copies of the expectations would
 * drift; one directory cannot.
 *
 * A Gradle unit test runs with the module directory (android/app) as its working
 * directory, hence the relative path.
 */
class ContractFixturesTest {

    private val fixtures = File("../../cli/tests/fixtures")

    @Test
    fun `every fixture reproduces item json, the file names and the commit subject`() {
        val cases = fixtures.listFiles()!!.filter { it.isDirectory }.sortedBy { it.name }
        assertTrue("expected the fixture cases, found ${cases.size}", cases.size >= 8)

        for (case in cases) {
            val input = JSONObject(File(case, "input.json").readText())
            val inputFiles: JSONArray = input.getJSONArray("files")
            val names = (0 until inputFiles.length()).map { i ->
                val f = inputFiles.getJSONObject(i)
                FileNaming.fileName(
                    position = i + 1,
                    total = inputFiles.length(),
                    displayName = f.orNull("display_name"),
                    mime = f.orNull("mime"),
                )
            }
            val item = Item.create(
                id = requireNotNull(ItemId.parse(input.getString("id"))) { "${case.name}: bad id" },
                source = input.getString("source"),
                title = input.orNull("title"),
                url = input.orNull("url"),
                text = input.orNull("text"),
                comment = input.orNull("comment"),
            )

            if (File(case, "expected/invalid").exists()) {
                assertFalse("${case.name}: must be refused", item.isValid(names.isNotEmpty()))
                continue
            }
            assertTrue("${case.name}: must be accepted", item.isValid(names.isNotEmpty()))

            assertEquals(
                "${case.name}: item.json",
                File(case, "expected/item.json").readText(),
                ItemJson.render(item),
            )
            assertEquals(
                "${case.name}: file names",
                File(case, "expected/files.txt").readLines().filter { it.isNotEmpty() },
                names,
            )
            assertEquals(
                "${case.name}: commit subject",
                File(case, "expected/subject.txt").readText().trimEnd('\n'),
                item.commitSubject(names.firstOrNull()),
            )
        }
    }

    private fun JSONObject.orNull(key: String): String? = if (isNull(key)) null else getString(key)
}
```

```kotlin
// android/app/src/test/java/de/nereide/ablage/domain/item/ItemIdTest.kt
package de.nereide.ablage.domain.item

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import kotlin.random.Random

class ItemIdTest {

    @Test
    fun `an id is the UTC stamp and four lowercase hex characters`() {
        val id = ItemId.generate(Instant.parse("2026-08-21T14:15:03Z"), Random(1))
        assertEquals(21, id.value.length)
        assertEquals("20260821T141503Z", id.value.substring(0, 16))
        assertEquals('-', id.value[16])
        assertTrue("suffix: ${id.value}", id.value.substring(17).all { it in "0123456789abcdef" })
    }

    @Test
    fun `created_at and the shard come out of the id`() {
        val id = requireNotNull(ItemId.parse("20260821T141503Z-7f3a"))
        assertEquals("2026-08-21T14:15:03Z", id.createdAt)
        assertEquals("items/2026/08/20260821T141503Z-7f3a", id.relativeDir)
    }

    @Test
    fun `malformed ids are rejected`() {
        assertNotNull(ItemId.parse("20260821T141503Z-7f3a"))
        assertNull("uppercase hex", ItemId.parse("20260821T141503Z-7F3A"))
        assertNull("wrong separator", ItemId.parse("20260821T141503Z_7f3a"))
        assertNull("too short", ItemId.parse("20260821T141503Z-7f3"))
        assertNull("not a date", ItemId.parse("20261321T141503Z-7f3a"))
        assertNull("not an id at all", ItemId.parse("2026-08-21-nope"))
    }

    @Test
    fun `a generated id round-trips through parse`() {
        val generated = ItemId.generate(Instant.parse("2026-01-02T03:04:05Z"), Random(7))
        assertEquals(generated.value, ItemId.parse(generated.value)?.value)
    }
}
```

- [ ] **Step 3: Run the tests and watch them fail**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -20
```
Expected: compilation failure — `Unresolved reference: ItemId`, `Item`, `ItemJson`, `FileNaming`.

- [ ] **Step 4: Write the shared text helpers**

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/item/Text.kt
package de.nereide.ablage.domain.item

/**
 * `take(n)` counting Unicode code points, not UTF-16 units — Rust's
 * `chars().take(n)` sees one char for an emoji and the CLI's output must match
 * ours byte for byte.
 */
internal fun String.takeCodePoints(n: Int): String {
    if (n <= 0) return ""
    var index = 0
    var taken = 0
    while (index < length && taken < n) {
        index += Character.charCount(codePointAt(index))
        taken++
    }
    return substring(0, index)
}

/** Length in Unicode code points, for the same reason. */
internal fun String.codePointLength(): Int = codePointCount(0, length)

internal fun Char.isAsciiLetterOrDigit(): Boolean =
    this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9'
```

- [ ] **Step 5: Write `ItemId`**

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/item/ItemId.kt
package de.nereide.ablage.domain.item

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.random.Random

/**
 * `<UTC yyyyMMdd'T'HHmmss'Z'>-<4 lowercase hex>`, e.g. `20260821T141503Z-7f3a`.
 *
 * Lexical order of ids is arrival order, and an id alone determines its path —
 * the month shard is derived from it, never stored.
 */
@JvmInline
value class ItemId(val value: String) {

    /** RFC 3339, UTC, second precision. Cut out of the id rather than re-parsed. */
    val createdAt: String
        get() = "${value.substring(0, 4)}-${value.substring(4, 6)}-${value.substring(6, 8)}" +
            "T${value.substring(9, 11)}:${value.substring(11, 13)}:${value.substring(13, 15)}Z"

    /** `items/<YYYY>/<MM>/<id>`, the item's directory relative to the repository root. */
    val relativeDir: String
        get() = "items/${value.substring(0, 4)}/${value.substring(4, 6)}/$value"

    override fun toString(): String = value

    companion object {
        private const val STAMP_LENGTH = 16
        private const val ID_LENGTH = STAMP_LENGTH + 1 + 4
        private val STAMP: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

        /**
         * `Locale.ROOT`, never the device's: Kotlin's `String.format` extension
         * formats with `Locale.getDefault()`, and a locale whose numbering system
         * is not ASCII (`ar-EG`, `fa-IR`, `bn-IN`) would put Arabic-Indic digits
         * into the hex suffix. That breaks [parse], the `items/<YYYY>/<MM>/` shard
         * and byte-identity with the CLI — and no JVM test would catch it,
         * because those run under the developer's locale.
         */
        fun generate(now: Instant, random: Random = Random.Default): ItemId =
            ItemId(String.format(Locale.ROOT, "%s-%04x", STAMP.format(now), random.nextInt(0x1_0000)))

        /** Null rather than an exception: a malformed id is data, not a programming error. */
        fun parse(s: String): ItemId? {
            if (s.length != ID_LENGTH || s[STAMP_LENGTH] != '-') return null
            if (!s.substring(STAMP_LENGTH + 1).all { it in "0123456789abcdef" }) return null
            return try {
                STAMP.parse(s.substring(0, STAMP_LENGTH))
                ItemId(s)
            } catch (e: DateTimeParseException) {
                null
            }
        }
    }
}
```

- [ ] **Step 6: Write `Item`**

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/item/Item.kt
package de.nereide.ablage.domain.item

/**
 * One item's metadata. Construct through [create], which derives the url from the
 * text the way the CLI does; the constructor takes the already-derived value so a
 * stored item round-trips unchanged.
 */
data class Item(
    val id: ItemId,
    val source: String,
    val title: String?,
    val url: String?,
    val text: String?,
    val comment: String?,
) {

    /** A title alone is not content. */
    fun isValid(hasFiles: Boolean): Boolean =
        hasFiles || text != null || url != null || comment != null

    /**
     * `ablage: <id> <first 60 chars of comment, else url, else first file name>`.
     * Newlines become spaces, trailing whitespace goes, and with no detail there
     * is no trailing space either.
     */
    fun commitSubject(firstFileName: String?): String {
        val detail = (comment ?: url ?: firstFileName)
            ?.replace('\n', ' ')
            ?.replace('\r', ' ')
            ?.takeCodePoints(SUBJECT_DETAIL_CHARS)
            ?.trimEnd()
            ?.takeIf { it.isNotEmpty() }
        return if (detail == null) "ablage: ${id.value}" else "ablage: ${id.value} $detail"
    }

    companion object {
        private const val SUBJECT_DETAIL_CHARS = 60
        private const val LEADING = "(<[{\"'"
        private const val TRAILING = ".,;:!?)]}>\"'"

        fun create(
            id: ItemId,
            source: String,
            title: String?,
            url: String?,
            text: String?,
            comment: String?,
        ): Item = Item(id, source, title, url ?: firstUrl(text), text, comment)

        /**
         * The first whitespace-separated token starting with `http://` or
         * `https://`, with enclosing punctuation stripped. Deliberately not a URL
         * parser: it must agree with `cli/src/item.rs::first_url` exactly.
         */
        fun firstUrl(text: String?): String? = text
            ?.split(Regex("\\s+"))
            ?.map { it.trimStart(*LEADING.toCharArray()) }
            ?.firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
            ?.trimEnd(*TRAILING.toCharArray())
            ?.takeIf { it.length > "https://".length }
    }
}
```

- [ ] **Step 7: Write `ItemJson`**

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/item/ItemJson.kt
package de.nereide.ablage.domain.item

import java.util.Locale

/**
 * The exact bytes of `item.json`: the key order below *is* the contract, two-space
 * indent, `null` never omitted, one trailing newline.
 *
 * Hand-rolled rather than delegated: `org.json` escapes `/` and does not preserve
 * key order, and the output must be byte-identical to the CLI's
 * `serde_json::to_string_pretty`.
 */
object ItemJson {

    fun render(item: Item): String = buildString {
        append("{\n")
        append("  \"id\": ").append(quote(item.id.value)).append(",\n")
        append("  \"created_at\": ").append(quote(item.id.createdAt)).append(",\n")
        append("  \"source\": ").append(quote(item.source)).append(",\n")
        append("  \"title\": ").append(quoteOrNull(item.title)).append(",\n")
        append("  \"url\": ").append(quoteOrNull(item.url)).append(",\n")
        append("  \"text\": ").append(quoteOrNull(item.text)).append(",\n")
        append("  \"comment\": ").append(quoteOrNull(item.comment)).append(",\n")
        append("  \"tags\": []\n")
        append("}\n")
    }

    private fun quoteOrNull(value: String?): String = value?.let(::quote) ?: "null"

    /**
     * Escapes exactly what serde_json escapes: the quote, the backslash, the five
     * short forms, and any other control character as `\u00XX`. Non-ASCII is
     * emitted as UTF-8, not as `\u` escapes — serde does the same. The two
     * numeric comparisons avoid spelling out the backspace and form-feed
     * literals, which are unreadable in source.
     */
    private fun quote(value: String): String = buildString {
        append('"')
        for (c in value) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c.code == 0x08 -> append("\\b")
                c.code == 0x0C -> append("\\f")
                // Locale.ROOT: these four hex digits are contract bytes, and
                // Kotlin's String.format extension would otherwise use the
                // device's locale and its numbering system.
                c < ' ' -> append(String.format(Locale.ROOT, "\\u%04x", c.code))
                else -> append(c)
            }
        }
        append('"')
    }
}
```

- [ ] **Step 8: Write `FileNaming`**

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/item/FileNaming.kt
package de.nereide.ablage.domain.item

import java.util.Locale

/**
 * `files/<NN>-<name>`. A transliteration of `cli/src/naming.rs`; the two must not
 * diverge, which the fixture test enforces.
 */
object FileNaming {

    private const val MAX_NAME = 100

    /**
     * @param position 1-based position in share order
     * @param total how many files the share holds — the prefix widens to three
     *   digits from the hundredth file on, so sorting by name stays share order
     */
    fun fileName(position: Int, total: Int, displayName: String?, mime: String?): String {
        val width = if (total >= 100) 3 else 2
        // Locale.ROOT: the prefix is contract bytes. Kotlin's String.format
        // extension uses Locale.getDefault(), which on `ar-EG`, `fa-IR` or
        // `bn-IN` renders `%d` with non-ASCII digits — a path the CLI would never
        // produce and `git ls-tree` would never match.
        return String.format(Locale.ROOT, "%0${width}d-%s", position, baseName(displayName, mime))
    }

    private fun baseName(displayName: String?, mime: String?): String {
        val sanitised = displayName?.let(::sanitise)?.takeIf { it.isNotEmpty() }
        val mimeExtension = mime?.let(::extensionForMime)
        val name = when {
            sanitised == null -> "file.${mimeExtension ?: "bin"}"
            splitExtension(sanitised) == null && mimeExtension != null -> "$sanitised.$mimeExtension"
            else -> sanitised
        }
        return cap(name)
    }

    /** Every character outside `[A-Za-z0-9._-]` becomes `_`; leading dots are stripped. */
    private fun sanitise(name: String): String {
        val out = StringBuilder(name.length)
        var index = 0
        while (index < name.length) {
            val codePoint = name.codePointAt(index)
            val c = if (codePoint < 128) codePoint.toChar() else '_'
            out.append(if (c.isAsciiLetterOrDigit() || c == '.' || c == '_' || c == '-') c else '_')
            index += Character.charCount(codePoint)
        }
        return out.toString().trimStart('.')
    }

    /** `stem to ext` when the name has a non-empty extension. */
    private fun splitExtension(name: String): Pair<String, String>? {
        val dot = name.lastIndexOf('.')
        if (dot < 0) return null
        val stem = name.substring(0, dot)
        val extension = name.substring(dot + 1)
        return if (stem.isEmpty() || extension.isEmpty()) null else stem to extension
    }

    /** Cap at 100 characters, keeping the extension — the type must survive. */
    private fun cap(name: String): String {
        if (name.codePointLength() <= MAX_NAME) return name
        val split = splitExtension(name)
        return if (split != null && split.second.length + 1 < MAX_NAME) {
            split.first.takeCodePoints(MAX_NAME - split.second.length - 1) + "." + split.second
        } else {
            name.takeCodePoints(MAX_NAME)
        }
    }

    /** The same table as `cli/src/naming.rs::extension_for_mime`. Unknown → null → `bin`. */
    fun extensionForMime(mime: String): String? = when (mime.lowercase()) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/heic" -> "heic"
        "image/heif" -> "heif"
        "image/svg+xml" -> "svg"
        "application/pdf" -> "pdf"
        "text/plain" -> "txt"
        "text/html" -> "html"
        "text/markdown" -> "md"
        "text/csv" -> "csv"
        "application/json" -> "json"
        "application/zip" -> "zip"
        "video/mp4" -> "mp4"
        "video/quicktime" -> "mov"
        "video/webm" -> "webm"
        "audio/mpeg" -> "mp3"
        "audio/mp4" -> "m4a"
        "audio/ogg" -> "ogg"
        "audio/wav", "audio/x-wav" -> "wav"
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
        "application/vnd.oasis.opendocument.text" -> "odt"
        "application/epub+zip" -> "epub"
        else -> null
    }
}
```

- [ ] **Step 9: Run the tests and watch them pass**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-de.nereide.ablage.domain.item.*.xml
```
Expected: `BUILD SUCCESSFUL`; `ContractFixturesTest` with `tests="1" … failures="0" errors="0"` and `ItemIdTest` with `tests="4" … failures="0" errors="0"`.

- [ ] **Step 10: Prove the Kotlin and the Rust agree on the same directory**

```bash
cd ~/Projects/ablage/cli && cargo test --test contract 2>&1 | tail -3
```
Expected: `test result: ok. 2 passed`. Both producers now pass the same fixtures.

- [ ] **Step 11: Commit**

```bash
cd ~/Projects/ablage
git add android/app/src/main/java/de/nereide/ablage/domain/item \
        android/app/src/test/java/de/nereide/ablage/domain/item \
        android/gradle/libs.versions.toml android/app/build.gradle.kts
git commit -m "feat(android): item contract — ItemId, Item, ItemJson, FileNaming against the shared fixtures"
```

---

### Task 2: `SyncError`, the JGit error boundary, and the one place error text lives

`SyncError` is the app's vocabulary for "the push did not happen". It is produced **only inside `domain/git`**, never carries a library exception, and is rendered in exactly one place. Modelled on Strohhalm's `domain/SyncError.kt` and `ui/common/SyncErrorText.kt`, trimmed to the codes a push can actually produce (no `LOW_STORAGE`, no `PERMISSION_LOST` — Ablage never touches a user-chosen directory) and extended with `NOT_CONFIGURED` and `REMOTE_REJECTED`.

**Files:**
- Create: `android/app/src/main/java/de/nereide/ablage/domain/SyncError.kt`, `android/app/src/main/java/de/nereide/ablage/domain/git/GitErrors.kt`, `android/app/src/main/java/de/nereide/ablage/ui/common/SyncErrorText.kt`
- Modify: `android/app/src/main/res/values/strings.xml`
- Test: `android/app/src/test/java/de/nereide/ablage/domain/git/GitErrorsTest.kt`

**Interfaces:**
- Consumes: nothing.
- Produces:
  - `de.nereide.ablage.domain.SyncErrorCode` — enum `NO_NETWORK, HOST_UNREACHABLE, AUTH_FAILED, HOST_KEY_MISMATCH, REMOTE_REJECTED, NOT_CONFIGURED, LOCAL_CORRUPT, UNKNOWN`.
  - `de.nereide.ablage.domain.SyncError(val code: SyncErrorCode, val detail: String? = null)` — a data class.
  - `SyncError.notConfigured(detail: String? = null): SyncError` and `SyncError.hostKeyChanged(detail: String? = null): SyncError` — companion factories. They are the only way code outside `domain/git` may produce a `SyncError`.
  - `de.nereide.ablage.domain.git.HostKeyMismatchException(val stored: String, val presented: String)`.
  - `de.nereide.ablage.domain.git.GitErrors.fromException(t: Throwable): SyncError` and `GitErrors.fromRejection(status: String, message: String?): SyncError`.
  - `de.nereide.ablage.ui.common.syncErrorRes(code: SyncErrorCode): Int` (a `@StringRes` id, usable from a notification) and `@Composable fun syncErrorText(error: SyncError): String`.

- [ ] **Step 1: Write the failing test**

```kotlin
// android/app/src/test/java/de/nereide/ablage/domain/git/GitErrorsTest.kt
package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncErrorCode
import org.eclipse.jgit.api.errors.TransportException
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class GitErrorsTest {

    @Test
    fun `an unknown host is unreachable, not a mystery`() {
        assertEquals(
            SyncErrorCode.HOST_UNREACHABLE,
            GitErrors.fromException(UnknownHostException("code.nereide.de")).code,
        )
    }

    @Test
    fun `a socket timeout anywhere in the cause chain is unreachable`() {
        val wrapped = TransportException("remote hung up unexpectedly", SocketTimeoutException("read timed out"))
        assertEquals(SyncErrorCode.HOST_UNREACHABLE, GitErrors.fromException(wrapped).code)
    }

    @Test
    fun `a host key mismatch keeps both fingerprints in the detail`() {
        val error = GitErrors.fromException(HostKeyMismatchException("SHA256:aaa", "SHA256:bbb"))
        assertEquals(SyncErrorCode.HOST_KEY_MISMATCH, error.code)
        assertEquals("expected SHA256:aaa, got SHA256:bbb", error.detail)
    }

    @Test
    fun `MINA's rejected public key is an auth failure, whatever wraps it`() {
        val wrapped = TransportException("session down", IOException("No more authentication methods available"))
        assertEquals(SyncErrorCode.AUTH_FAILED, GitErrors.fromException(wrapped).code)
        assertEquals(SyncErrorCode.AUTH_FAILED, GitErrors.fromException(IOException("Permission denied (publickey)")).code)
    }

    @Test
    fun `a corrupt local object database is named as such`() {
        assertEquals(SyncErrorCode.LOCAL_CORRUPT, GitErrors.fromException(IOException("Invalid object id")).code)
        assertEquals(SyncErrorCode.LOCAL_CORRUPT, GitErrors.fromException(IOException("Packfile corrupt")).code)
    }

    @Test
    fun `anything unrecognised is UNKNOWN and keeps the message`() {
        val error = GitErrors.fromException(IllegalStateException("something else entirely"))
        assertEquals(SyncErrorCode.UNKNOWN, error.code)
        assertEquals("something else entirely", error.detail)
    }

    @Test
    fun `a ref update rejection reports the server's own words`() {
        val error = GitErrors.fromRejection("REJECTED_OTHER_REASON", "pre-receive hook declined")
        assertEquals(SyncErrorCode.REMOTE_REJECTED, error.code)
        assertEquals("REJECTED_OTHER_REASON: pre-receive hook declined", error.detail)
    }

    @Test
    fun `a rejection without a message still says which status came back`() {
        assertEquals("REJECTED_NONFASTFORWARD", GitErrors.fromRejection("REJECTED_NONFASTFORWARD", null).detail)
    }

    @Test
    fun `a rejection whose message names an auth problem is classified as one`() {
        assertEquals(
            SyncErrorCode.AUTH_FAILED,
            GitErrors.fromRejection("REJECTED_OTHER_REASON", "Permission denied to push").code,
        )
    }
}
```

- [ ] **Step 2: Run it and watch it fail**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -20
```
Expected: compilation failure — `Unresolved reference: GitErrors`, `HostKeyMismatchException`, `SyncErrorCode`.

- [ ] **Step 3: Write `SyncError`**

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/SyncError.kt
package de.nereide.ablage.domain

/**
 * Why an item could not be pushed. Codes, not sentences: the UI and the notifier
 * map each one to a string resource, so nothing below the UI layer holds an
 * Android resource id and the messages stay localisable.
 */
enum class SyncErrorCode {
    /** The device has no usable network. Not a fault; the worker simply waits. */
    NO_NETWORK,

    /** DNS, timeout, refused connection. */
    HOST_UNREACHABLE,

    /** The server would not accept our key. The fix is always the Setup screen. */
    AUTH_FAILED,

    /** The server presented a key other than the pinned one. Blocks every push. */
    HOST_KEY_MISMATCH,

    /** The connection worked and the server refused the ref update. */
    REMOTE_REJECTED,

    /** No remote URL, or no host key trusted yet. The item stays saved. */
    NOT_CONFIGURED,

    /** The local bare repository cannot be read. */
    LOCAL_CORRUPT,

    UNKNOWN,
}

/**
 * [detail] is the library's or the server's own words, shown under the friendly
 * text and copied into the notification's expanded view. It is never a library
 * exception: instances only ever leave `domain/git`, which is where the mapping
 * happens.
 */
data class SyncError(val code: SyncErrorCode, val detail: String? = null) {

    /**
     * The two failures the app can diagnose on its own, with no library in sight:
     * nothing configured, and a host key already known to have changed.
     *
     * They exist so the spec's rule — a `SyncError` is *produced only inside
     * `domain/git`* — survives contact with `work/` and `ui/`, which must report
     * both conditions but must never reach for the constructor or name a code.
     * Everything else arrives from `GitErrors`, at the boundary.
     */
    companion object {
        /** No remote URL, or no host key trusted yet. */
        fun notConfigured(detail: String? = null): SyncError =
            SyncError(SyncErrorCode.NOT_CONFIGURED, detail)

        /** The pinned host key no longer matches; every push is blocked. */
        fun hostKeyChanged(detail: String? = null): SyncError =
            SyncError(SyncErrorCode.HOST_KEY_MISMATCH, detail)
    }
}
```

- [ ] **Step 4: Write the JGit error boundary**

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/git/GitErrors.kt
package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.SyncErrorCode
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Raised by [PinnedHostKeys] when a host presents a key other than the pinned
 * one. Distinct from every other failure because it may indicate interception
 * rather than an outage.
 */
class HostKeyMismatchException(
    val stored: String,
    val presented: String,
) : Exception("host key mismatch: expected $stored, got $presented")

/**
 * Translates library exceptions and ref-update statuses into [SyncError]. This is
 * the single boundary at which JGit and MINA SSHD types may be inspected; nothing
 * above `domain/git` ever sees a `TransportException`.
 *
 * Classification walks the whole cause chain because the interesting exception is
 * almost never the outermost one — JGit reports "remote hung up unexpectedly" for
 * a timeout, a rejected key and a closed session alike.
 */
object GitErrors {

    fun fromException(t: Throwable): SyncError {
        for (cause in causeChain(t)) {
            classify(cause)?.let { return it }
        }
        return SyncError(SyncErrorCode.UNKNOWN, t.message)
    }

    /**
     * A ref update the server answered and refused. The status name is always
     * included: it is the only part a bug report can be matched on.
     */
    fun fromRejection(status: String, message: String?): SyncError {
        val detail = if (message.isNullOrBlank()) status else "$status: $message"
        val code = message?.let { classifyMessage(it)?.code } ?: SyncErrorCode.REMOTE_REJECTED
        return SyncError(code, detail)
    }

    private fun classify(t: Throwable): SyncError? = when (t) {
        is HostKeyMismatchException ->
            SyncError(SyncErrorCode.HOST_KEY_MISMATCH, "expected ${t.stored}, got ${t.presented}")
        is UnknownHostException -> SyncError(SyncErrorCode.HOST_UNREACHABLE, t.message)
        is SocketTimeoutException -> SyncError(SyncErrorCode.HOST_UNREACHABLE, t.message)
        else -> t.message?.let(::classifyMessage)
    }

    private fun classifyMessage(message: String): SyncError? {
        val lower = message.lowercase()
        return when {
            "auth fail" in lower ||
                "permission denied" in lower ||
                // How MINA reports a rejected public key.
                "no more authentication" in lower ||
                "publickey" in lower ->
                SyncError(SyncErrorCode.AUTH_FAILED, message)

            "connection refused" in lower ||
                "unreachable" in lower ||
                "connection reset" in lower ||
                "timed out" in lower ->
                SyncError(SyncErrorCode.HOST_UNREACHABLE, message)

            "corrupt" in lower || "invalid object" in lower || "checksum mismatch" in lower ->
                SyncError(SyncErrorCode.LOCAL_CORRUPT, message)

            "not found" in lower || "does not appear to be a git repository" in lower ->
                SyncError(SyncErrorCode.REMOTE_REJECTED, message)

            else -> null
        }
    }

    private fun causeChain(t: Throwable): Sequence<Throwable> =
        generateSequence(t) { current -> current.cause.takeIf { it !== current } }
}
```

- [ ] **Step 5: Run the test and watch it pass**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-de.nereide.ablage.domain.git.GitErrorsTest.xml
```
Expected: `tests="9" skipped="0" failures="0" errors="0"`.

- [ ] **Step 6: Add the error strings**

Append inside `<resources>` in `android/app/src/main/res/values/strings.xml`:

```xml
    <string name="error_no_network">No network. Ablage will push as soon as there is one.</string>
    <string name="error_host_unreachable">The server could not be reached.</string>
    <string name="error_auth_failed">The server refused this device\'s key. Add it under Setup.</string>
    <string name="error_host_key_mismatch">The server\'s host key changed. Nothing is pushed until you confirm the new one.</string>
    <string name="error_remote_rejected">The server rejected the item.</string>
    <string name="error_not_configured">Ablage is not set up yet.</string>
    <string name="error_local_corrupt">The local store could not be read.</string>
    <string name="error_unknown">The push failed.</string>
```

- [ ] **Step 7: Write the single rendering point**

```kotlin
// android/app/src/main/java/de/nereide/ablage/ui/common/SyncErrorText.kt
package de.nereide.ablage.ui.common

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import de.nereide.ablage.R
import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.SyncErrorCode

/**
 * The only mapping from a failure code to user-visible text. Exposed as a
 * resource id as well as a composable because the notifier is not a composable
 * and must not grow a second copy of these strings.
 *
 * The `when` is exhaustive, which is what guarantees every code has a string.
 */
@StringRes
fun syncErrorRes(code: SyncErrorCode): Int = when (code) {
    SyncErrorCode.NO_NETWORK -> R.string.error_no_network
    SyncErrorCode.HOST_UNREACHABLE -> R.string.error_host_unreachable
    SyncErrorCode.AUTH_FAILED -> R.string.error_auth_failed
    SyncErrorCode.HOST_KEY_MISMATCH -> R.string.error_host_key_mismatch
    SyncErrorCode.REMOTE_REJECTED -> R.string.error_remote_rejected
    SyncErrorCode.NOT_CONFIGURED -> R.string.error_not_configured
    SyncErrorCode.LOCAL_CORRUPT -> R.string.error_local_corrupt
    SyncErrorCode.UNKNOWN -> R.string.error_unknown
}

@Composable
fun syncErrorText(error: SyncError): String = stringResource(syncErrorRes(error.code))
```

- [ ] **Step 8: Build to prove the resources and the composable compile**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew assembleDebug 2>&1 | tail -3
```
Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 9: Commit**

```bash
cd ~/Projects/ablage
git add android/app/src/main/java/de/nereide/ablage/domain \
        android/app/src/main/java/de/nereide/ablage/ui/common \
        android/app/src/test/java/de/nereide/ablage/domain/git/GitErrorsTest.kt \
        android/app/src/main/res/values/strings.xml
git commit -m "feat(android): SyncError, the JGit error boundary, and the single error-text mapping"
```

---

### Task 3: `PendingItems` — streaming `writeItem`, and proof the tree equals the CLI's

The spike's `OrphanCommitWriter.writeItem` takes `Map<String, ByteArray>`: a 300 MB video would sit in memory. This task makes it take a lazily-opened stream instead, hides it behind the `PendingItems` interface that everything above `domain/git` uses (so the push loop and the view models can be tested with plain fakes), and proves the resulting git objects are what `ablage post` produces for the same input.

Nothing else about the writer changes: the `refs/pending/<id>` semantics, the tree sort order and the parentless commit stay exactly as the spike proved them.

**Files:**
- Create: `android/app/src/main/java/de/nereide/ablage/domain/git/PendingItems.kt`
- Modify: `android/app/src/main/java/de/nereide/ablage/domain/git/OrphanCommitWriter.kt`, `android/app/src/main/java/de/nereide/ablage/MainActivity.kt` (the spike screen's one call site), `android/app/src/test/java/de/nereide/ablage/domain/git/OrphanCommitPushTest.kt`
- Test: `android/app/src/test/java/de/nereide/ablage/domain/git/ItemCommitTest.kt`

**Interfaces:**
- Consumes: `de.nereide.ablage.domain.item.{Item, ItemId, ItemJson, FileNaming}` (Task 1).
- Produces:
  - `de.nereide.ablage.domain.git.StreamSource(val length: Long, val open: () -> InputStream)`.
  - `de.nereide.ablage.domain.git.PendingItems : AutoCloseable` with `writeItem(id: String, files: Map<String, StreamSource>, message: String): String` (returns the commit sha as a hex string), `pendingIds(): List<String>`, `subject(id: String): String?`, `forget(id: String)`, `prune()`.
  - `OrphanCommitWriter(gitDir: File, author: PersonIdent = PersonIdent("Ablage", "ablage@android")) : PendingItems`.

- [ ] **Step 1: Write the failing test**

```kotlin
// android/app/src/test/java/de/nereide/ablage/domain/git/ItemCommitTest.kt
package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.item.FileNaming
import de.nereide.ablage.domain.item.Item
import de.nereide.ablage.domain.item.ItemId
import de.nereide.ablage.domain.item.ItemJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

/**
 * The app and the CLI must lay the same bytes into git, not merely agree on
 * `item.json`. The CLI is run for real: it is the other producer, and a
 * transliterated implementation that agrees only with its own unit tests would
 * be worth nothing.
 *
 * Ids differ between the two runs (each producer generates its own), so paths
 * are compared with the item directory stripped, and `item.json` is compared by
 * re-rendering *the CLI's own id* through our serialiser.
 */
class ItemCommitTest {

    @get:Rule val tmp = TemporaryFolder()

    private val cli = File("../../cli/target/debug/ablage")

    private fun git(vararg args: String, cwd: File): String {
        val process = ProcessBuilder("git", *args).directory(cwd).redirectErrorStream(true).start()
        val out = process.inputStream.bufferedReader().readText()
        assertEquals("git ${args.joinToString(" ")} failed:\n$out", 0, process.waitFor())
        return out.trim()
    }

    private fun source(text: String) = StreamSource(text.toByteArray().size.toLong()) {
        ByteArrayInputStream(text.toByteArray())
    }

    @Test
    fun `the app's item tree and subject equal what ablage post writes`() {
        assertTrue(
            "build the CLI first: cargo build --manifest-path ../../cli/Cargo.toml",
            cli.canExecute(),
        )

        // --- the app's side -------------------------------------------------
        val id = requireNotNull(ItemId.parse("20260822T081500Z-1a2b"))
        val displayNames = listOf("IMG_2041.jpg", "IMG_2042.jpg", "IMG_2042.jpg")
        val contents = listOf("one", "two", "three")
        val names = displayNames.mapIndexed { i, name ->
            FileNaming.fileName(i + 1, displayNames.size, name, "image/jpeg")
        }
        val item = Item.create(id, "ablage-android", null, null, null, "from the app")
        val files = buildMap {
            put("item.json", source(ItemJson.render(item)))
            names.forEachIndexed { i, name -> put("files/$name", source(contents[i])) }
        }
        val phone = File(tmp.root, "phone.git")
        OrphanCommitWriter(phone).use { writer ->
            writer.writeItem(id.value, files, item.commitSubject(names.first()))
            assertEquals(listOf(id.value), writer.pendingIds())
            assertEquals("ablage: ${id.value} from the app", writer.subject(id.value))
        }
        val appPaths = git("ls-tree", "-r", "--name-only", "refs/pending/${id.value}", cwd = phone)
            .lines()
            .map { it.removePrefix("${id.relativeDir}/") }

        // --- the CLI's side -------------------------------------------------
        val work = tmp.newFolder("cli-repo")
        git("init", "-q", "-b", "main", ".", cwd = work)
        git("config", "user.email", "test@example.com", cwd = work)
        git("config", "user.name", "Test", cwd = work)
        git("commit", "-q", "--allow-empty", "-m", "init", cwd = work)
        val inputs = contents.mapIndexed { i, content ->
            File(tmp.newFolder("input$i"), displayNames[i]).apply { writeText(content) }
        }
        val post = ProcessBuilder(
            listOf(cli.absolutePath, "--repo", work.absolutePath, "post", "--no-push", "-c", "from the app") +
                inputs.map { it.absolutePath }
        ).redirectErrorStream(true).start()
        val postOut = post.inputStream.bufferedReader().readText().trim()
        assertEquals("ablage post failed:\n$postOut", 0, post.waitFor())
        val cliId = requireNotNull(ItemId.parse(postOut)) { "post printed $postOut" }
        val cliPaths = git("ls-tree", "-r", "--name-only", "HEAD", cwd = work)
            .lines()
            .map { it.removePrefix("${cliId.relativeDir}/") }

        // --- they must agree -------------------------------------------------
        assertEquals("the same relative paths", cliPaths, appPaths)
        for (name in names) {
            assertEquals(
                "blob files/$name",
                git("cat-file", "-p", "HEAD:${cliId.relativeDir}/files/$name", cwd = work),
                git("cat-file", "-p", "refs/pending/${id.value}:${id.relativeDir}/files/$name", cwd = phone),
            )
        }
        assertEquals(
            "item.json, re-rendered for the CLI's own id",
            git("cat-file", "-p", "HEAD:${cliId.relativeDir}/item.json", cwd = work) + "\n",
            ItemJson.render(Item.create(cliId, "ablage-cli", null, null, null, "from the app")),
        )
        assertEquals(
            "commit subject",
            git("log", "-1", "--format=%s", "HEAD", cwd = work).replace(cliId.value, id.value),
            git("log", "-1", "--format=%s", "refs/pending/${id.value}", cwd = phone),
        )
        assertEquals("must be parentless", "", git("log", "-1", "--format=%P", "refs/pending/${id.value}", cwd = phone))
        git("fsck", "--strict", cwd = phone)
    }

    @Test
    fun `a forgotten item's objects are pruned away`() {
        val id = "20260822T090000Z-abcd"
        val gitDir = File(tmp.root, "prune.git")
        OrphanCommitWriter(gitDir).use { writer ->
            writer.writeItem(
                id = id,
                files = mapOf("item.json" to source("{}\n"), "files/01-a.txt" to source("hello\n")),
                message = "ablage: $id hello",
            )
            writer.forget(id)
            assertTrue(writer.pendingIds().isEmpty())
            // JGit's GC keeps every object whose mtime is not *strictly* before the
            // expire instant, and `Date()` has millisecond resolution: objects
            // written microseconds ago survive a prune that runs in the same
            // millisecond, so asserting straight after the write would be a race.
            // On the phone the objects are minutes old by the time a push
            // succeeds; here they are back-dated so the test asserts the
            // behaviour and not the clock.
            backDateObjects(gitDir)
            writer.prune()
        }
        val loose = git("count-objects", "-v", cwd = gitDir)
        assertTrue("nothing should remain loose:\n$loose", loose.contains("count: 0"))
    }

    /** Every loose object file an hour into the past, so any expire instant is after it. */
    private fun backDateObjects(gitDir: File) {
        val anHourAgo = System.currentTimeMillis() - 3_600_000
        File(gitDir, "objects").walkBottomUp()
            .filter { it.isFile }
            .forEach { assertTrue("could not back-date $it", it.setLastModified(anHourAgo)) }
    }
}
```

- [ ] **Step 2: Run it and watch it fail**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/cli && cargo build 2>&1 | tail -2
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -20
```
Expected: compilation failure — `Unresolved reference: StreamSource`, and `writeItem` does not take three arguments.

- [ ] **Step 3: Write the interface**

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/git/PendingItems.kt
package de.nereide.ablage.domain.git

import java.io.InputStream

/**
 * One file's bytes, opened only when git is ready to consume them.
 *
 * The length is required because JGit's object inserter must know it up front,
 * and it is the reason a 300 MB video never becomes a `ByteArray`: the share
 * layer resolves the size from the content provider (spooling to the cache
 * directory when the provider will not say) and hands over a factory, not data.
 */
class StreamSource(val length: Long, val open: () -> InputStream)

/**
 * The local queue of items that have been captured but not yet pushed — the only
 * view of the git object database that the rest of the app is allowed to have.
 * Everything JGit stays behind it, which is also what makes the push loop and the
 * view models testable with a hand-written fake.
 */
interface PendingItems : AutoCloseable {

    /**
     * Writes one item as a parentless commit and records it at `refs/pending/<id>`.
     *
     * @param files paths relative to the item directory: `item.json`, `files/01-x.jpg`
     * @return the commit sha, in hex
     */
    fun writeItem(id: String, files: Map<String, StreamSource>, message: String): String

    /** Ids of every item still waiting to be pushed, in arrival order. */
    fun pendingIds(): List<String>

    /** The commit subject recorded for [id], or null when there is no such item. */
    fun subject(id: String): String?

    /** Drops `refs/pending/<id>`. The objects survive until [prune]. */
    fun forget(id: String)

    /** Deletes objects no pending ref reaches. Call after forgetting, never before. */
    fun prune()
}
```

- [ ] **Step 4: Change `OrphanCommitWriter` to stream**

Apply these edits to `android/app/src/main/java/de/nereide/ablage/domain/git/OrphanCommitWriter.kt`.

Imports — add:
```kotlin
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.revwalk.RevWalk
import java.util.Date
```

Class declaration and `writeItem`, replacing the current declaration and method:
```kotlin
class OrphanCommitWriter(
    gitDir: File,
    private val author: PersonIdent = PersonIdent("Ablage", "ablage@android"),
) : PendingItems {

    private val repo: Repository = FileRepositoryBuilder().setGitDir(gitDir).setBare().build().also {
        if (!it.objectDatabase.exists()) it.create(true)
    }

    /**
     * @param files paths relative to the item directory (`item.json`,
     *   `files/01-x.jpg`) with a factory for their bytes. Each stream is opened
     *   once, streamed straight into the object database and closed, so the
     *   largest thing in memory is JGit's buffer, not the file.
     */
    override fun writeItem(id: String, files: Map<String, StreamSource>, message: String): String {
        require(files.containsKey("item.json")) { "an item needs item.json" }
        val itemDir = "items/${id.substring(0, 4)}/${id.substring(4, 6)}/$id"
        repo.newObjectInserter().use { ins ->
            val root = Node()
            for ((rel, source) in files) {
                val blob = source.open().use { stream ->
                    ins.insert(Constants.OBJ_BLOB, source.length, stream)
                }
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
                RefUpdate.Result.NEW, RefUpdate.Result.FORCED,
                RefUpdate.Result.FAST_FORWARD, RefUpdate.Result.NO_CHANGE -> Unit
                else -> error("could not record pending item $id: $result")
            }
            return commitId.name
        }
    }
```

`pendingIds` and `forget` keep their bodies; add `override` to both, and add these two methods after `forget`:
```kotlin
    override fun subject(id: String): String? {
        val ref = repo.exactRef(pendingRef(id)) ?: return null
        return RevWalk(repo).use { walk -> walk.parseCommit(ref.objectId).shortMessage }
    }

    /**
     * Unreachable objects normally survive for two weeks; here they are the
     * bytes of an item that has just been accepted by the remote, and keeping
     * them would make the app's storage grow with every share forever.
     */
    override fun prune() {
        // setExpire only. JGit 6.10.1's public GarbageCollectCommand offers
        // setProgressMonitor, setExpire, setAggressive, setPackKeptObjects,
        // setPreserveOldPacks, setPrunePreserved and call() — there is no
        // setPackExpire; that setter lives on the internal
        // org.eclipse.jgit.internal.storage.file.GC and calling it here would not
        // compile. Loose objects are all this repository ever accumulates (one
        // insert per share, never a fetch), so the loose expire is the one that
        // matters.
        Git(repo).gc().setExpire(Date()).call()
    }
```

`close()` needs no edit: `OrphanCommitWriter.kt:70` already reads `override fun close() = repo.close()`, and `PendingItems` extends `AutoCloseable`, so the same declaration keeps overriding the same method.

- [ ] **Step 5: Fix the spike screen's call site**

The spike `MainActivity` is deleted in Task 9, but it must keep compiling until then. In `android/app/src/main/java/de/nereide/ablage/MainActivity.kt`, replace the `writeItem` call:

```kotlin
            writer.writeItem(
                id = id,
                files = mapOf(
                    "item.json" to StreamSource(json.toByteArray().size.toLong()) {
                        json.toByteArray().inputStream()
                    },
                    "files/01-hello.txt" to StreamSource("hello from the phone\n".toByteArray().size.toLong()) {
                        "hello from the phone\n".toByteArray().inputStream()
                    },
                ),
                message = "ablage: $id spike push from ${android.os.Build.MODEL}",
            )
```
and add `import de.nereide.ablage.domain.git.StreamSource`. The `author` argument is gone — the default carries it.

Also delete the now-unused `import org.eclipse.jgit.lib.PersonIdent` (`MainActivity.kt:36`); it was only there for that argument. A JGit import in `src/main` outside `domain/git/` breaks this plan's Global Constraints, and Task 9's greps do not look for it.

- [ ] **Step 6: Fix the spike's push test**

In `android/app/src/test/java/de/nereide/ablage/domain/git/OrphanCommitPushTest.kt`, add a helper and use it in both tests:

```kotlin
    private fun source(bytes: ByteArray) = StreamSource(bytes.size.toLong()) { bytes.inputStream() }
```

First test — replace the `writeItem` call and the sha assertion:
```kotlin
        val commit = writer.writeItem(
            id = id,
            files = mapOf(
                "item.json" to source(json),
                "files/01-a.txt" to source("hello\n".toByteArray()),
                "files/02-b.bin" to source(byteArrayOf(0, 1, 2)),
            ),
            message = "ablage: $id hello",
        )
```
```kotlin
        assertEquals(commit, git("rev-parse", "inbox/$id", cwd = remote))
```

Second test — replace both `writeItem` calls:
```kotlin
        writer.writeItem(id, mapOf("item.json" to source("a".toByteArray())), "one")
```
```kotlin
        writer.writeItem(id, mapOf("item.json" to source("b".toByteArray())), "two")
```
Delete the now-unused `import org.eclipse.jgit.lib.PersonIdent`.

- [ ] **Step 7: Run the tests and watch them pass**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-de.nereide.ablage.domain.git.*.xml
```
Expected: `ItemCommitTest` `tests="2" … failures="0" errors="0"`, `OrphanCommitPushTest` `tests="2" … failures="0" errors="0"`, and the other git tests still green.

- [ ] **Step 8: Commit**

```bash
cd ~/Projects/ablage
git add android/app/src/main/java/de/nereide/ablage/domain/git \
        android/app/src/main/java/de/nereide/ablage/MainActivity.kt \
        android/app/src/test/java/de/nereide/ablage/domain/git
git commit -m "feat(android): PendingItems — writeItem streams, and the tree matches ablage post"
```

---

### Task 4: `SettingsRepository`, `AppContainer`, and the view-model factory helper

Settings are DataStore preferences, adapted from `~/Projects/strohhalm/app/src/main/java/de/nereide/strohhalm/data/SettingsRepository.kt` — same shape, different fields. `AppContainer` is Strohhalm's service locator (`AppContainer.kt`) cut down to what Ablage has; there is no Hilt. Both are extended by later tasks, which say so explicitly.

**Files:**
- Create: `android/app/src/main/java/de/nereide/ablage/data/SettingsRepository.kt`, `android/app/src/main/java/de/nereide/ablage/AppContainer.kt`, `android/app/src/main/java/de/nereide/ablage/ui/common/ViewModelFactories.kt`
- Modify: `android/app/src/main/java/de/nereide/ablage/AblageApp.kt`
- Test: `android/app/src/test/java/de/nereide/ablage/data/{FakeDataStore,SettingsRepositoryTest}.kt`

**Interfaces:**
- Consumes: `PendingItems`, `OrphanCommitWriter` (Task 3); `de.nereide.ablage.domain.ssh.SshKeyStore`, `EncryptedSshKeyStore` (already in the tree).
- Produces:
  - `de.nereide.ablage.data.Settings(remoteUrl: String?, sizeWarnBytes: Long, pinnedHostKey: String?, verifiedAt: Long?, lastPushAt: Long?, hostKeyChanged: Boolean = false, lostIds: Set<String> = emptySet())` with `val isConfigured: Boolean` (`remoteUrl != null && pinnedHostKey != null`).
  - `de.nereide.ablage.data.SettingsRepository(dataStore: DataStore<Preferences>)` — `val settings: Flow<Settings>`, `suspend fun current(): Settings`, `suspend fun setRemoteUrl(url: String?)`, `suspend fun setSizeWarnBytes(bytes: Long)`, `suspend fun pinHostKey(fingerprint: String)`, `suspend fun clearHostKey()`, `suspend fun setVerifiedAt(epochMillis: Long)`, `suspend fun setLastPushAt(epochMillis: Long)`, `suspend fun setHostKeyChanged(changed: Boolean)`, `suspend fun recordLoss(ids: Collection<String>)`, `suspend fun clearLoss()`; `SettingsRepository.DEFAULT_SIZE_WARN_BYTES: Long`. `pinHostKey` and `clearHostKey` both clear `hostKeyChanged`.
  - `de.nereide.ablage.AppContainer` — `val settings: SettingsRepository`, `val keys: SshKeyStore`, `val gitDir: File`, `val applicationScope: CoroutineScope`, `fun openPendingItems(): PendingItems`; `DefaultAppContainer(context: Context)`.
  - `de.nereide.ablage.AblageApp.container: AppContainer`.
  - `de.nereide.ablage.ui.common.appContainer(): AppContainer` as a `CreationExtras` extension.

- [ ] **Step 1: Write the failing test**

```kotlin
// android/app/src/test/java/de/nereide/ablage/data/FakeDataStore.kt
package de.nereide.ablage.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Pure-JVM in-memory [DataStore], so a real [SettingsRepository] can be tested
 * without the filesystem or an Android framework class. Copied from Strohhalm's
 * test source set.
 */
class FakeDataStore(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {

    private val mutex = Mutex()
    private val state = MutableStateFlow(initial)

    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
        mutex.withLock {
            val updated = transform(state.value)
            state.value = updated
            updated
        }
}
```

```kotlin
// android/app/src/test/java/de/nereide/ablage/data/SettingsRepositoryTest.kt
package de.nereide.ablage.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRepositoryTest {

    private val settings = SettingsRepository(FakeDataStore())

    @Test
    fun `a fresh install has no remote, no pinned key and the default threshold`() = runTest {
        val current = settings.current()
        assertNull(current.remoteUrl)
        assertNull(current.pinnedHostKey)
        assertNull(current.verifiedAt)
        assertNull(current.lastPushAt)
        assertEquals(25L * 1024 * 1024, current.sizeWarnBytes)
        assertFalse(current.hostKeyChanged)
        assertFalse(current.isConfigured)
    }

    @Test
    fun `a remote alone is not configured — the host key must be trusted too`() = runTest {
        settings.setRemoteUrl("ssh://git@code.nereide.de/u/ablage-dokumente.git")
        assertFalse(settings.current().isConfigured)

        settings.pinHostKey("SHA256:abc")
        assertTrue(settings.current().isConfigured)
    }

    @Test
    fun `every field round-trips`() = runTest {
        settings.setRemoteUrl("ssh://git@example.org/u/r.git")
        settings.setSizeWarnBytes(1_000_000)
        settings.pinHostKey("SHA256:abc")
        settings.setVerifiedAt(1_700_000_000_000)
        settings.setLastPushAt(1_700_000_001_000)

        val current = settings.settings.first()
        assertEquals("ssh://git@example.org/u/r.git", current.remoteUrl)
        assertEquals(1_000_000L, current.sizeWarnBytes)
        assertEquals("SHA256:abc", current.pinnedHostKey)
        assertEquals(1_700_000_000_000, current.verifiedAt)
        assertEquals(1_700_000_001_000, current.lastPushAt)
    }

    @Test
    fun `clearing the host key also clears the verification, so Setup cannot lie`() = runTest {
        settings.pinHostKey("SHA256:abc")
        settings.setVerifiedAt(1_700_000_000_000)

        settings.clearHostKey()

        assertNull(settings.current().pinnedHostKey)
        assertNull(settings.current().verifiedAt)
    }

    @Test
    fun `a host key change is remembered until a key is trusted or dropped`() = runTest {
        settings.pinHostKey("SHA256:abc")
        settings.setHostKeyChanged(true)
        assertTrue("a background push found a different key", settings.current().hostKeyChanged)

        settings.clearHostKey()
        assertFalse("dropping the pin ends the block", settings.current().hostKeyChanged)

        settings.pinHostKey("SHA256:abc")
        settings.setHostKeyChanged(true)
        settings.pinHostKey("SHA256:new")
        assertFalse("trusting the new key ends the block", settings.current().hostKeyChanged)
    }

    @Test
    fun `a blank remote url is stored as no remote at all`() = runTest {
        settings.setRemoteUrl("ssh://git@example.org/u/r.git")
        settings.setRemoteUrl("   ")
        assertNull(settings.current().remoteUrl)
    }

    @Test
    fun `a loss is remembered until it is dismissed`() = runTest {
        assertEquals(emptySet<String>(), settings.current().lostIds)

        settings.recordLoss(listOf("20260822T080000Z-0001"))
        settings.recordLoss(listOf("20260822T090000Z-0002", "20260822T080000Z-0001"))

        assertEquals(
            setOf("20260822T080000Z-0001", "20260822T090000Z-0002"),
            settings.current().lostIds,
        )

        settings.clearLoss()

        assertEquals(emptySet<String>(), settings.current().lostIds)
    }
}
```

- [ ] **Step 2: Run it and watch it fail**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -20
```
Expected: compilation failure — `Unresolved reference: SettingsRepository`.

- [ ] **Step 3: Write `SettingsRepository`**

```kotlin
// android/app/src/main/java/de/nereide/ablage/data/SettingsRepository.kt
package de.nereide.ablage.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Everything the user can configure, plus the two facts the queue card needs.
 *
 * [isConfigured] is what the push loop asks: a remote alone is not enough,
 * because a push to an untrusted host would either hang on a prompt nobody can
 * answer or trust blindly.
 */
data class Settings(
    val remoteUrl: String?,
    val sizeWarnBytes: Long,
    val pinnedHostKey: String?,
    val verifiedAt: Long?,
    val lastPushAt: Long?,
    /**
     * The remote presented a key other than [pinnedHostKey]. Persisted, because a
     * change discovered by a background push must still be on the queue card when
     * the user next opens Setup — hours later, in a new process.
     */
    val hostKeyChanged: Boolean = false,
    /** Items whose objects were lost when a corrupt store had to be reset. */
    val lostIds: Set<String> = emptySet(),
) {
    val isConfigured: Boolean get() = remoteUrl != null && pinnedHostKey != null
}

/** DataStore-backed settings. Adapted from Strohhalm's `data/SettingsRepository.kt`. */
class SettingsRepository(private val dataStore: DataStore<Preferences>) {

    val settings: Flow<Settings> = dataStore.data.map { prefs ->
        Settings(
            remoteUrl = prefs[KEY_REMOTE_URL],
            sizeWarnBytes = prefs[KEY_SIZE_WARN_BYTES] ?: DEFAULT_SIZE_WARN_BYTES,
            pinnedHostKey = prefs[KEY_PINNED_HOST_KEY],
            verifiedAt = prefs[KEY_VERIFIED_AT],
            lastPushAt = prefs[KEY_LAST_PUSH_AT],
            hostKeyChanged = prefs[KEY_HOST_KEY_CHANGED] ?: false,
            lostIds = prefs[KEY_LOST_IDS].orEmpty(),
        )
    }

    suspend fun current(): Settings = settings.first()

    /** A blank url means "not configured"; storing whitespace would fake a remote. */
    suspend fun setRemoteUrl(url: String?) {
        val trimmed = url?.trim().orEmpty()
        dataStore.edit { prefs ->
            if (trimmed.isEmpty()) prefs.remove(KEY_REMOTE_URL) else prefs[KEY_REMOTE_URL] = trimmed
        }
    }

    suspend fun setSizeWarnBytes(bytes: Long) {
        dataStore.edit { prefs -> prefs[KEY_SIZE_WARN_BYTES] = bytes }
    }

    /**
     * Trusting a key — the first one or a replacement — also ends any host-key
     * block: the user has just said which key is the right one.
     */
    suspend fun pinHostKey(fingerprint: String) {
        dataStore.edit { prefs ->
            prefs[KEY_PINNED_HOST_KEY] = fingerprint
            prefs.remove(KEY_HOST_KEY_CHANGED)
        }
    }

    /**
     * Dropping the pinned key drops the verification with it. Keeping "verified
     * on 3 August" next to "no host key" would be a screen that lies. The block
     * goes too — there is no pin left to differ from.
     */
    suspend fun clearHostKey() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_PINNED_HOST_KEY)
            prefs.remove(KEY_VERIFIED_AT)
            prefs.remove(KEY_HOST_KEY_CHANGED)
        }
    }

    /**
     * Records that the remote presented a different host key, so every push is
     * blocked until the new one is trusted.
     *
     * Persisted rather than held in a view model, because the discovery is made by
     * `PushCycle` in a background worker: without this the queue card would say
     * "idle" over a queue that cannot move, the status line would never say "host
     * key changed!" on a freshly opened screen, and the failure notification's
     * re-trust path would have nothing to act on.
     */
    suspend fun setHostKeyChanged(changed: Boolean) {
        dataStore.edit { prefs ->
            if (changed) prefs[KEY_HOST_KEY_CHANGED] = true else prefs.remove(KEY_HOST_KEY_CHANGED)
        }
    }

    suspend fun setVerifiedAt(epochMillis: Long) {
        dataStore.edit { prefs -> prefs[KEY_VERIFIED_AT] = epochMillis }
    }

    suspend fun setLastPushAt(epochMillis: Long) {
        dataStore.edit { prefs -> prefs[KEY_LAST_PUSH_AT] = epochMillis }
    }

    /**
     * Remembers items whose objects were lost when an unreadable store had to be
     * reset. Kept until the user dismisses it on Setup: a loss nobody was shown
     * is a loss the app hid, and these items cannot be re-created — the source
     * streams belonged to the sharing app and are long gone.
     */
    suspend fun recordLoss(ids: Collection<String>) {
        if (ids.isEmpty()) return
        dataStore.edit { prefs -> prefs[KEY_LOST_IDS] = prefs[KEY_LOST_IDS].orEmpty() + ids }
    }

    suspend fun clearLoss() {
        dataStore.edit { prefs -> prefs.remove(KEY_LOST_IDS) }
    }

    companion object {
        /** 25 MB, as the spec's default warning threshold. */
        const val DEFAULT_SIZE_WARN_BYTES: Long = 25L * 1024 * 1024

        private val KEY_REMOTE_URL = stringPreferencesKey("remote_url")
        private val KEY_SIZE_WARN_BYTES = longPreferencesKey("size_warn_bytes")
        private val KEY_PINNED_HOST_KEY = stringPreferencesKey("pinned_host_key")
        private val KEY_VERIFIED_AT = longPreferencesKey("verified_at")
        private val KEY_LAST_PUSH_AT = longPreferencesKey("last_push_at")
        private val KEY_HOST_KEY_CHANGED = booleanPreferencesKey("host_key_changed")
        private val KEY_LOST_IDS = stringSetPreferencesKey("lost_ids")
    }
}
```

- [ ] **Step 4: Run the test and watch it pass**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-de.nereide.ablage.data.SettingsRepositoryTest.xml
```
Expected: `tests="7" skipped="0" failures="0" errors="0"`.

- [ ] **Step 5: Write the container**

```kotlin
// android/app/src/main/java/de/nereide/ablage/AppContainer.kt
package de.nereide.ablage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import de.nereide.ablage.data.SettingsRepository
import de.nereide.ablage.domain.git.OrphanCommitWriter
import de.nereide.ablage.domain.git.PendingItems
import de.nereide.ablage.domain.ssh.EncryptedSshKeyStore
import de.nereide.ablage.domain.ssh.SshKeyStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * Service locator for the app's singletons. No Hilt — there are four of them.
 *
 * Later tasks add members: the notifier and the push-status source (Task 7) and
 * the remote probe (Task 9).
 */
interface AppContainer {
    val settings: SettingsRepository
    val keys: SshKeyStore

    /** The bare repository holding unpushed items. Internal storage, no permission. */
    val gitDir: File

    /** Lives as long as the process, for work that must outlive a ViewModel. */
    val applicationScope: CoroutineScope

    /**
     * A fresh handle on the pending queue. It holds an open JGit `Repository`, so
     * every caller closes it — `openPendingItems().use { … }`.
     */
    fun openPendingItems(): PendingItems
}

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class DefaultAppContainer(context: Context) : AppContainer {

    // The application context, never the passed-in one: this object lives as long
    // as the process and capturing an Activity would leak it.
    private val appContext = context.applicationContext

    override val settings: SettingsRepository by lazy {
        SettingsRepository(appContext.settingsDataStore)
    }

    override val keys: SshKeyStore by lazy { EncryptedSshKeyStore(appContext.filesDir) }

    override val gitDir: File by lazy { File(appContext.filesDir, "ablage.git") }

    override val applicationScope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun openPendingItems(): PendingItems = OrphanCommitWriter(gitDir)
}
```

- [ ] **Step 6: Hand the container to the app class**

Replace `android/app/src/main/java/de/nereide/ablage/AblageApp.kt`:

```kotlin
package de.nereide.ablage

import android.app.Application
import de.nereide.ablage.domain.git.AndroidSystemReader
import de.nereide.ablage.domain.git.SshdEnvironment

class AblageApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Before anything else. MINA SSHD resolves `~` in static initialisers and
        // Android has no user.home; if those holders run first they fail permanently
        // for the life of the process (NoClassDefFoundError on every later attempt).
        SshdEnvironment.install(filesDir)
        AndroidSystemReader.install()
        container = DefaultAppContainer(this)
    }
}
```

- [ ] **Step 7: Write the view-model factory helper**

```kotlin
// android/app/src/main/java/de/nereide/ablage/ui/common/ViewModelFactories.kt
package de.nereide.ablage.ui.common

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import de.nereide.ablage.AblageApp
import de.nereide.ablage.AppContainer

/** Resolves the [Application] from any [CreationExtras] used by a ViewModel factory. */
fun CreationExtras.application(): Application =
    this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as Application

/** Resolves the app's [AppContainer] from any [CreationExtras] used by a ViewModel factory. */
fun CreationExtras.appContainer(): AppContainer = (application() as AblageApp).container
```

- [ ] **Step 8: Build and run the whole suite**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew assembleDebug :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-*.xml
```
Expected: `BUILD SUCCESSFUL` and `failures="0" errors="0"` on every line.

- [ ] **Step 9: Commit**

```bash
cd ~/Projects/ablage
git add android/app/src/main/java/de/nereide/ablage/data \
        android/app/src/main/java/de/nereide/ablage/AppContainer.kt \
        android/app/src/main/java/de/nereide/ablage/AblageApp.kt \
        android/app/src/main/java/de/nereide/ablage/ui/common/ViewModelFactories.kt \
        android/app/src/test/java/de/nereide/ablage/data
git commit -m "feat(android): settings on DataStore, the app container, and the view-model factory helper"
```

---

### Task 5: Real host-key pinning, push failures as `SyncError`, and Verify

The spike trusted every host key and logged it. This task replaces `LoggingHostKeys` with trust-on-first-use pinning built on the existing pure `HostKeyVerifier`, makes `InboxPusher` report failures as `SyncError`, and adds the probe behind the Setup screen's **Verify** button: connect, capture the fingerprint, dry-run a push so a remote that will not accept pushes is found now rather than after the first share.

Why a process-wide object rather than an instance per push: JGit caches its `SshSessionFactory` process-wide, and building a new one per operation exhausts a forge's concurrent-connection limit and surfaces as an unexplained EOF. Strohhalm hit exactly this (`JGitMirror.kt:360-390`); the per-operation state therefore lives in an expectation the database consults, not in a new factory.

**Files:**
- Create: `android/app/src/main/java/de/nereide/ablage/domain/git/PinnedHostKeys.kt`, `android/app/src/main/java/de/nereide/ablage/domain/git/RemoteProbe.kt`
- Modify: `android/app/src/main/java/de/nereide/ablage/domain/git/InboxPusher.kt`, `android/app/src/main/java/de/nereide/ablage/domain/git/SshTransport.kt`, `android/app/src/main/java/de/nereide/ablage/MainActivity.kt`, `android/app/src/test/java/de/nereide/ablage/domain/git/ReceivePackServer.kt`
- Delete: `android/app/src/main/java/de/nereide/ablage/domain/git/LoggingHostKeys.kt`
- Test: `android/app/src/test/java/de/nereide/ablage/domain/git/{PinnedHostKeysTest,RemoteProbeTest,SshTransportTest}.kt`

**Interfaces:**
- Consumes: `SyncError`, `SyncErrorCode`, `GitErrors`, `HostKeyMismatchException` (Task 2); `HostKeyVerifier`, `HostKeyDecision`, `SshKeyStore` (already in the tree); `SshdEnvironment.homeDir` (already in the tree).
- Produces:
  - `de.nereide.ablage.domain.git.PinnedHostKeys : ServerKeyDatabase` (an `object`) — `fun expect(pinned: String?, trustOnFirstUse: Boolean)`, `fun observed(): String?`, `fun rejection(): SyncError?`.
  - `PushOutcome.Rejected(val error: SyncError)` — replaces `Rejected(status, message)`.
  - `de.nereide.ablage.domain.git.RemoteProbe(gitDir: File, keys: SshKeyStore)` with `suspend fun probe(remoteUrl: String, pinned: String?): ProbeResult`. It installs the SSH transport itself — `keys.keyPair()` is a `suspend` function, which is why `probe` is one.
  - `de.nereide.ablage.domain.git.ProbeResult` — `Trusted(fingerprint: String)`, `FirstUse(fingerprint: String)`, `Failed(error: SyncError, fingerprint: String?)`.
  - `SshTransport.install(keyPair: KeyPair, hostKeys: ServerKeyDatabase)` — *(modified, signature unchanged)* now idempotent: the installed factory is kept when the public key and the host-key database are the same, and closed when it is replaced. `RemoteProbe` and `PushWorker` both call it on every operation, so this is what keeps JGit's process-wide factory single.
  - `ReceivePackServer.hostKeyFingerprint(): String` (test harness).

- [ ] **Step 1: Write the failing tests**

```kotlin
// android/app/src/test/java/de/nereide/ablage/domain/git/PinnedHostKeysTest.kt
package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncErrorCode
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.digest.BuiltinDigests
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator

class PinnedHostKeysTest {

    private val serverKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public
    private val fingerprint: String = KeyUtils.getFingerPrint(BuiltinDigests.sha256, serverKey)

    private fun accept() = PinnedHostKeys.accept("code.nereide.de:22", null, serverKey, null, null)

    @Test
    fun `an unpinned host is refused unless we are deliberately learning its key`() {
        PinnedHostKeys.expect(pinned = null, trustOnFirstUse = false)
        assertFalse(accept())
        assertEquals(SyncErrorCode.NOT_CONFIGURED, PinnedHostKeys.rejection()?.code)
        assertEquals(fingerprint, PinnedHostKeys.observed())
    }

    @Test
    fun `first use captures the fingerprint when we asked to learn it`() {
        PinnedHostKeys.expect(pinned = null, trustOnFirstUse = true)
        assertTrue(accept())
        assertNull(PinnedHostKeys.rejection())
        assertEquals(fingerprint, PinnedHostKeys.observed())
    }

    @Test
    fun `the pinned key is accepted`() {
        PinnedHostKeys.expect(pinned = fingerprint, trustOnFirstUse = false)
        assertTrue(accept())
        assertNull(PinnedHostKeys.rejection())
    }

    @Test
    fun `a changed key is refused and named, even while learning`() {
        PinnedHostKeys.expect(pinned = "SHA256:somethingelse", trustOnFirstUse = true)
        assertFalse(accept())
        val rejection = PinnedHostKeys.rejection()
        assertEquals(SyncErrorCode.HOST_KEY_MISMATCH, rejection?.code)
        assertEquals("expected SHA256:somethingelse, got $fingerprint", rejection?.detail)
    }

    @Test
    fun `expect clears what the previous connection observed`() {
        PinnedHostKeys.expect(pinned = null, trustOnFirstUse = false)
        accept()
        PinnedHostKeys.expect(pinned = fingerprint, trustOnFirstUse = false)
        assertNull(PinnedHostKeys.observed())
        assertNull(PinnedHostKeys.rejection())
    }
}
```

```kotlin
// android/app/src/test/java/de/nereide/ablage/domain/git/SshTransportTest.kt
package de.nereide.ablage.domain.git

import org.eclipse.jgit.transport.SshSessionFactory
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.KeyPairGenerator

class SshTransportTest {

    @get:Rule val tmp = TemporaryFolder()

    // RSA rather than Ed25519 for the same reason as RemoteProbeTest: sshd 2.14
    // only handles Ed25519 through the net.i2p provider the app supplies.
    private val keyA = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val keyB = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    // SshdEnvironment is a process-wide latch SshdEnvironmentTest asserts on, and
    // SshSessionFactory is a process-wide singleton other tests install into: save
    // and restore both instead of claiming them.
    private var previousHome: Any? = null
    private var previousFactory: SshSessionFactory? = null
    private val homeField = SshdEnvironment::class.java.getDeclaredField("home").apply { isAccessible = true }

    @Before
    fun setUp() {
        AndroidSystemReader.install()
        previousHome = homeField.get(SshdEnvironment)
        homeField.set(SshdEnvironment, null)
        SshdEnvironment.install(tmp.newFolder("sshd-home"))
        previousFactory = SshSessionFactory.getInstance()
    }

    @After
    fun tearDown() {
        SshSessionFactory.setInstance(previousFactory)
        homeField.set(SshdEnvironment, previousHome)
    }

    @Test
    fun `installing the same key twice keeps the factory JGit already caches`() {
        SshTransport.install(keyA, PinnedHostKeys)
        val first = SshSessionFactory.getInstance()
        SshTransport.install(keyA, PinnedHostKeys)
        assertSame(
            "a second factory is a second connection pool; the forge answers the extra connections with an EOF",
            first,
            SshSessionFactory.getInstance(),
        )
    }

    @Test
    fun `a different key replaces the factory`() {
        SshTransport.install(keyA, PinnedHostKeys)
        val first = SshSessionFactory.getInstance()
        SshTransport.install(keyB, PinnedHostKeys)
        assertNotSame(first, SshSessionFactory.getInstance())
    }

    @Test
    fun `install puts the cached factory back when something else took the global slot`() {
        SshTransport.install(keyA, PinnedHostKeys)
        val ours = SshSessionFactory.getInstance()
        SshSessionFactory.setInstance(null)

        SshTransport.install(keyA, PinnedHostKeys)

        assertNotNull(SshSessionFactory.getInstance())
        assertSame("the same key must not build a second factory", ours, SshSessionFactory.getInstance())
    }
}
```

```kotlin
// android/app/src/test/java/de/nereide/ablage/domain/git/RemoteProbeTest.kt
package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.ssh.SshKeyStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator

class RemoteProbeTest {

    @get:Rule val tmp = TemporaryFolder()

    private val server = ReceivePackServer(tmp)
    private lateinit var remote: File
    private lateinit var gitDir: File
    private lateinit var keys: SshKeyStore

    // SshdEnvironment is a process-wide latch SshdEnvironmentTest asserts on; save
    // and restore instead of claiming the slot (the same trick as Strohhalm).
    private var previousHome: Any? = null
    private val homeField = SshdEnvironment::class.java.getDeclaredField("home").apply { isAccessible = true }

    @Before
    fun setUp() {
        AndroidSystemReader.install()
        previousHome = homeField.get(SshdEnvironment)
        homeField.set(SshdEnvironment, null)
        SshdEnvironment.install(tmp.newFolder("sshd-home"))

        remote = tmp.newFolder("remote.git")
        ProcessBuilder("git", "init", "--bare", "-b", "main", remote.absolutePath).start().waitFor()
        server.start()

        // RSA: sshd 2.14 handles Ed25519 only through the net.i2p provider (the
        // app's real keys); JDK EdEC keys arrive in 2.15.
        val clientKey = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        // Deliberately no `SshTransport.install` here. Verify is normally the very
        // first network operation on a fresh install, so the probe has to install
        // the transport itself; installing it from the test would hide a probe that
        // does not, and the bug would only show up on a real phone.
        keys = FixedKeyStore(clientKey)
        gitDir = File(tmp.root, "phone.git")
    }

    @After
    fun tearDown() {
        server.stop()
        homeField.set(SshdEnvironment, previousHome)
    }

    @Test
    fun `an unpinned remote reports the fingerprint for the user to confirm`() = runBlocking {
        val result = RemoteProbe(gitDir, keys).probe(server.url(remote), pinned = null)
        assertEquals(ProbeResult.FirstUse(server.hostKeyFingerprint()), result)
    }

    @Test
    fun `the pinned remote verifies`() = runBlocking {
        val result = RemoteProbe(gitDir, keys).probe(server.url(remote), pinned = server.hostKeyFingerprint())
        assertEquals(ProbeResult.Trusted(server.hostKeyFingerprint()), result)
    }

    @Test
    fun `a changed host key fails with the mismatch, not with a network error`() = runBlocking {
        val result = RemoteProbe(gitDir, keys).probe(server.url(remote), pinned = "SHA256:notthisone")
        assertTrue("got $result", result is ProbeResult.Failed)
        assertEquals(SyncErrorCode.HOST_KEY_MISMATCH, (result as ProbeResult.Failed).error.code)
    }

    @Test
    fun `probing leaves no ref behind that could be mistaken for a pending item`() = runBlocking {
        RemoteProbe(gitDir, keys).probe(server.url(remote), pinned = null)
        OrphanCommitWriter(gitDir).use { writer -> assertTrue(writer.pendingIds().isEmpty()) }
        // Read the bare remote directly — it is a directory in this process's
        // temp folder. `git ls-remote ssh://git@127.0.0.1:<port>/…` would run the
        // *system* OpenSSH client against the in-process MINA server, whose
        // freshly generated host key it has never seen: it fails with "Host key
        // verification failed." and, with stderr merged in, that text alone would
        // fail the assertion whatever the dry run did.
        val heads = ProcessBuilder(
            "git", "--git-dir=" + remote.absolutePath, "for-each-ref", "--format=%(refname)", "refs/heads",
        ).redirectErrorStream(true).start().inputStream.bufferedReader().readText()
        assertTrue("the dry run must not create a branch:\n$heads", heads.isBlank())
    }

    /** The device's key pair without the Android Keystore behind it. */
    private class FixedKeyStore(private val pair: KeyPair) : SshKeyStore {
        override fun hasKey(): Boolean = true
        override suspend fun keyPair(): KeyPair = pair
        override suspend fun publicKeyLine(): String = "ssh-rsa AAAAtest ablage@test"
        override suspend fun regenerate(): KeyPair = pair
    }
}
```

- [ ] **Step 2: Run them and watch them fail**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -20
```
Expected: compilation failure — `Unresolved reference: PinnedHostKeys`, `RemoteProbe`, `ProbeResult`, `hostKeyFingerprint`.

- [ ] **Step 3: Write `PinnedHostKeys`**

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/git/PinnedHostKeys.kt
package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.ssh.HostKeyDecision
import de.nereide.ablage.domain.ssh.HostKeyVerifier
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.digest.BuiltinDigests
import org.eclipse.jgit.transport.CredentialsProvider
import org.eclipse.jgit.transport.sshd.ServerKeyDatabase
import java.net.InetSocketAddress
import java.security.PublicKey
import java.util.concurrent.atomic.AtomicReference

/**
 * Trust-on-first-use host-key pinning for every SSH connection the app makes.
 *
 * An object rather than an instance per push, because JGit caches its session
 * factory process-wide: building a new factory per operation opens a new
 * connection pool, which a forge that limits concurrent SSH connections answers
 * with an unexplained EOF. The per-operation state therefore lives in
 * [expect]ation, which this database consults on each connection.
 *
 * [accept] never throws. MINA calls it during key exchange, and an exception —
 * or a bare `false` — merely closes the session; the cause never reaches JGit,
 * which then reports a "short read" that looks like a network fault. The reason
 * is recorded in [rejection] instead, and callers prefer it over whatever JGit
 * ended up reporting.
 */
object PinnedHostKeys : ServerKeyDatabase {

    private class Expectation(val pinned: String?, val trustOnFirstUse: Boolean)

    private val expectation = AtomicReference(Expectation(null, false))
    private val observed = AtomicReference<String?>(null)
    private val rejection = AtomicReference<SyncError?>(null)

    /** Call immediately before every connection. Clears the previous outcome. */
    fun expect(pinned: String?, trustOnFirstUse: Boolean) {
        expectation.set(Expectation(pinned?.trim()?.takeIf { it.isNotEmpty() }, trustOnFirstUse))
        observed.set(null)
        rejection.set(null)
    }

    /** The fingerprint the server presented on the last connection, if any. */
    fun observed(): String? = observed.get()

    /** Why the last connection was refused here, if it was. */
    fun rejection(): SyncError? = rejection.get()

    override fun lookup(
        connectAddress: String?,
        remoteAddress: InetSocketAddress?,
        config: ServerKeyDatabase.Configuration?,
    ): List<PublicKey> = emptyList()

    override fun accept(
        connectAddress: String?,
        remoteAddress: InetSocketAddress?,
        serverKey: PublicKey?,
        config: ServerKeyDatabase.Configuration?,
        provider: CredentialsProvider?,
    ): Boolean {
        val algorithm = serverKey?.algorithm ?: "unknown"
        val presented = KeyUtils.getFingerPrint(BuiltinDigests.sha256, serverKey)
        if (presented == null) {
            rejection.set(
                SyncError(
                    SyncErrorCode.UNKNOWN,
                    "the server presented no readable host key (algorithm $algorithm)",
                )
            )
            return false
        }
        observed.set(presented)

        val current = expectation.get()
        return when (val decision = HostKeyVerifier.verify(current.pinned, presented)) {
            is HostKeyDecision.Trusted -> true

            is HostKeyDecision.FirstUse ->
                if (current.trustOnFirstUse) {
                    true
                } else {
                    rejection.set(
                        SyncError(
                            SyncErrorCode.NOT_CONFIGURED,
                            "no host key is trusted yet; the server offered $presented ($algorithm)",
                        )
                    )
                    false
                }

            is HostKeyDecision.Mismatch -> {
                rejection.set(
                    SyncError(
                        SyncErrorCode.HOST_KEY_MISMATCH,
                        "expected ${decision.stored}, got ${decision.presented}",
                    )
                )
                false
            }
        }
    }
}
```

- [ ] **Step 4: Make `InboxPusher` speak `SyncError`**

Replace `android/app/src/main/java/de/nereide/ablage/domain/git/InboxPusher.kt` in full:

```kotlin
package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncError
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

    /** Anything else, already mapped — no library exception ever leaves this package. */
    data class Rejected(val error: SyncError) : PushOutcome()
}

/**
 * Pushes `refs/pending/<id>` to `refs/heads/inbox/<id>`. Never force; never fetches.
 *
 * The caller has already told [PinnedHostKeys] what to expect. A host-key refusal
 * closes the session before JGit learns why, so that recorded reason wins over
 * the transport exception, which by then is a bare end-of-stream.
 */
class InboxPusher(private val gitDir: File) {

    fun push(remoteUrl: String, id: String): PushOutcome {
        val target = "refs/heads/inbox/$id"
        return try {
            FileRepositoryBuilder().setGitDir(gitDir).setBare().build().use { repo ->
                val results = Git(repo).push()
                    .setRemote(remoteUrl)
                    .setRefSpecs(RefSpec("${OrphanCommitWriter.pendingRef(id)}:$target"))
                    .setTimeout(TRANSPORT_TIMEOUT_SECONDS)
                    .call()
                val update = results.firstOrNull()?.getRemoteUpdate(target)
                    ?: return PushOutcome.Rejected(
                        GitErrors.fromRejection("NO_RESULT", "the server returned no status for $target")
                    )
                when (update.status) {
                    RemoteRefUpdate.Status.OK -> PushOutcome.Pushed
                    RemoteRefUpdate.Status.UP_TO_DATE -> PushOutcome.AlreadyThere
                    else -> PushOutcome.Rejected(GitErrors.fromRejection(update.status.name, update.message))
                }
            }
        } catch (e: Exception) {
            PushOutcome.Rejected(PinnedHostKeys.rejection() ?: GitErrors.fromException(e))
        }
    }

    private companion object {
        /** JGit installs no read timeout unless asked; a dropped connection then blocks forever. */
        const val TRANSPORT_TIMEOUT_SECONDS = 300
    }
}
```

- [ ] **Step 5: Write `RemoteProbe`**

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/git/RemoteProbe.kt
package de.nereide.ablage.domain.git

import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.ssh.SshKeyStore
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.lib.CommitBuilder
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.lib.TreeFormatter
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.transport.RefSpec
import java.io.File

/** What Verify found. The fingerprint comes back even on failure, so Setup can show it. */
sealed interface ProbeResult {
    /** The server presented the pinned key and accepts pushes. */
    data class Trusted(val fingerprint: String) : ProbeResult

    /** Nothing was pinned; show this fingerprint and ask the user to confirm it. */
    data class FirstUse(val fingerprint: String) : ProbeResult

    data class Failed(val error: SyncError, val fingerprint: String?) : ProbeResult
}

/**
 * The Setup screen's Verify: connect, capture the host key, and dry-run a push.
 *
 * A dry run is used rather than a plain `ls-remote` because reading a repository
 * and being allowed to write to it are different permissions on every forge —
 * `git-receive-pack` is refused outright when the key may only read, and finding
 * that out now beats finding it out after the first share.
 *
 * It takes the [keys] because it installs the SSH transport itself. Verify is the
 * first network operation on a fresh install — before any push has ever run — so
 * there is nothing else to have installed it. Without this JGit falls back to its
 * default `SshSessionFactory`, which knows neither this device's key nor
 * [PinnedHostKeys]: the user taps Verify and gets an authentication error, and the
 * fingerprint dialog they came for never appears.
 */
class RemoteProbe(private val gitDir: File, private val keys: SshKeyStore) {

    suspend fun probe(remoteUrl: String, pinned: String?): ProbeResult {
        return try {
            // trustOnFirstUse: this is the one operation whose purpose is to learn
            // the key. A mismatch against an existing pin is still refused.
            // `expect` first, because it clears what the previous connection saw.
            PinnedHostKeys.expect(pinned = pinned, trustOnFirstUse = true)
            SshTransport.install(keys.keyPair(), PinnedHostKeys)
            FileRepositoryBuilder().setGitDir(gitDir).setBare().build().also {
                if (!it.objectDatabase.exists()) it.create(true)
            }.use { repo ->
                writeProbeCommit(repo)
                try {
                    Git(repo).push()
                        .setRemote(remoteUrl)
                        .setRefSpecs(RefSpec("$PROBE_REF:refs/heads/$PROBE_BRANCH"))
                        .setDryRun(true)
                        .setTimeout(TRANSPORT_TIMEOUT_SECONDS)
                        .call()
                } finally {
                    repo.updateRef(PROBE_REF).apply { isForceUpdate = true }.delete()
                }
            }
            val fingerprint = PinnedHostKeys.observed()
                ?: return ProbeResult.Failed(
                    GitErrors.fromRejection("NO_HOST_KEY", "the server never presented a host key"),
                    null,
                )
            if (pinned == null) ProbeResult.FirstUse(fingerprint) else ProbeResult.Trusted(fingerprint)
        } catch (e: Exception) {
            ProbeResult.Failed(
                PinnedHostKeys.rejection() ?: GitErrors.fromException(e),
                PinnedHostKeys.observed(),
            )
        }
    }

    /**
     * An empty-tree parentless commit under `refs/verify/` — deliberately not under
     * `refs/pending/`, which would make the queue count an item that does not exist.
     */
    private fun writeProbeCommit(repo: Repository) {
        repo.newObjectInserter().use { ins ->
            val tree = ins.insert(TreeFormatter())
            val ident = PersonIdent("Ablage", "ablage@android")
            val commit = CommitBuilder().apply {
                setTreeId(tree)
                setAuthor(ident)
                setCommitter(ident)
                setMessage("ablage: verify")
            }
            val commitId = ins.insert(commit)
            ins.flush()
            repo.updateRef(PROBE_REF).apply {
                setNewObjectId(commitId)
                isForceUpdate = true
            }.update()
        }
    }

    private companion object {
        const val PROBE_REF = "refs/verify/probe"
        const val PROBE_BRANCH = "inbox/__ablage-verify"
        const val TRANSPORT_TIMEOUT_SECONDS = 300
    }
}
```

- [ ] **Step 6: Make `SshTransport.install` idempotent**

`RemoteProbe` now installs the transport on every Verify, and `PushWorker` already installs it on every run. Building a fresh `SshdSessionFactory` each time is the exact fault this task's preamble names: JGit caches the factory process-wide, and a second factory is a second connection pool, which a forge that caps concurrent SSH connections answers with an unexplained EOF. Keep the factory when nothing about it changed; close the old one when it is replaced.

Replace `android/app/src/main/java/de/nereide/ablage/domain/git/SshTransport.kt` in full:

```kotlin
package de.nereide.ablage.domain.git

import org.eclipse.jgit.transport.SshSessionFactory
import org.eclipse.jgit.transport.sshd.ServerKeyDatabase
import org.eclipse.jgit.transport.sshd.SshdSessionFactory
import org.eclipse.jgit.transport.sshd.SshdSessionFactoryBuilder
import java.io.File
import java.security.KeyPair

/**
 * Registers JGit's MINA-backed SSH transport with the app's in-memory key and a
 * host-key policy. Call after [SshdEnvironment.install].
 *
 * Idempotent on purpose. Every caller — `RemoteProbe` on each Verify, `PushWorker`
 * on each run — installs before it connects, because none of them can know whether
 * another has run first in this process. JGit caches the factory process-wide, so
 * building a new one per operation opens a new connection pool and a forge that
 * limits concurrent SSH connections answers with a bare end-of-stream that looks
 * like a network fault (Strohhalm's `JGitMirror.kt:360-390`). So: same public key
 * and same host-key database means the installed factory is kept — and merely put
 * back into JGit's slot if something else took it — and a real change closes the
 * outgoing factory rather than leaking its threads.
 */
object SshTransport {

    private var installed: SshdSessionFactory? = null
    private var installedKey: ByteArray? = null
    private var installedHostKeys: ServerKeyDatabase? = null

    @Synchronized
    fun install(keyPair: KeyPair, hostKeys: ServerKeyDatabase) {
        // The encoded public key, not the KeyPair identity: `SshKeyStore.keyPair()`
        // is free to hand back a fresh object for the same key material.
        val publicKey: ByteArray = keyPair.public.encoded
        val current = installed
        if (current != null && installedHostKeys === hostKeys && installedKey.contentEquals(publicKey)) {
            if (SshSessionFactory.getInstance() !== current) SshSessionFactory.setInstance(current)
            return
        }
        val home = SshdEnvironment.homeDir()
        val factory = SshdSessionFactoryBuilder()
            .setPreferredAuthentications("publickey")
            .setHomeDirectory(home)
            .setSshDirectory(File(home, ".ssh"))
            .setDefaultKeysProvider { listOf(keyPair) }
            .setServerKeyDatabase { _, _ -> hostKeys }
            .build(null)
        SshSessionFactory.setInstance(factory)
        installed = factory
        installedKey = publicKey
        installedHostKeys = hostKeys
        current?.close()
    }
}
```

- [ ] **Step 7: Delete the spike host-key policy and repoint its one caller**

```bash
rm ~/Projects/ablage/android/app/src/main/java/de/nereide/ablage/domain/git/LoggingHostKeys.kt
```

In `android/app/src/main/java/de/nereide/ablage/MainActivity.kt` (still the spike screen until Task 9):
- replace `import de.nereide.ablage.domain.git.LoggingHostKeys` with `import de.nereide.ablage.domain.git.PinnedHostKeys`
- replace `SshTransport.install(keys.keyPair(), LoggingHostKeys)` with:
```kotlin
        PinnedHostKeys.expect(pinned = null, trustOnFirstUse = true)
        SshTransport.install(keys.keyPair(), PinnedHostKeys)
```
- replace `host key: ${LoggingHostKeys.lastFingerprint}` with `host key: ${PinnedHostKeys.observed()}`

Confirm nothing else refers to it:
```bash
grep -rn "LoggingHostKeys" ~/Projects/ablage/android/app/src
```
Expected: no output.

- [ ] **Step 8: Let the test harness report its host key**

In `android/app/src/test/java/de/nereide/ablage/domain/git/ReceivePackServer.kt`, add these imports:
```kotlin
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.digest.BuiltinDigests
```
and this method after `url`:
```kotlin
    /** The SHA256 fingerprint of the generated host key, in OpenSSH form. */
    fun hostKeyFingerprint(): String =
        KeyUtils.getFingerPrint(BuiltinDigests.sha256, server.keyPairProvider.loadKeys(null).first().public)
```

- [ ] **Step 9: Run the tests and watch them pass**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-de.nereide.ablage.domain.git.*.xml
```
Expected: `PinnedHostKeysTest` `tests="5"`, `RemoteProbeTest` `tests="4"`, `SshTransportTest` `tests="3"`, `OrphanCommitPushTest` `tests="2"`, all with `failures="0" errors="0"`.

- [ ] **Step 10: Commit**

```bash
cd ~/Projects/ablage
git add -A android/app/src
git commit -m "feat(android): pin the host key, map push failures to SyncError, add the Verify probe"
```

---

### Task 6: `PushCycle` — the push loop, with no Android in it

Everything the worker actually decides lives here, in a class with no Android import, so the five behaviours the spec names (success, already-on-remote, rejection, unconfigured, host-key-changed) are tested with fakes and no Robolectric. `PushWorker` in Task 7 is a fifteen-line wrapper around it.

Crash safety, restated because the loop encodes it: an item is durable once `writeItem` returns. A crash before the push loses nothing — the id is still in `pendingIds()`. A crash between a successful push and `forget` loses nothing either — the retry pushes the same sha, the remote already has it, and `AlreadyThere` counts as success. Objects are pruned only after `forget`.

**Files:**
- Create: `android/app/src/main/java/de/nereide/ablage/work/PushEvents.kt`, `android/app/src/main/java/de/nereide/ablage/work/PushCycle.kt`
- Test: `android/app/src/test/java/de/nereide/ablage/work/{FakePendingItems,RecordingPushEvents,PushCycleTest}.kt`

**Interfaces:**
- Consumes: `PendingItems`, `StreamSource` (Task 3); `PushOutcome` (Task 5); `SettingsRepository` — including `setHostKeyChanged(true)` when a key changed and `setHostKeyChanged(false)` after the first item goes through — and `Settings`, including `Settings.hostKeyChanged` (Task 4); `SyncError` with its `notConfigured()` factory, and `SyncErrorCode` (Task 2). `work/` never calls the `SyncError` constructor; its tests do.
- Produces:
  - `de.nereide.ablage.work.PushEvents` — `fun pushed(id: String, subject: String?)`, `fun failed(id: String, error: SyncError)`, `fun pending(count: Int)`, `fun setupRequired(count: Int)`.
  - `de.nereide.ablage.work.CycleResult(pushed: Int, failed: Int, remaining: Int, blocked: SyncError?)`.
  - `de.nereide.ablage.work.PushCycle(pending: PendingItems, push: (String, String) -> PushOutcome, events: PushEvents, settings: SettingsRepository, now: () -> Long = System::currentTimeMillis)` with `suspend fun run(): CycleResult`.

- [ ] **Step 1: Write the fakes**

```kotlin
// android/app/src/test/java/de/nereide/ablage/work/FakePendingItems.kt
package de.nereide.ablage.work

import de.nereide.ablage.domain.git.PendingItems
import de.nereide.ablage.domain.git.StreamSource

/** In-memory [PendingItems]: ids with their subjects, and a record of what was pruned. */
class FakePendingItems(initial: Map<String, String> = emptyMap()) : PendingItems {

    private val items = LinkedHashMap<String, String>(initial)
    val forgotten = mutableListOf<String>()
    var prunes = 0
        private set
    var closed = false
        private set

    override fun writeItem(id: String, files: Map<String, StreamSource>, message: String): String {
        items[id] = message
        return "0".repeat(40)
    }

    override fun pendingIds(): List<String> = items.keys.sorted()

    override fun subject(id: String): String? = items[id]

    override fun forget(id: String) {
        items.remove(id)
        forgotten += id
    }

    override fun prune() {
        prunes++
    }

    override fun close() {
        closed = true
    }
}
```

```kotlin
// android/app/src/test/java/de/nereide/ablage/work/RecordingPushEvents.kt
package de.nereide.ablage.work

import de.nereide.ablage.domain.SyncError

/** Records the notifications the cycle would raise, in order. */
class RecordingPushEvents : PushEvents {

    val pushed = mutableListOf<Pair<String, String?>>()
    val failed = mutableListOf<Pair<String, SyncError>>()
    val pendingCounts = mutableListOf<Int>()
    val setupRequired = mutableListOf<Int>()

    override fun pushed(id: String, subject: String?) {
        pushed += id to subject
    }

    override fun failed(id: String, error: SyncError) {
        failed += id to error
    }

    override fun pending(count: Int) {
        pendingCounts += count
    }

    override fun setupRequired(count: Int) {
        setupRequired += count
    }
}
```

- [ ] **Step 2: Write the failing test**

```kotlin
// android/app/src/test/java/de/nereide/ablage/work/PushCycleTest.kt
package de.nereide.ablage.work

import de.nereide.ablage.data.FakeDataStore
import de.nereide.ablage.data.SettingsRepository
import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.git.PushOutcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushCycleTest {

    private val remote = "ssh://git@example.org/u/ablage-dokumente.git"
    private val settings = SettingsRepository(FakeDataStore())
    private val events = RecordingPushEvents()

    private suspend fun configure() {
        settings.setRemoteUrl(remote)
        settings.pinHostKey("SHA256:abc")
    }

    private fun cycle(
        pending: FakePendingItems,
        push: (String, String) -> PushOutcome,
    ) = PushCycle(pending, push, events, settings, now = { 1_700_000_000_000 })

    @Test
    fun `each pushed item is notified, forgotten and pruned once`() = runTest {
        configure()
        val pending = FakePendingItems(
            mapOf(
                "20260822T080000Z-0001" to "ablage: 20260822T080000Z-0001 a link",
                "20260822T080100Z-0002" to "ablage: 20260822T080100Z-0002 a photo",
            )
        )
        val pushedTo = mutableListOf<String>()

        val result = cycle(pending) { url, id ->
            assertEquals(remote, url)
            pushedTo += id
            PushOutcome.Pushed
        }.run()

        assertEquals(listOf("20260822T080000Z-0001", "20260822T080100Z-0002"), pushedTo)
        assertEquals(pushedTo, pending.forgotten)
        assertEquals("pruned once for the whole cycle, not once per item", 1, pending.prunes)
        assertEquals(2, events.pushed.size)
        assertEquals("ablage: 20260822T080000Z-0001 a link", events.pushed.first().second)
        assertEquals(listOf(0), events.pendingCounts)
        assertEquals(CycleResult(pushed = 2, failed = 0, remaining = 0, blocked = null), result)
        assertEquals(1_700_000_000_000, settings.current().lastPushAt)
        assertFalse("a clean cycle records no host-key block", settings.current().hostKeyChanged)
    }

    @Test
    fun `a sha already on the remote counts as success`() = runTest {
        configure()
        val pending = FakePendingItems(mapOf("20260822T080000Z-0001" to "ablage: x"))

        val result = cycle(pending) { _, _ -> PushOutcome.AlreadyThere }.run()

        assertEquals(listOf("20260822T080000Z-0001"), pending.forgotten)
        assertEquals(1, events.pushed.size)
        assertTrue(events.failed.isEmpty())
        assertEquals(0, result.remaining)
    }

    @Test
    fun `a rejected item is kept, notified, and does not stop the others`() = runTest {
        configure()
        val pending = FakePendingItems(
            mapOf(
                "20260822T080000Z-0001" to "ablage: one",
                "20260822T080100Z-0002" to "ablage: two",
            )
        )
        val error = SyncError(SyncErrorCode.REMOTE_REJECTED, "pre-receive hook declined")

        val result = cycle(pending) { _, id ->
            if (id.endsWith("0001")) PushOutcome.Rejected(error) else PushOutcome.Pushed
        }.run()

        assertEquals(listOf("20260822T080100Z-0002"), pending.forgotten)
        assertEquals(listOf("20260822T080000Z-0001" to error), events.failed)
        assertEquals(CycleResult(pushed = 1, failed = 1, remaining = 1, blocked = null), result)
        assertEquals(listOf(1), events.pendingCounts)
    }

    @Test
    fun `a changed host key blocks the rest of the queue immediately`() = runTest {
        configure()
        val pending = FakePendingItems(
            mapOf(
                "20260822T080000Z-0001" to "ablage: one",
                "20260822T080100Z-0002" to "ablage: two",
            )
        )
        val mismatch = SyncError(SyncErrorCode.HOST_KEY_MISMATCH, "expected SHA256:a, got SHA256:b")
        var attempts = 0

        val result = cycle(pending) { _, _ ->
            attempts++
            PushOutcome.Rejected(mismatch)
        }.run()

        assertEquals("must stop after the first item", 1, attempts)
        assertEquals(listOf("20260822T080000Z-0001" to mismatch), events.failed)
        assertEquals(mismatch, result.blocked)
        assertEquals(2, result.remaining)
        assertTrue(pending.forgotten.isEmpty())
        assertEquals("nothing was forgotten, so nothing is pruned", 0, pending.prunes)
        assertTrue(
            "the block must be persisted, or Setup never learns of it",
            settings.current().hostKeyChanged,
        )
    }

    @Test
    fun `a successful push lifts a host-key block left by an earlier cycle`() = runTest {
        configure()
        settings.setHostKeyChanged(true)
        val pending = FakePendingItems(mapOf("20260822T080000Z-0001" to "ablage: one"))

        val result = cycle(pending) { _, _ -> PushOutcome.Pushed }.run()

        assertEquals(listOf("20260822T080000Z-0001"), pending.forgotten)
        assertFalse(
            "the persisted block must not outlive the condition it describes",
            settings.current().hostKeyChanged,
        )
        assertNull(result.blocked)
    }

    @Test
    fun `an unconfigured app keeps the items and asks for setup exactly once`() = runTest {
        val pending = FakePendingItems(mapOf("20260822T080000Z-0001" to "ablage: one"))
        var attempts = 0

        val result = cycle(pending) { _, _ -> attempts++; PushOutcome.Pushed }.run()

        assertEquals("nothing may be pushed before setup", 0, attempts)
        assertEquals(listOf(1), events.setupRequired)
        assertEquals(SyncErrorCode.NOT_CONFIGURED, result.blocked?.code)
        assertEquals(1, result.remaining)
        assertNull(settings.current().lastPushAt)
        assertFalse("not configured is not a host-key change", settings.current().hostKeyChanged)
    }

    @Test
    fun `a remote without a trusted host key still counts as unconfigured`() = runTest {
        settings.setRemoteUrl(remote)
        val pending = FakePendingItems(mapOf("20260822T080000Z-0001" to "ablage: one"))

        val result = cycle(pending) { _, _ -> PushOutcome.Pushed }.run()

        assertEquals(listOf(1), events.setupRequired)
        assertEquals(SyncErrorCode.NOT_CONFIGURED, result.blocked?.code)
    }

    @Test
    fun `an empty queue clears the pending indicator and touches nothing else`() = runTest {
        configure()
        val pending = FakePendingItems()

        val result = cycle(pending) { _, _ -> error("must not push") }.run()

        assertEquals(listOf(0), events.pendingCounts)
        assertTrue(events.setupRequired.isEmpty())
        assertEquals(CycleResult(pushed = 0, failed = 0, remaining = 0, blocked = null), result)
    }
}
```

- [ ] **Step 3: Run it and watch it fail**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -20
```
Expected: compilation failure — `Unresolved reference: PushCycle`, `PushEvents`, `CycleResult`.

- [ ] **Step 4: Write `PushEvents`**

```kotlin
// android/app/src/main/java/de/nereide/ablage/work/PushEvents.kt
package de.nereide.ablage.work

import de.nereide.ablage.domain.SyncError

/**
 * What a push cycle reports. Implemented by `PushNotifier` in the app and by a
 * recorder in tests — which is the whole reason [PushCycle] does not raise
 * notifications itself.
 */
interface PushEvents {

    /** One item arrived on the remote. [subject] is its commit subject, if known. */
    fun pushed(id: String, subject: String?)

    /** One item could not be pushed. */
    fun failed(id: String, error: SyncError)

    /** How many items are still waiting. Zero means "take the indicator down". */
    fun pending(count: Int)

    /** Nothing can be pushed until the app is set up; [count] items are waiting. */
    fun setupRequired(count: Int)
}
```

- [ ] **Step 5: Write `PushCycle`**

```kotlin
// android/app/src/main/java/de/nereide/ablage/work/PushCycle.kt
package de.nereide.ablage.work

import de.nereide.ablage.data.SettingsRepository
import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.git.PendingItems
import de.nereide.ablage.domain.git.PushOutcome

/**
 * @param remaining how many items are still queued when the cycle ends
 * @param blocked set when the whole queue is stuck — nothing configured, or a
 *   changed host key — as opposed to individual items having been rejected
 */
data class CycleResult(
    val pushed: Int,
    val failed: Int,
    val remaining: Int,
    val blocked: SyncError?,
)

/**
 * Pushes every pending item once. Deliberately free of Android and of JGit: the
 * push itself arrives as a function, so every branch is testable with fakes.
 *
 * Idempotent by construction. Each item is forgotten only after the remote has
 * it, and `AlreadyThere` — the remote already holds this exact sha, from a push
 * whose acknowledgement was lost — counts as success.
 */
class PushCycle(
    private val pending: PendingItems,
    private val push: (remoteUrl: String, id: String) -> PushOutcome,
    private val events: PushEvents,
    private val settings: SettingsRepository,
    private val now: () -> Long = System::currentTimeMillis,
) {

    suspend fun run(): CycleResult {
        val ids = pending.pendingIds()
        if (ids.isEmpty()) {
            events.pending(0)
            return CycleResult(pushed = 0, failed = 0, remaining = 0, blocked = null)
        }

        val current = settings.current()
        val remoteUrl = current.remoteUrl
        if (remoteUrl == null || !current.isConfigured) {
            // The share was still saved. Configuration never blocks capture, only
            // delivery, and the user is told once — not once per item.
            events.setupRequired(ids.size)
            events.pending(ids.size)
            return CycleResult(
                pushed = 0,
                failed = 0,
                remaining = ids.size,
                // The factory, not the constructor: a SyncError is produced only
                // inside domain/git, and this is the sanctioned way for work/ to
                // name the one condition it diagnoses on its own.
                blocked = SyncError.notConfigured(),
            )
        }

        var pushed = 0
        var failed = 0
        var forgotAnything = false
        var blocked: SyncError? = null
        // Whether a previous cycle (or a Verify) persisted a host-key block. The
        // first item that goes through disproves it.
        var blockPersisted = current.hostKeyChanged

        for (id in ids) {
            when (val outcome = push(remoteUrl, id)) {
                is PushOutcome.Pushed, is PushOutcome.AlreadyThere -> {
                    // Read the subject before forgetting: afterwards the commit is
                    // unreachable and its message is gone.
                    val subject = pending.subject(id)
                    pending.forget(id)
                    forgotAnything = true
                    settings.setLastPushAt(now())
                    if (blockPersisted) {
                        // The remote just presented the pinned key and took a push.
                        // Leaving the flag set would keep Setup's status line on
                        // "Host key changed!" and its queue card on "Blocked" over a
                        // queue that is in fact draining — a screen that lies, and one
                        // no re-trust is needed to fix.
                        settings.setHostKeyChanged(false)
                        blockPersisted = false
                    }
                    events.pushed(id, subject)
                    pushed++
                }

                is PushOutcome.Rejected -> {
                    failed++
                    events.failed(id, outcome.error)
                    if (outcome.error.code == SyncErrorCode.HOST_KEY_MISMATCH) {
                        // Every item would fail the same way, and each failure would
                        // be another notification. Stop and let the user re-trust.
                        //
                        // Persist it: this cycle runs in a background worker, and the
                        // block outlives it. Without the flag the queue card would say
                        // "idle" over a queue that cannot move, Setup's status line
                        // would never say "host key changed!" on a screen opened later,
                        // and the failure notification's re-trust path would have
                        // nothing to act on.
                        settings.setHostKeyChanged(true)
                        blocked = outcome.error
                        break
                    }
                }
            }
        }

        if (forgotAnything) pending.prune()
        val remaining = pending.pendingIds().size
        events.pending(remaining)
        return CycleResult(pushed = pushed, failed = failed, remaining = remaining, blocked = blocked)
    }
}
```

- [ ] **Step 6: Run the tests and watch them pass**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-de.nereide.ablage.work.PushCycleTest.xml
```
Expected: `tests="8" skipped="0" failures="0" errors="0"`.

- [ ] **Step 7: Commit**

```bash
cd ~/Projects/ablage
git add android/app/src/main/java/de/nereide/ablage/work android/app/src/test/java/de/nereide/ablage/work
git commit -m "feat(android): PushCycle — push, notify, forget, prune, with no Android in it"
```

---

### Task 7: Notifications, `PushWorker`, and the status the UI observes

The four notification kinds from the spec, in one group with a summary and two channels; the WorkManager wrapper around `PushCycle`; and the mapping from a `WorkInfo` to the `PushRunState` the queue card shows. `PushNotifier` and `PushWorker` are Android glue and are exercised by the manual device check in Task 10 — the decisions they used to contain are in `PushCycle` (Task 6) and in the pure `pushRunState` mapping, both of which are unit-tested here and there.

**Files:**
- Create: `android/app/src/main/java/de/nereide/ablage/work/{NotificationIds,PushNotifier,PushWorker,RetryReceiver,PushStatus}.kt`, `android/app/src/main/java/de/nereide/ablage/domain/git/LocalStoreRecovery.kt`
- Modify: `android/app/src/main/java/de/nereide/ablage/AppContainer.kt`, `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/res/values/strings.xml`
- Test: `android/app/src/test/java/de/nereide/ablage/work/{NotificationIdsTest,PushStatusTest}.kt`, `android/app/src/test/java/de/nereide/ablage/domain/git/LocalStoreRecoveryTest.kt`

**Interfaces:**
- Consumes: `PushCycle`, `PushEvents`, `CycleResult` (Task 6); `PendingItems` (Task 3); `InboxPusher`, `PushOutcome`, `PinnedHostKeys`, `SshTransport` (Task 5); `SettingsRepository` (Task 4); `syncErrorRes` (Task 2).
- Produces:
  - `de.nereide.ablage.work.NotificationIds` — `const val SUMMARY: Int`, `PENDING: Int`, `SETUP: Int`, `LOST: Int`, `fun forItem(id: String): Int`.
  - `de.nereide.ablage.work.PushNotifier(context: Context) : PushEvents` — plus `fun ensureChannels()`, `fun ongoing(count: Int): android.app.Notification` and `fun lost(ids: List<String>)`.
  - `PushNotifier.EXTRA_RETRUST_HOST_KEY: String` — a boolean extra on the Setup intent of a host-key-mismatch notification. `MainActivity` (Task 9) answers it with `SetupViewModel.retrustHostKey()`, which is the spec's "the failure notification offers re-trust, which opens Setup at the confirmation dialog".
  - `de.nereide.ablage.domain.git.LocalStoreRecovery` — `fun reset(gitDir: File): List<String>`.
  - `de.nereide.ablage.work.PushWorker` — `PushWorker.enqueue(context: Context)`, `PushWorker.UNIQUE_NAME`, `PushWorker.KEY_PROGRESS_ID`, and an overridden `getForegroundInfo()`.
  - `de.nereide.ablage.work.PushRunState` — `Idle`, `Pushing(id: String?)`, `WaitingForNetwork`.
  - `de.nereide.ablage.work.pushRunState(state: WorkInfo.State, runAttemptCount: Int, progressId: String?): PushRunState`.
  - `de.nereide.ablage.work.PushStatusSource` with `val state: Flow<PushRunState>`; `WorkManagerPushStatus(context: Context)`.
  - `AppContainer.notifier: PushNotifier`, `AppContainer.pusher: InboxPusher`, `AppContainer.pushStatus: PushStatusSource`.

- [ ] **Step 1: Write the failing tests**

```kotlin
// android/app/src/test/java/de/nereide/ablage/work/NotificationIdsTest.kt
package de.nereide.ablage.work

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationIdsTest {

    @Test
    fun `the fixed ids are distinct and outside the per-item range`() {
        val fixed =
            listOf(NotificationIds.SUMMARY, NotificationIds.PENDING, NotificationIds.SETUP, NotificationIds.LOST)
        assertEquals(fixed.size, fixed.toSet().size)
        fixed.forEach { assertTrue("$it must be below the item range", it < 1000) }
    }

    @Test
    fun `an item's id is stable across calls`() {
        assertEquals(
            NotificationIds.forItem("20260822T080000Z-0001"),
            NotificationIds.forItem("20260822T080000Z-0001"),
        )
    }

    @Test
    fun `different items get different ids, so one does not replace another`() {
        assertNotEquals(
            NotificationIds.forItem("20260822T080000Z-0001"),
            NotificationIds.forItem("20260822T080100Z-0002"),
        )
    }

    @Test
    fun `an item's id is always positive and never collides with the fixed ones`() {
        val ids = (0 until 500).map { NotificationIds.forItem("20260822T0800%02dZ-%04x".format(it % 60, it)) }
        ids.forEach { assertTrue("$it must be in the item range", it >= 1000) }
    }
}
```

```kotlin
// android/app/src/test/java/de/nereide/ablage/domain/git/LocalStoreRecoveryTest.kt
package de.nereide.ablage.domain.git

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The spec's "local repo corrupt" row: the ids that cannot be read are named, the
 * bare repository is reset, and the loss is shown. This is the naming-and-reset
 * half; `PushWorker` raises the notification and records the loss for Setup.
 */
class LocalStoreRecoveryTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `the pending ids are named from the refs directory and the store is deleted`() {
        val gitDir = File(tmp.root, "broken.git")
        File(gitDir, "refs/pending").mkdirs()
        File(gitDir, "refs/pending/20260822T090000Z-0002").writeText("0".repeat(40) + "\n")
        File(gitDir, "refs/pending/20260822T080000Z-0001").writeText("1".repeat(40) + "\n")
        // A ref file survives a broken object database — that is the whole point:
        // the ids can still be named when their objects can no longer be read.
        File(gitDir, "objects/ab").mkdirs()
        File(gitDir, "objects/ab/cdef").writeText("not an object")

        val lost = LocalStoreRecovery.reset(gitDir)

        assertEquals(listOf("20260822T080000Z-0001", "20260822T090000Z-0002"), lost)
        assertFalse("the store must be gone so the next share starts clean", gitDir.exists())
    }

    @Test
    fun `a store with nothing pending loses nothing`() {
        val gitDir = File(tmp.root, "empty.git")
        File(gitDir, "objects").mkdirs()
        assertEquals(emptyList<String>(), LocalStoreRecovery.reset(gitDir))
        assertFalse(gitDir.exists())
    }
}
```

```kotlin
// android/app/src/test/java/de/nereide/ablage/work/PushStatusTest.kt
package de.nereide.ablage.work

import androidx.work.WorkInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class PushStatusTest {

    @Test
    fun `a running worker reports the item it is on`() {
        assertEquals(
            PushRunState.Pushing("20260822T080000Z-0001"),
            pushRunState(WorkInfo.State.RUNNING, runAttemptCount = 0, progressId = "20260822T080000Z-0001"),
        )
    }

    @Test
    fun `a running worker that has not reported an item yet is still pushing`() {
        assertEquals(
            PushRunState.Pushing(null),
            pushRunState(WorkInfo.State.RUNNING, runAttemptCount = 0, progressId = null),
        )
    }

    @Test
    fun `an enqueued retry is waiting for the network, not idle`() {
        assertEquals(
            PushRunState.WaitingForNetwork,
            pushRunState(WorkInfo.State.ENQUEUED, runAttemptCount = 2, progressId = null),
        )
    }

    @Test
    fun `a first enqueue is not yet a wait`() {
        assertEquals(
            PushRunState.Idle,
            pushRunState(WorkInfo.State.ENQUEUED, runAttemptCount = 0, progressId = null),
        )
    }

    @Test
    fun `finished work is idle`() {
        assertEquals(PushRunState.Idle, pushRunState(WorkInfo.State.SUCCEEDED, 0, null))
        assertEquals(PushRunState.Idle, pushRunState(WorkInfo.State.FAILED, 3, null))
        assertEquals(PushRunState.Idle, pushRunState(WorkInfo.State.CANCELLED, 0, null))
    }
}
```

- [ ] **Step 2: Run them and watch them fail**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -20
```
Expected: compilation failure — `Unresolved reference: NotificationIds`, `pushRunState`, `PushRunState`, `LocalStoreRecovery`.

- [ ] **Step 3: Write `NotificationIds`**

```kotlin
// android/app/src/main/java/de/nereide/ablage/work/NotificationIds.kt
package de.nereide.ablage.work

/**
 * Stable notification ids.
 *
 * One per item, derived from the item id, so a share's result notification never
 * replaces another share's — the user asked to see each arrival. The fixed ids
 * are for the things there is only ever one of.
 */
object NotificationIds {

    const val SUMMARY: Int = 1
    const val PENDING: Int = 2
    const val SETUP: Int = 3

    /** The one-off "these items could not be recovered" notification. */
    const val LOST: Int = 4

    private const val ITEM_BASE = 1000
    private const val ITEM_RANGE = 100_000

    /** `hashCode` masked positive: ids are opaque, only distinctness and stability matter. */
    fun forItem(id: String): Int = ITEM_BASE + ((id.hashCode() and 0x7fffffff) % ITEM_RANGE)
}
```

- [ ] **Step 4: Write the push status mapping**

```kotlin
// android/app/src/main/java/de/nereide/ablage/work/PushStatus.kt
package de.nereide.ablage.work

import android.content.Context
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** What the push machinery is doing right now, as the queue card shows it. */
sealed interface PushRunState {
    data object Idle : PushRunState
    data class Pushing(val id: String?) : PushRunState

    /** Enqueued after a failed attempt: WorkManager is holding it for a retry. */
    data object WaitingForNetwork : PushRunState
}

/**
 * Pure so it can be tested without WorkManager. A first enqueue is *not* a wait —
 * the worker is about to start and saying "waiting for network" would be a lie.
 */
fun pushRunState(state: WorkInfo.State, runAttemptCount: Int, progressId: String?): PushRunState =
    when {
        state == WorkInfo.State.RUNNING -> PushRunState.Pushing(progressId)
        state == WorkInfo.State.ENQUEUED && runAttemptCount > 0 -> PushRunState.WaitingForNetwork
        else -> PushRunState.Idle
    }

/** Lets the Setup screen watch the worker without importing WorkManager itself. */
interface PushStatusSource {
    val state: Flow<PushRunState>
}

class WorkManagerPushStatus(context: Context) : PushStatusSource {

    private val workManager = WorkManager.getInstance(context.applicationContext)

    override val state: Flow<PushRunState> =
        workManager.getWorkInfosForUniqueWorkFlow(PushWorker.UNIQUE_NAME).map { infos ->
            val info = infos.lastOrNull() ?: return@map PushRunState.Idle
            pushRunState(
                state = info.state,
                runAttemptCount = info.runAttemptCount,
                progressId = info.progress.getString(PushWorker.KEY_PROGRESS_ID),
            )
        }
}
```

- [ ] **Step 5: Add the notification strings**

Append inside `<resources>` in `android/app/src/main/res/values/strings.xml`:

```xml
    <string name="channel_results_name">Push results</string>
    <string name="channel_results_description">One notification per item pushed or failed.</string>
    <string name="channel_pending_name">Pending items</string>
    <string name="channel_pending_description">A quiet, ongoing count of items not yet pushed.</string>
    <string name="notification_group_name">Ablage</string>
    <string name="notification_pushed_title">Pushed</string>
    <string name="notification_failed_title">Not pushed</string>
    <string name="notification_retry">Retry</string>
    <string name="notification_retrust">Trust the new host key</string>
    <plurals name="notification_pending">
        <item quantity="one">%d item pending</item>
        <item quantity="other">%d items pending</item>
    </plurals>
    <plurals name="notification_setup_required">
        <item quantity="one">Set up Ablage to push %d pending item</item>
        <item quantity="other">Set up Ablage to push %d pending items</item>
    </plurals>
    <string name="notification_setup_body">Ablage saved your share. Open Setup to add the remote and trust its host key.</string>
    <plurals name="notification_lost">
        <item quantity="one">%d item could not be recovered</item>
        <item quantity="other">%d items could not be recovered</item>
    </plurals>
    <string name="notification_lost_body">Ablage\'s local store could not be read and had to be reset. These items were never pushed and cannot be re-created:</string>
```

- [ ] **Step 6: Move the launcher activity into `ui/setup`**

`PushNotifier`'s notifications all open Setup, whose activity the spec places at
`ui/setup/MainActivity`. Move it now — Task 9 replaces its body.

```bash
mkdir -p ~/Projects/ablage/android/app/src/main/java/de/nereide/ablage/ui/setup
git -C ~/Projects/ablage mv android/app/src/main/java/de/nereide/ablage/MainActivity.kt \
                            android/app/src/main/java/de/nereide/ablage/ui/setup/MainActivity.kt
```

In the moved file change the first line to `package de.nereide.ablage.ui.setup` and add `import de.nereide.ablage.R` (the spike screen still reads `R.string.spike_*`, and `R` is no longer in the same package). In `android/app/src/main/AndroidManifest.xml` change `android:name=".MainActivity"` to `android:name=".ui.setup.MainActivity"`.

**Do not build here.** Step 4's `WorkManagerPushStatus` already references `PushWorker.UNIQUE_NAME` and `PushWorker.KEY_PROGRESS_ID`, and Step 7's `RetryReceiver` calls `PushWorker.enqueue`; `PushWorker` itself is not written until Step 8. The tree only compiles again from there, and Step 11 is this task's build gate.

- [ ] **Step 7: Write `PushNotifier` and the Retry receiver**

```kotlin
// android/app/src/main/java/de/nereide/ablage/work/PushNotifier.kt
package de.nereide.ablage.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import de.nereide.ablage.R
import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.ui.common.syncErrorRes
import de.nereide.ablage.ui.setup.MainActivity

/**
 * The four notification kinds and the group summary.
 *
 * Everything lives in one group so a busy day is one expandable stack rather than
 * a screenful. Two channels, because the ongoing pending count must never make a
 * sound while a result should.
 *
 * Posting is best-effort: on API 33+ the user may have refused
 * `POST_NOTIFICATIONS`, and `NotificationManagerCompat.notify` then throws a
 * `SecurityException`. A missing notification must never fail a push that
 * actually succeeded.
 */
class PushNotifier(private val context: Context) : PushEvents {

    private val manager = NotificationManagerCompat.from(context)

    fun ensureChannels() {
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_RESULTS,
                context.getString(R.string.channel_results_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.channel_results_description) }
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_PENDING,
                context.getString(R.string.channel_pending_name),
                // LOW: an ongoing count must not chirp every time it changes.
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = context.getString(R.string.channel_pending_description) }
        )
    }

    override fun pushed(id: String, subject: String?) {
        post(
            NotificationIds.forItem(id),
            NotificationCompat.Builder(context, CHANNEL_RESULTS)
                .setContentTitle(context.getString(R.string.notification_pushed_title))
                .setContentText(detailOf(subject, id))
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setAutoCancel(true)
                .setContentIntent(openSetup())
                .setGroup(GROUP)
                .build(),
        )
        postSummary()
    }

    /**
     * A changed host key is the one failure Retry cannot mend: every push stays
     * blocked until the new key is trusted, so retrying would only produce the same
     * notification again. That case offers re-trust instead, and both the action and
     * the body of the notification open Setup with [EXTRA_RETRUST_HOST_KEY] — which
     * drops the old pin and re-probes, so the fingerprint dialog is on screen when
     * the user arrives. Every other failure keeps Retry.
     */
    override fun failed(id: String, error: SyncError) {
        val hostKeyChanged = error.code == SyncErrorCode.HOST_KEY_MISMATCH
        val builder = NotificationCompat.Builder(context, CHANNEL_RESULTS)
            .setContentTitle(context.getString(R.string.notification_failed_title))
            .setContentText(context.getString(syncErrorRes(error.code)))
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigTextOf(error)))
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setAutoCancel(true)
            .setContentIntent(openSetup(retrustHostKey = hostKeyChanged))
            .setGroup(GROUP)
        if (hostKeyChanged) {
            builder.addAction(
                0,
                context.getString(R.string.notification_retrust),
                openSetup(retrustHostKey = true),
            )
        } else {
            builder.addAction(0, context.getString(R.string.notification_retry), retry())
        }
        post(NotificationIds.forItem(id), builder.build())
        postSummary()
    }

    override fun pending(count: Int) {
        if (count == 0) {
            manager.cancel(NotificationIds.PENDING)
            return
        }
        post(NotificationIds.PENDING, ongoing(count))
        postSummary()
    }

    /**
     * The ongoing "n items pending" notification, built but not posted.
     *
     * Public because [PushWorker] must hand this very notification to WorkManager
     * from `getForegroundInfo()`: below API 31 an expedited request runs as a
     * foreground service and WorkManager demands a notification for it. Reusing
     * the pending indicator means the user sees one thing, not two, and it is on
     * the low-importance channel so it never makes a sound.
     */
    fun ongoing(count: Int): android.app.Notification =
        NotificationCompat.Builder(context, CHANNEL_PENDING)
            .setContentTitle(context.resources.getQuantityString(R.plurals.notification_pending, count, count))
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openSetup())
            .setGroup(GROUP)
            .build()

    /**
     * The local store was unreadable and had to be reset. The ids are listed
     * because they are all that is left of those items: the source streams
     * belonged to the sharing app and are long gone, so nothing can re-create
     * them. Silence here would be the app hiding a data loss.
     */
    fun lost(ids: List<String>) {
        if (ids.isEmpty()) return
        val body = context.getString(R.string.notification_lost_body)
        post(
            NotificationIds.LOST,
            NotificationCompat.Builder(context, CHANNEL_RESULTS)
                .setContentTitle(
                    context.resources.getQuantityString(R.plurals.notification_lost, ids.size, ids.size)
                )
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body + "\n\n" + ids.joinToString("\n")))
                .setSmallIcon(android.R.drawable.stat_notify_error)
                .setAutoCancel(true)
                .setContentIntent(openSetup())
                .setGroup(GROUP)
                .build(),
        )
        postSummary()
    }

    override fun setupRequired(count: Int) {
        post(
            NotificationIds.SETUP,
            NotificationCompat.Builder(context, CHANNEL_RESULTS)
                .setContentTitle(
                    context.resources.getQuantityString(R.plurals.notification_setup_required, count, count)
                )
                .setContentText(context.getString(R.string.notification_setup_body))
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setAutoCancel(true)
                .setContentIntent(openSetup())
                .setGroup(GROUP)
                .build(),
        )
        postSummary()
    }

    /** The commit subject's detail, or the bare id when there is none. */
    private fun detailOf(subject: String?, id: String): String =
        subject?.removePrefix("ablage: ")?.removePrefix(id)?.trim()?.takeIf { it.isNotEmpty() } ?: id

    private fun bigTextOf(error: SyncError): String {
        val text = context.getString(syncErrorRes(error.code))
        return error.detail?.let { "$text\n\n$it" } ?: text
    }

    private fun postSummary() {
        post(
            NotificationIds.SUMMARY,
            NotificationCompat.Builder(context, CHANNEL_RESULTS)
                .setContentTitle(context.getString(R.string.notification_group_name))
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setGroup(GROUP)
                .setGroupSummary(true)
                .setContentIntent(openSetup())
                .build(),
        )
    }

    private fun post(id: Int, notification: android.app.Notification) {
        try {
            manager.notify(id, notification)
        } catch (e: SecurityException) {
            // Notifications are off. The item is pushed either way.
        }
    }

    /**
     * Distinct request codes for the two variants, deliberately: an immutable
     * PendingIntent reused under the same request code keeps the extras it was
     * first created with, so a plain "open Setup" intent would swallow the re-trust
     * one (or the other way round) for the life of the process.
     */
    private fun openSetup(retrustHostKey: Boolean = false): PendingIntent =
        PendingIntent.getActivity(
            context,
            if (retrustHostKey) REQUEST_RETRUST else REQUEST_OPEN_SETUP,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_RETRUST_HOST_KEY, retrustHostKey),
            PendingIntent.FLAG_IMMUTABLE,
        )

    private fun retry(): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_RETRY,
            Intent(context, RetryReceiver::class.java).setAction(RetryReceiver.ACTION_RETRY),
            PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        /**
         * Boolean extra on the Setup intent of a host-key-mismatch notification.
         * `MainActivity` answers it by calling `SetupViewModel.retrustHostKey()`.
         */
        const val EXTRA_RETRUST_HOST_KEY = "de.nereide.ablage.extra.RETRUST_HOST_KEY"

        private const val CHANNEL_RESULTS = "results"
        private const val CHANNEL_PENDING = "pending"
        private const val GROUP = "ablage"

        private const val REQUEST_OPEN_SETUP = 0
        private const val REQUEST_RETRY = 1
        private const val REQUEST_RETRUST = 2
    }
}
```

```kotlin
// android/app/src/main/java/de/nereide/ablage/work/RetryReceiver.kt
package de.nereide.ablage.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * The Retry action's target. A broadcast rather than an activity, so retrying
 * from the shade does not throw a screen at someone who only wanted another
 * attempt.
 */
class RetryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_RETRY) return
        PushWorker.enqueue(context)
    }

    companion object {
        const val ACTION_RETRY = "de.nereide.ablage.action.RETRY"
    }
}
```

- [ ] **Step 8: Write `LocalStoreRecovery` and `PushWorker`**

`LocalStoreRecovery` is the spec's "local repo corrupt" row: name what is lost, then reset. It lives in `domain/git` with everything else that knows what a git directory looks like, but it deliberately imports no JGit — the store is corrupt, which is precisely the state in which JGit throws.

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/git/LocalStoreRecovery.kt
package de.nereide.ablage.domain.git

import java.io.File

/**
 * Resets the bare repository after it has been found unreadable.
 *
 * The ref *file names* under `refs/pending/` are ordinary directory entries and
 * survive a broken object database, so the pending ids can still be named even
 * when their objects can no longer be read — and naming them is all that can be
 * done for them. The source streams belonged to the sharing app and are gone;
 * these items cannot be re-created.
 */
object LocalStoreRecovery {

    /**
     * Deletes [gitDir] outright.
     *
     * @return the ids that were pending, in arrival order, as far as the refs
     *   directory and `packed-refs` can still say
     */
    fun reset(gitDir: File): List<String> {
        val ids = readPendingIds(gitDir)
        gitDir.deleteRecursively()
        return ids
    }

    private fun readPendingIds(gitDir: File): List<String> {
        val loose = runCatching {
            File(gitDir, "refs/pending").listFiles().orEmpty().filter { it.isFile }.map { it.name }
        }.getOrDefault(emptyList())
        val packed = runCatching {
            File(gitDir, "packed-refs").takeIf { it.isFile }?.readLines().orEmpty()
                .mapNotNull { line -> line.substringAfter("refs/pending/", "").trim().takeIf { it.isNotEmpty() } }
        }.getOrDefault(emptyList())
        return (loose + packed).distinct().sorted()
    }
}
```

```kotlin
// android/app/src/main/java/de/nereide/ablage/work/PushWorker.kt
package de.nereide.ablage.work

import android.content.Context
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import de.nereide.ablage.AblageApp
import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.git.GitErrors
import de.nereide.ablage.domain.git.LocalStoreRecovery
import de.nereide.ablage.domain.git.PinnedHostKeys
import de.nereide.ablage.domain.git.SshTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Drains the pending queue once. All of the decisions are in [PushCycle]; this is
 * the WorkManager shell around it.
 */
class PushWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = try {
        drain()
    } catch (e: Exception) {
        recover(e)
    }

    /**
     * Required, not optional. WorkManager runs an expedited request as a
     * foreground service below API 31 — `WorkForegroundRunnable` branches on
     * `workSpec.expedited && Build.VERSION.SDK_INT < 31` and calls
     * `getForegroundInfoAsync()` — and `CoroutineWorker`'s default implementation
     * throws `IllegalStateException("Not implemented")`. `minSdk` is 26, so
     * without this override every run on API 26–30 fails before it starts and
     * nothing is ever pushed.
     *
     * `ensureChannels()` first: the notification names a channel, and a
     * notification on a channel that does not exist is dropped.
     */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val container = (applicationContext as AblageApp).container
        container.notifier.ensureChannels()
        val count = runCatching {
            withContext(Dispatchers.IO) { container.openPendingItems().use { it.pendingIds().size } }
        }.getOrDefault(1).coerceAtLeast(1)
        val notification = container.notifier.ongoing(count)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NotificationIds.PENDING, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NotificationIds.PENDING, notification)
        }
    }

    /**
     * A store that cannot be read is the one failure a retry cannot mend: the
     * spec's "local repo corrupt" row. Name what is lost, reset the repository so
     * the next share has somewhere to go, tell the user, and record the loss for
     * the Setup screen. Everything else is retried.
     */
    private suspend fun recover(e: Exception): Result {
        if (GitErrors.fromException(e).code != SyncErrorCode.LOCAL_CORRUPT) return Result.retry()
        val container = (applicationContext as AblageApp).container
        val lost = withContext(Dispatchers.IO) { LocalStoreRecovery.reset(container.gitDir) }
        container.settings.recordLoss(lost)
        container.notifier.ensureChannels()
        container.notifier.lost(lost)
        container.notifier.pending(0)
        return Result.success()
    }

    private suspend fun drain(): Result {
        val container = (applicationContext as AblageApp).container
        val notifier = container.notifier
        notifier.ensureChannels()

        if (!hasNetwork()) {
            // Connectivity is checked here rather than with a WorkManager
            // constraint: a constraint defers silently and the user would see
            // nothing at all. The indicator still gets updated.
            val pendingCount = container.openPendingItems().use { it.pendingIds().size }
            notifier.pending(pendingCount)
            return if (pendingCount == 0) Result.success() else Result.retry()
        }

        val pinned = container.settings.current().pinnedHostKey
        PinnedHostKeys.expect(pinned = pinned, trustOnFirstUse = false)
        SshTransport.install(container.keys.keyPair(), PinnedHostKeys)

        val result = withContext(Dispatchers.IO) {
            container.openPendingItems().use { pending ->
                PushCycle(
                    pending = pending,
                    push = { url, id ->
                        setProgressAsync(workDataOf(KEY_PROGRESS_ID to id))
                        container.pusher.push(url, id)
                    },
                    events = notifier,
                    settings = container.settings,
                ).run()
            }
        }

        return when {
            // Blocked means retrying changes nothing until the user acts; the
            // notification already told them what to do.
            result.blocked != null -> Result.success()
            result.failed > 0 -> Result.retry()
            else -> Result.success()
        }
    }

    private fun hasNetwork(): Boolean {
        val manager = applicationContext.getSystemService(ConnectivityManager::class.java)
            ?: return true // cannot tell; let the push try and report a real error
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    companion object {
        const val UNIQUE_NAME = "ablage-push"
        const val KEY_PROGRESS_ID = "id"

        /**
         * Expedited, but with `RUN_AS_NON_EXPEDITED_WORK_REQUEST`: close in time,
         * never blocking the UI, and never failing outright when the expedited
         * quota is spent. `Constraints.NONE` — the worker checks the network itself.
         *
         * `REPLACE`, deliberately, and never `APPEND_OR_REPLACE`: appending turns
         * the new request into a chained one with prerequisites, and WorkManager
         * rejects an expedited request that has prerequisites with an
         * `IllegalArgumentException` thrown right out of `enqueue` — which is the
         * common path, since every save enqueues. `KEEP` would be worse than it
         * looks too: while a failed run sits in its backoff window, `KEEP` would
         * silently drop "Push now" and the Retry action. `REPLACE` always yields a
         * fresh, immediately schedulable run, and cancelling one mid-flight is
         * safe because the cycle is idempotent — an item is forgotten only after
         * the remote has it, and a re-push of the same sha comes back
         * `AlreadyThere`.
         */
        fun enqueue(context: Context) {
            val request = OneTimeWorkRequestBuilder<PushWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.REPLACE, request)
        }
    }
}
```

- [ ] **Step 9: Extend the container**

In `android/app/src/main/java/de/nereide/ablage/AppContainer.kt`, add to the `AppContainer` interface (after `applicationScope`):
```kotlin
    val notifier: PushNotifier
    val pusher: InboxPusher
    val pushStatus: PushStatusSource
```
and to `DefaultAppContainer` (after `applicationScope`):
```kotlin
    override val notifier: PushNotifier by lazy { PushNotifier(appContext) }

    override val pusher: InboxPusher by lazy { InboxPusher(gitDir) }

    override val pushStatus: PushStatusSource by lazy { WorkManagerPushStatus(appContext) }
```
with the imports:
```kotlin
import de.nereide.ablage.domain.git.InboxPusher
import de.nereide.ablage.work.PushNotifier
import de.nereide.ablage.work.PushStatusSource
import de.nereide.ablage.work.WorkManagerPushStatus
```

- [ ] **Step 10: Register the receiver and what an expedited worker needs from the manifest**

In `android/app/src/main/AndroidManifest.xml`, add the `tools` namespace to the root element:
```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">
```

Add two permissions after the existing `POST_NOTIFICATIONS` line:
```xml
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_DATA_SYNC" />
```
Below API 31 WorkManager runs an expedited request as a foreground service, and it cannot start one without `FOREGROUND_SERVICE`; from API 34 (this app targets 35) the typed permission is required as well.

Inside `<application>` after the `<activity>` element:
```xml
        <receiver
            android:name=".work.RetryReceiver"
            android:exported="false" />

        <!-- WorkManager's own foreground service, given the type API 34 demands
             of a data-sync foreground service. tools:node="merge" edits the
             library's declaration in place instead of duplicating it. -->
        <service
            android:name="androidx.work.impl.foreground.SystemForegroundService"
            android:foregroundServiceType="dataSync"
            tools:node="merge" />
```

- [ ] **Step 11: Run the tests and build**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew assembleDebug :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-de.nereide.ablage.work.*.xml \
  app/build/test-results/testDebugUnitTest/TEST-de.nereide.ablage.domain.git.LocalStoreRecoveryTest.xml
```
Expected: `BUILD SUCCESSFUL`; `NotificationIdsTest` `tests="4"`, `PushStatusTest` `tests="5"`, `PushCycleTest` `tests="8"`, `LocalStoreRecoveryTest` `tests="2"`, all `failures="0" errors="0"`.

- [ ] **Step 12: Commit**

```bash
cd ~/Projects/ablage
git add -A android/app/src android/app/src/main/AndroidManifest.xml
git commit -m "feat(android): grouped notifications, PushWorker, and the push status the UI observes"
```

---

### Task 8: The share overlay

The share target is a dialog over the app the user was in: they never feel they left it. Save finishes when the commit exists on the phone; the network is `PushWorker`'s problem. The content composable knows nothing about being in a dialog — that is what lets the bottom-sheet variant in `docs/future-additions.md` be added later without touching it.

One state beyond the spec's four: `ShareState.Failed`. The spec's error table has a "local repo corrupt" row, and without a failure state the card would spin forever when `writeItem` throws. It is not a refusal — the only refusal is `NothingToStore`.

**Files:**
- Create: `android/app/src/main/java/de/nereide/ablage/ui/share/{ShareIntent,ContentSource,ShareViewModel,ShareScreen,ShareActivity}.kt`
- Modify: `android/app/src/main/AndroidManifest.xml`, `android/app/src/main/res/values/{strings,themes}.xml`
- Test: `android/app/src/test/java/de/nereide/ablage/ui/share/{ShareIntentTest,FakeContentSource,ShareViewModelTest}.kt`

**Interfaces:**
- Consumes: `Item`, `ItemId`, `ItemJson`, `FileNaming` (Task 1); `PendingItems`, `StreamSource` (Task 3); `SettingsRepository` (Task 4); `SyncError`, `syncErrorText` (Task 2); `GitErrors` (Task 2); `PushWorker.enqueue` (Task 7); `appContainer()` (Task 4).
- Produces:
  - `de.nereide.ablage.ui.share.SharedInput(title: String?, text: String?, uris: List<String>)` and `fun parseShare(subject: String?, text: String?, uris: List<String>): SharedInput`.
  - `de.nereide.ablage.ui.share.SharedFile(uri: String, displayName: String?, mime: String?, size: Long)`.
  - `de.nereide.ablage.ui.share.ContentSource` — `fun describe(uri: String): SharedFile`, `fun open(uri: String): InputStream`, `fun thumbnail(uri: String, maxPixels: Int): android.graphics.Bitmap?` (default `null`); `ResolverContentSource(context: Context)`.
  - `de.nereide.ablage.ui.share.SharePreview(title: String?, text: String?, url: String?, files: List<SharedFile>, thumbnail: android.graphics.Bitmap? = null)`.
  - `de.nereide.ablage.ui.share.ShareState` — `Editing(preview, comment, totalBytes, overThreshold)`, `Saving`, `Saved`, `NothingToStore`, `Failed(error: SyncError)`.
  - `de.nereide.ablage.ui.share.ShareViewModel(input, content, settings, openPending, onSaved, clock, random, io)` with `val state: StateFlow<ShareState>`, `fun onCommentChange(text: String)`, `fun save()`.
  - `@Composable fun ShareContent(state: ShareState, onComment: (String) -> Unit, onSave: () -> Unit, onCancel: () -> Unit)` and `@Composable fun ShareDialog(...)`.

- [ ] **Step 1: Write the failing tests**

```kotlin
// android/app/src/test/java/de/nereide/ablage/ui/share/ShareIntentTest.kt
package de.nereide.ablage.ui.share

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareIntentTest {

    @Test
    fun `a shared link keeps subject and text apart`() {
        val input = parseShare(subject = "A title", text = "https://example.org/a", uris = emptyList())
        assertEquals("A title", input.title)
        assertEquals("https://example.org/a", input.text)
        assertTrue(input.hasSomething)
    }

    @Test
    fun `blank extras are absent, not empty strings`() {
        val input = parseShare(subject = "   ", text = "", uris = emptyList())
        assertNull(input.title)
        assertNull(input.text)
        assertFalse(input.hasSomething)
    }

    @Test
    fun `files alone are enough`() {
        val input = parseShare(subject = null, text = null, uris = listOf("content://media/1234"))
        assertTrue(input.hasSomething)
        assertEquals(listOf("content://media/1234"), input.uris)
    }

    @Test
    fun `a title alone is not content — the contract refuses it`() {
        assertFalse(parseShare(subject = "only a title", text = null, uris = emptyList()).hasSomething)
    }
}
```

```kotlin
// android/app/src/test/java/de/nereide/ablage/ui/share/FakeContentSource.kt
package de.nereide.ablage.ui.share

import java.io.ByteArrayInputStream
import java.io.InputStream

/** Describes and opens fixed in-memory content, with no ContentResolver in sight. */
class FakeContentSource(private val files: Map<String, Triple<String?, String?, ByteArray>>) : ContentSource {

    val opened = mutableListOf<String>()

    override fun describe(uri: String): SharedFile {
        val (name, mime, bytes) = requireNotNull(files[uri]) { "no such fake uri: $uri" }
        return SharedFile(uri = uri, displayName = name, mime = mime, size = bytes.size.toLong())
    }

    override fun open(uri: String): InputStream {
        opened += uri
        return ByteArrayInputStream(files.getValue(uri).third)
    }
}
```

```kotlin
// android/app/src/test/java/de/nereide/ablage/ui/share/ShareViewModelTest.kt
package de.nereide.ablage.ui.share

import de.nereide.ablage.data.FakeDataStore
import de.nereide.ablage.data.SettingsRepository
import de.nereide.ablage.domain.item.Item
import de.nereide.ablage.domain.item.ItemId
import de.nereide.ablage.domain.item.ItemJson
import de.nereide.ablage.work.FakePendingItems
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class ShareViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val settings = SettingsRepository(FakeDataStore())
    private val pending = FakePendingItems()
    private var saved = 0

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(
        input: SharedInput,
        content: ContentSource = FakeContentSource(emptyMap()),
    ) = ShareViewModel(
        input = input,
        content = content,
        settings = settings,
        openPending = { pending },
        onSaved = { saved++ },
        clock = { Instant.parse("2026-08-22T08:15:00Z") },
        random = Random(0x1a2b),
        io = dispatcher,
    )

    @Test
    fun `a share with nothing to store is refused`() = runTest(dispatcher) {
        val model = viewModel(parseShare(subject = "only a title", text = null, uris = emptyList()))
        assertEquals(ShareState.NothingToStore, model.state.value)
    }

    @Test
    fun `a shared link is previewed with its derived url and no files`() = runTest(dispatcher) {
        val model = viewModel(parseShare(null, "look at https://example.org/a please", emptyList()))
        val editing = model.state.value as ShareState.Editing
        assertEquals("https://example.org/a", editing.preview.url)
        assertTrue(editing.preview.files.isEmpty())
        assertEquals(0L, editing.totalBytes)
        assertFalse(editing.overThreshold)
    }

    @Test
    fun `the total size is shown and the threshold only warns`() = runTest(dispatcher) {
        settings.setSizeWarnBytes(4)
        val content = FakeContentSource(
            mapOf("content://1" to Triple("a.txt", "text/plain", "hello".toByteArray()))
        )
        val model = viewModel(parseShare(null, null, listOf("content://1")), content)
        val editing = model.state.value as ShareState.Editing
        assertEquals(5L, editing.totalBytes)
        assertTrue("over the threshold", editing.overThreshold)
    }

    @Test
    fun `saving writes item json and the files, then reports Saved and enqueues the push`() =
        runTest(dispatcher) {
            val content = FakeContentSource(
                mapOf(
                    "content://1" to Triple("IMG_2041.jpg", "image/jpeg", "one".toByteArray()),
                    "content://2" to Triple(null, "image/png", "two".toByteArray()),
                )
            )
            val model = viewModel(
                parseShare("Holiday", "some text", listOf("content://1", "content://2")),
                content,
            )
            model.onCommentChange("  for the trip note  ")
            model.save()

            assertEquals(ShareState.Saved, model.state.value)
            assertEquals(1, saved)

            val id = pending.pendingIds().single()
            assertEquals("20260822T081500Z", id.substring(0, 16))
            assertEquals(
                "ablage: $id for the trip note",
                pending.subject(id),
            )
            assertEquals(
                listOf("files/01-IMG_2041.jpg", "files/02-file.png", "item.json"),
                pending.writtenPaths(id).sorted(),
            )
            assertEquals(
                ItemJson.render(
                    Item.create(
                        id = requireNotNull(ItemId.parse(id)),
                        source = "ablage-android",
                        title = "Holiday",
                        url = null,
                        text = "some text",
                        comment = "for the trip note",
                    )
                ),
                pending.writtenText(id, "item.json"),
            )
            assertEquals(listOf("content://1", "content://2"), content.opened)
        }

    @Test
    fun `an empty comment is null, not an empty string`() = runTest(dispatcher) {
        val model = viewModel(parseShare(null, "just text", emptyList()))
        model.onCommentChange("   ")
        model.save()
        val id = pending.pendingIds().single()
        assertTrue(pending.writtenText(id, "item.json").contains("\"comment\": null"))
    }

    @Test
    fun `a failing write leaves a failure the card can show, not a spinner`() = runTest(dispatcher) {
        val model = ShareViewModel(
            input = parseShare(null, "just text", emptyList()),
            content = FakeContentSource(emptyMap()),
            settings = settings,
            openPending = { error("Invalid object id") },
            onSaved = { saved++ },
            clock = { Instant.parse("2026-08-22T08:15:00Z") },
            random = Random(1),
            io = dispatcher,
        )
        model.save()
        assertTrue("got ${model.state.value}", model.state.value is ShareState.Failed)
        assertEquals(0, saved)
    }
}
```

- [ ] **Step 2: Let the fake remember what was written**

`ShareViewModelTest` needs to read back the bytes. Add to `android/app/src/test/java/de/nereide/ablage/work/FakePendingItems.kt`:

```kotlin
    private val written = mutableMapOf<String, Map<String, ByteArray>>()

    /** The relative paths written for [id]. */
    fun writtenPaths(id: String): List<String> = written[id]?.keys?.toList().orEmpty()

    /** The bytes written for one relative path, as text. */
    fun writtenText(id: String, path: String): String =
        String(requireNotNull(written[id]?.get(path)) { "nothing written at $id/$path" })
```
and record them in `writeItem`, replacing its body:
```kotlin
    override fun writeItem(id: String, files: Map<String, StreamSource>, message: String): String {
        written[id] = files.mapValues { (_, source) -> source.open().use { it.readBytes() } }
        items[id] = message
        return "0".repeat(40)
    }
```

- [ ] **Step 3: Run the tests and watch them fail**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -20
```
Expected: compilation failure — `Unresolved reference: parseShare`, `ShareViewModel`, `ContentSource`.

- [ ] **Step 4: Write the intent parsing**

```kotlin
// android/app/src/main/java/de/nereide/ablage/ui/share/ShareIntent.kt
package de.nereide.ablage.ui.share

/**
 * What arrived in the share intent, already reduced to plain data so it can be
 * tested without an `Intent`.
 *
 * The field names follow the W3C Web Share Target vocabulary, which is also the
 * contract's: `EXTRA_SUBJECT` is the title, `EXTRA_TEXT` is the text,
 * `EXTRA_STREAM` becomes `files/`.
 */
data class SharedInput(
    val title: String?,
    val text: String?,
    val uris: List<String>,
) {
    /**
     * A title alone is not content — the contract says so, and this is the one
     * thing the overlay refuses.
     */
    val hasSomething: Boolean get() = text != null || uris.isNotEmpty()
}

fun parseShare(subject: String?, text: String?, uris: List<String>): SharedInput = SharedInput(
    title = subject?.trim()?.takeIf { it.isNotEmpty() },
    text = text?.takeIf { it.isNotBlank() },
    uris = uris,
)
```

- [ ] **Step 5: Write the content source**

```kotlin
// android/app/src/main/java/de/nereide/ablage/ui/share/ContentSource.kt
package de.nereide.ablage.ui.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream

/** One shared file as the provider describes it. Uris stay strings so this is testable. */
data class SharedFile(
    val uri: String,
    val displayName: String?,
    val mime: String?,
    val size: Long,
)

/**
 * Reads shared content. An interface because everything above it — the whole
 * `ShareViewModel` — is then testable without a `ContentResolver`.
 */
interface ContentSource {
    fun describe(uri: String): SharedFile
    fun open(uri: String): InputStream

    /**
     * A down-sampled bitmap for the card's preview, or null when this uri is not
     * an image or cannot be decoded. Never the full-resolution image: a 12 MP
     * photo decoded whole is ~48 MB of heap for a 160 dp preview.
     *
     * @param maxPixels the longest edge the caller wants, in pixels
     *
     * The default is `null` so the JVM fakes stay Android-free — the whole point
     * of this interface is that `ShareViewModel` is testable without a
     * `ContentResolver`, and there is no `BitmapFactory` in a unit test.
     */
    fun thumbnail(uri: String, maxPixels: Int): Bitmap? = null
}

/**
 * The real one.
 *
 * When a provider will not say how large a file is, it is spooled into the cache
 * directory: JGit's object inserter needs the length up front, and a wrong length
 * writes a corrupt blob. Spooling is the exception, not the path a photo takes.
 */
class ResolverContentSource(context: Context) : ContentSource {

    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val spooled = mutableMapOf<String, File>()

    override fun describe(uri: String): SharedFile {
        val parsed = Uri.parse(uri)
        var displayName: String? = null
        var size: Long = -1
        resolver.query(parsed, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameColumn >= 0 && !cursor.isNull(nameColumn)) displayName = cursor.getString(nameColumn)
                    if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn)
                }
            }
        if (size < 0) size = spool(uri, parsed).length()
        return SharedFile(uri = uri, displayName = displayName, mime = resolver.getType(parsed), size = size)
    }

    override fun open(uri: String): InputStream =
        spooled[uri]?.inputStream()
            ?: requireNotNull(resolver.openInputStream(Uri.parse(uri))) { "cannot read $uri" }

    /**
     * Two passes: `inJustDecodeBounds` to learn the size without allocating, then
     * a decode with the power-of-two `inSampleSize` that brings the longest edge
     * under [maxPixels]. The stream is reopened for the second pass because a
     * content-provider stream is one-shot.
     *
     * A broken or unsupported image returns null. A preview must never be the
     * reason a share cannot be saved.
     */
    override fun thumbnail(uri: String, maxPixels: Int): Bitmap? {
        val parsed = Uri.parse(uri)
        if (resolver.getType(parsed)?.startsWith("image/") != true) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
            val longestEdge = maxOf(bounds.outWidth, bounds.outHeight)
            if (longestEdge <= 0) return null
            var sample = 1
            while (longestEdge / sample > maxPixels) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            open(uri).use { BitmapFactory.decodeStream(it, null, options) }
        } catch (e: Exception) {
            null
        }
    }

    private fun spool(uri: String, parsed: Uri): File {
        val target = File.createTempFile("share", null, appContext.cacheDir)
        requireNotNull(resolver.openInputStream(parsed)) { "cannot read $uri" }.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        spooled[uri] = target
        return target
    }
}
```

- [ ] **Step 6: Write the view model**

```kotlin
// android/app/src/main/java/de/nereide/ablage/ui/share/ShareViewModel.kt
package de.nereide.ablage.ui.share

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.nereide.ablage.data.SettingsRepository
import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.git.GitErrors
import de.nereide.ablage.domain.git.PendingItems
import de.nereide.ablage.domain.git.StreamSource
import de.nereide.ablage.domain.item.FileNaming
import de.nereide.ablage.domain.item.Item
import de.nereide.ablage.domain.item.ItemId
import de.nereide.ablage.domain.item.ItemJson
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import kotlin.random.Random

/** What the share card is showing. */
sealed interface ShareState {
    data class Editing(
        val preview: SharePreview,
        val comment: String,
        val totalBytes: Long,
        val overThreshold: Boolean,
    ) : ShareState

    data object Saving : ShareState
    data object Saved : ShareState

    /** No text, no url, no files. The only refusal there is. */
    data object NothingToStore : ShareState

    /** The write itself failed — a corrupt or unreadable local store. */
    data class Failed(val error: SyncError) : ShareState
}

/**
 * What the card shows above the comment field: a thumbnail for images, the link
 * for a url, the text for text, and for several files a count and their names.
 *
 * [thumbnail] is the first `image/*` file, already decoded and sampled down on
 * the IO dispatcher — the composable only draws it.
 */
data class SharePreview(
    val title: String?,
    val text: String?,
    val url: String?,
    val files: List<SharedFile>,
    val thumbnail: Bitmap? = null,
)

/**
 * Turns a share into a local commit. No network on this path at all: saving
 * finishes when the objects are in the bare repository, and delivery is the
 * worker's problem.
 */
class ShareViewModel(
    private val input: SharedInput,
    private val content: ContentSource,
    private val settings: SettingsRepository,
    private val openPending: () -> PendingItems,
    private val onSaved: () -> Unit,
    private val clock: () -> Instant = Instant::now,
    private val random: Random = Random.Default,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _state = MutableStateFlow<ShareState>(ShareState.Saving)
    val state: StateFlow<ShareState> = _state.asStateFlow()

    init {
        viewModelScope.launch { describe() }
    }

    fun onCommentChange(text: String) {
        val editing = _state.value as? ShareState.Editing ?: return
        _state.value = editing.copy(comment = text)
    }

    fun save() {
        val editing = _state.value as? ShareState.Editing ?: return
        _state.value = ShareState.Saving
        viewModelScope.launch {
            try {
                withContext(io) { write(editing) }
                _state.value = ShareState.Saved
                onSaved()
            } catch (e: Exception) {
                _state.value = ShareState.Failed(GitErrors.fromException(e))
            }
        }
    }

    private suspend fun describe() {
        if (!input.hasSomething) {
            _state.value = ShareState.NothingToStore
            return
        }
        val files = withContext(io) { input.uris.map(content::describe) }
        // Decoding is IO plus a big allocation; neither belongs on the main
        // thread, and the card renders text-only until it arrives.
        val thumbnail = withContext(io) {
            files.firstOrNull { it.mime?.startsWith("image/") == true }
                ?.let { content.thumbnail(it.uri, THUMBNAIL_MAX_PIXELS) }
        }
        val total = files.sumOf { it.size }
        _state.value = ShareState.Editing(
            preview = SharePreview(
                title = input.title,
                text = input.text,
                url = Item.firstUrl(input.text),
                files = files,
                thumbnail = thumbnail,
            ),
            comment = "",
            totalBytes = total,
            overThreshold = total > settings.current().sizeWarnBytes,
        )
    }

    private fun write(editing: ShareState.Editing) {
        val id = ItemId.generate(clock(), random)
        val files = editing.preview.files
        val names = files.mapIndexed { index, file ->
            FileNaming.fileName(index + 1, files.size, file.displayName, file.mime)
        }
        val item = Item.create(
            id = id,
            source = "ablage-android",
            title = editing.preview.title,
            url = null,
            text = editing.preview.text,
            comment = editing.comment.trim().takeIf { it.isNotEmpty() },
        )
        val json = ItemJson.render(item).toByteArray()
        val payload = buildMap {
            put("item.json", StreamSource(json.size.toLong()) { json.inputStream() })
            names.forEachIndexed { index, name ->
                val file = files[index]
                put("files/$name", StreamSource(file.size) { content.open(file.uri) })
            }
        }
        openPending().use { pending ->
            pending.writeItem(id.value, payload, item.commitSubject(names.firstOrNull()))
        }
    }

    private companion object {
        /** Longest edge of the preview bitmap; the card is never wider than this. */
        const val THUMBNAIL_MAX_PIXELS = 512
    }
}
```

- [ ] **Step 7: Run the tests and watch them pass**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-de.nereide.ablage.ui.share.*.xml
```
Expected: `ShareIntentTest` `tests="4"` and `ShareViewModelTest` `tests="6"`, both `failures="0" errors="0"`.

- [ ] **Step 8: Add the share strings and the dialog theme**

Append inside `<resources>` in `android/app/src/main/res/values/strings.xml`:
```xml
    <string name="share_title">Save to Ablage</string>
    <string name="share_comment_label">Comment (optional)</string>
    <string name="share_save">Save</string>
    <string name="share_cancel">Cancel</string>
    <string name="share_close">Close</string>
    <string name="share_saving">Saving…</string>
    <string name="share_nothing_to_store">There is nothing to store in this share.</string>
    <string name="share_total_size">Total size: %1$s</string>
    <string name="share_size_warning">This is larger than your warning threshold. Saving is still fine.</string>
    <string name="share_thumbnail_description">Preview of the shared image</string>
    <plurals name="share_file_count">
        <item quantity="one">%d file</item>
        <item quantity="other">%d files</item>
    </plurals>
```

Append inside `<resources>` in `android/app/src/main/res/values/themes.xml`:
```xml
    <!-- Floating and translucent so the app the user shared from stays visible
         and dimmed behind the card. -->
    <style name="Theme.Ablage.Dialog" parent="Theme.Material3.DayNight.Dialog">
        <item name="android:windowIsFloating">true</item>
        <item name="android:windowIsTranslucent">true</item>
        <item name="android:backgroundDimEnabled">true</item>
        <item name="android:windowBackground">@android:color/transparent</item>
        <item name="android:windowContentOverlay">@null</item>
        <item name="android:windowNoTitle">true</item>
    </style>
```

- [ ] **Step 9: Write the screen**

```kotlin
// android/app/src/main/java/de/nereide/ablage/ui/share/ShareScreen.kt
package de.nereide.ablage.ui.share

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.nereide.ablage.R
import de.nereide.ablage.ui.common.syncErrorText

/**
 * The container. Everything the user sees is in [ShareContent], which knows
 * nothing about being in a dialog — see `docs/future-additions.md` for the bottom
 * sheet that will reuse it.
 */
@Composable
fun ShareDialog(
    state: ShareState,
    onComment: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    Card(Modifier.fillMaxWidth().padding(16.dp)) {
        ShareContent(state, onComment, onSave, onCancel)
    }
}

@Composable
fun ShareContent(
    state: ShareState,
    onComment: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.share_title), style = MaterialTheme.typography.titleMedium)

        when (state) {
            is ShareState.Editing -> Editing(state, onComment, onSave, onCancel)

            ShareState.Saving, ShareState.Saved -> {
                Text(stringResource(R.string.share_saving))
                CircularProgressIndicator()
            }

            ShareState.NothingToStore -> {
                Text(stringResource(R.string.share_nothing_to_store))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = onCancel) { Text(stringResource(R.string.share_close)) }
                }
            }

            is ShareState.Failed -> {
                Text(syncErrorText(state.error))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(onClick = onCancel) { Text(stringResource(R.string.share_close)) }
                }
            }
        }
    }
}

@Composable
private fun Editing(
    state: ShareState.Editing,
    onComment: (String) -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    val preview = state.preview
    // Thumbnail for images, the link for a url, the text for text, and for
    // several files a count and their names — the spec's preview row, in order.
    preview.thumbnail?.let { bitmap ->
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = stringResource(R.string.share_thumbnail_description),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().height(160.dp),
        )
    }
    preview.url?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    if (preview.url == null) {
        preview.text?.let { Text(it, maxLines = 4, overflow = TextOverflow.Ellipsis) }
    }
    if (preview.files.isNotEmpty()) {
        Text(pluralStringResource(R.plurals.share_file_count, preview.files.size, preview.files.size))
        Text(
            preview.files.joinToString(", ") { it.displayName ?: it.mime.orEmpty() },
            style = MaterialTheme.typography.bodySmall,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }

    OutlinedTextField(
        value = state.comment,
        onValueChange = onComment,
        label = { Text(stringResource(R.string.share_comment_label)) },
        modifier = Modifier.fillMaxWidth(),
    )

    Text(stringResource(R.string.share_total_size, android.text.format.Formatter.formatShortFileSize(
        androidx.compose.ui.platform.LocalContext.current, state.totalBytes)))
    if (state.overThreshold) {
        Text(
            stringResource(R.string.share_size_warning),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = onCancel) { Text(stringResource(R.string.share_cancel)) }
        // Enabled above the threshold too: the warning informs, it does not veto.
        Button(onClick = onSave) { Text(stringResource(R.string.share_save)) }
    }
}
```

- [ ] **Step 10: Write the activity**

```kotlin
// android/app/src/main/java/de/nereide/ablage/ui/share/ShareActivity.kt
package de.nereide.ablage.ui.share

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import de.nereide.ablage.ui.common.appContainer
import de.nereide.ablage.work.PushWorker

/**
 * The share target. Dialog-themed, so the app the user was in stays visible
 * behind it.
 *
 * The activity finishes only after the save has completed: the URI read
 * permissions granted with the intent die with it, and the objects must be in the
 * repository before then.
 */
class ShareActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uris: List<Uri> = when (intent.action) {
            Intent.ACTION_SEND ->
                listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
            Intent.ACTION_SEND_MULTIPLE ->
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
            else -> emptyList()
        }
        val input = parseShare(
            subject = intent.getStringExtra(Intent.EXTRA_SUBJECT),
            text = intent.getStringExtra(Intent.EXTRA_TEXT),
            uris = uris.map(Uri::toString),
        )

        val factory = viewModelFactory {
            initializer {
                val container = appContainer()
                ShareViewModel(
                    input = input,
                    content = ResolverContentSource(applicationContext),
                    settings = container.settings,
                    openPending = container::openPendingItems,
                    onSaved = { PushWorker.enqueue(applicationContext) },
                )
            }
        }
        val model = ViewModelProvider(this, factory)[ShareViewModel::class.java]

        setContent {
            MaterialTheme {
                val state by model.state.collectAsState()
                // A side effect, not a call from composition: finishing while
                // composing would run before the frame the state belongs to.
                LaunchedEffect(state) { if (state is ShareState.Saved) finish() }
                ShareDialog(
                    state = state,
                    onComment = model::onCommentChange,
                    onSave = model::save,
                    onCancel = ::finish,
                )
            }
        }
    }
}
```

- [ ] **Step 11: Register the share target**

In `android/app/src/main/AndroidManifest.xml`, inside `<application>`, after the launcher activity:
```xml
        <activity
            android:name=".ui.share.ShareActivity"
            android:exported="true"
            android:excludeFromRecents="true"
            android:theme="@style/Theme.Ablage.Dialog">
            <intent-filter>
                <action android:name="android.intent.action.SEND" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:mimeType="*/*" />
            </intent-filter>
            <intent-filter>
                <action android:name="android.intent.action.SEND_MULTIPLE" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:mimeType="*/*" />
            </intent-filter>
        </activity>
```

- [ ] **Step 12: Build, test, and install**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew assembleDebug :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-*.xml
```
Expected: `BUILD SUCCESSFUL` and `failures="0" errors="0"` on every line.

- [ ] **Step 13: Commit**

```bash
cd ~/Projects/ablage
git add android/app/src/main/java/de/nereide/ablage/ui/share \
        android/app/src/test/java/de/nereide/ablage/ui/share \
        android/app/src/test/java/de/nereide/ablage/work/FakePendingItems.kt \
        android/app/src/main/AndroidManifest.xml android/app/src/main/res/values
git commit -m "feat(android): the share overlay — dialog card, streaming save, push enqueued"
```

---

### Task 9: The Setup screen, the queue status card, and the end of the spike UI

The launcher screen. Its first element is the queue card, because trust comes from the count, not from notifications: the user must be able to open the app and see at a glance that nothing is lost. This task also deletes the last of the spike — its UI, its `SharedPreferences`, and its strings.

`KeySetupLinks` is copied from `~/Projects/strohhalm/app/src/main/java/de/nereide/strohhalm/domain/KeySetupLinks.kt` and extended: any host that is not a known forge gets the generic Forgejo/Gitea key page, which is the same path on every instance.

**Files:**
- Create: `android/app/src/main/java/de/nereide/ablage/domain/KeySetupLinks.kt`, `android/app/src/main/java/de/nereide/ablage/ui/setup/{SetupViewModel,SetupScreen}.kt`
- Modify: `android/app/src/main/java/de/nereide/ablage/ui/setup/MainActivity.kt` (replaced in full), `android/app/src/main/java/de/nereide/ablage/AppContainer.kt`, `android/app/src/main/res/values/strings.xml`
- Test: `android/app/src/test/java/de/nereide/ablage/domain/KeySetupLinksTest.kt`, `android/app/src/test/java/de/nereide/ablage/ui/setup/{FakeSshKeyStore,SetupViewModelTest}.kt`

**Interfaces:**
- Consumes: `SettingsRepository` — including `current()`, `setHostKeyChanged(true)` when Verify finds a mismatch and `setHostKeyChanged(false)` when it finds the pinned key again — and `Settings`, including `Settings.hostKeyChanged` (Task 4); `PendingItems` (Task 3); `PushRunState`, `PushStatusSource`, `PushWorker.enqueue`, `PushNotifier.EXTRA_RETRUST_HOST_KEY` (Task 7); `RemoteProbe(gitDir, keys)` with its `suspend fun probe`, and `ProbeResult` (Task 5); `SshKeyStore` (in the tree); `SyncError` with its `notConfigured()` and `hostKeyChanged()` factories, and `syncErrorText` (Task 2). `ui/` never calls the `SyncError` constructor; its tests do.
- Produces:
  - `de.nereide.ablage.domain.KeySetupLinks.forRemoteUrl(url: String): String?` and `KeySetupLinks.hostOf(url: String): String?`.
  - `de.nereide.ablage.ui.setup.Verification` — `Unverified`, `Verified(at: Long)`, `HostKeyChanged`.
  - `de.nereide.ablage.ui.setup.SetupState` (fields below) with `val canPushNow: Boolean`.
  - `de.nereide.ablage.ui.setup.SetupViewModel(settings, keys, openPending, pushStatus, probe, requestPush, io)` with `val state: StateFlow<SetupState>`, `fun onRemoteUrlChange(String)`, `fun onSizeWarnMbChange(Int)`, `fun refresh()`, `fun verify()`, `fun confirmHostKey()`, `fun dismissHostKey()`, `fun retrustHostKey()`, `fun pushNow()`, `fun dismissLoss()`. `verify()` and `retrustHostKey()` read the remote and the pin from `settings.current()`, never from `_state`: `MainActivity.handleIntent` calls `retrustHostKey()` from `onCreate`, in the same tick as the constructor, while the settings collector is still suspended on DataStore's first disk read and `_state.remoteUrl` is still `""`.
  - `AppContainer.probe: RemoteProbe`.
  - `SetupViewModelTest.GatedDataStore` (test harness) — a `DataStore<Preferences>` whose first emission is withheld until `release()`, standing in for the real one's first disk read.

- [ ] **Step 1: Write the failing tests**

```kotlin
// android/app/src/test/java/de/nereide/ablage/domain/KeySetupLinksTest.kt
package de.nereide.ablage.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KeySetupLinksTest {

    @Test
    fun `the host comes out of an ssh url, with or without a port`() {
        assertEquals("code.nereide.de", KeySetupLinks.hostOf("ssh://git@code.nereide.de/u/r.git"))
        assertEquals("code.nereide.de", KeySetupLinks.hostOf("ssh://git@code.nereide.de:2222/u/r.git"))
    }

    @Test
    fun `scp-style remotes are understood too`() {
        assertEquals("github.com", KeySetupLinks.hostOf("git@github.com:user/repo.git"))
    }

    @Test
    fun `nonsense has no host`() {
        assertNull(KeySetupLinks.hostOf("   "))
        assertNull(KeySetupLinks.hostOf("not a url"))
    }

    @Test
    fun `known forges get their own page`() {
        assertEquals("https://github.com/settings/keys", KeySetupLinks.forRemoteUrl("git@github.com:u/r.git"))
        assertEquals(
            "https://codeberg.org/user/settings/keys",
            KeySetupLinks.forRemoteUrl("ssh://git@codeberg.org/u/r.git"),
        )
    }

    @Test
    fun `anything else gets the generic Forgejo path, which is right on every instance`() {
        assertEquals(
            "https://code.nereide.de/user/settings/keys",
            KeySetupLinks.forRemoteUrl("ssh://git@code.nereide.de:2222/u/r.git"),
        )
        assertNull(KeySetupLinks.forRemoteUrl(""))
    }
}
```

```kotlin
// android/app/src/test/java/de/nereide/ablage/ui/setup/FakeSshKeyStore.kt
package de.nereide.ablage.ui.setup

import de.nereide.ablage.domain.ssh.SshKeyStore
import java.security.KeyPair
import java.security.KeyPairGenerator

/** An RSA pair stands in for the app's Ed25519 one; nothing here signs anything. */
class FakeSshKeyStore(private val line: String = "ssh-ed25519 AAAAfake ablage@test") : SshKeyStore {

    private val pair: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    override fun hasKey(): Boolean = true
    override suspend fun keyPair(): KeyPair = pair
    override suspend fun publicKeyLine(): String = line
    override suspend fun regenerate(): KeyPair = pair
}
```

```kotlin
// android/app/src/test/java/de/nereide/ablage/ui/setup/SetupViewModelTest.kt
package de.nereide.ablage.ui.setup

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import de.nereide.ablage.data.FakeDataStore
import de.nereide.ablage.data.SettingsRepository
import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.git.ProbeResult
import de.nereide.ablage.work.FakePendingItems
import de.nereide.ablage.work.PushRunState
import de.nereide.ablage.work.PushStatusSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SetupViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val settings = SettingsRepository(FakeDataStore())
    private val pending = FakePendingItems(mapOf("20260822T080000Z-0001" to "ablage: one"))
    private val runState = MutableStateFlow<PushRunState>(PushRunState.Idle)
    private val status = object : PushStatusSource {
        override val state = runState
    }
    private var probeResult: ProbeResult = ProbeResult.FirstUse("SHA256:abc")
    private val probedWith = mutableListOf<Pair<String, String?>>()
    private var pushRequests = 0

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(settings: SettingsRepository = this.settings) = SetupViewModel(
        settings = settings,
        keys = FakeSshKeyStore(),
        openPending = { pending },
        pushStatus = status,
        probe = { url, pinned -> probedWith += url to pinned; probeResult },
        requestPush = { pushRequests++ },
        io = dispatcher,
    )

    @Test
    fun `the card shows the queue, the key and the default threshold`() = runTest(dispatcher) {
        val model = viewModel()
        val state = model.state.value
        assertEquals(1, state.pendingCount)
        assertEquals("ssh-ed25519 AAAAfake ablage@test", state.publicKey)
        assertEquals(25L * 1024 * 1024, state.sizeWarnBytes)
        assertEquals(SyncErrorCode.NOT_CONFIGURED, state.blocked?.code)
    }

    @Test
    fun `the count follows the queue when the screen is resumed`() = runTest(dispatcher) {
        val model = viewModel()
        pending.forget("20260822T080000Z-0001")
        assertEquals("stale until refreshed", 1, model.state.value.pendingCount)

        model.refresh()

        assertEquals(0, model.state.value.pendingCount)
    }

    @Test
    fun `Push now is offered only when there is something to push and nothing running`() =
        runTest(dispatcher) {
            val model = viewModel()
            assertTrue(model.state.value.canPushNow)

            runState.value = PushRunState.Pushing("20260822T080000Z-0001")
            assertFalse(model.state.value.canPushNow)
            assertEquals(PushRunState.Pushing("20260822T080000Z-0001"), model.state.value.pushState)

            runState.value = PushRunState.Idle
            model.pushNow()
            assertEquals(1, pushRequests)
        }

    @Test
    fun `an empty queue offers nothing to push`() = runTest(dispatcher) {
        pending.forget("20260822T080000Z-0001")
        val model = viewModel()
        assertEquals(0, model.state.value.pendingCount)
        assertFalse(model.state.value.canPushNow)
    }

    @Test
    fun `verifying an unknown host asks the user to confirm the fingerprint`() = runTest(dispatcher) {
        val model = viewModel()
        model.onRemoteUrlChange("ssh://git@code.nereide.de/u/r.git")

        model.verify()

        assertEquals(listOf("ssh://git@code.nereide.de/u/r.git" to null), probedWith)
        assertEquals("SHA256:abc", model.state.value.confirmFingerprint)
        assertNull("nothing is pinned until the user says so", settings.current().pinnedHostKey)
    }

    @Test
    fun `confirming pins the key and records the verification`() = runTest(dispatcher) {
        val model = viewModel()
        model.onRemoteUrlChange("ssh://git@code.nereide.de/u/r.git")
        model.verify()

        model.confirmHostKey()

        assertEquals("SHA256:abc", settings.current().pinnedHostKey)
        assertTrue(model.state.value.verification is Verification.Verified)
        assertNull(model.state.value.confirmFingerprint)
        assertNull("nothing blocks pushing now", model.state.value.blocked)
    }

    @Test
    fun `dismissing the dialog pins nothing`() = runTest(dispatcher) {
        val model = viewModel()
        model.onRemoteUrlChange("ssh://git@code.nereide.de/u/r.git")
        model.verify()

        model.dismissHostKey()

        assertNull(settings.current().pinnedHostKey)
        assertNull(model.state.value.confirmFingerprint)
    }

    @Test
    fun `a changed host key is reported as such and blocks pushing`() = runTest(dispatcher) {
        settings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
        settings.pinHostKey("SHA256:old")
        probeResult = ProbeResult.Failed(
            de.nereide.ablage.domain.SyncError(SyncErrorCode.HOST_KEY_MISMATCH, "expected SHA256:old, got SHA256:new"),
            "SHA256:new",
        )
        val model = viewModel()

        model.verify()

        assertEquals(Verification.HostKeyChanged, model.state.value.verification)
        assertEquals(SyncErrorCode.HOST_KEY_MISMATCH, model.state.value.blocked?.code)
        assertTrue("the block must outlive this screen", settings.current().hostKeyChanged)
    }

    @Test
    fun `a host key change found by a background push is on the card before any Verify`() =
        runTest(dispatcher) {
            settings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
            settings.pinHostKey("SHA256:old")
            settings.setHostKeyChanged(true)

            val model = viewModel()

            assertEquals(Verification.HostKeyChanged, model.state.value.verification)
            assertEquals(SyncErrorCode.HOST_KEY_MISMATCH, model.state.value.blocked?.code)
            assertTrue("nothing was probed; this came out of settings", probedWith.isEmpty())
        }

    @Test
    fun `re-trusting drops the old key and probes again for confirmation`() = runTest(dispatcher) {
        settings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
        settings.pinHostKey("SHA256:old")
        val model = viewModel()
        probeResult = ProbeResult.FirstUse("SHA256:new")

        settings.setHostKeyChanged(true)

        model.retrustHostKey()

        assertEquals(listOf("ssh://git@code.nereide.de/u/r.git" to null), probedWith)
        assertEquals("SHA256:new", model.state.value.confirmFingerprint)
        assertFalse("dropping the pin ends the block", settings.current().hostKeyChanged)
        model.confirmHostKey()
        assertEquals("SHA256:new", settings.current().pinnedHostKey)
        assertNull("nothing blocks pushing now", model.state.value.blocked)
    }

    @Test
    fun `verifying a remote that presents the pinned key again lifts the block`() = runTest(dispatcher) {
        settings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
        settings.pinHostKey("SHA256:abc")
        settings.setHostKeyChanged(true)
        probeResult = ProbeResult.Trusted("SHA256:abc")
        val model = viewModel()
        assertEquals(Verification.HostKeyChanged, model.state.value.verification)

        model.verify()

        assertFalse(
            "a probe that succeeded against the pinned key disproves the block",
            settings.current().hostKeyChanged,
        )
        assertTrue(model.state.value.verification is Verification.Verified)
        assertNull("the queue card must stop saying blocked", model.state.value.blocked)
    }

    @Test
    fun `re-trusting works before the settings collector has emitted anything`() = runTest(dispatcher) {
        val gated = GatedDataStore()
        val gatedSettings = SettingsRepository(gated)
        gatedSettings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
        gatedSettings.pinHostKey("SHA256:old")
        gatedSettings.setHostKeyChanged(true)
        probeResult = ProbeResult.FirstUse("SHA256:new")

        // Constructed and asked to re-trust in the same tick, exactly as
        // MainActivity.handleIntent does out of onCreate: the collector has started
        // but the first read has not landed, so `_state.remoteUrl` is still empty.
        val model = viewModel(gatedSettings)
        assertEquals("", model.state.value.remoteUrl)

        model.retrustHostKey()
        gated.release()
        advanceUntilIdle()

        assertEquals(listOf("ssh://git@code.nereide.de/u/r.git" to null), probedWith)
        assertEquals("SHA256:new", model.state.value.confirmFingerprint)
        assertNull("the old pin is gone", gatedSettings.current().pinnedHostKey)
        assertFalse("dropping the pin ends the block", gatedSettings.current().hostKeyChanged)
    }

    @Test
    fun `a verified remote reports the failure text when the probe fails for another reason`() =
        runTest(dispatcher) {
            settings.setRemoteUrl("ssh://git@code.nereide.de/u/r.git")
            settings.pinHostKey("SHA256:abc")
            probeResult = ProbeResult.Failed(
                de.nereide.ablage.domain.SyncError(SyncErrorCode.AUTH_FAILED, "Permission denied"),
                "SHA256:abc",
            )
            val model = viewModel()

            model.verify()

            assertEquals(SyncErrorCode.AUTH_FAILED, model.state.value.error?.code)
            assertEquals(Verification.Unverified, model.state.value.verification)
        }

    @Test
    fun `the remote url and the threshold are persisted as they are edited`() = runTest(dispatcher) {
        val model = viewModel()

        model.onRemoteUrlChange("ssh://git@example.org/u/r.git")
        model.onSizeWarnMbChange(50)

        assertEquals("ssh://git@example.org/u/r.git", settings.current().remoteUrl)
        assertEquals(50L * 1024 * 1024, settings.current().sizeWarnBytes)
        assertEquals("ssh://git@example.org/u/r.git", model.state.value.remoteUrl)
    }

    @Test
    fun `the last push time is surfaced for the card`() = runTest(dispatcher) {
        settings.setLastPushAt(1_700_000_000_000)
        val model = viewModel()
        assertEquals(1_700_000_000_000, model.state.value.lastPushAt)
    }

    @Test
    fun `items lost to a corrupt store are shown until the user dismisses them`() = runTest(dispatcher) {
        settings.recordLoss(listOf("20260822T090000Z-0002", "20260822T080000Z-0001"))
        val model = viewModel()

        assertEquals(
            listOf("20260822T080000Z-0001", "20260822T090000Z-0002"),
            model.state.value.lostIds,
        )

        model.dismissLoss()

        assertTrue("the card must go away once it has been read", model.state.value.lostIds.isEmpty())
    }

    /**
     * A store whose first read has not come back yet — what DataStore does while it
     * waits for the disk. Writes land immediately; nothing is emitted until
     * [release], so a view model constructed against it has an empty `_state` while
     * `current()` still answers with the truth once the read completes.
     */
    private class GatedDataStore : DataStore<Preferences> {

        private val mutex = Mutex()
        private val state = MutableStateFlow<Preferences>(emptyPreferences())
        private val gate = CompletableDeferred<Unit>()

        override val data: Flow<Preferences> = flow {
            gate.await()
            emitAll(state)
        }

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            mutex.withLock {
                val updated = transform(state.value)
                state.value = updated
                updated
            }

        fun release() {
            gate.complete(Unit)
        }
    }
}
```

- [ ] **Step 2: Run them and watch them fail**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -20
```
Expected: compilation failure — `Unresolved reference: KeySetupLinks`, `SetupViewModel`, `Verification`.

- [ ] **Step 3: Write `KeySetupLinks`**

```kotlin
// android/app/src/main/java/de/nereide/ablage/domain/KeySetupLinks.kt
package de.nereide.ablage.domain

/**
 * Where a forge keeps its "add SSH key" page.
 *
 * Copied from Strohhalm and extended: an unknown host gets the Forgejo/Gitea
 * path, which is identical on every instance and is what Ablage actually talks
 * to. Exact host match for the known forges — a suffix match would follow a
 * lookalike host to a login page.
 */
object KeySetupLinks {

    /** The host of an `ssh://user@host[:port]/path` or `user@host:path` remote. */
    fun hostOf(url: String): String? {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return null
        val authority = when {
            trimmed.startsWith("ssh://") -> trimmed.removePrefix("ssh://").substringBefore('/')
            trimmed.contains(':') && !trimmed.contains("://") -> trimmed.substringBefore(':')
            else -> return null
        }
        val host = authority.substringAfterLast('@').substringBefore(':')
        return host.takeIf { it.isNotEmpty() && it.contains('.') && !it.contains(' ') }
    }

    fun forRemoteUrl(url: String): String? {
        val host = hostOf(url) ?: return null
        return when (host.lowercase()) {
            "github.com" -> "https://github.com/settings/keys"
            "codeberg.org" -> "https://codeberg.org/user/settings/keys"
            else -> "https://$host/user/settings/keys"
        }
    }
}
```

- [ ] **Step 4: Write `SetupViewModel`**

```kotlin
// android/app/src/main/java/de/nereide/ablage/ui/setup/SetupViewModel.kt
package de.nereide.ablage.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.nereide.ablage.data.SettingsRepository
import de.nereide.ablage.domain.SyncError
import de.nereide.ablage.domain.SyncErrorCode
import de.nereide.ablage.domain.git.PendingItems
import de.nereide.ablage.domain.git.ProbeResult
import de.nereide.ablage.domain.ssh.SshKeyStore
import de.nereide.ablage.work.PushRunState
import de.nereide.ablage.work.PushStatusSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the status line says about this remote. */
sealed interface Verification {
    data object Unverified : Verification
    data class Verified(val at: Long) : Verification
    data object HostKeyChanged : Verification
}

/**
 * Everything the one screen shows. [blocked] is what the queue card's state line
 * reports when nothing can be pushed at all — as opposed to [error], which is the
 * outcome of the last Verify.
 */
data class SetupState(
    val remoteUrl: String = "",
    val publicKey: String = "",
    val sizeWarnBytes: Long = SettingsRepository.DEFAULT_SIZE_WARN_BYTES,
    val pendingCount: Int = 0,
    val lastPushAt: Long? = null,
    val pushState: PushRunState = PushRunState.Idle,
    val verification: Verification = Verification.Unverified,
    val blocked: SyncError? = null,
    val verifying: Boolean = false,
    val confirmFingerprint: String? = null,
    val error: SyncError? = null,
    /**
     * Items whose objects were lost when a corrupt store had to be reset. The
     * screen names them; nothing can bring them back.
     */
    val lostIds: List<String> = emptyList(),
) {
    /** Nothing to push, or something already pushing, means the button is dead. */
    val canPushNow: Boolean
        get() = pendingCount > 0 && pushState !is PushRunState.Pushing && !verifying
}

/**
 * The Setup screen's state.
 *
 * The queue count is read from [openPending] rather than pushed at us: the writer
 * is the truth, the screen is a view of it. It is re-read on every resume and
 * whenever the worker's state changes, which is exactly when it can have moved.
 */
class SetupViewModel(
    private val settings: SettingsRepository,
    private val keys: SshKeyStore,
    private val openPending: () -> PendingItems,
    pushStatus: PushStatusSource,
    private val probe: suspend (remoteUrl: String, pinned: String?) -> ProbeResult,
    private val requestPush: () -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _state = MutableStateFlow(SetupState())
    val state: StateFlow<SetupState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            _state.value = _state.value.copy(publicKey = keys.publicKeyLine())
        }
        viewModelScope.launch {
            settings.settings.collect { current ->
                _state.value = _state.value.copy(
                    remoteUrl = current.remoteUrl.orEmpty(),
                    sizeWarnBytes = current.sizeWarnBytes,
                    lastPushAt = current.lastPushAt,
                    verification = when {
                        // Read from settings, not from the state we are replacing: a
                        // host-key change found by a background push must show on a
                        // screen opened hours later, in a process that has never run
                        // Verify. `pinHostKey`/`clearHostKey` clear the flag, so
                        // re-trusting is what takes this status line down.
                        current.hostKeyChanged -> Verification.HostKeyChanged
                        current.verifiedAt != null -> Verification.Verified(current.verifiedAt)
                        else -> Verification.Unverified
                    },
                    lostIds = current.lostIds.sorted(),
                ).withBlock(current.isConfigured)
            }
        }
        viewModelScope.launch {
            pushStatus.state.collect { runState ->
                _state.value = _state.value.copy(pushState = runState)
                refresh()
            }
        }
        refresh()
    }

    /** Re-reads the queue. Called on resume and whenever the worker moves. */
    fun refresh() {
        viewModelScope.launch {
            val count = withContext(io) { runCatching { openPending().use { it.pendingIds().size } } }
            count.onSuccess { _state.value = _state.value.copy(pendingCount = it) }
            count.onFailure {
                // The store cannot be read at all. Recovery — naming the lost ids,
                // resetting the repository, raising the notification — belongs to
                // PushWorker and happens in one place; here it is enough to stop
                // showing a count that is not true and to make sure the worker
                // runs. Its recorded loss comes back through `settings`.
                _state.value = _state.value.copy(pendingCount = 0)
                requestPush()
            }
        }
    }

    fun onRemoteUrlChange(url: String) {
        _state.value = _state.value.copy(remoteUrl = url)
        viewModelScope.launch { settings.setRemoteUrl(url) }
    }

    fun onSizeWarnMbChange(megabytes: Int) {
        viewModelScope.launch { settings.setSizeWarnBytes(megabytes.toLong() * 1024 * 1024) }
    }

    fun pushNow() = requestPush()

    fun verify() {
        viewModelScope.launch {
            // The remote and the pin come from settings, never from `_state`. This
            // can run before the settings collector's first emission has landed —
            // `MainActivity.handleIntent` calls `retrustHostKey`, which calls this,
            // from `onCreate`, in the same tick as the constructor, while DataStore
            // is still reading the disk. Reading `_state.remoteUrl` there gives ""
            // and the user taps "Trust the new host key" onto a screen with no
            // dialog and no pin. `current()` waits for that first read instead.
            // The typed-but-unsaved field is the fallback, for the tap that arrives
            // between `onRemoteUrlChange` and its write.
            val stored = settings.current()
            val url = stored.remoteUrl?.trim().orEmpty().ifEmpty { _state.value.remoteUrl.trim() }
            if (url.isEmpty()) return@launch
            _state.value = _state.value.copy(verifying = true, error = null)
            val pinned = stored.pinnedHostKey
            when (val result = withContext(io) { probe(url, pinned) }) {
                is ProbeResult.FirstUse ->
                    _state.value = _state.value.copy(verifying = false, confirmFingerprint = result.fingerprint)

                is ProbeResult.Trusted -> {
                    val now = System.currentTimeMillis()
                    // The server presented the pinned key, so whatever block a
                    // background push (or an earlier Verify) persisted is over.
                    // Without this the collector reads `hostKeyChanged` back as true
                    // on the very next emission and forces the status line to "Host
                    // key changed!" again — permanently, over a queue that pushes
                    // fine, and with no re-trust able to help.
                    settings.setHostKeyChanged(false)
                    settings.setVerifiedAt(now)
                    _state.value = _state.value.copy(
                        verifying = false,
                        verification = Verification.Verified(now),
                    ).withBlock(settings.current().isConfigured)
                }

                is ProbeResult.Failed -> {
                    val changed = result.error.code == SyncErrorCode.HOST_KEY_MISMATCH
                    // Persisted for the same reason the push cycle persists it: the
                    // block outlives this screen. The settings collector then reports
                    // it back, which is what keeps a Verify here and a discovery in
                    // the background saying exactly the same thing.
                    if (changed) settings.setHostKeyChanged(true)
                    _state.value = _state.value.copy(
                        verifying = false,
                        error = result.error,
                        verification = if (changed) Verification.HostKeyChanged else _state.value.verification,
                        blocked = if (changed) result.error else _state.value.blocked,
                    )
                }
            }
        }
    }

    /** The user has read the fingerprint and accepted it. */
    fun confirmHostKey() {
        val fingerprint = _state.value.confirmFingerprint ?: return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            settings.pinHostKey(fingerprint)
            settings.setVerifiedAt(now)
            _state.value = _state.value.copy(
                confirmFingerprint = null,
                verification = Verification.Verified(now),
            ).withBlock(settings.current().isConfigured)
            requestPush()
        }
    }

    fun dismissHostKey() {
        _state.value = _state.value.copy(confirmFingerprint = null)
    }

    /** The user has read which items were lost; stop showing the card. */
    fun dismissLoss() {
        viewModelScope.launch { settings.clearLoss() }
    }

    /**
     * Re-trust after a change: the old pin goes first, so the probe comes back as
     * a first use and the user is shown the new fingerprint to accept explicitly.
     */
    fun retrustHostKey() {
        viewModelScope.launch {
            settings.clearHostKey()
            // `current()` and not `_state`: this arrives from `MainActivity.onCreate`
            // via the notification, before the settings collector's first emission,
            // so the remote on screen would otherwise be blank while the fingerprint
            // dialog is up. `verify()` reads the url from settings for the same
            // reason; this only makes the screen behind the dialog true as well.
            val stored = settings.current()
            _state.value = _state.value.copy(
                remoteUrl = stored.remoteUrl.orEmpty().ifEmpty { _state.value.remoteUrl },
                verification = Verification.Unverified,
            )
            verify()
        }
    }

    /**
     * The factories, never the constructor: a `SyncError` is produced only inside
     * `domain/git`, and these two named cases on the companion are the sanctioned
     * way for `ui/` to say "nothing can be pushed, and here is why".
     */
    private fun SetupState.withBlock(isConfigured: Boolean): SetupState = copy(
        blocked = when {
            verification is Verification.HostKeyChanged -> SyncError.hostKeyChanged()
            !isConfigured -> SyncError.notConfigured()
            else -> null
        }
    )
}
```

- [ ] **Step 5: Run the tests and watch them pass**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-de.nereide.ablage.ui.setup.SetupViewModelTest.xml \
  app/build/test-results/testDebugUnitTest/TEST-de.nereide.ablage.domain.KeySetupLinksTest.xml
```
Expected: `SetupViewModelTest` `tests="16"` and `KeySetupLinksTest` `tests="5"`, both `failures="0" errors="0"`.

- [ ] **Step 6: Replace the spike strings with the real ones**

In `android/app/src/main/res/values/strings.xml`, **delete** `main_placeholder` and every `spike_*` string, and add:

```xml
    <string name="setup_intro">Share anything with Ablage from any app and it is stored in the git repository you configure below.</string>
    <string name="setup_queue_zero">Everything is pushed</string>
    <plurals name="setup_queue_pending">
        <item quantity="one">%d item waiting to be pushed</item>
        <item quantity="other">%d items waiting to be pushed</item>
    </plurals>
    <string name="setup_last_push">Last push: %1$s</string>
    <string name="setup_last_push_never">Last push: never</string>
    <string name="setup_state_idle">Idle</string>
    <string name="setup_state_pushing">Pushing %1$s…</string>
    <string name="setup_state_pushing_unknown">Pushing…</string>
    <string name="setup_state_waiting">Waiting for the network</string>
    <string name="setup_state_blocked">Blocked: %1$s</string>
    <string name="setup_push_now">Push now</string>
    <string name="setup_remote_label">Remote URL (ssh://git@host/user/repo.git)</string>
    <string name="setup_public_key">This device\'s public key — add it to your forge:</string>
    <string name="setup_copy_key">Copy key</string>
    <string name="setup_open_key_page">Open the forge\'s SSH key page</string>
    <string name="setup_verify">Verify</string>
    <string name="setup_status_unverified">Unverified</string>
    <string name="setup_status_verified">Verified on %1$s</string>
    <string name="setup_status_host_key_changed">Host key changed!</string>
    <string name="setup_retrust">Trust the new host key</string>
    <string name="setup_host_key_title">Trust this server?</string>
    <string name="setup_host_key_body">The server presented this host key:\n\n%1$s\n\nAccept it only if it matches the fingerprint your forge publishes.</string>
    <string name="setup_host_key_accept">Trust</string>
    <string name="setup_host_key_reject">Cancel</string>
    <string name="setup_size_threshold">Warn above %1$d MB</string>
    <string name="setup_key_copied">Public key copied</string>
    <plurals name="setup_lost_title">
        <item quantity="one">%d item was lost</item>
        <item quantity="other">%d items were lost</item>
    </plurals>
    <string name="setup_lost_body">Ablage\'s local store could not be read and had to be reset. These items were never pushed, and they cannot be re-created:</string>
    <string name="setup_lost_dismiss">Dismiss</string>
    <string name="setup_notifications_denied">Without notification permission Ablage cannot tell you when an item is pushed or fails. You can grant it in Android\'s app settings.</string>
```

- [ ] **Step 7: Write the screen**

```kotlin
// android/app/src/main/java/de/nereide/ablage/ui/setup/SetupScreen.kt
package de.nereide.ablage.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import de.nereide.ablage.R
import de.nereide.ablage.domain.KeySetupLinks
import de.nereide.ablage.ui.common.syncErrorText
import de.nereide.ablage.work.PushRunState
import java.text.DateFormat
import java.util.Date

@Composable
fun SetupScreen(
    state: SetupState,
    onRemoteUrlChange: (String) -> Unit,
    onSizeWarnMbChange: (Int) -> Unit,
    onVerify: () -> Unit,
    onPushNow: () -> Unit,
    onCopyKey: () -> Unit,
    onOpenKeyPage: (String) -> Unit,
    onConfirmHostKey: () -> Unit,
    onDismissHostKey: () -> Unit,
    onRetrustHostKey: () -> Unit,
    onDismissLoss: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        QueueCard(state, onPushNow)

        if (state.lostIds.isNotEmpty()) LossCard(state.lostIds, onDismissLoss)

        Text(stringResource(R.string.setup_intro))

        OutlinedTextField(
            value = state.remoteUrl,
            onValueChange = onRemoteUrlChange,
            label = { Text(stringResource(R.string.setup_remote_label)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        Text(stringResource(R.string.setup_public_key))
        Text(state.publicKey, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onCopyKey) { Text(stringResource(R.string.setup_copy_key)) }
            KeySetupLinks.forRemoteUrl(state.remoteUrl)?.let { link ->
                TextButton(onClick = { onOpenKeyPage(link) }) {
                    Text(stringResource(R.string.setup_open_key_page))
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onVerify, enabled = !state.verifying && state.remoteUrl.isNotBlank()) {
                Text(stringResource(R.string.setup_verify))
            }
            if (state.verification is Verification.HostKeyChanged) {
                TextButton(onClick = onRetrustHostKey) { Text(stringResource(R.string.setup_retrust)) }
            }
        }
        Text(verificationText(state))
        state.error?.let { Text(syncErrorText(it), color = MaterialTheme.colorScheme.error) }

        val megabytes = (state.sizeWarnBytes / (1024 * 1024)).toInt().coerceIn(1, 500)
        Text(stringResource(R.string.setup_size_threshold, megabytes))
        Slider(
            value = megabytes.toFloat(),
            onValueChange = { onSizeWarnMbChange(it.toInt().coerceAtLeast(1)) },
            valueRange = 1f..500f,
        )
    }

    state.confirmFingerprint?.let { fingerprint ->
        AlertDialog(
            onDismissRequest = onDismissHostKey,
            title = { Text(stringResource(R.string.setup_host_key_title)) },
            text = { Text(stringResource(R.string.setup_host_key_body, fingerprint)) },
            confirmButton = {
                TextButton(onClick = onConfirmHostKey) { Text(stringResource(R.string.setup_host_key_accept)) }
            },
            dismissButton = {
                TextButton(onClick = onDismissHostKey) { Text(stringResource(R.string.setup_host_key_reject)) }
            },
        )
    }
}

/**
 * The first thing on the screen. The user must be able to open the app and see at
 * a glance that nothing is lost.
 */
@Composable
private fun QueueCard(state: SetupState, onPushNow: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (state.pendingCount == 0) {
                    stringResource(R.string.setup_queue_zero)
                } else {
                    pluralStringResource(R.plurals.setup_queue_pending, state.pendingCount, state.pendingCount)
                },
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                state.lastPushAt?.let {
                    stringResource(
                        R.string.setup_last_push,
                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it)),
                    )
                } ?: stringResource(R.string.setup_last_push_never),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(pushStateText(state), style = MaterialTheme.typography.bodySmall)
            Button(onClick = onPushNow, enabled = state.canPushNow) {
                Text(stringResource(R.string.setup_push_now))
            }
        }
    }
}

/**
 * Shown after a corrupt store had to be reset. The spec's error table requires
 * the loss to be visible here and not only in a notification that may have been
 * swiped away — these ids are all that is left of those items.
 */
@Composable
private fun LossCard(lostIds: List<String>, onDismissLoss: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                pluralStringResource(R.plurals.setup_lost_title, lostIds.size, lostIds.size),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(stringResource(R.string.setup_lost_body), style = MaterialTheme.typography.bodySmall)
            Text(
                lostIds.joinToString("\n"),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onDismissLoss) { Text(stringResource(R.string.setup_lost_dismiss)) }
        }
    }
}

@Composable
private fun pushStateText(state: SetupState): String {
    state.blocked?.let { return stringResource(R.string.setup_state_blocked, syncErrorText(it)) }
    return when (val pushState = state.pushState) {
        is PushRunState.Pushing -> pushState.id
            ?.let { stringResource(R.string.setup_state_pushing, it) }
            ?: stringResource(R.string.setup_state_pushing_unknown)
        PushRunState.WaitingForNetwork -> stringResource(R.string.setup_state_waiting)
        PushRunState.Idle -> stringResource(R.string.setup_state_idle)
    }
}

@Composable
private fun verificationText(state: SetupState): String = when (val verification = state.verification) {
    Verification.Unverified -> stringResource(R.string.setup_status_unverified)
    Verification.HostKeyChanged -> stringResource(R.string.setup_status_host_key_changed)
    is Verification.Verified -> stringResource(
        R.string.setup_status_verified,
        DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(verification.at)),
    )
}
```

- [ ] **Step 8: Replace the spike activity, ask for the notification permission, and answer the re-trust intent**

The manifest has declared `POST_NOTIFICATIONS` since the spike, but on API 33+ a declaration grants nothing: the permission starts denied, `NotificationManagerCompat.notify` silently drops everything, and every notification the spec asks for — "Pushed", the failure with Retry, the ongoing "n items pending", "Set up Ablage to push n pending items" — never appears. Setup is the right place to ask: it is the launcher screen, and the request is made once, on its first composition.

The activity also closes the spec's re-trust loop: the host-key failure notification opens Setup with `PushNotifier.EXTRA_RETRUST_HOST_KEY`, and the activity answers it with `retrustHostKey()` so the user lands on the confirmation dialog rather than on a screen with a button they have to find.

```kotlin
// android/app/src/main/java/de/nereide/ablage/ui/setup/MainActivity.kt
package de.nereide.ablage.ui.setup

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import de.nereide.ablage.R
import de.nereide.ablage.ui.common.appContainer
import de.nereide.ablage.work.PushNotifier
import de.nereide.ablage.work.PushWorker
import kotlinx.coroutines.launch

/** The launcher activity: Setup and status, the app's only full screen. */
class MainActivity : ComponentActivity() {

    private lateinit var model: SetupViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val factory = viewModelFactory {
            initializer {
                val container = appContainer()
                SetupViewModel(
                    settings = container.settings,
                    keys = container.keys,
                    openPending = container::openPendingItems,
                    pushStatus = container.pushStatus,
                    probe = { url, pinned -> container.probe.probe(url, pinned) },
                    requestPush = { PushWorker.enqueue(applicationContext) },
                )
            }
        }
        model = ViewModelProvider(this, factory)[SetupViewModel::class.java]

        // The queue moves while the app is in the background — a share saved from
        // another app, a push finishing. Re-read on every resume.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) { model.refresh() }
        }

        handleIntent(intent)

        setContent {
            MaterialTheme {
                Surface {
                    val state by model.state.collectAsState()
                    RequestNotificationPermission()
                    SetupScreen(
                        state = state,
                        onRemoteUrlChange = model::onRemoteUrlChange,
                        onSizeWarnMbChange = model::onSizeWarnMbChange,
                        onVerify = model::verify,
                        onPushNow = model::pushNow,
                        onCopyKey = {
                            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("ablage public key", state.publicKey))
                            Toast.makeText(this, R.string.setup_key_copied, Toast.LENGTH_SHORT).show()
                        },
                        onOpenKeyPage = { link -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) },
                        onConfirmHostKey = model::confirmHostKey,
                        onDismissHostKey = model::dismissHostKey,
                        onRetrustHostKey = model::retrustHostKey,
                        onDismissLoss = model::dismissLoss,
                    )
                }
            }
        }
    }

    /**
     * The notification's intent carries `FLAG_ACTIVITY_CLEAR_TOP`, so when Setup is
     * already on the back stack the tap arrives here rather than through `onCreate`.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /**
     * The spec's re-trust path: the host-key failure notification opens Setup at the
     * confirmation dialog. [SetupViewModel.retrustHostKey] drops the old pin and
     * probes again, so the new fingerprint is on screen when the user arrives.
     *
     * Safe to call this early: the view model was constructed one line ago and its
     * settings collector has not emitted yet, but `retrustHostKey` and `verify` read
     * the remote from `settings.current()` rather than from the state they have not
     * been given.
     *
     * The extra is consumed as it is read: without that, a rotation would replay the
     * same intent and start a second probe.
     */
    private fun handleIntent(intent: Intent) {
        if (!intent.getBooleanExtra(PushNotifier.EXTRA_RETRUST_HOST_KEY, false)) return
        intent.removeExtra(PushNotifier.EXTRA_RETRUST_HOST_KEY)
        model.retrustHostKey()
    }
}

/**
 * Asks for `POST_NOTIFICATIONS` once, on API 33+ only — below 33 the permission
 * does not exist and is granted by the manifest declaration alone.
 *
 * Refusal is not fatal and nothing is blocked: the queue card on this very screen
 * is the authoritative view of what is waiting, notifications only save the user
 * from having to open it. The toast says so instead of nagging.
 */
@Composable
private fun RequestNotificationPermission() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            Toast.makeText(context, R.string.setup_notifications_denied, Toast.LENGTH_LONG).show()
        }
    }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
```

- [ ] **Step 9: Add the probe to the container**

In `android/app/src/main/java/de/nereide/ablage/AppContainer.kt`, add to the interface:
```kotlin
    val probe: RemoteProbe
```
to `DefaultAppContainer`:
```kotlin
    override val probe: RemoteProbe by lazy { RemoteProbe(gitDir, keys) }
```
and the import `import de.nereide.ablage.domain.git.RemoteProbe`.

- [ ] **Step 10: Prove the spike is gone**

```bash
cd ~/Projects/ablage/android
grep -rn "spike" app/src/main | grep -v "^Binary"
grep -rn "getSharedPreferences" app/src/main
grep -rn "main_placeholder" app/src
```
Expected: no output from any of the three.

- [ ] **Step 11: Build, test, install**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew assembleDebug :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-*.xml
./gradlew installDebug 2>&1 | tail -2
```
Expected: `BUILD SUCCESSFUL`, every test line `failures="0" errors="0"`, and the app installs.

- [ ] **Step 12: Commit**

```bash
cd ~/Projects/ablage
git add -A android/app/src
git commit -m "feat(android): Setup screen with the queue status card; the spike UI is gone"
```

---

### Task 10: Release 0.2.0 — device check, signed prerelease, docs

**This task cannot be automated.** It needs a physical device, the real Forgejo, and a human doing four shares. Do not mark it done without the evidence in Step 3.

The release is signed with the existing **Ablage** key — the same one as `v0.1.0-spike` — so Obtainium upgrades in place instead of demanding an uninstall. The key and its `app/keystore.properties` are described in `~/Projects/android-signing-backup/README.md`; `app/build.gradle.kts` already picks the file up when it exists and produces `app-release-unsigned.apk` when it does not.

Step 2 is the gate for that, and it has to be: a differently-signed APK installs perfectly well on a clean phone and is only found out at Step 7, on the device, after the tag and the release are public. Listing the file proves nothing — `apksigner` comparing certificate digests against the published `v0.1.0-spike` APK does.

**Files:**
- Modify: `android/version.properties`, `docs/superpowers/specs/2026-08-23-ablage-app-design.md`, `CLAUDE.md`

**Interfaces:**
- Consumes: everything from Tasks 1–9.
- Produces: GitHub prerelease `v0.2.0` with a signed APK.

- [ ] **Step 1: Bump the version**

`android/version.properties` — the only place a version lives:
```properties
# Single source of truth for the app version. versionCode is derived in
# app/build.gradle.kts as major*10000 + minor*100 + patch.
versionName=0.2.0
```

- [ ] **Step 2: Full green build**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew clean assembleRelease :app:testDebugUnitTest --rerun 2>&1 | tail -5
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  app/build/test-results/testDebugUnitTest/TEST-*.xml
cd ~/Projects/ablage/cli && cargo test 2>&1 | tail -3 && cargo clippy -- -D warnings 2>&1 | tail -2
ls -l ~/Projects/ablage/android/app/build/outputs/apk/release/app-release.apk \
      ~/Projects/ablage/android/app/build/outputs/apk/release/app-release-unsigned.apk
```
Expected: `BUILD SUCCESSFUL`, every test line `failures="0" errors="0"`, the Rust suite green with no clippy warnings, and exactly one of the two APKs present — `app-release.apk`. `No such file` for `app-release.apk` and an existing `app-release-unsigned.apk` means `app/keystore.properties` is missing; restore it from `~/Projects/android-signing-backup/README.md` and rebuild before continuing.

Then prove it is signed with the **same certificate** as `v0.1.0-spike`. `apksigner` lives in the SDK's build-tools, not on `PATH`:

```bash
APKSIGNER=$(ls -d "${ANDROID_HOME:-$HOME/Android/Sdk}"/build-tools/*/apksigner | sort -V | tail -1)
APK=~/Projects/ablage/android/app/build/outputs/apk/release/app-release.apk
export DBUS_SESSION_BUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/bus"
rm -rf /tmp/v010 && gh release download v0.1.0-spike -p '*.apk' -D /tmp/v010
"$APKSIGNER" verify --print-certs "$APK"
"$APKSIGNER" verify --print-certs /tmp/v010/*.apk
new=$("$APKSIGNER" verify --print-certs "$APK" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
old=$("$APKSIGNER" verify --print-certs /tmp/v010/*.apk | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
echo "v0.2.0:       $new"
echo "v0.1.0-spike: $old"
if [ -n "$new" ] && [ "$new" = "$old" ]; then echo "SAME KEY — safe to publish"; else echo "STOP: different signing key"; fi
```
Expected: both `verify` calls print `Verifies` with a `Signer #1 certificate SHA-256 digest:` line, the two digests are identical, and the last line reads `SAME KEY — safe to publish`. Anything else — `DOES NOT VERIFY`, an empty `$new`, or two different digests — stops the release here: Obtainium would refuse the in-place upgrade and demand an uninstall, which loses the pinned host key and every queued item. Do not tag, do not publish.

- [ ] **Step 3: The four manual shares**

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-temurin-jdk
cd ~/Projects/ablage/android && ./gradlew installDebug 2>&1 | tail -2
```

Open Ablage from the launcher. On Android 13 and later it asks for notification permission on this first launch — **grant it**; every notification check below depends on it (if it was refused earlier, grant it under Settings → Apps → Ablage → Notifications before continuing). The queue card says "Everything is pushed", the state line says "Blocked: Ablage is not set up yet." Paste
`ssh://git@code.nereide.de/ThePixelPilgrim/ablage-dokumente.git`, copy the public key onto the forge if it is not there already, tap **Verify**, and accept the fingerprint. The status line becomes "Verified on …".

Then, in order:

1. **Share a link.** From a browser, Share → Ablage. The card shows the URL; type a comment; Save. The overlay closes, a "Pushed" notification arrives with the comment as its text.
2. **Share three photos.** From the gallery, select three, Share → Ablage. The card shows "3 files" and their names and the total size; Save.
3. **Share with the network off.** Aeroplane mode on, share some text. Save succeeds; no failure notification appears for the first attempt; the ongoing "1 item pending" notification appears; the Setup screen shows "1 item waiting to be pushed". Aeroplane mode off, tap **Push now**; the item arrives.
4. **Share while unconfigured.** Clear the app's data (Settings → Apps → Ablage → Storage → Clear storage), then share a link without setting anything up. The share is **saved**, and one "Set up Ablage to push 1 pending item" notification appears; opening it lands on Setup. Configure and verify again; the item pushes.

Then drain everything on the computer:
```bash
cd ~/ablage && ablage pull && ablage ls | tail -5
ablage show "$(ablage ls | tail -1)"
git ls-remote --heads origin
```
Expected: `pull` integrates every id from the four shares, `show` prints the items with the right comments and files, and `ls-remote` shows only `refs/heads/main` — every `inbox/*` branch is gone.

- [ ] **Step 4: Record the evidence in the spec**

Append a `## Release 0.2.0 (2026-MM-DD)` section to `docs/superpowers/specs/2026-08-23-ablage-app-design.md` with: the device model and Android version, the four shares and what each produced (ids, notification texts), and the `ablage pull` / `ablage ls` output. If anything failed, record what and stop — a failed device check is a finding, not a step to repeat until it passes.

- [ ] **Step 5: Point CLAUDE.md at the shipped app**

In `CLAUDE.md`, in the "Read this before you touch anything" table, the Android row already points at the app spec — leave it. In the "Non-negotiable constraints" list, add one line after the Android bullet:

```markdown
- Android: only `domain/git/*.kt` may import JGit or MINA; `SyncError` is produced
  there and nowhere else; every user-facing string is in `strings.xml`.
```

- [ ] **Step 6: Tag and publish the prerelease**

Only with Step 2's `SAME KEY — safe to publish` and Step 3's four shares in hand. The tag and the release are public the moment they are pushed; a wrongly signed APK cannot be taken back out of Obtainium's update history.

```bash
cd ~/Projects/ablage
git add android/version.properties docs/superpowers/specs/2026-08-23-ablage-app-design.md CLAUDE.md
git commit -m "chore(android): release 0.2.0 — share overlay, background push, grouped notifications"
git tag v0.2.0
git push origin main --tags
export DBUS_SESSION_BUS_ADDRESS="unix:path=$XDG_RUNTIME_DIR/bus"
gh release create v0.2.0 --prerelease \
  --title "v0.2.0" \
  --notes "Share anything into the repository: dialog share overlay, background push with grouped notifications, Setup screen with a live queue count." \
  android/app/build/outputs/apk/release/app-release.apk
```

- [ ] **Step 7: Confirm the upgrade path**

On the phone, let Obtainium check for updates and install `v0.2.0` **over** the existing install. It must upgrade without asking for an uninstall — that is the whole point of reusing the signing key. Confirm afterwards that the Setup screen still shows the configured remote and the pinned host key: an in-place upgrade keeps app storage, and losing it would mean re-verifying on every release.

- [ ] **Step 8: Commit whatever the check changed**

```bash
cd ~/Projects/ablage && git status --porcelain
```
Expected: clean. If the device check produced spec edits after Step 6, commit them:
```bash
git add docs && git commit -m "docs(spec): 0.2.0 device check results"
```

---

## Self-Review

Run this checklist against the plan before executing it.

**Spec coverage.** Every section of `docs/superpowers/specs/2026-08-23-ablage-app-design.md`:

| spec section | task |
| --- | --- |
| share card: preview (image thumbnail, url, text, file count and names), comment, total size, warning, Save, Cancel | 8 (`SharePreview.thumbnail`, `ContentSource.thumbnail`) |
| refusal when there is nothing to store | 8 (`SharedInput.hasSomething`, `ShareState.NothingToStore`) |
| container-agnostic content composable | 8 (`ShareContent` / `ShareDialog`) |
| expedited `PushWorker`, `Constraints.NONE`, own connectivity check | 7 |
| four notification kinds, group `ablage`, two channels | 7 |
| notifications actually reachable on the device: `POST_NOTIFICATIONS` requested at runtime, `getForegroundInfo` for expedited work below API 31, `FOREGROUND_SERVICE*` in the manifest | 9 (`RequestNotificationPermission`) + 7 (worker, manifest) |
| queue status card: count, last push, state, Push now | 9 |
| explanation block, remote field, key + copy + forge link | 9 |
| Verify: connect, TOFU dialog, dry-run push | 5 (probe) + 9 (dialog) |
| status line unverified / verified / host key changed | 9 (`Verification`), fed by the persisted `Settings.hostKeyChanged` from 4 |
| a changed host key blocks pushing; the failure notification offers re-trust, which opens Setup at the confirmation dialog | 6 (`PushCycle` persists `setHostKeyChanged(true)` and stops the queue, and clears it again on the first successful push) + 7 (`PushNotifier.failed` offers re-trust instead of Retry, via `EXTRA_RETRUST_HOST_KEY`) + 9 (`MainActivity.handleIntent` → `SetupViewModel.retrustHostKey`, which reads the remote from `settings.current()` so it works before the first settings emission; `verify()` clears the block when the pinned key comes back) |
| size threshold, default 25 MB | 4 (default) + 8 (warning) + 9 (control) |
| kept-from-the-spike names, one signature change | 3 |
| spike-only code deleted | 5 (`LoggingHostKeys`) + 9 (UI, prefs, strings) |
| `SettingsRepository`, `ItemJson`, `FileNaming`, `ItemId`, `SyncError`, `SyncErrorText`, `PushWorker`, `PushNotifier`, `NotificationIds`, `ShareActivity`, `ShareScreen`, `ShareViewModel`, `MainActivity`, `SetupScreen`, `SetupViewModel`, `AppContainer` | 1, 2, 4, 7, 8, 9 |
| data flow and crash safety | 6 (`PushCycle`, and its tests) |
| error-handling table, every row | 6 (no network, rejected, host key, unconfigured), 7 (notifications), 8 (invalid share, over threshold), 2 + 7 + 9 (local repo corrupt: `SyncErrorCode.LOCAL_CORRUPT`, `LocalStoreRecovery.reset` + the lost-ids notification in `PushWorker.recover`, `SettingsRepository.recordLoss`, and Setup's loss card) |
| testing list, every bullet | 1 (fixtures), 3 (`ablage post` comparison, `ReceivePackServer` still green), 6 (`PushCycle` with a fake pusher), 8 and 9 (view models with fakes), 9 (pending count from a fake) |
| release: `versionName=0.2.0`, existing key, Obtainium | 10 (Step 2's `apksigner` certificate-digest comparison against the published `v0.1.0-spike` APK is the gate; nothing is tagged before it says `SAME KEY`) |
| non-goals | nothing implements them; no task adds a picker, an item view, editing, or a second remote |

**Placeholder scan.** Nothing deferred to later, no step that only says what to do without showing how, no step that points at a neighbouring task instead of repeating its code, no test described without its code. Every code step carries the code it asks for.

**Test counts.** Each "run the tests" step names the count the file it just wrote actually has: Task 5 — `PinnedHostKeysTest` 5, `RemoteProbeTest` 4, `SshTransportTest` 3; Task 6 — `PushCycleTest` 8; Task 9 — `SetupViewModelTest` 16, `KeySetupLinksTest` 5.

**Lifetime of the persisted host-key block.** `Settings.hostKeyChanged` is written in exactly two places and cleared in four, and all six are named so no one has to hunt for them. Set: `PushCycle` when a push comes back `HOST_KEY_MISMATCH` (Task 6), `SetupViewModel.verify` when the probe does (Task 9). Cleared: `pinHostKey` and `clearHostKey` in the repository (Task 4), `PushCycle` after the first item of a cycle goes through (Task 6), and `SetupViewModel.verify`'s `Trusted` branch (Task 9). The rule behind the last two: the flag is a claim about the server, and anything that disproves the claim must retract it — otherwise the settings collector reads it back on the next emission and pins the screen to "Host key changed!" over a queue that is draining normally.

**Deliberate departures from the spec's wording.** Two, both recorded here rather than left to be rediscovered:

- The spec calls `domain/SyncError` a "sealed hierarchy of failure causes". The plan makes it a `data class SyncError(code: SyncErrorCode, detail: String?)` over an enum — Strohhalm's proven pattern, and the reason `ui/common/SyncErrorText` can guarantee at compile time that every code has a string (an exhaustive `when` over the enum). A sealed hierarchy would spread that mapping over as many subclasses and give up the guarantee. The *rule* the spec attaches to `SyncError` — produced only inside `domain/git`, never carrying a library exception — is kept verbatim in Global Constraints and enforced by the `notConfigured()` / `hostKeyChanged()` factories, which are the only construction sites outside `domain/git`.
- The spec's "Verify: connect → host-key confirmation → dry-run push" says nothing about who installs the SSH transport. `RemoteProbe` takes the `SshKeyStore` and installs it itself, because Verify is the first network operation on a fresh install and nothing else has run yet. That makes `SshTransport.install` a per-operation call from two callers, so Task 5 Step 6 makes it idempotent — the same key keeps the cached factory — rather than letting each Verify and each worker run leave another `SshdSessionFactory` and another connection pool behind.

**Type consistency.** The names used across tasks, defined once: `PendingItems.writeItem/pendingIds/subject/forget/prune`, `StreamSource(length, open)`, `PushOutcome.{Pushed, AlreadyThere, Rejected(error)}`, `SyncError(code, detail)` with `SyncError.{notConfigured, hostKeyChanged}`, `SyncErrorCode.*`, `Settings.isConfigured`, `SettingsRepository.{settings, current, setRemoteUrl, setSizeWarnBytes, pinHostKey, clearHostKey, setVerifiedAt, setLastPushAt, setHostKeyChanged, DEFAULT_SIZE_WARN_BYTES}` with `Settings.hostKeyChanged`, `PushEvents.{pushed, failed, pending, setupRequired}`, `CycleResult(pushed, failed, remaining, blocked)`, `PushRunState.{Idle, Pushing, WaitingForNetwork}`, `PushWorker.{UNIQUE_NAME, KEY_PROGRESS_ID, enqueue}`, `ProbeResult.{Trusted, FirstUse, Failed}`, `RemoteProbe(gitDir, keys).probe` (a `suspend fun`), `PinnedHostKeys.{expect, observed, rejection}`, `SshTransport.install(keyPair, hostKeys)` (idempotent for an unchanged public key and host-key database), `PushNotifier.EXTRA_RETRUST_HOST_KEY` (read by `MainActivity.handleIntent`, acted on by `SetupViewModel.retrustHostKey`), `ItemId.{value, createdAt, relativeDir, generate, parse}`, `Item.{create, isValid, commitSubject, firstUrl}`, `ItemJson.render`, `FileNaming.{fileName, extensionForMime}`, `syncErrorRes` / `syncErrorText`, `AppContainer.{settings, keys, gitDir, applicationScope, openPendingItems, notifier, pusher, pushStatus, probe}`, `SettingsRepository.{recordLoss, clearLoss}` with `Settings.lostIds`, `LocalStoreRecovery.reset`, `NotificationIds.LOST`, `PushNotifier.{ensureChannels, ongoing, lost}`, `ContentSource.{describe, open, thumbnail}` with `SharePreview.thumbnail`, `SetupState.lostIds` and `SetupViewModel.dismissLoss` (rendered by `SetupScreen`'s `onDismissLoss`).

## Execution Handoff

Plan complete and saved to `docs/superpowers/plans/2026-08-23-ablage-android-app.md`. Two execution options:

**1. Subagent-Driven (recommended)** — a fresh subagent per task, review between tasks, fast iteration.

**2. Inline Execution** — execute tasks in this session using `superpowers:executing-plans`, batch execution with checkpoints.
