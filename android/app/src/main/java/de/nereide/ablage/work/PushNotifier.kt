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
 * The result, pending, setup-required and loss notifications, and the group summary.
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

    /**
     * A success is news, not an alarm: one stable id, so a second push replaces the
     * first instead of stacking, and `setSilent` per notification rather than a
     * quieter channel — Android caches a channel's importance on the device from
     * the first install, so lowering it here would never reach a phone that already
     * has the app. When several items go up in one cycle the last one is the one on
     * screen; the queue card is where a full account belongs.
     *
     * The item's own failure notification goes first. It used to be overwritten,
     * because success and failure shared `forItem(id)`; now that they do not, a
     * retry that worked would otherwise leave "Push failed" in the shade forever,
     * with a live Retry button, next to the "Pushed" that disproves it.
     */
    override fun pushed(id: String, subject: String?) {
        manager.cancel(NotificationIds.forItem(id))
        post(
            NotificationIds.PUSHED,
            NotificationCompat.Builder(context, CHANNEL_RESULTS)
                .setContentTitle(context.getString(R.string.notification_pushed_title))
                .setContentText(detailOf(subject, id))
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setAutoCancel(true)
                .setSilent(true)
                .setContentIntent(openSetup())
                .setGroup(GROUP)
                .build(),
        )
        // Silent too: a re-posted group summary on a DEFAULT channel alerts in its
        // own right, which would give the silenced child a sound through the back
        // door. Failures keep theirs.
        postSummary(silent = true)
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

    private fun postSummary(silent: Boolean = false) {
        post(
            NotificationIds.SUMMARY,
            NotificationCompat.Builder(context, CHANNEL_RESULTS)
                .setContentTitle(context.getString(R.string.notification_group_name))
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setGroup(GROUP)
                .setGroupSummary(true)
                .setSilent(silent)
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
