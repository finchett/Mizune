package app.mizune.dictionary

import app.mizune.obj
import app.mizune.parseJson
import app.mizune.string
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The word a simple entry shows, and one of its meanings: the one its line uses, when the line's
 * translation gives it away ([inContext]), else the dictionary's first. Its English, as "to go out
 * with, to go steady with, to associate with", has the words the translation uses first.
 */
data class PlainEntry(
    val entry: TermEntry,
    val meaning: String,
    val inContext: Boolean,
    /** The dictionary's tags on the meaning shown, as uk (usually kana) or col (colloquial). */
    val tags: List<String> = emptyList(),
    /** Over the word, in place of the entry's reading: a name's readings, which its dictionary has as its meanings. */
    val reading: String? = null,
)

/** What a mark on a word says: a common word, one usually written in kana, or how the meaning shown is used. */
enum class MarkKind { Common, Kana, Polite, Casual, Rude, Old, Dialect }

/** A mark on a word, and what it means, as the hint under the pointer says it. */
data class WordMark(val kind: MarkKind, val says: String)

/**
 * A line's words as the dictionary splits it, each with the English of its first meaning, so a
 * word looked up in it isn't matched against what the others say (in "もう来ないから", "He won't
 * come anymore", "come" is 来る's).
 */
class LineWords(val text: String, val words: List<Word>) {
    class Word(
        val start: Int,
        val end: Int,
        val expression: String,
        val english: Set<String>,
        val rank: Double? = null,
        val study: Boolean = true,
    )

    /**
     * What the words outside [start] to [start] + [length] say, in [SenseMatch.words]' forms,
     * leaving out [expression] said again: in "見て見て", "Look at this! Look at this!", both are 見る.
     */
    fun around(start: Int, length: Int, expression: String): Set<String> =
        words.filter { (it.end <= start || it.start >= start + length) && it.expression != expression }.flatMap { it.english }.toSet()

    /** Where each word is in the line. */
    val ranges: List<IntRange> get() = words.map { it.start until it.end }

    /** The word holding the character at [index], if one does. */
    fun wordAt(index: Int): IntRange? = words.firstOrNull { index >= it.start && index < it.end }?.let { it.start until it.end }

    /**
     * Where the word after (or before) the one looked up at [start], [length] long, begins, for the
     * keys that step through a line; null at the line's end. Punctuation is stepped over. With no
     * [start], the line's first word, or going back its last.
     */
    fun step(start: Int?, length: Int, forward: Boolean): Int? {
        val stops = words.filter { word -> (word.start until word.end).any { text[it].isLetterOrDigit() } }
        return when {
            forward -> stops.firstOrNull { start == null || it.start >= start + maxOf(length, 1) }
            else -> stops.lastOrNull { start == null || it.start < start }
        }?.start
    }
}

/** Where a line's word is, as the panel picks one for each line, and what was found there; null where nothing was. */
class LinePick(val start: Int, val result: LookupResult?)

/**
 * A simple lookup's word: its meaning in its line, its marks, and the line's own word, picked for
 * each line as the study panel does. The app and the browser extension both use these.
 */
object PlainWords {
    fun frequencyRank(entry: TermEntry): Double? =
        entry.frequencies.map { it.rank }.filter { it.isFinite() && it > 0 }.minOrNull()

    /** How many ways of saying its meaning a simple entry shows. */
    private const val GLOSSES = 3

    /** How many kinds of name a name's entry says it is, as "Surname or place name". */
    private const val NAME_KINDS = 2

    /** A note on a meaning, as "(usu. of unfavourable incidents)": the full lookup has it. Short ones, as "(fire)", stay. */
    private val NOTE = Regex("\\s*\\([^)]{13,}\\)")

    /** The ", ..." of a word that starts a sentence, as それでは's "well, ...": just "well" on the card. */
    private val LEADS_ON = Regex(",\\s*(\\.\\.\\.|…)$")

    /** How many of a line's likely places are tried for its word. */
    private const val PLACES = 16

    private val SKIP_TAGS = setOf("prt", "aux", "aux-v", "aux-adj", "num", "suf", "n-suf", "cop")

