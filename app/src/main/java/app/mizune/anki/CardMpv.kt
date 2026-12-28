package app.mizune.anki

import android.content.Context
import android.net.Uri
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.util.Locale

/** A second, headless mpv decodes a line for a card without interrupting playback. */
internal object CardMpv {
    fun run(context: Context, video: Uri, start: Double, end: Double, options: List<Pair<String, String>>): Boolean =
        openVideo(context, video) { path ->
            run(path, options + listOf("hr-seek" to "yes", "start" to seconds(start), "end" to seconds(end)))
        }

    /** mpv gets a descriptor for content:// videos, opened here, rather than the player's content access. */
    private fun <T> openVideo(context: Context, uri: Uri, block: (String) -> T): T {
        // a media server's video is read through the proxy, whose whole address mpv needs
        if (uri.scheme == "http" || uri.scheme == "https") return block(uri.toString())
        if (uri.scheme != "content") return block(uri.path ?: uri.toString())
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: error("Cannot open the video")
        return descriptor.use { block("fd://${it.fd}") }
    }

    // mpv reads a decimal point whatever the locale writes
    private fun seconds(value: Double) = String.format(Locale.ROOT, "%.3f", value.coerceAtLeast(0.0))

    /** Plays [path] headless with [options] until the file ends. */
    private fun run(path: String, options: List<Pair<String, String>>, timeoutMs: Long = 30_000): Boolean {
        val lib = Mpv.INSTANCE
        val handle = lib.mpv_create() ?: error("mpv_create failed")
        try {
            // idle once: with no, mpv can find its playlist empty and quit before loadfile gives it the video
            (listOf("config" to "no", "terminal" to "no", "keep-open" to "no", "idle" to "once") + options)
                .forEach { (name, value) -> lib.mpv_set_option_string(handle, name, value) }
            check(lib.mpv_initialize(handle) >= 0) { "mpv_initialize failed" }
            if (lib.mpv_command(handle, arrayOf("loadfile", path, null)) < 0) return false
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                val event = lib.mpv_wait_event(handle, 0.25)
                when (event.getInt(0)) {
                    EVENT_SHUTDOWN -> return false
                    // mpv_event.data points at mpv_event_end_file, whose first field is the reason.
                    EVENT_END_FILE -> return event.getPointer(16)?.getInt(0) == END_FILE_REASON_EOF
                }
            }
            return false
        } finally {
            lib.mpv_terminate_destroy(handle)
        }
    }

    private const val EVENT_SHUTDOWN = 1
    private const val EVENT_END_FILE = 7
    private const val END_FILE_REASON_EOF = 0

    /** The few libmpv client calls a headless run needs; the library is the one the player loaded. */
    @Suppress("FunctionName")
    private interface Mpv : Library {
        fun mpv_create(): Pointer?
        fun mpv_initialize(handle: Pointer): Int
        fun mpv_terminate_destroy(handle: Pointer)
        fun mpv_set_option_string(handle: Pointer, name: String, value: String): Int
        fun mpv_command(handle: Pointer, args: Array<String?>): Int
        fun mpv_wait_event(handle: Pointer, timeout: Double): Pointer

        companion object {
            val INSTANCE: Mpv by lazy { Native.load("mpv", Mpv::class.java) }
        }
    }
}
