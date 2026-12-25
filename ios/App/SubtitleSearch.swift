import SwiftUI
import MizuneCore

struct SubtitleSearch: View {
    private struct ResultItem: Decodable { let name, url: String }
    @Environment(\.dismiss) private var dismiss
    @ObservedObject var player: Playback
    @AppStorage("subtitleSource") private var address = ""
    @State private var token = ""
    @State private var title = ""
    @State private var shows: [ResultItem] = []
    @State private var files: [ResultItem] = []
    @State private var study = true
    @State private var busy = false
    @State private var error: String?
    @State private var message = ""
    private let source = SubtitleSource()

    var body: some View {
        NavigationStack {
            Form {
                Section("Subtitle source") {
                    TextField("HTTPS address", text: $address).keyboardType(.URL).textInputAutocapitalization(.never)
                        .onChange(of: address) { _, _ in token = ""; shows = []; files = [] }
                    SecureField("Access token", text: $token)
                    TextField("Show or film", text: $title)
                    Button("Search") {
                        run {
                            files = []
                            shows = []
                            let path = try source.search(address: address, title: title)
                            let response = try await request(path)
                            shows = try [ResultItem].decode(source.shows(address: address, json: response))
                            if shows.isEmpty { message = "The subtitle source found no matching shows." }
                        }
                    }.disabled(title.isEmpty || address.isEmpty)
                }
                if busy { ProgressView() }
                if !message.isEmpty { Text(message) }
                if files.isEmpty {
                    ForEach(shows.indices, id: \.self) { index in
                        Button(shows[index].name) {
                            run {
                                let response = try await request(shows[index].url)
                                files = try [ResultItem].decode(source.files(json: response))
                                if files.isEmpty { message = "The subtitle source has no files for this show." }
                            }
                        }
                    }
                } else {
                    Button("Back to results") { files = [] }
                    Picker("Use as", selection: $study) {
                        Text("Study subtitles").tag(true)
                        Text("Translation").tag(false)
                    }
                    ForEach(files.indices, id: \.self) { index in
                        Button(files[index].name) { run { try await download(files[index]) } }
                    }
                }
            }
            .disabled(busy)
            .navigationTitle("Find subtitles")
            .onAppear { title = player.movie.title }
            .toolbar { Button("Close") { dismiss() } }
            .problem($error)
        }
    }

    private func run(_ action: @escaping () async throws -> Void) {
        busy = true
        message = ""
        Task {
            defer { busy = false }
            do { try await action() } catch { self.error = error.localizedDescription }
        }
    }

    private func request(_ path: String) async throws -> String {
        guard let url = URL(string: path), url.scheme == "https", url.host != nil else { throw URLError(.badURL) }
        var request = URLRequest(url: url)
        if !token.isEmpty { request.setValue(token, forHTTPHeaderField: "Authorization") }
        let (data, response) = try await URLSession.shared.data(for: request, delegate: NoRedirect())
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw StudyError.server }
        return String(decoding: data, as: UTF8.self)
    }

    private func download(_ item: ResultItem) async throws {
        guard let url = URL(string: item.url), url.scheme == "https" else { throw URLError(.badURL) }
        let ext = (item.name as NSString).pathExtension.lowercased()
        guard (LibraryAccess.subs + ["zip"]).contains(ext) else { throw StudyError.subtitles }
        let (file, response) = try await URLSession.shared.download(from: url)
        guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw StudyError.subtitles }
        let destination = URL.temporaryDirectory.appending(path: UUID().uuidString).appendingPathExtension(ext)
        try FileManager.default.moveItem(at: file, to: destination)
        defer { try? FileManager.default.removeItem(at: destination) }
        await player.add(destination, asStudy: study)
        dismiss()
    }
}
