package app.mizune.subs.sources

import app.mizune.subs.ChosenSubtitles
import app.mizune.subs.Cue
import app.mizune.subs.LanguageDetector
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.sync.SubtitleSync

/**
 * A video's subtitles from one source: the show found by the video's show name, its files for the
 * episode, and the best of them that fits the video's length. Which show was used is remembered in
 * [store], so the next episode goes straight to it, and so does a show the user chose instead.
 *
 * Everything here goes over the network: call it off the UI thread.
 */
class SourceLookup(
    val client: SourceClient,
    private val store: SourceStore,
    /** The target and peek language, which help tell what a file's bytes are in. */
    private val languages: () -> List<String>,
) {
    val source: SubtitleSource get() = client.source

    // A title search already includes files for its first result, before local ranking.
    private data class FirstResult(val query: VideoQuery, val id: Long, val results: LanguageSearch.Results)
    @Volatile private var firstResult: FirstResult? = null

    /**
     * A file that was downloaded, and how it was lined up with the video ([sync], null when it
     * wasn't): [fits] is false when its lines don't end near the video's end, so it may be for
     * another cut.
     */
    class Found(
        val name: String,
        val bytes: ByteArray,
        val track: SubtitleTrack,
        val entry: ShowsAndFiles.Entry,
        val fits: Boolean,
        val sync: SubtitleSync.Result? = null,
    )

    /** Keep titles and source names separate so the UI can translate the reason and reorder arguments. */
    class NothingThere(val reason: String, vararg val details: String) :
        Exception(Regex("""\{(\d+)}""").replace(reason) { details[it.groupValues[1].toInt()] })

    /** The shows the source has by [name] ([query]'s, unless the user typed another), likeliest first, and the one to use. */
    fun shows(
        query: VideoQuery,
        name: String = query.show,
        suggestClosest: Boolean = true,
    ): Pair<List<ShowsAndFiles.Entry>, ShowsAndFiles.Entry?> {
        val searched = if (source.kind == SourceKind.LanguageSearch) {
            val results = client.searchByTitle(query, name)
            firstResult = results.shows.firstOrNull()?.let { FirstResult(query, it.id, results) }
            results.shows
        } else ShowsAndFiles.searchQueries(name).asSequence().map(client::search).firstOrNull { it.isNotEmpty() }.orEmpty()
        val found = ShowsAndFiles.rankEntries(searched, name, query.season)
        val remembered = remembered(query).takeIf { name == query.show }
        val all = if (remembered == null || found.any { it.id == remembered.id }) found else listOf(remembered) + found
        val best = all.firstOrNull { it.id == remembered?.id } ?: all.firstOrNull()?.takeIf {
            suggestClosest || all.size == 1 || ShowsAndFiles.matchesTitle(it, name)
        }
        return all to best
    }

    /** Automatic picks must match the episode. The picker can also show unnumbered files. */
    fun files(entry: ShowsAndFiles.Entry, query: VideoQuery): List<ShowsAndFiles.File> =
        choices(entry, query, allowSeason = false).files

    data class Choices(val files: List<ShowsAndFiles.File>, val wholeSeason: Boolean)

    fun choices(entry: ShowsAndFiles.Entry, query: VideoQuery, allowSeason: Boolean = true): Choices {
        val episode = query.episode.takeUnless { entry.movie || query.movie }
        if (source.kind == SourceKind.ShowsAndFiles) {
            val all = ShowsAndFiles.rankFiles(client.files(entry.id))
            if (episode == null) return Choices(all, false)
            val matching = ShowsAndFiles.filesForEpisode(all, episode, query.season)
            return if (allowSeason && matching.isEmpty()) Choices(all, true) else Choices(matching, false)
        }
        val results = firstResult?.takeIf { it.query == query && it.id == entry.id }?.results
            ?: client.searchByTitle(query.copy(movie = entry.movie), entry.name, entry.id)
        if (!allowSeason || episode == null || results.files.isNotEmpty()) return Choices(results.files, false)
        val season = results.seasonFiles.ifEmpty {
            client.searchByTitle(query.copy(episode = null), entry.name, entry.id).files
        }
        return Choices(season, true)
    }

    /** [file] of [entry], downloaded; [entry] is the show used for [query]'s season from now on. */
    fun download(entry: ShowsAndFiles.Entry, file: ShowsAndFiles.File, query: VideoQuery): ByteArray {
        val bytes = client.download(file)
        remember(entry, query)
        return bytes
    }

    /**
     * Finds [query]'s subtitles with nobody choosing. With the video's timing from [reference]
     * (see SubtitleSync), each file tried is lined up with it, and the one that lines up best is
     * taken; without, or when none lines up clearly, the first whose length fits the video's.
     */
    fun find(query: VideoQuery, reference: () -> FloatArray? = { null }): Found {
        val name = source.name
        val (_, entry) = shows(query)
        entry ?: throw NothingThere("{0} has no show called “{1}”.", name, query.show)
        val preferred = languages()
        val target = preferred.firstOrNull()
        // Automatic study picks still need to match the target. Manual choices are unrestricted.
        val files = files(entry, query).sortedBy { it.language != target }
        if (files.isEmpty()) throw NothingThere("{0} has no subtitles for this episode.", name)
        if (query.episode == null && !entry.movie && !query.movie && files.size > 1) {
            throw NothingThere("Mizune couldn't identify the episode to search for on {0}.", name)
        }
        val read = files.take(TRIED).mapNotNull { file ->
            runCatching {
                val payload = client.download(file)
                val member = if (file.archive) {
                    val pack = SubtitlePack.read(payload.inputStream())
                    pack.matches(query, target).singleOrNull() ?: return@mapNotNull null
                } else null
                val bytes = member?.bytes ?: payload
                val filename = member?.filename ?: file.name
                val track = ChosenSubtitles.read(filename, bytes, preferred) ?: return@mapNotNull null
                if (track.cues.isEmpty()) return@mapNotNull null
                if (target != null) {
                    val declared = member?.language ?: file.language ?: SubtitleFiles.codeForTag(track.language)
                    val actual = LanguageDetector.effectiveLanguage(track, declared)
                        ?: LanguageDetector.detect(track.cues.take(3).joinToString(" ") { it.text })
                    if (actual != target) return@mapNotNull null
                }
                Triple(filename, bytes, track)
            }.getOrNull()
        }
        if (read.isEmpty()) throw NothingThere("Mizune couldn't read the subtitles {0} has for this episode.", name)
        fun fits(cues: List<Cue>) = ShowsAndFiles.fits(cues.maxOf { it.end }, query.duration)

        val timing = runCatching(reference).getOrNull()
        if (timing != null) {
            val lined = read.mapNotNull { (filename, bytes, track) ->
                val sync = SubtitleSync.align(timing, track.cues) ?: return@mapNotNull null
                val moved = sync.apply(track.cues)
                if (!fits(moved)) return@mapNotNull null
                Found(filename, bytes, track.copy(cues = moved), entry, true, sync)
            }
            lined.maxByOrNull { it.sync!!.after }?.let {
                remember(entry, query)
                return it
            }
        }
        val fitting = read.firstOrNull { (_, _, track) -> fits(track.cues) }
            ?: throw NothingThere("The subtitles {0} has for this episode seem to be for another cut of it.", name)
        remember(entry, query)
        return Found(fitting.first, fitting.second, fitting.third, entry, true)
    }

    private fun showKey(query: VideoQuery) = "${source.id}|${query.show.lowercase()}|${query.season ?: 0}"

    private fun remembered(query: VideoQuery): ShowsAndFiles.Entry? {
        val parts = store.rememberedShow(showKey(query))?.split('\t') ?: return null
        val id = parts.getOrNull(0)?.toLongOrNull() ?: return null
        return ShowsAndFiles.Entry(
            id,
            parts.getOrNull(1).orEmpty(),
            japaneseName = parts.getOrNull(2)?.ifBlank { null },
            movie = parts.getOrNull(3) == "movie",
        )
    }

    private fun remember(entry: ShowsAndFiles.Entry, query: VideoQuery) {
        val line = listOf(entry.id.toString(), entry.name, entry.japaneseName.orEmpty(), if (entry.movie) "movie" else "")
            .joinToString("\t") { it.replace('\t', ' ') }
        store.rememberShow(showKey(query), line)
    }

    private companion object {
        /** How many of an episode's files are downloaded looking for the one that fits best. */
        const val TRIED = 4
    }
}
