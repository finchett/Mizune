package app.mizune.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.mizune.servers.ServerKind

/*
 * The marks that stand for a media server in the library, drawn rather than shipped as pictures.
 * Permission to use the two services' logos isn't confirmed: with USE_LOGOS off, each is the
 * plain server glyph.
 */

private const val USE_LOGOS = true

/**
 * The mark for a server of [kind], in a square the size of the settings cog's. A logo keeps its own
 * colours while [connected]; otherwise, and for the plain glyph, it's drawn in [color].
 */
@Composable
internal fun ServiceMark(kind: ServerKind, color: Color, connected: Boolean = true) {
    Box(Modifier.size(14.dp), contentAlignment = Alignment.Center) {
        if (!USE_LOGOS) return@Box ServerGlyph(color)
        when (kind) {
            ServerKind.Jellyfin -> JellyfinMark(if (connected) jellyfinColours else SolidColor(color))
            ServerKind.Plex -> PlexMark(if (connected) Color(0xFFE5A00D) else color)
        }
    }
}

private val jellyfinColours = Brush.linearGradient(listOf(Color(0xFFAA5CC3), Color(0xFF00A4DC)))

/** A rounded triangle with its middle cut out, and a small one inside. */
@Composable
private fun JellyfinMark(brush: Brush) {
    Canvas(Modifier.size(14.dp)) {
        val path = Path().apply { fillType = PathFillType.EvenOdd }
        // all three about the same centre, two thirds of the way down the outer one
        val centre = Offset(size.width / 2, size.height * 0.60f)
        fun triangle(radius: Float, round: Float) {
            val corners = listOf(
                Offset(centre.x, centre.y - radius),
                Offset(centre.x + radius * 0.866f, centre.y + radius / 2),
                Offset(centre.x - radius * 0.866f, centre.y + radius / 2),
            )
            corners.forEachIndexed { i, corner ->
                val before = corner + (corners[(i + 2) % 3] - corner) * round
                val after = corner + (corners[(i + 1) % 3] - corner) * round
                if (i == 0) path.moveTo(before.x, before.y) else path.lineTo(before.x, before.y)
                path.quadraticTo(corner.x, corner.y, after.x, after.y)
            }
            path.close()
        }
        triangle(size.height * 0.60f, 0.16f)
        triangle(size.height * 0.37f, 0.12f)
        triangle(size.height * 0.17f, 0.12f)
        drawPath(path, brush)
    }
}

/** A chevron pointing right. */
@Composable
private fun PlexMark(color: Color) {
    Canvas(Modifier.size(14.dp)) {
        fun x(share: Float) = size.width * share
        fun y(share: Float) = size.height * share
        val path = Path().apply {
            moveTo(x(0.22f), y(0.07f))
            lineTo(x(0.52f), y(0.07f))
            lineTo(x(0.80f), y(0.50f))
            lineTo(x(0.52f), y(0.93f))
            lineTo(x(0.22f), y(0.93f))
            lineTo(x(0.50f), y(0.50f))
            close()
        }
        drawPath(path, color)
    }
}
