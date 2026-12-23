package app.mizune.ios

import app.mizune.*
import app.mizune.anki.MinedWord
import app.mizune.anki.MizuneNoteType
import app.mizune.dictionary.*
import app.mizune.subs.*
import app.mizune.subs.sync.SubtitleSync
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

data class WordBoundary(val offset: Int, val length: Int, val particle: Boolean)
interface JapaneseTokenizer {
    fun boundaries(text: String): List<WordBoundary>
}

/** Swift uses NSString ranges, which share Kotlin's UTF-16 offsets. */
class Study internal constructor(private val database: DictionaryDatabase) {
    private val dictionary = DictionaryLookup(database)
    private var known = emptySet<String>()

    var tokenizer: JapaneseTokenizer? = null

    private fun tokens(text: String) = tokenizer?.boundaries(text).orEmpty()
        .associate { it.offset to KanaToken(it.length, it.particle) }

    fun vocabulary(words: List<String>) {
        known = words.toSet()
    }

    @Throws(Exception::class)
    fun studyWords(text: String): List<String> = LineLookup(dictionary, text, ::tokens)
        .split().words.filter { it.study }.map { it.expression }

    @Throws(Exception::class)
    fun dictionaries(): String {
        database.deleteIncomplete()
        return toJson(database.dictionaries().map {
            mapOf("id" to it.id, "title" to it.title, "enabled" to it.enabled,
                "terms" to it.termCount, "bundled" to it.title.startsWith(DictionaryCatalog.JMDICT_PREFIX))
        }).toString()
    }

    fun catalogue(): String = toJson(DictionaryCatalog.ENTRIES.map {
        mapOf("name" to it.name, "url" to it.url, "megabytes" to it.megabytes)
    }).toString()

    @Throws(Exception::class)
    fun enable(id: Long, enabled: Boolean) = database.setEnabled(id, enabled)

    @Throws(Exception::class)
    fun move(id: Long, direction: Int) = database.move(id, direction)

    @Throws(Exception::class)
    fun remove(id: Long) = database.delete(id)

    internal fun install(name: String, source: ZipSource) {
        val info = YomitanImporter(database).import(name, {}) { source }
        if (info.title.startsWith(DictionaryCatalog.JITENDEX.titlePrefix)) {
            database.dictionaries().filter { it.title.startsWith(DictionaryCatalog.JMDICT_PREFIX) }
                .forEach { database.setEnabled(it.id, false) }
        }
    }

    @Throws(Exception::class)
    fun lookup(text: String, offset: Int, length: Int, translation: String, video: String,
               start: Double, end: Double, frequency: Boolean = true): String {
        val line = LineLookup(dictionary, text, ::tokens)
        val split = line.split()
        val result = when {
            offset < 0 -> line.automatic(split, known.takeIf { it.isNotEmpty() }, frequency) { _, error -> throw error }.result
            length > 0 -> dictionary.lookup(text, offset, length)
            else -> line.at(offset)
        }
        val plain = result?.let { PlainWords.plainEntry(it, translation, split) }
        val entry = plain?.entry
        val card = if (entry != null) MinedWord(
            text, result.start, entry.sourceLength, entry, translation, video, start, end,
        ) else null
        return jsonOf(
            "offset" to (result?.start ?: 0), "length" to (entry?.sourceLength ?: 0),
            "word" to entry?.expression, "reading" to (plain?.reading ?: entry?.reading),
            "meaning" to plain?.meaning, "reasons" to entry?.reasons.orEmpty(),
            "marks" to plain?.let { PlainWords.marksOf(it).map { mark ->
                mapOf("kind" to mark.kind.name, "hint" to mark.says)
            } }.orEmpty(),
            "rank" to entry?.let(PlainWords::frequencyRank),
            "fields" to card?.fields(MizuneNoteType.FORMAT).orEmpty(),
            "entries" to result?.entries.orEmpty().map { term ->
                mapOf("word" to term.expression, "reading" to term.reading,
                    "reasons" to term.reasons, "pitch" to term.pitchPositions,
                    "frequencies" to term.frequencies.map { "${it.dictionaryTitle} ${it.display}" },
                    "fields" to MinedWord(text, result!!.start, term.sourceLength, term, translation, video, start, end)
                        .fields(MizuneNoteType.FORMAT),
                    "definitions" to term.definitions.groupBy { it.dictionaryTitle }.flatMap { (source, rows) ->
                        val (forms, senses) = rows.partition { "forms" in it.definitionTags.split(' ') }
                        val tags = rows.flatMap { it.termTags.split(' ') }.distinct().filter { it.isNotBlank() }
                        (senses + forms).mapIndexed { i, row ->
                            mapOf("source" to source, "tags" to row.definitionTags,
                                "wordTags" to if (i == 0) tags.joinToString(" · ") else "",
                                "number" to if (senses.size > 1 && i < senses.size) i + 1 else null,
                                "forms" to (i >= senses.size), "glosses" to GlossaryHtml.glosses(row.glossaryJson))
                        }
                    })
            },
            "words" to split.words.map {
                mapOf("offset" to it.start, "length" to it.end - it.start, "word" to it.expression,
                    "study" to it.study, "rank" to it.rank)
            },
        ).toString()
    }
}

