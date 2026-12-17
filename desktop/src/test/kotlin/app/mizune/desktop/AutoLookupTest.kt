package app.mizune.desktop

import app.mizune.dictionary.LineWords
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
    fun automaticLookupRespectsTheRankedSpanAndPrefersUnseenWords() {
        words()
        names()
        val text = "霧島"
        val split = LineWords(text, listOf(
            LineWords.Word(0, 1, "霧", emptySet(), rank = 3000.0),
            LineWords.Word(1, 2, "島", emptySet(), rank = 1000.0),
        ))
        assertEquals("島", autoLookup(app, 0, text, split).result!!.entries.first().expression)
        val unknown = autoLookup(app, 0, text, split, deck = setOf("島"))
        assertEquals("霧", unknown.result!!.entries.first().expression)
        assertEquals(1, unknown.result.matchLength)
        assertEquals("霧島", autoLookup(app, 0, text, split, frequency = false).result!!.entries.first().expression)
    }

    @Test
    fun particlesStaySeparateFromPredicatesAndNamesDoNotSwallowFinalParticles() {
        install(
            "JMdict",
            """["これ","これ","pn","",0,["this"],1,""]""",
            """["が","が","prt","",0,["subject marker"],2,""]""",
            """["害意","がいい","n","",0,["malice"],3,""]""",
            """["いい","いい","adj-ix","",0,["good"],4,""]""",
            """["な","な","prt","",0,["emphasis"],5,""]""",
            """["も","も","prt","",0,["also"],6,""]""",
            """["模する","もする","vs-s","",0,["imitate"],7,""]""",
            """["する","する","vs-i","",0,["do"],8,""]""",
            """["お小遣い","おこづかい","n","",0,["pocket money"],9,""]""",
            """["いる","いる","v1","v1",0,["exist"],10,""]""",
        )
        install("JMnedict", """["いいな","いいな","fem","",0,["Iina"],1,""]""")
        val text = "やっぱ これがいいな…"
        val words = lineWords(app, text)
        assertEquals(listOf("これ", "が", "いい", "な"), words.words.map { it.expression })
        val pick = autoLookup(app, 0, text, words, deck = setOf("これ"))
        assertEquals("いい", pick.result!!.entries.first().expression)
        assertEquals(2, pick.result.matchLength)
        assertEquals("害意", app.lookup.lookup(text, 6, 3)!!.entries.first().expression)
        assertEquals(listOf("も", "する"), lineWords(app, "25万円もするぞ").words.map { it.expression })
        assertEquals("お小遣い", picked("お小遣い"))
        assertEquals("いなかった".length, lineWords(app, "いなかった").words.first().end)
    }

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
