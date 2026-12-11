package app.mizune.subs

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TranslationForTest {
    private fun track(vararg cues: Cue) = SubtitleTrack("English", "en", cues.toList())

    @Test
    fun theLinesOnScreenMeanwhile() {
        val english = track(Cue(0.9, 3.1, "Where were you?"), Cue(3.2, 5.0, "I waited."), Cue(5.0, 7.0, "Sorry."))
        assertEquals("Where were you?\nI waited.", english.translationFor(1.0, 5.05))
    }

    @Test
    fun aLineThatOnlyTouchesItIsntPartOfIt() {
        val english = track(Cue(0.0, 2.1, "Before."), Cue(2.0, 4.0, "This one."), Cue(3.9, 6.0, "After."))
        assertEquals("This one.", english.translationFor(2.0, 4.0))
    }

    @Test
    fun aSignTypesetFrameByFrameIsLeftOut() {
        // two signs taking turns, a frame each, over the whole of a line
        val frames = (0 until 60).map { k ->
            Cue(10.0 + k * 0.04, 10.04 + k * 0.04, if (k % 2 == 0) "Lost and found" else "Room 4")
        }
        val english = track(Cue(10.0, 12.4, "Wait, what's this?"), *frames.toTypedArray())
        assertEquals("Wait, what's this?", english.translationFor(10.0, 12.4))
        assertNull(track(*frames.toTypedArray()).translationFor(10.0, 12.4))
    }

    @Test
    fun theSameTextOnce() {
        // a sign held over the line, in two layers
        val english = track(Cue(0.0, 3.0, "Who's there?"), Cue(0.0, 3.0, "Station"), Cue(0.0, 3.0, "Station"))
        assertEquals("Who's there?\nStation", english.translationFor(0.0, 3.0))
    }

    @Test
    fun whatsSaidOverTheSignsOnScreen() {
        val english = track(
            Cue(0.0, 3.0, "Is anyone here?"),
            Cue(0.0, 3.0, "Notice", sign = true),
            Cue(0.0, 3.0, "Closed for the day", sign = true),
        )
        assertEquals("Is anyone here?", english.translationFor(0.0, 3.0))
        // with nothing said, the signs are what there is
        assertEquals("Notice\nClosed for the day", track(*english.cues.drop(1).toTypedArray()).translationFor(0.0, 3.0))
    }

    @Test
    fun aSignIsPlacedOnThePicture() {
        val ass = """
            [Events]
            Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
            Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,Is anyone here?
            Dialogue: 0,0:00:01.00,0:00:03.00,Sign,,0,0,0,,{\pos(640,120)\fs40}Notice
            Dialogue: 0,0:00:01.00,0:00:03.00,Sign,,0,0,0,,{\an8\move(10,20,30,40)}Closed for the day
            Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,{\i1}Up here!{\i0}
        """.trimIndent()
        assertEquals(
            listOf("Is anyone here?" to false, "Notice" to true, "Closed for the day" to true, "Up here!" to false),
            AssParser.parse(ass).map { it.text to it.sign },
        )
        assertEquals(true, AssParser.blockIsSign("3,0,Sign,,0,0,0,,{\\pos(1,2)}Notice"))
        assertEquals(false, AssParser.blockIsSign("4,0,Default,,0,0,0,,Is anyone here?"))
    }
}
