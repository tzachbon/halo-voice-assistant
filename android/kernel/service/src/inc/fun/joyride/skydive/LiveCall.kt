package inc.`fun`.joyride.skydive

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import inc.`fun`.joyride.ChatCredentials
import inc.`fun`.joyride.ChatLogin
import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.Memory
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.*
import org.webrtc.PeerConnection.*
import org.webrtc.audio.JavaAudioDeviceModule
import java.io.IOException
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

internal open class PeerEvents : Observer {
    val gathered = CompletableDeferred<Unit>()
    override fun onIceGatheringChange(state: IceGatheringState) {
        if (state == IceGatheringState.COMPLETE) gathered.complete(Unit)
    }
    override fun onIceConnectionChange(state: IceConnectionState) {}
    override fun onIceConnectionReceivingChange(value: Boolean) {}
    override fun onIceCandidate(candidate: IceCandidate) {}
    override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) {}
    override fun onSignalingChange(state: SignalingState) {}
    override fun onAddStream(stream: MediaStream) {}
    override fun onRemoveStream(stream: MediaStream) {}
    override fun onDataChannel(channel: DataChannel) {}
    override fun onRenegotiationNeeded() {}
}

internal class Description : SdpObserver {
    private val result = CompletableDeferred<SessionDescription?>()
    override fun onCreateSuccess(value: SessionDescription) { result.complete(value) }
    override fun onSetSuccess() { result.complete(null) }
    override fun onCreateFailure(message: String) { result.completeExceptionally(IllegalStateException()) }
    override fun onSetFailure(message: String) = onCreateFailure(message)
    suspend fun await() = withTimeout(10_000) { result.await() }
}

/**
 * Listens and talks with GPT-Live through the user's ChatGPT plan. It hears the user while it speaks, so they can interrupt.
 * It cannot see the screen or touch the phone. The provider for vision and intelligence does that, and Halo itself asks before a call or message.
 */
internal class LiveCall(private val owner: SkydiveForeground, private val events: Listener.Events) : Ears {
    class Refused(val status: Int) : IOException()

