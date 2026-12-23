package com.glimpse.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioManager
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.glimpse.app.BuildConfig
import com.glimpse.app.R
import com.glimpse.app.api.GeminiClient
import com.glimpse.app.ui.ResultOverlayView
import com.glimpse.app.voice.VoiceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * FloatingWindowService
 *
 * State machine:  IDLE → CAPTURING → LISTENING → ANALYSING → SPEAKING → IDLE
 *
 * Tap 📷  →  capture screen  →  mic open 3s (Telugu/Hindi/Tamil/English)
 *        →  Gemini analyses  →  answer shown + read aloud in user's language
 */
class FloatingWindowService : Service() {

    companion object {
        private const val TAG            = "GlimpseService"
        private const val CHANNEL_ID     = "glimpse_channel"
        private const val NOTIF_ID       = 1001
        private const val LISTEN_SECS    = 3

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        fun buildIntent(context: Context, resultCode: Int, resultData: Intent) =
            Intent(context, FloatingWindowService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
    }

    private enum class State { IDLE, CAPTURING, LISTENING, ANALYSING, SPEAKING }
    private var state = State.IDLE

    // ── System services ───────────────────────────────────────────────────────
    private lateinit var wm:   WindowManager
    private lateinit var mpm:  MediaProjectionManager
    private lateinit var audio: AudioManager

    // ── App components ────────────────────────────────────────────────────────
    private lateinit var gemini: GeminiClient
    private lateinit var voice:  VoiceManager

    // ── Views ─────────────────────────────────────────────────────────────────
    private var fabView:     View?             = null
    private var resultView:  ResultOverlayView? = null

    // ── Capture ───────────────────────────────────────────────────────────────
    private var projection:     MediaProjection? = null
    private var virtualDisplay: VirtualDisplay?  = null
    private var imageReader:    ImageReader?      = null

    // ── Misc ──────────────────────────────────────────────────────────────────
    private val scope   = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())

    private var screenW   = 0
    private var screenH   = 0
    private var screenDpi = 0

    private var capturedBmp: Bitmap? = null
    private var lastLang = "en"

    private var touchX0 = 0f; private var touchY0 = 0f
    private var fabX0   = 0;  private var fabY0   = 0

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        wm    = getSystemService(WINDOW_SERVICE)           as WindowManager
        mpm   = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        audio = getSystemService(AUDIO_SERVICE)            as AudioManager
        gemini = GeminiClient(BuildConfig.GEMINI_API_KEY)
        voice  = VoiceManager(this)

