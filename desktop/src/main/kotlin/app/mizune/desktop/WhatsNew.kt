package app.mizune.desktop

import app.mizune.ui.tr
import app.mizune.ui.Scrollbar
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.mizune.ui.ReleaseNotesText
import app.mizune.update.Updates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.reflect.KClass

/**
 * In the library's header (unless turned off) and in About, from the moment an update is found:
 * "1.2.0 on its way", filling up as it downloads, then "What's new in 1.2.0", which opens its notes
 * with a way to restart into it (it goes in at the next quit anyway). If it waits to be asked for,
 * "1.2.0 is out" opens its notes with a way to download it. Where this copy can't update itself it
 * links to the release instead.
 */
@Composable
fun UpdatePill(app: DesktopApp, onRestartToUpdate: () -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val update = app.updater.state.collectAsState().value
    if (pillText(update) == null) return
    Pill(update, progress = (update as? UpdateState.Downloading)?.progress, modifier) {
        when (update) {
            is UpdateState.Available -> openInBrowser(update.page)
            is UpdateState.Ready -> {
                app.updater.whatsNew.seen()
                app.settings.updateNotesSeen(update.version)
                open = true
            }
            else -> open = true
        }
    }
    if (open) {
        when (update) {
            is UpdateState.Offered, is UpdateState.Waiting -> WhatsNewDialog(
                eyebrow = if (update is UpdateState.Waiting) tr("Waiting for an unmetered connection") else tr("Out now"),
                version = update.version(),
                notes = update.notes(),
                confirm = if (update is UpdateState.Waiting) tr("Download now") else tr("Download"),
                onConfirm = {
                    open = false
                    app.updater.download()
                },
                later = if (update is UpdateState.Waiting) tr("Wait") else tr("Not now"),
                onDismiss = { open = false },
            )
            is UpdateState.Downloading -> WhatsNewDialog(
                eyebrow = tr("On its way · {0}%", (update.progress * 100).toInt()),
                version = update.version,
                notes = update.notes,
                confirm = tr("OK"),
                onConfirm = { open = false },
                onDismiss = { open = false },
            )
            is UpdateState.Ready -> WhatsNewDialog(
                eyebrow = tr("Ready to install"),
                version = update.version,
                notes = update.notes,
                confirm = tr("Restart now"),
                onConfirm = onRestartToUpdate,
                later = tr("Later"),
                aside = tr("Installs when you quit, if you'd rather wait"),
                onDismiss = { open = false },
            )
            else -> {}
        }
    }
}

private fun UpdateState.version() = when (this) {
    is UpdateState.Offered -> version
    is UpdateState.Waiting -> version
    else -> ""
}

private fun UpdateState.notes() = when (this) {
    is UpdateState.Offered -> notes
    is UpdateState.Waiting -> notes
    else -> ""
}

private fun pillText(update: UpdateState): String? = when (update) {
    is UpdateState.Offered -> tr("✦  {0} is out", update.version)
    is UpdateState.Waiting -> tr("✦  {0} is out", update.version)
    is UpdateState.Downloading -> tr("✦  {0} on its way · {1}%", update.version, (update.progress * 100).toInt())
    is UpdateState.Ready -> tr("✦  What's new in {0}", update.version)
    is UpdateState.Available -> tr("✦  {0} is out", update.version)
    else -> null
}

/**
 * The first launch of a newer version: what it brought, once, however it was installed (the
 * apps that update themselves keep the notes that came with the update; the rest fetch them).
 * Not if they were read before it went in, and not for someone who has just been welcomed.
 */
