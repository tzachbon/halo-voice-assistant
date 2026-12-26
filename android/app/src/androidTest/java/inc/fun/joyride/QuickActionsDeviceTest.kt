package inc.`fun`.joyride

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.AudioManager
import android.provider.AlarmClock
import androidx.test.platform.app.InstrumentationRegistry
import inc.`fun`.joyride.skydive.Phrases
import inc.`fun`.joyride.skydive.ToolCall
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** What Halo asks Android for. The clock app is never opened, so no alarm is left behind. */
class QuickActionsDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val opened = mutableListOf<Intent>()
    private val actions = QuickActions(object : ContextWrapper(context) {
        override fun startActivity(intent: Intent) { opened += intent }
    })
    private fun run(name: String, arguments: String) = actions.run(ToolCall("", name, JSONObject(arguments)))

    @Test fun anAlarmAndATimerReachTheClock() {
        val alarm = run("set_alarm", """{"hour":7,"minute":30,"label":"Gym","days":["monday","friday"]}""")
        assertTrue(alarm.done)
        assertEquals(Phrases.settingAlarm(7, 30, listOf(2, 6)), alarm.line)
        assertTrue(run("set_timer", """{"seconds":90}""").done)
        val (first, second) = opened
        assertEquals(AlarmClock.ACTION_SET_ALARM, first.action)
        assertEquals(listOf(7, 30), listOf(first.getIntExtra(AlarmClock.EXTRA_HOUR, -1), first.getIntExtra(AlarmClock.EXTRA_MINUTES, -1)))
        assertEquals("Gym", first.getStringExtra(AlarmClock.EXTRA_MESSAGE))
        assertEquals(arrayListOf(2, 6), first.getIntegerArrayListExtra(AlarmClock.EXTRA_DAYS))
        assertEquals(AlarmClock.ACTION_SET_TIMER to 90, second.action to second.getIntExtra(AlarmClock.EXTRA_LENGTH, -1))
        assertTrue(opened.all { it.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false) })
        for (intent in opened) assertEquals("Android must let Halo do this", android.content.pm.PackageManager.PERMISSION_GRANTED,
            context.checkSelfPermission("com.android.alarm.permission.SET_ALARM"))
    }

    /** The user was clear, so the model has to correct its own call. */
    @Test fun aWrongCallSetsNothingAndTellsOnlyTheModel() {
        for ((name, arguments) in listOf("set_alarm" to """{"hour":25,"minute":0}""", "set_alarm" to """{"hour":7,"minute":0,"days":["weekdays"]}""",
            "set_timer" to """{"seconds":0}""", "set_timer" to """{"seconds":90000}""", "media" to """{"action":"louder"}""", "flashlight" to """{"on":"maybe"}""",
            "volume" to """{"action":"set"}""", "volume" to """{"action":"set","percent":"50%"}""", "volume" to """{"action":"up","percent":20}""", "volume" to """{"action":"unmute"}""")) {
            val result = run(name, arguments)
            assertFalse("$name $arguments", result.done)
            assertNull("$name $arguments", result.line)
            assertTrue("$name $arguments", result.note.isNotEmpty())
        }
        assertTrue(opened.isEmpty())
    }

    @Test fun theVolumeChanges() {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val before = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        try {
            val loud = run("volume", """{"action":"set","percent":100}""")
            assertTrue(loud.done && "100 percent" in loud.note)
            assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), audio.getStreamVolume(AudioManager.STREAM_MUSIC))
            assertTrue(run("volume", """{"action":"mute"}""").done)
            assertEquals(audio.getStreamMinVolume(AudioManager.STREAM_MUSIC), audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        } finally { audio.setStreamVolume(AudioManager.STREAM_MUSIC, before, 0) }
    }
}
