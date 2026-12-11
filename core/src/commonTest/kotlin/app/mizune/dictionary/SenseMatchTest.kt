package app.mizune.dictionary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SenseMatchTest {
    // 起きる, as JMdict has it
    private val okiru = listOf(
        listOf("to get up", "to rise", "to blaze up (fire)"),
        listOf("to wake up", "to be awake", "to stay awake"),
        listOf("to occur (usu. of unfavourable incidents)", "to happen", "to take place"),
    )

    @Test
    fun picksTheMeaningTheTranslationUses() {
        assertEquals(0, SenseMatch.best(okiru, "I have to get up early tomorrow."))
        assertEquals(1, SenseMatch.best(okiru, "You're still awake?"))
        assertEquals(1, SenseMatch.best(okiru, "She woke up at six."))
        assertEquals(2, SenseMatch.best(okiru, "Something happened at school."))
    }

    @Test
    fun noneWhenNothingIsShared() {
        assertNull(SenseMatch.best(okiru, "Morning already?"))
        assertNull(SenseMatch.best(okiru, null))
        assertNull(SenseMatch.best(okiru, ""))
    }

    @Test
    fun wordsInBracketsDontCount() {
        // "unfavourable incidents" is a note on the meaning, not the meaning
        assertNull(SenseMatch.best(okiru, "An unfavourable result."))
    }

    @Test
    fun aSmallWordAloneLosesToARealOne() {
        val senses = listOf(listOf("to give up"), listOf("to put up with", "to endure"))
        assertEquals(1, SenseMatch.best(senses, "I can't endure it up here."))
    }

    @Test
    fun wordsSideBySideCountMore() {
        // 付ける: "put" and "on" are in both, but only one says "put on"
        val senses = listOf(listOf("to attach", "to sew on", "to put against"), listOf("to wear", "to put on"))
        assertEquals(1, SenseMatch.best(senses, "Put on your coat."))
    }

    @Test
    fun aWordOrTwoInBracketsIsPartOfTheMeaning() {
        // 立つ
        val senses = listOf(listOf("to stand (up)", "to rise"), listOf("to be valid", "to hold up", "to stand up (e.g. of evidence)"))
        assertEquals(0, SenseMatch.best(senses, "Stand up."))
    }

    @Test
    fun aNoteTipsAMeaningThatSharesAWordAlready() {
        // 落ちる
        val senses = listOf(
            listOf("to fall", "to drop"),
            listOf("to set (of the sun or moon)", "to go down"),
            listOf("to go down (of a website, server, etc.)", "to crash"),
        )
        assertEquals(2, SenseMatch.best(senses, "The server went down again."))
    }

    @Test
    fun theSameWordBeatsTheSamePlainForm() {
        // 顔
        val (looks, look) = SenseMatch.scores(listOf("looks", "look"), "What's with that look?")
        assertTrue(look > looks && looks > 0.0)
    }

    @Test
    fun haveCountsHalf() {
        // 持つ: something, but not a word's worth
        val (hold, have) = SenseMatch.scores(listOf("to hold", "to have"), "Do you have a pen?")
        assertEquals(0.0, hold)
        assertTrue(have > 0.0 && have < 1.0)
        // 決める
        assertEquals(0, SenseMatch.best(listOf(listOf("to decide"), listOf("to have made a habit of")), "Have you decided yet?"))
    }

    @Test
    fun scoresEachGloss() {
        val (associate, goOut, goSteady) = SenseMatch.scores(listOf("to associate with", "to go out with", "to go steady with"), "Are they going out?")
        assertEquals(0.0, associate)
        assertTrue(goOut > goSteady && goSteady > 0.0)
        assertEquals(listOf(0.0, 0.0), SenseMatch.scores(listOf("to wear", "to put on"), null))
    }

    @Test
    fun theFirstMeaningStaysUnlessAnotherFitsAWordBetter() {
        // 見る: "at" alone doesn't make "Look at this" a try
        val miru = listOf(listOf("to see", "to look"), listOf("to try ...", "to have a go at ..."))
        assertEquals(0, SenseMatch.best(miru, "Look at this!"))
        assertNull(SenseMatch.best(miru, "Over here, at the back.", others = setOf("look", "see")))
        // 来る: "come" inside "become" is half a word, not enough
        val kuru = listOf(listOf("to come (spatially or temporally)", "to arrive"), listOf("to come to be", "to become"))
        assertEquals(0, SenseMatch.best(kuru, "Come quickly!"))
    }

    @Test
    fun aWordInsideALongerOneCountsHalf() {
        // それでは: half a word, so not enough on its own to leave the first meaning
        assertEquals(listOf(0.0, 0.5), SenseMatch.scores(listOf("well", "bye then"), "Goodbye, see you tomorrow."))
        // too short, or one of the small words, it doesn't: "up" isn't "upset", "out" isn't "without"
        assertNull(SenseMatch.best(listOf(listOf("to get up"), listOf("to go out")), "Don't be upset without reason."))
    }

    @Test
    fun wordsTheLinesOtherWordsSayDontCount() {
        // もう, in a line where 来る says "come"
        val glosses = listOf("already", "jeez, come on")
        assertTrue(SenseMatch.scores(glosses, "He won't come anymore.")[1] > 0.0)
        assertEquals(0.0, SenseMatch.scores(glosses, "He won't come anymore.", others = SenseMatch.words("to come").toSet())[1])
    }

    @Test
    fun plainForms() {
        assertEquals(listOf("wak", "wak", "wak"), SenseMatch.words("waking wakes woke"))
        assertEquals(listOf("stop", "carry", "happen"), SenseMatch.words("stopped carried happened"))
        assertEquals(listOf("still", "awak"), SenseMatch.words("You're still awake? Don't!"))
        assertEquals(listOf("class"), SenseMatch.words("the class"))
        assertEquals(listOf("go", "out", "win", "steal", "car"), SenseMatch.words("going out won stole careful"))
        // "won't" isn't "won"
        assertEquals(listOf("go"), SenseMatch.words("I won't go"))
    }
}
