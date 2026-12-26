// Changed for Halo from Mobile Dive (Apache 2.0). See ios/NOTICE.
import Foundation

/// Who runs the phone.
enum Brain: String, CaseIterable, Sendable {
    /// Skydive is one OpenAI model that listens, watches and acts. With `own`,
    /// this iPhone listens and a model on the user's server does the work.
    // ponytail: one choice for both parts. Android's two choices follow with Halo's own call.
    case skydive, own
    private static let slot = "brain"
    static var chosen: Self {
        get { UserDefaults.standard.string(forKey: slot).flatMap(Self.init) ?? .skydive }
        set { UserDefaults.standard.set(newValue.rawValue, forKey: slot) }
    }
    var routed: Bool { self == .own }
    /// As on Android's Providers page.
    var title: String { routed ? "Self-hosted" : "ChatGPT" }
    /// What the app calls it in a sentence or on a button.
    var name: String { "Halo" }
    var account: String { routed ? "your server" : "ChatGPT" }
}
