package app.mizune.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.mizune.ui.AppTheme
import app.mizune.anki.CardFormats
import app.mizune.anki.CardSource
import app.mizune.anki.MizuneNoteType
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.prefs.Preferences
import javax.imageio.ImageIO

/** Every step of the welcome renders, light and dark; MIZUNE_TEST_SHOTS keeps a picture of each. */
@OptIn(ExperimentalTestApi::class)
class OnboardingTest {
    private val shots = System.getenv("MIZUNE_TEST_SHOTS")?.let(::File)?.apply { mkdirs() }

    @Test
    fun everyStepRenders() {
        val dir = Files.createTempDirectory("mizune-onboarding").toFile()
        File(dir, "Videos/Show").mkdirs()
        listOf("Episode 1.mkv", "Episode 2.mkv").forEach { File(dir, "Videos/Show/$it").writeText("") }
        val node = "app/mizune-test-onboarding"
        Preferences.userRoot().node(node).removeNode()
        val settings = Settings(node).apply { updateAnkiUrl("http://127.0.0.1:9") }
        // nobody who'd chosen a library before is welcomed again
        assertTrue(!settings.onboarded)
        val app = DesktopApp(File(dir, ".data").apply { mkdirs() }, File(dir, ".cache"), settings)
        val headlines = mapOf(
            OnboardingStep.Welcome to "Welcome to Mizune",
            OnboardingStep.Look to "Pick a look",
            OnboardingStep.Peek to "Peek in your language",
            OnboardingStep.Videos to "Where do your videos live?",
            OnboardingStep.Dictionaries to "Your dictionaries",
            OnboardingStep.Anki to "Make flashcards with Anki",
            OnboardingStep.Words to "Word highlighting",
            OnboardingStep.Browser to "Mizune in your browser",
            OnboardingStep.Done to "You're all set!",
        )
        try {
            runDesktopComposeUiTest(width = 1100, height = 720) {
                // the mascot bobs for ever, so time moves only when told to
                mainClock.autoAdvance = false
                var step by mutableStateOf(OnboardingStep.Welcome)
                var theme by mutableStateOf(AppTheme.Celadon)
                setContent {
                    DesktopTheme(theme) {
                        key(step) { Onboarding(app, onFinish = {}, start = step) }
                    }
                }
                fun shoot(name: String) {
                    mainClock.advanceTimeBy(900)
                    shots?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "onboarding-$name.png")) }
                }
                OnboardingStep.entries.forEach {
                    step = it
                    if (it == OnboardingStep.Videos) settings.updateLibraryRoot(File(dir, "Videos").path)
                    mainClock.advanceTimeBy(600)
                    assertTrue(it.name, onAllNodesWithText(headlines.getValue(it)).fetchSemanticsNodes().isNotEmpty())
                    shoot(it.name.lowercase())
                }
                // the peek step offers picture reading separately; no peeking turns it off
                step = OnboardingStep.Peek
                mainClock.advanceTimeBy(600)
                assertTrue(onAllNodes(hasText("Japanese") and hasClickAction()).fetchSemanticsNodes().isEmpty())
                onNodeWithText("Thai").performClick()
                mainClock.advanceTimeBy(300)
                assertEquals("th", settings.peekLanguage)
                assertTrue(onAllNodesWithText("To peek in Thai", substring = true).fetchSemanticsNodes().isNotEmpty())
                assertTrue(onAllNodesWithText("Text subtitles work without a download", substring = true).fetchSemanticsNodes().isNotEmpty())
                shoot("peek-thai")
                onNodeWithText("No peeking").performClick()
                mainClock.advanceTimeBy(300)
                assertNull(settings.peekLanguage)
                assertTrue(settings.peekLanguageChosen)
                onNode(hasText("English") and hasClickAction()).performClick()
                theme = AppTheme.Jade
                step = OnboardingStep.Peek
                mainClock.advanceTimeBy(600)
                shoot("peek-dark")
                step = OnboardingStep.Dictionaries
                mainClock.advanceTimeBy(600)
                shoot("dictionaries-dark")
                step = OnboardingStep.Done
                mainClock.advanceTimeBy(100)
                shoot("done-dark")
            }
        } finally {
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }

    @Test
    fun highlightingUsesTheChosenDecksWithoutMovingNewCards() {
        ankiStep(listOf("Mizune"), listOf("Mizune", "Study")) { settings, _ ->
            onNodeWithText("Continue").performClick()
            waitFor { onAllNodesWithText("Follow card deck").fetchSemanticsNodes().isNotEmpty() }
            shoot("words-connected")
            onNodeWithText("Follow card deck").performClick()
            mainClock.advanceTimeBy(500)
            onNodeWithText("Select all decks").performClick()
            assertEquals(setOf("Mizune", "Study"), settings.decksToCheck)
            assertEquals("Mizune", settings.ankiDeck)
            onNodeWithText("Mizune").performClick()
            assertEquals(setOf("Study"), settings.decksToCheck)
            settings.reloadShared()
            assertTrue(settings.highlightWithAnki)
            assertEquals(setOf("Study"), settings.decksToCheck)
            settings.updateHighlightWithAnki(false)
            settings.reloadShared()
            assertTrue(!settings.highlightWithAnki)
        }
    }

    @Test
    fun ankiStepSetsUpCards() {
        // nothing chosen: Mizune's own note type and deck are made in Anki once cards are on
        ankiStep(listOf("Basic", "Japanese sentences"), listOf("Default")) { settings, made ->
            waitFor { onAllNodesWithText("Mizune made a deck for them in Anki, called Mizune.").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(listOf("createModel Mizune", "createDeck Mizune"), made)
            val target = settings.cardTarget()
            assertEquals("Mizune", target.deck)
            assertEquals(CardSource.SentenceBold, target.format.fields["Sentence"])
            assertTrue(onAllNodesWithText("Note type").fetchSemanticsNodes().isEmpty())
            shoot("anki-mizune")
        }
        // a collection that has them already: nothing's made
        ankiStep(listOf("Basic", "Mizune"), listOf("Default", "Mizune")) { _, made ->
            waitFor { onAllNodesWithText("They go in the Mizune deck.").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(emptyList<String>(), made)
        }
    }

    @Test
    fun ankiStepSaysHowToSetAnkiUp() {
        val dir = Files.createTempDirectory("mizune-onboarding-anki").toFile()
        val node = "app/mizune-test-onboarding-anki"
        Preferences.userRoot().node(node).removeNode()
        // nothing listens here
        val port = java.net.ServerSocket(0).use { it.localPort }
        try {
            val settings = Settings(node).apply { updateAnkiUrl("http://127.0.0.1:$port") }
            // cards are on from the start, and the question's asked with Anki closed too
            assertTrue(settings.ankiEnabled)
            val app = DesktopApp(File(dir, ".data").apply { mkdirs() }, File(dir, ".cache"), settings)
            runDesktopComposeUiTest(width = 1100, height = 760) {
                mainClock.autoAdvance = false
                setContent { DesktopTheme(AppTheme.Celadon) { Onboarding(app, onFinish = {}, start = OnboardingStep.Anki) } }
                waitFor { onAllNodesWithText("Anki isn't answering").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText("Make Anki cards").assertExists()
                onNodeWithText("2055492159").assertExists()
                onNodeWithText("Open Anki").assertExists()
                shoot("anki-setup")
            }
        } finally {
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }

    /**
     * The Anki step against a stand-in AnkiConnect with [noteTypes] and [decks], cards turned on;
     * [check] is also given what the step made in Anki.
     */
    private fun ankiStep(noteTypes: List<String>, decks: List<String>, check: ComposeUiTest.(Settings, List<String>) -> Unit) {
        val dir = Files.createTempDirectory("mizune-onboarding-anki").toFile()
        val node = "app/mizune-test-onboarding-anki"
        Preferences.userRoot().node(node).removeNode()
        val made = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = fakeAnki(noteTypes.toMutableList(), decks.toMutableList(), made)
        try {
            // cards turned off here, to see that nothing's made in Anki until they're on
            val settings = Settings(node).apply { updateAnkiUrl("http://127.0.0.1:${server.address.port}"); updateAnkiEnabled(false) }
            val app = DesktopApp(File(dir, ".data").apply { mkdirs() }, File(dir, ".cache"), settings)
            runDesktopComposeUiTest(width = 1100, height = 720) {
                mainClock.autoAdvance = false
                setContent { DesktopTheme(AppTheme.Celadon) { Onboarding(app, onFinish = {}, start = OnboardingStep.Anki) } }
                // off, the question's there, and nothing's made in Anki
                waitFor { onAllNodesWithText("Turn them on whenever you like, under Settings › Anki.").fetchSemanticsNodes().isNotEmpty() }
                mainClock.advanceTimeBy(500)
                assertEquals(emptyList<String>(), made.toList())
                settings.updateAnkiEnabled(true)
                waitFor { onAllNodesWithText("Anki is open and ready").fetchSemanticsNodes().isNotEmpty() }
                check(settings, made)
            }
        } finally {
            server.stop(0)
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }

    private fun ComposeUiTest.waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < until) { "timed out" }
            mainClock.advanceTimeBy(100)
            Thread.sleep(20)
        }
    }

    private fun ComposeUiTest.shoot(name: String) {
        mainClock.advanceTimeBy(900)
        shots?.let { ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "onboarding-$name.png")) }
    }

    /** Answers the few AnkiConnect calls the welcome makes, noting in [made] what it makes. */
    private fun fakeAnki(noteTypes: MutableList<String>, decks: MutableList<String>, made: MutableList<String>): HttpServer {
        val fields = mapOf(
            "Japanese sentences" to CardFormats.JapaneseSentencesPlus.fields.keys.toList(),
            "Vocab" to listOf("Word", "Meaning", "Sentence"),
            "Mizune" to MizuneNoteType.fields,
        )
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            try {
                val request = JSONObject(exchange.requestBody.readBytes().toString(Charsets.UTF_8))
                val params = request.optJSONObject("params")
                val result: Any = when (val action = request.getString("action")) {
                    "version" -> 6
                    "deckNames" -> JSONArray(decks)
                    "modelNames" -> JSONArray(noteTypes)
                    "modelFieldNames" -> JSONArray(fields[params.getString("modelName")].orEmpty())
                    "createModel" -> params.getString("modelName").also { noteTypes += it; made += "$action $it" }
                    "createDeck" -> params.getString("deck").also { decks += it; made += "$action $it" }
                    else -> JSONObject.NULL
                }
                val body = JSONObject().put("result", result).put("error", JSONObject.NULL).toString().toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            } finally { exchange.close() }
        }
        server.start()
        return server
    }
}
