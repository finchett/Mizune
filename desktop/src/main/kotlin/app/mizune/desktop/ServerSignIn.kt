package app.mizune.desktop

import app.mizune.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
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
import app.mizune.ui.ServiceMark
import app.mizune.ui.ServerSignInFlow
import app.mizune.ui.SignInViews
import app.mizune.ui.DialogParagraph
import app.mizune.ui.warningInk
import androidx.compose.foundation.layout.ColumnScope

private val DialogWidth = 400.dp

/** How far the dialog's text is set in from its edges. */
private val DialogInset = 24.dp

/** How far the footer's buttons sit from the dialog's edges. */
private val FooterInset = 12.dp

/** The radius of every button and field in the dialog. */
private val ButtonRadius = 8.dp

/** The dialog's own radius, so its corners run round the footer buttons' at an even distance. */
private val DialogRadius = ButtonRadius + FooterInset

/** The height of the dialog's buttons, text actions and fields. */
private val ButtonHeight = 32.dp

/** How far a list's rows are set in from the list, and apart. */
private val ListInset = 4.dp

/** The radius of the server list, a [ListInset] out from its rows'. */
private val ListRadius = ButtonRadius + ListInset

/** The Jellyfin or Plex choice: its segments' radius, and the gap round them inside its edge. */
private val KindRadius = 6.dp
private val KindGap = 2.dp

/** The sign-in dialog as the desktop app draws it. */
@Composable
fun ServerSignInDialog(servers: MediaServers) = ServerSignInFlow(servers, DesktopSignInViews)

internal object DesktopSignInViews : SignInViews {
    override val saveProblem: String get() = tr("Mizune couldn't save the sign-in on this computer.")
    override val continueInBrowser: String get() =
        tr("Sign in on the Plex page that opened in your browser. This window carries on once you have.")
    override val warning: Color
        @Composable get() = MaterialTheme.colorScheme.warningInk

    @Composable
    override fun Dialog(
        title: String,
        onDismiss: () -> Unit,
        actions: @Composable RowScope.() -> Unit,
        content: @Composable ColumnScope.() -> Unit,
    ) = ServerDialog(title, null, null, onDismiss, actions, content)

    @Composable
    override fun Dialog(
        title: String,
        mark: ServerKind?,
        subtitle: String?,
        onDismiss: () -> Unit,
        actions: @Composable RowScope.() -> Unit,
        content: @Composable ColumnScope.() -> Unit,
    ) = ServerDialog(title, mark, subtitle, onDismiss, actions, content)

    @Composable
    override fun MainAction(text: String, enabled: Boolean, onClick: () -> Unit) =
        app.mizune.desktop.MainAction(text, enabled, onClick)

    @Composable
    override fun SecondaryAction(text: String, onClick: () -> Unit) = SecondaryButton(text, onClick)

    @Composable
    override fun TextAction(text: String, modifier: Modifier, onClick: () -> Unit) = FooterTextAction(text, modifier, onClick)

    @Composable
    override fun SmallButton(text: String, onClick: () -> Unit) = SecondaryButton(text, onClick)

    @Composable
    override fun Input(
        value: String,
        onChange: (String) -> Unit,
        placeholder: String,
        password: Boolean,
        modifier: Modifier,
        onSubmit: () -> Unit,
    ) = TextInput(
        value, onChange, placeholder = placeholder, password = password,
        modifier = modifier.fillMaxWidth(), onSubmit = onSubmit, height = ButtonHeight, radius = ButtonRadius,
    )

    @Composable
    override fun Choice(name: String, detail: String, selected: Boolean, mono: Boolean, onClick: () -> Unit) =
        ServerChoice(null, name, detail, selected, mono, onClick)

    @Composable
    override fun Choice(kind: ServerKind, name: String, detail: String, selected: Boolean, mono: Boolean, onClick: () -> Unit) =
        ServerChoice(kind, name, detail, selected, mono, onClick)

    @Composable
    override fun Kinds(kind: ServerKind, onChange: (ServerKind) -> Unit) = KindChoice(kind, onChange)

    @Composable
    override fun Choices(content: @Composable ColumnScope.() -> Unit) = Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(ListRadius))
            .background(MaterialTheme.colorScheme.card)
            .padding(ListInset),
        verticalArrangement = Arrangement.spacedBy(ListInset),
        content = content,
    )

    @Composable
    override fun Panel(content: @Composable ColumnScope.() -> Unit) = Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(ListRadius))
            .background(MaterialTheme.colorScheme.card)
            .padding(horizontal = 16.dp, vertical = 18.dp),
        content = content,
    )
}

