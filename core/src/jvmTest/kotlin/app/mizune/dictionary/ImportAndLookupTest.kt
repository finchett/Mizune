package app.mizune.dictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImportAndLookupTest {

    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, content) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private val dictionary = zip(
        "index.json" to """{"title":"Test","revision":"1","format":3}""",
        "term_bank_1.json" to """[
            ["食べる","たべる","v1","v1",0,["to eat"],1,""],
            ["食べ物","たべもの","n","",0,["food"],2,""]
        ]""",
        "term_meta_bank_1.json" to """[["食べる","freq",120]]""",
    )

    private fun database() = DictionaryDatabase { JdbcSql("jdbc:sqlite::memory:") }

    @Test
    fun distinguishFrequencyListsFromPitchMetadata() {
        val db = database()
        val importer = YomitanImporter(db)
        val pitch = zip(
            "index.json" to """{"title":"Pitch","revision":"1","format":3}""",
            "term_meta_bank_1.json" to """[["食べる","pitch",{"reading":"たべる","pitches":[{"position":2}]}]]""",
        )
        importer.import("pitch.zip", {}) { ByteArrayInputStream(pitch) }
        assertTrue(db.frequencyDictionaryIds().isEmpty())
        val info = importer.import("test.zip", {}) { ByteArrayInputStream(dictionary) }
        db.setEnabled(info.id, false)
        assertEquals(setOf(info.id), db.frequencyDictionaryIds())
        assertTrue(DictionaryLookup(db).lookup("食べる", 0)!!.entries.isEmpty())
        db.setEnabled(info.id, true)
        assertEquals(120.0, PlainWords.frequencyRank(DictionaryLookup(db).lookup("食べる", 0)!!.entries.first()))
    }

    @Test
    fun incompleteBanksAreInvisibleToLookup() {
        val sql = JdbcSql("jdbc:sqlite::memory:")
        val db = DictionaryDatabase { sql }
        val info = YomitanImporter(db).import("test.zip", {}) { ByteArrayInputStream(dictionary) }
        // Simulate the gap between committing a bank and marking the import complete.
        sql.execute("UPDATE dictionaries SET complete = 0 WHERE id = ?", info.id)
        assertTrue(db.findTerms(listOf("食べる")).isEmpty())
        assertTrue(db.findMeta(listOf("食べる")).isEmpty())
        assertTrue(db.frequencyDictionaryIds().isEmpty())
    }

    @Test
    fun importsAndDeinflects() {
        val db = database()
        val info = YomitanImporter(db).import("test.zip", {}) { ByteArrayInputStream(dictionary) }
        assertEquals("Test", info.title)
        assertEquals(2, info.termCount)
        assertEquals(1, info.metaCount)

        val result = DictionaryLookup(db).lookup("食べさせられなかった", 0)!!
        assertEquals("食べる", result.entries.first().expression)
        assertEquals("食べさせられなかった".length, result.matchLength)
        assertTrue(result.entries.first().frequencies.isNotEmpty())
    }

    @Test
    fun kanaConversionDoesNotSplitALoanword() {
        val db = database()
        val terms = zip(
            "index.json" to """{"title":"Test","revision":"1","format":3}""",
            "term_bank_1.json" to """[
                ["その","その","adj-pn","",0,["that"],1,""],
                ["その儀","そのぎ","n","",0,["that matter"],2,""],
                ["ギター","ギター","n","",0,["guitar"],3,""],
                ["おススメ","おススメ","n","",0,["recommendation"],4,""]
            ]""",
        )
        YomitanImporter(db).import("test.zip", {}) { ByteArrayInputStream(terms) }
        val lookup = DictionaryLookup(db)
        val line = "そのギター"
        val words = PlainWords.lineWords(line) { lookup.lookup(line, it) }
        assertEquals(listOf("その", "ギター"), words.words.map { it.expression })
        assertEquals(listOf(0..1, 2..4), words.ranges)
        assertEquals("その", lookup.lookup("そのギー", 0)!!.entries.first().expression)
        assertEquals("その儀", lookup.lookup(line, 0, 3)!!.entries.first().expression)
        assertEquals("その儀", lookup.lookup("ソノギ", 0)!!.entries.first().expression)
        assertEquals("おススメ", lookup.lookup("おススメメニュー", 0)!!.entries.first().expression)
    }

    @Test
    fun translatedEditionsComeBeforeEnglishRegardlessOfDownloadOrder() {
        for (order in listOf(listOf("en", "es", "jitendex"), listOf("jitendex", "es", "en"), listOf("es", "jitendex", "en"))) {
            val db = database()
            fun install(title: String, gloss: String) {
                val data = zip(
                    "index.json" to """{"title":"$title","revision":"1","format":3}""",
                    "term_bank_1.json" to """[["食べる","たべる","v1","v1",0,["$gloss"],1,""]]""",
                )
                val info = YomitanImporter(db).import("terms.zip", {}) { ByteArrayInputStream(data) }
                DictionaryCatalog.place(db, info)
            }
            install("JMnedict", "name")
            for (item in order) when (item) {
                "es" -> install("JMdict (Spanish)", "comer")
                "en" -> install("JMdict [2026-09-18]", "to eat")
                "jitendex" -> install("Jitendex.org", "to eat something")
            }
            val all = db.dictionaries()
            assertEquals(listOf("JMdict (Spanish)", "Jitendex.org", "JMnedict"), all.filter { it.enabled }.map { it.title })
            assertEquals("JMdict [2026-09-18]", all.single { !it.enabled }.title)
            fun meaning() = PlainWords.plainEntry(DictionaryLookup(db).lookup("食べた", 0)!!, null)!!.meaning
            assertEquals("comer", meaning())
            db.setEnabled(all.first().id, false)
            assertEquals("to eat something", meaning())
        }
    }

    @Test
    fun reimportReplacesOldCopy() {
        val db = database()
        repeat(2) { YomitanImporter(db).import("test.zip", {}) { ByteArrayInputStream(dictionary) } }
        assertEquals(1, db.dictionaries().size)
    }

    @Test
    fun failedImportLeavesNothingBehind() {
        val db = database()
        val broken = zip("readme.txt" to "not a dictionary")
        runCatching { YomitanImporter(db).import("broken.zip", {}) { ByteArrayInputStream(broken) } }
        db.deleteIncomplete()
        assertEquals(0, db.dictionaries().size)
    }
}
