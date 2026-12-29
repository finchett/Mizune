package app.mizune.subs.sync

import app.mizune.subs.ChosenSubtitles
import app.mizune.subs.SubtitleTrack
import java.io.File
import java.security.MessageDigest

/**
 * How each of a video's subtitle tracks was lined up with it, by the track's key: an embedded
 * track, a file beside the video or one chosen for it alike. Kept in [folder], apart from the
 * tracks, which stay as they are, so lining one up can be undone.
 */
class TrackTimings(private val folder: File) {
    /** How a track was lined up with its video. */
    sealed interface Timing {
        data object NotTried : Timing
        /** Nothing fit clearly enough: it plays as it came. */
        data object Unsure : Timing
        data class Moved(val result: SubtitleSync.Result) : Timing
    }

    fun get(videoKey: String, track: String): Timing {
        val text = runCatching { file(videoKey, track).readText() }.getOrNull() ?: return Timing.NotTried
        if (text.trim() == UNSURE) return Timing.Unsure
        return SubtitleSync.Result.decode(text)?.let(Timing::Moved) ?: Timing.NotTried
    }

    /** Keeps how [track] was lined up: [result], or null when nothing fit clearly enough to move it. */
    fun set(videoKey: String, track: String, result: SubtitleSync.Result?) {
        val file = file(videoKey, track)
        file.parentFile.mkdirs()
        file.writeText(result?.encode() ?: UNSURE)
    }

    /** Forgets how [track] was lined up, so it plays as it came. */
    fun clear(videoKey: String, track: String) {
        file(videoKey, track).delete()
    }

    /**
     * [track] as it was lined up, or as it is when it wasn't moved. A track read from pictures is
     * left as it is: its lines' text fills in by their place in it.
     */
    fun timed(videoKey: String, track: SubtitleTrack): SubtitleTrack {
        if (track.pictures != null) return track
        val moved = get(videoKey, track.key) as? Timing.Moved ?: return track
        return track.copy(cues = moved.result.apply(track.cues))
    }

    /** Older versions kept a chosen file's correction under its filename. Move it before adding any new files. */
    @Synchronized
    fun separateChosen(videoKey: String, chosen: ChosenSubtitles) {
        val done = File(dir(videoKey), ".chosen")
        if (done.exists()) return
        for (track in chosen.files(videoKey)) {
            val old = file(videoKey, track.name)
            val target = file(videoKey, SubtitleTrack.chosenKey(track.name))
            if (old.exists() && !target.exists() && !old.renameTo(target)) return
        }
        done.parentFile.mkdirs()
        done.createNewFile()
    }

    /** What the video's tracks' timings are, which changes when any is lined up or undone. */
    fun identities(videoKey: String): List<String> =
        dir(videoKey).listFiles().orEmpty().filter { it.extension == "sync" }.sortedBy { it.name }.map { "${it.name}|${it.lastModified()}" }

    private fun dir(videoKey: String) = File(folder, hash(videoKey))

    private fun file(videoKey: String, track: String) = File(dir(videoKey), hash(track) + ".sync")

    private companion object {
        const val UNSURE = "unsure"

        fun hash(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
    }
}
