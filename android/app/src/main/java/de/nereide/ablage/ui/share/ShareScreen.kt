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
