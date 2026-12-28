import SwiftUI
import Security

/// Store sign-ins only in the device's Keychain. A failed update leaves the previous accounts intact.
@MainActor final class ServerAccounts: ObservableObject {
    @Published private(set) var accounts = [Server.Account]()
    @Published var problems = [String: String]()
    @Published var revision = 0
    @Published private(set) var expired = Set<String>()
    private var sessions: [String: SessionProgress] = [:]

    func progress(for account: Server.Account) -> SessionProgress {
        if let progress = sessions[account.id] { return progress }
        let progress = SessionProgress()
        sessions[account.id] = progress
        return progress
    }

    func needsSignIn(_ account: Server.Account) -> Bool {
        !account.signedIn || expired.contains(account.id)
    }

    func record(_ error: Error?, for account: Server.Account) {
        problems[account.id] = error?.localizedDescription
        if let problem = error as? ServerProblem, case .signedOut = problem { expired.insert(account.id) }
        if error == nil { expired.remove(account.id) }
    }

    private let query: [String: Any] = [
        kSecClass as String: kSecClassGenericPassword,
        kSecAttrService as String: "app.mizune.ios.servers",
        kSecAttrAccount as String: "accounts"
    ]
    private var available = false

    init() {
        var request = query
        request[kSecReturnData as String] = true
        var item: CFTypeRef?
        let status = SecItemCopyMatching(request as CFDictionary, &item)
        if status == errSecItemNotFound { available = true }
        if status == errSecSuccess, let data = item as? Data,
           let records = try? JSONDecoder().decode([Server.Account].self, from: data) {
            accounts = records
            available = true
        }
    }

    func save(_ account: Server.Account, replacing old: Server.Account? = nil, remove: Bool = false) throws {
        guard available else { throw ServerProblem.storage }
        var records = accounts.filter { $0.id != account.id && $0.id != old?.id }
        if !remove { records.append(account) }
        let data = try JSONEncoder().encode(records)
        let changes: [String: Any] = [kSecValueData as String: data]
        var status = SecItemUpdate(query as CFDictionary, changes as CFDictionary)
        if status == errSecItemNotFound {
            var item = query
            item[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
            item[kSecValueData as String] = data
            status = SecItemAdd(item as CFDictionary, nil)
        }
        guard status == errSecSuccess else { throw ServerProblem.storage }
        record(nil, for: account)
        sessions[account.id] = nil
        accounts = records
        revision += 1
    }
}

private struct ServiceMark: View {
    let kind: Server.Kind
    var active = true
    @Environment(\.palette) private var palette

    var body: some View {
        Group {
            if kind == .plex {
                Image(systemName: "chevron.right").font(.system(size: 14, weight: .heavy))
                    .foregroundStyle(active ? Color(red: 0.9, green: 0.63, blue: 0.05) : palette.muted)
            } else {
                Canvas { context, size in
                    var symbol = Path()
                    let centre = CGPoint(x: size.width / 2, y: size.height * 0.6)
                    for scale in [0.6, 0.37, 0.17] {
                        let r = size.height * scale
                        let corners = [CGPoint(x: centre.x, y: centre.y - r),
                                       CGPoint(x: centre.x + r * 0.866, y: centre.y + r / 2),
                                       CGPoint(x: centre.x - r * 0.866, y: centre.y + r / 2)]
                        for (index, point) in corners.enumerated() {
                            func toward(_ other: CGPoint) -> CGPoint {
                                CGPoint(x: point.x + (other.x - point.x) * 0.14, y: point.y + (other.y - point.y) * 0.14)
                            }
                            let start = toward(corners[(index + 2) % 3])
                            if index == 0 { symbol.move(to: start) } else { symbol.addLine(to: start) }
                            symbol.addQuadCurve(to: toward(corners[(index + 1) % 3]), control: point)
                        }
                        symbol.closeSubpath()
                    }
                    let colours: [Color] = active ? [.purple, .cyan] : [palette.muted, palette.muted]
                    context.fill(symbol, with: .linearGradient(Gradient(colors: colours), startPoint: .zero,
                        endPoint: CGPoint(x: size.width, y: size.height)), style: FillStyle(eoFill: true))
                }
            }
        }.frame(width: 14, height: 14).accessibilityHidden(true)
    }
}

struct ServerLogin: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.palette) private var palette
    var body: some View {
        ScrollView {
            VStack(spacing: 22) {
                HStack {
                    Button("Back", systemImage: "chevron.left") { dismiss() }
                        .padding(.horizontal, 14).frame(height: 40).background(palette.raised, in: Capsule())
                    Spacer()
                    Text("Media servers").font(.headline)
                }
                MediaServersSection().background(palette.raised, in: RoundedRectangle(cornerRadius: 16))
            }.padding(20).foregroundStyle(palette.ink)
        }.background(palette.paper).toolbar(.hidden, for: .navigationBar)
    }
}

