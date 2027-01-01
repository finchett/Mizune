package app.mizune.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalWindowInfo
import app.mizune.servers.ClientInfo
import app.mizune.servers.DiscoveredServer
import app.mizune.servers.JellyfinDiscovery
import app.mizune.servers.JellyfinServer
import app.mizune.servers.MediaServer
import app.mizune.servers.Opening
import app.mizune.servers.PlexServer
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerKind
import app.mizune.servers.ServerSecrets
import app.mizune.servers.ServerStatus
import app.mizune.servers.ServerStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread

internal fun Opening.Failed.displayMessage(): String = when (this) {
    is Opening.Failed.Unreachable -> tr("Mizune couldn't reach {0}.", server)
    is Opening.Failed.SignedOut -> tr("{0} needs you to sign in again.", server)
    is Opening.Failed.Refused -> tr("{0} wouldn't play this video: {1}", server, reason)
    is Opening.Failed.HttpError -> tr("{0} wouldn't play this video: it answered HTTP {1}", server, status)
}

/**
 * The media servers someone has signed in to. Accounts are in [ServerStore] and their tokens in
 * [secrets]. [server], [check], [add], [signOut] and [remove] block, so keep them off the UI
 * thread; everything else is Compose state for the UI to read.
 */
class MediaServers(
    private val settings: ServerStore,
    private val secrets: ServerSecrets,
    private val appVersion: String,
    /** This device's name, which servers list the sign-in under. */
    private val deviceName: () -> String,
    /** Opens a page in the browser, for signing in to Plex. */
    val openPage: (String) -> Unit,
    val plexTv: String = "https://plex.tv",
    val discover: () -> List<DiscoveredServer> = { JellyfinDiscovery.find() },
    val logError: (String, Throwable) -> Unit = { _, _ -> },
    private val connect: (ServerAccount, String, ClientInfo) -> MediaServer = ::mediaServer,
) {
    /** What servers are told about this install; made on first use, as the device's name can be slow. */
    val client: ClientInfo by lazy { ClientInfo(appVersion, deviceName(), settings.serverDeviceId) }

    val accounts: List<ServerAccount> get() = settings.serverAccounts

    private val lock = Any()
    private val built = HashMap<String, MediaServer>()
    /** Counts each account's sign-ins and sign-outs, so a slow check can't undo one. */
    private val revisions = HashMap<String, Int>()
    private val statuses = mutableStateMapOf<String, ServerStatus>()
    /** The accounts with no token, as of the last call here. */
    private val withoutToken = mutableStateMapOf<String, Boolean>()

    /** Whether tokens are in a file for want of a keyring (Linux), as of the last call here. */
    var keptInFile by mutableStateOf(false)
        private set

    /** A request for the sign-in dialog: to add a server, or for [account] to sign in again. */
    class SignIn(val account: ServerAccount?)

    var signIn by mutableStateOf<SignIn?>(null)
        private set

    /** Told an account's id when what its server listed is no longer the user's to see. */
    var onForget: (String) -> Unit = {}

    fun openSignIn(account: ServerAccount? = null) {
        signIn = SignIn(account)
    }

    fun closeSignIn() {
        signIn = null
    }

    /** Null until the account has been checked. */
    fun status(account: ServerAccount): ServerStatus? = statuses[account.id]

    /** Whether a signed out account is so for want of a token, rather than the server refusing it. */
    fun hasNoToken(account: ServerAccount): Boolean = withoutToken[account.id] == true

    /** The account's server, or null when the account is signed out or gone. */
    fun server(account: ServerAccount): MediaServer? = synchronized(lock) {
        val current = accounts.firstOrNull { it.id == account.id } ?: return null
        built[current.id] ?: secrets.read(current.id)?.let { token ->
            connect(current, token, client).also { built[current.id] = it }
        }
    }

    /** Asks every server, at once, whether it can be reached and still accepts its token. */
    fun check() {
        keptInFile = secrets.keptInFile
        accounts.map { thread(isDaemon = true, name = "server-check") { check(it) } }.forEach { it.join() }
    }

    private fun check(account: ServerAccount) {
        val revision = synchronized(lock) { revisions[account.id] }
        var noToken = false
        val status = runCatching {
            val server = server(account)
            noToken = server == null
            server?.check() ?: ServerStatus.SignedOut
        }
            .onFailure { logError("check media server", it) }
            .getOrDefault(ServerStatus.Unreachable)
        synchronized(lock) {
            if (revisions[account.id] == revision && accounts.any { it.id == account.id }) {
                withoutToken[account.id] = noToken
                statuses[account.id] = status
            }
        }
    }

    /**
     * Keeps a new sign-in and returns the account as kept: an account that's already here, by its
     * id or as the same user of the same server, is replaced and keeps its id.
     */
    fun add(account: ServerAccount, token: String): ServerAccount = synchronized(lock) {
        val old = accounts.firstOrNull { it.id == account.id }
            ?: accounts.firstOrNull { it.kind == account.kind && it.serverId == account.serverId && it.userId == account.userId }
        val kept = account.copy(id = old?.id ?: account.id)
        // first, so that a token that can't be kept leaves the accounts as they were
        secrets.write(kept.id, token)
        // another user of the server, or another server, has other things to list
        if (old != null && (old.serverId != kept.serverId || old.userId != kept.userId)) onForget(kept.id)
        settings.updateServerAccounts(
            if (old == null) accounts + kept else accounts.map { if (it.id == old.id) kept else it },
        )
        changed(kept.id)
        withoutToken.remove(kept.id)
        statuses[kept.id] = ServerStatus.Ok
        keptInFile = secrets.keptInFile
        kept
    }

    /** Forgets the token and asks the server to; the account stays, to sign in again. */
    fun signOut(account: ServerAccount) = forget(account) {
        withoutToken[account.id] = true
        statuses[account.id] = ServerStatus.SignedOut
    }

    /** Signs out and takes the account away. */
    fun remove(account: ServerAccount) = forget(account) {
        settings.updateServerAccounts(accounts.filter { it.id != account.id })
        settings.setServerShowsMixed(account.id, false)
        statuses.remove(account.id)
        withoutToken.remove(account.id)
    }

    private fun forget(account: ServerAccount, then: () -> Unit) {
        val server = synchronized(lock) {
            val server = runCatching { server(account) }.getOrNull()
            runCatching { secrets.delete(account.id) }.onFailure { logError("delete media server sign-in", it) }
            changed(account.id)
            then()
            onForget(account.id)
            keptInFile = secrets.keptInFile
            server
        }
        // the token is gone from here whether or not the server hears of it
        runCatching { server?.signOut() }.onFailure { logError("sign out of media server", it) }
    }

    private fun changed(accountId: String) {
        built.remove(accountId)
        revisions[accountId] = (revisions[accountId] ?: 0) + 1
    }
}

/** The client for [account]'s kind of server. */
fun mediaServer(account: ServerAccount, token: String, client: ClientInfo): MediaServer = when (account.kind) {
    ServerKind.Jellyfin -> JellyfinServer(account, token, client)
    ServerKind.Plex -> PlexServer(account, token, client)
}

/** What a problem with [account]'s server is, or null while there's none to speak of. */
fun MediaServers.problem(account: ServerAccount): String? = when (status(account)) {
    ServerStatus.Unreachable -> {
        val address = account.addresses.first().substringAfter("://").trimEnd('/')
        tr("Can't be reached at {0}", address)
    }
    ServerStatus.SignedOut -> if (hasNoToken(account)) tr("Mizune isn't signed in to this server.") else tr("The server signed Mizune out.")
    else -> null
}

/** Checks the servers when this appears and each time the window regains focus, never in between. */
@Composable
fun CheckServers(servers: MediaServers, focused: Boolean = LocalWindowInfo.current.isWindowFocused) {
    var checked by remember { mutableStateOf(false) }
    LaunchedEffect(focused) {
        if (focused || !checked) {
            checked = true
            withContext(Dispatchers.IO) { servers.check() }
        }
    }
}
