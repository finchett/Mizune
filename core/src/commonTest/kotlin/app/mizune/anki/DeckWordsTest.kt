package app.mizune.anki

import app.mizune.array
import app.mizune.obj
import app.mizune.parseJson
import app.mizune.string
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DeckWordsTest {
    @Test
    fun tooltipIncludesMatchingSubdecksOnceAcrossNotes() {
        val anki = AnkiConnect(transport = AnkiTransport { _, body ->
            val request = parseJson(body) as JsonObject
            val params = request.obj("params")!!
            val result = when (request.string("action")) {
                "notesInfo" -> {
                    assertEquals("[1,2]", params.array("notes").toString())
                    """[{"cards":[11,12]},{"cards":[21,22,23]}]"""
                }
                "getDecks" -> {
                    assertEquals("[11,12,21,22,23]", params.array("cards").toString())
                    """{"Study::Français":[11,21],"Other":[12],"Study abroad":[22],"Review":[23]}"""
                }
                else -> error("Unexpected request")
            }
            """{"result":$result,"error":null}"""
        })
        assertEquals(listOf("Review", "Study::Français"), anki.decksForNotes(listOf(1L, 2L), setOf("Study", "Review")))
    }

    @Test
    fun refreshKeepsDuplicatesAndOnlyReadsNewNotes() {
        var ids = listOf(1, 2)
        val fetched = mutableListOf<String>()
        val anki = AnkiConnect(transport = AnkiTransport { _, body ->
            val request = parseJson(body) as JsonObject
            val params = request.obj("params")!!
            val result = when (request.string("action")) {
                "findNotes" -> {
                    assertEquals(""""deck:My Deck" OR "deck:Study::Extra"""", params.string("query"))
                    ids.toString()
                }
                "notesInfo" -> {
                    val notes = params.array("notes")!!
                    fetched += notes.toString()
                    notes.joinToString(",", "[", "]") { id ->
                        val word = if (id.toString() == "3") "霧" else "<b>来る</b>"
                        val field = if (id.toString() == "3") "Word" else "Expression"
                        """{"noteId":$id,"modelName":"$field type","fields":{"$field":{"value":"$word"}}}"""
                    }
                }
                else -> error("Unexpected request")
            }
            """{"result":$result,"error":null}"""
        })
        val decks = setOf("My Deck", "Study::Extra")
        val first = anki.deckWords(decks) { _, fields -> CardFormats.wordField(fields) }
        assertEquals(mapOf(1L to "来る", 2L to "来る"), first)
        ids = listOf(2, 3)
        assertEquals(mapOf(2L to "来る", 3L to "霧"), anki.deckWords(decks, first) { _, fields -> CardFormats.wordField(fields) })
        assertEquals(listOf("[1,2]", "[3]"), fetched)
    }

    @Test
    fun maturityAppliesToEveryDeckAndNoMatchesIsAnEmptySet() {
        val anki = AnkiConnect(transport = AnkiTransport { _, body ->
            val request = parseJson(body) as JsonObject
            assertEquals("findNotes", request.string("action"))
            assertEquals("""("deck:Study" OR "deck:Other Deck") prop:ivl>=21""", request.obj("params")!!.string("query"))
            """{"result":[]}"""
        })
        val words = anki.deckWords(setOf("Study", "Other Deck"), matureOnly = true) { _, _ -> "Word" }
        assertEquals(emptyMap(), words)
    }

    @Test
    fun incompleteReplyIsNotAnEmptyDeck() {
        val anki = AnkiConnect(transport = AnkiTransport { _, body ->
            if ("findNotes" in body) """{"result":[1]}""" else """{"result":[]}"""
        })
        assertFailsWith<AnkiException> { anki.deckWords(setOf("Deck")) { _, _ -> "Word" } }
    }
}
