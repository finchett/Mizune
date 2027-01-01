package app.mizune.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mizune.App
import app.mizune.anki.AnkiDroid
import app.mizune.dictionary.LineWords
import app.mizune.dictionary.MarkKind
import app.mizune.dictionary.PlainEntry
import app.mizune.dictionary.PlainWords
import app.mizune.dictionary.TermEntry
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal class PhoneVocabulary(
    val palette: FrequencyPalette,
    val colours: Boolean,
    val decks: Map<String, Set<String>> = emptyMap(),
    val dimmed: Set<String>? = null,
)

@Composable
internal fun rememberVocabulary(app: App): PhoneVocabulary {
    val prefs = app.prefs
    val base = remember { PhoneVocabulary(prefs.frequencyPalette, prefs.frequencyColours) }
    if (!prefs.ankiEnabled) return base
    val decks = prefs.checkedDecks ?: setOf(prefs.ankiDeck)
    val highlight = prefs.highlightWithAnki
    val mature = highlight && prefs.matureOnly
    var vocabulary by remember(decks, highlight, mature) { mutableStateOf(base) }
    LaunchedEffect(decks, highlight, mature) {
        app.anki.status.filterIsInstance<AnkiCards.Status.Done>().map { Unit }.onStart { emit(Unit) }.collect {
            withContext(Dispatchers.IO) {
                runCatching {
                    val words = AnkiDroid(app).deckWords(decks, mature, prefs::cardFormat)
                    PhoneVocabulary(base.palette, base.colours, words.byDeck,
                        words.known.takeIf { highlight && it.isNotEmpty() })
                }.getOrNull()
            }?.let { vocabulary = it }
        }
    }
    return vocabulary
}

@Composable
internal fun phoneSpans(words: LineWords?, vocabulary: PhoneVocabulary, active: Boolean, overVideo: Boolean = false): List<SubtitleSpan> {
    val scheme = MaterialTheme.colorScheme
    return remember(words, vocabulary, active, scheme, overVideo) {
        words?.spans(vocabulary.palette, vocabulary.colours, vocabulary.dimmed,
            overVideo || scheme.surface.luminance() < .5f, if (overVideo) Color.White else scheme.onSurface,
            if (active) 1f else .75f).orEmpty()
    }
}

