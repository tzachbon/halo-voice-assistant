package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.media.AudioManager
import android.os.*
import android.util.Log
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import inc.`fun`.joyride.CalendarActions
import inc.`fun`.joyride.CalendarEvent
import inc.`fun`.joyride.CalendarPlace
import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.HaloUser
import inc.`fun`.joyride.Instant
import inc.`fun`.joyride.Instant.Companion.taught
import inc.`fun`.joyride.MainActivity
import inc.`fun`.joyride.Memory
import inc.`fun`.joyride.Names
import inc.`fun`.joyride.Person
import inc.`fun`.joyride.PhoneActions
import inc.`fun`.joyride.PhoneCommand
import inc.`fun`.joyride.R
import inc.`fun`.joyride.ServerSettings
import inc.`fun`.joyride.Skills
import inc.`fun`.joyride.StartWidget
import inc.`fun`.joyride.Talks
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import java.util.concurrent.Executors

/** A call or message starts only from a current picture. [seen] is the window in its picture, or null without one. */
internal fun outdated(seen: Long?, now: Long) = seen != now || now < 0

/** A touch aimed before Halo's panel appeared or went away could hit something else. */
internal fun missesPanel(method: String, p: JSONObject, panels: Int) =
    (method == "click" || method == "drag" || method == "draw" || method == "pinch") && p.optInt("panel", panels) != panels

/** Where a point of the picture is on the screen. Android rounds a touch, so what Halo checks and what it touches must be the same pixel. */
internal fun onScreen(point: Int, picture: Int, screen: Int) = (point * screen.toFloat() / picture).roundToInt()

/** The size of the pictures: the same number of pixels both ways, and even. */
internal fun captureSize(width: Int, height: Int): Pair<Int, Int> {
    val long = 270 * maxOf(width, height) / minOf(width, height) * 2
    return if (width > height) long to 540 else 540 to long
}

/**
 * Why a talk is over [now], as the text to show, or null while it goes on. While Halo is [busy], it isn't quiet. While the user is still
 * [talking], Halo waits up to twice the [limit], because a noise can look like that too, and the end of a sentence can get lost.
 */
internal fun ending(quiet: Quiet, now: Long, limit: Long, busy: Boolean, talking: Boolean): Int? = when {
    quiet.over(now, Long.MAX_VALUE, busy) -> R.string.pill_longest
    quiet.over(now, if (talking) 2 * limit else limit, busy = false) -> R.string.pill_timeout
    else -> null
}

