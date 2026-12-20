package app.mizune.desktop

import app.mizune.servers.Playback
import app.mizune.servers.RemoteSubtitle
import app.mizune.subs.HttpRangeSource
import app.mizune.subs.RangeBudgetExceeded
import app.mizune.subs.RangeNotHonoured
import app.mizune.subs.WantedTrack

/** Why some of a server video's subtitles aren't there. */
internal enum class SubtitleProblem {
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
internal fun Playback.ranges() = HttpRangeSource(url, headers)

internal val Playback.isMatroska: Boolean
    get() = container.orEmpty().lowercase().split(',').any { it == "mkv" || it == "webm" || it == "matroska" }

internal val Playback.isMp4: Boolean
    get() = container.orEmpty().lowercase().split(',').any { it == "mp4" || it == "m4v" || it == "mov" }

/**
 * [track] as it is found in the file. Its index counts the file's tracks, except that a server may
 * number files beside the video first.
 */
internal fun Playback.wanted(track: RemoteSubtitle) =
    WantedTrack(track.index - subtitles.count { it.external && it.index < track.index }, track.codec, track.language)

internal val PGS_CODECS = setOf("pgs", "pgssub", "hdmv_pgs_subtitle")
