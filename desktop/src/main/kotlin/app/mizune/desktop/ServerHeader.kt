package app.mizune.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerStatus
import app.mizune.ui.MenuChoice
import app.mizune.ui.MenuGroup
import app.mizune.ui.MenuNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Whether the servers' icons sit before the path, at the header's left, rather than beside the cog. */
internal const val SERVER_ICONS_AT_START = true

/** A server icon's button: the mark in [IconAction]'s padding, the size of the settings cog's. */
internal val ServerIconSize = 24.dp

/** Moves what it's on [by] to the left, and takes that much less room. */
internal fun Modifier.movedLeft(by: Dp): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val shift = by.roundToPx()
    layout((placeable.width - shift).coerceAtLeast(0), placeable.height) { placeable.place(-shift, 0) }
}

/** An icon for each media server signed in to, each opening its menu; nothing without any. */
@Composable
internal fun ServerIcons(
    app: DesktopApp,
    color: Color,
    hoverColor: Color,
    onOpenSettings: () -> Unit,
    modifier: Modifier,
    spacing: Modifier,
) {
    val accounts = app.servers.accounts
    if (accounts.isEmpty()) return
    Row(modifier.then(spacing), verticalAlignment = Alignment.CenterVertically) {
        for (account in accounts) key(account.id) { ServerIcon(app, account, color, hoverColor, onOpenSettings) }
    }
}

@Composable
private fun ServerIcon(app: DesktopApp, account: ServerAccount, color: Color, hoverColor: Color, onOpenSettings: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val status = app.servers.status(account)
    val broken = status == ServerStatus.Unreachable || status == ServerStatus.SignedOut
    Box {
        IconAction(
            onClick = { open = true },
            modifier = Modifier.semantics { contentDescription = "${account.name}, ${account.kind.name} server" },
            color = color,
            hoverColor = hoverColor,
        ) {
            Box {
                ServiceMark(account.kind, if (broken) it.copy(alpha = it.alpha * 0.6f) else it, connected = !broken)
                if (broken) WarningDot(Modifier.align(Alignment.TopEnd))
            }
        }
        PlayerMenu(expanded = open, onDismiss = { open = false }, width = 280.dp) {
            fun close(then: () -> Unit) {
                open = false
                then()
            }
            MenuGroup(account.name, note = account.kind.name, first = true)
            val wrong = when (status) {
                ServerStatus.Unreachable -> "Can't be reached at ${account.addresses.first().substringAfter("://").trimEnd('/')}"
                ServerStatus.SignedOut -> if (app.servers.hasNoToken(account)) {
                    "Mizune isn't signed in to this server."
                } else {
                    "The server signed Mizune out."
                }
                else -> null
            }
            if (wrong == null) {
                MenuNote("Signed in as ${account.userName}")
            } else {
                Text(
                    wrong,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.warningInk,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            MenuGroup("Server shows")
            val mixed = app.settings.serverShowsMixed(account.id)
            MenuChoice("Mixed in", selected = mixed) { close { app.settings.setServerShowsMixed(account.id, true) } }
            MenuChoice("In their own group", selected = !mixed) { close { app.settings.setServerShowsMixed(account.id, false) } }
            HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
            if (status == ServerStatus.Unreachable) {
                MenuChoice("Try again", selected = false) { close { scope.launch(Dispatchers.IO) { app.servers.check() } } }
            }
            if (status == ServerStatus.SignedOut) {
                MenuChoice("Sign in…", selected = false) { close { app.servers.openSignIn(account) } }
            }
            MenuChoice("Server settings…", selected = false) { close(onOpenSettings) }
        }
    }
}
