package app.mizune.desktop

import app.mizune.dictionary.Comprehension
import app.mizune.dictionary.DictionaryInfo
import app.mizune.dictionary.LineWords
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ComprehensionCacheTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun persistsOnlyCountsAndChecksSourcesSelectionAndDictionaries() {
        val cache = ComprehensionCache(tmp.root)
        val dict = DictionaryInfo(1, "Test", "1", 10, 0, true, 0)
        val sources = listOf("Lesson.avi|10|1", "Lesson.ja.srt|100|1")
        val selection = listOf("library", null, "ja", "en")
        val file = cache.entry(sources, selection, listOf(dict))
        assertNull(cache.read(file))
        cache.write(file, Comprehension(mapOf("食べる" to 2, "写真" to 1)))
        val reopened = ComprehensionCache(tmp.root)
        val counts = reopened.read(reopened.entry(sources, selection, listOf(dict)))!!
        assertEquals(67, counts.percentage(setOf("食べる")))
        assertEquals(33, counts.percentage(setOf("写真")))
        assertNotEquals(file, cache.entry(sources.take(1), selection, listOf(dict)))
        assertNotEquals(file, cache.entry(sources, listOf("library", "Other", "ja", "en"), listOf(dict)))
        assertNotEquals(file, cache.entry(sources, selection, listOf(dict.copy(enabled = false))))
        file.writeText("{")
        assertNull(cache.read(file))
    }

    @Test fun samplesEvenlyThenCountsEachCueExactlyOnce() = runBlocking {
        val lines = List(120) { if (it % 10 == 5) "写真" else "食べる" }
        var splits = 0
        var sample: Comprehension? = null
        val exact = indexTrack(lines, { sample = it }) {
            splits++
            LineWords(it, listOf(LineWords.Word(0, it.length, it, emptySet())))
        }
        assertEquals(2, splits)
        assertEquals(mapOf("写真" to 12), sample?.counts)
        assertEquals(mapOf("写真" to 12, "食べる" to 108), exact.counts)
    }

    @Test fun shortTracksGoStraightToTheExactScore() = runBlocking {
        val exact = indexTrack(listOf("…"), { error("Unexpected estimate") }) { LineWords(it, emptyList()) }
        assertNull(exact.percentage(emptySet()))
    }
}
