package app.mizune.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.mizune.ui.AppTheme
import app.mizune.ui.FillIcon
import app.mizune.ui.FrameIcon
import app.mizune.ui.MenuChoice
import app.mizune.ui.MenuGroup
import app.mizune.ui.MenuToggle
import app.mizune.ui.MenuToggles
import app.mizune.ui.PlayerOptionsCard
import app.mizune.ui.SubtitleFileChoices
import app.mizune.ui.SpeechStrip
import app.mizune.ui.TimingActionRow
import app.mizune.ui.TimingRow
import app.mizune.ui.showTimingProgress
import app.mizune.subs.SubtitleTrack
import app.mizune.subs.Cue
import app.mizune.subs.sync.SubtitleSync
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

/** The ⚙ menu's parts: Picture's toggles, and a group's other languages folded away. No video involved. */
@OptIn(ExperimentalTestApi::class)
class TrackMenuTest {
    private val shots = System.getenv("MIZUNE_TEST_SHOTS")?.let(::File)?.apply { mkdirs() }

    private fun SemanticsNodeInteractionsProvider.shot(name: String) {
        val dir = shots ?: return
        ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", File(dir, "$name.png"))
    }

    private fun SemanticsNodeInteractionsProvider.shows(text: String) =
        onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private val audio = listOf("Japanese", "English", "French", "German", "Spanish")

    @Test
    fun playbackOptionsSettleWithTheSectionAnimationEvenAfterReversing() =
        runDesktopComposeUiTest(width = 400, height = 900) {
            val track = SubtitleTrack("test.srt", "ja", listOf(Cue(0.0, 1.0, "test")))
            val files = SubtitleFileChoices(emptyList(), null, {}, {}, {})
            setContent {
                DesktopTheme(AppTheme.Jade) {
                    PlayerOptionsCard(
                        fill = false, onFill = {}, audioTracks = emptyList(), audioTrack = null, onAudio = {},
                        tracks = listOf(track), primary = track, secondary = null, onPrimary = {}, onSecondary = {},
                        offset = 0.0, onOffset = {}, autoPause = false, onAutoPause = {},
                        landscapeLock = false, onLandscapeLock = {}, onDone = {},
                        modifier = Modifier.testTag("options"), files = files,
                    )
                }
            }
            fun height() = onNodeWithTag("options").fetchSemanticsNode().boundsInRoot.height
            fun toggle() = onNodeWithText("Add subtitles…").performClick()
            val closed = height()
            mainClock.autoAdvance = false
            toggle()
            mainClock.advanceTimeBy(100)
            val midway = height()
            mainClock.advanceTimeBy(180)
            val open = height()
            assertTrue(closed < midway && midway < open)
            mainClock.advanceTimeBy(400)
            assertEquals(open, height())
            assertTrue(shows("Use a source…"))

            toggle()
            mainClock.advanceTimeBy(80)
            toggle()
            mainClock.advanceTimeBy(280)
            assertEquals(open, height())
            toggle()
            mainClock.advanceTimeBy(280)
            assertEquals(closed, height())
            assertFalse(shows("Use a source…"))
        }

