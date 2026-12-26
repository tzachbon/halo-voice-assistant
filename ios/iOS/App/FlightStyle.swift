// Changed for Halo from Mobile Dive (Apache 2.0). See ios/NOTICE.
import SwiftUI

/// Halo's colors, the same as on Android: light on black, with violet for what can be tapped.
enum FlightPalette {
    static let ink = Color.white
    static let detail = Color(red: 0.70, green: 0.69, blue: 0.73)
    static let action = Color(red: 0.663, green: 0.545, blue: 1)
    static let sea = Color(red: 0.36, green: 0.87, blue: 0.78)
    static let card = Color(red: 0.114, green: 0.110, blue: 0.125)
}

struct FlightSky: View {
    var body: some View { Color.black.ignoresSafeArea().allowsHitTesting(false).accessibilityHidden(true) }
}

struct FlightButton: ButtonStyle {
    enum Tone { case primary, quiet }
    let tone: Tone
    /// For the one button that starts a call.
    let large: Bool
    init(_ tone: Tone = .primary, large: Bool = false) {
        self.tone = tone
        self.large = large
    }
    @Environment(\.isEnabled) private var enabled
    @Environment(\.accessibilityReduceMotion) private var reduced

    func makeBody(configuration: Configuration) -> some View {
        let quiet = tone == .quiet
        configuration.label
            .font(large ? .title3.weight(.semibold) : .headline).multilineTextAlignment(.center)
            .padding(.horizontal, 20).padding(.vertical, 14)
            .frame(maxWidth: .infinity, minHeight: large ? 64 : 60)
            .foregroundStyle(quiet ? FlightPalette.ink : .black)
            .background(quiet ? FlightPalette.card : FlightPalette.ink, in: Capsule())
            .overlay(Capsule().stroke(FlightPalette.ink.opacity(quiet ? 0.12 : 0), lineWidth: 1))
            .contentShape(Capsule())
            .scaleEffect(configuration.isPressed && !reduced ? 0.975 : 1)
            .opacity(!enabled ? 0.5 : configuration.isPressed ? 0.82 : 1)
            .animation(reduced ? nil : .smooth(duration: 0.17), value: configuration.isPressed)
            .dynamicTypeSize(...DynamicTypeSize.accessibility2)
    }
}

/// The smaller choice beside a main button.
struct FlightTextButton: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(.body.weight(.medium)).foregroundStyle(FlightPalette.action)
            .padding(.horizontal, 6).frame(minHeight: 44).contentShape(Rectangle())
            .opacity(configuration.isPressed ? 0.55 : 1)
    }
}

/// Halo's ring of light and fine grains. It moves gently at rest and swells with the voice.
struct FlightCloud: View {
    var symbol: String? = nil
    var level: Double = 0
    var live = false
    var moving = false
    var paused = false
    @State private var driver = VoiceLight()
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.displayScale) private var scale
    @Environment(\.scenePhase) private var scene

    var body: some View {
        let still = reduced || paused || scene != .active
        TimelineView(.animation(minimumInterval: 1 / 30, paused: still)) { clock in
            let light = driver.sample(time: clock.date.timeIntervalSinceReferenceDate, level: live ? level : moving ? 0.5 : 0,
                                      live: live || moving, paused: still, reduced: reduced)
            GeometryReader { space in
                let side = max(1, min(space.size.width, space.size.height))
                ZStack {
                    Color.white.colorEffect(ShaderLibrary.haloRing(.float(side), .float(scale), .float(light.elapsed),
                        // Without motion, the glow still shows that Halo hears the voice.
                        .float(reduced && live ? level : light.amplitude), .float(0), .float(min(300, max(40, (side * scale * 0.55).rounded())))))
                    if let symbol {
                        Image(systemName: symbol).font(.system(size: side * 0.2, weight: .bold, design: .rounded)).foregroundStyle(FlightPalette.ink)
                    }
                }
                .frame(width: side, height: side).frame(width: space.size.width, height: space.size.height)
            }
        }
        .accessibilityElement(children: .ignore).accessibilityLabel("Microphone level")
        .accessibilityValue("\(Int(level * 100)) percent").accessibilityHidden(!live)
    }
}
