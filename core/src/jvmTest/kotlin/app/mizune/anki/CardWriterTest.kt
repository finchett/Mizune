package app.mizune.anki

import app.mizune.dictionary.Definition
import app.mizune.dictionary.TermEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CardWriterTest {
    /** A collection in memory: one deck, the Sentences+ note type, notes as field maps. */
    private class FakeAnki : AnkiBackend {
        val notes = mutableMapOf<Long, Map<String, String>>()
        val media = mutableListOf<String>()
        val types = mutableListOf("Japanese sentences+")
        val deckNames = mutableListOf("Mining")
        val made = mutableListOf<String>()
        var noteCss: String? = null
        override fun noteTypes() = types.toList()
        override fun fieldNames(noteType: String) = when (noteType) {
            "Japanese sentences+" -> CardFormats.JapaneseSentencesPlus.fields.keys.toList()
            in types -> MizuneNoteType.fields
            else -> emptyList()
        }
        override fun decks() = deckNames.toList()
        override fun createNoteType(name: String, fields: List<String>, css: String, templates: List<CardTemplate>) {
            types += name
            noteCss = css
            made += "note type $name"
        }
        override fun createDeck(name: String) {
            deckNames += name
            made += "deck $name"
        }
        override fun findNotes(deck: String, field: String, value: String) =
            notes.filterValues { it[field] == value }.keys.toList()
        override fun storeMedia(name: String, data: ByteArray): String = name.also { media += it }
        override fun addNote(deck: String, noteType: String, fields: Map<String, String>, tags: List<String>, allowDuplicate: Boolean): Long =
            (notes.size + 1L).also { notes[it] = fields }
        override fun deleteNotes(ids: List<Long>) { ids.forEach(notes::remove) }
        override fun updateFields(noteId: Long, fields: Map<String, String>) {
            notes[noteId] = notes.getValue(noteId) + fields
        }
    }

    private val word = MinedWord(
        sentence = "初日はこんなもんでしょ", wordStart = 0, wordLength = 2,
        entry = TermEntry("初日", "しょにち", 2, emptyList(), listOf(Definition("JMdict", """["first day"]""", "n", "")), emptyList(), emptyList()),
        translation = null, videoName = "Show 01", start = 10.0, end = 12.0,
    )

    private val dir: File = Files.createTempDirectory("cards").toFile()

    private inner class Media(val audioWorks: Boolean, val picture: Boolean = true) : FileCardMedia(dir) {
        var made = 0
        override fun audio(word: MinedWord, out: File) = audioWorks.also { if (it) { out.writeText("ogg"); made++ } }
        override fun image(word: MinedWord, base: File) =
            if (picture) File(base.path + ".webp").also { it.writeText("img"); made++ } else null
    }

    private val target = CardTarget(CardFormats.JapaneseSentencesPlus, "Mining", listOf("mizune"))

    @Test fun addsWithMediaThenRefusesTheDuplicateBeforeMakingMedia() {
        val anki = FakeAnki()
        val writer = CardWriter(anki)
        val added = writer.add(word, target, Media(audioWorks = true))
        assertEquals(emptyList<String>(), added.missing)
        assertEquals("[sound:Show_01_00m10s000ms_00m12s000ms.ogg]", anki.notes.getValue(added.noteId)["SentAudio"])
        assertEquals("<img alt=\"snapshot\" src=\"Show_01_00m10s000ms_00m12s000ms.webp\">", anki.notes.getValue(added.noteId)["Image"])
        assertTrue("temporary media are cleaned up", dir.listFiles().isNullOrEmpty())

        val again = Media(audioWorks = true)
        try {
            writer.add(word, target, again)
            fail("duplicate accepted")
        } catch (e: CardWriter.Duplicate) {
            assertEquals(added.noteId, e.noteId)
        }
        assertEquals("no media made for a duplicate", 0, again.made)

        writer.remove(added.noteId)
        assertTrue(anki.notes.isEmpty())
    }

    @Test fun addsTheAudioToACardThatWentInWithoutIt() {
        val anki = FakeAnki()
        val writer = CardWriter(anki)
        val added = writer.add(word, target, Media(audioWorks = false))
        val before = anki.notes.getValue(added.noteId)
        assertTrue(writer.addAudio(added.noteId, word, target, Media(audioWorks = true, picture = false)))
        val after = anki.notes.getValue(added.noteId)
        assertEquals("[sound:Show_01_00m10s000ms_00m12s000ms.ogg]", after["SentAudio"])
        assertEquals("only the audio changes", before - "SentAudio", after - "SentAudio")
        assertTrue("no audio, nothing changed", !writer.addAudio(added.noteId, word, target, Media(audioWorks = false)))
    }

    @Test fun thePictureFilmedWithTheAudioTakesTheStillsPlace() {
        val anki = FakeAnki()
        val writer = CardWriter(anki)
        val added = writer.add(word, target, Media(audioWorks = false))
        val picture = target.format.fields.filterValues { it == CardSource.Screenshot }.keys.single()
        val still = anki.notes.getValue(added.noteId).getValue(picture)
        assertTrue(writer.addAudio(added.noteId, word, target, Media(audioWorks = true)))
        val after = anki.notes.getValue(added.noteId)
        assertEquals("[sound:Show_01_00m10s000ms_00m12s000ms.ogg]", after["SentAudio"])
        assertEquals("<img alt=\"snapshot\" src=\"Show_01_00m10s000ms_00m12s000ms_moving.webp\">", after[picture])
        assertTrue(still != after[picture])
    }

    @Test fun addsTheDuplicateWhenAllowed() {
        val anki = FakeAnki()
        val writer = CardWriter(anki)
        val first = writer.add(word, target, Media(audioWorks = true))
        val again = writer.add(word, CardTarget(target.format, target.deck, target.tags, allowDuplicates = true), Media(audioWorks = true))
        assertTrue(again.noteId != first.noteId)
        assertEquals(2, anki.notes.size)
    }

    @Test fun missingAudioStillAddsTheCard() {
        val anki = FakeAnki()
        val added = CardWriter(anki).add(word, target, Media(audioWorks = false))
        assertEquals(listOf("audio"), added.missing)
        assertEquals("", anki.notes.getValue(added.noteId)["SentAudio"])
    }

    @Test fun missingDeckIsExplained() {
        try {
            CardWriter(FakeAnki()).add(word, CardTarget(target.format, "Nope", emptyList()), Media(true))
            fail("added to a missing deck")
        } catch (e: AnkiException) {
            assertEquals("Deck \"Nope\" isn't in Anki", e.message)
        }
    }

    @Test fun searchTermsAreLiteral() {
        assertEquals("\"SentKanji:a\\*b\\_c\\\"d\"", AnkiBackend.quote("SentKanji:a*b_c\"d"))
    }

    @Test fun onlyTheFirstCardSetsTheTranslationHint() {
        val anki = FakeAnki()
        val writer = CardWriter(anki)
        val target = CardTarget(MizuneNoteType.FORMAT, MizuneNoteType.DECK, emptyList(), translationHint = "Mostrar traducción")
        writer.check(word, target)
        val css = MizuneNoteType.css.replace("Show translation", "Mostrar traducción")
        assertTrue("content: \"Mostrar traducción\"" in css)
        assertEquals(css, anki.noteCss)
        writer.check(word, target.copy(translationHint = "Afficher la traduction"))
        assertEquals(css, anki.noteCss)
        assertEquals(2, anki.made.size)
    }

    @Test fun translationHintsStayInsideTheCssStringAndStyleElement() {
        assertEquals(MizuneNoteType.css, MizuneNoteType.css(""))
        assertEquals(MizuneNoteType.css, MizuneNoteType.css("Show translation"))
        assertEquals(MizuneNoteType.css, MizuneNoteType.css("a".repeat(129)))
        val css = MizuneNoteType.css("A\"\\\n</style>")
        assertEquals(MizuneNoteType.css.replace("Show translation", "A\\22 \\5c \\a \\3c /style>"), css)
    }

    @Test fun mizunesOwnNoteTypeAndDeckAreMadeForTheFirstCard() {
        val anki = FakeAnki()
        val writer = CardWriter(anki)
        val mizune = CardTarget(MizuneNoteType.FORMAT, MizuneNoteType.DECK, listOf("mizune"))
        val added = writer.add(word, mizune, Media(audioWorks = true))
        assertEquals(listOf("note type Mizune", "deck Mizune"), anki.made)
        assertEquals(MizuneNoteType.css, anki.noteCss)
        val note = anki.notes.getValue(added.noteId)
        assertEquals("初日", note["Word"])
        assertEquals("<b>初日</b>はこんなもんでしょ", note["Sentence"])
        assertEquals("[sound:Show_01_00m10s000ms_00m12s000ms.ogg]", note["Audio"])
        // made once
        writer.add(word, mizune.copy(allowDuplicates = true), Media(audioWorks = true))
        assertEquals(2, anki.made.size)
        // another deck chosen: it isn't made
        val other = FakeAnki()
        try {
            CardWriter(other).add(word, mizune.copy(deck = "Sentences"), Media(audioWorks = true))
            fail("a missing deck that isn't Mizune's was made")
        } catch (e: AnkiException) {
            assertEquals("Deck \"Sentences\" isn't in Anki", e.message)
        }
        assertEquals(listOf("note type Mizune"), other.made)
    }
}
