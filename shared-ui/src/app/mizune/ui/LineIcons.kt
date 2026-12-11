package app.mizune.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Back a line: a bar, and a triangle pointing at it. [forward] mirrors it. */
@Composable
fun LineSkipIcon(color: Color, forward: Boolean, diameter: Dp = 16.dp) {
    Canvas(Modifier.size(diameter)) {
        scale(if (forward) -1f else 1f, 1f) {
            val w = size.width
            val h = size.height
            drawRoundRect(color, Offset(w * 0.16f, h * 0.18f), Size(w * 0.14f, h * 0.64f), CornerRadius(w * 0.04f))
            val triangle = Path().apply {
                moveTo(w * 0.36f, h * 0.5f)
                lineTo(w * 0.84f, h * 0.18f)
                lineTo(w * 0.84f, h * 0.82f)
                close()
            }
            drawPath(triangle, color)
        }
    }
}

/**
 * Play: a triangle, set a little right of centre so it looks centred (its weight sits towards
 * its flat side).
 */
@Composable
fun PlayIcon(color: Color, diameter: Dp = 16.dp) {
    Canvas(Modifier.size(diameter)) {
        val w = size.width
        val h = size.height
        val triangle = Path().apply {
            moveTo(w * 0.27f, h * 0.16f)
            lineTo(w * 0.87f, h * 0.5f)
            lineTo(w * 0.27f, h * 0.84f)
            close()
        }
        drawPath(triangle, color)
    }
}

