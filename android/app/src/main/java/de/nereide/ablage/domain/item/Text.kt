package de.nereide.ablage.domain.item

/**
 * `take(n)` counting Unicode code points, not UTF-16 units — Rust's
 * `chars().take(n)` sees one char for an emoji and the CLI's output must match
 * ours byte for byte.
 */
internal fun String.takeCodePoints(n: Int): String {
    if (n <= 0) return ""
    var index = 0
    var taken = 0
    while (index < length && taken < n) {
        index += Character.charCount(codePointAt(index))
        taken++
    }
    return substring(0, index)
}

/** Length in Unicode code points, for the same reason. */
internal fun String.codePointLength(): Int = codePointCount(0, length)

internal fun Char.isAsciiLetterOrDigit(): Boolean =
    this in 'A'..'Z' || this in 'a'..'z' || this in '0'..'9'
