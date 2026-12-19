package app.mizune.dictionary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ComprehensionTest {
    @Test
    fun countsOccurrencesByDictionaryForm() {
        var calls = 0
        val score = Comprehension.index(listOf("食べた", "食べた", "水を飲む")) { line ->
            calls++
            LineWords(line, when (line) {
                "食べた" -> listOf(LineWords.Word(0, 3, "食べる", emptySet()))
                else -> listOf(
                    LineWords.Word(0, 1, "水", emptySet()),
                    LineWords.Word(1, 2, "を", emptySet(), study = false),
                    LineWords.Word(2, 4, "飲む", emptySet()),
                )
            })
        }
        assertEquals(2, calls)
        assertEquals(50, score.percentage(setOf("食べる")))
        assertEquals(25, score.percentage(setOf("水", "を")))
        assertEquals(0, score.percentage(emptySet()))
        assertEquals(100, score.percentage(setOf("食べる", "水", "飲む")))
    }

    @Test
    fun noStudyWordsHasNoPercentage() {
        val score = Comprehension.index(listOf("…")) { LineWords(it, emptyList()) }
        assertNull(score.percentage(emptySet()))
    }
}
