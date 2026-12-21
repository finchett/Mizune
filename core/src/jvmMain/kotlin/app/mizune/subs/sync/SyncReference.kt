package app.mizune.subs.sync

import app.mizune.subs.Cue
import app.mizune.subs.SubtitleTrack
import java.io.File
import java.security.MessageDigest

/** What a chosen subtitle file is lined up against: the video's own timing, from a track of its own, or else its sound. */
object SyncReference {
    /**
     * The video's own track to time against, of [tracks]: not one of the files [chosen] for it,
     * not signs and songs, and with enough lines; the fullest. Its language doesn't matter, as a
     * track in another language is timed to the same speech.
     */
    fun track(tracks: List<SubtitleTrack>, chosen: Collection<String>): SubtitleTrack? = tracks
        .filter { it.name !in chosen }
        .filter { track -> SIGNS.none { track.name.contains(it, ignoreCase = true) } }
        .map { it to it.cues.count { cue -> !cue.sign } }
        .filter { (_, lines) -> lines >= MIN_LINES }
        .maxByOrNull { (_, lines) -> lines }
        ?.first

    /** The video's timing, 100 times a second ([signal]), and what it's from: [against] is "" for its speech, or a track's name. */
    class Timing(val signal: FloatArray, val against: String = "", val studyCues: List<Cue>? = null)

    /** The video's timing: from [track] when there is one, or else from [speech], its sound (which may be slow). */
    fun of(tracks: List<SubtitleTrack>, chosen: Collection<String>, speech: () -> FloatArray?): Timing? =
        track(tracks, chosen)?.let { Timing(SubtitleSync.timing(it.cues), it.name) } ?: speech()?.let(::Timing)

    private val SIGNS = listOf("sign", "song", "forced")
    private const val MIN_LINES = 40
}

/** Each video's speech, as [SpeechDetector] found it, kept so its sound is only listened to once. */
class SpeechCache(private val dir: File) {
    /** [identity]'s speech if it's been listened to already, or null; quick. */
    fun cached(identity: String): FloatArray? =
        runCatching { File(dir, hash(identity)).readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { bytes ->
            FloatArray(bytes.size) { (bytes[it].toInt() and 0xFF) / 255f }
        }

    /** [identity]'s speech, kept, or [listen]'s, which is kept for next time; null when there's none. */
    fun get(identity: String, listen: () -> FloatArray?): FloatArray? {
        val file = File(dir, hash(identity))
        cached(identity)?.let { return it }
        val speech = listen() ?: return null
        runCatching {
            dir.mkdirs()
            val part = File(dir, file.name + ".part")
            part.writeBytes(ByteArray(speech.size) { (speech[it].coerceIn(0f, 1f) * 255).toInt().toByte() })
            part.renameTo(file)
        }
        return speech
    }

    private fun hash(key: String): String =
        MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
}