/** Replay the line: an arrow most of the way round anticlockwise, its head at the top. */
@Composable
fun ReplayIcon(color: Color, diameter: Dp = 16.dp) {
    Canvas(Modifier.size(diameter)) {
        // drawn clockwise from two o'clock round to twelve, then mirrored
        scale(-1f, 1f) {
            val stroke = size.minDimension * 0.12f
            val inset = size.minDimension * 0.2f
            drawArc(
                color,
                startAngle = -30f,
                sweepAngle = 300f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(size.width - inset * 2, size.height - inset * 2),
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
            // the head at twelve o'clock, pointing on round the circle
            val x = size.width / 2
            val a = size.minDimension * 0.2f
            val head = Path().apply {
                moveTo(x + a, inset)
                lineTo(x - a * 0.4f, inset - a)
                lineTo(x - a * 0.4f, inset + a)
                close()
            }
            drawPath(head, color)
        }
    }
}

/** Stop at the line's end: the line, then a pause. */
@Composable
fun LineStopIcon(color: Color, diameter: Dp = 16.dp) {
    Canvas(Modifier.size(diameter)) {
        val w = size.width
        val h = size.height
        val radius = CornerRadius(w * 0.05f)
        drawRoundRect(color, Offset(w * 0.04f, h * 0.44f), Size(w * 0.4f, h * 0.12f), radius)
        drawRoundRect(color, Offset(w * 0.54f, h * 0.2f), Size(w * 0.14f, h * 0.6f), radius)
        drawRoundRect(color, Offset(w * 0.8f, h * 0.2f), Size(w * 0.14f, h * 0.6f), radius)
    }
}

/** Full screen: four corners bent outwards, or bent inwards to leave it while [full]. */
@Composable
fun FullscreenIcon(color: Color, full: Boolean, diameter: Dp = 16.dp) {
    Canvas(Modifier.size(diameter)) {
        val d = size.minDimension
        val stroke = Stroke(d * 0.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val near = d * 0.12f
        val far = d - near
        val arm = d * 0.28f
        for (x in listOf(near, far)) for (y in listOf(near, far)) {
            // the arms run along the edges from each corner; leaving, they meet inside instead
            val dx = if (x == near) arm else -arm
            val dy = if (y == near) arm else -arm
            val path = Path().apply {
                moveTo(x + dx, y)
                if (full) lineTo(x + dx, y + dy) else lineTo(x, y)
                lineTo(x, y + dy)
            }
            drawPath(path, color, style = stroke)
        }
    }
}

/** The study panel: a window with its right-hand column, filled while the panel [shown]. */
@Composable
fun PanelIcon(color: Color, shown: Boolean, diameter: Dp = 16.dp) {
    Canvas(Modifier.size(diameter)) {
        val stroke = size.minDimension * 0.1f
        val w = size.width
        val h = size.height
        val top = h * 0.16f
        val height = h * 0.68f
        val radius = CornerRadius(w * 0.12f)
        drawRoundRect(color, Offset(w * 0.06f, top), Size(w * 0.88f, height), radius, style = Stroke(stroke))
        val column = w * 0.62f
        if (shown) {
            drawRoundRect(color, Offset(column, top), Size(w * 0.94f - column, height), radius)
        } else {
            drawLine(color, Offset(column, top), Offset(column, top + height), stroke)
        }
    }
}

/**
 * Sound: a speaker with up to two waves for [level] (0 to 1), or a cross beside it while [muted]
 * or at nothing.
 */
@Composable
fun VolumeIcon(color: Color, level: Float, muted: Boolean, diameter: Dp = 16.dp) {
    Canvas(Modifier.size(diameter)) {
        val d = size.minDimension
        val speaker = Path().apply {
            moveTo(d * 0.06f, d * 0.36f)
            lineTo(d * 0.24f, d * 0.36f)
            lineTo(d * 0.48f, d * 0.14f)
            lineTo(d * 0.48f, d * 0.86f)
            lineTo(d * 0.24f, d * 0.64f)
            lineTo(d * 0.06f, d * 0.64f)
            close()
        }
        drawPath(speaker, color)
        val stroke = Stroke(d * 0.09f, cap = StrokeCap.Round)
        if (muted || level <= 0f) {
            drawLine(color, Offset(d * 0.64f, d * 0.36f), Offset(d * 0.92f, d * 0.64f), stroke.width, StrokeCap.Round)
            drawLine(color, Offset(d * 0.92f, d * 0.36f), Offset(d * 0.64f, d * 0.64f), stroke.width, StrokeCap.Round)
            return@Canvas
        }
        // the waves are arcs about the speaker's mouth; the far one only from halfway up
        fun wave(radius: Float) = drawArc(
            color, startAngle = -45f, sweepAngle = 90f, useCenter = false,
            topLeft = Offset(d * 0.48f - radius, d * 0.5f - radius), size = Size(radius * 2, radius * 2), style = stroke,
        )
        wave(d * 0.2f)
        if (level > 0.5f) wave(d * 0.4f)
    }
}

/** Fill: the screen, and arrows out to its sides (the picture stretched out to them). */
@Composable
fun FillIcon(color: Color, diameter: Dp = 16.dp) {
    Canvas(Modifier.size(diameter)) {
        // on the extension's 16-unit grid
        val u = size.minDimension / 16f
        val stroke = Stroke(1.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawRoundRect(color, Offset(0.96f * u, 2.56f * u), Size(14.08f * u, 10.88f * u), CornerRadius(1.92f * u), style = stroke)
        val arrows = Path().apply {
            moveTo(4.4f * u, 8f * u)
            lineTo(11.6f * u, 8f * u)
            moveTo(6.1f * u, 6.1f * u)
            lineTo(4.2f * u, 8f * u)
            lineTo(6.1f * u, 9.9f * u)
            moveTo(9.9f * u, 6.1f * u)
            lineTo(11.8f * u, 8f * u)
            lineTo(9.9f * u, 9.9f * u)
        }
        drawPath(arrows, color, style = stroke)
    }
}

/** Frame: the screen, and the picture as a card inside it, a gap all round. */
@Composable
fun FrameIcon(color: Color, diameter: Dp = 16.dp) {
    Canvas(Modifier.size(diameter)) {
        val u = size.minDimension / 16f
        drawRoundRect(color, Offset(0.96f * u, 2.56f * u), Size(14.08f * u, 10.88f * u), CornerRadius(1.92f * u), style = Stroke(1.6f * u))
        drawRoundRect(color, Offset(3.68f * u, 5.28f * u), Size(8.64f * u, 5.44f * u), CornerRadius(1.6f * u))
    }
}

/**
 * The lookup's layout, so the switch shows which one is up: at [full] 0, simple lookup, a card
 * with a headword and a meaning between the lines of the transcript; at 1, the full lookup, the
 * card grown to fill it, the lines gone, and the meanings filled in. In between it grows as the
 * panel does.
 */
@Composable
fun LookupLayoutIcon(color: Color, full: Float, diameter: Dp = 16.dp) {
    Canvas(Modifier.size(diameter)) {
        val w = size.width
        val h = size.height
        val p = full.coerceIn(0f, 1f)
        fun mix(a: Float, b: Float) = a + (b - a) * p
        val bar = CornerRadius(w * 0.05f)
        // the transcript's lines, above and below the card, going out as it grows
        if (p < 1f) {
            val faded = color.copy(alpha = color.alpha * (1f - p))
            drawRoundRect(faded, Offset(w * 0.2f, mix(h * 0.02f, -h * 0.2f)), Size(w * 0.6f, h * 0.1f), bar)
            drawRoundRect(faded, Offset(w * 0.2f, mix(h * 0.88f, h * 1.1f)), Size(w * 0.6f, h * 0.1f), bar)
        }
        // the card, its outline giving way as it fills the whole
        val left = mix(w * 0.04f, 0f)
        val top = mix(h * 0.2f, 0f)
        val right = mix(w * 0.96f, w)
        val bottom = mix(h * 0.8f, h)
        if (p < 1f) {
            val stroke = w * 0.07f
            drawRoundRect(
                color.copy(alpha = color.alpha * (1f - p)),
                Offset(left + stroke / 2, top + stroke / 2),
                Size(right - left - stroke, bottom - top - stroke),
                CornerRadius(w * 0.14f),
                style = Stroke(stroke),
            )
        }
        // inside: the headword, then one meaning, or three
        val inset = mix(w * 0.18f, w * 0.06f)
        val headTop = mix(top + h * 0.14f, h * 0.1f)
        val headHeight = mix(h * 0.1f, h * 0.17f)
        drawRoundRect(color, Offset(left + inset, headTop), Size(mix(w * 0.3f, w * 0.46f), headHeight), bar)
        val lineHeight = mix(h * 0.07f, h * 0.1f)
        val firstLine = mix(top + h * 0.37f, h * 0.43f)
        val gap = h * 0.21f
        for ((k, long) in listOf(0.88f, 0.76f, 0.58f).withIndex()) {
            // the first is there all along; the others come in as there's room for them
            val shown = if (k == 0) 1f else ((p - 0.25f - 0.2f * k) / 0.35f).coerceIn(0f, 1f)
            if (shown <= 0f) continue
            val length = if (k == 0) mix(w * 0.5f, w * long) else w * long
            drawRoundRect(
                color.copy(alpha = color.alpha * shown),
                Offset(left + inset, firstLine + gap * k * mix(0.6f, 1f)),
                Size(length, lineHeight),
                bar,
            )
        }
    }
}
