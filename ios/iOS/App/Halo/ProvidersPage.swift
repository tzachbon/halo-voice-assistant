import SwiftUI

/// Who should power Halo, with the names and texts of Halo for Android.
struct ProvidersPage: View {
    let brain: Brain
    /// Signed in to ChatGPT, also while the user's server is in use.
    let chatGPT: Bool
    let use: (Brain) -> Void
    let served: () -> Void
    /// Closes the settings and signs in. Leaving the sign-in goes back to the server.
    let signIn: () -> Void
    let close: () -> Void
    @State private var answers = OwnServer.saved(.answers)
    @State private var speech = OwnServer.saved(.speech)
    @State private var editing: OwnServer.Kind?

    var body: some View {
        FlightPage(title: "Providers", id: "providers.done", close: close) {
            VStack(alignment: .leading, spacing: 6) {
                Text("Who should power Halo?").font(.title2.weight(.bold)).tracking(-0.6).accessibilityAddTraits(.isHeader)
                Text("It sees your screen, does the work, listens and talks to you.").font(.subheadline).foregroundStyle(FlightPalette.detail)
            }
            .fixedSize(horizontal: false, vertical: true).padding(.horizontal, 6)
            VStack(spacing: 10) {
                Choice(title: "ChatGPT", note: "Uses your ChatGPT plan. Needs sign-in.", chosen: !brain.routed, id: "providers.chatgpt") {
                    if chatGPT || !answers.ready { use(.skydive) } else if brain.routed { signIn() }
                }
                Choice(title: "Self-hosted", note: "Uses your own server and key.", chosen: brain.routed, id: "providers.self") {
                    if answers.ready { use(.own) } else { editing = .answers }
                }
            }
            FlightSection(title: "Connections") {
                if !brain.routed {
                    FlightRow(title: "ChatGPT", icon: "person.fill", hue: .mint) {
                        Text(chatGPT ? "Signed in" : "Not signed in").font(.subheadline.weight(.medium)).foregroundStyle(FlightPalette.detail)
                    }
                } else {
                    row("Your server", answers.model, "Ready", "server.rack", .mint, .answers)
                    row("Voice server", speech.speaks ? speech.voice : "Your iPhone reads aloud", speech.speaks ? "Ready" : "Off", "waveform", .sky, .speech)
                }
            }
            Text(shared).font(.footnote).foregroundStyle(FlightPalette.detail).lineSpacing(2)
                .padding(.horizontal, 16).fixedSize(horizontal: false, vertical: true).accessibilityIdentifier("providers.shared")
            .navigationDestination(item: $editing) { kind in
                ChoicePage(title: kind == .answers ? "Connect your server" : "Connect your voice server") {
                    ServerForm(kind: kind) {
                        answers = .saved(.answers)
                        speech = .saved(.speech)
                        if kind == .answers { served() }
                        editing = nil
                    }
                }
            }
        }
    }
    private func row(_ title: LocalizedStringKey, _ note: String, _ state: LocalizedStringKey, _ icon: String, _ hue: FlightHue, _ kind: OwnServer.Kind) -> some View {
        Button { editing = kind } label: {
            FlightRow(title: title, note: "\(note)", icon: icon, hue: hue) {
                HStack(spacing: 6) { Text(state).font(.subheadline.weight(.medium)).foregroundStyle(FlightPalette.detail); RowArrow() }
            }
        }
        .buttonStyle(RowButton()).accessibilityIdentifier("providers." + (kind == .answers ? "server" : "voice"))
    }
    /// Someone can change who gets the screen with one tap, so it says who gets what.
    private var shared: LocalizedStringKey {
        brain.routed
            ? "Your server gets what you ask for as text, pictures of your screen, and what you saved under Memory and Workflows. Your iPhone turns your voice into text by itself. A voice server gets Halo’s English answers to read aloud."
            : "While in use, Halo shares your microphone, pictures of your screen, and what you saved under Memory and Workflows with ChatGPT."
    }
}