@Composable
internal fun PhoneLookup(
    app: App,
    lookup: ActiveLookup?,
    words: LineWords?,
    vocabulary: PhoneVocabulary,
    hasDictionaries: Boolean,
    setup: String?,
    translation: String?,
    modifier: Modifier,
    overVideo: Boolean = false,
    action: @Composable (TermEntry, Boolean, Boolean) -> Unit,
) {
    var simple by remember(overVideo) {
        mutableStateOf(if (overVideo) app.prefs.simplePopupLookup else app.prefs.simpleLookup)
    }
    val result = lookup?.result
    val plain = remember(result, translation, words) {
        result?.let { PlainWords.plainEntry(it, translation, words) }
    }
    val simpleEntry = plain?.takeIf { it.meaning.isNotBlank() }
    val simpleScroll = key(lookup) { rememberScrollState() }
    val dictionary = key(lookup) { rememberLazyListState() }
    var progress by remember(overVideo) { mutableFloatStateOf(if (simple) 0f else 1f) }
    val scope = rememberCoroutineScope()
    var settling by remember { mutableStateOf<Job?>(null) }
    fun settle(compact: Boolean, velocity: Float = 0f) {
        if (compact != simple) {
            simple = compact
            app.prefs.simpleLookup = compact
        }
        settling?.cancel()
        settling = scope.launch {
            animate(progress, if (compact) 0f else 1f, velocity,
                spring(dampingRatio = .94f, stiffness = 260f, visibilityThreshold = .001f)) { value, _ ->
                progress = value.coerceIn(0f, 1f)
            }
        }
    }

    // Only take a drag that starts at the relevant scroll boundary. A drag that
    // scrolls to the top of a definition must not also close the dictionary.
    val switchMode = if (overVideo || simpleEntry == null) Modifier else Modifier.semantics {
        customActions = listOf(CustomAccessibilityAction(if (simple) tr("Show dictionary") else tr("Show simple lookup")) {
            settle(!simple)
            true
        })
    }.pointerInput(simple, simpleScroll, dictionary) {
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            if (size.height == 0) return@awaitEachGesture
            val canSwitch = if (simple) !simpleScroll.canScrollForward else !dictionary.canScrollBackward
            if (!canSwitch) return@awaitEachGesture
            val height = size.height.toFloat()
            val direction = if (simple) -1 else 1
            val velocity = VelocityTracker()
            velocity.addPosition(down.uptimeMillis, down.position)
            var dragging = false
            var origin = 0f
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val finger = event.changes.singleOrNull()?.takeIf { it.id == down.id } ?: break
                    val delta = finger.position - down.position
                    velocity.addPosition(finger.uptimeMillis, finger.position)
                    if (!dragging) {
                        if (!finger.pressed || finger.isConsumed) break
                        if (delta.getDistance() <= viewConfiguration.touchSlop) continue
                        if (direction * delta.y <= abs(delta.x)) break
                        settling?.cancel()
                        origin = progress + direction * viewConfiguration.touchSlop / height
                        dragging = true
                    }
                    finger.consume()
                    progress = (origin - delta.y / height).coerceIn(0f, 1f)
                    if (!finger.pressed) {
                        val speed = velocity.calculateVelocity().y
                        val distance = (if (simple) progress else 1f - progress) * height
                        val change = if (abs(speed) > 550.dp.toPx()) direction * speed > 0
                            else distance > minOf(height * .25f, 88.dp.toPx())
                        dragging = false
                        settle(if (change) !simple else simple, -speed / height)
                        break
                    }
                }
            } finally {
                if (dragging) settle(simple)
            }
        }
    }
    Box(modifier.clipToBounds().then(switchMode)) {
        if (!hasDictionaries || lookup == null) {
            val message = setup ?: if (!hasDictionaries) tr("No dictionaries yet. Download or import a dictionary in Settings › Dictionaries.") else null
            if (message != null) Text(message, Modifier.align(Alignment.Center).padding(24.dp), textAlign = TextAlign.Center)
            return@Box
        }
        if (overVideo && simple && simpleEntry == null) {
            if (result != null || setup != null) {
                Text(setup ?: tr("No meaning found for this selection."),
                    Modifier.width(264.dp).padding(16.dp), textAlign = TextAlign.Center)
            }
            return@Box
        }
        // The dictionary moves one-to-one with the finger. The card behind it
        // travels a shorter distance, separated by a fine line during the drag.
        val showCard by remember(overVideo) { derivedStateOf { progress < 1f } }
        val showDictionary by remember(overVideo) { derivedStateOf { progress > 0f } }
        if (showCard && simpleEntry != null) {
            val cardSize = if (overVideo) Modifier.width(264.dp) else Modifier.fillMaxSize()
            key(lookup) {
                Column(
                    cardSize.align(Alignment.BottomCenter).graphicsLayer { translationY = -size.height * .65f * progress }
                        .verticalScroll(simpleScroll)
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val entry = simpleEntry.entry
                    val matched = words?.words?.firstOrNull {
                        it.start == lookup.start && it.end == lookup.start + entry.sourceLength
                    }?.expression
                    val decks = vocabulary.decks.filterValues { entry.expression in it || matched in it }.keys
                    val reading = simpleEntry.reading ?: entry.reading.takeIf { it != entry.expression }
                    PhoneMarks(simpleEntry, decks, vocabulary.palette.takeIf { vocabulary.colours })
                    // A blank line can measure a couple of pixels shorter than kana in the fallback font.
                    val readingHeight = if (overVideo) with(LocalDensity.current) { 22.sp.toDp() } else 0.dp
                    Box(Modifier.heightIn(min = readingHeight), contentAlignment = Alignment.Center) {
                        if (!reading.isNullOrBlank()) Text(reading, style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    }
                    Text(entry.expression, textAlign = TextAlign.Center,
                        style = if (overVideo) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.headlineMedium)
                    Text(simpleEntry.displayMeaning(), Modifier.padding(top = 6.dp),
                        style = if (overVideo) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center)
                    action(entry, true, decks.isNotEmpty())
                }
            }
        }
        if (showDictionary || simpleEntry == null) {
            val scheme = MaterialTheme.colorScheme
            // Keep the initial height while scrolling through the other entries.
            val popupSize = if (overVideo) {
                val density = LocalDensity.current
                var firstHeight by remember(dictionary) { mutableIntStateOf(0) }
                LaunchedEffect(dictionary) {
                    snapshotFlow { dictionary.layoutInfo.visibleItemsInfo.firstOrNull()?.takeIf { it.index == 0 }?.size }
                        .collect { if (it != null) firstHeight = it }
                }
                if (firstHeight > 0) Modifier.heightIn(max = with(density) { firstHeight.toDp() }) else Modifier
            } else Modifier
            Box(popupSize.fillMaxSize().graphicsLayer {
                translationY = if (simpleEntry == null) 0f else size.height * (1f - progress)
            }.background(scheme.surface).drawBehind {
                if (simpleEntry != null) {
                    val edge = (minOf(progress, 1f - progress) * 6f).coerceIn(0f, 1f)
                    drawLine(scheme.outlineVariant, Offset.Zero, Offset(size.width, 0f), 1.dp.toPx(), alpha = edge)
                }
            }) {
                DictionaryPanel(lookup, hasDictionaries, setup, listState = dictionary,
                    entryAction = if (app.prefs.ankiEnabled) { entry -> action(entry, false, false) } else null)
            }
        }
    }
}

