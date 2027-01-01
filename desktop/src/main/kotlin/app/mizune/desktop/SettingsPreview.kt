package app.mizune.desktop

import app.mizune.ui.languageLabel
import app.mizune.ui.tr
import app.mizune.ui.Scrollbar
import app.mizune.ui.spans
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.animation.Crossfade
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.mizune.dictionary.GlossaryHtml
import app.mizune.ui.InterfaceLanguage
import app.mizune.dictionary.LineWords
import app.mizune.ui.TappableText
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mizune.subs.SubtitleFiles
import app.mizune.ui.SectionLabel
import app.mizune.ui.drawSummerScene
import app.mizune.ui.rememberSceneTime

// Beside each settings pane, while the window has room, what its settings look like: peeking, a
// lookup through the dictionaries in their order, the player stopping (or not) at each line, the
// player in its theme, an Anki card as it'll be made (CardPreview.kt), and the keyboard with the
// player's keys. Drawn from the settings as they are, so a change shows here as it's made. The
// video in them is the summer scene (SummerScene.kt), the same in any theme.

/** Whether [pane] has a preview: every one but About. */
internal fun hasPreview(pane: SettingsPane) = pane != SettingsPane.About

/**
 * The preview column at the right of settings: the sidebar's colour, so the settings sit between
 * the two, with its own header line (under the window's buttons, where it has them).
 */
@Composable
fun SettingsPreview(app: DesktopApp, pane: SettingsPane, facts: PaneFacts, modifier: Modifier = Modifier, closing: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Row(modifier.fillMaxHeight()) {
        VerticalDivider(color = scheme.hairline)
        Column(Modifier.fillMaxSize().background(scheme.surfaceVariant)) {
            Box(
                Modifier.fillMaxWidth().height(HeaderHeight).movesWindow().padding(start = 24.dp, end = 12.dp + HeaderEnd),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(tr("Preview"), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = scheme.onSurfaceVariant)
            }
            HorizontalDivider(color = scheme.outlineVariant)
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val viewport = maxHeight
                val scroll = rememberScrollState()
                Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
                    // a pane's preview rises in as it opens, the last one fading out
                    AnimatedContent(
                        pane,
                        transitionSpec = {
                            (fadeIn(tween(300, 80)) + slideInVertically(tween(380, 80, FastOutSlowInEasing)) { it.coerceAtMost(30) / 3 })
                                .togetherWith(fadeOut(tween(150)))
                        },
                        label = "preview",
                    ) { shown ->
                        // in the middle of the column, both ways, while it fits
                        Box(Modifier.fillMaxWidth().heightIn(min = viewport), contentAlignment = Alignment.Center) {
                            Column(
                                Modifier.widthIn(max = 540.dp).fillMaxWidth().padding(horizontal = 28.dp, vertical = 32.dp),
                                verticalArrangement = Arrangement.spacedBy(28.dp),
                            ) {
                                when (shown) {
                                    SettingsPane.General -> PeekingPreview(app.settings)
                                    SettingsPane.Dictionaries -> DictionariesPreview(app, facts)
                                    SettingsPane.Playback -> PlaybackPreview(app)
                                    // the library while the pointer's been on the library's settings, else the player
                                    SettingsPane.Appearance -> Crossfade(facts.pointedSection == "Library", animationSpec = tween(250), label = "appearance") { library ->
                                        if (library) LibraryPreview(app.settings) else AppearancePreview(app.settings)
                                    }
                                    // The native web view needs to fade with both the pane and the whole screen.
                                    SettingsPane.Anki -> CardPreview(
                                        app, facts, leaving = closing || transition.targetState == EnterExitState.PostExit,
                                        viewport = viewport,
                                    )
                                    SettingsPane.Keyboard -> KeyboardPreview(app.settings, facts)
                                    SettingsPane.About -> Unit
                                }
                            }
                        }
                    }
                }
                Scrollbar(scroll)
            }
        }
    }
}

/** A preview's part: its label, what it shows on a panel of its own, and a line on it. */
@Composable
internal fun PreviewBlock(label: String, caption: String?, stage: @Composable BoxScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column {
        SectionLabel(label, Modifier.padding(start = 2.dp, bottom = 10.dp))
        // the panel takes what room there is; what's on it keeps to a sensible size, in its middle
        Box(
            Modifier.fillMaxWidth().heightIn(min = 240.dp).clip(RoundedCornerShape(16.dp)).background(scheme.card)
                .padding(horizontal = 28.dp, vertical = 32.dp),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Box(Modifier.widthIn(max = 460.dp).fillMaxWidth(), contentAlignment = Alignment.Center, content = stage)
            }
        }
        caption?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 12.dp),
            )
        }
    }
}

internal const val SAMPLE_LINE = "今日はいい天気ですね"

/** The line in each language there is to peek in, as the extension has them. */
internal val PEEKS = mapOf(
    "ar" to "الطقس جميل اليوم، أليس كذلك؟", "zh" to "今天天气真好啊。", "nl" to "Mooi weer vandaag, hè?",
    "en" to "Nice weather today, isn’t it?", "fr" to "Il fait beau aujourd’hui, n’est-ce pas ?",
    "de" to "Schönes Wetter heute, nicht wahr?", "hi" to "आज मौसम अच्छा है, है ना?", "id" to "Cuacanya bagus hari ini, ya?",
    "hu" to "Szép idő van ma, ugye?", "it" to "Che bella giornata oggi, vero?", "ja" to SAMPLE_LINE, "ko" to "오늘 날씨 좋네요.",
    "pl" to "Ładna dziś pogoda, prawda?", "pt" to "Que tempo bom hoje, não é?", "ru" to "Сегодня хорошая погода, правда?",
    "sl" to "Danes je lepo vreme, kajne?", "es" to "Hace buen tiempo hoy, ¿verdad?",
    "sv" to "Fint väder i dag, eller hur?", "th" to "วันนี้อากาศดีนะ", "tr" to "Bugün hava çok güzel, değil mi?",
    "uk" to "Сьогодні гарна погода, правда?", "vi" to "Hôm nay trời đẹp nhỉ.",
)

/** Japanese, so its kanji are drawn the Japanese way rather than the Chinese. */
internal val Japanese = LocaleList("ja")

private val SceneSky = Color(0xFF2B7DE0)
private val LineShadow = Shadow(Color.Black.copy(alpha = 0.8f), Offset(0f, 1f), 3f)

/** The summer scene, covering the box, moving unless [paused]. */
@Composable
private fun SceneBox(modifier: Modifier, paused: Boolean = false, content: @Composable BoxScope.() -> Unit = {}) {
    val time by rememberSceneTime(paused)
    Box(modifier.background(SceneSky)) {
        Canvas(Modifier.matchParentSize()) { coverWithScene(time, Offset.Zero, size) }
        content()
    }
}

