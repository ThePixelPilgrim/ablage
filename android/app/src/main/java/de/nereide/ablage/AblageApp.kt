package de.nereide.ablage

import android.app.Application
import de.nereide.ablage.data.SpikeRemoteMigration
import de.nereide.ablage.data.SpikeRemoteStore
import de.nereide.ablage.domain.git.AndroidSystemReader
import de.nereide.ablage.domain.git.SshdEnvironment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AblageApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Before anything else. MINA SSHD resolves `~` in static initialisers and
        // Android has no user.home; if those holders run first they fail permanently
        // for the life of the process (NoClassDefFoundError on every later attempt).
        SshdEnvironment.install(filesDir)
        AndroidSystemReader.install()
        container = DefaultAppContainer(this)
        migrateSpikeRemote()
    }

    /**
     * Off the main thread and off the startup path: two file reads and a delete
     * that must not hold up the first frame. Whoever reads the settings next —
     * the Setup screen's collector, the push worker — sees the migrated remote,
     * because DataStore emits it.
     */
    private fun migrateSpikeRemote() {
        val store = object : SpikeRemoteStore {
            override fun remote(): String? =
                getSharedPreferences(SpikeRemoteMigration.PREFS_NAME, MODE_PRIVATE)
                    .getString(SpikeRemoteMigration.KEY_REMOTE, null)

            override fun discard() {
                deleteSharedPreferences(SpikeRemoteMigration.PREFS_NAME)
            }
        }
        container.applicationScope.launch(Dispatchers.IO) {
            // A failure here must not take the process down at startup. The file
            // survives it, so the next launch tries again.
            runCatching { SpikeRemoteMigration.run(store, container.settings) }
        }
    }
}
