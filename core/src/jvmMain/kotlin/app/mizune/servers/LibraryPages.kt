package app.mizune.servers

import app.mizune.library.NaturalOrder
import app.mizune.library.Titles

/*
 * The library's pages where media servers have a part in them: which cards are on the top, on a
 * show's, a season's or a folder's page, and which video follows which. The apps draw them.
 */

/** What the media servers have, as last listed. The calls that load block. */
interface ServerCatalog {
    /** The accounts whose shows belong in the library: all but those signed out. */
    val accounts: List<ServerAccount>

    fun reachable(account: ServerAccount): Boolean

    /** A server's top level, or null until it has been listed. */
    fun home(account: ServerAccount): ServerHome?

    /** What's directly inside [copy], or null until it has been listed. */
    fun children(copy: ServerCopy): List<ServerItem>?

    /** The item [id] of [account]'s server, or null until it has been asked for. */
    fun item(account: ServerAccount, id: String): ServerItem?

    /** How [show]'s episodes are numbered, as far as [canPlace] needs; null until [loadNumbering]. */
    fun numbering(show: ServerCopy): List<Numbered>?

    fun loadChildren(copy: ServerCopy)

    fun loadNumbering(show: ServerCopy)
}

/** The local library's files [F] and folders [D], in the order the library lists them. */
interface LocalLibrary<F : Any, D : Any> {
    fun videos(folder: D): List<F>

    fun folders(folder: D): List<D>

    fun name(folder: D): String

    /** What tells [folder] apart from every other. */
    fun id(folder: D): String

    fun fileName(file: F): String

    /** What [file]'s progress is kept under. */
    fun key(file: F): String
}

/** The videos in [folder] and the folders under it, at most [depth] levels down, as a show split into seasons has. */
fun <F : Any, D : Any> LocalLibrary<F, D>.videosUnder(folder: D, depth: Int = 3): List<F> =
    if (depth == 0) emptyList() else videos(folder) + folders(folder).flatMap { videosUnder(it, depth - 1) }

/** A show's folder at the top of the library: what its name says, and how its videos are numbered. */
class LocalShow<D : Any>(val dir: D, val name: ShowName, val episodes: List<Numbered>)

/** The shows that [folders], those at the top of the library, are. Lists them, so keep it off the UI thread. */
fun <F : Any, D : Any> localShows(library: LocalLibrary<F, D>, folders: List<D>): List<LocalShow<D>> = folders.map { dir ->
    fun numbers(folder: D, season: Int?) = Titles.episodeNumbers(library.videos(folder).map(library::fileName))
        .map { Numbered(season ?: it?.season, it?.episode) }
    val placed = numbers(dir, null) +
        library.folders(dir).flatMap { sub -> seasonNumber(library.name(sub))?.let { numbers(sub, it) }.orEmpty() }
    // videos only in other folders have no place among a server's episodes
    val episodes = placed.ifEmpty { if (library.videosUnder(dir).isEmpty()) emptyList() else listOf(Numbered(null, null)) }
    LocalShow(dir, folderShowName(library.name(dir)), episodes)
}

/** A page of the library that's on a media server. */
sealed interface ServerPlace {
    /** Each server's copy of what's shown; more than one only where servers share a local show. */
    val copies: List<ServerCopy>
    val above: ServerPlace?
    val title: String get() = copies.first().item.name

    /** The local folder of the same show, when its page is under that folder's: its [LocalLibrary.id]. */
    val localShow: String? get() = null

    data class Show(override val copies: List<ServerCopy>, override val above: ServerPlace? = null) : ServerPlace

    /** The season numbered [number] of [show]; [copies] are the seasons. */
    data class Season(
        override val copies: List<ServerCopy>,
        val show: Show,
        val number: Int?,
        override val localShow: String? = null,
    ) : ServerPlace {
        override val above: ServerPlace get() = show
        override val title: String get() = copies.first().item.name.ifEmpty { "Season ${number ?: ""}".trim() }
    }

    /** A folder of a library that holds more than shows or films. */
    data class Folder(override val copies: List<ServerCopy>, override val above: ServerPlace? = null) : ServerPlace
}

/** A card of the library's grid, for something on this device or on a media server. */
sealed interface Card<out F, out D> {
    val key: String
    val title: String

