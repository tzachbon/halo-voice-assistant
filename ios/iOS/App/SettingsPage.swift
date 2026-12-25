// Changed for Halo from Mobile Dive (Apache 2.0). See ios/NOTICE.
import AVFAudio
import SwiftUI
import UserNotifications

/// What to do once the page has closed. Setup needs the screen to itself.
enum SettingsStep { case signIn, chatGPT, pair, test, check, guide, forget, again, erase, reading }

enum ActionButton {
    static let steps = "In iPhone Settings, open Action Button, swipe to Controls and choose Halo. Press it from any app to start a call and again to end it. You can also say “Hey Siri, start Halo.”"
}

enum ControlButton {
    static let steps = "Open Control Center, tap +, then Add a Control and choose Halo. Press it from any app, choose Share Entire Screen and start talking. Press it again to end the call."
}

/// How answers sound. Kept on this phone.
enum SpeechChoice {
    static let speaks = "flight.speaks", better = "flight.betterVoice", listens = "flight.listensWhileSpeaking"
    static let pace = "halo.speed"
    /// The same three as on Android.
    enum Speed: String, CaseIterable, Identifiable {
        case slow, normal, fast
        var id: String { rawValue }
        var rate: Float { self == .slow ? 0.8 : self == .fast ? 1.3 : 1 }
        /// Apple's own voices speed up more than their number says.
        var spoken: Float { self == .slow ? 0.85 : self == .fast ? 1.12 : 1 }
    }
    static var speed: Speed { UserDefaults.standard.string(forKey: pace).flatMap(Speed.init) ?? .normal }
    static var aloud: Bool { UserDefaults.standard.bool(forKey: speaks) }
    /// The microphone stays open while Halo speaks.
    static var open: Bool { UserDefaults.standard.object(forKey: listens) as? Bool ?? true }
}

struct SettingsPage: View {
    let paired: Bool
    let signedIn: Bool
    let chatGPT: Bool
    let canSignIn: Bool
    let brain: Brain
    let use: (Brain) -> Void
    /// The user saved a server.
    let served: () -> Void
    let go: (SettingsStep) -> Void
    let signOut: () -> Void
    let close: () -> Void
    @Environment(\.scenePhase) private var scene
    @State private var microphone = AVAudioApplication.shared.recordPermission
    @State private var alerts: UNAuthorizationStatus?
    @State private var open: Panel?
    @State private var memory = HaloMemory.saved()
    private enum Panel: String, Identifiable { case providers, memory, workflows; var id: String { rawValue } }
    @AppStorage(ControlVPN.key) private var switchVPN = ControlVPN.defaultValue
    /// iOS hasn't asked yet, or hasn't said.
    private var unknown: Bool { alerts == nil || alerts == .notDetermined }

