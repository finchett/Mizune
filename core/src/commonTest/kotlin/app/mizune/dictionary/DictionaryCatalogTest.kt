package app.mizune.dictionary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
