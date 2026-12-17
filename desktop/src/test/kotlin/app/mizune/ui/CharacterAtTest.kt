package app.mizune.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A tap on a character of the line picks that character, whichever way the text runs, and one on a
 * space between words the word on the nearer side of it.
 */
@OptIn(ExperimentalTestApi::class)
class CharacterAtTest {

    private fun layouts(vararg texts: String): List<TextLayoutResult> {
        val results = mutableListOf<TextLayoutResult>()
        runDesktopComposeUiTest {
            setContent {
                val measurer = rememberTextMeasurer()
                if (results.isEmpty()) texts.forEach { results += measurer.measure(it, TextStyle(fontSize = 30.sp)) }
            }
            waitForIdle()
        }
        return results
    }

    @Test
    fun tapsLandOnTheCharacterUnderThem() {
        val texts = arrayOf("今日は何を食べたい？", "What do you want?", "مرحبا، كيف حالك اليوم؟", "שלום, מה שלומך?")
        for (layout in layouts(*texts)) {
            val text = layout.layoutInput.text.text
            for (index in text.indices) {
                val box = layout.getBoundingBox(index)
                if (box.width < 4f || text[index].isWhitespace()) continue
                // the middle, and near either edge, where the nearest caret is the neighbour's
                for (x in listOf(box.center.x, box.left + box.width * 0.2f, box.right - box.width * 0.2f)) {
                    assertEquals("'${text[index]}' ($index) in $text at $x", index, characterAt(layout, Offset(x, box.center.y), text.length))
                }
            }
        }
    }

    @Test
    fun fullscreenTapsIgnoreSpacesAndLineMargins() {
        val layout = layouts("ごめん　今日は").single()
        fun hit(point: Offset) = characterAt(layout, point, 7, snapSpaces = false)
        assertEquals(null, hit(layout.getBoundingBox(3).center))
        assertEquals(null, hit(Offset(layout.getLineRight(0) + 2, layout.getBoundingBox(6).center.y)))
        assertEquals(4, hit(layout.getBoundingBox(4).center))
    }

    @Test
    fun aSpaceBelongsHalfToEachWord() {
        val layout = layouts("ごめん 今日は").single()
        val space = layout.getBoundingBox(3)
        fun at(x: Float, wordStart: ((Int) -> Int?)? = null) = characterAt(layout, Offset(x, space.center.y), 7, wordStart)
        assertEquals(2, at(space.left + 1f))
        assertEquals(4, at(space.right - 1f))
        // the word before looked up from its start, where the line's words are known
        assertEquals(0, at(space.left + 1f) { if (it in 0..2) 0 else null })
        assertEquals(4, at(space.right - 1f) { if (it in 0..2) 0 else null })
    }
}
