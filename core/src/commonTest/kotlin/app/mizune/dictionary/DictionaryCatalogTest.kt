package app.mizune.dictionary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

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
}
