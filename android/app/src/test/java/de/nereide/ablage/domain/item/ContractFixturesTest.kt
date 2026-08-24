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
