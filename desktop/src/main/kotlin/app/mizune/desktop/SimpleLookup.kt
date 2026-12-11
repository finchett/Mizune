package app.mizune.desktop

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.Canvas
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.mizune.dictionary.Definition
import app.mizune.dictionary.DictionaryCatalog
import app.mizune.dictionary.LookupResult
import app.mizune.dictionary.SenseMatch
import app.mizune.dictionary.TermEntry
import app.mizune.subs.translationFor
import app.mizune.ui.ActiveLookup
import app.mizune.ui.Glossary
import app.mizune.ui.TappableText
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The word a simple entry shows, and one of its meanings: the one its line uses, when the line's
 * translation gives it away ([inContext]), else the dictionary's first. Its English, as "to go out
 * with, to go steady with, to associate with", has the words the translation uses first.
 */
internal data class PlainEntry(
    val entry: TermEntry,
    val meaning: String,
    val inContext: Boolean,
    /** The dictionary's tags on the meaning shown, as uk (usually kana) or col (colloquial). */
    val tags: List<String> = emptyList(),
    /** Over the word, in place of the entry's reading: a name's readings, which its dictionary has as its meanings. */
    val reading: String? = null,
)

/** How many ways of saying its meaning a simple entry shows. */
private const val GLOSSES = 3

/** How many kinds of name a name's entry says it is, as "Surname or place name". */
private const val NAME_KINDS = 2

/** A note on a meaning, as "(usu. of unfavourable incidents)": the full lookup has it. Short ones, as "(fire)", stay. */
private val NOTE = Regex("\\s*\\([^)]{13,}\\)")

/** The ", ..." of a word that starts a sentence, as それでは's "well, ...": just "well" on the card. */
private val LEADS_ON = Regex(",\\s*(\\.\\.\\.|…)$")

/**
 * A line's words as the dictionary splits it, each with the English of its first meaning, so a
 * word looked up in it isn't matched against what the others say (in "もう来ないから", "He won't
 * come anymore", "come" is 来る's).
 */
internal class LineWords(val text: String, private val words: List<Word>) {
    class Word(val start: Int, val end: Int, val expression: String, val english: Set<String>)

    /**
     * What the words outside [start] to [start] + [length] say, in [SenseMatch.words]' forms,
     * leaving out [expression] said again: in "見て見て", "Look at this! Look at this!", both are 見る.
     */
    fun around(start: Int, length: Int, expression: String): Set<String> =
        words.filter { (it.end <= start || it.start >= start + length) && it.expression != expression }.flatMap { it.english }.toSet()

    /** The word holding the character at [index], if one does. */
    fun wordAt(index: Int): IntRange? = words.firstOrNull { index >= it.start && index < it.end }?.let { it.start until it.end }
}

/** [text] split into words, each the longest the dictionary has from where the last ended. */
internal fun lineWords(app: DesktopApp, text: String): LineWords {
    val words = mutableListOf<LineWords.Word>()
    var at = 0
    while (at < text.length) {
        val entry = runCatching { app.lookup.lookup(text, at) }.getOrNull()?.entries?.firstOrNull()
        if (entry == null) {
            at++
            continue
        }
        val english = senseRows(entry).firstOrNull()?.second.orEmpty().flatMap { SenseMatch.words(it.replace(NOTE, "")) }.toSet()
        words += LineWords.Word(at, at + entry.sourceLength, entry.expression, english)
        at += entry.sourceLength.coerceAtLeast(1)
    }
    return LineWords(text, words)
}

/**
 * The first of [result]'s entries, or another that reads the same text (方, かた or ほう) and
 * whose meanings [translation] uses more, cut down to its first dictionary's meanings. [words] is
 * the line split up, if it has been, so the English its other words say doesn't count.
 */
internal fun plainEntry(result: LookupResult, translation: String?, words: LineWords? = null): PlainEntry? {
    val first = result.entries.firstOrNull() ?: return null
    val others = words?.takeIf { it.text == result.text }?.around(result.start, first.sourceLength, first.expression).orEmpty()
    val options = result.entries.takeWhile { it.sourceLength == first.sourceLength }.map { entry ->
        val rows = senseRows(entry)
        val senses = rows.map { it.second }
        Triple(entry, rows, SenseMatch.best(senses, translation, others))
    }
    // the first of the best, so a tie goes to the dictionary's own order
    val (entry, rows, best) = options.maxBy { (_, rows, best) ->
        best?.let { SenseMatch.score(rows[it].second, translation.orEmpty(), others) } ?: 0.0
    }
    if (rows.isNotEmpty() && rows.all { it.first.dictionaryTitle.startsWith(DictionaryCatalog.JMNEDICT.titlePrefix) }) return nameEntry(entry, rows)
    val (definition, glosses) = rows.getOrNull(best ?: 0) ?: (null to emptyList())
    // the ones the translation says first; the rest as the dictionary has them
    val scores = SenseMatch.scores(glosses, translation, others)
    val shown = glosses.indices.sortedByDescending { scores[it] }.take(GLOSSES)
        .map { glosses[it].replace(NOTE, "").replace(LEADS_ON, "").trim() }
    // "fine; no, thank you", not "fine, no, thank you"
    val meaning = shown.joinToString(if (shown.any { ',' in it }) "; " else ", ")
    val tags = definition?.definitionTags?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
    return PlainEntry(entry, meaning, inContext = best != null, tags = tags)
}

/**
 * A name, as 永束 is in JMnedict, said as one: its readings over it, which that dictionary has as its
 * meanings, and for its meaning what kind of name it is, "Surname" or "Place name", with any English
 * the dictionary has besides, as for トンキン, "Place name: Tonkin (Indo-China)". A name of several
 * kinds, as 林 is, has each once, the first first.
 */
private fun nameEntry(entry: TermEntry, rows: List<Pair<Definition, List<String>>>): PlainEntry {
    val glosses = rows.flatMap { it.second }.distinct()
    val (readings, english) = glosses.partition { gloss -> gloss.all { it.isKana() } }
    val kinds = rows.flatMap { (definition, _) -> nameKinds(definition.definitionTags.split(' ')) }.distinct()
        .let { all -> all.filter { it != "Name" }.ifEmpty { all } }
    val kind = kinds.take(NAME_KINDS).joinToString(" or ").ifEmpty { "Name" }.let { k -> k.take(1) + k.drop(1).lowercase() }
    val meaning = if (english.isEmpty()) kind else "$kind: ${english.take(GLOSSES).joinToString(", ")}"
    val reading = readings.takeIf { it.isNotEmpty() }?.joinToString("・")
        ?: entry.reading.takeIf { it != entry.expression }
    return PlainEntry(entry, meaning, inContext = false, reading = reading.orEmpty())
}

