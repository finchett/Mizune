package app.mizune.desktop

import app.mizune.dictionary.YomitanImporter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.prefs.Preferences
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AutoLookupTest {
    private val dir: File = Files.createTempDirectory("mizune-auto").toFile()
    private val node = "app/mizune-auto-lookup-test"
    private val app = DesktopApp(File(dir, "data").apply { mkdirs() }, File(dir, "cache"), Settings(node))

    @After
    fun cleanUp() {
        Preferences.userRoot().node(node).removeNode()
        dir.deleteRecursively()
    }

    private fun install(title: String, vararg terms: String) {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("index.json"))
            zip.write("""{"title":"$title","revision":"1","format":3}""".toByteArray())
            zip.putNextEntry(ZipEntry("term_bank_1.json"))
            zip.write(terms.joinToString(",", "[", "]").toByteArray())
        }
        YomitanImporter(app.database).import("$title.zip", {}) { ByteArrayInputStream(out.toByteArray()) }
    }

    private fun words() = install(
        "JMdict [2026-09-18]",
        """["霧","きり","n","",0,["fog"],1,""]""",
        """["島","しま","n","",0,["island"],2,""]""",
        """["来る","くる","vk","vk",0,["to come"],3,""]""",
        """["林","はやし","n","",0,["forest"],4,""]""",
        // くん: the dictionary has 訓 before 君
        """["訓","くん","n","",9,["native Japanese reading"],5,""]""",
        """["君","くん","suf","",0,["Mr"],6,""]""",
        """["達","たち","suf uk","",0,["plural suffix"],7,""]""",
    )

    private fun names() = install(
        "JMnedict [2026-09-18]",
        """["霧島","きりしま","surname","",0,["Kirishima"],1,""]""",
        """["林","はやし","surname","",0,["Hayashi"],2,""]""",
    )

    /** The word the line's lookup picked, as the dictionary has it. */
    private fun picked(line: String) = autoLookup(app, 0, line).result?.entries?.firstOrNull()?.expression

    @Test
    fun withoutANamesDictionaryTheFirstWord() {
        words()
        assertEquals("霧", picked("霧島が来た"))
    }

    @Test
    fun aNameIsPassedOverAllOfIt() {
        words()
        names()
        // not 霧島, and not 島 alone either
        assertEquals("来る", picked("霧島が来た"))
    }

    @Test
    fun aCallAfterANameIsPartOfIt() {
        words()
        names()
        assertEquals("来る", picked("霧島くんが来た"))
        assertEquals("来る", picked("霧島くんたちが来た"))
        // the name, not 訓
        assertEquals("霧島", picked("霧島くん！"))
    }

    @Test
    fun aNameThatsAlsoAWordIsKept() {
        words()
        names()
        assertEquals("林", picked("林が来た"))
    }

    @Test
    fun aLineOfOnlyANameShowsTheName() {
        words()
        names()
        assertEquals("霧島", picked("霧島！"))
    }
}
