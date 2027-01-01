package app.mizune.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.mizune.subs.Cue
import app.mizune.subs.SubtitleFiles
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.shortName
import app.mizune.subs.sync.SpeechDetector
import app.mizune.subs.sync.SyncReference
import app.mizune.subs.sync.SubtitleSync
import app.mizune.subs.sync.TrackTimings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** What the Timing group needs of a player: its tracks as they came, and showing one as it's lined up now. */
interface TimedPlayer {
    /** What the video's tracks' timings are kept under. */
    val timingKey: String
    val position: StateFlow<Double>
    val offset: StateFlow<Double>
    val primary: StateFlow<SubtitleTrack?>
    val secondary: StateFlow<SubtitleTrack?>

    fun shiftOffset(delta: Double)

    /** [track] as it came, before any lining up. */
    fun original(track: SubtitleTrack): SubtitleTrack

    /** Shows [track] as it's lined up now; returns it as shown. */
    fun retime(track: SubtitleTrack): SubtitleTrack
}

/** What a track is called in the Timing group: its language, or its name when that isn't known. */
fun timingTitle(track: SubtitleTrack): String =
    SubtitleFiles.effectiveLanguage(track)?.let(SubtitleFiles::language)?.let { languageLabel(it.code) } ?: track.shortName

/** How the Timing group shows a track: what's said under its name, in which tone, and what can be done. */
data class TimingRow(
    val track: SubtitleTrack,
    val title: String,
    val detail: String,
    val tone: Tone,
    val action: Action?,
    val actionEnabled: Boolean = true,
    val correction: SubtitleSync.Result? = null,
) {
    enum class Tone { Quiet, Done, Doubt }
    enum class Action {
        LineUp, SyncToStudy, Stop, Undo, TryAgain;

        val label: String get() = when (this) {
            LineUp -> tr("Line up")
            SyncToStudy -> tr("Sync to study")
            Stop -> tr("Stop")
            Undo -> tr("Undo")
            TryAgain -> tr("Try again")
        }
    }
}

/** [track]'s row; [waitsFor] names the track lined up first, while that's being done. */
@Composable
fun timingRow(sources: SubtitleSources, key: String, track: SubtitleTrack, waitsFor: SubtitleTrack? = null): TimingRow {
    val title = timingTitle(track)
    val busy = sources.liningUp(key, track.key)
    val syncToStudy = waitsFor != null && waitsFor !== track && waitsFor.cues.isNotEmpty()
    val waiting = waitsFor != null && sources.liningUp(key, waitsFor.key)
    val settled = settledTimingRow(sources, key, track, title, actionEnabled = !busy && !waiting)
    if (showTimingProgress(busy, key to track.key)) {
        val detail = if (syncToStudy) tr("Syncing to study…") else tr("Listening…")
        return TimingRow(track, title, detail, TimingRow.Tone.Quiet, TimingRow.Action.Stop, correction = settled.correction)
    }
    if (syncToStudy && settled.action != null) return settled.copy(action = TimingRow.Action.SyncToStudy)
    return settled
}

private fun settledTimingRow(
    sources: SubtitleSources,
    key: String,
    track: SubtitleTrack,
    title: String,
    actionEnabled: Boolean = true,
): TimingRow {
    if (track.pictures != null) return TimingRow(track, title, tr("Image-based subtitles"), TimingRow.Tone.Quiet, null)
    return when (val timing = sources.timings.get(key, track.key)) {
        TrackTimings.Timing.NotTried -> TimingRow(track, title, tr("Original timing"), TimingRow.Tone.Quiet, TimingRow.Action.LineUp, actionEnabled)
        TrackTimings.Timing.Unsure -> TimingRow(track, title, tr("No clear match"), TimingRow.Tone.Doubt, TimingRow.Action.TryAgain, actionEnabled)
        is TrackTimings.Timing.Moved ->
            TimingRow(track, title, timing.result.describe { tr(it) }, TimingRow.Tone.Done, TimingRow.Action.Undo, actionEnabled, timing.result)
    }
}

/** The current timing shown in the player options overview. */
@Composable
fun timingStatus(sources: SubtitleSources, player: TimedPlayer, primary: SubtitleTrack?, secondary: SubtitleTrack?): String? {
    val tracks = listOfNotNull(primary, secondary)
    val key = player.timingKey
    val busy = tracks.any { sources.liningUp(key, it.key) }
    if (showTimingProgress(busy, key)) return tr("Listening…")
    val track = tracks.firstOrNull() ?: return null
    val row = settledTimingRow(sources, key, track, timingTitle(track))
    return when (row.action) {
        TimingRow.Action.LineUp -> "Original"
        TimingRow.Action.TryAgain -> tr("Try again")
        else -> row.detail
    }
}

/** Keep short attempts visually quiet while leaving Stop available for longer work. */
@Composable
fun showTimingProgress(active: Boolean, key: Any?): Boolean {
    var visible by remember(active, key) { mutableStateOf(false) }
    LaunchedEffect(active, key) {
        if (active) {
            delay(1_000)
            visible = true
        }
    }
    return visible
}