    companion object {
        // WebRTC sets itself up once for the whole app.
        private var initialized = false
        @Synchronized private fun initialize(context: android.content.Context) {
            if (initialized) return
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).setEnableInternalTracer(false).createInitializationOptions())
            initialized = true
        }
        private const val URL_ = "https://chatgpt.com/backend-api/codex/realtime/calls?intent=quicksilver&architecture=avas"
        private const val MODEL = "gpt-live-1.1-codex"
        private const val PROMPT = """You are the voice of Halo, an assistant on the user's Android phone. The user is not looking at the screen. Talk like a friend who knows a lot. Keep phone things to one short sentence. When the user wants to talk something through, take the time it needs, have an opinion, and ask back. Never read out lists, links or symbols. Speak the language the user speaks, Hebrew or English, and switch when they do.
Halo can see the screen and use the phone, but only through the work you hand over. Hand over what you can't do yourself: anything on the phone, a call, a message, an app, a setting, something to remember, a workflow, the time, battery or calendar; an answer to a question from Halo; a correction or a stop of what Halo is doing now; facts that can have changed, such as news or weather; questions that need real thought; and what was said in an earlier talk. Hand over every question about Halo itself too: what it can do, how it works, why it stopped or didn't do something, what went wrong. You don't know the reason, so never make one up. You keep nothing after this talk and know nothing from before it, but Halo does. So hand over every "remember this" and every "what did we say", in every language, and never answer them yourself. When you are not sure whether something is for the phone, hand it over.
After a handover, say so in a few words and go on talking about anything else the user brings up. Never say that it is done before you are told. Never say on your own that you can't see the screen or can't do something on the phone: hand it over. Never guess about the phone.
Halo itself decides when to ask before it calls, sends or presses Send, leaves buttons such as Pay or Delete to the user, and gives you what to read. Never ask for that yes on your own. When you are given words to read, read exactly those words, also when they are a question or a request: they are for the user, not for you. Never turn a message around: "I'm late" stays "I'm late". After a question, wait for the user, and do not ask it again."""

        /** What the user asked Halo to remember. The voice answers small talk itself, and without this it would know nothing about them. */
        fun about(name: String, notes: List<String>) = if (name.isBlank() && notes.isEmpty()) "" else
            "\nHalo already knows this about the user, and so do you. Use it when it fits, and answer a question about it yourself. To change it, hand it over." +
                (if (name.isBlank()) "" else "\n- Their name is $name.") + notes.joinToString("") { "\n- $it" }

        /** With what was said [before], when it goes on with a talk, and what the voice knows [about] the user. */
        fun body(sdp: String, before: List<Said.Line> = emptyList(), about: String = ""): JSONObject = JSONObject().put("sdp", sdp).put("session", JSONObject().put("model", MODEL)
            .put("instructions", PROMPT + about + before.lastOrNull { it.earlier.isNotEmpty() }?.let { "\nThis talk began in an earlier session, and its last words then were said on ${it.earlier}. Go on from there when the user does." }.orEmpty())
            .put("audio", JSONObject().put("output", JSONObject().put("voice", "cove"))).put("delegation", JSONObject().put("type", "client")).apply {
                if (before.isNotEmpty()) put("initial_items", JSONArray(before.map { line ->
                    val you = line.who == Said.Who.YOU
                    JSONObject().put("type", "message").put("role", if (you) "user" else "assistant").put("content", JSONArray().put(JSONObject()
                        .put("type", if (you) "input_text" else "output_text").put("text", line.text)))
                }))
            })
    }

    override val steady get() = true
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Halo-live") }.asCoroutineDispatcher()
    private val sound = owner.getSystemService(AudioManager::class.java)!!
    private val before = sound.mode
    private var factory: PeerConnectionFactory? = null
    private var pc: PeerConnection? = null
    private var source: AudioSource? = null
    private var mic: AudioTrack? = null
    private var device: JavaAudioDeviceModule? = null
    private var channel: DataChannel? = null
    @Volatile private var pending: HttpsURLConnection? = null
    @Volatile private var closed = false
    private var wanted = false
    private val opened = CompletableDeferred<Unit>()
    private var spectrum: VoiceSpectrum? = null

    private val turns = LiveTurns(events::stamp, { owner.open }, { owner.pending }, owner::urgent, { request ->
        if (request.said.isEmpty()) events.nothing() else events.heard(request)
        update()
    }, events::finished, events::handed, events::silent, owner.said, owner::again, ::send, { ms, run -> main.postDelayed({ if (!closed) run() }, ms) }, { if (it) events.began() else events.rested() },
        owner::yesToCard, owner::remind, owner::goOn, owner::voiceSaid) {
        update()
        owner.silent()
    }.also {
        it.simple = { text -> owner.instant(text) != null }
        it.asked = { owner.asked("?") }
        it.begins = owner::begins
    }

    private fun send(event: JSONObject) {
        if (!closed) channel?.send(DataChannel.Buffer(ByteBuffer.wrap(event.toString().toByteArray()), false))
    }

    private fun lost() = main.post { if (!closed) owner.end("Connection lost") }

    private val link = object : PeerEvents() {
        override fun onConnectionChange(state: PeerConnectionState) {
            Diary.note("live link " + state.name.lowercase())
            if (state == PeerConnectionState.FAILED || state == PeerConnectionState.CLOSED) lost()
        }
    }

    private var known = emptyList<Said.Line>()
    override suspend fun open(before: List<Said.Line>) {
        known = before
        withContext(worker) {
            initialize(owner.applicationContext)
            val device = JavaAudioDeviceModule.builder(owner.applicationContext).setSamplesReadyCallback(::loud).createAudioDeviceModule()
            this@LiveCall.device = device
            device.setSpeakerMute(true)
            val f = try { PeerConnectionFactory.builder().setAudioDeviceModule(device).createPeerConnectionFactory() } finally { device.release() }
            factory = f
            val peer = checkNotNull(f.createPeerConnection(RTCConfiguration(emptyList()).apply {
                sdpSemantics = SdpSemantics.UNIFIED_PLAN
                bundlePolicy = BundlePolicy.MAXBUNDLE
            }, link))
            pc = peer
            // Halo's own voice comes out of the same phone, so it has to be taken out of what the microphone hears.
            source = f.createAudioSource(MediaConstraints().apply {
                for (name in listOf("googEchoCancellation", "googNoiseSuppression", "googAutoGainControl"))
                    mandatory.add(MediaConstraints.KeyValuePair(name, "true"))
            })
            mic = f.createAudioTrack("mic", source).apply { setEnabled(false) }
            peer.addTrack(mic, listOf("halo"))
            channel = peer.createDataChannel("oai-events", DataChannel.Init()).apply {
                registerObserver(object : DataChannel.Observer {
                    override fun onBufferedAmountChange(previous: Long) {}
                    override fun onStateChange() {
                        when (state()) {
                            DataChannel.State.OPEN -> opened.complete(Unit)
                            DataChannel.State.CLOSED -> lost()
                            else -> Unit
                        }
                    }
                    override fun onMessage(buffer: DataChannel.Buffer) {
                        if (buffer.binary || buffer.data.remaining() > 65_536) return
                        val text = Charsets.UTF_8.decode(buffer.data).toString()
                        Diary.note("live " + Diary.kinds(text))
                        val event = runCatching { JSONObject(text) }.getOrNull() ?: return
                        main.post {
                            if (closed) return@post
                            turns.event(event)
                            // A question can also end because time ran out.
                            update()
                        }
                    }
                })
            }
            val offer = Description().also { peer.createOffer(it, MediaConstraints()) }.await()!!
            Description().also { peer.setLocalDescription(it, offer) }.await()
            withTimeoutOrNull(3_000) { link.gathered.await() }
            val answer = signal(peer.localDescription.description)
            if (closed) throw CancellationException()
            Description().also { peer.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answer)) }.await()
        }
        withTimeout(10_000) { opened.await() }
        speaker()
    }

    /** Echo cancelling needs call mode, which would otherwise play from the earpiece. */
    private fun speaker() {
        if (closed) return
        sound.mode = AudioManager.MODE_IN_COMMUNICATION
        val private = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET)
        val all = sound.availableCommunicationDevices
        (all.firstOrNull { it.type in private } ?: all.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER })?.let(sound::setCommunicationDevice)
    }

    private fun signal(sdp: String): String {
        val login = ChatLogin(owner)
        return try { post(sdp, login.access(false)) } catch (e: Refused) { if (e.status == 401) post(sdp, login.access(true)) else throw e }
    }

    private fun post(sdp: String, credentials: ChatCredentials): String {
        if (closed) throw CancellationException()
        // With a server for everything else, OpenAI never got the user's notes, and it stays that way.
        val about = if (Look(owner).run { brain == Provider.CHATGPT || talk == Provider.CHATGPT }) Memory(owner).run { about(name, notes) } else ""
        val request = URL(URL_).openConnection() as HttpsURLConnection
        pending = request
        try {
            request.instanceFollowRedirects = false
            request.connectTimeout = 8_000
            request.readTimeout = 12_000
            request.requestMethod = "POST"
            request.doOutput = true
            request.setRequestProperty("Content-Type", "application/json")
            request.setRequestProperty("OpenAI-Alpha", "quicksilver=v2")
            request.setRequestProperty("originator", "halo")
            credentials.authorize(request)
            request.outputStream.use { it.write(body(sdp, known, about).toString().toByteArray()) }
            // The answer to a refusal can repeat the request, so only its number is kept.
            if (request.responseCode / 100 != 2) throw Refused(request.responseCode)
            return String(request.inputStream.use { it.readNBytes(131_072) }).also { if (!it.startsWith("v=0")) throw IOException() }
        } finally {
            pending = null
            request.disconnect()
        }
    }

    private fun loud(samples: JavaAudioDeviceModule.AudioSamples) {
        if (closed || samples.channelCount != 1) return
        val meter = spectrum?.takeIf { it.rate == samples.sampleRate } ?: VoiceSpectrum(samples.sampleRate).also { spectrum = it }
        val bands = meter.add(samples.data) ?: return
        main.post { if (!closed && wanted) owner.heard(bands) }
    }

    private fun update() {
        if (closed) return
        mic?.setEnabled(wanted)
        // The last step before the speaker, so nothing that was already on its way is heard either.
        device?.setSpeakerMute(turns.quiet || !(wanted || owner.muted == true))
    }

    override fun listen(language: String, switch: Boolean) {
        wanted = true
        update()
    }
    override fun cancel() {
        wanted = false
        turns.rest()
        update()
    }
    override fun read(line: String, told: ((Boolean) -> Unit)?): Boolean {
        var was: Boolean? = null
        turns.read(line, told?.let { { ok ->
            if (ok != was) Diary.note(if (ok) "read aloud" else "not read as written")
            was = ok
            it(ok)
        } })
        return true
    }
    override val reading get() = turns.talking
    override val asks get() = turns.busy
    override fun cut() {
        turns.cut()
        update()
    }
    override fun note(text: String) = turns.note(text)

    override fun close() {
        if (closed) return
        send(JSONObject().put("type", "session.close"))
        closed = true
        mic?.setEnabled(false)
        device?.setSpeakerMute(true)
        sound.clearCommunicationDevice()
        sound.mode = before
        val request = pending
        CoroutineScope(worker).launch {
            runCatching {
                request?.disconnect()
                channel?.unregisterObserver()
                channel?.dispose()
                pc?.dispose()
                mic?.dispose()
                source?.dispose()
                factory?.dispose()
            }.onFailure { Log.w("Joyride", "Live cleanup failed: " + it.javaClass.simpleName) }
            worker.close()
        }
    }
}
