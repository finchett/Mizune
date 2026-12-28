import SwiftUI
import UniformTypeIdentifiers

struct PlayerSettings: View {
    @ObservedObject var player: Playback
    @Binding var isPresented: Bool
    @Environment(\.palette) private var palette
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.dynamicTypeSize) private var typeSize
    @AppStorage("landscapeLock") private var landscapeLock = false
    @State private var open: SectionID?
    @State private var contentHeight: CGFloat?
    @State private var importing = false
    @State private var asStudy = true
    @State private var search = false
    @State private var scores: [String: Int] = [:]
    @State private var details: Details?

    private enum SectionID { case audio, study, translation, timing, files }
    private enum Details: String, Identifiable {
        case lines = "Lines"
        case gestures = "Playback gestures"
        var id: String { rawValue }
    }

    var body: some View {
        GeometryReader { geometry in
            let sideways = geometry.size.width > geometry.size.height
            let width = min(sideways ? 760 : 480, geometry.size.width * (sideways || typeSize.isAccessibilitySize ? 0.90 : 0.82))
            let wide = width >= 580 && !typeSize.isAccessibilitySize
            let available = max(0, geometry.size.height - 82)
            ZStack {
                Color.black.opacity(0.60).ignoresSafeArea().onTapGesture { isPresented = false }
                VStack(spacing: 0) {
                    header
                    ScrollView {
                        VStack(spacing: 0) {
                            AnkiNotice()
                            groups(wide: wide)
                        }
                        .background {
                            GeometryReader { size in
                                Color.clear.onChange(of: size.size.height, initial: true) { _, height in
                                    contentHeight = height
                                }
                            }
                        }
                    }
                    .frame(height: min(contentHeight ?? available, available))
                    .scrollBounceBehavior(.basedOnSize)
                }
                .padding(.horizontal, 12).padding(.top, 2).padding(.bottom, 12)
                .frame(width: width)
                .background(palette.paper, in: RoundedRectangle(cornerRadius: 16))
                .overlay { RoundedRectangle(cornerRadius: 16).strokeBorder(palette.muted.opacity(0.24)) }
            }
            .foregroundStyle(palette.ink)
            .tint(palette.accent)
            .buttonStyle(.plain)
        }
        .accessibilityAddTraits(.isModal)
        .accessibilityAction(.escape) { isPresented = false }
        .onAppear { player.pause(true) }
        .fileImporter(isPresented: $importing, allowedContentTypes: [.data, .zip, .plainText]) { result in
            do {
                let url = try result.get()
                Task { await player.add(url, asStudy: asStudy) }
            } catch { player.error = error.localizedDescription }
        }
        .sheet(isPresented: $search) { SubtitleSearch(player: player) }
        .sheet(item: $details) { page in more(page) }
    }

    private var header: some View {
        HStack(spacing: 0) {
            Text("Options").font(.subheadline.weight(.semibold)).accessibilityAddTraits(.isHeader)
            Spacer()
            Menu {
                Button("Replay line", systemImage: "arrow.counterclockwise") {
                    guard let index = player.index else { return }
                    player.jump(index, once: true)
                    isPresented = false
                }.disabled(player.index == nil)
                Button("Lines", systemImage: "text.alignleft") { details = .lines }.disabled(player.study == nil)
                Picker("Speed", selection: Binding(get: { player.speed }, set: player.setSpeed)) {
                    ForEach([0.5, 0.75, 0.9, 1, 1.1, 1.25, 1.5, 2], id: \.self) {
                        Text(String(format: "%g×", $0)).tag($0)
                    }
                }.pickerStyle(.menu)
                Button("Playback gestures", systemImage: "hand.tap") { details = .gestures }
            } label: {
                Image(systemName: "ellipsis").font(.footnote).frame(width: 40, height: 40)
            }.accessibilityLabel("More playback options")
            Button("Done") { isPresented = false }
                .font(.footnote.weight(.medium)).foregroundStyle(palette.accent)
                .frame(minWidth: 44, minHeight: 40)
        }
    }

    @ViewBuilder private func groups(wide: Bool) -> some View {
        if wide {
            HStack(alignment: .top, spacing: 20) {
                VStack(spacing: 0) { subtitles(wide: true) }.frame(maxWidth: .infinity)
                VStack(spacing: 0) { picture(wide: true); watching(wide: true) }.frame(maxWidth: .infinity)
            }
        } else {
            VStack(spacing: 0) {
                picture(wide: false)
                Divider().padding(.horizontal, 4).padding(.vertical, 6)
                subtitles(wide: false)
                watching(wide: false)
            }
        }
    }

    private func label(_ title: String, top: CGFloat = 4) -> some View {
        Text(title.uppercased()).font(.caption2.weight(.medium)).tracking(1.1)
            .foregroundStyle(palette.muted)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 4).padding(.top, top).padding(.bottom, 6)
            .accessibilityAddTraits(.isHeader)
    }

    @ViewBuilder private func section<Content: View>(_ id: SectionID, _ title: String, _ value: String? = nil,
                                                     wide: Bool, @ViewBuilder content: () -> Content) -> some View {
        let expanded = open == id
        Button {
            withAnimation(reduced ? nil : .easeInOut(duration: 0.2)) { open = expanded ? nil : id }
        } label: {
            HStack(spacing: 10) {
                Text(title).font(.footnote).frame(maxWidth: .infinity, alignment: .leading)
                if let value {
                    Text(value).font(.caption2).foregroundStyle(palette.muted)
                        .lineLimit(1).frame(maxWidth: .infinity, alignment: .trailing)
                }
                Image(systemName: "chevron.right").font(.caption2.weight(.semibold))
                    .foregroundStyle(palette.muted).rotationEffect(.degrees(expanded ? 90 : 0))
            }
            .padding(.horizontal, 10)
            .frame(minHeight: wide ? 36 : 40)
            .contentShape(Rectangle())
        }
        .accessibilityLabel(title)
        .accessibilityValue([value, expanded ? "Expanded" : "Collapsed"].compactMap { $0 }.joined(separator: ", "))
        if expanded { content().transition(.opacity) }
    }

    @ViewBuilder private func picture(wide: Bool) -> some View {
        label("Picture")
        HStack(spacing: 0) {
            ForEach([false, true], id: \.self) { fill in
                let selected = player.fill == fill
                Button {
                    player.zoom(fill)
                } label: {
                    Text(fill ? "Fill the area" : "Whole picture")
                        .font(.footnote.weight(.medium)).foregroundStyle(selected ? palette.ink : palette.muted)
                        .multilineTextAlignment(.center)
                        .frame(maxWidth: .infinity, minHeight: 30)
                        .background(palette.accent.opacity(selected ? 0.18 : 0), in: RoundedRectangle(cornerRadius: 6))
                        .contentShape(Rectangle())
                }
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
        }
        .padding(3).background(palette.ink.opacity(0.06), in: RoundedRectangle(cornerRadius: 9))
        if !player.audio.isEmpty {
            section(.audio, "Audio", player.audio[player.audioID], wide: wide) {
                choiceGrid(wide: wide) {
                    ForEach(player.audio.keys.sorted(), id: \.self) { id in
                        choice(player.audio[id] ?? "Track \(id)", selected: player.audioID == id) {
                            player.selectAudio(id)
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder private func watching(wide: Bool) -> some View {
        label("While watching", top: wide ? 10 : 14)
        VStack(spacing: 0) {
            Toggle("Stop at each line", isOn: $player.stop).frame(minHeight: wide ? 36 : 40)
            Divider()
            Toggle("Lock landscape", isOn: $landscapeLock).frame(minHeight: wide ? 36 : 40)
        }
        .font(.footnote).controlSize(.small).padding(.leading, 12).padding(.trailing, 8)
        .background(palette.ink.opacity(0.06), in: RoundedRectangle(cornerRadius: 12))
    }

    @ViewBuilder private func subtitles(wide: Bool) -> some View {
        label("Subtitles")
        if !player.tracks.isEmpty {
            section(.study, "Study", player.study?.languageTitle ?? "None", wide: wide) {
                tracks(study: true, wide: wide)
            }
            section(.translation, "Translation", player.translation?.languageTitle ?? "None", wide: wide) {
                tracks(study: false, wide: wide)
            }
        }
        if !player.tracks.isEmpty || player.delay != 0 {
            section(.timing, "Timing", timingSummary, wide: wide) { timing }
        }
        section(.files, "Add subtitles…", wide: wide) { files }
        if player.scanning { ProgressView("Reading subtitles…").font(.caption).padding(8) }
    }

    private func tracks(study: Bool, wide: Bool) -> some View {
        let selected = study ? player.primary : player.secondary
        return choiceGrid(wide: wide) {
            choice("None", selected: selected == -1) { player.choose(-1, asStudy: study) }
            ForEach(player.tracks.indices.filter { study || $0 != player.primary }, id: \.self) { index in
                let track = player.tracks[index]
                let detail = study ? scores[track.key].map { "\($0)% known · " + track.detail } : nil
                choice(track.name, detail: detail ?? track.detail, selected: selected == index) {
                    if selected != index { player.choose(index, asStudy: study) }
                }
                .task(id: track.key) {
                    guard study, scores[track.key] == nil else { return }
                    if let value = try? await StudyStore.shared.percentage(track), !Task.isCancelled {
                        scores[track.key] = value
                    }
                }
            }
        }.disabled(player.busy)
    }

    private func choiceGrid<Content: View>(wide: Bool, @ViewBuilder content: () -> Content) -> some View {
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: wide ? 2 : 1),
                  spacing: 8, content: content)
    }

    private func choice(_ title: String, detail: String? = nil, selected: Bool, action: @escaping () -> Void) -> some View {
        Button {
            action()
            withAnimation(reduced ? nil : .easeInOut(duration: 0.2)) { open = nil }
        } label: {
            HStack(spacing: 6) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.subheadline).lineLimit(2).foregroundStyle(selected ? palette.accent : palette.ink)
                    if let detail { Text(detail).font(.caption2).foregroundStyle(palette.muted).lineLimit(2) }
                }
                Spacer(minLength: 0)
                if selected { Image(systemName: "checkmark").font(.caption.bold()).foregroundStyle(palette.accent) }
            }
            .multilineTextAlignment(.leading)
            .padding(.horizontal, 14).padding(.vertical, 8)
            .frame(maxWidth: .infinity, minHeight: 52)
            .background(selected ? palette.accent.opacity(0.12) : palette.ink.opacity(0.06), in: RoundedRectangle(cornerRadius: 12))
            .contentShape(Rectangle())
        }
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private var files: some View {
        VStack(spacing: 0) {
            Button("Choose a file…") { asStudy = true; importing = true }
                .accessibilityLabel("Add study subtitles")
            Button("Add translation…") { asStudy = false; importing = true }
            Button("Use a source…") { search = true }
            if !player.manual.isEmpty {
                label("Added files", top: 12)
                ForEach(player.manual, id: \.key) { track in
                    Button {
                        Task { await player.removeSubtitle(track) }
                    } label: {
                        HStack {
                            Text(track.name).lineLimit(2).foregroundStyle(palette.ink)
                            Spacer()
                            Text("Remove").font(.footnote.weight(.medium))
                        }
                    }
                }
            }
        }
        .font(.footnote)
        .buttonStyle(SubtitleAction())
        .foregroundStyle(palette.accent)
        .disabled(player.busy || player.scanning)
    }

    private var delayText: String {
        String(format: "%+.1f s", player.delay)
    }

    private var timingSummary: String {
        if player.busy { return "Working…" }
        if player.delay != 0 { return delayText }
        return player.originalStudy != nil || player.original != nil ? "Lined up" : "Original"
    }

    private var timing: some View {
        VStack(spacing: 0) {
            if let track = player.study {
                timingRow(track, corrected: player.originalStudy != nil, action: "Line up",
                          available: player.movie.url.isFileURL && player.audioID != 0) { await player.sync() }
            }
            if let track = player.study ?? player.translation {
                CueStrip(before: player.study == nil ? player.original ?? track : player.originalStudy ?? track,
                         track: track, position: player.time, offset: player.delay, setOffset: player.setDelay)
                    .padding(.horizontal, 14).padding(.vertical, 4)
            }
            Text("Fine-tune").font(.caption).foregroundStyle(palette.muted)
                .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 10).padding(.top, 4)
            HStack(spacing: 0) {
                nudge("−1", by: -1)
                nudge("−0.1", by: -0.1)
                Button {
                    player.setDelay(0)
                } label: {
                    Text(player.delay == 0 ? "In sync" : delayText)
                        .frame(minWidth: 68, maxWidth: .infinity, minHeight: 48)
                        .contentShape(Rectangle())
                        .foregroundStyle(player.delay == 0 ? palette.muted : palette.accent)
                }.disabled(player.delay == 0)
                    .accessibilityLabel("Reset subtitle delay").accessibilityValue(delayText)
                nudge("+0.1", by: 0.1)
                nudge("+1", by: 1)
            }
            .font(.subheadline.weight(.medium).monospacedDigit())
            .lineLimit(1).minimumScaleFactor(0.75)
            if let track = player.translation {
                Divider().padding(.leading, 14)
                timingRow(track, corrected: player.original != nil, action: "Sync to study",
                          available: player.study != nil) { await player.align() }
            }
            if player.busy { ProgressView().padding(8) }
        }
        .disabled(player.busy)
        .background(palette.ink.opacity(0.06), in: RoundedRectangle(cornerRadius: 12))
    }

    private func timingRow(_ track: Track, corrected: Bool, action: String, available: Bool,
                           perform: @escaping () async -> Void) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(track.languageTitle).font(.subheadline).lineLimit(1)
                Text(corrected ? "Lined up" : "Original timing").font(.caption)
                    .foregroundStyle(corrected ? palette.accent : palette.muted)
            }
            Spacer()
            if corrected || available {
                Button(corrected ? "Undo" : action) { Task { await perform() } }
                    .font(.footnote.weight(.medium)).foregroundStyle(palette.accent)
                    .frame(minWidth: 64, minHeight: 44)
            }
        }
        .padding(.horizontal, 10).frame(minHeight: 52)
    }

    private func nudge(_ title: String, by amount: Double) -> some View {
        Button {
            player.setDelay(((player.delay + amount) * 10).rounded() / 10)
        } label: {
            Text(title).frame(maxWidth: .infinity, minHeight: 48).contentShape(Rectangle())
        }
    }

    private func more(_ page: Details) -> some View {
        NavigationStack {
            Group {
                if page == .lines, let track = player.study {
                    ScrollViewReader { proxy in
                        List(track.cues.indices, id: \.self) { index in
                            Button(track.cues[index].text) {
                                player.jump(index)
                                details = nil
                                isPresented = false
                            }
                            .foregroundStyle(index == player.index ? palette.accent : palette.ink)
                            .listRowBackground(palette.paper)
                        }
                        .listStyle(.plain)
                        .onAppear { if let index = player.index { proxy.scrollTo(index, anchor: .center) } }
                    }
                } else {
                    PlaybackGestures()
                }
            }
            .foregroundStyle(palette.ink).background(palette.paper)
            .navigationTitle(page.rawValue)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { Button("Done") { details = nil } }
        }
    }
}

