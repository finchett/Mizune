package app.mizune.desktop

import com.sun.jna.Pointer
import app.mizune.anki.FileCardMedia
import app.mizune.anki.MinedWord
import app.mizune.desktop.mpv.MpvLib
import java.io.File
import java.util.Locale

/**
 * The sentence audio and screenshot of a card, each cut by its own headless mpv from the video
 * file (not from what the player shows), so the player carries on undisturbed.
 */
object VideoClips {

    /** [start]..[end] of the video's audio as mono Opus in Ogg: about 4 KB a second. */
    fun audioClip(source: String, start: Double, end: Double, audioTrack: String?, out: File): Boolean = run(
        source, out,
        listOf(
            "o" to out.path, "of" to "ogg", "oac" to "libopus", "oacopts" to "b=32k",
            "audio-channels" to "mono", "vid" to "no", "sid" to "no",
            "start" to seconds(start), "end" to seconds(end),
        ) + listOfNotNull(audioTrack?.takeIf { it.all(Char::isDigit) }?.let { "aid" to it }),
    )

    /**
     * The frame at [at], [height] pixels tall, as AVIF: around 10 KB at 360p where a JPEG of the
     * same frame is 50. (The ffmpeg in mpv's builds has no WebP encoder; AVIF shows in Anki's
     * webview and on AnkiDroid and AnkiMobile.)
     */
    fun screenshot(source: String, at: Double, height: Int, out: File): Boolean {
        val dir = File(out.parentFile, out.nameWithoutExtension + ".frames").apply { deleteRecursively(); mkdirs() }
        try {
            run(
                source, null,
                listOf(
                    "vo" to "image", "vo-image-outdir" to dir.path, "vo-image-format" to "avif",
                    "vo-image-avif-opts" to "usage=allintra,crf=36,cpu-used=8",
                    "vf" to "scale=-2:$height", "audio" to "no", "sid" to "no", "hwdec" to "no",
                    "hr-seek" to "yes", "start" to seconds(at), "frames" to "1",
                ),
            )
            val frame = dir.listFiles()?.firstOrNull { it.length() > 0 } ?: return false
            out.delete()
            return frame.renameTo(out)
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * [start]..[end] as an animated AVIF, 10 frames a second and [height] pixels tall: about
     * 15–60 KB a second depending on motion, and it plays in Anki like a GIF. Long lines are cut at [MAX_ANIMATION] seconds.
     */
    fun animation(source: String, start: Double, end: Double, height: Int, out: File): Boolean = run(
        source, out,
        listOf(
            "o" to out.path, "of" to "avif", "ovc" to "libaom-av1",
            "ovcopts" to "crf=50,cpu-used=8,usage=realtime,row-mt=1",
            "vf" to "fps=10,scale=-2:$height", "aid" to "no", "sid" to "no", "hwdec" to "no",
            "start" to seconds(start), "end" to seconds(minOf(end, start + MAX_ANIMATION)),
        ),
        timeoutMs = 60_000,
    )

    private const val MAX_ANIMATION = 10.0

    /** A card's media from [video]: the line's audio, and the line animated or the frame at [frameAt]. */
    class ForCard(
        private val settings: Settings,
        /** The video's file, or its address at [ServerStream]'s proxy. */
        private val source: String,
        private val audioTrack: String?,
        private val frameAt: Double,
        mediaDir: File,
    ) : FileCardMedia(mediaDir) {
        override fun audio(word: MinedWord, out: File): Boolean {
            val padding = settings.ankiAudioPadding
            return audioClip(source, word.start - padding, word.end + padding, audioTrack, out)
        }

        override fun image(word: MinedWord, base: File): File? {
            val out = File(base.path + ".avif")
            val made = if (settings.ankiImageAnimated) animation(source, word.start, word.end, settings.ankiImageHeight, out)
            else screenshot(source, frameAt, settings.ankiImageHeight, out)
            return out.takeIf { made }
        }
    }

    // mpv reads a decimal point whatever the system's locale writes
    private fun seconds(value: Double) = String.format(Locale.ROOT, "%.3f", value.coerceAtLeast(0.0))

    /** Plays [source] headless with [options] until the file ends; true if [out] then has data. */
    private fun run(source: String, out: File?, options: List<Pair<String, String>>, timeoutMs: Long = 20_000): Boolean {
        val lib = MpvLib.INSTANCE
        out?.delete()
        val handle: Pointer = lib.mpv_create() ?: return false
        try {
            // over the network, read the seconds asked for and no further ahead
            val network = if (source.startsWith("http://")) listOf("cache" to "no") else emptyList()
            // idle once: with no, mpv can find its playlist empty and quit before loadfile gives it the video
            (listOf("config" to "no", "terminal" to "no", "keep-open" to "no", "idle" to "once") + network + options)
                .forEach { (name, value) -> lib.mpv_set_option_string(handle, name, value) }
            if (lib.mpv_initialize(handle) < 0) return false
            lib.mpv_command(handle, arrayOf("loadfile", source, null))
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                when (lib.mpv_wait_event(handle, 0.25).getInt(0)) {
                    MpvLib.EVENT_END_FILE, MpvLib.EVENT_SHUTDOWN -> break
                }
            }
        } finally {
            // the encoder writes the end of the file as mpv shuts down
            lib.mpv_terminate_destroy(handle)
        }
        return out == null || out.length() > 0
    }
}
