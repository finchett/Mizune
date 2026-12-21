package app.mizune.servers

import java.io.ByteArrayOutputStream
import java.io.InputStream

/** A media server's own pictures of a video, for over the seek bar. */
interface ServerPreviews {
    /** Where the picture for [seconds] into the video is. Doesn't ask the server. */
    fun at(seconds: Double): PreviewSpot

    /** The JPEG numbered [image], or null if the server hasn't it. Blocks, and throws [ServerException]. */
    fun image(image: Int): ByteArray?
}

/** One preview picture: the JPEG numbered [image] ([ServerPreviews.image]), or the [crop] of it. */
data class PreviewSpot(val image: Int, val crop: PreviewCrop? = null)

/** A part of a picture, in its pixels. */
data class PreviewCrop(val x: Int, val y: Int, val width: Int, val height: Int)

/** The most taken of one JPEG, whether a sheet of thumbnails or a single picture. */
internal const val MAX_PREVIEW_IMAGE = 8 * 1024 * 1024

/** The most taken of a Plex index file. A larger one is read a picture at a time. */
internal const val MAX_PREVIEW_INDEX = 16 * 1024 * 1024

/**
 * Jellyfin's "trickplay" sheets: [count] thumbnails of [width] × [height], one every [interval]
 * milliseconds, laid out [columns] × [rows] to a sheet. The last sheet may be only part full.
 */
internal class TrickplayPreviews(
    private val width: Int,
    private val height: Int,
    private val columns: Int,
    private val rows: Int,
    private val count: Int,
    private val interval: Long,
    private val sheet: (Int) -> ByteArray?,
) : ServerPreviews {
    override fun at(seconds: Double): PreviewSpot {
        val thumbnail = (seconds.coerceAtLeast(0.0) * 1000 / interval).toLong().coerceAtMost(count - 1L).toInt()
        val within = thumbnail % (columns * rows)
        return PreviewSpot(
            thumbnail / (columns * rows),
            PreviewCrop(within % columns * width, within / columns * height, width, height),
        )
    }

    override fun image(image: Int): ByteArray? = sheet(image)
}

/** Plex's pictures asked for one at a time, one for every [STEP] seconds. */
internal class SinglePreviews(private val picture: (milliseconds: Long) -> ByteArray?) : ServerPreviews {
    override fun at(seconds: Double) = PreviewSpot((seconds.coerceAtLeast(0.0) / STEP).toInt())

    override fun image(image: Int): ByteArray? = picture(image * STEP * 1000L)

    private companion object {
        /** How far apart Plex takes them unless set otherwise. */
        const val STEP = 2
    }
}

/**
 * A BIF file, the index Plex makes of a video's pictures: a 64 byte header (magic, version, image
 * count, milliseconds to a timestamp's unit), then a (timestamp, offset) pair for each JPEG and one
 * more, stamped 0xFFFFFFFF, whose offset is where the last ends. All numbers are 32-bit,
 * little-endian.
 */
internal class BifPreviews private constructor(
    private val file: ByteArray,
    /** When each picture is from, in milliseconds. */
    private val times: LongArray,
    /** Where each picture starts, and last where the last one ends. */
    private val offsets: IntArray,
) : ServerPreviews {
    override fun at(seconds: Double): PreviewSpot {
        val found = times.binarySearch((seconds * 1000).toLong())
        // otherwise the one before where it would go
        return PreviewSpot(if (found >= 0) found else (-found - 2).coerceAtLeast(0))
    }

    override fun image(image: Int): ByteArray? =
        if (image in times.indices) file.copyOfRange(offsets[image], offsets[image + 1]) else null

    companion object {
        private const val HEADER = 64
        private const val END = 0xFFFFFFFFL
        private val MAGIC = byteArrayOf(0x89.toByte(), 'B'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 13, 10, 26, 10)

        /** [file] read as a BIF, or null if it isn't a whole one with any pictures. */
        fun parse(file: ByteArray): BifPreviews? {
            if (file.size < HEADER || MAGIC.indices.any { file[it] != MAGIC[it] }) return null
            fun number(at: Int): Long = (0..3).fold(0L) { sum, i -> sum or ((file[at + i].toLong() and 0xff) shl (8 * i)) }
            val count = number(12)
            // the entries, and the one that ends them
            if (count < 1 || count > (file.size - HEADER) / 8 - 1) return null
            val unit = number(16).takeIf { it > 0 } ?: 1000L
            val times = LongArray(count.toInt())
            val offsets = IntArray(times.size + 1)
            var previous = HEADER + 8L * offsets.size
            for (i in offsets.indices) {
                val time = number(HEADER + 8 * i)
                val offset = number(HEADER + 8 * i + 4)
                if ((time == END) != (i == times.size) || offset < previous || offset > file.size) return null
                if (i < times.size) times[i] = time * unit
                offsets[i] = offset.toInt()
                previous = offset
            }
            return BifPreviews(file, times, offsets)
        }
    }
}

/** The whole of this stream, or null if it holds more than [limit] bytes, of which no more are read. */
internal fun InputStream.readUpTo(limit: Int): ByteArray? {
    val all = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val read = read(buffer)
        if (read < 0) return all.toByteArray()
        if (all.size() + read.toLong() > limit) return null
        all.write(buffer, 0, read)
    }
}