    @Test
    fun overlappingAdjustedCuesPaintOneBar() = runDesktopComposeUiTest(width = 240, height = 80) {
        var cues by mutableStateOf(listOf(Cue(2.0, 6.0, "First"), Cue(4.0, 8.0, "Second")))
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color.Magenta)) {
                SpeechStrip(
                    speech = null, before = cues, correction = null, offset = 0.0,
                    position = 0.0, listening = false, onNudge = null,
                    modifier = Modifier.testTag("timing-strip").background(Color.Black),
                )
            }
        }
        fun lowerLane(): List<Color> {
            val pixels = onNodeWithTag("timing-strip").captureToImage().toPixelMap()
            return ((pixels.height * 0.8).toInt() until pixels.height).flatMap { y ->
                (0 until pixels.width).map { x -> pixels[x, y] }
            }
        }
        val overlapped = lowerLane()
        runOnIdle { cues = listOf(Cue(2.0, 8.0, "Combined")) }
        assertEquals(lowerLane(), overlapped)
    }

    @Test
    fun adjustedCuesTravelOnFirstAppearanceUndoAndNudge() = runDesktopComposeUiTest(width = 240, height = 80) {
        val original = listOf(Cue(2.0, 4.0, "Line"))
        var cues by mutableStateOf<List<Cue>>(emptyList())
        var correction by mutableStateOf<SubtitleSync.Result?>(null)
        var offset by mutableStateOf(0.0)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color.Magenta)) {
                SpeechStrip(
                    speech = null, before = cues, correction = correction, offset = offset,
                    position = 0.0, listening = false, onNudge = null,
                    modifier = Modifier.testTag("timing-strip").background(Color.Black),
                    animateInitialCorrection = true,
                )
            }
        }
        mainClock.autoAdvance = false
        fun markerX(): Double {
            val pixels = onNodeWithTag("timing-strip").captureToImage().toPixelMap()
            val y = (pixels.height * 0.88).toInt()
            val marker = (0 until pixels.width).filter { x ->
                val pixel = pixels[x, y]
                pixel.red > 0.3f && pixel.blue > 0.3f && pixel.green < 0.2f
            }
            assertTrue("adjusted marker is visible", marker.isNotEmpty())
            return marker.average()
        }
        runOnIdle {
            cues = original
            correction = SubtitleSync.Result(1.0, listOf(SubtitleSync.Part(0, -4.0)))
        }
        mainClock.advanceTimeBy(125)
        val aligning = markerX()
        mainClock.advanceTimeBy(350)
        val aligned = markerX()
        assertTrue("marker travels toward its corrected position", aligning > aligned + 4)

        runOnIdle { correction = null }
        mainClock.advanceTimeBy(125)
        val undoing = markerX()
        mainClock.advanceTimeBy(350)
        val undone = markerX()
        assertTrue("Undo travels back from the corrected position", aligned < undoing && undoing < undone)

        runOnIdle { offset = 2.0 }
        mainClock.advanceTimeBy(80)
        val nudging = markerX()
        mainClock.advanceTimeBy(200)
        assertTrue("manual offset moves the marker smoothly", undone < nudging && nudging < markerX())
    }

    @Test
    fun timingButtonStaysInPlaceWhenItsActionChanges() = runDesktopComposeUiTest(width = 320, height = 240) {
        val track = SubtitleTrack("study.srt", "ja", emptyList())
        var row by mutableStateOf(TimingRow(track, "Japanese", "Original timing", TimingRow.Tone.Quiet, TimingRow.Action.LineUp))
        var activated: TimingRow.Action? = null
        setContent {
            DesktopTheme(AppTheme.Jade) {
                TimingActionRow(row, MaterialTheme.colorScheme.onSurfaceVariant) { activated = row.action }
            }
        }
        fun button(action: TimingRow.Action) = onNodeWithText(action.label)
        val bounds = button(TimingRow.Action.LineUp).fetchSemanticsNode().boundsInRoot

        runOnIdle { row = TimingRow(track, "Japanese", "Listening…", TimingRow.Tone.Quiet, TimingRow.Action.Stop) }
        assertEquals(bounds, button(TimingRow.Action.Stop).fetchSemanticsNode().boundsInRoot)
        button(TimingRow.Action.Stop).performClick()
        assertEquals(TimingRow.Action.Stop, activated)

        runOnIdle { row = TimingRow(track, "Japanese", "3.0 s earlier", TimingRow.Tone.Done, TimingRow.Action.Undo) }
        assertEquals(bounds, button(TimingRow.Action.Undo).fetchSemanticsNode().boundsInRoot)
        button(TimingRow.Action.Undo).performClick()
        assertEquals(TimingRow.Action.Undo, activated)
    }

    @Test
    fun quickLineUpSkipsTheStopState() = runDesktopComposeUiTest(width = 480, height = 480) {
        var running by mutableStateOf(false)
        var result by mutableStateOf(false)
        setContent {
            val progress = showTimingProgress(running, "study")
            Text(if (progress) "Stop" else if (result) "Undo" else "Line up")
        }
        mainClock.autoAdvance = false

        runOnIdle { running = true }
        mainClock.advanceTimeBy(750)
        assertTrue(shows("Line up"))
        assertFalse(shows("Stop"))
        runOnIdle {
            running = false
            result = true
        }
        mainClock.advanceTimeBy(400)
        assertTrue(shows("Undo"))
        assertFalse(shows("Stop"))

        runOnIdle { running = true }
        mainClock.advanceTimeBy(1_100)
        assertTrue(shows("Stop"))
    }

    @Test
    fun otherLanguagesFoldAwayAndOpen() = runDesktopComposeUiTest(width = 480, height = 640) {
        var fill by mutableStateOf(true)
        var frame by mutableStateOf(false)
        var picked by mutableStateOf("Japanese")
        var unfolded by mutableStateOf(false)
        setContent {
            DesktopTheme(AppTheme.Jade) {
                Box {
                    PlayerMenu(expanded = true, onDismiss = {}) {
                        MenuGroup("Picture", note = "Z", first = true)
                        MenuToggles(
                            listOf(
                                MenuToggle("Fill", fill, { FillIcon(it) }) { fill = it },
                                MenuToggle("Frame", frame, { FrameIcon(it) }) { frame = it },
                            ),
                        )
                        MenuGroup("Audio")
                        FoldedChoices(audio, { it == "Japanese" }, { it == picked }, unfolded, { unfolded = !unfolded }) { name ->
                            MenuChoice(name, name == picked, "AAC 2.0") { picked = name }
                        }
                    }
                }
            }
        }
        waitForIdle()
        assertTrue(shows("Japanese"))
        assertTrue(shows("Other languages"))
        assertFalse("folded away", shows("French"))
        shot("track-menu-folded")

        onNodeWithText("Frame").performClick()
        assertTrue(frame)
        onNodeWithText("Fill").performClick()
        assertFalse(fill)

        onNodeWithText("Other languages").performClick()
        waitForIdle()
        assertTrue(shows("French"))
        shot("track-menu-open")

        // picking a folded one keeps the fold open even once it's closed by hand
        onNodeWithText("German").performClick()
        onNodeWithText("Other languages").performClick()
        waitForIdle()
        assertEquals("German", picked)
        assertTrue(shows("German"))
    }

    @Test
    fun aFewOthersAreAllShown() = runDesktopComposeUiTest(width = 480, height = 480) {
        setContent {
            DesktopTheme(AppTheme.Jade) {
                Box {
                    PlayerMenu(expanded = true, onDismiss = {}) {
                        FoldedChoices(listOf("Japanese", "English", "French"), { it == "Japanese" }, { false }, false, {}) { name ->
                            MenuChoice(name, false) {}
                        }
                    }
                }
            }
        }
        waitForIdle()
        assertFalse(shows("Other languages"))
        assertTrue(shows("French"))
    }
}
