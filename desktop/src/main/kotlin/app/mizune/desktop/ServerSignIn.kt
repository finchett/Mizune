package app.mizune.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.mizune.servers.ServerAccount
import app.mizune.servers.ServerKind
import app.mizune.ui.MediaServers
import app.mizune.ui.ServerMark
import app.mizune.ui.ServerSignInFlow
import app.mizune.ui.SignInViews
import app.mizune.ui.Body
import app.mizune.ui.warningInk
import androidx.compose.foundation.layout.ColumnScope

private val DialogWidth = 400.dp
private val FieldWidth = DialogWidth - 48.dp

/** The sign-in dialog as the desktop app draws it. */
@Composable
fun ServerSignInDialog(servers: MediaServers) = ServerSignInFlow(servers, DesktopSignInViews)

private object DesktopSignInViews : SignInViews {
    override val saveProblem = "Mizune couldn't save the sign-in on this computer."
    override val continueInBrowser =
        "Sign in on the Plex page that opened in your browser. This window carries on once you have."
    override val warning: Color
        @Composable get() = MaterialTheme.colorScheme.warningInk

    @Composable
    override fun Dialog(
        title: String,
        onDismiss: () -> Unit,
        actions: @Composable RowScope.() -> Unit,
        content: @Composable ColumnScope.() -> Unit,
    ) = ServerDialog(title, onDismiss, actions, content)

    @Composable
    override fun MainAction(text: String, enabled: Boolean, onClick: () -> Unit) =
        app.mizune.desktop.MainAction(text, enabled, onClick)

    @Composable
    override fun TextAction(text: String, modifier: Modifier, onClick: () -> Unit) =
        app.mizune.desktop.TextAction(text, onClick = onClick, modifier = modifier)

    @Composable
    override fun SmallButton(text: String, onClick: () -> Unit) = app.mizune.desktop.SmallButton(text, onClick = onClick)

    @Composable
    override fun Input(
        value: String,
        onChange: (String) -> Unit,
        placeholder: String,
        password: Boolean,
        modifier: Modifier,
        onSubmit: () -> Unit,
    ) = TextInput(
        value, onChange, width = FieldWidth, placeholder = placeholder, password = password,
        modifier = modifier, onSubmit = onSubmit,
    )

    @Composable
    override fun Choice(name: String, detail: String, selected: Boolean, mono: Boolean, onClick: () -> Unit) =
        ServerChoice(name, detail, selected, mono, onClick)

    @Composable
    override fun Kinds(kind: ServerKind, onChange: (ServerKind) -> Unit) = KindChoice(kind, onChange)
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

@Composable
internal fun RemoveFolderDialog(onDismiss: () -> Unit, onRemove: () -> Unit) {
    ServerDialog(
        title = "Remove your media folder?",
        onDismiss = onDismiss,
        actions = {
            Spacer(Modifier.weight(1f))
            TextAction("Cancel", onClick = onDismiss, modifier = Modifier.padding(end = 6.dp))
            MainAction("Remove", onClick = onRemove)
        },
    ) {
        Body(
            "Mizune stops listing the videos in this folder. Nothing is deleted from your computer, " +
                "and if you choose the folder again, your progress is still there.",
        )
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
private fun ServerChoice(name: String, detail: String, selected: Boolean, mono: Boolean, onClick: () -> Unit) {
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
        ServerMark(scheme.control, scheme.controlLine)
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
