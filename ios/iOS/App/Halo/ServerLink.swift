import Foundation
import Security

/// The keys of the user's own servers. They stay in this phone's Keychain, and
/// each goes only to the server it was saved for.
enum ServerKey {
    private static func query(_ kind: OwnServer.Kind) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: (Bundle.main.bundleIdentifier ?? "Halo") + "." + kind.rawValue,
         kSecAttrAccount as String: "key"]
    }
    static func read(_ kind: OwnServer.Kind) -> String {
        var q = query(kind)
        q[kSecReturnData as String] = true
        var item: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &item) == errSecSuccess, let data = item as? Data else { return "" }
        return String(data: data, encoding: .utf8) ?? ""
    }
    /// An empty key removes the saved one.
    static func write(_ key: String, _ kind: OwnServer.Kind) throws {
        let gone = SecItemDelete(query(kind) as CFDictionary)
        guard gone == errSecSuccess || gone == errSecItemNotFound else { throw GlideError.account("Unlock your phone to change the key.") }
        guard !key.isEmpty else { return }
        let fields: [String: Any] = [kSecValueData as String: Data(key.utf8),
                                     kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly]
        guard SecItemAdd(query(kind).merging(fields) { _, new in new } as CFDictionary, nil) == errSecSuccess else {
            throw GlideError.account("Unlock your phone to save the key.")
        }
    }
}

/// A redirect could carry the key and the screen to another host, so none is followed.
final class StayPut: NSObject, URLSessionTaskDelegate, Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}

enum ServerLink {
    static let http = URLSession(configuration: .ephemeral, delegate: StayPut(), delegateQueue: nil)
    static func request(_ address: String, _ path: String, key: String, body: [String: Any]? = nil, timeout: Double = 8) throws -> URLRequest {
        guard let clean = OwnServer.clean(address), let url = URL(string: clean + path) else { throw URLError(.badURL) }
        var request = URLRequest(url: url, timeoutInterval: timeout)
        if !key.isEmpty { request.setValue("Bearer " + key, forHTTPHeaderField: "Authorization") }
        if let body {
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
        }
        return request
    }
    /// The names of the models a server offers.
    static func models(_ address: String, key: String) async throws -> [String] {
        let (data, response) = try await http.data(for: request(address, "/models", key: key))
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard status == 200 else { throw GlideError("HTTP \(status).") }
        guard data.count < 1_048_576, let names = OwnServer.names(data) else { throw GlideError("It didn’t answer with a list.") }
        return names
    }
    /// `each` gets the answer as far as it has arrived. What a server says about a refusal can repeat the request, so it is never kept.
    @MainActor static func answer(_ request: URLRequest, by http: URLSession, each: (ServerAnswer) -> Void = { _ in }) async throws -> ServerAnswer {
        let (bytes, response) = try await http.bytes(for: request)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard status == 200 else { throw ServerAnswer.Trouble(status: status) }
        var answer = ServerAnswer()
        for try await line in bytes.lines {
            try answer.take(line)
            each(answer)
        }
        try answer.finish()
        each(answer)
        return answer
    }
    /// A short text as sound, or nil when the iPhone should read it.
    // ponytail: waits for the whole sound. Play it as it arrives if long answers start late.
    static func speech(_ text: String, by server: OwnServer, key: String) async -> [Float]? {
        guard server.speaks, let request = try? request(server.address, "/audio/speech", key: key, body: server.speech(text), timeout: 6),
              let (data, response) = try? await http.data(for: request),
              let reply = response as? HTTPURLResponse, reply.statusCode == 200, OwnServer.isSound(reply.value(forHTTPHeaderField: "Content-Type")) else { return nil }
        let sound = OwnServer.samples(data)
        return sound.isEmpty ? nil : sound
    }
}
