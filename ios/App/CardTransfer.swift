import Foundation
import Network
import os
#if os(iOS)
import UIKit
#endif

/// AnkiMobile accepts HTTP links in media fields. Serve only the two in-memory
/// attachments, on this device, until Anki returns or the background time expires.
@MainActor final class CardTransfer {
    static let shared = CardTransfer()
    private var listener: NWListener?
    private var expiry: Task<Void, Never>?
    #if os(iOS)
    private var background: UIBackgroundTaskIdentifier = .invalid
    #endif

    func stop() {
        listener?.cancel()
        listener = nil
        expiry?.cancel()
        #if os(iOS)
        if background != .invalid {
            UIApplication.shared.endBackgroundTask(background)
            background = .invalid
        }
        #endif
    }

    func serve(_ files: [String: Data]) async throws -> [String: String] {
        stop()
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: .any)
        let server = try NWListener(using: parameters)
        listener = server
        let prefix = "/" + UUID().uuidString + "/"
        let queue = DispatchQueue(label: "app.mizune.card")
        server.newConnectionHandler = { connection in
            connection.start(queue: queue)
            queue.asyncAfter(deadline: .now() + 5) { connection.cancel() }
            Self.receive(connection, prefix: prefix, files: files, pending: Data())
        }
        let port: UInt16 = try await withCheckedThrowingContinuation { continuation in
            let completed = OSAllocatedUnfairLock(initialState: false)
            server.stateUpdateHandler = { [weak server] state in
                switch state {
                case .ready, .failed, .cancelled: break
                default: return
                }
                guard completed.withLock({ sent in
                    if sent { return false }
                    sent = true
                    return true
                }) else { return }
                switch state {
                case .ready:
                    if let port = server?.port { continuation.resume(returning: port.rawValue) }
                    else { continuation.resume(throwing: URLError(.cannotConnectToHost)) }
                case .failed(let error):
                    continuation.resume(throwing: error)
                case .cancelled:
                    continuation.resume(throwing: CancellationError())
                default: break
                }
            }
            server.start(queue: queue)
        }
        #if os(iOS)
        background = UIApplication.shared.beginBackgroundTask { Task { @MainActor in self.stop() } }
        #endif
        expiry = Task {
            do { try await Task.sleep(for: .seconds(30)); stop() } catch {}
        }
        return Dictionary(uniqueKeysWithValues: files.keys.map { ($0, "http://127.0.0.1:\(port)" + prefix + $0) })
    }

    nonisolated private static func receive(_ connection: NWConnection, prefix: String, files: [String: Data], pending: Data) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 4096) { bytes, _, done, error in
            guard error == nil, let bytes, pending.count + bytes.count <= 8192 else { connection.cancel(); return }
            let request = pending + bytes
            let text = String(decoding: request, as: UTF8.self)
            if !text.contains("\r\n\r\n") && !done {
                receive(connection, prefix: prefix, files: files, pending: request)
                return
            }
            let fields = text.prefix { $0 != "\r\n" }.split(separator: " ")
            guard fields.count == 3, fields[0] == "GET" || fields[0] == "HEAD", fields[1].hasPrefix(prefix),
                  let file = files[String(fields[1].dropFirst(prefix.count))] else { connection.cancel(); return }
            let mime = fields[1].hasSuffix(".jpg") ? "image/jpeg" : "audio/wav"
            var response = Data("HTTP/1.1 200 OK\r\nContent-Type: \(mime)\r\nContent-Length: \(file.count)\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".utf8)
            if fields[0] == "GET" { response.append(file) }
            connection.send(content: response, completion: .contentProcessed { _ in connection.cancel() })
        }
    }
}
