package app.mizune.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.mizune.ui.TimingActionRow
import app.mizune.ui.SpeechStrip
import app.mizune.ui.TimingNudge
import app.mizune.ui.TimingRow
import app.mizune.ui.lineUpShown
import app.mizune.ui.showTimingProgress
import app.mizune.ui.timingRow
import app.mizune.ui.undoLineUp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ColumnScope.TimingItems(app: DesktopApp, session: PlayerSession, scope: CoroutineScope) {
    val sources = app.subtitleSources
    val key = session.timingKey
    val primary by session.primary.collectAsState()
    val secondary by session.secondary.collectAsState()
    val offset by session.offset.collectAsState()
    val rows = listOfNotNull(
        primary?.let { timingRow(sources, key, session, it) },
        secondary?.let { timingRow(sources, key, session, it, waitsFor = primary) },
    )
    if (rows.isEmpty()) return
    LaunchedEffect(key) { sources.seen(key) }

    fun act(row: TimingRow) {
        when (row.action) {
            TimingRow.Action.LineUp, TimingRow.Action.SyncToStudy, TimingRow.Action.TryAgain -> scope.launch {
                val study = row.track === primary
                lineUpShown(sources, session, primary, secondary.takeIf { study || it === row.track }, speechReference(app, session), withPrimary = study)
            }
            TimingRow.Action.Stop -> sources.stop(key, session.original(row.track).name)
            TimingRow.Action.Undo -> undoLineUp(sources, session, row.track)
            null -> Unit
        }
    }

    val scheme = MaterialTheme.colorScheme
    for (row in rows) {
        val tone = when (row.tone) {
            TimingRow.Tone.Done -> scheme.primary
            TimingRow.Tone.Doubt -> scheme.onSurfaceVariant
            TimingRow.Tone.Quiet -> scheme.onSurfaceVariant
        }
        TimingActionRow(row, tone, ::act)
        if (row === rows.first()) StudyStrip(app, session, row, offset)
    }
}

/** The automatic line-up result, followed by the regular player status. */
@Composable
internal fun LinedUpNote(
    app: DesktopApp,
    session: PlayerSession,
    modifier: Modifier = Modifier,
    overlay: Boolean = false,
    fallback: @Composable () -> Unit = {},
) {
    val sources = app.subtitleSources
    val key = session.timingKey
    val said = sources.announcement(key)
    LaunchedEffect(said) {
        if (said != null) {
            kotlinx.coroutines.delay((ANNOUNCED_MS - (System.currentTimeMillis() - said.at)).coerceAtLeast(0))
            if (sources.announcement(key) === said) sources.dismiss(key)
        }
    }
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(8.dp)
    Crossfade(said, modifier.animateContentSize(tween(220)), animationSpec = tween(180)) { announcement ->
        if (announcement == null) {
            fallback()
        } else {
            val padding = if (overlay) Modifier.background(scheme.surface, shape).padding(horizontal = 12.dp, vertical = 8.dp) else Modifier
            Row(padding, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(announcement.text, style = MaterialTheme.typography.labelMedium, color = scheme.onSurface, maxLines = 1)
                if (announcement.canUndo) {
                    Text(
                        "Undo",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.primary,
                        modifier = Modifier.clip(RoundedCornerShape(4.dp)).clickable {
                            session.tracks.value.firstOrNull { session.original(it).name == announcement.track }?.let { undoLineUp(sources, session, it) }
                            sources.dismiss(key)
                        }.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

/** The cog, with a jade dot while a track is being lined up, and after one lined itself up until the menu's been opened. */
@Composable
internal fun TimingCog(app: DesktopApp, session: PlayerSession, color: androidx.compose.ui.graphics.Color) {
    val sources = app.subtitleSources
    val tracks by session.tracks.collectAsState()
    val busy = tracks.any { sources.liningUp(session.timingKey, session.original(it).name) }
    val listening = showTimingProgress(busy, session.timingKey)
    androidx.compose.foundation.layout.Box {
        SettingsCog(color)
        if (listening || sources.fresh(session.timingKey)) {
            androidx.compose.foundation.layout.Box(
                Modifier.align(Alignment.TopEnd).offset(3.dp, (-3).dp).size(6.dp)
                    .background(MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape),
            )
        }
    }
}

/** How long a line-up that came by itself is said in the header. */
private const val ANNOUNCED_MS = 8_000L

/** The strip under the lead track and the nudge. */
@Composable
private fun StudyStrip(app: DesktopApp, session: PlayerSession, row: TimingRow, offset: Double) {
    val position by session.position.collectAsState()
    val listening = row.action == TimingRow.Action.Stop
    // the speech, once the video's sound has been listened to; read again when a line-up ends
    val speech by produceState<FloatArray?>(null, row.detail) {
        value = withContext(Dispatchers.IO) { app.cachedSpeech(session.video) }
    }
    SpeechStrip(
        speech = speech,
        before = session.original(row.track).cues,
        correction = row.correction,
        offset = offset,
        position = position,
        listening = listening,
        onNudge = { session.shiftOffset(it) },
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp).clip(RoundedCornerShape(6.dp)),
    )
    Row(
        Modifier.fillMaxWidth().padding(start = 10.dp, end = 6.dp, top = 2.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Fine-tune",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TimingNudge(offset) { session.shiftOffset(it) }
    }
}
