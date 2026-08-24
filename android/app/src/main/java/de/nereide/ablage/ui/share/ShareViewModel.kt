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
 * [thumbnail] is the first file whose mime type starts with "image/", already
 * decoded and sampled down on the IO dispatcher — the composable only draws it.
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
