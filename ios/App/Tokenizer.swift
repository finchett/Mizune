import NaturalLanguage
import MizuneCore

/// Keep word boundaries in UTF-16, the same offsets used by TextKit and Kotlin.
final class AppleTokenizer: JapaneseTokenizer {
    private let tagger = NLTagger(tagSchemes: [.lexicalClass])

    func boundaries(text: String) -> [WordBoundary] {
        let range = text.startIndex..<text.endIndex
        tagger.string = text
        tagger.setLanguage(.japanese, range: range)
        var tokens = [WordBoundary]()
        tagger.enumerateTags(in: range, unit: .word, scheme: .lexicalClass, options: [.omitWhitespace, .omitPunctuation]) {
            tag, token in
            let span = NSRange(token, in: text)
            tokens.append(WordBoundary(offset: Int32(span.location), length: Int32(span.length), particle: tag == .particle))
            return true
        }
        return tokens
    }
}
