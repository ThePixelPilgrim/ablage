package de.nereide.ablage

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import de.nereide.ablage.data.SettingsRepository
import de.nereide.ablage.domain.git.InboxPusher
import de.nereide.ablage.domain.git.OrphanCommitWriter
import de.nereide.ablage.domain.git.PendingItems
import de.nereide.ablage.domain.git.RemoteProbe
import de.nereide.ablage.domain.ssh.EncryptedSshKeyStore
import de.nereide.ablage.domain.ssh.SshKeyStore
import de.nereide.ablage.work.PushNotifier
import de.nereide.ablage.work.PushStatusSource
import de.nereide.ablage.work.WorkManagerPushStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

/**
 * Service locator for the app's singletons. No Hilt — there are a handful of them.
 */
interface AppContainer {
    val settings: SettingsRepository
    val keys: SshKeyStore

    /** The bare repository holding unpushed items. Internal storage, no permission. */
    val gitDir: File

    /** Lives as long as the process, for work that must outlive a ViewModel. */
    val applicationScope: CoroutineScope

    val notifier: PushNotifier
    val pusher: InboxPusher
    val pushStatus: PushStatusSource
    val probe: RemoteProbe

    /**
     * A fresh handle on the pending queue. It holds an open JGit `Repository`, so
     * every caller closes it — `openPendingItems().use { … }`.
     */
    fun openPendingItems(): PendingItems
}

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class DefaultAppContainer(context: Context) : AppContainer {

    // The application context, never the passed-in one: this object lives as long
    // as the process and capturing an Activity would leak it.
    private val appContext = context.applicationContext

    override val settings: SettingsRepository by lazy {
        SettingsRepository(appContext.settingsDataStore)
    }

    override val keys: SshKeyStore by lazy { EncryptedSshKeyStore(appContext.filesDir) }

    override val gitDir: File by lazy { File(appContext.filesDir, "ablage.git") }

    override val applicationScope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val notifier: PushNotifier by lazy { PushNotifier(appContext) }

    override val pusher: InboxPusher by lazy { InboxPusher(gitDir) }

    override val pushStatus: PushStatusSource by lazy { WorkManagerPushStatus(appContext) }

    override val probe: RemoteProbe by lazy { RemoteProbe(gitDir, keys) }

    override fun openPendingItems(): PendingItems = OrphanCommitWriter(gitDir)
}
