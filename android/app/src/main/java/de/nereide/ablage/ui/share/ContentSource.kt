package de.nereide.ablage.ui.share

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream

/** One shared file as the provider describes it. Uris stay strings so this is testable. */
data class SharedFile(
    val uri: String,
    val displayName: String?,
    val mime: String?,
    val size: Long,
)

/**
 * Reads shared content. An interface because everything above it — the whole
 * `ShareViewModel` — is then testable without a `ContentResolver`.
 */
interface ContentSource {
    fun describe(uri: String): SharedFile
    fun open(uri: String): InputStream

    /**
     * A down-sampled bitmap for the card's preview, or null when this uri is not
     * an image or cannot be decoded. Never the full-resolution image: a 12 MP
     * photo decoded whole is ~48 MB of heap for a 160 dp preview.
     *
     * @param maxPixels the longest edge the caller wants, in pixels
     *
     * The default is `null` so the JVM fakes stay Android-free — the whole point
     * of this interface is that `ShareViewModel` is testable without a
     * `ContentResolver`, and there is no `BitmapFactory` in a unit test.
     */
    fun thumbnail(uri: String, maxPixels: Int): Bitmap? = null
}

/**
 * The real one.
 *
 * When a provider will not say how large a file is, it is spooled into the cache
 * directory: JGit's object inserter needs the length up front, and a wrong length
 * writes a corrupt blob. Spooling is the exception, not the path a photo takes.
 */
class ResolverContentSource(context: Context) : ContentSource {

    private val appContext = context.applicationContext
    private val resolver = appContext.contentResolver
    private val spooled = mutableMapOf<String, File>()

    override fun describe(uri: String): SharedFile {
        val parsed = Uri.parse(uri)
        var displayName: String? = null
        var size: Long = -1
        resolver.query(parsed, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameColumn >= 0 && !cursor.isNull(nameColumn)) displayName = cursor.getString(nameColumn)
                    if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn)
                }
            }
        if (size < 0) size = spool(uri, parsed).length()
        return SharedFile(uri = uri, displayName = displayName, mime = resolver.getType(parsed), size = size)
    }

    override fun open(uri: String): InputStream =
        spooled[uri]?.inputStream()
            ?: requireNotNull(resolver.openInputStream(Uri.parse(uri))) { "cannot read $uri" }

    /**
     * Two passes: `inJustDecodeBounds` to learn the size without allocating, then
     * a decode with the power-of-two `inSampleSize` that brings the longest edge
     * under [maxPixels]. The stream is reopened for the second pass because a
     * content-provider stream is one-shot.
     *
     * A broken or unsupported image returns null. A preview must never be the
     * reason a share cannot be saved.
     */
    override fun thumbnail(uri: String, maxPixels: Int): Bitmap? {
        val parsed = Uri.parse(uri)
        if (resolver.getType(parsed)?.startsWith("image/") != true) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
            val longestEdge = maxOf(bounds.outWidth, bounds.outHeight)
            if (longestEdge <= 0) return null
            var sample = 1
            while (longestEdge / sample > maxPixels) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            open(uri).use { BitmapFactory.decodeStream(it, null, options) }
        } catch (e: Exception) {
            null
        }
    }

    private fun spool(uri: String, parsed: Uri): File {
        val target = File.createTempFile("share", null, appContext.cacheDir)
        requireNotNull(resolver.openInputStream(parsed)) { "cannot read $uri" }.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        spooled[uri] = target
        return target
    }
}
