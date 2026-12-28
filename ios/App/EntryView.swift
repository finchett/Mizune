import SwiftUI

struct EntryView: View {
    @ObservedObject var player: Playback
    let expanded: Bool
    @AppStorage("deck") private var deck = "Default"
    @AppStorage("model") private var model = "Basic"
    @AppStorage("attachments") private var attachments = false
    @AppStorage("ankiEnabled") private var anki = true
    @AppStorage("colour") private var colour = true
    @State private var saving = false
    @Environment(\.openURL) private var openURL
    @Environment(\.palette) private var palette
    @State private var error: String?

    var body: some View {
        Group {
            if let value = player.result, let word = value.word {
                if expanded {
                    LazyVStack(alignment: .leading, spacing: 0) {
                        ForEach(value.entries.indices, id: \.self) { index in
                            if index > 0 { Divider() }
                            definition(value.entries[index], value)
                        }
                    }
                } else {
                    VStack(spacing: 5) {
                        marks(value, word: word)
                        if let reading = value.reading, !reading.isEmpty, reading != word {
                            Text(reading).font(.subheadline).foregroundStyle(palette.muted)
                        }
                        Text(word).font(.title2)
                        if let meaning = value.meaning { Text(meaning).font(.body).padding(.top, 3) }
                        if anki { save(value).padding(.top, 9) }
                    }
                    .multilineTextAlignment(.center)
                    .padding(16)
                }
            } else if player.result != nil {
                Text("No dictionary entry matches this selection.").foregroundStyle(palette.muted).padding()
            }
        }
        .frame(maxWidth: .infinity)
        .foregroundStyle(palette.ink)
        .problem($error)
    }

    private func knownAction(_ word: String) -> some View {
        let known = player.known.contains(word)
        return Button(known ? "Mark as learning" : "Mark as known",
                      systemImage: known ? "circle" : "checkmark.circle") { player.mark(word) }
    }

    private func marks(_ value: Lookup, word: String) -> some View {
        let icons = ["Common": "star.fill", "Kana": "textformat", "Polite": "person.crop.circle",
                     "Casual": "bubble.left", "Rude": "exclamationmark.triangle", "Old": "clock",
                     "Dialect": "map"]
        let known = player.known.contains(word)
        return Menu {
            ForEach(value.marks.indices, id: \.self) { i in Text(value.marks[i].hint) }
            if let rank = value.rank { Text("Frequency rank \(rank.formatted(.number.precision(.fractionLength(0))))") }
            ForEach(value.reasons.indices, id: \.self) { i in Text(value.reasons[i]) }
            knownAction(word)
        } label: {
            HStack(spacing: 10) {
                ForEach(value.marks.indices, id: \.self) { i in
                    let mark = value.marks[i]
                    if mark.kind != "Common" || value.rank == nil || !colour {
                        Image(systemName: icons[mark.kind] ?? "info.circle").accessibilityLabel(mark.hint)
                    }
                }
                if let rank = value.rank, colour { Text("#\(rank.formatted(.number.precision(.fractionLength(0))))").font(.caption.monospacedDigit()) }
                if known { Image(systemName: "checkmark.circle.fill") }
                if !known && value.marks.isEmpty && (!colour || value.rank == nil) { Image(systemName: "info.circle") }
            }.font(.footnote).frame(minWidth: 44, minHeight: 32).foregroundStyle(palette.muted)
        }.accessibilityLabel("Word details")
    }

    private func save(_ value: Lookup, entry: Lookup.Entry? = nil) -> some View {
        let line = player.resultLine
        return Button {
            guard let line, line == player.line else { error = StudyError.changedLine.localizedDescription; return }
            player.pause(true)
            saving = true
            Task {
                defer { saving = false }
                do {
                    let media = attachments && model == "Mizune" ? try await player.attachments(for: line) : [:]
                    guard let url = value.noteURL(deck: deck, model: model, media: media, entry: entry) else { return }
                    openURL(url) { success in
                        if !success {
                            CardTransfer.shared.stop()
                            error = "Install AnkiMobile to save cards from Mizune."
                        }
                    }
                } catch { self.error = error.localizedDescription }
            }
        } label: {
            if entry == nil {
                Label("Save", systemImage: "plus").font(.subheadline.weight(.medium))
                    .padding(.horizontal, 16).frame(height: 40)
                    .background(palette.raised, in: RoundedRectangle(cornerRadius: 12))
            } else {
                Image(systemName: "plus").font(.title3).foregroundStyle(palette.accent)
                    .frame(width: 44, height: 44).accessibilityLabel("Save " + (entry?.word ?? ""))
            }
        }.buttonStyle(.plain).disabled(saving)
    }

    private func tag(_ text: String) -> some View {
        Text(text).font(.caption2.weight(.medium)).foregroundStyle(palette.accent)
            .padding(.horizontal, 5).padding(.vertical, 2)
            .background(palette.accent.opacity(0.13), in: RoundedRectangle(cornerRadius: 5))
    }

    private func tags(_ labels: [String]) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 4) {
                ForEach(labels.indices, id: \.self) { i in tag(labels[i]) }
            }.fixedSize()
            tag(labels.joined(separator: " · "))
        }
    }

    private func definition(_ entry: Lookup.Entry, _ value: Lookup) -> some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    if entry.reading != entry.word && !entry.reading.isEmpty {
                        Text(entry.reading).font(.subheadline).foregroundStyle(palette.muted)
                    }
                    Text(entry.word).font(.title2)
                }
                Spacer()
                Menu { knownAction(entry.word) } label: {
                    Image(systemName: player.known.contains(entry.word) ? "checkmark.circle.fill" : "ellipsis.circle")
                        .frame(width: 44, height: 44).accessibilityLabel("Word actions")
                }
                if anki { save(value, entry: entry) }
            }
            if !entry.reasons.isEmpty { Text(entry.reasons.joined(separator: " → ")).font(.footnote).foregroundStyle(palette.muted) }
            if !entry.pitch.isEmpty { tag("Pitch " + entry.pitch.map(String.init).joined(separator: ", ")) }
            ForEach(entry.frequencies.indices, id: \.self) { i in tag(entry.frequencies[i]) }
            ForEach(entry.definitions.indices, id: \.self) { i in
                let sense = entry.definitions[i]
                if i == 0 || entry.definitions[i - 1].source != sense.source {
                    tags([sense.source] + sense.wordTags.components(separatedBy: " · ").filter { !$0.isEmpty })
                }
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                    if let number = sense.number {
                        Text(String(number)).foregroundStyle(palette.accent).font(.footnote.monospacedDigit())
                    }
                    VStack(alignment: .leading, spacing: 3) {
                        if !sense.forms {
                            let labels = sense.tags.split(separator: " ").filter { Int($0) == nil }.map(String.init)
                            if !labels.isEmpty { tags(labels) }
                        }
                        ForEach(sense.glosses.indices, id: \.self) { j in
                            Text((sense.forms ? "" : "• ") + sense.glosses[j])
                                .font(sense.forms ? .footnote : .subheadline)
                                .foregroundStyle(sense.forms ? palette.muted : palette.ink)
                        }
                    }.textSelection(.enabled)
                }
            }
        }.padding(14)
    }
}
