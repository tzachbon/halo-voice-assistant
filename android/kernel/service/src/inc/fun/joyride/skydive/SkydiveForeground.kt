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
import inc.`fun`.joyride.Talks
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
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

class SkydiveForeground : android.app.Service() {
    companion object {
        private val current = MutableStateFlow<SkydiveForeground?>(null)
        val session = current.asStateFlow()
        val active get() = current.value
        private const val CONNECT_MS = 15_000L
        private const val LONGEST_MS = 600_000L
        private const val BANNER_MS = 6_500L
        private const val UNHEARD_MS = 10_000L
        private const val CARRY_MS = 10_000L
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
        val access = SkydiveWindows.instance
        if (access?.canCapture != true) { stopSelf(); return START_NOT_STICKY }
        Diary.open(this)
        Diary.watch(true)
        ax = access
        ax.dismissEndAlert()
        val manager = getSystemService(NotificationManager::class.java)!!
        manager.createNotificationChannel(NotificationChannel("session", getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW))
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        microphone = SessionMicrophone(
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
        )
        speech = microphone?.let { labelSpeech(this, main, it, voiceSettings) {
            // Not say(), because a question that is being read stays open.
            if (active === this) spoken.result { utter(Phrases.voiceServerRefused) }
        } }?.also { it.idle = { spoken.idle() } }
        said = Said { muted == true }
        kept = Look(this).let { look -> Talks.of(this).keep(said) { look.keepTalks } }
        marked = false
        current.value = this
        registerReceiver(locked, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
        try {
            screen = ax.getSystemService(WindowManager::class.java)!!.maximumWindowMetrics.bounds
            controls = SkydiveOverlays(ax, BANNER_MS, ::interruptInput) { end() }
            gesture = SkydiveGesture(ax, screen, controls!!)
            MainActivity.update(getString(R.string.connecting))
            StartWidget.refresh(this)
            check(ax.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            // Comparing names is slow the first time, so do it before the user asks for someone.
            Thread(actions::prepare).start()
            val server = ServerSettings(this)
            val version = packageManager.getPackageInfo(packageName, 0).versionName
            Diary.note("session $version ${Look(this).run { "${brain.name} ${voice.name} ${talk.name}".lowercase() }}")
            peer = ServerModel(this, ax, server) { voiceSettings.language }.also { it.start() }
            main.postDelayed(deadline, CONNECT_MS)
            main.postDelayed({ end(getString(R.string.pill_timeout), timedOut = true) },
                LONGEST_MS)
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
            .setContentText(getString(if (quiet) R.string.microphone_muted else R.string.session_help))
            .addAction(button(R.string.stop_session, "stop"))
            .setOngoing(true).setShowWhen(false).setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .addExtras(Bundle().apply { putBoolean(Notification.EXTRA_REQUEST_PROMOTED_ONGOING, true) })
        note.addAction(button(if (quiet) R.string.unmute else R.string.mute, "mute"))
        if (Build.VERSION.SDK_INT >= 36) note.setShortCriticalText(getString(if (quiet) R.string.muted else R.string.app_name))
        return note.build()
    }

    fun connected() {
        if (active !== this) return
        main.removeCallbacks(deadline)
        val setup = getSharedPreferences("setup", MODE_PRIVATE)
        val first = setup.getBoolean("first_call", false)
        if (first) setup.edit().remove("first_call").apply()
        val greeting = Memory(this).name.let { if (first) Phrases.firstCall(it) else Phrases.greeting(it) }
        controls?.connected(shown(greeting), stay = first)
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
    // Grows with every stop. Whatever began before that carries an older number, and does nothing any more.
    internal var round = 0
        private set
    // Contacts that are being looked up now.
    private var looking = 0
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
    private val spoken = SpokenActions(SystemClock::uptimeMillis,
        { time, run -> main.postAtTime({ if (active === this) run() }, waiting, time) },
        { main.removeCallbacksAndMessages(waiting) },
        { line, told ->
            this.told = shown(line)
            controls?.announce(shown(line))
            read(line, told)
        },
        { peer?.reading == true || speech?.speaking == true },
        Phrases.notAnnounced, { peer?.talks != true }, { card != null || carrying })

    /** Reads [line] in the only voice of this session. [told] learns whether the user heard it. */
    private fun read(line: Line, told: (Boolean) -> Unit) {
        if (peer?.read(shown(line), told) == true) return
        speech?.say(line, said.reads(shown(line)), told) ?: told(false)
    }
    /** The model's voice has finished a line. */
    internal fun silent() { if (active === this) spoken.idle() }

    /** Whether [speech] only lets Halo go on with an answer. */
    internal fun goOn(speech: String) = active === this && spoken.goOn(speech)
    /** What the model's voice says. */
    internal fun voiceSaid(text: String) = spoken.heard(text)

    private fun shown(line: Line) = line.words(voiceSettings.language).text

    /** The last of Halo's own lines, so a server knows what the user is answering. */
    internal var told = ""

    /** Whether Halo just asked what to write, so the next words can be a message. */
    internal val dictating get() = Phrases.whatMessage.let { told == it.english || told == it.hebrew }

    private val confirmation = Confirmation(SystemClock::uptimeMillis)

    internal val asking get() = confirmation.waiting
    /** The question that the user can answer now. */
    internal val open get() = confirmation.question
    /** Whether a call or message was announced and can still be cancelled. */
    internal val pending get() = spoken.pending
    /** Whether that is a call. */
    internal val calling get() = (spoken.next as? PhoneCommand)?.verb == "call"
    // Nothing came of what the user began to say, such as after a mute. It could have been a no.
    // Whatever is announced while they still talk is cancelled in the same way.
    private val unheard = object : Runnable {
        override fun run() {
            if (spoken.pending) cancel(stopped = false)
            main.postDelayed(this, UNHEARD_MS)
        }
    }
    // How often the user began to talk. A press they agreed to waits for a look at the screen, and "no, wait" can come in between.
    private var talked = 0
    // Ends with their last word. ChatGPT's voice holds each sentence longer, until it is sorted.
    private var talking: (() -> Unit)? = null
    /** The user begins to talk. That can take back a yes, or stop what was announced, so both wait for the words. */
    internal fun spoke() {
        agreed = ""
        talked++
        if (talking == null) talking = spoken.talking()
        main.removeCallbacks(unheard)
        main.postDelayed(unheard, UNHEARD_MS)
    }
    internal fun rested() {
        main.removeCallbacks(unheard)
        talking.also { talking = null }?.invoke()
    }
    /** From now until the returned function is called, no call and no text goes out. */
    internal fun hold() = spoken.talking()
    internal fun cancelPending() { if (active === this && spoken.pending) cancel() }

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
        return confirmation.take()
    }

    /** Ends the session after what is being read. A call or text that waits runs first with [keep], and is cancelled aloud without. */
    internal fun leave(keep: Boolean) {
        if (active !== this) return
        leaving = true
        if (card != null) answer(Card.Answer.NO)
        if (!keep && (spoken.pending || looking > 0)) cancel()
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
        if (active !== this) return
        closeCard()
        panel(false)
        card = next
        Diary.note("card shown")
        controls?.ask(next, voiceSettings.language, if (hearing && !next.tapOnly) Phrases.tapOrTalk else Phrases.tapToAnswer, { touching }) {
            answer(if (it) Card.Answer.YES else Card.Answer.NO)
        }
        moved()
        // Longer than it takes to read it. Once it was read, the time starts again.
        expire(SystemClock.uptimeMillis() + Confirmation.ANSWER_MS + (next.text.length + next.title.english.length + next.place.length) * 100L)
    }

    private val hearing get() = muted == false

    private fun closeCard(): Card? {
        val old = card ?: return null
        card = null
        main.removeCallbacks(late)
        controls?.ask(null, "", Phrases.tapToAnswer, { false }) {}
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
        if (how == Card.Answer.YES || how == Card.Answer.NO) peer?.note("The user tapped ${how.name.lowercase()} on the card. Say nothing about it.")
        old.answered(how)
    }

    // The question that is being read now.
    private var reading: Line? = null

    /** Asks aloud and with a card. The first answer counts, by touch or by voice. */
    private fun ask(line: Line, question: Question, title: Line, place: String, text: String, yes: Line) {
        // A voice can leave out an emoji or a minus, so the user has to see it.
        val seen = LiveTurns.silent(line.english)
        show(Card(title, place, text, yes, tapOnly = seen) { how ->
            when (how) {
                Card.Answer.YES -> peer?.approved(question)
                // The user is looking at the screen, and the question can still be on its way to its end.
                Card.Answer.NO -> if (peer?.talks == true) controls?.announce(shown(Phrases.cancelled)) else say(Phrases.cancelled)
                Card.Answer.LATE -> say(Phrases.noAnswer)
            }
        })
        val mine = card
        // Whatever asks is what runs now.
        question.job = peer?.job
        val asked = confirmation.ask(question)
        told = shown(line)
        var timed = false
        spoken.result(own = true) {
            // The user went on while this waited for its turn.
            if (asked.current) reading = line
            // It may have waited long for its turn, and the user has not heard it yet.
            if (asked.current && card === mine) expire(maxOf(lateAt, SystemClock.uptimeMillis() + Confirmation.ANSWER_MS + shown(line).length * 100L))
            if (asked.current) read(line) { read ->
                if (reading === line) reading = null
                // Also when only a tap counts, such as after a mute.
                if (active === this && card === mine && !timed) { timed = true; expire(SystemClock.uptimeMillis() + Confirmation.ANSWER_MS) }
                if (active === this && asked.current) {
                    if (read && !seen) asked.read() else {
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
        ask(Phrases.offerMemory(clean), Question(false, null, yes = { Consent.keeps(it) }) { done ->
            say(if (Memory(this).remember(clean)) Phrases.remembered(clean) else Phrases.memoryFull)
            done(false)
        }, Phrases.rememberTitle, "", clean, Phrases.save)
        return true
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
    // Whether WhatsApp came to the front since then.
    private var inChat = false

    /** The yes ends when the user goes from WhatsApp to another app. */
    private fun follow(next: SkydiveWindows.Target?) {
        if (agreed.isEmpty() || next == null) return
        val there = next.app == Outside.now.whatsapp
        if (inChat && !there) agreed = ""
        inChat = there
    }

    /** What stands beside a point of the picture. */
    internal fun row(texts: List<Texts>, x: Int, y: Int) = if (w == 0) "" else Texts.row(texts, onScreen(x, w, screen.width()), onScreen(y, h, screen.height()))
    /** The window under a point of the picture. */
    internal fun window(texts: List<Texts>, x: Int, y: Int) = if (w == 0) null else Texts.window(texts, onScreen(x, w, screen.width()), onScreen(y, h, screen.height()))
    /** The points of the screen that decide whether a touch may happen. */
    internal fun points(method: String, p: JSONObject): List<Pair<Int, Int>> {
        if (w == 0) return emptyList()
        val x = onScreen(p.optInt("x", p.optInt("from_x", -1)), w, screen.width())
        val y = onScreen(p.optInt("y", p.optInt("from_y", -1)), h, screen.height())
        // On a wide button, a finger that slides and lifts still presses it. The fingers can be anywhere along this line.
        return if (method == "pinch") (1..9).map { screen.width() * it / 10 to y } else listOf(x to y)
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
        val kind = now.buttons.any { it != null && (!it.known || Critical.users(it.texts, it.app)) }
        if (now.buttons.any { it?.known == false }) why = "the app answered too slowly for Halo to tell what that button does, so it is left to the user"
        if (method == "pinch") return kind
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
        if (method == "draw") return kind
        if (method == "drag") {
            // A swipe can start on such a button. One that ends on it presses it, however long it is, and so does one that ends just beside it.
            val beside = ViewConfiguration.get(this).scaledTouchSlop * 3
            val toX = onScreen(p.optInt("to_x"), w, screen.width()).coerceIn(0, screen.width() - 1)
            val toY = onScreen(p.optInt("to_y"), h, screen.height()).coerceIn(0, screen.height() - 1)
            // When nobody knows how big the button is, only a long swipe surely leaves it.
            if (button?.known == false) return kotlin.math.hypot((toX - x).toFloat(), (toY - y).toFloat()) < screen.height() / 4
            return kind && Rect(button!!.spot).apply { inset(-beside, -beside) }
                    // Where the finger really lifts. It never leaves the screen.
                    .contains(toX, toY)
        }
        // The model says so for a button that Android doesn't name.
        if (!kind && !p.optBoolean("critical")) return false
        val label = button?.label.orEmpty().replace(Regex("\\s+"), " ").trim()
        val was = p.optString("row", row)
        // The user already agreed to exactly this message to this person, and Halo opened the chat for it. One complete reading of the chat
        // has to show both, and the button has to be in it. A key of the keyboard is not, and nobody knows what it does.
        val chat = now.chat
        // While the user says something, or it is still being sorted, it could take that yes back.
        if (window.app == Outside.now.whatsapp && agreed.isNotEmpty() && !spoken.unsettled && Critical.sends(label) && chat != null && chat.window == window.id && button?.window == window.id &&
            was == row && chat.typed == agreed && chat.heading == agreedTo && SystemClock.uptimeMillis() - agreedAt < 60_000L) {
            agreed = ""
            return false
        }
        controls?.point(x.toFloat(), y.toFloat(), false)
        Diary.note("critical ${if (kind) "named" else "flagged"}")
        // The list changed while the model was thinking, so this is not what it saw. The next picture lets it try again. A number can count down there.
        // Where Halo could not read all of the page, it only circles what stands there now.
        if (texts.none { it.cut } && was.filterNot(Char::isDigit) != row.filterNot(Char::isDigit)) return true.also { why = "what stands beside that button changed after the picture" }
        // Paying, deleting and everything else that Halo knows by name stays the user's, also after a yes.
        if (button != null && button.known && (if (kind) Critical.writes(label) else true) && askToPress(p, window, button, now, row)) return true
        if (why.isEmpty()) why = if (kind) "Halo always leaves a button like that to the user" else "you marked that button as critical, and Halo leaves those to the user"
        handOver(button?.spot ?: Rect(), x, y, label, row)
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
        val chat = now.chat ?: return false
        val label = button.label.replace(Regex("\\s+"), " ").trim()
        if (chat.window != button.window || chat.typed.isBlank()) return false
        // A button without a clear name could belong to a form, such as one with a card number.
        if (!Critical.writes(label) && chat.fields != 1) return false
        if (now.texts.any { it.id == chat.window && (it.cut || it.priced) } || Critical.money(chat.typed)) return false
        val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(button.app ?: window.app, 0)).toString() }.getOrDefault(window.app)
        val to = chat.heading.orEmpty().replace(Regex("\\s+"), " ").trim().take(60).takeIf { it != chat.typed && it != label }.orEmpty()
        val height = titleHeight
        val point = points("click", p)
        val act = { done: (Boolean) -> Unit ->
            val before = talked
            val mine = round
            contacts.execute {
                val again = runCatching { ax.glance(point, height, flagged = true) }.getOrNull()
                main.post {
                    observe()
                    val there = again?.buttons?.firstOrNull()
                    val same = active === this && target == window && again?.chat == chat && there?.known == true && there.label == button.label && there.app == button.app &&
                        there.window == button.window && Texts.row(again.texts, point[0].first, point[0].second) == row && again.texts.none { it.id == chat.window && (it.cut || it.priced) }
                    unmark.run()
                    if (mine != round) {
                        // Halo has already said "Cancelled".
                        Diary.note("agreed press skipped, because the user stopped it")
                        done(false)
                    } else if (talked != before || spoken.unsettled) {
                        Diary.note("agreed press skipped, because the user went on talking")
                        say(Phrases.cancelled)
                        done(false)
                    } else if (!same) {
                        Diary.note("agreed press skipped, because the screen changed")
                        say(Phrases.screenChanged)
                        done(false)
                    } else gesture!!.apply("click", p, w, h) { ok ->
                        Diary.note("agreed press ${if (ok) "done" else "refused"}")
                        if (active === this) say(if (ok) Phrases.pressed else Phrases.notPressed, keep = true)
                        done(ok)
                    }
                }
            }
        }
        why = "Halo asked the user first, and presses it itself after a yes"
        ask(Phrases.press(app, to, chat.typed, label), Question(false, Consent.names(to), "The user said yes, and Halo pressed that button. Don't press it again.", act = act),
            Phrases.pressTitle(label), listOf(app, to, label).filter(String::isNotEmpty).joinToString(" \u00b7 "), chat.typed, if (Critical.writes(label)) Phrases.send else Phrases.press)
        circled(button.spot, point[0].first, point[0].second)
        return true
    }

    /** Whether the last [dispatch] left the rest to the user, so the request ends there. */
    internal var handed = false
        private set

    // Changes with every circle, so an old one never removes the next.
    private var circle = 0

    /**
     * Paying, deleting and booking is never pressed by Halo, and neither is anything it can't ask about clearly. It circles the
     * button around ([x], [y]) instead.
     */
    private fun handOver(spot: Rect, x: Int, y: Int, label: String, row: String) {
        handed = true
        say(Phrases.yours(label))
        circled(spot, x, y)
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
        if (peer?.read(shown(line), null) == true) return
        speech?.say(line, said.reads(shown(line)))
    }

    /** With [own], the line is about the open card, and only said while that is there. */
    private fun say(line: Line, keep: Boolean = false, own: Boolean = false) {
        told = shown(line)
        val about = card
        spoken.result(keep, own) {
            if (own && card !== about) return@result
            confirmation.close()
            utter(line)
        }
        // The card already shows its own question.
        if (about?.title !== line) controls?.announce(shown(line))
    }

    /** The assistant gesture during a session: cancel what is about to happen, or stop. */
    internal fun gestureAgain() {
        if (card != null) answer(Card.Answer.NO) else if (spoken.pending) cancel() else end()
    }

    /** Ends what is about to happen, and all that could still come from it. Unless the user [stopped] it, what they are saying now still counts. */
    private fun cancel(stopped: Boolean = true) {
        peer?.halt()
        agreed = ""
        closeCard()
        carrying = false
        spoken.cancel()
        confirmation.drop()
        if (stopped) round++
        // This one replaces the announcement that is still being read.
        told = shown(Phrases.cancelled)
        spoken.urgent { utter(Phrases.cancelled) }
        controls?.announce(shown(Phrases.cancelled))
        // Last, because this lets go of what waited for those sentences.
        if (stopped) peer?.forget()
    }

    /** The user says goodbye, so what still waits to be said is dropped. */
    internal fun hush() { if (active === this) spoken.hush() }

    /** The user said stop. Ends all that Halo is doing or about to do, and says so once. */
    internal fun stopAll() {
        if (active !== this) return
        spoken.hush()
        cancel()
    }

    /** How often Halo's panel appeared or went away. A tap belongs to one of these states. */
    @Volatile internal var panels = 0
        private set
    /** Shows or hides the settings panel for a spoken request. The rest of the same request still runs. */
    private fun panel(open: Boolean) {
        if (controls?.settings(open) == true) moved()
    }

    /** An answer in the model's own words. After a long part of it, Halo asks whether to go on. */
    internal fun answer(text: String, sources: List<Said.Source> = emptyList()) {
        if (active !== this || text.isBlank()) return
        val parts = SpokenActions.parts(text)
        val part = parts.first()
        val more = if (parts.size > 1) shown(Phrases.goOn) else null
        val pieces = if (peer?.talks == true) SpokenActions.pieces(part) + listOfNotNull(more) else listOf(listOfNotNull(part, more).joinToString(" "))
        var first = true
        spoken.reply(part, pieces, more?.let { { answer(parts.drop(1).joinToString(" ")) } }) { piece ->
            if (first) {
                said.cite(pieces, sources)
                // Not earlier, because it can wait behind a card.
                controls?.announce(part)
            }
            first = false
            if (peer?.read(piece, null) != true) {
                speech?.reply(piece, said.reads(piece))
            }
        }
    }

    /** The voice model waits for something, and nobody knows what the user said. A card asks for itself. */
    internal fun again() { if (active === this && card == null) say(Phrases.sayAgain) }
    internal fun tell(line: Line, own: Boolean = false) { if (active === this) say(line, own = own) }
    /** The user speaks [language] now, so Halo asks and listens in it too. */
    internal fun follow(language: String) { if (active === this) speech?.follow(language) }
    internal fun working(on: Boolean) { controls?.working(on) }
    /** Whether Halo has to hear this at once, also when the voice model hands nothing over: a goodbye or a stop. */
    internal fun urgent(speech: String) = Consent.closes(speech) || Consent.halts(speech)

    /**
     * [done] learns whether an app or a chat came to the front. Otherwise Halo has said why not, or asked something.
     * [request] is what the user really said. Unless that is a plain call, Halo reads the call or message
     * back and waits for a yes. Nothing happens any more once the request is not [wanted], or after a stop.
     */
    internal fun run(command: PhoneCommand, request: Request? = null, wanted: () -> Boolean = { true }, done: (Boolean) -> Unit = {}) {
        if (active !== this) return
        // Only the device tests leave the request out.
        val turn = request?.turn ?: Turn("", round, false, null, null)
        if (turn.old(round)) return done(false)
        Diary.note("command ${command.verb}")
        val target = command.target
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
                if (active !== this || turn.old(round) || !wanted()) done(false) else reach(command, found, request, turn, { tell(it) }, done)
            }
        }
    }

    private fun reach(command: PhoneCommand, person: Person, request: Request?, turn: Turn, tell: (Line) -> Unit, done: (Boolean) -> Unit) {
        if (person !is Person.Found) return tell((person as Person.Unclear).question)
        val toCall = command.verb == "call"
        if (!toCall || person.close || request == null || marked || turn.doubted || !Consent.plainCall(command.target, request.said)) {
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
            if (opened) {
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
        if (turn.old(round)) return false
        // The same person in another spelling or language is still a repeat.
        val key = PhoneCommand(command.verb, person.number, command.text)
        when (command.verb) {
            // Something can come from outside while this is read aloud, or a sentence that nobody could sort. Then nothing goes out before a yes.
            "call" -> spoken.add(key, Phrases.calling(person.name), { (asked || !marked && !turn.doubted).also { if (!it) confirm(command, person, turn) } }) {
                // The call needs the microphone.
                if (actions.call(person.number)) end() else say(Phrases.callFailed, keep = true)
            }
            "sms" -> spoken.add(key, if (peer?.talks == true) Phrases.texting(person.name) else Phrases.texting(person.name, command.text)) {
                val known = spoken.sending()
                // Android can take minutes to give up. A goodbye does not wait that long.
                main.postDelayed(known, 10_000)
                actions.sms(person.number, command.text) { ok ->
                    if (active === this) {
                        say(if (ok) Phrases.sent else Phrases.notSent(person.name), keep = true)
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
        }
        controls?.targetChanged(next != null)
        // Without a usable window, such as on a password field, every action is refused.
        if ((target == null) != (next == null)) Diary.note(if (next == null) "no usable window: ${ax.hidden}" else "window ready")
        target = next
        targetAt = SystemClock.uptimeMillis()
        interruptInput()
    }

    fun interruptInput() {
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

    private fun perform(method: String, p: JSONObject, turn: Turn?, done: (Boolean) -> Unit) {
        if (active !== this) return done(false)
        if (turn?.old(round) == true) return refuse("the user stopped it", done)
        observe()
        val window = target ?: return refuse("Android gives Halo no access to the window that is open", done)
        if (p.optLong("input_window", -1) != generation || w == 0) return refuse("another window opened or the user touched the screen after the picture", done)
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
                "skydive_ink" -> {
                    done(mark(p))
                }
                // Some apps send when a line break is typed at the end, and nobody said yes to that.
                "type_text" -> if (SkydiveEditor.apply(ax, window, p.getString("text").trimEnd('\n', '\r'))) done(true)
                    else refuse("no text field was ready for typing, or it is a password field, which is the user's", done)
                "press_key" -> done(ax.performGlobalAction(if (p.getString("key") == "back") AccessibilityService.GLOBAL_ACTION_BACK else AccessibilityService.GLOBAL_ACTION_HOME))
                else -> gesture!!.apply(method, p, w, h) { ok -> if (ok) done(true) else refuse("the touch was interrupted, or one of Halo's own buttons is in that place", done) }
            }
        } catch (_: Exception) { done(false) }
    }

    fun end(reason: String? = null, timedOut: Boolean = false) {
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
        kept?.end()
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
    override fun onDestroy() { end(); super.onDestroy() }
}
