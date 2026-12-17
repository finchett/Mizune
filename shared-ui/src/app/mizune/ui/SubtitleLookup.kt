package app.mizune.ui

import app.mizune.dictionary.DictionaryLookup
import app.mizune.dictionary.KanaToken
import app.mizune.dictionary.LineLookup
import app.mizune.dictionary.LineWords
import app.mizune.dictionary.LookupResult
import com.atilika.kuromoji.ipadic.Tokenizer

private val tokenizer by lazy { Tokenizer() }

internal fun kanaTokens(text: String) = tokenizer.tokenize(text).associate {
    it.position to KanaToken(it.surface.length, it.partOfSpeechLevel1 == "助詞")
}

internal class SubtitleLookup(dictionary: DictionaryLookup, private val text: String) {
    private val lookup = LineLookup(dictionary, text, ::kanaTokens)

    fun split() = lookup.split()

    fun at(start: Int) = lookup.at(start)

    fun automatic(
        line: Int,
        words: LineWords?,
        deck: Set<String>?,
        frequency: Boolean,
        logError: (String, Throwable) -> Unit,
    ): ActiveLookup {
        val pick = lookup.automatic(words, deck, frequency, logError)
        return ActiveLookup(line, text, pick.start, pick.result ?: LookupResult(text, pick.start, 0, emptyList()))
    }
}
