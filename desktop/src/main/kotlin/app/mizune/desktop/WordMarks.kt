package app.mizune.desktop

import app.mizune.ui.frequencyHint
import app.mizune.ui.hint
import app.mizune.ui.tr
import app.mizune.ui.DeckIcon
import app.mizune.ui.FrequencyIcon
import app.mizune.ui.MarkIcon
import app.mizune.ui.FrequencyPalette
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.mizune.dictionary.MarkKind
import app.mizune.dictionary.WordMark

internal data class FrequencyMark(val rank: Double, val palette: FrequencyPalette) {
    val band = palette.band(rank)
    val hint: String get() = frequencyHint(rank)
}

/**
 * [marks] in a row, each with a faint rounded shade behind it under the pointer (drawn past its
 * edges, so it takes no room). Shortly after, what the one under the pointer means shows in a hint
 * just to the row's left, in the room the reading leaves, fading and sliding in from the marks;
 * going from one mark to the next, only its words change.
 */
@Composable
internal fun WordMarks(marks: List<WordMark>, frequency: FrequencyMark?, deckMatch: String?, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    var pointedAt by remember { mutableStateOf<String?>(null) }
    var says by remember { mutableStateOf("") }
    val shown = remember { MutableTransitionState(false) }
    val deckHint = deckMatch?.let { tr("{0} is already in Anki", it) }
    val deckNames = LocalSubtitleWords.current?.deckNames
    LaunchedEffect(pointedAt, deckNames) {
        val mark = pointedAt
        if (mark != null) {
            if (!shown.targetState) delay(MARK_HINT_DELAY_MS)
            says = if (deckMatch != null && mark == deckHint && deckNames != null) {
                val names = withContext(Dispatchers.IO) { runCatching { deckNames(deckMatch) }.getOrDefault(emptyList()) }
                if (names.isEmpty()) tr("{0} · Deck unavailable", deckMatch)
                else tr("{0} is in {1}", deckMatch, names.joinToString(", "))
            } else mark
            shown.targetState = true
        } else {
            // the pointer may only be on its way to the next mark
            delay(MARK_HINT_DELAY_MS / 2)
            shown.targetState = false
        }
    }
    val density = LocalDensity.current
    val leftOfRow = remember(density) {
        val gap = with(density) { (MARK_SHADE + 6.dp).roundToPx() }
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
                IntOffset(
                    (anchorBounds.left - gap - popupContentSize.width).coerceAtLeast(0),
                    anchorBounds.center.y - popupContentSize.height / 2,
                )
        }
    }
    Box(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(MARK_GAP)) {
            fun hovered(hint: String, on: Boolean) {
                if (on) pointedAt = hint else if (pointedAt == hint) pointedAt = null
            }
            @Composable
            fun dictionaryMark(mark: WordMark) {
                val hint = mark.hint()
                Shaded(onPointer = { hovered(hint, it) }) {
                    MarkIcon(mark.kind, Modifier.size(MARK_SIZE).semantics { contentDescription = hint })
                }
            }
            // Keep the deck beside the rightmost star, even when the dictionary supplies it.
            for (mark in marks) {
                if (mark.kind != MarkKind.Common) dictionaryMark(mark)
            }
            if (deckHint != null) {
                Shaded(onPointer = { hovered(deckHint, it) }) { DeckIcon(deckHint) }
            }
            if (frequency != null) {
                val colour = frequency.palette.colour(frequency.band, scheme.surface.luminance() < 0.5f, scheme.onSurface)
                Shaded(onPointer = { hovered(frequency.hint, it) }) {
                    FrequencyIcon(frequency.band, colour, Modifier.semantics { contentDescription = frequency.hint })
                }
            } else {
                marks.firstOrNull { it.kind == MarkKind.Common }?.let { dictionaryMark(it) }
            }
        }
        // placed again for each mark's words, so a shorter hint still ends by the marks
        if (shown.currentState || shown.targetState) key(says) { Popup(popupPositionProvider = leftOfRow) {
            AnimatedVisibility(
                shown,
                enter = fadeIn(tween(MARK_FADE_MS)) + slideInHorizontally(tween(MARK_FADE_MS)) { it / 6 },
                exit = fadeOut(tween(MARK_FADE_MS)),
            ) {
                HintBubble(says)
            }
        } }
    }
}

@Composable
private fun HintBubble(text: String) {
    val scheme = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(6.dp), color = scheme.inverseSurface, shadowElevation = 4.dp) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = scheme.inverseOnSurface,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
        )
    }
}

/** [text] over [content] as soon as the pointer rests on it, timed and drawn as the word marks' hint is. */
@Composable
internal fun QuickHint(text: String, below: Boolean = false, content: @Composable () -> Unit) {
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val shown = remember { MutableTransitionState(false) }
    LaunchedEffect(hovered) {
        if (hovered) delay(MARK_HINT_DELAY_MS)
        shown.targetState = hovered
    }
    val density = LocalDensity.current
    val position = remember(density, below) {
        val gap = with(density) { 6.dp.roundToPx() }
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
                IntOffset(
                    (anchorBounds.center.x - popupContentSize.width / 2)
                        .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
                    if (below) anchorBounds.bottom + gap else anchorBounds.top - gap - popupContentSize.height,
                )
        }
    }
    Box(Modifier.hoverable(hover)) {
        content()
        if (shown.currentState || shown.targetState) Popup(popupPositionProvider = position) {
            AnimatedVisibility(shown, enter = fadeIn(tween(MARK_FADE_MS)), exit = fadeOut(tween(MARK_FADE_MS))) { HintBubble(text) }
        }
    }
}

/** [content] with a faint rounded shade behind it under the pointer, drawn past its edges. */
@Composable
private fun Shaded(onPointer: (Boolean) -> Unit, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    LaunchedEffect(hovered) { onPointer(hovered) }
    val shade by animateFloatAsState(if (hovered) 1f else 0f, tween(MARK_FADE_MS), label = "markShade")
    Box(
        Modifier.hoverable(hover).drawBehind {
            val past = MARK_SHADE.toPx()
            drawRoundRect(
                scheme.onSurface.copy(alpha = MARK_SHADE_ALPHA * shade),
                topLeft = Offset(-past, -past),
                size = Size(size.width + 2 * past, size.height + 2 * past),
                cornerRadius = CornerRadius(6.dp.toPx()),
            )
        },
    ) { content() }
}

/** A mark's size, and the room between two. */
private val MARK_SIZE = 16.dp
private val MARK_GAP = 8.dp

/** How far the shade under the pointer goes past a mark, and how strong it is. */
private val MARK_SHADE = 4.dp
private const val MARK_SHADE_ALPHA = 0.1f

/** How long the pointer rests on a mark before its hint shows, and how long things take to fade. */
private const val MARK_HINT_DELAY_MS = 120L
private const val MARK_FADE_MS = 120