/** What kind of name JMnedict's tags on a row say it is: masc is "Male given name". */
private fun nameKinds(tags: List<String>): List<String> {
    val person = "person" in tags
    return tags.mapNotNull { tag ->
        when (tag) {
            "surname" -> "Surname"
            "given" -> "Given name"
            "fem" -> if (person) null else "Female given name"
            "masc" -> if (person) null else "Male given name"
            "person" -> when {
                "fem" in tags -> "Woman's full name"
                "masc" in tags -> "Man's full name"
                else -> "Full name"
            }
            "place" -> "Place name"
            "station" -> "Station"
            "organization" -> "Organization"
            "company" -> "Company"
            "product" -> "Product name"
            "work" -> "Title of a work"
            "group" -> "Group"
            "char" -> "Character"
            "fict" -> "Fictional name"
            "dei" -> "Deity"
            "myth" -> "Name from mythology"
            "ev" -> "Event"
            "serv" -> "Service"
            "obj" -> "Object"
            "doc" -> "Document"
            "creat" -> "Creature"
            "leg" -> "Legend"
            "ship" -> "Ship"
            "unclass" -> "Name"
            else -> null
        }
    }
}

private fun Char.isKana() = this in '\u3041'..'\u309F' || this in '\u30A0'..'\u30FF' || this == '・' || this == '　' || this == ' '

/**
 * [entry]'s meanings in the first of its dictionaries, each with the definition it's from, without
 * the rows that only list other forms.
 */
private fun senseRows(entry: TermEntry): List<Pair<Definition, List<String>>> {
    val title = entry.definitions.firstOrNull()?.dictionaryTitle ?: return emptyList()
    return entry.definitions
        .filter { it.dictionaryTitle == title && "forms" !in it.definitionTags.split(' ') }
        .flatMap { definition -> Glossary.senses(definition.glossaryJson).map { definition to it } }
}

/**
 * A word as someone outside the deep end wants it: its reading, the word, the meaning its line uses,
 * and Save word.
 */
