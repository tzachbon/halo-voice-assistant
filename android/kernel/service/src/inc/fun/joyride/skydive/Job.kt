package inc.`fun`.joyride.skydive

import inc.`fun`.joyride.Consent
import inc.`fun`.joyride.Names
import inc.`fun`.joyride.PhoneActions
import inc.`fun`.joyride.Talks

/** What some words of the user stop. */
internal enum class Halt {
    /** Nothing. */
    NONE,
    /** Everything, also what Halo remembers of the task. */
    ALL,
    /** What Halo does now. The task waits for the user. */
    PAUSE,
    /** What is about to happen. The rest of the words changes the task, or is a request of its own. */
    CHANGE;

    companion object {
        /** [dropped]: it is a plain no to what Halo does. [answers]: Halo asked for something, so "don't call me tonight" can be that. */
        fun of(said: String, dropped: Boolean, answers: Boolean) = when {
            Consent.pauses(said) -> PAUSE
            dropped || Consent.onlyHalts(said) && !(answers && Consent.leaves(said)) -> ALL
            Consent.corrects(said) && !answers -> CHANGE
            else -> NONE
        }
    }
}

/** Where a sentence of the user belongs. */
internal enum class Lane {
    /** A job on the phone. */
    PHONE,
    /** A correction of the job that runs. */
    CHANGE,
    /** A question that needs more than the voice knows. */
    ASK,
    /** Nothing that Halo has to do. */
    TALK
}

/**
 * What was true when the user began to speak: [round] grows with every stop, [question] was open, and [job] was running.
 * Words count only for what the user knew when they said them.
 */
internal class Turn(id: String, private var round: Int, val locked: Boolean, val question: Any?, val job: Job?,
    /** The sentence that was still being sorted then. */
    private val before: Turn? = null,
    /** From here on, these words hold back no call and no text any more. Only the first time counts. */
    val leave: () -> Unit = {}) {
    /** Empty until the service names the sentence. That comes after its first word, and all the rest here is from that word. */
    var id = id
        private set
    fun named(id: String) { this.id = id }
    /** Whether the voice model waits for something from Halo. */
    var handed = false
    /** The user said something after it that nobody could sort, or that was only an answer. So these words allow no call and no note without a question any more. */
    var doubted = false
        get() = field || from?.doubted == true
    /** Halo had just asked for something, so small talk is the answer to that. */
    var expected = false
    /** The sentence that these words are the rest of. A doubt about it can come later, such as when it ends again with other words. */
    var from: Turn? = null
    /** There was no phone screen when the user began, because it was off or locked. So these words never touch it, also after an unlock. */
    var away = false
        private set
    private var shut = false
    /** [away] is true now, and [shut] was true at any time in this session. */
    fun phone(away: Boolean, shut: Boolean) { this.away = away; this.shut = shut }
    /** Nobody saw these words begin, so they could be from before an unlock. On a phone that was never locked, nothing is. */
    fun unseen() { away = shut }
    /** Which sentence of the session this is. Only for a voice that hears the user all the time. */
    var number = 0
    /** Whether they arrived only after the user began to say the next thing. */
    var overtaken = false
        private set
    /** Such words can still be a request. They agree to nothing, because nobody knows what they were about. */
    fun overtake() {
        overtaken = true
        doubted = true
    }
    /** What Halo began to do for these words. */
    var became: Job? = null
    /** Another request was going on or waiting too, and nobody can be sure which one these words are about. */
    var other: Job? = null
    /** The card that was on the screen, also when it could not be answered aloud yet. */
    var card: Any? = null
    /** They closed a card or an announced call, or answered what Halo asked. So their work comes in the place of that. */
    var takes = false
    /** They only ask for Maps, and nothing that the user taught Halo is about that. */
    var maps = false
    /** The app that was not on the phone when they ended. "Try again" means that one, also when these words had to wait. */
    var missing: String? = null
    /** They closed a card. */
    var closed = false
    /** Something without a card waited for an answer when the user said them, or they stopped a call or text. */
    var asked = false
    /** What came of these words was replaced. Unlike a stop, that ends nothing else. */
    var over = false

    private var meant: Job? = null
    /** Their words say that they are about [one], and not about the [other]. See [Meant]. */
    fun mean(one: Job, other: Job) { meant = one; this.other = other }
    /** The job that these words can be about: the one they name, or what the last sentence before them became, or else what ran when they began. */
    val about: Job? get() = meant ?: generateSequence(before) { it.before }.firstNotNullOfOrNull { it.became } ?: job

    /** Whether Halo was stopped since then. [now] is the round that counts now. Whatever is old does nothing. */
    fun old(now: Int) = over || round != now

    /** Nobody knows what these words changed, so every call that they can be about asks first. */
    fun doubt() { for (each in listOfNotNull(about, job, other)) each.request.turn.doubted = true }
    /** The sentence that the user is already saying, when the words of this one come late. */
    var after: Turn? = null
    /** The user began to say this only after the stop that [now] comes from. */
    fun goesOn(now: Int) { round = now }

    /** Whether these words can answer the question that is [open] now. A yes that began under one card can't answer the next one. */
    fun answers(open: Any?) = open != null && open === question
}

