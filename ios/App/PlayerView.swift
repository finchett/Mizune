import SwiftUI
import UIKit
import UniformTypeIdentifiers
import AVFoundation

private final class VideoSurface: UIView {
    override class var layerClass: AnyClass { CAMetalLayer.self }
    var ready: ((CAMetalLayer) -> Void)?
    override func layoutSubviews() {
        super.layoutSubviews()
        guard let surface = layer as? CAMetalLayer, let screen = window?.screen,
              bounds.width > 1, bounds.height > 1 else { return }
        surface.contentsScale = screen.scale
        surface.drawableSize = CGSize(width: bounds.width * screen.scale, height: bounds.height * screen.scale)
        ready?(surface)
        ready = nil
    }
}

private struct Picture: UIViewRepresentable {
    let player: Playback
    func makeUIView(context: Context) -> VideoSurface {
        let view = VideoSurface()
        view.backgroundColor = .black
        view.ready = { [weak player] layer in
            DispatchQueue.main.async { player?.start(layer: layer) }
        }
        return view
    }
    func updateUIView(_ uiView: VideoSurface, context: Context) {}
}

/// TextKit reports UTF-16 positions even for a line split over multiple rows.
private struct JapaneseLine: UIViewRepresentable {
    let text: String
    let size: Double
    let overlay: Bool
    let result: Lookup?
    let known: Set<String>
    let colour: Bool
    let ink: Color
    let highlight: Color
    let showSelection: Bool
    let blank: () -> Void
    let action: (Int, Int) -> Void
    @Binding var peeking: Bool

