package app.mizune.desktop

import app.mizune.ui.tr
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mizune.anki.AnkiConnect
import app.mizune.anki.CardSource
import app.mizune.anki.MinedWord
import app.mizune.anki.MizuneNoteType
import app.mizune.dictionary.Definition
import app.mizune.ui.InterfaceLanguage
import app.mizune.dictionary.TermEntry
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray

// The Anki pane's preview: a card as it'll be made, its two sides made from the note type's own
// templates and CSS (CardTemplates.kt), filled with 天気 in 今日はいい天気ですね as the dictionaries
// have it, and drawn by the system's web engine (CardWebPage.kt), or where there's none by Mizune
// (CardHtml.kt, CardView.kt). Until there's a note type to ask about, Anki's own plain look.

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CardPreview(app: DesktopApp, facts: PaneFacts, leaving: Boolean = false, viewport: Dp = Dp.Infinity) {
    val settings = app.settings
    val scheme = MaterialTheme.colorScheme
    val on = settings.ankiEnabled && facts.ankiConnected == true
    val noteType = settings.ankiNoteType
    val format = settings.ankiFormat
    val fields = facts.ankiFields
    val translation = settings.peekLanguage?.let { PEEKS[it] }
    // the note type's own look once AnkiConnect's said what it is
    var real by remember { mutableStateOf<CardLook?>(null) }
    // and the files it names from Anki's media folder, for the system's web engine to draw it with
    var gathered by remember { mutableStateOf<CardLook?>(null) }
    // what the look was last asked for with, once it's been answered (or not), and which of its
    // sides the web engine has drawn
    val asked = listOf(on, noteType, format, fields, settings.ankiUrl, translation, app.dictionaryChanges, InterfaceLanguage.current)
    var answered by remember { mutableStateOf<List<Any?>?>(null) }
    var drawn by remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(asked) {
        if (!on || format == null || fields.isEmpty()) {
            real = null
            answered = asked
            return@LaunchedEffect
        }
        real = withContext(Dispatchers.IO) {
            runCatching {
                val anki = AnkiConnect(settings.ankiUrl)
                CardLook(anki.templates(noteType), anki.styling(noteType), sampleWord(app, translation).fields(format))
            }.getOrNull()?.takeIf { it.templates.isNotEmpty() }
        }
        gathered = null
        drawn = emptySet()
        answered = asked
        val look = real ?: return@LaunchedEffect
        if (!CardWebPage.available) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val anki = AnkiConnect(settings.ankiUrl)
            val sides = CardTemplates.sides(look, emptyMap()).map { it.html }
            CardWebPage.gather(app.cardPreviewDir, look.css, sides, { name -> runCatching { anki.mediaFile(name) }.getOrNull() })
        }
        gathered = look
    }
    // Mizune's own note type looks as it will in Anki before Anki's there to ask
    val builtIn by produceState(plainLook(""), noteType, format, translation, app.dictionaryChanges, InterfaceLanguage.current) {
        value = withContext(Dispatchers.IO) {
            val word = sampleWord(app, translation)
            if (noteType == MizuneNoteType.NAME && format != null) {
                CardLook(MizuneNoteType.templates, MizuneNoteType.css(tr("Show translation")), word.fields(format))
            } else plainLook(word.field(CardSource.ShortDefinition))
        }
    }
    val look = real ?: builtIn
    val own = mapOf("Tags" to settings.ankiTags, "Deck" to settings.ankiDeck, "Type" to noteType)
    val dark = scheme.background.luminance() < 0.5f
    val sides = remember(look, own, dark) {
        CardTemplates.sides(look, own).map { side -> side.name to CardPage(side.html, look.css, dark) }
    }
    // the sides as pages for the web engine, once what they name is there
    val web = gathered?.takeIf { it === real }
    // where the engine can't fade the card itself, the page fades it from what's around it
    val cover = if (isMac) null else scheme.card.let { c ->
        "rgb(${(c.red * 255).roundToInt()}, ${(c.green * 255).roundToInt()}, ${(c.blue * 255).roundToInt()})"
    }
    val pages by produceState<List<Pair<String, File>>?>(null, web, real, own, dark, cover) {
        if (real == null) {
            value = null
            return@produceState
        }
        // the last pages stay up until the new ones are written, so the card isn't blanked by a tag
        // typed or AnkiConnect asked again
        if (web == null) return@produceState
        value = withContext(Dispatchers.IO) {
            val dir = app.cardPreviewDir
            dir.listFiles { f -> f.name.startsWith("side-") }?.forEach { it.delete() }
            val stamp = System.nanoTime()
            CardTemplates.sides(web, own).mapIndexed { i, side ->
                side.name to File(dir, "side-$stamp-$i.html").apply { writeText(CardWebPage.page(side.html, web.css, dark, cover)) }
            }
        }
    }

    // with a web engine, nothing's shown until it's drawn the note type's card, rather than Mizune's
    // own drawing of it first; once it has, it stays while it's drawn again
    var shownFor by remember { mutableStateOf<String?>(null) }
    // when the web engine can't draw it after all, Mizune's own drawing does
    var noEngine by remember { mutableStateOf(false) }
    val allDrawn = real != null && pages?.all { it.first in drawn } == true
    // drawn, it's given a few frames more, laid out where and as big as it'll be shown, so it's
    // finished when it's faded in
    LaunchedEffect(allDrawn, noteType) {
        if (allDrawn && shownFor != noteType) {
            delay(120)
            shownFor = noteType
        }
    }
    val waiting = CardWebPage.available && !noEngine && settings.ankiEnabled && facts.ankiConnected != false && noteType != null && shownFor != noteType && (
        // every note type has a field, so none yet means they're still being asked for
        facts.ankiConnected == null || fields.isEmpty() || answered != asked || real != null
    )
    // and then it comes in as a pane's preview does, rising a little as it fades in
    val shown by animateFloatAsState(if (waiting) 0f else 1f, if (waiting) snap() else tween(300, easing = FastOutSlowInEasing), label = "shown")
    val caption = when {
        waiting -> null
        !settings.ankiEnabled -> tr("Anki cards are off.")
        facts.ankiConnected != true -> tr("Anki's plain look, for now. Once AnkiConnect answers, the card's drawn as the note type has it.")
        real == null -> tr("Choose a note type, and the card's drawn as it has it.")
        else -> null
    }
    val dim by animateFloatAsState(if (on) 0f else 1f, tween(250), label = "dim")
    // while it's hidden it takes no room, so nothing's seen until it's ready
    val untilDrawn = if (waiting) Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, 0) { placeable.place(0, 0) }
    } else Modifier
    // the web engine's cards shown small enough that the whole of both fits in the preview, so
    // it needn't scroll, down to about half size; and never bigger than the room across allows
    val heights = remember { mutableStateMapOf<String, Double>() }
    var room by remember { mutableFloatStateOf(0f) }
    var rest by remember { mutableFloatStateOf(0f) }
    val byWidth = (room / CARD_WEB_WIDTH).coerceIn(0.01f, 1f)
    val tall = heights.values.sum().toFloat()
    val zoom = if (tall <= 0f || viewport == Dp.Infinity) byWidth else byWidth.coerceAtMost(maxOf((viewport.value - rest) / tall, 0.45f))
    val density = LocalDensity.current
    PreviewBlock(tr("A card"), caption) {
        // the panel grows from the loader's size to the card's as it comes in
        Box(Modifier.fillMaxWidth().animateContentSize(tween(300, easing = FastOutSlowInEasing)), contentAlignment = Alignment.TopCenter) {
            CardTexture(visible = waiting)
            // moved by layout, not a graphics layer, so the web engine's card moves with it
            Column(
                Modifier.then(untilDrawn).alpha(shown).offset { IntOffset(0, ((1f - shown) * 12.dp.toPx()).roundToInt()) }
                    // what's around the cards: everything shown but them, the panel, and the preview's own margins
                    .onSizeChanged { rest = with(density) { it.height.toDp().value } - tall * zoom + AROUND_CARDS }
                    .fillMaxWidth().alpha(1f - 0.55f * dim).greyed(dim),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val muted = scheme.onSurfaceVariant
                    Text(settings.ankiDeck, style = MaterialTheme.typography.bodySmall, color = muted)
                    Text("›", style = MaterialTheme.typography.bodySmall, color = muted.copy(alpha = 0.6f))
                    Text(noteType, style = MaterialTheme.typography.bodySmall, color = muted)
                }
                Column(Modifier.fillMaxWidth().onSizeChanged { room = with(density) { it.width.toDp().value } }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    sides.forEach { (name, page) ->
                        Column(Modifier.align(Alignment.CenterHorizontally)) {
                            Text(
                                tr(if (name == "Front") "Card front" else "Card back").uppercase(), fontSize = 9.sp, lineHeight = 12.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Medium,
                                color = scheme.onSurfaceVariant, modifier = Modifier.padding(start = 2.dp, bottom = 5.dp),
                            )
                            val shape = RoundedCornerShape(10.dp)
                            val framed = Modifier.shadow(6.dp, shape).clip(shape).border(1.dp, scheme.hairline, shape)
                            val file = pages?.takeUnless { noEngine }?.firstOrNull { it.first == name }?.second
                            if (file != null) {
                                CardWebSide(
                                    file, app.cardPreviewDir, cornerRadius = 10f, behind = scheme.card, shown = !waiting && !leaving, zoom = zoom, modifier = framed,
                                    onUnavailable = { noEngine = true },
                                ) { h ->
                                    heights[name] = h
                                    drawn = drawn + name
                                }
                            } else {
                                ScaledToFit(Modifier.fillMaxWidth().then(framed)) { CardPageView(page, animated = settings.ankiImageAnimated) }
                            }
                        }
                    }
                }
                val tags = settings.ankiTags.split(Regex("\\s+")).filter { it.isNotEmpty() }
                if (tags.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        tags.forEach { Chip(it) }
                    }
                }
            }
        }
    }
}

