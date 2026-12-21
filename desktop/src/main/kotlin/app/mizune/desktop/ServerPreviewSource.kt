package app.mizune.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import app.mizune.servers.MediaServer
import app.mizune.servers.Playback
import app.mizune.servers.PreviewCrop
import app.mizune.servers.ServerPreviews
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Rect

/**
 * Pictures of a media server's video: the server's own, and none where it hasn't made any. The
 * video itself is never read for them. [from] gives the server and what it said of the video, or
 * null while that isn't known yet. What's been fetched is kept in memory while the video is up.
 */
internal class ServerPreviewSource(private val from: () -> Pair<MediaServer, Playback>?) : PreviewSource {
    private var previews: ServerPreviews? = null
    private var asked = false
    private var failedAt: Long? = null
    /** JPEGs as fetched, the least recently used first. */
    private val fetched = LinkedHashMap<Int, ByteArray>(16, 0.75f, true)
    /** The last few decoded, as a sheet holds many pictures and takes a moment to decode. */
    private val decoded = object : LinkedHashMap<Int, Image>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Image>) = size > DECODED
    }

    override fun picture(seconds: Double, width: Int): ImageBitmap? {
        // a server that just failed isn't asked again for every point the pointer passes
        failedAt?.let { if (System.nanoTime() - it < RETRY_NANOS) return null }
        try {
            if (!asked) {
                val (server, playback) = from() ?: return null
                previews = server.previews(playback, width)
                asked = true
            }
            val previews = previews ?: return null
            val spot = previews.at(seconds)
            val image = decoded[spot.image] ?: jpeg(previews, spot.image)?.let { bytes ->
                decode(bytes).also { decoded[spot.image] = it }
            } ?: return null
            failedAt = null
            return cut(image, spot.crop)
        } catch (e: Exception) {
            failedAt = System.nanoTime()
            throw e
        }
    }

    /** [bytes] decoded here and now, so it isn't done again for each picture cut from it. */
    private fun decode(bytes: ByteArray): Image {
        val bitmap = Bitmap.makeFromImage(Image.makeFromEncoded(bytes))
        bitmap.setImmutable()
        return Image.makeFromBitmap(bitmap)
    }

    private fun jpeg(previews: ServerPreviews, number: Int): ByteArray? {
        fetched[number]?.let { return it }
        val bytes = previews.image(number) ?: return null
        fetched[number] = bytes
        var total = fetched.values.sumOf { it.size.toLong() }
        val eldest = fetched.values.iterator()
        while (total > KEEP_BYTES && fetched.size > 1) {
            total -= eldest.next().size
            eldest.remove()
        }
        return bytes
    }

    /** The [crop] of [image] as a picture of its own, or all of it; null if the crop misses it. */
    private fun cut(image: Image, crop: PreviewCrop?): ImageBitmap? {
        val x = crop?.x ?: 0
        val y = crop?.y ?: 0
        val width = minOf(crop?.width ?: image.width, image.width - x)
        val height = minOf(crop?.height ?: image.height, image.height - y)
        if (width <= 0 || height <= 0) return null
        val bitmap = Bitmap().apply { allocPixels(ImageInfo.makeN32Premul(width, height)) }
        Canvas(bitmap).drawImageRect(
            image,
            Rect.makeXYWH(x.toFloat(), y.toFloat(), width.toFloat(), height.toFloat()),
            Rect.makeWH(width.toFloat(), height.toFloat()),
        )
        bitmap.setImmutable()
        return bitmap.asComposeImageBitmap()
    }

    private companion object {
        const val DECODED = 2
        const val KEEP_BYTES = 24L * 1024 * 1024
        const val RETRY_NANOS = 30_000_000_000L
    }
}
