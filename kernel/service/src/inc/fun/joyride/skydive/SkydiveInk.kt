package inc.`fun`.joyride.skydive

import android.content.Context
import android.graphics.*
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.sin

/** A circle around a box in a picture of this size. */
internal fun ring(x1: Int, y1: Int, x2: Int, y2: Int, width: Int, height: Int) = JSONObject().put("size", 5).put("xy", JSONArray().apply {
    for (i in 0..36) (i * Math.PI / 18).let {
        put(((x1 + x2) / 2 + (x2 - x1) * .6 * cos(it)).toInt().coerceIn(0, width - 1))
        put(((y1 + y2) / 2 + (y2 - y1) * .6 * sin(it)).toInt().coerceIn(0, height - 1))
    }
})

/** The circles that Halo draws, for one focused window. No bitmap of the underlying app is kept. */
internal class SkydiveInk(context: Context) : View(context) {
    private val marks = mutableListOf<Path>()
    private val d = resources.displayMetrics.density
    private val safeTop = 44 * d
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
        color = RED
    }
    private val rim = Paint(pen).apply { color = 0xcaffffff.toInt() }

    internal val marked get() = marks.isNotEmpty()

    fun clear() {
        if (!marked) return
        marks.clear()
        invalidate()
    }

    fun add(params: JSONObject, pictureWidth: Int, pictureHeight: Int): Boolean {
        if (width <= 0 || height <= safeTop || pictureWidth <= 0 || pictureHeight <= 0) return false
        val points = params.getJSONArray("xy")
        if (points.length() !in 4..8192 || points.length() % 2 != 0) return false
        val pixels = FloatArray(points.length()) { index ->
            val horizontal = index % 2 == 0
            val bound = if (horizontal) pictureWidth else pictureHeight
            val position = points.getInt(index)
            if (position !in 0 until bound) return false
            position.toFloat() / bound * (if (horizontal) width else height)
        }
        val size = params.getInt("size").coerceIn(1, 64) * width.toFloat() / pictureWidth
        if ((1 until pixels.size step 2).all { pixels[it] + size / 2 <= safeTop }) return false
        pen.strokeWidth = size
        rim.strokeWidth = size + 1.5f * d
        marks.add(Path().apply {
            moveTo(pixels[0], pixels[1])
            for (i in 2 until pixels.size step 2) lineTo(pixels[i], pixels[i + 1])
        })
        invalidate()
        return true
    }

    override fun onDetachedFromWindow() {
        clear()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.clipRect(0f, safeTop, width.toFloat(), height.toFloat())
        for (mark in marks) {
            canvas.drawPath(mark, rim)
            canvas.drawPath(mark, pen)
        }
    }

    companion object { internal const val RED = 0xffff383c.toInt() }
}
