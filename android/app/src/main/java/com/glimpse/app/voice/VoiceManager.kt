package com.glimpse.app.voice

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.UUID

/** One active read-aloud. Stale callbacks must not close a newer overlay. */
class VoiceManager(context: Context) {
    interface SpeakCallback {
        fun onSpeakStart() {}
        fun onSpeakDone()
        fun onSpeakError(message: String)
    }
    private val main = Handler(Looper.getMainLooper())
    private var initStatus: Int? = null
    private var active: String? = null
    private var pending: (() -> Unit)? = null
    private val engine = TextToSpeech(context.applicationContext) { status -> main.post {
        initStatus = status
        val task = pending
        pending = null
        task?.invoke()
    } }

    fun speak(text: String, langCode: String, cb: SpeakCallback) {
        stopSpeaking()
        val id = UUID.randomUUID().toString()
        active = id
        val locale = if (langCode.equals("te", ignoreCase = true))
            Locale.forLanguageTag("te-IN") else Locale.forLanguageTag(langCode)
        val unavailable = "No ${locale.displayLanguage} voice is available. In Android Settings, search for Text-to-speech, then install voice data for ${locale.displayLanguage}."
        fun finish(error: String? = null) {
            if (active != id) return
            active = null
            main.removeCallbacksAndMessages(id)
            if (error == null) { Log.i("VoiceManager", "Playback completed: ${locale.toLanguageTag()}"); cb.onSpeakDone() }
            else { Log.w("VoiceManager", "Playback failed: ${locale.toLanguageTag()} ($error)"); cb.onSpeakError(error) }
        }
        fun play() {
            if (active != id) return
            if (initStatus != TextToSpeech.SUCCESS) { finish("Android speech engine did not start. Check Text-to-speech settings."); return }
            engine.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            if (engine.setLanguage(locale) < 0) { finish(unavailable); return }
            val installed = engine.voices.orEmpty().filter { it.locale.language == locale.language && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
            installed.sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.locale.country != locale.country })).firstOrNull()?.let { engine.voice = it }
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) { if (utteranceId == id) main.post { if (active == id) cb.onSpeakStart() } }
                override fun onDone(utteranceId: String?) { if (utteranceId == id) main.post { finish() } }
                @Deprecated("Android callback") override fun onError(utteranceId: String?) = onError(utteranceId, TextToSpeech.ERROR)
                override fun onError(utteranceId: String?, errorCode: Int) { if (utteranceId == id) main.post {
                    finish(if (errorCode == TextToSpeech.ERROR_NOT_INSTALLED_YET) unavailable else "Android could not play the ${locale.displayLanguage} voice (error $errorCode). Check your speech engine and voice data.")
                } }
            })
            if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id) == TextToSpeech.ERROR) finish("Android rejected the read-aloud request.")
        }
        if (initStatus != null) play() else {
            pending = { play() }
            main.postAtTime({ if (active == id && initStatus == null) { pending = null; finish("Speech engine timed out. Try again or check Text-to-speech settings.") } }, id, android.os.SystemClock.uptimeMillis()+10000)
        }
    }
    fun stopSpeaking() { active?.let { main.removeCallbacksAndMessages(it) }; active = null; pending = null; engine.stop() }
    fun destroy() { stopSpeaking(); engine.shutdown() }
}
