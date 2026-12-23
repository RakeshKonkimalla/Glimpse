package com.glimpse.app.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/**
 * VoiceManager
 *
 * Handles multilingual speech recognition (Telugu / Hindi / Tamil / English)
 * with a countdown display, and text-to-speech output in the detected language.
 */
class VoiceManager(private val context: Context) {

    companion object {
        private const val TAG = "VoiceManager"
    }

    // ── Callback interfaces ───────────────────────────────────────────────────

    interface ListenCallback {
        fun onListening()
        fun onCountdown(secondsLeft: Int)
        fun onResult(text: String, langCode: String)
        fun onError(message: String)
    }

    interface SpeakCallback {
        fun onSpeakStart()
        fun onSpeakDone()
    }

    // ── Fields ────────────────────────────────────────────────────────────────

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var preferredLocale: Locale = Locale.ENGLISH
    private val handler = Handler(Looper.getMainLooper())
    private var countdownRunnable: Runnable? = null

    init {
        tts = TextToSpeech(context) { status ->
            ttsReady = (status == TextToSpeech.SUCCESS)
            if (!ttsReady) Log.e(TAG, "TTS init failed: $status")
        }
    }

    // ── Listen ────────────────────────────────────────────────────────────────

    fun startListening(seconds: Int = 3, cb: ListenCallback) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            cb.onError("Speech recognition not available.")
            return
        }

        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(context)

        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) {
                cb.onListening()
                startCountdown(seconds, cb)
            }
            override fun onResults(results: Bundle?) {
                cancelCountdown()
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (matches.isNullOrEmpty()) {
                    cb.onResult("", preferredLocale.language)
                    return
                }
                val text = matches[0]
                val lang = extractLang(results)
                preferredLocale = localeFor(lang)
                Log.d(TAG, "Result: \"$text\" [$lang]")
                cb.onResult(text, lang)
            }
            override fun onError(error: Int) {
                cancelCountdown()
                // Treat silence/timeout as empty result (triggers describe mode)
                if (error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                    cb.onResult("", preferredLocale.language)
                } else {
                    cb.onError(errorMsg(error))
                }
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() { cancelCountdown() }
            override fun onPartialResults(p: Bundle?) {}
            override fun onEvent(t: Int, p: Bundle?) {}
        })

        recognizer?.startListening(buildIntent(preferredLocale))
    }

    fun stopListening() {
        cancelCountdown()
        recognizer?.stopListening()
    }

    // ── Speak ─────────────────────────────────────────────────────────────────

    fun speak(text: String, langCode: String, cb: SpeakCallback? = null) {
        if (!ttsReady || tts == null) { cb?.onSpeakDone(); return }

        val locale = localeFor(langCode)
        val res = tts?.setLanguage(locale)
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.w(TAG, "TTS lang $locale not supported, using English")
            tts?.setLanguage(Locale.ENGLISH)
        }

        val uid = "glimpse_${System.currentTimeMillis()}"
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = handler.post { cb?.onSpeakStart() }.let {}
            override fun onDone(id: String?)  = handler.post { cb?.onSpeakDone()  }.let {}
            @Deprecated("Deprecated in API 21")
            override fun onError(id: String?) = handler.post { cb?.onSpeakDone()  }.let {}
        })
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, uid)
    }

    fun stopSpeaking() { tts?.stop() }
    fun isSpeaking() = tts?.isSpeaking == true

    fun destroy() {
        cancelCountdown()
        recognizer?.destroy(); recognizer = null
        tts?.stop(); tts?.shutdown(); tts = null
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun buildIntent(locale: Locale) =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, locale.toLanguageTag())
            putExtra("android.speech.extra.EXTRA_ADDITIONAL_LANGUAGES",
                arrayOf("te-IN", "hi-IN", "ta-IN", "en-US"))
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 300L)
        }

    private fun extractLang(results: Bundle?): String {
        val raw = results?.getString("android.speech.extra.LANGUAGE") ?: ""
        return if (raw.isNotBlank()) raw.take(2).lowercase()
        else preferredLocale.language
    }

    private fun localeFor(code: String) = when (code.take(2).lowercase()) {
        "te" -> Locale("te", "IN")
        "hi" -> Locale("hi", "IN")
        "ta" -> Locale("ta", "IN")
        "kn" -> Locale("kn", "IN")
        "ml" -> Locale("ml", "IN")
        else -> Locale.ENGLISH
    }

    private fun startCountdown(secs: Int, cb: ListenCallback) {
        var left = secs
        val tick = object : Runnable {
            override fun run() {
                if (left > 0) { cb.onCountdown(left--); handler.postDelayed(this, 1000) }
            }
        }
        countdownRunnable = tick
        handler.post(tick)
    }

    private fun cancelCountdown() {
        countdownRunnable?.let { handler.removeCallbacks(it) }
        countdownRunnable = null
    }

    private fun errorMsg(code: Int) = when (code) {
        SpeechRecognizer.ERROR_AUDIO               -> "Microphone error."
        SpeechRecognizer.ERROR_NETWORK             -> "Network error during recognition."
        SpeechRecognizer.ERROR_NOT_ENOUGH_PERMISSIONS -> "Microphone permission denied."
        else -> "Speech error (code $code)."
    }
}
