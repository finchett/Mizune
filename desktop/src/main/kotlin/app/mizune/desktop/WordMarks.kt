package app.mizune.desktop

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import kotlinx.coroutines.delay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mizune.dictionary.TermEntry
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** What a mark on a word says: a common word, one usually written in kana, or how the meaning shown is used. */
internal enum class MarkKind { Common, Kana, Polite, Casual, Rude, Old, Dialect }

/** A mark on a word, and what it means, as the hint under the pointer says it. */
internal data class WordMark(val kind: MarkKind, val says: String)

/**
 * Whether a dictionary marks [entry] as a common word, as written and read: JMdict's ⭐ (P in older
 * builds), from its lists of the words most used in newspapers and elsewhere.
 */
internal fun isCommon(entry: TermEntry) =
    entry.definitions.any { definition -> definition.termTags.split(' ').any { it in COMMON_TAGS } }

private val COMMON_TAGS = setOf("⭐", "★", "P")

/** The marks for [plain]: on the word itself, then on the meaning shown, in [MarkKind]'s order. */
internal fun marksOf(plain: PlainEntry): List<WordMark> {
    val entry = plain.entry
    val marks = mutableListOf<WordMark>()
    if (isCommon(entry)) marks += WordMark(MarkKind.Common, "Common word")
    if ("uk" in plain.tags && entry.reading.isNotEmpty() && entry.reading != entry.expression) {
        marks += WordMark(MarkKind.Kana, "Usually in kana")
    }
    for ((kind, said) in SENSE_TAGS) {
        // "Colloquial, slang"
        val names = plain.tags.mapNotNull { said[it] }.distinct()
        if (names.isNotEmpty()) marks += WordMark(kind, names.first() + names.drop(1).joinToString("") { ", " + it.lowercase() })
    }
    return marks
}

private val SENSE_TAGS = listOf(
    MarkKind.Polite to mapOf("hon" to "Honorific", "hum" to "Humble", "pol" to "Polite", "form" to "Formal"),
    MarkKind.Casual to mapOf("col" to "Colloquial", "fam" to "Familiar", "sl" to "Slang"),
    MarkKind.Rude to mapOf("vulg" to "Vulgar", "derog" to "Derogatory"),
    MarkKind.Old to mapOf("arch" to "Archaic", "dated" to "Dated", "obs" to "Obsolete", "rare" to "Rare"),
    MarkKind.Dialect to mapOf(
        "ksb" to "Kansai", "osb" to "Osaka", "kyb" to "Kyoto", "ktb" to "Kantou", "thb" to "Touhoku",
        "tsug" to "Tsugaru", "hob" to "Hokkaido", "nab" to "Nagano", "tsb" to "Tosa", "kyu" to "Kyuushuu",
        "rkb" to "Ryuukyuu", "bra" to "Brazilian",
    ).mapValues { (_, place) -> "$place dialect" },
)

/**
 * [marks] in a row, each with a faint rounded shade behind it under the pointer (drawn past its
 * edges, so it takes no room). Shortly after, what the one under the pointer means shows in a hint
 * just to the row's left, in the room the reading leaves, fading and sliding in from the marks;
 * going from one mark to the next, only its words change.
 */
