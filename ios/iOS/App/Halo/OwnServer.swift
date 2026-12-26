import Foundation

/// One of the user's own OpenAI-compatible servers, as on Android. The key is
/// not in here: it stays in the Keychain, see `ServerKey`.
struct OwnServer: Codable, Equatable, Sendable {
    /// `answers` sees the screen and does the work. `speech` reads aloud.
    enum Kind: String, CaseIterable, Identifiable, Sendable { case answers = "halo.server", speech = "halo.voice-server"; var id: String { rawValue } }
    var address = "", model = ""
    /// Only for a server that speaks.
    var voice = ""
    var on = true
    /// Whether the model counts in pixels of the picture or in thousandths of it. The test finds out.
    var pixels = true

    var ready: Bool { !address.isEmpty && !model.isEmpty }
    var speaks: Bool { on && ready && !voice.isEmpty }
    /// GPT sends one step at a time, so its tap can carry the next ones along.
    var chains: Bool { model.lowercased().contains("gpt") }

    static func saved(_ kind: Kind, in store: UserDefaults = .standard) -> Self {
        store.data(forKey: kind.rawValue).flatMap { try? JSONDecoder().decode(Self.self, from: $0) } ?? Self()
    }
    func save(_ kind: Kind, in store: UserDefaults = .standard) {
        store.set(try? JSONEncoder().encode(self), forKey: kind.rawValue)
    }

    /// The base address, such as https://example.com/v1, or nil. Only https keeps the key and the screen private.
    static func clean(_ raw: String) -> String? {
        var text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        while text.hasSuffix("/") { text.removeLast() }
        for end in ["/chat/completions", "/audio/speech"] where text.hasSuffix(end) { text.removeLast(end.count) }
        guard let url = URLComponents(string: text), url.scheme == "https", let host = url.host, !host.isEmpty, url.url != nil,
              url.user == nil, url.password == nil, url.query == nil, url.fragment == nil else { return nil }
        return text
    }
    /// A saved key never goes to another server.
    static func same(_ one: String, _ other: String) -> Bool {
        guard let a = URLComponents(string: one), let b = URLComponents(string: other), let host = a.host, !host.isEmpty else { return false }
        return host.lowercased() == b.host?.lowercased() && (a.port ?? 443) == (b.port ?? 443)
    }
    /// The models in a server's answer to /models.
    static func names(_ data: Data) -> [String]? {
        guard let all = (try? JSONSerialization.jsonObject(with: data) as? [String: Any])?["data"] as? [[String: Any]] else { return nil }
        return Set(all.compactMap { $0["id"] as? String }.filter { !$0.isEmpty }).sorted()
    }
    /// Everything in a request but its words, picture and tools. Some models refuse
    /// a request with the last two, or use the limit up before they answer.
    func options(plain: Bool) -> [String: Any] {
        var body: [String: Any] = ["model": model, "stream": true, "tool_choice": "auto"]
        if !plain { body["max_tokens"] = 1000; body["reasoning_effort"] = "low" }
        return body
    }

    func speech(_ text: String) -> [String: Any] { ["model": model, "voice": voice, "input": text, "response_format": "pcm"] }
    /// An error page, or a format that wasn't asked for, would play as noise.
    static func isSound(_ type: String?) -> Bool {
        let parts = (type ?? "").lowercased().split(separator: ";").map { $0.trimmingCharacters(in: .whitespaces) }
        guard let kind = parts.first, ["audio/pcm", "audio/x-pcm", "audio/raw", "application/octet-stream", "binary/octet-stream"].contains(kind) else { return false }
        return !parts.contains { $0.hasPrefix("rate=") && $0 != "rate=24000" || $0.hasPrefix("channels=") && $0 != "channels=1" }
    }
    /// 16-bit samples as the player takes them.
    static func samples(_ pcm: Data) -> [Float] {
        let bytes = [UInt8](pcm)
        return stride(from: 0, to: bytes.count - bytes.count % 2, by: 2).map {
            Float(Int16(bitPattern: UInt16(bytes[$0]) | UInt16(bytes[$0 + 1]) << 8)) / 32_768
        }
    }
}
extension OwnServer {
    /// A field that a later version adds must not make what was saved unreadable.
    init(from decoder: Decoder) throws {
        let saved = try decoder.container(keyedBy: CodingKeys.self)
        self.init(address: try saved.decodeIfPresent(String.self, forKey: .address) ?? "", model: try saved.decodeIfPresent(String.self, forKey: .model) ?? "",
                  voice: try saved.decodeIfPresent(String.self, forKey: .voice) ?? "", on: try saved.decodeIfPresent(Bool.self, forKey: .on) ?? true,
                  pixels: try saved.decodeIfPresent(Bool.self, forKey: .pixels) ?? true)
    }
}
