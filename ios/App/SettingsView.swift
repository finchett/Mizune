import SwiftUI
import UniformTypeIdentifiers
import MizuneCore

struct SettingsView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.palette) private var palette
    @EnvironmentObject private var library: Library
    @AppStorage("tidyNames") private var tidy = true
    @AppStorage("showProgress") private var progress = true
    @AppStorage("progressChecks") private var checks = true
    @AppStorage("videoProgress") private var videoProgress = true
    @AppStorage("folderProgress") private var folderProgress = false
    @AppStorage("episodeNumbers") private var numbers = true
    @AppStorage("continueWatching") private var continuing = true
    @AppStorage("roundedCorners") private var rounded = false
    @AppStorage("copyLines") private var copyLines = false
    @AppStorage("simplePopup") private var popup = true
    @AppStorage("ankiEnabled") private var anki = true
    @AppStorage("peek") private var peek = "en"
    @AppStorage("studyLanguage") private var studying = "ja"
    @AppStorage("deck") private var deck = "Default"
    @AppStorage("model") private var model = "Basic"
    @AppStorage("attachments") private var attachments = false
    @AppStorage("size") private var size = 26.0
    @AppStorage("pauseOnLookup") private var pauseOnLookup = true
    @AppStorage("stop") private var stop = false
    @AppStorage("simple") private var simple = true
    @AppStorage("colour") private var colour = true
    @AppStorage("subtitleSource") private var address = ""
    @State private var records = [DictionaryRecord]()
    @State private var downloads = [Download]()
    @State private var importing = false
    @State private var fileKind = UTType.zip
    @State private var busy = false
    @State private var error: String?
    @State private var removing: DictionaryRecord?
    @State private var removingFolder = false
    private let store = StudyStore.shared

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    header
                    AnkiNotice()
                    SettingsCard("Appearance") {
                        LibrarySettingsAppearance()
                        rule
                        toggle("Rounded corners", "Show the video and study panel as rounded cards.", $rounded)
                    }
                    folderSettings
                    SettingsCard("Media servers") { MediaServersSection() }
                    watching
                    playback
                    source
                    languages
                    lookup
                    dictionaries
                    highlighting
                    cards
                    about
                }
                .frame(maxWidth: 780)
                .padding(.horizontal, 16).padding(.top, 6).padding(.bottom, 28)
                .frame(maxWidth: .infinity)
            }
            .scrollDismissesKeyboard(.interactively)
            .background(palette.paper)
            .foregroundStyle(palette.ink)
            .font(.footnote)
            .toolbar(.hidden, for: .navigationBar)
            .task { update {} }
            .fileImporter(isPresented: $importing, allowedContentTypes: fileKind == .plainText
                ? [.plainText, .tabSeparatedText] : [fileKind]) { result in
                do {
                    let url = try result.get()
                    switch fileKind {
                    case .folder: library.open(url)
                    case .plainText: update { try await store.importWords(url) }
                    default: update { try await store.install(url) }
                    }
                } catch { self.error = error.localizedDescription }
            }
            .confirmationDialog("Remove this dictionary?", isPresented: Binding(get: { removing != nil },
                set: { if !$0 { removing = nil } }), presenting: removing) { record in
                Button("Remove \(record.title)", role: .destructive) { update { try await store.remove(record) } }
            }
            .alert("Remove the media folder?", isPresented: $removingFolder) {
                Button("Remove", role: .destructive) { library.removeFolder() }
                Button("Cancel", role: .cancel) {}
            } message: { Text("The videos stay in the folder. You can choose the folder again later.") }
            .problem($error)
        }
    }

    private var header: some View {
        HStack {
            Button { dismiss() } label: {
                HStack(spacing: 5) {
                    Image(systemName: "chevron.left").font(.caption2.weight(.semibold))
                    Text("Library")
                }
                .font(.caption.weight(.medium))
                .padding(.horizontal, 13).padding(.vertical, 7)
                .background(palette.raised, in: Capsule())
                .frame(minHeight: 44).contentShape(Rectangle())
            }
            .buttonStyle(.plain).accessibilityLabel("Library")
            Spacer()
            Text("Settings").font(.title3.weight(.semibold)).accessibilityAddTraits(.isHeader)
        }
    }

    private var folderSettings: some View {
        SettingsCard("Library") {
            row("Media folder", library.currentFolderName ?? "No folder chosen") {
                Button(library.currentFolderName == nil ? "Choose…" : "Change…") { choose(.folder) }
                    .buttonStyle(SettingsOutline())
                if library.currentFolderName != nil {
                    Button("Remove…") { removingFolder = true }.buttonStyle(SettingsOutline())
                }
            }
            rule
            toggle("Number the episodes", "Show each video’s place in its folder on the card.", $numbers)
            rule
            toggle("Tidy up names", "Hide tags like [Group] and 1080p in episode titles.", $tidy)
        }
    }

    private var watching: some View {
        SettingsCard("Watching") {
            toggle("Continue watching", "Show the video you stopped partway through at the top of the library.", $continuing)
            rule
            toggle("Show progress", "Show what you’ve watched in the library.", $progress)
            if progress {
                VStack(spacing: 0) {
                    rule
                    toggle("Checkmarks", "Mark watched videos and folders where you’ve watched every video.", $checks)
                    rule
                    toggle("Video progress", "Show how far you’ve watched along the bottom of each video’s picture.", $videoProgress)
                    rule
                    toggle("Folder progress", "Show a segment for each video along the bottom of the folder’s picture.", $folderProgress)
                }.padding(.leading, 20)
            }
        }
    }

    private var playback: some View {
        SettingsCard("Playback") {
            toggle("Stop at the end of each line", "Double-tap the study panel to turn this on or off while watching.", $stop)
            rule
            toggle("Pause while looking up words", "Tapping a word pauses the video.", $pauseOnLookup)
            rule
            toggle("Copy each line to the clipboard", "Use another dictionary app alongside the player.", $copyLines)
            rule
            VStack(alignment: .leading, spacing: 8) {
                caption("Subtitle size", "\(Int(size)) pt")
                Slider(value: $size, in: 16...44, step: 1)
                    .accessibilityLabel("Subtitle size").accessibilityValue("\(Int(size)) points")
                Text("今日はいい天気ですね")
                    .font(.system(size: size)).lineLimit(1).foregroundStyle(.white)
                    .padding(.bottom, 12)
                    .frame(maxWidth: .infinity, minHeight: 96, alignment: .bottom)
                    .background(Color(red: 0.086, green: 0.094, blue: 0.11), in: RoundedRectangle(cornerRadius: 10))
            }.padding(.horizontal, 12).padding(.vertical, 10)
            rule
            row("Player tutorial", "Review the gestures for playback, subtitles and word lookup.") {
                NavigationLink("Show gestures") {
                    PlaybackGestures().toolbar(.visible, for: .navigationBar)
                }.buttonStyle(SettingsOutline())
            }
        }
    }

    private var source: some View {
        SettingsCard("Subtitle sources") {
            VStack(alignment: .leading, spacing: 10) {
                caption("Shows and files", "Enter the server address for subtitle searches. You can enter an access token in the player.")
                TextField("HTTPS address", text: $address)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .keyboardType(.URL).padding(12)
                    .background(palette.paper, in: RoundedRectangle(cornerRadius: 10))
            }.padding(.horizontal, 12).padding(.vertical, 10)
        }
    }

    private var languages: some View {
        SettingsCard("Languages") {
            language("Studying", $studying)
            rule
            language("Peek language", $peek, peek: true)
        }
    }

    private func language(_ title: String, _ code: Binding<String>, peek: Bool = false) -> some View {
        let languages = SubtitleFiles.shared.LANGUAGES
        let label = languages.first { $0.code == code.wrappedValue }?.name ?? "Off"
        return row(title, peek ? "Hold the line to see subtitles in this language." : nil) {
            Menu {
                Picker(title, selection: code) {
                    if peek { Text("Off").tag("") }
                    ForEach(languages, id: \.code) { language in Text(language.name).tag(language.code) }
                }
            } label: { choiceLabel(label) }
        }
    }

    private var lookup: some View {
        SettingsCard("Word lookup") {
            lookupMode("Study panel", $simple, "Swipe up in the panel for the dictionary or down from the top for simple lookup.")
            rule
            lookupMode("Fullscreen popup", $popup)
        }
    }

    private func lookupMode(_ title: String, _ mode: Binding<Bool>, _ detail: String? = nil) -> some View {
        row(title, detail) {
            Menu {
                Picker(title, selection: mode) {
                    Text("Simple lookup").tag(true)
                    Text("Full dictionary").tag(false)
                }
            } label: { choiceLabel(mode.wrappedValue ? "Simple lookup" : "Full dictionary") }
        }
    }

    @ViewBuilder private var dictionaries: some View {
        SettingsCard("Dictionaries") {
            if !busy && !records.contains(where: { $0.enabled && $0.terms > 0 }) {
                Text("Enable or install a dictionary with word entries to look up subtitles.")
                    .font(.caption).padding(16)
            }
            ForEach(Array(records.enumerated()), id: \.element.id) { index, record in
                if index > 0 { rule }
                dictionary(record, index: index)
            }
            rule
            VStack(alignment: .leading, spacing: 10) {
                Text("Import Yomitan or Rikaitan dictionaries, frequency lists and pitch accent data. Dictionaries higher in the list appear first in results.")
                    .font(.caption2).foregroundStyle(palette.muted)
                if busy {
                    ProgressView("Updating dictionaries…")
                } else {
                    if !records.contains(where: { $0.bundled }) {
                        Button("Restore bundled JMdict") { update { try await store.restoreBundled() } }
                    }
                    Button("Import dictionary (.zip)") { choose(.zip) }
                        .buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
                }
            }.padding(16).frame(maxWidth: .infinity, alignment: .leading)
        }
        .disabled(busy)
        if !downloads.isEmpty {
            SettingsCard("More dictionaries") {
                ForEach(downloads, id: \.name) { item in
                    if item.name != downloads.first?.name { rule }
                    let info = DictionaryCatalog.shared.ENTRIES.first { $0.name == item.name }
                    row(item.name, [info?.description_, "\(item.megabytes) MB"].compactMap { $0 }.joined(separator: "\n")) {
                        Button("Download") {
                            update {
                                let (file, response) = try await URLSession.shared.download(from: item.url)
                                defer { try? FileManager.default.removeItem(at: file) }
                                guard (response as? HTTPURLResponse)?.statusCode == 200 else { throw StudyError.dictionary }
                                try await store.install(file)
                            }
                        }
                        .accessibilityLabel("Download \(item.name)")
                    }
                }
            }.disabled(busy)
        }
    }

    private func dictionary(_ record: DictionaryRecord, index: Int) -> some View {
        HStack(spacing: 10) {
            VStack(spacing: 3) {
                Button {
                    update { try await store.moveUp(record) }
                } label: { Image(systemName: "arrow.up") }
                .disabled(index == 0)
                .accessibilityLabel("Move \(record.title) up")
                Button {
                    guard records.indices.contains(index + 1) else { return }
                    let next = records[index + 1]
                    update { try await store.moveUp(next) }
                } label: { Image(systemName: "arrow.down") }
                .disabled(index == records.count - 1)
                .accessibilityLabel("Move \(record.title) down")
            }.buttonStyle(SettingsArrow())
            caption(record.title, record.terms > 0 ? "\(record.terms.formatted()) terms" : nil)
                .frame(maxWidth: .infinity, alignment: .leading)
            Toggle(record.title, isOn: Binding(get: { record.enabled }, set: { _ in
                update { try await store.toggle(record) }
            })).labelsHidden()
            Button("Remove") { removing = record }.font(.footnote.weight(.medium))
                .accessibilityLabel("Remove \(record.title)")
        }.padding(.horizontal, 16).padding(.vertical, 10)
    }

    private var highlighting: some View {
        SettingsCard("Word highlighting") {
            toggle("Highlight less common words", "Use an enabled frequency list to colour words and rank them for lookup.", $colour)
            rule
            VStack(alignment: .leading, spacing: 10) {
                caption("Words you know", "Choose a UTF-8 file with one word per line or a tab-separated Anki export with the word in the first column.")
                Button("Import known words") { choose(.plainText) }
                    .buttonStyle(SettingsOutline()).disabled(busy)
            }.padding(.horizontal, 12).padding(.vertical, 10)
        }
    }

    private var cards: some View {
        SettingsCard("Anki") {
            toggle("Make Anki cards", "Choose an existing deck and note type in AnkiMobile.", $anki)
            if anki {
                rule
                HStack {
                    Text("Deck").fontWeight(.medium)
                    TextField("Deck name", text: $deck)
                        .multilineTextAlignment(.trailing)
                        .textInputAutocapitalization(.never).autocorrectionDisabled()
                }.padding(16)
                rule
                row("Note type", model == "Mizune" ? "Create a card on a computer and sync Anki first." : nil) {
                    Menu {
                        Picker("Note type", selection: $model) {
                            Text("Basic").tag("Basic")
                            Text("Mizune").tag("Mizune")
                        }
                    } label: { choiceLabel(model) }
                }
                if model == "Mizune" {
                    rule
                    toggle("Include media", "Add a still and, for local videos, audio from the line.", $attachments)
                }
            }
        }
    }

    private var about: some View {
        HStack {
            caption("Mizune", Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString")
                .map { "Version \($0)" })
            Spacer()
            NavigationLink("Third-party software") {
                ScrollView {
                    Text(Bundle.main.url(forResource: "THIRD-PARTY", withExtension: "md")
                        .flatMap { try? String(contentsOf: $0, encoding: .utf8) } ?? "").padding()
                }
                .background(palette.paper)
                .navigationTitle("Third-party software").navigationBarTitleDisplayMode(.inline)
                .toolbar(.visible, for: .navigationBar)
            }.foregroundStyle(palette.accent)
        }.padding(.horizontal, 4)
    }

    private func choose(_ kind: UTType) {
        fileKind = kind
        importing = true
    }

    private func update(_ operation: @escaping () async throws -> Void) {
        busy = true
        Task {
            defer { busy = false }
            do {
                try await operation()
                let installed = try await store.dictionaries()
                records = installed
                downloads = try await store.catalogue().filter { item in
                    guard let info = DictionaryCatalog.shared.ENTRIES.first(where: { $0.name == item.name }) else { return true }
                    return !installed.contains { $0.title.hasPrefix(info.titlePrefix) }
                }
            } catch { self.error = error.localizedDescription }
        }
    }

    private var rule: some View { Divider().padding(.horizontal, 12) }

    private func caption(_ title: String, _ detail: String?) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).font(.footnote.weight(.medium))
            if let detail { Text(detail).font(.caption2).foregroundStyle(palette.muted) }
        }.fixedSize(horizontal: false, vertical: true)
    }

    private func toggle(_ title: String, _ detail: String, _ value: Binding<Bool>) -> some View {
        Toggle(isOn: value) { caption(title, detail) }
            .padding(.horizontal, 12).padding(.vertical, 10)
    }

    private func row<Control: View>(_ title: String, _ detail: String?,
                                    @ViewBuilder controls: () -> Control) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) {
                caption(title, detail).frame(minWidth: 100, idealWidth: 120, maxWidth: .infinity, alignment: .leading)
                controls().fixedSize(horizontal: true, vertical: false)
            }
            VStack(alignment: .leading, spacing: 10) {
                caption(title, detail)
                HStack(spacing: 8) { controls() }
            }.frame(maxWidth: .infinity, alignment: .leading)
        }.padding(.horizontal, 12).padding(.vertical, 10)
    }

    private func choiceLabel(_ value: String) -> some View {
        HStack(spacing: 7) {
            Text(value).font(.footnote.weight(.medium))
            Image(systemName: "arrowtriangle.down.fill").font(.system(size: 7))
        }.modifier(SettingsPill())
    }
}