/** The scene drawn over [size] at [topLeft], cropped to it rather than letterboxed. */
internal fun DrawScope.coverWithScene(time: Float, topLeft: Offset, size: Size) {
    val w = maxOf(size.width, size.height * 4 / 3)
    val left = topLeft.x + (size.width - w) / 2
    val top = topLeft.y + (size.height - w * 3 / 4) / 2
    clipRect(topLeft.x, topLeft.y, topLeft.x + size.width, topLeft.y + size.height) { drawSummerScene(time, left, top, w) }
}

/** A subtitle line over the video: white, with a shadow to stand out from the sky. */
@Composable
private fun VideoLine(text: CharSequence, modifier: Modifier = Modifier, size: TextUnit = 15.sp, weight: FontWeight = FontWeight.SemiBold, locale: LocaleList? = Japanese) {
    val style = TextStyle(color = Color.White, fontSize = size, lineHeight = size * 1.33f, fontWeight = weight, textAlign = TextAlign.Center, shadow = LineShadow, localeList = locale)
    when (text) {
        is androidx.compose.ui.text.AnnotatedString -> Text(text, style = style, modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp))
        else -> Text(text.toString(), style = style, modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp))
    }
}

/** 天気 picked out in a line, as a looked-up word is. */
@Composable
private fun lookedUpLine(highlight: Color) = buildAnnotatedString {
    append("今日はいい")
    withStyle(SpanStyle(color = highlight, background = highlight.copy(alpha = 0.14f))) { append("天気") }
    append("ですね")
}

// ---- General: peeking ---------------------------------------------------------------------

@Composable
private fun PeekingPreview(settings: Settings) {
    val studying = settings.targetLanguage
    val line = PEEKS[studying] ?: SAMPLE_LINE
    val peek = settings.peekLanguage
    val name = peek?.let { languageLabel(it) }
    val key = settings.keyMap.label(PlayerAction.Peek)
    // held, then let go, then held again
    val t by rememberInfiniteTransition(label = "peek").animateFloat(0f, 1f, infiniteRepeatable(tween(5000, easing = LinearEasing)), label = "t")
    val caption = when {
        peek == null -> tr("Peeking's off: the line stays in {0}.", languageLabel(studying))
        key != null -> tr("Hold {0}, or hold the line, and it shows in {1}.", key, name)
        else -> tr("Hold the line, and it shows in {0}.", name)
    }
    PreviewBlock(tr("Peeking"), caption) {
        SceneBox(Modifier.fillMaxWidth().aspectRatio(16 / 9f).clip(RoundedCornerShape(10.dp))) {
            BoxWithConstraints(Modifier.matchParentSize()) {
                val other = if (peek == null) 0f else peekShown(t)
                val bottom = Modifier.align(Alignment.BottomCenter).padding(bottom = maxHeight * 0.12f)
                VideoLine(line, bottom.alpha(1 - other), locale = LocaleList(studying))
                if (peek != null) {
                    VideoLine(PEEKS[peek].orEmpty(), bottom.alpha(other), size = 13.sp, weight = FontWeight.Medium, locale = LocaleList(peek))
                }
            }
        }
    }
}

/** How far the peek line's shown at [t] through the loop: in from 42 %, out from 92 %. */
private fun peekShown(t: Float): Float {
    fun ease(f: Float) = FastOutSlowInEasing.transform(f.coerceIn(0f, 1f))
    return when {
        t < 0.42f -> 0f
        t < 0.5f -> ease((t - 0.42f) / 0.08f)
        t < 0.92f -> 1f
        else -> 1 - ease((t - 0.92f) / 0.08f)
    }
}

// ---- Dictionaries: a lookup through them, in their order ----------------------------------

