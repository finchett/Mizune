package app.mizune.desktop

import app.mizune.dictionary.LineWords
import app.mizune.dictionary.MarkKind
import app.mizune.dictionary.PlainWords
import app.mizune.dictionary.Definition
import app.mizune.dictionary.LookupResult
import app.mizune.dictionary.TermEntry
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class SimpleLookupTest {
    private fun glossary(vararg glosses: String) =
        """[{"type":"structured-content","content":{"tag":"ul","data":{"content":"glossary"},"content":[""" +
            glosses.joinToString(",") { """{"tag":"li","content":"$it"}""" } + "]}}]"

    // as Jitendex has them: every sense in one glossary, with tags and an example
    private val numbered = """[{"type":"structured-content","content":[{"tag":"ul","data":{"content":"sense-groups"},"content":{"tag":"li",
        "data":{"content":"sense-group"},"content":[{"tag":"span","data":{"content":"part-of-speech-info"},"content":"1-dan"},
        {"tag":"ol","content":[
          {"tag":"li","data":{"content":"sense"},"content":[{"tag":"ul","data":{"content":"glossary"},"content":[{"tag":"li","content":"to get up"},{"tag":"li","content":"to rise"}]},
            {"tag":"div","data":{"content":"example-sentence"},"content":"I got up at six."}]},
          {"tag":"li","data":{"content":"sense"},"content":[{"tag":"ul","data":{"content":"glossary"},"content":[{"tag":"li","content":"to wake up"}]}]}
        ]}]}}]}]"""

    @Test
    fun sensesFromEachKindOfGlossary() {
        assertEquals(listOf(listOf("to get up", "to rise"), listOf("to wake up")), PlainWords.senses(numbered))
        assertEquals(listOf(listOf("to happen", "to occur")), PlainWords.senses(glossary("to happen", "to occur")))
        assertEquals(listOf(listOf("to get up", "to rise")), PlainWords.senses("""["to get up", "to rise"]"""))
        assertEquals(listOf(listOf("not json")), PlainWords.senses("not json"))
    }

    private fun entry(expression: String, reading: String, vararg senses: List<String>) = TermEntry(
        expression, reading, sourceLength = 2, reasons = emptyList(),
        definitions = senses.mapIndexed { index, glosses -> Definition("JMdict", glossary(*glosses.toTypedArray()), "${index + 1}", "") },
        frequencies = emptyList(), pitchPositions = emptyList(),
    )

    private val okiru = entry(
        "起きる", "おきる",
        listOf("to get up", "to rise"),
        listOf("to wake up", "to be awake"),
        listOf("to occur (usu. of unfavourable incidents)", "to happen"),
    )

    @Test
    fun theMeaningTheLineUses() {
        val plain = PlainWords.plainEntry(LookupResult("起きて", 0, 2, listOf(okiru)), "Something happened.")!!
        assertTrue(plain.inContext)
        assertEquals("to happen, to occur", plain.meaning)
    }

    @Test
    fun withoutATranslationTheDictionarysFirst() {
        val plain = PlainWords.plainEntry(LookupResult("起きて", 0, 2, listOf(okiru)), null)!!
        assertFalse(plain.inContext)
        assertEquals("to get up, to rise", plain.meaning)
    }

    @Test
    fun theWordsTheLineUsesComeFirst() {
        val tsukiau = entry(
            "付き合う", "つきあう",
            listOf("to associate with", "to keep company with", "to go out with", "to go steady with", "to get on with"),
            listOf("to go along with", "to follow someone's lead", "to accompany someone", "to compromise"),
        )
        val plain = PlainWords.plainEntry(LookupResult("付き合ってる", 0, 4, listOf(tsukiau)), "Are they going out?")!!
        assertEquals("to go out with, to go steady with, to associate with", plain.meaning)
    }

    @Test
    fun aCommaInAPhraseSplitsThemWithSemicolons() {
        val kekkou = entry("結構", "けっこう", listOf("not needing", "no, thank you", "fine"))
        assertEquals("fine; no, thank you; not needing", PlainWords.plainEntry(LookupResult("結構", 0, 2, listOf(kekkou)), "I'm fine, thanks.")!!.meaning)
    }

    @Test
    fun aWordThatLeadsOnIsJustTheWord() {
        val soredewa = entry("それでは", "それでは", listOf("well, ...", "right, ...", "now, ..."), listOf("so", "then"), listOf("bye then"))
        assertEquals("well, right, now", PlainWords.plainEntry(LookupResult("それでは", 0, 4, listOf(soredewa)), null)!!.meaning)
        assertEquals("bye then", PlainWords.plainEntry(LookupResult("それでは", 0, 4, listOf(soredewa)), "Bye, see you.")!!.meaning)
    }

    @Test
    fun aLinesOtherWordsAreTheOnesAroundTheWord() {
        val words = LineWords(
            "あの人はもう来ない",
            listOf(
                LineWords.Word(2, 3, "人", setOf("person")),
                LineWords.Word(4, 6, "もう", setOf("already")),
                LineWords.Word(6, 9, "来る", setOf("com")),
            ),
        )
        assertEquals(setOf("person", "com"), words.around(4, 2, "もう"))
        // the same word said again is the same word: in 見て見て, the second 見る's "look" is the first's too
        val twice = LineWords("見て見て", listOf(LineWords.Word(0, 2, "見る", setOf("see", "look")), LineWords.Word(2, 4, "見る", setOf("see", "look"))))
        assertEquals(emptySet<String>(), twice.around(0, 2, "見る"))
        val mou = entry("もう", "もう", listOf("already", "(not) any more"), listOf("jeez", "come on"))
        assertEquals("(not) any more, already", PlainWords.plainEntry(LookupResult("あの人はもう来ない", 4, 2, listOf(mou)), "He won't come anymore.", words)!!.meaning)
    }

    @Test
    fun aWordReadTwoWaysGoesToTheOneTheLineMeans() {
        val kata = entry("方", "かた", listOf("person", "lady", "gentleman"))
        val hou = entry("方", "ほう", listOf("direction", "way", "side"))
        assertEquals("ほう", PlainWords.plainEntry(LookupResult("方", 0, 2, listOf(kata, hou)), "Go that way.")!!.entry.reading)
        assertEquals("かた", PlainWords.plainEntry(LookupResult("方", 0, 2, listOf(kata, hou)), "Who is that?")!!.entry.reading)
    }

    @Test
    fun aCommonWordAsWrittenAndRead() {
        fun tagged(tags: String) = okiru.copy(definitions = okiru.definitions.map { it.copy(termTags = tags) })
        assertTrue(PlainWords.isCommon(tagged("⭐ ichi news16k")))
        assertTrue(PlainWords.isCommon(tagged("P")))
        assertFalse(PlainWords.isCommon(tagged("")))
        assertFalse(PlainWords.isCommon(tagged("ichi news16k")))
    }

    @Test
    fun theMeaningShownsMarks() {
        val yatsu = TermEntry(
            "奴", "やつ", sourceLength = 1, reasons = emptyList(),
            definitions = listOf(
                Definition("JMdict", glossary("fellow", "guy"), "1 n uk", "⭐ ichi"),
                Definition("JMdict", glossary("thing", "object"), "2 n col uk", "⭐ ichi"),
            ),
            frequencies = emptyList(), pitchPositions = emptyList(),
        )
        val marks = PlainWords.marksOf(PlainWords.plainEntry(LookupResult("奴", 0, 1, listOf(yatsu)), "What a strange thing.")!!)
        assertEquals(listOf(MarkKind.Common, MarkKind.Kana, MarkKind.Casual), marks.map { it.kind })
        assertEquals(listOf(MarkKind.Common, MarkKind.Kana), PlainWords.marksOf(PlainWords.plainEntry(LookupResult("奴", 0, 1, listOf(yatsu)), null)!!).map { it.kind })
    }

    private fun name(expression: String, reading: String, vararg rows: Pair<String, String>) = TermEntry(
        expression, reading, sourceLength = expression.length, reasons = emptyList(),
        definitions = rows.map { (tags, glossary) -> Definition("JMnedict [2026-12-09]", glossary, tags, "") },
        frequencies = emptyList(), pitchPositions = emptyList(),
    )

    @Test
    fun aNameSaysWhatKindItIs() {
        // JMnedict has a name's readings where a word's meanings go
        val surname = PlainWords.plainEntry(LookupResult("高橋さん", 0, 2, listOf(name("高橋", "高橋", "surname" to """["たかはし"]"""))), null)!!
        assertEquals("Surname", surname.meaning)
        assertEquals("たかはし", surname.reading)
        // several kinds, each once, the first first; "unclass" only when it's all there is
        val both = name("森川", "森川", "place" to """["もりかわ"]""", "surname" to """["もりかわ","もりがわ"]""", "unclass" to """["しんせん"]""")
        val plain = PlainWords.plainEntry(LookupResult("森川", 0, 2, listOf(both)), null)!!
        assertEquals("Place name or surname", plain.meaning)
        assertEquals("もりかわ・もりがわ・しんせん", plain.reading)
        assertEquals("Name", PlainWords.plainEntry(LookupResult("灯里", 0, 2, listOf(name("灯里", "灯里", "unclass" to """["あかり"]"""))), null)!!.meaning)
        // with the English it has
        val abroad = name("東京", "トンキン", "place" to """["Tonkin (Indo-China)","(Gulf of) Tonkin"]""")
        val far = PlainWords.plainEntry(LookupResult("東京", 0, 2, listOf(abroad)), null)!!
        assertEquals("Place name: Tonkin (Indo-China), (Gulf of) Tonkin", far.meaning)
        assertEquals("トンキン", far.reading)
        assertEquals("Man's full name", PlainWords.plainEntry(LookupResult("山田一郎", 0, 4, listOf(name("山田一郎", "山田一郎", "masc person" to """["やまだいちろう"]"""))), null)!!.meaning)
    }
}
