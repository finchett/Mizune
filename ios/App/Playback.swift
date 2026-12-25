import Foundation
import SwiftUI
import AVFoundation
import MizuneMedia
import MizuneCore

@MainActor final class Playback: ObservableObject {
    let movie: Movie
    let peek: String
    @Published var time = 0.0
    @Published var duration = 0.0
    @Published var playing = false
    @Published var loaded = false
    @Published var finished = false
    @Published var error: String?
    @Published var tracks: [Track] = []
    @Published var primary = -1
    @Published var secondary = -1
    @Published var audio: [Int: String] = [:]
    @Published var audioID = 0
    @Published var index: Int?
    @Published var result: Lookup?
    private(set) var resultLine: Line?
    @Published var known = Set<String>()
    @Published var delay = 0.0
    @Published var original: Track?
    @Published var originalStudy: Track?
    @Published var scanning = true
    @Published var busy = false
    @Published var speed = 1.0
    @Published var fill = false
    @Published private(set) var videoAspect: CGFloat?
    @Published var stop: Bool {
        didSet {
            clock.stopAtEnd = stop
            UserDefaults.standard.set(stop, forKey: "stop")
        }
    }

    private var session: MZPlayer?
    private let scanner = MZSubtitles()
    private var clock = LineClock()
    private var timer: Timer?
    private var reading: Task<Void, Never>?
    private var looking: Task<Void, Never>?
    private var openedAt = ProcessInfo.processInfo.systemUptime
    private var resume: Double?
    private var savedAt = Date.distantPast
    private var selected = false
    private(set) var manual = [Track]()
    private var manualSlots = [Int]()
    private let studyLanguage = UserDefaults.standard.string(forKey: "studyLanguage") ?? "ja"
    private var sidecarCount = 0
    private var previousDelay = 0.0
    private var stopped = false

    init(movie: Movie) {
        self.movie = movie
        peek = UserDefaults.standard.string(forKey: "peek") ?? "en"
        stop = UserDefaults.standard.bool(forKey: "stop")
        clock.stopAtEnd = stop
        delay = UserDefaults.standard.double(forKey: "delay." + movie.id)
    }

    var study: Track? { tracks.indices.contains(primary) ? tracks[primary] : nil }
    var translation: Track? { tracks.indices.contains(secondary) ? tracks[secondary] : nil }
    var line: Line? {
        guard let study, let index, study.cues.indices.contains(index) else { return nil }
        return study.cues[index]
    }
    var meaning: String { line.flatMap { translation?.translation(for: $0) } ?? "" }

    func start(layer: CAMetalLayer) {
        guard session == nil, !stopped else { return }
        #if os(iOS)
        do {
            let audio = AVAudioSession.sharedInstance()
            try audio.setCategory(.playback, mode: .moviePlayback)
            try audio.setActive(true)
        } catch { self.error = error.localizedDescription }
        #endif
        guard let player = MZPlayer(layer: layer) else { error = StudyError.video.localizedDescription; return }
        session = player
        if let remote = movie.remote {
            var request = URLRequest(url: movie.url)
            request.setValue(remote.server.credential, forHTTPHeaderField: remote.server.header)
            guard player.stream(request) else { error = StudyError.server.localizedDescription; return }
        } else if !movie.url.isFileURL || !player.load(movie.url.path) {
            error = StudyError.video.localizedDescription
            return
        }
        timer = Timer.scheduledTimer(withTimeInterval: 0.05, repeats: true) { [weak self] _ in
            Task { @MainActor in self?.tick() }
        }
        reading = Task { [movie, scanner, peek] in
            if let saved = try? await Task.detached(operation: {
                try JSONDecoder().decode([Track].self, from: Data(contentsOf: movie.subtitleFile))
            }).value {
                manual = saved.filter { !$0.cues.isEmpty }
                manualSlots = Array(manual.indices)
                sidecarCount = manual.count
                append(manual)
            }
            defer { scanning = false }
            do {
                if let remote = movie.remote {
                    let subtitles = try await remote.subtitles(peek: peek)
                    guard !Task.isCancelled else { return }
                    append(subtitles)
                } else {
                    for url in movie.sidecars {
                        let items = try? await Task.detached { try Subtitles.read(url, peek: peek) }.value
                        guard !Task.isCancelled else { return }
                        if let items { sidecarCount += items.count; append(items) }
                    }
                    let (items, pictures) = try await Task.detached { try Subtitles.embedded(movie.url, scanner: scanner) }.value
                    guard !Task.isCancelled else { return }
                    append(items)
                    for language in [studyLanguage, peek] where !language.isEmpty && !tracks.contains(where: { $0.language == language }) {
                        guard let picture = pictures.first(where: { $0.language == language }) else { continue }
                        var slot: Int?
                        for await line in picture.read(movie.url) {
                            guard !Task.isCancelled else { return }
                            if let slot {
                                tracks[slot].cues.append(line)
                                if slot == secondary && line.end >= time - delay && line.start <= time - delay { lookup() }
                            } else {
                                slot = tracks.count
                                append([Track(name: picture.name, language: language, cues: [line])])
                            }
                        }
                    }
                }
            } catch { if !Task.isCancelled { self.error = error.localizedDescription } }
        }
    }

