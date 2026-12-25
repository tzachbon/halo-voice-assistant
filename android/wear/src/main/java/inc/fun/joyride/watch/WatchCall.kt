package inc.`fun`.joyride.watch

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.wear.ongoing.OngoingActivity
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.ChannelClient
import com.google.android.gms.wearable.Wearable
import inc.`fun`.joyride.skydive.CallLine
import inc.`fun`.joyride.skydive.Frames
import inc.`fun`.joyride.skydive.LivePeer
import inc.`fun`.joyride.skydive.VoiceSpectrum
import inc.`fun`.joyride.skydive.Voiced
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.webrtc.audio.JavaAudioDeviceModule
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/** A question of Halo. */
internal class Asked(val id: Int, val title: String, val place: String, val text: String, val yes: String, val no: String)

/**
 * A talk with Halo from the watch. The call with ChatGPT's voice runs here, through this microphone and speaker. Halo on the phone gets
 * what the call reports, does the work and says what to show. It goes on with the arm down, so it is a service.
 */
class WatchCall : Service() {
    companion object {
        /** What the screen shows. Main thread only. */
        internal class Shown(val state: String = "", val line: String = "", val card: Asked? = null, val muted: Boolean = false)
        internal var shown = Shown()
            private set
        internal var active: WatchCall? = null
            private set
        /** Runs when [shown] changed. */
        internal var changed: () -> Unit = {}

        private const val PATH = "/halo/talk"
        private const val PHONE = "halo_phone"
        private const val OPEN_S = 10L
        private const val LOST_MS = 15_000L
        private const val VOICE_MS = 20_000L
        private const val LONGEST_MS = 7_200_000L

        /** Whether this is surely the user: a PIN or pattern, unlocked now, and a watch that locks when it is taken off. */
        fun secure(context: Context): Boolean {
            val keyguard = context.getSystemService(KeyguardManager::class.java)!!
            // Not in Android's documents. Without a value, the watch doesn't say.
            val locks = runCatching { Settings.Global.getInt(context.contentResolver, "wrist_detection_auto_locking_enabled", 1) }.getOrDefault(1)
            return keyguard.isDeviceSecure && !keyguard.isDeviceLocked && locks != 0
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    // One for everything, so the phone gets it in the order in which it happened here. An answer to its ping must not overtake a word.
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "Halo-phone") }
    private var client: ChannelClient? = null
    @Volatile private var channel: ChannelClient.Channel? = null
    @Volatile private var to: OutputStream? = null
    private var peer: LivePeer? = null
    private var awake: PowerManager.WakeLock? = null
    private var heard = 0L
    @Volatile private var closed = false
    private var muting = false

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { stop(); return START_NOT_STICKY }
        if (active != null) return START_NOT_STICKY
        try { startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) } catch (e: RuntimeException) {
            Log.w("Halo", "No microphone: " + e.javaClass.simpleName)
            stopSelf()
            return START_NOT_STICKY
        }
        active = this
        awake = getSystemService(PowerManager::class.java)!!.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "halo:talk").apply { acquire(LONGEST_MS) }
        show(Shown("connecting"))
        val peer = LivePeer(applicationContext, object : CallLine.Events {
            override fun opened() {
                main.removeCallbacks(noVoice)
                tell("open")
            }
            override fun event(text: String) = tell("event") { put("data", text) }
            override fun lost() = tell("lost")
        }, ::loud, software = true).also { this.peer = it }
        Thread(::connect, "Halo-connect").start()
        scope.launch {
            try { val offer = peer.offer(); tell("offer") { put("sdp", offer) } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Log.w("Halo", "No call: " + e.javaClass.simpleName); end(getString(R.string.no_voice)) }
        }
        main.postDelayed(noVoice, VOICE_MS)
        return START_NOT_STICKY
    }

    private val voiced = Voiced()
    private var spectrum: VoiceSpectrum? = null
    /** Whether the user can be heard now. */
    @Volatile private var hears = false
    /** On the microphone's own thread. The same writer as everything else, so the phone knows about a voice before the next answer to its ping. */
    private fun loud(samples: JavaAudioDeviceModule.AudioSamples) {
        if (closed || samples.channelCount != 1) return
        val meter = spectrum?.takeIf { it.rate == samples.sampleRate } ?: VoiceSpectrum(samples.sampleRate).also { spectrum = it }
        val bands = meter.add(samples.data) ?: return
        voiced.hears(if (hears) bands.average() else 0.0, SystemClock.uptimeMillis())?.let { on -> tell("voice") { put("on", on) } }
    }

    private val noVoice = Runnable { end(getString(R.string.no_voice)) }

    /** Finds the phone and reads what it says until the end. On a thread of its own. */
    private fun connect() {
        try {
            val phones = Tasks.await(Wearable.getCapabilityClient(this).getCapability(PHONE, CapabilityClient.FILTER_REACHABLE), OPEN_S, TimeUnit.SECONDS).nodes
            val phone = phones.firstOrNull { it.isNearby } ?: phones.firstOrNull() ?: return over(getString(R.string.no_phone))
            val client = Wearable.getChannelClient(this).also { this.client = it }
            val channel = Tasks.await(client.openChannel(phone.id, PATH), OPEN_S, TimeUnit.SECONDS).also { this.channel = it }
            val from = Tasks.await(client.getInputStream(channel), OPEN_S, TimeUnit.SECONDS)
            val out = Tasks.await(client.getOutputStream(channel), OPEN_S, TimeUnit.SECONDS)
            // It has to be the first message, whatever waits already.
            Frames.write(out, JSONObject().put("type", "hello").put("v", Frames.VERSION).put("secure", secure(this)))
            to = out
            main.post { heard = SystemClock.uptimeMillis(); beat.run() }
            opened.countDown()
            while (!closed) {
                val message = Frames.read(from) ?: break
                // Here and not on the main thread, so it comes right after everything that the call already reported.
                if (message.optString("type") == "ping") tell("pong") { put("n", message.optInt("n")).put("secure", secure(this@WatchCall)) }
                main.post { if (!closed) take(message) }
            }
            over(getString(R.string.lost))
        } catch (e: Exception) {
            Log.w("Halo", "No phone: " + e.javaClass.simpleName)
            over(getString(if (to == null) R.string.no_phone else R.string.lost))
        }
    }
    private val opened = java.util.concurrent.CountDownLatch(1)
    private fun over(reason: String) { main.post { end(reason) } }

    private val beat = object : Runnable {
        override fun run() {
            if (closed) return
            if (SystemClock.uptimeMillis() - heard >= LOST_MS) return end(getString(R.string.lost))
            main.postDelayed(this, 1_000)
        }
    }

    private fun take(message: JSONObject) {
        heard = SystemClock.uptimeMillis()
        when (message.optString("type")) {
            "sdp" -> scope.launch {
                try { peer?.answer(message.optString("sdp")) } catch (e: CancellationException) { throw e } catch (_: Exception) { end(getString(R.string.no_voice)) }
            }
            "send" -> runCatching { JSONObject(message.optString("data")) }.getOrNull()?.let { peer?.send(it) }
            "sound" -> {
                hears = message.optBoolean("mic") && !muting
                peer?.sound(mic = hears, speaker = message.optBoolean("speaker"))
            }
            "state" -> {
                val state = message.optString("name")
                // What was on its way before the phone knew about the mute must not open the microphone again.
                if (state == "muted") muting = false
                show(Shown(state, shown.line, shown.card, if (muting) true else state == "muted" || state == "working" && shown.muted))
            }
            "line" -> show(Shown(shown.state, message.optString("text"), shown.card, shown.muted))
            "card" -> show(Shown(shown.state, shown.line, Asked(message.optInt("id"), message.optString("title"), message.optString("place"), message.optString("text"),
                message.optString("yes"), message.optString("no")), shown.muted))
            "closed" -> if (shown.card?.id == message.optInt("id")) show(Shown(shown.state, shown.line, null, shown.muted))
            "end" -> end(message.optString("reason"))
        }
    }

    private fun tell(type: String, fill: JSONObject.() -> Unit = {}) {
        val message = JSONObject().put("type", type).apply(fill)
        try {
            writer.execute {
                // The call can be ready before the phone was found.
                if (!opened.await(4 * OPEN_S, TimeUnit.SECONDS)) return@execute
                try { to?.let { Frames.write(it, message) } } catch (_: IOException) { over(getString(R.string.lost)) }
            }
        } catch (_: RejectedExecutionException) {}
    }

    private fun show(next: Shown) {
        shown = next
        changed()
    }

    internal fun answer(card: Asked, yes: Boolean) = tell("answer") { put("card", card.id).put("yes", yes) }
    internal fun mute(on: Boolean) {
        muting = on
        if (on) {
            hears = false
            peer?.sound(mic = false, speaker = true)
        }
        tell("mute") { put("on", on) }
        show(Shown(shown.state, shown.line, shown.card, on))
    }
    /** The button was held again. */
    internal fun again() = tell("again")
    internal fun stop() {
        tell("stop")
        end("")
    }

    private fun end(reason: String) {
        if (closed) return
        closed = true
        main.removeCallbacksAndMessages(null)
        scope.cancel()
        peer?.close()
        writer.execute {
            runCatching { to?.close() }
            channel?.let { client?.close(it) }
        }
        opened.countDown()
        writer.shutdown()
        awake?.takeIf { it.isHeld }?.release()
        if (active === this) active = null
        show(Shown("", reason))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() { end(""); super.onDestroy() }

    /** Also puts Halo on the watch face while it listens. */
    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)!!.createNotificationChannel(NotificationChannel("talk", getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, WatchActivity::class.java).setAction("show"), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 0, Intent(this, WatchCall::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val note = NotificationCompat.Builder(this, "talk").setSmallIcon(R.drawable.notification_cursor).setContentTitle(getString(R.string.active))
            .setContentIntent(open).addAction(0, getString(R.string.stop), stop).setOngoing(true).setCategory(NotificationCompat.CATEGORY_CALL)
        OngoingActivity.Builder(applicationContext, 1, note).setStaticIcon(R.drawable.notification_cursor).setTouchIntent(open).build().apply(applicationContext)
        return note.build()
    }
}
