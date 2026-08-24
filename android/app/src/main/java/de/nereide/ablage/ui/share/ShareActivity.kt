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
        // Spanned selections (e.g. a marked text span) arrive as SpannableString, a
        // CharSequence, not a String — getStringExtra would drop them and return null.
        val input = parseShare(
            subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString(),
            text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(),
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
