package app.mizune.browser

import app.mizune.anki.AnkiBackend
import app.mizune.anki.AnkiConnect
import app.mizune.anki.AnkiException
import app.mizune.anki.AnkiNotAllowed
import app.mizune.anki.AnkiUnreachable
import app.mizune.anki.CardFormat
import app.mizune.anki.CardMedia
import app.mizune.anki.CardSource
import app.mizune.anki.CardTarget
import app.mizune.anki.CardTemplate
import app.mizune.anki.CardWriter
import app.mizune.anki.MinedWord
import app.mizune.anki.MizuneNoteType
import app.mizune.boolean
import app.mizune.dictionary.KanaToken
import app.mizune.dictionary.LineLookup
import app.mizune.dictionary.Definition
import app.mizune.dictionary.DictionaryDatabase
import app.mizune.dictionary.DictionaryLookup
import app.mizune.dictionary.LineWords
import app.mizune.dictionary.LookupResult
import app.mizune.dictionary.PlainWords
import app.mizune.dictionary.TermEntry
import app.mizune.jsonOf
import app.mizune.long
import app.mizune.number
import app.mizune.obj
import app.mizune.parseJson
import app.mizune.string
import app.mizune.text
import app.mizune.subs.SubtitleEncoding
import app.mizune.subs.SubtitleFiles
import app.mizune.toJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlin.math.roundToInt
import kotlin.io.encoding.Base64

/**
 * What the browser extension asks for (lookups, subtitle files, cards), answered the same way
 * by the Mizune app, when it's installed, and by the extension itself when it isn't. Messages
 * are JSON objects with a "type", in and out; an "id" comes back as it went.
 */
