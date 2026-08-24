package de.nereide.ablage.ui.share

/**
 * What arrived in the share intent, already reduced to plain data so it can be
 * tested without an `Intent`.
 *
 * The field names follow the W3C Web Share Target vocabulary, which is also the
 * contract's: `EXTRA_SUBJECT` is the title, `EXTRA_TEXT` is the text,
 * `EXTRA_STREAM` becomes `files/`.
 */
data class SharedInput(
    val title: String?,
    val text: String?,
    val uris: List<String>,
) {
    /**
     * A title alone is not content — the contract says so, and this is the one
     * thing the overlay refuses.
     */
    val hasSomething: Boolean get() = text != null || uris.isNotEmpty()
}

fun parseShare(subject: String?, text: String?, uris: List<String>): SharedInput = SharedInput(
    title = subject?.trim()?.takeIf { it.isNotEmpty() },
    text = text?.takeIf { it.isNotBlank() },
    uris = uris,
)
