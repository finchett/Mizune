package app.mizune.servers

import app.mizune.library.Titles
import java.text.Normalizer

/*
 * Which of the servers' shows are the same as folders of the library. A wrong merge hides one
 * show's episodes among another's, where a missed one only lists a show twice, so anything in
 * doubt is left apart.
 */

/**
 * What a folder or a server's show says it is. [title] is the same whatever the name's case, the
 * width of its characters, its release tags and any year at its end.
 */
data class ShowName(val title: String, val year: Int? = null, val ids: Map<String, String> = emptyMap()) {
    /** Whether nothing the two both say differs, leaving their titles aside. */
    fun agrees(other: ShowName): Boolean =
        (year == null || other.year == null || year == other.year) &&
            ids.all { (provider, id) -> other.ids[provider]?.equals(id, ignoreCase = true) != false }

    fun matches(other: ShowName): Boolean = title == other.title && agrees(other)
}

private val trailingYear = Regex("""\s*[(\[]((?:19|20)\d{2})[)\]]\s*$""")

// Jellyfin's "[tvdbid-12345]" and Plex's "{tvdb-12345}"
private val providerTag = Regex(
    """[\[{]\s*(tvdb|tmdb|imdb)(?:id)?\s*[-=]\s*(tt\d+|\d+)\s*[\]}]""",
    RegexOption.IGNORE_CASE,
)

private fun normalized(name: String) = Normalizer.normalize(name, Normalizer.Form.NFKC)

/** [name] without release tags, and the year at its end if it has one. */
private fun titleAndYear(name: String): Pair<String, Int?> {
    var text = providerTag.replace(normalized(name), " ").trim()
    var year: Int? = null
    // a year in brackets may have release tags after it, so look before and after they come off
    fun takeYear() {
        val match = trailingYear.find(text) ?: return
        if (match.range.first == 0) return
        year = match.groupValues[1].toInt()
        text = text.substring(0, match.range.first)
    }
    takeYear()
    text = Titles.clean(text)
    takeYear()
    return text.trim().lowercase() to year
}

/** What a show's folder called [name] says. */
fun folderShowName(name: String): ShowName {
    val (title, year) = titleAndYear(name)
    val ids = providerTag.findAll(normalized(name)).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
    return ShowName(title, year, ids)
}

/** What a server says of its [show]. */
fun serverShowName(show: ServerItem): ShowName {
    val (title, year) = titleAndYear(show.name)
    return ShowName(title, show.year ?: year, show.providerIds)
}

/**
 * The server shows that each of [folders] matches by name, given each server's. A folder is left
 * out when there's any doubt which show it is: a server has two that match it, the show it matches
 * also matches another folder, or two servers' matches disagree with each other.
 */
fun <F, S> matchShows(folders: Map<F, ShowName>, servers: List<Map<S, ShowName>>): Map<F, List<S>> {
    val doubtful = HashSet<F>()
    val found = LinkedHashMap<F, MutableList<Pair<S, ShowName>>>()
    for (shows in servers) {
        val byTitle = shows.entries.groupBy { it.value.title }
        val candidates = folders.mapValues { (_, name) -> byTitle[name.title].orEmpty().filter { name.matches(it.value) } }
        val claims = candidates.values.flatten().groupingBy { it.key }.eachCount()
        for ((folder, matching) in candidates) {
            if (matching.isEmpty()) continue
            val only = matching.singleOrNull()?.takeIf { claims[it.key] == 1 }
            if (only == null) doubtful += folder else found.getOrPut(folder) { mutableListOf() } += only.key to only.value
        }
    }
    return found
        .filter { (folder, shows) -> folder !in doubtful && shows.all { a -> shows.all { a.second.agrees(it.second) } } }
        .mapValues { (_, shows) -> shows.map { it.first } }
}

/** A file's or an episode's season, where one is said, and its number. */
data class Numbered(val season: Int?, val episode: Int?)

/**
 * Whether the [local] files of a show can be placed among a [server]'s episodes, so that the two
 * can be listed as one show. They can't when files without a number make up most of them; when a
 * number doesn't say its season and the server has seasons but not a first one; or, on a server
 * with several seasons, when a number runs past the last of its season's, as absolute numbering
 * does. A number without a season is taken to be in the first, and specials aren't counted.
 */
fun canPlace(local: List<Numbered>, server: List<Numbered>): Boolean {
    if (local.count { it.episode == null } * 2 > local.size) return false
    val seasons = server.mapNotNullTo(HashSet()) { it.season?.takeIf { season -> season != 0 } }
    if (seasons.isNotEmpty() && 1 !in seasons && local.any { it.season == null && it.episode != null }) return false
    if (seasons.size < 2) return true
    val last = server.filter { it.episode != null }.groupBy { it.season }.mapValues { (_, of) -> of.maxOf { it.episode!! } }
    return local.all { (season, episode) ->
        val end = last[season ?: 1]
        episode == null || season == 0 || end == null || episode <= end
    }
}

/** One server's copy of something in the library. */
data class ServerCopy(val account: ServerAccount, val item: ServerItem)

private val seasonFolder = Regex("""(?:season\s*|s)(\d{1,2})|第\s*(\d{1,2})\s*期|specials""", RegexOption.IGNORE_CASE)

/** The season a folder called [name] holds, 0 for specials, or null when it isn't a season's folder. */
fun seasonNumber(name: String): Int? {
    val match = seasonFolder.matchEntire(Titles.clean(name)) ?: return null
    return match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.toInt() ?: 0
}

/**
 * The episodes in [server] to list beside local files: those whose number isn't among [local],
 * which gives each file's season (null when it could be any) and number. One that two servers
 * have is listed once, and one without a number is always listed.
 */
fun serverOnly(server: List<List<ServerCopy>>, local: List<Pair<Int?, Int>>): List<ServerCopy> {
    val listed = HashSet<Pair<Int?, Int>>()
    return server.flatMap { episodes ->
        val new = episodes.filter { copy ->
            val number = copy.item.episodeIndex ?: return@filter true
            val season = copy.item.seasonIndex
            local.none { (of, episode) -> episode == number && (of == null || season == null || of == season) } &&
                (season to number) !in listed
        }
        // only now, so that two of one server's own with a number both stay
        new.forEach { copy -> copy.item.episodeIndex?.let { listed += copy.item.seasonIndex to it } }
        new
    }
}
