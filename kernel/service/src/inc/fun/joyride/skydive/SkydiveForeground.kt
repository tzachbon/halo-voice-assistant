package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.os.*
import android.util.Log
import android.view.WindowManager
import android.widget.Toast
import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.MainActivity
import inc.`fun`.joyride.Memory
import inc.`fun`.joyride.Person
import inc.`fun`.joyride.PhoneActions
import inc.`fun`.joyride.PhoneCommand
import inc.`fun`.joyride.R
import inc.`fun`.joyride.ServerSettings
import inc.`fun`.joyride.StartWidget
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.concurrent.Executors

/** A call or message starts only from a current picture. Without one it can be from before a stop, or from words on another screen. */
internal fun needsPicture(command: PhoneCommand?) = command?.verb in setOf("call", "sms", "whatsapp")

/** The same for a server's model. [seen] is the window in its picture, or null without one. */
internal fun outdated(seen: Long?, now: Long) = seen != now || now < 0

/** A touch aimed before Halo's panel appeared or went away could hit something else. */
internal fun missesPanel(method: String, p: JSONObject, panels: Int) =
    (method == "click" || method == "drag") && p.optInt("panel", panels) != panels

class SkydiveForeground : android.app.Service() {
    companion object {
        private val current = MutableStateFlow<SkydiveForeground?>(null)
        val session = current.asStateFlow()
        val active get() = current.value
    }
    private val main = Handler(Looper.getMainLooper())
    private val timing by lazy { JSONObject(assets.open("skydive/timing.json").bufferedReader()
        .use { it.readText() }) }
    private val transport get() = timing.getJSONObject("transport")
    val handshake get() = transport.getInt("skydiveHandshakeMs")
    private val deadline = Runnable { end("Connection timed out") }
    private val start = SystemClock.elapsedRealtime()
    private lateinit var ax: SkydiveWindows
    private lateinit var screen: Rect
    private var controls: SkydiveOverlays? = null
    private var gesture: SkydiveGesture? = null
    private var peer: AssistantModel? = null
    private var microphone: SessionMicrophone? = null
    private var speech: LabelSpeech? = null
    private val voiceSettings by lazy { VoiceSettings(this) }
    internal val muted get() = microphone?.muted
    /** Whether a touch that arrives now can be Halo's own. */
    internal val touching get() = gesture?.touching == true
    private var target: SkydiveWindows.Target? = null
    private var serial = 0L
    private var w = 0
    private var h = 0
    private var count = 0
    // Use the encoder clock. Main-thread delivery can batch several callbacks.
    private var secondStart = 0L
    private var inSecond = 0
    private var peak = 0
    @Volatile var generation = -1L
        private set
    private val locked = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = end("Screen locked")
    }
    override fun onBind(intent: Intent?) = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") { end(); stopSelf(); return START_NOT_STICKY }
        if (active != null) return START_NOT_STICKY
        val projection = intent?.getParcelableExtra("projection", Intent::class.java)
        val task = intent?.getStringExtra("task")
        val access = SkydiveWindows.instance
        if (access == null || task == null || (projection == null && !access.canCapture)) { stopSelf(); return START_NOT_STICKY }
        Diary.open(this)
        Diary.watch(true)
        ax = access
        ax.dismissEndAlert()
        val manager = getSystemService(NotificationManager::class.java)!!
        manager.createNotificationChannel(NotificationChannel("session", getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0, Intent(this, javaClass).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val note = Notification.Builder(this, "session").setSmallIcon(R.drawable.notification_cursor)
            .setContentTitle(getString(R.string.session_active)).setContentText(getString(R.string.tap_to_stop))
            .setContentIntent(stop).setOngoing(true).build()
        val audio = if (task.isEmpty()) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        val sharing = if (projection != null) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        startForeground(1, note, sharing or audio)
        microphone = if (task.isEmpty()) SessionMicrophone(
            record = { enabled, applied -> peer?.setRecording(enabled, applied) },
            status = {
                if (active === this) {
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
        ) else null
        speech = microphone?.let { labelSpeech(this, main, it, voiceSettings) {
            // Not say(), because a question that is being read stays open.
            if (active === this) spoken.result { speech?.say(Phrases.voiceServerRefused) }
        } }?.also { it.idle = { spoken.idle() } }
        current.value = this
        registerReceiver(locked, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
        try {
            screen = ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds
            controls = SkydiveOverlays(ax, timing.getJSONObject("overlay").getLong("announcementMs"), ::interruptInput, ::editServer) { end() }
            gesture = SkydiveGesture(ax, screen, controls!!, timing.getJSONObject("input").getLong("skydiveHoldMs"))
            MainActivity.update(getString(R.string.connecting))
            StartWidget.refresh(this)
            check(ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            // Comparing names is slow the first time, so do it before the user asks for someone.
            Thread(actions::prepare).start()
            val server = ServerSettings(this)
            val version = packageManager.getPackageInfo(packageName, 0).versionName
            Diary.note("session $version ${if (server.enabled) "server" else "openai"} ${if (projection == null) "screenshots" else "sharing"}")
            peer = (if (task.isEmpty() && server.enabled) ServerModel(this, ax, server) { voiceSettings.language }
                else SkydivePeer(this, task, projection, captureSize())).also { it.start() }
            main.postDelayed(deadline, handshake.toLong())
            main.postDelayed({ end(getString(R.string.pill_timeout), timedOut = true) },
                transport.getLong("skydiveCallMs"))
        } catch (_: Exception) { end("Could not start screen sharing. Check app control and try again.") }
        return START_NOT_STICKY
    }

    fun connected(voice: Boolean) {
        if (active !== this) return
        main.removeCallbacks(deadline)
        val setup = getSharedPreferences("setup", MODE_PRIVATE)
        val first = voice && setup.getBoolean("first_call", false)
        if (first) setup.edit().remove("first_call").apply()
        val greeting = Memory(this).name.let { if (first) Phrases.firstCall(it) else Phrases.greeting(it) }
        controls?.connected(shown(greeting).takeIf { voice }, stay = first)
        // Speak first, so the microphone opens only once the greeting has ended.
        if (voice) utter(greeting)
        if (voice) microphone?.connect() else MainActivity.update(getString(R.string.working))
        observe()
        Diary.note("connected in ${SystemClock.elapsedRealtime()-start} ms")
    }

    internal fun setMicrophoneMuted(value: Boolean) {
        if (active !== this) return
        if (value) confirmation.drop()
        microphone?.mute(value)
    }

    private var voiced = 0L
    internal fun heard(bands: DoubleArray) {
        controls?.hear(bands)
        val now = SystemClock.uptimeMillis()
        if (bands.average() > .12) {
            if (voiced == 0L) Diary.note("voice begins")
            voiced = now
        } else if (voiced != 0L && now - voiced > 600) {
            Diary.note("voice ended ${now - voiced} ms ago")
            voiced = 0
        }
    }

    private val actions by lazy { Outside.now.phone(ax) }
    // One at a time, so two requests keep their order.
    private val contacts = Executors.newSingleThreadExecutor()
    // Changes when the user cancels, so a contact that is still being looked up is not called afterwards.
    private var requests = 0
    // Contacts that are being looked up now.
    private var looking = 0
    // Halo is about to close, so no call or message can begin.
    private var leaving = false
    private val waiting = Any()
    private val spoken = SpokenActions(SystemClock::uptimeMillis,
        { time, run -> main.postAtTime({ if (active === this) run() }, waiting, time) },
        { main.removeCallbacksAndMessages(waiting) },
        { line, told ->
            this.told = shown(line)
            controls?.announce(shown(line))
            peer?.note("Halo said in its other voice: ${shown(line)}")
            speech?.say(line, told) ?: told(false)
        },
        { speech?.speaking == true },
        Phrases.notAnnounced)

    private fun shown(line: Line) = line.words(voiceSettings.language).text

    /** The last of Halo's own lines, so a server knows what the user is answering. */
    internal var told = ""

    private val confirmation = Confirmation(SystemClock::uptimeMillis)

    internal val asking get() = confirmation.waiting
    /** Whether a call or message was announced and can still be cancelled. */
    internal val pending get() = spoken.pending
    internal fun cancelPending() { if (active === this && spoken.pending) cancel() }

    /** What the user was asked, now that they said something. */
    internal fun question(): Question? {
        // They are still here.
        leaving = false
        spoken.stay()
        return confirmation.take()
    }

    /** Ends the session after what is being read. A call or text that waits runs first with [keep], and is cancelled aloud without. */
    internal fun leave(keep: Boolean) {
        if (active !== this) return
        leaving = true
        if (!keep && (spoken.pending || looking > 0)) cancel()
        spoken.afterwards(sent = keep) { main.postDelayed({ if (leaving) end() }, peer?.linger ?: 0L) }
    }

    /** Halo could not hear an answer. A later yes could be about something else, so the question ends here. */
    internal fun missed() { if (confirmation.drop() && active === this) say(Phrases.noAnswer) }

    private fun ask(line: Line, question: Question) {
        val asked = confirmation.ask(question)
        told = shown(line)
        spoken.result {
            // The user went on while this waited for its turn.
            if (asked.current) peer?.note("Halo asked in its other voice: ${shown(line)} Stay silent until the user has answered.")
            if (asked.current) speech?.say(line) { read ->
                if (read) asked.read() else if (active === this && asked.current) say(Phrases.notAnnounced)
            }
        }
        controls?.announce(shown(line))
    }

    /** Nothing here decides about a call or message, so a model with a voice of its own may say it. */
    private fun utter(line: Line) { if (peer?.speak(shown(line)) != true) speech?.say(line) }

    private fun say(line: Line) {
        told = shown(line)
        spoken.result {
            confirmation.close()
            utter(line)
        }
        controls?.announce(shown(line))
    }

    /** The assistant gesture during a session: cancel what is about to happen, or stop. */
    internal fun gestureAgain() {
        if (spoken.pending) cancel() else end()
    }

    private fun cancel() {
        spoken.cancel()
        confirmation.drop()
        requests++
        // This one replaces the announcement that is still being read.
        told = shown(Phrases.cancelled)
        spoken.urgent { utter(Phrases.cancelled) }
        controls?.announce(shown(Phrases.cancelled))
    }

    /** How often Halo's panel appeared or went away. A tap belongs to one of these states. */
    @Volatile internal var panels = 0
        private set
    /** Changes with the window and with Halo's panel. A screenshot from before that is dropped, however late it is. */
    internal val view get() = generation.let { if (it < 0) it else it + panels }

    private var panelChanged = Long.MIN_VALUE / 2
    // ponytail: a picture can be this old when it arrives. Carry the capture time through the encoder if that is ever too short.
    internal val covered get() = SystemClock.uptimeMillis() - panelChanged < 1_000L

    /** Shows or hides the settings panel for a spoken request. The rest of the same request still runs. */
    private fun panel(open: Boolean) {
        if (controls?.settings(open) != true) return
        panels++
        panelChanged = SystemClock.uptimeMillis()
        peer?.cover()
    }

    /** The form holds a key, so the session ends before it appears. */
    private fun editServer() {
        end()
        ax.startActivity(Intent(ax, MainActivity::class.java).putExtra(MainActivity.MODEL, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** An answer in the model's own words. */
    internal fun answer(text: String) {
        if (active !== this || text.isBlank()) return
        spoken.reply(text) { if (peer?.speak(text) != true) speech?.reply(text) }
        controls?.announce(text)
    }

    internal fun tell(line: Line) { if (active === this) say(line) }
    /** The user speaks [language] now, so Halo asks and listens in it too. */
    internal fun follow(language: String) { if (active === this) speech?.follow(language) }
    internal fun working() { controls?.work() }

    /**
     * [done] learns whether an app or a chat came to the front. Otherwise Halo has said why not, or asked something.
     * A server's model also sends the user's [request]. Unless that is a plain call, Halo reads the call or message
     * back and waits for a yes.
     */
    internal fun run(command: PhoneCommand, request: String? = null, done: (Boolean) -> Unit = {}) {
        if (active !== this) return
        Diary.note("command ${command.verb}")
        val target = command.target
        command.language?.let { speech?.follow(it) }
        fun tell(line: Line, opened: Boolean = false) {
            say(line)
            done(opened)
        }
        actions.missing(command.verb)?.let { return tell(it) }
        when (command.verb) {
            "set" -> return tell(Look(this).change(target.lowercase(), command.text, ::panel))
            "open" -> {
                val app = actions.open(target) ?: return tell(Phrases.noApp(target))
                // The panel would cover the app.
                panel(false)
                return tell(Phrases.opening(app), opened = true)
            }
            "remember" -> return tell(if (Memory(this).remember(target)) Phrases.remembered(target) else Phrases.memoryFull)
            "forget" -> return tell(Memory(this).forget(target)?.let(Phrases::forgotten) ?: Phrases.notRemembered)
        }
        if (command.verb != "call" && command.text.isEmpty()) return tell(Phrases.whatMessage)
        if (leaving) return done(false)
        // Comparing everyone in a long contact list takes a moment.
        val mine = requests
        looking++
        contacts.execute {
            val found = runCatching { actions.person(target) }.getOrElse {
                Diary.note("contact lookup failed: ${it.javaClass.simpleName}")
                Person.Unclear(Phrases.lookupFailed)
            }
            main.post {
                looking--
                if (active !== this || mine != requests) done(false) else reach(command, found, request, { tell(it) }, done)
            }
        }
    }

    private fun reach(command: PhoneCommand, person: Person, request: String?, tell: (Line) -> Unit, done: (Boolean) -> Unit) {
        if (person !is Person.Found) return tell((person as Person.Unclear).question)
        val toCall = command.verb == "call"
        if (request != null && !(toCall && !person.close && Consent.plainCall(command.target, request))) {
            ask(Phrases.confirm(command.verb, person.name, command.text), Question(toCall, Consent.names(person.name)) { contact(command, person) })
            return done(false)
        }
        // WhatsApp has no pause to cancel, so a name that only sounds right is a question first.
        if (command.verb == "whatsapp" && person.close) return tell(Phrases.didYouMean(person.name))
        done(contact(command, person))
    }

    /** True when a chat came to the front. */
    private fun contact(command: PhoneCommand, person: Person.Found): Boolean {
        // The same person in another spelling or language is still a repeat.
        val key = PhoneCommand(command.verb, person.number, command.text)
        when (command.verb) {
            "call" -> spoken.add(key, Phrases.calling(person.name)) {
                // The call needs the microphone.
                if (actions.call(person.number)) end() else say(Phrases.callFailed)
            }
            "sms" -> spoken.add(key, Phrases.texting(person.name, command.text)) {
                val known = spoken.sending()
                // Android can take minutes to give up. A goodbye does not wait that long.
                main.postDelayed(known, 10_000)
                actions.sms(person.number, command.text) { ok ->
                    if (active === this) {
                        say(if (ok) Phrases.sent else Phrases.notSent(person.name))
                        known()
                    }
                }
            }
            "whatsapp" -> if (actions.whatsapp(person.number, command.text)) {
                panel(false)
                return true
            } else say(Phrases.noWhatsapp)
        }
        return false
    }

    private fun captureSize() = SkydiveVideo.captureSize(screen.width(), screen.height())

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::screen.isInitialized) observe()
    }

    fun observe() {
        if (active !== this) return
        val bounds = ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds
        val resized = bounds != screen
        val next = runCatching { ax.target() }.getOrNull()
        if (!resized && target == next) return
        if (resized) {
            // The gesture mapper shares this Rect. Invalidate old coordinates even
            // when the same app and focused view survive rotation.
            screen.set(bounds)
            w = 0
            h = 0
            peer?.resize(captureSize())
        }
        controls?.targetChanged(next != null)
        // Without a usable window, such as on a password field, every action is refused.
        if ((target == null) != (next == null)) Diary.note(if (next == null) "no usable window: ${ax.hidden}" else "window ready")
        target = next
        interruptInput()
    }

    fun interruptInput() {
        generation = if (target == null) -1L else ++serial
        gesture?.cancel()
        peer?.interrupt()
    }

    fun frame(epoch: Long, stamp: Long, width: Int, height: Int): Boolean {
        if (active !== this || epoch != generation || epoch < 0) return false
        // The encoder can still have a picture from the previous orientation queued.
        if ((width > height) != (screen.width() > screen.height())) return false
        if (w != 0 && (w != width || h != height)) {
            end("Video resolution changed")
            return false
        }
        w = width
        h = height
        if (stamp - secondStart >= 1000) {
            secondStart = stamp
            inSecond = 0
        }
        peak = maxOf(peak, ++inSecond)
        if (++count == 1) Diary.note("first picture ${w}x$h in ${SystemClock.elapsedRealtime()-start} ms")
        return true
    }

    fun dispatch(method: String, p: JSONObject, done: (Boolean) -> Unit) {
        if (method == "skydive_cursor") return perform(method, p, done)
        val began = SystemClock.uptimeMillis()
        perform(method, p) { ok ->
            Diary.note("$method ${if (ok) "done" else "refused"} in ${SystemClock.uptimeMillis() - began} ms")
            done(ok)
        }
    }

    private fun perform(method: String, p: JSONObject, done: (Boolean) -> Unit) {
        if (active !== this) return done(false)
        if (method == "drag" && p.optString("phase") == "cancel") {
            gesture?.cancel(p.optLong("gesture_id", -1))
            return done(true)
        }
        if (method == "skydive_tell") {
            // The screen changed or cannot be used, but the user still waits for the answer.
            val text = p.optString("text")
            val command = PhoneCommand.parse(text)
            if (needsPicture(command)) {
                if (target != null) return done(false)
                say(Phrases.cannotSee)
                return done(true)
            }
            val ok = runCatching { if (command != null) run(command) else answer(text) }
            return done(ok.isSuccess)
        }
        observe()
        val window = target ?: return done(false)
        if (p.optLong("input_window", -1) != generation || w == 0) return done(false)
        // The panel changed on this thread while the tap was on its way.
        if (missesPanel(method, p, panels)) return done(false)
        if (method != "skydive_label" && method != "skydive_ink") controls?.work()
        // Shortcuts and typing can start an action without moving the pointer.
        if (method == "press_key" || method == "type_text") controls?.dismissGreeting()
        try {
            when (method) {
                "skydive_label" -> {
                    val text = p.getString("text")
                    if (!spoken.pending) speech?.status(text)
                    done(controls?.announce(text) == true)
                }
                "skydive_ink" -> {
                    val text = p.optString("text")
                    PhoneCommand.parse(text)?.let {
                        run(it)
                        return done(true)
                    }
                    // Written ink is how Skydive answers the user.
                    spoken.reply(text) { speech?.reply(text) }
                    // Spoken is enough. A refusal here would make it speak twice.
                    done(controls?.draw(p, w, h) == true || text.isNotBlank())
                }
                "type_text" -> done(SkydiveEditor.apply(ax, window, p, p.getString("text")))
                "press_key" -> done(when (p.getString("key").lowercase()) {
                    "back","esc","escape","browser_back","browserback","alt+left" ->
                        ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    "spotlight" -> {
                        val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                        val pkg = home?.activityInfo?.packageName ?: return done(false)
                        ax.startActivity(Intent(Intent.ACTION_ALL_APPS).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        true
                    }
                    else -> SkydiveEditor.apply(ax, window, p, null)
                })
                else -> gesture!!.apply(method, p, w, h, done)
            }
        } catch (_: Exception) { done(false) }
    }

    fun end(reason: String? = null, timedOut: Boolean = false, accessDenied: Boolean = false) {
        if (active !== this) return
        current.value = null
        Diary.watch(false)
        ax.clearBinding()
        generation = -1
        main.removeCallbacksAndMessages(null)
        speech?.shutdown()
        contacts.shutdown()
        gesture?.cancel()
        unregisterReceiver(locked)
        peer?.close()
        val pillShown = try {
            timedOut && reason != null && controls?.showEndPill(reason) == true
        } catch (e: RuntimeException) {
            Log.w("Joyride", "Could not show timeout message", e)
            false
        }
        if (!pillShown) controls?.close()
        StartWidget.refresh(this)
        if (reason == null && count > 0) StartWidget.sessionCompleted(this)
        if (accessDenied) {
            MainActivity.skydiveDenied()
            // We sent the user home for startup. Don't interrupt another app
            // if they moved on while waiting for the server.
            runCatching {
                val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                val launcher = packageManager.resolveActivity(home, 0)?.activityInfo?.packageName
                if (launcher != null && ax.target()?.app == launcher) {
                    ax.startActivity(Intent(ax, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }.onFailure { Log.w("Joyride", "Could not return to Joyride") }
        } else MainActivity.update(reason.orEmpty())
        val message = reason ?: "Session ended"
        if (reason != null && !pillShown && !accessDenied) Toast.makeText(this, reason, Toast.LENGTH_SHORT).show()
        Diary.note("$message · $count usable frames · peak $peak in one second")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    override fun onDestroy() { end(); super.onDestroy() }
}
