package app.mizune.dictionary

/**
 * Which of a word's meanings its line uses, guessed cheaply from the line's translation: the
 * meaning sharing the most words with it. "I have to get up early" picks 起きる's "to get up" over
 * "to wake up". A guess, and often none: a translation is free to say it in other words.
 */
object SenseMatch {

    /**
     * How well [glosses] (one meaning's English, as "to get up", "to rise") fit [translation]:
     * the words they share, the small ones counting half, and a word more for each pair of them
     * side by side in both ("go out"). A word inside a longer one, as "bye" in "goodbye" or "any"
     * in "anymore", counts half again. A note in brackets, as "(of a website, server, etc.)", adds
     * a little when the meaning shares a word already. 0 when they share none.
     *
     * [others] are words, in [words]' plain forms, that the line's other words say: in "もう来ないから",
     * "He won't come anymore", "come" is 来る's, so it says nothing about which もう it is.
     */
    fun score(glosses: List<String>, translation: String, others: Set<String> = emptySet()): Double =
        score(glosses, Said(translation, others))

    /** How well each of [glosses] fits [translation], as [score] counts. */
    fun scores(glosses: List<String>, translation: String?, others: Set<String> = emptySet()): List<Double> {
        if (translation.isNullOrBlank()) return glosses.map { 0.0 }
        val said = Said(translation, others)
        return glosses.map { score(listOf(it), said) }
    }

    /** A translation's words, taken apart once, without the ones the line's other words say. */
    private class Said(translation: String, others: Set<String>) {
        private val all = tokens(translation)
        private val kept = all.filter { it.plain !in others }
        val plain = kept.map { it.plain }.toSet()
        val raw = kept.map { it.raw }.toSet()
        val pairs = all.zipWithNext { a, b -> a.plain to b.plain }.filter { (a, b) -> a !in others && b !in others }.toSet()
    }

    private fun score(glosses: List<String>, said: Said): Double {
        if (said.plain.isEmpty()) return 0.0
        // a word or two in brackets is part of the meaning, as in "to stand (up)"; more is a note
        val meant = glosses.map { gloss -> tokens(gloss.replace(BRACKETS) { if (isNote(it.value)) " " else it.value }) }
        val shared = meant.flatten().filter { it.plain in said.plain }
        // a word inside a longer one, either way round, for the meanings that share none outright
        val inside = meant.flatten().filter { word -> word.plain !in said.plain && said.raw.any { within(word.raw, it) } }
        if (shared.isEmpty() && inside.isEmpty()) return 0.0
        // the same word as said, not only the same plain form: "look" is nearer "look" than "looks" is
        val words = shared.groupBy { it.plain }.entries.sumOf { (plain, forms) ->
            weight(plain) + if (forms.any { it.raw in said.raw }) EXACT else 0.0
        }
        val parts = inside.map { it.plain }.toSet().sumOf { weight(it) * INSIDE }
        val pairs = meant.flatMap { gloss -> gloss.zipWithNext { a, b -> a.plain to b.plain } }.toSet().count { it in said.pairs }
        val notes = glosses.flatMap { gloss -> BRACKETS.findAll(gloss).filter { isNote(it.value) }.flatMap { tokens(it.value) } }
            .map { it.plain }.toSet().filter { it in said.plain && shared.none { word -> word.plain == it } }.sumOf { weight(it) * NOTE }
        return words + parts + pairs + notes
    }

    /** Whether one of two different words starts or ends the other: "bye" and "goodbye", not "up" and "upset". */
    private fun within(a: String, b: String): Boolean {
        if (a == b) return false
        val (short, long) = if (a.length < b.length) a to b else b to a
        if (short.length < 3 || short in SMALL) return false
        return long.startsWith(short) || long.endsWith(short)
    }

    /** What a word inside a longer one counts for, against the same word. */
    private const val INSIDE = 0.5

    private fun weight(plain: String) = if (plain in small) 0.5 else 1.0

    /** "(of a website, server, etc.)", not "(up)" or "(fire)". */
    private fun isNote(bracketed: String) = '.' in bracketed || bracketed.trim('(', ')').split(' ', ',').count { it.isNotBlank() } > 2

    /** What a word written the same way as in the translation adds. */
    private const val EXACT = 0.1

    /** What a word in a meaning's note counts for, against one in the meaning. */
    private const val NOTE = 0.5

    /**
     * The index in [senses] that fits [translation] best, or null when none share a word with it.
     * The dictionary puts a word's commonest meaning first, and that's the one most lines use, so
     * another has to fit better by [MARGIN] to take its place: sharing "at", or "come" inside
     * "become", isn't enough. Ties among the rest go to the one first.
     */
    fun best(senses: List<List<String>>, translation: String?, others: Set<String> = emptySet()): Int? {
        if (translation.isNullOrBlank() || senses.isEmpty()) return null
        val said = Said(translation, others)
        val scores = senses.map { score(it, said) }
        val first = scores.first()
        val best = scores.indices.maxBy { scores[it] }
        return when {
            best != 0 && scores[best] >= first + MARGIN -> best
            first > 0 -> 0
            else -> null
        }
    }

    /** How much better than the first meaning another has to fit: a word. */
    private const val MARGIN = 1.0

