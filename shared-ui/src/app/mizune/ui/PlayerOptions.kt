package app.mizune.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mizune.media.AudioTrack
import app.mizune.subs.SubtitleTrack

/** Video options with a compact overview and a page for each set of choices. */
@Composable
fun PlayerOptionsCard(
    fill: Boolean,
    onFill: (Boolean) -> Unit,
    audioTracks: List<AudioTrack>,
    audioTrack: Int?,
    onAudio: (AudioTrack) -> Unit,
    tracks: List<SubtitleTrack>,
    primary: SubtitleTrack?,
    secondary: SubtitleTrack?,
    onPrimary: (SubtitleTrack) -> Unit,
    onSecondary: (SubtitleTrack?) -> Unit,
    offset: Double,
    onOffset: (Double) -> Unit,
    autoPause: Boolean,
    onAutoPause: (Boolean) -> Unit,
    landscapeLock: Boolean,
    onLandscapeLock: (Boolean) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    warning: @Composable (() -> Unit)? = null,
    studyScore: (@Composable (SubtitleTrack) -> String?)? = null,
    /** Choosing subtitle files for the video, and searching subtitle sources; null to leave it out. */
    files: SubtitleFileChoices? = null,
    /** Lining the tracks shown up with the video; null for the nudge alone. */
    lineUps: TimingChoices? = null,
) {
    var open by remember { mutableStateOf<String?>(null) }
    Column(modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Options"), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onDone) { Text(tr("Done")) }
        }
        if (warning != null) Box(Modifier.padding(end = 8.dp)) { warning() }
        BoxWithConstraints(Modifier.padding(end = 8.dp)) {
            // a phone on its side is short: the groups go side by side, closer together
            val wide = maxWidth >= TWO_COLUMNS
            val gap = if (wide) 12.dp else 18.dp
            val rowHeight = if (wide) 46.dp else 52.dp

            val audioChoices = audioTracks.map { track ->
                Choice(track.audioTitle(), track.detail, track.id == audioTrack) {
                    onAudio(track)
                    open = null
                }
            }
            val studyChoices = tracks.map { track ->
                val score = if (open == "study" || track === primary) studyScore?.invoke(track) else null
                val detail = listOfNotNull(score, track.trackDetail()).joinToString(" · ")
                Choice(track.trackTitle(tracks), detail, track === primary) {
                    onPrimary(track)
                    open = null
                }
            }
            val noTranslation = Choice(tr("None"), null, secondary == null) {
                onSecondary(null)
                open = null
            }
            val translationChoices = listOf(noTranslation) +
                tracks.filter { it !== primary }.map { track ->
                    Choice(track.trackTitle(tracks), track.trackDetail(), track === secondary) {
                        onSecondary(track)
                        open = null
                    }
                }

            @Composable
            fun picture(first: Boolean) {
                Label(tr("Picture"), if (first) 4.dp else gap)
                CompositionLocalProvider(LocalMenuRowHeight provides 44.dp) {
                    MenuSegments(listOf(tr("Whole picture"), tr("Fill the area")), if (fill) 1 else 0, Modifier) { onFill(it == 1) }
                }
            }

            @Composable
            fun section(id: String, title: String, value: String? = null, body: @Composable ColumnScope.() -> Unit) {
                MenuSection(title, value, open == id, { open = if (open == id) null else id }, body)
            }

            @Composable
            fun subtitleFiles() {
                files ?: return
                ActionRow(tr("Choose a file…"), null, rowHeight, onClick = files.onChoose)
                ActionRow(tr("Use a source…"), null, rowHeight, onClick = files.onUseSource)
                files.problem?.let { MenuNote(it) }
                if (files.chosen.isNotEmpty()) Label(tr("Added files"), gap)
                files.chosen.forEach { name ->
                    ActionRow(name, tr("Remove"), rowHeight) { files.onRemove(name) }
                }
            }

            @Composable
            fun timing() {
                if (lineUps == null) return TimingField(offset, onOffset)
                Field {
                    lineUps.rows.forEachIndexed { i, row ->
                        if (i > 0) HorizontalDivider(Modifier.padding(start = 14.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        val tone = when (row.tone) {
                            TimingRow.Tone.Done -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        TimingActionRow(row, tone, lineUps.onAction)
                        if (i == 0) {
                            lineUps.strip?.let { Box(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) { it() } }
                            MenuNote(tr("Fine-tune"))
                            TimingSteps(offset, onOffset)
                        }
                    }
                }
            }

            @Composable
            fun watching() {
                Label(tr("While watching"), gap)
                Field {
                    SwitchRow(tr("Stop at each line"), autoPause, onAutoPause, rowHeight)
                    HorizontalDivider(Modifier.padding(start = 14.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    SwitchRow(tr("Lock landscape"), landscapeLock, onLandscapeLock, rowHeight)
                }
            }

            @Composable
            fun subtitles() {
                Label(tr("Subtitles"), 4.dp)
                if (tracks.isNotEmpty()) {
                    section("study", tr("Study"), primary?.let(::timingTitle) ?: tr("None")) { Choices(studyChoices, wide) }
                    section("translation", tr("Translation"), secondary?.let(::timingTitle) ?: tr("None")) { Choices(translationChoices, wide) }
                }
                if (tracks.isNotEmpty() || offset != 0.0) {
                    section("timing", tr("Timing"), lineUps?.summary) { timing() }
                }
                if (files != null) section("files", tr("Add subtitles…")) { subtitleFiles() }
            }

            @Composable
            fun playback() {
                picture(first = true)
                if (audioChoices.isNotEmpty()) {
                    section("audio", tr("Audio"), audioChoices.firstOrNull { it.selected }?.title) { Choices(audioChoices, wide) }
                }
            }

            CompositionLocalProvider(LocalMenuRowHeight provides rowHeight) {
                // Each section animates its own height. A second animation here would chase
                // that changing height and keep resizing the scroll viewport after the tap.
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (wide) {
                        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            Column(Modifier.weight(1f)) { subtitles() }
                            Column(Modifier.weight(1f)) {
                                playback()
                                watching()
                            }
                        }
                    } else {
                        playback()
                        HorizontalDivider(Modifier.padding(horizontal = 4.dp, vertical = 8.dp))
                        subtitles()
                        watching()
                    }
                }
            }
        }
    }
}

/** How wide the choices can be shown in two columns. */
private val TWO_COLUMNS = 600.dp

@Composable
private fun Choices(choices: List<Choice>, wide: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.chunked(if (wide) 2 else 1).forEach { pair ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { choice ->
                    Row(
                        Modifier.weight(1f).fillMaxHeight().heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp))
                            .background(if (choice.selected) scheme.primary.copy(alpha = 0.12f) else scheme.onSurface.copy(alpha = 0.06f))
                            .clickable(onClick = choice.onClick).padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TwoLines(choice.title, choice.detail, if (choice.selected) scheme.primary else scheme.onSurface, Modifier.weight(1f))
                        Box(Modifier.width(20.dp), contentAlignment = Alignment.CenterEnd) {
                            if (choice.selected) Text("✓", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                        }
                    }
                }
                if (wide && pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

/**
 * The tracks shown, as the Timing field shows them ([rows], the study track first), with what
 * their actions do, with a [strip] of the lead track's cues.
 */
class TimingChoices(
    val rows: List<TimingRow>,
    val onAction: (TimingRow) -> Unit,
    val summary: String?,
    val strip: (@Composable () -> Unit)? = null,
)

/**
 * The subtitle files [chosen] for a video, by name, and the action to pick a source;
 * [problem] says what went wrong with the last file chosen.
 */
class SubtitleFileChoices(
    val chosen: List<String>,
    val problem: String?,
    val onChoose: () -> Unit,
    val onUseSource: () -> Unit,
    val onRemove: (String) -> Unit,
)

/** A row that does something: its [title], and an [action] at its end in the accent, or the title in it when there's none. */
@Composable
private fun ActionRow(title: String, action: String?, height: Dp, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = height).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, style = MaterialTheme.typography.bodyLarge,
            color = if (action == null) scheme.primary else scheme.onSurface,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        action?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = scheme.primary, modifier = Modifier.padding(start = 12.dp)) }
    }
}

