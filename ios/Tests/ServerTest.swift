import Foundation

/// Never sends a network request. The server URL and all returned items are fixtures.
final class Fixture: URLProtocol {
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}
    override func startLoading() {
        let url = request.url!
        precondition(url.host == "example.invalid" || url.host == "plex.tv")
        let json: String
        let token = request.value(forHTTPHeaderField: "X-Plex-Token")
        if url.host == "plex.tv" {
            precondition(request.value(forHTTPHeaderField: "X-Plex-Client-Identifier")?.isEmpty == false)
            switch url.path {
            case "/api/v2/pins":
                precondition(request.httpMethod == "POST" && token == nil)
                json = #"{"id":18,"code":"fixture-code"}"#
            case "/api/v2/pins/18":
                json = #"{"authToken":"account-token"}"#
            case "/api/v2/user":
                precondition(token == "account-token")
                json = #"{"username":"Test"}"#
            case "/api/v2/resources":
                precondition(token == "account-token")
                json = #"[{"name":"Films","provides":"server","clientIdentifier":"fixture-server","accessToken":"fixture","connections":[{"uri":"https://example.invalid"}]}]"#
            default: fatalError("Unexpected Plex account request")
            }
        } else if url.path == "/identity" {
            precondition(token == nil)
            json = #"{"MediaContainer":{"machineIdentifier":"fixture-server"}}"#
        } else if token == "fixture" {
            switch url.path {
            case "/library/sections":
                json = #"{"MediaContainer":{"Directory":[{"key":"7","title":"Films"}]}}"#
            case "/library/sections/7/all":
                json = #"{"MediaContainer":{"Metadata":[{"ratingKey":"1","title":"Film","type":"movie","viewOffset":9000}]}}"#
            case "/library/metadata/1":
                json = #"{"MediaContainer":{"Metadata":[{"Media":[{"Part":[{"key":"/library/parts/2/file.mkv","Stream":[{"streamType":3,"key":"/subs","codec":"srt","languageCode":"jpn"}]}]}]}]}}"#
            case "/:/timeline": json = "{}"
            default: fatalError("Unexpected Plex request")
            }
        } else {
            precondition(request.value(forHTTPHeaderField: "Authorization")?.hasPrefix("MediaBrowser ") == true)
            switch url.path {
            case "/System/Info/Public":
                precondition(request.value(forHTTPHeaderField: "Authorization")?.contains("Token=") == false)
                json = #"{"Id":"fixture-server","ServerName":"Shows"}"#
            case "/QuickConnect/Enabled": json = "true"
            case "/QuickConnect/Initiate": json = #"{"Secret":"secret","Code":"123456"}"#
            case "/QuickConnect/Connect":
                precondition(url.query == "secret=secret")
                json = #"{"Authenticated":true}"#
            case "/Users/AuthenticateWithQuickConnect":
                json = #"{"User":{"Id":"7","Name":"Test"},"AccessToken":"fixture"}"#
            case "/Users/AuthenticateByName":
                json = #"{"User":{"Id":"7"},"AccessToken":"fixture"}"#
            case "/UserViews":
                json = #"{"Items":[{"Id":"2","Name":"Shows","IsFolder":true}]}"#
            case "/Items":
                json = #"{"Items":[{"Id":"1","Name":"Episode","IsFolder":false,"UserData":{"PlaybackPositionTicks":90000000}}]}"#
            case "/Items/1/PlaybackInfo":
                json = #"{"MediaSources":[{"Id":"3","MediaStreams":[{"Type":"Subtitle","Index":2,"Language":"jpn"}]}]}"#
            case "/Sessions/Playing":
                var data = request.httpBody ?? Data()
                if let stream = request.httpBodyStream {
                    stream.open()
                    defer { stream.close() }
                    var bytes = [UInt8](repeating: 0, count: 1024)
                    while true {
                        let count = stream.read(&bytes, maxLength: bytes.count)
                        if count <= 0 { break }
                        data.append(contentsOf: bytes.prefix(count))
                    }
                }
                let body = try! JSONSerialization.jsonObject(with: data) as! [String: Any]
                precondition(body["PositionTicks"] as? Int == 420000000)
                json = "{}"
            case "/Sessions/Playing/Stopped": json = "{}"
            default: fatalError("Unexpected Jellyfin request")
            }
        }
        let response = HTTPURLResponse(url: url, statusCode: 200, httpVersion: nil, headerFields: nil)!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(json.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
}

@main enum ServerTest {
    @MainActor static func main() async throws {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [Fixture.self]
        let session = URLSession(configuration: config)
        for address in ["http://example.invalid", "https://user@example.invalid", "https://example.invalid?key=token"] {
            precondition((try? Server.endpoint(address)) == nil)
        }
        let info = try await Server.jellyfin(at: "example.invalid/web/index.html", session: session)
        precondition(info.name == "Shows" && info.quickConnect)
        let password = try await Server.login(info, username: "Test", password: "fixture", session: session)
        let quick = try await Server.quickConnect(info, session: session) { precondition($0 == "123456") }
        precondition(password.id == quick.id && password.username == quick.username)
        let list = try await Server.plex(session: session) { page in
            precondition(page.host == "app.plex.tv" && page.absoluteString.contains("code=fixture-code"))
        }
        precondition(list.count == 1 && list[0].name == "Films")
        let plex = try await Server.select(list[0], session: session)
        for account in [password, quick, plex] {
            let encoded = try JSONEncoder().encode(account)
            precondition(!String(decoding: encoded, as: UTF8.self).contains("account-token"))
            var copy = try JSONDecoder().decode(Server.Account.self, from: encoded)
            let progress = SessionProgress()
            let connected = try await Server.restore(copy, progress: progress, session: session)
            precondition(connected.progress === progress)
            let changed = String(decoding: encoded, as: UTF8.self).replacingOccurrences(of: "fixture-server", with: "other")
            let mismatch = try JSONDecoder().decode(Server.Account.self, from: Data(changed.utf8))
            do {
                _ = try await Server.restore(mismatch, session: session)
                fatalError("Unexpected connection to a different server")
            } catch ServerProblem.identity {}
            let sections = try await connected.children(of: nil)
            precondition(sections.count == 1)
            copy.signOut()
            do {
                _ = try await Server.restore(copy, session: session)
                fatalError("Unexpected connection after sign-out")
            } catch ServerProblem.signedOut {}
        }
        for kind in Server.Kind.allCases {
            let server = try await Server.connect(kind, address: "https://example.invalid", username: "Test",
                                                  secret: "fixture", session: session)
            let section = try await server.children(of: nil).first!
            let video = try await server.children(of: section).first!
            precondition(section.folder && !video.folder && video.position == 9)
            let movie = try await server.movie(video)
            precondition(movie.remote?.streams.count == 1 && !movie.url.absoluteString.contains("fixture"))
            precondition((try? server.url("//other.invalid")) == nil)
            precondition(movie.resume == 9)
            server.progress.record(42, for: movie.id)
            let reopened = try await server.movie(video)
            precondition(reopened.resume == 42)
            try await reopened.remote?.start(at: reopened.resume)
            try await reopened.remote?.report(seconds: 42, state: "stopped")
        }
        let dir = URL.temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: dir) }
        for name in ["Show 10.mkv", "Show 2.mp4", "Show 2.ja.srt", "Unrelated.srt"] {
            try Data().write(to: dir.appending(path: name))
        }
        let movies = try LibraryAccess(dir).scan().first!.episodes
        precondition(movies.map(\.title) == ["Show 2", "Show 10"])
        precondition(movies[0].sidecars.count == 1 && movies[1].sidecars.isEmpty)
    }
}
