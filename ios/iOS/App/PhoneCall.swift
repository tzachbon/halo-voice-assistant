// Changed for Halo from Mobile Dive (Apache 2.0). See ios/NOTICE.
import CoreGraphics
import Foundation

/// Takes the shared microphone: 48 kHz mono Int16.
protocol VoiceInput: AnyObject {
    func pushPCM(_ pcm: Data)
    var deliveredFrames: UInt { get }
    var droppedFrames: UInt { get }
}
extension SoloAudio: VoiceInput {}

/// Whoever is on the other end of a call. FlightLive owns the phone and the
/// sharing, and decides whether a step reaches the screen. A call only asks.
@MainActor protocol PhoneCall: AnyObject {
    var voice: any VoiceInput { get }
    var alive: Bool { get }
    /// Whether dialling again could help after this call dropped.
    var mayRejoin: Bool { get }
    /// Fixed names and counts for the report. Never contents.
    var counters: [String: Int] { get }
    var errors: Int { get }
    /// When it last worked on something its owner asked for.
    var busyAt: Double { get }

    /// The screen and sound still arrive.
    var valid: (() -> Bool)? { get set }
    /// Taps can be sent right now. False while the controls are being repaired.
    var clear: (() -> Bool)? { get set }
    var perform: ((Gesture) async throws -> Bool)? { get set }
    var onConnected: (() async throws -> Void)? { get set }
    var onAnswer: ((String) -> Void)? { get set }
    var onAsk: ((OwnerAsk) async -> Bool)? { get set }
    var onAsked: ((OwnerAsk) -> Void)? { get set }
    var onStep: ((SessionStep) -> Void)? { get set }
    var onFrame: (() -> Void)? { get set }
    var onError: ((FlightFault?) -> Void)? { get set }
    var onHangup: (() -> Void)? { get set }
    var onTrouble: ((String) -> Void)? { get set }
    /// The model gets this picture now, and chooses the next step from it.
    var onPicture: ((CGImage) -> Void)? { get set }
    /// The model says that the step it asks for now sends, pays, deletes or the like.
    var flagged: Bool { get }
    /// Asks the owner. No step runs meanwhile, and no answer is a no.
    func consent(_ request: OwnerAsk) async -> Bool
    /// When the last step really left for the phone. Halo's check before it takes a while.
    var issuedAt: Double { get set }
    /// Another app is playing sound, and a "yes" in it isn't the owner's.
    var noisy: (() -> Bool)? { get set }
    /// Halo's voice is reading something out.
    var talking: (() -> Bool)? { get set }

    /// Returns when the call is over. `earlier` is set when it is dialled again.
    func connect(account: GlideAccount, capture: PhoneCapture, earlier: String?) async throws
    /// Takes over what a dropped call knew.
    func resume(after previous: any PhoneCall)
    /// Turns on the microphone, once another app is in front.
    func arm()
    /// Another app or screen is in front since `time`.
    func changeView(_ revision: UInt64, after time: Double)
    /// Steps planned before now no longer count.
    func fence()
    func say(_ text: String) -> Bool
    func answer(_ id: UUID, _ yes: Bool)
    func close()
}
extension PhoneCall {
    /// Only a call that listens to words has to know.
    var talking: (() -> Bool)? { get { nil } set {} }
    func resume(after previous: any PhoneCall) {}
    var onPicture: ((CGImage) -> Void)? { get { nil } set {} }
    var flagged: Bool { false }
    var issuedAt: Double { get { 0 } set {} }
    var noisy: (() -> Bool)? { get { nil } set {} }
    func consent(_ request: OwnerAsk) async -> Bool { false }
}
extension PhoneSession: PhoneCall {
    var voice: any VoiceInput { input }
    var clear: (() -> Bool)? { get { nil } set {} }
}
