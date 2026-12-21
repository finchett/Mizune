package app.mizune.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * Library thumbnails: a frame from each video, decoded by mpv, kept under its URI. Continue
 * watching's frame from where a video was left has a key of its own.
 */
class ThumbnailStore(context: Context) {
    private val directory = File(context.cacheDir, "thumbnails").apply { mkdirs() }

    /** Decoded thumbnails, so scrolling never re-decodes or touches the disk. */
    private val cache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    /**
     * Bumped when a thumbnail changes. Snapshot state, so only the card for that video
     * recomposes — and no disk I/O happens during layout.
     */
    val versions = mutableStateMapOf<String, Long>()

    fun save(videoUri: String, bitmap: Bitmap) {
        runCatching {
            file(videoUri).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it) }
            cache.put(videoUri, bitmap)
            Snapshot.withMutableSnapshot { versions[videoUri] = System.currentTimeMillis() }
        }
    }

    /**
     * A media server's picture for an item, asked for with [fetch] once and kept under [key] like a
     * frame, no wider than [width]; null where it has none, or another call is on its way to
     * keeping it, which then changes [versions].
     */
    suspend fun artwork(key: String, width: Int, fetch: () -> ByteArray?): Bitmap? = withContext(Dispatchers.IO) {
        load(key)?.let { return@withContext it }
        if (!asking.add(key)) return@withContext null
        try {
            slots.withPermit {
                val bytes = fetch() ?: return@withPermit null
                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withPermit null
                val bitmap = if (decoded.width > width) {
                    Bitmap.createScaledBitmap(decoded, width, (decoded.height.toLong() * width / decoded.width).toInt().coerceAtLeast(1), true)
                } else {
                    decoded
                }
                save(key, bitmap)
                bitmap
            }
        } finally {
            asking.remove(key)
        }
    }

    /** Pictures being asked for, and how many may be at once: a slow server shouldn't hold up the rest. */
    private val asking: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val slots = Semaphore(3)

    /** Cached bitmap if there is one; call [load] off the main thread otherwise. */
    fun cached(videoUri: String): Bitmap? = cache.get(videoUri)

    fun load(videoUri: String): Bitmap? {
        cache.get(videoUri)?.let { return it }
        val file = file(videoUri)
        if (!file.exists()) return null
        // hardware bitmaps live on the GPU: no per-frame upload while scrolling
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE }
        val bitmap = runCatching { BitmapFactory.decodeFile(file.path, options) }.getOrNull()
            ?: runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
            ?: return null
        cache.put(videoUri, bitmap)
        return bitmap
    }

    /** Whether a thumbnail exists, for deciding what still needs generating (off the main thread). */
    fun exists(videoUri: String): Boolean = cache.get(videoUri) != null || file(videoUri).exists()

    private fun file(videoUri: String) = File(directory, hash(videoUri) + ".jpg")

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-1").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
}
