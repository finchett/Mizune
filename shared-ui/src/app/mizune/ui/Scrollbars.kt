package app.mizune.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Draws a scrollbar for a scrolling list or page. The desktop provides one while its Show
 * scrollbars setting is on; the phone never does, so its lists stay as they are.
 */
interface ScrollbarDrawer {
    /** Thickness of the bar, which [scrollbarGutter] keeps text clear of. */
    val thickness: Dp

    /** Distance from the top, bottom and end edges of the container. */
    @Composable fun inset(): Dp

    @Composable fun Bar(state: ScrollState, modifier: Modifier)
    @Composable fun Bar(state: LazyListState, modifier: Modifier)
    @Composable fun Bar(state: LazyGridState, modifier: Modifier)
}

val LocalScrollbars = staticCompositionLocalOf<ScrollbarDrawer?> { null }

// matching the box's size rather than filling it, so a box that wraps its content keeps its size
private fun BoxScope.overEnd() = Modifier.matchParentSize().wrapContentWidth(Alignment.End)

/** A scrollbar over the end edge of this box, which holds the scrolling content. Nothing unless they're on. */
@Composable
fun BoxScope.Scrollbar(state: ScrollState) {
    val drawer = LocalScrollbars.current ?: return
    drawer.Bar(state, overEnd())
}

@Composable
fun BoxScope.Scrollbar(state: LazyListState) {
    val drawer = LocalScrollbars.current ?: return
    drawer.Bar(state, overEnd())
}

@Composable
fun BoxScope.Scrollbar(state: LazyGridState) {
    val drawer = LocalScrollbars.current ?: return
    drawer.Bar(state, overEnd())
}

/**
 * Extra end padding for content that runs near the container's edge, so the bar doesn't cover it:
 * what the bar needs (its thickness between two gaps) less the [padding] the content already has,
 * and nothing while scrollbars are off.
 */
@Composable
fun scrollbarGutter(padding: Dp = 0.dp): Dp {
    val drawer = LocalScrollbars.current ?: return 0.dp
    return (drawer.thickness + drawer.inset() * 2 - padding).coerceAtLeast(0.dp)
}
