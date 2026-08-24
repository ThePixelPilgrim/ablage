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
