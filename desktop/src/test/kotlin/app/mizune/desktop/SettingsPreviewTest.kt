package app.mizune.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.mizune.anki.AnkiConnect
import app.mizune.anki.CardFormat
import app.mizune.anki.CardSource
import app.mizune.dictionary.YomitanImporter
import app.mizune.ui.AppTheme
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.prefs.Preferences
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

/**
 * The preview beside each settings pane, in a light theme and a dark one, with the Anki card
 * drawn from a stand-in AnkiConnect's note type. MIZUNE_TEST_SHOTS keeps a picture of each.
 */
@OptIn(ExperimentalTestApi::class)
class SettingsPreviewTest {
    private val shots = System.getenv("MIZUNE_TEST_SHOTS")?.let(::File)?.apply { mkdirs() }
    private val node = "app/mizune-test-previews"

    /**
     * AnkiConnect with three decks and a made-up note type, whose cards have a script, furigana and a hint,
     * and whose styling imports a stylesheet from Anki's media folder.
     */
    private class FakeAnkiConnect {
        val noteType = "Test sentences"
        val fields = listOf("Sentence", "Word", "Reading", "Meaning", "Picture", "Audio")
        val versionRequests = AtomicInteger()
        private val front = """<div class="sentence">{{Sentence}}</div><script>document.body.classList.add("ran")</script>"""
        private val back = """{{FrontSide}}
            <hr id=answer>
            <div class="word">{{furigana:Word}}</div>
            {{#Meaning}}<div class="meaning">{{Meaning}}</div>{{/Meaning}}
            <div class="media">{{Picture}}{{Audio}}</div>
            <div class="reading">{{hint:Reading}}</div>"""
        private val css = """
            @import url("_test_sentences.css");
            :root { --accent: #c2410c; }
            .card { font-family: "Hiragino Mincho ProN", "Yu Mincho", serif; font-size: 22px; text-align: center; color: #222; background-color: #fdfbf5; }
            .card.nightMode { color: #eeeeee; background-color: #20242b; }
            .sentence b { color: var(--accent); }
            .word { font-size: 1.6em; margin: 6px 0 10px; }
            .meaning { font-size: 15px; text-align: left; border-left: 3px solid var(--accent); padding-left: 10px; margin: 0 auto 12px; max-width: 320px; }
            .meaning ol { margin: 0; padding-left: 20px; }
            .media { display: flex; justify-content: center; align-items: center; gap: 8px; }
            .media img { max-width: 220px; border-radius: 6px; }
            .reading { font-size: 14px; margin-top: 8px; }
            a.hint { color: var(--accent); }
        """
        private val media = mapOf(
            "_test_sentences.css" to ".reading > a.hint { display: block; border: 1px dashed var(--accent); padding: 6px 10px; margin: 0 auto; max-width: 200px; }",
        )
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                val request = JSONObject(exchange.requestBody.readBytes().toString(Charsets.UTF_8))
                if (request.getString("action") == "version") versionRequests.incrementAndGet()
                val result: Any = when (request.getString("action")) {
                    "version" -> 6
                    "deckNames" -> JSONArray(listOf("Mining", "Study", "Extra"))
                    "findNotes" -> JSONArray()
                    "modelNames" -> JSONArray(listOf("Basic", noteType))
                    "modelFieldNames" -> JSONArray(fields)
                    "modelTemplates" -> JSONObject().put("Card 1", JSONObject().put("Front", front).put("Back", back))
                    "modelStyling" -> JSONObject().put("css", css)
                    "retrieveMediaFile" -> media[request.getJSONObject("params").getString("filename")]
                        ?.let { java.util.Base64.getEncoder().encodeToString(it.toByteArray()) } ?: false
                    else -> error("unexpected ${request.getString("action")}")
                }
                val body = JSONObject().put("result", result).put("error", JSONObject.NULL).toString().toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }
        val url = "http://127.0.0.1:${server.address.port}"
        fun stop() = server.stop(0)
    }

    /** A Yomitan zip with 天気 in it, so the lookup and the card have a word to show. */
    private fun dictionaryZip(title: String, terms: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun put(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name)); zip.write(content.toByteArray()); zip.closeEntry()
            }
            put("index.json", """{"title":"$title","revision":"1","format":3}""")
            if (terms) put("term_bank_1.json", """[["天気","てんき","n","",0,["weather","the elements"],1,""],["今日","きょう","n","",0,["today"],2,""]]""")
            else put("term_meta_bank_1.json", """[["天気","freq",{"value":812,"displayValue":"812"}]]""")
        }
        return out.toByteArray()
    }

    /** Lets the clock and what's off on other threads (AnkiConnect, the dictionaries) catch up. */
    private fun ComposeUiTest.settle(ms: Long = 600, until: () -> Boolean = { true }) {
        val deadline = System.currentTimeMillis() + 10_000
        var waited = 0L
        while (waited < ms || !until()) {
            check(System.currentTimeMillis() < deadline) { "timed out" }
            mainClock.advanceTimeBy(50)
            Thread.sleep(10)
            waited += 50
        }
    }

    /** Whether the Anki pane's card is drawn with the note type's own look: the only time it has no caption. */
    private fun ComposeUiTest.ownLook() =
        has("Card front".uppercase()) && !has("Anki's plain look", substring = true) && !has("Choose a note type", substring = true)

    private fun ComposeUiTest.has(text: String, substring: Boolean = false) =
        onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun shortLoopbackAddressReachesAnkiConnect() {
        val anki = FakeAnkiConnect()
        try {
            val address = anki.url.replace("127.0.0.1", "127.1")
            assertEquals(6, AnkiConnect(address).version())
        } finally {
            anki.stop()
        }
    }

    @Test
    fun onlyCompleteAnkiAddressesAreSaved() {
        val dir = Files.createTempDirectory("mizune-anki").toFile()
        val node = "app/${dir.name}"
        val anki = FakeAnkiConnect()
        val other = FakeAnkiConnect()
        val settings = Settings(node).apply {
            updateAnkiEnabled(true)
            updateAnkiUrl("http://")
            updateAnkiNoteType(anki.noteType)
            updateAnkiDeck("Mining")
        }
        val app = DesktopApp(dir, File(dir, "cache"), settings)
        try {
            runDesktopComposeUiTest(width = 1100, height = 760) {
                mainClock.autoAdvance = false
                setContent {
                    rememberDeckWords(app, null)
                    DesktopTheme(AppTheme.Jade) { SettingsChrome(app, SettingsPane.Anki, onPane = {}, onBack = {}) }
                }
                settle { has("Enter an HTTP or HTTPS address for AnkiConnect.") }
                onNodeWithText("http://").performTextReplacement(anki.url)
                settle(1000) { has("Connected") }
                assertEquals(anki.url, Settings(node).ankiUrl)
                assertTrue(has("Deck"))
                val requests = anki.versionRequests.get()

                onNodeWithText(anki.url).performTextReplacement("http://")
                settle(1000)
                assertTrue(has("Enter an HTTP or HTTPS address for AnkiConnect."))
                onNodeWithText("Retry").assertIsNotEnabled().performClick()
                assertFalse(has("Deck"))
                settle(1000)
                assertEquals(anki.url, Settings(node).ankiUrl)
                assertEquals(requests, anki.versionRequests.get())

                // A valid edit still has to wait for the pause before it becomes the saved address.
                onNodeWithText("http://").performTextReplacement(other.url)
                settle(150)
                onNodeWithText("Retry").assertIsNotEnabled().performClick()
                assertFalse(has("Note type"))
                assertEquals(anki.url, Settings(node).ankiUrl)
                assertEquals(0, other.versionRequests.get())

                settle(1000) { has("Connected") }
                assertEquals(other.url, Settings(node).ankiUrl)
                assertTrue(has("Deck"))
                onNodeWithText("Retry").assertIsEnabled().performClick()
                settle { other.versionRequests.get() == 2 }
                assertEquals(requests, anki.versionRequests.get())
            }
        } finally {
            app.close()
            anki.stop()
            other.stop()
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }

    @Test
    fun eachPaneHasItsPreview() {
        val dir = Files.createTempDirectory("mizune-previews").toFile()
        Preferences.userRoot().node(node).removeNode()
        val anki = FakeAnkiConnect()
        val settings = Settings(node).apply {
            updateLibraryRoot(dir.path)
            updateAnkiEnabled(true)
            updateAnkiUrl(anki.url)
            updateAnkiNoteType(anki.noteType)
            updateAnkiDeck("Mining")
            updateAnkiTags("mizune sentences")
            updateAnkiImageAnimated(false)
            saveCardFormat(
                CardFormat(
                    anki.noteType,
                    mapOf(
                        "Sentence" to CardSource.SentenceBold, "Word" to CardSource.WordFurigana, "Reading" to CardSource.Reading,
                        "Meaning" to CardSource.Definition, "Picture" to CardSource.Screenshot, "Audio" to CardSource.SentenceAudio,
                    ),
                ),
            )
        }
        val app = DesktopApp(File(dir, ".data").apply { mkdirs() }, File(dir, ".cache"), settings)
        YomitanImporter(app.database).import("Sample terms.zip", {}) { dictionaryZip("Sample terms", true).inputStream() }
        YomitanImporter(app.database).import("Sample counts.zip", {}) { dictionaryZip("Sample counts", false).inputStream() }
        try {
            runDesktopComposeUiTest(width = 1440, height = 900) {
                // the scenes move for ever, so time moves only when told to
                mainClock.autoAdvance = false
                var pane by mutableStateOf(SettingsPane.General)
                var theme by mutableStateOf(AppTheme.Celadon)
                setContent {
                    DesktopTheme(theme) { SettingsChrome(app, pane, onPane = { pane = it }, onBack = {}) }
                }
                settle { has("Preview") }
                for (t in listOf(AppTheme.Celadon, AppTheme.Jade)) {
                    theme = t
                    for (entry in SettingsPane.entries) {
                        pane = entry
                        when (entry) {
                            SettingsPane.Dictionaries -> settle { has("Sample terms") && has("Sample counts") }
                            SettingsPane.Anki -> settle { ownLook() }
                            else -> settle()
                        }
                        // About has nothing to preview
                        assertTrue(entry.name, has("Preview") == (entry != SettingsPane.About))
                        shots?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "preview-${entry.name.lowercase()}-${t.name.lowercase()}.png")) }
                    }
                }
                pane = SettingsPane.Playback
                settle()
                fun openColour() {
                    onNodeWithContentDescription("Most common word colour").performClick()
                    settle(300)
                }
                openColour()
                onNodeWithContentDescription("Rose").performClick()
                settle(300)
                assertEquals(0xFFADBF, settings.frequencyPalette.overrides.first())
                openColour()
                onNodeWithText("#FFADBF").performTextReplacement("#AB1234")
                settle(100)
                onNodeWithText("Apply").performClick()
                settle(300)
                assertEquals(0xAB1234, settings.frequencyPalette.overrides.first())
                openColour()
                onNodeWithText("Use theme default").performClick()
                settle(300)
                assertEquals(null, settings.frequencyPalette.overrides.first())

                assertTrue(settings.highlightWithAnki)
                settle { has("Follow card deck") }
                onNodeWithText("Highlight words with Anki").performClick()
                settle(300)
                assertFalse(has("Decks to check"))
                onNodeWithText("Highlight words with Anki").performClick()
                settle { has("Follow card deck") }
                assertTrue(settings.matureOnly)
                onNodeWithText("Mature cards only").performClick()
                settle(300)
                assertFalse(Settings(node).matureOnly)
                onNodeWithText("Mature cards only").performClick()
                settle(300)
                assertTrue(Settings(node).matureOnly)
                onNodeWithContentDescription("Decks to check").performClick()
                settle(300)
                onNodeWithText("Study").performClick()
                onNodeWithText("Extra").performClick()
                onAllNodesWithText("Mining").onLast().performClick()
                settle(300)
                assertEquals(setOf("Study", "Extra"), settings.decksToCheck)
                assertEquals("Mining", settings.cardTarget().deck)
                assertEquals(settings.decksToCheck, Settings(node).decksToCheck)
                onAllNodesWithText("Follow card deck").onLast().performClick()
                settle(300)
                assertEquals(setOf("Mining"), settings.decksToCheck)
                shots?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "preview-mature.png")) }
                // the card's drawn without a caption, and its hint is named for its field, as in Anki
                pane = SettingsPane.Anki
                settle { ownLook() }
                assertFalse(has("Decks to check"))
                assertFalse(has("Drawn with", substring = true))
                // a hint opens on a click (the pane's field list has the name too, to the left)
                val named = onAllNodesWithText("Reading").fetchSemanticsNodes().size
                onAllNodesWithText("Reading").onLast().performMouseInput { click(center) }
                settle(300)
                // the link gives way to what it hid
                assertEquals(named - 1, onAllNodesWithText("Reading").fetchSemanticsNodes().size)
                shots?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "preview-anki-hint.png")) }

                // a keyboard row pointed at lights its keys, and the caption names them
                theme = AppTheme.Celadon
                pane = SettingsPane.Keyboard
                settle()
                onNodeWithText("Play / pause").performMouseInput { moveTo(center) }
                settle(300)
                assertTrue(has("Space: Play / pause"))
                shots?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "preview-keyboard-row.png")) }

                // the player stopped at a line's end, having copied it
                settings.updateAutoPause(true)
                settings.updateCopyLines(true)
                pane = SettingsPane.Playback
                settle(1900)
                shots?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "preview-playback-stopped.png")) }
                // the peek line, held
                pane = SettingsPane.General
                settle(3000)
                shots?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "preview-general-peeking.png")) }
                // with AnkiConnect not answering, Anki's plain look; with cards off, the card greyed
                pane = SettingsPane.Anki
                settings.updateAnkiUrl("http://127.0.0.1:9")
                settle { has("Anki's plain look", substring = true) }
                shots?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "preview-anki-plain.png")) }
                settings.updateAnkiEnabled(false)
                settle { has("Anki cards are off.") }
                shots?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "preview-anki-off.png")) }
            }
            // without the room, no preview
            runDesktopComposeUiTest(width = 1100, height = 760) {
                mainClock.autoAdvance = false
                setContent { DesktopTheme(AppTheme.Celadon) { SettingsChrome(app, SettingsPane.Appearance, onPane = {}, onBack = {}) } }
                settle()
                assertTrue(!has("Preview"))
                // and the size's own preview is back under its slider
                shots?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "preview-narrow.png")) }
            }
        } finally {
            anki.stop()
            Preferences.userRoot().node(node).removeNode()
        }
    }
}
