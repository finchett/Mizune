package app.mizune.desktop

import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.mizune.ui.AppTheme
import app.mizune.ui.InterfaceLanguage
import app.mizune.ui.languageLabel
import app.mizune.ui.tr
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.prefs.Preferences
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class InterfaceLanguageTest {
    @Test fun languageFallbackAndParameters() {
        assertEquals("es", InterfaceLanguage.resolve(null, "es"))
        assertEquals("en", InterfaceLanguage.resolve("en", "es"))
        assertEquals("en", InterfaceLanguage.resolve(null, "fr"))
        val old = InterfaceLanguage.current
        try {
            InterfaceLanguage.current = "es"
            assertEquals("Japonés", languageLabel("ja"))
            assertEquals("Untranslated", tr("Untranslated"))
            assertEquals("Versión {1}", tr("Version {0}", "{1}"))
            val arg = Regex("""\{\d+}""")
            fun arguments(s: String) = arg.findAll(s).map { it.value }.sorted().toList()
            for (language in InterfaceLanguage.options.keys - "en") {
                val entries = JSONObject(javaClass.getResource("/app/mizune/i18n/$language.json")!!.readText())
                for (key in entries.keySet()) {
                    val value = entries.getString(key)
                    assertTrue(key, value.isNotBlank())
                    assertEquals(key, arguments(key), arguments(value))
                }
            }
        } finally {
            InterfaceLanguage.current = old
        }
    }

    @Test fun switchBeforeSetupAndKeepExplicitChoices() {
        val dir = Files.createTempDirectory("mizune-language").toFile()
        val node = "app/${dir.name}"
        val settings = Settings(node).apply { updateAnkiUrl("http://127.0.0.1:9") }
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
                click(tr("System") + " · " + InterfaceLanguage.options.getValue(settings.displayLanguage))
                click("Español")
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
            settings.updateUiLanguage(null)
            assertNull(Settings(node).uiLanguage)
        } finally {
            InterfaceLanguage.current = old
            app.close()
            Preferences.userRoot().node(node).removeNode()
            dir.deleteRecursively()
        }
    }
}
