package de.nereide.ablage.ui.share

import java.io.ByteArrayInputStream
import java.io.InputStream

/** Describes and opens fixed in-memory content, with no ContentResolver in sight. */
class FakeContentSource(private val files: Map<String, Triple<String?, String?, ByteArray>>) : ContentSource {

    val opened = mutableListOf<String>()

    override fun describe(uri: String): SharedFile {
        val (name, mime, bytes) = requireNotNull(files[uri]) { "no such fake uri: $uri" }
        return SharedFile(uri = uri, displayName = name, mime = mime, size = bytes.size.toLong())
    }

    override fun open(uri: String): InputStream {
        opened += uri
        return ByteArrayInputStream(files.getValue(uri).third)
    }
}