/** Use the study track as shown, including any corrections. The player offset applies to both tracks. */
fun studyReference(study: SubtitleTrack): SyncReference.Timing =
    SyncReference.Timing(SubtitleSync.timing(study.cues), study.name, study.cues)

/** A translation follows the current study timestamps even when the study track was never synced to audio. */
suspend fun lineUpShown(
    sources: SubtitleSources,
    player: TimedPlayer,
    primary: SubtitleTrack?,
    secondary: SubtitleTrack?,
    speech: () -> SyncReference.Timing?,
    withPrimary: Boolean = true,
) {
    val key = player.timingKey
    var study = primary
    if (withPrimary && primary != null && primary.pictures == null) {
        val original = player.original(primary)
        withContext(Dispatchers.IO) { sources.lineUp(key, original, speech) } ?: return
        study = player.retime(primary)
    }
    if (secondary == null || secondary.pictures != null || secondary === primary) return
    val original = player.original(secondary)
    val lead = study?.takeIf { it.cues.isNotEmpty() }
    withContext(Dispatchers.IO) {
        sources.lineUp(key, original) { lead?.let(::studyReference) ?: speech() }
    } ?: return
    player.retime(secondary)
}

/** Undoes [track]'s lining up, so it plays as it came. */
fun undoLineUp(sources: SubtitleSources, player: TimedPlayer, track: SubtitleTrack): SubtitleTrack {
    sources.undoLineUp(player.timingKey, track.key)
    return player.retime(track)
}

/** How wide a stretch of the video the strip shows, in seconds, centred on now. */
const val STRIP_SECONDS = 24.0

/**
 * About 24 seconds of the video around [position]: its [speech] as grey hills, the lines [before]
 * they were lined up dashed above them, and where they sit now (with [correction] and [offset]) solid
 * below. While [listening], a jade edge sweeps along where the hills will be. Dragging it
 * sideways moves the lines: [onNudge] is told by how many seconds when the drag ends.
 */
