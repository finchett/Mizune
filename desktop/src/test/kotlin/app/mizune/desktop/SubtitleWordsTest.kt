package app.mizune.desktop

import app.mizune.ui.FrequencyPalette
import app.mizune.dictionary.preferred
import app.mizune.ui.spans
import androidx.compose.ui.graphics.Color
import app.mizune.dictionary.LineWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.prefs.Preferences

class SubtitleWordsTest {
    private val line = LineWords("島と霧が見えた", listOf(
        LineWords.Word(0, 1, "島", emptySet(), rank = 7000.0),
        LineWords.Word(2, 3, "霧", emptySet(), rank = null),
        LineWords.Word(4, 7, "見える", emptySet(), rank = 200.0),
    ))

    @Test
    fun checkingDecksIsIndependentOfSavingCards() {
        val node = "app/mizune-checked-decks-test"
        try {
            val settings = Settings(node)
            settings.updateAnkiDeck("Mining")
            assertEquals(setOf("Mining"), settings.decksToCheck)
            settings.updateSubtitleDecks(setOf("Study, Japanese", "Words::Extra"))
            settings.updateAnkiDeck("Other")
            assertEquals("Other", settings.cardTarget().deck)
            assertEquals(setOf("Study, Japanese", "Words::Extra"), Settings(node).decksToCheck)
            settings.updateSubtitleDecks(emptySet())
            assertTrue(Settings(node).decksToCheck.isEmpty())
            settings.updateSubtitleDecks(null)
            assertEquals(setOf("Other"), Settings(node).decksToCheck)
        } finally {
            Preferences.userRoot().node(node).removeNode()
        }
    }

    @Test
    fun missingBeforeKnownThenMostCommonFirst() {
        assertEquals("見える", line.preferred(null, true)?.expression)
        assertEquals("島", line.preferred(setOf("見える"), true)?.expression)
        assertEquals("霧", line.preferred(setOf("見える", "島"), true)?.expression)
        assertEquals("島", line.preferred(null, false)?.expression)
    }

    @Test
    fun onlyKnownWordsAreDimmed() {
        fun spans(deck: Set<String>?) =
            line.spans(FrequencyPalette(), true, deck, true, Color.White, 1f)
        assertTrue(spans(null).all { it.colour.alpha == 1f })
        assertTrue(spans(emptySet()).all { it.colour.alpha == 1f })
        val (island, fog, seen) = spans(setOf("見える"))
        assertEquals(Color.White, island.colour)
        assertEquals(Color.White, fog.colour)
        assertEquals(Color.White.copy(alpha = 0.60f), seen.colour)
        assertEquals(4 until 7, seen.start until seen.end)
    }

    @Test
    fun knownWordsOverrideEvenTheRarestColour() {
        val palette = FrequencyPalette()
        val ranks = listOf(2000.0, 10000.0, 10001.0, 30000.0, 30001.0)
        val blue = Color(0xFFA0D7F6)
        assertEquals(listOf(Color.White, Color.White, blue, blue, Color(0xFFDEB9F8)),
            ranks.map { palette.colour(palette.band(it), true, Color.White) })
        val rare = LineWords("霧", listOf(LineWords.Word(0, 1, "霧", emptySet(), rank = 40000.0)))
        val custom = palette.copy(overrides = listOf(null, null, null, 0xFFAACC))
        val known = rare.spans(custom, true, setOf("霧"), true, Color.White, 1f).single()
        assertEquals(Color.White.copy(alpha = 0.6f), known.colour)
    }

    @Test
    fun thresholdsAreInclusiveAndOverridesPersistUntilReset() {
        val node = "app/mizune-subtitle-colour-test"
        try {
            val settings = Settings(node)
            val palette = settings.frequencyPalette
            assertEquals(listOf(0, 1, 1, 2, 2, 3), listOf(2000, 2001, 10000, 10001, 30000, 30001).map { palette.band(it.toDouble()) })
            assertEquals(Color.Black, palette.colour(0, false, Color.Black))
            settings.updateThreshold(0, 3000)
            settings.updateWordColour(0, 0x12AB34)
            val saved = Settings(node)
            assertEquals(0, saved.frequencyPalette.band(3000.0))
            assertEquals(Color(0xFF12AB34), saved.frequencyPalette.colour(0, true, Color.White))
            saved.updateWordColour(0, null)
            assertEquals(Color.White, Settings(node).frequencyPalette.colour(0, true, Color.White))
        } finally {
            Preferences.userRoot().node(node).removeNode()
        }
    }
}
