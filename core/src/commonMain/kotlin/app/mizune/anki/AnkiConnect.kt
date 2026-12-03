package app.mizune.anki

import app.mizune.boolean
import app.mizune.isString
import app.mizune.jsonOf
import app.mizune.long
import app.mizune.obj
import app.mizune.parseJson
import app.mizune.string
import app.mizune.text
import app.mizune.toJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlin.io.encoding.Base64

/** One of a note type's cards: its name ("Card 1"), and its front and back templates. */
data class CardTemplate(val name: String, val front: String, val back: String)

open class AnkiException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Nothing answers at Anki's address: Anki isn't running, or it hasn't AnkiConnect. */
class AnkiUnreachable(cause: Throwable? = null) : AnkiException("Anki isn't running, or AnkiConnect isn't installed", cause)

/** AnkiConnect turns this browser away until it's allowed in, in Anki ([AnkiConnect.requestPermission]). */
class AnkiNotAllowed : AnkiException("Anki hasn't allowed this browser yet")

/**
 * Sends a request to AnkiConnect and returns its reply. Each platform has its own way of
 * making the request; it reports a refused connection as [AnkiUnreachable], AnkiConnect's
 * 403 as [AnkiNotAllowed], and anything else as [AnkiException].
 */
fun interface AnkiTransport {
    fun post(url: String, body: String): String
}

/** The platform's way of reaching AnkiConnect: HttpURLConnection on the JVM, XMLHttpRequest in a browser. */
expect fun defaultAnkiTransport(): AnkiTransport

/**
 * The AnkiConnect add-on's HTTP API (version 6). The same API is served by desktop Anki with
 * AnkiConnect installed and by AnkiConnect Android, so this works against either.
 */
class AnkiConnect(
    private val url: String = DEFAULT_URL,
    private val transport: AnkiTransport = defaultAnkiTransport(),
) : AnkiBackend {

    fun version(): Int = (call("version").long() ?: 0L).toInt()

    /**
     * Asks Anki to let this origin in. A browser extension's requests carry its own origin,
     * which AnkiConnect refuses until the user allows it in the dialog this opens in Anki.
     * True once it's allowed.
     */
    fun requestPermission(): Boolean = (call("requestPermission") as? JsonObject)?.string("permission") == "granted"

    override fun decks(): List<String> = strings(call("deckNames"))

    override fun noteTypes(): List<String> = strings(call("modelNames"))

    override fun createNoteType(name: String, fields: List<String>, css: String, templates: List<CardTemplate>) {
        val cards = templates.map { mapOf("Name" to it.name, "Front" to it.front, "Back" to it.back) }
        call("createModel", jsonOf("modelName" to name, "inOrderFields" to fields, "css" to css, "isCloze" to false, "cardTemplates" to cards))
    }

    override fun createDeck(name: String) {
        call("createDeck", jsonOf("deck" to name))
    }

    override fun fieldNames(noteType: String): List<String> =
        strings(call("modelFieldNames", jsonOf("modelName" to noteType)))

    /** [noteType]'s cards, each with its front and back template, in Anki's order. */
    fun templates(noteType: String): List<CardTemplate> {
        val cards = call("modelTemplates", jsonOf("modelName" to noteType)) as? JsonObject ?: return emptyList()
        return cards.entries.map { (name, sides) ->
            val both = sides as? JsonObject
            CardTemplate(name, both?.string("Front").orEmpty(), both?.string("Back").orEmpty())
        }
    }

    /** [noteType]'s card CSS. */
    fun styling(noteType: String): String =
        (call("modelStyling", jsonOf("modelName" to noteType)) as? JsonObject)?.string("css").orEmpty()

    /** A file from Anki's media folder, or null when there's none of that name. */
    fun mediaFile(name: String): ByteArray? =
        call("retrieveMediaFile", jsonOf("filename" to name))?.takeIf { it.isString() }?.text()?.let { Base64.decode(it) }

    /** Saves a file into Anki's media folder and returns the name Anki stored it under. */
    override fun storeMedia(name: String, data: ByteArray): String =
        call("storeMediaFile", jsonOf("filename" to name, "data" to Base64.encode(data))).text() ?: name

    /** Adds a note and returns its id. Unless [allowDuplicate], Anki refuses duplicates of the first field within the deck. */
    override fun addNote(deck: String, noteType: String, fields: Map<String, String>, tags: List<String>, allowDuplicate: Boolean): Long {
        val note = JsonObject(note(deck, noteType, fields, allowDuplicate) + ("tags" to toJson(tags)))
        return call("addNote", jsonOf("note" to note)).long() ?: throw AnkiException("Unexpected reply from $url")
    }

    /**
     * Why Anki would refuse this note (a duplicate, a missing deck), or null if it would take it,
     * or if this AnkiConnect is too old to say.
     */
    override fun cannotAdd(deck: String, noteType: String, fields: Map<String, String>): String? {
        val result = try {
            call("canAddNotesWithErrorDetail", jsonOf("notes" to listOf(note(deck, noteType, fields))))
        } catch (e: AnkiException) {
            // too old to say: ask the slow way
            if ("unsupported action" in e.message.orEmpty()) return super.cannotAdd(deck, noteType, fields) else throw e
        }
        val detail = (result as? JsonArray)?.obj(0) ?: return null
        return if (detail["canAdd"].boolean() ?: true) null else detail.string("error", "Anki won't add this card")
    }

    /** Ids of the notes in [deck] whose [field] is exactly [value]. */
    override fun findNotes(deck: String, field: String, value: String): List<Long> {
        val query = AnkiBackend.quote("deck:$deck") + " " + AnkiBackend.quote("$field:$value")
        val array = call("findNotes", jsonOf("query" to query)) as? JsonArray ?: return emptyList()
        return array.mapNotNull { it.long() }
    }

    override fun updateFields(noteId: Long, fields: Map<String, String>) {
        call("updateNoteFields", jsonOf("note" to mapOf("id" to noteId, "fields" to fields)))
    }

    override fun deleteNotes(ids: List<Long>) {
        call("deleteNotes", jsonOf("notes" to ids))
    }

    private fun note(deck: String, model: String, fields: Map<String, String>, allowDuplicate: Boolean = false) = jsonOf(
        "deckName" to deck,
        "modelName" to model,
        "fields" to fields,
        "options" to mapOf("allowDuplicate" to allowDuplicate),
    )

    private fun call(action: String, params: JsonObject? = null): JsonElement? {
        val body = jsonOf("action" to action, "version" to 6).let { if (params != null) JsonObject(it + ("params" to params)) else it }
        val response = transport.post(url, body.toString())
        val json = parseJson(response) as? JsonObject ?: throw AnkiException("Unexpected reply from $url")
        val error = json["error"]
        if (error != null && error != JsonNull) throw AnkiException(error.text().orEmpty())
        return json["result"]
    }

    private fun strings(value: JsonElement?): List<String> =
        (value as? JsonArray)?.mapNotNull { it.text() } ?: emptyList()

    companion object {
        const val DEFAULT_URL = "http://127.0.0.1:8765"
    }
}
