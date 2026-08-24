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
