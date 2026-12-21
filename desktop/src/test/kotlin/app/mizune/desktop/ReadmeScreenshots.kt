package app.mizune.desktop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import app.mizune.desktop.mpv.MpvPlayer
import app.mizune.dictionary.YomitanImporter
import app.mizune.ui.AppTheme
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.prefs.Preferences
import javax.imageio.ImageIO

/**
 * The README's desktop screenshots, at twice the size for sharp screens. Needs:
 * - MIZUNE_README_FILMS: "ネオンの帰り道 01.mkv" with its .ja.srt and .en.srt (30 seconds of a still,
 *   with sample lines), its 02 and 03, and any other .mkv files, each of which becomes a series in
 *   the library; all but 01 24 minutes long, as some are left partway;
 * - MIZUNE_README_DICTS: the dictionaries a new install has, jmdict.zip, jpdb.zip and jmnedict.zip;
 * - MIZUNE_README_SHOTS: where the pictures go.
 * Skips itself otherwise. scripts/frame-screenshots.py then puts them in a window.
 */
@OptIn(ExperimentalTestApi::class)
class ReadmeScreenshots {
    private val films = System.getenv("MIZUNE_README_FILMS")?.let(::File)
    private val dicts = System.getenv("MIZUNE_README_DICTS")?.let(::File)
    private val out = System.getenv("MIZUNE_README_SHOTS")?.let(::File)?.apply { mkdirs() }

    private val width = 1440
    private val height = 860
    private val scale = 2f
    private val show = "ネオンの帰り道"
    private val demo = "$show 01"

    private fun SemanticsNodeInteractionsProvider.shot(name: String) {
        val image = onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage()
        ImageIO.write(image, "png", File(out, "$name.png"))
    }

    private fun SemanticsNodeInteractionsProvider.shows(text: String) =
        onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun takeThem() {
        assumeTrue("set MIZUNE_README_FILMS, _DICTS and _SHOTS", films?.isDirectory == true && dicts?.isDirectory == true && out != null)
        val films = films!!
        val dir = Files.createTempDirectory("mizune-readme").toFile()
        // the library: each video in a folder of its own, as a series
        val library = File(dir, "Videos")
        fun link(file: File, target: File) {
            target.parentFile.mkdirs()
            Files.createSymbolicLink(target.toPath(), file.absoluteFile.toPath())
        }
        val video = File(library, "$show/$demo.mkv")
        for (file in films.listFiles().orEmpty().filter { it.isFile }) {
            when {
                file.name.startsWith(show) -> link(file, File(video.parentFile, file.name))
                file.extension == "mkv" -> link(file, File(library, "${file.nameWithoutExtension}/${file.name}"))
            }
        }

        val node = "app/mizune-readme"
        Preferences.userRoot().node(node).removeNode()
        val settings = Settings(node).apply {
            // the first-play tutorial would cover the player
            updatePlayerTutorialSeen(true)
            updateLibraryRoot(library.path)
            updatePeekLanguage("en")
            // the first episode watched and the second partway, the latest, so it's the large picture at
            // the top, with two other shows to go on with under it
            savePosition(video.absolutePath, 1440.0, 1440.0)
            savePosition(File(library, "夕焼けの坂道/夕焼けの坂道.mkv").absolutePath, 1010.0, 1440.0)
            savePosition(File(library, "定時まで/定時まで.mkv").absolutePath, 310.0, 1440.0)
            savePosition(File(video.parentFile, "$show 02.mkv").absolutePath, 580.0, 1440.0)
        }
        val app = DesktopApp(File(dir, "data").apply { mkdirs() }, File(dir, "cache"), settings)
        try {
            for (name in listOf("jmdict.zip", "jpdb.zip", "jmnedict.zip")) {
                YomitanImporter(app.database).import(name, {}) { File(dicts, name).inputStream() }
            }
            library(app, library)
            player(app, video)
        } finally {
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }

    private fun library(app: DesktopApp, root: File) = runDesktopComposeUiTest(width = (width * scale).toInt(), height = (height * scale).toInt()) {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(scale)) {
                DesktopTheme(AppTheme.Jade) {
                    // as Main has it: the header over the large picture, clear while it's under it
                    Chrome(
                        hairline = false,
                        overlaid = app.settings.largePictures,
                        clear = app.pictureUnderHeader != null,
                        header = { LibraryHeader(app, null, onOpenFolder = {}, onOpenSettings = {}) },
                        body = { LibraryBody(app, null, onOpenFolder = {}, onOpenVideo = {}) },
                    )
                }
            }
        }
        waitUntil(timeoutMillis = 10_000) { shows(show) }
        // covers come from mpv in the background
        Thread.sleep(12_000)
        waitForIdle()
        shot("library")
    }

    private fun player(app: DesktopApp, video: File) {
        val player = MpvPlayer()
        // no sound out, rather than muted, which the player's volume control would undo
        player.property("ao", "null")
        val session = PlayerSession(app.settings, player, LocalVideo(video))
        val keys = PlayerKeys()
        try {
            runDesktopComposeUiTest(width = (width * scale).toInt(), height = (height * scale).toInt()) {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(scale)) {
                        DesktopTheme(AppTheme.Jade) {
                            PlayerScreen(app, session, keys, onBack = {}, onOpenVideo = {})
                        }
                    }
                }
                // the picture filling its area, so the still isn't framed in black bars
                app.settings.updateVideoFill(true)
                waitUntil(timeoutMillis = 20_000) { session.primary.value?.cues.orEmpty().isNotEmpty() }

                // stops at the end of a line, then the character [at] of it, as a share of its [length], clicked
                fun lookUp(line: String, at: Int, length: Int, hover: Boolean = false) {
                    val index = session.primary.value!!.cues.indexOfFirst { it.text.startsWith(line) }
                    session.playLine(index, stopAtEnd = true)
                    waitUntil(timeoutMillis = 15_000) { session.stoppedAtLine.value && shows(line) }
                    Thread.sleep(800)
                    onAllNodesWithText(line, substring = true).onFirst().performMouseInput {
                        val point = Offset(this.width * (at + 0.5f) / length, this.height / 2f)
                        if (hover) moveTo(point) else click(point)
                    }
                    Thread.sleep(1_500)
                    waitForIdle()
                }

                // Simple lookup: the word's meaning in this line, among the lines around it
                app.settings.updateSimpleLookup(true)
                lookUp("うん、宿題が終わらなくて。", at = 2, length = 13)
                shot("simple-lookup")

                // the full entry, with the conjugation undone
                app.settings.updateSimpleLookup(false)
                lookUp("おかえり。今日も一日疲れたね。", at = 10, length = 15)
                shot("full-entry")

                // the panel put away, and a word looked up over the video
                app.settings.updateSimpleLookup(true)
                app.settings.updatePanelHidden(true)
                lookUp("明日も早いんだから、無理しないでね。", at = 10, length = 18, hover = true)
                shot("over-video")
                app.settings.updatePanelHidden(false)
                app.settings.updateSimpleLookup(false)
                app.settings.updateVideoFill(false)
            }
        } finally {
            session.close()
            player.destroy()
        }
    }
}
