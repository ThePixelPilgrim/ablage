package de.nereide.ablage.domain

/**
 * Why an item could not be pushed. Codes, not sentences: the UI and the notifier
 * map each one to a string resource, so nothing below the UI layer holds an
 * Android resource id and the messages stay localisable.
 */
enum class SyncErrorCode {
    /** The device has no usable network. Not a fault; the worker simply waits. */
    NO_NETWORK,

    /** DNS, timeout, refused connection. */
    HOST_UNREACHABLE,

    /** The server would not accept our key. The fix is always the Setup screen. */
    AUTH_FAILED,

    /** The server presented a key other than the pinned one. Blocks every push. */
    HOST_KEY_MISMATCH,

    /** The connection worked and the server refused the ref update. */
    REMOTE_REJECTED,

    /** No remote URL, or no host key trusted yet. The item stays saved. */
    NOT_CONFIGURED,

    /** The local bare repository cannot be read. */
    LOCAL_CORRUPT,

    UNKNOWN,
}

/**
 * [detail] is the library's or the server's own words, shown under the friendly
 * text and copied into the notification's expanded view. It is never a library
 * exception: instances only ever leave `domain/git`, which is where the mapping
 * happens.
 */
data class SyncError(val code: SyncErrorCode, val detail: String? = null) {

    /**
     * The two failures the app can diagnose on its own, with no library in sight:
     * nothing configured, and a host key already known to have changed.
     *
     * They exist so the spec's rule — a `SyncError` is *produced only inside
     * `domain/git`* — survives contact with `work/` and `ui/`, which must report
     * both conditions but must never reach for the constructor or name a code.
     * Everything else arrives from `GitErrors`, at the boundary.
     */
    companion object {
        /** No remote URL, or no host key trusted yet. */
        fun notConfigured(detail: String? = null): SyncError =
            SyncError(SyncErrorCode.NOT_CONFIGURED, detail)

        /** The pinned host key no longer matches; every push is blocked. */
        fun hostKeyChanged(detail: String? = null): SyncError =
            SyncError(SyncErrorCode.HOST_KEY_MISMATCH, detail)
    }
}
