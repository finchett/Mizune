package app.mizune.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.mizune.ui.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.prefs.Preferences
import javax.imageio.ImageIO

/** What's new after any update; MIZUNE_TEST_SHOTS keeps pictures. */
@OptIn(ExperimentalTestApi::class)
class AnnouncementsTest {
    private val shots = System.getenv("MIZUNE_TEST_SHOTS")?.let(::File)?.apply { mkdirs() }

    private val notes = """
        - The seek bar shows a picture from where the pointer is.
        - The track menu folds other languages away, and Picture gets Fill and Frame.
        - Windows builds take a newer libmpv.
    """.trimIndent()

    private fun withApp(block: (DesktopApp, File) -> Unit) {
        val dir = Files.createTempDirectory("mizune-announce").toFile()
        File(dir, "Videos/Show").mkdirs()
        File(dir, "Videos/Show/Episode 1.mkv").writeText("")
        val node = "app/mizune-test-announce"
        Preferences.userRoot().node(node).removeNode()
        // someone from before 1.4.0: a library chosen, so welcomed, and no version's notes seen
        Preferences.userRoot().node(node).put("library_root", File(dir, "Videos").path)
        val settings = Settings(node)
        val data = File(dir, ".data").apply { mkdirs() }
        try {
            block(DesktopApp(data, File(dir, ".cache"), settings), data)
        } finally {
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }

    @Test
    fun whatsNewShowsOnceAfterAnyUpdate() = withApp { app, _ ->
        assertTrue(app.settings.onboarded)
        assertNull(app.settings.notesSeen)
        // the notes this version came with, as an update leaves them (or as a fetch would find them)
        app.updater.whatsNew.expect(APP_VERSION, notes)
        runDesktopComposeUiTest(width = 1100, height = 820) {
            // the picture loops for ever, so time moves only when told to
            mainClock.autoAdvance = false
            var theme by mutableStateOf(AppTheme.Celadon)
            setContent { DesktopTheme(theme) { JustUpdated(app) } }
            waitUntil(timeoutMillis = 5_000) { mainClock.advanceTimeBy(100); onAllNodesWithText("Let's go").fetchSemanticsNodes().isNotEmpty() }
            // someone from before 1.4.0 hears about the extension first
            assertTrue(onAllNodesWithText("Mizune in your browser").fetchSemanticsNodes().isNotEmpty())
            fun shoot(name: String) {
                // the dialog is a root of its own
                shots?.let { ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", File(it, "$name.png")) }
            }
            // where the loop is: the pointer on its way, the entry open, the card made
            var at = 0L
            for ((ms, name) in listOf(800L to "whats-new-1", 3000L to "whats-new-2", 3900L to "whats-new-click", 5200L to "whats-new-3")) {
                mainClock.advanceTimeBy(ms - at)
                at = ms
                shoot(name)
            }
            onNodeWithText("What else is new", substring = true).performClick()
            mainClock.advanceTimeBy(600)
            assertTrue(onAllNodesWithText("The seek bar shows a picture", substring = true).fetchSemanticsNodes().isNotEmpty())
            shoot("whats-new-others")
            onNodeWithText("Back", substring = true).performClick()
            theme = AppTheme.Jade
            mainClock.advanceTimeBy(600)
            shoot("whats-new-dark")
            onNodeWithText("Let's go").performClick()
            mainClock.advanceTimeBy(100)
            assertEquals(APP_VERSION, app.settings.notesSeen)
            assertTrue(onAllNodesWithText("Let's go").fetchSemanticsNodes().isEmpty())
        }
        // once seen, not again
        app.updater.whatsNew.expect(APP_VERSION, notes)
        runDesktopComposeUiTest(width = 600, height = 400) {
            setContent { DesktopTheme(AppTheme.Celadon) { JustUpdated(app) } }
            Thread.sleep(300)
            waitForIdle()
            assertTrue(onAllNodesWithText("Let's go").fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun newcomersAreNotToldWhatsNew() = withApp { app, _ ->
        app.settings.finishOnboarding()
        assertEquals(APP_VERSION, app.settings.notesSeen)
    }

    @Test
    fun theExtensionIsNewsOnlyFromBefore140() {
        assertTrue(introducesExtension(null, connected = false))
        assertTrue(introducesExtension("1.3.1", connected = false))
        assertFalse(introducesExtension("1.4.0", connected = false))
        assertFalse(introducesExtension("1.5.2", connected = false))
        assertFalse(introducesExtension(null, connected = true))
    }
}
