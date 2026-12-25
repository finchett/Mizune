import SwiftUI
import MizuneCore
import UniformTypeIdentifiers

@main struct MizuneApp: App {
    @UIApplicationDelegateAdaptor(PlaybackOrientations.self) private var orientations
    @StateObject private var servers = ServerAccounts()
    @StateObject private var library = Library()
    @AppStorage("appearance") private var appearance = "System"
    @AppStorage("theme") private var theme = "Jade"

    var body: some Scene {
        WindowGroup {
            Home()
                .environmentObject(library)
                .environmentObject(servers)
                .environment(\.palette, Palette(theme))
                .tint(Palette(theme).accent)
                .preferredColorScheme(theme == "OLED Black" ? .dark : appearance == "System" ? nil : appearance == "Dark" ? .dark : .light)
                .onOpenURL { url in
                    if url.scheme == "mizune", url.host == "added" { CardTransfer.shared.stop() }
                    if url.isFileURL { library.open(url) }
                }
        }
    }
}

struct Home: View {
    @EnvironmentObject private var library: Library
    @EnvironmentObject private var servers: ServerAccounts
    @State private var addingServer = false
    @State private var showImporter = false
    @State private var folder = true
    @State private var preparing = true
    @State private var settings = false
    @State private var path: [String] = []
    @AppStorage("tidyNames") private var tidy = true
    @Environment(\.palette) private var palette
    @State private var queued: Movie?

    @ViewBuilder private var emptyActions: some View {
        Button("Choose folder") { folder = true; showImporter = true }
            .buttonStyle(.borderedProminent).buttonBorderShape(.capsule)
        Button("Add a server…") { addingServer = true }
            .padding(.horizontal, 14).frame(minHeight: 38)
            .overlay(Capsule().stroke(palette.muted.opacity(0.5)))
    }

    var body: some View {
        NavigationStack(path: $path) {
            LibraryGrid(folder: "", path: $path)
                .navigationDestination(for: String.self) { folder in
                    LibraryGrid(folder: folder, path: $path)
                }
                .overlay {
                    if library.series.isEmpty && servers.accounts.isEmpty && !library.loading {
                        VStack(spacing: 10) {
                            Text("Your library").font(.title)
                            Text("Choose the folder that holds your shows or add a Plex or Jellyfin server.")
                                .foregroundStyle(palette.muted).multilineTextAlignment(.center)
                            ViewThatFits {
                                HStack(spacing: 8) { emptyActions }
                                VStack(spacing: 8) { emptyActions }
                            }.padding(.top, 6)
                        }
                        .padding(24).frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(palette.paper)
                    }
                }
                .toolbar {
                    ToolbarItem(placement: .topBarLeading) { HStack { ServerIcons() } }
                    ToolbarItemGroup(placement: .topBarTrailing) {
                        Menu {
                            Button("Open video", systemImage: "play.rectangle") { folder = false; showImporter = true }
                            Button("Choose folder", systemImage: "folder") { folder = true; showImporter = true }
                            Button("Add a server…", systemImage: "externaldrive") { addingServer = true }
                        } label: { Label("Open", systemImage: "plus").foregroundStyle(palette.ink) }
                        Button { settings = true } label: {
                            Label("Settings", systemImage: "gearshape")
                                .foregroundStyle(palette.ink).frame(width: 40, height: 40)
                                .background(palette.raised, in: Circle())
                        }
                    }
                }
        }
        .overlay(alignment: .bottom) {
            if preparing || library.loading {
                HStack(spacing: 10) {
                    ProgressView().controlSize(.small)
                    Text(preparing ? "Installing the Japanese dictionary…" : "Reading the video folder…")
                        .font(.subheadline)
                }
                .padding(.horizontal, 16).padding(.vertical, 10)
                .background(palette.raised, in: Capsule()).padding(.bottom, 12)
            }
        }
        .fullScreenCover(isPresented: $addingServer) { ServerAddView() }
        .fileImporter(isPresented: $showImporter, allowedContentTypes: folder ? [.folder] : [.movie, .data]) { result in
            do { library.open(try result.get()) } catch { library.error = error.localizedDescription }
        }
        .fullScreenCover(isPresented: $settings) { SettingsView() }
        .fullScreenCover(item: $library.current, onDismiss: {
            if let queued { library.current = queued; self.queued = nil }
        }) { movie in
            PlayerView(movie: movie, next: library.next(after: movie)) { next in
                queued = next
                library.current = nil
            }
        }
        .task(id: tidy) {
            library.titles = { [tidy] names in tidy ? Titles.shared.episodes(names: names) : names }
            library.restore()
        }
        .task {
            defer { preparing = false }
            do { try await StudyStore.shared.prepare() } catch { library.error = error.localizedDescription }
        }
        .problem($library.error)
    }

}

extension View {
    func problem(_ message: Binding<String?>) -> some View {
        alert("Mizune", isPresented: Binding(get: { message.wrappedValue != nil },
              set: { if !$0 { message.wrappedValue = nil } })) {
            Button("OK") { message.wrappedValue = nil }
        } message: { Text(message.wrappedValue ?? "") }
    }
}