    func makeUIView(context: Context) -> UITextView {
        let view = UITextView(usingTextLayoutManager: false)
        view.isUserInteractionEnabled = true
        view.isEditable = false
        view.textAlignment = .center
        view.isSelectable = false
        view.isScrollEnabled = false
        view.backgroundColor = .clear
        view.textContainerInset = .zero
        view.textContainer.lineFragmentPadding = 0
        let target = context.coordinator
        view.addGestureRecognizer(UITapGestureRecognizer(target: target, action: #selector(Coordinator.tap)))
        view.addGestureRecognizer(UILongPressGestureRecognizer(target: target, action: #selector(Coordinator.hold)))
        view.addGestureRecognizer(UIPanGestureRecognizer(target: target, action: #selector(Coordinator.drag)))
        view.isAccessibilityElement = true
        return view
    }

    func sizeThatFits(_ proposal: ProposedViewSize, uiView: UITextView, context: Context) -> CGSize? {
        guard var width = proposal.width else { return nil }
        if overlay {
            let bounds = uiView.attributedText.boundingRect(
                with: CGSize(width: width, height: .greatestFiniteMagnitude),
                options: [.usesLineFragmentOrigin, .usesFontLeading], context: nil)
            width = min(width, ceil(bounds.width))
        }
        let height = uiView.sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude)).height
        return CGSize(width: width, height: height)
    }

    func updateUIView(_ view: UITextView, context: Context) {
        context.coordinator.parent = self
        let paragraph = NSMutableParagraphStyle()
        paragraph.alignment = .center
        paragraph.lineHeightMultiple = 1.1
        let value = NSMutableAttributedString(string: text, attributes: [.font: UIFont.systemFont(ofSize: size),
            .foregroundColor: UIColor(ink), .paragraphStyle: paragraph])
        for part in result?.words ?? [] where part.study && NSMaxRange(part.range) <= value.length {
            var ink = UIColor(self.ink)
            if known.contains(part.word) { ink = ink.withAlphaComponent(0.6) }
            else if colour, let rank = part.rank, rank > 10000 { ink = rank > 30000 ? .systemPurple : .systemTeal }
            value.addAttribute(.foregroundColor, value: ink, range: part.range)
        }
        if let span = context.coordinator.selection, NSMaxRange(span) <= value.length {
            value.addAttribute(.backgroundColor, value: UIColor(highlight).withAlphaComponent(0.25), range: span)
        } else if showSelection, let result, result.length > 0, result.offset + result.length <= value.length {
            value.addAttribute(.backgroundColor, value: UIColor(highlight).withAlphaComponent(0.18),
                               range: NSRange(location: result.offset, length: result.length))
        }
        if !value.isEqual(to: view.attributedText) { view.attributedText = value }
        view.accessibilityLabel = text
    }

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    final class Coordinator: NSObject {
        var parent: JapaneseLine
        private var start: (text: String, range: NSRange)?
        private var end: NSRange?
        var selection: NSRange? {
            guard let start, start.text == parent.text, let end else { return nil }
            return NSUnionRange(start.range, end)
        }
        init(_ parent: JapaneseLine) { self.parent = parent }
        private func position(_ gesture: UIGestureRecognizer) -> NSRange? {
            guard let view = gesture.view as? UITextView else { return nil }
            var point = gesture.location(in: view)
            if let pan = gesture as? UIPanGestureRecognizer, pan.state == .began {
                let delta = pan.translation(in: view)
                point.x -= delta.x
                point.y -= delta.y
            }
            view.layoutManager.ensureLayout(for: view.textContainer)
            let glyph = view.layoutManager.glyphIndex(for: point, in: view.textContainer)
            guard glyph < view.layoutManager.numberOfGlyphs,
                  view.layoutManager.lineFragmentUsedRect(forGlyphAt: glyph, effectiveRange: nil).contains(point) else { return nil }
            let offset = view.layoutManager.characterIndex(for: point, in: view.textContainer,
                                                            fractionOfDistanceBetweenInsertionPoints: nil)
            let string = parent.text as NSString
            return offset < string.length ? string.rangeOfComposedCharacterSequence(at: offset) : nil
        }
        @objc func tap(_ recognizer: UITapGestureRecognizer) {
            guard let pos = position(recognizer) else { parent.blank(); return }
            let word = parent.result?.words.first { NSLocationInRange(pos.location, $0.range) }
            parent.action(word?.offset ?? pos.location, 0)
        }
        @objc func hold(_ recognizer: UILongPressGestureRecognizer) {
            parent.peeking = recognizer.state == .began || recognizer.state == .changed
        }
        @objc func drag(_ recognizer: UIPanGestureRecognizer) {
            if recognizer.state == .began { start = position(recognizer).map { (parent.text, $0) } }
            guard let view = recognizer.view as? UITextView else { return }
            let storage = view.textStorage
            storage.removeAttribute(.backgroundColor, range: NSRange(location: 0, length: view.textStorage.length))
            if let range = position(recognizer) { end = range }
            switch recognizer.state {
            case .began, .changed:
                if let selection {
                    storage.addAttribute(.backgroundColor, value: UIColor(parent.highlight).withAlphaComponent(0.25), range: selection)
                }
            default:
                if recognizer.state == .ended, let selection { parent.action(selection.location, selection.length) }
                start = nil
                end = nil
            }
        }
    }
}

struct PlayerView: View {
    @StateObject private var player: Playback
    let next: Movie?
    let exit: (Movie?) -> Void
    @Environment(\.scenePhase) private var phase
    @Environment(\.palette) private var palette
    @AppStorage("panelHidden") private var panelHidden = false
    @AppStorage("roundedCorners") private var rounded = false
    @AppStorage("copyLines") private var copyLines = false
    @AppStorage("portraitVideo") private var portraitVideo = 0.34
    @AppStorage("sidePanel") private var sidePanel = 0.37
    @AppStorage("size") private var size = 26.0
    @AppStorage("colour") private var colour = true
    @AppStorage("simple") private var simple = true
    @AppStorage("simplePopup") private var simplePopup = true
    @State private var peek = false
    @State private var options = false
    @State private var lookupSheet = false
    @State private var notice: String?
    @State private var scrub: Double?
    @State private var lastDrag = 0.0
    @State private var resize: CGFloat?
    @State private var draggingEdge = false
    @State private var scrollTop = true
    @State private var scrollBottom = true
    @State private var beganAtEdge: Bool?
    @State private var resumeAfterLookup = false

    init(movie: Movie, next: Movie?, exit: @escaping (Movie?) -> Void) {
        _player = StateObject(wrappedValue: Playback(movie: movie))
        self.next = next
        self.exit = exit
    }

    var body: some View {
        playerLayout
        .padding(rounded ? 6 : 0)
        .ignoresSafeArea(.container, edges: .vertical)
        .background(.black)
        .statusBarHidden()
        .persistentSystemOverlays(.hidden)
        .task(id: notice) {
            if notice != nil { do { try await Task.sleep(for: .seconds(1.2)); notice = nil } catch {} }
        }
        .onChange(of: holding) { _, value in peek = value }
        .onChange(of: phase) { _, value in if value != .active { player.pause(true) } }
        .onReceive(NotificationCenter.default.publisher(for: AVAudioSession.interruptionNotification)) { _ in player.pause(true) }
        .onAppear { UIApplication.shared.isIdleTimerDisabled = true }
        .onDisappear { UIApplication.shared.isIdleTimerDisabled = false; player.close() }
        .modifier(PlayerRotation())
        .overlay {
            if options { PlayerSettings(player: player, isPresented: $options) }
        }
        .onChange(of: player.index) { _, _ in lookupSheet = false }
        .onChange(of: player.line) { _, line in
            if copyLines, let line, !line.text.isEmpty { UIPasteboard.general.string = line.text }
        }
        .problem($player.error)
    }

    private var playerLayout: some View {
        GeometryReader { geometry in
            let wide = geometry.size.width > geometry.size.height
            let axis = wide ? geometry.size.width : geometry.size.height
            let hidden = wide && panelHidden
            let fraction = resize ?? (hidden ? 1 : wide ? 1 - sidePanel : portraitVideo)
            let edge = axis * fraction
            let gap: CGFloat = rounded ? 6 : 0
            let shape = RoundedRectangle(cornerRadius: rounded ? 16 : 0)
            let layout = wide ? AnyLayout(HStackLayout(spacing: gap)) : AnyLayout(VStackLayout(spacing: gap))
            layout {
                video(wide: wide, hidden: hidden)
                    .clipShape(shape)
                    .frame(width: wide ? edge - gap / 2 : nil, height: wide ? nil : edge - gap / 2)
                if fraction < 1 {
                    studyPanel(height: wide ? geometry.size.height : axis - edge)
                        .frame(width: wide ? max(axis * 0.28, axis - edge - gap / 2) : nil)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(palette.paper)
                        .clipShape(shape)
                        .background { if !rounded { palette.paper.ignoresSafeArea(edges: [.bottom, .trailing]) } }
                }
            }
            .frame(width: geometry.size.width, height: geometry.size.height, alignment: .topLeading)
            .clipped()
            .background(alignment: .trailing) {
                if wide && !hidden && !rounded {
                    palette.paper.frame(width: 1).ignoresSafeArea(edges: .trailing)
                }
            }
            .simultaneousGesture(wide ? nil : dividerDrag(wide: false, axis: axis))
            .overlay(alignment: .topLeading) {
                if wide {
                    // Keep scroll views and video seeking out of the divider's hit area.
                    Rectangle().fill(.clear)
                        .frame(width: 44, height: max(44, geometry.size.height - 112))
                        .contentShape(Rectangle())
                        .highPriorityGesture(dividerDrag(wide: true, axis: axis))
                        .accessibilityElement()
                        .accessibilityLabel("Study panel divider")
                        .accessibilityValue(hidden ? "Hidden" : "Visible")
                        .accessibilityAction(named: hidden ? "Show study panel" : "Hide study panel") {
                            panelHidden.toggle()
                        }
                        .position(x: min(axis - 22, edge), y: geometry.size.height / 2)
                }
                if draggingEdge || hidden && !player.playing {
                    Capsule().fill(.gray)
                        .frame(width: wide ? 4 : 48, height: wide ? 48 : 4)
                        .position(x: wide ? min(axis - 20, edge) : geometry.size.width / 2,
                                  y: wide ? geometry.size.height / 2 : edge)
                        .allowsHitTesting(false)
                }
            }
            .coordinateSpace(name: "player")
            .onChange(of: wide) { _, _ in
                lookupSheet = false
                resize = nil
                draggingEdge = false
            }
            .overlay {
                if let notice {
                    Text(notice).font(.subheadline.weight(.medium)).foregroundStyle(.white).padding(12)
                        .background(.black.opacity(0.8), in: Capsule()).allowsHitTesting(false)
                }
            }
        }
    }

    private func dividerDrag(wide: Bool, axis: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 8, coordinateSpace: .named("player"))
            .onChanged { value in
                let initial = wide ? (panelHidden ? 1 : 1 - sidePanel) : portraitVideo
                let move = wide ? value.translation.width : value.translation.height
                let along = wide ? value.translation.height : value.translation.width
                let onDivider = wide || abs(value.startLocation.y - initial * axis) < 20
                guard axis > 0, draggingEdge || (onDivider && abs(move) > abs(along)) else { return }
                draggingEdge = true
                resize = min(wide ? 1 : 0.6, max(wide ? 0.5 : 0.25, initial + move / axis))
            }
            .onEnded { value in
                guard draggingEdge, axis > 0 else { return }
                let resize = wide ? (panelHidden ? 1 : 1 - sidePanel) + value.translation.width / axis
                                  : min(0.6, max(0.25, portraitVideo + value.translation.height / axis))
                withAnimation(.easeOut(duration: 0.22)) {
                    if wide {
                        panelHidden = resize > 0.86
                        if !panelHidden { sidePanel = min(0.50, max(0.28, 1 - resize)) }
                    } else { portraitVideo = resize }
                    self.resize = nil
                }
                DispatchQueue.main.async { draggingEdge = false }
            }
    }

    private func videoTap() {
        if lookupSheet {
            lookupSheet = false
            player.pause(false)
        } else { player.toggle() }
    }

    private func toggleStop() {
        player.stop.toggle()
        notice = player.stop ? "Stop at the end of each line is on." : "Stop at the end of each line is off."
    }

    private func video(wide: Bool, hidden: Bool) -> some View {
        GeometryReader { area in
            ZStack {
                // A paused Metal drawable retains its old pixels when the panel moves.
                // Keep the surface at the display aspect even before the next frame arrives.
                Picture(player: player)
                    .aspectRatio(player.videoAspect ?? 16.0 / 9.0, contentMode: player.fill ? .fill : .fit)
                    .frame(width: area.size.width, height: area.size.height)
                    .clipped()
                    .contentShape(Rectangle())
                    .onTapGesture(count: 2) { point in
                        if point.x < area.size.width * 0.15 { player.seek(player.time - 5); notice = "−5 s" }
                        else if point.x > area.size.width * 0.85 { player.seek(player.time + 5); notice = "+5 s" }
                        else { toggleStop() }
                    }
                    .onTapGesture { videoTap() }
                    .gesture(MagnifyGesture().onEnded { player.zoom($0.magnification > 1) })
                    .simultaneousGesture(videoDrag(area.size, hidden: hidden, wide: wide))
                    .simultaneousGesture(holdTranslation, including: hidden ? .all : .none)
                if !player.loaded { ProgressView().tint(.white) }
                if player.finished, let next {
                    Button { player.close(); exit(next) } label: {
                        VStack {
                            Label("Next episode", systemImage: "forward.end.fill").font(.headline)
                            Text(next.title).font(.subheadline).lineLimit(2)
                        }.padding(14).background(.black.opacity(0.7), in: RoundedRectangle(cornerRadius: 14))
                    }
                }
                if let scrub {
                    Text(clockTime(scrub)).font(.headline.monospacedDigit()).padding(10)
                        .background(.black.opacity(0.7), in: Capsule()).allowsHitTesting(false)
                }
                if player.loaded && (!player.playing || scrub != nil) && !lookupSheet {
                    transport.frame(maxHeight: .infinity, alignment: .bottom)
                        .padding(.bottom, wide ? 14 : 0)
                }
                if !player.playing && scrub == nil && !lookupSheet {
                    HStack {
                        Button { player.close(); exit(nil) } label: {
                            Label("Library", systemImage: "xmark").font(.system(size: 15))
                        }
                        Spacer()
                        if player.loaded {
                            Button { options = true } label: {
                                Label("Playback settings", systemImage: "gearshape").font(.system(size: 18))
                            }
                        }
                    }
                    .labelStyle(.iconOnly).buttonStyle(VideoControl()).padding(10)
                    .frame(maxHeight: .infinity, alignment: .top)
                }
                if hidden, let line = player.line, player.time >= line.start + player.delay,
                   player.time <= line.end + player.delay + 0.2 || !player.playing || lookupSheet || peek {
                    VStack(spacing: 10) {
                        if lookupSheet {
                            ScrollView {
                                EntryView(player: player, expanded: !simplePopup)
                            }
                            .scrollBounceBehavior(.basedOnSize)
                            .frame(maxWidth: simplePopup ? 264 : 460, maxHeight: min(360, area.size.height * 0.66))
                            .fixedSize(horizontal: false, vertical: simplePopup)
                            .background(palette.paper, in: RoundedRectangle(cornerRadius: 16))
                            .shadow(radius: 8)
                            .accessibilityAction(.escape) {
                                lookupSheet = false
                                if resumeAfterLookup { player.pause(false) }
                            }
                        }
                        subtitle(line, overlay: true).fixedSize(horizontal: false, vertical: true)
                            .padding(.horizontal, 12).padding(.vertical, 6)
                            .background(.black.opacity(0.65), in: RoundedRectangle(cornerRadius: 10))
                            .frame(maxWidth: area.size.width * 0.68)
                    }
                    .padding(.bottom, 30)
                    .frame(maxHeight: .infinity, alignment: .bottom)
                }
            }
            .foregroundStyle(.white)
            .frame(width: area.size.width, height: area.size.height)
            .background(.black)
            .clipped()
        }
    }

    private func videoDrag(_ size: CGSize, hidden: Bool, wide: Bool) -> some Gesture {
        DragGesture(minimumDistance: 12)
            .onChanged { value in
                guard !hidden, player.loaded, !draggingEdge,
                      !(wide && value.startLocation.x > size.width - 22),
                      scrub != nil || abs(value.translation.width) > abs(value.translation.height) else { return }
                let away = min(1, abs(value.translation.height) / (size.height * 0.45))
                let delta = (value.translation.width - lastDrag) / size.width * 90 * (1 + 9 * away * away)
                lastDrag = value.translation.width
                scrub = min(player.duration, max(0, (scrub ?? player.time) + delta))
            }
            .onEnded { value in
                if !draggingEdge {
                    if hidden { step(value.translation) }
                    else if let scrub { player.seek(scrub) }
                }
                scrub = nil
                lastDrag = 0
            }
    }

    private var transport: some View {
        ZStack(alignment: .bottomLeading) {
            if scrub == nil {
                Text(clockTime(player.time) + " / " + clockTime(player.duration))
                    .font(.caption.monospacedDigit().weight(.medium))
                    .padding(.horizontal, 9).padding(.vertical, 3)
                    .background(.black.opacity(0.5), in: RoundedRectangle(cornerRadius: 8))
                    .padding(.bottom, 12).allowsHitTesting(false)
            }
            GeometryReader { geo in
                let width = geo.size.width
                Capsule().fill(.white.opacity(0.28))
                    .overlay(alignment: .leading) {
                        Capsule().fill(palette.accent).frame(width: width * min(1, max(0, (scrub ?? player.time) / max(1, player.duration))))
                    }
                    .frame(height: scrub == nil ? 3 : 6).frame(height: 32, alignment: .bottom)
                    .contentShape(Rectangle())
                    .gesture(DragGesture(minimumDistance: 0)
                        .onChanged { if !draggingEdge { scrub = min(1, max(0, $0.location.x / width)) * player.duration } }
                        .onEnded { _ in if !draggingEdge, let scrub { player.seek(scrub) }; scrub = nil })
                    .accessibilityElement().accessibilityLabel("Playback position").accessibilityValue(clockTime(player.time))
                    .accessibilityAdjustableAction { d in player.seek(player.time + (d == .increment ? 5 : -5)) }
            }.frame(height: 32)
        }.padding(.horizontal, 20)
    }

    private func subtitle(_ line: Line, overlay: Bool) -> some View {
        ZStack {
            JapaneseLine(text: line.text, size: size, overlay: overlay, result: player.result, known: player.known, colour: colour,
                ink: overlay ? .white : palette.ink, highlight: overlay ? .white : palette.ink,
                showSelection: !overlay || lookupSheet, blank: { videoTap() },
                action: { offset, length in
                    player.lookup(offset: offset, length: length, overlay: overlay) { paused in
                        if overlay {
                            if !lookupSheet { resumeAfterLookup = paused }
                            lookupSheet = true
                        }
                    }
                }, peeking: $peek)
                .opacity(peek ? 0.01 : 1)
            if peek {
                Text(player.meaning.isEmpty ? "This line has no translation." : player.meaning)
                    .font(.system(size: min(22, size))).multilineTextAlignment(.center)
                    .foregroundStyle(overlay ? .white : palette.ink).allowsHitTesting(false)
            }
        }
        .animation(.easeInOut(duration: 0.12), value: peek)
        .sensoryFeedback(.selection, trigger: peek)
    }

    private func step(_ delta: CGSize) {
        if abs(delta.width) > max(55, abs(delta.height)) { player.step(delta.width < 0 ? 1 : -1) }
    }

    private var panelDrag: some Gesture {
        DragGesture(minimumDistance: 14).onChanged { _ in
            if beganAtEdge == nil { beganAtEdge = simple ? scrollBottom : scrollTop }
        }.onEnded { value in
            defer { beganAtEdge = nil }
            guard !draggingEdge else { return }
            let move = value.translation
            if abs(move.width) > abs(move.height) { step(move); return }
            let distance = move.height * (simple ? -1 : 1)
            let flick = value.predictedEndTranslation.height * (simple ? -1 : 1)
            if beganAtEdge == true && (distance > 65 || (distance > 16 && flick > 110)) {
                withAnimation(.snappy) { simple.toggle() }
            }
        }
    }

    private func studyPanel(height: CGFloat) -> some View {
        VStack(spacing: 0) {
            if let line = player.line {
                ViewThatFits(in: .vertical) {
                    subtitle(line, overlay: false).fixedSize(horizontal: false, vertical: true)
                    ScrollView { subtitle(line, overlay: false) }
                }
                .frame(maxHeight: max(44, height * 0.4))
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, 14).padding(.vertical, 9)
                Divider()
                GeometryReader { geo in
                    ScrollView {
                        EntryView(player: player, expanded: !simple)
                            .frame(minHeight: geo.size.height, alignment: simple ? .center : .top)
                            .background {
                                GeometryReader { bounds in
                                    Color.clear.preference(key: ScrollPosition.self, value: bounds.frame(in: .named("lookup")))
                                }
                            }
                    }
                    .id("\(player.index ?? -1)-\(player.result?.offset ?? 0)-\(simple)")
                    .coordinateSpace(name: "lookup")
                    .onPreferenceChange(ScrollPosition.self) {
                        scrollTop = $0.minY >= -1
                        scrollBottom = $0.maxY <= geo.size.height + 1
                    }
                    .scrollBounceBehavior(.basedOnSize)
                    .accessibilityAction(named: simple ? "Show full dictionary" : "Show simple lookup") { simple.toggle() }
                    .contentShape(Rectangle())
                    .simultaneousGesture(panelDrag)
                    .simultaneousGesture(holdTranslation)
                    .gesture(TapGesture(count: 2).onEnded { toggleStop() }
                        .exclusively(before: TapGesture().onEnded { player.toggle() }))
                }
            } else if player.study != nil {
                Color.clear.contentShape(Rectangle())
                    .overlay { Text("…").foregroundStyle(palette.muted) }
                    .onTapGesture { player.toggle() }
                    .gesture(panelDrag)
            } else if player.scanning {
                ProgressView("Reading subtitles…")
            } else {
                Text("Mizune found no readable subtitles for this video.").multilineTextAlignment(.center).padding()
                Button("Add subtitles") { options = true }
            }
        }.foregroundStyle(palette.ink)
    }

    @GestureState private var holding = false

    private var holdTranslation: some Gesture {
        LongPressGesture(minimumDuration: 0.4).sequenced(before: DragGesture(minimumDistance: 0))
            .updating($holding) { phase, state, _ in
                if case .second(true, _) = phase { state = true }
            }
    }
}

private struct ScrollPosition: PreferenceKey {
    static var defaultValue = CGRect.zero
    static func reduce(value: inout CGRect, nextValue: () -> CGRect) { value = nextValue() }
}

private struct VideoControl: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.foregroundStyle(.white)
            .frame(width: 36, height: 36)
            .background(.black.opacity(configuration.isPressed ? 0.8 : 0.5), in: Circle())
            .frame(width: 44, height: 44).contentShape(Rectangle())
    }
}