    /** [text] split into words, each the longest [lookup] finds from where the last ended. */
    fun lineWords(text: String, lookup: (Int) -> LookupResult?): LineWords {
        val words = mutableListOf<LineWords.Word>()
        val positions = DictionaryLookup.defaultLookupPositions(text).toSet()
        var afterName = 0
        var at = 0
        while (at < text.length) {
            val result = lookup(at)
            val entry = result?.entries?.firstOrNull()
            if (entry == null) {
                afterName = 0
                at++
                continue
            }
            val english = senseRows(entry).firstOrNull()?.takeUnless { it.first.translated() }
                ?.second.orEmpty().flatMap { SenseMatch.words(it.replace(NOTE, "")) }.toSet()
            val name = DictionaryCatalog.isOnlyAName(result)
            val suffix = afterName > 0 && DictionaryCatalog.followsAName(result)
            afterName = when {
                name -> 2
                suffix -> afterName - 1
                else -> 0
            }
            val rank = frequencyRank(entry)
            val surface = text.substring(at, at + entry.sourceLength)
            val study = at in positions && !name && !suffix &&
                (surface.length > 1 || surface.any(DictionaryLookup::isKanji)) &&
                surface.any { DictionaryLookup.isKanji(it) || it.isKana() } &&
                entry.definitions.firstOrNull()?.definitionTags.orEmpty().split(' ').none { it in SKIP_TAGS }
            words += LineWords.Word(at, at + entry.sourceLength, entry.expression, english, rank, study)
            at += entry.sourceLength.coerceAtLeast(1)
        }
        return LineWords(text, words)
    }

    /**
     * Line [text]'s word, as the panel looks one up for each line: the first of its likely places
     * [lookup] has an entry for. A name, as 永束, says nothing worth learning: with a names
     * dictionary to tell, it's passed over, and the rest of it too, so 束 isn't picked alone, and the
     * くん or さん after it, so 石田くん isn't 訓. It's kept in case there's nothing else.
     */
    fun pick(text: String, lookup: (Int) -> LookupResult?): LinePick {
        var fallback: LinePick? = null
        var name: LinePick? = null
        val inNames = BooleanArray(text.length)
        fun passOver(from: Int, length: Int): Int {
            val end = (from + length).coerceAtMost(text.length)
            for (i in from until end) inNames[i] = true
            return end
        }
        for (position in DictionaryLookup.defaultLookupPositions(text).take(PLACES)) {
            if (inNames[position]) continue
            val result = lookup(position) ?: continue
            val first = result.entries.firstOrNull()
            if (first != null && DictionaryCatalog.isOnlyAName(result)) {
                var end = passOver(position, first.sourceLength)
                // 石田さんたち: a call, then another
                for (call in 1..2) {
                    val after = (if (end < text.length && !inNames[end]) lookup(end) else null)
                        ?.takeIf(DictionaryCatalog::followsAName) ?: break
                    end = passOver(end, after.entries.first().sourceLength)
                }
                if (name == null) name = LinePick(position, result)
                continue
            }
            if (first != null) return LinePick(position, result)
            if (fallback == null) fallback = LinePick(position, result)
        }
        return name ?: fallback ?: LinePick(0, null)
    }

    /**
     * The first of [result]'s entries, or another that reads the same text (方, かた or ほう) and
     * whose meanings [translation] uses more, cut down to its first dictionary's meanings. [words] is
     * the line split up, if it has been, so the English its other words say doesn't count.
     */
    fun plainEntry(result: LookupResult, translation: String?, words: LineWords? = null): PlainEntry? {
        val first = result.entries.firstOrNull() ?: return null
        val others = words?.takeIf { it.text == result.text }?.around(result.start, first.sourceLength, first.expression).orEmpty()
        // SenseMatch handles English. Keep the dictionary's own order for translated editions,
        // even if an English-only reading happens to match a word in the subtitle.
        val english = translation.takeUnless { first.firstMeanings().firstOrNull()?.translated() == true }
        val options = result.entries.takeWhile { it.sourceLength == first.sourceLength }.map { entry ->
            val rows = senseRows(entry)
            val senses = rows.map { it.second }
            val match = if (rows.firstOrNull()?.first?.translated() == true) null else SenseMatch.best(senses, english, others)
            Triple(entry, rows, match)
        }
        // the first of the best, so a tie goes to the dictionary's own order
        val (entry, rows, best) = options.maxBy { (_, rows, best) ->
            best?.let { SenseMatch.score(rows[it].second, translation.orEmpty(), others) } ?: 0.0
        }
        if (rows.isNotEmpty() && rows.all { it.first.dictionaryTitle.startsWith(DictionaryCatalog.JMNEDICT.titlePrefix) }) return nameEntry(entry, rows)
        val (definition, glosses) = rows.getOrNull(best ?: 0) ?: (null to emptyList())
        // the ones the translation says first; the rest as the dictionary has them
        val scores = SenseMatch.scores(glosses, english, others)
        val shown = glosses.indices.sortedByDescending { scores[it] }.take(GLOSSES)
            .map { glosses[it].replace(NOTE, "").replace(LEADS_ON, "").trim() }
        // "fine; no, thank you", not "fine, no, thank you"
        val meaning = shown.joinToString(if (shown.any { ',' in it }) "; " else ", ")
        val tags = definition?.definitionTags?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
        return PlainEntry(entry, meaning, inContext = best != null, tags = tags)
    }

