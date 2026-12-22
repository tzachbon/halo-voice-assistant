package inc.`fun`.joyride.skydive

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.*
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import org.webrtc.CapturerObserver
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer

/** Otherwise a session needs Android's screen sharing prompt. */
internal fun canCapture(capabilities: Int, broken: Boolean) =
    !broken && capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT != 0

/** A screenshot can take long enough for the window under it to change or rotate. */
internal fun currentPicture(before: Long, after: Long, width: Int, height: Int, outWidth: Int, outHeight: Int) =
    before >= 0 && before == after && (width > height) == (outWidth > outHeight)

/** Sends accessibility screenshots, which need no prompt, at the fastest rate Android allows. */
internal class ScreenshotCapturer(private val ax: AccessibilityService, private val epoch: () -> Long,
    private val failed: () -> Unit) : VideoCapturer {
    private companion object {
        // AccessibilityService rejects requests less than 333 ms apart.
        const val INTERVAL_MS = 340L
        const val MAX_FAILURES = 10
    }

    private val thread = HandlerThread("Joyride-screenshots").apply { start() }
    private val handler = Handler(thread.looper)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private lateinit var texture: SurfaceTextureHelper
    private lateinit var observer: CapturerObserver
    private var surface: Surface? = null
    private var failures = 0
    @Volatile private var running = false
    @Volatile private var size = 0 to 0

    override fun initialize(helper: SurfaceTextureHelper, context: Context, sink: CapturerObserver) {
        texture = helper
        observer = sink
    }

    override fun startCapture(width: Int, height: Int, fps: Int) {
        changeCaptureFormat(width, height, fps)
        surface = Surface(texture.surfaceTexture)
        texture.startListening(observer::onFrameCaptured)
        observer.onCapturerStarted(true)
        running = true
        handler.post(::shoot)
    }

    private fun shoot() {
        if (!running) return
        val before = epoch()
        val next = SystemClock.uptimeMillis() + INTERVAL_MS
        val callback = object : TakeScreenshotCallback {
            override fun onSuccess(shot: ScreenshotResult) {
                val drawn = runCatching { shot.hardwareBuffer.use { buffer ->
                    if (running && currentPicture(before, epoch(), buffer.width, buffer.height, size.first, size.second))
                        draw(checkNotNull(Bitmap.wrapHardwareBuffer(buffer, shot.colorSpace)))
                } }
                settle(drawn.isSuccess, next)
            }
            // Only the pace was wrong. This is not a broken device.
            override fun onFailure(code: Int) = settle(code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT, next)
        }
        try { ax.takeScreenshot(Display.DEFAULT_DISPLAY, handler::post, callback) }
        catch (_: RuntimeException) { settle(false, next) }
    }

    private fun draw(picture: Bitmap) {
        val target = surface ?: return
        val canvas = target.lockHardwareCanvas()
        try { canvas.drawBitmap(picture, null, Rect(0, 0, size.first, size.second), paint) }
        finally {
            target.unlockCanvasAndPost(canvas)
            picture.recycle()
        }
    }

    private fun settle(ok: Boolean, next: Long) {
        failures = if (ok) 0 else failures + 1
        if (!running) return
        if (failures < MAX_FAILURES) handler.postAtTime(::shoot, next)
        else {
            running = false
            failed()
        }
    }

    override fun changeCaptureFormat(width: Int, height: Int, fps: Int) {
        texture.setTextureSize(width, height)
        size = width to height
    }

    override fun stopCapture() {
        running = false
        // Wait for a picture that is being drawn before its surface goes away.
        thread.quitSafely()
        thread.join()
        texture.stopListening()
        surface?.release()
        surface = null
        observer.onCapturerStopped()
    }

    override fun dispose() { thread.quitSafely() }
    override fun isScreencast() = true
}
