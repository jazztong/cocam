package io.github.jazztong.cocam

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

class Voice(context: Context) {
    private var ready = false
    private val speech: TextToSpeech = TextToSpeech(context) { status -> ready = status == TextToSpeech.SUCCESS }

    fun say(text: String) {
        if (!ready) return
        // The app's wording is English whatever language the phone is set to.
        speech.language = Locale.ENGLISH
        speech.speak(text, TextToSpeech.QUEUE_FLUSH, null, "coach")
    }

    fun hush() {
        if (ready) speech.stop()
    }

    fun close() = speech.shutdown()
}
