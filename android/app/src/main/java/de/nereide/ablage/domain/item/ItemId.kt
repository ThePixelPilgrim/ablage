package de.nereide.ablage.domain.item

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale
import kotlin.random.Random

/**
 * `<UTC yyyyMMdd'T'HHmmss'Z'>-<4 lowercase hex>`, e.g. `20260821T141503Z-7f3a`.
 *
 * Lexical order of ids is arrival order, and an id alone determines its path —
 * the month shard is derived from it, never stored.
 */
@JvmInline
value class ItemId(val value: String) {

    /** RFC 3339, UTC, second precision. Cut out of the id rather than re-parsed. */
    val createdAt: String
        get() = "${value.substring(0, 4)}-${value.substring(4, 6)}-${value.substring(6, 8)}" +
            "T${value.substring(9, 11)}:${value.substring(11, 13)}:${value.substring(13, 15)}Z"

    /** `items/<YYYY>/<MM>/<id>`, the item's directory relative to the repository root. */
    val relativeDir: String
        get() = "items/${value.substring(0, 4)}/${value.substring(4, 6)}/$value"

    override fun toString(): String = value

    companion object {
        private const val STAMP_LENGTH = 16
        private const val ID_LENGTH = STAMP_LENGTH + 1 + 4
        private val STAMP: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

        /**
         * `Locale.ROOT`, never the device's: Kotlin's `String.format` extension
         * formats with `Locale.getDefault()`, and a locale whose numbering system
         * is not ASCII (`ar-EG`, `fa-IR`, `bn-IN`) would put Arabic-Indic digits
         * into the hex suffix. That breaks [parse], the `items/<YYYY>/<MM>/` shard
         * and byte-identity with the CLI — and no JVM test would catch it,
         * because those run under the developer's locale.
         */
        fun generate(now: Instant, random: Random = Random.Default): ItemId =
            ItemId(String.format(Locale.ROOT, "%s-%04x", STAMP.format(now), random.nextInt(0x1_0000)))

        /** Null rather than an exception: a malformed id is data, not a programming error. */
        fun parse(s: String): ItemId? {
            if (s.length != ID_LENGTH || s[STAMP_LENGTH] != '-') return null
            if (!s.substring(STAMP_LENGTH + 1).all { it in "0123456789abcdef" }) return null
            return try {
                STAMP.parse(s.substring(0, STAMP_LENGTH))
                ItemId(s)
            } catch (e: DateTimeParseException) {
                null
            }
        }
    }
}
