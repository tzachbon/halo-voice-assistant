package inc.`fun`.joyride

import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import inc.`fun`.joyride.skydive.SkydiveForeground

/** Lets Android offer Joyride as the default digital assistant. */
class AssistantService : VoiceInteractionService()

class AssistantSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?) = object : VoiceInteractionSession(this) {
        // The app must be visible for Android to let a session use the microphone.
        override fun onShow(args: Bundle?, showFlags: Int) {
            super.onShow(args, showFlags)
            if (SkydiveForeground.active == null) startAssistantActivity(StartWidget.start(this@AssistantSessionService))
            hide()
        }
    }
}

/** Android requires one to grant the assistant role. Skydive does its own recognition. */
class AssistantRecognition : RecognitionService() {
    override fun onStartListening(intent: Intent?, listener: Callback?) {
        listener?.error(SpeechRecognizer.ERROR_CLIENT)
    }
    override fun onCancel(listener: Callback?) {}
    override fun onStopListening(listener: Callback?) {}
}
