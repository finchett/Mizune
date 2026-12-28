import SwiftUI
import CryptoKit
import MizuneMedia
import MizuneCore

private actor Artwork {
    static let shared = Artwork()

    func image(_ movie: Movie, resume: Bool) -> UIImage? {
        guard !Task.isCancelled, movie.url.isFileURL else { return nil }
        let details = try? movie.url.resourceValues(forKeys: [.contentModificationDateKey, .fileSizeKey])
        let key = "\(movie.id)|\(details?.contentModificationDate?.timeIntervalSince1970 ?? 0)|\(details?.fileSize ?? 0)|\(resume)"
        let hash = SHA256.hash(data: Data(key.utf8)).map { String(format: "%02x", $0) }.joined()
        let file = URL.cachesDirectory.appending(path: hash + ".jpg")
        let defaults = UserDefaults.standard
        if !resume || abs(defaults.double(forKey: "frame." + movie.id) - movie.position) <= 30,
           let cached = UIImage(contentsOfFile: file.path) { return cached }
        var duration = 0.0
        let position = resume ? movie.position : 0
        let data = movie.url.accessing { MZThumbnail.jpeg(movie.url.path, position: position, duration: &duration) }
        if duration > 0 { defaults.set(duration, forKey: "duration." + movie.id) }
        guard let data else { return nil }
        try? data.write(to: file, options: .atomic)
        if resume { defaults.set(position, forKey: "frame." + movie.id) }
        return UIImage(data: data)
    }
}

