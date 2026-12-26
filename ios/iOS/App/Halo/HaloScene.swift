import SwiftUI

/// Small moving pictures that show what to tap. They are drawn, so they stay sharp and need no files.
/// A white dot is the user's finger. The ring is Halo.
struct HaloScene: View {
    enum Kind {
        case work, pair, vpn, share
        /// One finger tap in the pictures for the user
        static let beat = 2.6
        var length: Double {
            switch self {
            case .work: 9
            case .pair, .share: Self.beat * 3
            case .vpn: Self.beat * 1.4
            }
        }
        /// The moment that says the most, for Reduce Motion
        var rest: Double {
            switch self {
            case .work: 7.6
            case .pair: Self.beat * 2 + 1.6
            case .vpn: 1.6
            case .share: Self.beat + 1.6
            }
        }
        var words: LocalizedStringKey {
            switch self {
            case .work: "You ask for a cooking video. Halo opens the app and plays it."
            case .pair: "In Settings, open Privacy & Security, then Developer Mode, and choose Halo."
            case .vpn: "iOS asks whether Halo may add a VPN configuration. Tap Allow and enter your passcode."
            case .share: "Turn on Microphone, choose Share Entire Screen, then close the panel."
            }
        }
    }
    let kind: Kind
    var paused = false
    @State private var began = Date()
    @Environment(\.accessibilityReduceMotion) private var reduced
    @Environment(\.scenePhase) private var phase
    private static let size = CGSize(width: 300, height: 196)

    var body: some View {
        // It goes on while a panel of iOS is in front, because that is when the user looks for what to tap.
        TimelineView(.animation(minimumInterval: 1 / 30, paused: reduced || paused || phase == .background)) { clock in
            let time = reduced ? kind.rest : max(0, clock.date.timeIntervalSince(began)).truncatingRemainder(dividingBy: kind.length)
            GeometryReader { space in
                picture(time)
                    .frame(width: Self.size.width, height: Self.size.height)
                    .background(Color(red: 0.07, green: 0.07, blue: 0.085))
                    .clipShape(RoundedRectangle(cornerRadius: 28, style: .continuous))
                    .overlay(RoundedRectangle(cornerRadius: 28, style: .continuous).stroke(.white.opacity(0.14), lineWidth: 1))
                    .scaleEffect(min(space.size.width / Self.size.width, space.size.height / Self.size.height))
                    .frame(width: space.size.width, height: space.size.height)
            }
        }
        .onChange(of: paused) { if !paused { began = .now } }
        .foregroundStyle(.white)
        .environment(\.layoutDirection, .leftToRight)
        .accessibilityElement(children: .ignore).accessibilityLabel(Text(kind.words)).accessibilityAddTraits(.isImage)
    }

    @ViewBuilder private func picture(_ time: Double) -> some View {
        switch kind {
        case .work: work(time)
        case .pair: pair(time)
        case .vpn: vpn(time)
        case .share: share(time)
        }
    }

    // MARK: Pictures