    /** A folder; [copies] are the servers' copies of it, where it's a show or season mixed in with theirs. */
    data class LocalFolder<D>(
        val folder: D,
        override val key: String,
        override val title: String,
        val copies: List<ServerCopy> = emptyList(),
        /** For a show that's on a server too, the server's episodes that no local file has; null until they're listed. */
        val onlyOnServer: List<ServerCopy>? = null,
    ) : Card<Nothing, D>

    /** A video file, [number] in its folder or among its show's episodes. */
    data class LocalFile<F>(val file: F, override val key: String, override val title: String, val number: Int) : Card<F, Nothing>

    /** A show, season or folder on a server, which [opens] as a page. */
    data class Remote(val copy: ServerCopy, override val title: String, val opens: ServerPlace) : Card<Nothing, Nothing> {
        override val key: String get() = cardKey(copy)
    }

    /** A video on a server; [marked] with the server's mark where it's listed among local files. */
    data class RemoteVideo(
        val copy: ServerCopy,
        override val title: String,
        val number: Int?,
        val marked: Boolean = false,
    ) : Card<Nothing, Nothing> {
        override val key: String get() = cardKey(copy)
    }

    val isFolder: Boolean get() = this is LocalFolder<*> || this is Remote
}

private fun cardKey(copy: ServerCopy) = "server:${copy.account.id}/${copy.item.id}"

/** Cards under one [label], if they need one. */
data class Section<F, D>(val key: String, val label: String?, val cards: List<Card<F, D>>)

/** A page's [sections], null while there's nothing to show yet, and what has to be listed from the servers for it. */
class Page<F, D>(val sections: List<Section<F, D>>?, val load: List<ServerCopy>)

/** What's being played, to find what follows it. */
sealed interface Playing<out F, out D> {
    /** [file], in [folder]. */
    data class Local<F, D>(val file: F, val folder: D) : Playing<F, D>

    data class Server(val copy: ServerCopy) : Playing<Nothing, Nothing>
}

/** The video that follows another. */
sealed interface NextVideo<out F> {
    data class Local<F>(val file: F) : NextVideo<F>

    data class Server(val copy: ServerCopy) : NextVideo<Nothing>
}

private val PLAYABLE = setOf(ItemType.Episode, ItemType.Film, ItemType.Video)

/** Whether a server's item is a video rather than something that opens as a page. */
val ServerItem.playable: Boolean get() = type in PLAYABLE

/** How far into a server's video it was left, 0 to 1. */
val ServerItem.share: Float get() = runtime?.takeIf { it > 0 }?.let { (position / it).toFloat().coerceIn(0f, 1f) } ?: 0f

/**
 * The library's pages from what [servers] have and what's in the [local] library. [mixed] says
 * whether an account's shows are mixed in with local ones; [title] is how a local folder is named,
 * and [tidy] whether files are named as episodes.
 */