    /**
     * Whether a dictionary marks [entry] as a common word, as written and read: JMdict's ⭐ (P in older
     * builds), from its lists of the words most used in newspapers and elsewhere.
     */
    fun isCommon(entry: TermEntry) =
        entry.definitions.any { definition -> definition.termTags.split(' ').any { it in COMMON_TAGS } }

    private val COMMON_TAGS = setOf("⭐", "★", "P")

    /** The marks for [plain]: on the word itself, then on the meaning shown, in [MarkKind]'s order. */
    fun marksOf(plain: PlainEntry): List<WordMark> {
        val entry = plain.entry
        val marks = mutableListOf<WordMark>()
        if (isCommon(entry)) marks += WordMark(MarkKind.Common, "Common word")
        if ("uk" in plain.tags && entry.reading.isNotEmpty() && entry.reading != entry.expression) {
            marks += WordMark(MarkKind.Kana, "Usually in kana")
        }
        for ((kind, said) in SENSE_TAGS) {
            // "Colloquial, slang"
            val names = plain.tags.mapNotNull { said[it] }.distinct()
            if (names.isNotEmpty()) marks += WordMark(kind, names.first() + names.drop(1).joinToString("") { ", " + it.lowercase() })
        }
        return marks
    }

    private val SENSE_TAGS = listOf(
        MarkKind.Polite to mapOf("hon" to "Honorific", "hum" to "Humble", "pol" to "Polite", "form" to "Formal"),
        MarkKind.Casual to mapOf("col" to "Colloquial", "fam" to "Familiar", "sl" to "Slang"),
        MarkKind.Rude to mapOf("vulg" to "Vulgar", "derog" to "Derogatory"),
        MarkKind.Old to mapOf("arch" to "Archaic", "dated" to "Dated", "obs" to "Obsolete", "rare" to "Rare"),
        MarkKind.Dialect to mapOf(
            "ksb" to "Kansai", "osb" to "Osaka", "kyb" to "Kyoto", "ktb" to "Kantou", "thb" to "Touhoku",
            "tsug" to "Tsugaru", "hob" to "Hokkaido", "nab" to "Nagano", "tsb" to "Tosa", "kyu" to "Kyuushuu",
            "rkb" to "Ryuukyuu", "bra" to "Brazilian",
        ).mapValues { (_, place) -> "$place dialect" },
    )

    /**
     * A name, as 永束 is in JMnedict, said as one: its readings over it, which that dictionary has as its
     * meanings, and for its meaning what kind of name it is, "Surname" or "Place name", with any English
     * the dictionary has besides, as for トンキン, "Place name: Tonkin (Indo-China)". A name of several
     * kinds, as 林 is, has each once, the first first.
     */
    private fun nameEntry(entry: TermEntry, rows: List<Pair<Definition, List<String>>>): PlainEntry {
        val glosses = rows.flatMap { it.second }.distinct()
        val (readings, english) = glosses.partition { gloss -> gloss.all { it.isKana() } }
        val kinds = rows.flatMap { (definition, _) -> nameKinds(definition.definitionTags.split(' ')) }.distinct()
            .let { all -> all.filter { it != "Name" }.ifEmpty { all } }
        val kind = kinds.take(NAME_KINDS).joinToString(" or ").ifEmpty { "Name" }.let { k -> k.take(1) + k.drop(1).lowercase() }
        val meaning = if (english.isEmpty()) kind else "$kind: ${english.take(GLOSSES).joinToString(", ")}"
        val reading = readings.takeIf { it.isNotEmpty() }?.joinToString("・")
            ?: entry.reading.takeIf { it != entry.expression }
        return PlainEntry(entry, meaning, inContext = false, reading = reading.orEmpty())
    }

