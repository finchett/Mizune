package app.mizune.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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

private val DialogWidth = 400.dp
private val FieldWidth = DialogWidth - 48.dp

/** The sign-in dialog, whenever [MediaServers.signIn] asks for it. */
@Composable
fun ServerSignInDialog(servers: MediaServers) {
    val request = servers.signIn ?: return
    key(request) { SignInSteps(servers, request.account) }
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
private fun SignInSteps(servers: MediaServers, again: ServerAccount?) {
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
        attempt(::passwordProblem) {
            val signedIn = io { JellyfinSignIn(servers.client).signIn(server.address, user.trim(), password) }
            finish(signedIn.account, signedIn.token)
        }
    }

    fun openPlexPage(pin: PlexPin) = scope.launch {
        io { servers.openPage(PlexSignIn(servers.client, servers.plexTv).authUrl(pin)) }
    }

    fun startPlex() = attempt(::plexProblem) {
        val pin = io { PlexSignIn(servers.client, servers.plexTv).start() }
        openPlexPage(pin)
        step = Step.Browser(pin)
    }

    fun addPlex(user: PlexUser, resource: PlexResource) = attempt(::saveProblem) {
        finish(PlexSignIn(servers.client, servers.plexTv).account(resource, user), resource.accessToken)
    }

    val cancel: @Composable () -> Unit = {
        TextAction("Cancel", onClick = servers::closeSignIn, modifier = Modifier.padding(end = 6.dp))
    }

    when (val now = step) {
        Step.Start -> ServerDialog(
            title = if (again == null) "Add a media server" else "Sign in to ${again.name}",
            onDismiss = servers::closeSignIn,
            actions = {
                Spacer(Modifier.weight(1f))
                cancel()
                if (kind == ServerKind.Jellyfin) {
                    MainAction("Continue", enabled = !busy && (address.isNotBlank() || picked != null), onClick = ::next)
                } else {
                    MainAction("Sign in with Plex", enabled = !busy, onClick = ::startPlex)
                }
            },
        ) {
            if (again == null) {
                KindChoice(kind) {
                    stop()
                    kind = it
                }
            }
            if (kind == ServerKind.Jellyfin) {
                if (found.isNotEmpty()) {
                    FieldLabel("On this network")
                    Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                        found.forEach { server ->
                            ServerChoice(server.name, server.address, selected = server == picked, mono = true) {
                                stop()
                                picked = server
                                address = ""
                            }
                        }
                    }
                }
                FieldLabel(if (found.isEmpty()) "Enter its address" else "Or enter its address")
                TextInput(
                    address,
                    {
                        address = it
                        if (it.isNotBlank()) picked = null
                        error = null
                    },
                    width = FieldWidth,
                    placeholder = "https://jellyfin.example.net",
                    onSubmit = ::next,
                )
            } else {
                Body("Mizune opens the Plex sign-in page in your browser. Your password goes to Plex, not to Mizune.")
            }
            Problem(error)
        }

        is Step.Password -> {
            var quickConnect by remember { mutableStateOf(false) }
            LaunchedEffect(now.server) {
                quickConnect = runCatching {
                    io { JellyfinSignIn(servers.client).quickConnectEnabled(now.server.address) }
                }.getOrDefault(false)
            }
            ServerDialog(
                title = "Sign in to ${now.server.name}",
                onDismiss = servers::closeSignIn,
                actions = {
                    if (quickConnect) TextAction("Use Quick Connect", onClick = { go(Step.Quick(now.server)) })
                    Spacer(Modifier.weight(1f))
                    cancel()
                    MainAction("Sign in", enabled = !busy && user.isNotBlank()) { signInWithPassword(now.server) }
                },
            ) {
                Body("Jellyfin at ${now.server.address.substringAfter("://")}")
                val first = remember { FocusRequester() }
                val second = remember { FocusRequester() }
                LaunchedEffect(Unit) { (if (user.isEmpty()) first else second).requestFocus() }
                FieldLabel("User name")
                TextInput(
                    user, { user = it; error = null }, width = FieldWidth,
                    modifier = Modifier.focusRequester(first), onSubmit = { signInWithPassword(now.server) },
                )
                FieldLabel("Password")
                TextInput(
                    password, { password = it; error = null }, width = FieldWidth, password = true,
                    modifier = Modifier.focusRequester(second), onSubmit = { signInWithPassword(now.server) },
                )
                Problem(error)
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
                            problem = "Mizune couldn't reach the Jellyfin server and is still trying."
                        }
                    }
                    finish(signedIn.account, signedIn.token)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    servers.logError("Quick Connect", e)
                    waiting = false
                    problem = quickConnectProblem(e)
                }
            }
            ServerDialog(
                title = "Sign in with Quick Connect",
                onDismiss = servers::closeSignIn,
                actions = {
                    TextAction("Use a password", onClick = { go(Step.Password(now.server)) })
                    Spacer(Modifier.weight(1f))
                    cancel()
                    if (!waiting) MainAction("Get a new code") { attempts++ }
                },
            ) {
                Body("In Jellyfin on a device where you're signed in, open your profile, choose Quick Connect and enter this code.")
                request?.takeIf { waiting }?.let {
                    Text(
                        it.code,
                        fontSize = 34.sp,
                        letterSpacing = 8.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
                    )
                }
                if (waiting) Waiting("Waiting for Jellyfin", Modifier.align(Alignment.CenterHorizontally))
                Problem(problem)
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
                            problem = "Mizune couldn't reach plex.tv and is still trying."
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
                    problem = plexProblem(e)
                }
            }
            ServerDialog(
                title = "Continue in your browser",
                onDismiss = servers::closeSignIn,
                actions = {
                    Spacer(Modifier.weight(1f))
                    cancel()
                    if (waiting) SmallButton("Open the page again") { openPlexPage(now.pin) }
                    else MainAction("Start again") { go(Step.Start) }
                },
            ) {
                Body("Sign in on the Plex page that opened in your browser. This window carries on once you have.")
                if (waiting) Waiting("Waiting for Plex")
                Problem(problem)
            }
        }

        is Step.Choose -> ServerDialog(
            title = "Choose a Plex server",
            onDismiss = servers::closeSignIn,
            actions = {
                Spacer(Modifier.weight(1f))
                cancel()
                MainAction("Add", enabled = !busy && chosen != null) { chosen?.let { addPlex(now.user, it) } }
            },
        ) {
            if (again != null) Body("This Plex account can't use ${again.name}. You can add another of its servers.")
            if (now.resources.isEmpty()) {
                Body("This Plex account has no servers that Mizune can use.")
            } else {
                Column(Modifier.padding(top = 12.dp).heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    now.resources.forEach { resource ->
                        val detail = listOfNotNull(
                            "On this network".takeIf { resource.connections.any { it.local } },
                            "Shared with you".takeIf { !resource.owned },
                        ).joinToString(" · ")
                        ServerChoice(resource.name, detail, selected = resource === chosen) { chosen = resource }
                    }
                }
                Text(
                    "Plex asks for Plex Pass or Remote Watch Pass to play from a server away from your network.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            Problem(error)
        }
    }
}

