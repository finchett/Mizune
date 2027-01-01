package app.mizune.servers

import app.mizune.subs.CuedTrack
import app.mizune.subs.EmbeddedSubtitleCache
import app.mizune.subs.HttpRangeSource
import app.mizune.subs.ImageSubtitleTrack
import app.mizune.subs.ImageSubtitles
import app.mizune.subs.MatroskaSubtitleExtractor
import app.mizune.subs.Mp4SubtitleExtractor
import app.mizune.subs.PictureIndex
import app.mizune.subs.RangeBudgetExceeded
import app.mizune.subs.RangeNotHonoured
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.WantedTrack

/** Why some of a server video's subtitles aren't there. */
enum class SubtitleProblem {
    Uncued,
    NotReadableContainer,
    NotMatroska,
    WholeVideo,
    TooMuch,
    Unfetched,
    Unreadable;

    fun message(server: String): String = when (this) {
        Uncued -> "Mizune can't read the subtitles inside this video, because the video file's index doesn't list them."
        NotReadableContainer -> "Mizune can only read subtitles inside a video on $server when the video is an MKV or MP4 file."
        NotMatroska -> "Mizune can only read picture subtitles inside a video on $server when the video is an MKV file."
        WholeVideo -> "$server sent the whole video when asked for part of it, so Mizune can't read the subtitles inside this video."
        TooMuch -> "Mizune stopped reading the subtitles inside this video, because finding them would have meant downloading too much of it."
        Unfetched -> "Mizune couldn't fetch this video's subtitles from $server."
        Unreadable -> "Mizune couldn't read the subtitles inside this video."
    }

    companion object {
        fun of(error: Throwable): SubtitleProblem = when {
            error is RangeNotHonoured && error.status == 200 -> WholeVideo
            error is RangeBudgetExceeded -> TooMuch
            error is IllegalStateException -> Unreadable
            else -> Unfetched
        }
    }
}

/** The video's file on its server, read a part at a time. */
fun Playback.ranges() = HttpRangeSource(url, headers)

val Playback.isMatroska: Boolean
    get() = container.orEmpty().lowercase().split(',').any { it == "mkv" || it == "webm" || it == "matroska" }

val Playback.isMp4: Boolean
    get() = container.orEmpty().lowercase().split(',').any { it == "mp4" || it == "m4v" || it == "mov" }

/**
 * [track] as it is found in the file. Its index counts the file's tracks, except that a server may
 * number files beside the video first.
 */
fun Playback.wanted(track: RemoteSubtitle) =
    WantedTrack(track.index - subtitles.count { it.external && it.index < track.index }, track.codec, track.language)

/**
 * The subtitles of media servers' videos, read for either app. [languages] gives the study and peek
 * languages, and [ocr] opens a picture track with the app's own text recognition, keeping what it
 * reads under the video's identity it is given. The calls block.
 */
