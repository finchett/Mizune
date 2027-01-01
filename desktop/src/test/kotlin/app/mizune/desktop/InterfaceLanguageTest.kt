package app.mizune.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import app.mizune.dictionary.DictionaryCatalog
import app.mizune.subs.ImageSubtitles
import app.mizune.subs.SubtitleFiles
import app.mizune.ui.AppTheme
import app.mizune.ui.InterfaceLanguage
import app.mizune.ui.languageLabel
import app.mizune.ui.suggestedDictionary
import app.mizune.ui.tr
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.prefs.Preferences
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class InterfaceLanguageTest {
    @Test fun languageFallbackAndParameters() {
        assertEquals("es", InterfaceLanguage.resolve(null, listOf("ja-JP", "es-419", "en-US")))
        assertEquals("ar", InterfaceLanguage.resolve(null, listOf("ar-EG-u-nu-arab", "en-US")))
        assertEquals("zh", InterfaceLanguage.resolve(null, listOf("zh-Hant-HK", "en-GB")))
        assertEquals("pt", InterfaceLanguage.resolve(null, listOf("pt_PT")))
        assertEquals("id", InterfaceLanguage.resolve(null, listOf("in-ID")))
        assertEquals("en", InterfaceLanguage.resolve("en", listOf("es")))
        assertEquals("ar", InterfaceLanguage.resolve("ar-EG", listOf("es")))
        assertEquals("fr", InterfaceLanguage.resolve("ja", listOf("fr-CA")))
        assertEquals("en", InterfaceLanguage.resolve(null, listOf("ja", "sr-Latn-RS")))
        val old = InterfaceLanguage.current
        try {
            InterfaceLanguage.current = "es"
            assertEquals("Japonés", languageLabel("ja"))
            assertEquals("Untranslated", tr("Untranslated"))
            assertEquals("Versión {1}", tr("Version {0}", "{1}"))
            val arg = Regex("""\{\d+}""")
            fun arguments(s: String) = arg.findAll(s).map { it.value }.sorted().toList()
            fun catalogue(code: String): JSONObject {
                val url = requireNotNull(javaClass.getResource("/app/mizune/i18n/$code.json")) { "Missing $code catalogue" }
                return JSONObject(url.readText())
            }
            val keys = catalogue("es").keySet()
            for (code in InterfaceLanguage.options.keys - "en") {
                val entries = catalogue(code)
                assertEquals(code, keys, entries.keySet())
                InterfaceLanguage.current = code
                for (key in keys) {
                    val value = entries.getString(key)
                    assertTrue("$code $key", value.isNotBlank())
                    assertEquals("$code $key", arguments(key), arguments(value))
                    assertEquals("$code $key", value, tr(key))
                }
            }
        } finally {
            InterfaceLanguage.current = old
        }
    }

    @Test fun allInterfaceLanguagesOfferTextPeekingAndIndependentDictionarySuggestions() {
        assertEquals("en es ar de fr hi hu id it ko nl pl pt ru sl sv th tr uk vi zh".split(' ').toSet(), InterfaceLanguage.options.keys)
        assertEquals(SubtitleFiles.LANGUAGES.map { it.code }.toSet() - "ja", InterfaceLanguage.options.keys)
        assertEquals(SubtitleFiles.LANGUAGES.map { it.code }.toSet(), PEEKS.keys)
        assertEquals("pt-BR", InterfaceLanguage.tag("pt"))
        assertEquals("zh-Hans", InterfaceLanguage.tag("zh"))
        val old = InterfaceLanguage.current
        try {
            for (code in InterfaceLanguage.options.keys) {
                InterfaceLanguage.current = code
                assertEquals(if (code == "ar") LayoutDirection.Rtl else LayoutDirection.Ltr, InterfaceLanguage.direction)
                assertTrue(BrowserHost.FIREFOX_STORE.endsWith("?lang=$code"))
                val chrome = if (code == "zh") "zh-CN" else InterfaceLanguage.tag(code)
                assertTrue(BrowserHost.CHROME_STORE.endsWith("?hl=$chrome"))
                assertEquals("es", suggestedDictionary("es", code).language)
            }
            for (code in listOf("hu", "sl", "sv")) {
                assertEquals(code, suggestedDictionary(code, "en").language)
                assertEquals(code, suggestedDictionary(null, code).language)
                assertNull(ImageSubtitles.model(code))
            }
            assertEquals(DictionaryCatalog.ENGLISH, suggestedDictionary("ar", "th"))
        } finally {
            InterfaceLanguage.current = old
        }
    }

    @Test fun switchBeforeSetupAndKeepExplicitChoices() {
        val dir = Files.createTempDirectory("mizune-language").toFile()
        val node = "app/${dir.name}"
        val settings = Settings(node).apply {
            updateAnkiEnabled(false)
            updateAnkiUrl("http://127.0.0.1:8766")
            updateAnkiDeck("Test deck")
            updateAnkiNoteType("Test note type")
        }
        val app = DesktopApp(dir, File(dir, "cache"), settings)
        val old = InterfaceLanguage.current
        try {
            InterfaceLanguage.current = settings.displayLanguage
            androidx.compose.ui.test.runDesktopComposeUiTest(width = 1050, height = 730) {
                mainClock.autoAdvance = false
                setContent { DesktopTheme(AppTheme.Jade) { Onboarding(app, onFinish = {}) } }
                fun advance() = mainClock.advanceTimeBy(800)
                fun click(text: String) {
                    onNodeWithText(text).performClick()
                    advance()
                }
                fun shot(name: String) {
                    System.getenv("MIZUNE_TEST_SHOTS")?.let {
                        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(it, "es-$name.png"))
                    }
                }
                advance()
                val system = tr("System") + " · " + InterfaceLanguage.options.getValue(settings.deviceLanguage)
                click(system)
                onAllNodes(hasScrollAction()).onLast().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1800f) }
                advance()
                onNodeWithText("Español").assertIsDisplayed()
                click("Español")
                assertEquals("es", settings.uiLanguage)
                shot("welcome")
                click("Empezar")
                click("Continuar")
                assertEquals("es", settings.peekLanguage)
                shot("peek")
                click("Sin traducción")
                click("Continuar")
                click("Saltar por ahora")
                onNodeWithText("Tus diccionarios").assertExists()
                onNodeWithText("JMdict · Español").assertExists()
                shot("dictionaries")
            }
            assertEquals("es", Settings(node).uiLanguage)
            settings.updateUiLanguage("en")
            assertNull(Settings(node).peekLanguage)
            assertEquals("ja", settings.targetLanguage)
            assertEquals("Test deck", settings.ankiDeck)
            assertEquals("Test note type", settings.ankiNoteType)
            assertEquals("http://127.0.0.1:8766", settings.ankiUrl)
            assertTrue(!settings.ankiEnabled)
            settings.updateUiLanguage(null)
            assertNull(Settings(node).uiLanguage)
        } finally {
            InterfaceLanguage.current = old
            app.close()
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }

    @Test fun captureWelcomeAndFirstUseForEveryLanguage() {
        val path = System.getenv("MIZUNE_TEST_LOCALE_SHOTS")
        assumeTrue("Set MIZUNE_TEST_LOCALE_SHOTS to a test directory", path != null)
        val output = File(path!!).also { it.mkdirs() }
        val overflow = mutableListOf<String>()
        val hasLayout = SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult)
        fun checkText(code: String, nodes: SemanticsNodeInteractionCollection) {
            val layouts = mutableListOf<TextLayoutResult>()
            nodes.fetchSemanticsNodes().forEach { node ->
                node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            }
            assertTrue("No text measured for $code", layouts.isNotEmpty())
            // On desktop the paragraph spans the available width even for a short, centred label.
            overflow += layouts.filter { layout ->
                layout.didOverflowHeight || (0 until layout.lineCount).any { line ->
                    layout.isLineEllipsized(line) || layout.getLineRight(line) - layout.getLineLeft(line) > layout.size.width + 1
                }
            }.map { "$code: ${it.layoutInput.text.text}" }
        }
        val dir = Files.createTempDirectory("mizune-language-layout").toFile()
        val node = "app/${dir.name}"
        val settings = Settings(node).apply {
            updateAnkiEnabled(false)
            updateAnkiUrl("http://127.0.0.1:8766")
        }
        val app = DesktopApp(dir, File(dir, "cache"), settings)
        val old = InterfaceLanguage.current
        try {
            for (code in InterfaceLanguage.options.keys) {
                if (code != "en") {
                    assertTrue("Missing catalogue for $code", javaClass.getResource("/app/mizune/i18n/$code.json") != null)
                }
                settings.updateUiLanguage(code)
                androidx.compose.ui.test.runDesktopComposeUiTest(width = 720, height = 480) {
                    mainClock.autoAdvance = false
                    setContent { DesktopTheme(AppTheme.Jade) { Onboarding(app, onFinish = {}) } }
                    fun shot(name: String) {
                        mainClock.advanceTimeBy(800)
                        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(output, "$code-$name.png"))
                    }
                    shot("welcome")
                    checkText(code, onAllNodes(hasLayout, useUnmergedTree = true))
                    onNodeWithText(InterfaceLanguage.options.getValue(code)).assertIsDisplayed().performClick()
                    mainClock.advanceTimeBy(800)
                    val other = if (code == "vi") "en" else "vi"
                    if (other == "vi") {
                        onAllNodes(hasScrollAction()).onLast().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1800f) }
                        mainClock.advanceTimeBy(800)
                    }
                    onNodeWithText(InterfaceLanguage.options.getValue(other)).assertIsDisplayed().performClick()
                    assertEquals(other, settings.uiLanguage)
                }
                settings.updateUiLanguage(code)
                androidx.compose.ui.test.runDesktopComposeUiTest(width = 720, height = 480) {
                    mainClock.autoAdvance = false
                    setContent { DesktopTheme(AppTheme.Jade) { Onboarding(app, onFinish = {}, start = OnboardingStep.Peek) } }
                    mainClock.advanceTimeBy(800)
                    assertEquals(code, settings.peekLanguage)
                    onNodeWithText(tr("Peek in your language")).assertIsDisplayed()
                    checkText(code, onAllNodes(hasLayout, useUnmergedTree = true))
                    ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(output, "$code-peek.png"))
                    onAllNodes(hasScrollAction()).onLast().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 460f) }
                    mainClock.advanceTimeBy(800)
                    onNodeWithText(tr("No peeking")).assertIsDisplayed()
                    for (label in listOf("Continue", "Skip for now")) {
                        onNodeWithText(tr(label)).performClick()
                        mainClock.advanceTimeBy(800)
                    }
                    onNodeWithText(tr("Your dictionaries")).assertIsDisplayed()
                    checkText(code, onAllNodes(hasLayout, useUnmergedTree = true))
                    ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(output, "$code-dictionaries.png"))
                }
                // The next fixture simulates another first launch.
                Preferences.userRoot().node(node).remove("peek_language")
            }
            assertTrue(overflow.joinToString("\n"), overflow.isEmpty())
        } finally {
            InterfaceLanguage.current = old
            app.close()
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }

}
