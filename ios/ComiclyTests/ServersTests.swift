import Foundation
import Testing
@testable import Comicly

struct ServersTests {
    @Test func addressesThatIOSWouldBlockAreSaidAtOnce() {
        for fine in ["192.168.1.10:25600", "http://10.0.0.2", "nas:25600", "http://nas", "http://nas.local:25600", "[fd00::1]:25600", "https://comics.example.com", "comics.example.com", ""] {
            #expect(Servers.problem(fine) == nil, "\(fine)")
        }
        for blocked in ["http://comics.example.com", "nas.lan:25600", "HTTP://server.home"] { #expect(Servers.problem(blocked) != nil, "\(blocked)") }
    }

    @Test func aServerIsCalledByItsAddress() {
        #expect(Servers.name("http://192.168.1.10:25600") == "192.168.1.10:25600")
        #expect(Servers.name("https://comics.example.com/komga") == "comics.example.com/komga")
    }

    @MainActor @Test func whatCannotBeReachedIsNotKept() async throws {
        let secrets = MemorySecrets()
        let servers = Servers(client: try CoreClient.inMemory(), secrets: secrets)
        let failure = await servers.add("127.0.0.1:1", .apiKey(key: "k"))
        #expect(failure?.contains("can’t be reached") == true)
        #expect(servers.all.isEmpty && secrets.load("http://127.0.0.1:1") == nil)
    }
}