/** What's above and below the cards' column, in dp: the preview's own margins (SettingsPreview.kt), its label, and the panel's padding. */
private const val AROUND_CARDS = 64f + 26f + 64f

/**
 * While the card's made ready: a front and a back in outline, a fine texture of lines drifting
 * slowly across them. It comes in only if it's a moment, and fades as the card comes in.
 */
@Composable
private fun CardTexture(visible: Boolean) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        late = false
        if (visible) {
            delay(150)
            late = true
        }
    }
    val seen by animateFloatAsState(if (visible && late) 1f else 0f, tween(if (visible) 250 else 150), label = "texture")
    if (!visible && seen == 0f) return
    val drift by rememberInfiniteTransition(label = "drift").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "drift",
    )
    val scheme = MaterialTheme.colorScheme
    val line = scheme.onSurface.copy(alpha = 0.06f)
    val shape = RoundedCornerShape(10.dp)
    Column(Modifier.fillMaxWidth().alpha(seen), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (height in listOf(64.dp, 300.dp)) {
            Canvas(Modifier.fillMaxWidth().height(height).clip(shape).border(1.dp, scheme.hairline, shape)) {
                val gap = 7.dp.toPx()
                val shift = drift * gap
                var x = -size.height - gap + shift
                while (x < size.width + gap) {
                    drawLine(line, Offset(x, size.height), Offset(x + size.height, 0f), 1.dp.toPx())
                    x += gap
                }
            }
        }
    }
}

