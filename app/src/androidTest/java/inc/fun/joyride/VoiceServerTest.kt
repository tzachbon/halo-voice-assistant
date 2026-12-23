package inc.`fun`.joyride

import android.media.AudioAttributes
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import inc.`fun`.joyride.skydive.ServerVoice
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Plays a sentence from a real server. Needs `-e voice https://host/v1`, and is skipped without it. */
class VoiceServerTest {
    @Test fun aSentenceEndsWhenItsSoundEnds() {
        val address = InstrumentationRegistry.getArguments().getString("voice")
        assumeTrue(address != null)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = ServerSettings(context, ServerSettings.SPEECH)
        assumeTrue(settings.model.isEmpty())
        try {
            settings.save(address!!, "kokoro", null, "af_heart")
            val voice = ServerVoice(settings, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            for (text in listOf("Hi.", "Texting Dana: I will be there in about ten minutes.")) {
                val over = CountDownLatch(1)
                var began = 0L
                var ended = 0L
                var error: String? = null
                val asked = SystemClock.uptimeMillis()
                voice.speak(text, 1f, { began = SystemClock.uptimeMillis() }, { ended = SystemClock.uptimeMillis(); over.countDown() },
                    { error = it.toString(); over.countDown() })
                assertTrue("Never ended", over.await(30, TimeUnit.SECONDS))
                assertNull(error)
                val took = ended - began
                println("HaloVoice '$text' began after ${began - asked} ms and took $took ms")
                InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
                    putString("voice", "began after ${began - asked} ms, took $took ms") })
                // "Hi." is under a second and the other about three. An extra three-second wait fits neither.
                assertTrue("$text took $took ms", took in (if (text == "Hi.") 200L..2_500L else 1_800L..5_500L))
            }
        } finally {
            context.getSharedPreferences(ServerSettings.SPEECH, 0).edit().clear().commit()
        }
    }
}
