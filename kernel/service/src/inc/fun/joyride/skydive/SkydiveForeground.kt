package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Rect
import android.os.*
import android.util.Log
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.Toast
import inc.`fun`.joyride.Consent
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import kotlin.math.roundToInt
import java.util.concurrent.Executors

/** A call or message starts only from a current picture. Without one it can be from before a stop, or from words on another screen. */
internal fun needsPicture(command: PhoneCommand?) = command?.verb in setOf("call", "sms", "whatsapp")

/** The same for a server's model. [seen] is the window in its picture, or null without one. */
internal fun outdated(seen: Long?, now: Long) = seen != now || now < 0

/** A touch aimed before Halo's panel appeared or went away could hit something else. */
internal fun missesPanel(method: String, p: JSONObject, panels: Int) =
    (method == "click" || method == "drag" || method == "draw" || method == "pinch") && p.optInt("panel", panels) != panels

/** Where a point of the picture is on the screen. Android rounds a touch, so what Halo checks and what it touches must be the same pixel. */
internal fun onScreen(point: Int, picture: Int, screen: Int) = (point * screen.toFloat() / picture).roundToInt()

class SkydiveForeground : android.app.Service() {
    companion object {
        private val current = MutableStateFlow<SkydiveForeground?>(null)
        val session = current.asStateFlow()
        val active get() = current.value
        private const val UNHEARD_MS = 10_000L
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
    private var targetAt = 0L
    /** The texts on the screen just before the next [dispatch], when they were collected already. */
    internal var glance: List<Texts>? = null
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
        if (intent?.action == "mute") {
            // Halo can open the notifications too, and only the user may turn the microphone on.
            if (active !== this) stopSelf()
            else if (touching) Toast.makeText(this, R.string.halo_tapping, Toast.LENGTH_LONG).show()
            else muted?.let { setMicrophoneMuted(!it) }
            return START_NOT_STICKY
        }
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
        val audio = if (task.isEmpty()) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        val sharing = if (projection != null) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        startForeground(1, notification(audio != 0), sharing or audio)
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
            controls = SkydiveOverlays(ax, timing.getJSONObject("overlay").getLong("announcementMs"), ::interruptInput) { end() }
            gesture = SkydiveGesture(ax, screen, controls!!, timing.getJSONObject("input").getLong("skydiveHoldMs"))
            MainActivity.update(getString(R.string.connecting))
            StartWidget.refresh(this)
            check(ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            // Comparing names is slow the first time, so do it before the user asks for someone.
            Thread(actions::prepare).start()
            val server = ServerSettings(this)
            val version = packageManager.getPackageInfo(packageName, 0).versionName
            Diary.note("session $version ${Look(this).run { "${brain.name} ${voice.name}".lowercase() }} ${if (projection == null) "screenshots" else "sharing"}")
            peer = (if (task.isEmpty()) ServerModel(this, ax, server) { voiceSettings.language }
                else SkydivePeer(this, task, projection, captureSize())).also { it.start() }
            main.postDelayed(deadline, handshake.toLong())
            main.postDelayed({ end(getString(R.string.pill_timeout), timedOut = true) },
                transport.getLong("skydiveCallMs"))
        } catch (_: Exception) { end("Could not start screen sharing. Check app control and try again.") }
        return START_NOT_STICKY
    }