struct PlaybackGestures: View {
    @Environment(\.palette) private var palette

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 22) {
                hint("Tap any word", "Tap a word in the subtitle to see its meaning. Drag across several characters to look up the selection.")
                hint("Swipe up for the dictionary", "Swipe up on the meaning to open the full dictionary. Scroll to the top and swipe down to return to the short meaning.")
                hint("Swipe through the lines", "Swipe left on the panel for the next line or right for the previous line. Double-tap the panel to turn ‘Stop at each line’ on or off.")
                hint("Hold to peek", "Hold the subtitle or the panel to see the translation. Lift your finger to return to the study language.")
                hint("Control the video", "Tap the video to pause or resume. Double-tap either edge to skip five seconds. Pinch to fit or fill the picture. Drag sideways to seek when the panel is open or to move between lines when the panel is hidden.")
                hint("Resize the panel", "Drag the divider to resize the video. In landscape, drag the divider off the right edge to hide the panel. Drag back from the edge to show it again.")
            }
            .padding(20).frame(maxWidth: 560)
        }
        .frame(maxWidth: .infinity)
        .background(palette.paper)
        .navigationTitle("Playback gestures")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func hint(_ title: String, _ explanation: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.headline).foregroundStyle(palette.ink).accessibilityAddTraits(.isHeader)
            Text(explanation).font(.subheadline).foregroundStyle(palette.muted).lineSpacing(2)
        }
    }
}