@Composable
fun JustUpdated(app: DesktopApp) {
    val settings = app.settings
    val due = settings.onboarded && settings.notesSeen.let { it == null || Updates.isNewer(APP_VERSION, it) }
    var notes by remember { mutableStateOf<String?>(null) }
    // decided once, before closing marks the notes seen
    val extension = remember { introducesExtension(settings.notesSeen, BrowserHost.everConnected(app.dataDir)) }
    LaunchedEffect(due) {
        // none to be had (offline, say) waits for the next launch
        if (due) notes = withContext(Dispatchers.IO) { app.updater.currentNotes() }
    }
    val shown = notes?.takeIf { due } ?: return
    fun close() {
        app.updater.whatsNew.seen()
        settings.updateNotesSeen(APP_VERSION)
        notes = null
    }
    if (extension) {
        ExtensionWhatsNew(APP_VERSION, shown, onClose = ::close)
        return
    }
    WhatsNewDialog(
        eyebrow = tr("Just updated"),
        version = APP_VERSION,
        notes = shown,
        confirm = tr("Let's go"),
        onConfirm = ::close,
        onDismiss = ::close,
    )
}

/**
 * One pill for every state of the update, so it changes over in place: once the download is
 * done the fill runs to the end and fades as the words crossfade and the pill resizes to them.
 */
@Composable
private fun Pill(update: UpdateState, progress: Float?, modifier: Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val primary = MaterialTheme.colorScheme.primary
    // runs to the end once it's downloaded; starts from nothing when a download begins
    val filled by animateFloatAsState(progress ?: if (update is UpdateState.Ready) 1f else 0f, label = "filled")
    val fillAlpha by animateFloatAsState(
        if (progress != null) 0.18f else 0f,
        tween(durationMillis = 500, delayMillis = 300),
        label = "fill",
    )
    // a new kind of message crossfades as the pill resizes to it; the percentage just ticks.
    // Keyed on the kind alone, with what each kind last said kept for the one fading out.
    val text = pillText(update).orEmpty()
    val said = remember { HashMap<KClass<out UpdateState>, String>() }
    SideEffect { said[update::class] = text }
    AnimatedContent(
        targetState = update::class,
        transitionSpec = {
            (fadeIn(tween(300, delayMillis = 300)) togetherWith fadeOut(tween(300, delayMillis = 300)))
                .using(SizeTransform { _, _ -> tween(300, delayMillis = 300) })
        },
        contentAlignment = Alignment.Center,
        modifier = modifier
            // squared off like the header's other controls and the cards below it, not a capsule
            .clip(RoundedCornerShape(7.dp))
            .background(primary.copy(alpha = if (hovered) 0.22f else 0.13f))
            .drawBehind { drawRect(primary.copy(alpha = fillAlpha), size = Size(size.width * filled, size.height)) }
            .hoverable(interaction)
            .clickable(interaction, indication = null, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand),
        label = "update",
    ) { kind ->
        Text(
            if (kind == update::class) text else said[kind].orEmpty(),
            style = MaterialTheme.typography.labelLarge,
            color = primary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun WhatsNewDialog(
    eyebrow: String,
    version: String,
    notes: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    later: String? = null,
    aside: String? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.width(480.dp).clip(RoundedCornerShape(16.dp)).background(scheme.surface),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 24.dp, top = 22.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // the icon carries its own margin, so 64 dp draws a 52 dp tile
                AppIcon(64.dp)
                Column {
                    Text(
                        eyebrow.uppercase(),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp,
                        color = scheme.primary,
                    )
                    Text(tr("What's new in {0}", version), style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
                }
            }
            HorizontalDivider(color = scheme.hairline)
            if (notes.isNotBlank()) {
                val scroll = rememberScrollState()
                Box(Modifier.fillMaxWidth().heightIn(max = 380.dp)) {
                    ReleaseNotesText(notes, Modifier.verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 18.dp))
                    Scrollbar(scroll)
                }
            } else {
                Text(
                    tr("Fixes and polish."),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp),
                )
            }
            HorizontalDivider(color = scheme.hairline)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (aside != null) {
                    Text(
                        aside,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                if (later != null) TextAction(later, onClick = onDismiss, modifier = Modifier.padding(end = 6.dp))
                Button(onClick = onConfirm, shape = RoundedCornerShape(8.dp), elevation = null) {
                    Text(confirm, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