private fun saveProblem(e: Exception) = "Mizune couldn't save the sign-in on this computer."

/** A certificate that isn't trusted is worth saying as itself. */
private fun unreachable(e: ServerUnreachable, otherwise: String) =
    if (e.message?.contains("certificate") == true) "${e.message?.removeSuffix(".")}." else otherwise

private fun addressProblem(e: Exception) = when (e) {
    is ServerUnreachable -> unreachable(e, "Mizune couldn't reach a Jellyfin server at that address.")
    else -> "The server at that address isn't a Jellyfin server."
}

private fun passwordProblem(e: Exception) = when (e) {
    is ServerSignedOut -> "The user name or password isn't right."
    is ServerUnreachable -> unreachable(e, "Mizune couldn't reach the Jellyfin server.")
    is ServerError -> "Jellyfin couldn't sign you in: ${e.message?.removeSuffix(".")}."
    else -> saveProblem(e)
}

private fun quickConnectProblem(e: Exception) = when (e) {
    is ServerSignedOut -> "Jellyfin didn't accept the Quick Connect code."
    is ServerUnreachable -> unreachable(e, "Mizune couldn't reach the Jellyfin server.")
    is ServerError -> "Quick Connect didn't work: ${e.message?.removeSuffix(".")}."
    else -> saveProblem(e)
}

