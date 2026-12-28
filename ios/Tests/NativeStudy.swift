import Foundation
import MizuneCore

@main enum NativeStudy {
    static func main() throws {
        let core = AppleFiles(path: ":memory:")
        let tokenizer = AppleTokenizer()
        core.study.tokenizer = tokenizer
        try core.install(path: CommandLine.arguments[1])
        let records = try [DictionaryRecord].decode(core.study.dictionaries())
        precondition(records.count == 1)
        let text = "🍚食べた"
        precondition(tokenizer.boundaries(text: text).contains { $0.offset == 2 && $0.length > 0 })
        let value = try Lookup.decode(core.study.lookup(text: text, offset: 2, length: 0,
            translation: "I ate.", video: "Episode", start: 1, end: 2, frequency: true))
        precondition(value.word == "食べる" && value.fields["Sentence"] == "🍚<b>食べた</b>")
        precondition(value.fields["Reading"] == "食[た]べる")
        precondition(value.entries.first?.fields["Sentence"] == value.fields["Sentence"])
        precondition(value.words.contains { $0.offset == 2 && $0.word == "食べる" })
        let json = try core.subtitles(path: CommandLine.arguments[2], peek: "en")
        let track = try Track.decode(json[0])
        precondition(track.cues[0].text == "食べた")
        print("Passed native JMdict, SQLite, lookup, Anki fields and Japanese subtitle checks.")
    }
}
