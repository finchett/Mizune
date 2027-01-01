package app.mizune.desktop

import app.mizune.ui.tr
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import app.mizune.ui.ServerMenu
import app.mizune.ui.ServiceMark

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
    val status = app.servers.status(account)
    val broken = status == ServerStatus.Unreachable || status == ServerStatus.SignedOut
    Box {
        IconAction(
            onClick = { open = true },
            modifier = Modifier.semantics { contentDescription = tr("{0}, {1} server", account.name, account.kind.name) },
            color = color,
            hoverColor = hoverColor,
        ) {
            Box {
                ServiceMark(account.kind, if (broken) it.copy(alpha = it.alpha * 0.6f) else it, connected = !broken)
                if (broken) WarningDot(Modifier.align(Alignment.TopEnd))
            }
        }
        PlayerMenu(expanded = open, onDismiss = { open = false }, width = 280.dp) {
            ServerMenu(app.servers, app.settings, account, onClose = { open = false }, onOpenSettings)
        }
    }
}
