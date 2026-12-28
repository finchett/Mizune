import Foundation
import Combine

private typealias Object = [String: Any]

private extension Dictionary where Key == String, Value == Any {
    func string(_ key: String) -> String { self[key] as? String ?? "" }
    func objects(_ key: String) -> [Object] { self[key] as? [Object] ?? [] }
    func number(_ key: String) -> Double { (self[key] as? NSNumber)?.doubleValue ?? 0 }
}

struct ServerItem: Identifiable, Hashable {
    let id, title: String
    let folder: Bool
    let section: Bool
    let position: Double
    var duration: Double = 0
    var artwork: String?
    var watched = false
}

final class NoRedirect: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

/// A server listing can outlive several trips into the player.
@MainActor final class SessionProgress: ObservableObject {
    @Published private var saved: [String: Double] = [:]
    func record(_ seconds: Double, for key: String) { saved[key] = seconds }
    func seconds(for key: String) -> Double? { saved[key] }
    private var delivery: Task<Void, Never>?
    func enqueue(_ action: @escaping () async throws -> Void) {
        let previous = delivery
        delivery = Task {
            await previous?.value
            try? await action()
        }
    }
    nonisolated init() {}
}

enum ServerProblem: LocalizedError {
    case address, identity, signedOut, expired, storage
    var errorDescription: String? {
        switch self {
        case .address: return "Enter an HTTPS address for the media server."
        case .identity: return "The server at this address does not match the selected server."
        case .signedOut: return "The server declined the sign-in. Check your account and sign in again."
        case .expired: return "The sign-in request has expired. Start the sign-in again."
        case .storage: return "Mizune couldn’t save the server account in Keychain."
        }
    }
}