struct MediaServersSection: View {
    @EnvironmentObject private var servers: ServerAccounts
    @Environment(\.palette) private var palette
    @State private var adding = false
    @State private var replacing: Server.Account?
    @State private var removing: Server.Account?
    @State private var error: String?

    private func update(_ account: Server.Account, remove: Bool) {
        var edited = account
        edited.signOut()
        do { try servers.save(edited, remove: remove) }
        catch { self.error = error.localizedDescription }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if servers.accounts.isEmpty {
                VStack(alignment: .leading, spacing: 3) {
                    Text("No media servers").font(.footnote.weight(.medium))
                    Text("Use your Jellyfin address or Plex account to sign in.")
                        .font(.caption2).foregroundStyle(palette.muted).fixedSize(horizontal: false, vertical: true)
                }.padding(.horizontal, 12).padding(.vertical, 10)
            }
            ForEach(servers.accounts) { account in
                VStack(spacing: 10) {
                    HStack(spacing: 12) {
                        ServiceMark(kind: account.kind, active: account.signedIn)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(account.name).font(.footnote.weight(.medium))
                            Text(servers.problems[account.id] ?? (account.signedIn ? account.kind.rawValue + " · signed in as " + account.username : "Signed out"))
                                .font(.caption2).foregroundStyle(palette.muted)
                        }
                        Spacer()
                    }
                    HStack {
                        Spacer()
                        if !servers.needsSignIn(account) {
                            Button("Sign out") { update(account, remove: false) }
                        } else {
                            Button("Sign in…") { replacing = account; adding = true }
                        }
                        Button("Remove…") { removing = account }
                    }.buttonStyle(.bordered).buttonBorderShape(.capsule)
                }.padding(.horizontal, 12).padding(.vertical, 10)
            }
            Button { replacing = nil; adding = true } label: {
                Text("+ Add a server…").foregroundStyle(palette.accent).font(.footnote)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 12).padding(.vertical, 12).background(palette.ink.opacity(0.04))
            }.buttonStyle(.plain).accessibilityLabel("Add a server…")
        }
        .fullScreenCover(isPresented: $adding) { ServerAddView(again: replacing).presentationBackground(.clear) }
        .alert("Remove \(removing?.name ?? "server")?", isPresented: Binding(get: { removing != nil },
            set: { if !$0 { removing = nil } }), presenting: removing) { account in
            Button("Cancel", role: .cancel) {}
            Button("Remove", role: .destructive) { update(account, remove: true) }
        } message: { _ in Text("Mizune signs out and forgets this server. Nothing is deleted from the server.") }
        .problem($error)
    }
}

struct ServerAddView: View {
    private enum Stage { case start, password, quick, browser, choose }
    var again: Server.Account?
    @EnvironmentObject private var servers: ServerAccounts
    @Environment(\.palette) private var palette
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var stage = Stage.start
    @State private var kind = Server.Kind.jellyfin
    @State private var address = ""
    @State private var name = ""
    @State private var password = ""
    @State private var info: Server.JellyfinInfo?
    @State private var code = ""
    @State private var page: URL?
    @State private var choices = [Server.PlexChoice]()
    @State private var selected: Server.PlexChoice?
    @State private var work: Task<Void, Never>?
    @State private var problem: String?

    private var busy: Bool { work != nil }
    private var title: String {
        switch stage {
        case .start: return again.map { "Sign in to " + $0.name } ?? "Add a media server"
        case .password: return "Sign in to " + (info?.name ?? "Jellyfin")
        case .quick: return "Sign in with Quick Connect"
        case .browser: return "Continue in your browser"
        case .choose: return "Choose a Plex server"
        }
    }

    private func stop() {
        work?.cancel()
        work = nil
        problem = nil
    }

    private func attempt(_ action: @escaping @MainActor () async throws -> Void) {
        stop()
        work = Task { @MainActor in
            defer { if !Task.isCancelled { work = nil } }
            do { try await action() }
            catch { if !Task.isCancelled { problem = error.localizedDescription } }
        }
    }

