package inc.`fun`.joyride.skydive

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.*
import org.json.JSONObject
import org.webrtc.*
import org.webrtc.PeerConnection.*
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.util.concurrent.Executors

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
 * Calls can overlap, when one takes the place of another. They share the sound of this device, so the last one that lets go of it puts
 * back the audio mode from before the first one. Main thread only.
 */
internal class SharedSound {
    private val calls = mutableSetOf<Any>()
    private var before = 0

    /** [call] uses the sound from now on. [mode] is the audio mode just before that. */
    fun take(call: Any, mode: Int) {
        if (calls.isEmpty()) before = mode
        calls.add(call)
    }
    /** [call] is over. Returns the mode to put back, or null when that is not up to this one. */
    fun leave(call: Any): Int? = if (calls.remove(call) && calls.isEmpty()) before else null
}

/** A call with GPT-Live through the microphone and speaker of this device. */
internal class LivePeer(private val context: Context, private val events: CallLine.Events,
    /** What the microphone records, on another thread. */
    private val heard: (JavaAudioDeviceModule.AudioSamples) -> Unit = {},
    /** For a watch: it has no echo canceller of its own, and must not start a mobile network just for this. */
    private val software: Boolean = false, private val note: (String) -> Unit = {}) : CallLine {
    companion object {
        private val shared = SharedSound()
        // WebRTC sets itself up once for the whole app.
        private var initialized = false
        @Synchronized private fun initialize(context: Context) {
            if (initialized) return
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).setEnableInternalTracer(false).createInitializationOptions())
            initialized = true
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "Halo-live") }.asCoroutineDispatcher()
    private val sound = context.getSystemService(AudioManager::class.java)!!
    private var factory: PeerConnectionFactory? = null
    private var pc: PeerConnection? = null
    private var source: AudioSource? = null
    private var mic: AudioTrack? = null
    private var device: JavaAudioDeviceModule? = null
    private var channel: DataChannel? = null
    @Volatile private var closed = false

    private val link = object : PeerEvents() {
        override fun onConnectionChange(state: PeerConnectionState) {
            note(state.name.lowercase())
            if (state == PeerConnectionState.FAILED || state == PeerConnectionState.CLOSED) events.lost()
        }
    }

    override suspend fun offer(): String = withContext(worker) {
        initialize(context)
        val device = JavaAudioDeviceModule.builder(context).setSamplesReadyCallback(heard)
            .apply { if (software) setUseHardwareAcousticEchoCanceler(false).setUseHardwareNoiseSuppressor(false) }.createAudioDeviceModule()
        this@LivePeer.device = device
        device.setSpeakerMute(true)
        val f = try { PeerConnectionFactory.builder().setAudioDeviceModule(device).apply {
            if (software) setOptions(PeerConnectionFactory.Options().apply {
                disableNetworkMonitor = true
                // The default, which own options replace.
                networkIgnoreMask = PeerConnectionFactory.Options.ADAPTER_TYPE_LOOPBACK
            })
        }.createPeerConnectionFactory() } finally { device.release() }
        factory = f
        val peer = checkNotNull(f.createPeerConnection(RTCConfiguration(emptyList()).apply {
            sdpSemantics = SdpSemantics.UNIFIED_PLAN
            bundlePolicy = BundlePolicy.MAXBUNDLE
        }, link))
        pc = peer
        // The voice comes out of the same device, so it has to be taken out of what the microphone hears.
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
                        DataChannel.State.OPEN -> main.post {
                            if (closed) return@post
                            speaker()
                            events.opened()
                        }
                        DataChannel.State.CLOSED -> events.lost()
                        else -> Unit
                    }
                }
                override fun onMessage(buffer: DataChannel.Buffer) {
                    if (buffer.binary || buffer.data.remaining() > 65_536) return
                    events.event(Charsets.UTF_8.decode(buffer.data).toString())
                }
            })
        }
        val offer = Description().also { peer.createOffer(it, MediaConstraints()) }.await()!!
        Description().also { peer.setLocalDescription(it, offer) }.await()
        withTimeoutOrNull(3_000) { link.gathered.await() }
        peer.localDescription.description
    }

    override suspend fun answer(sdp: String) = withContext(worker) {
        val peer = pc?.takeUnless { closed } ?: throw CancellationException()
        Description().also { peer.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, sdp)) }.await()
        Unit
    }

    /** Echo cancelling needs call mode, which would otherwise play from the earpiece. */
    private fun speaker() {
        shared.take(this, sound.mode)
        sound.mode = AudioManager.MODE_IN_COMMUNICATION
        val private = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET)
        val all = sound.availableCommunicationDevices
        (all.firstOrNull { it.type in private } ?: all.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER })?.let(sound::setCommunicationDevice)
    }

    override fun send(event: JSONObject) {
        if (!closed) channel?.send(DataChannel.Buffer(ByteBuffer.wrap(event.toString().toByteArray()), false))
    }

    override fun sound(mic: Boolean, speaker: Boolean) {
        if (closed) return
        this.mic?.setEnabled(mic)
        // The last step before the speaker, so nothing that was already on its way is heard either.
        device?.setSpeakerMute(!speaker)
    }

    override fun close() {
        if (closed) return
        closed = true
        mic?.setEnabled(false)
        device?.setSpeakerMute(true)
        // Another call can have the sound by now, and one that never connected changed nothing.
        shared.leave(this)?.let {
            sound.clearCommunicationDevice()
            sound.mode = it
        }
        CoroutineScope(worker).launch {
            runCatching {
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
