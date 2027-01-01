package app.mizune.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp

/** The targets the settings offer. */
val comprehensionTargets = listOf(50, 60, 70, 80, 90, 95)

/** How a video's share of known words compares with the target, which the badge's colour shows. */
enum class ScoreBand(val color: Color) {
    Easier(Color(0xFF2F6FA8)),
    Near(Color(0xFF2F7D5F)),
    Harder(Color(0xFF66625E)),
    MuchHarder(Color(0xFF3F3D3B));

    companion object {
        fun of(percent: Int, target: Int): ScoreBand = when (percent - target) {
            in 4..100 -> Easier
            in -3..3 -> Near
            in -13..-4 -> Harder
            else -> MuchHarder
        }
    }
}

/** What the badge's figure means, for its tooltip and for screen readers. */
fun scoreExplanation(percent: Int): String = tr("{0}% of words are in your Anki decks", percent)

/**
 * The percentage on a video's picture. Until it's known, a null [percent] holds its place with a
 * faint box of the same size, which the figure then fades in over.
 */
@Composable
fun ScoreBadge(percent: Int?, target: Int, modifier: Modifier = Modifier) {
    val arrived = remember { Animatable(0f) }
    LaunchedEffect(percent != null) { arrived.animateTo(if (percent != null) 1f else 0f, tween(250)) }
    val description = percent?.let(::scoreExplanation) ?: tr("Working out known words")
    val waiting = Color.Black.copy(alpha = 0.24f)
    Box(
        modifier.clearAndSetSemantics { contentDescription = description }
            .graphicsLayer { if (percent != null) translationY = (1f - arrived.value) * 3.dp.toPx() }
            .background(
                percent?.let { lerp(waiting, ScoreBand.of(it, target).color, arrived.value) } ?: waiting,
                RoundedCornerShape(6.dp),
            )
            .defaultMinSize(minWidth = 46.dp, minHeight = 20.dp)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (percent != null) {
            Text(
                "$percent%",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = Color.White.copy(alpha = arrived.value),
                maxLines = 1,
            )
        }
    }
}
