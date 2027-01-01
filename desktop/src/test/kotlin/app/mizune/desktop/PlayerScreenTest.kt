package app.mizune.desktop

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.graphics.Color
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import org.json.JSONObject
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.mizune.desktop.mpv.MpvPlayer
import app.mizune.dictionary.YomitanImporter
import app.mizune.subs.Cue
import app.mizune.subs.sources.SourceClient
import app.mizune.subs.sources.SourceKind
import app.mizune.subs.sources.SubtitleSource
import app.mizune.subs.sources.VideoQuery
import app.mizune.subs.sync.SyncReference
import app.mizune.subs.sync.TrackTimings
import app.mizune.subs.sync.SubtitleSync
import app.mizune.ui.AppTheme
import app.mizune.ui.AddSubtitleSourceDialog
import app.mizune.ui.UseSubtitleSourceDialog
import app.mizune.servers.MemoryServerSecrets
import app.mizune.ui.SubtitlePackPicker
import app.mizune.ui.chooseLocal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.prefs.Preferences
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Drives the real player screen offscreen: real libmpv, sidecar subtitles and a tiny dictionary.
 * Needs a video (any codec mpv plays) in MIZUNE_TEST_VIDEO; skips itself otherwise.
 * Set MIZUNE_TEST_SHOTS to a directory to save screenshots.
 */
@OptIn(ExperimentalTestApi::class)
class PlayerScreenTest {

    private val videoSource = System.getenv("MIZUNE_TEST_VIDEO")?.let(::File)
    private val shots = System.getenv("MIZUNE_TEST_SHOTS")?.let(::File)?.apply { mkdirs() }

    private fun srt(vararg lines: Pair<ClosedRange<Double>, String>) = lines.mapIndexed { i, (range, text) ->
        "${i + 1}\n${time(range.start)} --> ${time(range.endInclusive)}\n$text\n"
    }.joinToString("\n")

    private fun time(seconds: Double): String {
        val ms = (seconds * 1000).toLong()
        return "%02d:%02d:%02d,%03d".format(ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)
    }