    /** Android 16 QPR1 and later also show this as a chip in the status bar. A tap on the chip opens it. */
    private fun notification(voice: Boolean): Notification {
        fun button(label: Int, action: String) = Notification.Action.Builder(null, getString(label),
            PendingIntent.getService(this, 0, Intent(this, javaClass).setAction(action), PendingIntent.FLAG_IMMUTABLE)).build()
        val quiet = muted == true
        val note = Notification.Builder(this, "session").setSmallIcon(R.drawable.notification_cursor)
            .setContentTitle(getString(R.string.session_active))
            .setContentText(getString(if (quiet) R.string.microphone_muted else R.string.session_help))
            .addAction(button(R.string.stop_session, "stop"))
            .setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addExtras(Bundle().apply { putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        if (voice) note.addAction(button(if (quiet) R.string.unmute else R.string.mute, "mute"))
        if (Build.VERSION.SDK_INT >= 36) note.setShortCriticalText(getString(if (quiet) R.string.muted else R.string.app_name))
        return note.build()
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
        // The card stays, and can still be tapped.
        if (value) {
            confirmation.drop()
            controls?.hint(shown(Phrases.tapToAnswer))
            // The question may never be read now. Another mute gives no more time. While it is being read, the time starts after that.
            if (card != null && reading == null) expire(minOf(lateAt, SystemClock.uptimeMillis() + Confirmation.ANSWER_MS))
        }
        microphone?.mute(value)
        getSystemService(NotificationManager::class.java)!!.notify(1, notification(true))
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
            read(line, told)
        },
        { peer?.reading == true || speech?.speaking == true },
        Phrases.notAnnounced)

    /** Reads [line] in the only voice of this session. [told] learns whether the user heard it. */
    private fun read(line: Line, told: (Boolean) -> Unit) {
        if (peer?.read(shown(line), told) != true) speech?.say(line, told) ?: told(false)
    }
    /** The model's voice has finished a line. */
    internal fun silent() { if (active === this) spoken.idle() }

    private fun shown(line: Line) = line.words(voiceSettings.language).text

    /** The last of Halo's own lines, so a server knows what the user is answering. */
    internal var told = ""

    private val confirmation = Confirmation(SystemClock::uptimeMillis)

    internal val asking get() = confirmation.waiting
    /** Whether a call or message was announced and can still be cancelled. */
    internal val pending get() = spoken.pending
    /** Whether that is a call. */
    internal val calling get() = (spoken.next as? PhoneCommand)?.verb == "call"
    // Nothing came of what the user began to say, such as after a mute. It could have been a no.
    // Whatever is announced while they still talk is cancelled in the same way.
    private val unheard = object : Runnable {
        override fun run() {
            if (spoken.pending) cancel()
            main.postDelayed(this, UNHEARD_MS)
        }
    }
    /** The user begins to talk. That can take back a yes, or stop what was announced, so both wait for the words. */
    internal fun spoke() {
        agreed = ""
        spoken.talking(true)
        main.removeCallbacks(unheard)
        main.postDelayed(unheard, UNHEARD_MS)
    }
    internal fun rested() {
        main.removeCallbacks(unheard)
        spoken.talking(false)
    }
    internal fun cancelPending() { if (active === this && spoken.pending) cancel() }

    /** What the user was asked, now that they said something. */
    internal fun question(): Question? {
        // They are still here.
        leaving = false
        // A new request can be about another message.
        agreed = ""
        spoken.stay()
        closeCard()
        return confirmation.take()
    }

    /** Ends the session after what is being read. A call or text that waits runs first with [keep], and is cancelled aloud without. */
    internal fun leave(keep: Boolean) {
        if (active !== this) return
        leaving = true
        if (card != null) answer(Card.Answer.NO)
        if (!keep && (spoken.pending || looking > 0)) cancel()
        spoken.afterwards(sent = keep) { main.postDelayed({ if (leaving) end() }, peer?.linger ?: 0L) }
    }

    /** Halo could not hear an answer. A later yes could be about something else, so only a tap counts from here. Silence leaves a card as it is. */
    internal fun missed(spoke: Boolean) {
        if ((card == null || spoke) && confirmation.drop() && active === this) say(if (card == null) Phrases.noAnswer else Phrases.needsTap)
    }

    private var lateAt = 0L
    private fun expire(at: Long) {
        lateAt = at
        main.removeCallbacks(late)
        main.postAtTime(late, at)
    }

    private var card: Card? = null
    // The window that the card is about, if it is about one.
    private var under: SkydiveWindows.Target? = null
    private var shownAt = 0L

    /** The app that Halo asks about opened another window, such as a dialog with a new price. It can have changed what the button does. */
    internal fun appeared(id: Int, app: String?, at: Long) {
        val now = target
        // It can be gone again, so the picture that the model still thinks about shows an older page.
        if (now != null && at > targetAt && app == now.app && id != now.id) interruptInput()
        val asked = under ?: return
        if (card != null && at > shownAt && app == asked.app && id != asked.id) answer(Card.Answer.CHANGED)
    }
    private val late = Runnable { answer(Card.Answer.LATE) }
    private val changed = Runnable { if (card != null && under != null && target != under) answer(Card.Answer.CHANGED) }
    internal val carding get() = card != null

    /** Something of Halo's own now covers the screen, or no longer does. */
    private fun moved() {
        panels++
        panelChanged = SystemClock.uptimeMillis()
        peer?.cover()
    }

    /** Shows [next] until it is answered by touch or by voice. */
    internal fun show(next: Card, window: SkydiveWindows.Target? = null) {
        if (active !== this) return
        closeCard()
        panel(false)
        card = next
        under = window
        shownAt = SystemClock.uptimeMillis()
        Diary.note("card shown")
        controls?.ask(next, voiceSettings.language, if (hearing && !next.tapOnly) Phrases.tapOrTalk else Phrases.tapToAnswer, { touching }) {
            answer(if (it) Card.Answer.YES else Card.Answer.NO)
        }
        moved()
        // Longer than it takes to read it. Once it was read, the time starts again.
        expire(shownAt + Confirmation.ANSWER_MS + (next.text.length + next.title.english.length + next.place.length) * 100L)
    }

    private val hearing get() = peer?.hears == true && muted == false

    private fun closeCard(): Card? {
        val old = card ?: return null
        card = null
        under = null
        main.removeCallbacks(late)
        main.removeCallbacks(changed)
        controls?.ask(null, "", Phrases.tapToAnswer, { false }) {}
        moved()
        return old
    }

    private fun answer(how: Card.Answer) {
        val old = closeCard() ?: return
        Diary.note("card ${how.name.lowercase()}")
        confirmation.drop()
        // An announcement that is being read instead has nothing to do with this.
        if (reading != null) {
            reading = null
            speech?.hush()
            peer?.cut()
        }
        if (how == Card.Answer.YES || how == Card.Answer.NO) peer?.note("The user tapped ${how.name.lowercase()} on the card. Say nothing about it.")
        old.answered(how)
    }

    // The question that is being read now.
    private var reading: Line? = null

    /** Asks aloud and with a card. The first answer counts, by touch or by voice. */
    private fun ask(line: Line, question: Question, title: Line, place: String, text: String, yes: Line, spot: Rect? = null, window: SkydiveWindows.Target? = null) {
        // No voice says an emoji, so the user has to see it.
        val seen = LiveTurns.signs(line.english).isNotEmpty()
        show(Card(title, place, text, yes, spot = spot, tapOnly = seen) { how ->
            when (how) {
                Card.Answer.YES -> peer?.approved(question)
                // The user is looking at the screen, and the question can still be on its way to its end.
                Card.Answer.NO -> if (peer?.talks == true) controls?.announce(shown(Phrases.cancelled)) else say(Phrases.cancelled)
                Card.Answer.LATE -> say(Phrases.noAnswer)
                Card.Answer.CHANGED -> say(Phrases.screenChanged)
            }
        }, window)
        val mine = card
        val asked = confirmation.ask(question)
        told = shown(line)
        var timed = false
        spoken.result {
            // The user went on while this waited for its turn.
            if (asked.current) reading = line
            if (asked.current) read(line) { read ->
                if (reading === line) reading = null
                // Also when only a tap counts, such as after a mute.
                if (active === this && card === mine && !timed) { timed = true; expire(SystemClock.uptimeMillis() + Confirmation.ANSWER_MS) }
                if (active === this && asked.current) {
                    if (read && !seen) asked.read() else {
                        asked.unread()
                        controls?.hint(shown(Phrases.tapToAnswer))
                        say(Phrases.needsTap)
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
        ask(Phrases.deleteWorkflow(old.title), Question(false, null, yes = { Consent.approves(it, Critical.DELETE) }) { done ->
            say(if (Skills(this).delete(old)) Phrases.workflowDeleted(old.title) else Phrases.workflowNotDeleted)
            done(false)
        }, Phrases.deleteTitle, old.title, old.steps, Phrases.yes(Critical.DELETE, ""))
    }

    internal fun offerMemory(note: String): Boolean {
        if (!offer(asked = false)) return false
        val clean = Memory.clean(note)
        ask(Phrases.offerMemory(clean), Question(false, null, yes = { Consent.keeps(it) }) { done ->
            say(if (Memory(this).remember(clean)) Phrases.remembered(clean) else Phrases.memoryFull)
            done(false)
        }, Phrases.rememberTitle, "", clean, Phrases.save)
        return true
    }

    private class Tap(val method: String, val p: JSONObject, val window: SkydiveWindows.Target, val button: Button?, val fields: List<SkydiveWindows.Field>, val page: List<String>, val row: String, val at: Long)
    // What a model without tools said about its next tap.
    private var flagged: PhoneCommand? = null
    private var flaggedAt = 0L
    // The user already agreed to this WhatsApp message, so its Send button is not a second question.
    private var agreed = ""
    private var agreedTo = ""
    private var agreedAt = 0L
    // The window of that chat, once it shows the message.
    private var agreedIn: Int? = null

    /** The yes belongs to one window. Any other one, also another chat, needs its own. */
    private fun follow(next: SkydiveWindows.Target?) {
        if (agreed.isEmpty() || next == null) return
        if (agreedIn != null) { if (next.id != agreedIn) agreed = "" }
        else if (next.app == Outside.now.whatsapp && ax.typed() == agreed) agreedIn = next.id
    }

    /** What stands beside a point of the picture. */
    internal fun row(texts: List<Texts>, x: Int, y: Int) = if (w == 0) "" else Texts.row(texts, onScreen(x, w, screen.width()), onScreen(y, h, screen.height()))
    /** Ends a drawing. */
    internal fun lift() { gesture?.cancel() }

    /** Whether this has to wait for the user. Then Halo asked, or refuses it. */
    private fun critical(method: String, p: JSONObject, window: SkydiveWindows.Target): Boolean {
        val phase = p.optString("phase")
        val touch = method == "click" || method == "draw" || method == "drag" && (phase.isEmpty() || phase == "down")
        val enter = method == "press_key" && p.optString("key").substringAfterLast('+').lowercase() in setOf("enter", "return")
        // While Halo asks, nothing else happens on the screen.
        if (card != null) return method == "click" || method == "drag" || method == "draw" || method == "pinch" || method == "press_key" || method == "type_text"
        // The message or the chat may now be another one.
        if (method == "type_text" || method == "press_key") agreed = ""
        if (method == "pinch") {
            // On a wide button, a finger that slides and lifts still presses it. The fingers can be anywhere along this line.
            val row = onScreen(p.optInt("y", -1), h, screen.height())
            return (1..9).any { i -> ax.button(screen.width() * i / 10, row)?.let { Critical.of(it.label) } != null }
        }
        if (!touch && !enter) return false
        val x = p.optInt("x", p.optInt("from_x", -1)).let { onScreen(it, w, screen.width()) }
        val y = p.optInt("y", p.optInt("from_y", -1)).let { onScreen(it, h, screen.height()) }
        if (touch && controls?.panel(x.toFloat(), y.toFloat()) == true) return false
        val button = when {
            touch -> ax.button(x, y)
            ax.sends -> Button("Send", Rect())
            else -> null
        }
        val kind = button?.let { Critical.of(it.label) }
        val flag = flagged?.takeIf { SystemClock.uptimeMillis() - flaggedAt < 15_000L }
        val wanted = p.optString("question").ifBlank { flag?.target.orEmpty() }.trim()
        val texts = glance ?: ax.texts()
        val row = if (touch) Texts.row(texts, x, y) else ""
        // Its thumb often has no name of its own.
        if ((method == "draw" || method == "drag") && row.lines().any(Critical::slides)) {
            say(Phrases.yourSlider)
            return true
        }
        // A short stroke presses what is under it, and a drawing has no business on such a button.
        if (method == "draw") return kind != null
        if (method == "drag") {
            // A swipe can start on such a button. One that ends on it presses it, however long it is, and so does one that ends just beside it.
            val beside = ViewConfiguration.get(this).scaledTouchSlop * 3
            return kind != null && (phase == "down" ||
                Rect(button!!.spot).apply { inset(-beside, -beside) }
                    // Where the finger really lifts. It never leaves the screen.
                    .contains(onScreen(p.optInt("to_x"), w, screen.width()).coerceIn(0, screen.width() - 1), onScreen(p.optInt("to_y"), h, screen.height()).coerceIn(0, screen.height() - 1)))
        }
        if (kind == null && wanted.isEmpty()) return false
        flagged = null
        // The list changed while the model was thinking, so this is not what it saw. The next picture lets it ask again.
        if (p.has("row") && !Texts.alike(p.getString("row"), row, SystemClock.uptimeMillis() - p.optLong("row_at"))) return true
        val fields = ax.fields()
        val typed = ax.typed(fields)
        // The same words can wait in another chat, so the name at the top has to be right too.
        if (kind == Critical.SEND && window.app == Outside.now.whatsapp && agreed.isNotEmpty() && typed == agreed && window.id == agreedIn && ax.headed(agreedTo, screen.height() / 5) &&
            SystemClock.uptimeMillis() - agreedAt < 60_000L) {
            agreed = ""
            return false
        }
        val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(window.app, 0)).toString() }.getOrDefault(window.app)
        val label = button?.label.orEmpty().replace(Regex("\\s+"), " ").trim()
        // A model's words are only shown when the screen backs them. A number has to stand on the page, and a price has to be the one
        // on the button, or the only one on the page when the button has none.
        // ponytail: with several prices on the page and none on the button, no price of a model is shown, also not the right one.
        val page = Texts.page(texts)
        val named = Critical.amounts(label)
        val price = named.ifEmpty { page.flatMap { Critical.prices(it) }.toSet().takeIf { Critical.plain(it).size == 1 }.orEmpty() }
        val numbers = page.flatMap { Critical.amounts(it) }.toSet() + named
        val coins = LiveTurns.currencies(label).ifEmpty { page.flatMap { LiveTurns.currencies(it) }.toSet() }
        fun coin(text: String) = coins.isEmpty() || coins.containsAll(LiveTurns.currencies(text))
        val details = p.optString("details").ifBlank { flag?.text.orEmpty() }.trim()
            .takeIf { Critical.within(numbers, Critical.amounts(it)) && Critical.within(price, Critical.prices(it)) && coin(it) }.orEmpty()
        // When Android knows what this button does, Halo asks in its own words. A model's question is then only a detail. Any number in it could be the price.
        val honest = Critical.within(price, Critical.amounts(wanted)) && coin(wanted)
        val deed = kind ?: Critical.asks(wanted)
        val question = wanted.trimEnd('.', '!', '?', ' ') + "?"
        // Without the model's words, the user still hears that it pays, sends or deletes.
        val shown = if (kind == null && honest) Line(question, question) else Phrases.press(deed, label)
        // Such as a game or a picture of a bill. Nothing can prove the model's price there, so the user learns that instead.
        val unproven = !honest && deed == Critical.PAY && price.isEmpty()
        val extra = wanted.takeIf { kind != null && honest }.orEmpty()
        fun text(all: Boolean) = listOf(extra, details, typed.takeIf { all && it != details }.orEmpty()).filter(String::isNotEmpty).joinToString("\n")
        val message = deed == Critical.SEND || deed == Critical.POST
        // The card shows everything typed, except for a payment or a deletion. There it can be a whole form with a card number, and it is only compared.
        val text = listOf(text(message || deed != Critical.PAY && deed != Critical.DELETE), if (unproven) shown(Phrases.noPrice) else "").filter(String::isNotEmpty).joinToString("\n")
        val yes = Phrases.yes(kind, label)
        val tap = Tap(method, JSONObject(p.toString()), window, button, fields, page, row, SystemClock.uptimeMillis())
        if (touch) controls?.point(x.toFloat(), y.toFloat(), false)
        Diary.note("critical ${kind?.name?.lowercase() ?: "flagged"}")
        ask(Phrases.aloud(shown, app, listOf(text(message), if (unproven) shown(Phrases.noPrice) else "").filter(String::isNotEmpty).joinToString(". "), if (kind == null || !Critical.says(shown.english, label)) label else ""),
            Question(false, null, "The user said yes, and Halo pressed the button${if (label.isEmpty()) "" else " \"$label\""}.",
                { Consent.approves(it, deed, if (kind == null) wanted else label) }) { done -> press(tap, yes, done) },
            // The app and the button come from Android, so the user can check what the model wrote.
            shown, listOf(app, label).filter(String::isNotEmpty).joinToString(" · "), text, yes, button?.spot?.takeIf { !it.isEmpty }, window)
        return true
    }

    /** Presses what the user agreed to, if it is still there. */
    private fun press(tap: Tap, label: Line, done: (Boolean) -> Unit) {
        observe()
        val texts = ax.texts()
        val since = SystemClock.uptimeMillis() - tap.at
        val same = active === this && w > 0 && target == tap.window && ax.fields() == tap.fields && Texts.still(tap.page, Texts.page(texts), since) &&
            if (tap.method == "press_key") ax.sends
            else Texts.alike(tap.row, row(texts, tap.p.optInt("x"), tap.p.optInt("y")), since) &&
                ax.button(onScreen(tap.p.optInt("x"), w, screen.width()), onScreen(tap.p.optInt("y"), h, screen.height()))?.label == tap.button?.label
        if (!same) {
            say(Phrases.screenChanged)
            return done(false)
        }
        controls?.work()
        val pressed = { ok: Boolean ->
            Diary.note("agreed ${tap.method} ${if (ok) "done" else "refused"}")
            if (active === this) { if (ok) controls?.announce(shown(Phrases.pressed(label))) else say(Phrases.notPressed) }
            done(ok)
        }
        if (tap.method == "press_key") pressed(SkydiveEditor.apply(ax, tap.window, tap.p, null)) else gesture!!.apply(tap.method, tap.p, w, h, pressed)
    }

    /** Nothing here decides about a call or message, so a model with a voice of its own may say it. */
    private fun utter(line: Line) { if (peer?.read(shown(line), null) != true) speech?.say(line) }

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
        if (card != null) answer(Card.Answer.NO) else if (spoken.pending) cancel() else end()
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
        if (controls?.settings(open) == true) moved()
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
    private var busy = false
    internal fun working(on: Boolean) { busy = on; controls?.working(on) }
    /** Whether Halo has to hear this at once, also when the voice model hands nothing over: a goodbye, or a no while it still works. */
    internal fun urgent(speech: String) = Consent.closes(speech) || busy && Consent.objects(speech)
    /** Whether [speech] only takes back what Halo is still working on. */
    internal fun dropped(speech: String) = busy && !spoken.pending && (Consent.refuses(speech, true) || Consent.refuses(speech, false))

    /**
     * [done] learns whether an app or a chat came to the front. Otherwise Halo has said why not, or asked something.
     * A server's model also sends the user's [request]. Unless that is a plain call, Halo reads the call or message
     * back and waits for a yes. Nothing happens any more once the request is not [wanted].
     */
    internal fun run(command: PhoneCommand, request: String? = null, wanted: () -> Boolean = { true }, done: (Boolean) -> Unit = {}) {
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
            // It asks at the tap that follows, so the answer and the button belong together.
            "confirm" -> {
                flagged = command
                flaggedAt = SystemClock.uptimeMillis()
                return done(true)
            }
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
                if (active !== this || mine != requests || !wanted()) done(false) else reach(command, found, request, { tell(it) }, done)
            }
        }
    }

