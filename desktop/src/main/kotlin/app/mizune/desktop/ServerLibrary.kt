package app.mizune.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import app.mizune.library.Titles
import app.mizune.servers.ItemType
import app.mizune.servers.MediaServer
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerItem
import app.mizune.servers.ServerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** One server's copy of something in the library. */
internal data class ServerCopy(val account: ServerAccount, val item: ServerItem)

/** A page of the library that's on a media server. */
internal sealed interface ServerPlace {
    /** Each server's copy of what's shown; more than one only where servers share a local show. */
    val copies: List<ServerCopy>
    val above: ServerPlace?
    val title: String get() = copies.first().item.name
    /** The local folder of the same show, when its page is under that folder's. */
    val localShow: File? get() = null

    data class Show(override val copies: List<ServerCopy>, override val above: ServerPlace? = null) : ServerPlace

    /** The season numbered [number] of [show]; [copies] are the seasons. */
    data class Season(
        override val copies: List<ServerCopy>,
        val show: Show,
        val number: Int?,
        override val localShow: File? = null,
    ) : ServerPlace {
        override val above: ServerPlace get() = show
        override val title: String get() = copies.first().item.name.ifEmpty { "Season ${number ?: ""}".trim() }
    }

    /** A folder of a library that holds more than shows or films. */
    data class Folder(override val copies: List<ServerCopy>, override val above: ServerPlace? = null) : ServerPlace
}

/**
 * What the media servers have, as last listed, for the library to draw without waiting. The
 * listings are kept while a server can't be reached, so its cards can stay in place, faded, and on
 * disk in [keptIn] so that they're there after a restart. Signing out deletes them. The calls that
 * load block, so keep them off the UI thread.
 */
internal class ServerLibrary(
    private val servers: MediaServers,
    keptIn: File,
    private val logError: (String, Throwable) -> Unit,
) {
    /** A server's top level: what its libraries hold, and its own continue watching list. */
    class Home(val items: List<ServerItem>, val resume: List<ServerItem>)

    private val homes = mutableStateMapOf<String, Home>()
    private val listings = mutableStateMapOf<Pair<String, String>, List<ServerItem>>()

    private val items = mutableStateMapOf<Pair<String, String>, ServerItem>()

    private val kept = ServerListings(keptIn)

    /** The accounts whose top level has been listed in this run, rather than read from disk. */
    private val listed: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Counts each account's sign-outs, so that a listing that was on its way isn't kept after one. */
    private val forgotten = HashMap<String, Int>()

    /** What [changes] was when each place was last listed in this run. */
    private val listedAt = ConcurrentHashMap<Pair<String, String>, Int>()

    /** Counts changes made from the app, so that the library lists again. */
    var changes by mutableIntStateOf(0)
        private set

    init {
        for (account in servers.accounts) {
            val was = kept.read(account) ?: continue
            was.home?.let { homes[account.id] = it }
            was.children.forEach { (id, list) -> listings[account.id to id] = list }
            was.items.forEach { (id, item) -> items[account.id to id] = item }
        }
        servers.onForget = ::forget
    }

    /** The accounts whose shows belong in the library: all but those signed out. */
    val accounts: List<ServerAccount> get() = servers.accounts.filter { servers.status(it) != ServerStatus.SignedOut }

    fun reachable(account: ServerAccount) = servers.status(account) != ServerStatus.Unreachable

    fun home(account: ServerAccount): Home? = homes[account.id].takeIf { servers.status(account) != ServerStatus.SignedOut }

    /** Whether [account]'s top level has been asked of its server since the app started. */
    fun listed(account: ServerAccount) = account.id in listed

    /** What's directly inside [copy], or null until it has been listed. */
    fun children(copy: ServerCopy): List<ServerItem>? = listings[copy.account.id to copy.item.id]

    /** The item [id] of [account]'s server, or null until [loadItem] has asked for it. */
    fun item(account: ServerAccount, id: String): ServerItem? = items[account.id to id]

    fun loadItem(account: ServerAccount, id: String) = load(account, { it.item(id) }) { items[account.id to id] = it }

    /** Something was watched on a server, so what it has is listed again. */
    fun changed() {
        synchronized(this) { changes++ }
    }

    fun loadHome(account: ServerAccount) = load(account, { server ->
        val items = server.libraries().flatMap { library ->
            // a library of one kind is its shows or films; any other is browsed by its folders
            server.children(library)
        }
        Home(items.distinctBy { it.id }, server.resume())
    }) {
        homes[account.id] = it
        listed += account.id
    }

    fun loadChildren(copy: ServerCopy) {
        val at = changes
        load(copy.account, { it.children(copy.item) }) {
            listings[copy.account.id to copy.item.id] = it
            listedAt[copy.account.id to copy.item.id] = at
        }
    }

    /**
     * How [show]'s episodes are numbered, as far as [canPlace] needs: its seasons, and with more
     * than one of them each season's episodes too. Null until [loadNumbering] has listed them.
     */
    fun numbering(show: ServerCopy): List<Numbered>? {
        val children = children(show) ?: return null
        val seasons = children.filter { it.type == ItemType.Season }
        if (seasons.isEmpty()) return children.map { Numbered(it.seasonIndex, it.episodeIndex) }
        val marks = seasons.map { Numbered(it.seasonIndex, null) }
        if (!severalSeasons(seasons)) return marks
        return marks + seasons.flatMap { season ->
            val episodes = children(ServerCopy(show.account, season)) ?: return null
            episodes.map { Numbered(season.seasonIndex, it.episodeIndex) }
        }
    }

    /** Lists what [numbering] needs of [show] that hasn't been listed since the last change. */
    fun loadNumbering(show: ServerCopy) {
        fun fresh(copy: ServerCopy) {
            if (listedAt[copy.account.id to copy.item.id] != changes) loadChildren(copy)
        }
        fresh(show)
        val seasons = children(show).orEmpty().filter { it.type == ItemType.Season }
        if (severalSeasons(seasons)) seasons.forEach { fresh(ServerCopy(show.account, it)) }
    }

    private fun severalSeasons(seasons: List<ServerItem>) =
        seasons.mapNotNullTo(HashSet()) { it.seasonIndex?.takeIf { number -> number != 0 } }.size > 1

    /** Marks a video watched or unwatched on its server, in the background. */
    fun setPlayed(copy: ServerCopy, played: Boolean) {
        thread(isDaemon = true, name = "server-set-played") {
            load(copy.account, { it.setPlayed(copy.item.id, played) }) { changed() }
        }
    }

    /** Lets go of everything [accountId]'s server listed, on disk too. */
    private fun forget(accountId: String) {
        synchronized(forgotten) {
            forgotten[accountId] = (forgotten[accountId] ?: 0) + 1
            homes.remove(accountId)
            listings.keys.filter { it.first == accountId }.forEach(listings::remove)
            items.keys.filter { it.first == accountId }.forEach(items::remove)
            listed -= accountId
            listedAt.keys.removeIf { it.first == accountId }
            kept.delete(accountId)
        }
    }

    /** Asks [account]'s server for something with [ask], and [keep]s the answer unless signed out meanwhile. */
    private fun <T> load(account: ServerAccount, ask: (MediaServer) -> T, keep: (T) -> Unit) {
        if (servers.status(account) != ServerStatus.Ok) return
        val before = synchronized(forgotten) { forgotten[account.id] }
        val answer = try {
            ask(servers.server(account) ?: return)
        } catch (e: Exception) {
            logError("media server library", e)
            // the header's icon says what's wrong, if it's the connection or the sign-in
            servers.check()
            return
        }
        synchronized(forgotten) {
            if (forgotten[account.id] != before) return
            keep(answer)
            runCatching { save(account) }.onFailure { logError("keep media server listings", it) }
        }
    }

    private fun save(account: ServerAccount) {
        fun <T> Map<Pair<String, String>, T>.ofAccount() =
            entries.filter { it.key.first == account.id }.associate { it.key.second to it.value }
        kept.write(account, ServerListings.Kept(homes[account.id], listings.ofAccount(), items.ofAccount()))
    }
}

