package inc.`fun`.joyride.skydive

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** Grains that fall behind the pointer as it moves, and scatter when it taps. All lengths are in pixels. */
internal class HaloTrail(private val unit: Float, private val random: Random = Random.Default) {
    companion object { const val MOST = 260 }

    class Grain {
        var x = 0f; var y = 0f; var vx = 0f; var vy = 0f
        var age = 0f; var life = 0f; var size = 0f; var turn = 0f
    }

    val all = Array(MOST) { Grain() }
    var count = 0
        private set
    private var lastX = Float.NaN
    private var lastY = Float.NaN

    fun clear() {
        count = 0
        lastX = Float.NaN
    }

    /** Moves everything by [dt] seconds. The pointer is now at [x], [y]. Grains start [spread] away from it. */
    fun step(dt: Float, x: Float, y: Float, spread: Float) {
        var i = 0
        while (i < count) {
            val grain = all[i]
            grain.age += dt
            if (grain.age >= grain.life) {
                // Reuse the finished one later.
                all[i] = all[--count]
                all[count] = grain
                continue
            }
            val slow = 1f - grain.age / grain.life
            grain.x += grain.vx * dt * slow
            grain.y += grain.vy * dt * slow
            i++
        }
        if (!lastX.isNaN()) {
            val dx = x - lastX
            val dy = y - lastY
            repeat((hypot(dx, dy) / unit * .8f).toInt().coerceAtMost(16)) {
                val back = random.nextFloat()
                add(x - dx * back, y - dy * back, spread, 7f * unit, .3f + .55f * random.nextFloat())
            }
        }
        lastX = x
        lastY = y
    }

    fun burst(x: Float, y: Float, spread: Float) = repeat(90) {
        add(x, y, spread, (35f + 82f * random.nextFloat()) * unit, .3f + .45f * random.nextFloat())
    }

    private fun add(x: Float, y: Float, spread: Float, speed: Float, life: Float) {
        if (count == MOST) return
        val angle = random.nextFloat() * 2 * PI.toFloat()
        all[count++].let {
            it.x = x + cos(angle) * spread
            it.y = y + sin(angle) * spread
            it.vx = cos(angle) * speed
            it.vy = sin(angle) * speed
            it.age = 0f
            it.life = life
            it.size = (.6f + .8f * random.nextFloat()) * unit
            it.turn = angle / (2 * PI.toFloat())
        }
    }

    inline fun each(draw: (x: Float, y: Float, radius: Float, alpha: Float, turn: Float) -> Unit) {
        for (i in 0 until count) all[i].let { draw(it.x, it.y, it.size, 1f - it.age / it.life, it.turn) }
    }
}
