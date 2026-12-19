package app.mizune.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
fun scoreExplanation(percent: Int): String = "$percent% of words are in your Anki decks"

/** The percentage on a video's picture. A null [percent] pulses, at the same size, until it's known. */
@Composable
fun ScoreBadge(percent: Int?, target: Int, modifier: Modifier = Modifier) {
    val pulse = if (percent != null) 1f else {
        val alpha by rememberInfiniteTransition().animateFloat(
            0.35f, 1f, infiniteRepeatable(tween(800), RepeatMode.Reverse),
        )
        alpha
    }
    val description = percent?.let(::scoreExplanation) ?: "Working out known words"
    Box(
        modifier.clearAndSetSemantics { contentDescription = description }
            .graphicsLayer { alpha = pulse }
            .background(
                percent?.let { ScoreBand.of(it, target).color } ?: Color.Black.copy(alpha = 0.76f),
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
                color = Color.White,
                maxLines = 1,
            )
        }
    }
}
