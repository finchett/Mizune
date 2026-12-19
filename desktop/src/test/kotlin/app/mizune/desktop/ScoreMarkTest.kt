package app.mizune.desktop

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

    @Test fun recommendationClearsEpisodeMarksAndProgressWithoutMovingTheTitle() {
        val node = "app/mizune-test/score-mark"
        try {
            val app = DesktopApp(tmp.root, tmp.newFolder(), Settings(node))
            val score = mutableStateOf<ComprehensionScore?>(null)
            lateinit var cardDensity: Density
            runDesktopComposeUiTest {
                setContent {
                    DesktopTheme(null) {
                        val density = LocalDensity.current
                        SideEffect { cardDensity = density }
                        Box(Modifier.width(232.dp)) {
                            LibraryCard(app, null, "123", 0.65f, "Lesson", null, {}, watched = true,
                                scoreMark = { score.value?.let { ScoreMark(it, 90) } })
                        }
                    }
                }
                fun bounds(text: String) = onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                val title = bounds("Lesson")
                score.value = ComprehensionScore(null)
                waitForIdle()
                onNodeWithContentDescription("Working out known words", useUnmergedTree = true).assertExists()
                score.value = ComprehensionScore(100)
                waitForIdle()
                val mark = onNodeWithContentDescription("Closest to your 90% target. 100% known",
                    useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                val episodeNumber = bounds("123")
                assertTrue(mark.left > episodeNumber.right)
                assertTrue(mark.top > episodeNumber.bottom)
                // The title starts 10.dp below the image. The progress track ends 11.dp above its bottom.
                val progressGap = with(cardDensity) { (title.top - mark.bottom).toDp() } - 10.dp - 11.dp
                assertEquals(8f, progressGap.value, 1f)
                assertEquals(title, bounds("Lesson"))
                score.value = ComprehensionScore(89)
                waitForIdle()
                onNodeWithContentDescription("Closest to your 90% target. 89% known", useUnmergedTree = true).assertExists()
                assertEquals(title, bounds("Lesson"))
            }
        } finally {
            Preferences.userRoot().node(node).removeNode()
        }
    }
}