private struct Choice: View {
    let title: LocalizedStringKey
    let note: LocalizedStringKey
    let chosen: Bool
    let id: String
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(.headline)
                    Text(note).font(.footnote).foregroundStyle(FlightPalette.detail)
                }
                .fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: chosen ? "checkmark.circle.fill" : "circle").font(.title3)
                    .foregroundStyle(chosen ? FlightPalette.action : FlightPalette.detail.opacity(0.4))
            }
            .padding(.horizontal, 18).padding(.vertical, 14).contentShape(Rectangle())
            .flightCard()
            .overlay(RoundedRectangle(cornerRadius: 26, style: .continuous).stroke(FlightPalette.action.opacity(chosen ? 0.7 : 0), lineWidth: 1.5))
        }
        .buttonStyle(.plain).accessibilityAddTraits(chosen ? .isSelected : []).accessibilityIdentifier(id)
    }
}

/// The address, key and model of a server. It is tried once before it is used,
/// so a wrong key or model shows here and not in the middle of a session.
struct ServerForm: View {
    let kind: OwnServer.Kind
    let saved: () -> Void
    @State private var form = OwnServer()
    @State private var key = ""
    @State private var models = [String]()
    @State private var note: String?
    @State private var busy = false
    /// The test failed, and the user may know better.
    @State private var insist = false
    @State private var work: Task<Void, Never>?
    private var speaks: Bool { kind == .speech }
    private var old: OwnServer { .saved(kind) }
    /// The key just typed, or a saved one if it belongs to that server.
    private func key(for address: String) -> String {
        let typed = key.trimmingCharacters(in: .whitespacesAndNewlines)
        if !typed.isEmpty { return typed }
        for kind in [kind, .answers] where OwnServer.same(address, OwnServer.saved(kind).address) {
            let key = ServerKey.read(kind)
            if !key.isEmpty { return key }
        }
        return ""
    }

