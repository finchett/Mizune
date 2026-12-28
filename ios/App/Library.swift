import Foundation
import SwiftUI
import CryptoKit

struct Movie: Identifiable {
    let id: String
    var title: String
    let url: URL
    var sidecars: [URL] = []
    var remote: RemoteVideo?
    var progressKey: String { "position." + id }

    var subtitleFile: URL {
        let key = SHA256.hash(data: Data(id.utf8)).map { String(format: "%02x", $0) }.joined()
        return URL.applicationSupportDirectory.appending(path: key + ".subtitles")
    }
    var position: Double { UserDefaults.standard.double(forKey: progressKey) }
    @MainActor var resume: Double {
        guard let remote else { return position }
        return remote.server.progress.seconds(for: id) ?? remote.position
    }
    static var history: [String] {
        let defaults = UserDefaults.standard
        if let videos = defaults.stringArray(forKey: "recentVideos") { return videos }
        return defaults.string(forKey: "recent").map { [$0] } ?? []
    }
    static func forget(_ id: String) {
        UserDefaults.standard.set(history.filter { $0 != id }, forKey: "recentVideos")
    }
    var watched: Bool { UserDefaults.standard.bool(forKey: "watched." + id) }
    var duration: Double { UserDefaults.standard.double(forKey: "duration." + id) }
    func setWatched(_ value: Bool) {
        let defaults = UserDefaults.standard
        defaults.set(value, forKey: "watched." + id)
        defaults.removeObject(forKey: progressKey)
        if Self.history.contains(id) { Self.forget(id) }
    }
    var fraction: Double {
        let duration = UserDefaults.standard.double(forKey: "duration." + id)
        return duration > 0 ? min(1, position / duration) : 0
    }
}

struct Series: Identifiable {
    let id: String
    var episodes: [Movie]
}

final class LibraryAccess {
    let url: URL
    private let granted: Bool

    init(_ url: URL) {
        self.url = url
        granted = url.startAccessingSecurityScopedResource()
    }

    deinit { if granted { url.stopAccessingSecurityScopedResource() } }

    static let video = ["mkv", "webm", "mp4", "mov", "avi", "m4v", "ts", "m2ts", "wmv", "flv"]
    static let subs = ["srt", "ass", "ssa", "vtt", "ttml", "dfxp"]

    func scan(titles: ([String]) -> [String] = { $0 }) throws -> [Series] {
        let directory = try url.resourceValues(forKeys: [.isDirectoryKey]).isDirectory == true
        var all = [URL]()
        if directory {
            var failure: Error?
            let entries = FileManager.default.enumerator(at: url, includingPropertiesForKeys: [.isRegularFileKey],
                options: [.skipsHiddenFiles, .skipsPackageDescendants]) { _, error in failure = error; return true }
            while let file = entries?.nextObject() as? URL {
                try Task.checkCancellation()
                if (try? file.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile) == true { all.append(file) }
            }
            if all.isEmpty, let failure { throw failure }
        } else {
            all = [url]
        }
        let groups = Dictionary(grouping: all) { $0.deletingLastPathComponent() }
        return try groups.compactMap { directoryURL, files in
            try Task.checkCancellation()
            let folder = directoryURL.path == url.path || !directory ? "" :
                String(directoryURL.path.dropFirst(url.path.count + 1))
            let subs = files.filter { Self.subs.contains($0.pathExtension.lowercased()) }
            var movies = files.filter { Self.video.contains($0.pathExtension.lowercased()) }.map { file in
                let title = file.deletingPathExtension().lastPathComponent
                let documents = URL.documentsDirectory.path + "/"
                let key = file.path.hasPrefix(documents) ? "local/" + file.path.dropFirst(documents.count) : file.path
                return Movie(id: key, title: title, url: file,
                             sidecars: subs.filter { $0.lastPathComponent.hasPrefix(title + ".") })
            }.sorted { $0.title.localizedStandardCompare($1.title) == .orderedAscending }
            try Task.checkCancellation()
            let labels = titles(movies.map(\.title))
            for i in movies.indices { movies[i].title = labels[i] }
            return movies.isEmpty ? nil : Series(id: folder, episodes: movies)
        }.sorted { $0.id.localizedStandardCompare($1.id) == .orderedAscending }
    }
}

@MainActor final class Library: ObservableObject {
    var titles: ([String]) -> [String] = { $0 }
    @Published private(set) var revision = 0
    @Published var series: [Series] = []
    @Published var loading = false
    @Published var error: String?
    @Published var current: Movie? {
        didSet { if current == nil { individual = nil } }
    }
    private var individual: LibraryAccess?
    private var access: LibraryAccess?
    private var scan: Task<Void, Never>?
    private let bookmark = "libraryBookmark"

    var currentFolderName: String? {
        guard UserDefaults.standard.data(forKey: bookmark) != nil else { return nil }
        return access?.url.lastPathComponent
    }

    func removeFolder() {
        UserDefaults.standard.removeObject(forKey: bookmark)
        restore()
    }

    func restore() {
        guard let data = UserDefaults.standard.data(forKey: bookmark) else {
            open(.documentsDirectory, remember: false)
            return
        }
        do {
            var stale = false
            let url = try URL(resolvingBookmarkData: data, options: [], relativeTo: nil,
                              bookmarkDataIsStale: &stale)
            open(url, remember: stale)
        } catch { self.error = "Choose your video folder again to restore access." }
    }

    func open(_ url: URL, remember: Bool = true) {
        scan?.cancel()
        loading = true
        scan = Task {
            let source = LibraryAccess(url)
            do {
                let labels = titles
                let reader = Task.detached(priority: .userInitiated) { try source.scan(titles: labels) }
                let items = try await withTaskCancellationHandler {
                    try await reader.value
                } onCancel: { reader.cancel() }
                try Task.checkCancellation()
                if try url.resourceValues(forKeys: [.isDirectoryKey]).isDirectory != true {
                    guard let first = items.first?.episodes.first else { throw StudyError.video }
                    individual = source
                    current = first
                } else {
                    access = source
                    series = items
                    revision += 1
                }
                if remember && individual == nil {
                    let data = try url.bookmarkData(options: .minimalBookmark, includingResourceValuesForKeys: nil,
                                                    relativeTo: nil)
                    UserDefaults.standard.set(data, forKey: bookmark)
                }
            } catch {
                if !Task.isCancelled { self.error = error.localizedDescription }
            }
            if !Task.isCancelled { loading = false }
        }
    }

    func setWatched(_ value: Bool, for movies: [Movie]) {
        objectWillChange.send()
        for movie in movies { movie.setWatched(value) }
    }

    func next(after movie: Movie) -> Movie? {
        for group in series {
            if let index = group.episodes.firstIndex(where: { $0.id == movie.id }),
               index + 1 < group.episodes.count { return group.episodes[index + 1] }
        }
        return nil
    }
}