/**
 * One finished sentence. [said] is what the user really said. [lane] is null until it was sorted. [moved] is true once it went from one
 * lane to another. A [late] one ended after the user already began to say something else. It can stop something, and never start or agree.
 */
internal class Request(val turn: Turn, val lane: Lane?, val said: String, val moved: Boolean = false, val late: Boolean = false)

/**
 * What Halo does for a [request]. [words] is all that the user asked for, also when this only goes on with an earlier request.
 * It can go on after its last action, for example while a card is open. Whatever it still waits for holds it.
 */
internal class Job(val request: Request, val words: String = request.said,
    /** The one that this goes on with. Both are the same task, so they share what is known about it. No other job ever sees that. */
    from: Job? = null,
    /** Its words only answer something, such as "no" to a note. They are no part of the task. */
    answer: Boolean = false) {
    /** What the user said for it and its [errand] doesn't have yet. */
    val own: List<String> = from?.run { own.filterNot(errand.own::contains) }.orEmpty() + listOfNotNull(request.said.takeUnless { answer })
    /** Whether it is from a locked phone, or goes on with something that was. No yes changes that. [Errand.locked] keeps it for the whole task. */
    val away: Boolean get() = request.turn.away || earlier?.away == true
    private val earlier = from
    /** Halo does it without the model, so nothing of it is left for what the user says next. */
    var quick = false
    val errand: Errand = from?.errand ?: Errand()
    /** All of the task until now, also before its work began. */
    val all get() = if (begun) errand.words.ifEmpty { words } else words
    val obstacle: Obstacle = from?.obstacle ?: Obstacle()
    /** Whether its work began. */
    var begun = false
        private set
    /** Its work begins, or goes on. From here on, its [errand] has all of it. */
    fun begin(root: String = words, more: Boolean = errand.words.isNotEmpty(), command: Boolean = false) {
        errand.begin(root, more, command, locked = away)
        if (!begun) own.forEach(errand::said)
        begun = true
        quick = false
    }
    /** The user said something else while it ran. */
    var talked = false
    /** Halo said something for it, so the user knows how it went. */
    var spoke = false
    /** Whether the user still has to hear that it is over. [done]: the model said that nothing is left to do. A part that failed is not done. */
    fun unsaid(done: Boolean) = done && talked && !spoke && !request.turn.over && !errand.open && errand.done.let { (parts, all) -> parts == all }
    private val holds = mutableSetOf<Any>()
    /** Whether something of it is still going on, so nothing else may begin. */
    val held get() = holds.isNotEmpty()
    /** Call the returned function when that is over. Only the first call counts, so a time limit can call it as well. */
    fun hold(): () -> Unit = Any().also(holds::add).let { mine -> { holds.remove(mine) } }
    /** It was stopped, so nothing holds it any more. */
    fun stop() = holds.clear()

    companion object {
        /** The task that the user can still go on with while [next] has its turn: the newest one of [before] that is not finished. */
        fun unfinished(next: Job, vararg before: Job?) = before.firstOrNull { it != null && it.errand !== next.errand && it.errand.goes }
    }
}

