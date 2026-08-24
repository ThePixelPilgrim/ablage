package de.nereide.ablage.domain.item

import java.util.Locale

/**
 * `files/<NN>-<name>`. A transliteration of `cli/src/naming.rs`; the two must not
 * diverge, which the fixture test enforces.
 */
object FileNaming {

    private const val MAX_NAME = 100

    /**
     * @param position 1-based position in share order
     * @param total how many files the share holds — the prefix widens to three
     *   digits from the hundredth file on, so sorting by name stays share order
     */
    fun fileName(position: Int, total: Int, displayName: String?, mime: String?): String {
        val width = if (total >= 100) 3 else 2
        // Locale.ROOT: the prefix is contract bytes. Kotlin's String.format
        // extension uses Locale.getDefault(), which on `ar-EG`, `fa-IR` or
        // `bn-IN` renders `%d` with non-ASCII digits — a path the CLI would never
        // produce and `git ls-tree` would never match.
        return String.format(Locale.ROOT, "%0${width}d-%s", position, baseName(displayName, mime))
    }

    private fun baseName(displayName: String?, mime: String?): String {
        val sanitised = displayName?.let(::sanitise)?.takeIf { it.isNotEmpty() }
        val mimeExtension = mime?.let(::extensionForMime)
        val name = when {
            sanitised == null -> "file.${mimeExtension ?: "bin"}"
            splitExtension(sanitised) == null && mimeExtension != null -> "$sanitised.$mimeExtension"
            else -> sanitised
        }
        return cap(name)
    }

    /** Every character outside `[A-Za-z0-9._-]` becomes `_`; leading dots are stripped. */
    private fun sanitise(name: String): String {
        val out = StringBuilder(name.length)
        var index = 0
        while (index < name.length) {
            val codePoint = name.codePointAt(index)
            val c = if (codePoint < 128) codePoint.toChar() else '_'
            out.append(if (c.isAsciiLetterOrDigit() || c == '.' || c == '_' || c == '-') c else '_')
            index += Character.charCount(codePoint)
        }
        return out.toString().trimStart('.')
    }

    /** `stem to ext` when the name has a non-empty extension. */
    private fun splitExtension(name: String): Pair<String, String>? {
        val dot = name.lastIndexOf('.')
        if (dot < 0) return null
        val stem = name.substring(0, dot)
        val extension = name.substring(dot + 1)
        return if (stem.isEmpty() || extension.isEmpty()) null else stem to extension
    }

    /** Cap at 100 characters, keeping the extension — the type must survive. */
    private fun cap(name: String): String {
        if (name.codePointLength() <= MAX_NAME) return name
        val split = splitExtension(name)
        return if (split != null && split.second.length + 1 < MAX_NAME) {
            split.first.takeCodePoints(MAX_NAME - split.second.length - 1) + "." + split.second
        } else {
            name.takeCodePoints(MAX_NAME)
        }
    }

    /** The same table as `cli/src/naming.rs::extension_for_mime`. Unknown → null → `bin`. */
    fun extensionForMime(mime: String): String? = when (mime.lowercase()) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/heic" -> "heic"
        "image/heif" -> "heif"
        "image/svg+xml" -> "svg"
        "application/pdf" -> "pdf"
        "text/plain" -> "txt"
        "text/html" -> "html"
        "text/markdown" -> "md"
        "text/csv" -> "csv"
        "application/json" -> "json"
        "application/zip" -> "zip"
        "video/mp4" -> "mp4"
        "video/quicktime" -> "mov"
        "video/webm" -> "webm"
        "audio/mpeg" -> "mp3"
        "audio/mp4" -> "m4a"
        "audio/ogg" -> "ogg"
        "audio/wav", "audio/x-wav" -> "wav"
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
        "application/vnd.oasis.opendocument.text" -> "odt"
        "application/epub+zip" -> "epub"
        else -> null
    }
}