@Composable
private fun PhoneMarks(plain: PlainEntry, decks: Set<String>, palette: FrequencyPalette?) {
    val rank = palette?.let { PlainWords.frequencyRank(plain.entry) }
    val marks = remember(plain) { PlainWords.marksOf(plain) }
    val scheme = MaterialTheme.colorScheme
    val hint = buildList {
        marks.filter { rank == null || it.kind != MarkKind.Common }.forEach { add(it.hint()) }
        if (decks.isNotEmpty()) add(decks.joinToString())
        if (rank != null) add(frequencyHint(rank))
    }.joinToString(" · ")
    if (hint.isEmpty()) return
    LookupHint(hint) { showHint ->
        val interactions = remember { MutableInteractionSource() }
        val pressed by interactions.collectIsPressedAsState()
        FlowRow(Modifier.clickable(interactionSource = interactions, indication = null, onClick = showHint)
            .padding(8.dp).graphicsLayer { alpha = if (pressed) .6f else 1f },
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (mark in marks) {
                if (mark.kind != MarkKind.Common) MarkIcon(mark.kind, Modifier.size(16.dp).semantics { contentDescription = mark.hint() })
            }
            if (decks.isNotEmpty()) DeckIcon(decks.joinToString())
            if (rank != null) {
                val band = palette.band(rank)
                FrequencyIcon(band, palette.colour(band, scheme.surface.luminance() < .5f, scheme.onSurface),
                    Modifier.semantics { contentDescription = frequencyHint(rank) })
            } else if (marks.any { it.kind == MarkKind.Common }) {
                MarkIcon(MarkKind.Common, Modifier.size(16.dp).semantics { contentDescription = tr("Common word") })
            }
        }
    }
}

