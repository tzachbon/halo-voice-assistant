package inc.`fun`.joyride.skydive

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import android.view.View
import inc.`fun`.joyride.R

/** [x] and [y] are the point that taps, inside the 44 dp picture. */
internal enum class Pointer(val art: Int, val x: Float, val y: Float, val upright: Boolean = false) {
    HALO(R.drawable.pointer_halo, 22f, 22f),
    // It has a face, so it never turns upside down.
    BUDDY(R.drawable.pointer_buddy, 4f, 4f, upright = true),
    COMET(R.drawable.pointer_comet, 13f, 13f),
    SPARK(R.drawable.pointer_spark, 21f, 23f),
    PLANE(R.drawable.pointer_plane, 4f, 4f),
    GLOVE(R.drawable.pointer_glove, 16f, 4f),
    ARROW(R.drawable.cursor, 4f, 4f),
}

internal enum class Glow(val strength: Float) { CALM(.6f), NORMAL(1f), VIVID(1.5f) }

internal enum class Speed(val rate: Float) { SLOW(.8f), NORMAL(1f), FAST(1.3f) }

internal val Enum<*>.label get() = name.lowercase().replaceFirstChar(Char::uppercase)

/** How Halo looks and sounds. Every change applies at once, also during a session. */
internal class Look(private val context: Context) {
    private val store = context.getSharedPreferences("look", Context.MODE_PRIVATE)

    var pointer: Pointer
        get() = pick<Pointer>(store.getString("pointer", null)) ?: Pointer.HALO
        set(value) = store.edit().putString("pointer", value.name).apply()
    var glow: Glow
        get() = pick<Glow>(store.getString("glow", null)) ?: Glow.NORMAL
        set(value) = store.edit().putString("glow", value.name).apply()
    var speed: Speed
        get() = pick<Speed>(store.getString("speed", null)) ?: Speed.NORMAL
        set(value) = store.edit().putString("speed", value.name).apply()

    /** Relative to the speech rate chosen in Android's own settings. */
    val rate get() = speed.rate * Settings.Secure.getInt(context.contentResolver, Settings.Secure.TTS_DEFAULT_RATE, 100) / 100f

    /** The new value, or null when there is no such setting or value. */
    fun set(setting: String, value: String): String? = when (setting) {
        "pointer" -> pick<Pointer>(value)?.also { pointer = it }
        "glow" -> pick<Glow>(value)?.also { glow = it }
        "speed" -> pick<Speed>(value)?.also { speed = it }
        else -> null
    }?.label

    /** Runs [changed] when [view] appears and after each change while it is on screen. */
    fun watch(view: View, changed: () -> Unit) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> changed() }
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                store.registerOnSharedPreferenceChangeListener(listener)
                changed()
            }
            override fun onViewDetachedFromWindow(view: View) = store.unregisterOnSharedPreferenceChangeListener(listener)
        })
    }

    companion object {
        inline fun <reified E : Enum<E>> pick(value: String?): E? =
            enumValues<E>().firstOrNull { it.name.equals(value?.trim(), ignoreCase = true) }
    }
}
