package app.mizune.ui

import kotlin.math.roundToInt

/** Only generated episode numbers use this label. Titles from files and servers stay intact. */
internal fun episodeLabel(number: Int) = tr("Episode {0}", number)

private val numberedEpisode = Regex("""^S\d+ E\d+""")

internal fun namesEpisode(title: String): Boolean {
    if (title.startsWith("Episode ") || numberedEpisode.containsMatchIn(title)) return true
    val heading = title.substringBefore(" · ")
    val number = heading.filter { it.isDigit() }.toIntOrNull() ?: return false
    return heading == episodeLabel(number)
}

/** Counts in the heading of a folder. A zero count is left out. */
internal fun libraryContents(folders: Int, videos: Int): String = listOfNotNull(
    when (folders) {
        0 -> null
        1 -> tr("1 folder")
        else -> tr("{0} folders", folders)
    },
    folderDetail(videos, watched = 0),
).joinToString(" · ")

internal fun timeRemaining(seconds: Double): String {
    val minutes = (seconds / 60).roundToInt()
    if (minutes < 1) return tr("Under a minute left")
    if (minutes == 1) return tr("1 min left")
    val duration = if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
    return tr("{0} left", duration)
}

internal fun folderDetail(videos: Int, watched: Int): String? {
    if (videos == 0) return null
    val count = if (videos == 1) tr("1 video") else tr("{0} videos", videos)
    return when {
        watched == 0 -> count
        videos == 1 -> tr("1 video · all watched")
        watched >= videos -> tr("{0} · all watched", count)
        watched == 1 -> tr("{0} · 1 watched", count)
        else -> tr("{0} · {1} watched", count, watched)
    }
}

internal fun sectionTitle(label: String): String = when {
    label == "On this phone" -> tr("On this phone")
    label.startsWith("On ") -> label.removePrefix("On ").let { tr("On {0}", it) }
    else -> tr(label)
}