    /** Lowercase words, without the ones that say nothing about the meaning, each in a plain form. */
    fun words(text: String): List<String> = tokens(text).map { it.plain }

    /** A word as written, lowercase, and its plain form. */
    private data class Token(val raw: String, val plain: String)

    private fun tokens(text: String): List<Token> =
        // "you're" is "you", "don't" is "don": both said nothing. "won't" isn't "won"
        WORD.findAll(text.lowercase().replace('’', '\'').replace("won't", "will not")).map { it.value.substringBefore('\'') }
            .filter { it.isNotEmpty() && it !in STOP }
            .map { Token(it, plain(it)) }
            .filter { it.plain !in STOP }
            .toList()

    /** A word's plain form, near enough to compare: "woke", "waking" and "wakes" are all "wake". */
    internal fun plain(word: String): String {
        IRREGULAR[word]?.let { return it }
        if (word.length <= 3) return word
        return when {
            word.endsWith("ies") && word.length > 4 -> word.dropLast(3) + "y"
            word.endsWith("ful") && word.length > 6 -> word.dropLast(3)
            word.endsWith("ing") && word.length > 5 -> undouble(word.dropLast(3))
            word.endsWith("ied") -> word.dropLast(3) + "y"
            word.endsWith("ed") && word.length > 4 -> undouble(word.dropLast(2))
            word.endsWith("es") && word.dropLast(2).last() in "sxz" -> word.dropLast(2)
            word.endsWith("ss") -> word
            word.endsWith("s") -> word.dropLast(1)
            else -> word
        }.let(::dropE)
    }

    /** "stopp" (from stopping) to "stop". */
    private fun undouble(stem: String) =
        if (stem.length > 2 && stem.last() == stem[stem.length - 2] && stem.last() !in "lsz") stem.dropLast(1) else stem

    /** "wake" and "wak" (from waking) both to "wak", so the two meet. */
    private fun dropE(word: String) = if (word.length > 3 && word.endsWith("e") && !word.endsWith("ee")) word.dropLast(1) else word

    private val WORD = Regex("[a-z][a-z']*")
    private val BRACKETS = Regex("\\([^)]*\\)")

    private val STOP = setOf(
        "a", "an", "the", "to", "of", "and", "or", "be", "am", "is", "are", "was", "were", "been", "being",
        "i", "me", "my", "you", "your", "he", "him", "his", "she", "her", "it", "its", "we", "us", "our",
        "they", "them", "their", "this", "that", "these", "those", "there", "here",
        "one", "one's", "oneself", "someone", "something", "somebody", "sth", "sb", "etc", "esp", "usu", "e.g", "i.e",
        "do", "does", "did", "will", "would", "can", "could", "shall", "should", "may", "might", "must",
        "not", "no", "so", "as", "if", "but", "just", "very", "too", "also", "then", "than",
        "what", "who", "how", "why", "when", "where", "which", "oh", "yeah", "yes", "hey", "huh", "ah", "um",
        "don", "isn", "aren", "wasn", "weren", "doesn", "didn", "haven", "hasn", "hadn", "wouldn", "couldn", "shouldn",
    )

    /**
     * Little words that make phrasal verbs, worth half a word: "get up" isn't "get on". And "have",
     * which says something ("Do you have a pen?" is 持つ's "to have") but is everywhere.
     */
    private val SMALL = setOf("up", "out", "off", "in", "on", "down", "over", "about", "with", "for", "at", "by", "from", "into", "away", "back", "have")

    private val small by lazy { SMALL.map(::plain).toSet() }

    private val IRREGULAR = mapOf(
        "got" to "get", "gotten" to "get", "went" to "go", "gone" to "go", "going" to "go", "doing" to "do",
        "has" to "hav", "had" to "hav", "having" to "hav", "won" to "win", "stole" to "steal", "stolen" to "steal", "came" to "com", "saw" to "see", "seen" to "see",
        "made" to "mak", "took" to "tak", "taken" to "tak", "said" to "say", "thought" to "think", "ate" to "eat", "eaten" to "eat",
        "woke" to "wak", "woken" to "wak", "ran" to "run", "gave" to "giv", "given" to "giv", "knew" to "know", "known" to "know",
        "felt" to "feel", "left" to "leav", "told" to "tell", "found" to "find", "bought" to "buy", "brought" to "bring",
        "kept" to "keep", "met" to "meet", "sat" to "sit", "stood" to "stand", "wrote" to "writ", "written" to "writ",
        "slept" to "sleep", "began" to "begin", "begun" to "begin", "became" to "becom", "spoke" to "speak", "spoken" to "speak",
        "heard" to "hear", "held" to "hold", "lost" to "los", "paid" to "pay", "sent" to "send", "spent" to "spend",
        "understood" to "understand", "fell" to "fall", "fallen" to "fall", "rose" to "ris", "risen" to "ris",
        "children" to "child", "men" to "man", "women" to "woman", "people" to "person", "feet" to "foot", "teeth" to "tooth",
        "better" to "good", "best" to "good", "worse" to "bad", "worst" to "bad",
        // one word spelt two ways
        "okay" to "ok",
    )
}
