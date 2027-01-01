package app.mizune.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mizune.servers.DiscoveredServer
import app.mizune.servers.JellyfinSignIn
import app.mizune.servers.PlexPin
import app.mizune.servers.PlexResource
import app.mizune.servers.PlexSignIn
import app.mizune.servers.PlexUser
import app.mizune.servers.QuickConnect
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerError
import app.mizune.servers.ServerInfo
import app.mizune.servers.ServerKind
import app.mizune.servers.ServerSignedOut
import app.mizune.servers.ServerUnreachable
import app.mizune.servers.SignedIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The pieces of the sign-in dialog each app draws its own way; [ServerSignInDialog] puts them
 * together.
 */
interface SignInViews {
    /** What's said when the sign-in can't be kept. */
    val saveProblem: String

    /** What's said while Plex's page is open in the browser. */
    val continueInBrowser: String

    /** The colour a problem is said in. */
    val warning: Color
        @Composable get

    /** A dialog a tap or click outside doesn't close, as the browser may be in front. */
    @Composable
    fun Dialog(
        title: String,
        onDismiss: () -> Unit,
        actions: @Composable RowScope.() -> Unit,
        content: @Composable ColumnScope.() -> Unit,
    )

    @Composable
    fun MainAction(text: String, enabled: Boolean, onClick: () -> Unit)

    @Composable
    fun TextAction(text: String, modifier: Modifier, onClick: () -> Unit)

    @Composable
    fun SmallButton(text: String, onClick: () -> Unit)

    @Composable
    fun Input(
        value: String,
        onChange: (String) -> Unit,
        placeholder: String,
        password: Boolean,
        modifier: Modifier,
        onSubmit: () -> Unit,
    )

    /** A server to pick from a list, its [detail] in a monospaced face if [mono]. */
    @Composable
    fun Choice(name: String, detail: String, selected: Boolean, mono: Boolean, onClick: () -> Unit)

    /** Jellyfin or Plex. */
    @Composable
    fun Kinds(kind: ServerKind, onChange: (ServerKind) -> Unit)

    /** A [Dialog] about one server, with the [mark] of its kind beside the title and a [subtitle] under it. */
    @Composable
    fun Dialog(
        title: String,
        mark: ServerKind?,
        subtitle: String?,
        onDismiss: () -> Unit,
        actions: @Composable RowScope.() -> Unit,
        content: @Composable ColumnScope.() -> Unit,
    ) = Dialog(title, onDismiss, actions) {
        if (subtitle != null) DialogParagraph(subtitle)
        content()
    }

    /** The action beside the main one, such as Cancel. */
    @Composable
    fun SecondaryAction(text: String, onClick: () -> Unit) = TextAction(text, Modifier.padding(end = 6.dp), onClick)

    /** A [Choice] marked as a server of [kind]. */
    @Composable
    fun Choice(kind: ServerKind, name: String, detail: String, selected: Boolean, mono: Boolean, onClick: () -> Unit) =
        Choice(name, detail, selected, mono, onClick)

    /** The list that holds the [Choice]s, and for Jellyfin the address field too. */
    @Composable
    fun Choices(content: @Composable ColumnScope.() -> Unit) = Column(content = content)

    /** The panel a code or a wait is shown in. */
    @Composable
    fun Panel(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth(), content = content)
}

/** The sign-in dialog, whenever [MediaServers.signIn] asks for it. */
@Composable
fun ServerSignInFlow(servers: MediaServers, views: SignInViews) {
    val request = servers.signIn ?: return
    key(request) { SignInSteps(servers, request.account, views) }
}

private sealed interface Step {
    /** Which kind of server, and for Jellyfin which one. */
    data object Start : Step
    data class Password(val server: ServerInfo) : Step
    data class Quick(val server: ServerInfo) : Step
    data class Browser(val pin: PlexPin) : Step
    class Choose(val user: PlexUser, val resources: List<PlexResource>) : Step
}

private suspend fun <T> io(call: () -> T): T = withContext(Dispatchers.IO) { call() }