func clockTime(_ time: Double) -> String {
    let s = Int(max(0, time))
    return s >= 3600 ? String(format: "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                     : String(format: "%d:%02d", s / 60, s % 60)
}

private struct ArtworkCard: View {
    @EnvironmentObject private var library: Library
    @Environment(\.palette) private var palette
    @AppStorage("showProgress") private var showProgress = true
    @AppStorage("progressChecks") private var progressChecks = true
    @AppStorage("videoProgress") private var videoProgress = true
    @AppStorage("folderProgress") private var folderProgress = false
    let title: String
    let movies: [Movie]
    var folder = false
    var resume = false
    var number: Int?
    @State private var image: UIImage?
    private var first: Movie { movies[0] }
    private var done: Bool { movies.allSatisfy(\.watched) }

    private var detail: String? {
        if folder {
            let watched = showProgress ? movies.filter(\.watched).count : 0
            return MizuneCore.Progress.shared.folderDetail(videos: Int32(movies.count), watched: Int32(watched))
        }
        if resume {
            let left = first.duration > 0 ? clockTime(first.duration - first.position) + " left" : clockTime(first.position)
            return title == first.title ? left : first.title + " · " + left
        }
        if first.duration <= 0 { return nil }
        let prefix = showProgress && first.position > 0 ? clockTime(first.position) + " / " : ""
        return prefix + clockTime(first.duration)
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Rectangle().fill(palette.raised).aspectRatio(16/9, contentMode: .fit)
                .overlay {
                    if let image { Image(uiImage: image).resizable().scaledToFill() }
                    else { Image(systemName: folder ? "folder" : "play.fill").font(.title2).foregroundStyle(palette.muted) }
                }.clipped()
                .overlay(alignment: .topLeading) {
                    if let number {
                        Text(String(number)).font(.caption.weight(.medium)).padding(.horizontal, 7).padding(.vertical, 3)
                            .background(palette.paper.opacity(0.9), in: RoundedRectangle(cornerRadius: 6)).padding(8)
                    }
                }
                .overlay(alignment: .topTrailing) {
                    if showProgress && progressChecks && done {
                        Image(systemName: "checkmark.circle.fill").symbolRenderingMode(.palette)
                            .foregroundStyle(palette.paper, palette.accent).font(.title2).padding(8)
                            .accessibilityLabel("Watched")
                    }
                }
                .overlay(alignment: .bottom) {
                    if showProgress && (folder ? folderProgress : videoProgress) && (!folder || !done) && movies.contains(where: { $0.position > 0 || (folder && $0.watched) }) {
                        Canvas { context, size in
                            let width = size.width / CGFloat(movies.count)
                            for (i, movie) in movies.enumerated() {
                                let share = folder && movie.watched ? 1.0 : movie.fraction
                                let bar = CGRect(x: width * CGFloat(i), y: 0, width: width - min(2, width * 0.1), height: size.height)
                                context.fill(Path(bar), with: .color(.black.opacity(0.55)))
                                context.fill(Path(CGRect(x: bar.minX, y: 0, width: bar.width * share, height: bar.height)),
                                             with: .color(palette.accent))
                            }
                        }.frame(height: 5).padding(8)
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: 12))
                .task(id: "\(library.revision)|\(first.id)|\(resume ? first.position : 0)") {
                    let frame = await Artwork.shared.image(first, resume: resume)
                    if !Task.isCancelled { image = frame }
                }
            VStack(alignment: .leading, spacing: 3) {
                Text(title).font(.subheadline.weight(.medium)).lineLimit(2)
                if let detail {
                    Text(detail).font(.footnote).foregroundStyle(first.position > 0 && !folder ? palette.accent : palette.muted)
                }
            }.padding(.horizontal, 2)
        }
        .foregroundStyle(palette.ink)
        .multilineTextAlignment(.leading)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

struct LibraryGrid: View {
    @EnvironmentObject private var library: Library
    @Environment(\.palette) private var palette
    private var latest: (String, Movie)? {
        for id in Movie.history {
            for group in library.series {
                if let movie = group.episodes.first(where: { $0.id == id && $0.position > 0 }) {
                    return (group.id, movie)
                }
            }
        }
        return nil
    }
    @AppStorage("tidyNames") private var tidy = true
    @AppStorage("episodeNumbers") private var numbers = true
    @AppStorage("continueWatching") private var continuing = true
    let folder: String
    @Binding var path: [String]
    @State private var query = ""
    private let columns = [GridItem(.adaptive(minimum: 200), spacing: 14, alignment: .top)]
    private var prefix: String { folder.isEmpty ? "" : folder + "/" }
    private var searching: Bool { !query.isEmpty }
    private var name: String { folder.components(separatedBy: "/").last ?? "" }

    private func clean(_ name: String) -> String { tidy ? Titles.shared.clean(name: name) : name }

    private var children: [Series] {
        let below = library.series.filter { $0.id.hasPrefix(prefix) && $0.id != folder }
        let groups = Dictionary(grouping: below) {
            String($0.id.dropFirst(prefix.count).prefix { $0 != "/" })
        }
        return groups.keys.sorted { $0.localizedStandardCompare($1) == .orderedAscending }.map {
            Series(id: $0, episodes: groups[$0, default: []].flatMap(\.episodes))
        }
    }

    private func progressMenu(_ movies: [Movie]) -> some View {
        Group {
            if movies.contains(where: { !$0.watched }) {
                Button("Mark as watched", systemImage: "checkmark.circle") { library.setWatched(true, for: movies) }
            }
            if movies.contains(where: { $0.watched || $0.position > 0 }) {
                Button("Clear progress", systemImage: "arrow.counterclockwise") { library.setWatched(false, for: movies) }
            }
        }
    }

    private func card(_ movie: Movie, group: String, index: Int? = nil, resume: Bool = false) -> some View {
        let show = group.components(separatedBy: "/").first ?? ""
        let numbered = movie.title.hasPrefix("Episode ") || movie.title.range(of: #"^S\d+ E\d+"#, options: .regularExpression) != nil
        return Button { library.current = movie } label: {
            ArtworkCard(title: resume && !show.isEmpty ? clean(show) : movie.title, movies: [movie],
                        resume: resume, number: numbers && !numbered ? index : nil)
        }
        .contextMenu {
            Button(movie.position > 0 ? "Play from the start" : "Play", systemImage: "play.fill") {
                if movie.position > 0 { library.setWatched(false, for: [movie]) }
                library.current = movie
            }
            progressMenu([movie])
            if resume {
                if !group.isEmpty {
                    Button("Go to folder", systemImage: "folder") {
                        let parts = group.components(separatedBy: "/")
                        path = parts.indices.map { parts[...$0].joined(separator: "/") }
                    }
                }
                Button("Remove from Continue watching", systemImage: "minus.circle") {
                    Movie.forget(movie.id)
                    library.objectWillChange.send()
                }
            }
        } preview: { Text(movie.url.lastPathComponent).padding() }
    }

    private func groupLabel(_ name: String) -> some View {
        Text(name.uppercased()).font(.caption2.weight(.medium)).tracking(1.4)
            .foregroundStyle(palette.muted).padding(.leading, 2).padding(.top, 6)
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text(folder.isEmpty ? "Your library" : clean(name))
                    .font(.title).lineLimit(2).padding(.leading, 2)
                if !searching {
                    if continuing, folder.isEmpty, let (group, movie) = latest {
                        groupLabel("Continue watching")
                        LazyVGrid(columns: columns) { card(movie, group: group, resume: true) }
                        groupLabel("Library")
                    }
                    if !children.isEmpty {
                        LazyVGrid(columns: columns, spacing: 16) {
                            ForEach(children) { group in
                            NavigationLink(value: prefix + group.id) {
                                ArtworkCard(title: clean(group.id), movies: group.episodes, folder: true)
                            }.contextMenu { progressMenu(group.episodes) }
                            }
                        }
                    }
                }
                ForEach(library.series) { series in
                    if (searching && series.id.hasPrefix(prefix)) || series.id == folder {
                        let items = series.episodes.filter {
                            !searching || $0.title.localizedStandardContains(query) || series.id.localizedStandardContains(query)
                        }
                        if searching && !items.isEmpty && !series.id.isEmpty { Text(series.id).font(.headline) }
                        LazyVGrid(columns: columns, spacing: 16) {
                            ForEach(Array(items.enumerated()), id: \.element.id) { i, item in
                                card(item, group: series.id, index: items.count > 1 && !searching ? i + 1 : nil)
                            }
                        }
                    }
                }
                if folder.isEmpty && !searching { ServerLibraryGroups() }
            }.padding(16).frame(maxWidth: .infinity, alignment: .leading).buttonStyle(.plain)
        }
        .background(palette.paper)
        .foregroundStyle(palette.ink)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(palette.paper, for: .navigationBar)
        .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .automatic), prompt: "Search your library")
        .refreshable { library.restore() }
    }
}