class ExtensionEngine(
    private val database: DictionaryDatabase,
    /**
     * How this runtime is set up: the app's own settings, or the extension's, which it sends as
     * a message's "settings" object (here as JSON, "{}" if there are none).
     */
    private val setup: (settings: String) -> Setup,
    private val tokenize: (String) -> Map<Int, KanaToken> = { emptyMap() },
    private val logError: (String, Throwable) -> Unit = { _, _ -> },
) {
    internal val vocabulary = BrowserAnki()
    private val lookup = DictionaryLookup(database)

    /** Where the engine runs: the app's settings and video tools, or the extension's. */
    interface Setup {
        val ankiEnabled: Boolean
        val decks: Set<String>
        val deckKey: Any
        val highlight: Boolean
        val matureOnly: Boolean
        fun wordField(type: String, fields: List<String>): String?
        fun ankiClosed(): Boolean = false

        /** The language being learned, a hint for reading subtitle files. */
        val targetLanguage: String

        /** Where cards go, or throws an [AnkiException] saying what still has to be set up. */
        fun cardTarget(): CardTarget

        fun anki(): AnkiBackend

        /** A card's media from what the page recorded. */
        fun media(attachments: Attachments): CardMedia

        /** The rest of what "hello" says: version, theme, keys and the player settings. */
        fun hello(): Map<String, Any?>

        /** Starts Anki, where this runtime can: the app can, the extension on its own can't. */
        fun openAnki(): AnkiStart = AnkiStart.Unsupported

        /** Turns Anki cards on, from the dialog that says they're off; false if it can't here. */
        fun enableCards(): Boolean = false
    }

    /** What [Setup.openAnki] did, as the page is told it ("opening", "notFound"…). */
    enum class AnkiStart(val wire: String) {
        /** Anki's starting: AnkiConnect should answer once it's up. */
        Opening("opening"),

        /** Anki's running already, so if nothing answers, it's AnkiConnect that's missing. */
        Running("running"),

        /** No Anki where it's usually installed. */
        NotFound("notFound"),
        Unsupported("unsupported"),
    }

    /** What the page sent for a card: the line's audio as the browser recorded it, and a still. */
    class Attachments(val audio: ByteArray?, val audioType: String?, val image: ByteArray?, val imageType: String?)

    /** Answers [message], a JSON object, with another. */
    fun handle(message: String): String {
        val json = parseJson(message) as? JsonObject ?: return failure("Mizune couldn't read that message").toString()
        val reply = try {
            handle(json)
        } catch (e: Exception) {
            logError("browser ${json.string("type")}", e)
            failure("Mizune couldn't do that: ${e.message}")
        }
        val id = json["id"]
        return (if (id != null) JsonObject(reply + ("id" to id)) else reply).toString()
    }

    private fun setup(message: JsonObject): Setup = setup((message["settings"] as? JsonObject ?: JsonObject(emptyMap())).toString())

    private fun handle(message: JsonObject): JsonObject = when (val type = message.string("type")) {
        "hello" -> {
            splitLines.clear()
            hello(setup(message).also(vocabulary::configure))
        }
        "lookup" -> lookup(message.string("text"), message.int("start"), message.int("length"), simple(message))
        "lookupLine" -> lookupLine(message.string("text"), simple(message), message["frequency"].boolean() != false)
        "comprehension" -> comprehension(message)
        "lineWords" -> {
            val line = split(message.string("text"))
            val known = vocabulary.words?.highlighted
            jsonOf("type" to "lineWords", "words" to line.ranges.map { listOf(it.first, it.last + 1) },
                "styles" to line.words.filter { it.study }.map {
                    listOf(it.start, it.end, it.rank, known?.contains(it.expression) == true)
                })
        }
        in ANKI_READS -> vocabulary.handle(type, message.string("word"), setup(message))
        "subtitles" -> subtitles(message, setup(message))
        "checkCard" -> checkCard(message, setup(message))
        "addCard" -> addCard(message, setup(message))
        "removeCard" -> removeCard(message["noteId"].long() ?: 0, setup(message))
        "addAudio" -> addAudio(message, setup(message))
        "openAnki" -> jsonOf("type" to "openAnki", "state" to setup(message).openAnki().wire)
        "enableCards" -> jsonOf("type" to "enableCards", "enabled" to setup(message).enableCards())
        "cardLook" -> cardLook(message.string("translation"), setup(message))
        else -> failure("Mizune doesn't know \"$type\"; it may need updating")
    }

    private fun hello(setup: Setup): JsonObject = jsonOf(
        "type" to "hello",
        "protocol" to PROTOCOL,
        "dictionaries" to database.dictionaries().count { it.enabled },
        "anki" to setup.ankiEnabled,
    ).let { JsonObject(it + setup.hello().mapValues { (_, v) -> toJson(v) }) }

    /**
     * How a card looks as it's made here, for the options page's preview while the app makes the
     * cards: whether they're on, where they go, and the note type's own templates and CSS over a
     * sample card's fields ("look"; none where Anki can't say and the note type isn't Mizune's own).
     */
    private fun cardLook(translation: String, setup: Setup): JsonObject {
        if (!setup.ankiEnabled) return jsonOf("type" to "cardLook", "enabled" to false)
        val target = try {
            setup.cardTarget()
        } catch (e: AnkiException) {
            return jsonOf("type" to "cardLook", "enabled" to true, "message" to e.message)
        }
        val noteType = target.format.noteType
        val look = try {
            (setup.anki() as? AnkiConnect)?.let { sampleCard(database, it.templates(noteType), it.styling(noteType), target.format, translation) }
        } catch (e: AnkiException) {
            null
        } ?: sampleCard(database, MizuneNoteType.templates, MizuneNoteType.css, target.format, translation).takeIf { noteType == MizuneNoteType.NAME }
        return jsonOf(
            "type" to "cardLook", "enabled" to true,
            "deck" to target.deck, "noteType" to noteType, "tags" to target.tags.joinToString(" "),
            "look" to look,
        )
    }

    /** A word at [start], or with [length] just the text dragged across. */
    private fun find(text: String, start: Int, length: Int): LookupResult? =
        if (length > 0) lookup.lookup(text, start, length) else LineLookup(lookup, text, tokenize).at(start)

    private fun lookupLine(text: String, simple: Simple?, frequency: Boolean): JsonObject {
        val pick = LineLookup(lookup, text, tokenize).automatic(split(text), vocabulary.words?.highlighted, frequency, logError)
        return lookup(text, pick.start, 0, simple, pick.result)
    }

    /** Scores a complete Japanese caption track against the words currently in the selected decks. */
    private fun comprehension(message: JsonObject): JsonObject {
        val lines = (message["lines"] as? JsonArray)?.mapNotNull { it.text() } ?: emptyList()
        val known = vocabulary.words?.known ?: return jsonOf("type" to "comprehension", "percentage" to null)
        val counts = app.mizune.dictionary.Comprehension.index(lines) { split(it) }.counts
        val total = counts.values.sum()
        val matched = counts.entries.sumOf { (word, count) -> if (word in known) count else 0 }
        val score = if (total == 0) null else (100.0 * matched / total).roundToInt()
        return jsonOf("type" to "comprehension", "percentage" to score, "matched" to matched, "total" to total)
    }

    /** What a lookup asks of a simple lookup: the word's meaning in its line, said in [translation]. */
    private class Simple(val translation: String?)

    private fun simple(message: JsonObject): Simple? =
        if (message["simple"].boolean() == true) Simple(message["translation"].text()?.ifBlank { null }) else null

    private fun lookup(text: String, start: Int, length: Int, simple: Simple? = null, picked: LookupResult? = find(text, start, length)): JsonObject {
        val result = picked
            ?: return jsonOf("type" to "lookup", "start" to start, "matchLength" to 0, "entries" to emptyList<Any>())
        // a native message from the app can be at most 1 MB; long dictionaries can come near that
        var entries = result.entries
        while (true) {
            val reply = jsonOf("type" to "lookup", "start" to start, "matchLength" to result.matchLength, "entries" to entriesJson(result.copy(entries = entries)))
            if (reply.toString().length < 900_000 || entries.size <= 1) {
                val plain = simple?.let { plainJson(result, it, entries) } ?: return reply
                return JsonObject(reply + ("plain" to plain))
            }
            entries = entries.dropLast(1)
        }
    }

    /**
     * The simple lookup's word in [result] as the extension draws it: which of the [sent] entries it
     * is, its meaning in its line, a name's readings and the word's marks.
     */
    private fun plainJson(result: LookupResult, simple: Simple, sent: List<TermEntry>): JsonObject? {
        val plain = PlainWords.plainEntry(result, simple.translation, split(result.text)) ?: return null
        val index = sent.indexOf(plain.entry).takeIf { it >= 0 } ?: return null
        return jsonOf(
            "entry" to index,
            "rank" to PlainWords.frequencyRank(plain.entry),
            "deckWord" to vocabulary.words?.all?.let { all ->
                plain.entry.expression.takeIf { it in all } ?: split(result.text).words.firstOrNull {
                    it.start == result.start && it.end == result.start + plain.entry.sourceLength && it.expression in all
                }?.expression
            },
            "meaning" to plain.meaning,
            "inContext" to plain.inContext,
            "reading" to plain.reading,
            "marks" to PlainWords.marksOf(plain).map { mapOf("kind" to it.kind.name.lowercase(), "says" to it.says) },
        )
    }

    // lines split into words, for each word's meaning not to be matched against what the others say;
    // an episode's worth kept, as the line's looked up again on every click
    private val splitLines = LinkedHashMap<String, LineWords>()

    private fun split(text: String): LineWords = splitLines.getOrPut(text) {
        if (splitLines.size >= SPLIT_LINES_KEPT) splitLines.remove(splitLines.keys.first())
        LineLookup(lookup, text, tokenize).split()
    }

    private fun entriesJson(result: LookupResult) = result.entries.map { entry ->
        jsonOf(
            "expression" to entry.expression,
            "reading" to entry.reading,
            "length" to entry.sourceLength,
            "reasons" to entry.reasons,
            "pitch" to entry.pitchPositions,
            "frequencies" to entry.frequencies.map { mapOf("dictionary" to it.dictionaryTitle, "display" to it.display) },
            "definitions" to entry.definitions.map {
                mapOf("dictionary" to it.dictionaryTitle, "glossary" to it.glossaryJson, "definitionTags" to it.definitionTags, "termTags" to it.termTags)
            },
        )
    }

    /** A subtitle file the page found or the user dropped on it: its bytes, decoded and parsed as the app would. */
    private fun subtitles(message: JsonObject, setup: Setup): JsonObject {
        val name = message.string("name")
        val bytes = Base64.decode(message.string("data"))
        val text = SubtitleEncoding.decode(bytes, name, listOf(setup.targetLanguage))
        val track = SubtitleFiles.parseSidecar(name, text)
            ?: return failure("There are no lines in $name that Mizune can read")
        return jsonOf("type" to "subtitles", "cues" to track.cues.map { mapOf("start" to it.start, "end" to it.end, "text" to it.text) })
    }

    /** The word a card message names, where it'll go, and its entry's own form. */
    private class Card(val word: MinedWord, val target: CardTarget, val expression: String)

    private class Refused(val reply: JsonObject) : Exception()

    /** The [Card] the message names; throws [Refused] with the failure to answer with. */
    private fun card(message: JsonObject, setup: Setup): Card {
        if (!setup.ankiEnabled) throw Refused(failure("Turn on Anki cards in Mizune's settings first", "cardsOff"))
        val target = try {
            setup.cardTarget().let { if (message["anyway"].boolean() == true) it.copy(allowDuplicates = true) else it }
        } catch (e: AnkiException) {
            // reaching Anki for the note type's fields: said as the card's own would be
            if (e is AnkiUnreachable || e is AnkiNotAllowed) throw e
            // a closed Anki first: choosing a note type and deck needs it open anyway
            setup.anki().decks()
            throw Refused(failure(e.message ?: "Anki isn't set up in Mizune yet", "setup"))
        }
        val line = message.obj("line") ?: throw Refused(failure("The card has no line"))
        val sentence = line.string("text")
        val start = message.int("start")
        val result = find(sentence, start, message.int("length")) ?: throw Refused(failure("Nothing to look up there"))
        val expression = message.string("expression")
        val reading = message.string("reading")
        val entry = result.entries.firstOrNull { it.expression == expression && (reading.isEmpty() || it.reading == reading) }
            ?: throw Refused(failure("$expression isn't in the dictionaries any more"))
        val word = MinedWord(
            sentence = sentence,
            wordStart = start,
            wordLength = entry.sourceLength,
            entry = entry,
            translation = message.string("translation").ifEmpty { null },
            videoName = message.string("title").ifEmpty { "Browser" },
            start = line["start"].number() ?: 0.0,
            end = line["end"].number() ?: 0.0,
        )
        return Card(word, target, entry.expression)
    }

    private fun duplicate(e: CardWriter.Duplicate, card: Card) = jsonOf(
        "type" to "duplicate",
        "noteId" to e.noteId,
        "message" to "${card.expression} with this sentence is in Anki already",
    )

    /**
     * Runs [block] for the card [message] names, answering Anki's refusals as the page expects
     * them: with a "problem" when the page can help ("ankiClosed", "ankiNotAllowed", "cardsOff", "setup").
     */
    private fun withCard(message: JsonObject, setup: Setup, block: (Card) -> JsonObject): JsonObject {
        var card: Card? = null
        return try {
            block(card(message, setup).also { card = it })
        } catch (e: Refused) {
            e.reply
        } catch (e: CardWriter.Duplicate) {
            duplicate(e, card!!)
        } catch (e: AnkiUnreachable) {
            failure(e.message!!, "ankiClosed")
        } catch (e: AnkiNotAllowed) {
            failure(e.message!!, "ankiNotAllowed")
        } catch (e: AnkiException) {
            failure(e.message ?: "Anki refused the card")
        }
    }

    /**
     * Whether the card can go in, before the page spends time recording for it, which media its
     * note type has a field for, and the deck it goes into.
     */
    private fun checkCard(message: JsonObject, setup: Setup) = withCard(message, setup) { card ->
        CardWriter(setup.anki()).check(card.word, card.target)
        val sources = card.target.format.fields.values.toSet()
        jsonOf(
            "type" to "canAdd", "audio" to (CardSource.SentenceAudio in sources), "image" to (CardSource.Screenshot in sources),
            "deck" to card.target.deck,
        )
    }

    private fun addCard(message: JsonObject, setup: Setup) = withCard(message, setup) { card ->
        val attachments = Attachments(
            audio = message.string("audio").ifEmpty { null }?.let { Base64.decode(it) },
            audioType = message.string("audioType").ifEmpty { null },
            image = message.string("image").ifEmpty { null }?.let { Base64.decode(it) },
            imageType = message.string("imageType").ifEmpty { null },
        )
        val added = CardWriter(setup.anki()).add(card.word, card.target, setup.media(attachments))
        val missing = added.missing.joinToString(" or ").ifEmpty { null }
        jsonOf("type" to "added", "noteId" to added.noteId, "message" to "Added ${card.expression} to Anki" + (missing?.let { " (no $it)" } ?: ""))
    }

    /** The line's audio for a card that went in without it, the toolbar button having let the page record it (Chrome). */
    private fun addAudio(message: JsonObject, setup: Setup) = withCard(message, setup) { card ->
        val noteId = message["noteId"].long() ?: return@withCard failure("Which card?")
        val attachments = Attachments(
            audio = message.string("audio").ifEmpty { null }?.let { Base64.decode(it) },
            audioType = message.string("audioType").ifEmpty { null },
            // filmed as the line was recorded, in place of the card's still
            image = message.string("image").ifEmpty { null }?.let { Base64.decode(it) },
            imageType = message.string("imageType").ifEmpty { null },
        )
        val added = CardWriter(setup.anki()).addAudio(noteId, card.word, card.target, setup.media(attachments))
        val moving = attachments.image != null
        jsonOf(
            "type" to "audioAdded", "added" to added,
            "message" to when {
                !added -> "${card.expression} has no field for audio"
                moving -> "Added ${card.expression}’s line and a moving picture"
                else -> "Added ${card.expression}’s line"
            },
        )
    }

    private fun removeCard(noteId: Long, setup: Setup): JsonObject = try {
        CardWriter(setup.anki()).remove(noteId)
        jsonOf("type" to "removed", "message" to "Removed the card from Anki")
    } catch (e: AnkiUnreachable) {
        failure(e.message!!, "ankiClosed")
    } catch (e: AnkiException) {
        failure(e.message ?: "Anki refused")
    }

    private fun JsonObject.int(key: String): Int = this[key].long()?.toInt() ?: 0

    companion object {
        /** Raised when the messages change in a way an older extension or app can't follow. */
        const val PROTOCOL = 1
        private const val SPLIT_LINES_KEPT = 1_000

        private val ANKI_READS = setOf("ankiStatus", "ankiDecks", "deckNames", "refreshDeck")
        /** Work that waits for Anki or video tools runs alongside lookups. */
        val SLOW = ANKI_READS + setOf("checkCard", "addCard", "removeCard", "addAudio", "openAnki", "enableCards", "cardLook")

        /**
         * A sample card of [format], for a preview: the note type's [templates] and [css], and its
         * fields filled as a card's would be, from a word looked up in the dictionaries there are
         * (or a stand-in), with [SAMPLE_AUDIO] and [SAMPLE_IMAGE] for its media.
         */
        fun sampleCard(database: DictionaryDatabase, templates: List<CardTemplate>, css: String, format: CardFormat, translation: String): Map<String, Any?> {
            val found = runCatching { DictionaryLookup(database).lookup(SAMPLE_SENTENCE, SAMPLE_START) }.getOrNull()
                ?.takeIf { it.entries.isNotEmpty() }
            val entry = found?.entries?.first() ?: SAMPLE_ENTRY
            val word = MinedWord(
                SAMPLE_SENTENCE, SAMPLE_START, found?.matchLength ?: 2, entry, translation.ifEmpty { null },
                "Show 01", 83.765, 85.345, audioFile = SAMPLE_AUDIO, imageFile = SAMPLE_IMAGE,
            )
            return mapOf(
                "templates" to templates.map { mapOf("name" to it.name, "front" to it.front, "back" to it.back) },
                "css" to css,
                "fields" to word.fields(format),
            )
        }

        /** An error, with what kind of [problem] it is when the page shows its own help for it. */
        fun failure(message: String, problem: String? = null): JsonObject =
            if (problem == null) jsonOf("type" to "error", "message" to message)
            else jsonOf("type" to "error", "message" to message, "problem" to problem)
    }
}

private const val SAMPLE_SENTENCE = "今日はいい天気ですね"
/** Where 天気 starts in it. */
private const val SAMPLE_START = 5
/** The media a sample card names, which the preview puts its own pictures in for. */
private const val SAMPLE_AUDIO = "mizune-sample.ogg"
private const val SAMPLE_IMAGE = "mizune-sample.webp"

/** 天気, for a preview when no dictionary has it. */
private val SAMPLE_ENTRY = TermEntry(
    "天気", "てんき", 2, emptyList(),
    listOf(
        Definition("Sample", "[\"weather\",\"the elements\"]", "n", ""),
        Definition("Sample", "[\"fair weather\",\"fine weather\"]", "n", ""),
    ),
    emptyList(), listOf(1),
)
