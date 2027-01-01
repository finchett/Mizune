package app.mizune.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerStatus
import app.mizune.servers.ServerStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Amber that can be read on the theme's surface. */
val ColorScheme.warningInk: Color
    get() = if (surface.luminance() > 0.5f) Color(0xFF875000) else Color(0xFFFFCA75)

/** What a server's row in the settings says under its name. */
fun serverDetail(account: ServerAccount, status: ServerStatus?): String = when (status) {
    ServerStatus.SignedOut -> tr("Signed out")
    ServerStatus.Unreachable -> tr("Can't be reached")
    else -> tr("{0} · signed in as {1}", account.kind.name, account.userName)
}

/** What a server icon's menu holds: how the server is, how its shows are listed and what to do about it. */
@Composable
fun ColumnScope.ServerMenu(
    servers: MediaServers,
    store: ServerStore,
    account: ServerAccount,
    onClose: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val status = servers.status(account)
    fun close(then: () -> Unit) {
        onClose()
        then()
    }
    MenuGroup(account.name, note = account.kind.name, first = true)
    val wrong = servers.problem(account)
    if (wrong == null) {
        MenuNote(tr("Signed in as {0}", account.userName))
    } else {
        Text(
            wrong,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.warningInk,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
    MenuGroup(tr("Server shows"))
    val mixed = store.serverShowsMixed(account.id)
    MenuChoice(tr("Mixed in"), selected = mixed) { close { store.setServerShowsMixed(account.id, true) } }
    MenuChoice(tr("In their own group"), selected = !mixed) { close { store.setServerShowsMixed(account.id, false) } }
    HorizontalDivider(Modifier.padding(vertical = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
    if (status == ServerStatus.Unreachable) {
        MenuChoice(tr("Try again"), selected = false) { close { scope.launch(Dispatchers.IO) { servers.check() } } }
    }
    if (status == ServerStatus.SignedOut) {
        MenuChoice(tr("Sign in…"), selected = false) { close { servers.openSignIn(account) } }
    }
    MenuChoice(tr("Server settings…"), selected = false) { close(onOpenSettings) }
}
