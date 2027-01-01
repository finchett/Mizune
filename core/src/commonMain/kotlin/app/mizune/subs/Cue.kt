package app.mizune.subs

/** The text of a track read from pictures, which only the apps can read (see ImageSubtitles). */
expect class PictureLines

/** A single subtitle line. Times are in seconds. */
data class Cue(
    val start: Double,
    val end: Double,
    val text: String,
    /** Typeset on the picture, as a sign or a note, rather than a line said: an ASS one placed where it goes. */
    val sign: Boolean = false,
)

/**
 * A parsed subtitle track, with cues sorted by start time. A track read from pictures has
 * [pictures], and its cues' text fills in as that reads them ("" until then).
 */
data class SubtitleTrack(
    val name: String,
    val language: String?,
    val cues: List<Cue>,
    val pictures: PictureLines? = null,
    /** True for a copy added to the video, even if it has the same name and cues as a sidecar. */
    val chosen: Boolean = false,
) {
    /** The video's own tracks keep their original timing keys. */
    val key: String get() = if (chosen) chosenKey(name) else name

    /** A disc may call both picture tracks "Dialogue", even across languages. */
    val choiceKey: String get() = when {
        chosen -> key
        pictures != null && language != null -> "picture/$language/$name"
        else -> "video/$name"
    }

    /** Only qualify a text choice when another language shares the title. */
    fun choiceKeyIn(tracks: List<SubtitleTrack>): String {
        if (chosen || pictures != null) return choiceKey
        val others = tracks.filter { !it.chosen && it.pictures == null && it.name == name && it !== this }
        return if (others.any { it.textChoiceKey != textChoiceKey }) textChoiceKey else choiceKey
    }

    internal val textChoiceKey: String get() = "text/${language ?: LanguageDetector.detect(this).orEmpty()}/$name"

    companion object {
        fun chosenKey(name: String) = "chosen/$name"
    }

    /**
     * Index of the cue that is showing at [time], or else the last cue that started before it.
     * Returns -1 when [time] is before the first cue.
     */
    fun indexAt(time: Double): Int {
        var lo = 0
        var hi = cues.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].start <= time) {
                found = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return found
    }

    /** Cue that is actually on screen at [time], if any. */
    fun activeIndexAt(time: Double): Int {
        val index = indexAt(time)
        if (index < 0) return -1
        return if (time < cues[index].end) index else -1
    }
}

internal fun List<Cue>.normalized(): List<Cue> =
    asSequence()
        .map { it.copy(text = it.text.trim()) }
        .filter { it.text.isNotEmpty() && it.end > it.start }
        .sortedBy { it.start }
        // typeset subtitles often repeat the same line in several layers
        .fold(mutableListOf<Cue>()) { acc, cue ->
            val last = acc.lastOrNull()
            if (last != null && last.text == cue.text && cue.start <= last.end + 0.05) {
                acc[acc.size - 1] = last.copy(end = maxOf(last.end, cue.end))
            } else {
                acc.add(cue)
            }
            acc
        }

/**
 * Text of this track on screen during [start]..[end], e.g. the English for a Japanese line: each
 * cue there for long enough to read, once, and only what's said when anything is, not the signs
 * on screen meanwhile. A sign typeset frame by frame is dozens of cues a few hundredths of a
 * second long, often two or more taking turns, none of them a line.
 */
fun SubtitleTrack.translationFor(start: Double, end: Double): String? {
    val lines = cues.filter { minOf(it.end, end) - maxOf(it.start, start) >= READABLE_SECONDS }
    return lines.filter { !it.sign }.ifEmpty { lines }.map { it.text }.distinct().joinToString("\n").ifEmpty { null }
}

/** The least time a cue must share with a line to be part of its translation. */
private const val READABLE_SECONDS = 0.25
