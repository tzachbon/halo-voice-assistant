package inc.`fun`.joyride

import android.app.KeyguardManager
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import inc.`fun`.joyride.skydive.SkydiveForeground

/**
 * Any visible app can ask Android to show the assistant. Only the user's own gesture may start sharing.
 * Android's hidden launchAssist sets the same flag, so an app that works around Android's limits can probably still start a visible session.
 */
internal fun startsSession(showFlags: Int, locked: Boolean) =
    !locked && showFlags and VoiceInteractionSession.SHOW_SOURCE_ASSIST_GESTURE != 0

/** Whether the user's gesture ends the talk that is [running] behind a locked screen. There it never starts one. */
internal fun stopsSession(showFlags: Int, locked: Boolean, running: Boolean) =
    running && locked && showFlags and VoiceInteractionSession.SHOW_SOURCE_ASSIST_GESTURE != 0

/** Lets Android offer Halo as the default digital assistant. */
class AssistantService : VoiceInteractionService()

class AssistantSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?) = object : VoiceInteractionSession(this) {
        // The app must be visible for Android to let a session use the microphone.
        override fun onShow(args: Bundle?, showFlags: Int) {
            super.onShow(args, showFlags)
            val locked = getSystemService(KeyguardManager::class.java)!!.isKeyguardLocked
            // One from a watch goes on, because the phone is only its helper.
            if (stopsSession(showFlags, locked, SkydiveForeground.active?.let { it.wrist == null } == true)) SkydiveForeground.active?.end()
            else if (startsSession(showFlags, locked)) SkydiveForeground.active?.gestureAgain()
                ?: startAssistantActivity(StartWidget.start(this@AssistantSessionService))
            hide()
        }
    }
}

/** Android requires one to grant the assistant role. Halo does its own recognition. */
class AssistantRecognition : RecognitionService() {
    override fun onStartListening(intent: Intent?, listener: Callback?) {
        listener?.error(SpeechRecognizer.ERROR_CLIENT)
    }
    override fun onCancel(listener: Callback?) {}
    override fun onStopListening(listener: Callback?) {}
}