/** Which of two requests the user means: the one that runs, or that they can still go on with, or the one that waits for its turn. */
internal object Meant {
    private fun set(words: String) = words.split(' ').toSet()
    // Nothing is left to do after these.
    private val polite = set("please thanks thank you now ok okay halo hey hi sorry actually yes yeah no oh um uh uhm well so just really anymore i mean said after at " +
        "בבקשה תודה רבה עכשיו בעצם סליחה כן לא אה אמ אז טוב יותר הלו היי אוקיי אוקי")
    // Almost any request can have these, so they name none.
    private val common = polite + set("a an the this that these those it its he she him her them they me my mine we us our your to for of in on by with from into about as is are was be been " +
        "will would can could should do does did dont don t not never nope stop cancel forget nevermind mind wait skip need make set open use put get go take add change show give tell want have let start " +
        "begin turn find look one ones first second third last next other another same instead rather also too then and or but if when what which who where how all both some only more less any here there new " +
        "את של על אל עם זה זאת זו הזה הזאת הוא היא הם לי לו לה להם שלי שלו שלה אני אתה או גם רק אבל אלא במקום כל עוד אחד אחת הראשון הראשונה השני השנייה השניה האחרון האחרונה הבא הבאה מה איזה איך יש אין " +
        "תשים תשימי לשים תעשה תעשי לעשות תפתח תפתחי לפתוח תוסיף תוסיפי להוסיף תשנה תשני לשנות תשתמש תשתמשי להשתמש תפעיל תפעילי להפעיל תיקח תיקחי תן תני תתן תגיד תגידי תראה תראי " +
        "תבטל תבטלי לבטל בטל בטלי תעצור תעצרי עצור עצרי תפסיק תפסיקי תשכח תשכחי עזוב עזבי תעזוב תעזבי תוותר תוותרי צריך צורך")
    // Where another part of the sentence begins. When in doubt it does, because then nothing gets lost.
    private val cut = Regex("[,;!?…\\n]+|[.:](?!\\d)|(?<=\\s)(?:and|but|then|instead|rather|only|אבל|אלא|רק|במקום)(?=\\s)|(?<=\\s)ו(?=ת)", RegexOption.IGNORE_CASE)

    // With any verb, unlike the stops in [Consent]. "Don't forget the alarm" means the opposite.
    private val back = Regex("(?:dont|do not|never|אל)(?! (?:stop|cancel|wait|forget|skip|תעצור|תעצרי|תפסיק|תפסיקי|תבטל|תבטלי|תשכח|תשכחי|תוותר|תוותרי)(?: |$))(?: .*)?|" +
        "(?:forget|skip|cancel|no need|תשכח|תשכחי|תוותר|תוותרי|לא צריך|אין צורך)(?: .*)?")
    /** Whether [said] begins with taking something back, such as "don't count the apps" or "forget the alarm". More can follow. */
    fun takesBack(said: String): Boolean {
        // "No, forget it" and "okay, no need" both begin with words that say nothing yet.
        val words = Names.words(said)
        return Consent.halts(said) || (0..words.takeWhile(polite::contains).size).any { back.matches(words.drop(it).joinToString(" ")) }
    }

    /** The words of [said] that can name a request. */
    fun telling(said: String) = Names.words(said).filterNot(common::contains)
    private fun names(said: String, job: Job): Set<String> {
        val words = (job.errand.own + job.own).flatMap(Names::words).distinct()
        return telling(said).filter { one -> words.any { Talks.same(one, it) || Talks.same(it, one) } }.toSet()
    }

    /** When a sentence begins, nobody knows its words. [answers]: Halo just asked or announced something for the one that [runs]. */
    fun first(runs: Job?, waits: Job?, answers: Boolean) = if (answers) runs ?: waits else waits ?: runs

    /** The one that only its own words name in [said], or null. */
    fun named(said: String, runs: Job, waits: Job): Job? {
        val (one, two) = names(said, runs) to names(said, waits)
        return if (one.isNotEmpty() && two.isEmpty()) runs else if (two.isNotEmpty() && one.isEmpty()) waits else null
    }

    /** What [said] is about. [between] is what the user said since they asked for the one that waits, with null for words that are not known yet. */
    fun of(said: String, runs: Job, waits: Job, between: List<String?>) =
        named(said, runs, waits) ?: if (between.all { it != null && telling(it).isEmpty() }) waits else runs

    /**
     * Whether [said], a stop with more words such as "don't set the alarm", takes back the one that [waits] and asks for nothing else. Every word
     * that could be something else keeps it, because then the model has to read all of it.
     */
    fun drops(said: String, runs: Job?, waits: Job): Boolean {
        val mine = names(said, waits)
        return telling(said).all(mine::contains) && (runs == null || mine.isEmpty() || named(said, runs, waits) === waits) &&
            said.split(cut).all { part -> takesBack(part) || Names.words(part).all(polite::contains) }
    }
}

/** What becomes of a sentence that is work for the phone. */
internal enum class Way {
    /** It begins now, in the place of what is going on. */
    NOW,
    /** It waits for its turn. */
    WAIT,
    /** It changes the words of the request that waits. */
    CHANGE,
    /** One is running and one waits already. */
    FULL,
    /** What it corrects is over. */
    OVER;

