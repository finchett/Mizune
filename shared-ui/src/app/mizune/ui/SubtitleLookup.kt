package app.mizune.ui

import app.mizune.dictionary.DictionaryCatalog
import app.mizune.dictionary.DictionaryLookup
import app.mizune.dictionary.LineWords
import app.mizune.dictionary.LookupResult
import app.mizune.dictionary.PlainWords
import com.atilika.kuromoji.ipadic.Tokenizer

private val tokenizer by lazy { Tokenizer() }

/** Use sentence context to check ambiguous kana readings against the dictionary's longest match. */
internal class SubtitleLookup(private val dictionary: DictionaryLookup, private val text: String) {
    private val tokens by lazy { tokenizer.tokenize(text).associateBy { it.position } }

    fun split(): LineWords = PlainWords.lineWords(text) { start -> runCatching { at(start) }.getOrNull() }

    /** Use the same boundaries for the colour, selection and dictionary entry on both platforms. */
    fun automatic(
        line: Int,
        words: LineWords?,
        deck: Set<String>?,
        frequency: Boolean,
        logError: (String, Throwable) -> Unit,
    ): ActiveLookup {
        if (deck != null || (frequency && words?.words?.any { it.study && it.rank != null } == true)) {
            val word = words?.preferred(deck, frequency)
            if (word != null) {
                val result = runCatching { dictionary.lookup(text, word.start, word.end - word.start) }
                    .onFailure { logError("auto lookup @${word.start}", it) }.getOrNull()
                if (result != null && result.entries.isNotEmpty()) return ActiveLookup(line, text, word.start, result)
            }
        }
        val pick = PlainWords.pick(text) { start ->
            runCatching { at(start) }.onFailure { logError("auto lookup @$start", it) }.getOrNull()
        }
        return ActiveLookup(line, text, pick.start, pick.result ?: LookupResult(text, pick.start, 0, emptyList()))
    }

    fun at(start: Int): LookupResult? {
        val result = dictionary.lookup(text, start) ?: return null
        val first = result.entries.firstOrNull() ?: return result
        if (first.sourceLength == 1 || text[start] !in 'ぁ'..'ゖ') return result
        val token = tokens[start] ?: return result
        val length = token.surface.length
        if (first.sourceLength <= length) return result

        // がいい can read as 害意, and いいな can be a given name. Keep dictionary
        // expressions and conjugations intact when the analyser splits them into parts.
        if (token.partOfSpeechLevel1 != "助詞") {
            if (first.reasons.isNotEmpty()) return result
            if (text.startsWith(first.expression, start) && !DictionaryCatalog.isOnlyAName(result)) return result
        }
        val entries = result.entries.dropWhile { it.sourceLength > length }
        if (entries.firstOrNull()?.sourceLength != length) return result
        return result.copy(matchLength = length, entries = entries)
    }
}