    var body: some View {
        FlightSection(footer: speaks
            ? "This server reads Halo’s English answers aloud, including names and messages. It works with servers that have OpenAI’s /audio/speech, such as Kokoro. Your iPhone reads other languages, and everything when the server can’t be reached."
            : "This server sees your screen and does the work. It needs an OpenAI-compatible /chat/completions, and a model that sees pictures and uses tools.", inset: 18) {
            field("Address, such as https://example.com/v1", text: $form.address, id: "server.address", web: true)
            SecureField(!key(for: form.address).isEmpty && key.isEmpty ? "API key (saved, leave empty to keep it)" : speaks ? "API key, if the server needs one" : "API key", text: $key)
                .textInputAutocapitalization(.never).autocorrectionDisabled().padding(.horizontal, 18).frame(minHeight: 54).accessibilityIdentifier("server.key")
            HStack {
                field("Model name", text: $form.model, id: "server.model")
                if !models.isEmpty {
                    Menu {
                        ForEach(models, id: \.self) { name in Button(name) { form.model = name } }
                    } label: { Label("Choose a model", systemImage: "chevron.up.chevron.down").labelStyle(.iconOnly).frame(width: 54, height: 54) }
                    .tint(FlightPalette.action).accessibilityIdentifier("server.models")
                }
            }
            if speaks { field("Voice, such as af_heart", text: $form.voice, id: "server.voice") }
        }
        .disabled(busy)
        .onAppear {
            form = old
            if form.address.isEmpty { form.address = OwnServer.saved(.answers).address }
        }
        .onDisappear { work?.cancel() }
        .onChange(of: form) { insist = false }
        .onChange(of: key) { insist = false }
        if let note {
            HStack(alignment: .top, spacing: 10) {
                if busy { ProgressView() }
                Text(note).font(.subheadline).frame(maxWidth: .infinity, alignment: .leading).accessibilityIdentifier("server.note")
            }
            .fixedSize(horizontal: false, vertical: true).padding(.horizontal, 16)
        }
        VStack(spacing: 8) {
            Button(insist ? "Save anyway" : "Save and use", action: save).buttonStyle(FlightButton()).accessibilityIdentifier("server.save")
            Button("Check and choose a model", action: check).buttonStyle(FlightTextButton()).accessibilityIdentifier("server.check")
            if speaks, old.speaks {
                Button("Use my iPhone’s voice") {
                    var off = old
                    off.on = false
                    off.save(.speech)
                    saved()
                }
                .buttonStyle(FlightTextButton()).accessibilityIdentifier("server.phone")
            }
        }
        .disabled(busy).frame(maxWidth: .infinity)
        Text("iOS turns off other VPNs, such as Tailscale, while Halo runs. So the server has to be reachable without one.")
            .font(.footnote).foregroundStyle(FlightPalette.detail).padding(.horizontal, 16).fixedSize(horizontal: false, vertical: true)
    }
    private func field(_ title: LocalizedStringKey, text: Binding<String>, id: String, web: Bool = false) -> some View {
        TextField(title, text: text).keyboardType(web ? .URL : .asciiCapable)
            .textInputAutocapitalization(.never).autocorrectionDisabled().padding(.horizontal, 18).frame(minHeight: 54).accessibilityIdentifier(id)
    }
    private func run(_ title: String, _ job: @escaping () async -> Void) {
        busy = true
        note = title
        work = Task {
            await job()
            busy = false
        }
    }
    private func check() {
        guard let address = OwnServer.clean(form.address) else { note = "Enter an https address first."; return }
        run("Checking…") {
            do {
                models = try await ServerLink.models(address, key: key(for: address))
                note = models.isEmpty ? "Connected, but the server lists no models. Type the name." : "Connected. \(models.count) \(models.count == 1 ? "model" : "models")."
            } catch {
                note = "Couldn’t read the models: \((error as? GlideError)?.message ?? "the server didn’t answer.") You can also type the name."
            }
        }
    }
    private func save() {
        var next = form
        next.model = form.model.trimmingCharacters(in: .whitespaces)
        next.voice = form.voice.trimmingCharacters(in: .whitespaces)
        next.on = true
        guard let address = OwnServer.clean(form.address), !next.model.isEmpty, !speaks || !next.voice.isEmpty else {
            note = speaks ? "Enter an https address, a model name and a voice." : "Enter an https address and a model name."
            return
        }
        next.address = address
        let key = key(for: address)
        if insist { keep(next, key); return }
        run(speaks ? "Asking for one sentence…" : "Asking for one tap on a drawn keypad…") {
            var trouble: String?
            if speaks {
                if await ServerLink.speech("Hi, I’m Halo.", by: next, key: key) == nil { trouble = "The server didn’t answer with sound." }
            } else {
                switch await RouterProbe.run(next, key: key) {
                case .hit: break
                // Right, once its numbers are read the other way.
                case .turned(let pixels): next.pixels = pixels
                case .missed: trouble = "The model missed the key it should tap. It may not suit Halo."
                case .failed(let why): trouble = why
                }
            }
            guard !Task.isCancelled else { return }
            if let trouble { note = trouble; insist = true; return }
            keep(next, key)
        }
    }
    private func keep(_ next: OwnServer, _ key: String) {
        do { try ServerKey.write(key, kind) } catch { note = (error as? GlideError)?.message; return }
        next.save(kind)
        // A voice server that stays silent would look broken.
        if speaks { UserDefaults.standard.set(true, forKey: SpeechChoice.speaks) }
        // iOS fetches the words of the user's language once. A session does it too, if this fails.
        if !speaks { Task { try? await PhoneEars.prepare() } }
        saved()
    }
}

/// The language this iPhone listens for. Apple's recognition can't guess it.
struct HearsRow: View {
    @AppStorage(PhoneEars.slot) private var chosen = ""
    @State private var languages = [Locale]()
    private func name(_ locale: Locale) -> String { Locale.current.localizedString(forIdentifier: locale.identifier) ?? locale.identifier }
    var body: some View {
        FlightRow(title: "Language", note: "The one you speak", icon: "globe", hue: .sky) {
            Picker("Language you speak", selection: $chosen) {
                Text("Automatic").tag("")
                ForEach(languages.sorted { name($0) < name($1) }, id: \.identifier) { Text(name($0)).tag($0.identifier) }
            }
            .labelsHidden().pickerStyle(.menu).tint(FlightPalette.action).accessibilityIdentifier("settings.language")
        }
        .task { languages = await PhoneEars.languages() }
        .onChange(of: chosen) { Task { try? await PhoneEars.prepare() } }
    }
}

/// A second level inside the sheet, with the same background and cards.
struct ChoicePage<Content: View>: View {
    let title: LocalizedStringKey
    @ViewBuilder let content: Content
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) { content }
                .frame(maxWidth: 560).frame(maxWidth: .infinity)
                .padding(.horizontal, 18).padding(.top, 10).padding(.bottom, 28)
        }
        .scrollDismissesKeyboard(.interactively)
        .background { FlightSky() }
        .navigationTitle(title).navigationBarTitleDisplayMode(.inline)
    }
}
