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