@Composable
internal fun WordMarks(marks: List<WordMark>, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    var pointedAt by remember { mutableStateOf<WordMark?>(null) }
    var says by remember { mutableStateOf("") }
    val shown = remember { MutableTransitionState(false) }
    LaunchedEffect(pointedAt) {
        val mark = pointedAt
        if (mark != null) {
            if (!shown.targetState) delay(MARK_HINT_DELAY_MS)
            says = mark.says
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
            for (mark in marks) Shaded(onPointer = { on -> if (on) pointedAt = mark else if (pointedAt == mark) pointedAt = null }) {
                MarkIcon(mark.kind, Modifier.size(MARK_SIZE))
            }
        }
        // placed again for each mark's words, so a shorter hint still ends by the marks
        if (shown.currentState || shown.targetState) key(says) { Popup(popupPositionProvider = leftOfRow) {
            AnimatedVisibility(
                shown,
                enter = fadeIn(tween(MARK_FADE_MS)) + slideInHorizontally(tween(MARK_FADE_MS)) { it / 6 },
                exit = fadeOut(tween(MARK_FADE_MS)),
            ) {
                Surface(shape = RoundedCornerShape(6.dp), color = scheme.inverseSurface, shadowElevation = 4.dp) {
                    Text(
                        says,
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.inverseOnSurface,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    )
                }
            }
        } }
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

/** [kind]'s icon: the common star in the theme's colour, rude words' in the error colour, the rest quiet. */
@Composable
internal fun MarkIcon(kind: MarkKind, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val color = when (kind) {
        MarkKind.Common -> scheme.primary
        MarkKind.Rude -> scheme.error
        else -> scheme.onSurfaceVariant
    }
    if (kind == MarkKind.Kana) {
        Box(modifier.border(1.5.dp, color, RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
            Text("あ", color = color, fontSize = 10.sp, lineHeight = 10.sp, fontWeight = FontWeight.SemiBold)
        }
        return
    }
    Canvas(modifier) {
        val line = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (kind) {
            MarkKind.Common -> drawPath(star(), color)
            MarkKind.Polite -> bowTie(color)
            MarkKind.Casual -> drawPath(bubble(), color, style = line)
            MarkKind.Rude -> warning(color, line)
            MarkKind.Old -> hourglass(color, line)
            MarkKind.Dialect -> pin(color, line)
            MarkKind.Kana -> Unit
        }
    }
}

private fun DrawScope.star(): Path {
    val outer = size.minDimension / 2
    val inner = outer * 0.45f
    return Path().apply {
        for (k in 0 until 10) {
            val r = if (k % 2 == 0) outer else inner
            val angle = -PI / 2 + k * PI / 5
            val x = center.x + r * cos(angle).toFloat()
            val y = center.y + r * sin(angle).toFloat() + outer * 0.1f
            if (k == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
}

private fun DrawScope.bowTie(color: Color) {
    val w = size.width
    val h = size.height
    val wings = Path().apply {
        moveTo(w * 0.04f, h * 0.22f); lineTo(w * 0.5f, h * 0.5f); lineTo(w * 0.04f, h * 0.78f); close()
        moveTo(w * 0.96f, h * 0.22f); lineTo(w * 0.5f, h * 0.5f); lineTo(w * 0.96f, h * 0.78f); close()
    }
    drawPath(wings, color)
    drawRoundRect(color, Offset(w * 0.38f, h * 0.36f), androidx.compose.ui.geometry.Size(w * 0.24f, h * 0.28f), CornerRadius(w * 0.06f))
}

private fun DrawScope.bubble(): Path {
    val w = size.width
    val h = size.height
    return Path().apply {
        addRoundRect(RoundRect(w * 0.08f, h * 0.12f, w * 0.92f, h * 0.7f, CornerRadius(w * 0.2f)))
        moveTo(w * 0.28f, h * 0.7f); lineTo(w * 0.22f, h * 0.9f); lineTo(w * 0.46f, h * 0.7f)
    }
}

private fun DrawScope.warning(color: Color, line: Stroke) {
    val w = size.width
    val h = size.height
    drawPath(Path().apply { moveTo(w * 0.5f, h * 0.1f); lineTo(w * 0.94f, h * 0.88f); lineTo(w * 0.06f, h * 0.88f); close() }, color, style = line)
    drawLine(color, Offset(w * 0.5f, h * 0.4f), Offset(w * 0.5f, h * 0.6f), line.width, StrokeCap.Round)
    drawCircle(color, line.width * 0.6f, Offset(w * 0.5f, h * 0.74f))
}

/** Two glass bulbs meeting at the waist, the sand run down into the lower one. */
private fun DrawScope.hourglass(color: Color, line: Stroke) {
    val w = size.width
    val h = size.height
    drawPath(
        Path().apply {
            moveTo(w * 0.22f, h * 0.08f); lineTo(w * 0.78f, h * 0.08f)
            cubicTo(w * 0.78f, h * 0.34f, w * 0.56f, h * 0.42f, w * 0.56f, h * 0.5f)
            cubicTo(w * 0.56f, h * 0.58f, w * 0.78f, h * 0.66f, w * 0.78f, h * 0.92f)
            lineTo(w * 0.22f, h * 0.92f)
            cubicTo(w * 0.22f, h * 0.66f, w * 0.44f, h * 0.58f, w * 0.44f, h * 0.5f)
            cubicTo(w * 0.44f, h * 0.42f, w * 0.22f, h * 0.34f, w * 0.22f, h * 0.08f)
            close()
        },
        color, style = line,
    )
    drawPath(Path().apply { moveTo(w * 0.5f, h * 0.66f); lineTo(w * 0.72f, h * 0.9f); lineTo(w * 0.28f, h * 0.9f); close() }, color)
}

private fun DrawScope.pin(color: Color, line: Stroke) {
    val w = size.width
    val h = size.height
    val r = w * 0.3f
    val c = Offset(w * 0.5f, h * 0.38f)
    drawPath(
        Path().apply {
            moveTo(w * 0.5f, h * 0.92f)
            lineTo(c.x - r * 0.87f, c.y + r * 0.5f)
            arcTo(androidx.compose.ui.geometry.Rect(c, r), 150f, 240f, false)
            close()
        },
        color, style = line,
    )
    drawCircle(color, w * 0.09f, c)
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