class ShowPages<F : Any, D : Any>(
    private val servers: ServerCatalog,
    private val local: LocalLibrary<F, D>,
    private val mixed: (accountId: String) -> Boolean,
    private val title: (folderName: String) -> String,
    private val tidy: () -> Boolean,
    /** What the local folders are called when a server has a group of its own: "this Mac", for one. */
    private val device: String = "this computer",
    private val episodeLabel: (Int) -> String = Titles::defaultEpisodeLabel,
) {
    /** The mixed-in servers' shows that each of [shows] matches by name, before their episodes are looked at. */
    fun showCandidates(shows: List<LocalShow<D>>): Map<D, List<ServerCopy>> {
        if (shows.isEmpty()) return emptyMap()
        val theirs = servers.accounts.filter { mixed(it.id) }.map { account ->
            servers.home(account)?.items.orEmpty().filter { it.type == ItemType.Show }
                .associate { ServerCopy(account, it) to serverShowName(it) }
        }
        return matchShows(shows.associate { it.dir to it.name }, theirs)
    }

    /**
     * The server shows merged with each of [shows]' folders: those that match by name and whose
     * episodes have been listed and have a place for the folder's (see [canPlace]).
     */
    fun showMatches(shows: List<LocalShow<D>>): Map<D, List<ServerCopy>> {
        val episodes = shows.associate { it.dir to it.episodes }
        return showCandidates(shows)
            .mapValues { (dir, copies) ->
                copies.filter { copy -> servers.numbering(copy)?.let { canPlace(episodes.getValue(dir), it) } == true }
            }
            .filterValues { it.isNotEmpty() }
    }

    /** As [showMatches], after listing what it needs from the servers. Blocks. */
    fun loadShowMatches(shows: List<LocalShow<D>>): Map<D, List<ServerCopy>> {
        showCandidates(shows).values.flatten().forEach(servers::loadNumbering)
        return showMatches(shows)
    }

    private fun fileCards(files: List<F>): List<Card.LocalFile<F>> {
        val names = files.map(local::fileName)
        val titles = if (tidy()) Titles.episodes(names, episodeLabel) else names.map { it.substringBeforeLast('.') }
        return titles.mapIndexed { i, title -> Card.LocalFile(files[i], local.key(files[i]), title, i + 1) }
    }

    private fun folderCard(folder: D, copies: List<ServerCopy> = emptyList(), onlyOnServer: List<ServerCopy>? = null) =
        Card.LocalFolder(folder, local.id(folder), title(local.name(folder)), copies, onlyOnServer)

    private fun serverCard(copy: ServerCopy, above: ServerPlace?): Card<F, D> {
        val name = copy.item.name
        val copies = listOf(copy)
        return when (copy.item.type) {
            ItemType.Show -> Card.Remote(copy, name, ServerPlace.Show(copies, above))
            ItemType.Folder -> Card.Remote(copy, name, ServerPlace.Folder(copies, above))
            ItemType.Season -> Card.Remote(copy, name, ServerPlace.Season(copies, ServerPlace.Show(copies, above), copy.item.seasonIndex))
            else -> Card.RemoteVideo(copy, name, null)
        }
    }

    /** The sections of the library's top: local folders and videos, with what the servers have among or after them. */
    fun home(
        folders: List<D>,
        videos: List<F>,
        matches: Map<D, List<ServerCopy>>,
        continuing: Boolean,
        shows: List<LocalShow<D>> = emptyList(),
    ): List<Section<F, D>> {
        val episodes = shows.associate { it.dir to it.episodes }
        val dirs: List<Card<F, D>> = folders.map { folderCard(it, matches[it].orEmpty(), matches[it]?.let { copies -> onlyOnServer(copies, episodes[it]) }) }
        val files = fileCards(videos)
        val here = matches.filterKeys { it in folders }.values.flatten().mapTo(HashSet()) { it.account.id to it.item.id }
        val (mixedIn, grouped) = servers.accounts.partition { mixed(it.id) }
        fun cards(account: ServerAccount) = servers.home(account)?.items.orEmpty()
            .filterNot { account.id to it.id in here }
            .map { serverCard(ServerCopy(account, it), null) }
        val byTitle = compareBy(NaturalOrder) { card: Card<F, D> -> card.title }
        val among = mixedIn.flatMap(::cards)
        val groups = grouped.map { it to cards(it).sortedWith(byTitle) }.filter { it.second.isNotEmpty() }
        // one list in title order once a server's are among them
        val top = if (among.isEmpty()) listOf(dirs, files) else listOf((dirs + files + among).sortedWith(byTitle))
        // labelled groups only when there are two kinds to tell apart, Continue watching among them
        val kinds = top.count { it.isNotEmpty() } + groups.size + if (continuing) 1 else 0
        // with a group of a server's beside them, the local ones are named as it is
        val named = groups.isNotEmpty() && among.isEmpty()
        return top.filter { it.isNotEmpty() }.mapIndexed { i, cards ->
            val (key, label) = if (cards.any { it.isFolder }) "folders" to "Folders" else "videos" to "Videos"
            // shows go without a heading; "Folders" said how they're kept, not what they are
            Section(key, if (named && i == 0) "On $device" else label.takeIf { kinds > 1 && key != "folders" }, cards)
        } + groups.map { (account, cards) -> Section("server:${account.id}", "On ${account.name}", cards) }
    }

    private fun plain(folders: List<Card<F, D>>, videos: List<Card<F, D>>): List<Section<F, D>> {
        val kinds = listOf(folders.isNotEmpty(), videos.isNotEmpty()).count { it }
        return listOfNotNull(
            Section("folders", "Folders".takeIf { kinds > 1 }, folders).takeIf { folders.isNotEmpty() },
            Section("videos", "Videos".takeIf { kinds > 1 }, videos).takeIf { videos.isNotEmpty() },
        )
    }

    /**
     * The episodes of one season, or of a show that has only one: the local [files], each titled as
     * the [theirs] title the episode of its number, and each episode the [theirs] have whose number
     * isn't among them. A file's season is what its name
     * says, or [season].
     */
    private fun episodeCards(
        files: List<Card.LocalFile<F>>,
        numbers: List<Titles.EpisodeNumber?>,
        theirs: List<List<ServerCopy>>,
        season: Int?,
    ): List<Card<F, D>> {
        val here = numbers.mapNotNull { number -> number?.let { (it.season ?: season) to it.episode } }
        val only = serverOnly(theirs, here).map {
            Card.RemoteVideo(it, it.item.name, it.item.episodeIndex, marked = files.isNotEmpty())
        }
        if (files.isEmpty()) return only
        // a file takes the title of the server's episode of its number; it still plays from the disk
        val theirEpisodes = theirs.flatten()
        val titled = files.mapIndexed { i, card ->
            val number = numbers[i]
            val named = number?.let { n ->
                theirEpisodes.firstOrNull { copy ->
                    val of = n.season ?: season
                    copy.item.episodeIndex == n.episode && copy.item.name.isNotBlank() &&
                        (of == null || copy.item.seasonIndex == null || of == copy.item.seasonIndex)
                }
            }
            if (named == null) card else card.copy(title = named.item.name)
        }
        if (only.isEmpty()) return titled
        val numbered = titled.mapIndexed { i, card -> card.copy(number = numbers[i]?.episode ?: card.number) to numbers[i]?.episode }
        // by episode; a file or an episode without a number comes last
        return (numbered + only.map { it to it.number }).sortedBy { it.second ?: Int.MAX_VALUE }.map { it.first }
    }

    /**
     * The episodes of [copies], a local show's shows on servers, that none of the show's local files
     * (of the [numbers] given) is: null until they're listed, or when the show's files aren't known.
     */
    private fun onlyOnServer(copies: List<ServerCopy>, numbers: List<Numbered>?): List<ServerCopy>? {
        val here = numbers?.mapNotNull { number -> number.episode?.let { number.season to it } } ?: return null
        return serverOnly(episodesIn(seasonsOf(copies) ?: return null) ?: return null, here)
    }

    /** A server's episodes inside each of [holders], a season or a show without seasons, by account; null until listed. */
    private fun episodesIn(holders: List<ServerCopy>): List<List<ServerCopy>>? = holders.map { holder ->
        val children = servers.children(holder) ?: return null
        children.filter { it.playable }.map { ServerCopy(holder.account, it) }
    }

    /** What holds each show's episodes: its seasons, or itself if it has none; null until listed. */
    private fun seasonsOf(shows: List<ServerCopy>): List<ServerCopy>? = shows.flatMap { show ->
        val children = servers.children(show) ?: return null
        children.filter { it.type == ItemType.Season }.map { ServerCopy(show.account, it) }.ifEmpty { listOf(show) }
    }

    /** Specials after the seasons, and any without a number after those. */
    private fun seasonOrder(numbers: Collection<Int?>): List<Int?> =
        numbers.distinct().sortedBy { if (it == null) Int.MAX_VALUE else if (it == 0) Int.MAX_VALUE - 1 else it }

    /**
     * The files of the season [number]: [own], those of its folder, and those [beside] the season
     * folders whose names say they're of it; each with the number its name gives.
     */
    private fun seasonFiles(own: List<F>, beside: List<F>, number: Int?): Pair<List<Card.LocalFile<F>>, List<Titles.EpisodeNumber?>> {
        val besideNumbers = Titles.episodeNumbers(beside.map(local::fileName))
        val inSeason = beside.indices.filter { i -> besideNumbers[i]?.let { (it.season ?: 1) == number } == true }
        val besideCards = fileCards(beside)
        val files = fileCards(own) + inSeason.map { besideCards[it] }
        return files to Titles.episodeNumbers(own.map(local::fileName)) + inSeason.map { besideNumbers[it] }
    }

    /**
     * The page of a show or a season that's in a local folder, on servers, or both, or of a server's
     * folder. A local folder's page is asked for with a null [place]: [folders] and [videos] are
     * what's in it, [season] its season's number if it is one, [above] the videos of the show's
     * folder over it, and [show] the show's folder, the folder itself at the top of the library.
     */
    fun page(
        place: ServerPlace?,
        folders: List<D>,
        videos: List<F>,
        matches: Map<D, List<ServerCopy>>,
        show: D? = null,
        season: Int? = null,
        above: List<F> = emptyList(),
    ): Page<F, D> {
        val visible = servers.accounts.mapTo(HashSet()) { it.id }
        fun List<ServerCopy>.visible() = filter { it.account.id in visible }
        val shows = when (place) {
            null -> show?.let { matches[it] }.orEmpty()
            is ServerPlace.Show -> place.copies.visible()
            is ServerPlace.Season -> emptyList()
            is ServerPlace.Folder -> emptyList()
        }
        val seasons = seasonsOf(shows)
        val localSeasons = if (place == null && season == null && shows.isNotEmpty()) {
            folders.mapNotNull { f -> seasonNumber(local.name(f))?.let { it to f } }.toMap()
        } else {
            emptyMap()
        }
        // a show's page lists seasons once there's more than one to tell apart
        val bySeason = seasons.orEmpty().groupBy { it.item.seasonIndex }
        val split = seasons != null && (bySeason.size > 1 || localSeasons.isNotEmpty())
        val holders = when (place) {
            is ServerPlace.Season, is ServerPlace.Folder -> place.copies.visible()
            is ServerPlace.Show -> if (split) emptyList() else seasons.orEmpty()
            null -> when {
                season != null -> bySeason[season].orEmpty()
                split -> emptyList()
                else -> seasons.orEmpty()
            }
        }
        val load = (shows + holders).distinct()
        fun page(sections: List<Section<F, D>>?) = Page(sections, load)

        if (place is ServerPlace.Folder) {
            val items = holders.flatMap { holder ->
                servers.children(holder)?.map { ServerCopy(holder.account, it) } ?: return page(null)
            }.map { serverCard(it, place) }
            return page(plain(items.filter { it.isFolder }, items.filterNot { it.isFolder }))
        }

        if (place == null && shows.isEmpty()) return page(plain(folders.map { folderCard(it) }, fileCards(videos)))

        if (split && season == null && place !is ServerPlace.Season) {
            val opened = place as? ServerPlace.Show ?: ServerPlace.Show(shows)
            val numbers = seasonOrder(localSeasons.keys + bySeason.keys)
            val cards: List<Card<F, D>> = numbers.map { number ->
                val copies = bySeason[number].orEmpty()
                localSeasons[number]?.let { folderCard(it, copies) }
                    ?: Card.Remote(
                        copies.first(),
                        copies.first().item.name.ifEmpty { "Season $number" },
                        ServerPlace.Season(copies, opened, number, localShow = show?.takeIf { place == null }?.let(local::id)),
                    )
            }
            val others = folders.filter { it !in localSeasons.values }.map { folderCard(it) }
            // a file beside the season folders is listed in its season; one of no season stays here
            val episodes = Titles.episodeNumbers(videos.map(local::fileName))
            val loose = fileCards(videos).filterIndexed { i, _ ->
                episodes[i]?.let { (it.season ?: 1) in numbers } != true
            }
            return page(plain(cards + others, loose))
        }

        // one season's episodes
        val number = (place as? ServerPlace.Season)?.number ?: season
        val own = if (place is ServerPlace.Season) emptyList() else videos
        // the files of this season that lie in the show's folder itself
        val beside = if (place is ServerPlace.Season) videos else above
        val (files, numbers) = seasonFiles(own, beside, number)
        val episodes = episodesIn(holders)
        // a local folder is shown without waiting for its server
        val listed = episodes != null && (shows.isEmpty() || seasons != null)
        if (!listed && files.isEmpty() && folders.isEmpty()) return page(null)
        val cards = episodeCards(files, numbers, episodes.orEmpty(), number)
        val dirs = if (place == null) folders.map { folderCard(it) } else emptyList()
        return page(plain(dirs, cards))
    }

    /**
     * What follows [playing] in the show with [copies] on servers and perhaps a local [folder], in
     * the order of the show's pages ([page]): null when [playing] isn't found there, and a
     * [Following] of nothing for the last one. Blocks.
     */
    fun nextInShow(folder: D?, copies: List<ServerCopy>, playing: Playing<F, D>): Following<F>? {
        copies.forEach(servers::loadChildren)
        val seasons = seasonsOf(copies) ?: return null
        val localSeasons = folder?.let(local::folders).orEmpty()
            .mapNotNull { dir -> seasonNumber(local.name(dir))?.let { it to dir } }.toMap()
        val bySeason = seasons.groupBy { it.item.seasonIndex }
        val split = bySeason.size > 1 || localSeasons.isNotEmpty()
        val beside = folder?.let(local::videos).orEmpty()
        val numbers: List<Int?> = if (split) seasonOrder(localSeasons.keys + bySeason.keys) else listOf(null)

        /** A season's episodes, or the whole of a show that isn't split into seasons. */
        fun episodes(number: Int?): List<Card<F, D>> {
            val holders = if (split) bySeason[number].orEmpty() else seasons
            // a show without seasons holds its own episodes, listed above
            holders.filter { it !in copies }.forEach(servers::loadChildren)
            val own = if (split) localSeasons[number]?.let(local::videos).orEmpty() else beside
            val (files, fileNumbers) = seasonFiles(own, if (split) beside else emptyList(), number)
            return episodeCards(files, fileNumbers, episodesIn(holders).orEmpty(), number)
        }

        fun videoOf(card: Card<F, D>): NextVideo<F>? = when (card) {
            is Card.LocalFile -> NextVideo.Local(card.file)
            is Card.RemoteVideo -> NextVideo.Server(card.copy)
            else -> null
        }

        val key = when (playing) {
            is Playing.Local -> local.key(playing.file)
            is Playing.Server -> ServerKeys.of(playing.copy.account, playing.copy.item.id)
        }
        fun keyOf(card: Card<F, D>) = when (card) {
            is Card.LocalFile -> local.key(card.file)
            is Card.RemoteVideo -> ServerKeys.of(card.copy.account, card.copy.item.id)
            else -> null
        }

        // where it is by itself, or else by its number: a server's episode that's listed as the file here
        val isBeside = playing is Playing.Local && playing.file in beside
        val at = when (playing) {
            is Playing.Local -> numbers.firstOrNull { number -> !split || playing.folder == localSeasons[number] || isBeside }
            is Playing.Server -> playing.copy.item.seasonIndex.takeIf { split }
        }
        val season = if (playing is Playing.Local && isBeside && split) {
            Titles.episodeNumbers(beside.map(local::fileName))[beside.indexOf(playing.file)]?.let { it.season ?: 1 } ?: return null
        } else {
            at
        }
        if (season !in numbers) return null
        val cards = episodes(season)
        var index = cards.indexOfFirst { keyOf(it) == key }
        if (index < 0 && playing is Playing.Server && playing.copy.item.episodeIndex != null) {
            val files = cards.filterIsInstance<Card.LocalFile<F>>()
            val parsed = Titles.episodeNumbers(files.map { local.fileName(it.file) })
            val file = files.indices.firstOrNull { parsed[it]?.episode == playing.copy.item.episodeIndex }
            if (file != null) index = cards.indexOf(files[file])
        }
        if (index < 0) return null
        cards.getOrNull(index + 1)?.let { return Following(videoOf(it)) }
        // on to the next season, but never from the seasons into the specials or out of them
        if (season == null || season == 0) return Following(null)
        val later = numbers.drop(numbers.indexOf(season) + 1).filter { it != null && it != 0 }
        return Following(later.firstNotNullOfOrNull { episodes(it).firstOrNull()?.let(::videoOf) })
    }

    /**
     * What follows an episode on a media server: the next of its show's pages, merged with a local
     * folder where [shows] has one that matches. Null for the last one and for a film. Blocks.
     */
    fun nextEpisode(copy: ServerCopy, shows: () -> List<LocalShow<D>>): NextVideo<F>? {
        val item = copy.item
        val series = item.seriesId?.takeIf { item.type == ItemType.Episode } ?: return null
        val alone = listOf(ServerCopy(copy.account, ServerItem(series, ItemType.Show, item.seriesName.orEmpty())))
        val merged = loadShowMatches(shows()).entries.firstOrNull { (_, copies) ->
            copies.any { it.account.id == copy.account.id && it.item.id == series }
        }
        return nextInShow(merged?.key, merged?.value ?: alone, Playing.Server(copy))?.video
    }
}

/** What comes after a video in its show: [video] is null after the last one. */
class Following<F>(val video: NextVideo<F>?)
