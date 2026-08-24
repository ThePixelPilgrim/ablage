package de.nereide.ablage

import android.app.Application
import de.nereide.ablage.domain.git.AndroidSystemReader
import de.nereide.ablage.domain.git.SshdEnvironment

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
    }
}
