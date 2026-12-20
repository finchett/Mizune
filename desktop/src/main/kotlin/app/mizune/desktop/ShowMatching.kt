package app.mizune.desktop

import app.mizune.library.NaturalOrder
import app.mizune.library.Titles
import app.mizune.library.isVideoName
import app.mizune.servers.ItemType
import app.mizune.servers.ServerItem
import java.io.File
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
internal data class ShowName(val title: String, val year: Int? = null, val ids: Map<String, String> = emptyMap()) {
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
internal fun folderShowName(name: String): ShowName {
    val (title, year) = titleAndYear(name)
    val ids = providerTag.findAll(normalized(name)).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
    return ShowName(title, year, ids)
}

/** What a server says of its [show]. */
internal fun serverShowName(show: ServerItem): ShowName {
    val (title, year) = titleAndYear(show.name)
    return ShowName(title, show.year ?: year, show.providerIds)
}

/**
 * The server shows that each of [folders] matches by name, given each server's. A folder is left
 * out when there's any doubt which show it is: a server has two that match it, the show it matches
 * also matches another folder, or two servers' matches disagree with each other.
 */
internal fun <F, S> matchShows(folders: Map<F, ShowName>, servers: List<Map<S, ShowName>>): Map<F, List<S>> {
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
internal data class Numbered(val season: Int?, val episode: Int?)

/**
 * Whether the [local] files of a show can be placed among a [server]'s episodes, so that the two
 * can be listed as one show. They can't when files without a number make up most of them; when a
 * number doesn't say its season and the server has seasons but not a first one; or, on a server
 * with several seasons, when a number runs past the last of its season's, as absolute numbering
 * does. A number without a season is taken to be in the first, and specials aren't counted.
 */
internal fun canPlace(local: List<Numbered>, server: List<Numbered>): Boolean {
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

/** A show's folder at the top of the library: what its name says, and how its videos are numbered. */
internal class LocalShow(val dir: File, val name: ShowName, val episodes: List<Numbered>)

/** The folders at the top of the library at [root]. Reads the disk, so keep it off the UI thread where possible. */
internal fun localShows(root: File?): List<LocalShow> = root?.let(::foldersIn).orEmpty().map { dir ->
    fun numbers(folder: File, season: Int?) = Titles.episodeNumbers(videosIn(folder).map { it.name })
        .map { Numbered(season ?: it?.season, it?.episode) }
    val placed = numbers(dir, null) +
        foldersIn(dir).flatMap { sub -> seasonNumber(sub.name)?.let { numbers(sub, it) }.orEmpty() }
    // videos only in other folders have no place among a server's episodes
    val episodes = placed.ifEmpty { if (videosUnder(dir).isEmpty()) emptyList() else listOf(Numbered(null, null)) }
    LocalShow(dir, folderShowName(dir.name), episodes)
}

internal fun videosIn(folder: File): List<File> =
    folder.listFiles().orEmpty().filter { it.isFile && !it.isHidden && isVideoName(it.name) }
        .sortedWith(compareBy(NaturalOrder) { it.name })

internal fun foldersIn(folder: File): List<File> =
    folder.listFiles().orEmpty().filter { it.isDirectory && !it.isHidden }.sortedWith(compareBy(NaturalOrder) { it.name })

/** The videos in [folder] and the folders under it, at most [depth] levels down, as a show split into seasons has. */
internal fun videosUnder(folder: File, depth: Int = 3): List<File> =
    if (depth == 0) emptyList() else videosIn(folder) + foldersIn(folder).flatMap { videosUnder(it, depth - 1) }

/** The mixed-in servers' shows that each of [shows] matches by name, before their episodes are looked at. */
internal fun showCandidates(app: DesktopApp, shows: List<LocalShow>): Map<File, List<ServerCopy>> {
    if (shows.isEmpty()) return emptyMap()
    val servers = app.serverLibrary.accounts.filter { app.settings.serverShowsMixed(it.id) }.map { account ->
        app.serverLibrary.home(account)?.items.orEmpty().filter { it.type == ItemType.Show }
            .associate { ServerCopy(account, it) to serverShowName(it) }
    }
    return matchShows(shows.associate { it.dir to it.name }, servers)
}

/**
 * The server shows merged with each of [shows]' folders: those that match by name and whose
 * episodes have been listed and have a place for the folder's (see [canPlace]).
 */
internal fun showMatches(app: DesktopApp, shows: List<LocalShow>): Map<File, List<ServerCopy>> {
    val episodes = shows.associate { it.dir to it.episodes }
    return showCandidates(app, shows)
        .mapValues { (dir, copies) ->
            copies.filter { copy -> app.serverLibrary.numbering(copy)?.let { canPlace(episodes.getValue(dir), it) } == true }
        }
        .filterValues { it.isNotEmpty() }
}
