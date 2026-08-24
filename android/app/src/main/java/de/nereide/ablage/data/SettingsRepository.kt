package de.nereide.ablage.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Everything the user can configure, plus the two facts the queue card needs.
 *
 * [isConfigured] is what the push loop asks: a remote alone is not enough,
 * because a push to an untrusted host would either hang on a prompt nobody can
 * answer or trust blindly.
 */
data class Settings(
    val remoteUrl: String?,
    val sizeWarnBytes: Long,
    val pinnedHostKey: String?,
    val verifiedAt: Long?,
    val lastPushAt: Long?,
    /**
     * The remote presented a key other than [pinnedHostKey]. Persisted, because a
     * change discovered by a background push must still be on the queue card when
     * the user next opens Setup — hours later, in a new process.
     */
    val hostKeyChanged: Boolean = false,
    /** Items whose objects were lost when a corrupt store had to be reset. */
    val lostIds: Set<String> = emptySet(),
) {
    val isConfigured: Boolean get() = remoteUrl != null && pinnedHostKey != null
}

/** DataStore-backed settings. Adapted from Strohhalm's `data/SettingsRepository.kt`. */
class SettingsRepository(private val dataStore: DataStore<Preferences>) {

    val settings: Flow<Settings> = dataStore.data.map { prefs ->
        Settings(
            remoteUrl = prefs[KEY_REMOTE_URL],
            sizeWarnBytes = prefs[KEY_SIZE_WARN_BYTES] ?: DEFAULT_SIZE_WARN_BYTES,
            pinnedHostKey = prefs[KEY_PINNED_HOST_KEY],
            verifiedAt = prefs[KEY_VERIFIED_AT],
            lastPushAt = prefs[KEY_LAST_PUSH_AT],
            hostKeyChanged = prefs[KEY_HOST_KEY_CHANGED] ?: false,
            lostIds = prefs[KEY_LOST_IDS].orEmpty(),
        )
    }

    suspend fun current(): Settings = settings.first()

    /** A blank url means "not configured"; storing whitespace would fake a remote. */
    suspend fun setRemoteUrl(url: String?) {
        val trimmed = url?.trim().orEmpty()
        dataStore.edit { prefs ->
            if (trimmed.isEmpty()) prefs.remove(KEY_REMOTE_URL) else prefs[KEY_REMOTE_URL] = trimmed
        }
    }

    suspend fun setSizeWarnBytes(bytes: Long) {
        dataStore.edit { prefs -> prefs[KEY_SIZE_WARN_BYTES] = bytes }
    }

    /**
     * Trusting a key — the first one or a replacement — also ends any host-key
     * block: the user has just said which key is the right one.
     */
    suspend fun pinHostKey(fingerprint: String) {
        dataStore.edit { prefs ->
            prefs[KEY_PINNED_HOST_KEY] = fingerprint
            prefs.remove(KEY_HOST_KEY_CHANGED)
        }
    }

    /**
     * Dropping the pinned key drops the verification with it. Keeping "verified
     * on 3 August" next to "no host key" would be a screen that lies. The block
     * goes too — there is no pin left to differ from.
     */
    suspend fun clearHostKey() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_PINNED_HOST_KEY)
            prefs.remove(KEY_VERIFIED_AT)
            prefs.remove(KEY_HOST_KEY_CHANGED)
        }
    }

    /**
     * Records that the remote presented a different host key, so every push is
     * blocked until the new one is trusted.
     *
     * Persisted rather than held in a view model, because the discovery is made by
     * `PushCycle` in a background worker: without this the queue card would say
     * "idle" over a queue that cannot move, the status line would never say "host
     * key changed!" on a freshly opened screen, and the failure notification's
     * re-trust path would have nothing to act on.
     */
    suspend fun setHostKeyChanged(changed: Boolean) {
        dataStore.edit { prefs ->
            if (changed) prefs[KEY_HOST_KEY_CHANGED] = true else prefs.remove(KEY_HOST_KEY_CHANGED)
        }
    }

    suspend fun setVerifiedAt(epochMillis: Long) {
        dataStore.edit { prefs -> prefs[KEY_VERIFIED_AT] = epochMillis }
    }

    suspend fun setLastPushAt(epochMillis: Long) {
        dataStore.edit { prefs -> prefs[KEY_LAST_PUSH_AT] = epochMillis }
    }

    /**
     * Remembers items whose objects were lost when an unreadable store had to be
     * reset. Kept until the user dismisses it on Setup: a loss nobody was shown
     * is a loss the app hid, and these items cannot be re-created — the source
     * streams belonged to the sharing app and are long gone.
     */
    suspend fun recordLoss(ids: Collection<String>) {
        if (ids.isEmpty()) return
        dataStore.edit { prefs -> prefs[KEY_LOST_IDS] = prefs[KEY_LOST_IDS].orEmpty() + ids }
    }

    suspend fun clearLoss() {
        dataStore.edit { prefs -> prefs.remove(KEY_LOST_IDS) }
    }

    companion object {
        /** 25 MB, as the spec's default warning threshold. */
        const val DEFAULT_SIZE_WARN_BYTES: Long = 25L * 1024 * 1024

        private val KEY_REMOTE_URL = stringPreferencesKey("remote_url")
        private val KEY_SIZE_WARN_BYTES = longPreferencesKey("size_warn_bytes")
        private val KEY_PINNED_HOST_KEY = stringPreferencesKey("pinned_host_key")
        private val KEY_VERIFIED_AT = longPreferencesKey("verified_at")
        private val KEY_LAST_PUSH_AT = longPreferencesKey("last_push_at")
        private val KEY_HOST_KEY_CHANGED = booleanPreferencesKey("host_key_changed")
        private val KEY_LOST_IDS = stringSetPreferencesKey("lost_ids")
    }
}