    @MainActor private func finish(_ account: Server.Account) throws {
        try Task.checkCancellation()
        if let again, again.id != account.id { throw ServerProblem.identity }
        try servers.save(account, replacing: again)
        dismiss()
    }

    private var canSubmit: Bool {
        guard !busy else { return false }
        switch stage {
        case .start: return kind == .plex || !address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .password: return !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .choose: return selected != nil
        case .quick, .browser: return true
        }
    }

    private func submit() {
        guard canSubmit else { return }
        switch stage {
        case .start:
            if kind == .jellyfin {
                attempt {
                    let reply = try await Server.jellyfin(at: address)
                    try Task.checkCancellation()
                    if let again, again.identity != reply.identity { throw ServerProblem.identity }
                    info = reply
                    stage = .password
                }
            } else {
                attempt {
                    let list = try await Server.plex { url in
                        guard !Task.isCancelled else { return }
                        page = url
                        stage = .browser
                        openURL(url)
                    }
                    try Task.checkCancellation()
                    choices = list.filter { again == nil || $0.id == again?.identity }
                    selected = choices.first
                    stage = .choose
                }
            }
        case .password:
            guard let info else { return }
            attempt {
                defer { password = "" }
                try finish(try await Server.login(info, username: name.trimmingCharacters(in: .whitespaces), password: password))
            }
        case .quick:
            guard let info else { return }
            code = ""
            attempt { try finish(try await Server.quickConnect(info) { code = $0 }) }
        case .choose:
            guard let selected else { return }
            attempt { try finish(try await Server.select(selected)) }
        case .browser: stage = .start; problem = nil
        }
    }

    var body: some View {
        ZStack {
            Color.black.opacity(0.6).ignoresSafeArea()
            VStack(spacing: 0) {
                ViewThatFits(in: .vertical) {
                    content.fixedSize(horizontal: false, vertical: true)
                    ScrollView { content }
                }
                footer.padding(12)
            }
            .frame(maxWidth: 320)
            .background(palette.paper, in: RoundedRectangle(cornerRadius: 22))
            .overlay(RoundedRectangle(cornerRadius: 22).strokeBorder(palette.ink.opacity(0.14)))
            .padding(16)
            .foregroundStyle(palette.ink)
            .font(.footnote)
        }
        .presentationBackground(.clear)
        .onAppear {
            if let again {
                kind = again.kind
                address = again.base.absoluteString
                name = again.username
            }
        }
        .onDisappear { stop() }
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: 11) {
            HStack(spacing: 12) {
                if again != nil || stage != .start { ServiceMark(kind: kind) }
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.subheadline.weight(.medium))
                    if let info, stage == .password || stage == .quick {
                        Text("Jellyfin at " + (info.address.host ?? "")).font(.caption).foregroundStyle(palette.muted)
                    }
                }
            }
            switch stage {
            case .start:
                if again == nil { kinds }
                if kind == .jellyfin {
                    Text("Enter the Jellyfin server’s address.")
                    TextField("Server address", text: $address, prompt: Text(verbatim: "https://jellyfin.example.net").foregroundColor(palette.muted))
                        .keyboardType(.URL).textContentType(.URL).accessibilityLabel("Server address")
                        .modifier(ServerField()).onSubmit { submit() }
                } else {
                    Text("Mizune opens the Plex sign-in page in your browser. Only Plex receives your password.")
                }
            case .password:
                Text("User name")
                TextField("", text: $name).textContentType(.username).accessibilityLabel("User name").modifier(ServerField())
                Text("Password")
                SecureField("", text: $password).textContentType(.password).accessibilityLabel("Password")
                    .modifier(ServerField()).onSubmit { submit() }
            case .quick:
                Text("On a device signed in to Jellyfin, open your profile, choose Quick Connect and enter this code.")
                Text(code).font(.title.monospacedDigit()).tracking(8).frame(maxWidth: .infinity)
            case .browser:
                Text("Sign in on the Plex page in your browser, then return to Mizune.")
                if let page { Button("Open the page again") { openURL(page) } }
            case .choose:
                if choices.isEmpty { Text("No matching Plex servers with HTTPS access are available for this account.") }
                ForEach(choices) { choice in
                    Button { selected = choice } label: {
                        HStack {
                            ServiceMark(kind: .plex)
                            Text(choice.name).foregroundStyle(palette.ink)
                            Spacer()
                            if selected?.id == choice.id { Image(systemName: "checkmark") }
                        }.padding(12).background(palette.raised, in: RoundedRectangle(cornerRadius: 10))
                    }
                }
            }
            if busy {
                HStack {
                    ProgressView().controlSize(.small)
                    Text(stage == .browser ? "Waiting for Plex" : stage == .quick ? "Waiting for Jellyfin" : "Connecting…")
                }.font(.footnote).foregroundStyle(palette.muted)
            }
            if let problem { Text(problem).font(.footnote).foregroundStyle(.red) }
        }
        .textInputAutocapitalization(.never).autocorrectionDisabled()
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 18).padding(.top, 18).padding(.bottom, 6)
    }

    private var kinds: some View {
        HStack(spacing: 0) {
            ForEach(Server.Kind.allCases, id: \.self) { option in
                Button {
                    stop()
                    kind = option
                } label: {
                    HStack {
                        ServiceMark(kind: option, active: kind == option)
                        Text(option.rawValue).fontWeight(kind == option ? .medium : .regular)
                    }
                    .foregroundStyle(kind == option ? palette.ink : palette.muted)
                    .frame(maxWidth: .infinity).frame(height: 30)
                    .background(palette.ink.opacity(kind == option ? 0.10 : 0), in: RoundedRectangle(cornerRadius: 8))
                    .contentShape(Rectangle())
                }.buttonStyle(.plain).accessibilityAddTraits(kind == option ? .isSelected : [])
            }
        }.padding(4).background(palette.ink.opacity(0.06), in: RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(palette.ink.opacity(0.14)))
    }

    private var action: String {
        switch stage {
        case .start: return kind == .plex ? "Sign in with Plex" : "Continue"
        case .password: return "Sign in"
        case .quick: return "Get a new code"
        case .browser: return "Start again"
        case .choose: return "Add"
        }
    }

    private var footer: some View {
        HStack(spacing: 8) {
            if stage == .password, info?.quickConnect == true {
                Button("Use Quick Connect") { stop(); stage = .quick; submit() }
            } else if stage == .quick {
                Button("Use a password") { stop(); stage = .password }
            }
            Spacer(minLength: 0)
            Button("Cancel") { stop(); dismiss() }
                .padding(.horizontal, 14).frame(minHeight: 36)
                .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(palette.ink.opacity(0.3)))
            if !busy || (stage != .browser && stage != .quick) {
                Button(action) { submit() }
                    .buttonStyle(.borderedProminent).buttonBorderShape(.roundedRectangle(radius: 10))
                    .foregroundStyle(canSubmit ? palette.paper : palette.ink.opacity(0.42))
                    .controlSize(.regular)
                    .disabled(!canSubmit)
            }
        }.font(.footnote.weight(.medium)).fixedSize(horizontal: false, vertical: true)
    }
}

