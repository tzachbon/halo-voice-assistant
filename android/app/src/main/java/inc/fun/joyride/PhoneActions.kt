package inc.`fun`.joyride

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.provider.Settings
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.telephony.PhoneNumberUtils
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.util.Log
import inc.`fun`.joyride.skydive.Line
import inc.`fun`.joyride.skydive.Phrases
import java.util.concurrent.ConcurrentHashMap

/** Something to do on the phone, such as a call. */
internal data class PhoneCommand(val verb: String, val target: String, val text: String)

internal data class PhoneRow(val contact: Long, val name: String, val number: String, val primary: Boolean, val mobile: Boolean)

internal sealed interface Person {
    /** [close] means the name only sounds like what was heard. */
    data class Found(val name: String, val number: String, val close: Boolean = false) : Person
    data class Unclear(val question: Line) : Person
}

internal open class PhoneActions(private val context: Context) {
    companion object {
        val PERMISSIONS = listOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE,
            Manifest.permission.SEND_SMS, Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        private const val SENT = "dev.tzach.joyride.SMS_SENT"

        // The launcher calls Google Maps "Maps", "מפות" or another local name.
        private val maps = Regex("(?:google |גוגל )?(?:maps|מפות|מפס|מאפס)|googlemaps|מפות גוגל|מפות של גוגל|com google android apps maps")
        private val appWords = Regex("^(?:the |אפליקציית |האפליקציה )| (?:app|application)$")
        private fun mapName(words: String) = Names.words(words).joinToString(" ").replace(appWords, "").takeIf(maps::matches)
        private const val BEFORE = "(?:(?:ok|okay|please|now|instead|actually|can you|could you|would you|בבקשה|עכשיו|תוכל|תוכלי|אתה יכול|את יכולה) )*"
        private val enter = Regex("$BEFORE(?:(?:open|launch|enter|go to|go back to|return to|take me back to|switch to|back to) |(?:ת?פתחי?|לפתוח|[תל]?חזור|ת?חזרי|[תל]?עבור|ת?עברי|(?:[תה]י?)?כנסי?|להיכנס) (?:את |ל|אל )?)(.+?)(?: please| בבקשה)?")
        private val retry = Regex("$BEFORE(?:search for it|search for the app|find it|look for it|try again|(?:לחפש|ת?חפשי?) (?:אותה|אותו|את זה)|(?:ת?נס[הי]|לנסות) שוב)(?: on my phone| on the phone| בטלפון)?(?: please| בבקשה)?")
        private val drawing = Regex("$BEFORE(?:draw|ת?ציירי?|לצייר) (.+?)(?: please| בבקשה)?")
        // ponytail: only shortcut a simple indefinite subject. Let voice resolve longer descriptions in context.
        private val directDrawing = Regex("(?:me )?an? [a-z]+|(?:לי )?(?!ה)[א-ת]+")
        private val reference = Regex("picture|drawing|copy|sketch|portrait|one|please|תמונה|ציור|העתק|משהו|בבקשה|עכשיו|שניהם|שתיהן|שניים|שתיים|" +
            "את|אות(?:ו|ה|ם|ן|י|נו|ך|כם|כן)|כ?(?:זה|זאת|זו|אלה|אלו)|של(?:ו|ה|הם|הן|י|נו|ך|כם|כן)|אחר|אחרת|אחד|אחת|עוד|שוב|לי")
        fun drawingSubject(speech: String) = drawing.matchEntire(Names.words(speech).joinToString(" "))?.groupValues?.get(1)
        fun draws(speech: String) = drawingSubject(speech)?.let { directDrawing.matches(it) && !reference.matches(it.substringAfterLast(' ')) } == true

        /** Only a whole request. "Search for it online" and directions in Maps still go to the model. */
        fun appRequest(speech: String, missing: String?): String? {
            val words = Names.words(speech).joinToString(" ")
            if (missing != null && retry.matches(words)) return missing
            val name = enter.matchEntire(words)?.groupValues?.get(1) ?: return null
            return when (mapName(name)) {
                null -> null
                "maps" -> "Maps"
                "מפות" -> "מפות"
                else -> "Google Maps"
            }
        }

        /** An explicit product name must never launch a similarly named app. */
        fun launcher(words: String, packages: List<String>, names: () -> List<String>): Int? {
            val map = mapName(words)
            if (map != null) {
                packages.indexOf("com.google.android.apps.maps").takeIf { it >= 0 }?.let { return it }
                if (map != "maps" && map != "מפות") return null
                val labels = names()
                val other = if (map == "maps") "מפות" else "maps"
                return labels.indexOfFirst { it.equals(map, true) }.takeIf { it >= 0 }
                    ?: labels.indexOfFirst { it.equals(other, true) }.takeIf { it >= 0 }
                    ?: bestMatch(map, labels) ?: bestMatch(other, labels)
            }
            return bestMatch(words, names())
        }

        /** Prefer an exact name, then a name that starts with the words, then one that contains them. */
        fun bestMatch(words: String, names: List<String>): Int? {
            val query = Memory.clean(words)
            if (query.isEmpty()) return null
            return listOf<(String) -> Boolean>({ it.equals(query, true) }, { it.startsWith(query, true) },
                { it.contains(query, true) }).firstNotNullOfOrNull { test ->
                names.indexOfFirst(test).takeIf { it >= 0 }
            }
        }

        /** The only one of these app [names] that [wish] can mean. Never one of two. */
        fun only(wish: Instant, names: Collection<String>) = names.filter { name -> wish.names.any { Instant.same(it, name) } }.singleOrNull()

        /** Never guess between two people. */
        fun pick(words: String, rows: List<PhoneRow>): Person {
            val people = rows.filter { it.name.equals(words, true) }.ifEmpty { rows }.groupBy { it.contact }
            if (people.isEmpty()) return Person.Unclear(Phrases.noContact(words))
            if (people.size > 1) {
                val names = people.values.map { it.first().name }.distinct()
                return Person.Unclear(if (names.size == 1) Phrases.sameName(names[0]) else Phrases.whichContact(names.take(3)))
            }
            val numbers = people.values.single()
            val best = numbers.firstOrNull { it.primary } ?: numbers.firstOrNull { it.mobile } ?: numbers.first()
            return Person.Found(best.name, best.number)
        }

        /** The one contact that sounds most like [words], or a question when that is not clear. */
        fun closest(words: String, rows: List<PhoneRow>): Person {
            val score = Names.scorer(words)
            val scored = rows.map { it to score(it.name) }.filter { it.second >= Names.MAYBE }.sortedByDescending { it.second }
            val best = scored.firstOrNull()?.second ?: return Person.Unclear(Phrases.noContact(words))
            val near = scored.filter { it.second > best - Names.TIE }.map { it.first }
            return when (val found = pick(words, near)) {
                is Person.Unclear -> found
                is Person.Found -> if (best < Names.CLOSE) Person.Unclear(Phrases.didYouMean(found.name)) else found.copy(close = true)
            }
        }

        /**
         * [found] is Android's own search, which also knows nicknames but takes "Dan" for "Daniel".
         * Without a whole word that fits, others in [all] who sound like it are part of the question.
         */
        fun match(words: String, found: List<PhoneRow>, all: () -> List<PhoneRow>): Person {
            if (found.isEmpty()) return closest(words, all())
            val wanted = Names.words(words)
            val sure = found.any { wanted.isNotEmpty() && Names.words(it.name).containsAll(wanted) }
            val score = Names.scorer(words)
            if (sure) return pick(words, found.sortedByDescending { score(it.name) })
            // Halo names only three, so the best come first.
            val near = (found + all()).distinct().map { it to score(it.name) }
                .filter { (row, fit) -> fit >= Names.CLOSE || row in found }.sortedByDescending { it.second }.map { it.first }
            return pick(words, near).let { if (it is Person.Found) it.copy(close = true) else it }
        }

        fun dialable(words: String) = words.takeIf { it.matches(Regex("\\+?[0-9][0-9 ()-]{2,18}")) }
    }

