// Changed for Halo from Mobile Dive (Apache 2.0). See ios/NOTICE.
import SwiftUI
import UIKit

/// Each screen follows a real setup milestone. Only the owner can approve
/// pairing, the local VPN, installation or account access.
struct FlightGuide: View {
    @ObservedObject var model: FlightLive
    @ObservedObject var device: FlightModel
    /// A sheet is in front, so nothing has to move here.
    let covered: Bool
    let finish: () -> Void
    let test: () -> Void
    /// Opens the page for the user's own server, the other provider that works.
    let server: () -> Void
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.scenePhase) private var scene
    @State private var showingDetails = false
    @State private var recheck = false
    private var busy: Bool { device.pairing || device.busy || model.phase != .idle || model.signingIn }
    private var repair: Bool { model.needsPairing || device.repairSuggested }
    /// The latest failure from pairing, the tap test or the connection check.
    private var fault: FlightFault? { busy ? nil : device.fault ?? model.fault }
    private var report: String { device.fault != nil ? device.report : model.report }
    private var error: Bool { fault != nil }
    private var offer: Bool { model.supportStep == .offer && !busy && !error }
    private var verified: Bool { !repair && model.readyForLogin && !busy && !error }
    private var complete: Bool { verified && model.signedIn }
    private var step: Int { !device.paired || device.pairing || repair ? 1 : (verified ? 3 : 2) }
    /// What the user has to tap next, as a moving picture. The ring where nothing is.
    private var picture: HaloScene.Kind? {
        if error || offer || model.signingIn || model.supportStep.busy { return nil }
        if step == 1 { return .pair }
        // While it waits for Airplane Mode, the VPN is allowed already.
        return step == 2 && model.phase != .stopping && !(busy && model.restoreData) ? .vpn : nil
    }
    private var title: String {
        if device.pairing || device.busy { return device.title }
        if let fault { return fault.title }
        if repair && !busy { return "Pair this iPhone again" }
        if model.signingIn { return "Finish signing in" }
        if let t = model.supportStep.title { return t }
        if model.phase == .stopping { return model.status.isEmpty ? "Finishing up" : "Checking controls" }
        if model.phase != .idle { return "Checking controls" }
        if !device.paired { return device.title.isEmpty ? "Pair this iPhone" : device.title }
        if verified { return "Controls verified" }
        return "Check this iPhone"
    }
    private var subtitle: String {
        if device.pairing || device.busy { return device.info }
        if let fault { return fault.message }
        if repair && !busy {
            return
                "iOS didn’t accept the saved pairing. Pair again on Wi-Fi. Your provider stays connected."
        }
        if model.signingIn { return "Return here after approving in Safari." }
        if offer { return "One small download lets Halo tap, type and switch apps." }
        if busy, picture == .vpn { return "If iOS asks to add a VPN, tap Allow and enter your passcode. \(model.status)" }
        if busy { return model.status.isEmpty ? "Keep Halo open." : model.status }
        if !device.paired {
            return device.info.isEmpty
                ? "Stay on Wi-Fi and tap the button. Then choose Halo in Settings → Privacy & Security → Developer Mode."
                : device.info
        }
        if complete {
            return "Try a tap here, or finish setup and start talking to Halo."
        }
        if verified {
            return model.brain.routed ? "Connect your server to use Halo." : "Connect ChatGPT to use Halo."
        }
        return "You’re paired. If iOS asks to add a VPN, tap Allow and enter your passcode. It only connects this iPhone to itself."
    }
    private var note: String {
        if busy { return "" }
        if fault != nil { return "" }
        if repair { return "Approve Halo in Settings → Privacy & Security → Developer Mode." }
        let files = "Setup may download 20.5\u{00A0}MB and send device details to Apple."
        if !device.paired { return "Pairing stays on your iPhone. " + files }
        if offer { return "20.5 MB from GitHub or jsDelivr. Apple receives device details to approve setup." }
        if verified && !model.signedIn {
            return model.brain.routed ? "Your server needs a model that sees pictures and uses tools." : "Independent app. Sign-in may say Codex."
        }
        if complete { return "You’ll approve the mic and screen before each call." }
        return "It may disconnect another VPN. " + files
    }
    var body: some View {
        GeometryReader { bounds in
            let tight = bounds.size.height < 660 || type.isAccessibilitySize
            VStack(spacing: 0) {
                ScrollView {
                    VStack(spacing: 0) {
                        if let kind = picture {
                            HaloScene(kind: kind, paused: covered || showingDetails).id(kind)
                                .frame(height: tight ? 150 : 200).padding(.horizontal, 22).padding(.bottom, tight ? 18 : 28)
                        } else {
                            FlightCloud(
                                symbol: error ? "exclamationmark" : verified ? "checkmark" : nil,
                                moving: busy, paused: covered || showingDetails
                            )
                            .frame(height: error ? (tight ? 88 : 124) : tight ? 140 : min(230, bounds.size.height * 0.32))
                            .padding(.bottom, error ? 12 : tight ? 14 : 22)
                        }
                        if !model.supportStep.busy {
                            SetupSteps(step: step, finished: complete)
                        }
                        Text(title).font(.system(.title, design: .default, weight: .bold))
                            .tracking(-0.8).multilineTextAlignment(.center)
                            .lineLimit(nil).fixedSize(horizontal: false, vertical: true)
                            .accessibilityAddTraits(.isHeader).padding(.top, 20)
                            .padding(.horizontal, 18)
                        if let progress = model.supportStep.progress {
                            let value = model.checked ? 1 : progress
                            ProgressView(value: value)
                                .progressViewStyle(SetupTrack())
                                .accessibilityLabel("Setup progress")
                                .accessibilityIdentifier("flight.preparation.progress")
                                .frame(maxWidth: 230).padding(.horizontal, 28).padding(.top, 24)
                                .animation(reduced ? nil : .easeOut(duration: 0.23), value: value)
                        } else {
                            Text(subtitle).font(.body).foregroundStyle(FlightPalette.detail)
                                .lineSpacing(3).frame(maxWidth: 360).fixedSize(horizontal: false, vertical: true)
                                .padding(.horizontal, 30).padding(.top, 12)
                            if let fault {
                                FaultSteps(fault: fault).padding(.horizontal, 22).padding(.top, 20)
                            }
                            if device.pairing {
                                Text(
                                    "If iOS needs a restart, confirm Developer Mode after unlocking, then pair again."
                                )
                                .foregroundStyle(FlightPalette.detail).font(.subheadline).padding(.horizontal, 32)
                                .padding(.top, 18)
                            } else if busy {
                                ProgressView().tint(FlightPalette.action).padding(.top, 20)
                            }
                        }
                        if type.isAccessibilitySize { footer.padding(.top, 16) }
                    }
                    .padding(.vertical, 12).frame(maxWidth: .infinity)
                }
                .defaultScrollAnchor(.center, for: .alignment).scrollBounceBehavior(.basedOnSize)
                .id(step.description + title)
                VStack(spacing: 12) {
                    Group { if let fault {
                        HStack(spacing: 28) {
                            FaultDetailsButton(fault: fault, report: report)
                            if fault.fix == .appSettings {
                                Button("Try again") { device.paired ? check() : device.pair() }
                                    .accessibilityIdentifier("flight.recheck")
                            } else if device.paired && fault.fix != .retry && fault.fix != .prepare {
                                Button("Check again", action: check)
                                    .accessibilityIdentifier("flight.recheck")
                            }
                        }
                    } else if repair && !busy {
                        Button("Check again", action: check)
                            .accessibilityIdentifier("flight.recheck")
                    } else if complete {
                        Button("Test one tap", action: test).accessibilityIdentifier("flight.guide.tap")
                    } else if offer {
                        Button("Setup details") { showingDetails = true }
                            .accessibilityIdentifier("flight.details")
                    } }.buttonStyle(FlightTextButton())
                    mainButton
                    if !type.isAccessibilitySize { footer }
                }
                .frame(maxWidth: 370).padding(.horizontal, 22).padding(.top, 6).padding(.bottom, 16)
            }
            .animation(reduced ? nil : .easeInOut(duration: 0.36), value: step)
            .animation(reduced ? nil : .easeInOut(duration: 0.25), value: offer)
        }
        .multilineTextAlignment(.center)
        .sheet(
            isPresented: $showingDetails,
            onDismiss: {
                defer { recheck = false }
                if recheck && offer && scene == .active { model.checkConnection() }
            }
        ) {
            FlightPage(title: "Setup details", id: "flight.details.done", close: { showingDetails = false }) {
                FlightSection {
                    info("What it is", "iphone", .sky,
                        "Apple’s Developer Disk Image adds the controls Halo needs. Use it only if you’re authorized to use Apple’s developer tools.")
                    info("Where it comes from", "arrow.down", .mint,
                        "Halo downloads 20.5 MB over Wi-Fi from doronz88’s DeveloperDiskImage mirror on GitHub, or its copy on jsDelivr, and checks every file against Xcode 27C47. It downloads before starting the local VPN, so your own VPN stays on until then.")
                    info("What Apple receives", "lock.shield.fill", .lilac,
                        "For signing, Halo sends device identifiers directly to Apple. Your screen and microphone stay private during setup.")
                }
                Button("Check again") {
                    recheck = true
                    showingDetails = false
                }
                .buttonStyle(FlightButton(.quiet)).accessibilityIdentifier("flight.recheck")
            }
            .presentationDetents(type.isAccessibilitySize ? [.large] : [.fraction(0.62), .large])
        }
    }

    @ViewBuilder private var footer: some View {
        if !note.isEmpty {
            Text(note).font(.footnote).foregroundStyle(FlightPalette.detail)
                .lineSpacing(2).padding(.horizontal, 10).fixedSize(horizontal: false, vertical: true)
        }
    }
    private func info(_ title: LocalizedStringKey, _ icon: String, _ hue: FlightHue, _ copy: LocalizedStringKey) -> some View {
        FlightRow(title: title, note: copy, icon: icon, hue: hue).padding(.vertical, 3)
    }
    @ViewBuilder private var mainButton: some View {
        if busy {
            if model.supportStep == .installing || model.phase == .stopping {
                Color.clear.frame(height: 60).accessibilityHidden(true)
            } else {
                button("Cancel", "stop", secondary: true) {
                    if device.pairing || device.busy {
                        device.stop()
                    } else if model.signingIn {
                        model.cancelSignIn()
                    } else {
                        model.stop()
                    }
                }
            }
        } else if let fault, fault.fix != .none {
            switch fault.fix {
            case .pair: button("Pair again", "repair", action: device.pair)
            case .appSettings: button("Open Settings", "settings.open", action: AppSettings.open)
            case .signIn: accounts
            case .prepare where model.supportStep == .offer:
                button("Try again", "prepare", action: model.prepareControls)
            default:
                if device.paired { button("Try again", "verify", action: check) }
                else { button("Pair this iPhone", "pair", action: device.pair) }
            }
        } else if repair {
            button("Pair again", "repair", action: device.pair)
        } else if !device.paired {
            button("Pair this iPhone", "pair", action: device.pair)
        } else if offer {
            button("Download and install", "prepare", action: model.prepareControls)
        } else if !verified {
            button("Check connection", "verify", action: check)
        } else if !model.signedIn {
            accounts
        } else {
            button("Finish setup", "finish", action: finish)
            change
        }
    }
    /// Either provider is enough.
    @ViewBuilder private var accounts: some View {
        if model.brain.routed {
            button("Connect your server", "connect", action: server)
            change
        } else {
            button("Connect ChatGPT", "connect") { model.signIn() }
            change
        }
    }
    @ViewBuilder private var change: some View {
        if model.brain.routed { other("Use ChatGPT instead") { model.use(.skydive); model.signIn() } }
        else { other("Use your own server instead", action: server) }
    }
    private func other(_ label: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(label, action: action).font(.subheadline.weight(.medium)).foregroundStyle(FlightPalette.action)
            .buttonStyle(.plain).frame(minHeight: 44).contentShape(Rectangle())
            .accessibilityIdentifier("flight.connect.other")
    }
    private func check() {
        device.repairSuggested = false
        device.dismissFault()
        model.checkConnection()
    }
    private func button(_ label: String, _ id: String, secondary: Bool = false, action: @escaping () -> Void)
        -> some View
    {
        Button(action: action) {
            HStack(spacing: 10) {
                Text(label).font(.headline)
                if !secondary { Image(systemName: "arrow.right").font(.callout.bold()).accessibilityHidden(true) }
            }
        }.buttonStyle(FlightButton(secondary ? .quiet : .primary))
            .accessibilityIdentifier("flight." + id)
    }
}