    var body: some View {
        FlightPage(title: "Settings", close: close) {
            SettingsSummary(paired: paired, signedIn: signedIn, muted: microphone == .denied, brain: brain)
            // The same groups, names and order as on Android. What only an iPhone has comes with "On this iPhone".
            SettingsVoice(hears: brain.routed)
            FlightSection(title: "Answers") {
                Page(title: "Providers", note: "\(brain.title)", icon: "sparkles", hue: .lilac, id: "settings.providers") { open = .providers }
                Page(title: "Memory", note: "\(memory.notes.isEmpty ? "Empty" : memory.notes.count == 1 ? "1 note" : "\(memory.notes.count) notes")",
                    icon: "bookmark.fill", hue: .rose, id: "settings.memory") { open = .memory }
                Page(title: "Workflows", note: "\(memory.workflows.isEmpty ? "None" : "\(memory.workflows.count)")",
                    icon: "list.bullet.rectangle.fill", hue: .sky, id: "settings.workflows") { open = .workflows }
            }
            FlightSection(title: "On this iPhone") {
                Status(title: "This iPhone", icon: "iphone", hue: .sky, state: paired ? "Paired" : "Pair", good: paired,
                    id: "settings.pair") { go(.pair) }
                Status(title: "Microphone", note: microphone == .undetermined ? "iOS asks when you start your first call" : nil,
                    icon: "mic.fill", hue: .rose, state: microphone == .granted ? "On" : microphone == .denied ? "Turn on" : nil,
                    good: microphone == .granted ? true : microphone == .denied ? false : nil, leaves: true, id: "settings.mic",
                    action: AppSettings.open)
                Status(title: "Notifications", note: "So \(brain.name) can ask you things while you use other apps",
                    icon: "bell.fill", hue: .lilac,
                    state: alerts == .authorized ? "On" : unknown ? nil : "Turn on",
                    good: alerts == .authorized ? true : unknown ? nil : false, leaves: true, id: "notifications",
                    action: AppSettings.notifications)
                KeyboardChoice()
                DisclosureGroup { Text(ActionButton.steps) } label: {
                    FlightRow(title: "Action button", note: "Start a call with one press", icon: "button.programmable", hue: .sky)
                }
                .disclosureGroupStyle(FlightDisclosure()).accessibilityIdentifier("flight.action")
                DisclosureGroup { Text(ControlButton.steps) } label: {
                    FlightRow(title: "Control Center", note: "Start a call without leaving your app", icon: "switch.2", hue: .lilac)
                }
                .disclosureGroupStyle(FlightDisclosure()).accessibilityIdentifier("flight.control")
                Switch(title: "Replace another VPN", note: "For calls from Control Center", icon: "network", hue: .mint, on: $switchVPN)
            }
            SettingsAccount(paired: paired, signedIn: signedIn, brain: brain, go: go,
                connect: { go(canSignIn ? .signIn : paired ? .guide : .pair) }, signOut: signOut)
            if paired {
                FlightSection(title: "Something not working?",
                    footer: "Checks use a local VPN that may disconnect another VPN. No screen sharing or call.") {
                    Step(title: "Check connection", note: "See if this iPhone can be controlled", icon: "antenna.radiowaves.left.and.right",
                        hue: .sky, id: "check") { go(.check) }
                    Step(title: "Test one tap", note: "Watch Halo tap a target", icon: "hand.tap.fill", hue: .lilac, id: "test") { go(.test) }
                    #if DEBUG
                    Step(title: "Reading test", note: "See if Halo can read button names", icon: "text.viewfinder", hue: .mint, id: "reading") { go(.reading) }
                    #endif
                    Step(title: "Pair again", note: "If iOS stopped accepting this pairing", icon: "link", hue: .mint, id: "settings.repair") { go(.pair) }
                    Step(title: "Setup guide", note: "Go through setup from the start", icon: "list.bullet", hue: .rose, id: "guide") { go(.guide) }
                    Outside(title: "Fix a problem", note: "Look up a code such as MD-31", icon: "wrench.and.screwdriver.fill", hue: .sky,
                        link: FlightFault.guide)
                }
            } else {
                FlightSection(title: "Something not working?") {
                    Step(title: "Setup guide", note: "Go through setup from the start", icon: "list.bullet", hue: .rose, id: "guide") { go(.guide) }
                    Outside(title: "Fix a problem", note: "Look up a code such as MD-31", icon: "wrench.and.screwdriver.fill", hue: .sky,
                        link: FlightFault.guide)
                }
            }
            FlightSection(title: "About") {
                Outside(title: "Halo on GitHub", note: "Code, help and privacy", icon: "chevron.left.forwardslash.chevron.right", hue: .sky,
                    link: URL(string: "https://github.com/tzachbon/halo-voice-assistant")!)
                Outside(title: "Built on Mobile Dive", note: "By PallavAg, Apache 2.0", icon: "heart.fill", hue: .lilac,
                    link: URL(string: "https://github.com/PallavAg/mobile-dive")!)
            }
            Text("Halo \(Bundle.main.version)").font(.footnote).foregroundStyle(FlightPalette.detail)
                .frame(maxWidth: .infinity).textSelection(.enabled)
        }
        .sheet(item: $open, onDismiss: { memory = .saved() }) { panel in
            switch panel {
            case .providers: ProvidersPage(brain: brain, chatGPT: chatGPT, use: use, served: served, signIn: { go(.chatGPT) }) { open = nil }
            case .memory: MemoryPage { open = nil }
            case .workflows: WorkflowsPage { open = nil }
            }
        }
        .task(id: scene) {
            guard scene == .active else { return }
            microphone = AVAudioApplication.shared.recordPermission
            alerts = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        }
    }
}

/// The one answer most people open this page for.
private struct SettingsSummary: View {
    let paired: Bool
    let signedIn: Bool
    let muted: Bool
    let brain: Brain
    private var words: (title: LocalizedStringKey, note: LocalizedStringKey) {
        if !paired { return ("Set up this iPhone", "Pair it on Wi-Fi, then connect \(brain.account).") }
        if !signedIn { return ("Almost ready", "Connect \(brain.account) to start talking.") }
        if muted { return ("\(brain.name) can’t hear you", "Turn on the microphone to start talking.") }
        return ("Ready to go", "Start a call and say what you need.")
    }
    var body: some View {
        HStack(spacing: 16) {
            FlightCloud(symbol: paired && signedIn && !muted ? "checkmark" : nil, paused: true).frame(width: 84, height: 84)
            VStack(alignment: .leading, spacing: 3) {
                Text(words.title).font(.title2.weight(.bold)).tracking(-0.6).accessibilityAddTraits(.isHeader)
                Text(words.note).font(.subheadline).foregroundStyle(FlightPalette.detail)
            }
            .fixedSize(horizontal: false, vertical: true)
        }
        .padding(.horizontal, 6).padding(.top, 4)
    }
}

