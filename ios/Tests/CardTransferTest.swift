import Foundation

@main enum CardTransferTest {
    @MainActor static func main() async throws {
        let files = ["frame.jpg": Data([10,20,30]), "sound.wav": Data(repeating: 99, count: 100000)]
        let links = try await CardTransfer.shared.serve(files)
        defer { CardTransfer.shared.stop() }
        for (name, link) in links {
            let url = URL(string: link)!
            precondition(url.host == "127.0.0.1")
            let (bytes, response) = try await URLSession.shared.data(from: url)
            precondition(bytes == files[name] && (response as? HTTPURLResponse)?.statusCode == 200)
        }
    }
}
