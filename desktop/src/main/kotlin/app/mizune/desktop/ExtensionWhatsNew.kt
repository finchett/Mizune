package app.mizune.desktop

import app.mizune.ui.tr
import app.mizune.ui.Scrollbar
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.mizune.ui.ReleaseNotesText
import app.mizune.ui.drawSummerScene
import app.mizune.ui.rememberSceneTime
import app.mizune.update.Updates
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The version the browser extension came with; anyone updating from before it hears about it. */
const val EXTENSION_SINCE = "1.4.0"

/** Whether What's new should open on the extension: for someone from before it, whose browser hasn't found the app. */
fun introducesExtension(notesSeen: String?, connected: Boolean): Boolean =
    !connected && (notesSeen == null || Updates.isNewer(EXTENSION_SINCE, notesSeen))

/**
 * What's new, opening on the browser extension: a browser playing the summer scene, a word looked
 * up and kept as a card, and the two stores under it. The version's other notes are a click away.
 */
@Composable
fun ExtensionWhatsNew(version: String, notes: String, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    var others by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onClose) {
        Column(Modifier.width(600.dp).clip(RoundedCornerShape(18.dp)).background(scheme.surface)) {
            BrowserHero(Modifier.fillMaxWidth().height(326.dp))
            AnimatedContent(
                targetState = others,
                transitionSpec = {
                    (fadeIn(tween(220, delayMillis = 80)) togetherWith fadeOut(tween(120)))
                        .using(SizeTransform { _, _ -> tween(260) })
                },
                label = "whats-new",
            ) { showingOthers ->
                if (showingOthers) OtherNotes(version, notes) else Feature(version)
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (notes.isNotBlank()) {
                    TextAction(
                        if (others) tr("‹  Back") else tr("What else is new  ›"),
                        onClick = { others = !others },
                        color = scheme.primary,
                    )
                }
                Spacer(Modifier.weight(1f))
                Button(onClick = onClose, shape = RoundedCornerShape(8.dp), elevation = null) {
                    Text(tr("Let's go"), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** The extension, centred under the picture, with a button for each store. */
@Composable
private fun Feature(version: String) {
    val scheme = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(start = 48.dp, end = 48.dp, top = 30.dp, bottom = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(tr("NEW IN {0}", version), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, color = scheme.primary)
        Spacer(Modifier.height(8.dp))
        Text(
            tr("Mizune in your browser"),
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            color = scheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        Text(
            tr("Look words up and make Anki cards on Netflix and YouTube, with this app's dictionaries, Anki settings and keys."),
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
            color = scheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        val firefoxInReview = rememberFirefoxInReview()
        // the two stores alike: neither browser comes first
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StoreButton(tr("Add to Chrome"), BrowserHost.CHROME_STORE)
            if (firefoxInReview) InReview("Firefox") else StoreButton(tr("Add to Firefox"), BrowserHost.FIREFOX_STORE)
        }
        Spacer(Modifier.height(12.dp))
        Text(
            if (firefoxInReview) tr("Also works in Edge, Brave and Arc. Firefox is waiting for Mozilla's review.")
            else tr("Also works in Edge, Brave, Arc, Zen and LibreWolf."),
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant.copy(alpha = 0.8f),
            textAlign = TextAlign.Center,
        )
    }
}

/** The version's other notes, in the feature's place. */
@Composable
private fun OtherNotes(version: String, notes: String) {
    val scheme = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxWidth().heightIn(max = 300.dp)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(scroll)
                .padding(start = 32.dp, end = 32.dp, top = 26.dp, bottom = 18.dp),
        ) {
            Text(tr("ALSO NEW IN {0}", version), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, color = scheme.primary)
            Spacer(Modifier.height(8.dp))
            ReleaseNotesText(notes)
        }
        Scrollbar(scroll)
    }
}

@Composable
private fun StoreButton(text: String, store: String) {
    val scheme = MaterialTheme.colorScheme
    Button(
        onClick = { openInBrowser(store) },
        modifier = Modifier.width(170.dp).height(42.dp),
        shape = RoundedCornerShape(8.dp),
        elevation = null,
        colors = ButtonDefaults.buttonColors(containerColor = scheme.primary.copy(alpha = 0.13f), contentColor = scheme.primary),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

/** A store that hasn't the add-on yet: a button's size, drawn dashed, with nothing to press. */
@Composable
private fun InReview(name: String) {
    val scheme = MaterialTheme.colorScheme
    val line = scheme.onSurfaceVariant.copy(alpha = 0.45f)
    Row(
        Modifier.width(170.dp).height(42.dp).drawBehind {
            val stroke = 1.dp.toPx()
            drawRoundRect(
                line,
                topLeft = Offset(stroke / 2, stroke / 2),
                size = size.copy(width = size.width - stroke, height = size.height - stroke),
                cornerRadius = CornerRadius(8.dp.toPx()),
                style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))),
            )
        },
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(tr("In review"), fontSize = 11.sp, color = scheme.onSurfaceVariant.copy(alpha = 0.8f))
    }
}

/**
 * Whether Firefox shows as in review, as the website has it until Firefox Add-ons lists the
 * add-on: so it does until Mozilla's been asked, and stops if it can't be.
 */
@Composable
internal fun rememberFirefoxInReview(): Boolean {
    val inReview by produceState(initialValue = true) { value = withContext(Dispatchers.IO) { BrowserHost.firefoxInReview() } }
    return inReview
}

private val LineShadow = Shadow(Color.Black.copy(alpha = 0.8f), Offset(0f, 1f), 3f)

/** 0 to 1 between [from] and [to] of the loop, eased. */
private fun part(t: Float, from: Float, to: Float) = FastOutSlowInEasing.transform(((t - from) / (to - from)).coerceIn(0f, 1f))

/** Up from [from] to [peak], held, down from [fall] to [to]. */
private fun swell(t: Float, from: Float, peak: Float, fall: Float, to: Float) = part(t, from, peak) * (1 - part(t, fall, to))

/**
 * A browser window on a soft wash of the theme, playing the summer scene. Over eight seconds the
 * pointer comes to 天気, it lights up and its entry opens, A is pressed, and the card's made.
 */
@Composable
private fun BrowserHero(modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val time by rememberSceneTime(paused = false)
    val t = (time % 8f) / 8f
    val density = LocalDensity.current
    // where the entry's + is in the video, for the pointer to go to
    var videoAt by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var plus by remember { mutableStateOf<Offset?>(null) }
    // the sky's blue, from the scene, washing into the theme's own colour
    val wash = Brush.linearGradient(
        listOf(Color(0xFF8EC5F5).copy(alpha = 0.55f), scheme.primaryContainer, scheme.primary.copy(alpha = 0.45f)),
        start = Offset.Zero,
        end = Offset.Infinite,
    )
    Box(modifier.background(scheme.surface).background(wash), contentAlignment = Alignment.Center) {
        Column(
            Modifier.width(448.dp)
                .shadow(18.dp, RoundedCornerShape(12.dp), ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.3f))
                .clip(RoundedCornerShape(12.dp)).background(scheme.surface),
        ) {
            BrowserBar()
            BoxWithConstraints(
                Modifier.fillMaxWidth().aspectRatio(16 / 9f).background(Color(0xFF2B7DE0))
                    .onGloballyPositioned { videoAt = it },
            ) {
                // the scene a little larger and to the left, so the girl stands clear of the entry
                Canvas(Modifier.matchParentSize()) {
                    val shift = 30.dp.toPx()
                    val w = size.width + shift
                    clipRect { drawSummerScene(time, -shift, (size.height - w * 3 / 4) / 2, w) }
                }
                val lit = part(t, 0.16f, 0.2f) * (1 - part(t, 0.9f, 0.96f))
                // lit as the app lights a looked-up word: warmer, on a pale band
                val line = buildAnnotatedString {
                    append("今日はいい")
                    withStyle(SpanStyle(background = Color.White.copy(alpha = 0.3f * lit), color = lerp(Color.White, Color(0xFFFFE27A), lit))) { append("天気") }
                    append("ですね")
                }
                Text(
                    line,
                    style = TextStyle(
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        shadow = LineShadow,
                        localeList = Japanese,
                    ),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = maxHeight * 0.1f).fillMaxWidth(),
                )
                // the entry, over the line, as the extension draws it: the reading over the word, a round + beside it
                val entry = swell(t, 0.2f, 0.27f, 0.88f, 0.95f)
                // clicked half way through: the + fills and turns to −, as the card goes in
                val added = t in 0.5f..0.95f
                val hovering = t in 0.44f..0.95f
                val pressing = swell(t, 0.47f, 0.49f, 0.5f, 0.52f)
                Row(
                    // opening from the word rightwards, as it would at a word this far along the line
                    Modifier.align(Alignment.BottomStart).padding(start = maxWidth * 0.55f, bottom = maxHeight * 0.1f + 32.dp)
                        .offset(y = (6 * (1 - entry)).dp).alpha(entry)
                        .shadow(10.dp, RoundedCornerShape(10.dp)).clip(RoundedCornerShape(10.dp))
                        .background(scheme.surface).padding(start = 14.dp, end = 10.dp, top = 9.dp, bottom = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Column {
                        Text("てんき", style = TextStyle(fontSize = 10.sp, color = scheme.onSurfaceVariant, localeList = Japanese))
                        Text("天気", style = TextStyle(fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = scheme.onSurface, localeList = Japanese))
                        Spacer(Modifier.height(3.dp))
                        Text(tr("weather; the elements"), style = MaterialTheme.typography.bodySmall, color = scheme.onSurface)
                    }
                    val mark = when {
                        added -> scheme.onPrimary
                        hovering -> scheme.primary
                        else -> scheme.onSurfaceVariant
                    }
                    Canvas(
                        Modifier.padding(top = 6.dp).scale(1 - 0.12f * pressing).size(22.dp).clip(CircleShape)
                            .background(
                                when {
                                    added -> scheme.primary
                                    hovering -> scheme.primary.copy(alpha = 0.26f)
                                    else -> scheme.onSurface.copy(alpha = 0.08f)
                                },
                            )
                            .onGloballyPositioned { plus = videoAt?.localPositionOf(it, Offset(it.size.width / 2f, it.size.height / 2f)) },
                    ) {
                        val stroke = 1.6.dp.toPx()
                        val half = 5.dp.toPx()
                        val c = center
                        drawLine(mark, Offset(c.x - half, c.y), Offset(c.x + half, c.y), stroke, StrokeCap.Round)
                        if (!added) drawLine(mark, Offset(c.x, c.y - half), Offset(c.x, c.y + half), stroke, StrokeCap.Round)
                    }
                }
                // what the card did, at the top of the video, as the extension says it
                val said = swell(t, 0.53f, 0.58f, 0.84f, 0.9f)
                Text(
                    tr("Added 天気 to Anki"),
                    style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Color.White, localeList = Japanese),
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 14.dp).alpha(said)
                        .clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.72f))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                )
                // the pointer: in from the right to the word (its tip just under it, so it stays in
                // sight), over to the + to click it, and away
                val word = Offset(maxWidth.value * 0.555f, maxHeight.value * 0.905f)
                val button = plus?.let { with(density) { Offset(it.x.toDp().value - 2f, it.y.toDp().value - 1f) } } ?: word
                val away = Offset(maxWidth.value * 0.9f, maxHeight.value * 0.55f)
                val at = when {
                    t < 0.3f -> away + (word - away) * part(t, 0.02f, 0.15f)
                    t < 0.9f -> word + (button - word) * part(t, 0.34f, 0.46f)
                    else -> button + (away - button) * part(t, 0.9f, 1f)
                }
                Pointer(Modifier.offset(at.x.dp, at.y.dp))
            }
        }
    }
}

