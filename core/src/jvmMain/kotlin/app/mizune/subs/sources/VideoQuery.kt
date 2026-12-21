package app.mizune.subs.sources

import app.mizune.library.Titles
import app.mizune.servers.ItemType
import app.mizune.servers.ServerItem
import app.mizune.servers.seasonNumber

/**
 * What a subtitle source is asked about a video: the [show] it's from, its [season] and [episode]
 * when known, whether it's a film (which has no episodes), and its [duration] in seconds (0 while
 * not known), which tells whether a file's timing can be for it.
 */
data class VideoQuery(
    val show: String,
    val season: Int? = null,
    val episode: Int? = null,
    val movie: Boolean = false,
    val duration: Double = 0.0,
    /** Optional language filter for a manual search. */
    val language: String? = null,
) {
    companion object {
        /**
         * A video file's: its show from the folders it's in ([folders], nearest first, up to but
         * not including the library's own), and its number from its name beside its [siblings]'.
         * A video alone, with no number, is taken for a film.
         */
        fun local(fileName: String, folders: List<String>, siblings: List<String>): VideoQuery {
            val names = (siblings + fileName).distinct()
            val number = Titles.episodeNumbers(names)[names.indexOf(fileName)]
            val folderSeason = folders.firstOrNull()?.let(::seasonNumber)
            val showFolder = if (folderSeason != null) folders.getOrNull(1) else folders.firstOrNull()
            val named = showFolder?.let(::showTitle)?.takeIf { it.isNotEmpty() } ?: fromFileName(fileName)
            // "Show Season 2" (or "Show S2", which Titles.clean writes so) is the show and its season
            val seasonInName = namedSeason.find(named)?.takeIf { it.range.first > 0 }
            val show = seasonInName?.let { named.substring(0, it.range.first).trim() } ?: named
            return VideoQuery(
                show = show,
                season = number?.season ?: folderSeason?.takeIf { it > 0 } ?: seasonInName?.groupValues?.get(1)?.toIntOrNull(),
                episode = number?.episode,
                movie = number == null && names.size == 1,
            )
        }

        /** A media server's [item]: what the server knows of it. */
        fun server(item: ServerItem): VideoQuery = VideoQuery(
            show = item.seriesName?.takeIf { it.isNotBlank() } ?: item.name,
            season = item.seasonIndex,
            episode = item.episodeIndex,
            movie = item.type == ItemType.Film || (item.seriesName == null && item.episodeIndex == null),
            duration = item.runtime ?: 0.0,
        )

        private val namedSeason = Regex("""\s+Season\s*(\d{1,2})\s*$""", RegexOption.IGNORE_CASE)
        private val trailingYear = Regex("""\s*[(\[]((?:19|20)\d{2})[)\]]\s*$""")
        private val episodeMark = Regex(
            """(?<![A-Za-z0-9])S\d{1,2}\s*E\d{1,4}|\s[-–—]\s*\d{1,4}(?!\d)|(?<![A-Za-z])(?:episode|ep\.?)\s*\d|第\s*\d""",
            RegexOption.IGNORE_CASE,
        )

        private fun showTitle(folder: String): String = trailingYear.replace(Titles.clean(folder), "").trim()

        /** The show's name in a file's name: what comes before its episode number. */
        private fun fromFileName(name: String): String {
            val clean = Titles.clean(name.substringBeforeLast('.'))
            val mark = episodeMark.find(clean)
            return showTitle(if (mark != null && mark.range.first > 0) clean.substring(0, mark.range.first) else clean)
                .ifEmpty { clean }
        }
    }
}
