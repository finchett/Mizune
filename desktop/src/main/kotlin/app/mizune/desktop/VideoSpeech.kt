package app.mizune.desktop

import app.mizune.desktop.mpv.MpvLib
import app.mizune.subs.sync.SpeechDetector
import java.io.File
import java.io.RandomAccessFile

/**
 * Where speech is in a video's sound, for lining subtitles up with it: a second mpv, with no
 * picture and no clock, writes the sound out as 16 kHz mono samples as fast as it can decode
 * them, and [SpeechDetector] reads them as they come. A 24-minute episode takes a few seconds.
 */
internal object VideoSpeech {
    /** [source] (a file or a stream's address)'s speech, 100 times a second, in the language [languages] (mpv's alang) first. Blocks. */
    fun listen(source: String, languages: String, scratch: File, timeoutMs: Long = 10 * 60_000): FloatArray? {
        val lib = MpvLib.INSTANCE
        scratch.mkdirs()
        val pcm = File.createTempFile("speech", ".pcm", scratch)
        val handle = lib.mpv_create() ?: return null
        val detector = SpeechDetector(RATE)
        try {
            listOf(
                // idle once: with no, mpv can find its playlist empty and quit before loadfile
                "config" to "no", "terminal" to "no", "idle" to "once", "keep-open" to "no",
                "load-scripts" to "no", "ytdl" to "no", "resume-playback" to "no",
                "vid" to "no", "sid" to "no", "audio-display" to "no",
                "alang" to languages,
                "ao" to "pcm", "ao-pcm-file" to pcm.path, "ao-pcm-waveheader" to "no",
                "audio-format" to "s16", "audio-samplerate" to RATE.toString(), "audio-channels" to "mono",
                // as fast as it decodes, not as it'd play
                "untimed" to "yes",
            ).forEach { (name, value) -> lib.mpv_set_option_string(handle, name, value) }
            if (lib.mpv_initialize(handle) < 0) return null
            lib.mpv_command(handle, arrayOf("loadfile", source, null))
            val deadline = System.currentTimeMillis() + timeoutMs
            var read = 0L
            RandomAccessFile(pcm, "r").use { input ->
                val buffer = ByteArray(64 * 1024)
                val samples = ShortArray(buffer.size / 2)
                fun drain() {
                    while (true) {
                        // only whole samples
                        val available = ((input.length() - read) / 2 * 2).toInt().coerceAtMost(buffer.size)
                        if (available <= 0) return
                        input.seek(read)
                        input.readFully(buffer, 0, available)
                        read += available
                        for (i in 0 until available / 2) {
                            samples[i] = ((buffer[2 * i].toInt() and 0xFF) or (buffer[2 * i + 1].toInt() shl 8)).toShort()
                        }
                        detector.feed(samples, available / 2)
                    }
                }
                while (System.currentTimeMillis() < deadline) {
                    val event = lib.mpv_wait_event(handle, 0.2)
                    drain()
                    when (event.getInt(0)) {
                        EVENT_END_FILE, EVENT_SHUTDOWN -> {
                            drain()
                            return detector.finish().takeIf { it.size > SpeechDetector.FRAMES_PER_SECOND * 30 }
                        }
                    }
                }
            }
            return null
        } finally {
            lib.mpv_terminate_destroy(handle)
            pcm.delete()
        }
    }

    private const val RATE = 16000
    private const val EVENT_SHUTDOWN = 1
    private const val EVENT_END_FILE = 7
}
