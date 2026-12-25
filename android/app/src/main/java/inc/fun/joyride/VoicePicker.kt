package inc.`fun`.joyride

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.widget.*
import inc.`fun`.joyride.art.dp
import inc.`fun`.joyride.skydive.Look
import inc.`fun`.joyride.skydive.Phrases
import inc.`fun`.joyride.skydive.Provider
import inc.`fun`.joyride.skydive.SkydiveForeground
import inc.`fun`.joyride.skydive.VoiceOption
import inc.`fun`.joyride.skydive.VoiceSettings
import inc.`fun`.joyride.skydive.Voices
import inc.`fun`.joyride.skydive.online
import java.util.Locale

/** Lets the user hear the installed voices and choose one for each language. */
internal class VoicePicker private constructor(private val activity: Activity) {
    companion object {
        /** Dismiss the dialog when the activity is destroyed, which also closes the speech engine. */
        fun show(activity: Activity): AlertDialog = VoicePicker(activity).dialog
    }

    private val main = Handler(Looper.getMainLooper())
    private val settings = VoiceSettings(activity)
    // An online voice is never used then, so it is not offered.
    private val offline = Look(activity).voice == Provider.PHONE
    private val chosen = mutableMapOf<String, String?>()
    private var voices = emptyMap<VoiceOption, Voice>()
    private var closed = false
    private val builder = AlertDialog.Builder(activity)
    private val context: Context = builder.context
    private val list = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(20), context.dp(8), context.dp(20), 0)
        addView(text(context.getString(R.string.voice_loading)))
    }
    private val engine: TextToSpeech = TextToSpeech(activity.applicationContext) { status ->
        main.post { if (!closed) fill(status == TextToSpeech.SUCCESS) }
    }
    private val dialog: AlertDialog = builder.setTitle(R.string.voice)
        .setView(ScrollView(context).apply { addView(list) })
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(R.string.save) { _, _ ->
            chosen.forEach { (language, voice) -> settings.save(language, voice) }
            MainActivity.update()
        }
        .setOnDismissListener {
            closed = true
            engine.shutdown()
        }.show()

    private fun text(value: String) = TextView(context).apply {
        text = value
        textSize = 16f
        setPadding(0, context.dp(8), 0, context.dp(8))
    }

    private fun fill(ok: Boolean) {
        list.removeAllViews()
        if (!ok) {
            list.addView(text(context.getString(R.string.voice_no_engine)))
            return
        }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onDone(id: String) {}
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) { main.post { if (!closed) sampleFailed() } }
        })
        voices = Voices.of(engine)
        for (language in listOf(settings.phoneLanguage, settings.language, "en").distinct()) section(language)
    }

    private fun section(language: String) {
        val name = Locale.forLanguageTag(language).getDisplayLanguage(Locale.ENGLISH)
        list.addView(text(name).apply {
            textSize = 18f
            isAccessibilityHeading = true
        })
        val options = Voices.ranked(voices.keys.filter { !offline || !it.online }, language, settings.regions(language))
        if (options.isEmpty()) {
            list.addView(text(context.getString(R.string.voice_none, name)))
            list.addView(Button(context).apply {
                setText(R.string.voice_install)
                setOnClickListener { install() }
            })
            return
        }
        val group = RadioGroup(context)
        list.addView(group)
        fun choice(label: String, saved: String?, option: () -> VoiceOption?) = RadioButton(context).apply {
            text = label
            minHeight = context.dp(48)
            setOnClickListener {
                chosen[language] = saved
                play(option())
            }
        }.also(group::addView)
        val automatic = choice(context.getString(R.string.voice_automatic), null) {
            Voices.usable(voices.keys, language, settings.regions(language), null, !offline && activity.online()).firstOrNull()
        }
        val buttons = options.mapIndexed { index, option -> choice(label(index + 1, option), option.name) { option } }
        val current = options.indexOfFirst { it.name == settings.voice(language) }
        group.check((buttons.getOrNull(current) ?: automatic).id)
    }

    private fun label(number: Int, option: VoiceOption) = listOfNotNull(
        context.getString(R.string.voice_number, number),
        Locale.Builder().setRegion(option.region.takeIf { it.length == 2 }).build().getDisplayCountry(Locale.ENGLISH)
            .ifEmpty { null },
        context.getString(when {
            option.quality >= Voice.QUALITY_VERY_HIGH -> R.string.voice_best
            option.quality >= Voice.QUALITY_HIGH -> R.string.voice_high
            option.quality >= Voice.QUALITY_NORMAL -> R.string.voice_normal
            else -> R.string.voice_basic
        }),
        if (option.online) context.getString(R.string.voice_online) else null
    ).joinToString(", ")

    private fun play(option: VoiceOption?) {
        // Halo would hear the sample as if the user said it.
        if (SkydiveForeground.active != null) return Toast.makeText(activity, R.string.voice_sample_live, Toast.LENGTH_LONG).show()
        if (option == null || (option.online && !activity.online())) {
            engine.stop()
            return Toast.makeText(activity, R.string.voice_offline, Toast.LENGTH_LONG).show()
        }
        // Other languages have no translated sample, so the voice says the name of its language.
        val sample = if (option.language == "en" || option.language == "he") Phrases.sample.words(option.language).text
            else Locale.forLanguageTag(option.language).let { it.getDisplayLanguage(it) }
        engine.setSpeechRate(Look(activity).rate)
        if (engine.setVoice(voices.getValue(option)) != TextToSpeech.SUCCESS ||
            engine.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "sample") != TextToSpeech.SUCCESS) sampleFailed()
    }

    private fun sampleFailed() = Toast.makeText(activity, R.string.voice_failed, Toast.LENGTH_LONG).show()

    private fun install() {
        val intent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
        val opened = listOf(Intent(intent).setPackage(engine.defaultEngine), intent).any {
            try {
                activity.startActivity(it)
                true
            } catch (_: RuntimeException) {
                false
            }
        }
        if (opened) dialog.dismiss()
        else Toast.makeText(activity, R.string.voice_install_failed, Toast.LENGTH_LONG).show()
    }
}
