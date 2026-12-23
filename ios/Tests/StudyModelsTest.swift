import Foundation

@main enum StudyModelsTest {
    static func main() throws {
        let lines = [Line(start: 1, end: 2, text: "ここ"), Line(start: 2, end: 4, text: "そこ")]
        let track = Track(name: "Study", language: "ja", cues: lines)
        precondition(track.index(at: 0) == nil && track.index(at: 2) == 1)
        var clock = LineClock()
        clock.stopAtEnd = true
        clock.seek(to: 1)
        func tick(_ time: Double, playing: Bool = true) -> Bool {
            clock.advance(to: time, track: track, playing: playing, seeking: false)
        }
        precondition(!tick(3) && clock.index == nil)
        precondition(!tick(1.05) && tick(2.01) && clock.index == 0)
        precondition(!tick(2.02, playing: false) && clock.index == 0)
        precondition(!tick(2.03) && clock.index == 1 && tick(4.1))
        clock.stopAtEnd = false
        clock.seek(to: 1, once: true)
        precondition(!tick(1) && tick(2) && !tick(3) && !tick(4))
        clock.seek(to: 0)
        precondition(!tick(0) && clock.index == nil)
        clock.seek(to: 1)
        for _ in 0..<3 { precondition(!tick(3) && clock.index == nil) }
        precondition(!tick(1.6) && clock.index == 0)
        precondition(track.step(from: nil, by: 1, time: 0, paused: false) == 0)
        precondition(track.step(from: 0, by: 1, time: 1.6, paused: true) == 1)
        precondition(track.step(from: 1, by: -1, time: 2.2, paused: true) == 0)
        precondition(track.step(from: 1, by: -1, time: 3, paused: true) == 1)
        precondition(track.step(from: 1, by: -1, time: 4.1, paused: false) == 1)
        let translation = Track(name: "English", language: "en", cues: [
            Line(start: 0, end: 3, text: "Sign", sign: true), Line(start: 1, end: 2, text: "Here")])
        precondition(translation.translation(for: lines[0]) == "Here")
        let result = Lookup(word: "ここ", reading: nil, meaning: nil, offset: 0, length: 2, reasons: [], marks: [], rank: nil,
                            entries: [], words: [], fields: ["Sentence": "A+B & ここ"])
        let url = result.noteURL(deck: "Test", model: "Basic")!
        precondition(url.absoluteString.contains("A%2BB%20%26"))
        let other = Lookup.Entry(word: "別", reading: "べつ", definitions: [], reasons: [], frequencies: [],
                                 pitch: [], fields: ["Sentence": "<b>別</b>", "Definition": "different"])
        for type in ["Basic", "Mizune"] {
            let card = result.noteURL(deck: "Tests", model: type, media: ["frame.jpg": "image+1"], entry: other)!
            let items = URLComponents(url: card, resolvingAgainstBaseURL: false)!.queryItems!
            func field(_ key: String) -> String? { items.first { $0.name == "fld" + key }?.value }
            precondition(field(type == "Basic" ? "Front" : "Sentence") == "<b>別</b>")
            precondition(field(type == "Basic" ? "Back" : "Definition") == "different")
            precondition(field("Picture") == (type == "Basic" ? nil : "image+1"))
        }
    }
}