    private func tick() {
        guard let player = session else { return }
        if let failure = player.playbackError() {
            error = "Mizune could not play this video. " + failure
            timer?.invalidate()
            return
        }
        guard let position = Double(player.read("time-pos") ?? ""), position.isFinite else { return }
        if videoAspect == nil, let width = Double(player.read("dwidth") ?? ""),
           let height = Double(player.read("dheight") ?? ""), width > 0, height > 0,
           width.isFinite, height.isFinite {
            let rotation = Int(player.read("video-params/rotate") ?? "") ?? 0
            videoAspect = rotation % 180 == 0 ? width / height : height / width
        }
        if !loaded {
            if let length = Double(player.read("duration") ?? ""), length.isFinite, length > 0 { duration = length }
            openedAt = ProcessInfo.processInfo.systemUptime
            loaded = true
            zoom(UserDefaults.standard.bool(forKey: "videoFill"))
            for i in 0..<(Int(player.read("track-list/count") ?? "") ?? 0) {
                let prefix = "track-list/\(i)/"
                guard player.read(prefix + "type") == "audio", let id = Int(player.read(prefix + "id") ?? "") else { continue }
                audio[id] = player.read(prefix + "title") ?? player.read(prefix + "lang") ?? "Track \(id)"
            }
            audioID = Int(player.read("aid") ?? "") ?? 0
            let preferred = UserDefaults.standard.integer(forKey: "audio." + movie.id)
            if audio.keys.contains(preferred) { selectAudio(preferred) }
            if duration > 0 { beginPlayback() }
            pause(false)
            return
        }
        guard player.read("seeking") != "yes" else { return }
        if duration <= 0, let length = Double(player.read("duration") ?? ""), length.isFinite, length > 0 {
            duration = length
            beginPlayback()
            if time > 0 { return }
        }
        if time != position { time = position }
        let eof = player.read("eof-reached") == "yes"
        if finished != eof {
            finished = eof
            if eof { save(closing: false) }
        }
        let running = player.read("pause") == "no" && !eof
        if playing != running { playing = running }
        if let track = study {
            let shouldStop = clock.advance(to: position - delay, track: track, playing: playing, seeking: false)
            if shouldStop { pause(true) }
            let next = clock.index
            if next != index { index = next; lookup() }
        }
        if Date().timeIntervalSince(savedAt) >= 10 { save(closing: false) }
    }

    private func beginPlayback() {
        let saved = movie.resume
        let start = saved > 0 && saved < duration ? saved : 0
        resume = start
        if start > 0 { seek(start) }
        if let remote = movie.remote {
            remote.server.progress.enqueue { try await remote.start(at: start) }
        }
    }

    private func save(closing: Bool) {
        guard loaded, duration > 0, let resume else { return }
        savedAt = Date()
        let defaults = UserDefaults.standard
        defaults.set(duration, forKey: "duration." + movie.id)
        let elapsed = ProcessInfo.processInfo.systemUptime - openedAt
        let skimmed = !finished && RecentVideos.shared.skimmed(seconds: elapsed, duration: duration)
        if movie.url.isFileURL {
            guard !skimmed else { return }
            // A 30-second credits allowance would finish short clips on opening.
            let done = finished || (duration > 60 && RecentVideos.shared.finished(seconds: time, duration: duration))
            defaults.set(done ? 0 : time, forKey: movie.progressKey)
            if done { defaults.set(true, forKey: "watched." + movie.id) }
            defaults.set(RecentVideos.shared.played(video: movie.id, recent: Movie.history), forKey: "recentVideos")
        }
        if let remote = movie.remote {
            guard closing || !skimmed else { return }
            let seconds = skimmed ? resume : time
            remote.server.progress.record(finished ? 0 : seconds, for: movie.id)
            let state = closing ? "stopped" : playing ? "playing" : "paused"
            remote.server.progress.enqueue { try await remote.report(seconds: seconds, state: state) }
        }
    }

    func close() {
        guard !stopped else { return }
        stopped = true
        save(closing: true)
        timer?.invalidate()
        reading?.cancel()
        scanner.cancel()
        looking?.cancel()
        session?.close()
        session = nil
        #if os(iOS)
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        #endif
    }