    private func pair(_ time: Double) -> some View {
        let step = min(2, Int(time / Kind.beat)), local = time - Double(step) * Kind.beat
        let target = [1, 2, 1][step], pressed = local > 1.35
        return ZStack(alignment: .topLeading) {
            Group {
                Text(["Settings", "Privacy & Security", "Developer Mode"][step]).font(.system(size: 19, weight: .bold)).offset(x: 18, y: 15)
                ForEach(0..<3) { i in
                    row(i, lit: i == target && pressed) {
                        switch (step, i) {
                        case (0, 1): named("Privacy & Security", "hand.raised.fill", .blue)
                        case (1, 2): named("Developer Mode", "hammer.fill", .gray)
                        case (2, 0): HStack { named("Developer Mode", "hammer.fill", .gray); knob(true) }
                        case (2, 1): HStack(spacing: 10) { HaloMark().frame(width: 26, height: 26); Text("Halo").font(.system(size: 14, weight: .semibold)); Spacer(); chevron }
                        default: blank(i + step)
                        }
                    }
                }
            }
            .offset(x: step == 0 ? 0 : 36 * (1 - ease(local / 0.4))).opacity(step == 0 ? 1 : ease(local / 0.3))
            finger(from: CGPoint(x: 250, y: 178), to: CGPoint(x: 216, y: rowY(target)), local)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }

    private func vpn(_ time: Double) -> some View {
        ZStack(alignment: .topLeading) {
            VStack(spacing: 9) {
                Text("“Halo” Would Like to Add VPN Configurations").font(.system(size: 14, weight: .semibold)).multilineTextAlignment(.center)
                bar(190)
                bar(150)
                HStack(spacing: 8) {
                    choice("Don’t Allow", lit: false)
                    choice("Allow", lit: time > 1.35)
                }
                .padding(.top, 4)
            }
            .padding(16).frame(width: 244)
            .background(Color(red: 0.17, green: 0.17, blue: 0.19), in: RoundedRectangle(cornerRadius: 24, style: .continuous))
            .position(x: 150, y: 98)
            finger(from: CGPoint(x: 262, y: 186), to: CGPoint(x: 206, y: 146), time)
        }
    }

    private func share(_ time: Double) -> some View {
        let step = min(2, Int(time / Kind.beat)), local = time - Double(step) * Kind.beat
        let talking = step == 0 ? time > 1.35 : true, whole = step == 0 ? false : step == 1 ? local > 1.35 : true
        let gone = step == 2 ? ease((local - 1.35) / 0.4) : 0
        return ZStack(alignment: .topLeading) {
            VStack(spacing: 6) {
                FlightCloud(paused: true).frame(width: 96, height: 96)
                Text("Say what you need").font(.system(size: 14, weight: .semibold))
            }
            .position(x: 150, y: 98).opacity(gone)
            Group {
                Text("Share your screen").font(.system(size: 19, weight: .bold)).offset(x: 18, y: 15)
                row(0, lit: whole) {
                    named("Share Entire Screen", "iphone", .indigo)
                    if whole { Image(systemName: "checkmark").font(.system(size: 13, weight: .bold)).foregroundStyle(FlightPalette.action) }
                }
                row(1, lit: talking) { named("Microphone", "mic.fill", .pink); knob(talking) }
            }
            .offset(y: 120 * gone).opacity(1 - gone)
            finger(from: step == 0 ? CGPoint(x: 250, y: 178) : step == 1 ? CGPoint(x: 252, y: rowY(1)) : CGPoint(x: 216, y: rowY(0)),
                to: step == 0 ? CGPoint(x: 252, y: rowY(1)) : step == 1 ? CGPoint(x: 216, y: rowY(0)) : CGPoint(x: 150, y: 176), local)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }

    private func work(_ time: Double) -> some View {
        let words = "Play a cooking video", icon = CGPoint(x: 183, y: 50), play = CGPoint(x: 150, y: 72)
        let opened = ease((time - 3.9) / 0.45), running = time > 6.2
        let icons: [(String, Color)] = [("message.fill", .green), ("map.fill", .teal), ("play.fill", .red), ("envelope.fill", .blue),
            ("camera.fill", .gray), ("calendar", .orange), ("music.note", .pink), ("cart.fill", .indigo)]
        let at = time < 4.6 ? between(CGPoint(x: 60, y: 150), icon, ease((time - 2.2) / 1.1)) : between(icon, play, ease((time - 4.8) / 0.9))
        let press = [3.6, 6.1].map { max(0, 1 - abs(time - $0) / 0.18) }.max() ?? 0
        return ZStack(alignment: .topLeading) {
            ForEach(0..<8) { i in
                Image(systemName: icons[i].0).font(.system(size: 18, weight: .semibold))
                    .frame(width: 42, height: 42).background(icons[i].1.gradient, in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                    .position(x: 51 + CGFloat(i % 4) * 66, y: 50 + CGFloat(i / 4) * 58)
            }
            .opacity(1 - opened)
            ZStack(alignment: .topLeading) {
                Color(red: 0.07, green: 0.07, blue: 0.085)
                LinearGradient(colors: [.orange, .pink, .purple], startPoint: .topLeading, endPoint: .bottomTrailing).frame(height: 128)
                Image(systemName: "frying.pan.fill").font(.system(size: 44)).foregroundStyle(.white.opacity(running ? 0.95 : 0.35))
                    .rotationEffect(.degrees(running ? 7 * sin(time * 5) : 0)).position(x: 150, y: 66)
                if !running { Image(systemName: "play.circle.fill").font(.system(size: 40)).position(play) }
                Capsule().fill(.white.opacity(0.3)).frame(width: 268, height: 4).offset(x: 16, y: 116)
                Capsule().fill(.white).frame(width: running ? 8 + 40 * (time - 6.2) : 8, height: 4).offset(x: 16, y: 116)
            }
            .scaleEffect(0.15 + 0.85 * opened, anchor: UnitPoint(x: icon.x / 300, y: icon.y / 196)).opacity(opened)
            Text(verbatim: "“" + String(words.prefix(Int(max(0, time - 0.3) * 13))) + "”").font(.system(size: 14, weight: .medium))
                .padding(.horizontal, 14).padding(.vertical, 8).background(FlightPalette.card, in: Capsule())
                .overlay(Capsule().stroke(FlightPalette.action.opacity(0.7), lineWidth: 1))
                .position(x: 150, y: 164).opacity(ease(time / 0.3))
            HaloMark().frame(width: 50, height: 50).scaleEffect(1 - 0.25 * press).position(at)
                .opacity(ease((time - 1.9) / 0.4) * (1 - ease((time - 7) / 0.5)))
        }
    }

    // MARK: Parts

    private func ease(_ x: Double) -> Double { let k = min(1, max(0, x)); return k * k * (3 - 2 * k) }
    private func between(_ a: CGPoint, _ b: CGPoint, _ k: Double) -> CGPoint { CGPoint(x: a.x + (b.x - a.x) * k, y: a.y + (b.y - a.y) * k) }
    private func rowY(_ i: Int) -> CGFloat { 69 + CGFloat(i) * 46 }
    private func finger(from: CGPoint, to: CGPoint, _ local: Double) -> some View {
        let press = max(0, 1 - abs(local - 1.35) / 0.2)
        return Circle().fill(.white.opacity(0.35 + 0.35 * press)).overlay(Circle().stroke(.white, lineWidth: 1.5))
            .frame(width: 28, height: 28).scaleEffect(1 - 0.25 * press).position(between(from, to, ease((local - 0.3) / 0.8)))
    }
    private func row<Content: View>(_ i: Int, lit: Bool, @ViewBuilder _ content: () -> Content) -> some View {
        HStack(spacing: 10) { content() }.padding(.horizontal, 11).frame(width: 268, height: 40)
            .background(FlightPalette.card, in: RoundedRectangle(cornerRadius: 13, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 13, style: .continuous).stroke(FlightPalette.action.opacity(lit ? 1 : 0), lineWidth: 2))
            .position(x: 150, y: rowY(i))
    }
    @ViewBuilder private func named(_ name: String, _ icon: String, _ color: Color) -> some View {
        Image(systemName: icon).font(.system(size: 12, weight: .semibold)).frame(width: 26, height: 26)
            .background(color.gradient, in: RoundedRectangle(cornerRadius: 7, style: .continuous))
        Text(name).font(.system(size: 14, weight: .semibold)).lineLimit(1)
        Spacer(minLength: 0)
    }
    /// A row whose name doesn't matter
    @ViewBuilder private func blank(_ i: Int) -> some View {
        RoundedRectangle(cornerRadius: 7, style: .continuous).fill(.white.opacity(0.1)).frame(width: 26, height: 26)
        bar([92, 130, 108, 76, 120][i % 5])
        Spacer(minLength: 0)
    }
    private func bar(_ width: CGFloat) -> some View { Capsule().fill(.white.opacity(0.13)).frame(width: width, height: 7) }
    private var chevron: some View { Image(systemName: "chevron.right").font(.system(size: 11, weight: .bold)).foregroundStyle(.white.opacity(0.4)) }
    private func knob(_ on: Bool) -> some View {
        Capsule().fill(on ? Color.green : .white.opacity(0.2)).frame(width: 38, height: 23)
            .overlay(alignment: on ? .trailing : .leading) { Circle().fill(.white).padding(2) }
    }
    private func choice(_ name: String, lit: Bool) -> some View {
        Text(name).font(.system(size: 13, weight: .semibold)).frame(width: 102, height: 34)
            .background(.white.opacity(0.13), in: Capsule()).overlay(Capsule().stroke(FlightPalette.action.opacity(lit ? 1 : 0), lineWidth: 2))
    }
}

/// The ring with its dot, small and still. Also Halo's pointer in the pictures.
struct HaloMark: View {
    var body: some View {
        FlightCloud(paused: true).overlay { GeometryReader { g in Circle().fill(.white).frame(width: g.size.width * 0.09).position(x: g.size.width / 2, y: g.size.height / 2) } }
    }
}

/// The first three pages. Nothing is asked for here.
struct HaloWelcome: View {
    let done: () -> Void
    @State private var page = 0
    @Environment(\.accessibilityReduceMotion) private var reduced
    var body: some View {
        VStack(spacing: 14) {
            TabView(selection: $page) {
                sheet("Hey, I’m Halo", "Say what you need. I open apps, tap and type for you.") {
                    FlightCloud(paused: page != 0).frame(width: 250, height: 250)
                }.tag(0)
                sheet("Watch me work", "I look at your screen and use the apps you already have. Talk to me or stop me at any time.") {
                    HaloScene(kind: .work, paused: page != 1).frame(height: 220)
                }.tag(1)
                sheet("You start every session", "iOS asks for your microphone and screen each time. The provider you choose gets what you say and sees your whole screen until you stop.") {
                    HaloScene(kind: .share, paused: page != 2).frame(height: 220)
                }.tag(2)
            }
            .tabViewStyle(.page(indexDisplayMode: .never))
            HStack(spacing: 8) {
                ForEach(0..<3) { i in Capsule().fill(i == page ? FlightPalette.action : .white.opacity(0.22)).frame(width: i == page ? 22 : 8, height: 8) }
            }
            .accessibilityElement(children: .ignore).accessibilityLabel("Page \(page + 1) of 3")
            VStack(spacing: 4) {
                Button(page < 2 ? "Next" : "Get started") {
                    if page < 2 { withAnimation(reduced ? nil : .smooth(duration: 0.3)) { page += 1 } } else { done() }
                }
                .buttonStyle(FlightButton()).accessibilityIdentifier("welcome.next")
                Button("Skip", action: done).buttonStyle(FlightTextButton()).accessibilityIdentifier("welcome.skip")
                    .opacity(page < 2 ? 1 : 0).disabled(page == 2).accessibilityHidden(page == 2)
            }
            .frame(maxWidth: 370).padding(.horizontal, 22).padding(.bottom, 8)
        }
    }
    private func sheet<Art: View>(_ title: LocalizedStringKey, _ words: LocalizedStringKey, @ViewBuilder art: () -> Art) -> some View {
        ScrollView {
            VStack(spacing: 12) {
                art().frame(maxWidth: 340, minHeight: 260).padding(.bottom, 14)
                Text(title).font(.title.weight(.bold)).tracking(-0.5).accessibilityAddTraits(.isHeader)
                Text(words).font(.body).foregroundStyle(FlightPalette.detail).lineSpacing(3).frame(maxWidth: 340)
            }
            .fixedSize(horizontal: false, vertical: true).padding(.horizontal, 22).frame(maxWidth: .infinity)
        }
        .defaultScrollAnchor(.center, for: .alignment).scrollBounceBehavior(.basedOnSize)
    }
}
