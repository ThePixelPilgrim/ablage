package de.nereide.ablage.domain.item

/**
 * One item's metadata. Construct through [create], which derives the url from the
 * text the way the CLI does; the constructor takes the already-derived value so a
 * stored item round-trips unchanged.
 */
data class Item(
    val id: ItemId,
    val source: String,
    val title: String?,
    val url: String?,
    val text: String?,
    val comment: String?,
) {

    /** A title alone is not content. */
    fun isValid(hasFiles: Boolean): Boolean =
        hasFiles || text != null || url != null || comment != null

    /**
     * `ablage: <id> <first 60 chars of comment, else url, else first file name>`.
     * Newlines become spaces, trailing whitespace goes, and with no detail there
     * is no trailing space either.
     */
    fun commitSubject(firstFileName: String?): String {
        val detail = (comment ?: url ?: firstFileName)
            ?.replace('\n', ' ')
            ?.replace('\r', ' ')
            ?.takeCodePoints(SUBJECT_DETAIL_CHARS)
            ?.trimEnd()
            ?.takeIf { it.isNotEmpty() }
        return if (detail == null) "ablage: ${id.value}" else "ablage: ${id.value} $detail"
    }

    companion object {
        private const val SUBJECT_DETAIL_CHARS = 60
        private const val LEADING = "(<[{\"'"
        private const val TRAILING = ".,;:!?)]}>\"'"

        fun create(
            id: ItemId,
            source: String,
            title: String?,
            url: String?,
            text: String?,
            comment: String?,
        ): Item = Item(id, source, title, url ?: firstUrl(text), text, comment)

        /**
         * The first whitespace-separated token starting with `http://` or
         * `https://`, with enclosing punctuation stripped. Deliberately not a URL
         * parser: it must agree with `cli/src/item.rs::first_url` exactly.
         */
        fun firstUrl(text: String?): String? = text
            ?.split(Regex("\\s+"))
            ?.map { it.trimStart(*LEADING.toCharArray()) }
            ?.firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
            ?.trimEnd(*TRAILING.toCharArray())
            ?.takeIf { it.length > "https://".length }
    }
}