/** The browser's bar: its window buttons, an address, and Mizune's button lit among the extensions. */
@Composable
private fun BrowserBar() {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().background(scheme.surfaceVariant).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf(Color(0xFFFF5F57), Color(0xFFFEBC2E), Color(0xFF28C840)).forEach {
                Box(Modifier.size(8.dp).clip(CircleShape).background(it))
            }
        }
        Box(
            Modifier.weight(1f).height(18.dp).clip(RoundedCornerShape(50)).background(scheme.surface),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                tr("Episode 4 · 夏の日"),
                style = TextStyle(fontSize = 9.sp, color = scheme.onSurfaceVariant, localeList = Japanese),
                modifier = Modifier.padding(start = 10.dp),
            )
        }
        Box(Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(scheme.primary.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            AppIcon(22.dp)
        }
    }
}

/** An arrow pointer, its tip at the top-left of [modifier]. */
@Composable
private fun Pointer(modifier: Modifier) {
    Canvas(modifier.size(14.dp, 20.dp)) {
        val u = size.width / 14f
        val arrow = Path().apply {
            moveTo(0f, 0f)
            lineTo(0f, 16f * u)
            lineTo(4f * u, 12.4f * u)
            lineTo(6.8f * u, 18.6f * u)
            lineTo(9.4f * u, 17.4f * u)
            lineTo(6.7f * u, 11.4f * u)
            lineTo(11.6f * u, 11.4f * u)
            close()
        }
        drawPath(arrow, Color.Black)
        drawPath(arrow, Color.White, style = Stroke(1.2f * u))
    }
}

private fun lerp(a: Color, b: Color, f: Float) = androidx.compose.ui.graphics.lerp(a, b, f.coerceIn(0f, 1f))
