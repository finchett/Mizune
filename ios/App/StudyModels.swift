import Foundation

struct Line: Codable, Equatable {
    let start: Double
    let end: Double
    let text: String
    var sign = false
}

struct Track: Codable {
    var name: String
    var language: String?
    var cues: [Line]

    var key: String { (language ?? "") + "/" + name }

    func encodedLines() throws -> String {
        String(decoding: try JSONEncoder().encode(cues), as: UTF8.self)
    }

    func index(at time: Double) -> Int? {
        var lower = 0, upper = cues.count
        while lower < upper {
            let i = (lower + upper) / 2
            if cues[i].start <= time { lower = i + 1 } else { upper = i }
        }
        return lower == 0 ? nil : lower - 1
    }

    func step(from index: Int?, by direction: Int, time: Double, paused: Bool) -> Int? {
        guard !cues.isEmpty else { return nil }
        guard let index, cues.indices.contains(index) else { return 0 }
        if direction > 0 { return min(index + 1, cues.count - 1) }
        let cue = cues[index]
        if time >= cue.end || (paused && time > cue.start + 0.5) { return index }
        return max(0, index - 1)
    }

    func translation(for line: Line) -> String {
        let matching = cues.filter { min($0.end, line.end) - max($0.start, line.start) >= 0.25 }
        let speech = matching.filter { !$0.sign }
        var seen = Set<String>()
        return (speech.isEmpty ? matching : speech).map(\.text).filter { seen.insert($0).inserted }
            .joined(separator: "\n")
    }
}

struct Lookup: Decodable {
    struct Word: Decodable {
        let offset, length: Int
        let word: String
        let study: Bool
        let rank: Double?
        var range: NSRange { NSRange(location: offset, length: length) }
    }

    struct Mark: Decodable { let kind, hint: String }
    struct Sense: Decodable {
        let source, tags, wordTags: String
        let number: Int?
        let forms: Bool
        let glosses: [String]
    }
    struct Entry: Decodable {
        let word, reading: String
        let definitions: [Sense]
        let reasons, frequencies: [String]
        let pitch: [Int]
        let fields: [String: String]
    }

    let word, reading, meaning: String?
    let offset, length: Int
    let reasons: [String]
    let marks: [Mark]
    let rank: Double?
    let entries: [Entry]
    let words: [Word]
    let fields: [String: String]

    func noteURL(deck: String, model: String, media: [String: String] = [:], entry: Entry? = nil) -> URL? {
        let word = entry?.word ?? self.word
        let fields = entry?.fields ?? self.fields
        guard let word, !word.isEmpty else { return nil }
        var url = URLComponents()
        url.scheme = "anki"
        url.host = "x-callback-url"
        url.path = "/addnote"
        var params = ["type": model, "deck": deck, "x-success": "mizune://added"]
        if model == "Basic" {
            params["fldFront"] = fields["Sentence"]
            params["fldBack"] = ["Reading", "Definition", "Translation"].compactMap { fields[$0] }
                .filter { !$0.isEmpty }.joined(separator: "<br>")
        } else {
            for (key, value) in fields where !value.isEmpty { params["fld" + key] = value }
            params["fldAudio"] = media["sound.wav"]
            params["fldPicture"] = media["frame.jpg"]
        }
        url.queryItems = params.map { URLQueryItem(name: $0.key, value: $0.value) }
        url.percentEncodedQuery = url.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
        return url.url
    }
}

struct DictionaryRecord: Decodable, Identifiable {
    let id: Int64
    let title: String
    let enabled: Bool
    let terms: Int
    let bundled: Bool
}

struct Download: Decodable {
    let name: String
    let url: URL
    let megabytes: Int
}

extension Decodable {
    static func decode(_ json: String) throws -> Self {
        try JSONDecoder().decode(Self.self, from: Data(json.utf8))
    }
}

/// Seek completion is asynchronous. An old timestamp must never trip a new line's stop.
struct LineClock {
    var stopAtEnd = false
    private(set) var index: Int?
    private var pending: Double?
    private var staleSamples = 0
    private var lastTime: Double?
    private var stopped: Int?
    private var once = false

    mutating func seek(to time: Double, once: Bool = false) {
        lastTime = nil
        pending = time
        staleSamples = 0
        stopped = nil
        self.once = once
        index = nil
    }

    mutating func advance(to time: Double, track: Track, playing: Bool, seeking: Bool) -> Bool {
        if seeking { return false }
        if let target = pending {
            // Ignore the old clock while a seek starts, but accept keyframe rounding
            // and a delayed first frame once the demuxer is no longer seeking.
            if abs(time - target) >= 0.5 && staleSamples < 3 {
                staleSamples += 1
                return false
            }
            pending = nil
        }
        defer { lastTime = time }
        if playing, let i = index, track.cues.indices.contains(i), stopped != i,
           let previous = lastTime, previous < track.cues[i].end, time >= track.cues[i].end,
           stopAtEnd || once {
            stopped = i
            once = false
            return true
        }
        if !playing && stopped != nil { return false }
        index = track.index(at: time + 0.001)
        if stopped != index { stopped = nil }
        return false
    }
}

enum StudyError: String, LocalizedError {
    case changedLine = "The subtitle changed. Select the word again to save the card."
    case picture = "Mizune could not capture the frame for this card."
    case audio = "Mizune could not extract the audio for this card."
    case dictionary = "Mizune could not find the built-in dictionary."
    case subtitles = "Mizune could not read subtitles from this file."
    case video = "Mizune could not open this video."
    case server = "Mizune could not read the response from the media server."
    var errorDescription: String? { rawValue }
}
