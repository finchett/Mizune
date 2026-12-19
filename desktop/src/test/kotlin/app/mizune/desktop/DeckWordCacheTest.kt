package app.mizune.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeckWordCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun offlineWordsRespectSourceAndMaturityWithoutHighlighting() {
        fun cache(url: String = "localhost", decks: Set<String> = setOf("A", "B"), mapping: String = "Word", mature: Boolean = true) =
            DeckWordCache(tmp.root, url, decks, mapping, mature)
        assertNull(cache().read(false))
        val all = setOf("食べる", "島")
        val mature = setOf("島")
        cache().write(DeckWords(all, null, mature) { emptyList() })
        val restored = cache(decks = setOf("B", "A")).read(false)!!
        assertEquals(all, restored.all)
        assertEquals(mature, restored.known)
        assertNull(restored.highlighted)
        assertEquals(mature, cache().read(true)?.highlighted)
        assertNull(cache(url = "another").read(false))
        assertNull(cache(decks = setOf("B")).read(false))
        assertNull(cache(mapping = "Expression").read(false))
        assertNull(cache(mature = false).read(false))
        cache().write(DeckWords(emptySet(), null) { emptyList() })
        assertEquals(emptySet<String>(), cache().read(false)?.known)
        tmp.root.resolve("deck-words.json").writeText("{")
        assertNull(cache().read(false))
    }
}