class SkydiveForeground : android.app.Service() {
    companion object {
        private val current = MutableStateFlow<SkydiveForeground?>(null)
        val session = current.asStateFlow()
        val active get() = current.value
        private const val UNREAD = "Halo could not read the whole page, so it can't tell what that Send would do"
        private const val CONNECT_MS = 15_000L
        private const val BANNER_MS = 6_500L
        private const val UNHEARD_MS = 10_000L
        private const val QUIET_MS = 5_000L
        private const val IN_CALL = "Your phone is in a call."
        private const val CARRY_MS = 10_000L
        // Longer than most pages need. After that the model is hardly slower.
        private const val LOOK_MS = 500L

        // Handed over to the service, because a connection doesn't fit into an intent.
        private var arriving: Wrist? = null
        /** Starts a session for the watch at the other end of [wrist], or tells it why not. Main thread. */
        internal fun start(context: Context, wrist: Wrist) {
            val why = when {
                active != null || arriving != null -> "Halo is already busy on your phone."
                Look(context).voice != Provider.CHATGPT -> "Halo on your watch needs ChatGPT's voice. Choose it on your phone under Settings, Providers."
                // Without it, the service would stop before it is in the foreground, and Android ends the app for that.
                SkydiveWindows.instance?.canCapture != true -> "Turn on Halo Controls on your phone."
                HaloUser.working || HaloUser(context).unfinished -> "Open Halo on your phone first."
                context.getSystemService(AudioManager::class.java)!!.mode != AudioManager.MODE_NORMAL -> IN_CALL
                else -> null
            }
            if (why != null) return wrist.refuse(why)
            arriving = wrist
            try { context.startForegroundService(Intent(context, SkydiveForeground::class.java).setAction("watch")) }
            catch (e: RuntimeException) {
                Log.w("Joyride", "Could not start for the watch: " + e.javaClass.simpleName)
                arriving = null
                wrist.refuse("Your phone didn't let Halo start. Open Halo there once.")
            }
        }
    }
    private val main = Handler(Looper.getMainLooper())
    private val deadline = Runnable { end("Connection timed out") }
    private val start = SystemClock.elapsedRealtime()
    private lateinit var ax: SkydiveWindows
    private lateinit var screen: Rect
    private var controls: SkydiveOverlays? = null
    private var gesture: SkydiveGesture? = null
    private var peer: ServerModel? = null
    private var microphone: SessionMicrophone? = null
    private var speech: LabelSpeech? = null
    private val voiceSettings by lazy { VoiceSettings(this) }
    internal val muted get() = microphone?.muted
    /** Whether a touch that arrives now can be Halo's own. */
    internal val touching get() = gesture?.touching == true
    private var target: SkydiveWindows.Target? = null
    private var targetAt = 0L
    /** What stood on the screen just before the next [dispatch], when it was read already. */
    internal var glance: SkydiveWindows.Glance? = null
    private var serial = 0L
    private var w = 0
    private var h = 0
    private var count = 0
    @Volatile var generation = -1L
        private set
    // The oldest generation since when only the focus moved, inside one window.
    private var placed = 0L
    /** The field that Halo's last action tapped, or null when that was something else. */
    internal var tapped: AccessibilityNodeInfo? = null
    private val locked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = look(off = intent.action == Intent.ACTION_SCREEN_OFF)
    }

    /** The watch that this session came from. Null when it runs on the phone alone. */
    internal var wrist: Wrist? = null
        private set
    /** Whether there is no phone screen to work with, because it is off or locked. */
    @Volatile internal var away = false
        private set
    /** Whether that was so at any time in this session. On a phone that was never locked, nothing here counts as that. */
    internal var shut = false
        private set
    /** What [away] was when the user began to speak last. Each sentence takes it along in its [Turn]. */
    internal var bornAway = false
        private set
    /** Whether anything personal is allowed. A watch without a PIN could be on anyone's wrist. */
    internal val trusted get() = wrist?.secure != false
    private var awake: PowerManager.WakeLock? = null
    /** Whether Halo keeps the phone awake behind a dark screen. */
    internal val staysAwake get() = awake?.isHeld == true
    /** Whether nothing may come of the words of [turn] on the phone. See [Lock]. */
    internal fun bars(turn: Turn?) = Lock.bars(turn, round, away, wrist != null)

    /** What the watch asks of this session. */
    internal val watch = object : Wrist.Host {
        override fun tapped(yes: Boolean) = answer(if (yes) Card.Answer.YES else Card.Answer.NO)
        override fun mute(on: Boolean) = setMicrophoneMuted(on)
        override fun again() = gestureAgain()
        override fun over(reason: String?) = end(reason)
        override fun voice(on: Boolean) {
            Diary.note(if (on) "voice begins on the watch" else "voice ended on the watch")
            unreported.voice(on)
        }
        override fun talking(due: Long) = spoken.unsettled || unreported.left(due) > 0
    }

    /** The phone may have been locked, unlocked, or its screen gone off or on. Android doesn't announce every unlock, so this also runs whenever it matters.
     * [off]: Android just said that the screen went off, also when it is on again by now. */
    internal fun look(off: Boolean = false) {
        if (active !== this) return
        val now = off && wrist == null || getSystemService(KeyguardManager::class.java)!!.isKeyguardLocked || !getSystemService(PowerManager::class.java)!!.isInteractive
        if (wrist == null) return when (Lock.step(now, away) { !leaving && peer?.talks == true && microphone?.connected == true && Look(this).talkLocked }) {
            Lock.Step.NOTHING -> Unit
            Lock.Step.END -> end("Screen locked")
            Lock.Step.LOCK -> try { lock() } catch (e: Exception) {
                Diary.note("lock failed: ${e.javaClass.simpleName}")
                end("Screen locked")
            }
            Lock.Step.UNLOCK -> try { unlock() } catch (e: Exception) {
                Diary.note("unlock failed: ${e.javaClass.simpleName}")
                end("Halo could not come back to the screen")
            }
        }
        if (now == away) return
        away = now
        if (now) shut = true
        Diary.note(if (now) "no phone screen" else "phone screen")
        if (now) {
            // A press that was agreed to belongs to a screen that nobody sees any more. A call or text doesn't need one.
            if (agreeing?.presses == true) { cancel(stopped = false); peer?.over() }
            agreed = ""
            hideScreen()
        } else {
            showScreen()
            // The talk already runs, so the phone must not say that it is connecting.
            if (microphone?.connected == true) controls?.run { connected(null); show(if (muted == true) Aura.MUTED else Aura.LISTENING) }
        }
        observe()
    }

    /** The talk goes on without a screen. Nothing from before crosses this line: no call, text, press, card, answer or request. */
    private fun lock() {
        if (peer?.ends == true || carrying) lockEnded = true
        away = true
        shut = true
        round++
        Diary.note("locked")
        keepAwake("halo:talk")
        // First, so nothing that ends below can let the next line or call go.
        spoken.clear()
        main.removeCallbacks(unheard)
        main.removeCallbacks(carried)
        carrying = false
        agreeing = null
        agreed = ""
        granted = null
        talking = null
        talked++
        told = ""
        begun = null
        questions.over()
        asks = 0L
        closeCard()
        confirmation.drop()
        reading = null
        speech?.hush()
        circle++
        hideScreen()
        quiet.stir(SystemClock.uptimeMillis())
        peer!!.lock()
        // Once, also when another lock comes before the new voice is there.
        if (lockEnded) news(Phrases.lockStopped) { !lockEnded.also { lockEnded = false } }
        getSystemService(NotificationManager::class.java)!!.notify(1, notification())
    }

    // A lock ended something, and the user doesn't know it yet.
    private var lockEnded = false
    private var unlockedAt = 0L

    /** No phone job can begin while it is locked, so there is nothing to stop here. */
    private fun unlock() {
        away = false
        unlockedAt = SystemClock.uptimeMillis()
        Diary.note("unlocked")
        // Whatever Halo said last was not said to the user.
        told = ""
        awake?.takeIf { it.isHeld }?.release()
        showScreen()
        controls?.run { connected(null); show(if (muted == true) Aura.MUTED else Aura.LISTENING) }
        getSystemService(NotificationManager::class.java)!!.notify(1, notification())
        observe()
    }

    private fun keepAwake(name: String) {
        awake?.takeIf { it.isHeld }?.release()
        awake = getSystemService(PowerManager::class.java)!!.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, name).apply {
            // Its time can run out just before a release, and that must not throw.
            setReferenceCounted(false)
            acquire(Quiet.LONGEST_MS)
        }
    }

    private fun showScreen() {
        if (controls != null || !trusted) return
        screen.set(ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds)
        controls = SkydiveOverlays(ax, BANNER_MS, ::interruptInput, keepOn = wrist == null) { end() }.also { gesture = SkydiveGesture(ax, screen, it) }
    }

    private fun hideScreen() {
        gesture?.cancel()
        gesture = null
        controls?.close()
        controls = null
        w = 0
        h = 0
    }
    // A new one for each session, because Android can start the next one in this same service.
    private var quiet = Quiet(0)
    /** ChatGPT must not hear the user's side of a phone call. Halo's own voice is a call to Android too, but another kind. During a session from a watch it isn't here, so only a call changes anything. */
    private val calls = AudioManager.OnModeChangedListener { if (it == AudioManager.MODE_IN_CALL || wrist != null && it != AudioManager.MODE_NORMAL) end(IN_CALL) }
    private val stillThere = object : Runnable {
        override fun run() {
            // Android doesn't announce every lock and unlock.
            if (wrist == null) look()
            if (active !== this@SkydiveForeground) return
            // Each of these ends by itself. A contact is looked up, and an agreed press is made, only while a request runs.
            // A request that waits begins as soon as nothing else is going on. While that is a sentence, the time for that counts.
            val works = busy || peer?.soon == true && !spoken.unsettled || peer?.held == true || card != null || spoken.pending || peer?.answering == true || peer?.reading == true || speech?.speaking == true
            val why = ending(quiet, SystemClock.uptimeMillis(), Outside.now.quiet(wrist != null || away), works, spoken.unsettled)
            if (why != null) {
                if (wrist == null) end(getString(if (away && why == R.string.pill_timeout) R.string.pill_locked else why), timedOut = !away) else end()
            } else main.postDelayed(this, QUIET_MS)
        }
    }
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { end(); stopSelf(); return START_NOT_STICKY }
        if (intent?.action == "mute") {
            // Halo can open the notifications too, and only the user may turn the microphone on.
            if (active !== this) stopSelf()
            else if (touching) Toast.makeText(this, R.string.halo_tapping, Toast.LENGTH_LONG).show()
            else {
                // A notification from before the lock can still be there.
                look()
                muted?.let { if (Lock.mutes(it, away, wrist != null)) setMicrophoneMuted(!it) }
            }
            return START_NOT_STICKY
        }
        val from = if (intent?.action == "watch") arriving.also { arriving = null } else null
        if (active != null) { from?.refuse("Halo is already busy on your phone."); return START_NOT_STICKY }
        val access = SkydiveWindows.instance
        wrist = from
        // Android can start the next session in this same service.
        away = false
        bornAway = false
        shut = false
        lockEnded = false
        unlockedAt = 0L
        begun = null
        controls = null
        gesture = null
        // Also never with the data of someone who just left.
        if (access?.canCapture != true || HaloUser.working || HaloUser(this).unfinished) { from?.refuse("Open Halo on your phone first."); stopSelf(); return START_NOT_STICKY }
        Diary.open(this)
        Diary.watch(true)
        ax = access
        ax.dismissEndAlert()
        val manager = getSystemService(NotificationManager::class.java)!!
        manager.createNotificationChannel(NotificationChannel("session", getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW))
        try {
            // The microphone is on the watch then, and Android would not give the phone's to a session that starts in the background.
            startForeground(1, notification(), if (from == null) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: RuntimeException) {
            if (from == null) throw e
            Diary.note("the watch could not start Halo: ${e.javaClass.simpleName}")
            from.refuse("Your phone didn't let Halo start. Open Halo there once.")
            stopSelf()
            return START_NOT_STICKY
        }
        // The user can have turned the link off since the service was asked to start.
        if (from?.allowed?.invoke() == false) {
            from.refuse("")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        microphone = SessionMicrophone(
            record = { enabled, applied -> peer?.setRecording(enabled, applied) },
            status = {
                if (active === this) {
                    wrist?.state(when (it) {
                        R.string.microphone_muted, R.string.connecting_muted -> "muted"
                        R.string.speaking -> "speaking"
                        R.string.listening -> "listening"
                        else -> "connecting"
                    })
                    controls?.show(when (it) {
                        R.string.microphone_muted, R.string.connecting_muted -> Aura.MUTED
                        R.string.speaking -> Aura.SPEAKING
                        R.string.listening -> Aura.LISTENING
                        else -> Aura.CONNECTING
                    })
                    Diary.note(resources.getResourceEntryName(it))
                    MainActivity.update(getString(it))
                }
            }
        )
        speech = microphone?.let { labelSpeech(this, main, it, voiceSettings) {
            // Not say(), because a question that is being read stays open.
            if (active === this) spoken.result { utter(Phrases.voiceServerRefused) }
        } }?.also { it.idle = { spoken.idle() } }
        quiet = Quiet(SystemClock.uptimeMillis(), Outside.now.longest())
        said = Said(muted = { muted == true }, locked = { wrist == null && (away || bornAway) }, shut = { wrist == null && shut }).apply { stirs = { quiet.stir(SystemClock.uptimeMillis()) } }
        kept = Look(this).let { look -> Talks.of(this).keep(said) { look.keepTalks && trusted } }
        marked = false
        current.value = this
        registerReceiver(locked, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }, RECEIVER_NOT_EXPORTED)
        getSystemService(AudioManager::class.java)!!.addOnModeChangedListener(mainExecutor, calls)
        try {
            val version = packageManager.getPackageInfo(packageName, 0).versionName
            Diary.note("session $version ${Look(this).run { "${brain.name} ${voice.name} ${talk.name}".lowercase() }}")
            // One that began before this reports no change.
            if (getSystemService(AudioManager::class.java)!!.mode == AudioManager.MODE_IN_CALL) { end(IN_CALL); return START_NOT_STICKY }
            // Nobody can start Halo on a locked phone.
            if (from == null) look()
            if (active !== this) return START_NOT_STICKY
            screen = Rect(ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds)
            if (from != null) {
                keepAwake("halo:watch")
                away = true
                look()
                bornAway = away
                shut = away
            } else showScreen()
            MainActivity.update(getString(R.string.connecting))
            StartWidget.refresh(this)
            // From the watch, the phone stays as it is.
            check(from != null || ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            // Comparing names is slow the first time, so do it before the user asks for someone.
            Thread(actions::prepare).start()
            val server = ServerSettings(this)
            peer = ServerModel(this, ax, server) { voiceSettings.language }.also { it.start() }
            main.postDelayed(deadline, CONNECT_MS)
            main.postDelayed(stillThere, QUIET_MS)
        } catch (_: Exception) { end("Could not start. Check Halo Controls and try again.") }
        return START_NOT_STICKY
    }

    /** Android 16 QPR1 and later also show this as a chip in the status bar. A tap on the chip opens it. */
    private fun notification(): Notification {
        fun button(label: Int, action: String) = Notification.Action.Builder(null, getString(label),
            PendingIntent.getService(this, 0, Intent(this, javaClass).setAction(action), PendingIntent.FLAG_IMMUTABLE)).build()
        val quiet = muted == true
        val note = Notification.Builder(this, "session").setSmallIcon(R.drawable.notification_cursor)
            .setContentTitle(getString(R.string.session_active))
            .setContentText(getString(if (quiet) R.string.microphone_muted else if (away && wrist == null) R.string.session_locked else R.string.session_help))
            // It says nothing of the talk, and whoever locked the phone needs its buttons there.
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(button(R.string.stop_session, "stop"))
            .setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addExtras(Bundle().apply { putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        if (Lock.mutes(quiet, away, wrist != null)) note.addAction(button(if (quiet) R.string.unmute else R.string.mute, "mute"))
        if (Build.VERSION.SDK_INT >= 36) note.setShortCriticalText(getString(if (quiet) R.string.muted else R.string.app_name))
        return note.build()
    }

    fun connected() {
        if (active !== this) return
        main.removeCallbacks(deadline)
        val setup = getSharedPreferences("setup", MODE_PRIVATE)
        val first = setup.getBoolean("first_call", false)
        if (first) setup.edit().remove("first_call").apply()
        val greeting = (if (trusted) Memory(this).name else "").let { if (first) Phrases.firstCall(it) else Phrases.greeting(it) }
        controls?.connected(shown(greeting), stay = first)
        wrist?.line(shown(greeting))
        // Speak first, so the microphone opens only once the greeting has ended.
        utter(greeting)
        microphone?.connect()
        observe()
        Diary.note("connected in ${SystemClock.elapsedRealtime()-start} ms")
    }

    internal fun setMicrophoneMuted(value: Boolean) {
        if (active !== this) return
        // The card stays, and can still be tapped.
        if (value) {
            confirmation.drop()
            controls?.hint(shown(Phrases.tapToAnswer))
            // The question may never be read now. Another mute gives no more time. While it is being read, the time starts after that.
            if (card != null && reading == null) expire(minOf(lateAt, SystemClock.uptimeMillis() + Confirmation.ANSWER_MS))
        }
        microphone?.mute(value)
        getSystemService(NotificationManager::class.java)!!.notify(1, notification())
    }

    private var voiced = 0L
    // When the microphone heard the newest voice begin, and when it last heard one.
    private var voiceAt = 0L
    private var soundAt = 0L
    internal fun heard(bands: DoubleArray) {
        controls?.hear(bands)
        val now = SystemClock.uptimeMillis()
        if (bands.average() > .12) {
            // The microphone can be off in between.
            if (now - voiced > Unreported.PAUSE_MS) { Diary.note("voice begins"); voiceAt = now }
            soundAt = now
            if (peer?.talks == true) unreported.sounds()
            voiced = now
        } else if (voiced != 0L && now - voiced > Unreported.PAUSE_MS) {
            Diary.note("voice ended ${now - voiced} ms ago")
            voiced = 0
        }
    }

    private val actions by lazy { Outside.now.phone(ax) }
    // One at a time, so two requests keep their order.
    private val contacts = Executors.newSingleThreadExecutor()
    // Grows with every stop. Whatever began before that carries an older number, and does nothing any more.
    @Volatile internal var round = 0
        private set
    // Contacts that are being looked up now.
    private var looking = 0
    /** Whether something that the user can still take back is on its way: a contact search, a card, or an announced call or text. */
    internal val underway get() = looking > 0 || card != null || pending
    // Halo is about to close, so no call or message can begin.
    private var leaving = false
    private val waiting = Any()
    /** What was said in this session. */
    internal var said = Said()
        private set
    /** Writes that to the phone once it counts as a talk. */
    internal var kept: Talks.Keeping? = null
        private set
    /** Whether a model read something in this session that others wrote. Then the user is asked before every call and every new memory. */
    internal var marked = false
        private set
    /** Call this for any result that came from outside, such as a web page, before anything else happens with it. It counts until the session ends. */
    internal fun outside() { marked = true }
    private val unreported = Unreported({ peer?.overdue == true }, SystemClock::uptimeMillis)
    private val spoken = SpokenActions(SystemClock::uptimeMillis,
        { time, run -> main.postAtTime({ if (active === this) run() }, waiting, time) },
        { main.removeCallbacksAndMessages(waiting) },
        { line, told ->
            this.told = shown(line)
            // Then it doesn't run, so it is still to do.
            if (line == Phrases.notAnnounced || line == Phrases.watchSilent || line == Phrases.tooNoisy) peer?.unheard()
            caption(shown(line))
            read(line, told = told)
        },
        { peer?.reading == true || speech?.speaking == true },
        Phrases.notAnnounced, { peer?.talks != true }, { card != null || carrying }, unreported::left, unreported::lost,
        { due, wanted, done -> wrist?.let { hearOut(it, due, wanted, done) } ?: done(true) })

    /** Every last check with the [watch] goes through here. A voice that nobody can report in time ends it. */
    private fun hearOut(watch: Wrist, due: Long, wanted: () -> Boolean, done: (Boolean) -> Unit) = watch.barrier.pass(due, { wanted() && !unreported.lost(due) }, done)

    /** Shows what Halo says, on the phone and on the watch. */
    private fun caption(text: String) {
        controls?.announce(text)
        wrist?.line(text)
    }

    /** Reads [line] in the only voice of this session. [told] learns whether the user heard it. */
    private fun read(line: Line, message: Boolean = false, told: (Boolean) -> Unit) {
        if (peer?.read(shown(line), message, told) == true) return
        speech?.say(line, said.reads(shown(line)), told) ?: told(false)
    }
    /** Halo's own voice follows the media volume, so at zero nobody hears it. ChatGPT's plays like a phone call, which Android never turns off. */
    // ponytail: a phone with a volume of its own for assistants is judged by the media volume too.
    private val inaudible get() = peer?.talks != true && getSystemService(AudioManager::class.java)!!.run { isStreamMute(AudioManager.STREAM_MUSIC) || getStreamVolume(AudioManager.STREAM_MUSIC) == 0 }

    /** The model's voice has finished a line. */
    internal fun silent() { if (active === this) spoken.idle() }
    internal fun announcementText() = spoken.announcementText()

    /** Whether [speech] only lets Halo go on with an answer. */
    internal fun goOn(speech: String) = active === this && spoken.goOn(speech)
    /** What the model's voice says. */
    internal fun voiceSaid(text: String) {
        // At a lock, a line without a word so far is never heard.
        if (text.isNotBlank()) begun.also { begun = null }?.invoke()
        spoken.heard(text)
    }
    // Runs at the first words of an answer that was just sent.
    private var begun: (() -> Unit)? = null

    private fun shown(line: Line) = line.words(voiceSettings.language).text

    /** The last of Halo's own lines, so a server knows what the user is answering. */
    internal var told = ""
    /** Whether Halo just asked what to write, so the next words can be a message. */
    internal val dictating get() = Phrases.whatMessage.let { told == it.english || told == it.hebrew }

    private val confirmation = Confirmation(SystemClock::uptimeMillis)

    internal val asking get() = confirmation.waiting
    /** The question that the user can answer now. */
    internal val open get() = confirmation.question
    /** Whether [speech] sounds like a yes, but the model on the phone could have lost a "no" in it, or only a tap on the card counts by now. */
    internal fun unsure(speech: String) = if (asking) Consent.unsure(speech) || !Consent.certain(speech) && confirmation.agrees(speech)
        else carded?.let { Consent.unsure(speech) || it.agreed(speech) } == true
    /** Whether a call or message was announced and can still be cancelled. */
    internal val pending get() = spoken.pending || agreeing != null
    /** The question that the user just said yes to, until Halo has pressed its button or announced the call or text. Words that come now can still take the yes back. */
    internal var agreeing: Question? = null
    /** Whether that is a call. */
    internal val calling get() = (spoken.next as? PhoneCommand)?.verb == "call"
    // Nothing came of what the user began to say, such as after a mute. It could have been a no.
    // Whatever is announced while they still talk is cancelled in the same way.
    private val unheard = object : Runnable {
        override fun run() {
            if (pending) { cancel(stopped = false); peer?.unheard() }
            main.postDelayed(this, UNHEARD_MS)
        }
    }
    // How often the user began to talk. A press they agreed to waits for a look at the screen, and "no, wait" can come in between.
    private var talked = 0
    // Ends with their last word. ChatGPT's voice holds each sentence longer, until it is sorted.
    private var talking: (() -> Unit)? = null
    // What [talked] was at the user's last yes, or -1 when they tapped it in the middle of a sentence.
    private var yesAt = 0
    /** The user begins to talk. That can take back a yes, or stop what was announced, so both wait for the words. */
    internal fun spoke() {
        agreed = ""
        talked++
        if (talking == null) talking = spoken.talking()
        look()
        unreported.reported()
        main.removeCallbacks(unheard)
        main.postDelayed(unheard, UNHEARD_MS)
    }
    internal fun rested() {
        main.removeCallbacks(unheard)
        // Before anything is let go, because the last sound can belong to the next sentence already.
        unreported.ended()
        talking.also { talking = null }?.invoke()
    }
    /** Whether the user is saying something, or Halo doesn't know yet what to do with it. */
    internal val unsettled get() = spoken.unsettled
    /** From now until the returned function is called, no call and no text goes out. */
    internal fun hold() = spoken.talking()
    /** Unless the user [stopped] everything, only what is about to happen ends. What else waits or is still being sorted goes on. */
    internal fun cancelPending(stopped: Boolean = true) { if (active === this && pending) cancel(stopped) }

    /** They are still here, so nothing ends after a goodbye. */
    internal fun stay() {
        leaving = false
        spoken.stay()
    }

    /** What the user was asked, now that they said something. */
    internal fun question(): Question? {
        stay()
        // A new request can be about another message.
        agreed = ""
        closeCard()
        carrying = false
        // The rest of a sentence that they tapped in is no yes of its own.
        return confirmation.take().also { if (it != null || yesAt >= 0) yesAt = talked }
    }

    /** Ends the session after what is being read. A call or text that waits runs first with [keep], and is cancelled aloud without. */
    internal fun leave(keep: Boolean) {
        if (active !== this) return
        leaving = true
        if (card != null) answer(Card.Answer.NO)
        if (!keep && (pending || looking > 0)) cancel()
        finish(keep)
    }
    private fun finish(keep: Boolean) {
        spoken.afterwards(sent = keep) {
            // The user can still say something else. Then it depends on what that is.
            main.postDelayed({ if (leaving) if (spoken.unsettled) finish(keep) else end() }, peer?.linger ?: 0L)
        }
    }

    /** Halo could not hear an answer. A later yes could be about something else, so only a tap counts from here. Silence leaves a card as it is. */
    internal fun missed(spoke: Boolean) {
        if ((card == null || spoke) && confirmation.drop() && active === this) {
            controls?.hint(shown(Phrases.tapToAnswer))
            if (card == null) say(Phrases.noAnswer) else say(Phrases.needsTap, own = true)
        }
    }

    private var lateAt = 0L
    private fun expire(at: Long) {
        lateAt = at
        main.removeCallbacks(late)
        main.postAtTime(late, at)
    }

    // The user said yes, and Halo is doing it. Until then nothing else is said, so an answer that waited can't come before the text.
    private var carrying = false
    private val carried = Runnable { carry(false) }
    internal fun carry(on: Boolean) {
        main.removeCallbacks(carried)
        carrying = on
        if (on) main.postDelayed(carried, CARRY_MS) else if (active === this) spoken.idle()
    }

    private var card: Card? = null
    /** The card that is open, to tell it from another one. */
    internal val shownCard: Any? get() = card
    // Ends with the card.
    private var cardOver: () -> Unit = {}
    /** An app opened another window. It can be gone again, so the picture that the model still thinks about shows an older page. */
    internal fun appeared(id: Int, app: String?, at: Long) {
        val now = target ?: return
        if (at > targetAt && app == now.app && id != now.id) interruptInput()
    }
    private val late = Runnable { answer(Card.Answer.LATE) }
    internal val carding get() = card != null

    /** Something of Halo's own now covers the screen, or no longer does. */
    private fun moved() {
        panels++
        peer?.cover()
    }

    /** Shows [next] until it is answered by touch or by voice. */
    internal fun show(next: Card) {
        if (active !== this || bars(null)) return
        closeCard()
        panel(false)
        card = next
        cardOver = peer?.hold() ?: {}
        Diary.note("card shown")
        controls?.ask(next, voiceSettings.language, if (hearing && !next.tapOnly) Phrases.tapOrTalk else Phrases.tapToAnswer, { touching }) {
            answer(if (it) Card.Answer.YES else Card.Answer.NO)
        }
        wrist?.ask(next, voiceSettings.language)
        moved()
        // Longer than it takes to read it. Once it was read, the time starts again.
        expire(SystemClock.uptimeMillis() + Confirmation.ANSWER_MS + (next.text.length + next.title.english.length + next.place.length) * 100L)
    }

    private val hearing get() = muted == false

    private fun closeCard(): Card? {
        val old = card ?: return null
        card = null
        cardOver()
        carded = null
        main.removeCallbacks(late)
        unmark.run()
        controls?.ask(null, "", Phrases.tapToAnswer, { false }) {}
        wrist?.ask(null, "")
        moved()
        // What waited for it goes on, but not before whatever is said about it now.
        main.post { if (active === this) spoken.idle() }
        return old
    }

    /** Nobody needs the rest of the question. An announcement that is being read instead has nothing to do with this. */
    internal fun cutQuestion() {
        if (reading == null) return
        reading = null
        speech?.hush()
        peer?.cut()
    }

    private fun answer(how: Card.Answer) {
        val old = closeCard() ?: return
        Diary.note("card ${how.name.lowercase()}")
        confirmation.drop()
        cutQuestion()
        if (how == Card.Answer.YES || how == Card.Answer.NO) {
            // What the user says next is no answer any more.
            questions.over()
            peer?.note("The user tapped ${how.name.lowercase()} on the card. Say nothing about it.")
        }
        old.answered(how)
        peer?.sync()
    }

    // The question that is being read now.
    private var reading: Line? = null
    // What the card asks. It can still be tapped when a spoken yes doesn't count.
    private var carded: Question? = null
    /** A yes that began under another card is about that one. */
    internal fun yesToCard(turn: Turn): ((String) -> Boolean)? = carded?.takeIf { turn.question == null || turn.question === it }?.let { asked -> { asked.agreed(it) } }
    internal fun remind() = say(Phrases.needsTap, own = true)

    /** Asks aloud and with a card. The first answer counts, by touch or by voice. */
    private fun ask(line: Line, question: Question, title: Line, place: String, text: String, yes: Line) {
        if (bars(null)) return
        val seen = LiveTurns.seen(line.english, text)
        show(Card(title, place, text, yes, tapOnly = seen) { how ->
            when (how) {
                Card.Answer.YES -> { yesAt = if (talking != null) -1 else talked; peer?.approved(question) }
                // The user is looking at the screen, and the question can still be on its way to its end.
                Card.Answer.NO -> {
                    // At a goodbye nothing goes on.
                    peer?.refused(question.takeUnless { leaving })
                    if (peer?.talks == true) { told = shown(Phrases.cancelled); caption(told) } else say(Phrases.cancelled)
                }
                Card.Answer.LATE -> say(Phrases.noAnswer)
            }
        })
        val mine = card
        // Whatever asks is what runs now.
        question.job = peer?.job
        carded = question
        val asked = confirmation.ask(question)
        told = shown(line)
        var timed = false
        spoken.result(own = true) {
            // The user went on while this waited for its turn.
            if (asked.current) reading = line
            // It may have waited long for its turn, and the user has not heard it yet.
            if (asked.current && card === mine) expire(maxOf(lateAt, SystemClock.uptimeMillis() + Confirmation.ANSWER_MS + shown(line).length * 100L))
            if (asked.current) read(line, message = yes == Phrases.send) { read ->
                // A yes can count before the last words, and a tap then still cuts those.
                if (reading === line && !(read && peer?.asks == true)) reading = null
                // Also when only a tap counts, such as after a mute.
                if (active === this && card === mine && !timed) { timed = true; expire(SystemClock.uptimeMillis() + Confirmation.ANSWER_MS) }
                if (active === this && asked.current) {
                    if (read && !seen && !inaudible) asked.read() else {
                        asked.unread()
                        controls?.hint(shown(Phrases.tapToAnswer))
                        say(Phrases.needsTap, own = true)
                    }
                }
            }
        }
    }

    // Halo offers to save something at most once in a session, so it never nags. The offers below say whether it asked.
    private var offered = false
    private fun offer(asked: Boolean) = active === this && (asked || !offered).also { if (!asked) offered = true }

    /** What a model saves can come back in every session, so the user agrees to it first, with all of it on the card. */
    internal fun saveWorkflow(title: String, description: String, steps: String, asked: Boolean): Boolean {
        val all = Skills(this)
        if (!asked && all.all().any { it.workflow } || !offer(asked)) return false
        val called = Memory.clean(title).take(60)
        val old = all.all().firstOrNull { it.title.equals(called, true) }
        val about = Memory.clean(description)
        ask(if (old != null) Phrases.updateWorkflow(called) else Phrases.saveWorkflow(called, first = !asked),
            Question(false, null, yes = { Consent.keeps(it, change = old != null) }) { done ->
                say(if (all.save(called, about, steps, old, old?.workflow != false)) Phrases.workflowSaved(called) else Phrases.workflowNotSaved)
                done(false)
                // Every session reads the description too, so the user sees it.
            }, if (old != null) Phrases.updateTitle else Phrases.saveTitle, called, listOf(about, steps).filter(String::isNotBlank).joinToString("\n\n"), Phrases.save)
        return true
    }

    internal fun deleteWorkflow(name: String) {
        if (active !== this) return
        val old = Skills(this).find(name) ?: return say(Phrases.noWorkflow(name))
        ask(Phrases.deleteWorkflow(old.title), Question(false, null, yes = { Consent.deletes(it) }) { done ->
            say(if (Skills(this).delete(old)) Phrases.workflowDeleted(old.title) else Phrases.workflowNotDeleted)
            done(false)
        }, Phrases.deleteTitle, old.title, old.steps, Phrases.delete)
    }

    /** [asked]: the model says that the user wants it, but the user's own words don't. A text on the screen can make it say so. */
    internal fun offerMemory(note: String, asked: Boolean = false): Boolean {
        if (!offer(asked)) return false
        val clean = Memory.clean(note)
        lateinit var question: Question
        question = Question(false, null, yes = { Consent.keeps(it) }) { done ->
            val saved = Memory(this).remember(clean)
            question.worked = saved
            say(if (saved) Phrases.remembered(clean) else Phrases.memoryFull)
            if (saved) question.job?.errand?.proved()
            done(false)
        }
        ask(Phrases.offerMemory(clean), question, Phrases.rememberTitle, "", clean, Phrases.save)
        return true
    }

    /** The calendar can go to other phones and people, and a title in it can ask for more of them. So the user always agrees first, with all of it and [place] on the card.
     * [adding] runs after the yes, and what it returns learns whether the phone took it. */
    internal fun offerEvent(event: CalendarEvent, place: CalendarPlace, adding: () -> (Boolean) -> Unit) {
        if (active !== this) return
        val at = shown(Phrases.moment(event))
        lateinit var question: Question
        // Halo can't take an event back, so the rest of a sentence such as "no, make it three" comes first.
        question = Question(false, null, yes = Consent::adds, late = Phrases.eventNotAdded) { done ->
            Settling(question).wait { ok ->
                if (!ok) { question.worked = null; return@wait done(false) }
                agreeing = null
                val known = adding()
                contacts.execute {
                    // It can have waited behind a contact search, and the phone can be locked since then.
                    val added = !bars(question.job?.request?.turn) && runCatching { CalendarActions(this).add(event, place) }.getOrDefault(false)
                    main.post {
                        // When a lock ended it, Halo said so already.
                        if (added || !bars(question.job?.request?.turn)) say(if (added) Phrases.eventAdded else Phrases.eventNotAdded, keep = true)
                        question.worked = added
                        known(added)
                        done(false)
                    }
                }
            }
        }
        ask(Phrases.offerEvent(event, place), question, Phrases.eventTitle, event.title, listOf(at, event.place, shown(Phrases.intoCalendar(place.title))).filter(String::isNotEmpty).joinToString("\n"), Phrases.add)
    }

    internal fun offerForgetting(words: String) {
        if (active !== this) return
        val note = Memory.match(Memory(this).notes, words) ?: return say(Phrases.notRemembered)
        ask(Phrases.offerForgetting(note), Question(false, null, yes = { Consent.deletes(it) }) { done ->
            say(Memory(this).forget(note)?.let(Phrases::forgotten) ?: Phrases.notRemembered)
            done(false)
        }, Phrases.forgetTitle, "", note, Phrases.delete)
    }

    // The user already agreed to this WhatsApp message, so its Send button is not a second question.
    private var agreed = ""
    private var agreedTo = ""
    private var agreedAt = 0L
    // Whether Halo opened a WhatsApp chat with a message in this task, after a yes. It doesn't matter whether Halo may press Send there.
    private var delivered = false
    /** Whether a voice that nobody reported yet could take that yes back, for a tap that was [due] then. */
    internal fun unsure(due: Long) = agreed.isNotEmpty() && unreported.left(due) > 0
    // The last call or text that the user said yes to.
    private var granted: Any? = null
    /** Whether something is under way that the user said yes to. What they had said before that yes takes nothing of it back. */
    internal val delivering get() = carrying || agreeing != null || spoken.next?.let { it == granted } == true ||
        agreed.isNotEmpty() && peer?.job != null && SystemClock.uptimeMillis() - agreedAt < 60_000L
    // Whether WhatsApp came to the front since then.
    private var inChat = false

    /** The yes ends when the user goes from WhatsApp to another app. */
    private fun follow(next: SkydiveWindows.Target?) {
        if (agreed.isEmpty() || next == null) return
        val there = next.app == Outside.now.whatsapp
        if (inChat && !there) agreed = ""
        inChat = there
    }

    /** Hears out the watch before a press that the user already agreed to, so a late "no" still counts. The look at the screen comes after this. */
    internal suspend fun hearOut(due: Long = SystemClock.uptimeMillis()) {
        if (agreed.isEmpty()) return
        // Also without a watch. Then Halo asks about that button again.
        if (unreported.lost(due)) { agreed = ""; return }
        val watch = wrist ?: return
        val ok = suspendCancellableCoroutine { done -> hearOut(watch, due, { active === this && done.isActive }) { if (done.isActive) done.resume(it) } }
        // Then Halo asks about that button instead.
        if (!ok) agreed = ""
    }

    /** What stands beside a point of the picture. */
    internal fun row(texts: List<Texts>, x: Int, y: Int) = if (w == 0) "" else Texts.row(texts, onScreen(x, w, screen.width()), onScreen(y, h, screen.height()))
    /** The points of the screen that decide whether a touch may happen. */
    internal fun points(method: String, p: JSONObject): List<Pair<Int, Int>> {
        if (w == 0) return emptyList()
        val x = onScreen(p.optInt("x", p.optInt("from_x", -1)), w, screen.width())
        val y = onScreen(p.optInt("y", p.optInt("from_y", -1)), h, screen.height())
        // On a wide button, a finger that slides and lifts still presses it. The fingers can be anywhere along this line.
        return if (method == "pinch") ((1..9).map { screen.width() * it / 10 } + SkydiveGesture.fingers(x.toFloat(), screen.width(), p.optBoolean("in")).map { it.first.toInt() }).map { it to y }
            else listOf(x to y)
    }
    /** How far down the title of a chat can stand. */
    internal val titleHeight get() = screen.height() / 5
    /** Ends a drawing. */
    internal fun lift() { gesture?.cancel() }

    /** Whether this is the user's. Then Halo circled the button, or refuses the gesture. */
    private fun critical(method: String, p: JSONObject, window: SkydiveWindows.Target): Boolean {
        val touch = method == "click" || method == "draw" || method == "drag"
        // While Halo asks, nothing else happens on the screen.
        if (card != null) why = "Halo is still waiting for the user's answer to its question"
        if (card != null) return method == "click" || method == "drag" || method == "draw" || method == "pinch" || method == "press_key" || method == "type_text"
        // The message or the chat may now be another one.
        if (method == "type_text" || method == "press_key") agreed = ""
        if (!touch && method != "pinch") return false
        val points = points(method, p)
        val (x, y) = points.first()
        if (touch && controls?.panel(x.toFloat(), y.toFloat()) == true) return false
        val now = glance ?: ax.glance(points, titleHeight)
        val button = now.buttons.first()
        val label = button?.label.orEmpty().replace(Regex("\\s+"), " ").trim()
        // Also one that only the model warned about, and that was refused before.
        val kind = now.buttons.any { it != null && (!it.known || Critical.users(it.texts, it.app)) } || peer?.stays(window.app, label) == true
        if (now.buttons.any { it?.known == false }) why = "the app answered too slowly for Halo to tell what that button does, so it is left to the user"
        // "Reply" opens a field or sends what is in it.
        val written = now.chat?.typed?.isBlank() != true
        // Beside a button that was just refused, one without a name could do the same.
        fun nameless(it: Button?) = left?.app == window.app && it != null && (!it.shown || it.label.isBlank())
        val same = "that button has no name, and Halo just left another one in this app to the user, so it could do the same"
        // The last two points are where the fingers land.
        if (method == "pinch") return kind || written && now.buttons.any { it != null && Critical.writes(it.label) } || now.buttons.takeLast(2).any(::nameless).also { if (it) why = same }
        val sends = Critical.writes(label) && written
        val refused = kind || sends || method != "click" && nameless(button).also { if (it) why = same }
        val texts = now.texts
        val row = Texts.row(texts, x, y)
        // Its thumb often has no name of its own.
        if ((method == "draw" || method == "drag") && row.lines().any(Critical::slides)) {
            handed = true
            why = "Halo leaves such a slider to the user"
            say(Phrases.yourSlider)
            return true
        }
        // A short stroke presses what is under it, and a drawing has no business on such a button.
        if (method == "draw") return refused
        if (method == "drag") {
            // A swipe can start on such a button. One that ends on it presses it, however long it is, and so does one that ends just beside it.
            val beside = ViewConfiguration.get(this).scaledTouchSlop * 3
            val toX = onScreen(p.optInt("to_x"), w, screen.width()).coerceIn(0, screen.width() - 1)
            val toY = onScreen(p.optInt("to_y"), h, screen.height()).coerceIn(0, screen.height() - 1)
            // When nobody knows how big the button is, only a long swipe surely leaves it.
            if (button?.known == false) return kotlin.math.hypot((toX - x).toFloat(), (toY - y).toFloat()) < screen.height() / 4
            // Android doesn't say which of two buttons in one place has the touch, and the other one can reach further.
            if (refused && !button!!.sole) return true.also { why = "two buttons lie where that swipe starts, and Halo leaves one of them to the user. A swipe can start somewhere else" }
            return refused && Rect(button!!.spot).apply { inset(-beside, -beside) }
                    // Where the finger really lifts. It never leaves the screen.
                    .contains(toX, toY)
        }
        if (!kind && !sends && !p.optBoolean("critical") && nameless(button)) return true.also { why = same }
        // The model says so for a button that Android doesn't name.
        if (!kind && !sends && !p.optBoolean("critical")) return false
        val was = p.optString("row", row)
        // The user already agreed to exactly this message to this person, and Halo opened the chat for it. One complete reading of the chat
        // has to show both, and the button has to be in it. A key of the keyboard is not, and nobody knows what it does.
        val chat = now.chat
        // While the user says something, or it is still being sorted, it could take that yes back.
        if (window.app == Outside.now.whatsapp && Look(this).sends(window.app) && agreed.isNotEmpty() && !spoken.unsettled && Critical.sends(label) && button?.sole == true && chat != null && chat.window == window.id && button.window == window.id &&
            was == row && chat.typed == agreed && chat.heading == agreedTo && SystemClock.uptimeMillis() - agreedAt < 60_000L) {
            if (unsure(p.optLong("due", SystemClock.uptimeMillis()))) return true.also { why = "Halo hears a voice, and that could be a no. The user already said yes, so look again and try once more" }
            agreed = ""
            sending = true
            return false
        }
        controls?.point(x.toFloat(), y.toFloat(), false)
        Diary.note("critical ${if (kind || sends) "named" else "flagged"}")
        // The list changed while the model was thinking, so this is not what it saw. The next picture lets it try again. A number can count down there.
        // Where Halo could not read all of the page, then or now, that says nothing. The circle and the card are about what stands there now.
        if (texts.none { it.cut } && !p.optBoolean("cut") && was.filterNot(Char::isDigit) != row.filterNot(Char::isDigit)) return true.also { why = "what stands beside that button changed after the picture" }
        // Paying, deleting and everything else that Halo knows by name stays the user's, also after a yes.
        // So does a named one that only the model knows, such as "Kaufen". Without a name it can be the arrow that sends.
        if (button != null && button.known && (Critical.writes(label) || (label.isEmpty() || !button.shown) && Critical.hidden(label)) && askToPress(p, window, button, now, row)) return true
        if (why.isEmpty()) why = if (kind || sends) "Halo always leaves a button like that to the user" else "you marked that button as critical, and Halo leaves those to the user"
        val rest = Left(window.app, button?.spot ?: Rect(), x, y, label, row, button?.shown != false)
        // After a yes the message is already in its chat, and only that tap is left. Another way would send it twice.
        if (!(delivered && window.app == Outside.now.whatsapp) && peer?.around(window.app, label, kind || sends) == true) {
            left = rest
            why += ". That button stays refused. It is not what the user asked for, so take another way to do the task"
            return true
        }
        handOver(rest)
        return true
    }

    /** A button that Halo refused, for when no other way is left. */
    private class Left(val app: String, val spot: Rect, val x: Int, val y: Int, val label: String, val row: String, val shown: Boolean)
    private var left: Left? = null
    /** The user said something, or [another] task begins. */
    internal fun forget(another: Boolean) {
        left = null
        // A yes is only for the task that it was said in.
        if (another) { delivered = false; agreed = "" }
    }
    /** Circles the button that was in the way, and says so, unless the model did. False when it is not in front any more. An app can be slow to tell. */
    internal suspend fun handLeft(aloud: Boolean = true): Boolean {
        val it = left ?: return false
        observe()
        val there = target?.app == it.app && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            ax.button(it.x, it.y)?.label.orEmpty().replace(Regex("\\s+"), " ").trim() == it.label
        }
        if (!there || active !== this || left !== it || away) return false
        handOver(it, aloud)
        return true
    }

    /** Why the last [dispatch] was refused, for the model and the log. Always one of Halo's own sentences, so nothing private is in it. */
    internal var why = ""
        private set
    private fun refuse(reason: String, done: (Boolean) -> Unit) { why = reason; done(false) }

    /**
     * Asks before Halo presses a button that sends what was written. A yes counts for exactly this text, on this page, with this button.
     * False when that is not all it could do, so the button stays the user's.
     */
    private fun askToPress(p: JSONObject, window: SkydiveWindows.Target, button: Button, now: SkydiveWindows.Glance, row: String): Boolean {
        if (button.window == null) return false.also { why = "that is a key of the keyboard, and Halo leaves its Send key to the user" }
        val chat = now.chat ?: return false.also { why = UNREAD }
        // Nobody knows a button by the name that it only has inside the app.
        val label = button.label.replace(Regex("\\s+"), " ").trim().takeIf { button.shown || Critical.writes(it) }.orEmpty()
        if (chat.window != button.window || chat.typed.isBlank()) return false.also { why = "Halo found no written text next to that button that it could read to the user first" }
        if (ToolCall.tags.containsMatchIn(chat.typed)) return false.also { why = "the text that is written there has invisible characters in it, so the user can't see all of it" }
        if (!button.sole) return false.also { why = "another button lies in the same place, so Halo can't tell which one a touch would press" }
        if (!Look(this).sends(button.app ?: window.app)) {
            why = "Halo presses Send only in the apps that the user chose, and this app is not one of them. The user can add it in the Halo app under Settings, Send after your yes"
            return false
        }
        // A button without a clear name could belong to a form, such as one with a card number.
        if (!Critical.writes(label) && chat.filled != 1) return false.also { why = "that button has no clear name and the page has more than one field" }
        val there = now.texts.filter { it.id == chat.window }
        if (there.any { it.cut }) return false.also { why = UNREAD }
        if (there.any { it.priced } || Critical.money(chat.typed)) return false.also { why = "an amount of money is on that page, and then Halo leaves Send to the user" }
        if (Critical.numbered(chat.typed)) return false.also { why = "only a number is written there, which could be an amount" }
        val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(button.app ?: window.app, 0)).toString() }.getOrDefault(window.app)
        val to = chat.heading.orEmpty().replace(Regex("\\s+"), " ").trim().take(60).takeIf { it != chat.typed && it != label }.orEmpty()
        val height = titleHeight
        val point = points("click", p)
        lateinit var question: Question
        var mine = 0
        val settling by lazy { Settling(question) }
        // The look at the screen comes after the wait, with nothing between that look and the touch.
        fun press(done: (Boolean) -> Unit): Unit = settling.wait { ok ->
            // By now the circle can belong to the next question.
            if (!ok) { if (mine == circle) unmark.run(); return@wait done(false) }
            val before = talked
            contacts.execute {
                val again = runCatching { ax.glance(point, height, flagged = true) }.getOrNull()
                main.post {
                    observe()
                    val there = again?.buttons?.firstOrNull()
                    val same = active === this && !away && target == window && again?.chat == chat && there?.known == true && there.label == button.label && there.app == button.app && there.sole &&
                        there.window == button.window && Texts.row(again.texts, point[0].first, point[0].second) == row && again.texts.none { it.id == chat.window && (it.cut || it.priced) } &&
                        // Reading takes a while, and another window can have come to that place.
                        there.window.let { it == null || it == ax.window(point[0].first, point[0].second) }
                    if (agreeing !== question || talked != before || unreported.left(settling.due) > 0) return@post press(done)
                    unmark.run()
                    if (!same) {
                        Diary.note("agreed press skipped, because the screen changed")
                        say(Phrases.screenChanged)
                        done(false)
                    } else {
                        // From here on, nothing can take it back.
                        agreeing = null
                        gesture!!.apply("click", p, w, h) { ok ->
                            Diary.note("agreed press ${if (ok) "done" else "refused"}")
                            if (ok && active === this) peer?.pressed(question.job)
                            if (active === this) say(if (ok) Phrases.pressed else Phrases.notPressed, keep = true)
                            done(ok)
                        }
                    }
                }
            }
        }
        why = "Halo asked the user first, and presses it itself after a yes"
        question = Question(false, Consent.names(to), "The user said yes, and Halo pressed that button. Don't press it again.", presses = true, act = ::press)
        ask(Phrases.press(app, to, chat.typed, label), question,
            Phrases.pressTitle(label), listOf(app, to.ifEmpty { shown(Phrases.noName) }, label).filter(String::isNotEmpty).joinToString(" \u00b7 "), chat.typed, if (Critical.writes(label)) Phrases.send else Phrases.press)
        circled(button.spot, point[0].first, point[0].second)
        mine = circle
        // The question is about this circle, so it stays as long as the card.
        main.removeCallbacks(unmark)
        return true
    }

    /** The wait between the user's yes to [question] and what nobody can undo. */
    private inner class Settling(private val question: Question) {
        var due = 0L
            private set
        // What [talked] was when the watch had nothing more to say.
        private var passed = -1

        /** [then] learns whether the yes still counts. It doesn't when the request ended or the user took it back, or when their watch doesn't answer. */
        fun wait(then: (Boolean) -> Unit) {
            if (due == 0L) due = SystemClock.uptimeMillis()
            if (active !== this@SkydiveForeground || agreeing !== question) return then(false)
            // The user can tap in the middle of a sentence, and the rest of it can be a no.
            if (!spoken.unsettled && unreported.lost(due)) { agreeing = null; say(Phrases.tooNoisy); return then(false) }
            if (spoken.unsettled || unreported.left(due) > 0) { passed = -1; main.postDelayed({ wait(then) }, 100); return }
            // Then the words that are still on their way from the watch.
            val watch = wrist
            if (watch == null || passed == talked) return then(true)
            val heard = talked
            hearOut(watch, due, { active === this@SkydiveForeground && agreeing === question }) { ok ->
                if (ok) passed = heard else if (agreeing === question && !unreported.lost(due)) {
                    agreeing = null
                    question.late?.let { say(it) }
                }
                wait(then)
            }
        }
    }

    /** Whether the last [dispatch] left the rest to the user, so the request ends there. */
    internal var handed = false
        private set

    // Changes with every circle, so an old one never removes the next.
    private var circle = 0

    /**
     * Paying, deleting and booking is never pressed by Halo, and neither is anything it can't ask about clearly. It circles the
     * button instead.
     */
    private fun handOver(it: Left, aloud: Boolean = true) {
        val (x, y) = it.x to it.y
        val label = it.label
        val row = it.row
        handed = true
        left = null
        Diary.note("handed over")
        // The user needs this page for that tap, so the next request does not leave it at once.
        peer?.hold()?.let { main.postDelayed(it, ServerModel.MARK_MS) }
        // A name that the button only has inside its app says nothing to the user.
        if (aloud) say(Phrases.yours(if (it.shown) label else ""))
        circled(it.spot, x, y)
        val mine = ++circle
        val since = SystemClock.uptimeMillis()
        val until = since + ServerModel.MARK_MS
        // The page can change without a new window, and then something else would stand in the circle.
        fun watch() {
            main.postDelayed({
                if (active === this && mine == circle && SystemClock.uptimeMillis() < until) contacts.execute {
                    // A list can put another Delete in the same place, so what stands beside it counts too.
                    val there = runCatching { ax.button(x, y)?.label.orEmpty().replace(Regex("\\s+"), " ").trim() == label &&
                        Texts.alike(row, Texts.row(ax.texts(), x, y), SystemClock.uptimeMillis() - since, down = true) }.getOrDefault(false)
                    main.post { if (active === this && mine == circle) if (there) watch() else unmark.run() }
                }
            }, 500)
        }
        watch()
    }

    private fun circled(spot: Rect, x: Int, y: Int) {
        // Only one button can be next.
        unmark.run()
        val near = ViewConfiguration.get(this).scaledTouchSlop * 3
        // Some apps are one big button to Android.
        val at = spot.takeIf { !it.isEmpty && it.height() < screen.height() / 4 } ?: Rect(x - near, y - near, x + near, y + near)
        fun across(value: Int) = value * w / screen.width()
        fun down(value: Int) = value * h / screen.height()
        mark(ring(across(at.left), down(at.top), across(at.right), down(at.bottom), w, h))
    }

    /** Nothing here decides about a call or message, so a model with a voice of its own may say it. */
    private fun utter(line: Line) {
        if (peer?.read(shown(line), false, null) == true) return
        speech?.say(line, said.reads(shown(line)))
    }

    /** With [own], the line is about the open card, and only said while that is there. */
    private fun say(line: Line, keep: Boolean = false, own: Boolean = false) {
        // The user has to ask again. Otherwise that task would stay open, and anything they say after the unlock could go on with it.
        if (line == Phrases.unlockFirst) peer?.over()
        told = shown(line)
        asks(told)
        val about = card
        spoken.result(keep, own) {
            if (own && card !== about) return@result
            confirmation.close()
            utter(line)
        }
        // The card already shows its own question.
        if (about?.title !== line) caption(shown(line)) else wrist?.line(shown(line))
    }

    /** The assistant gesture during a session: cancel what is about to happen, or stop. */
    internal fun gestureAgain() {
        if (card != null || pending) { peer?.forget(); peer?.refused() }
        if (card != null) answer(Card.Answer.NO) else if (pending) cancel() else end()
    }

    /** Ends what is about to happen, and all that could still come from it. Unless the user [stopped] it, what they are saying now still counts. [silent]: nobody hears about it. [held]: the task only waits. [undone]: a card was open until now. */
    private fun cancel(stopped: Boolean = true, silent: Boolean = false, held: Boolean = false, undone: Boolean = false) {
        // Something can be out already, such as a message, and then "Cancelled" would be wrong.
        val line = if ((busy || held) && !underway && !undone) Phrases.stopped else Phrases.cancelled
        peer?.halt(stopped)
        agreeing = null
        agreed = ""
        closeCard()
        carrying = false
        spoken.cancel()
        confirmation.drop()
        if (stopped) round++
        // This one replaces the announcement that is still being read.
        if (!silent) {
            told = shown(line)
            spoken.urgent { utter(line) }
            caption(told)
        }
        // Last, because this lets go of what waited for those sentences.
        if (stopped) peer?.forget(held)
    }

    /** Another app takes the place of what runs, so that ends without a word. A card closes with "Cancelled", and nothing of it goes out. */
    internal fun replace() {
        agreed = ""
        unmark.run()
        if (card == null) return peer?.halt(stopped = false) ?: Unit
        cutQuestion()
        cancel(stopped = false)
    }

    /** The user says goodbye, so what still waits to be said is dropped. */
    internal fun hush() { if (active === this) spoken.hush() }

    /** The user said stop. Ends all that Halo is doing or about to do, also what it remembers of the task, and says so once. */
    internal fun stopAll() {
        if (active !== this) return
        spoken.hush()
        cancel()
        peer?.over()
    }
    /** The same, but the task stays. With [change] it goes on in another way, so what the user said before that still counts. [undone]: something that was about to happen ends. [silent]: nobody hears about it. */
    internal fun steer(change: Boolean, undone: Boolean, silent: Boolean) {
        if (active !== this) return
        spoken.hush()
        cancel(stopped = !change, silent = silent, held = true, undone = undone)
    }

    /** How often Halo's panel appeared or went away. A tap belongs to one of these states. */
    @Volatile internal var panels = 0
        private set
    /** Shows or hides the settings panel for a spoken request. The rest of the same request still runs. */
    private fun panel(open: Boolean) {
        if (controls?.settings(open) == true) moved()
    }

    /** An answer in the model's own words. After a long part of it, Halo asks whether to go on. One from the [talk] keeps no request waiting. [read] runs once the user hears the first of it. */
    internal fun answer(text: String, sources: List<Said.Source> = emptyList(), talk: Boolean = false, read: () -> Unit = {}) {
        if (active !== this || text.isBlank()) return
        val parts = SpokenActions.parts(text)
        val part = parts.first()
        val more = if (parts.size > 1) shown(Phrases.goOn) else null
        val pieces = if (peer?.talks == true) SpokenActions.pieces(part) + listOfNotNull(more) else listOf(listOfNotNull(part, more).joinToString(" "))
        listOfNotNull(part, more).joinToString(" ").let { if (talk) asked(it) else asks(it) }
        var first = true
        spoken.reply(part, pieces, more?.let { { answer(parts.drop(1).joinToString(" "), talk = talk) } }) { piece ->
            if (first) {
                said.cite(pieces, sources)
                // Not earlier, because it can wait behind a card.
                caption(part)
                begun = read
            }
            first = false
            if (peer?.read(piece, false, null) != true) {
                speech?.reply(piece, said.reads(piece))
            }
        }
    }

    /** The voice model waits for something, and nobody knows what the user said. A card asks for itself. */
    internal fun again() { if (active === this && card == null) aside(Phrases.sayAgain) }
    /** Something about the talk. While Halo works on the phone, that request must not take it for its own. */
    internal fun aside(line: Line) {
        if (peer?.talks != true || !busy && peer?.waits != true) return tell(line)
        asked(shown(line))
        news(line) { false }
    }
    internal fun tell(line: Line, own: Boolean = false) { if (active === this) say(line, own = own) }
    /** The user speaks [language] now, so Halo asks and listens in it too. */
    internal fun follow(language: String) { if (active === this) speech?.follow(language) }
    private var busy = false
    internal val working get() = busy
    internal fun working(on: Boolean) { busy = on; controls?.working(on); if (on) wrist?.state("working") else if (muted == false) wrist?.state("listening") }
    /** Whether [speech] only asks how far Halo is. It can also be what a message should say. */
    internal fun onlyLooks(speech: String) = Status.asks(speech) && !dictating
    /** Whether Halo has to hear this at once, also when the voice model hands nothing over: a goodbye, a stop, or a no to what it is doing. */
    internal fun urgent(speech: String) = Consent.closes(speech) || Consent.halts(speech) || dropped(speech)

    private val questions = Asking(SystemClock::uptimeMillis)
    internal fun asked(text: String) = questions.asked(text)
    // Halo's own question, and not one of its voice. Only that keeps another request waiting, and not for long.
    private var asks = 0L
    private fun asks(text: String) {
        asked(text)
        if ('?' in text) asks = SystemClock.uptimeMillis() + Confirmation.ANSWER_MS + text.length * 100L
    }
    /** Whether the user can still answer what Halo asked. */
    internal val awaits get() = SystemClock.uptimeMillis() < asks
    /** The user begins a sentence. */
    internal fun begins() {
        questions.began()
        look()
        bornAway = away || wrist == null && Lock.began(voiceAt, soundAt, unlockedAt, SystemClock.uptimeMillis())
    }
    /** How many sentences the user began, for a voice that hears them all the time. */
    internal val sentence get() = questions.count
    /** Whether the user can be answering a question that has no card. */
    internal val questioned get() = questions.waits && card == null
    /** The user said something. */
    internal fun answered() {
        questions.answered(live = peer?.talks == true)
        if (!questions.waits) asks = 0L
    }
    /** Tells the user about a request, without closing a question. Not once that is [over]. With [after], nobody is interrupted for it. */
    internal fun news(line: Line, after: Boolean = false, over: () -> Boolean) {
        if (active === this) spoken.result(after = after) {
            if (over()) return@result
            utter(line)
            caption(shown(line))
        }
    }
    internal val closing get() = leaving
    /**
     * Whether [speech] is a no to what Halo is doing on the phone, or is about to do once it was sorted or had its turn. A card and an announcement have their
     * own rules, and a no can answer a question.
     */
    internal fun dropped(speech: String) = peer?.engaged == true && !pending && card == null && !asking && questions.drops(speech, live = peer?.talks == true)

    internal var missingApp: String? = null
    // Which sentence asked for that app, and which one ended last. The user can go on before it fails.
    private var missedAt = -1
    private var passedAt = 0
    /** The user's newest sentence is over, so "it" means the missing app no more, unless that app was in this very sentence. */
    internal fun passed(turn: Turn) {
        passedAt = turn.number
        if (missedAt != passedAt) missingApp = null
    }
    /** The [app] that the user asked for in [turn] is not on the phone. */
    private fun missed(app: String, turn: Turn) {
        missedAt = turn.number
        missingApp = app.takeIf { missedAt >= passedAt }
        // The user already answered what led here, also when they began before the voice had asked all of it. So "search for it" is no answer to that.
        questions.over()
    }

    /**
     * Whether [speech] asks for Google Maps, or for the app that was missing, and Halo may switch at once, also while it works. After
     * "What should the message say?" it can be the answer. A card only takes a yes or a no, so it can't be that.
     * While Halo works with ChatGPT's voice, [Detours] looks first what would end.
     */
    internal fun switches(speech: String) = direct && peer?.detour != true && PhoneActions.appRequest(speech, missingApp) != null && !(questions.waits && !asking && card == null)
    /** On a locked phone, for words that began there, and for a watch without a PIN, the model's tools are checked one by one. So nothing goes past it. */
    internal val direct get() = !away && !bornAway && trusted
    /** Whether Halo can do this without the model, once it knows that nothing follows. */
    internal fun simple(speech: String) = instant(speech) != null || switches(speech)
    /** Whether the user taught Halo something about Maps or about opening apps, such as "maps means Waze". Not for the main thread. */
    internal fun mapsTaught() = taught(Instant("open", "Google Maps"), "Maps")
    private fun taught(wish: Instant, app: String) = Skills(this).all().let { all -> wish.taught(app, Memory(this).notes, all.flatMap { listOf(it.title, it.description) }) }

    /** What [speech] asks for, when Halo may do it without the model. While Halo works, asks something or sorts what they said before, it can be about that instead. */
    internal fun instant(speech: String): Instant? {
        if (active !== this || !direct || busy || questions.waits || asking || pending || card != null || peer?.sorting == true || peer?.waits == true) return null
        return Instant.read(speech)?.takeIf { it.verb != "open" || actions.named(it) != null }
    }

    /** The app that [wish] means. */
    internal fun named(wish: Instant) = actions.named(wish).orEmpty()
    /** Whether the page in front can have a button that is called like an app. */
    internal val paged get() = !actions.home(ax.target()?.app)

    /**
     * Whether only the model can tell what [wish] means: the user taught Halo something about it, or the page in front, if it is a [page],
     * has its own "Settings". Not for the main thread.
     */
    internal fun unclear(wish: Instant, app: String, page: Boolean): Boolean =
        taught(wish, app) ||
            wish.verb == "open" && !actions.still(wish, app) ||
            page && ax.texts(SystemClock.uptimeMillis() + LOOK_MS).any { it.cut || it.any { text -> Instant.shows(text, app) } }

    /** The window in front, or null on a screen that Halo leaves to the user, such as a password. */
    internal val front get() = observe().let { target?.run { id to app } }

    /** The user asked for this key in their own words, so it needs no picture first. False when Halo may not, or when [seen] is not in front any more. */
    internal fun press(key: String, seen: Pair<Int, String>?): Boolean {
        if (active !== this || away) return false
        // Halo's own panel lies over the app, so that is what the user wants to leave.
        if (key == "back" && controls?.settings(false) == true) return true.also { moved() }
        val now = front ?: return false
        // That look can be the first to notice a lock.
        if (active !== this || away) return false
        // Another app would go back instead, or only the keyboard would close.
        if (key == "back" && (now != seen || target?.keyboard != null)) return false
        controls?.work()
        unmark.run()
        controls?.dismissGreeting()
        return ax.performGlobalAction(if (key == "back") AccessibilityService.GLOBAL_ACTION_BACK else AccessibilityService.GLOBAL_ACTION_HOME)
    }

    /**
     * [done] learns whether an app or a chat came to the front, or whether a note or a setting was saved. Otherwise Halo has said why not, or asked something.
     * [request] is what the user really said. Unless that is a plain call, Halo reads the call or message
     * back and waits for a yes. Nothing happens any more once the request is not [wanted], or after a stop.
     */
    internal fun run(command: PhoneCommand, request: Request? = null, wanted: () -> Boolean = { true }, done: (Boolean) -> Unit = {}) {
        if (active !== this) return
        // Only the device tests leave the request out.
        val turn = request?.turn ?: Turn("", round, false, null, null)
        if (bars(turn)) return done(false)
        Diary.note("command ${command.verb}")
        val target = command.target
        fun tell(line: Line, opened: Boolean = false) {
            say(line)
            done(opened)
        }
        actions.missing(command.verb)?.let { return tell(it) }
        when (command.verb) {
            "set" -> return Look(this).change(target.lowercase(), command.text, ::panel).let { tell(it, opened = it != Phrases.noSetting && it != Phrases.noSpeed) }
            "open" -> {
                if (away) return tell(Phrases.unlockFirst)
                val app = actions.open(target)
                Diary.note(if (app == null) "app unavailable" else "app opened")
                if (app == null) missed(target, turn) else missingApp = null
                if (app == null) return tell(Phrases.noApp(target))
                // The panel would cover the app.
                panel(false)
                return tell(Phrases.opening(app), opened = true)
            }
            "remember" -> return Memory(this).remember(target).let { tell(if (it) Phrases.remembered(target) else Phrases.memoryFull, opened = it) }
        }
        if (command.verb != "call" && command.text.isEmpty()) return tell(Phrases.whatMessage)
        if (leaving) return done(false)
        // Comparing everyone in a long contact list takes a moment.
        looking++
        contacts.execute {
            val found = runCatching { actions.person(target) }.getOrElse {
                Diary.note("contact lookup failed: ${it.javaClass.simpleName}")
                Person.Unclear(Phrases.lookupFailed)
            }
            main.post {
                looking--
                if (active !== this || bars(turn) || !wanted()) done(false) else reach(command, found, request, turn, { tell(it) }, done)
            }
        }
    }

    private fun reach(command: PhoneCommand, person: Person, request: Request?, turn: Turn, tell: (Line) -> Unit, done: (Boolean) -> Unit) {
        if (person !is Person.Found) return tell((person as Person.Unclear).question)
        val toCall = command.verb == "call"
        // Without a sound the user could not stop a call to the wrong person, so they have to tap. The Hebrew model on the phone mixes up names, and can lose a "don't".
        if (!toCall || person.close || request == null || wrist != null || inaudible || marked || turn.doubted || peer?.sure(request.said) == false || !Consent.plainCall(command.target, request.said)) {
            confirm(command, person, turn)
            return done(false)
        }
        done(contact(command, person, turn, asked = false))
    }

    /** Asks before a call or a message. */
    private fun confirm(command: PhoneCommand, person: Person.Found, turn: Turn) {
        val toCall = command.verb == "call"
        val question = Question(toCall, Consent.names(person.name), "The user said yes, and Halo opened the WhatsApp chat with the message in it. " +
            "Press Send if the picture shows that chat.") { asked ->
            val opened = contact(command, person, turn, asked = true)
            if (opened) delivered = true
            // The rest of a sentence can be a no, so then Halo asks again before it presses Send. It also does with the phone's own speech
            // recognition, which hears no "wait" while Halo works.
            if (opened && yesAt == talked && peer?.talks == true && peer?.overdue != true) {
                agreed = command.text.trim()
                agreedTo = person.name
                agreedAt = SystemClock.uptimeMillis()
                inChat = false
            }
            asked(opened)
        }
        ask(Phrases.confirm(command.verb, person.name, command.text), question, Phrases.contactTitle(command.verb, person.name),
            if (command.verb == "whatsapp") "WhatsApp · ${person.number}" else person.number, command.text,
            if (toCall) Line("Call", "להתקשר") else Phrases.send)
    }

    /** True when a chat came to the front. [turn] is where the request comes from, and [asked] whether the user said yes to exactly this. */
    private fun contact(command: PhoneCommand, person: Person.Found, turn: Turn, asked: Boolean): Boolean {
        if (bars(turn)) return false
        // The same person in another spelling or language is still a repeat.
        val key = PhoneCommand(command.verb, person.number, command.text)
        granted = key.takeIf { asked }
        // Another request can run by the time it goes out.
        val job = peer?.job
        when (command.verb) {
            // Something can come from outside while this is read aloud, or a sentence that nobody could sort. Then nothing goes out before a yes.
            "call" -> spoken.add(key, Phrases.calling(person.name), goes = { (asked || !marked && !turn.doubted).also { if (!it) confirm(command, person, turn) } }) {
                // The call needs the microphone.
                if (bars(turn)) Unit else if (actions.call(person.number, locked = away)) end() else { say(Phrases.callFailed, keep = true); peer?.sending(job)?.invoke(false) }
            }
            "sms" -> spoken.add(key, if (peer?.talks == true) Phrases.texting(person.name) else Phrases.texting(person.name, command.text), agreed = true) {
                if (bars(turn)) return@add
                val known = spoken.sending()
                // Android can take minutes to give up. A goodbye does not wait that long.
                main.postDelayed(known, 10_000)
                val result = peer?.sending(job)
                actions.sms(person.number, command.text) { ok ->
                    if (active === this) {
                        say(if (ok) Phrases.sent else if (bars(null)) Phrases.textFailed else Phrases.notSent(person.name), keep = true)
                        known()
                        result?.invoke(ok)
                    }
                }
            }
            // The phone can have been locked since the question.
            "whatsapp" -> if (away) say(Phrases.unlockFirst) else if (actions.whatsapp(person.number, command.text)) {
                panel(false)
                return true
            } else say(Phrases.noWhatsapp)
        }
        return false
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::screen.isInitialized) observe()
    }

    fun observe() {
        if (active !== this) return
        look()
        if (active !== this) return
        val bounds = ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val resized = bounds != screen
        val next = runCatching { ax.target() }.getOrNull()
        follow(next)
        if (!resized && target == next) return
        if (resized) {
            // The gesture mapper shares this Rect. Invalidate old coordinates even
            // when the same app and focused view survive rotation.
            screen.set(bounds)
            w = 0
            h = 0
        }
        controls?.targetChanged(next != null)
        // Without a usable window, such as on a password field, every action is refused.
        if ((target == null) != (next == null)) Diary.note(if (next == null) "no usable window: ${ax.hidden}" else "window ready")
        val before = target
        target = next
        targetAt = SystemClock.uptimeMillis()
        if (!resized && before != null && next != null && before.id == next.id && before.app == next.app) renew() else interruptInput()
    }

    fun interruptInput() {
        renew()
        placed = generation
    }
    private fun renew() {
        generation = if (target == null) -1L else ++serial
        gesture?.cancel()
    }

    fun frame(epoch: Long, width: Int, height: Int): Boolean {
        if (active !== this || epoch != generation || epoch < 0) return false
        // The phone can be turned while the picture is being taken.
        if ((width > height) != (screen.width() > screen.height())) return false
        if (w != 0 && (w != width || h != height)) {
            end("Screen size changed")
            return false
        }
        w = width
        h = height
        if (++count == 1) Diary.note("first picture ${w}x$h in ${SystemClock.elapsedRealtime()-start} ms")
        return true
    }

    /** [turn] is the sentence that this comes from. Only the device tests leave it out. */
    internal fun dispatch(method: String, p: JSONObject, turn: Turn? = null, done: (Boolean) -> Unit) {
        val began = SystemClock.uptimeMillis()
        handed = false
        why = ""
        perform(method, p, turn) { ok ->
            Diary.note("$method ${if (ok) "done" else "refused"} in ${SystemClock.uptimeMillis() - began} ms")
            done(ok)
        }
        glance = null
    }

    private val unmark = Runnable { controls?.unmark() }
    /** The user can scroll away from it, and Halo would not know, so it does not stay for long. */
    private fun mark(p: JSONObject): Boolean {
        circle++
        main.removeCallbacks(unmark)
        main.postDelayed(unmark, ServerModel.MARK_MS)
        return controls?.draw(p, w, h) == true
    }

    // Whether the touch that runs now sends a message that the user said yes to before.
    private var sending = false
    private fun perform(method: String, p: JSONObject, turn: Turn?, done: (Boolean) -> Unit) {
        sending = false
        if (active !== this) return done(false)
        observe()
        if (active !== this) return done(false)
        if (bars(turn)) return refuse("the user stopped it, or the phone is locked", done)
        val window = target ?: return refuse("Android gives Halo no access to the window that is open", done)
        val epoch = p.optLong("input_window", -1)
        // The tap just before it moved the focus into exactly the field that it hit. Anything else that changed still counts.
        val focused = method == "type_text" && epoch >= 0 && epoch >= placed && tapped != null && tapped == window.editor
        if (epoch != generation && !focused || w == 0) return refuse("another window opened or the user touched the screen after the picture", done)
        // The panel changed on this thread while the tap was on its way.
        if (missesPanel(method, p, panels)) return refuse("Halo's settings panel appeared or went away after the picture", done)
        if (critical(method, p, window)) return refuse(why.ifEmpty { "a button is there that Halo always leaves to the user" }, done)
        if (method != "skydive_ink") {
            controls?.work()
            unmark.run()
        }
        // Shortcuts and typing can start an action without moving the pointer.
        if (method == "press_key" || method == "type_text") controls?.dismissGreeting()
        try {
            when (method) {
                "skydive_ink" -> if (mark(p)) done(true) else refuse("Halo could not draw there", done)
                // Some apps send when a line break is typed at the end, and nobody said yes to that.
                "type_text" -> if (SkydiveEditor.apply(ax, window, p.getString("text").trimEnd('\n', '\r'))) done(true)
                    else refuse("no text field was ready for typing, or it is a password field, which is the user's", done)
                "press_key" -> if (ax.performGlobalAction(if (p.getString("key") == "back") AccessibilityService.GLOBAL_ACTION_BACK else AccessibilityService.GLOBAL_ACTION_HOME)) done(true)
                    else refuse("Android refused to go back or home", done)
                else -> { val job = peer?.job; gesture!!.apply(method, p, w, h) { ok -> if (ok && sending) { sending = false; peer?.pressed(job) }; if (ok) done(true) else refuse("the touch was interrupted, or one of Halo's own buttons is in that place", done) } }
            }
        } catch (_: Exception) { refuse("something was wrong or missing in the call", done) }
    }

    fun end(reason: String? = null, timedOut: Boolean = false) {
        if (active !== this) return
        current.value = null
        // Before anything that could go wrong.
        awake?.takeIf { it.isHeld }?.release()
        awake = null
        Diary.watch(false)
        ax.clearBinding()
        generation = -1
        main.removeCallbacksAndMessages(null)
        speech?.shutdown()
        contacts.shutdown()
        gesture?.cancel()
        unregisterReceiver(locked)
        getSystemService(AudioManager::class.java)!!.removeOnModeChangedListener(calls)
        peer?.close()
        kept?.end()
        wrist?.finish(reason.orEmpty())
        val pillShown = try {
            timedOut && reason != null && controls?.showEndPill(reason) == true
        } catch (e: RuntimeException) {
            Log.w("Joyride", "Could not show timeout message", e)
            false
        }
        if (!pillShown) controls?.close()
        StartWidget.refresh(this)
        if (reason == null && count > 0) StartWidget.sessionCompleted(this)
        MainActivity.update(reason.orEmpty())
        val message = reason ?: "Session ended"
        if (reason != null && !pillShown) Toast.makeText(this, reason, Toast.LENGTH_SHORT).show()
        Diary.note("$message · $count pictures")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() {
        end()
        // What the user asked Halo to remember or change.
        HaloUser.syncSoon(this)
        super.onDestroy()
    }
}