/** Both previews use the same entry as the Anki card, including dictionary order. */
@Composable
private fun sampleMeanings(app: DesktopApp): Map<String, List<String>> {
    val meanings by produceState<Map<String, List<String>>>(emptyMap(), app.dictionaryChanges, InterfaceLanguage.current) {
        value = withContext(Dispatchers.IO) {
            sampleWord(app, null).entry.definitions
                .filterNot { "forms" in it.definitionTags.split(' ') }
                .groupBy { it.dictionaryTitle }
                .mapValues { (_, definitions) ->
                    definitions.flatMap { GlossaryHtml.glosses(it.glossaryJson) }.distinct().take(3)
                }
        }
    }
    return meanings
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DictionariesPreview(app: DesktopApp, facts: PaneFacts) {
    val scheme = MaterialTheme.colorScheme
    val all = facts.dictionaries
    val on = all.orEmpty().filter { it.enabled }
    val terms = on.filter { it.termCount > 0 }
    val counts = on.filter { it.termCount == 0 && it.metaCount > 0 }
    val meanings = sampleMeanings(app)
    val caption = when {
        all == null -> null
        terms.isNotEmpty() -> tr("A word's meanings come from each dictionary in turn, top first. Ones turned off are left out.")
        all.any { it.termCount > 0 } -> tr("With every dictionary turned off, words aren't looked up. Turn one on to have them back.")
        else -> tr("Words are looked up once there's a dictionary. Import a Yomitan dictionary to add one.")
    }
    PreviewBlock(tr("A lookup"), caption) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(scheme.background)
                .border(1.dp, scheme.hairline, RoundedCornerShape(14.dp)).animateContentSize(),
        ) {
            Text(
                lookedUpLine(scheme.primary),
                fontSize = 17.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                style = TextStyle(localeList = Japanese),
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
            HorizontalDivider(color = scheme.hairline)
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                if (all != null && terms.isEmpty()) {
                    Text(
                        if (all.any { it.termCount > 0 }) tr("Every dictionary is turned off") else tr("No dictionaries yet"),
                        style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    )
                    return@Column
                }
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("天気", fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(localeList = Japanese))
                    Text("てんき", fontSize = 13.sp, color = scheme.onSurfaceVariant, style = TextStyle(localeList = Japanese), modifier = Modifier.padding(bottom = 5.dp))
                }
                if (counts.isNotEmpty()) {
                    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        counts.forEach { Chip(it.title, muted = true) }
                    }
                }
                terms.forEachIndexed { i, dictionary ->
                    if (i > 0) HorizontalDivider(Modifier.padding(top = 12.dp), color = scheme.rowLine)
                    Column(Modifier.padding(top = if (i == 0) 8.dp else 12.dp)) {
                        Chip(dictionary.title)
                        meanings[dictionary.title].orEmpty().forEachIndexed { n, gloss ->
                            Row(Modifier.padding(top = if (n == 0) 8.dp else 0.dp)) {
                                Text("${n + 1}.", fontSize = 11.sp, lineHeight = 20.sp, color = scheme.onSurfaceVariant, modifier = Modifier.width(20.dp))
                                Text(gloss, fontSize = 13.sp, lineHeight = 20.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A dictionary's name on a lookup; [muted] for one that only gives counts. */
@Composable
internal fun Chip(text: String, muted: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Text(
        text,
        fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold,
        color = if (muted) scheme.onSurfaceVariant else scheme.primary,
        maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(6.dp))
            .background(if (muted) scheme.onSurface.copy(alpha = 0.07f) else scheme.primary.copy(alpha = 0.12f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

// ---- Playback: the player going from line to line, a word looked up on the way ------------

private val LINES = listOf("駅まで歩いて行こう", SAMPLE_LINE, "また明日")
/** The study panel's transcript: a line either side of [LINES]. */
private val TRANSCRIPT = listOf("今日も一日疲れたね", "明日は早く起きなきゃ") + LINES + listOf("うん、行こう", "バスはもう来ないよ")
private const val LINE_MS = 1600f
private const val PAUSE_MS = 1100f

/**
 * The player beside its study panel, going from line to line. Halfway through the second, 天気 is
 * looked up: with simple lookup, a card opens in the transcript where its line is; without, the
 * panel has the line and the word's entry in full. The player stops at each line's end or not,
 * pauses for the lookup or not, and copies each line or not. Switching lookups, the full one grows
 * out of the card, or shrinks back into it, as in the player.
 */
@Composable
private fun PlaybackPreview(app: DesktopApp) {
    val settings = app.settings
    val glosses = sampleMeanings(app).values
    val scheme = MaterialTheme.colorScheme
    val autoPause = settings.autoPause
    val pauseOnLookup = settings.pauseOnLookup
    val copyLines = settings.copyLines
    var line by remember { mutableIntStateOf(0) }
    /** How far into the line it's played. */
    var at by remember { mutableFloatStateOf(0f) }
    /** Left of a pause, and whether the next line comes after it (a stop at a line's end). */
    var paused by remember { mutableFloatStateOf(0f) }
    var nextAfter by remember { mutableStateOf(false) }
    /** Left of a lookup, while the player goes on under it. */
    var looking by remember { mutableFloatStateOf(0f) }
    /** Whether the line playing has had its word looked up: its card stays till the next line. */
    var looked by remember { mutableStateOf(false) }
    var copies by remember { mutableIntStateOf(0) }

    LaunchedEffect(autoPause, pauseOnLookup, copyLines) {
        fun next() {
            line = (line + 1) % LINES.size
            looked = false
            if (copyLines) copies++
        }
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val dt = ((now - last) / 1e6f).coerceAtMost(100f)
            last = now
            if (looking > 0) looking -= dt
            if (paused > 0) {
                paused -= dt
                if (paused <= 0 && nextAfter) {
                    nextAfter = false
                    at = 0f
                    next()
                }
            } else {
                val before = at
                at += dt
                if (line == 1 && before < LINE_MS / 2 && at >= LINE_MS / 2) {
                    looked = true
                    if (pauseOnLookup) paused = PAUSE_MS else looking = PAUSE_MS
                }
                if (at >= LINE_MS) {
                    if (autoPause) {
                        at = LINE_MS
                        paused = PAUSE_MS
                        nextAfter = true
                    } else {
                        at = 0f
                        next()
                    }
                }
            }
        }
    }

    val lookedUp = line == 1 && (looking > 0 || (paused > 0 && !nextAfter))
    val stopped = paused > 0
    val badge by animateFloatAsState(if (stopped) 1f else 0f, tween(200), label = "badge")
    val card by animateFloatAsState(if (looked) 1f else 0f, tween(320, easing = FastOutSlowInEasing), label = "card")
    val full by animateFloatAsState(if (settings.simpleLookup) 0f else 1f, tween(420, easing = FastOutSlowInEasing), label = "full")
    // the transcript moves up a line as each comes, and back to the top as the loop starts again
    val scroll by animateFloatAsState(line.toFloat(), tween(380, easing = FastOutSlowInEasing), label = "scroll")
    val toast = remember { Animatable(0f) }
    LaunchedEffect(copies) {
        if (copies == 0) return@LaunchedEffect
        toast.snapTo(0f)
        toast.animateTo(1f, tween(200))
        kotlinx.coroutines.delay(780)
        toast.animateTo(0f, tween(320))
    }
    val time by rememberSceneTime(stopped)

    val said = listOf(
        if (autoPause) tr("It stops at the end of each line") else tr("It plays straight on from line to line"),
        if (pauseOnLookup) tr("pauses while a word's looked up") else tr("keeps playing while a word's looked up"),
        if (copyLines) tr("and copies each line as it comes.") else tr("and leaves the clipboard alone."),
    ).joinToString(", ")
    val lookup = if (settings.simpleLookup) tr("A word opens on a card among the lines around it.")
    else tr("A word opens in full, from every dictionary.")
    @Composable
    fun lineOf(k: Int, lit: Boolean) =
        if (lit && TRANSCRIPT[k] == SAMPLE_LINE) lookedUpLine(scheme.primary) else buildAnnotatedString { append(TRANSCRIPT[k]) }
    PreviewBlock(tr("Playing"), "$said $lookup") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().aspectRatio(1.8f).clip(RoundedCornerShape(12.dp)).background(Color.Black).padding(5.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                // the video, its line along the foot
                Box(Modifier.weight(62f).fillMaxHeight().clip(RoundedCornerShape(7.dp))) {
                    Canvas(Modifier.matchParentSize()) { coverWithScene(time, Offset.Zero, size) }
                    VideoLine(
                        lineOf(2 + line, lookedUp),
                        Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
                        size = 10.sp,
                    )
                    PauseBadge(Modifier.align(Alignment.Center).scale(0.6f + 0.15f * badge).alpha(badge))
                    Text(
                        tr("Copied"),
                        fontSize = 7.sp, lineHeight = 9.sp, fontWeight = FontWeight.SemiBold, color = scheme.background,
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).offset(y = (-3 * (1 - toast.value)).dp)
                            .alpha(toast.value).clip(RoundedCornerShape(6.dp)).background(scheme.primary)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                // the study panel
                BoxWithConstraints(Modifier.weight(38f).fillMaxHeight().clip(RoundedCornerShape(7.dp)).background(scheme.background)) {
                    val w = maxWidth
                    val h = maxHeight
                    val side = 5.dp
                    val rowHeight = 17.dp
                    val cardHeight = h * 0.42f
                    val middle = h * 0.5f
                    val current = 2 + line
                    // the card's height now, from its line's to its whole
                    val open = rowHeight + (cardHeight - rowHeight) * card
                    val cardTop = middle - open / 2
                    val cardShade = scheme.onSurface.copy(alpha = cardShade(scheme.background)).compositeOver(scheme.background)
                    if (full < 1f) {
                        // the transcript, the line playing in the middle; the lines either side part for the card
                        TRANSCRIPT.forEachIndexed { k, text ->
                            val part = when {
                                k < current -> -(open - rowHeight) / 2
                                k > current -> (open - rowHeight) / 2
                                else -> 0.dp
                            }
                            val y = middle - rowHeight / 2 + rowHeight * (k - 2 - scroll) + part
                            Box(
                                Modifier.offset(y = y).fillMaxWidth().height(rowHeight)
                                    .alpha((1f - full) * if (k == current) 1f - card else 0.5f),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text, fontSize = 7.sp, lineHeight = 9.sp, textAlign = TextAlign.Center,
                                    fontWeight = if (k == current) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (k == current) scheme.onSurface else scheme.onSurfaceVariant,
                                    style = TextStyle(localeList = Japanese),
                                )
                            }
                        }
                        // the card, opening from its line
                        if (card > 0f) Box(
                            Modifier.offset(x = side, y = cardTop).size(w - side * 2, open).clip(RoundedCornerShape(7.dp))
                                .graphicsLayer { alpha = (1f - full) * card }.background(cardShade),
                        ) {
                            Column(
                                Modifier.wrapContentSize(Alignment.Center, unbounded = true).requiredSize(w - side * 2, cardHeight)
                                    .padding(horizontal = 7.dp, vertical = 5.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    lineOf(current, true), fontSize = 7.5.sp, lineHeight = 9.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                                    style = TextStyle(localeList = Japanese), modifier = Modifier.fillMaxWidth(),
                                )
                                HorizontalDivider(Modifier.padding(vertical = 2.dp), color = scheme.hairline)
                                Text("てんき", fontSize = 5.sp, lineHeight = 6.sp, color = scheme.onSurfaceVariant, style = TextStyle(localeList = Japanese))
                                Text("天気", fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(localeList = Japanese))
                                Text(glosses.firstOrNull()?.firstOrNull().orEmpty(), fontSize = 7.sp, lineHeight = 9.sp)
                                Spacer(Modifier.weight(1f).heightIn(min = 3.dp))
                                Text(
                                    tr("+  Save word"), fontSize = 5.5.sp, lineHeight = 7.sp, fontWeight = FontWeight.Medium,
                                    modifier = Modifier.clip(RoundedCornerShape(50)).border(0.5.dp, scheme.outlineVariant, RoundedCornerShape(50))
                                        .padding(horizontal = 5.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    // the full lookup, in a frame growing out of the card (or the line) to the whole panel
                    if (full > 0f) {
                        val left = side * (1f - full)
                        val top = cardTop * (1f - full)
                        Box(
                            Modifier.offset(x = left, y = top).size(w - left * 2, open + (h - open) * full)
                                .clip(RoundedCornerShape(7.dp * (1f - full)))
                                .background(lerp(cardShade, scheme.background, full).copy(alpha = (full / 0.2f).coerceAtMost(1f))),
                        ) {
                            Column(
                                Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).requiredSize(w, h).offset(x = -left)
                                    .alpha(((full - 0.2f) / 0.6f).coerceIn(0f, 1f)),
                            ) {
                                Box(Modifier.fillMaxWidth().height(h * 0.2f), contentAlignment = Alignment.Center) {
                                    Text(lineOf(current, looked), fontSize = 8.sp, lineHeight = 10.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(localeList = Japanese))
                                }
                                HorizontalDivider(color = scheme.hairline)
                                Column(Modifier.padding(7.dp).alpha(card), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("天気", fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(localeList = Japanese))
                                        Text("てんき", fontSize = 6.sp, lineHeight = 9.sp, color = scheme.onSurfaceVariant, style = TextStyle(localeList = Japanese))
                                    }
                                    glosses.take(3).forEachIndexed { k, meanings ->
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text("${k + 1}", fontSize = 5.5.sp, lineHeight = 7.sp, color = scheme.primary)
                                            Text(meanings.joinToString("; "), fontSize = 5.5.sp, lineHeight = 7.sp, color = scheme.onSurface.copy(alpha = 0.85f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Track(line, at)
            if (settings.frequencyColours || settings.highlightWithAnki) WordPreview(settings)
        }
    }
}

/** Illustrative ranks and deck membership, so trying colours never needs a connection to Anki. */
@Composable
private fun WordPreview(settings: Settings) {
    val scheme = MaterialTheme.colorScheme
    val line = remember {
        LineWords("霧の向こうに小さな島が見える。", listOf(
            LineWords.Word(0, 1, "霧", emptySet(), 32000.0),
            LineWords.Word(2, 5, "向こう", emptySet(), 8500.0),
            LineWords.Word(6, 9, "小さな", emptySet(), 1700.0),
            LineWords.Word(9, 10, "島", emptySet(), 13000.0),
            LineWords.Word(11, 14, "見える", emptySet(), 500.0),
        ))
    }
    val deck = when {
        !settings.highlightWithAnki || !settings.ankiEnabled || settings.decksToCheck.isEmpty() -> null
        settings.matureOnly -> setOf("見える")
        else -> setOf("向こう", "見える")
    }
    val spans = line.spans(settings.frequencyPalette, settings.frequencyColours, deck,
        scheme.surface.luminance() < 0.5f, scheme.onSurface, 1f)
    TappableText(
        text = line.text, highlight = null, onTap = {}, wordStyles = spans,
        style = TextStyle(localeList = Japanese, fontSize = 20.sp, lineHeight = 28.sp, textAlign = TextAlign.Center, color = scheme.onSurface),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    )
}

@Composable
private fun PauseBadge(modifier: Modifier) {
    Canvas(modifier.size(46.dp)) {
        drawCircle(Color.Black.copy(alpha = 0.5f))
        val u = size.width / 46f
        drawRoundRect(Color.White, Offset(16 * u, 15 * u), Size(5 * u, 16 * u), CornerRadius(2 * u))
        drawRoundRect(Color.White, Offset(25 * u, 15 * u), Size(5 * u, 16 * u), CornerRadius(2 * u))
    }
}

/** The lines along the time, and the player's place among them. */
@Composable
private fun Track(line: Int, at: Float) {
    val scheme = MaterialTheme.colorScheme
    val muted = scheme.onSurfaceVariant.copy(alpha = 0.25f)
    val segment = scheme.primary.copy(alpha = 0.35f)
    val head = scheme.primary
    Canvas(Modifier.fillMaxWidth().height(12.dp)) {
        val u = density
        drawRoundRect(muted, Offset(0f, 5 * u), Size(size.width, 2 * u), CornerRadius(u))
        repeat(LINES.size) { i ->
            drawRoundRect(segment, Offset(size.width * (0.06f + i * 0.32f), 4 * u), Size(size.width * 0.26f, 4 * u), CornerRadius(2 * u))
        }
        val x = size.width * (0.06f + line * 0.32f + (minOf(at, LINE_MS) / LINE_MS) * 0.26f)
        drawCircle(head.copy(alpha = 0.25f), 8 * u, Offset(x, 6 * u))
        drawCircle(head, 5 * u, Offset(x, 6 * u))
    }
}

// ---- Appearance: the player, in its theme --------------------------------------------------

@Composable
private fun AppearancePreview(settings: Settings) {
    val scheme = MaterialTheme.colorScheme
    val rounded = settings.roundedCorners
    val fill by animateFloatAsState(if (settings.videoFill) 1f else 0f, tween(450), label = "fill")
    val frame by animateDpAsState(if (rounded) 6.dp else 0.dp, tween(350), label = "frame")
    val corner by animateDpAsState(if (rounded) 8.dp else 0.dp, tween(350), label = "corner")
    val time by rememberSceneTime(false)
    val caption = listOf(
        if (settings.videoFill) tr("The picture fills its area, its edges cropped") else tr("The whole picture shows, with bars where it's wider"),
        if (rounded) tr("framed with rounded corners.") else tr("edge to edge."),
    ).joinToString(", ")
    PreviewBlock(tr("The player"), caption) {
        Column(
            Modifier.fillMaxWidth().aspectRatio(16 / 10f).clip(RoundedCornerShape(12.dp)).background(Color.Black).padding(frame),
            verticalArrangement = Arrangement.spacedBy(frame),
        ) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(frame)) {
                // the video's area: fitted, the picture's whole width with bars above and below;
                // filling, a little bigger than the area, its edges cut off
                Canvas(Modifier.weight(63f).fillMaxHeight().clip(RoundedCornerShape(corner)).background(Color.Black)) {
                    val insetY = size.height * (0.21f + (-0.02f - 0.21f) * fill)
                    val insetX = size.width * (-0.14f * fill)
                    val picture = Size(size.width - 2 * insetX, size.height - 2 * insetY)
                    clipRect { coverWithScene(time, Offset(insetX, insetY), picture) }
                }
                // the panel, with the line at the size set, drawn at the scale the rest is
                Column(
                    Modifier.weight(37f).fillMaxHeight().clip(RoundedCornerShape(corner)).background(scheme.background)
                        .then(if (rounded) Modifier else Modifier.border(1.dp, scheme.hairline)),
                ) {
                    Box(
                        Modifier.fillMaxWidth().background(scheme.onSurface.copy(alpha = 0.04f)).padding(horizontal = 8.dp, vertical = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        val size = (settings.subtitleSize * 0.34f * 10).toInt() / 10f
                        Text(
                            SAMPLE_LINE, fontSize = size.sp, lineHeight = (size * 1.3f).sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, softWrap = false, style = TextStyle(localeList = Japanese),
                        )
                    }
                    HorizontalDivider(color = scheme.hairline)
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("天気", fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(localeList = Japanese))
                            Text("てんき", fontSize = 9.sp, lineHeight = 14.sp, color = scheme.onSurfaceVariant, style = TextStyle(localeList = Japanese))
                        }
                        listOf(0.86f, 0.55f, 0.86f).forEach { width ->
                            Box(Modifier.fillMaxWidth(width).height(5.dp).clip(RoundedCornerShape(3.dp)).background(scheme.onSurface.copy(alpha = 0.12f)))
                        }
                    }
                }
            }
            // the controls along the foot
            Row(
                Modifier.fillMaxWidth().height(22.dp).padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Canvas(Modifier.size(7.dp, 9.dp)) {
                    drawPath(Path().apply { moveTo(0f, 0f); lineTo(size.width, size.height / 2); lineTo(0f, size.height); close() }, Color.White.copy(alpha = 0.85f))
                }
                val primary = scheme.primary
                Canvas(Modifier.weight(1f).height(3.dp)) {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(Color.White.copy(alpha = 0.25f), cornerRadius = r)
                    drawRoundRect(primary, size = Size(size.width * 0.34f, size.height), cornerRadius = r)
                }
            }
        }
    }
}

// ---- Appearance: the library ---------------------------------------------------------------

/** A made-up show in the library's preview: its name tidied and as its folder came, and how much is watched. */
private class Show(val name: String, val folder: String, val watched: Float)

private val SHOWS = listOf(
    Show("Summer Wind", "[Kaze] Summer Wind (2024) [1080p]", 0.4f),
    Show("Moonlit Road", "Moonlit.Road.S01.1080p.WEB", 1f),
    Show("Evening Line", "[Hoshi] Evening Line [BD 720p]", 0.15f),
    Show("Rainy Season", "Rainy Season (2023) [1080p HEVC]", 0f),
    Show("Sakura Street", "[Kaze] Sakura Street [1080p]", 0.7f),
    Show("Snow Days", "Snow.Days.2022.720p", 0f),
    Show("Neon Town", "[Mori] Neon Town - Complete [1080p]", 1f),
    Show("Forest Walk", "Forest Walk S2 [WEB 1080p]", 0.25f),
)

/**
 * A small library, its header bar over the top: with large pictures (and Continue watching), what
 * you were watching big across the top, ready to resume; without, the page's title and a row of
 * what's partway. Then the shows, named and marked as the settings say.
 */
@Composable
private fun LibraryPreview(settings: Settings) {
    val scheme = MaterialTheme.colorScheme
    val resuming = settings.continueWatching
    val large = settings.largePictures && resuming
    val open by animateFloatAsState(if (large) 1f else 0f, tween(550, easing = FastOutSlowInEasing), label = "picture")
    val time by rememberSceneTime(false)
    val tidy = settings.tidyNames
    val progress = settings.showProgress
    val caption = when {
        large -> tr("What you were watching shows big across the top, ready to resume.")
        resuming -> tr("What you were watching is in a row at the top, under the library's title.")
        else -> tr("The library starts with your shows.")
    }
    PreviewBlock(tr("Library"), caption) {
        BoxWithConstraints(Modifier.fillMaxWidth().aspectRatio(16 / 10f).clip(RoundedCornerShape(12.dp)).background(scheme.background)) {
            val header = 16.dp
            val pictureHeight = maxHeight * 0.5f
            Column(Modifier.fillMaxSize()) {
                // the picture, opening out to its height from under the header
                Box(Modifier.fillMaxWidth().height(header + (pictureHeight - header) * open).clipToBounds()) {
                    Box(Modifier.fillMaxWidth().requiredHeight(pictureHeight).align(Alignment.BottomStart).alpha(open)) {
                        Canvas(Modifier.matchParentSize()) { coverWithScene(time, Offset.Zero, size) }
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.6f))))
                        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.Bottom) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    if (tidy) SHOWS[0].name else "[Kaze] Summer Wind - 04 [1080p]",
                                    fontSize = if (tidy) 13.sp else 9.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, color = Color.White,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                if (tidy) Text(tr("Episode 4"), fontSize = 6.5.sp, lineHeight = 8.sp, color = Color.White.copy(alpha = 0.88f))
                                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    if (progress && settings.videoProgress) {
                                        Box(Modifier.width(40.dp).height(1.5.dp).clip(RoundedCornerShape(1.dp)).background(Color.White.copy(alpha = 0.3f))) {
                                            Box(Modifier.fillMaxHeight().fillMaxWidth(0.62f).background(Color.White))
                                        }
                                    }
                                    Text(tr("12 min left"), fontSize = 5.5.sp, lineHeight = 7.sp, color = Color.White.copy(alpha = 0.88f))
                                }
                            }
                            Row(
                                Modifier.clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.92f)).padding(horizontal = 7.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Canvas(Modifier.size(4.dp)) {
                                    drawPath(Path().apply { moveTo(0f, 0f); lineTo(size.width, size.height / 2); lineTo(0f, size.height); close() }, Color(0xFF1B1A18))
                                }
                                Text(tr("Resume"), fontSize = 6.sp, lineHeight = 8.sp, fontWeight = FontWeight.Medium, color = Color(0xFF1B1A18))
                            }
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    // the page's title, folding away as the picture comes
                    Box(Modifier.fillMaxWidth().height(20.dp * (1f - open)).clipToBounds(), contentAlignment = Alignment.BottomStart) {
                        Text(tr("Your library"), fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.alpha(1f - open))
                    }
                    // without the picture, what's partway is a row of its own
                    if (resuming && !large) {
                        PreviewLabel(tr("Continue watching"))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(Triple(0, 4, 0.62f), Triple(2, 7, 0.3f), Triple(4, 2, 0.8f), Triple(7, 9, 0.45f)).forEach { (k, episode, at) ->
                                ShowCard(
                                    k, time, if (tidy) tr("Episode {0}", episode) else "${SHOWS[k].name} - 0$episode.mkv",
                                    line = at.takeIf { progress && settings.videoProgress }, check = false, Modifier.weight(1f),
                                )
                            }
                        }
                    }
                    PreviewLabel(tr("Shows"))
                    SHOWS.chunked(4).forEachIndexed { row, shows ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            shows.forEachIndexed { i, show ->
                                ShowCard(
                                    row * 4 + i, time, if (tidy) show.name else show.folder,
                                    slices = show.watched.takeIf { progress && settings.folderProgress && it < 1f },
                                    check = progress && settings.progressChecks && show.watched >= 1f,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
            // the header bar, clear over the picture, the page's own colour without it, with the
            // window's buttons as this window has them: the lights, the app's own, or none in full screen
            val lights = LocalTrafficLights.current
            val buttons = LocalWindowFrame.current != null
            Row(
                Modifier.fillMaxWidth().height(header).background(scheme.background.copy(alpha = 1f - open)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (lights) Row(Modifier.padding(start = 6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf(Color(0xFFFF5F57), Color(0xFFFEBC2E), Color(0xFF28C840)).forEach {
                        Box(Modifier.size(5.dp).clip(CircleShape).background(it))
                    }
                }
                Spacer(Modifier.weight(1f))
                if (buttons) MiniWindowButtons(lerp(scheme.onSurfaceVariant, Color.White.copy(alpha = 0.85f), open))
            }
        }
    }
}

/**
 * The app's own window buttons at the scale of a preview's header: Windows 11's flat minimise,
 * maximise and close, the header's height, or GNOME's small round ones a little apart.
 */
@Composable
private fun MiniWindowButtons(glyph: Color) {
    val minimise: DrawScope.() -> Unit = { drawLine(glyph, Offset(0f, size.height * 0.55f), Offset(size.width, size.height * 0.55f), 0.6.dp.toPx()) }
    val maximise: DrawScope.() -> Unit = { drawRect(glyph, style = Stroke(0.6.dp.toPx())) }
    val close: DrawScope.() -> Unit = {
        drawLine(glyph, Offset.Zero, Offset(size.width, size.height), 0.6.dp.toPx())
        drawLine(glyph, Offset(size.width, 0f), Offset(0f, size.height), 0.6.dp.toPx())
    }
    if (isWindows) Row {
        listOf(minimise, maximise, close).forEach { draw ->
            Box(Modifier.size(18.dp, 16.dp), contentAlignment = Alignment.Center) { Canvas(Modifier.size(4.dp), onDraw = draw) }
        }
    } else Row(Modifier.padding(end = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf(minimise, maximise, close).forEach { draw ->
            Box(Modifier.size(10.dp).clip(CircleShape).background(glyph.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(3.2.dp), onDraw = draw)
            }
        }
    }
}

@Composable
private fun PreviewLabel(text: String) =
    Text(text, fontSize = 5.5.sp, lineHeight = 7.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))

/**
 * A show's or a video's picture and name: the first is the summer scene, the rest each a simple
 * picture of its own. Along its foot, a video's [line] or a show's [slices], and a [check] once watched.
 */
@Composable
private fun ShowCard(k: Int, time: Float, name: String, line: Float? = null, check: Boolean, modifier: Modifier = Modifier, slices: Float? = null) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f).clip(RoundedCornerShape(3.dp))) {
            Canvas(Modifier.matchParentSize()) { if (k == 0) coverWithScene(time, Offset.Zero, size) else standIn(k) }
            if (line != null || slices != null) Canvas(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(1.5.dp)) {
                drawRect(Color.White.copy(alpha = 0.3f))
                if (line != null) drawRect(scheme.primary, size = Size(size.width * line, size.height))
                // a slice for each of six episodes, the watched ones lit
                if (slices != null) for (i in 0 until 6) {
                    val w = size.width / 6
                    drawRect(if (i < (slices * 6).roundToInt()) scheme.primary else Color.Black.copy(alpha = 0.3f), Offset(i * w + 0.5f, 0f), Size(w - 1f, size.height))
                }
            }
            if (check) Box(
                Modifier.align(Alignment.TopEnd).padding(2.dp).size(6.dp).clip(CircleShape).background(scheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(3.dp)) {
                    drawPath(
                        Path().apply { moveTo(0f, size.height * 0.55f); lineTo(size.width * 0.4f, size.height * 0.9f); lineTo(size.width, size.height * 0.15f) },
                        scheme.background, style = Stroke(size.width * 0.28f),
                    )
                }
            }
        }
        Text(name, fontSize = 5.5.sp, lineHeight = 7.sp, color = scheme.onSurface.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A show's picture: a night, a sunset, rain, cherry blossom, snow, a city and a forest. */
private fun DrawScope.standIn(k: Int) {
    val w = size.width
    val h = size.height
    fun dot(color: Color, x: Float, y: Float, r: Float) = drawCircle(color, h * r, Offset(w * x, h * y))
    when (k) {
        1 -> { // a moon over dark hills
            drawRect(Brush.verticalGradient(listOf(Color(0xFF0E1B3D), Color(0xFF2E4680))))
            listOf(0.12f to 0.22f, 0.3f to 0.12f, 0.46f to 0.3f, 0.58f to 0.1f, 0.9f to 0.2f).forEach { (x, y) -> dot(Color.White.copy(alpha = 0.8f), x, y, 0.02f) }
            dot(Color(0xFFF4EFD8), 0.74f, 0.32f, 0.14f)
            drawOval(Color(0xFF0A1229), Offset(-w * 0.3f, h * 0.68f), Size(w * 1.1f, h * 0.7f))
            drawOval(Color(0xFF131E40), Offset(w * 0.4f, h * 0.76f), Size(w * 0.9f, h * 0.6f))
        }
        2 -> { // the sun going down into the sea
            drawRect(Brush.verticalGradient(listOf(Color(0xFFF7A65E), Color(0xFFE8637A)), endY = h * 0.62f))
            dot(Color(0xFFFFE0A3), 0.5f, 0.62f, 0.22f)
            drawRect(Color(0xFF4B3A6B), Offset(0f, h * 0.62f), Size(w, h * 0.38f))
            for (i in 0..2) drawRect(Color(0xFFFFC38A).copy(alpha = 0.6f), Offset(w * (0.36f + i * 0.05f), h * (0.7f + i * 0.09f)), Size(w * (0.28f - i * 0.1f), h * 0.025f))
        }
        3 -> { // rain on a grey street
            drawRect(Brush.verticalGradient(listOf(Color(0xFF55657A), Color(0xFF8D9BAA))))
            listOf(0f to 0.45f, 0.22f to 0.3f, 0.5f to 0.5f, 0.68f to 0.25f, 0.86f to 0.4f).forEach { (x, top) ->
                drawRect(Color(0xFF3B4757), Offset(w * x, h * top), Size(w * 0.2f, h))
            }
            for (i in 0 until 16) {
                val x = (i * 0.137f) % 1f
                val y = (i * 0.29f) % 0.8f
                drawLine(Color.White.copy(alpha = 0.45f), Offset(w * x, h * y), Offset(w * (x - 0.04f), h * (y + 0.18f)), strokeWidth = h * 0.012f)
            }
        }
        4 -> { // a cherry tree in blossom
            drawRect(Brush.verticalGradient(listOf(Color(0xFFBFE0F5), Color(0xFFF3E6EE))))
            drawRect(Color(0xFFA7CF8A), Offset(0f, h * 0.82f), Size(w, h * 0.18f))
            drawLine(Color(0xFF6B4A3A), Offset(w * 0.45f, h * 0.85f), Offset(w * 0.47f, h * 0.4f), strokeWidth = w * 0.035f)
            drawLine(Color(0xFF6B4A3A), Offset(w * 0.46f, h * 0.55f), Offset(w * 0.6f, h * 0.38f), strokeWidth = w * 0.02f)
            listOf(0.36f to 0.32f, 0.5f to 0.22f, 0.62f to 0.34f, 0.44f to 0.42f, 0.57f to 0.46f, 0.7f to 0.26f).forEach { (x, y) ->
                dot(Color(0xFFF2A7BF), x, y, 0.16f)
            }
            listOf(0.2f to 0.6f, 0.8f to 0.7f, 0.3f to 0.75f).forEach { (x, y) -> dot(Color(0xFFF2A7BF), x, y, 0.025f) }
        }
        5 -> { // snow on a hill, a tree
            drawRect(Brush.verticalGradient(listOf(Color(0xFF9DB6D3), Color(0xFFDCE6F0))))
            drawOval(Color.White, Offset(-w * 0.2f, h * 0.62f), Size(w * 1.4f, h * 0.8f))
            val tree = Path().apply { moveTo(w * 0.68f, h * 0.3f); lineTo(w * 0.78f, h * 0.68f); lineTo(w * 0.58f, h * 0.68f); close() }
            drawPath(tree, Color(0xFF2F5A4A))
            for (i in 0 until 14) dot(Color.White, (i * 0.173f) % 1f, (i * 0.31f) % 0.7f, 0.022f)
        }
        6 -> { // a city at night, its windows lit
            drawRect(Brush.verticalGradient(listOf(Color(0xFF1C1033), Color(0xFF4A2357))))
            listOf(Triple(0.02f, 0.4f, 0.2f), Triple(0.25f, 0.22f, 0.18f), Triple(0.46f, 0.5f, 0.16f), Triple(0.65f, 0.3f, 0.15f), Triple(0.83f, 0.45f, 0.17f)).forEach { (x, top, width) ->
                drawRect(Color(0xFF120A22), Offset(w * x, h * top), Size(w * width, h))
                for (r in 0 until 6) for (c in 0 until 2) if ((r + c + (x * 10).toInt()) % 3 != 0) {
                    drawRect(Color(0xFFFFD27A).copy(alpha = 0.8f), Offset(w * (x + 0.035f + c * 0.07f), h * (top + 0.07f + r * 0.1f)), Size(w * 0.03f, h * 0.04f))
                }
            }
            drawRect(Color(0xFFFF5FA2), Offset(w * 0.27f, h * 0.27f), Size(w * 0.14f, h * 0.025f))
        }
        else -> { // pines, row behind row
            drawRect(Brush.verticalGradient(listOf(Color(0xFFCFE3C8), Color(0xFF8DBB83))))
            listOf(Color(0xFF5E9460) to 0.55f, Color(0xFF3D6F46) to 0.7f, Color(0xFF24502F) to 0.86f).forEachIndexed { row, (color, foot) ->
                for (i in -1..6) {
                    val x = w * (i * 0.18f + row * 0.07f)
                    drawPath(Path().apply { moveTo(x, h * (foot - 0.42f)); lineTo(x + w * 0.1f, h * foot); lineTo(x - w * 0.1f, h * foot); close() }, color)
                }
                drawRect(color, Offset(0f, h * foot), Size(w, h))
            }
        }
    }
}

// ---- Keyboard: the player's keys -----------------------------------------------------------

private val ROWS = listOf(
    listOf("Escape", "Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"),
    listOf("A", "S", "D", "F", "G", "H", "J", "K", "L", ";"),
    listOf("Z", "X", "C", "V", "B", "N", "M", ",", ".", "/"),
)

/** What a key does: the row it's on in the pane, and how that row writes the key. */
private class Job(val title: String, val cap: String, val withModifier: Boolean)

@Composable
private fun KeyboardPreview(settings: Settings, facts: PaneFacts) {
    val map = settings.keyMap
    // what each key does, by its name as a key map writes it
    val does = remember(map) {
        val jobs = linkedMapOf<String, MutableList<Job>>()
        for (action in PlayerAction.entries) {
            for (binding in map.keysFor(action)) {
                val plain = !(binding.shift || binding.ctrl || binding.alt || binding.meta)
                jobs.getOrPut(binding.name.substringAfterLast('+')) { mutableListOf() }.add(Job(action.label, binding.label, !plain))
            }
        }
        FIXED_KEYS.firstOrNull { it.caps == listOf("Esc") }?.let { jobs.getOrPut("Escape") { mutableListOf() }.add(Job(it.action, "Esc", false)) }
        jobs as Map<String, List<Job>>
    }
    var pointedKey by remember { mutableStateOf<String?>(null) }
    val pointedRow = facts.pointedRow
    // a key pointed at lights the rows it does in the pane; a row pointed at, its keys here
    LaunchedEffect(pointedKey, does) {
        facts.litRows = pointedKey?.let { key -> does[key].orEmpty().map { it.title }.toSet() } ?: emptySet()
    }
    DisposableEffect(Unit) { onDispose { facts.litRows = emptySet() } }
    val lit: Set<String> = when {
        pointedKey != null -> setOf(pointedKey!!)
        pointedRow != null -> does.filterValues { jobs -> jobs.any { it.title == pointedRow } }.keys
        else -> emptySet()
    }
    val caption = when {
        pointedKey != null -> does[pointedKey]?.joinToString(" · ") { "${it.cap}: ${it.title}" } ?: tr("{0} isn't used", capLabel(pointedKey!!))
        pointedRow != null -> {
            val caps = does.values.flatten().filter { it.title == pointedRow }.map { it.cap }
            val fixed = FIXED_KEYS.firstOrNull { it.action == pointedRow }
            when {
                caps.isNotEmpty() -> "${caps.joinToString(tr(" or "))}: $pointedRow"
                fixed != null && fixed.caps.isNotEmpty() -> "${fixed.caps.joinToString(if (isMac) "" else "+")}: $pointedRow"
                fixed != null -> listOfNotNull(pointedRow, fixed.note).joinToString(": ")
                else -> tr("{0}: no key yet", pointedRow)
            }
        }
        else -> tr("Keys lit do something in the player. Point at one, or at a row, to see which.")
    }

    Column {
        SectionLabel(tr("The keys"), Modifier.padding(start = 2.dp, bottom = 10.dp))
        BoxWithConstraints(
            Modifier.fillMaxWidth().heightIn(min = 240.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.card)
                .padding(horizontal = 14.dp, vertical = 32.dp),
            contentAlignment = Alignment.Center,
        ) {
            // the keys shrink to fit the panel, at most 26 dp: eleven keys and ten gaps across the top row
            val k = minOf(26.dp, maxWidth / 12.95f)
            val gap = k / 5.2f
            fun hover(key: String, on: Boolean) {
                if (on) pointedKey = key else if (pointedKey == key) pointedKey = null
            }
            Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                ROWS.forEachIndexed { i, row ->
                    Row(Modifier.padding(start = k * (listOf(0f, 0.54f, 1.08f)[i])), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        row.forEach { key -> BoardKey(key, k, k, does[key], key in lit) { hover(key, it) } }
                    }
                }
                Row(
                    Modifier.width(k * 11 + gap * 10).padding(start = k * 2.15f, end = k * 0.4f),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    BoardKey("Space", k * 5.8f, k, does["Space"], "Space" in lit) { hover("Space", it) }
                    Spacer(Modifier.weight(1f))
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        BoardKey("Up", k, k, does["Up"], "Up" in lit) { hover("Up", it) }
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            listOf("Left", "Down", "Right").forEach { key -> BoardKey(key, k, k, does[key], key in lit) { hover(key, it) } }
                        }
                    }
                }
            }
        }
        Text(
            caption,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            minLines = 2,
            modifier = Modifier.padding(start = 2.dp, end = 2.dp, top = 12.dp),
        )
    }
}

/** A key's name as its cap shows it. */
private fun capLabel(key: String) = when (key) {
    "Escape" -> "esc"
    "Space" -> ""
    "Left" -> "←"
    "Right" -> "→"
    "Up" -> "↑"
    "Down" -> "↓"
    else -> key
}

/** One key of the board: tinted if it does something, a dot if only with a modifier, lit if pointed at. */
@Composable
private fun BoardKey(key: String, width: Dp, k: Dp, jobs: List<Job>?, lit: Boolean, onHover: (Boolean) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(hovered) { onHover(hovered) }
    val bound = jobs != null
    val text by animateColorAsState(
        when {
            lit -> scheme.background
            bound -> scheme.primary
            else -> scheme.onSurfaceVariant.copy(alpha = 0.7f)
        },
        tween(150), label = "text",
    )
    val fill by animateColorAsState(
        when {
            lit -> scheme.primary
            bound -> scheme.primary.copy(alpha = 0.14f).compositeOn(scheme.card)
            else -> scheme.control
        },
        tween(150), label = "fill",
    )
    val edge = when {
        lit -> scheme.primary
        bound -> scheme.primary.copy(alpha = 0.35f)
        else -> scheme.controlLine
    }
    val lift by animateDpAsState(if (lit) (-1).dp else 0.dp, tween(150), label = "lift")
    val fontSize = with(LocalDensity.current) { (k * 0.42f).toSp() }
    Box(
        Modifier.offset(y = lift).size(width, k).clip(RoundedCornerShape(6.dp)).background(fill)
            .border(1.dp, edge, RoundedCornerShape(6.dp)).hoverable(interaction),
        contentAlignment = Alignment.Center,
    ) {
        Text(capLabel(key), fontSize = fontSize, lineHeight = fontSize, fontWeight = FontWeight.Medium, color = text, maxLines = 1)
        if (jobs != null && jobs.all { it.withModifier }) {
            Box(Modifier.align(Alignment.TopEnd).padding(3.dp).size(4.dp).clip(CircleShape).background(text.copy(alpha = 0.7f)))
        }
    }
}

private fun Color.compositeOn(background: Color): Color = Color(
    red = red * alpha + background.red * (1 - alpha),
    green = green * alpha + background.green * (1 - alpha),
    blue = blue * alpha + background.blue * (1 - alpha),
)
