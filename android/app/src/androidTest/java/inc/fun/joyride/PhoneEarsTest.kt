package inc.`fun`.joyride

import android.app.DownloadManager
import android.content.ContextWrapper
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import inc.`fun`.joyride.skydive.PhoneEngine
import inc.`fun`.joyride.skydive.Voices
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The real models. It downloads them when it finds spoken sentences as 16 kHz mono WAV files named after their language, such as en-1.wav with its words in en-1.txt. */
class PhoneEarsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val clips = File(context.getExternalFilesDir(null), "clips").listFiles { f -> f.extension == "wav" }.orEmpty().sortedBy { it.name }

    @Test fun writesDownWhatWasSaid() {
        val files = PhoneVoice(context)
        assumeTrue(clips.isNotEmpty())
        if (!files.ready) {
            files.download()
            val end = SystemClock.uptimeMillis() + 900_000
            while (files.state().first.let { it == PhoneVoice.State.WAITING || it == PhoneVoice.State.LOADING }) {
                assertTrue("Still ${files.state()}", SystemClock.uptimeMillis() < end)
                SystemClock.sleep(1_000)
            }
            assertEquals(PhoneVoice.State.CHECKING, files.state().first)
            assertTrue("A file is not the one that was tested", files.check())
        }
        assertEquals(PhoneVoice.State.READY to 100, files.state())
        fun memory() = Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss / 1024
        val before = memory()
        val start = SystemClock.elapsedRealtime()
        PhoneEngine(files::path).use { engine ->
            Log.i("HaloVoice", "loaded in ${SystemClock.elapsedRealtime() - start} ms, memory $before MB before and ${memory()} MB after")
            for (clip in clips) {
                val sound = ByteBuffer.wrap(clip.readBytes().drop(44).toByteArray()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                var began = 0
                val sentence = engine.sentence({ part ->
                    for (i in part.indices) part[i] = if (sound.hasRemaining()) sound.get() else 0
                    true
                }, { true }, { began++ }) { assertTrue(it in 0f..1f) }
                assertNotNull(clip.name, sentence)
                assertEquals(clip.name, 1, began)
                val language = clip.name.take(2)
                val ended = SystemClock.elapsedRealtime()
                val found = engine.language(sentence!!)
                val told = SystemClock.elapsedRealtime()
                val words = engine.write(sentence, language)
                Log.i("HaloVoice", "${clip.name}: ${sentence.size * 1000 / PhoneEngine.RATE} ms of sound, language $found after ${told - ended} ms, words after ${SystemClock.elapsedRealtime() - ended} ms, memory ${memory()} MB")
                assertEquals(Names.words(File(clip.path.replace(".wav", ".txt")).readText()), Names.words(words))
                assertEquals(clip.name, language, Voices.heard(found, language, false))
            }
            // Silence ends without words, and a stop ends it at once.
            assertNull(engine.sentence({ true }, { true }, { fail("Nobody spoke") }) {})
            assertNull(engine.sentence({ true }, { false }, {}) {})
        }
    }

    /** Android has no storage any more when the third file is asked for. */
    @Test fun aRefusedDownloadFailsAndLeavesNothingBehind() {
        assumeTrue(!PhoneVoice(context).ready && clips.isEmpty())
        fun rows() = context.getSystemService(DownloadManager::class.java)!!.query(DownloadManager.Query()).use { it.count }
        val before = rows()
        var asked = 0
        val files = PhoneVoice(object : ContextWrapper(context) {
            // The first one is for removing old files.
            override fun getExternalFilesDir(type: String?) = if (++asked > 3) null else super.getExternalFilesDir(type)
        })
        files.download()
        assertEquals(4, asked)
        assertEquals(PhoneVoice.State.FAILED, files.state().first)
        assertEquals(before, rows())
        files.remove()
        assertEquals(PhoneVoice.State.MISSING, files.state().first)
    }

    @Test fun aWrongFileIsNeverUsed() {
        val files = PhoneVoice(context)
        assumeTrue(!files.ready && clips.isEmpty())
        File(context.getExternalFilesDir("voice"), PhoneVoice.PARTS[0].name).writeBytes(ByteArray(PhoneVoice.PARTS[0].size.toInt()))
        assertFalse(files.check())
        assertFalse(files.ready)
        assertFalse(File(files.path(PhoneVoice.PARTS[0].name)).exists())
        assertEquals(PhoneVoice.State.FAILED, files.state().first)
        files.remove()
        assertEquals(PhoneVoice.State.MISSING, files.state().first)
    }
}