    func pause(_ value: Bool) {
        guard session?.write("pause", value: value ? "yes" : "no") == true else { return }
        playing = !value
    }

    func toggle() {
        if finished { seek(0) }
        pause(playing)
    }

    func seek(_ requested: Double, once: Bool = false) {
        let target = min(max(0, requested), duration)
        if session?.write("time-pos", value: String(target)) == true {
            clock.seek(to: target - delay, once: once)
            time = target
        }
    }

    func jump(_ i: Int, once: Bool = false) {
        guard let track = study, track.cues.indices.contains(i) else { return }
        seek(track.cues[i].start + delay, once: once)
        index = i
        lookup()
        pause(false)
    }

    func step(_ direction: Int) {
        if let target = study?.step(from: index, by: direction, time: time - delay, paused: !playing) {
            jump(target)
        }
    }

    func setDelay(_ seconds: Double) {
        delay = seconds
        UserDefaults.standard.set(seconds, forKey: "delay." + movie.id)
        resetLine()
    }

    func selectAudio(_ id: Int) {
        if session?.write("aid", value: String(id)) == true {
            audioID = id
            UserDefaults.standard.set(id, forKey: "audio." + movie.id)
        }
    }

    func setSpeed(_ value: Double) {
        if session?.write("speed", value: String(value)) == true { speed = value }
    }

    func zoom(_ value: Bool) {
        fill = value
        UserDefaults.standard.set(value, forKey: "videoFill")
    }

    private func append(_ items: [Track]) {
        tracks += items.filter { !$0.cues.isEmpty }
        guard !selected else { return }
        let matching = tracks.indices.filter { tracks[$0].language == studyLanguage }
        let preferred = matching.filter { $0 < sidecarCount }
        primary = (preferred.isEmpty ? matching : preferred).max { tracks[$0].cues.count < tracks[$1].cues.count }
            ?? tracks.indices.first ?? -1
        secondary = tracks.indices.first { $0 != primary && tracks[$0].language == peek } ?? -1
        func remembered(_ role: String, fallback: Int) -> Int {
            guard let key = UserDefaults.standard.string(forKey: role + movie.id) else { return fallback }
            if key.isEmpty { return -1 }
            return tracks.firstIndex { $0.key == key } ?? fallback
        }
        primary = remembered("study.", fallback: primary)
        secondary = peek.isEmpty ? -1 : remembered("translation.", fallback: secondary)
        if secondary == primary { secondary = -1 }
        resetLine()
    }

    func choose(_ id: Int, asStudy: Bool) {
        selected = true
        if let original, tracks.indices.contains(secondary) { tracks[secondary] = original }
        original = nil
        if asStudy {
            if let originalStudy, tracks.indices.contains(primary) { tracks[primary] = originalStudy }
            originalStudy = nil
            if secondary == id { secondary = primary }
            primary = id
        } else {
            secondary = id
        }
        UserDefaults.standard.set(study?.key ?? "", forKey: "study." + movie.id)
        UserDefaults.standard.set(translation?.key ?? "", forKey: "translation." + movie.id)
        resetLine()
    }

    private func resetLine() {
        clock = LineClock()
        clock.stopAtEnd = stop
        index = study?.index(at: time - delay)
        lookup()
    }

    func add(_ url: URL, asStudy: Bool) async {
        busy = true
        defer { busy = false }
        do {
            let items = try await Task.detached { [peek] in try Subtitles.read(url, peek: peek) }.value
            guard let first = items.first, !items.contains(where: { $0.cues.isEmpty }) else { throw StudyError.subtitles }
            var additions = manual
            for item in items {
                if let i = additions.firstIndex(where: { $0.key == item.key }) { additions[i] = item }
                else { additions.append(item) }
            }
            try await Task.detached { [movie, additions] in
                try JSONEncoder().encode(additions).write(to: movie.subtitleFile, options: .atomic)
            }.value
            for (i, track) in additions.enumerated() {
                if i >= manualSlots.count {
                    manualSlots.append(tracks.count)
                    tracks.append(track)
                } else if items.contains(where: { $0.key == track.key }) {
                    let slot = manualSlots[i]
                    if slot == secondary { original = nil }
                    if slot == primary { originalStudy = nil }
                    tracks[slot] = track
                }
            }
            manual = additions
            if let i = manual.firstIndex(where: { $0.key == first.key }) {
                choose(manualSlots[i], asStudy: asStudy)
            }
        } catch { self.error = error.localizedDescription }
    }