@Composable
fun SpeechStrip(
    speech: FloatArray?,
    before: List<Cue>,
    correction: SubtitleSync.Result?,
    offset: Double,
    position: Double,
    listening: Boolean,
    onNudge: ((Double) -> Unit)?,
    modifier: Modifier = Modifier,
    animateInitialCorrection: Boolean = false,
    cueIdentity: Any? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val hill = scheme.onSurface.copy(alpha = 0.16f)
    val dashed = scheme.onSurfaceVariant.copy(alpha = 0.7f)
    val solid = scheme.primary
    val now = scheme.onSurface.copy(alpha = 0.55f)
    var dragged by remember { mutableFloatStateOf(0f) }
    var releasedOffset by remember(cueIdentity, before) { mutableStateOf<Float?>(null) }
    val offsetMotion = remember(cueIdentity, before) { Animatable(offset.toFloat()) }
    val nudge by rememberUpdatedState(onNudge)
    val speechAlpha = animateFloatAsState(if (speech != null && !listening) 1f else 0f, tween(220))
    val cueAlpha = animateFloatAsState(if (before.isEmpty()) 0f else 1f, tween(140))
    val target = remember(before, correction) { correction?.inOriginalOrder(before) ?: before }
    var movement by remember(cueIdentity, before) {
        val initial = if (animateInitialCorrection) before else target
        mutableStateOf(CueMovement(initial, initial))
    }
    LaunchedEffect(cueIdentity, before, target) {
        val start = movement.currentCues()
        if (start != target) {
            val next = CueMovement(start, target)
            movement = next
            next.progress.animateTo(1f, tween(360))
        }
    }
    LaunchedEffect(offsetMotion, offset, releasedOffset) {
        val from = releasedOffset
        if (from != null) {
            offsetMotion.snapTo(from)
            releasedOffset = null
        } else {
            offsetMotion.animateTo(offset.toFloat(), tween(180))
        }
    }
    val sweep = if (listening) {
        val transition = rememberInfiniteTransition()
        transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart))
    } else null

    var drag = Modifier.fillMaxWidth().height(40.dp)
    if (onNudge != null && !listening) drag = drag.pointerInput(offsetMotion) {
        detectHorizontalDragGestures(
            onDragEnd = {
                val seconds = dragged / size.width.coerceAtLeast(1) * STRIP_SECONDS
                releasedOffset = (releasedOffset ?: offsetMotion.value) + seconds.toFloat()
                dragged = 0f
                val steps = (seconds * 10).roundToInt()
                if (steps != 0) nudge?.invoke(steps / 10.0)
            },
            onDragCancel = { dragged = 0f },
        ) { change, amount ->
            change.consume()
            dragged += amount
        }
    }
    Canvas(modifier.then(drag)) {
        val width = size.width
        if (width <= 0f) return@Canvas
        val height = size.height
        val from = position - STRIP_SECONDS / 2
        fun x(time: Double) = ((time - from) / STRIP_SECONDS * width).toFloat()
        val top = height * 0.12f
        val bottom = height * 0.88f
        val hillTop = height * 0.22f
        val hillBottom = height * 0.76f

        // the hills
        if (speech != null && speechAlpha.value > 0f) {
            val path = Path()
            path.moveTo(0f, hillBottom)
            val columns = width.toInt().coerceAtLeast(1)
            for (c in 0..columns) {
                val t0 = from + c.toDouble() / columns * STRIP_SECONDS
                val t1 = from + (c + 1).toDouble() / columns * STRIP_SECONDS
                var level = 0f
                var i = (t0 * SpeechDetector.FRAMES_PER_SECOND).toInt()
                val end = (t1 * SpeechDetector.FRAMES_PER_SECOND).toInt()
                while (i <= end) {
                    if (i in speech.indices) level = maxOf(level, speech[i])
                    i++
                }
                path.lineTo(c.toFloat(), hillBottom - (hillBottom - hillTop) * level)
            }
            path.lineTo(width, hillBottom)
            path.close()
            drawPath(path, hill.copy(alpha = hill.alpha * speechAlpha.value))
        }
        if (sweep != null) {
            val edge = sweep.value * width
            drawRect(
                Brush.horizontalGradient(listOf(Color.Transparent, solid.copy(alpha = 0.35f)), startX = edge - width * 0.25f, endX = edge),
                topLeft = Offset(edge - width * 0.25f, hillTop),
                size = Size(width * 0.25f, hillBottom - hillTop),
            )
        }

        // the lines as they came, then as they sit now
        val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 3f))
        val originalInk = dashed.copy(alpha = dashed.alpha * cueAlpha.value)
        val adjustedInk = solid.copy(alpha = solid.alpha * cueAlpha.value)
        for (cue in before) {
            if (cue.sign || cue.end < from || cue.start > from + STRIP_SECONDS) continue
            drawLine(originalInk, Offset(x(cue.start), top), Offset(x(cue.end), top), strokeWidth = 2.dp.toPx(), pathEffect = dash)
        }
        val shift = (releasedOffset ?: offsetMotion.value) + dragged / width * STRIP_SECONDS
        val motion = movement
        val progress = motion.progress.value
        val visible = ArrayList<ClosedFloatingPointRange<Double>>()
        for ((index, cue) in motion.to.withIndex()) {
            val prior = motion.from[index]
            val start = shift + mix(prior.start, cue.start, progress)
            val end = shift + mix(prior.end, cue.end, progress)
            if (cue.sign || end < from || start > from + STRIP_SECONDS) continue
            visible += start..end
        }
        // Simultaneous cues share one lane. Draw their combined coverage once, including while they cross during a line-up.
        if (visible.isNotEmpty()) {
            visible.sortBy { it.start }
            val stroke = 3.dp.toPx()
            val capOverlap = stroke / width * STRIP_SECONDS
            fun drawSpan(start: Double, end: Double) =
                drawLine(adjustedInk, Offset(x(start), bottom), Offset(x(end), bottom), strokeWidth = stroke, cap = StrokeCap.Round)

            var start = visible.first().start
            var end = visible.first().endInclusive
            for (i in 1 until visible.size) {
                val next = visible[i]
                if (next.start <= end + capOverlap) {
                    end = maxOf(end, next.endInclusive)
                } else {
                    drawSpan(start, end)
                    start = next.start
                    end = next.endInclusive
                }
            }
            drawSpan(start, end)
        }
        // now
        drawLine(now, Offset(width / 2, 0f), Offset(width / 2, height), strokeWidth = 1.dp.toPx())
    }
}

private class CueMovement(val from: List<Cue>, val to: List<Cue>) {
    val progress = Animatable(if (from === to) 1f else 0f)

    fun currentCues(): List<Cue> {
        val fraction = progress.value
        if (fraction == 1f) return to
        return to.mapIndexed { index, cue ->
            val start = from[index]
            cue.copy(start = mix(start.start, cue.start, fraction), end = mix(start.end, cue.end, fraction))
        }
    }
}

private fun mix(from: Double, to: Double, fraction: Float): Double = from + (to - from) * fraction

/** − 0.0 s +: a tenth of a second each way; the value puts it back to none. */
@Composable
internal fun TimingNudge(offset: Double, enabled: Boolean = true, onShift: (Double) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    @Composable
    fun step(label: String, delta: Double) = Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = scheme.onSurfaceVariant,
        modifier = Modifier.clip(RoundedCornerShape(4.dp)).semantics {
            contentDescription = if (delta < 0) tr("Shift subtitles earlier") else tr("Shift subtitles later")
        }.clickable(enabled = enabled, role = Role.Button) { onShift(delta) }.padding(horizontal = 10.dp, vertical = 5.dp),
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        step("−", -0.1)
        Text(
            "%+.1f s".format(offset).replace("+0.0", "0.0"),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = if (offset == 0.0) scheme.onSurfaceVariant else scheme.primary,
            modifier = Modifier.width(48.dp).clip(RoundedCornerShape(4.dp)).clickable(enabled = enabled && offset != 0.0) { onShift(-offset) }
                .padding(vertical = 2.dp),
            textAlign = TextAlign.Center,
        )
        step("+", 0.1)
    }
}