private struct ServerField: ViewModifier {
    @Environment(\.palette) private var palette
    func body(content: Content) -> some View {
        content.padding(.horizontal, 14).frame(height: 44).submitLabel(.go)
            .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(palette.ink.opacity(0.35)).allowsHitTesting(false))
    }
}


struct ServerIcons: View {
    @EnvironmentObject private var servers: ServerAccounts
    @Environment(\.palette) private var palette
    @State private var settings = false
    @State private var signingIn: Server.Account?

    var body: some View {
        ForEach(servers.accounts) { account in
            Menu {
                Text(account.name)
                if let problem = servers.problems[account.id] { Text(problem) }
                else if account.signedIn { Text("Signed in as " + account.username) }
                if servers.needsSignIn(account) {
                    Button("Sign in…") { signingIn = account }
                } else {
                    Button(servers.problems[account.id] == nil ? "Refresh" : "Try again") { servers.revision += 1 }
                }
                Button("Server settings…") { settings = true }
            } label: {
                let connected = account.signedIn && servers.problems[account.id] == nil
                ServiceMark(kind: account.kind, active: connected).frame(width: 40, height: 40)
                    .background(palette.raised, in: Circle())
                    .overlay(alignment: .topTrailing) {
                        if !connected { Circle().fill(.orange).frame(width: 8, height: 8).padding(4) }
                    }
            }.accessibilityLabel(account.name + ", " + account.kind.rawValue + " server")
        }
        .fullScreenCover(item: $signingIn) { ServerAddView(again: $0) }
        .fullScreenCover(isPresented: $settings) { NavigationStack { ServerLogin() } }
    }
}