    private fun dictionaryZip(frequencies: String? = null, title: String = "Test", what: String = "what"): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name)); zip.write(content.toByteArray()); zip.closeEntry()
            }
            put("index.json", """{"title":"$title","revision":"1","format":3}""")
            if (frequencies != null) put("term_meta_bank_1.json", frequencies)
            put(
                "term_bank_1.json",
                """[
                ["今日","きょう","n","",0,["today"],1,""],
                ["何","なに","pn","",0,["$what"],2,""],
                ["食べる","たべる","v1","v1",0,["to eat"],3,""],
                ["勉強","べんきょう","n vs","vs",0,["study"],4,""],
                ["趣味","しゅみ","n","",0,["hobby"],5,""],
                ["悪い","わるい","adj-i","adj-i",0,["bad"],6,""],
                ["写真","しゃしん","n","",0,["photo"],7,""],
                ["出す","だす","v5s","v5",0,["to take out"],8,""]
            ]""",
            )
        }
        return out.toByteArray()
    }

    private fun SemanticsNodeInteractionsProvider.shot(name: String) {
        val dir = shots ?: return
        // an open menu is a root of its own, over the window's: the last root is the top one
        ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", File(dir, "$name.png"))
    }

    /** The window itself: a tooltip or menu open over it is a root of its own. */
    private fun SemanticsNodeInteractionsProvider.window() = onAllNodes(isRoot()).onFirst()

    private fun SemanticsNodeInteractionsProvider.shows(text: String) =
        onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** A temp library holding one video and its subtitles, with a player and session on it. */
    private class Fixture(val app: DesktopApp, val session: PlayerSession)

    private val node = "app/mizune-test"

    /** Builds that library, runs [block] against it, and takes it all down again afterwards. */
    private fun fixture(ja: String, en: String, others: Map<String, ByteArray> = emptyMap(), block: Fixture.() -> Unit) {
        val dir = Files.createTempDirectory("mizune-test").toFile()
        val video = File(dir, "Lesson 01.mkv")
        Files.createSymbolicLink(video.toPath(), videoSource!!.absoluteFile.toPath())
        File(dir, "Lesson 01.ja.srt").writeText(ja)
        File(dir, "Lesson 01.en.srt").writeText(en)
        others.forEach { (name, bytes) -> File(dir, name).writeBytes(bytes) }
        // the episode after it, for the end-of-video prompt
        Files.createSymbolicLink(File(dir, "Lesson 02.mkv").toPath(), videoSource.absoluteFile.toPath())

        Preferences.userRoot().node(node).removeNode()
        val app = DesktopApp(File(dir, "data").apply { mkdirs() }, File(dir, "cache"), Settings(node).apply {
            updatePlayerTutorialSeen(true)
            updateAnkiUrl("http://127.0.0.1:8766")
        }, serverSecrets = MemoryServerSecrets())
        val player = MpvPlayer()
        // no sound out, rather than muted, which the player's volume control would undo
        player.property("ao", "null")
        val session = app.session(player, LocalVideo(video))
        try {
            Fixture(app, session).block()
        } finally {
            session.close()
            player.destroy()
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }

    /**
     * Starts playback as the screen does once it's ready, and waits for it: a session opens
     * paused, so until then "paused" says nothing about where a line stopped.
     */
    private fun PlayerSession.startPlaying() {
        start(play = true)
        waitFor("playback to start") { !paused.value }
    }

    /** Polls [condition], since playback moves on mpv's own threads. */
    private fun waitFor(what: String, timeoutMillis: Long = 15_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(10)
        }
        fail("timed out waiting for $what")
    }

    @Test
    fun theWordKeysStepThroughTheLine() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(srt(1.0..60.0 to "今日は、勉強。何？"), srt(1.0..60.0 to "Today")) {
            app.settings.updateAnkiEnabled(false)
            app.settings.updateFrequencyColours(false)
            app.settings.updateSimpleLookup(false)
            YomitanImporter(app.database).import("test.zip", {}) { dictionaryZip().inputStream() }
            runDesktopComposeUiTest(width = 1440, height = 860) {
                val keys = PlayerKeys()
                setContent { DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, keys, {}, {}) } }
                waitUntil(timeoutMillis = 15_000) { shows("today") }
                session.pause()
                fun step(forward: Boolean, to: String) {
                    runOnIdle { keys.onStepWord(forward) }
                    waitUntil(timeoutMillis = 10_000) { shows(to) }
                }
                step(true, "study")
                step(true, "what")
                // the last word: there's nowhere further to go
                runOnIdle { keys.onStepWord(true) }
                mainClock.advanceTimeBy(500)
                assertTrue(shows("what"))
                step(false, "study")
                shot("word-keys-panel")

                // over the video, a key opens the entries with no pointer there, and they stay
                runOnIdle { app.settings.updatePanelHidden(true) }
                waitUntil(timeoutMillis = 10_000) { !shows("study") }
                step(true, "today")
                mainClock.advanceTimeBy(1_000)
                assertTrue(shows("today"))
                step(true, "study")
                shot("word-keys-over-video")
                runOnIdle { keys.onDismiss?.invoke() }
                waitUntil(timeoutMillis = 10_000) { !shows("study") }
            }
        }
    }

    @Test
    fun theFirstLinesWordIsLookedUpBeforeTheLineIsSpoken() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(srt(60.0..90.0 to "今日は勉強"), srt(60.0..90.0 to "Study")) {
            app.settings.updateAnkiEnabled(false)
            app.settings.updateFrequencyColours(false)
            app.settings.updateSimpleLookup(true)
            YomitanImporter(app.database).import("test.zip", {}) { dictionaryZip().inputStream() }
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent { DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, PlayerKeys(), {}, {}) } }
                waitUntil(timeoutMillis = 15_000) { shows("today") }
                assertEquals(-1, session.lineIndex.value)
                shot("first-line-before-it-starts")
            }
        }
    }

    @Test
    fun transcriptClicksUseTheWholeWordOnOtherLines() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        val first = "今日は勉強"
        val second = "何を食べたい？"
        fixture(srt(1.0..8.0 to first, 9.0..16.0 to second), srt(1.0..8.0 to "Today")) {
            app.settings.updateAnkiEnabled(false)
            app.settings.updateFrequencyColours(false)
            app.settings.updateSimpleLookup(true)
            YomitanImporter(app.database).import("test.zip", {}) { dictionaryZip().inputStream() }
            runDesktopComposeUiTest(width = 1440, height = 860) {
                val keys = PlayerKeys()
                setContent { DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, keys, {}, {}) } }
                waitUntil(timeoutMillis = 15_000) { shows("today") && shows(second) }
                session.pause()
                fun clickCharacter(text: String, character: Char) {
                    mainClock.advanceTimeBy(800)
                    // The preloaded next card also contains this text. Click the transcript text itself.
                    val row = onAllNodesWithText(text, useUnmergedTree = true).onFirst()
                    val layouts = mutableListOf<TextLayoutResult>()
                    row.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                    val point = layouts.single().getBoundingBox(text.indexOf(character)).center
                    row.performMouseInput { click(point) }
                }
                clickCharacter(second, 'べ')
                waitUntil(timeoutMillis = 10_000) { session.lineIndex.value == 1 && shows("to eat") }
                session.pause()
                clickCharacter(first, '強')
                waitUntil(timeoutMillis = 10_000) { session.lineIndex.value == 0 && shows("study") }
                session.pause()
            }
        }
    }

    @Test
    fun aFolderScoresEveryVideoWithoutItsCards() {
        val dir = Files.createTempDirectory("mizune-folder-score").toFile()
        val prefs = "$node/folder-score"
        try {
            val videos = (1..30).map { number ->
                LocalVideo(File(dir, "Lesson $number.avi").apply {
                    createNewFile()
                    File(dir, "Lesson $number.ja.srt").writeText(srt(1.0..2.0 to if (number == 30) "写真" else "食べた"))
                })
            }
            val app = DesktopApp(dir, File(dir, "cache"), Settings(prefs))
            YomitanImporter(app.database).import("test.zip", {}) { dictionaryZip().inputStream() }
            var scores = emptyMap<Video, ComprehensionScore>()
            runDesktopComposeUiTest {
                setContent { scores = rememberFolderScores(app, setOf("写真"), videos) }
                waitUntil(timeoutMillis = 20_000) { scores.size == 30 && scores.values.all { it.percent != null } }
                assertEquals(100, scores[videos.last()]?.percent)
                assertEquals(0, scores[videos.first()]?.percent)
            }
        } finally {
            Preferences.userRoot().node(prefs).removeNode()
            dir.deleteRecursively()
        }
    }

    @Test
    fun libraryAndPickerCountTheSameInflectedWords() {
        val dir = Files.createTempDirectory("mizune-score").toFile()
        val prefs = "$node/score"
        try {
            val video = LocalVideo(File(dir, "Lesson.avi").apply { createNewFile() })
            val sidecar = File(dir, "Lesson.ja.srt")
            sidecar.writeText(srt(1.0..2.0 to "食べた", 3.0..4.0 to "写真", 5.0..6.0 to "食べた"))
            val app = DesktopApp(dir, File(dir, "cache"), Settings(prefs))
            YomitanImporter(app.database).import("test.zip", {}) { dictionaryZip().inputStream() }
            val track = app.loadSubtitles(video).single()
            val known = mutableStateOf<Set<String>?>(setOf("食べる"))
            var library: Int? = null
            var picker: Int? = null
            runDesktopComposeUiTest {
                setContent {
                    library = rememberComprehension(app, known.value, video)?.percent
                    picker = rememberComprehension(app, known.value, video, track)?.percent
                }
                waitUntil(timeoutMillis = 10_000) { library == 67 && picker == 67 }
                known.value = setOf("写真")
                waitUntil(timeoutMillis = 5_000) { library == 33 && picker == 33 }
                known.value = null
                waitUntil(timeoutMillis = 5_000) { library == null && picker == null }
                sidecar.writeText(srt(1.0..2.0 to "写真"))
                known.value = setOf("写真")
                waitUntil(timeoutMillis = 5_000) { library == 100 && picker == 33 }
                app.database.setEnabled(app.database.dictionaries().single().id, false)
                app.dictionaryChanges++
                waitUntil(timeoutMillis = 5_000) { library == null && picker == null }
            }
        } finally {
            Preferences.userRoot().node(prefs).removeNode()
            dir.deleteRecursively()
        }
    }

    @Test
    fun deckWordsRecoverBeforePlaybackAndStayWarmAcrossVideos() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val attempts = AtomicInteger()
        val reads = AtomicInteger()
        val young = CountDownLatch(1)
        val refresh = CountDownLatch(1)
        server.createContext("/") { exchange ->
            val request = JSONObject(exchange.requestBody.bufferedReader().readText())
            val params = request.getJSONObject("params")
            val result = when (request.getString("action")) {
                "findNotes" -> when (attempts.incrementAndGet()) {
                    1 -> {
                        exchange.sendResponseHeaders(503, -1)
                        exchange.close()
                        return@createContext
                    }
                    else -> if ("prop:ivl" in params.getString("query")) {
                        if (attempts.get() >= 4) refresh.await(10, TimeUnit.SECONDS)
                        "[1]"
                    } else {
                        young.await(10, TimeUnit.SECONDS)
                        "[1,2]"
                    }
                }
                "notesInfo" -> params.getJSONArray("notes").let { ids ->
                    reads.addAndGet(ids.length())
                    (0 until ids.length()).joinToString(",", "[", "]") {
                        val id = ids.getInt(it)
                        """{"noteId":$id,"modelName":"Other","fields":{"Expression":{"value":"word$id"}}}"""
                    }
                }
                else -> error("Unexpected request")
            }
            val body = """{"result":$result,"error":null}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            fixture(srt(1.0..5.0 to "島"), srt(1.0..5.0 to "island")) {
                app.settings.updateAnkiUrl("http://127.0.0.1:${server.address.port}")
                app.settings.updateAnkiEnabled(true)
                app.settings.updateHighlightWithAnki(true)
                assertTrue(app.settings.matureOnly)
                val playing = mutableStateOf<PlayerSession?>(null)
                var words: DeckWords? = null
                runDesktopComposeUiTest {
                    setContent { words = rememberDeckWords(app, playing.value) }
                    waitUntil(timeoutMillis = 10_000) { attempts.get() >= 3 && words?.highlighted == setOf("word1") }
                    young.countDown()
                    waitUntil(timeoutMillis = 5_000) { words?.all == setOf("word1", "word2") }
                    val cached = words
                    playing.value = session
                    waitUntil(timeoutMillis = 5_000) { attempts.get() >= 4 }
                    assertTrue(cached === words)
                    refresh.countDown()
                    waitUntil(timeoutMillis = 5_000) { words !== cached && words?.highlighted == setOf("word1") }
                    assertEquals(2, reads.get())
                    app.settings.updateSubtitleDecks(emptySet())
                    waitUntil(timeoutMillis = 5_000) { words == null }
                }
            }
        } finally {
            young.countDown()
            refresh.countDown()
            server.stop(0)
        }
    }

    @Test
    fun changingDictionariesRefreshesTheSelectedWord() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(srt(0.0..30.0 to "今日は何を食べたい？"), srt(0.0..30.0 to "Any plans for lunch?")) {
            app.settings.updateSimpleLookup(true)
            val ranks = """[["今日","freq",15000],["何","freq",5000],["食べる","freq",200]]"""
            val importer = YomitanImporter(app.database)
            importer.import("test.zip", {}) { dictionaryZip(ranks).inputStream() }
            val english = app.database.dictionaries().single()
            val keys = PlayerKeys()
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent { DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, keys, {}, {}, deckWords = null) } }
                waitUntil(timeoutMillis = 15_000) { shows("to eat") && session.lineIndex.value == 0 }
                session.pause()
                runOnIdle { keys.onStepWord(false) }
                waitUntil(timeoutMillis = 5_000) { shows("what") }
                importer.import("second.zip", {}) { dictionaryZip(ranks, "Spanish", "qué").inputStream() }
                app.database.setEnabled(english.id, false)
                runOnIdle { app.dictionaryChanges++ }
                waitUntil(timeoutMillis = 5_000) { shows("qué") }
            }
        }
    }

    @Test
    fun savingKeepsTheCurrentWordWhenTheDeckArrives() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        val line = "今日は何を食べたい？"
        fixture(srt(1.0..8.0 to line, 9.0..16.0 to line), srt(1.0..8.0 to "Any plans for lunch?")) {
            app.settings.updateAnkiEnabled(true)
            app.settings.updateSimpleLookup(true)
            val ranks = """[["今日","freq",15000],["何","freq",5000],["食べる","freq",200]]"""
            YomitanImporter(app.database).import("test.zip", {}) { dictionaryZip(ranks).inputStream() }
            val keys = PlayerKeys()
            val deck = mutableStateOf<DeckWords?>(null)
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent {
                    DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, keys, {}, {}, deckWords = deck.value) }
                }
                waitUntil(timeoutMillis = 15_000) { shows("to eat") }
                session.pause()
                runOnIdle {
                    keys.onAddCard()
                    deck.value = DeckWords(setOf("食べる"), setOf("食べる")) { listOf("Study") }
                }
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithContentDescription("食べる is already in Anki").fetchSemanticsNodes().isNotEmpty()
                }
                mainClock.advanceTimeBy(700)
                assertEquals(true, shows("to eat"))
                // A background import also refreshes lookup. The saved word still has its Undo.
                runOnIdle { app.dictionaryChanges++ }
                waitUntil(timeoutMillis = 5_000) {
                    shows("to eat") && onAllNodesWithContentDescription("食べる is already in Anki").fetchSemanticsNodes().isNotEmpty()
                }
                session.playLine(1)
                waitUntil(timeoutMillis = 10_000) { session.lineIndex.value == 1 && shows("what") }
                session.pause()
            }
        }
    }

    @Test
    fun prefersMissingWordsAndMarksTheInflectedSurface() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        val line = "今日は何を食べたい？"
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val request = JSONObject(exchange.requestBody.bufferedReader().readText())
            val result = when (request.getString("action")) {
                "findNotes" -> {
                    when (request.getJSONObject("params").getString("query")) {
                        """"deck:Study" OR "deck:Extra"""" -> "[1,2]"
                        """("deck:Study" OR "deck:Extra") prop:ivl>=21""" -> "[2]"
                        else -> error("Unexpected deck query")
                    }
                }
                "notesInfo" -> {
                    val ids = request.getJSONObject("params").getJSONArray("notes")
                    val notes = listOf(
                        """{"noteId":1,"cards":[11,12,13],"modelName":"Mizune","fields":{"Word":{"value":"食べる"}}}""",
                        """{"noteId":2,"modelName":"Other","fields":{"Expression":{"value":"趣味"}}}""",
                    )
                    (0 until ids.length()).joinToString(",", "[", "]") { notes[ids.getInt(it) - 1] }
                }
                "getDecks" -> {
                    check(request.getJSONObject("params").getJSONArray("cards").toString() == "[11,12,13]")
                    """{"Study::Verbs":[11],"Extra":[12],"Mining":[13]}"""
                }
                else -> error("Unexpected Anki request")
            }
            val body = """{"result":$result,"error":null}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val before = "しょーちゃんが出したいって"
            val later = "え〜？\n趣味悪い写真ばっかだぜ"
            fixture(
                srt(1.0..5.5 to line, 6.0..8.0 to line, 8.0..13.0 to before, 13.001..17.0 to later),
                srt(1.0..6.0 to "What do you want to eat today?"),
            ) {
                app.settings.updateAnkiUrl("http://127.0.0.1:${server.address.port}")
                app.settings.updateAnkiEnabled(true)
                app.settings.updateHighlightWithAnki(true)
                app.settings.updateMatureOnly(false)
                app.settings.updateSubtitleDecks(setOf("Study", "Extra"))
                app.settings.updateAnkiDeck("Mining")
                val ranks = """[["今日","freq",15000],["何","freq",5000],["食べる","freq",200],["趣味","freq",1670],["悪い","freq",150],["写真","freq",988]]"""
                YomitanImporter(app.database).import("test.zip", {}) { dictionaryZip(ranks).inputStream() }
                assertEquals("食べる", autoLookup(app, 0, line).result!!.entries.first().expression)
                val keys = PlayerKeys()
                runDesktopComposeUiTest(width = 1440, height = 860) {
                    setContent {
                        DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, keys, {}, {}) }
                    }
                    waitUntil(timeoutMillis = 15_000) { shows(line) && shows("what") }
                    session.pause()
                    val layouts = mutableListOf<TextLayoutResult>()
                    onNodeWithText(line).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                    val spans = layouts.single().layoutInput.text.spanStyles.associateBy { line.substring(it.start, it.end) }
                    assertEquals(Color(0xFFA0D7F6), spans.getValue("今日").item.color)
                    val plain = layouts.single().layoutInput.style.color
                    assertEquals(plain, spans.getValue("何").item.color)
                    val verb = spans.entries.single { it.key.startsWith("食べ") }.value
                    assertEquals(plain.copy(alpha = 0.60f), verb.item.color)
                    mainClock.advanceTimeBy(500)
                    shots?.let { dir ->
                        val image = onNodeWithText(line).captureToImage().toAwtImage()
                        ImageIO.write(image, "png", File(dir, "subtitle-words-line.png"))
                    }
                    shot("subtitle-words")
                    app.settings.updateSimpleLookup(true)
                    waitUntil(timeoutMillis = 5_000) {
                        onAllNodesWithContentDescription("Frequency rank 5000").fetchSemanticsNodes().isNotEmpty()
                    }
                    mainClock.advanceTimeBy(800)
                    shot("subtitle-frequency-card")
                    assertEquals(true, shows("Save word"))
                    assertEquals(0, onAllNodesWithContentDescription("食べる is already in Anki").fetchSemanticsNodes().size)

                    // Click inside a dimmed word on a later row. Automatic lookup would choose 悪い.
                    session.playLine(2)
                    waitUntil(timeoutMillis = 5_000) { session.lineIndex.value == 2 && session.position.value > 8.1 }
                    session.pause()
                    mainClock.advanceTimeBy(800)
                    shot("before-click")
                    val row = onAllNodesWithText(later, useUnmergedTree = true).onFirst()
                    val rowLayouts = mutableListOf<TextLayoutResult>()
                    row.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(rowLayouts)
                    val layout = rowLayouts.single()
                    assertEquals(1, layout.getLineForOffset(later.indexOf('味')))
                    val marked = layout.layoutInput.text.spanStyles.single { it.start == later.indexOf('趣') }
                    assertEquals(layout.layoutInput.style.color.copy(alpha = 0.78f * 0.60f), marked.item.color)
                    val point = layout.getBoundingBox(later.indexOf('味')).center
                    row.performMouseInput { moveTo(point) }
                    mainClock.advanceTimeBy(400)
                    row.performMouseInput { click(point) }
                    waitUntil(timeoutMillis = 10_000) { session.position.value > 13.5 && session.lineIndex.value == 3 }
                    session.pause()
                    mainClock.advanceTimeBy(1000)
                    shot("after-click")
                    assertTrue(shows("hobby"))
                    assertTrue(shows("Make Card"))

                    // 食べる is still young. It should regain priority on the next line.
                    app.settings.updateMatureOnly(true)
                    app.settings.updateSimpleLookup(false)
                    session.playLine(1)
                    waitUntil(timeoutMillis = 10_000) { session.lineIndex.value == 1 && shows("to eat") }
                    session.pause()
                    app.settings.updateSimpleLookup(true)
                    waitUntil(timeoutMillis = 5_000) {
                        onAllNodesWithContentDescription("Make Card").fetchSemanticsNodes().isNotEmpty() &&
                            onAllNodesWithContentDescription("食べる is already in Anki").fetchSemanticsNodes().isNotEmpty()
                    }
                    mainClock.advanceTimeBy(800)
                    shot("existing-card")
                    onAllNodesWithContentDescription("食べる is already in Anki").onFirst().performMouseInput { moveTo(center) }
                    waitUntil(timeoutMillis = 5_000) { shows("食べる is in Extra, Study::Verbs") }
                    app.settings.updateHighlightWithAnki(false)
                    waitUntil(timeoutMillis = 5_000) { shows("Make Card") }
                }
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun playsLinesAndLooksUpWords() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(
            ja = srt(1.0..4.0 to "今日は何を食べたい？", 5.0..8.0 to "食べさせられなかった。", 9.0..12.0 to "勉強しましょう。"),
            en = srt(1.0..4.0 to "What do you want to eat today?", 5.0..8.0 to "I couldn't make them eat.", 9.0..12.0 to "Let's study."),
        ) {
            YomitanImporter(app.database).import("test.zip", {}) { dictionaryZip().inputStream() }
            val keys = PlayerKeys()
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent {
                    DesktopTheme(AppTheme.Jade) {
                        PlayerScreen(app, session, keys, onBack = {}, onOpenVideo = {})
                    }
                }
                // first line plays, and its first kanji word is looked up without a click
                waitUntil(timeoutMillis = 15_000) { shows("今日は何を食べたい") && shows("today") }
                session.pause()
                shot("1-first-line")

                // next line: the inflected verb resolves to its dictionary form
                session.playLine(session.lineIndex.value + 1)
                waitUntil(timeoutMillis = 10_000) { shows("食べさせられなかった") && shows("to eat") }
                session.pause()
                shot("2-deinflected")

                // with Anki cards on, every entry gets a round + to make a card of it
                app.settings.updateAnkiEnabled(true)
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithContentDescription("Save word").fetchSemanticsNodes().isNotEmpty()
                }
                shot("2-anki")
                app.settings.updateAnkiEnabled(false)

                // hold E: the English replaces the Japanese
                keys.peeking = true
                waitUntil(timeoutMillis = 5_000) { shows("I couldn't make them eat.") }
                mainClock.advanceTimeBy(500)
                shot("3-english")
                keys.peeking = false

                session.playLine(session.lineIndex.value + 1)
                waitUntil(timeoutMillis = 10_000) { shows("勉強しましょう") && shows("study") }

                // rounded cards, and the video cropped to fill its card
                app.settings.updateRoundedCorners(true)
                app.settings.updateVideoFill(true)
                session.pause()
                Thread.sleep(600)
                mainClock.advanceTimeBy(500)
                shot("4-rounded-fill")
            }
        }
    }

    /** At the end of the video the next one in the folder is offered, by click or Return. */
    @Test
    fun offersTheNextEpisodeAtTheEnd() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(ja = srt(1.0..2.0 to "一つ目の行。"), en = srt(1.0..2.0 to "The first line.")) {
            val keys = PlayerKeys()
            var opened: Video? = null
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent {
                    DesktopTheme(AppTheme.Jade) {
                        PlayerScreen(app, session, keys, onBack = {}, onOpenVideo = { opened = it })
                    }
                }
                waitUntil(timeoutMillis = 15_000) { session.duration.value > 0 }
                assertFalse(shows("Next episode"))
                assertEquals(null, keys.onPlayNext)

                session.seekTo(session.duration.value - 0.5)
                waitUntil(timeoutMillis = 15_000) { shows("Next episode") && shows("Lesson 02") }
                shot("5-next-episode")
                keys.onPlayNext!!()
                assertEquals("Lesson 02.mkv", opened?.name)

                // seeking back into the video takes the offer away again
                opened = null
                session.seekTo(1.0)
                waitUntil(timeoutMillis = 15_000) { !shows("Next episode") }
                assertEquals(null, keys.onPlayNext)
            }
        }
    }

    /**
     * The shader button on the video's controls turns Anime4K on at a preset, in the mode the
     * video's resolution suggests; Advanced picks a mode instead. mpv runs what's chosen.
     */
    @Test
    fun shaderMenuSetsAnime4K() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(ja = srt(1.0..2.0 to "一つ目の行。"), en = srt(1.0..2.0 to "The first line.")) {
            assumeTrue("needs OpenGL", session.player.runsShaders)
            val keys = PlayerKeys()
            fun shaders() = session.player.propertyString("glsl-shaders").orEmpty()
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent {
                    DesktopTheme(AppTheme.Jade) {
                        PlayerScreen(app, session, keys, onBack = {}, onOpenVideo = {})
                    }
                }
                // playing, once the screen is ready and the cover lifts
                waitUntil(timeoutMillis = 15_000) { session.player.videoHeight.value > 0 && !session.paused.value }
                val byVideo = Anime4K.modeFor(session.player.videoHeight.value)
                // paused, the controls stay up
                session.pause()
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Shaders").fetchSemanticsNodes().isNotEmpty() }

                // Fast: the mode for this video, lighter networks
                onNodeWithContentDescription("Shaders").performClick()
                waitUntil(timeoutMillis = 5_000) { shows("Best") }
                assertFalse("modes start folded away", shows("Mode B"))
                // Auto says which of Fast and Best it went with
                val autoPick = if (Anime4K.fast(Anime4K.Preset.AUTO, Anime4K.hardware)) "Fast" else "Best"
                // as the detail at the end of its row
                onNode(hasText("Auto", substring = false) and hasText(autoPick, substring = false)).assertExists()
                shot("6-shader-menu")
                // the Fast row, not Auto's detail
                onNode(hasText("Fast") and !hasText("Auto")).performClick()
                assertEquals(Anime4K.Preset.FAST, app.settings.anime4kPreset)
                val expected = Anime4K.shaders(byVideo, fast = true).map { it.name }
                waitUntil(timeoutMillis = 5_000) { expected.all { it in shaders() } }

                // Advanced: Mode B instead of following the video, in the menu still up
                onNodeWithText("Advanced").performClick()
                waitUntil(timeoutMillis = 5_000) { shows("Mode B") && shows("By video") }
                shot("6-shader-advanced")
                onNode(hasText("Mode B") and !hasText("By video")).performClick()
                assertEquals(Anime4K.Mode.B, app.settings.anime4kMode)
                waitUntil(timeoutMillis = 5_000) { "Anime4K_Restore_CNN_Soft_M.glsl" in shaders() }
                // a choice leaves the menu up, and Advanced still folds with a mode picked
                onNodeWithText("Advanced").performClick()
                waitUntil(timeoutMillis = 5_000) { !shows("By video") }
                assertEquals(Anime4K.Mode.B, app.settings.anime4kMode)
                // and they're folded again when the menu next opens, even with one picked
                onNodeWithText("Advanced").performClick()
                waitUntil(timeoutMillis = 5_000) { shows("By video") }
                onNodeWithContentDescription("Shaders").performClick()
                waitUntil(timeoutMillis = 5_000) { !shows("Advanced") }
                onNodeWithContentDescription("Shaders").performClick()
                waitUntil(timeoutMillis = 5_000) { shows("Advanced") }
                assertFalse("modes start folded with one picked", shows("By video"))

                // Off clears them
                onNodeWithText("Off").performClick()
                waitUntil(timeoutMillis = 5_000) { shaders().isEmpty() }
            }
        }
    }

    /** The speaker mutes and unmutes; hovering it shows the slider, which sets the volume, unmuting, and the scroll wheel nudges it. */
    @Test
    fun volumeControl() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(ja = srt(1.0..2.0 to "一つ目の行。"), en = srt(1.0..2.0 to "The first line.")) {
            val keys = PlayerKeys()
            fun volume() = session.player.propertyString("volume")?.toDoubleOrNull()?.roundToInt()
            fun mute() = session.player.propertyString("mute")
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent {
                    DesktopTheme(AppTheme.Jade) {
                        PlayerScreen(app, session, keys, onBack = {}, onOpenVideo = {})
                    }
                }
                // past the loading cover, which starts it playing
                waitUntil(timeoutMillis = 15_000) { session.player.videoHeight.value > 0 && !session.paused.value }
                // paused, the controls stay up
                session.pause()
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Mute").fetchSemanticsNodes().isNotEmpty() }
                waitUntil(timeoutMillis = 5_000) { volume() == 100 && mute() == "no" }
                // the slider is tucked away until the speaker is hovered
                assertTrue(onAllNodesWithContentDescription("Volume").fetchSemanticsNodes().isEmpty())
                shot("7-volume-tucked")
                onNodeWithContentDescription("Mute").performMouseInput { moveTo(center) }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Volume").fetchSemanticsNodes().isNotEmpty() }

                onNodeWithContentDescription("Mute").performClick()
                assertTrue(app.settings.muted)
                waitUntil(timeoutMillis = 5_000) { mute() == "yes" }
                shot("7-volume-muted")

                // a click a quarter of the way along sets a quarter, and unmutes
                onNodeWithContentDescription("Volume").performMouseInput { click(Offset(width * 0.25f, height / 2f)) }
                assertEquals(25, app.settings.volume)
                assertFalse(app.settings.muted)
                waitUntil(timeoutMillis = 5_000) { volume() == 25 && mute() == "no" }

                // a drag sets the volume as it goes, not only once it's let go
                onNodeWithContentDescription("Volume").performMouseInput {
                    moveTo(Offset(width * 0.25f, height / 2f))
                    press()
                    moveTo(Offset(width * 0.6f, height / 2f))
                }
                assertEquals(60, app.settings.volume)
                waitUntil(timeoutMillis = 1_000) { volume() == 60 }
                onNodeWithContentDescription("Volume").performMouseInput {
                    moveTo(Offset(width * 0.25f, height / 2f))
                    release()
                }
                assertEquals(25, app.settings.volume)

                onNodeWithContentDescription("Volume").performMouseInput { scroll(-1f) }
                assertEquals(30, app.settings.volume)
                waitUntil(timeoutMillis = 5_000) { volume() == 30 }
                shot("7-volume")
            }
        }
    }

    /** Forward from a pause plays on; forward again, still before the next line, jumps to it. */
    @Test
    fun forwardCarriesOnBeforeItSkipsAhead() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(
            ja = srt(1.0..3.0 to "一つ目の行。", 6.0..8.0 to "二つ目の行。"),
            en = srt(1.0..3.0 to "The first line.", 6.0..8.0 to "The second line."),
        ) {
            session.setTracks(app.loadSubtitles(session.video))
            session.startPlaying()
            session.playLine(0, stopAtEnd = true)
            waitFor("the first line to stop at its end") { session.paused.value }
            val stopped = session.position.value
            assertTrue("stopped at the end of the first line, not $stopped", stopped in 2.5..4.0)

            // the first press carries on from there rather than jumping to the second line
            session.nextLine()
            waitFor("playback to carry on") { session.position.value > stopped + 0.3 }
            assertFalse(session.paused.value)
            assertTrue("still before the second line, not at ${session.position.value}", session.position.value < 6.0)

            // pressing again, while it's still waiting for that line, jumps to it
            session.nextLine()
            waitFor("the second line") { session.lineActive.value }
            assertEquals(1, session.lineIndex.value)
        }
    }

    /**
     * Audio follows the target language rather than the file's default track, and a track picked by
     * hand wins when the video is opened again. Needs a test video with Japanese and other audio.
     */
    @Test
    fun audioFollowsTheTargetLanguage() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(ja = srt(1.0..3.0 to "一つ目の行。"), en = srt(1.0..3.0 to "The first line.")) {
            waitFor("the audio tracks") { session.audioTracks.value.isNotEmpty() }
            val tracks = session.audioTracks.value
            val japanese = tracks.firstOrNull { it.language == "jpn" || it.language == "ja" }
            val other = tracks.firstOrNull { it != japanese }
            assumeTrue("the test video needs Japanese and other audio", japanese != null && other != null)
            waitFor("Japanese audio") { session.audioTrack.value == japanese!!.id }

            session.selectAudio(other!!)
            assertEquals(other.id, session.player.propertyString("aid")?.toIntOrNull())
            session.close()
            val again = PlayerSession(app.settings, session.player, session.video)
            try {
                waitFor("the picked audio after reopening") { again.audioTrack.value == other.id }
            } finally {
                again.close()
            }
        }
    }

    @Test
    fun timingSectionKeepsUndoSeparateAndUpdatesTheSummary() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        val random = Random(7)
        // Fewer than ten lines exercises track-to-track sync even without enough audio evidence.
        val lines = List(8) { i ->
            val start = 4.0 + i * 3.0 + if (i == 0) 0.0 else random.nextDouble()
            start..(start + random.nextDouble(0.6, 1.8))
        }
        val japanese = srt(*lines.map { it to "一つ目の行。" }.toTypedArray())
        val english = srt(*lines.map { it.start + 2.0..it.endInclusive + 2.0 to "The first line." }.toTypedArray())
        fixture(japanese, english) {
            val track = app.loadSubtitles(session.video).first { it.language == "ja" }
            app.subtitleSources.timings.set(session.timingKey, track.name, SubtitleSync.Result(1.0, listOf(SubtitleSync.Part(0, -3.0))))
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent { DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, PlayerKeys(), {}, {}) } }
                waitUntil(timeoutMillis = 15_000) { session.primary.value?.cues?.firstOrNull()?.start == 1.0 }
                // Opening the video replaces the loading controls with the player's.
                waitUntil(timeoutMillis = 15_000) { !session.paused.value }
                session.pause()
                waitForIdle()
                onAllNodesWithContentDescription("Tracks").onLast().performClick()
                waitForIdle()
                waitUntil(timeoutMillis = 5_000) { shows("3.0 s earlier") }
                assertFalse(shows("Undo"))
                shot("subtitle-options-overview")
                onNodeWithText("Timing").performClick()
                shot("subtitle-options-timing")
                onNodeWithText("Undo").performClick()
                waitUntil(timeoutMillis = 5_000) { shows("Original timing") }
                assertEquals(4.0, session.primary.value!!.cues.first().start, 0.0)
                val study = session.primary.value
                session.shiftOffset(0.3)
                onNodeWithText("Sync to study").performClick()
                waitUntil(timeoutMillis = 5_000) { shows("2.0 s earlier") }
                assertTrue(session.primary.value === study)
                assertEquals(0.3, session.offset.value, 0.001)
                assertEquals(4.0, session.secondary.value!!.cues.first().start, 0.05)
                val translation = session.secondary.value!!
                val timing = app.subtitleSources.timings.get(session.timingKey, translation.name)
                assertEquals(track.name, (timing as TrackTimings.Timing.Moved).result.against)
                onNodeWithText("Undo").performClick()
                waitUntil(timeoutMillis = 5_000) { session.secondary.value!!.cues.first().start == 6.0 }
                onNodeWithText("Timing").performClick()
                assertTrue(shows("Original"))
                assertFalse(shows("Line up"))
                onNodeWithText("Add subtitles…").performClick()
                assertTrue(shows("Choose a file…"))
                onNodeWithText("Use a source…").performClick()
                waitUntil(timeoutMillis = 5_000) { shows("+ Add source") }
                onNodeWithText("+ Add source").performClick()
                waitUntil(timeoutMillis = 5_000) { shows("Tags (optional, comma-separated)") }
            }
        }
    }

    @Test
    fun sourcePickerSurvivesThePlaybackControlsTimeout() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(srt(1.0..4.0 to "一つ目の行。"), "") {
            // With the panel hidden every platform puts Tracks on the auto-hiding video controls.
            app.settings.updatePanelHidden(true)
            val keys = PlayerKeys()
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent { DesktopTheme(AppTheme.Jade) { PlayerScreen(app, session, keys, {}, {}) } }
                waitUntil(timeoutMillis = 15_000) { !session.paused.value }
                session.pause()
                waitForIdle()
                window().performMouseInput { moveTo(center) }
                mainClock.advanceTimeBy(500)
                window().performMouseInput { moveTo(Offset(width - 4f, height / 2f)) }
                waitUntil(timeoutMillis = 5_000) { keys.chromeVisible }
                window().performMouseInput { moveTo(Offset(width / 3f, height / 3f)) }
                onNodeWithContentDescription("Tracks").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithText("Add subtitles…").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithText("Use a source…").performSemanticsAction(SemanticsActions.OnClick)
                mainClock.advanceTimeBy(4_000)
                assertTrue(shows("Find subtitles"))
                assertTrue(keys.sourcePickerOpen)
                assertFalse(keys.chromeVisible)
                onNodeWithText("+ Add source").performSemanticsAction(SemanticsActions.OnClick)
                mainClock.advanceTimeBy(4_000)
                assertTrue(shows("Add a subtitle source"))
                onNodeWithText("Cancel").performSemanticsAction(SemanticsActions.OnClick)
                onNodeWithText("Done").performSemanticsAction(SemanticsActions.OnClick)
                mainClock.advanceTimeBy(4_000)
                assertFalse(shows("Find subtitles"))
                assertFalse(keys.sourcePickerOpen)
            }
        }
    }

    @Test
    fun downloadAddressIsOptionalForEitherSourceKind() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture("", "") {
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent {
                    DesktopTheme(AppTheme.Jade) {
                        AddSubtitleSourceDialog(app.subtitleSources, DesktopSignInViews) {}
                    }
                }
                fun enterAddress(address: String) = onAllNodes(hasSetTextAction())[0].performTextReplacement(address)
                assertTrue(shows("Download address (optional)"))
                enterAddress("https://custom.example/api/v1")
                assertTrue(shows("Only if provided separately"))
                enterAddress("api.subdl.com")
                assertTrue(shows("Leave blank for SubDL"))
                onNodeWithText("Shows and files").performClick()
                assertTrue(shows("Only if provided separately"))
                onNodeWithText("SubDL API").performClick()
                enterAddress("https://custom.example/search")
                assertTrue(shows("Only if provided separately"))
            }
        }
    }

    @Test
    fun localZipKeepsJustTheEpisodeAndItsFolderLanguage() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(srt(4.0..8.0 to "一つ目の行。"), "") {
            session.setTracks(app.loadSubtitles(session.video))
            val study = session.primary.value
            val zipBytes = ByteArrayOutputStream()
            ZipOutputStream(zipBytes).use { zip ->
                for (i in 1..4) {
                    zip.putNextEntry(ZipEntry("Season 1/English/0$i.srt"))
                    zip.write(srt(4.0..8.0 to "This is episode $i.").toByteArray())
                    zip.closeEntry()
                }
            }
            var usedAudio = false
            val error = runBlocking {
                SubtitlePackPicker().chooseLocal(
                    app.subtitleSources, session, "Harbour.zip", query = { VideoQuery("Harbour", 1, 3) },
                    open = { zipBytes.toByteArray().inputStream() }, reference = { usedAudio = true; null },
                ) { session.addChosen(it) }
            }
            assertEquals(null, error)
            assertFalse(usedAudio)
            assertEquals(study, session.primary.value)
            assertEquals("This is episode 3.", session.secondary.value!!.cues.single().text)
            assertEquals("03.en.srt", app.subtitleSources.tracks(session.timingKey).single().name)
        }
    }

    @Test
    fun languageSourceOpensOnTheMissingTranslationAndKeepsTheStudyTrack() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(srt(4.0..8.0 to "一つ目の行。"), "") {
            session.setTracks(app.loadSubtitles(session.video))
            val study = checkNotNull(session.primary.value)
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val source = SubtitleSource("lang", "Test source", "http://127.0.0.1:${server.address.port}/api/v1", SourceKind.LanguageSearch)
            val searches = java.util.concurrent.CopyOnWriteArrayList<String>()
            server.createContext("/api/v1/subtitles") { exchange ->
                searches += exchange.requestURI.rawQuery
                val body = """{"status":true,"results":[{"sd_id":42,"name":"Harbour","type":"tv"}],
                    "subtitles":[{"unpack_files":[{"name":"Harbour-EN.srt","url":"/file","language":"EN","episode":2},
                    {"name":"Harbour-JA.srt","url":"/ja","language":"JA","episode":2}]},
                    {"name":"Harbour.S01.zip","url":"/pack","full_season":true}]}""".toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.createContext("/file") { exchange ->
                val body = srt(4.0..8.0 to "This is the first line.").toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.createContext("/pack") { exchange ->
                val archive = ByteArrayOutputStream()
                ZipOutputStream(archive).use { zip ->
                    for (name in listOf("01.en.srt", "02.en.srt", "02.ja.srt", "Alternate.S01E02.en.srt", "03.en.srt")) {
                        zip.putNextEntry(ZipEntry("Season 1/$name"))
                        zip.write(srt(4.0..8.0 to "This is the pack entry $name.").toByteArray())
                        zip.closeEntry()
                    }
                }
                exchange.sendResponseHeaders(200, archive.size().toLong())
                exchange.responseBody.use { it.write(archive.toByteArray()) }
            }
            server.start()
            try {
                runDesktopComposeUiTest(width = 1440, height = 860) {
                    val open = mutableStateOf(true)
                    setContent {
                        val scope = rememberCoroutineScope()
                        DesktopTheme(AppTheme.Jade) {
                            if (open.value) UseSubtitleSourceDialog(
                                app.subtitleSources, VideoQuery("Harbour", 1, 2), session, DesktopSignInViews,
                                selectionScope = scope, reference = { null }, studyLanguage = "ja", translationLanguage = "en",
                                onTrack = session::addChosen, onDismiss = { open.value = false },
                            )
                        }
                    }
                    onNodeWithText("+ Add source").performClick()
                    onNodeWithText("SubDL API").performClick()
                    val inputs = onAllNodes(hasSetTextAction())
                    inputs[0].performTextReplacement(source.address)
                    inputs[2].performTextReplacement("test-token")
                    inputs[3].performTextReplacement(source.name)
                    inputs[4].performTextReplacement(" English, anime, english, ")
                    onNodeWithText("Add").performClick()
                    waitUntil(timeoutMillis = 5_000) { shows("Harbour-EN.srt") }
                    assertEquals(listOf("English", "anime"), app.settings.subtitleSources.single().tags)
                    assertFalse(shows("Browse the whole season"))
                    assertTrue(shows("Season ZIP"))
                    assertFalse(shows("Harbour-JA.srt"))
                    assertTrue("languages=EN" in searches.last())
                    onNodeWithText("Study · Japanese").performClick()
                    waitUntil(timeoutMillis = 5_000) { shows("Harbour-JA.srt") && !shows("Harbour-EN.srt") }
                    assertTrue("languages=JA" in searches.last())
                    val filter = onNodeWithText("Filter by language")
                    filter.assertIsOn()
                    filter.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Switch))
                    shot("language-filter-on")
                    filter.performMouseInput {
                        moveTo(center)
                        press()
                    }
                    shot("language-filter-pressed")
                    filter.performMouseInput { release() }
                    waitUntil(timeoutMillis = 5_000) { shows("Harbour-JA.srt") && shows("Harbour-EN.srt") }
                    filter.assertIsOff()
                    shot("language-filter-off")
                    onNodeWithText("Translation · English").performClick()
                    waitUntil(timeoutMillis = 5_000) { shows("Harbour-EN.srt") && shows("Harbour-JA.srt") }
                    onNodeWithText("Harbour-EN.srt").performClick()
                    waitUntil(timeoutMillis = 5_000) { session.secondary.value != null }
                    assertEquals(study, session.primary.value)
                    assertEquals("This is the first line.", session.secondary.value!!.cues.single().text)
                    assertEquals(4, searches.size) // Token check, English, Japanese, then one unfiltered search.
                    assertFalse("languages=" in searches.last())
                    assertEquals("en", app.subtitleSources.tracks(session.timingKey).single().language)
                    waitUntil(timeoutMillis = 5_000) { shows("No clear timing match") }
                    onNodeWithText("Harbour.S01.zip").performClick()
                    waitUntil(timeoutMillis = 5_000) { shows("Choose a subtitle from the ZIP") }
                    assertFalse(shows("01.en.srt"))
                    assertTrue(shows("02.ja.srt"))
                    assertFalse(shows("03.en.srt"))
                    onNodeWithText("Cancel").performClick()
                    waitUntil(timeoutMillis = 5_000) { !shows("Choose a subtitle from the ZIP") }
                    assertEquals(1, app.subtitleSources.tracks(session.timingKey).size)
                    onNodeWithText("Harbour.S01.zip").performClick()
                    waitUntil(timeoutMillis = 5_000) { shows("Alternate.S01E02.en.srt") }
                    onNodeWithText("02.en.srt").performClick()
                    waitUntil(timeoutMillis = 5_000) { session.secondary.value?.name == "02.en.srt" }
                    assertEquals(study, session.primary.value)
                    assertEquals("This is the pack entry 02.en.srt.", session.secondary.value!!.cues.single().text)
                    assertEquals(2, app.subtitleSources.tracks(session.timingKey).size)
                    waitUntil(timeoutMillis = 5_000) { shows("No clear timing match") }
                    assertFalse(shows("Change source"))
                    val second = source.copy(id = "second", name = "Alternative source")
                    app.subtitleSources.add(SourceClient(second, "test-token", "Mizune/test"), "test-token")
                    app.settings.lastSubtitleSourceId = null
                    assertEquals(app.settings.subtitleSources.first(), app.subtitleSources.pickerSource())
                    val searchBounds = onNodeWithContentDescription("Search").fetchSemanticsNode().boundsInRoot
                    for (control in listOf("Subtitle source", "Show title")) {
                        val bounds = onNodeWithContentDescription(control).fetchSemanticsNode().boundsInRoot
                        assertEquals(searchBounds.top, bounds.top)
                        assertEquals(searchBounds.bottom, bounds.bottom)
                    }
                    val previewBounds = onNodeWithContentDescription("Subtitle timing preview").fetchSemanticsNode().boundsInRoot
                    shot("subtitle-source-closed")
                    mainClock.autoAdvance = false
                    onNodeWithContentDescription("Subtitle source").performClick()
                    mainClock.advanceTimeBy(64)
                    shot("subtitle-source-opening")
                    mainClock.autoAdvance = true
                    waitUntil(timeoutMillis = 5_000) { shows("English · anime") }
                    assertTrue(shows("+ Add a source…"))
                    assertEquals(searchBounds, onNodeWithContentDescription("Search").fetchSemanticsNode().boundsInRoot)
                    assertEquals(previewBounds, onNodeWithContentDescription("Subtitle timing preview").fetchSemanticsNode().boundsInRoot)
                    shot("subtitle-source-list")
                    onNodeWithText("Alternative source").performClick()
                    waitUntil(timeoutMillis = 5_000) { searches.size == 5 && shows("Harbour-EN.srt") }
                    assertTrue("film_name=Harbour" in searches.last() && "languages=" !in searches.last())
                    assertEquals(second.id, app.settings.lastSubtitleSourceId)
                    assertEquals(second, app.subtitleSources.pickerSource())
                    waitUntil(timeoutMillis = 5_000) { !shows("+ Add a source…") && shows("Alternative source") }
                    assertEquals(searchBounds, onNodeWithContentDescription("Search").fetchSemanticsNode().boundsInRoot)
                    onNodeWithContentDescription("Show title").performTextReplacement("Other title")
                    onNodeWithContentDescription("Search").performClick()
                    waitUntil(timeoutMillis = 5_000) { "film_name=Other+title" in searches.last() }
                    val title = onNodeWithContentDescription("Show title")
                    title.performClick()
                    title.performTextReplacement("Harbour")
                    title.performKeyInput { pressKey(Key.Enter) }
                    waitUntil(timeoutMillis = 5_000) { "film_name=Harbour" in searches.last() }
                    onNodeWithText("Done").performClick()
                    waitUntil(timeoutMillis = 5_000) { !shows("Find subtitles") }
                    val previous = searches.size
                    runOnIdle { open.value = true }
                    waitUntil(timeoutMillis = 5_000) { shows("Alternative source") && searches.size > previous }
                    onNodeWithContentDescription("Subtitle source").performClick()
                    onNodeWithText("+ Add a source…").performClick()
                    waitUntil(timeoutMillis = 5_000) { shows("Tags (optional, comma-separated)") }
                }
            } finally {
                server.stop(0)
            }
        }
    }

    @Test
    fun sourcePickerKeepsTimingPreviewAndFooterInPlaceDuringLineUp() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        val japanese = srt(4.0..8.0 to "一つ目の行。")
        val random = Random(4)
        val reference = List(50) { i ->
            val start = 4.0 + i * 3.0 + random.nextDouble()
            Cue(start, start + random.nextDouble(0.6, 1.8), "一つ目の行。")
        }
        val late = srt(*reference.map { it.start + 3.0..it.end + 3.0 to it.text }.toTypedArray())
        val later = srt(*reference.map { it.start + 6.0..it.end + 6.0 to it.text }.toTypedArray())
        val translation = srt(*reference.map { it.start + 2.0..it.end + 2.0 to "English translation." }.toTypedArray())
        fixture(japanese, srt(4.0..8.0 to "The first line.")) {
            val fileName = "download.ja.srt"
            val otherFile = "alternate.ja.srt"
            val translationFile = "translation.en.srt"
            val mislabeledFile = "mislabeled.en.srt"
            val unlabeledFile = "unlabeled.srt"
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val address = "http://127.0.0.1:${server.address.port}"
            server.createContext("/") { exchange ->
                val body = when (exchange.requestURI.path) {
                    "/api/entries/search" -> """[{"id":1,"name":"Test Film","flags":{"movie":true}}]"""
                    "/api/entries/1/files" -> """[{"name":"$fileName","url":"$address/download","size":100},{"name":"$otherFile","url":"$address/alternate","size":200},{"name":"$translationFile","url":"$address/translation","size":300},{"name":"$mislabeledFile","url":"$address/mislabeled","size":400},{"name":"$unlabeledFile","url":"$address/unlabeled","size":500}]"""
                    "/download" -> late
                    "/alternate" -> later
                    "/translation" -> translation
                    "/mislabeled" -> late
                    "/unlabeled" -> late
                    else -> ""
                }.toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.start()
            val source = SubtitleSource("test", "Test source", address)
            app.subtitleSources.add(SourceClient(source, "test-token", "Mizune/test"), "test-token")
            val releaseLineUp = CountDownLatch(1)
            try {
                runDesktopComposeUiTest(width = 1440, height = 860) {
                    setContent {
                        val scope = rememberCoroutineScope()
                        DesktopTheme(AppTheme.Jade) {
                            UseSubtitleSourceDialog(
                                app.subtitleSources, VideoQuery("Test Film", movie = true), session, DesktopSignInViews,
                                selectionScope = scope,
                                reference = {
                                    releaseLineUp.await(10, TimeUnit.SECONDS)
                                    SyncReference.Timing(SubtitleSync.timing(reference))
                                },
                                studyLanguage = "ja",
                                translationLanguage = "en",
                                onTrack = session::addChosen,
                                onDismiss = {},
                            )
                        }
                    }
                    waitUntil(timeoutMillis = 5_000) { shows(fileName) }
                    fun titleBounds() = onNodeWithText("Find subtitles").fetchSemanticsNode().boundsInRoot
                    fun previewBounds() = onNodeWithContentDescription("Subtitle timing preview").fetchSemanticsNode().boundsInRoot
                    fun doneBounds() = onNodeWithText("Done").fetchSemanticsNode().boundsInRoot
                    fun buttonBounds(label: String) = onNodeWithText(label).fetchSemanticsNode().boundsInRoot
                    val done = doneBounds()
                    val title = titleBounds()
                    fun assertTrackStatus(label: String, status: String) {
                        onNodeWithText(label).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, status))
                    }
                    assertTrackStatus("Study · Japanese", "Track needed")
                    assertTrackStatus("Translation · English", "Track needed")
                    assertFalse(shows("Subtitle timing"))
                    shot("source-picker-results")
                    onNodeWithText(fileName).performClick()
                    waitUntil(timeoutMillis = 5_000) { shows("Stop") }
                    val preview = previewBounds()
                    val action = buttonBounds("Stop")
                    assertEquals(title, titleBounds())
                    assertEquals(preview, previewBounds())
                    assertEquals(done, doneBounds())
                    releaseLineUp.countDown()
                    waitUntil(timeoutMillis = 15_000) { shows("Lined up · 3.0 s earlier") }
                    assertEquals(reference.first().start, session.primary.value!!.cues.first().start, 0.05)
                    assertTrue(shows("Find subtitles"))
                    assertEquals(title, titleBounds())
                    assertEquals(null, app.subtitleSources.announcement(session.timingKey))
                    assertEquals(preview, previewBounds())
                    assertEquals(done, doneBounds())
                    assertEquals(action, buttonBounds("Undo"))
                    assertTrackStatus("Study · Japanese", "Track added")
                    assertTrackStatus("Translation · English", "Track needed")
                    shot("source-picker-timing-preview")
                    onNodeWithContentDescription("Shift subtitles earlier").performClick()
                    assertEquals(-0.1, session.offset.value, 0.0)
                    onNodeWithText("Undo").performClick()
                    waitUntil(timeoutMillis = 5_000) { shows("Original timing") }
                    assertEquals(reference.first().start + 3.0, session.primary.value!!.cues.first().start, 0.05)
                    assertEquals(preview, previewBounds())
                    assertEquals(done, doneBounds())
                    assertEquals(action, buttonBounds("Line up"))

                    onNodeWithText(otherFile).performClick()
                    waitUntil(timeoutMillis = 5_000) { shows("Lined up · 6.0 s earlier") }
                    assertEquals(otherFile, session.primary.value!!.name)
                    assertEquals(reference.first().start, session.primary.value!!.cues.first().start, 0.05)
                    assertEquals(0.0, session.offset.value, 0.0)
                    assertEquals(preview, previewBounds())
                    assertEquals(done, doneBounds())
                    assertFalse(shows(translationFile))
                    onNodeWithText("Translation · English").performClick()
                    waitUntil(timeoutMillis = 5_000) { shows(translationFile) && !shows(otherFile) }
                    assertFalse(shows(unlabeledFile))
                    onNodeWithText("Filter by language").performClick()
                    waitUntil(timeoutMillis = 5_000) { shows(otherFile) && shows(unlabeledFile) }
                    onNodeWithText(mislabeledFile).performClick()
                    waitUntil(timeoutMillis = 5_000) { session.secondary.value != null && shows("Lined up · 3.0 s earlier") }
                    assertTrue(shows(mislabeledFile))
                    assertTrackStatus("Translation · English", "Track added")
                    onNodeWithText(translationFile).performClick()
                    waitUntil(timeoutMillis = 5_000) { shows("Lined up · 2.0 s earlier") }
                    assertEquals(otherFile, session.primary.value!!.name)
                    assertEquals(translationFile, session.secondary.value!!.name)
                    val timing = app.subtitleSources.timings.get(session.timingKey, session.secondary.value!!.key)
                    assertEquals(otherFile, (timing as TrackTimings.Timing.Moved).result.against)
                    assertEquals(reference.first().start, session.secondary.value!!.cues.first().start, 0.05)
                    assertTrackStatus("Study · Japanese", "Track added")
                    assertTrackStatus("Translation · English", "Track added")
                    assertEquals(preview, previewBounds())
                    assertEquals(done, doneBounds())
                }
            } finally {
                releaseLineUp.countDown()
                server.stop(0)
            }
        }
    }

    /** A track picked by hand beats the automatic choice, and is still picked when the video's tracks load again. */
    @Test
    fun pickedTracksAreRemembered() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(
            ja = srt(1.0..3.0 to "一つ目の行。"),
            en = srt(1.0..3.0 to "The first line."),
        ) {
            val tracks = app.loadSubtitles(session.video)
            session.setTracks(tracks)
            val japanese = session.primary.value!!
            val english = session.secondary.value!!
            assertEquals("ja", japanese.language)
            assertEquals("en", english.language)

            session.selectPrimary(english)
            session.selectSecondary(null)
            session.setTracks(app.loadSubtitles(session.video))
            assertEquals(english.name, session.primary.value?.name)
            assertEquals(null, session.secondary.value)
        }
    }

    /** Back from a line's stop replays that line; back again, now it plays, goes to the line before. */
    @Test
    fun backFromAStopReplaysTheLineFirst() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(
            ja = srt(1.0..3.0 to "一つ目の行。", 5.0..7.0 to "二つ目の行。"),
            en = srt(1.0..3.0 to "The first line.", 5.0..7.0 to "The second line."),
        ) {
            session.setTracks(app.loadSubtitles(session.video))
            session.playLine(1, stopAtEnd = true)
            waitFor("the second line to stop at its end") { session.paused.value && session.position.value > 6.5 }

            session.previousLine(stopAtEnd = true)
            waitFor("the second line again") { !session.paused.value && session.lineIndex.value == 1 }
            assertTrue("replayed from its start, not ${session.position.value}", session.position.value < 5.6)

            session.previousLine(stopAtEnd = true)
            waitFor("the first line") { session.lineIndex.value == 0 && session.lineActive.value }
        }
    }

    /** With "stop at the end of every line" on, j/k stop there and h/l play on regardless. */
    @Test
    fun plainKeysPlayOnThroughTheStopAtEndSetting() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(
            ja = srt(1.0..2.0 to "一つ目の行。", 3.0..4.0 to "二つ目の行。", 5.0..6.0 to "三つ目の行。"),
            en = srt(1.0..2.0 to "The first line.", 3.0..4.0 to "The second line.", 5.0..6.0 to "The third line."),
        ) {
            app.settings.updateAutoPause(true)
            session.setTracks(app.loadSubtitles(session.video))
            session.startPlaying()

            // the setting stops playback at the end of the line it plays
            session.playLine(0, stopAtEnd = true)
            waitFor("the first line to stop at its end") { session.paused.value }

            // k: on into the second line, and stopped at the end of that one
            session.nextLine(stopAtEnd = true)
            waitFor("the second line to stop at its end") { session.paused.value && session.lineIndex.value == 1 }
            assertTrue("stopped at the end of the second line, not at ${session.position.value}", session.position.value in 3.5..4.5)

            // l: on through the third line's end, because the plain keys don't stop
            session.nextLine()
            waitFor("playback past the end of the third line") { session.position.value > 6.4 }
            assertFalse("kept playing past the third line", session.paused.value)
        }
    }

    /**
     * The stop button under the panel shows whether lines stop, a stop leaves the controls hidden,
     * and with the panel put away the line goes over the video, where pointing at a word looks it up.
     */
    @Test
    fun panelControlsAndTheLineOverTheVideo() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(
            ja = srt(1.0..3.0 to "今日は何を食べたい？", 4.0..6.0 to "勉強しましょう。"),
            en = srt(1.0..3.0 to "What do you want to eat today?", 4.0..6.0 to "Let's study."),
        ) {
            YomitanImporter(app.database).import("test.zip", {}) { dictionaryZip().inputStream() }
            val keys = PlayerKeys()
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent {
                    DesktopTheme(AppTheme.Jade) {
                        PlayerScreen(app, session, keys, onBack = {}, onOpenVideo = {})
                    }
                }
                fun stopButton(hint: String) = onAllNodesWithContentDescription(hint).fetchSemanticsNodes().isNotEmpty()
                waitUntil(timeoutMillis = 15_000) { shows("今日は何を食べたい") && stopButton("Stop at the end of each line") }

                // the stop button turns stops on, and its hint says so
                onAllNodesWithContentDescription("Stop at the end of each line").onFirst().performClick()
                waitUntil(timeoutMillis = 5_000) { stopButton("Stopping at the end of each line") }
                assertTrue(app.settings.autoPause)

                // the stop at the line's end leaves the controls hidden; a pause asked for shows them
                waitUntil(timeoutMillis = 10_000) { session.stoppedAtLine.value }
                waitForIdle()
                assertFalse("controls stayed hidden at the stop", keys.chromeVisible)
                shot("5-stopped-at-line")

                // l plays on through the stops, and the button shows that too
                session.nextLine()
                waitUntil(timeoutMillis = 5_000) { stopButton("Stops held off by H or L: click to stop again") }
                session.pause()
                waitUntil(timeoutMillis = 5_000) { keys.chromeVisible }
                shot("6-held-off")

                // the panel put away: the line over the video, and pointing at a word looks it up there
                session.playLine(0, stopAtEnd = true)
                waitUntil(timeoutMillis = 10_000) { session.stoppedAtLine.value }
                app.settings.updatePanelHidden(true)
                waitUntil(timeoutMillis = 5_000) { !shows("today") && shows("今日は何を食べたい") }
                mainClock.advanceTimeBy(500)
                shot("7-line-over-video")
                fun has(description: String) = onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty()
                fun anyControls() = keys.chromeVisible || shows("‹ Library") || has("Bring the panel back") || shows(" / ")

                // the pointer on the line, and a pause: no controls, and the line stays put
                fun lineTop() = onNodeWithText("今日は何を食べたい？").fetchSemanticsNode().boundsInRoot.top
                val before = lineTop()
                onNodeWithText("今日は何を食べたい？").performMouseInput { moveTo(center) }
                waitUntil(timeoutMillis = 5_000) { shows("to eat") }
                session.togglePause()
                session.togglePause()
                mainClock.advanceTimeBy(1_000)
                assertFalse("no controls for the line", anyControls())
                assertEquals("the line moved", before, lineTop(), 0.5f)
                assertTrue("Esc closes the lookup", keys.onDismiss != null)
                shot("8-lookup-over-video")

                // straight up across the gap into the entries, they stay; off them, they go at once
                val line = onNodeWithText("今日は何を食べたい？")
                line.performMouseInput { moveTo(Offset(center.x, -6f)) }
                line.performMouseInput { moveTo(Offset(center.x, -40f)) }
                mainClock.advanceTimeBy(1_000)
                assertTrue("the entries stayed while pointed at", shows("to eat"))
                mainClock.autoAdvance = false
                line.performMouseInput { moveTo(Offset(center.x, -400f)) }
                mainClock.advanceTimeByFrame()
                mainClock.advanceTimeByFrame()
                assertFalse("the entries went at once", shows("to eat"))
                mainClock.autoAdvance = true

                // moving about the quiet middle, beside the line and just inside the side bands: still nothing
                // (as fractions of the video's width and height)
                for ((x, y) in listOf(0.33f to 0.33f, 0.15f to 0.5f, 0.25f to 0.9f)) {
                    window().performMouseInput { moveTo(Offset(width * x, height * y)) }
                }
                mainClock.advanceTimeBy(500)
                assertFalse("no controls in the quiet area", anyControls())

                // the strip under the line brings everything up, the line clear of the bar; it all stays
                // as the pointer goes along the bar, and goes once it's back in the quiet area
                fun allControls() = keys.chromeVisible && shows("‹ Library") && has("Bring the panel back") && shows(" / ")
                val low = lineTop()
                window().performMouseInput { moveTo(Offset(width - 40f, height - 4f)) }
                waitUntil(timeoutMillis = 5_000) { allControls() }
                window().performMouseInput { moveTo(Offset(width - 200f, height - 30f)) }
                mainClock.advanceTimeBy(1_000)
                assertTrue("the controls stayed by the bar", allControls())
                val lineBottom = onNodeWithText("今日は何を食べたい？").fetchSemanticsNode().boundsInRoot.bottom
                val windowHeight = window().fetchSemanticsNode().boundsInRoot.height
                assertTrue("the line clear of the bar, at $lineBottom", lineBottom < windowHeight - 40f)
                shot("9-from-corner")
                window().performMouseInput { moveTo(Offset(width / 3f, height / 3f)) }
                waitUntil(timeoutMillis = 5_000) { !anyControls() }
                mainClock.advanceTimeBy(1_000)
                assertEquals("the line went back down", low, lineTop(), 0.5f)

                // anywhere along it, and down the sides, likewise
                for ((x, y) in listOf(0.5f to 0.995f, 0.01f to 0.5f, 0.99f to 0.3f)) {
                    window().performMouseInput { moveTo(Offset(width * x, height * y)) }
                    waitUntil(timeoutMillis = 5_000) { allControls() }
                    window().performMouseInput { moveTo(Offset(width / 3f, height / 3f)) }
                    waitUntil(timeoutMillis = 5_000) { !anyControls() }
                }

                // and the band along the top
                window().performMouseInput { moveTo(Offset(width / 2f, height * 0.2f)) }
                waitUntil(timeoutMillis = 5_000) { allControls() }
                mainClock.advanceTimeBy(500)
                val library = onNodeWithText("‹ Library").fetchSemanticsNode().boundsInRoot
                assertTrue("Library top right, not at $library", library.right > 1300f && library.top < 100f)
                shot("10-from-top")
                window().performMouseInput { moveTo(Offset(width / 2f, height / 2f)) }
                waitUntil(timeoutMillis = 5_000) { !anyControls() }

                // the panel button brings the panel back
                window().performMouseInput { moveTo(Offset(width - 40f, height - 4f)) }
                waitUntil(timeoutMillis = 5_000) { has("Bring the panel back") }
                onNodeWithContentDescription("Bring the panel back").performClick()
                waitUntil(timeoutMillis = 5_000) { !app.settings.panelHidden }
                waitUntil(timeoutMillis = 5_000) { stopButton("Stopping at the end of each line") }
            }
        }
    }

    /** A short line with a long translation: peeking shows all of the English, in the panel and over the video. */
    @Test
    fun peekFitsALongTranslation() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        val english = "Yes, of course I remember it, it was the summer we spent at my grandmother's house by the sea, " +
            "the one with the blue door and the garden full of tomatoes that nobody ever managed to finish eating."
        fixture(ja = srt(1.0..4.0 to "はい。"), en = srt(1.0..4.0 to english)) {
            val keys = PlayerKeys()
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent {
                    DesktopTheme(AppTheme.Jade) {
                        PlayerScreen(app, session, keys, onBack = {}, onOpenVideo = {})
                    }
                }
                waitUntil(timeoutMillis = 15_000) { shows("はい") }
                session.pause()
                fun fits(): Boolean {
                    val layouts = mutableListOf<TextLayoutResult>()
                    onNodeWithText(english).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                    return layouts.single().let { !it.hasVisualOverflow && it.layoutInput.text.text == english }
                }
                keys.peeking = true
                waitUntil(timeoutMillis = 5_000) { shows(english) }
                mainClock.advanceTimeBy(500)
                assertTrue("the English fits the panel", fits())
                shot("12-peek-panel")

                app.settings.updatePanelHidden(true)
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(english).fetchSemanticsNodes().size == 1 }
                mainClock.advanceTimeBy(500)
                assertTrue("the English fits over the video", fits())
                shot("13-peek-over-video")
                keys.peeking = false
            }
        }
    }

    /** Arabic from a windows-1256 file (as subtitle sites hand them out) reads as Arabic, right to left. */
    @Test
    fun arabicFromAnOldCodePage() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        val arabic = "مرحبا، كيف حالك اليوم؟"
        val file = srt(1.0..4.0 to arabic, 5.0..8.0 to "هذا ليس ما قصدته.").toByteArray(charset("windows-1256"))
        fixture(ja = srt(1.0..4.0 to "今日は何を食べたい？", 5.0..8.0 to "そんなこと言ってないよ。"), en = srt(), others = mapOf("Lesson 01.ar.srt" to file)) {
            app.settings.updatePeekLanguage("ar")
            val keys = PlayerKeys()
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent {
                    DesktopTheme(AppTheme.Jade) {
                        PlayerScreen(app, session, keys, onBack = {}, onOpenVideo = {})
                    }
                }
                waitUntil(timeoutMillis = 15_000) { shows("今日は") }
                assertEquals(arabic, session.secondary.value?.cues?.first()?.text)
                session.pause()
                keys.peeking = true
                waitUntil(timeoutMillis = 5_000) { shows(arabic) }
                mainClock.advanceTimeBy(500)
                shot("14-arabic-peek-panel")
                app.settings.updatePanelHidden(true)
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(arabic).fetchSemanticsNodes().size == 1 }
                mainClock.advanceTimeBy(500)
                shot("15-arabic-peek-over-video")
                keys.peeking = false
                app.settings.updatePanelHidden(false)

                // Arabic as the line itself, the way someone studying it would see it
                session.selectPrimary(session.tracks.value.first { it.language == "ar" })
                waitUntil(timeoutMillis = 5_000) { shows(arabic) }
                mainClock.advanceTimeBy(500)
                shot("16-arabic-line-panel")
                app.settings.updatePanelHidden(true)
                mainClock.advanceTimeBy(500)
                shot("17-arabic-line-over-video")
            }
        }
    }

    /**
     * Over the seek bar, the time and then a picture from that point show; dragging shows the
     * dragged-to point's, and letting go seeks there. No mpv for them is open before.
     */
    @Test
    fun seekBarPreview() {
        assumeTrue("set MIZUNE_TEST_VIDEO", videoSource?.isFile == true)
        fixture(ja = srt(1.0..2.0 to "一つ目の行。"), en = srt(1.0..2.0 to "The first line.")) {
            runDesktopComposeUiTest(width = 1440, height = 860) {
                setContent {
                    DesktopTheme(AppTheme.Jade) {
                        PlayerScreen(app, session, PlayerKeys(), onBack = {}, onOpenVideo = {})
                    }
                }
                waitUntil(timeoutMillis = 15_000) { session.player.videoHeight.value > 0 && !session.paused.value }
                session.pause()
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithContentDescription("Seek").fetchSemanticsNodes().isNotEmpty() }
                val duration = session.duration.value
                assertFalse("previews open before the seek bar is pointed at", session.previews.isOpen)
                // each point's picture is a new one
                fun hoverFor(fraction: Float, name: String) {
                    val made = session.previews.made
                    onNodeWithContentDescription("Seek").performMouseInput { moveTo(Offset(width * fraction, height / 2f)) }
                    waitUntil(timeoutMillis = 10_000) { session.previews.made > made && !session.previews.isMaking }
                    waitForIdle()
                    shot(name)
                }

                hoverFor(0.3f, "18-seek-preview-hover")
                assertTrue(session.previews.isOpen)
                // kept inside the bar's end
                hoverFor(0.97f, "18-seek-preview-end")
                hoverFor(0.01f, "18-seek-preview-start")

                val made = session.previews.made
                onNodeWithContentDescription("Seek").performMouseInput {
                    moveTo(Offset(width * 0.2f, height / 2f))
                    press()
                    moveTo(Offset(width * 0.45f, height / 2f))
                    moveTo(Offset(width * 0.7f, height / 2f))
                }
                waitUntil(timeoutMillis = 10_000) { session.previews.made > made && !session.previews.isMaking }
                waitForIdle()
                shot("18-seek-preview-drag")
                onNodeWithContentDescription("Seek").performMouseInput { release() }
                waitUntil(timeoutMillis = 5_000) { kotlin.math.abs(session.position.value - duration * 0.7) < duration * 0.01 }
            }
        }
    }
}