/// Something that is either in order or one tap from it.
private struct Status: View {
    let title: LocalizedStringKey
    var note: LocalizedStringKey?
    let icon: String
    let hue: FlightHue
    let state: LocalizedStringKey?
    /// Nil while there is nothing to say yet.
    let good: Bool?
    var leaves = false
    let id: String
    let action: () -> Void

    private var row: some View {
        FlightRow(title: title, note: good == true ? nil : note, icon: icon, hue: hue) {
            if let state {
                HStack(spacing: 6) {
                    if good == true { Image(systemName: "checkmark.circle.fill").accessibilityHidden(true) }
                    Text(state)
                    if good == false { RowArrow(leaves: leaves) }
                }
                .font(.subheadline.weight(.medium)).foregroundStyle(good == true ? FlightPalette.sea : FlightPalette.action)
            }
        }
    }
    var body: some View {
        if good == false {
            Button(action: action) { row }.buttonStyle(RowButton()).accessibilityIdentifier("flight." + id)
        } else {
            row.accessibilityElement(children: .combine)
        }
    }
}

private struct KeyboardChoice: View {
    @AppStorage(TypingLayout.preference) private var selected = TypingLayout.defaultID
    @State private var choosing = false
    @State private var query = ""

    var body: some View {
        Button { choosing = true } label: {
            FlightRow(title: "Keyboard", note: LocalizedStringKey(TypingLayout.selected(selected).name),
                      icon: "keyboard", hue: .sky) { RowArrow() }
        }
        .buttonStyle(RowButton()).accessibilityIdentifier("flight.keyboard")
        .sheet(isPresented: $choosing, onDismiss: { query = "" }) {
            NavigationStack {
                List {
                    Section {
                        choice(.screen)
                    } footer: {
                        Text("Taps the keys you see. Slower, but works in any language.")
                    }
                    Section("Match your iPhone’s keyboard") {
                        ForEach(TypingLayout.layouts.filter {
                            query.isEmpty || $0.name.localizedStandardContains(query) || $0.id.hasPrefix(query.lowercased())
                        }) { choice($0) }
                    }
                }
                .navigationTitle("Keyboard")
                .searchable(text: $query, prompt: "Find a layout")
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { choosing = false } } }
            }
        }
    }

    private func choice(_ layout: TypingLayout) -> some View {
        Button {
            selected = layout.id
            choosing = false
        } label: {
            HStack {
                Text(verbatim: layout.name).foregroundStyle(.primary)
                Spacer()
                if layout.id == selected { Image(systemName: "checkmark") }
            }
        }
        .accessibilityAddTraits(layout.id == selected ? .isSelected : [])
    }
}

private struct SettingsVoice: View {
    /// This iPhone turns the voice into text, so it needs to know the language.
    let hears: Bool
    @AppStorage(SpeechChoice.pace) private var pace = SpeechChoice.Speed.normal.rawValue
    @AppStorage(SpeechChoice.speaks) private var speaks = false
    @AppStorage(SpeechChoice.listens) private var listens = true
    var body: some View {
        FlightSection(title: "Voice") {
            if hears { HearsRow() }
            SpeakSwitch()
            if speaks {
                Switch(title: "Listen while speaking", note: "Talk over the answers any time", icon: "ear.fill", hue: .rose, on: $listens)
                FlightRow(title: "Speaking speed", icon: "gauge.with.needle.fill", hue: .lilac) {
                    Picker("Speaking speed", selection: $pace) {
                        ForEach(SpeechChoice.Speed.allCases) { Text($0.rawValue.capitalized).tag($0.rawValue) }
                    }
                    .labelsHidden().pickerStyle(.menu).tint(FlightPalette.action).accessibilityIdentifier("settings.speed")
                }
            }
        }
    }
}

/// Turning it on gets the voice ready. Nobody has to decide about that.
struct SpeakSwitch: View {
    @AppStorage(SpeechChoice.speaks) private var speaks = false
    private let voice = BetterVoice.shared
    var body: some View {
        Switch(title: "Speak replies", note: speaks ? LocalizedStringKey(voice.note) : "Hear the answers",
            icon: speaks ? "speaker.wave.2.fill" : "speaker.slash.fill", hue: .mint, on: $speaks)
            .monospacedDigit()
            .accessibilityIdentifier("flight.speak")
            .task(id: speaks) { if speaks { voice.get() } }
    }
}

