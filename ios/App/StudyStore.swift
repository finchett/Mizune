import Foundation
import CryptoKit
import SwiftUI
import MizuneCore
import MizuneMedia

extension URL {
    func accessing<T>(_ operation: () throws -> T) rethrows -> T {
        let granted = startAccessingSecurityScopedResource()
        defer { if granted { stopAccessingSecurityScopedResource() } }
        return try operation()
    }
}

actor StudyStore {
    static let shared = StudyStore()
    private lazy var files = AppleFiles(path: URL.applicationSupportDirectory.appending(path: "dictionary.sqlite").path)
    private var known = Set<String>()

    func prepare() throws {
        try FileManager.default.createDirectory(at: .applicationSupportDirectory, withIntermediateDirectories: true)
        known = Set(UserDefaults.standard.stringArray(forKey: "known") ?? [])
        files.study.tokenizer = AppleTokenizer()
        files.study.vocabulary(words: Array(known))
        if try dictionaries().isEmpty { try restoreBundled() }
    }

    func restoreBundled() throws {
        guard let url = Bundle.main.url(forResource: "JMdict_english", withExtension: "zip") else {
            throw StudyError.dictionary
        }
        try install(url)
    }

    func install(_ url: URL) throws {
        try url.accessing { try files.install(path: url.path) }
    }

    func dictionaries() throws -> [DictionaryRecord] {
        try [DictionaryRecord].decode(files.study.dictionaries())
    }

    func catalogue() throws -> [Download] { try [Download].decode(files.study.catalogue()) }

    func toggle(_ item: DictionaryRecord) throws {
        try files.study.enable(id: item.id, enabled: !item.enabled)
    }

    func moveUp(_ item: DictionaryRecord) throws { try files.study.move(id: item.id, direction: -1) }

    func remove(_ item: DictionaryRecord) throws { try files.study.remove(id: item.id) }

    func setKnown(_ word: String, value: Bool) {
        if value { known.insert(word) } else { known.remove(word) }
        saveKnown()
    }

    func importWords(_ url: URL) throws {
        let words = try url.accessing { try String(contentsOf: url, encoding: .utf8) }
        known.formUnion(words.split(whereSeparator: \.isNewline).compactMap { row -> String? in
            let field = row.prefix { $0 != "\t" }.trimmingCharacters(in: .whitespaces)
            return field.isEmpty || field.hasPrefix("#") ? nil : field
        })
        saveKnown()
    }

    private func saveKnown() {
        files.study.vocabulary(words: Array(known))
        UserDefaults.standard.set(Array(known), forKey: "known")
    }

    func percentage(_ track: Track) async throws -> Int? {
        var total = 0, matches = 0
        let snapshot = known
        for (line, copies) in Dictionary(grouping: track.cues, by: \.text) {
            try Task.checkCancellation()
            let words = try files.study.studyWords(text: line)
            total += words.count * copies.count
            matches += words.filter(snapshot.contains).count * copies.count
            await Task.yield()
        }
        return total == 0 ? nil : Int((100 * Double(matches) / Double(total)).rounded())
    }

    func lookup(_ line: Line, offset: Int, length: Int, translation: String, video: String,
                delay: Double) throws -> (Lookup, Set<String>) {
        try Task.checkCancellation()
        let json = try files.study.lookup(text: line.text, offset: Int32(offset), length: Int32(length),
            translation: translation, video: video, start: line.start + delay, end: line.end + delay,
            frequency: UserDefaults.standard.object(forKey: "colour") as? Bool ?? true)
        return (try Lookup.decode(json), known)
    }
}

enum Subtitles {
    static func read(_ url: URL, peek: String) throws -> [Track] {
        try url.accessing {
            let loader = AppleFiles(path: ":memory:")
            return try loader.subtitles(path: url.path, peek: peek).map { try Track.decode($0) }
        }
    }

    struct Pictures {
        let stream: Int32
        let language: String
        let name: String

        func read(_ url: URL) -> AsyncStream<Line> {
            AsyncStream { continuation in
                let task = Task.detached(priority: .utility) {
                    defer { continuation.finish() }
                    url.accessing {
                        let details = try? url.resourceValues(forKeys: [.fileSizeKey, .contentModificationDateKey])
                        let key = "\(url.path)|\(stream)|\(details?.fileSize ?? 0)|\(details?.contentModificationDate?.timeIntervalSince1970 ?? 0)"
                        let digest = SHA256.hash(data: Data(key.utf8)).map { String(format: "%02x", $0) }.joined()
                        let cache = URL.cachesDirectory.appending(path: digest + ".ocr")
                        if let data = try? Data(contentsOf: cache), let lines = try? JSONDecoder().decode([Line].self, from: data) {
                            for line in lines where !Task.isCancelled { continuation.yield(line) }
                            return
                        }
                        var lines = [Line]()
                        MZPictures.read(url.path, stream: stream, language: language, cancelled: { Task.isCancelled }) {
                            start, end, text in
                            guard end > start else { return }
                            let line = Line(start: start, end: end, text: text)
                            lines.append(line)
                            continuation.yield(line)
                        }
                        if !Task.isCancelled && !lines.isEmpty {
                            try? JSONEncoder().encode(lines).write(to: cache, options: .atomic)
                        }
                    }
                }
                continuation.onTermination = { _ in task.cancel() }
            }
        }
    }

    static func embedded(_ url: URL, scanner: MZSubtitles) throws -> ([Track], [Pictures]) {
        try url.accessing {
            var pictures = [Pictures]()
            let tracks: [Track] = try scanner.scan(url.path).compactMap { stream in
                if let number = stream["picture"] as? Int32, let tag = stream["language"] as? String {
                    let code = ["ja", "jpn"].contains(tag) ? "ja" : ["en", "eng"].contains(tag) ? "en" : ""
                    let name = stream["name"] as? String ?? ""
                    if !code.isEmpty {
                        pictures.append(Pictures(stream: number, language: code,
                            name: name.isEmpty ? "Picture subtitles" : name))
                    }
                    return nil
                }
                guard let name = stream["name"] as? String, let language = stream["language"] as? String,
                      let ass = stream["ass"] as? Bool, let packets = stream["packets"] else { return nil }
                let data = try JSONSerialization.data(withJSONObject: packets)
                let json = try Tracks().embedded(name: name, language: language,
                    packets: String(decoding: data, as: UTF8.self), ass: ass)
                let track = try Track.decode(json)
                return track.cues.isEmpty ? nil : track
            }
            return (tracks, pictures)
        }
    }

    static func align(_ study: Track, _ translation: Track) throws -> Track {
        var result = translation
        let aligned = try Tracks().align(study: study.encodedLines(), translation: translation.encodedLines())
        result.cues = try Track.decode(aligned).cues
        return result
    }
}

extension RemoteVideo {
    func subtitles(peek: String) async throws -> [Track] {
        var tracks = [Track]()
        for stream in streams {
            try Task.checkCancellation()
            let language = stream.language.filter { $0.isLetter }
            let file = URL.temporaryDirectory.appending(path: "\(UUID()).\(language).\(stream.ext)")
            defer { try? FileManager.default.removeItem(at: file) }
            let bytes = try await server.data(stream.path)
            try bytes.write(to: file)
            tracks += try Subtitles.read(file, peek: peek)
        }
        return tracks
    }
}