    func removeSubtitle(_ track: Track) async {
        guard !busy, !scanning, let index = manual.firstIndex(where: { $0.key == track.key }) else { return }
        busy = true
        defer { busy = false }
        do {
            let remaining = manual.enumerated().compactMap { $0.offset == index ? nil : $0.element }
            try await Task.detached { [movie] in
                try JSONEncoder().encode(remaining).write(to: movie.subtitleFile, options: .atomic)
            }.value
            let slot = manualSlots.remove(at: index)
            manual = remaining
            manualSlots = manualSlots.map { $0 > slot ? $0 - 1 : $0 }
            if primary == slot { originalStudy = nil }
            if secondary == slot { original = nil }
            tracks.remove(at: slot)
            func shifted(_ i: Int) -> Int { i == slot ? -1 : i > slot ? i - 1 : i }
            primary = shifted(primary)
            secondary = shifted(secondary)
            choose(primary, asStudy: true)
        } catch { self.error = error.localizedDescription }
    }

    func sync() async {
        guard let study, movie.url.isFileURL else { return }
        if let originalStudy {
            tracks[primary] = originalStudy
            self.originalStudy = nil
            setDelay(previousDelay)
            return
        }
        busy = true
        defer { busy = false }
        do {
            let corrected = try await Task.detached(priority: .utility) { [movie, audioID, duration] in
                let file = URL.temporaryDirectory.appending(path: UUID().uuidString + ".pcm")
                defer { try? FileManager.default.removeItem(at: file) }
                guard MZPlayer.audio(movie.url.path, output: file.path, track: Int32(audioID),
                                     start: 0, end: duration, wave: false) else { throw StudyError.video }
                let aligned = try AppleFiles(path: ":memory:").sync(path: file.path, lines: study.encodedLines())
                return try Track.decode(aligned)
            }.value
            guard self.study?.name == study.name else { return }
            originalStudy = study
            previousDelay = delay
            tracks[primary].cues = corrected.cues
            setDelay(0)
        } catch { self.error = error.localizedDescription }
    }

    func align() async {
        guard let study, let translation else { return }
        if let original { tracks[secondary] = original; self.original = nil; lookup(); return }
        busy = true
        defer { busy = false }
        do {
            let corrected = try await Task.detached { try Subtitles.align(study, translation) }.value
            guard self.translation?.name == translation.name else { return }
            original = translation
            tracks[secondary] = corrected
            lookup()
        } catch { self.error = error.localizedDescription }
    }

    func lookup(offset: Int = -1, length: Int = 0, overlay: Bool = false, selected: ((Bool) -> Void)? = nil) {
        looking?.cancel()
        let shouldPause = offset >= 0 && UserDefaults.standard.object(forKey: "pauseOnLookup") as? Bool != false
        if shouldPause && !overlay { pause(true) }
        if !overlay || resultLine != line {
            result = nil
            resultLine = nil
        }
        guard let line else { return }
        looking = Task {
            do {
                let (value, vocabulary) = try await StudyStore.shared.lookup(line, offset: offset, length: length,
                    translation: meaning, video: movie.url.isFileURL ? movie.url.deletingPathExtension().lastPathComponent : movie.title, delay: delay)
                guard !Task.isCancelled else { return }
                guard self.line == line else { return }
                if overlay {
                    guard value.word != nil else { return }
                    let wasPlaying = playing
                    if shouldPause { pause(true) }
                    selected?(wasPlaying && !playing)
                }
                resultLine = line
                result = value
                known = vocabulary
            } catch { if !Task.isCancelled { self.error = error.localizedDescription } }
        }
    }

    func attachments(for line: Line) async throws -> [String: String] {
        guard line == self.line, let session else { throw StudyError.changedLine }
        let folder = URL.temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: folder) }
        var files = [String: Data]()
        let picture = folder.appending(path: "frame.jpg")
        guard session.screenshot(picture.path) else { throw StudyError.picture }
        files["frame.jpg"] = try Data(contentsOf: picture)
        if movie.url.isFileURL && audioID > 0 {
            let audio = folder.appending(path: "sound.wav")
            let start = max(0, line.start + delay - 0.3)
            let end = min(start + 30, line.end + delay + 0.3)
            let success = await Task.detached { [movie, audioID] in
                MZPlayer.audio(movie.url.path, output: audio.path, track: Int32(audioID), start: start, end: end, wave: true)
            }.value
            guard success else { throw StudyError.audio }
            files["sound.wav"] = try Data(contentsOf: audio)
        }
        guard line == self.line else { throw StudyError.changedLine }
        return try await CardTransfer.shared.serve(files)
    }

    func mark(_ word: String) {
        let value = !known.contains(word)
        Task {
            await StudyStore.shared.setKnown(word, value: value)
            if value { known.insert(word) } else { known.remove(word) }
        }
    }
}
