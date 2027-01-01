package app.mizune.dictionary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNull

class DictionaryCatalogTest {
    @Test
    fun aNewInstallGetsTheFrequencyListAndTheNames() {
        assertEquals(listOf(DictionaryCatalog.JPDB, DictionaryCatalog.JMNEDICT), DictionaryCatalog.DEFAULTS)
    }

    @Test
    fun jitendexIsOnlyEverAdded() {
        assertFalse(DictionaryCatalog.JITENDEX.recommended)
        assertFalse(DictionaryCatalog.JITENDEX in DictionaryCatalog.DEFAULTS)
    }

    @Test
    fun editionsMatchByLanguageAcrossReleases() {
        val spanish = DictionaryCatalog.JMDICT.single { it.language == "es" }
        assertEquals(spanish, DictionaryCatalog.jmdict("JMdict (Spanish) [2026-12-30]"))
        assertTrue(spanish.url.endsWith("/JMdict_spanish.zip"))
        assertEquals(DictionaryCatalog.ENGLISH, DictionaryCatalog.jmdict("JMdict [2026-09-18]"))
        assertNull(DictionaryCatalog.jmdict("JMdict Forms [2026-12-30]"))
        assertNull(DictionaryCatalog.jmdict("JMdict (Other)"))
        val installed = listOf(DictionaryInfo(1, "JMdict (Spanish) [2026-12-30]", "1", 12, 0, true, 0))
        assertNull(DictionaryCatalog.installed(DictionaryCatalog.ENGLISH, installed))
        assertEquals(installed.first(), DictionaryCatalog.installed(spanish, installed))
        assertEquals(9, DictionaryCatalog.JMDICT.map { it.id }.distinct().size)
        assertTrue(DictionaryCatalog.JMDICT.none { it.recommended })
    }

    @Test
    fun englishMatcherDoesNotReorderSpanishGlossesOrChooseAnEnglishHomophone() {
        val word = entry("本").copy(definitions = listOf(
            Definition("JMdict (Spanish)", """["libro","volumen"]""", "", ""),
            Definition("JMdict (Spanish)", """["origen"]""", "", ""),
        ))
        val other = entry("本").copy(definitions = listOf(Definition("JMdict", """["origin"]""", "", "")))
        val plain = PlainWords.plainEntry(found(word, other), "origin origen volumen")!!
        assertEquals("libro, volumen", plain.meaning)
        assertFalse(plain.inContext)
    }

    @Test
    fun emptyOrImageOnlyGlossariesDoNotHideTheNextDictionary() {
        val word = entry("本").copy(definitions = listOf(
            Definition("Empty", "[]", "", ""),
            Definition("Blank", """[" "]""", "", ""),
            Definition("Pictures", """[{"type":"image","path":"book.png"}]""", "", ""),
            Definition("JMdict (Spanish)", """["libro"]""", "", ""),
        ))
        assertEquals("libro", PlainWords.plainEntry(found(word), null)!!.meaning)
    }

    @Test
    fun unknownDictionaryLanguagesKeepTheirOwnOrder() {
        fun lookup(title: String) = found(entry("実").copy(definitions = listOf(
            Definition(title, """["actual"]""", "", ""),
            Definition(title, """["real"]""", "", ""),
        )))
        val imported = PlainWords.plainEntry(lookup("Mi diccionario"), "It was real.")!!
        assertEquals("actual", imported.meaning)
        assertFalse(imported.inContext)
        assertEquals("real", PlainWords.plainEntry(lookup("Jitendex.org"), "It was real.")!!.meaning)
    }

    private fun entry(expression: String, vararg titles: String, tags: String = "") = TermEntry(
        expression, "", sourceLength = expression.length, reasons = emptyList(),
        definitions = titles.map { Definition(it, "[]", tags, "") }, frequencies = emptyList(), pitchPositions = emptyList(),
    )

    private fun found(vararg entries: TermEntry) = LookupResult("", 0, entries.maxOf { it.sourceLength }, entries.toList())

    @Test
    fun aNameOnlyANamesDictionaryHas() {
        assertTrue(DictionaryCatalog.isOnlyAName(found(entry("霧島", "JMnedict [2026-09-18]"), entry("霧", "JMdict [2026-09-18]"))))
    }

    @Test
    fun aNameThatsAlsoAWordIsAWord() {
        // 林: a surname, and a forest
        assertFalse(DictionaryCatalog.isOnlyAName(found(entry("林", "JMnedict [2026-09-18]"), entry("林", "JMdict [2026-09-18]"))))
        assertFalse(DictionaryCatalog.isOnlyAName(found(entry("林", "JMnedict [2026-09-18]", "Jitendex.org [2026-09-18]"))))
    }

    @Test
    fun aWordIsAWord() {
        assertFalse(DictionaryCatalog.isOnlyAName(found(entry("来る", "JMdict [2026-09-18]"))))
        assertFalse(DictionaryCatalog.isOnlyAName(LookupResult("", 0, 0, emptyList())))
    }

    @Test
    fun aCallCanFollowAName() {
        assertTrue(DictionaryCatalog.followsAName(found(entry("訓", "JMdict", tags = "n"), entry("君", "JMdict", tags = "suf"))))
        assertTrue(DictionaryCatalog.followsAName(found(entry("先生", "JMdict", tags = "n n-suf hon"))))
        assertFalse(DictionaryCatalog.followsAName(found(entry("来る", "JMdict", tags = "vk"))))
    }
}
