package de.nereide.ablage.data

/**
 * The v0.1.0 spike's remote, as this migration sees it: one string in a
 * `SharedPreferences` file the app no longer writes.
 *
 * An interface rather than a `Context` so the decision and the discard can be
 * exercised on the JVM, next to the rest of the settings tests.
 */
interface SpikeRemoteStore {
    /** What the spike screen last stored, or null if it stored nothing. */
    fun remote(): String?

    /** Removes the file. The spike store is dead either way. */
    fun discard()
}

/**
 * Carries the remote the v0.1.0 spike screen kept in `SharedPreferences("spike")`
 * over into DataStore, once, at first launch of a version that has one.
 *
 * Without it an upgrade looks like a factory reset: the new settings store starts
 * empty, so the screen offers a blank remote field and the queue card reports "not
 * set up yet" over items the user thought were on their way.
 *
 * The spike never pinned a host key — it trusted whatever it was offered — so only
 * the remote comes across. The user still runs Verify once, which is the point.
 */
object SpikeRemoteMigration {

    const val PREFS_NAME: String = "spike"
    const val KEY_REMOTE: String = "remote"

    /**
     * The url to write, or null to leave DataStore alone. A remote already in
     * DataStore is the newer truth and is never overwritten; a spike file with
     * nothing usable in it has nothing to give. Once the file is gone this
     * answers null forever, which is what makes the migration a one-off.
     */
    fun remoteToMigrate(configured: String?, spike: String?): String? =
        if (configured.isNullOrBlank() && !spike.isNullOrBlank()) spike.trim() else null

    /**
     * Reads the spike store, migrates if there is anything to migrate, and only
     * then discards it — a read that throws leaves the file for the next launch.
     */
    suspend fun run(store: SpikeRemoteStore, settings: SettingsRepository) {
        val spike = store.remote()
        val url = remoteToMigrate(settings.current().remoteUrl, spike)
        if (url != null) settings.setRemoteUrl(url)
        store.discard()
    }
}
