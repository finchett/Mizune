package app.mizune.ui

import app.mizune.media.AudioTrack
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.shortName

/** Only the labels are translated. Names from the video and track selection keys stay as supplied. */
fun AudioTrack.audioTitle(): String {
    val code = SubtitleFiles.codeForTag(language)
    return when {
        code != null && SubtitleFiles.language(code) != null -> languageLabel(code)
        language == null && title == null -> tr("Track {0}", id)
        else -> name
    }
}

fun SubtitleTrack.trackTitle(tracks: List<SubtitleTrack>): String =
    if (chosen && tracks.any { !it.chosen && it.name == name }) tr("{0} (added)", shortName)
    else shortName

fun SubtitleTrack.trackDetail(): String {
    val code = SubtitleFiles.codeForTag(language)
    val label = code?.let(::languageLabel)?.takeUnless {
        shortName.contains(it, ignoreCase = true) ||
            shortName.contains(SubtitleFiles.language(code)?.name ?: code, ignoreCase = true)
    }
    val lines = if (cues.size == 1) tr("1 line") else tr("{0} lines", cues.size)
    return listOfNotNull(label, lines).joinToString(" · ")
}