    private fun allowed(permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun missing(verb: String): Line? {
        val needed = when (verb) {
            "call" -> Manifest.permission.CALL_PHONE
            "sms" -> Manifest.permission.SEND_SMS
            else -> return null
        }
        return if (allowed(needed)) null else Phrases.needsPermission
    }

    // Reading an app's name opens its package, which takes seconds for a whole phone. A name can only change with an update.
    private val labels = ConcurrentHashMap<String, String>()
    private fun apps() = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        PackageManager.ResolveInfoFlags.of(0))
    private fun label(app: ResolveInfo) = labels.getOrPut("${app.activityInfo.packageName}/${app.activityInfo.name}") {
        Memory.clean(app.loadLabel(context.packageManager).toString())
    }

    /** The name of the only app that [wish] can mean. Null as well until [prepare] has read all names, because nothing may wait for that. */
    fun named(wish: Instant): String? = if (prepared) only(wish, labels.values) else null
    @Volatile private var prepared = false

    /** Whether [name] is still the only app that [wish] can mean. Not for the main thread. */
    fun still(wish: Instant, name: String) = only(wish, apps().map(::label)) == name

    /** Whether [app] is the home screen. */
    fun home(app: String?) = app != null && app == context.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
        PackageManager.ResolveInfoFlags.of(0))?.activityInfo?.packageName

    /** Reads the names of the apps and works out how every contact sounds, on another thread. Contacts are read again for each request. */
    fun prepare() {
        runCatching { apps().forEach(::label) }.onSuccess { prepared = true }
        if (allowed(Manifest.permission.READ_CONTACTS)) runCatching { phones(Phone.CONTENT_URI).forEach { Names.learn(it.name) } }
    }

    /** Not for the main thread. */
    fun person(spoken: String): Person {
        // Longer than any name, and comparing it would take long too.
        val words = spoken.take(80)
        dialable(words)?.let { return Person.Found(it, it) }
        if (!allowed(Manifest.permission.READ_CONTACTS))
            return Person.Unclear(Phrases.needsPermission)
        return match(words, phones(Uri.withAppendedPath(Phone.CONTENT_FILTER_URI, Uri.encode(words)))) { phones(Phone.CONTENT_URI) }
    }

    protected open fun phones(from: Uri): List<PhoneRow> =
        context.contentResolver.query(from,
            arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER, Phone.IS_SUPER_PRIMARY, Phone.TYPE),
            null, null, null)?.use { all ->
            buildList {
                while (all.moveToNext()) add(PhoneRow(all.getLong(0), all.getString(1).orEmpty(),
                    all.getString(2) ?: continue, all.getInt(3) != 0, all.getInt(4) == Phone.TYPE_MOBILE))
            }
        } ?: error("No contacts")

    private fun start(intent: Intent) = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: RuntimeException) {
        Log.w("Joyride", "Could not start an app: " + e.javaClass.simpleName)
        false
    }

    /** The package of the app that was opened last. */
    var opened: String? = null
        private set

    /** The name of the opened app. */
    open fun open(words: String): String? {
        // Apps are listed in the phone's language, but the model asks for this one in English.
        if (words.equals("settings", ignoreCase = true)) {
            val settings = Intent(Settings.ACTION_SETTINGS)
            opened = settings.resolveActivity(context.packageManager)?.packageName
            return "Settings".takeIf { start(settings) }
        }
        val apps = apps()
        val index = launcher(words, apps.map { it.activityInfo.packageName }) { apps.map(::label) } ?: return null
        val app = apps[index].activityInfo
        opened = app.packageName
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(app.packageName, app.name).addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return label(apps[index]).takeIf { start(intent) }
    }

    /** Over a [locked] phone, Android itself has to start the call, because Halo can't open a screen there. */
    open fun call(number: String, locked: Boolean = false): Boolean {
        val to = Uri.fromParts("tel", number, null)
        if (!locked) return start(Intent(Intent.ACTION_CALL, to))
        if (context.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) return false
        return try {
            context.getSystemService(TelecomManager::class.java)!!.placeCall(to, null)
            true
        } catch (e: RuntimeException) {
            Log.w("Joyride", "Could not call: " + e.javaClass.simpleName)
            false
        }
    }

    /** Only fills in the message. Halo presses Send, because WhatsApp offers no way to send for the user. */
    open fun whatsapp(number: String, text: String): Boolean {
        val country = context.getSystemService(TelephonyManager::class.java)?.networkCountryIso.orEmpty().uppercase()
        val full = PhoneNumberUtils.formatNumberToE164(number, country) ?: return false
        return start(Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/${full.drop(1)}").buildUpon()
            .appendQueryParameter("text", text).build()).setPackage("com.whatsapp"))
    }

    open fun sms(number: String, text: String, sent: (Boolean) -> Unit) {
        val app = context.applicationContext
        val manager = app.getSystemService(SmsManager::class.java)
        var waiting = 0
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (waiting <= 0) return
                val ok = resultCode == Activity.RESULT_OK
                waiting = if (ok) waiting - 1 else 0
                if (waiting > 0) return
                app.unregisterReceiver(this)
                sent(ok)
            }
        }
        // A new action per message keeps a late result away from the next one.
        val action = "$SENT.${System.nanoTime()}"
        try {
            val parts = manager.divideMessage(text)
            waiting = parts.size
            app.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
            val results = List(parts.size) { index -> PendingIntent.getBroadcast(app, index,
                Intent(action).setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE) }
            manager.sendMultipartTextMessage(number, null, parts, ArrayList(results), null)
        } catch (e: RuntimeException) {
            Log.w("Joyride", "Could not send a message: " + e.javaClass.simpleName)
            runCatching { app.unregisterReceiver(receiver) }
            waiting = 0
            sent(false)
        }
    }
}
