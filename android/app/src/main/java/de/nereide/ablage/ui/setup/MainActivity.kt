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
                        onVerifySuccessShown = model::verifySuccessShown,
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