/** 天気 in the sample line, as the dictionaries have it (or a stand-in), made into a card's word. */
internal fun sampleWord(app: DesktopApp, translation: String?): MinedWord {
    val found = runCatching { app.lookup.lookup(SAMPLE_LINE, SAMPLE_START) }.getOrNull()
        ?.takeIf { it.entries.isNotEmpty() }
    return MinedWord(
        SAMPLE_LINE, SAMPLE_START, found?.matchLength ?: 2, found?.entries?.first() ?: sampleEntry(), translation,
        "Show 01", 83.765, 85.345, audioFile = SAMPLE_AUDIO, imageFile = SAMPLE_IMAGE,
    )
}

/** Where 天気 starts in the sample line. */
private const val SAMPLE_START = 5

/** 天気, for a card when no dictionary has it. */
private fun sampleEntry(): TermEntry {
    val sample = tr("Sample")
    return TermEntry(
        "天気", "てんき", 2, emptyList(),
        listOf(
            Definition(sample, JSONArray(listOf(tr("weather"), tr("the elements"))).toString(), "n", ""),
            Definition(sample, JSONArray(listOf(tr("fair weather"), tr("fine weather"))).toString(), "n", ""),
        ),
        emptyList(), listOf(1),
    )
}

/**
 * [content] laid out at least a phone wide ([CARD_LAYOUT_WIDTH]) and, with less room than that,
 * shown smaller rather than squeezed.
 */
@Composable
private fun ScaledToFit(modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val room = constraints.maxWidth
        val width = maxOf(room, CARD_LAYOUT_WIDTH.dp.roundToPx())
        val scale = room / width.toFloat()
        val placeable = measurables.first().measure(Constraints(minWidth = width, maxWidth = width))
        layout(room, ceil(placeable.height * scale).toInt()) {
            placeable.placeWithLayer(0, 0) {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0f)
            }
        }
    }
}

/** Drawn in greys, by [amount]: for a card that won't be made while Anki's off. */
private fun Modifier.greyed(amount: Float): Modifier = if (amount == 0f) this else drawWithContent {
    val paint = Paint().apply { colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(1 - amount) }) }
    drawIntoCanvas { it.saveLayer(Rect(Offset.Zero, size), paint) }
    drawContent()
    drawIntoCanvas { it.restore() }
}
