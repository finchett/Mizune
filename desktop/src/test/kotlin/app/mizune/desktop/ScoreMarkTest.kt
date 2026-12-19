package app.mizune.desktop

import app.mizune.ui.ScoreBand
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.prefs.Preferences

@OptIn(ExperimentalTestApi::class)
class ScoreMarkTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun theBadgeKeepsItsSizeAndPlaceWhileItLoads() {
        val node = "app/mizune-test/score-mark"
        try {
            val app = DesktopApp(tmp.root, tmp.newFolder(), Settings(node))
            val score = mutableStateOf(ComprehensionScore(null))
            lateinit var cardDensity: Density
            runDesktopComposeUiTest {
                setContent {
                    DesktopTheme(null) {
                        val density = LocalDensity.current
                        SideEffect { cardDensity = density }
                        Box(Modifier.width(232.dp)) {
                            LibraryCard(app, null, "123", 0.65f, "Lesson", null, {}, watched = true,
                                scoreMark = { ScoreMark(score.value, 90) })
                        }
                    }
                }
                fun bounds(text: String) = onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                fun badge(description: String) =
                    onNodeWithContentDescription(description, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                waitForIdle()
                val title = bounds("Lesson")
                val loading = badge("Working out known words")
                for (percent in listOf(8, 100)) {
                    score.value = ComprehensionScore(percent)
                    waitForIdle()
                    assertEquals(loading, badge("$percent% of words are in your Anki decks"))
                    assertEquals(title, bounds("Lesson"))
                }
                assertTrue(loading.left > bounds("123").right)
                // The title starts 10.dp below the image. The progress track ends 11.dp above its bottom.
                val progressGap = with(cardDensity) { (title.top - loading.bottom).toDp() } - 10.dp - 11.dp
                assertEquals(8f, progressGap.value, 1f)
            }
        } finally {
            Preferences.userRoot().node(node).removeNode()
        }
    }

    @Test fun coloursFollowTheTarget() {
        val bands = listOf(100, 94, 93, 87, 86, 77, 76, 0).map { ScoreBand.of(it, 90) }
        assertEquals(
            listOf(ScoreBand.Easier, ScoreBand.Easier, ScoreBand.Near, ScoreBand.Near,
                ScoreBand.Harder, ScoreBand.Harder, ScoreBand.MuchHarder, ScoreBand.MuchHarder),
            bands,
        )
    }
}
