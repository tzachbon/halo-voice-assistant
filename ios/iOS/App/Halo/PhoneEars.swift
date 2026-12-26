import AVFAudio
import CoreMedia
import Foundation
import Speech

/// Turns the shared microphone into words on this iPhone. No sound leaves it.
@MainActor final class PhoneEars {
    /// `finished` is how likely it is that the sentence is over, for a service that can tell.
    struct Words: Sendable { let text: String; let final: Bool; let finished: Double; let began: Double }
    /// The language the user speaks to Halo. Empty follows the iPhone.
    static let slot = "halo.hears"
    private static var locale: Locale {
        let chosen = UserDefaults.standard.string(forKey: slot) ?? ""
        return Locale(identifier: chosen.isEmpty ? Locale.preferredLanguages.first ?? "en-US" : chosen)
    }
    private enum Module {
        case speech(SpeechTranscriber), dictation(DictationTranscriber)
        var any: any SpeechModule { switch self { case .speech(let module): module; case .dictation(let module): module } }
    }

    private let words = AsyncThrowingStream<Words, Error>.makeStream()
    private nonisolated let input = AsyncStream<AnalyzerInput>.makeStream(bufferingPolicy: .bufferingNewest(400))
    /// Used only on the microphone's own queue once it is set.
    private nonisolated(unsafe) var converter: AnalyzerInputConverter?
    private nonisolated static let format = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: 16_000, channels: 1, interleaved: true)!
    /// When something was last loud enough to be speech.
    private let loud: () -> Double
    private var analyzer: SpeechAnalyzer?
    private var work = [Task<Void, Never>]()
    /// When its first word was recognized, and when it last changed.
    private var sentence = Sentence(), began = 0.0, changedAt = 0.0
    private var now: Double { ProcessInfo.processInfo.systemUptime }
    private(set) var mayRetry = true
    var heard: AsyncThrowingStream<Words, Error> { words.stream }

    init(loud: @escaping () -> Double) { self.loud = loud }

    static func languages() async -> [Locale] {
        let all = await SpeechTranscriber.supportedLocales + DictationTranscriber.supportedLocales
        return Set(all.map { $0.identifier(.bcp47) }).map(Locale.init(identifier:))
    }
    /// Apple's model for the language, fetched once by iOS.
    static func prepare() async throws { _ = try await module() }
    private static func module() async throws -> Module {
        let module: Module
        if SpeechTranscriber.isAvailable, let locale = await SpeechTranscriber.supportedLocale(equivalentTo: locale) {
            module = .speech(SpeechTranscriber(locale: locale, transcriptionOptions: [], reportingOptions: [.volatileResults, .fastResults], attributeOptions: []))
        } else if let locale = await DictationTranscriber.supportedLocale(equivalentTo: locale) {
            module = .dictation(DictationTranscriber(locale: locale, contentHints: [], transcriptionOptions: [], reportingOptions: [.volatileResults], attributeOptions: []))
        } else {
            throw FlightFault.session("This iPhone can’t turn your language into text by itself. Choose another one under Settings, Voice.")
        }
        // iOS lets an app keep only a few languages.
        let wanted = locales(module.any)
        for old in await AssetInventory.reservedLocales where !wanted.contains(old.identifier(.bcp47)) { _ = await AssetInventory.release(reservedLocale: old) }
        try await AssetInventory.assetInstallationRequest(supporting: [module.any])?.downloadAndInstall()
        return module
    }

    private static func locales(_ module: any SpeechModule) -> [String] {
        ((module as? any LocaleDependentSpeechModule)?.selectedLocales ?? []).map { $0.identifier(.bcp47) }
    }

    func start() async throws {
        let module: Module
        do { module = try await Self.module() } catch { mayRetry = !(error is FlightFault); throw error }
        converter = try await AnalyzerInputConverter.converter(compatibleWith: [module.any])
        let analyzer = SpeechAnalyzer(modules: [module.any])
        self.analyzer = analyzer
        work.append(Task { [weak self] in
            do {
                switch module {
                case .speech(let module): for try await part in module.results { self?.take(String(part.text.characters), sure: part.isFinal, part.range) }
                case .dictation(let module): for try await part in module.results { self?.take(String(part.text.characters), sure: part.isFinal, part.range) }
                }
                self?.words.continuation.finish()
            } catch { self?.words.continuation.finish(throwing: error) }
        })
        work.append(Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(for: .milliseconds(60))
                await self?.close(sentence: analyzer)
            }
        })
        try await analyzer.start(inputSequence: input.stream)
    }
    private func take(_ text: String, sure: Bool, _ range: CMTimeRange) {
        let before = sentence.text
        guard sentence.take(text, sure: sure, from: range.start.seconds, to: range.end.seconds) else { return }
        if before.isEmpty { began = now }
        if sure || sentence.text != before { changedAt = now }
        if !sentence.text.isEmpty { words.continuation.yield(Words(text: sentence.text, final: false, finished: 0, began: began)) }
    }
    /// A sentence is over after a short silence. With music in the room there is
    /// none, so then it is over once the words stop changing.
    private func close(sentence analyzer: SpeechAnalyzer) async {
        let still = now - changedAt
        guard !sentence.text.isEmpty, still > 0.35, now - loud() > 0.6 || still > 1.2 else { return }
        // Its last result arrives by itself, but only if it still changes something.
        let end = sentence.end
        if !sentence.sure {
            try? await analyzer.finalize(through: nil)
            let limit = now + 0.3
            // It can come in several parts.
            while !sentence.sure || sentence.end < end - 0.001, now < limit, !Task.isCancelled { try? await Task.sleep(for: .milliseconds(20)) }
        }
        let text = sentence.give(through: end), first = began
        began = now
        words.continuation.yield(Words(text: text, final: true, finished: 1, began: first))
    }

    nonisolated func send(_ sound: Data) {
        let frames = AVAudioFrameCount(sound.count / 2)
        guard frames > 0, let converter, let buffer = AVAudioPCMBuffer(pcmFormat: Self.format, frameCapacity: frames), let samples = buffer.int16ChannelData else { return }
        buffer.frameLength = frames
        sound.withUnsafeBytes { UnsafeMutableRawPointer(samples[0]).copyMemory(from: $0.baseAddress!, byteCount: Int(frames) * 2) }
        for part in (try? converter.convert(buffer, at: nil)) ?? [] { input.continuation.yield(part) }
    }
    func close() {
        work.forEach { $0.cancel() }
        work.removeAll()
        input.continuation.finish()
        words.continuation.finish()
        if let analyzer { Task { await analyzer.cancelAndFinishNow() } }
        analyzer = nil
    }
}
