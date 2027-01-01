package app.mizune.anki

/** Where cards go: desktop Anki through AnkiConnect, or AnkiDroid on the phone itself. */
interface AnkiBackend {
    fun noteTypes(): List<String>

    /** Field names of a note type, in order. */
    fun fieldNames(noteType: String): List<String>

    fun decks(): List<String>

    /** Ids of the notes in [deck] whose [field] is exactly [value]. */
    fun findNotes(deck: String, field: String, value: String): List<Long>

    /** Saves [data] into the collection's media as [name] and returns the name it was stored under. */
    fun storeMedia(name: String, data: ByteArray): String

    /** Adds a note and returns its id; with [allowDuplicate], even if [cannotAdd] would call it a duplicate. */
    fun addNote(deck: String, noteType: String, fields: Map<String, String>, tags: List<String>, allowDuplicate: Boolean): Long

    fun deleteNotes(ids: List<Long>)

    /** Makes a note type of [fields], with [css] and a card for each of [templates]. */
    fun createNoteType(name: String, fields: List<String>, css: String, templates: List<CardTemplate>): Unit =
        throw AnkiException("This Anki can't make note types")

    fun createDeck(name: String): Unit = throw AnkiException("This Anki can't make decks")

    /** Sets some of a note's fields, leaving the others as they are. */
    fun updateFields(noteId: Long, fields: Map<String, String>): Unit =
        throw AnkiException("This Anki can't change a card once it's in")

    /**
     * Why the note would be refused, or null if it would be taken. The first field has to be
     * new to the deck, as Anki's own duplicate check has it.
     */
    fun cannotAdd(deck: String, noteType: String, fields: Map<String, String>): String? {
        if (deck !in decks()) return "deck was not found: $deck"
        val first = fieldNames(noteType).firstOrNull() ?: return "model was not found: $noteType"
        return if (findNotes(deck, first, fields[first].orEmpty()).isNotEmpty()) DUPLICATE else null
    }

    companion object {
        /** AnkiConnect's wording for a duplicate, which the other backends use too. */
        const val DUPLICATE = "cannot create note because it is a duplicate"

        /** A search term Anki takes literally: quoted, with its wildcards and quotes escaped. */
        fun quote(term: String) = "\"" + term.replace(Regex("""([\\"*_])"""), "\\\\$1") + "\""
    }
}

/** A card's media, made by whatever each platform has for cutting video. */
interface CardMedia {
    /** The line's audio as Ogg Opus, or null if it couldn't be made. */
    fun audio(word: MinedWord): ByteArray?

    /** The line's picture, or null if it couldn't be made. */
    fun image(word: MinedWord): Picture?
}

/** A picture and the extension its format goes by ("avif", "webp"). */
class Picture(val extension: String, val data: ByteArray)

/** Where new cards go and how they're filled; [allowDuplicates] adds them even if the deck has the card. */
data class CardTarget(
    val format: CardFormat,
    val deck: String,
    val tags: List<String>,
    val allowDuplicates: Boolean = false,
    /** Only used when creating the built-in note type. */
    val translationHint: String = "",
)

/** Adds mined words to Anki: the checks first, then the media, then the note. */
class CardWriter(private val anki: AnkiBackend) {

    /** The note that was made, and which media couldn't be (e.g. "audio"). */
    class Added(val noteId: Long, val missing: List<String>)

    /** Anki already has this card; [noteId] is it, when it could be found. */
    class Duplicate(val noteId: Long?) : AnkiException("Already in Anki")

    fun add(word: MinedWord, target: CardTarget, media: CardMedia): Added {
        val format = target.format
        // before spending time on media: a closed Anki, a duplicate or a missing deck fail here
        check(word, target)

        val sources = format.fields.values.toSet()
        val base = word.mediaBaseName()
        val missing = mutableListOf<String>()
        fun store(what: String, name: String, data: ByteArray?): String? =
            if (data != null && data.isNotEmpty()) anki.storeMedia(name, data) else null.also { missing += what }
        val audio = if (CardSource.SentenceAudio in sources) store("audio", "$base.ogg", media.audio(word)) else null
        val image = if (CardSource.Screenshot in sources) {
            val picture = media.image(word)
            store("screenshot", "$base.${picture?.extension}", picture?.data)
        } else null

        val fields = word.copy(audioFile = audio, imageFile = image).fields(format)
        return Added(anki.addNote(target.deck, format.noteType, fields, target.tags, target.allowDuplicates), missing)
    }

    /** Throws [Duplicate] if Anki has the card already (unless that's allowed), or why it can't be added. */
    fun check(word: MinedWord, target: CardTarget) {
        val format = target.format
        // Mizune's own note type and deck, on the first card that goes into them
        MizuneNoteType.ensure(anki, format.noteType, target.deck, target.translationHint)
        val textFields = word.fields(format)
        anki.cannotAdd(target.deck, format.noteType, textFields)?.let { reason ->
            if (AnkiBackend.DUPLICATE in reason || "duplicate" in reason) {
                if (target.allowDuplicates) return
                // remember which note it is, so it can be taken out again
                val first = anki.fieldNames(format.noteType).firstOrNull()
                throw Duplicate(first?.let { anki.findNotes(target.deck, it, textFields[it].orEmpty()).firstOrNull() })
            }
            throw AnkiException(friendly(reason, target))
        }
    }

    fun remove(noteId: Long) = anki.deleteNotes(listOf(noteId))

    /**
     * The line's audio for a card that went in without it ([noteId], added from [word]), and the
     * picture filmed while it was recorded, in place of the card's still, if there is one: true
     * if the audio's in now, false if there was no audio to add or no field for it.
     */
    fun addAudio(noteId: Long, word: MinedWord, target: CardTarget, media: CardMedia): Boolean {
        val format = target.format
        val audioFields = format.fields.filterValues { it == CardSource.SentenceAudio }.keys
        if (audioFields.isEmpty()) return false
        val data = media.audio(word)?.takeIf { it.isNotEmpty() } ?: return false
        val base = word.mediaBaseName()
        val name = anki.storeMedia("$base.ogg", data)
        val values = audioFields.associateWith { word.copy(audioFile = name).field(CardSource.SentenceAudio) }.toMutableMap()
        val pictureFields = format.fields.filterValues { it == CardSource.Screenshot }.keys
        val picture = if (pictureFields.isEmpty()) null else media.image(word)?.takeIf { it.data.isNotEmpty() }
        if (picture != null) {
            // a name of its own, so Anki shows the new one rather than the still it has by that name
            val image = anki.storeMedia("${base}_moving.${picture.extension}", picture.data)
            pictureFields.forEach { values[it] = word.copy(imageFile = image).field(CardSource.Screenshot) }
        }
        anki.updateFields(noteId, values)
        return true
    }

    companion object {
        fun friendly(message: String, target: CardTarget) = when {
            "duplicate" in message -> "Already in Anki"
            "model was not found" in message -> "Note type \"${target.format.noteType}\" isn't in Anki"
            "deck was not found" in message -> "Deck \"${target.deck}\" isn't in Anki"
            else -> message
        }
    }
}