struct AnkiNotice: View {
    @AppStorage("ankiEnabled") private var enabled = true
    @Environment(\.scenePhase) private var phase
    @Environment(\.colorScheme) private var scheme
    @State private var available = true

    var body: some View {
        VStack(spacing: 0) {
            if enabled && !available {
                let colour = scheme == .dark ? Color(red: 1, green: 0.76, blue: 0.44)
                    : Color(red: 0.56, green: 0.30, blue: 0.02)
                Link(destination: URL(string: "https://apps.apple.com/app/id373493387")!) {
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 6) {
                            Text("AnkiMobile isn’t installed").fixedSize()
                            Spacer(minLength: 4)
                            Text("Get AnkiMobile ↗").fontWeight(.semibold).fixedSize()
                        }
                        VStack(alignment: .leading, spacing: 4) {
                            Text("AnkiMobile isn’t installed")
                            Text("Get AnkiMobile ↗").fontWeight(.semibold)
                        }.frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .font(.caption).foregroundStyle(colour)
                    .padding(.horizontal, 10).padding(.vertical, 6).frame(minHeight: 34)
                    .background(Color.orange.opacity(0.10), in: RoundedRectangle(cornerRadius: 9))
                }
                .buttonStyle(.plain)
            }
        }
        .onChange(of: phase, initial: true) { _, _ in refresh() }
        .onChange(of: enabled) { _, _ in refresh() }
    }

    private func refresh() {
        available = !enabled || UIApplication.shared.canOpenURL(URL(string: "anki://x-callback-url/addnote")!)
    }
}