    /** What kind of name JMnedict's tags on a row say it is: masc is "Male given name". */
    private fun nameKinds(tags: List<String>): List<String> {
        val person = "person" in tags
        return tags.mapNotNull { tag ->
            when (tag) {
                "surname" -> "Surname"
                "given" -> "Given name"
                "fem" -> if (person) null else "Female given name"
                "masc" -> if (person) null else "Male given name"
                "person" -> when {
                    "fem" in tags -> "Woman's full name"
                    "masc" in tags -> "Man's full name"
                    else -> "Full name"
                }
                "place" -> "Place name"
                "station" -> "Station"
                "organization" -> "Organization"
                "company" -> "Company"
                "product" -> "Product name"
                "work" -> "Title of a work"
                "group" -> "Group"
                "char" -> "Character"
                "fict" -> "Fictional name"
                "dei" -> "Deity"
                "myth" -> "Name from mythology"
                "ev" -> "Event"
                "serv" -> "Service"
                "obj" -> "Object"
                "doc" -> "Document"
                "creat" -> "Creature"
                "leg" -> "Legend"
                "ship" -> "Ship"
                "unclass" -> "Name"
                else -> null
            }
        }
    }

    private fun Char.isKana() = this in 'ぁ'..'ゟ' || this in '゠'..'ヿ' || this == '・' || this == '　' || this == ' '

    /**
     * [entry]'s meanings in the first of its dictionaries, each with the definition it's from, without
     * the rows that only list other forms.
     */
    private fun senseRows(entry: TermEntry): List<Pair<Definition, List<String>>> =
        entry.firstMeanings().flatMap { definition -> senses(definition.glossaryJson).map { definition to it } }

    private fun Definition.translated() =
        DictionaryCatalog.jmdict(dictionaryTitle)?.let { it != DictionaryCatalog.ENGLISH } == true

    /**
     * A glossary's meanings, each as its glosses ("to get up", "to rise"), leaving out notes,
     * examples and forms: Jitendex's numbered senses, or a JMdict row, which is one meaning, as
     * are a row's plain strings.
     */
    fun senses(glossaryJson: String): List<List<String>> {
        val items = parseJson(glossaryJson) as? JsonArray ?: return listOf(listOf(glossaryJson))
        val senses = mutableListOf<List<String>>()
        val plain = mutableListOf<String>()
        for (item in items) {
            when {
                item is JsonPrimitive && item.isString -> plain += item.content
                item is JsonObject && item.string("type") == "text" -> plain += item.string("text")
                item is JsonObject && item.string("type") == "structured-content" -> {
                    val content = item["content"]
                    val marked = mutableListOf<JsonObject>().also { collect(content, "sense", it) }
                        .ifEmpty { mutableListOf<JsonObject>().also { collect(content, "glossary", it) } }
                    if (marked.isEmpty()) {
                        textOf(content).trim().takeIf { it.isNotEmpty() }?.let { senses += listOf(it) }
                    }
                    marked.forEach { sense ->
                        val lists = if (sense.dataContent() == "glossary") listOf(sense)
                        else mutableListOf<JsonObject>().also { collect(sense["content"], "glossary", it) }
                        val glosses = lists.flatMap { list ->
                            val listed = mutableListOf<JsonObject>().also { listItems(list["content"], it) }
                            if (listed.isEmpty()) listOf(textOf(list)) else listed.map(::textOf)
                        }.map { it.trim() }.filter { it.isNotEmpty() }
                        if (glosses.isNotEmpty()) senses += glosses
                    }
                }
            }
        }
        if (plain.isNotEmpty()) senses.add(0, plain.map { it.trim() }.filter { it.isNotEmpty() })
        return senses.filter { it.isNotEmpty() }
    }

    private fun JsonObject.dataContent() = obj("data")?.string("content").orEmpty()

    /** The elements under [node] marked as [content], not looking inside the ones found. */
    private fun collect(node: JsonElement?, content: String, into: MutableList<JsonObject>) {
        when (node) {
            is JsonArray -> for (item in node) collect(item, content, into)
            is JsonObject -> if (node.dataContent() == content) into += node else collect(node["content"], content, into)
            else -> Unit
        }
    }

    private fun listItems(node: JsonElement?, into: MutableList<JsonObject>) {
        when (node) {
            is JsonArray -> for (item in node) listItems(item, into)
            is JsonObject -> if (node.string("tag") == "li") into += node else listItems(node["content"], into)
            else -> Unit
        }
    }

    /** The words in [node], without readings or tags. */
    private fun textOf(node: JsonElement?): String = when (node) {
        null, JsonNull -> ""
        is JsonPrimitive -> if (node.isString) node.content else ""
        is JsonArray -> node.joinToString("") { textOf(it) }
        is JsonObject -> when {
            node.string("tag") in setOf("rt", "rp", "img", "image") -> ""
            node.dataContent() in TAG_CONTENT -> ""
            else -> textOf(node["content"])
        }
    }

    private val TAG_CONTENT = setOf(
        "part-of-speech-info", "misc-info", "field-info", "dialect-info", "tag", "tags", "sense-number",
    )
}