private fun plexProblem(e: Exception) = when (e) {
    is ServerSignedOut -> "Plex didn't accept the sign-in."
    is ServerUnreachable -> unreachable(e, "Mizune couldn't reach plex.tv.")
    is ServerError -> "${e.message?.removeSuffix(".")}."
    else -> saveProblem(e)
}

/** Asks before [account] is taken away. */
@Composable
internal fun RemoveServerDialog(account: ServerAccount, onDismiss: () -> Unit, onRemove: () -> Unit) {
    ServerDialog(
        title = "Remove ${account.name}?",
        onDismiss = onDismiss,
        actions = {
            Spacer(Modifier.weight(1f))
            TextAction("Cancel", onClick = onDismiss, modifier = Modifier.padding(end = 6.dp))
            MainAction("Remove", onClick = onRemove)
        },
    ) {
        Body("Mizune signs out and forgets this server. Nothing is deleted from the server.")
    }
}

/** A dialog like [DuplicateCardDialog]; a click outside leaves it, as the browser may be in front. */
@Composable
private fun ServerDialog(
    title: String,
    onDismiss: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(dismissOnClickOutside = false)) {
        Column(Modifier.width(DialogWidth).clip(RoundedCornerShape(16.dp)).background(scheme.surface)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                content()
            }
            HorizontalDivider(color = scheme.hairline)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = actions,
            )
        }
    }
}

@Composable
private fun MainAction(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(8.dp), elevation = null) {
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun Body(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = 8.dp),
)

@Composable
private fun FieldLabel(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = 12.dp, bottom = 5.dp),
)

@Composable
private fun Problem(text: String?) {
    if (text != null) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.warningInk,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun Waiting(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier.padding(top = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp)
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Jellyfin or Plex, as two segments of one control. */
@Composable
private fun KindChoice(kind: ServerKind, onChange: (ServerKind) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val gap = 2.dp
    val inner = 6.dp
    Row(
        Modifier.padding(top = 14.dp)
            .clip(RoundedCornerShape(inner + gap + 1.dp))
            .background(scheme.control)
            .border(1.dp, scheme.controlLine, RoundedCornerShape(inner + gap + 1.dp))
            .padding(gap + 1.dp),
    ) {
        ServerKind.entries.forEach {
            Text(
                it.name,
                style = MaterialTheme.typography.bodySmall,
                color = if (it == kind) scheme.onSurface else scheme.onSurfaceVariant,
                modifier = Modifier.clip(RoundedCornerShape(inner))
                    .background(if (it == kind) scheme.onSurface.copy(alpha = 0.1f) else Color.Transparent)
                    .clickable { onChange(it) }
                    .pointerHoverIcon(PointerIcon.Hand)
                    .padding(horizontal = 14.dp, vertical = 4.dp),
            )
        }
    }
}

/** A server to pick from a list. */
@Composable
private fun ServerChoice(name: String, detail: String, selected: Boolean, mono: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) scheme.onSurface.copy(alpha = 0.07f) else Color.Transparent)
            .border(1.dp, if (selected) scheme.primary.copy(alpha = 0.5f) else Color.Transparent, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ServerMark()
        Column {
            Text(name, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
            if (detail.isNotEmpty()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall.let { if (mono) it.copy(fontFamily = FontFamily.Monospace) else it },
                    color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Two stacked units in a small box, which marks a server in lists. */
@Composable
internal fun ServerMark() {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(scheme.control)
            .border(1.dp, scheme.controlLine, RoundedCornerShape(8.dp)),
        contentAlignment = Alignment.Center,
    ) {
        ServerGlyph(scheme.onSurfaceVariant)
    }
}

/** [ServerMark]'s two units on their own, for wherever a server is marked without the box. */
@Composable
internal fun ServerGlyph(color: Color) {
    Canvas(Modifier.size(14.dp, 12.dp)) {
        val line = 1.2.dp.toPx()
        val unit = Size(size.width - line, 4.5.dp.toPx())
        listOf(line / 2, size.height - unit.height - line / 2).forEach { top ->
            drawRoundRect(color, Offset(line / 2, top), unit, CornerRadius(1.5.dp.toPx()), style = Stroke(line))
        }
    }
}