@Composable
internal fun SimpleEntry(
    lookup: ActiveLookup,
    translation: String?,
    /** The line split up, if it has been, so the English its other words say doesn't count. */
    words: LineWords?,
    hasDictionaries: Boolean,
    setupStatus: String?,
    /** Save word for the entry shown, if Anki is set up. */
    saveButton: (@Composable (TermEntry) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val result = lookup.result
    val plain = remember(result, translation, words) { result?.let { plainEntry(it, translation, words) } }
    // given more height than it needs, the room goes between the meanings and the buttons
    // in the transcript's card, the word and its meanings fade from line to line; the buttons,
    // in the same place on every line, stay
    val fading = fading()
    BottomGlides(modifier) {
        when {
            !hasDictionaries -> Box(fading) { Note(setupStatus?.let { "$it\nThis only happens once." } ?: "No dictionaries yet. Import a Yomitan dictionary under Settings.") }
            // nothing while a lookup runs: it takes milliseconds, and anything shown would only blink
            result == null -> Unit
            plain == null -> Box(fading) { Note("Nothing to look up here.") }
            else -> {
                val entry = plain.entry
                Column(fading) {
                    // the row's there for a word without a reading too, as カメラ, so every word's entry is the
                    // same height and the buttons stay put from one to the next. One row high whatever the
                    // font: kana can make it a pixel taller than an empty one
                    // the word's marks at the row's end, in the top corner, as far from the divider above as
                    // from the card's side
                    val reading = MaterialTheme.typography.labelLarge
                    val marks = remember(plain) { marksOf(plain) }
                    Row(Modifier.fillMaxWidth().height(with(LocalDensity.current) { reading.lineHeight.toDp() })) {
                        Text(
                            plain.reading ?: if (entry.reading != entry.expression) entry.reading else "",
                            style = reading, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (marks.isNotEmpty()) WordMarks(marks, Modifier.padding(start = 12.dp))
                    }
                    Text(entry.expression, style = MaterialTheme.typography.headlineMedium, color = scheme.onSurface)
                    // in the transcript's card, at most [MEANING_ROWS] rows, so the card keeps its size; the full lookup has the rest
                    Text(
                        plain.meaning, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface,
                        maxLines = if (LocalShortMeaning.current) MEANING_ROWS else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                Column(still().then(covering())) {
                    Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        saveButton?.invoke(entry)
                    }
                }
            }
        }
    }
}

/**
 * Its children one under another, any height it's given beyond theirs put before the last, which
 * glides to its new place when that changes.
 */
@Composable
private fun BottomGlides(modifier: Modifier, content: @Composable () -> Unit) {
    // in the transcript's card, the line held's ride its bottom edge as the card eases to its height,
    // so they go with it rather than jumping
    val card = LocalCardPart.current?.takeIf { it.held }?.size
    // where the last child goes, as laid out, and where it is on its way there
    var target by remember { mutableIntStateOf(-1) }
    val at = remember { Animatable(0f) }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(target) {
        if (target < 0) return@LaunchedEffect
        if (!placed) {
            at.snapTo(target.toFloat())
            placed = true
        } else {
            at.animateTo(target.toFloat(), tween(FLOW_MS, easing = FastOutSlowInEasing))
        }
    }
    Layout(content, modifier) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0)
        val placeables = measurables.map { it.measure(loose) }
        val above = placeables.dropLast(1).sumOf { it.height }
        val height = maxOf(constraints.minHeight, placeables.sumOf { it.height })
        val last = placeables.lastOrNull()
        val lastAt = height - (last?.height ?: 0)
        if (placeables.size > 1) target = lastAt
        layout(constraints.maxWidth, height) {
            var y = 0
            placeables.dropLast(1).forEach { it.place(0, y); y += it.height }
            if (card != null && last != null && placeables.size > 1) {
                // over what's above them if they must, on their way down a taller line's card: covered, they
                // are its bottom
                last.place(0, lastAt + if (card.placed && card.goal >= 0) (card.shown.value - card.goal).roundToInt() else 0)
                return@layout
            }
            // a first or only child goes straight where it belongs
            val glide = if (placeables.size > 1 && placed) at.value.roundToInt().coerceAtLeast(above) else lastAt
            last?.place(0, if (placeables.size > 1) glide else 0)
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

/** How long Save word takes to become Saved, and back. */
private const val SAVE_MS = 420

/**
 * How far Save word has gone to Saved, 0 to 1, as the card goes into Anki or comes out, and the
 * little lift it gives once it's in. Remembered for the word, so another word's comes as it is.
 */
@Composable
private fun savedMotion(added: Boolean): Pair<State<Float>, Animatable<Float, *>> {
    val saved = animateFloatAsState(if (added) 1f else 0f, tween(SAVE_MS, easing = FastOutSlowInEasing), label = "saved")
    val lift = remember { Animatable(1f) }
    var was by remember { mutableStateOf(added) }
    LaunchedEffect(added) {
        if (added == was) return@LaunchedEffect
        was = added
        if (added) {
            lift.animateTo(1.02f, tween(120, delayMillis = SAVE_MS * 2 / 3, easing = FastOutSlowInEasing))
            lift.animateTo(1f, tween(200, easing = FastOutSlowInEasing))
        }
    }
    return saved to lift
}

/**
 * Save word's mark, a + that bends into a ✓ as [saved] goes from 0 to 1: its across stroke becomes
 * the tick's short one, its upright the long one.
 */
private fun DrawScope.saveMark(saved: Float, color: Color, arm: Float, stroke: Float) {
    fun at(x: Float, y: Float, tx: Float, ty: Float) =
        Offset(center.x + arm * (x + (tx - x) * saved), center.y + arm * (y + (ty - y) * saved))
    val path = Path().apply {
        moveTo(at(-1f, 0f, -1f, 0.05f))
        lineTo(at(1f, 0f, -0.3f, 0.7f))
        moveTo(at(0f, -1f, 1f, -0.6f))
        lineTo(at(0f, 1f, -0.3f, 0.7f))
    }
    drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun Path.moveTo(at: Offset) = moveTo(at.x, at.y)
private fun Path.lineTo(at: Offset) = lineTo(at.x, at.y)

/**
 * Save word: makes an Anki card of the word in its line, with [key] beside it; once saved, takes it
 * out again. Saving, the + bends into a ✓, the tint spreads out from it over the pill, Save word
 * rolls up into Saved as the key tucks away, and it gives a little lift; taking it out goes back.
 * Pressed, it gives.
 */
@Composable
internal fun SaveWordButton(added: Boolean, enabled: Boolean, key: String?, onAdd: () -> Unit, onRemove: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val shape = RoundedCornerShape(50)
    val (savedState, lift) = savedMotion(added)
    val saved by savedState
    val give by animateFloatAsState(if (pressed && enabled) 0.96f else 1f, spring(stiffness = Spring.StiffnessHigh), label = "give")
    val ink = if (!enabled) scheme.onSurfaceVariant.copy(alpha = 0.5f) else lerp(scheme.onSurface, scheme.primary, saved)
    val tint = scheme.primary.copy(alpha = 0.14f)
    val hoverTint = scheme.onSurface.copy(alpha = 0.06f)
    val outline = scheme.outlineVariant
    val density = LocalDensity.current
    val markAt = with(density) { (MARK_START + MARK_SIZE / 2).toPx() }
    Row(
        Modifier
            .graphicsLayer { scaleX = lift.value * give; scaleY = lift.value * give }
            .height(IntrinsicSize.Min)
            .clip(shape)
            .drawBehind {
                if (hovered && enabled) drawRect(hoverTint.copy(alpha = hoverTint.alpha * (1f - saved)))
                // the tint, from the mark out to the pill's far end
                if (saved > 0f) {
                    val reach = kotlin.math.hypot(size.width - markAt, size.height / 2)
                    drawCircle(tint, radius = reach * saved, center = Offset(markAt, size.height / 2))
                }
            }
            .border(1.dp, outline.copy(alpha = outline.alpha * (1f - saved)), shape)
            .hoverable(interaction, enabled)
            .clickable(interaction, indication = null, enabled = enabled, onClick = if (added) onRemove else onAdd)
            .pointerHoverIcon(PointerIcon.Hand)
            .semantics { contentDescription = if (added) "Saved; take it out of Anki" else "Save word" }
            .padding(start = MARK_START, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(MARK_SIZE)) {
            saveMark(saved, ink, size.minDimension * 0.42f, 1.6.dp.toPx())
        }
        Spacer(Modifier.width(8.dp))
        // Save word, rolling up and away as Saved comes up from under it; as wide as the one more shown
        val style = MaterialTheme.typography.labelLarge
        val faded = if (!enabled) ink else scheme.onSurface
        Layout(
            content = {
                Text("Save word", style = style, color = faded, maxLines = 1)
                Text("Saved", style = style, color = if (!enabled) ink else scheme.primary, maxLines = 1)
            },
            // cut off above and below, as they roll, but never at the end, while it narrows or widens
            modifier = Modifier.drawWithContent { clipRect(left = -size.width, right = size.width * 2) { this@drawWithContent.drawContent() } },
        ) { measurables, constraints ->
            val loose = constraints.copy(minWidth = 0)
            val save = measurables[0].measure(loose)
            val done = measurables[1].measure(loose)
            val width = (save.width + (done.width - save.width) * saved).roundToInt()
            val height = maxOf(save.height, done.height)
            layout(width, height) {
                save.placeWithLayer(0, 0) {
                    translationY = -height * 0.7f * saved
                    alpha = (1f - saved / 0.6f).coerceIn(0f, 1f)
                }
                done.placeWithLayer(0, 0) {
                    translationY = height * 0.7f * (1f - saved)
                    alpha = ((saved - 0.4f) / 0.6f).coerceIn(0f, 1f)
                }
            }
        }
        // the key, tucking away as it's saved; without one, the room it would have left
        val tucked = if (key == null) 0f else 1f - saved
        if (key != null) {
            Row(
                Modifier.fillMaxHeight().clipToBounds().layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    layout((placeable.width * tucked).roundToInt(), placeable.height) {
                        placeable.placeWithLayer(0, 0) { alpha = tucked }
                    }
                },
            ) {
                Spacer(Modifier.width(8.dp))
                // a pill in the pill: as far from its top, bottom and end as they are from each other,
                // and round by as much less; never narrower than it's tall, so a single key is a circle
                Box(
                    Modifier.fillMaxHeight()
                        .layout { measurable, constraints ->
                            val tall = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
                            val placeable = measurable.measure(constraints.copy(minWidth = tall.coerceIn(constraints.minWidth, constraints.maxWidth)))
                            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                        }
                        .clip(RoundedCornerShape(50))
                        .background(scheme.onSurface.copy(alpha = 0.07f))
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(key, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.width(8.dp * (1f - tucked)))
    }
}

private val MARK_START = 12.dp
private val MARK_SIZE = 12.dp

/**
 * Save word as the traditional lookup has it, one to an entry: [SaveWordButton] without its words, a
 * round + in the same outline, bending into the same ✓ as the same tint fills it once saved.
 */
@Composable
internal fun SaveWordDot(added: Boolean, enabled: Boolean, onAdd: () -> Unit, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val (savedState, lift) = savedMotion(added)
    val saved by savedState
    val give by animateFloatAsState(if (pressed && enabled) 0.92f else 1f, spring(stiffness = Spring.StiffnessHigh), label = "give")
    val ink = if (!enabled) scheme.onSurfaceVariant.copy(alpha = 0.5f) else lerp(scheme.onSurface, scheme.primary, saved)
    val tint = scheme.primary.copy(alpha = 0.14f)
    val hoverTint = scheme.onSurface.copy(alpha = 0.06f)
    val outline = scheme.outlineVariant
    Canvas(
        modifier.size(22.dp)
            .graphicsLayer { scaleX = lift.value * give; scaleY = lift.value * give }
            .clip(CircleShape)
            .border(1.dp, outline.copy(alpha = outline.alpha * (1f - saved)), CircleShape)
            .hoverable(interaction, enabled)
            .clickable(interaction, indication = null, enabled = enabled, onClick = if (added) onRemove else onAdd)
            .pointerHoverIcon(PointerIcon.Hand)
            .semantics { contentDescription = if (added) "Saved; take it out of Anki" else "Save word" },
    ) {
        if (hovered && enabled) drawCircle(hoverTint.copy(alpha = hoverTint.alpha * (1f - saved)))
        if (saved > 0f) drawCircle(tint, radius = size.minDimension / 2 * saved)
        saveMark(saved, ink, size.minDimension * 0.2f, 1.4.dp.toPx())
    }
}

/**
 * The study panel as a running transcript, around a lookup that stays where it is: a card in the
 * middle holding a line, its translation and its word's entry. The lines flow
 * through it: the ones before above it, faded, the ones to come below, each slipping under the
 * card's bottom edge as it comes in and out of its top as it goes, one line's height at a time,
 * while only the card's content changes. The card holds the line playing, with its word looked up
 * as the panel always does. A click on any other line plays from it, so it flows into the card,
 * with the word clicked on looked up; words in the card are looked up there. The wheel scrolls
 * the lines and the card together, to read back or ahead; when the line changes they glide back.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun Transcript(
    app: DesktopApp,
    session: PlayerSession,
    keys: PlayerKeys,
    status: String?,
    lookup: ActiveLookup?,
    /** The next line's word, looked up ahead. */
    ahead: ActiveLookup?,
    open: Boolean,
    onLookup: (Int, String, Int) -> Unit,
    onSelect: (Int, String, Int, Int) -> Unit,
    /** Plays from a line, with the word clicked in it (where in its text) looked up, if one was. */
    onPlay: (Int, String, Int?) -> Unit,
    entry: @Composable (ActiveLookup, Modifier) -> Unit,
    modifier: Modifier,
    /**
     * How far it's given way to the traditional lookup, from 0 to 1: the lines part from the card,
     * up and down out of the panel, and fade, while the lookup grows out of the card ([GrownFromCard]).
     */
    parting: () -> Float = { 0f },
    /** Told where the card is, for the traditional lookup to grow out of. */
    spot: CardSpot? = null,
) {
    val primary by session.primary.collectAsState()
    val lineIndex by session.lineIndex.collectAsState()
    val scheme = MaterialTheme.colorScheme
    val track = primary
    if (status != null || track == null || track.cues.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text(status.orEmpty(), color = scheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(20.dp))
        }
        return
    }
    val cues = track.cues
    val wanted = lineIndex.coerceIn(0, cues.lastIndex)
    // the line the card holds: the one wanted, once its word's entry is in (milliseconds), so the
    // card changes once, to its full size, and never to an empty card first
    var held by remember(track) { mutableIntStateOf(wanted) }
    val ready = lookup?.let { it.lineIndex == wanted && it.result != null } == true
    LaunchedEffect(wanted, ready) {
        if (wanted == held) return@LaunchedEffect
        if (!ready) delay(READY_WAIT_MS)
        held = wanted
    }

    // where the lines are, in lines: the card's line when still, between two while they flow
    val at = remember(track) { Animatable(held.toFloat()) }
    val density = LocalDensity.current
    // the card's contents, laid out ahead: the line before while it fades, and the next line, so
    // that when the video gets there its text is ready and the lines start moving on a light frame
    var settled by remember(track) { mutableIntStateOf(held) }
    var upcoming by remember(track) { mutableIntStateOf(held + 1) }
    LaunchedEffect(track, held) {
        delay(FLOW_MS.toLong())
        settled = held
        upcoming = held + 1
    }
    val contents = listOf(settled, held, upcoming).distinct().filter { it in cues.indices }
    // how far the wheel has moved everything, down to read back, up to read ahead: no further than
    // the first line's top or the last line's bottom (worked out as they're placed), and back to
    // the card when the line changes
    var scrolled by remember(track) { mutableFloatStateOf(0f) }
    val ends = remember(track) { ScrollEnds() }
    val scrolling = rememberScrollableState { delta ->
        val to = (scrolled + delta).coerceIn(minOf(ends.least, 0f), maxOf(ends.most, 0f))
        (to - scrolled).also { scrolled = to }
    }
    // scrolled, the line next to the one played, on the far side from the card, going steadily to
    // where it ends up while the lines flow, everything else with it: the scroll worked out from it
    var anchor by remember(track) { mutableStateOf<Anchor?>(null) }
    // the line last clicked: the line changing to it brings the view back to the card, where the
    // video rolling on, or the line keys, leave a scrolled view where it is
    var clicked by remember(track) { mutableStateOf<Int?>(null) }
    // back to the card, locked on to it again: from the button at the edge, or scrolling to near it
    var locking by remember(track) { mutableStateOf(false) }
    val locks = rememberCoroutineScope()
    fun lockOn() {
        if (locking) return
        locking = true
        locks.launch {
            try {
                snapshotFlow { anchor }.first { it == null }
                // far off, first, unseen, to just outside the view, so the card comes in from its edge
                val cardBottom = ends.cardTop + ends.cardHeight
                if (cardBottom + scrolled < 0f) scrolled = -cardBottom
                else if (ends.cardTop + scrolled > ends.panel) scrolled = ends.panel - ends.cardTop
                scrolling.glide(-scrolled, FLOW_MS)
                scrolled = 0f
            } finally {
                locking = false
            }
        }
    }
    val catchWithin = with(density) { CATCH_WITHIN.toPx() }
    LaunchedEffect(track) {
        snapshotFlow { scrolled }.collectLatest {
            delay(CATCH_AFTER_MS)
            if (abs(scrolled) in 0.5f..catchWithin && anchor == null && !locking) lockOn()
        }
    }
    LaunchedEffect(track, held) {
        // another line played on the way: on from where everything is now
        if (anchor != null) {
            scrolled = ends.by
            anchor = null
        }
        val wasClicked = clicked == held
        clicked = null
        if (locking) {
            // on the way back to the card: the lines flow on as they do when locked on
            if (abs(at.value - held) > FAR_LINES) at.snapTo(held.toFloat())
            else at.animateTo(held.toFloat(), tween(FLOW_MS, easing = FastOutSlowInEasing))
            return@LaunchedEffect
        }
        if (abs(scrolled) > 1f && !wasClicked && abs(at.value - held) <= FAR_LINES) {
            // the card moves on, in view or out of it, while the line nearest the middle of the view
            // (not one it passes) stays where it is, and everything else with it
            val from = minOf(at.value, held.toFloat())
            val to = maxOf(at.value, held.toFloat())
            val still = ends.tops.keys.filter { it < from || it > to }
                .minByOrNull { abs(ends.tops.getValue(it) + scrolled + (ends.heights[it] ?: 0f) / 2 - ends.panel / 2) }
            if (still != null && at.value != held.toFloat()) {
                val stays = ends.tops.getValue(still) + scrolled
                anchor = Anchor(still, stays, start = at.value, end = held.toFloat(), toTop = stays)
                scrolled = 0f
                at.animateTo(held.toFloat(), tween(FLOW_MS, easing = FastOutSlowInEasing))
                scrolled = ends.by
                anchor = null
                return@LaunchedEffect
            }
        }
        // scrolled, the line played was in view, however far from the card: the lines flow to it
        // as they do to any other, while the scroll comes back with them
        val scrolledAway = abs(scrolled) > 1f
        val steady = if (held > at.value) held + 1 else held - 1
        val steadyTop = ends.tops[steady]?.plus(scrolled)
        if (scrolledAway) {
            // first, unseen, the card goes to just outside the view, on its side of it, so it comes
            // back in from the edge rather than from far off; the lines in view stay where they are
            val card = at.value.roundToInt()
            fun top(k: Int) = ends.tops[k]?.plus(scrolled)
            fun height(k: Int) = ends.heights[k] ?: 0f
            if (at.value == card.toFloat() && held > card && scrolled < 0f) {
                // above the view: the last line between it and the line played that's all above it
                var to = card
                for (k in card + 1 until held) if ((top(k) ?: break) + height(k) <= 0f) to = k else break
                val next = top(to + 1)
                if (to > card && next != null) {
                    at.snapTo(to.toFloat())
                    scrolled = next - (ends.cardTop + ends.cardHeight + ends.gap)
                }
            } else if (at.value == card.toFloat() && held < card && scrolled > 0f) {
                // below it: the first line between the line played and it that's all below it
                var to = card
                for (k in card - 1 downTo held + 1) if ((top(k) ?: break) >= ends.panel) to = k else break
                val before = top(to - 1)
                if (to < card && before != null) {
                    at.snapTo(to.toFloat())
                    scrolled = before + height(to - 1) - (ends.cardTop - ends.gap)
                }
            }
        }
        val far = if (scrolledAway) LINES_BEFORE + LINES_AFTER else FAR_LINES
        if (scrolledAway && steadyTop != null && at.value != held.toFloat() && abs(at.value - held) <= far) {
            anchor = Anchor(steady, steadyTop, start = at.value, end = held.toFloat())
            scrolled = 0f
            at.animateTo(held.toFloat(), tween(FLOW_MS, easing = FastOutSlowInEasing))
            scrolled = ends.by
            anchor = null
            if (abs(scrolled) > 1f) scrolling.glide(-scrolled, FLOW_MS / 2)
            return@LaunchedEffect
        }
        if (abs(at.value - held) > far) {
            // too far to flow, as after a seek: simply there, the scroll with it
            at.snapTo(held.toFloat())
            scrolled = 0f
        } else coroutineScope {
            launch { at.animateTo(held.toFloat(), tween(FLOW_MS, easing = FastOutSlowInEasing)) }
            if (scrolledAway) launch { scrolling.glide(-scrolled, FLOW_MS) }
        }
    }
    // a shade lighter under the pointer while scrolled away, when a click on it brings it back
    val cardHover = remember { MutableInteractionSource() }
    val hovered by cardHover.collectIsHoveredAsState()
    val offCenter by remember(track) { derivedStateOf { abs(scrolled) > 0.5f } }
    val card by animateColorAsState(
        lerpOver(scheme.surface, scheme.onSurface, cardShade(scheme.surface) + if (hovered && offCenter) CARD_HOVER else 0f),
        tween(FADE_MS),
        label = "cardHover",
    )
    // which side of the view the card is on, when it's out of it: -1 above, 1 below
    var cardSide by remember(track) { mutableIntStateOf(0) }
    var lastSide by remember(track) { mutableIntStateOf(-1) }
    if (cardSide != 0) lastSide = cardSide
    BoxWithConstraints(modifier.clipToBounds().scrollable(scrolling, Orientation.Vertical)) {
        val panel = constraints.maxHeight
        val margin = with(density) { 16.dp.roundToPx() }
        // the card at its least height in the middle, the lines balanced above and below it. Its top
        // stays there whatever it holds: a longer entry grows it down into the lines below
        val leastHeight = with(density) { (cardLine(app) + CARD_ENTRY_HEIGHT).roundToPx() }
        val top = ((panel - leastHeight) / 2).coerceAtLeast(margin)
        val gap = with(density) { 6.dp.roundToPx() }
        // where the card's top goes: where it usually is, unless what it holds, as a long line, is
        // too tall for the room below; then up as far as it needs, pushing the lines above it out of
        // the way. Worked out from the height it's going to, so it rises as it grows, not after
        var natural by remember { mutableIntStateOf(0) }
        val goingTo = minOf(top, panel - margin - minOf(natural, panel - 2 * margin)).coerceAtLeast(margin)
        val rise = remember { Animatable(top.toFloat()) }
        LaunchedEffect(goingTo) {
            if (rise.value != goingTo.toFloat()) rise.animateTo(goingTo.toFloat(), tween(FLOW_MS, easing = FastOutSlowInEasing))
        }
        // the lines laid out: a window around where they are, which moves on only line by line
        val near by remember(track) { derivedStateOf { at.value.toInt() } }
        // and, scrolled, as many more as might have come into view, counting lines as short as they come
        val shortest = with(density) { SHORTEST_LINE.toPx() }
        val back by remember(track) { derivedStateOf { (scrolled.coerceAtLeast(0f) / shortest).toInt() } }
        val onward by remember(track) { derivedStateOf { (-scrolled.coerceAtMost(0f) / shortest).toInt() } }
        // and, while a line steers a jump, as many around it, which is where the view is
        val steering = anchor?.index
        val first = (minOf(near, steering ?: near) - LINES_BEFORE - back).coerceAtLeast(0)
        val last = (maxOf(near, steering ?: near) + LINES_AFTER + onward).coerceAtMost(cues.lastIndex)

        Layout(
            content = {
                for (index in first..last) key(index) {
                    TranscriptLine(app, session, index, before = index < held) { line, text, where ->
                        clicked = line
                        onPlay(line, text, where)
                    }
                }
                // the card, over the lines, laid out with them so they always know how tall it is;
                // the gaps either side are the panel's colour, so a line goes under it there too
                // a click anywhere on it, scrolled, brings it back to its place too, as well as whatever
                // the click does in it: seen on its way in, and left for what's under it
                Box(
                    Modifier.fillMaxWidth().background(scheme.surface).padding(vertical = with(density) { gap.toDp() }).padding(horizontal = CARD_SIDE)
                        .hoverable(cardHover)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                if (waitForUpOrCancellation(PointerEventPass.Initial) != null && abs(scrolled) > 0.5f) lockOn()
                            }
                        },
                ) {
                    CardFrame(app, held, settled, contents, card, onHeight = { natural = it }) { index ->
                        // the next line is made ready with its word looked up ahead; the line before, fading
                        // out, and the one held while the next line's entry is on its way, stay as they are
                        val next = index == upcoming && index != held
                        CardContent(
                            app, session, keys, index,
                            frozen = !next && (index != held || index != wanted),
                            lookup = if (next) ahead?.takeIf { it.lineIndex == index } else lookup,
                            ready = next, open = open, onLookup = onLookup, onSelect = onSelect, entry = entry,
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) { measurables, constraints ->
            val loose = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
            // the card no taller than the panel, less a margin either end; past that, it scrolls inside
            val cardFrame = measurables.last().measure(loose.copy(maxHeight = (constraints.maxHeight - 2 * margin + 2 * gap).coerceAtLeast(0)))
            val lines = measurables.dropLast(1).map { it.measure(loose) }
            val cardHeight = cardFrame.height - 2 * gap
            // never past the panel's bottom, whatever its height on the way
            val cardTop = minOf(rise.value.roundToInt(), constraints.maxHeight - margin - cardHeight).coerceAtLeast(margin)
            layout(constraints.maxWidth, constraints.maxHeight) {
                // unless the first or last line is laid out, there's more to scroll to that way
                ends.most = Float.POSITIVE_INFINITY
                ends.least = Float.NEGATIVE_INFINITY
                ends.tops.clear()
                ends.heights.clear()
                ends.cardTop = cardTop.toFloat()
                ends.cardHeight = cardHeight.toFloat()
                ends.gap = gap.toFloat()
                ends.panel = constraints.maxHeight.toFloat()
                // each line's top, as if they were stacked with nothing between, from the first laid out
                val tops = IntArray(lines.size + 1)
                lines.forEachIndexed { k, line -> tops[k + 1] = tops[k] + line.height }
                fun height(k: Int) = lines.getOrNull(k)?.height ?: 0
                val now = (at.value - first).coerceIn(0f, (lines.size - 1).coerceAtLeast(0).toFloat())
                val whole = floor(now).toInt()
                val part = now - whole
                // the card's line, between two while they flow: where it is in the stack, and how tall
                val stackAt = tops[whole] + part * height(whole)
                val tall = height(whole) + part * (height(whole + 1) - height(whole))
                val cardBottom = cardTop + cardHeight
                fun unscrolledTop(k: Int): Float = if (first + k <= at.value) {
                    // above: bottom edge up from the card's top, the one leaving it coming out from under
                    cardTop - gap + (tops[k] + height(k) - stackAt) - height(k)
                } else {
                    // below: top edge down from the card's bottom, the one coming in slipping under it
                    cardBottom + gap + (tops[k] - stackAt - tall)
                }
                // scrolled away when a line was played, the line steadily going: where it should be,
                // less where the flow has it, is the scroll
                val a = anchor
                val aK = a?.let { it.index - first }
                val by = if (a != null && aK != null && aK in lines.indices && a.end != a.start) {
                    val e = ((at.value - a.start) / (a.end - a.start)).coerceIn(0f, 1f)
                    val end = a.toTop
                        ?: if (a.index > a.end) (cardBottom + gap).toFloat() else (cardTop - gap - height(aK)).toFloat()
                    a.fromTop + (end - a.fromTop) * e - unscrolledTop(aK) + scrolled
                } else scrolled
                ends.by = by
                cardSide = when {
                    cardTop + cardHeight + by <= 0f -> -1
                    cardTop + by >= constraints.maxHeight -> 1
                    else -> 0
                }
                val parted = parting()
                spot?.let { it.top = cardTop + by; it.height = cardHeight.toFloat() }
                lines.forEachIndexed { k, line ->
                    val unscrolled = unscrolledTop(k)
                    if (first + k == 0) ends.most = margin - unscrolled
                    if (first + k == cues.lastIndex) ends.least = constraints.maxHeight - margin - (unscrolled + line.height)
                    ends.tops[first + k] = unscrolled
                    ends.heights[first + k] = line.height.toFloat()
                    if (parted == 0f) {
                        line.place(0, (unscrolled + by).roundToInt())
                    } else {
                        // those above the card go up by as far as it is from the top, those below down by as
                        // far as it is from the bottom, so the nearest go out of the panel as it fills it; the
                        // card's own, under it, stays there
                        val away = when {
                            first + k == at.value.roundToInt() -> 0f
                            first + k < at.value -> -(cardTop + by)
                            else -> constraints.maxHeight - (cardBottom + by)
                        }
                        line.placeWithLayer(0, (unscrolled + by + away * parted).roundToInt()) { alpha = 1f - parted }
                    }
                }
                cardFrame.place(0, cardTop - gap + by.roundToInt(), zIndex = 1f)
            }
        }
        AnimatedVisibility(
            cardSide != 0 && !locking,
            Modifier.align(if (lastSide < 0) Alignment.TopCenter else Alignment.BottomCenter).padding(vertical = 12.dp),
            enter = fadeIn(tween(FADE_MS)),
            exit = fadeOut(tween(FADE_MS)),
        ) {
            Text(
                if (lastSide < 0) "↑  Current line" else "↓  Current line",
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurface,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(lerpOver(scheme.surface, scheme.onSurface, 0.12f))
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { lockOn() }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
            )
        }
    }
}

/**
 * The card itself, which stays: only what's inside changes, the line held fading in over the one
 * before. [contents] are all laid out, but only those two are shown; the rest are made ready.
 */
@Composable
private fun CardFrame(
    app: DesktopApp,
    held: Int,
    before: Int,
    contents: List<Int>,
    color: Color,
    /** The card's height as laid out, before it eases to it. */
    onHeight: (Int) -> Unit,
    content: @Composable (Int) -> Unit,
) {
    // at least as tall as a one-row line and a word's three meanings, so the card keeps its size
    // from line to line, and only a longer line grows it
    val leastHeight = cardLine(app) + CARD_ENTRY_HEIGHT
    // its height, eased to the line held's; the buttons ride its bottom edge (see BottomGlides). Not
    // animateContentSize: the scroll inside would cut off what's below the height it's going to
    val size = remember { CardSize() }
    LaunchedEffect(size.goal) {
        if (size.goal < 0) return@LaunchedEffect
        if (!size.placed) {
            size.shown.snapTo(size.goal.toFloat())
            size.placed = true
        } else {
            size.shown.animateTo(size.goal.toFloat(), tween(FLOW_MS, easing = FastOutSlowInEasing))
        }
    }
    Layout(
        content = {
            for (index in contents) key(index) {
                val fade = animateFloatAsState(
                    if (index == held) 1f else 0f,
                    if (index == held) tween(FADE_MS, delayMillis = FADE_MS / 4) else tween(FADE_MS / 2),
                    label = "cardContent",
                )
                // passing the card's least height on, so the content's entry can fill it
                Box(Modifier.layoutId(index), propagateMinConstraints = true) {
                    CompositionLocalProvider(LocalCardPart provides CardPart(index == held, fade, size, color)) { content(index) }
                }
            }
        },
        modifier = Modifier.fillMaxWidth().heightIn(min = leastHeight)
            .clip(RoundedCornerShape(CARD_CORNER)).background(color)
            // with a line too long for the panel, the wheel scrolls it, from the top for each line
            .verticalScroll(remember(held) { ScrollState(0) })
            .padding(CARD_PADDING),
    ) { measurables, constraints ->
        // each as tall as the card at least, so its entry's buttons sit at the bottom
        val measured = measurables.associate { it.layoutId as Int to it.measure(constraints) }
        val height = (measured[held]?.height ?: 0).coerceIn(constraints.minHeight, constraints.maxHeight)
        onHeight(height + 2 * CARD_PADDING.roundToPx())
        size.goal = height
        val shown = if (size.placed) size.shown.value.roundToInt().coerceIn(constraints.minHeight, constraints.maxHeight) else height
        layout(constraints.maxWidth, shown) {
            // the one before under the one held; the next only measured, which lays out its text
            measured[before]?.takeIf { before != held }?.place(0, 0)
            measured[held]?.place(0, 0)
        }
    }
}

/**
 * A line passing the card: a click plays from it, and it flows into the card as it does, with the
 * word clicked on looked up there, or, clicked beside the words, the line's word as usual.
 */
@Composable
private fun TranscriptLine(app: DesktopApp, session: PlayerSession, index: Int, before: Boolean, onPlay: (Int, String, Int?) -> Unit) {
    val primary by session.primary.collectAsState()
    // a picture line's text comes in after the line does
    val linesRead by session.linesRead.collectAsState()
    val cue = remember(primary, index, linesRead) { primary?.cues?.getOrNull(index) } ?: return
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val alpha = when {
        hovered -> 1f
        before -> 0.5f
        else -> 0.78f
    }
    // the word under the pointer, as a click there would look it up, behind a faint pill
    var hoverAt by remember { mutableStateOf<Int?>(null) }
    var hoverWord by remember(cue.text) { mutableStateOf<IntRange?>(null) }
    LaunchedEffect(hoverAt, cue.text) {
        val at = hoverAt
        if (at == null) {
            hoverWord = null
            return@LaunchedEffect
        }
        if (hoverWord?.contains(at) == true) return@LaunchedEffect
        val result = withContext(Dispatchers.IO) { runCatching { app.lookup.lookup(cue.text, at) }.getOrNull() }
        hoverWord = result?.takeIf { it.entries.isNotEmpty() && it.matchLength > 0 }?.let { at until at + it.matchLength }
    }
    val style = MaterialTheme.typography.bodyLarge.copy(
        fontSize = (app.settings.subtitleSize * 0.6f).sp,
        lineHeight = 1.4.em,
        textAlign = TextAlign.Center,
        color = scheme.onSurface.copy(alpha = alpha),
    )
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp)
            .clip(RoundedCornerShape(10.dp))
            .hoverable(interaction)
            .clickable(interaction, indication = null) { onPlay(index, cue.text, null) }
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        if (cue.text.isEmpty()) {
            Text("…", style = style, modifier = Modifier.fillMaxWidth())
        } else {
            TappableText(
                text = cue.text,
                highlight = hoverWord,
                style = style,
                onTap = { onPlay(index, cue.text, it) },
                onTapOutside = { onPlay(index, cue.text, null) },
                onHover = { hoverAt = it },
                highlightColor = scheme.onSurface.copy(alpha = HOVER_PILL),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** What the card holds for line [index]: the line, the English while peeking, and its word's entry. */
@Composable
private fun CardContent(
    app: DesktopApp,
    session: PlayerSession,
    keys: PlayerKeys,
    index: Int,
    /** Not the card's line, or waiting for its entry: it stays as it was, rather than emptying. */
    frozen: Boolean,
    lookup: ActiveLookup?,
    /** Made ready before the video gets to it: its entry shows, as it will once it's playing. */
    ready: Boolean,
    open: Boolean,
    onLookup: (Int, String, Int) -> Unit,
    onSelect: (Int, String, Int, Int) -> Unit,
    entry: @Composable (ActiveLookup, Modifier) -> Unit,
) {
    val primary by session.primary.collectAsState()
    val secondary by session.secondary.collectAsState()
    val lineIndex by session.lineIndex.collectAsState()
    val lineActive by session.lineActive.collectAsState()
    val linesRead by session.linesRead.collectAsState()
    val cue = remember(primary, index, linesRead) { primary?.cues?.getOrNull(index) } ?: return
    val scheme = MaterialTheme.colorScheme
    var mouseHold by remember { mutableStateOf(false) }
    var current by remember(index) { mutableStateOf(index == lineIndex) }
    val shown = lookup?.takeIf { it.lineIndex == index && it.text == cue.text && (index == lineIndex || open || ready) }
    // a word's entry stays while the next in the line is looked up, rather than blinking out, and
    // when there's nothing there to look up, as a pointer on punctuation over the video
    var last by remember(index) { mutableStateOf<ActiveLookup?>(null) }
    var kept by remember(index) { mutableStateOf<ActiveLookup?>(null) }
    if (!frozen) {
        current = index == lineIndex
        if (shown?.result != null && (shown.result.entries.isNotEmpty() || open)) last = shown
        kept = last?.takeIf { shown != null }
    }
    val showing = kept
    val highlight = showing?.result?.takeIf { it.matchLength > 0 }?.let { showing.start until showing.start + it.matchLength }
    // the line, then its word's entry, which takes whatever height the card has spare, so its
    // buttons sit at the bottom
    val fading = fading()
    FillLast(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            if (cue.text.isEmpty()) {
                Text("…", color = scheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().then(fading))
            } else {
                // the English only while peeking (the peek key, or holding the line), in the line's place;
                // both are laid out all the time, one over the other, so the card never changes size for it
                val peeking = keys.peeking || mouseHold
                val japaneseAlpha by animateFloatAsState(if (peeking) 0f else 1f, label = "cardJapanese")
                val englishAlpha by animateFloatAsState(if (peeking) 1f else 0f, label = "cardEnglish")
                val translation = secondary?.translationFor(cue.start, cue.end)
                // whole rows of the usual height: a character from another font, as ♪, can make a row a
            // few pixels taller, which would move the divider from one line to the next
            val row = with(LocalDensity.current) { cardLine(app).roundToPx() }
            Box(
                Modifier.fillMaxWidth().then(fading).layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val height = maxOf(1, (placeable.height.toFloat() / row).roundToInt()) * row
                    layout(placeable.width, height) { placeable.place(0, (height - placeable.height) / 2) }
                },
            ) {
                    TappableText(
                        text = cue.text,
                        highlight = highlight,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            fontSize = (app.settings.subtitleSize * CARD_LINE_SIZE).sp,
                            lineHeight = 1.4.em,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            color = scheme.onSurface.copy(alpha = if (!current || lineActive) 1f else 0.8f),
                        ),
                        highlightColor = scheme.onSurface.copy(alpha = WORD_PILL),
                        onTap = { onLookup(index, cue.text, it) },
                        onHold = { mouseHold = it },
                        onSelect = { start, end -> onSelect(index, cue.text, start, end) },
                        modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = japaneseAlpha },
                    )
                    // with no translation to show, saying why, only while peeking
                    val english = translation ?: when {
                        secondary != null -> "Nothing here in your peek language."
                        app.settings.peekLanguage == null -> PEEK_OFF
                        else -> "No subtitles in your peek language. Pick a translation track under ⚙."
                    }.takeIf { peeking }
                    if (english != null) {
                        Text(
                            english,
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                            color = if (translation != null) scheme.onSurface else scheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().align(Alignment.CenterStart).graphicsLayer { alpha = englishAlpha },
                        )
                    }
                }
            }
            if (showing != null) HorizontalDivider(Modifier.padding(vertical = 14.dp).then(still()), color = scheme.outlineVariant)
        }
        if (showing != null) {
            CompositionLocalProvider(LocalShortMeaning provides true) { entry(showing, Modifier) }
        }
    }
}

/** Its children one under another, the last given whatever height is spare. */
@Composable
private fun FillLast(modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0)
        var used = 0
        val placeables = measurables.mapIndexed { k, measurable ->
            val spare = if (k > 0 && k == measurables.lastIndex) (constraints.minHeight - used).coerceAtLeast(0) else 0
            measurable.measure(loose.copy(minHeight = spare)).also { used += it.height }
        }
        layout(constraints.maxWidth, maxOf(used, constraints.minHeight)) {
            var y = 0
            placeables.forEach { it.place(0, y); y += it.height }
        }
    }
}

/** Where the transcript's card is in the panel: its top and height, as laid out. */
internal class CardSpot {
    var top by mutableFloatStateOf(Float.NaN)
    var height by mutableFloatStateOf(0f)
}

/**
 * The traditional lookup, [content], grown out of the transcript's card at [spot] as [grown] goes
 * from 0 to 1, and shrunk back into it as it goes back: the card's frame widens to the panel's
 * edges and squares its corners, its shade going to the panel's, with the lookup, its line at the
 * frame's top where the card's line was, fading in over the card's.
 */
@Composable
internal fun GrownFromCard(grown: () -> Float, spot: CardSpot, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val card = lerpOver(scheme.surface, scheme.onSurface, cardShade(scheme.surface))
    val panel = scheme.surface
    val density = LocalDensity.current
    val side = with(density) { CARD_SIDE.toPx() }
    val corner = with(density) { CARD_CORNER.toPx() }
    fun frame(size: Size): Rect {
        val whole = Rect(Offset.Zero, size)
        if (spot.top.isNaN()) return whole
        return lerp(Rect(side, spot.top, size.width - side, spot.top + spot.height), whole, grown())
    }
    Box(
        Modifier.fillMaxSize().drawWithContent {
            val g = grown()
            val frame = frame(size)
            clipPath(Path().apply { addRoundRect(RoundRect(frame, CornerRadius(corner * (1f - g)))) }) {
                // opaque quickly, over the card, which it then is
                drawRect(androidx.compose.ui.graphics.lerp(card, panel, g).copy(alpha = (g / GROW_COVERED).coerceIn(0f, 1f)))
                this@drawWithContent.drawContent()
            }
        },
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val g = grown()
                translationY = frame(size).top
                alpha = ((g - GROW_COVERED) / (1f - 2 * GROW_COVERED)).coerceIn(0f, 1f)
            },
        ) { content() }
    }
}

/** Of growing out of the card, the part over which its frame covers the card, and the lookup's yet to fade in. */
private const val GROW_COVERED = 0.2f

/** [over] laid over [under] at [amount], as one solid colour, so nothing shows through the card. */
private fun lerpOver(under: Color, over: Color, amount: Float) = over.copy(alpha = amount).compositeOver(under)

/** In the transcript's card, a content's place: whether it's the line held, and how far faded in. */
private class CardPart(val held: Boolean, val fade: State<Float>, val size: CardSize, val color: Color)

/** The card's height: the line held's, [goal], and [shown], on its way there. */
private class CardSize {
    var goal by mutableIntStateOf(-1)
    val shown = Animatable(0f)
    var placed = false
}

private val LocalCardPart = compositionLocalOf<CardPart?> { null }

/** For what changes from line to line in the card: faded in and out. Nothing outside the card. */
@Composable
private fun fading(): Modifier {
    val part = LocalCardPart.current ?: return Modifier
    return Modifier.graphicsLayer { alpha = part.fade.value }
}

/** For what's the same on every line, as the buttons: shown only for the line held, without fading. */
@Composable
private fun still(): Modifier {
    val part = LocalCardPart.current ?: return Modifier
    return if (part.held) Modifier else Modifier.graphicsLayer { alpha = 0f }
}

/** For the buttons in the card: its colour behind them, so what they pass over on their way doesn't show through. */
@Composable
private fun covering(): Modifier {
    val part = LocalCardPart.current ?: return Modifier
    return Modifier.background(part.color)
}

/** Whether a word's meaning keeps to [MEANING_ROWS], as in the transcript's card. */
private val LocalShortMeaning = staticCompositionLocalOf { false }

/** The rows a meaning takes at most in the transcript's card. */
private const val MEANING_ROWS = 2

/** One row of the card's line: how much of a line the card makes room for. */
@Composable
private fun cardLine(app: DesktopApp) = with(LocalDensity.current) { (app.settings.subtitleSize * CARD_LINE_SIZE * 1.4f).sp.toDp() }

/** The card's line, against the subtitle size. */
private const val CARD_LINE_SIZE = 0.75f

/** Inside the card, all round. */
private val CARD_PADDING = 14.dp

/** A word's entry with a meaning of [MEANING_ROWS] rows, and its buttons. */
private val ENTRY_HEIGHT = 154.dp

/** The card's padding and divider, and an entry: with its line, the card's least height. */
private val CARD_ENTRY_HEIGHT = ENTRY_HEIGHT + 57.dp

/** The pill behind a word: hovered in a line passing the card, and looked up in the card's line. */
private const val HOVER_PILL = 0.05f

/**
 * The card's shade of the text colour over the [panel]: a step off it, the more for a panel at or
 * near black (OLED Black), where the same step barely shows.
 */
internal fun cardShade(panel: Color) = if (panel.luminance() < 0.01f) 0.09f else 0.05f
/** A touch more under the pointer, when a click on the card brings it back. */
private const val CARD_HOVER = 0.025f
private const val WORD_PILL = 0.1f

/** The longest the card waits for a line's entry before taking the line without it. */
private const val READY_WAIT_MS = 300L

/** How long the lines take to flow on a line, and the card's content to change. */
private const val FLOW_MS = 460
private const val FADE_MS = 260
/** Further than this, as after a seek, the lines are simply there rather than flowing. */
private const val FAR_LINES = 6

/** Scrolled to within this of the card, it's caught: the view goes the rest of the way and locks on. */
private val CATCH_WITHIN = 120.dp

/** How long the view is still before a scroll near the card is caught. */
private const val CATCH_AFTER_MS = 250L

/**
 * How far the wheel may scroll the transcript, and where the lines and the card are, unscrolled:
 * set as they're placed.
 */
/**
 * Scrolls [by] over [ms], taking the scroll over from the wheel, which can hold it a moment after
 * it stops; the wheel moving again stops it.
 */
private suspend fun ScrollableState.glide(by: Float, ms: Int) = scroll(MutatePriority.UserInput) {
    var went = 0f
    animate(0f, by, animationSpec = tween(ms, easing = FastOutSlowInEasing)) { value, _ ->
        scrollBy(value - went)
        went = value
    }
}

private class ScrollEnds {
    var least = Float.NEGATIVE_INFINITY
    var most = Float.POSITIVE_INFINITY
    val tops = HashMap<Int, Float>()
    val heights = HashMap<Int, Float>()
    var cardTop = 0f
    var cardHeight = 0f
    var gap = 0f
    var panel = 0f
    /** How far everything was moved, as last placed. */
    var by = 0f
}

/**
 * The line [index] going steadily from [fromTop] to [toTop] as the lines flow from [start] to
 * [end], everything else with it: beside the one clicked while scrolled away from the card, to
 * beside the card (no [toTop]), or, as the video rolls on while scrolled, staying where it is.
 */
private class Anchor(val index: Int, val fromTop: Float, val start: Float, val end: Float, val toTop: Float? = null)

/** The card's way in from the panel's sides, and its corners. */
private val CARD_SIDE = 12.dp
private val CARD_CORNER = 12.dp

/** No line in the transcript is shorter, for working out how many more a scroll brings into view. */
private val SHORTEST_LINE = 20.dp

/** How many lines are laid out either side of the card's: enough to fill a tall panel. */
private const val LINES_BEFORE = 14
private const val LINES_AFTER = 24