    companion object {
        /**
         * [about] is the job that the sentence can be about, and [takes] is true when it closed a card or an announced call, or was said under
         * the card that is open. [busy]: something is still going on.
         */
        fun of(lane: Lane?, about: Job?, waiting: Job?, takes: Boolean, busy: Boolean, runs: (Job) -> Boolean) = when {
            // Also when it closed a card of the other one.
            lane == Lane.CHANGE && about != null && about === waiting -> CHANGE
            takes -> NOW
            lane == Lane.CHANGE && about != null -> if (runs(about)) NOW else OVER
            waiting == null -> if (busy) WAIT else NOW
            // The one that waits is about to begin, so this is the next one.
            else -> if (busy) FULL else WAIT
        }
    }
}

/** What becomes of "open Maps" while Halo works. The user wants that at once, unless they taught Halo something about it or can be answering a question. */
internal enum class Detour {
    /** Like every other sentence. */
    USUAL,
    /** Maps opens now, and what runs ends. */
    NOW,
    /** A request of its own, also for the model. "Then open Maps", or the user taught Halo something about it. What runs goes on. */
    WAIT,
    /** It can be the answer to something, or takes the place of a call or text, as any words do. */
    ANSWER;

    companion object {
        private const val LATER = "(?:and )?(?:then|after that|after this|afterwards|when (?:youre|you are) (?:done|finished))|ואז|ו?אחר כך|ו?אחרי זה|ו?כשתסיים|ו?כשתסיימי"
        private val first = Regex("^(?:(?:ok|okay|hey|halo|please) )*(?:(?:$LATER) )+")
        private val last = Regex(" (?:$LATER)(?: please| בבקשה)?$")
        private fun words(said: String) = Names.words(said).joinToString(" ")
        private fun now(said: String) = words(said).replace(first, "").replace(last, "")

        private val greeting = Regex("^(?:(?:hey|hi|ok|okay|halo|please|היי|הלו|היילו|אוקיי|אוקי) )+")
        /** The app that [said] asks for and nothing else, now or later: Maps, or the one that was [missing]. */
        fun app(said: String, missing: String?) = PhoneActions.appRequest(now(said).replace(greeting, ""), missing)

        /** Whether [said] asks for that now, and nothing else. */
        fun plain(said: String, missing: String?) = now(said) == words(said) && app(said, missing) != null

        /**
         * [works]: Halo is busy with a request, or one waits. [card]: one is open, or these words closed it. It takes only a yes or a no.
         * [called]: a call or text is announced. [asked]: Halo or its voice asked something without a card. [taught]: a note or a workflow can be about it.
         */
        fun of(said: String, works: Boolean, card: Boolean, called: Boolean, asked: Boolean, taught: Boolean, missing: String? = null) = when {
            !works && !card || app(said, missing) == null -> USUAL
            called -> ANSWER
            // Nobody answers a question with "then". Under a card, all words but a yes take its place.
            now(said) != words(said) -> if (card) ANSWER else WAIT
            asked && !card -> ANSWER
            taught -> WAIT
            else -> NOW
        }
    }
}

/** Carries that out. First it looks, then it opens Maps, and only then what runs ends. */
internal class Detours(
    private val works: () -> Boolean, private val card: () -> Boolean, private val called: () -> Boolean, private val asked: () -> Boolean,
    /** Finds out whether the user taught Halo something about such a sentence. The returned function ends that. */
    private val taught: (Request, (Boolean) -> Unit) -> () -> Unit,
    /** Opens it. False when that went wrong. */
    private val open: (Request) -> Boolean,
    /** Ends what runs, and keeps what is known about it. */
    private val end: () -> Unit) {
    private fun way(request: Request, taught: Boolean) = Detour.of(request.said, works(), card() || request.turn.closed, called(), request.turn.asked || asked(), taught, request.turn.missing)

    /**
     * For the [Sorter]. What runs goes on meanwhile, and it can end or ask something, so this decides once more at the end. All of a
     * sentence that asks for Maps is never a correction, so the sorter's model only hears it when it can answer something.
     */
    fun look(request: Request, done: (String?) -> Unit): (() -> Unit)? = when (way(request, taught = false)) {
        Detour.NOW -> taught(request) { taught ->
            val way = way(request, taught)
            request.turn.maps = way == Detour.NOW
            done(if (way == Detour.ANSWER) null else Lane.PHONE.name)
        }
        Detour.WAIT -> {
            // It answers nothing, so it takes no place either.
            request.turn.takes = false
            done(Lane.PHONE.name)
            null
        }
        else -> null
    }

    /** Whether that was all there is to do for [request]. What runs goes on when Maps does not open. */
    fun take(request: Request): Boolean {
        // It can have waited for a text to go out.
        if (!request.turn.maps || way(request, taught = false) != Detour.NOW) return false
        if (open(request)) end()
        return true
    }
}