private class Choice(val title: String, val detail: String?, val selected: Boolean, val onClick: () -> Unit)

@Composable
private fun Label(text: String, top: Dp, note: String? = null) =
    SectionLabel(text, Modifier.padding(start = 4.dp, end = 4.dp, top = top, bottom = 8.dp), note)

/** What every option sits in: a faint lift off the card, as the segments have. */
@Composable
private fun Field(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)),
    content = content,
)

/** A name over what tells it apart; the name may take two lines, so it's rarely cut short. */
@Composable
private fun TwoLines(title: String, detail: String?, color: Color, modifier: Modifier) {
    Column(modifier) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = color, maxLines = 2, overflow = TextOverflow.Ellipsis)
        detail?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The subtitles' shift: steps either side of where it stands, which a tap puts back in sync. */
@Composable
private fun TimingField(offset: Double, onOffset: (Double) -> Unit) = Field { TimingSteps(offset, onOffset) }

/** −1 −0.1, where it stands, +0.1 +1. */
@Composable
private fun TimingSteps(offset: Double, onOffset: (Double) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    run {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            @Composable
            fun step(label: String, delta: Double) = Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.weight(1f).fillMaxHeight().clickable { onOffset(offset + delta) }.wrapContentHeight(),
            )
            step("−1", -1.0)
            step("−0.1", -0.1)
            Text(
                if (offset == 0.0) tr("In sync") else "%+.1f s".format(offset),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                color = if (offset == 0.0) scheme.onSurfaceVariant else scheme.primary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.weight(1.6f).fillMaxHeight()
                    .clickable(enabled = offset != 0.0) { onOffset(0.0) }
                    .wrapContentHeight(),
            )
            step("+0.1", 0.1)
            step("+1", 1.0)
        }
    }
}

@Composable
private fun SwitchRow(title: String, on: Boolean, onChange: (Boolean) -> Unit, height: Dp) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = height).clickable { onChange(!on) }.padding(start = 14.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onChange)
    }
}
