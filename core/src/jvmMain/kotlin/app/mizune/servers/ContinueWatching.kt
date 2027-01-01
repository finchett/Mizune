package app.mizune.servers

import app.mizune.library.Titles

/**
 * Where a media server's video starts, in seconds: the later of where it was left [here] and on the
 * server. The server's place is left aside once it says [played] and nothing is kept here.
 */
fun startPosition(here: Double, serverPosition: Double, played: Boolean): Double =
    if (played && here <= 0) 0.0 else maxOf(here, serverPosition)

/** The videos among [recent] that are on [account]'s server, by their ids, newest first. */
fun playedHere(account: ServerAccount, recent: List<String>): List<String> {
    val prefix = ServerKeys.of(account, "")
    return recent.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
}

/**
 * A server's video to go on with, [position] seconds into its [length]. [number] is an episode's
 * "Episode 3" or "S2 E3", [show] its series, and [of] the local folder that series is merged with.
 */
class ServerStop(
    val account: ServerAccount,
    val item: ServerItem,
    val show: String?,
    val title: String,
    val position: Double,
    val length: Double,
    val of: String?,
) {
    val key: String get() = ServerKeys.of(account, item.id)
}

/** What the app keeps of a server video's progress, under [ServerKeys]. */
interface KeptProgress {
    val recent: List<String>

    fun position(path: String): Double

    fun duration(path: String): Double

    /** Taken out of Continue watching until it's played here again. */
    fun hiddenFromRow(key: String): Boolean
}

/**
 * What to go on with on the media servers: what was stopped partway here, and the servers' own
 * continue watching lists, a video in both listed once and a show once. [merged] gives the local
 * folder each server show is under, by account id and item id.
 */
fun serverStops(
    catalog: ServerCatalog,
    kept: KeptProgress,
    merged: Map<Pair<String, String>, String>,
    episodeLabel: (Int) -> String = Titles::defaultEpisodeLabel,
): List<ServerStop> =
    catalog.accounts.flatMap { account ->
        val theirs = catalog.home(account)?.resume.orEmpty()
        val mine = playedHere(account, kept.recent).mapNotNull { id ->
            val key = ServerKeys.of(account, id)
            val item = catalog.item(account, id) ?: theirs.firstOrNull { it.id == id }
            item?.takeIf { kept.position(key) > 0 && kept.duration(key) > 0 }
        }
        val recent = kept.recent
        (mine + theirs).distinctBy { it.id }
            .filter { it.playable && !kept.hiddenFromRow(ServerKeys.of(account, it.id)) }
            .sortedBy { recent.indexOf(ServerKeys.of(account, it.id)).takeIf { at -> at >= 0 } ?: Int.MAX_VALUE }
            .mapNotNull { item ->
                val key = ServerKeys.of(account, item.id)
                val length = item.runtime?.takeIf { it > 0 } ?: kept.duration(key)
                val position = startPosition(kept.position(key), item.position, item.played)
                if (position <= 0 || length <= 0) return@mapNotNull null
                val number = item.episodeIndex?.let { if ((item.seasonIndex ?: 1) > 1) "S${item.seasonIndex} E$it" else episodeLabel(it) }
                val show = item.seriesName.takeIf { item.type == ItemType.Episode }
                ServerStop(
                    account, item, show,
                    title = number.takeIf { show != null } ?: item.name,
                    position = position,
                    length = length,
                    of = item.seriesId?.takeIf { show != null }?.let { merged[account.id to it] },
                )
            }
            // a show once, as for local videos
            .distinctBy { it.item.seriesId ?: it.item.id }
    }

/**
 * Local and server videos to go on with, those played here latest first and then the server's. A
 * show that's mixed in and in both places is picked up once, where it was last played here. [of] is
 * the local folder of an entry's show, and [mixed] is only asked about server entries.
 */
fun <R> mergeContinueWatching(
    local: List<R>,
    server: List<R>,
    recent: List<String>,
    key: (R) -> String,
    of: (R) -> String?,
    mixed: (R) -> Boolean,
): List<R> {
    if (server.isEmpty()) return local
    fun rank(item: R) = recent.indexOf(key(item)).takeIf { at -> at >= 0 } ?: Int.MAX_VALUE
    val here = local.filter { of(it) != null }.associateBy { of(it) }
    // the server's copy of a show that's here gives way, unless it was played more lately
    val others = server.filterNot { item -> mixed(item) && here[of(item)]?.let { rank(it) <= rank(item) } == true }
    val newer = others.filter(mixed).mapNotNullTo(HashSet()) { of(it) }
    return (local.filterNot { of(it) in newer } + others).sortedBy(::rank)
}
