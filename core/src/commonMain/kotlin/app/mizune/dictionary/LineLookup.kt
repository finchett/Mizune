package app.mizune.dictionary

data class KanaToken(val length: Int, val particle: Boolean)

fun LineWords.preferred(deck: Set<String>?, frequency: Boolean): LineWords.Word? {
    // A missing rank tells us nothing about rarity. Prefer a ranked word to an unranked one.
    return words.filter { it.study }.maxWithOrNull(
        compareBy<LineWords.Word> { deck != null && it.expression !in deck }
            .thenBy { if (frequency) -(it.rank ?: Double.MAX_VALUE) else 0.0 }
            .thenBy { DictionaryLookup.isKanji(text[it.start]) },
    )
}

/** Use sentence context to check ambiguous kana readings against the dictionary's longest match. */
class LineLookup(
    private val dictionary: DictionaryLookup,
    private val text: String,
    tokenize: (String) -> Map<Int, KanaToken>,
) {
    private val tokens by lazy { tokenize(text) }

    fun split(): LineWords = PlainWords.lineWords(text) { start -> runCatching { at(start) }.getOrNull() }

    /** Use the same boundaries for the colour, selection and dictionary entry on both platforms. */
    fun automatic(
        words: LineWords?,
        deck: Set<String>?,
        frequency: Boolean,
        logError: (String, Throwable) -> Unit,
    ): LinePick {
        if (deck != null || (frequency && words?.words?.any { it.study && it.rank != null } == true)) {
            val word = words?.preferred(deck, frequency)
            if (word != null) {
                val result = runCatching { dictionary.lookup(text, word.start, word.end - word.start) }
                    .onFailure { logError("auto lookup @${word.start}", it) }.getOrNull()
                if (result != null && result.entries.isNotEmpty()) return LinePick(word.start, result)
            }
        }
        return PlainWords.pick(text) { start ->
            runCatching { at(start) }.onFailure { logError("auto lookup @$start", it) }.getOrNull()
        }
    }

    fun at(start: Int): LookupResult? {
        val result = dictionary.lookup(text, start) ?: return null
        val first = result.entries.firstOrNull() ?: return result
        if (first.sourceLength == 1 || text[start] !in 'ぁ'..'ゖ') return result
        val token = tokens[start] ?: return result
        val length = token.length
        if (first.sourceLength <= length) return result

        // がいい can read as 害意, and いいな can be a given name. Keep dictionary
        // expressions and conjugations intact when the analyser splits them into parts.
        if (!token.particle) {
            if (first.reasons.isNotEmpty()) return result
            if (text.startsWith(first.expression, start) && !DictionaryCatalog.isOnlyAName(result)) return result
        }
        val entries = result.entries.dropWhile { it.sourceLength > length }
        if (entries.firstOrNull()?.sourceLength != length) return result
        return result.copy(matchLength = length, entries = entries)
    }
}