/** Asks before [account] is taken away; [detail] is its line from Settings. */
@Composable
internal fun RemoveServerDialog(account: ServerAccount, detail: String, onDismiss: () -> Unit, onRemove: () -> Unit) {
    ServerDialog(
        title = tr("Remove {0}?", account.name),
        mark = account.kind,
        subtitle = detail,
        onDismiss = onDismiss,
        actions = {
            Spacer(Modifier.weight(1f))
            SecondaryButton(tr("Cancel"), onDismiss)
            MainAction(tr("Remove"), onClick = onRemove)
        },
    ) {
        Lead(tr("Mizune signs out and forgets this server. Nothing is deleted from the server."))
    }
}

@Composable
internal fun RemoveFolderDialog(onDismiss: () -> Unit, onRemove: () -> Unit) {
    ServerDialog(
        title = tr("Remove your media folder?"),
        onDismiss = onDismiss,
        actions = {
            Spacer(Modifier.weight(1f))
            SecondaryButton(tr("Cancel"), onDismiss)
            MainAction(tr("Remove"), onClick = onRemove)
        },
    ) {
        DialogParagraph(
            tr("Mizune stops listing the videos in this folder. Nothing is deleted from your computer, and if you choose the folder again, your progress is still there."),
        )
    }
}

/** A dialog's opening paragraph under a title with a mark, the same distance down as the sign-in steps'. */
@Composable
private fun Lead(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = 14.dp),
)

/**
 * A dialog like [DuplicateCardDialog]; a click outside leaves it, as the browser may be in front.
 * With a [mark], the server's kind sits beside the title, and [subtitle] under it.
 */
@Composable
private fun ServerDialog(
    title: String,
    mark: ServerKind? = null,
    subtitle: String? = null,
    onDismiss: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(DialogRadius)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(dismissOnClickOutside = false)) {
        Column(Modifier.width(DialogWidth).clip(shape).background(scheme.surface).border(1.dp, scheme.hairline, shape)) {
            Column(Modifier.fillMaxWidth().padding(start = DialogInset, end = DialogInset, top = DialogInset - 4.dp, bottom = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (mark != null) ServerMark(scheme.control, scheme.controlLine, mark)
                    Column {
                        Text(title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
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

/** The filled button of a dialog's footer. */
@Composable
private fun MainAction(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    FooterButton(
        text, enabled, onClick,
        fill = scheme.primary,
        hover = scheme.onPrimary.copy(alpha = 0.08f).compositeOver(scheme.primary),
        ink = scheme.onPrimary,
        line = Color.Transparent,
    )
}

/** The outlined button beside [MainAction], the same size. */
@Composable
private fun SecondaryButton(text: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    FooterButton(
        text, true, onClick,
        fill = scheme.control,
        hover = scheme.onSurface.copy(alpha = 0.06f).compositeOver(scheme.control),
        ink = scheme.onSurface,
        line = scheme.controlLine,
    )
}

@Composable
private fun FooterButton(text: String, enabled: Boolean, onClick: () -> Unit, fill: Color, hover: Color, ink: Color, line: Color) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(ButtonRadius)
    Box(
        Modifier.height(ButtonHeight)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(shape)
            .background(if (hovered && enabled) hover else fill)
            .border(1.dp, line, shape)
            .hoverable(interaction, enabled)
            .clickable(interaction, indication = null, enabled = enabled, onClick = onClick)
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1)
    }
}

/**
 * A text action in a dialog's footer: as tall as the buttons, with the same radius when hovered,
 * and set in so its text lines up with the dialog's.
 */
@Composable
private fun FooterTextAction(text: String, modifier: Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier.height(ButtonHeight)
            .clip(RoundedCornerShape(ButtonRadius))
            .background(if (hovered) scheme.onSurface.copy(alpha = 0.08f) else Color.Transparent)
            .hoverable(interaction)
            .clickable(interaction, indication = null, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = DialogInset - FooterInset),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = if (hovered) scheme.onSurface else scheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** Jellyfin or Plex, as the two halves of one control across the dialog, each with its mark. */
@Composable
private fun KindChoice(kind: ServerKind, onChange: (ServerKind) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val outer = RoundedCornerShape(KindRadius + KindGap + 1.dp)
    Row(
        Modifier.padding(top = 16.dp).fillMaxWidth().height(36.dp)
            .clip(outer)
            .background(scheme.control)
            .border(1.dp, scheme.controlLine, outer)
            .padding(KindGap + 1.dp),
    ) {
        ServerKind.entries.forEach {
            val on = it == kind
            Row(
                Modifier.weight(1f).fillMaxHeight()
                    .clip(RoundedCornerShape(KindRadius))
                    .background(if (on) scheme.onSurface.copy(alpha = 0.1f) else Color.Transparent)
                    .clickable { onChange(it) }
                    .pointerHoverIcon(PointerIcon.Hand),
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
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ServerMark(scheme.control, scheme.controlLine, kind)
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