internal fun SubtitleTrack.encoded() = jsonOf(
    "name" to name, "language" to SubtitleFiles.effectiveLanguage(this),
    "cues" to cues.map { mapOf("start" to it.start, "end" to it.end, "text" to it.text, "sign" to it.sign) },
).toString()

/** Independent of SQLite so a film can start during the initial dictionary import. */
class Tracks {
    internal fun parse(bytes: ByteArray, name: String, peek: String): String {
        val text = SubtitleEncoding.decode(bytes, name, listOf("ja", peek))
        return requireNotNull(SubtitleFiles.parseSidecar(name, text)) { "Mizune found no subtitles in $name." }.encoded()
    }

    internal fun cues(json: String, ass: Boolean = false): List<Cue> = (parseJson(json) as JsonArray).mapNotNull {
        val item = it as JsonObject
        val raw = item.string("text")
        val text = if (ass) AssParser.parseBlockText(raw) ?: return@mapNotNull null else raw
        Cue(requireNotNull(item["start"].number()), requireNotNull(item["end"].number()), text,
            if (ass) AssParser.blockIsSign(raw) else item["sign"].boolean() == true)
    }.normalized()

    @Throws(Exception::class)
    fun embedded(name: String, language: String, packets: String, ass: Boolean): String {
        val lines = cues(packets, ass)
        return SubtitleTrack(name, language, if (ass) lines else lines.map {
            it.copy(text = SrtParser.parseBlockText(it.text))
        }).encoded()
    }

    @Throws(Exception::class)
    fun align(study: String, translation: String): String {
        val lines = cues(study)
        val other = cues(translation)
        require(lines.isNotEmpty() && other.isNotEmpty() && (lines + other).all {
            it.start in -600.0..86400.0 && it.end <= 86400.0
        }) { "Check the subtitle timings before aligning the tracks." }
        val correction = requireNotNull(SubtitleSync.alignTracks(lines, other)) {
            "Mizune could not match the timing of these subtitles."
        }
        return SubtitleTrack("", null, correction.apply(other)).encoded()
    }
}

class SubtitleSource {
    private val api = app.mizune.subs.sources.ShowsAndFiles

    @Throws(Exception::class)
    fun search(address: String, title: String): String =
        api.searchUrl(requireNotNull(api.apiBase(address)) { "Check the subtitle source address." }, title)

    @Throws(Exception::class)
    fun shows(address: String, json: String): String {
        val base = requireNotNull(api.apiBase(address))
        return toJson(api.parseEntries(json).map {
            mapOf("name" to it.name, "url" to api.filesUrl(base, it.id))
        }).toString()
    }

    @Throws(Exception::class)
    fun files(json: String): String = toJson(api.rankFiles(api.parseFiles(json)).map {
        mapOf("name" to it.name, "url" to it.url)
    }).toString()
}