struct ServerLibraryGroups: View {
    @EnvironmentObject private var servers: ServerAccounts
    @Environment(\.palette) private var palette
    var body: some View {
        ForEach(servers.accounts) { account in
            Text(account.name.uppercased()).font(.caption2.weight(.medium)).tracking(1.4)
                .foregroundStyle(palette.muted).padding(.leading, 2).padding(.top, 6)
            if !servers.needsSignIn(account) {
                ServerDirectory(account: account, parent: nil).id(servers.revision)
            } else {
                Text("Sign in to this server in Settings.").foregroundStyle(palette.muted)
            }
        }
    }
}

private struct ServerDirectory: View {
    @EnvironmentObject private var servers: ServerAccounts
    @EnvironmentObject private var library: Library
    @Environment(\.palette) private var palette
    let account: Server.Account
    let parent: ServerItem?
    @State private var server: Server?
    @State private var items: [ServerItem]?
    @State private var issue: String?
    @State private var attempt = 0
    @State private var opening: Task<Void, Never>?
    @State private var error: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            if let issue {
                Text(issue).font(.subheadline).foregroundStyle(palette.muted)
                Button("Try again") { attempt += 1 }.foregroundStyle(palette.accent)
            } else if let server, let items {
                if items.isEmpty { Text("Nothing here.").foregroundStyle(palette.muted) }
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 200), spacing: 14, alignment: .top)], spacing: 16) {
                    ForEach(items) { item in
                        if item.folder {
                            NavigationLink {
                                ScrollView {
                                    VStack(alignment: .leading, spacing: 16) {
                                        Text(item.title).font(.title).lineLimit(2)
                                        ServerDirectory(account: account, parent: item)
                                    }.padding(16).frame(maxWidth: .infinity, alignment: .leading)
                                }.background(palette.paper).navigationBarTitleDisplayMode(.inline)
                            } label: { ServerCard(server: server, progress: server.progress, item: item) }
                        } else {
                            Button {
                                opening?.cancel()
                                opening = Task {
                                    do {
                                        let movie = try await server.movie(item)
                                        if !Task.isCancelled { library.current = movie }
                                    } catch { if !Task.isCancelled { self.error = error.localizedDescription } }
                                }
                            } label: { ServerCard(server: server, progress: server.progress, item: item) }
                        }
                    }
                }.buttonStyle(.plain)
            } else { ProgressView() }
        }
        .foregroundStyle(palette.ink)
        .problem($error)
        .onDisappear { opening?.cancel() }
        .task(id: attempt) {
            issue = nil
            do {
                let client = try await Server.restore(account, progress: servers.progress(for: account))
                let children = try await client.children(of: parent)
                try Task.checkCancellation()
                server = client
                items = children
                servers.record(nil, for: account)
            } catch {
                guard !Task.isCancelled else { return }
                issue = error.localizedDescription
                servers.record(error, for: account)
            }
        }
    }
}

private struct ServerCard: View {
    @Environment(\.palette) private var palette
    @AppStorage("showProgress") private var showProgress = true
    @AppStorage("progressChecks") private var checks = true
    @AppStorage("videoProgress") private var videoProgress = true
    let server: Server
    @ObservedObject var progress: SessionProgress
    let item: ServerItem
    private var position: Double { progress.seconds(for: server.movieID(item)) ?? item.position }
    @State private var image: UIImage?

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Rectangle().fill(palette.raised).aspectRatio(16/9, contentMode: .fit)
                .overlay {
                    if let image { Image(uiImage: image).resizable().scaledToFill() }
                    else { Image(systemName: item.folder ? "folder" : "play.fill").font(.title2).foregroundStyle(palette.muted) }
                }.clipped()
                .overlay(alignment: .topTrailing) {
                    if showProgress && checks && item.watched {
                        Image(systemName: "checkmark.circle.fill").font(.title2).foregroundStyle(palette.accent).padding(8)
                    }
                }
                .overlay(alignment: .bottom) {
                    if showProgress && videoProgress && item.duration > 0 && position > 0 {
                        ProgressView(value: min(1, position / item.duration)).padding(8)
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: 12))
                .task(id: item.artwork) {
                    guard let path = item.artwork, let data = try? await server.data(path), !Task.isCancelled else { return }
                    image = UIImage(data: data)
                }
            VStack(alignment: .leading, spacing: 3) {
                Text(item.title).font(.subheadline.weight(.medium)).lineLimit(2)
                if item.duration > 0 {
                    Text((showProgress && position > 0 ? clockTime(position) + " / " : "") + clockTime(item.duration))
                        .font(.footnote).foregroundStyle(palette.muted)
                }
            }.padding(.horizontal, 2)
        }.multilineTextAlignment(.leading).contentShape(Rectangle())
    }
}
