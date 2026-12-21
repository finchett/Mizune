package app.mizune.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import app.mizune.servers.MediaServer
import app.mizune.servers.Playback
import app.mizune.servers.PreviewCrop
import app.mizune.servers.ServerPreviews

/**
 * Pictures of a media server's video for over the seek bar: the server's own, and none where it
 * hasn't made any. The video itself is never read for them. [from] gives the server and what it
 * said of the video, or null while that isn't known yet. What's been fetched is kept in memory
 * while the video is up. The calls block.
 */
class ServerPreviewSource(private val from: () -> Pair<MediaServer, Playback>?) {
    private var previews: ServerPreviews? = null
    private var asked = false
    private var failedAt: Long? = null

    /** JPEGs as fetched, up to [KEEP_BYTES] of them. */
    private val fetched = object : LruCache<Int, ByteArray>(KEEP_BYTES) {
        override fun sizeOf(key: Int, value: ByteArray) = value.size
    }

    /** The last few decoded, as a sheet holds many pictures and takes a moment to decode. */
    private val decoded = LruCache<Int, Bitmap>(DECODED)

    /** The picture for [seconds] in, from a sheet or picture [width] pixels wide or so; null if there isn't one. */
    @Synchronized
    fun picture(seconds: Double, width: Int): Bitmap? {
        // a server that just failed isn't asked again for every point the finger passes
        failedAt?.let { if (System.nanoTime() - it < RETRY_NANOS) return null }
        try {
            if (!asked) {
                val (server, playback) = from() ?: return null
                previews = server.previews(playback, width)
                asked = true
            }
            val previews = previews ?: return null
            val spot = previews.at(seconds)
            val image = decoded.get(spot.image) ?: (fetched.get(spot.image) ?: previews.image(spot.image)?.also { fetched.put(spot.image, it) })
                ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                ?.also { decoded.put(spot.image, it) }
                ?: return null
            failedAt = null
            return cut(image, spot.crop)
        } catch (e: Exception) {
            failedAt = System.nanoTime()
            throw e
        }
    }

    /** The [crop] of [image] as a picture of its own, or all of it; null if the crop misses it. */
    private fun cut(image: Bitmap, crop: PreviewCrop?): Bitmap? {
        val x = crop?.x ?: 0
        val y = crop?.y ?: 0
        val width = minOf(crop?.width ?: image.width, image.width - x)
        val height = minOf(crop?.height ?: image.height, image.height - y)
        if (width <= 0 || height <= 0) return null
        return Bitmap.createBitmap(image, x, y, width, height)
    }

    private companion object {
        const val DECODED = 2
        const val KEEP_BYTES = 24 * 1024 * 1024
        const val RETRY_NANOS = 30_000_000_000L
    }
}
