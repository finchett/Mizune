package app.mizune.desktop

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import app.mizune.desktop.mpv.MpvLib
import app.mizune.desktop.mpv.MpvPlayer
import app.mizune.servers.MemoryServerSecrets
import app.mizune.ui.AppTheme
import app.mizune.ui.SubtitlePackPicker
import app.mizune.ui.chooseLocal
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.file.Files
import java.util.prefs.Preferences

@OptIn(ExperimentalTestApi::class)
class FirstSubtitleTest {
    @Test fun firstFileInFullLookup() = addAndRemove(simple = false)
    @Test fun firstFileInSimpleLookup() = addAndRemove(simple = true)
    @Test fun removeTheOnlySavedFile() = addAndRemove(simple = false, saved = true)

    private fun addAndRemove(simple: Boolean, saved: Boolean = false) {
        assumeTrue("no libmpv here", runCatching { MpvLib.INSTANCE }.isSuccess)
        val dir = Files.createTempDirectory("first-subtitle").toFile()
        val video = dir.resolve("Lesson.mkv")
        javaClass.getResourceAsStream("/episode.mkv")!!.use { Files.copy(it, video.toPath()) }
        val node = "app/${dir.name}"
        val settings = Settings(node).apply {
            updateAnkiEnabled(false)
            updateAnkiUrl("http://127.0.0.1:8766")
            updatePlayerTutorialSeen(true)
            updateSimpleLookup(simple)
        }
        val app = DesktopApp(dir, dir.resolve("cache"), settings, serverSecrets = MemoryServerSecrets())
        val player = MpvPlayer()
        player.property("ao", "null")
        val session = app.session(player, LocalVideo(video))
        try {
            val keys = PlayerKeys()
            val line = "今日はいい天気ですね。"
            val file = "Lesson.ja.srt"
            val srt = "1\n00:00:00,000 --> 00:00:59,000\n$line\n"
            if (saved) app.subtitleSources.choose(session.timingKey, file, srt.toByteArray())
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent { DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, keys, {}, {}) } }
                fun shows(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
                if (!saved) {
                    waitUntil(timeoutMillis = 10_000) { shows(NO_SUBTITLES) }
                    val error = SubtitlePackPicker().chooseLocal(
                        app.subtitleSources, session, file,
                        query = { videoQuery(app, session.video, session.duration.value) },
                        open = { srt.byteInputStream() },
                        reference = { null },
                    ) { session.addChosen(it) }
                    assertNull(error)
                }
                waitUntil(timeoutMillis = 10_000) { session.lineIndex.value == 0 && shows(line) }
                assertFalse(shows(NO_SUBTITLES))

                session.removeChosen(file)
                app.subtitleSources.unchoose(session.timingKey, file)
                waitUntil(timeoutMillis = 5_000) { shows(NO_SUBTITLES) }
                assertFalse(shows(line))
            }
        } finally {
            session.close()
            player.destroy()
            app.close()
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }
}
