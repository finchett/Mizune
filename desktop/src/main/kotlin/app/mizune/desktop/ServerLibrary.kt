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
import java.text.Normalizer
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
 * listings are kept while a server can't be reached, so its cards can stay in place, faded. The
 * calls that load block, so keep them off the UI thread.
 */
internal class ServerLibrary(private val servers: MediaServers, private val logError: (String, Throwable) -> Unit) {
    /** A server's top level: what its libraries hold, and its own continue watching list. */
    class Home(val items: List<ServerItem>, val resume: List<ServerItem>)

    private val homes = mutableStateMapOf<String, Home>()
    private val listings = mutableStateMapOf<Pair<String, String>, List<ServerItem>>()

    private val items = mutableStateMapOf<Pair<String, String>, ServerItem>()

    /** Counts changes made from the app, so that the library lists again. */
    var changes by mutableIntStateOf(0)
        private set

    /** The accounts whose shows belong in the library: all but those signed out. */
    val accounts: List<ServerAccount> get() = servers.accounts.filter { servers.status(it) != ServerStatus.SignedOut }

    fun reachable(account: ServerAccount) = servers.status(account) != ServerStatus.Unreachable

    fun home(account: ServerAccount): Home? = homes[account.id].takeIf { servers.status(account) != ServerStatus.SignedOut }

    /** What's directly inside [copy], or null until it has been listed. */
    fun children(copy: ServerCopy): List<ServerItem>? = listings[copy.account.id to copy.item.id]

    /** The item [id] of [account]'s server, or null until [loadItem] has asked for it. */
    fun item(account: ServerAccount, id: String): ServerItem? = items[account.id to id]

    fun loadItem(account: ServerAccount, id: String) = load(account) { server ->
        items[account.id to id] = server.item(id)
    }

    /** Something was watched on a server, so what it has is listed again. */
    fun changed() {
        synchronized(this) { changes++ }
    }

    fun loadHome(account: ServerAccount) = load(account) { server ->
        val items = server.libraries().flatMap { library ->
            // a library of one kind is its shows or films; any other is browsed by its folders
            server.children(library)
        }
        homes[account.id] = Home(items.distinctBy { it.id }, server.resume())
    }

    fun loadChildren(copy: ServerCopy) = load(copy.account) { server ->
        listings[copy.account.id to copy.item.id] = server.children(copy.item)
    }

    /** Marks a video watched or unwatched on its server, in the background. */
    fun setPlayed(copy: ServerCopy, played: Boolean) {
        thread(isDaemon = true, name = "server-set-played") {
            load(copy.account) {
                it.setPlayed(copy.item.id, played)
                changed()
            }
        }
    }

    private fun load(account: ServerAccount, work: (MediaServer) -> Unit) {
        if (servers.status(account) != ServerStatus.Ok) return
        try {
            work(servers.server(account) ?: return)
        } catch (e: Exception) {
            logError("media server library", e)
            // the header's icon says what's wrong, if it's the connection or the sign-in
            servers.check()
        }
    }
}

/** Lists each server's top level as the library appears, after changes and as the window regains focus. */
@Composable
internal fun LoadServerHomes(app: DesktopApp, focused: Boolean = LocalWindowInfo.current.isWindowFocused) {
    for (account in app.servers.accounts) key(account.id) {
        val status = app.servers.status(account)
        LaunchedEffect(status, app.serverLibrary.changes, focused) {
            if (focused || app.serverLibrary.home(account) == null) {
                withContext(Dispatchers.IO) { app.serverLibrary.loadHome(account) }
            }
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

/** What two titles are matched by: the same whatever their case and the width of their characters. */
internal fun titleKey(title: String): String = Normalizer.normalize(title, Normalizer.Form.NFKC).trim().lowercase()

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