struct Server {
    enum Kind: String, CaseIterable, Codable { case jellyfin = "Jellyfin", plex = "Plex" }
    // Authentication replies can contain account credentials. Keep requests out of the
    // shared URL cache, cookie store and credential store.
    private static let transport: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.urlCache = nil
        configuration.httpCookieStorage = nil
        configuration.urlCredentialStorage = nil
        return URLSession(configuration: configuration)
    }()
    var progress = SessionProgress()
    let kind: Kind
    let base: URL
    private let session: URLSession
    private var token: String
    private var user = ""
    private var device = UUID().uuidString

    struct Account: Identifiable, Codable {
        let kind: Kind
        let name, username, identity, user, device: String
        let base: URL
        fileprivate var token: String
        var id: String { kind.rawValue + ":" + identity }
        var signedIn: Bool { !token.isEmpty }
        mutating func signOut() { token = "" }
    }

    struct JellyfinInfo {
        let name, identity: String
        let address: URL
        let quickConnect: Bool
    }

    struct PlexChoice: Identifiable {
        let id, name, username: String
        fileprivate let addresses: [URL]
        fileprivate let token: String
    }

    static func endpoint(_ address: String) throws -> URL {
        var value = address.trimmingCharacters(in: .whitespacesAndNewlines)
        if !value.contains("://") { value = "https://" + value }
        guard var url = URL(string: value), url.scheme == "https", url.host?.isEmpty == false,
              url.user == nil, url.password == nil, url.query == nil, url.fragment == nil else {
            throw ServerProblem.address
        }
        for suffix in ["/index.html", "/web"] where url.path.lowercased().hasSuffix(suffix) {
            url.deleteLastPathComponent()
        }
        return url
    }

    static func jellyfin(at address: String, session: URLSession = Server.transport) async throws -> JellyfinInfo {
        let server = Server(kind: .jellyfin, base: try endpoint(address), session: session, token: "")
        let info = try await server.json("/System/Info/Public")
        guard !info.string("Id").isEmpty else { throw ServerProblem.identity }
        let enabled = try? await server.data("/QuickConnect/Enabled")
        let quick = enabled.flatMap { try? JSONDecoder().decode(Bool.self, from: $0) } ?? false
        return JellyfinInfo(name: info["ServerName"] as? String ?? "Jellyfin", identity: info.string("Id"),
                            address: server.base, quickConnect: quick)
    }

    private static func valid(_ secret: String) -> Bool {
        !secret.isEmpty && secret.allSatisfy { $0.isASCII && ($0.isLetter || $0.isNumber || "-_.".contains($0)) }
    }

    private func account(name: String, identity: String, username: String) throws -> Account {
        guard Self.valid(token), !identity.isEmpty else { throw StudyError.server }
        return Account(kind: kind, name: name, username: username, identity: identity, user: user,
                       device: device, base: base, token: token)
    }

    static func login(_ info: JellyfinInfo, username: String, password: String, session: URLSession = Server.transport) async throws -> Account {
        let server = try await connect(.jellyfin, address: info.address.absoluteString, username: username, secret: password, session: session)
        return try server.account(name: info.name, identity: info.identity, username: username)
    }

    static func quickConnect(_ info: JellyfinInfo, session: URLSession = Server.transport,
                             show: @MainActor (String) -> Void) async throws -> Account {
        var server = Server(kind: .jellyfin, base: info.address, session: session, token: "")
        let start = try await server.json("/QuickConnect/Initiate", body: [:])
        let secret = start.string("Secret")
        guard valid(secret), !start.string("Code").isEmpty else { throw StudyError.server }
        await show(start.string("Code"))
        for _ in 0..<120 {
            try await Task.sleep(for: .seconds(1))
            let status = try await server.json("/QuickConnect/Connect?secret=" + secret)
            if status["Authenticated"] as? Bool != true { continue }
            let result = try await server.json("/Users/AuthenticateWithQuickConnect", body: ["Secret": secret])
            guard let user = result["User"] as? Object, !user.string("Id").isEmpty else { throw StudyError.server }
            server.user = user.string("Id")
            server.token = result.string("AccessToken")
            return try server.account(name: info.name, identity: info.identity, username: user.string("Name"))
        }
        throw ServerProblem.expired
    }

    /// The Plex account token stays here. Only per-server tokens reach the saved accounts.
    static func plex(session: URLSession = Server.transport, open: @MainActor (URL) -> Void) async throws -> [PlexChoice] {
        var plex = Server(kind: .plex, base: URL(string: "https://plex.tv")!, session: session, token: "")
        let pin = try await plex.json("/api/v2/pins?strong=true", body: [:])
        let id = (pin["id"] as? NSNumber)?.stringValue ?? pin.string("id")
        let code = pin.string("code")
        guard valid(id), valid(code) else { throw StudyError.server }
        let auth = "https://app.plex.tv/auth#?clientID=\(plex.device)&code=\(code)&context%5Bdevice%5D%5Bproduct%5D=Mizune"
        guard let url = URL(string: auth) else { throw StudyError.server }
        await open(url)
        for _ in 0..<300 {
            try await Task.sleep(for: .seconds(1))
            let response = try await plex.json("/api/v2/pins/" + id)
            if let token = response["authToken"] as? String, valid(token) {
                plex.token = token
                break
            }
            if let expiry = response["expiresIn"] as? Int, expiry <= 0 { throw ServerProblem.expired }
        }
        guard !plex.token.isEmpty else { throw ServerProblem.expired }
        let profile = try await plex.json("/api/v2/user")
        let resources = try await plex.data("/api/v2/resources?includeHttps=1&includeRelay=1&includeIPv6=1")
        guard let rows = try JSONSerialization.jsonObject(with: resources) as? [Object] else { throw StudyError.server }
        return rows.compactMap { row in
            let identity = row.string("clientIdentifier")
            let token = row.string("accessToken")
            guard row.string("provides").split(separator: ",").contains("server"), !identity.isEmpty, valid(token) else { return nil }
            func order(_ item: Object) -> Int {
                if item["relay"] as? Bool == true { return 2 }
                return item["local"] as? Bool == true ? 0 : 1
            }
            let addresses = row.objects("connections").sorted { order($0) < order($1) }
                .compactMap { try? endpoint($0.string("uri")) }
            guard !addresses.isEmpty else { return nil }
            return PlexChoice(id: identity, name: row.string("name"), username: profile.string("username"),
                              addresses: addresses, token: token)
        }
    }

    static func select(_ choice: PlexChoice, session: URLSession = Server.transport) async throws -> Account {
        for url in choice.addresses {
            try Task.checkCancellation()
            var server = Server(kind: .plex, base: url, session: session, token: "")
            guard (try? await server.verify(choice.id)) != nil else { continue }
            server.token = choice.token
            return try server.account(name: choice.name, identity: choice.id, username: choice.username)
        }
        throw ServerProblem.identity
    }

    private func verify(_ identity: String) async throws {
        let result = try await json(kind == .plex ? "/identity" : "/System/Info/Public")
        guard result.string(kind == .plex ? "machineIdentifier" : "Id") == identity else { throw ServerProblem.identity }
    }

    static func restore(_ account: Account, progress: SessionProgress = SessionProgress(), session: URLSession = Server.transport) async throws -> Server {
        guard account.signedIn else { throw ServerProblem.signedOut }
        var server = Server(kind: account.kind, base: account.base, session: session, token: "")
        server.device = account.device
        server.progress = progress
        try await server.verify(account.identity)
        server.user = account.user
        server.token = account.token
        return server
    }

    var header: String { kind == .plex ? "X-Plex-Token" : "Authorization" }
    var credential: String {
        if kind == .plex { return token }
        let client = "MediaBrowser Client=\"Mizune\", Device=\"iOS\", DeviceId=\"\(device)\", Version=\"1\""
        return token.isEmpty ? client : client + ", Token=\"\(token)\""
    }

    static func connect(_ kind: Kind, address: String, username: String, secret: String, session: URLSession = Server.transport) async throws -> Server {
        let url = try endpoint(address)
        var server = Server(kind: kind, base: url, session: session, token: "")
        if kind == .jellyfin {
            let response = try await server.json("/Users/AuthenticateByName", body: ["Username": username, "Pw": secret])
            server.token = response.string("AccessToken")
            server.user = (response["User"] as? Object)?.string("Id") ?? ""
            guard !server.user.isEmpty else { throw StudyError.server }
        } else { server.token = secret }
        guard valid(server.token) else { throw StudyError.server }
        return server
    }

    func url(_ path: String) throws -> URL {
        guard path.hasPrefix("/"), !path.hasPrefix("//"),
              let result = URL(string: base.absoluteString.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + path),
              result.host == base.host, result.port == base.port, result.scheme == "https" else { throw URLError(.badURL) }
        return result
    }

    func data(_ path: String, body: [String: Any]? = nil) async throws -> Data {
        var request = URLRequest(url: try url(path), cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 180)
        if !credential.isEmpty { request.setValue(credential, forHTTPHeaderField: header) }
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        if kind == .plex {
            request.setValue(device, forHTTPHeaderField: "X-Plex-Client-Identifier")
            request.setValue("Mizune", forHTTPHeaderField: "X-Plex-Product")
            request.setValue("iOS", forHTTPHeaderField: "X-Plex-Platform")
            request.setValue("1", forHTTPHeaderField: "X-Plex-Version")
        }
        if path == "/identity" || path == "/System/Info/Public" { request.timeoutInterval = 6 }
        if let body {
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
        }
        let (bytes, response) = try await session.data(for: request, delegate: NoRedirect())
        if (response as? HTTPURLResponse)?.statusCode == 401 { throw ServerProblem.signedOut }
        guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode) else { throw StudyError.server }
        return bytes
    }

    private func json(_ path: String, body: Object? = nil) async throws -> Object {
        let bytes = try await data(path, body: body)
        guard let object = try JSONSerialization.jsonObject(with: bytes) as? Object else { throw StudyError.server }
        return object["MediaContainer"] as? Object ?? object
    }

    func children(of item: ServerItem?) async throws -> [ServerItem] {
        if kind == .plex {
            let path = item.map { $0.section ? "/library/sections/\($0.id)/all" : "/library/metadata/\($0.id)/children" }
                ?? "/library/sections"
            let reply = try await json(path)
            return reply.objects(item == nil ? "Directory" : "Metadata").map {
                ServerItem(id: $0.string(item == nil ? "key" : "ratingKey"), title: $0.string("title"),
                    folder: item == nil || !["movie", "episode", "clip"].contains($0.string("type")),
                    section: item == nil, position: $0.number("viewOffset") / 1000,
                    duration: $0.number("duration") / 1000, artwork: $0["thumb"] as? String, watched: $0.number("viewCount") > 0)
            }
        }
        let path = item.map { "/Items?userId=\(user)&parentId=\($0.id)&sortBy=SortName" } ?? "/UserViews?userId=\(user)"
        return try await json(path).objects("Items").map {
            let info = $0["UserData"] as? Object
            return ServerItem(id: $0.string("Id"), title: $0.string("Name"),
                folder: $0["IsFolder"] as? Bool ?? ($0.string("MediaType") != "Video"),
                section: false, position: (info?.number("PlaybackPositionTicks") ?? 0) / 10000000,
                duration: $0.number("RunTimeTicks") / 10000000, artwork: "/Items/" + $0.string("Id") + "/Images/Primary?maxWidth=640",
                watched: info?["Played"] as? Bool == true)
        }
    }

    func movieID(_ item: ServerItem) -> String { base.absoluteString + "/" + item.id }

    func movie(_ item: ServerItem) async throws -> Movie {
        let path: String
        var subtitles = [RemoteVideo.Subtitle]()
        if kind == .plex {
            let response = try await json("/library/metadata/\(item.id)")
            guard let part = response.objects("Metadata").first?.objects("Media").first?.objects("Part").first
            else { throw StudyError.server }
            path = part.string("key")
            for stream in part.objects("Stream") where stream.number("streamType") == 3 && !stream.string("key").isEmpty {
                let ext = stream.string("codec")
                guard LibraryAccess.subs.contains(ext) else { continue }
                subtitles.append(.init(path: stream.string("key"), language: stream.string("languageCode"), ext: ext))
            }
        } else {
            let info = try await json("/Items/\(item.id)/PlaybackInfo?userId=\(user)", body: ["UserId": user])
            guard let source = info.objects("MediaSources").first else { throw StudyError.server }
            let id = source.string("Id")
            path = "/Videos/\(item.id)/stream?static=true&mediaSourceId=\(id)"
            for stream in source.objects("MediaStreams") where stream.string("Type") == "Subtitle" {
                guard let index = stream["Index"] as? Int, stream["IsTextSubtitleStream"] as? Bool != false else { continue }
                let ext = ["ass", "ssa"].contains(stream.string("Codec")) ? "ass" : "srt"
                subtitles.append(.init(path: "/Videos/\(item.id)/\(id)/Subtitles/\(index)/0/Stream.\(ext)",
                                       language: stream.string("Language"), ext: ext))
            }
        }
        return Movie(id: movieID(item), title: item.title, url: try url(path),
                     remote: RemoteVideo(server: self, item: item, streams: subtitles))
    }
}

struct RemoteVideo {
    struct Subtitle { let path, language, ext: String }
    let server: Server
    let item: ServerItem
    let streams: [Subtitle]
    var position: Double { item.position }

    func start(at position: Double) async throws {
        if server.kind == .jellyfin {
            _ = try await server.data("/Sessions/Playing", body: ["ItemId": item.id, "PositionTicks": Int(position * 10000000)])
        }
    }

    func report(seconds: Double, state: String) async throws {
        if server.kind == .plex {
            _ = try await server.data("/:/timeline?ratingKey=\(item.id)&key=/library/metadata/\(item.id)&state=\(state)&time=\(Int(seconds * 1000))")
        } else {
            _ = try await server.data(state == "stopped" ? "/Sessions/Playing/Stopped" : "/Sessions/Playing/Progress",
                body: ["ItemId": item.id, "PositionTicks": Int(seconds * 10000000), "IsPaused": state == "paused"])
        }
    }
}
