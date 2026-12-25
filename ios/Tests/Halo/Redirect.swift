import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif

/// A redirect must not carry the key and the screen to another host. Against a server on this computer.
@main enum RedirectChecks {
    static func main() async throws {
        let start = URL(string: "http://127.0.0.1:\(CommandLine.arguments[1])/start")!
        func ends(_ http: URLSession) async throws -> [String] {
            var paths = [try await http.data(for: URLRequest(url: start)).1.url!.path]
            #if canImport(Darwin)
            paths.append(try await http.bytes(for: URLRequest(url: start)).1.url!.path)
            #endif
            return paths
        }
        let followed = try await ends(URLSession(configuration: .ephemeral))
        precondition(followed.allSatisfy { $0 == "/other" }, "The server doesn't redirect: \(followed)")
        let kept = try await ends(URLSession(configuration: .ephemeral, delegate: StayPut(), delegateQueue: nil))
        precondition(kept.allSatisfy { $0 == "/start" }, "A redirect was followed: \(kept)")
        print("Redirects aren't followed")
    }
}
