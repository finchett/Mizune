package app.mizune.dictionary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LineWordsTest {
    private fun word(start: Int, end: Int) = LineWords.Word(start, end, "", emptySet())

    // 今日は、何？
    private val line = LineWords("今日は、何？", listOf(word(0, 2), word(2, 3), word(3, 4), word(4, 5), word(5, 6)))

    @Test
    fun stepsFromWordToWordOverPunctuation() {
        assertEquals(2, line.step(0, 2, forward = true))
        assertEquals(4, line.step(2, 1, forward = true))
        assertEquals(2, line.step(4, 1, forward = false))
    }

    @Test
    fun stopsAtTheEndsOfTheLine() {
        assertNull(line.step(4, 1, forward = true))
        assertNull(line.step(0, 2, forward = false))
    }

    @Test
    fun startsAtAnEndWithNoWordLookedUp() {
        assertEquals(0, line.step(null, 0, forward = true))
        assertEquals(4, line.step(null, 0, forward = false))
    }

    @Test
    fun skipsTheWordsALongerLookupCovers() {
        assertEquals(4, line.step(0, 3, forward = true))
    }
}
