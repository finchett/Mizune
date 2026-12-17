package app.mizune.ui

import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mizune.dictionary.MarkKind
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

import app.mizune.dictionary.LineWords
import app.mizune.dictionary.DictionaryLookup

@Composable
internal fun FrequencyIcon(band: Int, colour: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(MARK_SIZE)) {
        val shape = star()
        when (band) {
            0, 1 -> drawPath(shape, colour)
            2 -> clipRect(right = center.x) { drawPath(shape, colour) }
        }
        val stroke = 1.1.dp.toPx()
        drawPath(shape, colour, style = Stroke(stroke, join = StrokeJoin.Round))
        if (band == 0) {
            // Short rays in the gaps between the five points.
            for (k in 0 until 5) {
                val angle = PI / 2 + k * 2 * PI / 5
                val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
                val end = center + direction * (size.minDimension / 2 - stroke / 2)
                drawLine(colour, end - direction * 1.25.dp.toPx(), end, stroke, StrokeCap.Round)
            }
        }
    }
}

@Composable
internal fun DeckIcon(hint: String) {
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.size(MARK_SIZE).semantics { contentDescription = hint }) {
        val stroke = Stroke(1.35.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val unit = size.minDimension / 16f
        drawRoundRect(ink, Offset(unit, 5f * unit), Size(11f * unit, 8f * unit), CornerRadius(1.5f * unit), style = stroke)
        val back = Path().apply {
            moveTo(4f * unit, 2f * unit)
            lineTo(13.5f * unit, 2f * unit)
            quadraticTo(15f * unit, 2f * unit, 15f * unit, 3.5f * unit)
            lineTo(15f * unit, 10f * unit)
        }
        drawPath(back, ink, style = stroke)
    }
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
    // Leave room for rays on the most common words without changing the star between bands.
    val outer = size.minDimension / 2 * 0.81f
    val inner = outer * 0.57f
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

private val MARK_SIZE = 16.dp

internal data class FrequencyPalette(
    val thresholds: List<Int> = defaults,
    val overrides: List<Int?> = List(4) { null },
) {
    fun band(rank: Double) = thresholds.count { rank > it }

    fun colour(index: Int, dark: Boolean, plain: Color): Color {
        val presets = if (dark) darkColours else lightColours
        val rgb = overrides[index] ?: when (index) {
            2 -> presets[1] // soft blue
            3 -> presets[0] // lavender
            else -> return plain
        }
        return Color(rgb or 0xFF000000.toInt())
    }

    companion object {
        val defaults = listOf(2000, 10000, 30000)
        val choices = listOf(listOf(1000, 2000, 3000, 4000), listOf(5000, 10000, 15000, 20000), listOf(25000, 30000, 35000, 50000, 75000))
        val darkColours = listOf(0xDEB9F8, 0xA0D7F6, 0x91D8BC)
        val lightColours = listOf(0x793BA0, 0x126696, 0x18664E)
    }
}

internal fun LineWords.preferred(deck: Set<String>?, frequency: Boolean): LineWords.Word? {
    // A missing rank tells us nothing about rarity. Prefer a ranked word to an unranked one.
    return words.filter { it.study }.maxWithOrNull(
        compareBy<LineWords.Word> { deck != null && it.expression !in deck }
            .thenBy { if (frequency) -(it.rank ?: Double.MAX_VALUE) else 0.0 }
            .thenBy { DictionaryLookup.isKanji(text[it.start]) },
    )
}

internal fun LineWords.spans(
    palette: FrequencyPalette,
    colours: Boolean,
    deck: Set<String>?,
    dark: Boolean,
    plain: Color,
    alpha: Float,
): List<SubtitleSpan> =
    words.mapNotNull { word ->
        if (!word.study) return@mapNotNull null
        val rank = word.rank
        if (deck?.contains(word.expression) == true) {
            return@mapNotNull SubtitleSpan(word.start, word.end, plain.copy(alpha = alpha * 0.60f))
        }
        val colour = when {
            colours && rank != null -> palette.colour(palette.band(rank), dark, plain)
            deck != null -> plain
            else -> return@mapNotNull null
        }
        SubtitleSpan(word.start, word.end, colour.copy(alpha = alpha))
    }
