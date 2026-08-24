package de.nereide.ablage.domain.item

import java.util.Locale

/**
 * The exact bytes of `item.json`: the key order below *is* the contract, two-space
 * indent, `null` never omitted, one trailing newline.
 *
 * Hand-rolled rather than delegated: `org.json` escapes `/` and does not preserve
 * key order, and the output must be byte-identical to the CLI's
 * `serde_json::to_string_pretty`.
 */
object ItemJson {

    fun render(item: Item): String = buildString {
        append("{\n")
        append("  \"id\": ").append(quote(item.id.value)).append(",\n")
        append("  \"created_at\": ").append(quote(item.id.createdAt)).append(",\n")
        append("  \"source\": ").append(quote(item.source)).append(",\n")
        append("  \"title\": ").append(quoteOrNull(item.title)).append(",\n")
        append("  \"url\": ").append(quoteOrNull(item.url)).append(",\n")
        append("  \"text\": ").append(quoteOrNull(item.text)).append(",\n")
        append("  \"comment\": ").append(quoteOrNull(item.comment)).append(",\n")
        append("  \"tags\": []\n")
        append("}\n")
    }

    private fun quoteOrNull(value: String?): String = value?.let(::quote) ?: "null"

    /**
     * Escapes exactly what serde_json escapes: the quote, the backslash, the five
     * short forms, and any other control character as `\u00XX`. Non-ASCII is
     * emitted as UTF-8, not as `\u` escapes — serde does the same. The two
     * numeric comparisons avoid spelling out the backspace and form-feed
     * literals, which are unreadable in source.
     */
    private fun quote(value: String): String = buildString {
        append('"')
        for (c in value) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c.code == 0x08 -> append("\\b")
                c.code == 0x0C -> append("\\f")
                // Locale.ROOT: these four hex digits are contract bytes, and
                // Kotlin's String.format extension would otherwise use the
                // device's locale and its numbering system.
                c < ' ' -> append(String.format(Locale.ROOT, "\\u%04x", c.code))
                else -> append(c)
            }
        }
        append('"')
    }
}
