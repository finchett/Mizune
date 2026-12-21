package app.mizune.desktop

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.mizune.ui.ScrollbarDrawer

/**
 * The thin scrollbar of the Show scrollbars setting: a rounded thumb in the text colour, fainter
 * until the pointer is over it, and no track. It sits a card gap in from the top, bottom and end
 * of its container (below the header, where that lies over the container), so it is as far from
 * each edge as from the next, and never squares off a rounded corner.
 */
object DesktopScrollbars : ScrollbarDrawer {
    override val thickness = 6.dp

    @Composable
    override fun inset(): Dp = LocalCorners.current.cardGap

    @Composable
    private fun style(): ScrollbarStyle {
        val colour = MaterialTheme.colorScheme.onSurface
        return remember(colour) {
            ScrollbarStyle(
                minimalHeight = 32.dp,
                thickness = thickness,
                shape = RoundedCornerShape(50),
                hoverDurationMillis = 200,
                unhoverColor = colour.copy(alpha = 0.3f),
                hoverColor = colour.copy(alpha = 0.5f),
            )
        }
    }

    @Composable
    private fun placed(modifier: Modifier): Modifier {
        val inset = inset()
        return modifier.padding(top = inset + LocalHeaderOverlay.current, bottom = inset, end = inset)
    }

    @Composable
    override fun Bar(state: ScrollState, modifier: Modifier) =
        VerticalScrollbar(rememberScrollbarAdapter(state), placed(modifier), style = style())

    @Composable
    override fun Bar(state: LazyListState, modifier: Modifier) =
        VerticalScrollbar(rememberScrollbarAdapter(state), placed(modifier), style = style())

    @Composable
    override fun Bar(state: LazyGridState, modifier: Modifier) =
        VerticalScrollbar(rememberScrollbarAdapter(state), placed(modifier), style = style())
}
