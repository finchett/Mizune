package app.mizune.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerKind
import app.mizune.servers.ServerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The media servers signed in to, and the way to add one. */
@Composable
fun MediaServersSection(servers: MediaServers, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    var removing by remember { mutableStateOf<ServerAccount?>(null) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsSection(tr("Media servers")) {
            if (servers.accounts.isEmpty()) {
                SettingRow(tr("No media servers"), tr("Jellyfin is added by its address, and Plex with your Plex account."))
            }
            servers.accounts.forEachIndexed { i, account ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                val status = servers.status(account)
                val fine = status == null || status == ServerStatus.Ok
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ServerMark(kind = account.kind, connected = fine)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(account.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                serverDetail(account, status),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (fine) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.warningInk,
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        if (status == ServerStatus.SignedOut) {
                            OutlinedButton(onClick = { servers.openSignIn(account) }) { Text(tr("Sign in…")) }
                        } else {
                            OutlinedButton(onClick = { scope.launch(Dispatchers.IO) { servers.signOut(account) } }) { Text(tr("Sign out")) }
                        }
                        OutlinedButton(onClick = { removing = account }) { Text(tr("Remove…")) }
                    }
                }
            }
            // the footer strip that adds one, as the dictionaries have
            Text(
                tr("+ Add a server…"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f))
                    .clickable { servers.openSignIn() }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            )
        }
        if (servers.accounts.isNotEmpty()) {
            Text(
                tr("To list a server's shows among your own folders rather than in their own group, choose Mixed in from the server's icon at the top of the library."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
    removing?.let { account ->
        RemoveServerDialog(account, serverDetail(account, servers.status(account)), onDismiss = { removing = null }) {
            removing = null
            scope.launch(Dispatchers.IO) { servers.remove(account) }
        }
    }
}

/** Asks before [account] is taken away; [detail] is its line from Settings. */
@Composable
private fun RemoveServerDialog(account: ServerAccount, detail: String, onDismiss: () -> Unit, onRemove: () -> Unit) {
    PhoneSignInViews.Dialog(
        title = tr("Remove {0}?", account.name),
        mark = account.kind,
        subtitle = detail,
        onDismiss = onDismiss,
        actions = {
            Spacer(Modifier.weight(1f))
            PhoneSignInViews.SecondaryAction(tr("Cancel"), onDismiss)
            PhoneSignInViews.MainAction(tr("Remove"), true, onRemove)
        },
    ) {
        DialogParagraph(tr("Mizune signs out and forgets this server. Nothing is deleted from the server."))
    }
}

/** Asks before the media folder is no longer listed. */
@Composable
internal fun RemoveFolderDialog(onDismiss: () -> Unit, onRemove: () -> Unit) {
    PhoneSignInViews.Dialog(
        title = tr("Remove your media folder?"),
        onDismiss = onDismiss,
        actions = {
            Spacer(Modifier.weight(1f))
            PhoneSignInViews.SecondaryAction(tr("Cancel"), onDismiss)
            PhoneSignInViews.MainAction(tr("Remove"), true, onRemove)
        },
    ) {
        DialogParagraph(
            tr("Mizune stops listing the videos in this folder. Nothing is deleted from your phone, and if you choose the folder again, your progress is still there."),
        )
    }
}

/** The sign-in dialog, whenever [MediaServers.signIn] asks for it. */
@Composable
fun ServerSignInDialog(servers: MediaServers) = ServerSignInFlow(servers, PhoneSignInViews)

/** The radius of every button and field in the dialog. */
private val ButtonRadius = 10.dp

/** How far the footer's buttons sit from the dialog's edges. */
private val FooterInset = 12.dp

/** The dialog's own radius, so its corners run round the footer buttons' at an even distance. */
private val DialogRadius = ButtonRadius + FooterInset

/** The room inside the footer's buttons and text actions, which three of them have to fit across a phone. */
private val ButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
private val TextPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)

/** How far a list's rows are set in from the list, and apart. */
private val ListInset = 4.dp

/** The radius of the server list, a [ListInset] out from its rows'. */
private val ListRadius = ButtonRadius + ListInset

/** The Jellyfin or Plex choice: its segments' radius, and the gap round them inside its edge. */
private val KindRadius = 8.dp
private val KindGap = 3.dp

internal object PhoneSignInViews : SignInViews {
    override val saveProblem = tr("Mizune couldn't save the sign-in on this phone.")
    override val continueInBrowser =
        tr("Sign in on the Plex page that opened in your browser, then come back to Mizune.")
    override val warning: Color
        @Composable get() = MaterialTheme.colorScheme.warningInk

    @Composable
    override fun Dialog(
        title: String,
        onDismiss: () -> Unit,
        actions: @Composable RowScope.() -> Unit,
        content: @Composable ColumnScope.() -> Unit,
    ) = Dialog(title, null, null, onDismiss, actions, content)

    @Composable
    override fun Dialog(
        title: String,
        mark: ServerKind?,
        subtitle: String?,
        onDismiss: () -> Unit,
        actions: @Composable RowScope.() -> Unit,
        content: @Composable ColumnScope.() -> Unit,
    ) = Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false),
    ) {
        val scheme = MaterialTheme.colorScheme
        val shape = RoundedCornerShape(DialogRadius)
        Surface(
            shape = shape,
            color = scheme.surface,
            border = BorderStroke(1.dp, scheme.outlineVariant),
            modifier = Modifier.padding(16.dp).widthIn(max = 400.dp).fillMaxWidth(),
        ) {
            Column {
                // the words scroll, so the buttons stay in reach over a keyboard or on a phone held sideways
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (mark != null) ServerMark(kind = mark)
                        Column {
                            Text(title, style = MaterialTheme.typography.titleMedium)
                            if (subtitle != null) {
                                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                            }
                        }
                    }
                    content()
                }
                Row(
                    Modifier.fillMaxWidth().padding(FooterInset),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    content = actions,
                )
            }
        }
    }

    @Composable
    override fun MainAction(text: String, enabled: Boolean, onClick: () -> Unit) {
        Button(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(ButtonRadius), contentPadding = ButtonPadding) {
            Text(text, maxLines = 1)
        }
    }

    @Composable
    override fun SecondaryAction(text: String, onClick: () -> Unit) = SmallButton(text, onClick)

    @Composable
    override fun TextAction(text: String, modifier: Modifier, onClick: () -> Unit) {
        TextButton(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(ButtonRadius), contentPadding = TextPadding) {
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }

    @Composable
    override fun SmallButton(text: String, onClick: () -> Unit) {
        OutlinedButton(onClick = onClick, shape = RoundedCornerShape(ButtonRadius), contentPadding = ButtonPadding) {
            Text(text, maxLines = 1)
        }
    }

    @Composable
    override fun Input(
        value: String,
        onChange: (String) -> Unit,
        placeholder: String,
        password: Boolean,
        modifier: Modifier,
        onSubmit: () -> Unit,
    ) {
        // the address is the one field with an example in it
        val address = placeholder.isNotEmpty()
        OutlinedTextField(
            value,
            onChange,
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(ButtonRadius),
            placeholder = if (address) ({ Text(placeholder) }) else null,
            singleLine = true,
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = when {
                    password -> KeyboardType.Password
                    address -> KeyboardType.Uri
                    else -> KeyboardType.Text
                },
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { onSubmit() }),
        )
    }

    @Composable
    override fun Choice(name: String, detail: String, selected: Boolean, mono: Boolean, onClick: () -> Unit) =
        ServerChoice(null, name, detail, selected, mono, onClick)

    @Composable
    override fun Choice(kind: ServerKind, name: String, detail: String, selected: Boolean, mono: Boolean, onClick: () -> Unit) =
        ServerChoice(kind, name, detail, selected, mono, onClick)

    @Composable
    override fun Kinds(kind: ServerKind, onChange: (ServerKind) -> Unit) {
        val scheme = MaterialTheme.colorScheme
        val outer = RoundedCornerShape(KindRadius + KindGap + 1.dp)
        Row(
            Modifier.padding(top = 16.dp).fillMaxWidth().height(44.dp)
                .clip(outer)
                .background(scheme.onSurface.copy(alpha = 0.06f))
                .border(1.dp, scheme.onSurface.copy(alpha = 0.14f), outer)
                .padding(KindGap + 1.dp),
        ) {
            ServerKind.entries.forEach {
                val on = it == kind
                Row(
                    Modifier.weight(1f).fillMaxHeight()
                        .clip(RoundedCornerShape(KindRadius))
                        .background(if (on) scheme.onSurface.copy(alpha = 0.1f) else Color.Transparent)
                        .clickable { onChange(it) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    ServiceMark(it, scheme.onSurfaceVariant, connected = on)
                    Text(
                        it.name,
                        style = if (on) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
                        color = if (on) scheme.onSurface else scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    @Composable
    override fun Choices(content: @Composable ColumnScope.() -> Unit) = Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(ListRadius))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(ListInset),
        verticalArrangement = Arrangement.spacedBy(ListInset),
        content = content,
    )

    @Composable
    override fun Panel(content: @Composable ColumnScope.() -> Unit) = Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(ListRadius))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 16.dp, vertical = 18.dp),
        content = content,
    )
}

/** A server to pick from a list, marked as a server of [kind]. */
@Composable
private fun ServerChoice(kind: ServerKind?, name: String, detail: String, selected: Boolean, mono: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(ButtonRadius)
    Row(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(if (selected) scheme.primary.copy(alpha = 0.10f) else Color.Transparent)
            .border(1.dp, if (selected) scheme.primary.copy(alpha = 0.4f) else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ServerMark(kind = kind)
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
