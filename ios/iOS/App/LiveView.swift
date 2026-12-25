// Changed for Halo from Mobile Dive (Apache 2.0). See ios/NOTICE.
import AVFAudio
import SwiftUI
import UIKit

/// A single owner-initiated path from local setup to live sharing. Opening a
/// sheet, closing Safari or returning from Settings never starts a session.
struct LiveView: View {
    @ObservedObject var model: FlightLive
    @ObservedObject var setup: FlightModel
    @Environment(\.scenePhase) private var scene
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var sheet: Panel?
    @State private var page: AuthorizationPage?
    @State private var afterSheet: SettingsStep?
    @State private var showTest = false
    #if DEBUG
    @State private var reading = false
    #endif
    @AppStorage("flight.completedSetup") private var completedSetup = false
    @AppStorage("halo.welcomed") private var welcomed = false
    @State private var pendingCheck = false
    @State private var draft = ""
    /// Whole spins of the ring, one for each tap.
    @State private var turns = 0.0
    @FocusState private var writing: Bool
    @State private var micDenied = AVAudioApplication.shared.recordPermission == .denied

    private enum Panel: String, Identifiable {
        case settings = "Settings"
        case help = "How it works"
        case server = "Connect your server"
        var id: String { rawValue }
    }

    private var idle: Bool {
        model.phase == .idle && !model.signingIn && !setup.busy && !setup.pairing
    }
    private var shouldCheck: Bool {
        setup.paired && !model.signedIn && !model.readyForLogin
    }
    private var guided: Bool {
        guard !live else { return false }
        if model.supportStep != .idle { return true }
        guard model.phase == .idle || model.checking else { return false }
        return !completedSetup || !setup.paired || !model.signedIn || model.needsPairing || setup.repairSuggested
    }
    /// The first pages, once and only before pairing.
    private var welcoming: Bool { guided && idle && (again || !welcomed && !setup.paired && setup.fault == nil && model.fault == nil) }
    /// The user asked for the setup once more.
    @State private var again = false
    private var live: Bool { model.phase == .live }
    private var interrupted: Bool { idle && model.fault != nil }
    private var level: Double {
        model.level.isFinite ? max(0, min(1, Double(model.level))) : 0
    }
    private var covered: Bool { sheet != nil || page != nil || showTest }
    private var paused: Bool { covered || scene != .active }
    private var answer: String? {
        guard idle, setup.paired, model.signedIn, !interrupted, !micDenied,
            let text = model.lastAnswer, !text.isEmpty
        else { return nil }
        return text
    }
    /// What Skydive said last, while the call is open.
    private var said: String? {
        guard live, model.ask == nil, let text = model.lastAnswer, !text.isEmpty else { return nil }
        return text
    }
    private func send() {
        let words = draft.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !words.isEmpty, model.reply(words) else { return }
        draft = ""
        writing = false
    }
    /// Set up, between calls, with nothing to fix.
    private var settled: Bool {
        idle && !interrupted && setup.paired && model.signedIn && !micDenied
    }
    private var elapsed: String {
        String(format: "%d:%02d", model.activeSeconds / 60, model.activeSeconds % 60)
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if !welcoming { header.padding(.horizontal, 18).padding(.top, 6) }
                if welcoming {
                    HaloWelcome { withAnimation(reduced ? nil : .smooth(duration: 0.32)) { welcomed = true; again = false } }
                } else if guided {
                    FlightGuide(
                        model: model, device: setup, covered: covered,
                        finish: {
                            pendingCheck = false
                            model.dismissError()
                            completedSetup = true
                        }, test: { showTest = true }, server: { sheet = .server })
                } else {
                    ScrollView {
                        VStack(spacing: 32) {
                            orb
                            message
                            if typeSize.isAccessibilitySize { disclosure }
                        }
                        .frame(maxWidth: 390).frame(maxWidth: .infinity)
                        .padding(.horizontal, 22).padding(.vertical, 18)
                    }
                    .scrollBounceBehavior(.basedOnSize)
                    .defaultScrollAnchor(.center, for: .alignment)
                    VStack(spacing: 14) {
                        action
                        if !typeSize.isAccessibilitySize { disclosure }
                    }
                    .frame(maxWidth: 370)
                    .padding(.horizontal, 22).padding(.top, 8).padding(.bottom, 16)
                }
            }
            .multilineTextAlignment(.center)
            .foregroundStyle(FlightPalette.ink)
            .background { FlightSky() }
            .animation(reduced ? nil : .smooth(duration: 0.32), value: model.phase)
            .toolbar(.hidden, for: .navigationBar)
            // The touch probe requires its window's root controller to be free
            // of presented controllers. Push it only after the sheet is gone.
            .navigationDestination(isPresented: $showTest) {
                FlightView(model: setup)
                    .navigationTitle("Test one tap")
                    .navigationBarTitleDisplayMode(.inline)
                    .navigationBarBackButtonHidden(setup.busy || setup.pairing)
                    .toolbar(.visible, for: .navigationBar)
            }
        }
        .preferredColorScheme(.dark)
        .tint(FlightPalette.action)
        .sheet(item: $sheet, onDismiss: finishSheet) { panel in
            Group {
                switch panel {
                case .settings:
                    SettingsPage(
                        paired: setup.paired, signedIn: model.signedIn, chatGPT: model.account.signedIn, canSignIn: setup.paired && (model.readyForLogin || model.brain.routed),
                        brain: model.brain, use: model.use, served: model.served,
                        go: { step in
                            afterSheet = step
                            sheet = nil
                        }, signOut: model.signOut, close: { sheet = nil })
                case .help: HelpPage { sheet = nil }
                case .server:
                    FlightPage(title: "Connect your server", id: "server.done", close: { sheet = nil }) {
                        ServerForm(kind: .answers) {
                            model.served()
                            sheet = nil
                        }
                    }
                }
            }
            .preferredColorScheme(.dark)
        }
        .onChange(of: setup.paired) { _, paired in
            model.pairingChanged()
            pendingCheck = paired
            completedSetup = false
            if paired { welcomed = true }
        }
        .onAppear {
            // Setup often ends in a restart. Pick it up where it stopped.
            if setup.paired && !completedSetup { pendingCheck = true }
            // Paired before there were first pages.
            if setup.paired { welcomed = true }
        }
        .onChange(of: setup.pairingRevision) { _, _ in
            // A successful replacement keeps paired == true. It must still
            // invalidate the previous session and verify the new trust.
            model.pairingChanged()
            completedSetup = false
            pendingCheck = true
        }
        .onChange(of: model.needsPairing) { _, needed in
            if needed { completedSetup = false }
        }
        .task(id: pendingCheck && scene == .active && idle && sheet == nil && !showTest) {
            guard pendingCheck, setup.paired, scene == .active, idle, sheet == nil, !showTest else { return }
            // Returning from Settings can produce more than one activation.
            do { try await Task.sleep(for: .milliseconds(350)) } catch { return }
            guard pendingCheck, setup.paired, scene == .active, idle, sheet == nil, !showTest,
                UIApplication.shared.isProtectedDataAvailable
            else { return }
            pendingCheck = false
            model.checkConnection()
        }
        .onChange(of: CallRequest.shared.asked != nil && scene == .active, initial: true) { _, waiting in
            if waiting, let action = CallRequest.shared.take() { Task { await pressed(action) } }
        }
        .onChange(of: model.supportStep) { _, step in
            if step == .offer { completedSetup = false }
        }
        .onChange(of: scene) { _, phase in
            if phase == .active { micDenied = AVAudioApplication.shared.recordPermission == .denied }
        }
        .onChange(of: model.account.browserURL) { _, url in
            page = url.map { AuthorizationPage(url: $0) }
        }
        .sheet(
            item: $page,
            onDismiss: {
                if model.account.browserURL != nil { model.cancelSignIn() }
            }
        ) { login in
            LoginSheet(url: login.url).ignoresSafeArea()
        }
        #if DEBUG
        .sheet(isPresented: $reading) { ReadingPage(live: model) }
        #endif
    }

    private var header: some View {
        HStack {
            tool(.settings, "gearshape")
            Spacer(minLength: 4)
            HStack(spacing: 5) {
                HaloMark().frame(width: 30, height: 30).accessibilityHidden(true)
                Text("Halo").font(.title3.weight(.bold)).tracking(-0.65)
                    .lineLimit(1).minimumScaleFactor(0.72).accessibilityAddTraits(.isHeader)
            }.padding(.trailing, 5)
            Spacer(minLength: 4)
            if guided && setup.paired && model.signedIn && model.supportStep != .offer && !model.needsPairing
                && !setup.repairSuggested
            {
                Button {
                    pendingCheck = false
                    model.dismissError()
                    completedSetup = true
                } label: {
                    Image(systemName: "xmark").font(.system(size: 16, weight: .semibold)).frame(
                        width: 46, height: 46)
                }.buttonStyle(.plain).glassEffect(.regular.interactive(), in: Circle())
                    .disabled(!idle).opacity(idle ? 1 : 0).accessibilityHidden(!idle)
                    .accessibilityLabel("Close setup").accessibilityIdentifier("flight.skip")
            } else {
                tool(.help, "questionmark")
            }
        }.dynamicTypeSize(...DynamicTypeSize.xxxLarge)
    }
    private func tool(_ panel: Panel, _ icon: String) -> some View {
        Button {
            sheet = panel
        } label: {
            Image(systemName: icon).font(.system(size: 18, weight: .medium)).frame(width: 46, height: 46)
        }
        .buttonStyle(.plain).glassEffect(.regular.interactive(), in: Circle())
        .disabled(!idle).opacity(idle ? 1 : 0).accessibilityHidden(!idle)
        .accessibilityLabel(panel.rawValue)
        .accessibilityIdentifier(panel == .settings ? "flight.settings" : "flight.help")
    }
    @ViewBuilder private var orb: some View {
        if model.phase == .sharing { HaloScene(kind: .share, paused: covered).frame(height: typeSize.isAccessibilitySize ? 130 : 200) } else { ring }
    }
    private var ring: some View {
        let size: CGFloat = typeSize.isAccessibilitySize ? 120 : answer != nil || interrupted ? 160 : live && (said != nil || model.ask != nil) ? 140 : 236
        return FlightCloud(
            symbol: interrupted ? "exclamationmark" : nil,
            level: level, live: live, moving: !idle, paused: paused
        )
        .frame(width: size, height: size)
        .contentShape(Circle())
        .rotationEffect(.degrees(turns * 360))
        .onTapGesture {
            reset()
            withAnimation(reduced ? nil : .spring(duration: 0.7, bounce: 0.32)) { turns += 1 }
        }
        .sensoryFeedback(.impact(weight: .light), trigger: turns)
        .padding(.bottom, 10)
    }
    /// Put away the last answer, error or check and return to "Ready when you are".
    private func reset() {
        guard idle else { return }
        withAnimation(reduced ? nil : .smooth(duration: 0.32)) { model.clear() }
    }

    private var headline: String {
        if setup.pairing || setup.busy { return setup.title }
        if model.signingIn { return "Finish signing in" }
        switch model.phase {
        case .idle:
            if interrupted, let fault = model.fault { return fault.title }
            if !setup.paired { return setup.title.isEmpty ? "Your iPhone, by voice" : setup.title }
            if model.checked { return "Controls verified" }
            if shouldCheck { return "Check iPhone controls" }
            if !model.signedIn { return "Connect your account" }
            if micDenied { return "Microphone is off" }
            return "Ready when you are"
        case .waking, .connecting: return model.checking ? "Checking controls" : "Warming up"
        case .sharing: return "Share your screen"
        case .live: return model.ask == nil ? "I’m listening" : "Allow this step?"
        case .testing: return "Checking controls"
        case .stopping: return model.status.isEmpty ? "Ending session" : "Warming up"
        }
    }
    private var detail: String {
        if setup.pairing || setup.busy { return setup.info }
        if model.signingIn { return "Return here after approving in Safari." }
        if interrupted { return model.fault?.message ?? "" }
        if !model.status.isEmpty && model.phase != .idle { return model.status }
        switch model.phase {
        case .idle:
            if !setup.paired {
                return setup.info.isEmpty
                    ? "Join trusted Wi-Fi. Pair this iPhone to let Halo tap, swipe and type." : setup.info
            }
            if shouldCheck { return "Check that iOS can open apps and handle taps before you sign in." }
            if !model.signedIn { return "This iPhone is ready. Connect your account to use Halo." }
            if micDenied { return "Allow microphone access for Halo in Settings." }
            if model.checked { return "Your iPhone is ready. The local VPN is off." }
            return "Say what you need when the Home Screen appears."
        case .sharing: return "Turn on Microphone, choose Share Entire Screen, then close the panel."
        case .live: return "Use any app while I work. Come back here to reply or stop."
        case .waking, .connecting: return "Keep Halo open."
        case .testing: return "Keep this screen visible."
        case .stopping: return "Closing the microphone and screen share."
        }
    }
    @ViewBuilder private var message: some View {
        VStack(spacing: 10) {
            if let answer {
                let long = answer.count > 140
                Text(verbatim: answer).font(long ? .body : .title2.weight(.semibold)).lineSpacing(long ? 4 : 0)
                    .multilineTextAlignment(long ? .leading : .center)
                    .textSelection(.enabled).privacySensitive()
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 24).padding(.vertical, 20)
                    .flightCard()
                    .accessibilityAction(named: "Clear answer", reset)
                    .accessibilityIdentifier("flight.answer")
            } else {
                Text(headline).font(.largeTitle.weight(.bold)).tracking(-1.15)
                    .accessibilityAddTraits(.isHeader)
                if let ask = model.ask, live {
                    consent(ask)
                } else if let said {
                    Text(verbatim: said).font(.title3.weight(.medium)).lineSpacing(3).privacySensitive()
                        .padding(.horizontal, 20).padding(.vertical, 16)
                        .flightCard()
                        .fixedSize(horizontal: false, vertical: true)
                        .accessibilityIdentifier("flight.said")
                } else if settled && !model.checked && !typeSize.isAccessibilitySize {
                    Text(detail).font(.body).foregroundStyle(FlightPalette.detail)
                        .lineLimit(1).minimumScaleFactor(0.6)
                } else {
                    Text(detail).font(.body).foregroundStyle(FlightPalette.detail).lineSpacing(2)
                        .frame(maxWidth: 324).fixedSize(horizontal: false, vertical: true)
                }
                if settled && !model.checked {
                    SpeakSwitch().multilineTextAlignment(.leading).flightCard(radius: 22)
                        .frame(maxWidth: 330).padding(.top, 14)
                }
                if interrupted, let fault = model.fault {
                    FaultSteps(fault: fault).padding(.top, 10)
                    HStack(spacing: 28) {
                        FaultDetailsButton(fault: fault, report: model.report)
                        Button("Dismiss", action: model.dismissError)
                            .buttonStyle(FlightTextButton()).accessibilityIdentifier("flight.dismiss")
                    }
                } else if live {
                    HStack(spacing: 7) {
                        Circle().fill(FlightPalette.sea).frame(width: 7, height: 7)
                        Text(elapsed).font(.subheadline.weight(.semibold).monospacedDigit())
                    }.padding(.vertical, 7).padding(.horizontal, 12)
                        .foregroundStyle(FlightPalette.sea).background(FlightPalette.card, in: Capsule())
                }
            }
        }
    }

    private func consent(_ ask: OwnerAsk) -> some View {
        VStack(spacing: 14) {
            Text(verbatim: ask.text).font(.title3.weight(.medium)).lineSpacing(3).privacySensitive()
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityIdentifier("flight.ask")
            HStack(spacing: 12) {
                Button("Don’t Allow") { model.allow(false) }.buttonStyle(FlightButton(.quiet))
                    .accessibilityIdentifier("flight.deny")
                Button("Allow") { model.allow(true) }.buttonStyle(FlightButton())
                    .accessibilityIdentifier("flight.allow")
            }
        }
        .padding(18)
        .flightCard()
    }
    private var answering: some View {
        HStack(spacing: 8) {
            TextField("Reply to \(model.brain.name)", text: $draft, axis: .vertical).lineLimit(1...4)
                .focused($writing).submitLabel(.send).multilineTextAlignment(.leading)
                .onChange(of: draft) { _, text in
                    if text.hasSuffix("\n") { send() }
                }
                .padding(.leading, 18).padding(.vertical, 12)
                .accessibilityIdentifier("flight.reply")
            Button(action: send) {
                Image(systemName: "arrow.up").font(.system(size: 16, weight: .bold)).foregroundStyle(.black)
                    .frame(width: 38, height: 38).background(FlightPalette.action, in: Circle())
                    .frame(width: 46, height: 46).contentShape(Circle())
            }
            .disabled(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            .opacity(draft.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? 0.35 : 1)
            .accessibilityLabel("Send").accessibilityIdentifier("flight.send").padding(.trailing, 4)
        }
        .background(FlightPalette.card, in: RoundedRectangle(cornerRadius: 26, style: .continuous))
        .overlay(RoundedRectangle(cornerRadius: 26, style: .continuous).stroke(FlightPalette.ink.opacity(0.1), lineWidth: 1))
    }

    @ViewBuilder private var action: some View {
        if live && model.ask == nil { answering }
        if !idle {
            primary(
                live ? "Stop \(model.brain.name)" : "Cancel", icon: live ? "stop.fill" : "xmark", id: "stop", secondary: true
            ) {
                if setup.pairing || setup.busy {
                    setup.stop()
                } else if model.signingIn {
                    model.cancelSignIn()
                } else {
                    model.stop()
                }
            }.disabled(model.phase == .stopping || model.supportStep == .installing)
        } else if interrupted, let fault = model.fault, fault.fix == .appSettings {
            primary("Open Settings", icon: "gearshape", id: "settings.open", perform: AppSettings.open)
        } else if interrupted, let fault = model.fault, fault.fix == .pair {
            primary("Pair again", icon: "link", id: "repair", perform: setup.pair)
        } else if interrupted, model.brain.routed, model.fault?.fix == .signIn {
            primary("Check your server", icon: "server.rack", id: "server") { sheet = .server }
        } else if !setup.paired {
            primary("Pair this iPhone", icon: "iphone", id: "pair", perform: setup.pair)
        } else if shouldCheck {
            primary("Check connection", icon: "checkmark.circle", id: "verify", perform: model.checkConnection)
        } else if !model.signedIn {
            primary("Connect \(model.brain.account)", icon: "arrow.up.right", id: "connect") {
                if model.brain.routed { sheet = .server } else { model.signIn() }
            }
        } else if micDenied {
            primary("Open Settings", icon: "gearshape", id: "microphone", perform: AppSettings.open)
        } else {
            Button(action: model.start) {
                Label(interrupted ? "Try again" : "Start talking", systemImage: interrupted ? "arrow.clockwise" : "mic.fill")
            }
            .buttonStyle(FlightButton(large: true)).accessibilityIdentifier("flight.start")
        }
    }
    private func primary(
        _ name: String, icon: String, id: String, secondary: Bool = false,
        perform: @escaping () -> Void
    ) -> some View {
        Button(action: perform) {
            HStack(spacing: 10) {
                Image(systemName: icon).foregroundStyle(
                    live ? .red : secondary ? FlightPalette.ink : .black
                )
                .accessibilityHidden(true)
                Text(name)
            }
        }
        .buttonStyle(FlightButton(secondary && !live ? .quiet : .primary))
        .accessibilityIdentifier("flight." + id)
    }
    private var disclosure: some View {
        Group {
            if idle && !setup.paired {
                Text("Setup uses a local VPN, which may disconnect yours.")
            } else if idle && shouldCheck {
                Text("This check uses a local VPN, which may disconnect yours.")
            } else if idle && !model.signedIn {
                if !model.brain.routed { Text("Independent app. Sign-in may say Codex.") }
            } else if idle && !micDenied {
                Text(model.brain.routed ? "Your server sees your screen and gets your words during a call."
                    : "OpenAI sees your screen and hears you during a call.")
            }
        }.font(.footnote).foregroundStyle(FlightPalette.detail).lineSpacing(2).frame(maxWidth: 325)
    }

    /// Control Center, the Action button or Siri. Unfinished setup just stays on screen.
    private func pressed(_ action: CallRequest.Action) async {
        if live {
            if action == .toggle { model.stop() }
            return
        }
        guard model.phase == .idle else { return }
        afterSheet = nil
        sheet = nil
        // A page may be closing, or the last call.
        for _ in 0..<50 where !(model.phase == .idle && UIApplication.shared.applicationState == .active) {
            do { try await Task.sleep(for: .milliseconds(100)) } catch { return }
        }
        guard !guided, idle, page == nil, !showTest else { return }
        model.start()
    }

    private func finishSheet() {
        let action = afterSheet
        afterSheet = nil
        guard scene == .active, UIApplication.shared.isProtectedDataAvailable,
            idle, !showTest, page == nil
        else { return }
        switch action {
        case .signIn: if model.brain.routed { sheet = .server } else { model.signIn() }
        case .chatGPT: model.signIn(.skydive)
        case .pair: setup.pair()
        case .guide:
            model.pairingChanged()
            completedSetup = false
        case .check: model.checkConnection()
        case .test: showTest = true
        case .reading:
            #if DEBUG
            reading = true
            #endif
            break
        case .forget: setup.forget()
        case .again:
            model.pairingChanged()
            completedSetup = false
            again = true
        case .erase:
            model.erase()
            if setup.paired { setup.forget() }
        case nil: break
        }
    }
}