struct Switch: View {
    let title: LocalizedStringKey
    let note: LocalizedStringKey
    let icon: String
    let hue: FlightHue
    @Binding var on: Bool
    var body: some View {
        FlightRow(title: title, note: note, icon: icon, hue: hue) {
            Toggle(title, isOn: $on).labelsHidden().tint(FlightPalette.sea)
        }
    }
}

private struct Page: View {
    let title: LocalizedStringKey
    let note: LocalizedStringKey
    let icon: String
    let hue: FlightHue
    let id: String
    let action: () -> Void
    var body: some View {
        Button(action: action) { FlightRow(title: title, note: note, icon: icon, hue: hue) { RowArrow() } }
            .buttonStyle(RowButton()).accessibilityIdentifier(id)
    }
}

private struct Step: View {
    let title: LocalizedStringKey
    let note: LocalizedStringKey
    let icon: String
    let hue: FlightHue
    let id: String
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            FlightRow(title: title, note: note, icon: icon, hue: hue) { RowArrow() }
        }
        .buttonStyle(RowButton()).accessibilityIdentifier("flight." + id)
    }
}

private struct Outside: View {
    let title: LocalizedStringKey
    var note: LocalizedStringKey?
    let icon: String
    let hue: FlightHue
    let link: URL
    var body: some View {
        Link(destination: link) {
            FlightRow(title: title, note: note, icon: icon, hue: hue) { RowArrow(leaves: true) }
        }
        .buttonStyle(RowButton())
    }
}

private struct SettingsAccount: View {
    let paired: Bool
    let signedIn: Bool
    let brain: Brain
    let go: (SettingsStep) -> Void
    let connect: () -> Void
    let signOut: () -> Void
    @State private var leaving = false
    @State private var removing = false
    @State private var resetting = false
    var body: some View {
        FlightSection(title: "Account",
            footer: brain.routed ? "Halo is an independent app."
                : "Calls use your ChatGPT allowance. Halo is an independent app. Its experimental sign-in may appear as Codex.") {
            Status(title: brain.routed ? "Your server" : "ChatGPT", icon: "person.fill", hue: .mint, state: signedIn ? (brain.routed ? "Ready" : "Signed in") : "Connect",
                good: signedIn, id: "account", action: connect)
            Outside(title: "Privacy", note: "What is shared, and with whom", icon: "hand.raised.fill", hue: .lilac,
                link: URL(string: "https://github.com/tzachbon/halo-voice-assistant/tree/main/ios#what-it-shares")!)
            if signedIn, !brain.routed {
                Button { leaving = true } label: {
                    FlightRow(title: "Sign out", icon: "rectangle.portrait.and.arrow.right", hue: .rose)
                }
                .buttonStyle(RowButton()).accessibilityIdentifier("flight.logout")
                .confirmationDialog("Sign out of ChatGPT?", isPresented: $leaving, titleVisibility: .visible) {
                    Button("Sign out", role: .destructive, action: signOut)
                }
            }
            if paired {
                Button { removing = true } label: {
                    FlightRow(title: "Remove pairing", icon: "link", hue: .rose)
                }
                .buttonStyle(RowButton()).accessibilityIdentifier("flight.forget")
                .confirmationDialog("Remove the pairing and local VPN?", isPresented: $removing, titleVisibility: .visible) {
                    Button("Remove pairing", role: .destructive) { go(.forget) }
                } message: {
                    Text("Halo can’t control this iPhone until you pair again.")
                }
            }
            Button { resetting = true } label: {
                FlightRow(title: "Reset Halo", icon: "arrow.counterclockwise", hue: .rose)
            }
            .buttonStyle(RowButton()).accessibilityIdentifier("settings.reset")
            .confirmationDialog("Reset Halo", isPresented: $resetting, titleVisibility: .visible) {
                Button("Run setup again") { go(.again) }
                Button("Erase everything", role: .destructive) { go(.erase) }
            } message: {
                Text("Run setup again keeps your sign-in, memory and settings.\n\nErase everything makes Halo like new. You pair and connect again. This can’t be undone.")
            }
        }
    }
}

private extension Bundle {
    var version: String {
        let read = { (key: String) in self.object(forInfoDictionaryKey: key) as? String ?? "" }
        return "\(read("CFBundleShortVersionString")) (\(read("CFBundleVersion")))"
    }
}