/** Lists each server's top level as the library appears, after changes and as the window regains focus. */
@Composable
internal fun LoadServerHomes(app: DesktopApp, focused: Boolean = LocalWindowInfo.current.isWindowFocused) {
    for (account in app.servers.accounts) key(account.id) {
        val status = app.servers.status(account)
        LaunchedEffect(status, app.serverLibrary.changes, focused) {
            if (focused || !app.serverLibrary.listed(account)) {
                withContext(Dispatchers.IO) { app.serverLibrary.loadHome(account) }
            }
        }
    }
}

/** Lists what's needed to tell whether each of [shows] can be merged with a local folder. */
@Composable
internal fun LoadShowNumbering(app: DesktopApp, shows: List<ServerCopy>) {
    for (copy in shows) key(copy.account.id, copy.item.id) {
        val status = app.servers.status(copy.account)
        LaunchedEffect(status, app.serverLibrary.changes) {
            withContext(Dispatchers.IO) { app.serverLibrary.loadNumbering(copy) }
        }
    }
}

/** Lists what's inside each of [copies], again after changes and as its server comes back. */
@Composable
internal fun LoadServerChildren(app: DesktopApp, copies: List<ServerCopy>) {
    for (copy in copies) key(copy.account.id, copy.item.id) {
        val status = app.servers.status(copy.account)
        LaunchedEffect(status, app.serverLibrary.changes) {
            withContext(Dispatchers.IO) { app.serverLibrary.loadChildren(copy) }
        }
    }
}

private val seasonFolder = Regex("""(?:season\s*|s)(\d{1,2})|第\s*(\d{1,2})\s*期|specials""", RegexOption.IGNORE_CASE)

/** The season a folder called [name] holds, 0 for specials, or null when it isn't a season's folder. */
internal fun seasonNumber(name: String): Int? {
    val match = seasonFolder.matchEntire(Titles.clean(name)) ?: return null
    return match.groupValues.drop(1).firstOrNull { it.isNotEmpty() }?.toInt() ?: 0
}

/**
 * The episodes in [server] to list beside local files: those whose number isn't among [local],
 * which gives each file's season (null when it could be any) and number. One that two servers
 * have is listed once, and one without a number is always listed.
 */
internal fun serverOnly(server: List<List<ServerCopy>>, local: List<Pair<Int?, Int>>): List<ServerCopy> {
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