class ServerSubtitles(
    private val cache: EmbeddedSubtitleCache,
    private val languages: () -> List<String>,
    private val logError: (String, Throwable) -> Unit,
    private val supportsPictures: (String) -> Boolean = { ImageSubtitles.model(it) != null },
    private val ocr: (ImageSubtitleTrack, identity: String) -> SubtitleTrack,
) {
    /** Tracks that aren't kept, as some are still to be had. */
    private class NotKept(val tracks: List<SubtitleTrack>) : Exception()

    private class NotKeptPictures(val tracks: List<PictureIndex>) : Exception()

    /**
     * The text tracks of the video kept under [key]. Those inside an MKV video are read out of it
     * through its index, which saves a server that gives their text from reading the whole file to
     * extract them. The rest are what [server] gives. [problem] is told why any are missing.
     */
    fun load(key: String, server: MediaServer, playback: Playback, problem: (SubtitleProblem) -> Unit): List<SubtitleTrack> = try {
        val text = playback.subtitles.filterNot(RemoteSubtitle::picture)
        // tracks the server won't give, which are read out of the video itself
        var inside = if (server.givesEmbeddedText) emptyList() else text.filterNot(RemoteSubtitle::external)
        if (inside.isNotEmpty() && !playback.isMatroska && !playback.isMp4) {
            problem(SubtitleProblem.NotReadableContainer)
            inside = emptyList()
        }
        // tracks the server would give, but which are cheaper to read out of the video
        val cheaper = if (server.givesEmbeddedText && playback.isMatroska) text.filterNot(RemoteSubtitle::external) else emptyList()
        cache.load("$key|${playback.version}|$SERVER_TRACKS") {
            val tracks = mutableListOf<SubtitleTrack>()
            var failure: Exception? = null
            var missing = false
            fun failed(e: Exception) {
                logError("media server subtitles $key", e)
                failure = e
                problem(SubtitleProblem.of(e))
            }
            // two tracks of one title and language still have to be told apart
            fun add(index: Int, track: SubtitleTrack) {
                tracks += if (tracks.none { it.name == track.name }) track
                else SubtitleTrack("$index ${track.name}", track.language, track.cues)
            }
            val read = mutableMapOf<RemoteSubtitle, SubtitleTrack>()
            val fromFile = inside + cheaper
            if (fromFile.isNotEmpty()) {
                try {
                    val file = playback.ranges()
                    val wanted = fromFile.map { playback.wanted(it) }
                    val found = if (playback.isMp4) Mp4SubtitleExtractor(file).extractWanted(wanted)
                    else MatroskaSubtitleExtractor(file).extractCued(wanted)
                    for ((remote, result) in fromFile.zip(found)) {
                        if (result is CuedTrack.Text && (remote in inside || result.track.cues.isNotEmpty())) {
                            read[remote] = result.track
                        } else if (remote in inside) {
                            missing = true
                            problem(if (result == CuedTrack.Uncued) SubtitleProblem.Uncued else SubtitleProblem.Unreadable)
                        }
                    }
                } catch (e: Exception) {
                    // the server can still give the text of the others, so only its own failure is told
                    if (inside.isEmpty()) logError("media server subtitles $key", e) else failed(e)
                }
            }
            for (remote in text - inside.toSet()) {
                try {
                    val track = read[remote] ?: server.subtitleText(playback, remote)
                        ?.let { SubtitleFiles.parseSidecar(it.fileName, it.text) }
                    add(remote.index, track ?: continue)
                } catch (e: Exception) {
                    failed(e)
                }
            }
            for (remote in inside) read[remote]?.let { add(remote.index, it) }
            if (tracks.isEmpty()) failure?.let { throw it }
            // nothing at all isn't kept either, so subtitles added on the server are found next time
            if (tracks.isEmpty() || failure != null || missing) throw NotKept(tracks)
            tracks
        }
    } catch (e: NotKept) {
        e.tracks
    }

    /**
     * Why the server's picture subtitles can't be read, where it has some in the study or peek
     * language and no track among [text] is in that language. Null for tracks that can be read.
     */
    fun pictureNote(playback: Playback, text: List<SubtitleTrack>): String? {
        val wanted = languages()
        val pictures = playback.subtitles.filter { track ->
            val language = SubtitleFiles.codeForTag(track.language)
            track.picture && language != null && language in wanted && text.none { SubtitleFiles.isLanguage(it, language) }
        }
        val readable = pictures.filter { !it.external && ImageSubtitles.reads(it.codec) }
        return when {
            pictures.isEmpty() -> null
            readable.isEmpty() -> "Mizune can only read picture subtitles that are PGS, VobSub or DVB tracks inside the video."
            readable.none { supportsPictures(SubtitleFiles.codeForTag(it.language)!!) } ->
                "Picture subtitles can only be read in English and Japanese on Android."
            else -> null
        }
    }

    /**
     * The picture tracks of the video kept under [key] in the study and peek languages that no track
     * in [text] covers. Only their timing and the lines near the one playing are fetched, and
     * [problem] is told why any can't be found. The tracks are closed with the session.
     */
    fun openPictures(
        key: String,
        text: List<SubtitleTrack>,
        playback: Playback,
        wanted: List<String>,
        problem: (SubtitleProblem) -> Unit,
    ): List<SubtitleTrack> {
        val needed = wanted.filter { code ->
            supportsPictures(code) && text.none { SubtitleFiles.isLanguage(it, code) }
        }
        val inside = playback.subtitles.filter {
            it.picture && !it.external && ImageSubtitles.reads(it.codec) && SubtitleFiles.codeForTag(it.language) in needed
        }
        if (inside.isEmpty()) return emptyList()
        if (!playback.isMatroska) {
            problem(SubtitleProblem.NotMatroska)
            return emptyList()
        }
        val identity = "$key|${playback.version}"
        val file = playback.ranges()
        var missing: SubtitleProblem? = null
        var found = emptyList<PictureIndex>()
        try {
            // which tracks are read goes by the languages in settings, which can change
            found = cache.pictures("$identity|${inside.map { it.index }}") {
                val read = MatroskaSubtitleExtractor(file).extractCued(inside.map { playback.wanted(it) })
                if (CuedTrack.Uncued in read) missing = SubtitleProblem.Uncued
                else if (read.any { it !is CuedTrack.Picture }) missing = SubtitleProblem.Unreadable
                val indexes = read.filterIsInstance<CuedTrack.Picture>().map { it.index }
                // a set with a track missing isn't kept
                if (missing != null) throw NotKeptPictures(indexes)
                indexes
            }
        } catch (e: NotKeptPictures) {
            found = e.tracks
        }
        missing?.let(problem)
        // a source for each block, so a long showing doesn't use up one budget
        val images = found.map { index -> index.open { at, length -> playback.ranges().bytes(at, length) } }
        return ImageSubtitles.tracksToRead(text, images, needed, supportsPictures).map { ocr(it, identity) }
    }

    /** What the subtitles of the video kept under [key] are read from, which changes when they may have. */
    fun sources(key: String, playback: Playback): List<String> = listOf(key, playback.version.orEmpty(), SERVER_TRACKS)

    private companion object {
        /** Changes with what's read of a server video's subtitles, so what was kept before is read again. */
        const val SERVER_TRACKS = "embedded-mp4"
    }
}
