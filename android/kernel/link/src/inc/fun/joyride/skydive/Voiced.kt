package inc.`fun`.joyride.skydive

import org.webrtc.audio.JavaAudioDeviceModule

/**
 * Whether the microphone hears a voice, from how loud it is. The watch tells the phone at once, because the service reports seconds later
 * that the user talks, and what they say can be a no.
 */
internal class Voiced {
    companion object {
        const val LOUD = .12
        const val PAUSE_MS = 600L
    }
    private var last = 0L
    private var on = false
    private var meter: VoiceSpectrum? = null

    /** The same for what the microphone recorded. While the user can't be [heard], it is silence. */
    fun hears(samples: JavaAudioDeviceModule.AudioSamples, heard: Boolean, now: Long): Boolean? {
        if (samples.channelCount != 1) return null
        val current = meter?.takeIf { it.rate == samples.sampleRate } ?: VoiceSpectrum(samples.sampleRate).also { meter = it }
        val bands = current.add(samples.data) ?: return null
        return hears(if (heard) bands.average() else 0.0, now)
    }

    /** True when a voice begins, false when it ended, and null when nothing changed. */
    fun hears(loudness: Double, now: Long): Boolean? {
        if (loudness > LOUD) {
            last = now
            return if (on) null else true.also { on = true }
        }
        return if (on && now - last > PAUSE_MS) false.also { on = false } else null
    }
}