private struct SubtitleAction: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .padding(.horizontal, 14)
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
            .contentShape(Rectangle())
            .opacity(configuration.isPressed ? 0.6 : 1)
    }
}

private extension Track {
    var languageTitle: String {
        language.flatMap { Locale(identifier: "en").localizedString(forLanguageCode: $0) } ?? name
    }

    var detail: String {
        let count = cues.count == 1 ? "1 line" : "\(cues.count) lines"
        return name.localizedCaseInsensitiveContains(languageTitle) ? count : "\(languageTitle) · \(count)"
    }
}

/// A 24-second window around the paused frame. The upper strokes stay at the original
/// timestamps. Drag the lower strokes to move both subtitle tracks in tenths of a second.
private struct CueStrip: View {
    let before: Track
    let track: Track
    let position: Double
    let offset: Double
    let setOffset: (Double) -> Void
    @GestureState private var drag: CGFloat = 0
    @Environment(\.palette) private var palette

    var body: some View {
        GeometryReader { geo in
            Canvas { context, size in
                let scale = size.width / 24
                let centre = size.width / 2
                func intervals(_ track: Track, shift: CGFloat, y: CGFloat) -> Path {
                    var path = Path()
                    for cue in track.cues {
                        let left = centre + (cue.start - position) * scale + shift
                        let right = centre + (cue.end - position) * scale + shift
                        if right < 0 { continue }
                        if left > size.width { break }
                        path.move(to: CGPoint(x: max(0, left), y: y))
                        path.addLine(to: CGPoint(x: min(size.width, right), y: y))
                    }
                    return path
                }
                context.stroke(intervals(before, shift: 0, y: size.height * 0.12),
                               with: .color(palette.muted.opacity(0.7)), style: StrokeStyle(lineWidth: 2, dash: [4, 3]))
                context.stroke(intervals(track, shift: offset * scale + drag, y: size.height * 0.88),
                               with: .color(palette.accent), style: StrokeStyle(lineWidth: 3, lineCap: .round))
                var cursor = Path()
                cursor.move(to: CGPoint(x: centre, y: 0))
                cursor.addLine(to: CGPoint(x: centre, y: size.height))
                context.stroke(cursor, with: .color(palette.ink.opacity(0.55)), lineWidth: 1)
            }
            .contentShape(Rectangle())
            .gesture(DragGesture().updating($drag) { value, state, _ in state = value.translation.width }
                .onEnded { value in
                    let delta = value.translation.width / max(1, geo.size.width) * 24
                    setOffset(((offset + delta) * 10).rounded() / 10)
                })
            .accessibilityElement().accessibilityLabel("Subtitle delay")
            .accessibilityValue(String(format: "%+.1f s", offset))
            .accessibilityAdjustableAction { direction in
                setOffset(((offset * 10).rounded() + (direction == .increment ? 1 : -1)) / 10)
            }
        }.frame(height: 44)
    }
}

/// Restrict orientations only while the full-screen player is present.
@MainActor final class PlaybackOrientations: NSObject, UIApplicationDelegate {
    static var mask: UIInterfaceOrientationMask = .all
    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        Self.mask
    }
}

struct PlayerRotation: ViewModifier {
    @AppStorage("landscapeLock") private var locked = false
    @State private var error: String?

    func body(content: Content) -> some View {
        content
            .onChange(of: locked, initial: true) { _, value in apply(value) }
            .onDisappear { apply(false) }
            .problem($error)
    }

    private func apply(_ landscape: Bool) {
        let target: UIInterfaceOrientationMask = landscape ? .landscape : .all
        guard target != PlaybackOrientations.mask else { return }
        PlaybackOrientations.mask = target
        guard let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene })
            .first(where: { $0.activationState == .foregroundActive }) else { return }
        var controller = scene.keyWindow?.rootViewController
        while let active = controller {
            active.setNeedsUpdateOfSupportedInterfaceOrientations()
            controller = active.presentedViewController
        }
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: target)) { _ in
            if landscape && PlaybackOrientations.mask == .landscape {
                locked = false
                error = "Mizune could not lock the player in landscape."
            }
        }
    }
}
