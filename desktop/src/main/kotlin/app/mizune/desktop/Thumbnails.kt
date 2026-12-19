package app.mizune.desktop

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.sun.jna.Pointer
import app.mizune.desktop.mpv.MpvLib
import app.mizune.servers.MediaServer
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerKind
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Library thumbnails: one frame per video, decoded by a headless mpv (`--vo=image`) on a single
 * background thread and kept as JPEGs in the cache. Unlike Android, libmpv allows several
 * handles per process, so this never has to wait for the player.
 *
 * A [ServerVideo]'s is the artwork its media server has for it, asked of [server] once and kept in
 * the same place. Its video is never read.
 */
class Thumbnails(cacheDir: File, private val server: (ServerAccount) -> MediaServer? = { null }) {
    private val directory = File(cacheDir, "thumbnails").apply { mkdirs() }
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "thumbnails").apply { isDaemon = true } }
    // apart from the frames, so that a server that's slow to answer holds none of them up
    private val artworkWorkers = Executors.newFixedThreadPool(3) { Thread(it, "artwork").apply { isDaemon = true } }
    private val queued = HashSet<String>()
    private val memory = object : LinkedHashMap<String, Frame>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Frame>) = size > 200
    }

    // large frames are a few megabytes each in memory, so only the last few are kept there
    private val largeMemory = object : LinkedHashMap<String, Frame>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Frame>) = size > 4
    }

    /** A thumbnail and the position it was taken at: 0 for a video's own frame, which isn't taken again. */
    private class Frame(val image: ImageBitmap, val at: Double)

    /** Bumped when a video's thumbnail appears, so only that card recomposes. */
    val versions = mutableStateMapOf<String, Long>()

    /**
     * The thumbnail if it is in memory; otherwise null, and [request] or [requestLeftOff] will
     * fetch or make it. [leftOff] for the frame from where the video was left, else its own.
     */
    fun cached(video: Video, leftOff: Boolean = false): ImageBitmap? = synchronized(memory) { memory[keyOf(video, leftOff)]?.image }

    /** The large frame from where [video] was left, if it is in memory; [requestLarge] fetches or makes it. */
    fun large(video: Video): ImageBitmap? = synchronized(largeMemory) { largeMemory[largeKey(video)]?.image }

    /** Loads [video]'s own thumbnail from disk, or generates it from [start] (an mpv position). It's kept as it is from then on. */
    fun request(video: Video, start: String) = load(video, keyOf(video, leftOff = false)) {
        fileFor(video, 0.0).also { if (!it.exists()) make(video, it, start) }
    }

    /**
     * Loads or generates the frame [at] seconds into [video], where it was left, for Continue
     * watching. It's kept beside the video's own thumbnail, and taken again once the video has
     * been watched more than [CLOSE] seconds past it.
     */
    fun requestLeftOff(video: Video, at: Double) {
        if (video is ServerVideo) return request(video, "")
        if (synchronized(memory) { memory[keyOf(video, true)] }?.let { close(it.at, at) } == true) return
        load(video, keyOf(video, leftOff = true)) {
            val taken = leftOffFrames(video)
            taken.firstOrNull { close(atOf(it), at) } ?: fileFor(video, at).also { file ->
                make(video, file, at.toString())
                // the old frame stays until the new one is there
                if (file.exists()) taken.forEach(File::delete)
            }
        }
    }

    /**
     * As [requestLeftOff], at [LARGE_WIDTH] wide, for the pictures across the top of the library
     * and its folders; [at] 0 for one never started, which has its own frame, a fifth of the way in.
     * A video's older large frame goes once a new one is taken, and only the last [LARGE_KEPT] stay.
     */
    fun requestLarge(video: Video, position: Double) {
        // artwork is the same wherever the video was left
        val at = if (video is ServerVideo) 0.0 else position
        if (synchronized(largeMemory) { largeMemory[largeKey(video)] }?.let { close(it.at, at) } == true) return
        load(video, largeKey(video), largeMemory) {
            val name = nameOf(video) + LARGE + "@"
            val taken = directory.listFiles { file -> file.name.startsWith(name) }.orEmpty().toList()
            taken.firstOrNull { close(atOf(it), at) }?.also { it.setLastModified(System.currentTimeMillis()) }
                ?: File(directory, name + "${at.toLong()}.jpg").also { file ->
                    make(video, file, if (at > 0) at.toString() else "20%", width = LARGE_WIDTH, quality = LARGE_QUALITY)
                    if (file.exists()) {
                        taken.forEach(File::delete)
                        directory.listFiles { other -> other.name.contains(LARGE + "@") }.orEmpty()
                            .sortedByDescending(File::lastModified).drop(LARGE_KEPT).forEach(File::delete)
                    }
                }
        }
    }

    private fun load(video: Video, key: String, into: LinkedHashMap<String, Frame> = memory, frame: () -> File) {
        synchronized(queued) { if (!queued.add(key)) return }
        (if (video is ServerVideo) artworkWorkers else worker).execute {
            try {
                val file = frame()
                val image = runCatching { Image.makeFromEncoded(file.readBytes()).toComposeImageBitmap() }.getOrNull()
                    ?: return@execute
                synchronized(into) { into[key] = Frame(image, atOf(file)) }
                // one at a time: two threads' snapshots writing the map at once would conflict
                synchronized(versions) { Snapshot.withMutableSnapshot { versions[video.key] = System.nanoTime() } }
            } finally {
                synchronized(queued) { queued.remove(key) }
            }
        }
    }

    private fun keyOf(video: Video, leftOff: Boolean) = when (video) {
        is LocalVideo -> if (leftOff) video.key + "@" else video.key
        is ServerVideo -> "${video.key}|${video.item.imageTag}"
    }

    private fun largeKey(video: Video) = keyOf(video, leftOff = false) + LARGE

    private fun close(a: Double, b: Double) = kotlin.math.abs(a - b) <= CLOSE

    // a replaced or re-encoded file gets a new thumbnail, as does an item whose picture changes
    private fun nameOf(video: Video): String = when (video) {
        is LocalVideo -> video.file.let { hash("${it.path}|${it.length()}|${it.lastModified()}") }
        is ServerVideo -> hash("${video.account.id}|${video.item.id}|${video.item.imageTag.orEmpty()}")
    }

    private fun make(video: Video, out: File, start: String, width: Int = 480, quality: Int = 82) = when (video) {
        is LocalVideo -> generate(video, out, start, width, quality)
        is ServerVideo -> fetch(video, out, width, quality)
    }

    /** The server's artwork for [video], no wider than [width], as a JPEG at [out]; nothing if it has none. */
    private fun fetch(video: ServerVideo, out: File, width: Int, quality: Int) {
        // Jellyfin says when there's no picture; Plex is asked either way
        if (video.account.kind == ServerKind.Jellyfin && !video.item.hasImage) return
        val bytes = runCatching { server(video.account)?.image(video.item.id, width) }.getOrNull() ?: return
        val image = runCatching { Image.makeFromEncoded(bytes) }.getOrNull() ?: return
        val scaled = Surface.makeRasterN32Premul(
            minOf(width, image.width),
            (image.height.toLong() * minOf(width, image.width) / image.width).toInt().coerceAtLeast(1),
        )
        scaled.canvas.drawImageRect(
            image,
            Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
            Rect.makeWH(scaled.width.toFloat(), scaled.height.toFloat()),
            SamplingMode.MITCHELL,
            null,
            true,
        )
        val jpeg = scaled.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG, quality) ?: return
        // whole or not at all, as it's kept from then on
        val part = File(out.path + ".part").apply { writeBytes(jpeg.bytes) }
        if (!part.renameTo(out)) part.delete()
    }

    /** Where a frame taken [at] seconds in goes: the position follows an @ in its name; 0 is the video's own. */
    private fun fileFor(video: Video, at: Double) =
        File(directory, nameOf(video) + (if (at > 0) "@${at.toLong()}" else "") + ".jpg")

    private fun leftOffFrames(video: Video): List<File> {
        val name = nameOf(video)
        return directory.listFiles { file -> file.name.startsWith("$name@") }.orEmpty().toList()
    }

    private fun atOf(file: File) = file.nameWithoutExtension.substringAfter('@', "0").toDoubleOrNull() ?: 0.0

    private fun generate(video: Video, out: File, start: String, width: Int, quality: Int) {
        val lib = MpvLib.INSTANCE
        val outputDir = File(directory, "gen").apply { deleteRecursively(); mkdirs() }
        val handle: Pointer = lib.mpv_create() ?: return
        try {
            listOf(
                "config" to "no", "terminal" to "no",
                "vo" to "image", "vo-image-outdir" to outputDir.path,
                "vo-image-format" to "jpg", "vo-image-jpeg-quality" to quality.toString(),
                "vf" to "scale=$width:-2", "audio" to "no", "sub" to "no",
                "hwdec" to "no", "start" to start, "frames" to "1", "keep-open" to "no",
            ).forEach { (name, value) -> lib.mpv_set_option_string(handle, name, value) }
            if (lib.mpv_initialize(handle) < 0) return
            lib.mpv_command(handle, arrayOf("loadfile", video.source, null))
            val frame = waitForFrame(outputDir) ?: return
            frame.renameTo(out)
        } finally {
            lib.mpv_terminate_destroy(handle)
            outputDir.deleteRecursively()
        }
    }

    /** vo=image writes 00000001.jpg once the frame is decoded. */
    private fun waitForFrame(dir: File, timeoutMs: Long = 15_000): File? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val file = dir.listFiles()?.firstOrNull { it.length() > 0 }
            if (file != null) {
                // let the write finish before reading it
                var size = -1L
                while (size != file.length()) {
                    size = file.length()
                    Thread.sleep(60)
                }
                return file
            }
            Thread.sleep(80)
        }
        return null
    }

    private companion object {
        /** How far, in seconds, a frame may be from where the video was left before it's taken again; the phone's too. */
        const val CLOSE = 30.0

        /** A large frame's name has this after the video's, before the @ and its position. */
        const val LARGE = "-large"
        const val LARGE_WIDTH = 1920
        /** Seen across the whole window, so compressed less than a card's. */
        const val LARGE_QUALITY = 92
        /** How many large frames stay on disk: one for the top of the library and each show looked at lately. */
        const val LARGE_KEPT = 24
    }

    private fun hash(value: String): String =
        MessageDigest.getInstance("SHA-1").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
}
