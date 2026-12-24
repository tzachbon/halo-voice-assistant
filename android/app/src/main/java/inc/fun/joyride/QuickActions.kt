package inc.`fun`.joyride

import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.AlarmClock
import android.util.Log
import android.view.KeyEvent
import inc.`fun`.joyride.skydive.Line
import inc.`fun`.joyride.skydive.Phrases
import inc.`fun`.joyride.skydive.ToolCall
import org.json.JSONArray
import kotlin.math.roundToInt

/** What Halo does at once, without opening an app or tapping through one. */
internal open class QuickActions(private val context: Context) {
    /**
     * [line] is said to the user: what is being set, or what is in the way. [note] is for the model: what Halo knows happened, or what was wrong
     * with the call. Not [done] without a [line] means that the model can correct it itself.
     */
    class Result(val done: Boolean, val line: Line? = null, val note: String = "")
    private fun wrong(note: String) = Result(false, note = note)
    private fun no(line: Line) = Result(false, line, "the phone did not allow it")

    companion object {
        val NAMES = setOf("set_alarm", "set_timer", "media", "volume", "flashlight")
        private const val DAY = 24 * 60 * 60
        private const val LABEL = 60
        private val days = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")
        private val keys = mapOf("play" to KeyEvent.KEYCODE_MEDIA_PLAY, "pause" to KeyEvent.KEYCODE_MEDIA_PAUSE,
            "next" to KeyEvent.KEYCODE_MEDIA_NEXT, "previous" to KeyEvent.KEYCODE_MEDIA_PREVIOUS)

        /** Null for anything but a whole number in [range]. A wrong guess here wakes someone at the wrong time. */
        fun whole(call: ToolCall, field: String, range: IntRange) = call.text(field).toBigDecimalOrNull()
            ?.takeIf { it >= range.first.toBigDecimal() && it <= range.last.toBigDecimal() && it.stripTrailingZeros().scale() <= 0 }?.toInt()

        /** The numbers Android uses, from 1 for Sunday. Empty rings once, and null means that a day was not understood. */
        fun days(call: ToolCall): List<Int>? {
            if (call.arguments.isNull("days")) return emptyList()
            val all = call.arguments.opt("days") as? JSONArray ?: return null
            return List(all.length()) { days.indexOf(all.optString(it).trim().lowercase()) + 1 }.takeIf { 0 !in it }?.distinct()?.sorted()
        }

        /** The volume to set, or null when [action] makes no sense. */
        fun level(action: String, percent: Int?, now: Int, most: Int): Int? = when (action) {
            // A step that can be heard, also where the phone has many.
            "up" -> minOf(most, now + maxOf(1, most / 7))
            "down" -> maxOf(0, now - maxOf(1, most / 7))
            "mute" -> 0
            // "One percent" is quiet, not silent.
            "set" -> percent?.let { if (it == 0) 0 else maxOf(1, (most * it / 100f).roundToInt()) }
            else -> null
        }
    }

    open fun run(call: ToolCall): Result = when (call.name) {
        "set_alarm" -> alarm(call)
        "set_timer" -> timer(call)
        "media" -> media(call.text("action").lowercase())
        "volume" -> volume(call)
        "flashlight" -> flashlight(call)
        else -> wrong("there is no such action")
    }

    private fun label(call: ToolCall) = Memory.clean(call.text("label")).take(LABEL)

    private fun alarm(call: ToolCall): Result {
        val hour = whole(call, "hour", 0..23)
        val minute = whole(call, "minute", 0..59)
        if (hour == null || minute == null) return wrong("hour is a whole number from 0 to 23 and minute from 0 to 59")
        val days = days(call) ?: return wrong("days is a list of full English names, such as [\"monday\", \"friday\"]")
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour).putExtra(AlarmClock.EXTRA_MINUTES, minute)
        if (days.isNotEmpty()) intent.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, ArrayList(days))
        return if (clock(intent, label(call))) Result(true, Phrases.settingAlarm(hour, minute, days)) else no(Phrases.noClock)
    }

    private fun timer(call: ToolCall): Result {
        val seconds = whole(call, "seconds", 1..DAY) ?: return wrong("seconds is a whole number from 1 to $DAY. If the user wants a longer timer, say that 24 hours is the most")
        return if (clock(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds), label(call))) Result(true, Phrases.settingTimer(seconds)) else no(Phrases.noClock)
    }

    /** The clock app takes it without an answer, so Halo never says that it is set. */
    private fun clock(intent: Intent, label: String) = try {
        if (label.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        context.startActivity(intent.putExtra(AlarmClock.EXTRA_SKIP_UI, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: RuntimeException) {
        Log.w("Joyride", "The clock app did not take it: " + e.javaClass.simpleName)
        false
    }

    private val audio get() = context.getSystemService(AudioManager::class.java)!!

    private fun media(action: String): Result {
        val key = keys[action] ?: return wrong("action is play, pause, next or previous")
        for (press in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) audio.dispatchMediaKeyEvent(KeyEvent(press, key))
        return Result(true, note = "Halo sent $action to the app that played last, and can't tell whether it reacted")
    }

    private fun volume(call: ToolCall): Result {
        val action = call.text("action").lowercase()
        val percent = whole(call, "percent", 0..100)
        if (call.text("percent").isNotEmpty() && (percent == null || action != "set")) return wrong("percent is a whole number from 0 to 100, and only goes with set")
        val stream = AudioManager.STREAM_MUSIC
        val most = audio.getStreamMaxVolume(stream)
        val level = level(action, percent, audio.getStreamVolume(stream), most) ?: return wrong("action is up, down, mute or set, and set needs percent")
        if (audio.isVolumeFixed) return no(Phrases.noVolume)
        // Android refuses while Do Not Disturb covers media.
        try { audio.setStreamVolume(stream, level, AudioManager.FLAG_SHOW_UI) } catch (_: SecurityException) { return no(Phrases.noVolume) }
        // Android can keep it lower, such as to protect the ears.
        return Result(true, note = "the media volume is ${audio.getStreamVolume(stream) * 100 / most} percent now")
    }

    private fun flashlight(call: ToolCall): Result {
        val on = call.text("on").toBooleanStrictOrNull() ?: return wrong("on is true or false")
        return try {
            val cameras = context.getSystemService(CameraManager::class.java)!!
            val camera = cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
                ?: return no(Phrases.noFlashlight)
            cameras.setTorchMode(camera, on)
            Result(true, Phrases.flashlight(on))
        // Also when another app is using the camera.
        } catch (e: Exception) {
            Log.w("Joyride", "No flashlight: " + e.javaClass.simpleName)
            no(Phrases.noFlashlight)
        }
    }
}