/// The whole of setup at a glance, so nobody wonders how much is left.
private struct SetupSteps: View {
    let step: Int
    let finished: Bool
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        HStack(spacing: 8) {
            ForEach(Array(["Pair", "Check", "Connect"].enumerated()), id: \.element) { index, name in
                let done = finished || index + 1 < step, now = !finished && index + 1 == step
                if index > 0 {
                    Capsule().fill(FlightPalette.ink.opacity(done || now ? 0.35 : 0.12)).frame(width: 16, height: 2)
                }
                HStack(spacing: 6) {
                    ZStack {
                        Circle().fill(now ? FlightPalette.ink : done ? FlightPalette.sea : FlightPalette.ink.opacity(0.09))
                        if done { Image(systemName: "checkmark").font(.system(size: 10, weight: .heavy)).foregroundStyle(.black) }
                        else { Text("\(index + 1)").font(.system(size: 12, weight: .bold)).foregroundStyle(now ? .black : FlightPalette.detail) }
                    }
                    .frame(width: 22, height: 22)
                    if !type.isAccessibilitySize {
                        Text(name).font(.footnote.weight(.semibold)).foregroundStyle(now ? FlightPalette.ink : FlightPalette.detail)
                            .fixedSize()
                    }
                }
            }
        }
        .dynamicTypeSize(...DynamicTypeSize.xxLarge)
        .accessibilityElement(children: .ignore).accessibilityLabel(finished ? "Setup complete" : "Step \(step) of 3")
    }
}

/// Keep a single native progress element. The track itself is decoration.
private struct SetupTrack: ProgressViewStyle {
    func makeBody(configuration: Configuration) -> some View {
        let fraction = configuration.fractionCompleted ?? 0
        Capsule().fill(FlightPalette.ink.opacity(0.09))
            .overlay(alignment: .leading) {
                GeometryReader { track in
                    Capsule().fill(
                        LinearGradient(
                            colors: [FlightPalette.action, Color(red: 0.09, green: 0.71, blue: 0.82)],
                            startPoint: .leading, endPoint: .trailing)
                    )
                    .frame(width: track.size.width * fraction)
                }
            }
            .frame(height: 7)
    }
}