        @Suppress("DEPRECATION")
        DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }.let {
            screenW = it.widthPixels; screenH = it.heightPixels; screenDpi = it.densityDpi
        }

        createChannel()
        startForeground(NOTIF_ID, buildNotif())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY

        val code = intent.getIntExtra(EXTRA_RESULT_CODE, -1)
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        else
            @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_RESULT_DATA)

        if (code != -1 && data != null) {
            teardown()
            projection = mpm.getMediaProjection(code, data).also { mp ->
                mp.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        Log.w(TAG, "Projection stopped")
                        projection = null
                        handler.post { showText("⚠️ Screen capture stopped. Open Glimpse and tap Launch.") }
                    }
                }, handler)
            }
        }

        addFab()
        // Retry after 1s in case WindowManager wasn't ready immediately
        handler.postDelayed({ if (fabView == null) addFab() }, 1000)
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        voice.destroy()
        removeFab()
        removeResult()
        teardown()
        scope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // ── FAB ───────────────────────────────────────────────────────────────────

    private fun addFab() {
        if (fabView != null) return

        // Overlay permission must be granted before we can addView
        if (!Settings.canDrawOverlays(this)) {
            Log.e(TAG, "No overlay permission — retrying in 1s")
            handler.postDelayed({ addFab() }, 1000)
            return
        }

        try {
            val v = LayoutInflater.from(this).inflate(R.layout.floating_button, null)
            val p = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 20
                y = screenH / 3
            }
            v.setOnTouchListener { _, e -> onTouch(e, p, v); true }
            wm.addView(v, p)
            fabView = v
            Log.d(TAG, "FAB added successfully")
        } catch (e: Exception) {
            Log.e(TAG, "addFab failed: ${e.message} — retrying")
            handler.postDelayed({ fabView = null; addFab() }, 800)
        }
    }

    private fun removeFab() {
        fabView?.let { wm.removeView(it); fabView = null }
    }

    private fun onTouch(e: MotionEvent, p: WindowManager.LayoutParams, v: View) {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                touchX0 = e.rawX; touchY0 = e.rawY; fabX0 = p.x; fabY0 = p.y
            }
            MotionEvent.ACTION_MOVE -> {
                p.x = fabX0 + (e.rawX - touchX0).toInt()
                p.y = fabY0 + (e.rawY - touchY0).toInt()
                wm.updateViewLayout(v, p)
            }
            MotionEvent.ACTION_UP -> {
                val dx = e.rawX - touchX0; val dy = e.rawY - touchY0
                if (dx * dx + dy * dy < 100) onTap()
            }
        }
    }

    // ── Step 1 — Capture ──────────────────────────────────────────────────────

    private fun onTap() {
        if (state != State.IDLE) return
        if (projection == null) {
            showText("⚠️ Capture not ready. Open Glimpse app and tap Launch.")
            return
        }
        state = State.CAPTURING
        fabView?.visibility = View.INVISIBLE
        removeResult()
        scope.launch { delay(280); doCapture() }
    }

    private fun doCapture() {
        try {
            imageReader?.close();      imageReader = null
            virtualDisplay?.release(); virtualDisplay = null

            val reader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
            imageReader = reader

            virtualDisplay = projection?.createVirtualDisplay(
                "Glimpse", screenW, screenH, screenDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface, null, null
            ) ?: run {
                fabView?.visibility = View.VISIBLE; state = State.IDLE
                showText("❌ Virtual display failed. Tap Launch in Glimpse again.")
                return
            }

            handler.postDelayed({
                val img: Image? = reader.acquireLatestImage()
                if (img != null) {
                    capturedBmp = toBitmap(img); img.close()
                    virtualDisplay?.release(); virtualDisplay = null
                    fabView?.visibility = View.VISIBLE
                    startListening()          // → Step 2
                } else {
                    fabView?.visibility = View.VISIBLE; state = State.IDLE
                    showText("⚠️ No frame captured — tap the button again.")
                }
            }, 650)
        } catch (e: Exception) {
            Log.e(TAG, "Capture error", e)
            fabView?.visibility = View.VISIBLE; state = State.IDLE
            showText("❌ Capture failed: ${e.localizedMessage}")
        }
    }

    private fun toBitmap(img: Image): Bitmap {
        val p = img.planes[0]
        val pad = p.rowStride - p.pixelStride * screenW
        val bmp = Bitmap.createBitmap(screenW + pad / p.pixelStride, screenH, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(p.buffer)
        return Bitmap.createBitmap(bmp, 0, 0, screenW, screenH)
    }

    // ── Step 2 — Voice listen ─────────────────────────────────────────────────

    private fun startListening() {
        state = State.LISTENING
        muteMedia(true)
        showText("🎤 Listening… $LISTEN_SECS\nAsk in Telugu / Hindi / Tamil / English\n(silence = auto-describe)")

        voice.startListening(LISTEN_SECS, object : VoiceManager.ListenCallback {
            override fun onListening() {
                showText("🎤 Listening… $LISTEN_SECS\nAsk in Telugu / Hindi / Tamil / English")
            }
            override fun onCountdown(s: Int) {
                showText("🎤 Listening… $s\nAsk in Telugu / Hindi / Tamil / English")
            }
            override fun onResult(text: String, langCode: String) {
                muteMedia(false); lastLang = langCode
                doAnalyse(capturedBmp!!, text, langCode)   // → Step 3
            }
            override fun onError(msg: String) {
                muteMedia(false)
                Log.w(TAG, "Voice error: $msg — using describe mode")
                doAnalyse(capturedBmp!!, "", lastLang)
            }
        })
    }

    // ── Step 3 — Gemini ───────────────────────────────────────────────────────

    private fun doAnalyse(bmp: Bitmap, question: String, lang: String) {
        state = State.ANALYSING
        showText(if (question.isNotBlank()) "🤖 Thinking… \"$question\"" else "🤖 Analysing screenshot…")

        scope.launch {
            val r = gemini.analyzeScreenshot(bmp, question, lang)
            if (r.success) {
                showText(r.response)
                doSpeak(r.response, r.detectedLanguage)   // → Step 4
            } else {
                state = State.IDLE
                showText("❌ ${r.error ?: "Gemini error"}")
            }
        }
    }

    // ── Step 4 — TTS ──────────────────────────────────────────────────────────

    private fun doSpeak(text: String, lang: String) {
        state = State.SPEAKING
        voice.speak(text, lang, object : VoiceManager.SpeakCallback {
            override fun onSpeakStart() {}
            override fun onSpeakDone() { state = State.IDLE }
        })
    }

    // ── Result overlay ────────────────────────────────────────────────────────

    private fun showText(text: String) {
        handler.post {
            if (resultView == null) {
                val ov = ResultOverlayView(this) {
                    voice.stopSpeaking(); removeResult(); state = State.IDLE
                }
                val p = WindowManager.LayoutParams(
                    (screenW * 0.92).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = 100 }
                wm.addView(ov, p); resultView = ov
            }
            resultView?.setText(text)
        }
    }

    private fun removeResult() {
        resultView?.let { wm.removeView(it); resultView = null }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun muteMedia(mute: Boolean) {
        val dir = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0)
    }

    private fun teardown() {
        virtualDisplay?.release(); virtualDisplay = null
        imageReader?.close();      imageReader = null
        projection?.stop();        projection = null
    }

    // ── Notification ──────────────────────────────────────────────────────────

    private fun createChannel() {
        val ch = NotificationChannel(CHANNEL_ID, "Glimpse Service",
            NotificationManager.IMPORTANCE_LOW).apply {
            description = "Keeps the floating capture button running"
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun buildNotif(): Notification {
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, FloatingWindowService::class.java).apply { action = "STOP" },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Glimpse is running")
            .setContentText("Tap 📷 → capture → speak → AI answers in your language")
            .setSmallIcon(R.drawable.ic_camera)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(R.drawable.ic_close, "Stop", stop)
            .build()
    }
}
