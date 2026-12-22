package inc.`fun`.joyride.skydive

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import inc.`fun`.joyride.MainActivity
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AuraTest {
    private fun ActivityScenario<MainActivity>.picture(): Bitmap {
        lateinit var image: Bitmap
        val copied = CountDownLatch(1)
        onActivity {
            val view = it.window.decorView
            image = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            PixelCopy.request(it.window, Rect(0, 0, view.width, view.height), image, { result ->
                if (result == PixelCopy.SUCCESS) copied.countDown()
            }, Handler(Looper.getMainLooper()))
        }
        assertTrue(copied.await(10, TimeUnit.SECONDS))
        return image
    }

    @Test fun theGlowHugsTheEdgeAndTurnsGreyWhenMuted() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var aura: AuraView
            scenario.onActivity { activity ->
                aura = AuraView(activity).apply { state = Aura.WORKING }
                activity.addContentView(FrameLayout(activity).apply {
                    setBackgroundColor(Color.BLACK)
                    addView(aura)
                }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
            fun saturation(image: Bitmap) = (1..9).maxOf {
                // The edge is made of dots, so look at a small patch instead of one pixel.
                (0..24).maxOf { x -> (0..12).maxOf { y ->
                    val hsv = FloatArray(3).also { out -> Color.colorToHSV(image.getPixel(x, image.height * it / 10 + y), out) }
                    hsv[1] * hsv[2]
                } }
            }
            Thread.sleep(3_000)
            val working = scenario.picture()
            assertEquals(Color.BLACK, working.getPixel(working.width / 2, working.height / 2))
            assertTrue(saturation(working) > .3f)
            scenario.onActivity { aura.state = Aura.MUTED }
            Thread.sleep(3_000)
            assertTrue(saturation(scenario.picture()) < .1f)
        }
    }
}