/** The one request that waits until Halo is done with what it works on. */
internal class Next(
    /** Whether nothing is going on, and nobody is saying something that could change this. */
    private val free: () -> Boolean, private val now: () -> Long, private val later: (Long, () -> Unit) -> Unit, private val start: (Job) -> Unit) {
    companion object {
        private const val LOOK_MS = 100L
        /** After this long, the user can have changed their mind. */
        const val OLD_MS = 60_000L
    }
    var job: Job? = null
        private set
    private var since = 0L

    /** [next] waits from now on. It takes the place of the one that waited. */
    fun wait(next: Job) {
        val first = job == null
        job = next
        since = now()
        if (first) look()
    }
    // It looks again and again, so no end of anything can be missed.
    private fun look() {
        if (job != null) if (free()) go() else later(LOOK_MS, ::look)
    }
    /** Its turn has come. A call that waited long asks first. */
    fun go() {
        val mine = job ?: return
        job = null
        if (now() - since > OLD_MS) mine.request.turn.doubted = true
        start(mine)
    }
    fun clear() { job = null }
}

/**
 * Keeps a sentence that the user finished before a yes from taking back what they agreed to after it. Sorting can take seconds, so its work
 * can come later than that yes. Then it waits until what they agreed to is done.
 */
internal class Behind(
    /** Whether something is under way that the user said yes to. */
    private val delivering: () -> Boolean, private val later: (Long, () -> Unit) -> Unit) {
    companion object { private const val LOOK_MS = 100L }
    private val finished = mutableSetOf<Turn>()
    private val older = mutableSetOf<Turn>()
    private var waiting: Any? = null
    /** Whether a sentence still waits. */
    val waits get() = waiting != null

    /** The user finished this sentence, and it is not known yet where it belongs. */
    fun ended(turn: Turn) { finished.add(turn) }
    /** Whether this sentence is older than what is under way, and could only take that back by mistake. */
    fun older(turn: Turn): Boolean {
        finished.remove(turn)
        return turn in older && delivering()
    }
    /** The user said yes to something. */
    fun agreed() {
        older.addAll(finished)
        finished.clear()
    }
    /** Runs [work] for [request], now or once nothing is under way that it could take back. A newer one takes its place, as always. */
    fun start(request: Request, work: () -> Unit) {
        finished.remove(request.turn)
        val mine = Any().also { waiting = it }
        val old = request.turn in older
        fun look() {
            if (waiting !== mine) return
            if (old && delivering()) return later(LOOK_MS, ::look)
            waiting = null
            work()
        }
        look()
    }
    /** Halo was stopped, so nothing that waits may start. */
    fun clear() { waiting = null }
}

/** Whether Halo or its voice asked something that the user can be answering now. Nobody answers a question much later. */
internal class Asking(private val now: () -> Long) {
    private var until = 0L
    private var due = 0L
    // How often the user began to talk, now and at that question.
    private var talked = 0
    private var at = 0

    /** What the user says next can be the answer, also when it sounds like a request. */
    val waits get() = now() < until
    /** Whether Halo can't go on without what the user says next, also after "Tell me what to write.". Then small talk is the answer. */
    val needs get() = now() < due
    /** Halo said [text], and [needed] an answer. What it says after a question, such as "Sent.", does not take that back. */
    fun asked(text: String, needed: Boolean = false) {
        if ('?' !in text && !needed) return
        val end = now() + Confirmation.ANSWER_MS + text.length * 100L
        if ('?' in text) until = end
        if (needed) due = end
        at = talked
    }
    /** The user answered it with a tap. */
    fun over() { until = 0L; due = 0L }
    fun began() { talked++ }
    /** How many sentences the user began. */
    val count get() = talked
    /** With a voice that hears the user all the time, they can have begun before the question. Then their words are no answer to it. */
    private fun heard(live: Boolean) = !live || talked != at
    /** The user said something. */
    fun answered(live: Boolean) { if (heard(live)) over() }
    /** Whether [speech] is only a no, and not the answer to a question. */
    fun drops(speech: String, live: Boolean) = Consent.drops(speech) && !((waits || needs) && heard(live))
}