    private fun reach(command: PhoneCommand, person: Person, request: String?, tell: (Line) -> Unit, done: (Boolean) -> Unit) {
        if (person !is Person.Found) return tell((person as Person.Unclear).question)
        val toCall = command.verb == "call"
        // Without the user's words, a call is announced and can be cancelled, and WhatsApp asks at its Send button.
        if (if (request == null) command.verb == "sms" else !(toCall && !person.close && Consent.plainCall(command.target, request))) {
            val question = Question(toCall, Consent.names(person.name), "The user said yes, and Halo opened the WhatsApp chat with the message in it. " +
                "Press Send if the picture shows that chat.") { asked ->
                val opened = contact(command, person)
                if (opened) {
                    agreed = command.text.trim()
                    agreedTo = person.name
                    agreedAt = SystemClock.uptimeMillis()
                    agreedIn = null
                }
                asked(opened)
            }
            ask(Phrases.confirm(command.verb, person.name, command.text), question, Phrases.contactTitle(command.verb, person.name),
                if (command.verb == "whatsapp") "WhatsApp · ${person.number}" else person.number, command.text,
                if (toCall) Line("Call", "להתקשר") else Phrases.yes(Critical.SEND, ""))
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
            "sms" -> spoken.add(key, if (peer?.talks == true) Phrases.texting(person.name) else Phrases.texting(person.name, command.text)) {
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
        follow(next)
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
        targetAt = SystemClock.uptimeMillis()
        // Another window came up, so this is not the screen that Halo asked about, also when it goes away again.
        val other = card != null && under != null && next != null && next.id != under!!.id
        // The focus can be gone for a moment, so look again before the question ends.
        if (card != null && under != null && next != under) {
            main.removeCallbacks(changed)
            main.postDelayed(changed, 700)
        }
        interruptInput()
        if (other) answer(Card.Answer.CHANGED)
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
        glance = null
    }

    private val unmark = Runnable { controls?.unmark() }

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
        if (critical(method, p, window)) return done(false)
        if (method != "skydive_label" && method != "skydive_ink") {
            controls?.work()
            unmark.run()
        }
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
                    // The user can scroll away from it, and Halo would not know.
                    main.removeCallbacks(unmark)
                    if (p.has("ms")) main.postDelayed(unmark, p.getLong("ms"))
                    // Written ink is how Skydive answers the user.
                    spoken.reply(text) { speech?.reply(text) }
                    // Spoken is enough. A refusal here would make it speak twice.
                    done(controls?.draw(p, w, h) == true || text.isNotBlank())
                }
                "type_text" -> done(SkydiveEditor.apply(ax, window, p, p.getString("text")))
                "press_key" -> done(when (p.getString("key").lowercase()) {
                    "back","esc","escape","browser_back","browserback","alt+left" ->
                        ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    "home_screen" -> ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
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