@Composable
private fun SignInSteps(servers: MediaServers, again: ServerAccount?, views: SignInViews) {
    var kind by remember { mutableStateOf(again?.kind ?: ServerKind.Jellyfin) }
    var step by remember {
        mutableStateOf(
            if (again?.kind == ServerKind.Jellyfin) {
                Step.Password(ServerInfo(again.addresses.first(), again.serverId, again.name, ""))
            } else {
                Step.Start
            },
        )
    }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    fun stop() {
        job?.cancel()
        busy = false
        error = null
    }

    fun go(next: Step) {
        stop()
        step = next
    }

    /** Runs one request at a time, saying what [describe] makes of a failure. */
    fun attempt(describe: (Exception) -> String, request: suspend () -> Unit) {
        stop()
        busy = true
        job = scope.launch {
            try {
                request()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                servers.logError("media server sign-in", e)
                error = describe(e)
            }
            busy = false
        }
    }

    /** Keeps the sign-in and closes the dialog. */
    suspend fun finish(account: ServerAccount, token: String) {
        // signing in again to the same server keeps the account's id
        val kept = if (again != null && account.kind == again.kind && account.serverId == again.serverId) {
            account.copy(id = again.id)
        } else {
            account
        }
        io { servers.add(kept, token) }
        servers.closeSignIn()
    }

    var found by remember { mutableStateOf(emptyList<DiscoveredServer>()) }
    var picked by remember { mutableStateOf<DiscoveredServer?>(null) }
    var address by remember { mutableStateOf("") }
    if (again == null) {
        LaunchedEffect(Unit) {
            found = runCatching { io(servers.discover) }.getOrDefault(emptyList())
            if (address.isBlank()) picked = found.firstOrNull()
        }
    }
    var user by remember { mutableStateOf(again?.userName.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf<PlexResource?>(null) }

    fun next() {
        val target = address.trim().ifEmpty { picked?.address.orEmpty() }
        if (target.isEmpty() || busy) return
        attempt(::addressProblem) {
            val info = io { JellyfinSignIn(servers.client).publicInfo(target) }
            step = Step.Password(info)
        }
    }

    fun signInWithPassword(server: ServerInfo) {
        if (user.isBlank() || busy) return
        attempt({ passwordProblem(it, views.saveProblem) }) {
            val signedIn = io { JellyfinSignIn(servers.client).signIn(server.address, user.trim(), password) }
            finish(signedIn.account, signedIn.token)
        }
    }

    fun openPlexPage(pin: PlexPin) = scope.launch {
        io { servers.openPage(PlexSignIn(servers.client, servers.plexTv).authUrl(pin)) }
    }

    fun startPlex() = attempt({ plexProblem(it, views.saveProblem) }) {
        val pin = io { PlexSignIn(servers.client, servers.plexTv).start() }
        openPlexPage(pin)
        step = Step.Browser(pin)
    }

    fun addPlex(user: PlexUser, resource: PlexResource) = attempt({ views.saveProblem }) {
        finish(PlexSignIn(servers.client, servers.plexTv).account(resource, user), resource.accessToken)
    }

    val cancel: @Composable () -> Unit = {
        views.SecondaryAction(tr("Cancel"), servers::closeSignIn)
    }

    when (val now = step) {
        Step.Start -> views.Dialog(
            title = if (again == null) tr("Add a media server") else tr("Sign in to {0}", again.name),
            mark = again?.kind,
            subtitle = null,
            onDismiss = servers::closeSignIn,
            actions = {
                Spacer(Modifier.weight(1f))
                cancel()
                if (kind == ServerKind.Jellyfin) {
                    views.MainAction(tr("Continue"), !busy && (address.isNotBlank() || picked != null), ::next)
                } else {
                    views.MainAction(tr("Sign in with Plex"), !busy, ::startPlex)
                }
            },
        ) {
            if (again == null) {
                views.Kinds(kind) {
                    stop()
                    kind = it
                }
            }
            if (kind == ServerKind.Jellyfin) {
                val field: @Composable () -> Unit = {
                    views.Input(
                        address,
                        {
                            address = it
                            if (it.isNotBlank()) picked = null
                            error = null
                        },
                        placeholder = "https://jellyfin.example.net",
                        password = false,
                        modifier = Modifier,
                        onSubmit = ::next,
                    )
                }
                if (found.isEmpty()) {
                    Lead(tr("Enter the Jellyfin server's address."))
                    Spacer(Modifier.height(12.dp))
                    field()
                } else {
                    Lead(tr("Choose a Jellyfin server on this network, or enter a server's address."))
                    Spacer(Modifier.height(12.dp))
                    views.Choices {
                        Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            found.forEach { server ->
                                views.Choice(ServerKind.Jellyfin, server.name, server.address, server == picked, mono = true) {
                                    stop()
                                    picked = server
                                    address = ""
                                }
                            }
                        }
                        field()
                    }
                }
            } else {
                Lead(tr("Mizune opens the Plex sign-in page in your browser. Your password goes to Plex, not to Mizune."))
            }
            Problem(error, views)
        }

        is Step.Password -> {
            var quickConnect by remember { mutableStateOf(false) }
            LaunchedEffect(now.server) {
                quickConnect = runCatching {
                    io { JellyfinSignIn(servers.client).quickConnectEnabled(now.server.address) }
                }.getOrDefault(false)
            }
            views.Dialog(
                title = tr("Sign in to {0}", now.server.name),
                mark = ServerKind.Jellyfin,
                subtitle = "Jellyfin at ${now.server.address.substringAfter("://")}",
                onDismiss = servers::closeSignIn,
                actions = {
                    if (quickConnect) views.TextAction(tr("Use Quick Connect"), Modifier) { go(Step.Quick(now.server)) }
                    Spacer(Modifier.weight(1f))
                    cancel()
                    views.MainAction(tr("Sign in"), !busy && user.isNotBlank()) { signInWithPassword(now.server) }
                },
            ) {
                val first = remember { FocusRequester() }
                val second = remember { FocusRequester() }
                LaunchedEffect(Unit) { (if (user.isEmpty()) first else second).requestFocus() }
                FieldLabel(tr("User name"), first = true)
                views.Input(
                    user, { user = it; error = null }, placeholder = "", password = false,
                    modifier = Modifier.focusRequester(first), onSubmit = { signInWithPassword(now.server) },
                )
                FieldLabel(tr("Password"))
                views.Input(
                    password, { password = it; error = null }, placeholder = "", password = true,
                    modifier = Modifier.focusRequester(second), onSubmit = { signInWithPassword(now.server) },
                )
                Problem(error, views)
            }
        }

        is Step.Quick -> {
            var request by remember { mutableStateOf<QuickConnect?>(null) }
            var problem by remember { mutableStateOf<String?>(null) }
            var waiting by remember { mutableStateOf(true) }
            var attempts by remember { mutableStateOf(0) }
            LaunchedEffect(attempts) {
                request = null
                problem = null
                waiting = true
                try {
                    val jellyfin = io { JellyfinSignIn(servers.client) }
                    val asked = io { jellyfin.quickConnectStart(now.server.address) }
                    request = asked
                    var signedIn: SignedIn? = null
                    while (signedIn == null) {
                        delay(1_000)
                        try {
                            if (io { jellyfin.quickConnectPoll(now.server.address, asked.secret) }) {
                                signedIn = io { jellyfin.quickConnectFinish(now.server.address, asked.secret) }
                            }
                            problem = null
                        } catch (e: ServerUnreachable) {
                            // the network may only be away for a moment
                            problem = tr("Mizune couldn't reach the Jellyfin server and is still trying.")
                        }
                    }
                    finish(signedIn.account, signedIn.token)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    servers.logError("Quick Connect", e)
                    waiting = false
                    problem = quickConnectProblem(e, views.saveProblem)
                }
            }
            views.Dialog(
                title = tr("Sign in with Quick Connect"),
                mark = ServerKind.Jellyfin,
                subtitle = "${now.server.name} at ${now.server.address.substringAfter("://")}",
                onDismiss = servers::closeSignIn,
                actions = {
                    views.TextAction(tr("Use a password"), Modifier) { go(Step.Password(now.server)) }
                    Spacer(Modifier.weight(1f))
                    cancel()
                    if (!waiting) views.MainAction(tr("Get a new code"), true) { attempts++ }
                },
            ) {
                Lead(tr("In Jellyfin on a device where you're signed in, open your profile, choose Quick Connect and enter this code."))
                if (waiting) {
                    Spacer(Modifier.height(16.dp))
                    views.Panel {
                        Text(
                            // the space a code takes, before it comes
                            request?.code ?: " ",
                            fontSize = 32.sp,
                            lineHeight = 40.sp,
                            fontWeight = FontWeight.Medium,
                            // letter spacing trails the last digit too, so the same again goes before the first
                            letterSpacing = 10.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(start = 10.dp),
                        )
                        Waiting(tr("Waiting for Jellyfin"), Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp))
                    }
                }
                Problem(problem, views)
            }
        }

        is Step.Browser -> {
            var problem by remember { mutableStateOf<String?>(null) }
            var waiting by remember { mutableStateOf(true) }
            LaunchedEffect(now.pin) {
                try {
                    val plex = io { PlexSignIn(servers.client, servers.plexTv) }
                    var token: String? = null
                    while (token == null) {
                        delay(1_000)
                        try {
                            token = io { plex.poll(now.pin) }
                            problem = null
                        } catch (e: ServerUnreachable) {
                            problem = tr("Mizune couldn't reach plex.tv and is still trying.")
                        }
                    }
                    val signedIn: String = token
                    val account = io { plex.user(signedIn) }
                    val resources = io { plex.servers(signedIn) }
                    val same = resources.firstOrNull { it.machineIdentifier == again?.serverId }
                    if (same != null) {
                        finish(plex.account(same, account), same.accessToken)
                    } else {
                        chosen = resources.firstOrNull()
                        step = Step.Choose(account, resources)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    servers.logError("Plex sign-in", e)
                    waiting = false
                    problem = plexProblem(e, views.saveProblem)
                }
            }
            views.Dialog(
                title = tr("Continue in your browser"),
                mark = ServerKind.Plex,
                subtitle = null,
                onDismiss = servers::closeSignIn,
                actions = {
                    if (waiting) views.TextAction(tr("Open the page again"), Modifier) { openPlexPage(now.pin) }
                    Spacer(Modifier.weight(1f))
                    cancel()
                    if (!waiting) views.MainAction(tr("Start again"), true) { go(Step.Start) }
                },
            ) {
                Lead(views.continueInBrowser)
                if (waiting) {
                    Spacer(Modifier.height(16.dp))
                    views.Panel {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(
                                tr("Waiting for Plex"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 10.dp),
                            )
                        }
                    }
                }
                Problem(problem, views)
            }
        }

        is Step.Choose -> views.Dialog(
            title = tr("Choose a Plex server"),
            mark = ServerKind.Plex,
            subtitle = null,
            onDismiss = servers::closeSignIn,
            actions = {
                Spacer(Modifier.weight(1f))
                cancel()
                views.MainAction(tr("Add"), !busy && chosen != null) { chosen?.let { addPlex(now.user, it) } }
            },
        ) {
            if (again != null) DialogParagraph(tr("This Plex account can't use {0}. You can add another of its servers.", again.name))
            if (now.resources.isEmpty()) {
                DialogParagraph(tr("This Plex account has no servers that Mizune can use."))
            } else {
                Spacer(Modifier.height(16.dp))
                views.Choices {
                    Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        now.resources.forEach { resource ->
                            val detail = listOfNotNull(
                                tr("On this network").takeIf { resource.connections.any { it.local } },
                                tr("Shared with you").takeIf { !resource.owned },
                            ).joinToString(" · ")
                            views.Choice(ServerKind.Plex, resource.name, detail, resource === chosen, mono = false) { chosen = resource }
                        }
                    }
                }
                Text(
                    tr("Plex asks for Plex Pass or Remote Watch Pass to play from a server away from your network."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            Problem(error, views)
        }
    }
}

/** A certificate that isn't trusted is worth saying as itself. */
private fun unreachable(e: ServerUnreachable, otherwise: String) =
    if (e.message?.contains("certificate") == true) "${e.message?.removeSuffix(".")}." else otherwise

private fun addressProblem(e: Exception) = when (e) {
    is ServerUnreachable -> unreachable(e, tr("Mizune couldn't reach a Jellyfin server at that address."))
    else -> tr("The server at that address isn't a Jellyfin server.")
}

private fun passwordProblem(e: Exception, save: String) = when (e) {
    is ServerSignedOut -> tr("The user name or password isn't right.")
    is ServerUnreachable -> unreachable(e, tr("Mizune couldn't reach the Jellyfin server."))
    is ServerError -> tr("Jellyfin couldn't sign you in: {0}.", e.message?.removeSuffix("."))
    else -> save
}

private fun quickConnectProblem(e: Exception, save: String) = when (e) {
    is ServerSignedOut -> tr("Jellyfin didn't accept the Quick Connect code.")
    is ServerUnreachable -> unreachable(e, tr("Mizune couldn't reach the Jellyfin server."))
    is ServerError -> tr("Quick Connect didn't work: {0}.", e.message?.removeSuffix("."))
    else -> save
}

private fun plexProblem(e: Exception, save: String) = when (e) {
    is ServerSignedOut -> tr("Plex didn't accept the sign-in.")
    is ServerUnreachable -> unreachable(e, tr("Mizune couldn't reach plex.tv."))
    is ServerError -> "${e.message?.removeSuffix(".")}."
    else -> save
}

/** A dialog's paragraph. */
@Composable
fun DialogParagraph(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = 8.dp),
)

/** A step's opening paragraph, set further from the title than [DialogParagraph]. What follows it sets its own space. */
@Composable
private fun Lead(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = 14.dp),
)

@Composable
private fun FieldLabel(text: String, first: Boolean = false) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = if (first) 16.dp else 12.dp, bottom = 5.dp),
)

@Composable
private fun Problem(text: String?, views: SignInViews) {
    if (text != null) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = views.warning,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun Waiting(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp)
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
