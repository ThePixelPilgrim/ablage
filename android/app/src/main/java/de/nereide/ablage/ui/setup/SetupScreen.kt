package de.nereide.ablage.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import de.nereide.ablage.R
import de.nereide.ablage.domain.KeySetupLinks
import de.nereide.ablage.ui.common.syncErrorText
import de.nereide.ablage.work.PushRunState
import kotlinx.coroutines.delay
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
    onVerifySuccessShown: () -> Unit,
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

        // Verify belongs to the field above it, not to the key block below: it
        // tests *this remote*, and standing on its own it read as an orphan whose
        // subject the user had to guess.
        VerifyBlock(state, onVerify, onRetrustHostKey, onVerifySuccessShown)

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
 * Verify, its status line and the answer to the last tap, as one unit under the
 * remote field.
 *
 * A tap must produce three visible things in turn: the button says it is working,
 * the status line moves, and — the part that was missing — a sentence in plain
 * words saying the remote answered. "No error appeared" is not something a user
 * can read. The confirmation is transient because it is an answer to an action,
 * not a state; the status line below it is the state.
 */
@Composable
private fun VerifyBlock(
    state: SetupState,
    onVerify: () -> Unit,
    onRetrustHostKey: () -> Unit,
    onVerifySuccessShown: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(onClick = onVerify, enabled = !state.verifying && state.remoteUrl.isNotBlank()) {
                if (state.verifying) {
                    CircularProgressIndicator(
                        Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    stringResource(
                        if (state.verifying) R.string.setup_verifying else R.string.setup_verify
                    )
                )
            }
            if (state.verification is Verification.HostKeyChanged) {
                TextButton(onClick = onRetrustHostKey) { Text(stringResource(R.string.setup_retrust)) }
            }
        }
        if (state.verifySucceeded) {
            Text(
                stringResource(R.string.setup_verify_succeeded),
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodyMedium,
            )
            LaunchedEffect(Unit) {
                delay(CONFIRMATION_MILLIS)
                onVerifySuccessShown()
            }
        }
        Text(verificationText(state), style = MaterialTheme.typography.bodySmall)
        state.error?.let { Text(syncErrorText(it), color = MaterialTheme.colorScheme.error) }
    }
}

/** How long the "connected" line stays up. Long enough to read, short enough to pass. */
private const val CONFIRMATION_MILLIS = 5_000L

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