private struct SettingsCard<Content: View>: View {
    @Environment(\.palette) private var palette
    let title: String
    let content: Content

    init(_ title: String, @ViewBuilder content: () -> Content) {
        self.title = title
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title.uppercased()).font(.caption2.weight(.medium)).tracking(1.2)
                .foregroundStyle(palette.muted).padding(.leading, 4)
                .accessibilityAddTraits(.isHeader)
            VStack(spacing: 0) { content }
                .frame(maxWidth: .infinity).padding(.vertical, 4)
                .background(palette.raised).clipShape(RoundedRectangle(cornerRadius: 16))
        }
    }
}

private struct SettingsPill: ViewModifier {
    @Environment(\.palette) private var palette
    func body(content: Content) -> some View {
        content.font(.caption.weight(.medium)).foregroundStyle(palette.muted)
            .padding(.horizontal, 17).frame(minHeight: 34)
            .overlay { Capsule().strokeBorder(palette.muted.opacity(0.28)) }
            .contentShape(Capsule())
    }
}

private struct SettingsOutline: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.modifier(SettingsPill()).opacity(configuration.isPressed ? 0.6 : 1)
    }
}

private struct SettingsArrow: ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    @Environment(\.palette) private var palette
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(.caption).foregroundStyle(palette.ink)
            .frame(width: 32, height: 26)
            .background(palette.paper, in: RoundedRectangle(cornerRadius: 6))
            .opacity(enabled && !configuration.isPressed ? 1 : 0.4)
    }
}