/** Non-focusable so tapping another word or starting a swipe still reaches the player. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LookupHint(text: String, content: @Composable (() -> Unit) -> Unit) {
    val state = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above, 4.dp),
        tooltip = {
            PlainTooltip(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurface) { Text(text) }
        },
        state = state,
        focusable = false,
        enableUserInput = false,
    ) {
        content {
            if (state.isVisible) state.dismiss() else scope.launch {
                withTimeoutOrNull(1100) { state.show() }
            }
        }
    }
}

private enum class SaveIcon { Add, Working, Saved }

@Composable
internal fun SaveCardButton(simple: Boolean, inDeck: Boolean, added: Boolean, pending: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val ink = if (simple && !added) scheme.onSurface else scheme.primary
    val label = if (added) tr("Saved") else if (inDeck) tr("Make Card") else tr("Save")
    val icon = when {
        pending -> SaveIcon.Working
        added -> SaveIcon.Saved
        else -> SaveIcon.Add
    }
    val press = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // The hit target stays 48 dp tall. Only the visible pill responds to the press.
    Row(
        Modifier.padding(top = if (simple) 12.dp else 0.dp).height(48.dp)
            .semantics {
                if (!simple) contentDescription = label
                if (pending) stateDescription = tr("Updating Anki")
            }
            .pointerInput(Unit) {
                // Observe down before the scrollable delays its click indication.
                // Leave consumption and cancellation to the normal click and swipe handlers.
                awaitEachGesture {
                    val down = awaitFirstDown(false, PointerEventPass.Initial)
                    val push = scope.launch { press.animateTo(1f, tween(65)) }
                    do {
                        val finger = awaitPointerEvent(PointerEventPass.Initial).changes.singleOrNull() ?: break
                        if ((finger.position - down.position).getDistance() > viewConfiguration.touchSlop) break
                    } while (finger.pressed)
                    scope.launch {
                        push.join()
                        press.animateTo(0f, spring(dampingRatio = .7f, stiffness = 550f))
                    }
                }
            }
            .clickable(
                interactionSource = null, indication = null, enabled = !pending, role = Role.Button,
                onClickLabel = if (added) tr("Undo save") else label, onClick = onClick,
            )
            .padding(vertical = if (simple) 6.dp else 0.dp)
            .graphicsLayer { scaleX = 1f - .055f * press.value; scaleY = scaleX }
            .drawBehind {
                val base = if (simple) scheme.surfaceContainerHigh else Color.Transparent
                val colour = lerp(base, ink, press.value.coerceIn(0f, 1f) * .16f)
                drawRoundRect(colour, cornerRadius = androidx.compose.ui.geometry.CornerRadius(
                    if (simple) 12.dp.toPx() else size.minDimension / 2))
            }
            .padding(horizontal = if (simple) 14.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Crossfade(icon, animationSpec = tween(140), label = "Card status") { state ->
            Box(Modifier.size(if (simple) 22.dp else 48.dp), contentAlignment = Alignment.Center) {
                if (state == SaveIcon.Working) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = ink, strokeWidth = 1.7.dp)
                } else Canvas(Modifier.size(22.dp)) {
                    val arm = if (simple) 6.dp.toPx() else 8.dp.toPx()
                    val width = 1.7.dp.toPx()
                    if (state == SaveIcon.Saved) {
                        val mid = center + Offset(-arm * .3f, arm * .65f)
                        drawLine(ink, center - Offset(arm, 0f), mid, width, StrokeCap.Round)
                        drawLine(ink, mid, center + Offset(arm, -arm * .65f), width, StrokeCap.Round)
                    } else {
                        drawLine(ink, center - Offset(arm, 0f), center + Offset(arm, 0f), width, StrokeCap.Round)
                        drawLine(ink, center - Offset(0f, arm), center + Offset(0f, arm), width, StrokeCap.Round)
                    }
                }
            }
        }
        if (simple) Text(label, Modifier.padding(start = 4.dp), color = ink, style = MaterialTheme.typography.labelLarge)
    }
}
