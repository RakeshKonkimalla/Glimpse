package com.glimpse.app.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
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
import androidx.core.app.ServiceCompat
import com.glimpse.app.BuildConfig
import com.glimpse.app.R
import com.glimpse.app.api.GeminiClient
import com.glimpse.app.capture.ScreenCaptureCallback
import com.glimpse.app.ui.ResultOverlayView
import com.glimpse.app.voice.VoiceManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * FloatingWindowService
 *
 * Foreground Service (mediaProjection type for Android 14/15) that manages:
 *   1. Draggable floating capture button via WindowManager (TYPE_APPLICATION_OVERLAY)
 *   2. Screen capture via MediaProjection + ImageReader -> Bitmap
 *   3. Pluggable [ScreenCaptureCallback] (default wired to Voice -> Gemini -> TTS)
 *
 * State machine: IDLE -> CAPTURING -> LISTENING -> ANALYSING -> SPEAKING -> IDLE
 */
class FloatingWindowService : Service() {

    companion object {
        private const val TAG = "GlimpseService"
        private const val CHANNEL_ID = "glimpse_channel"
        private const val NOTIF_ID = 1001
        private const val ACTION_STOP = "com.glimpse.app.ACTION_STOP"

        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        /**
         * Optional external callback for plugging in custom AI upload handlers.
         * If null, the built-in Voice -> Gemini -> TTS pipeline runs automatically.
         */
        var customCaptureCallback: ScreenCaptureCallback? = null

        fun buildIntent(context: Context, resultCode: Int, resultData: Intent) =
            Intent(context, FloatingWindowService::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
            }
    }

    private enum class State { IDLE, CAPTURING, LISTENING, ANALYSING, SPEAKING }
    private var state = State.IDLE

    private lateinit var wm: WindowManager
    private val overlayContext by lazy { android.view.ContextThemeWrapper(this, R.style.Theme_Glimpse) }
    private lateinit var mpm: MediaProjectionManager
    private lateinit var gemini: GeminiClient
    private lateinit var voice: VoiceManager

    private var fabView: View? = null
    private var resultView: ResultOverlayView? = null

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val handler = Handler(Looper.getMainLooper())

    private var screenW = 0
    private var screenH = 0
    private var screenDpi = 0

    private var capturedBmp: Bitmap? = null
    private var questionJob: kotlinx.coroutines.Job? = null

    private var touchX0 = 0f
    private var touchY0 = 0f
    private var fabX0 = 0
    private var fabY0 = 0

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        voice = VoiceManager(this)

        resolveDisplayMetrics()
        createChannel()

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                (if (Build.VERSION.SDK_INT >= 30 && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotif(), fgsType)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) { stopSelf(); return START_NOT_STICKY }

        if (intent.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (code != Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        val key = com.glimpse.app.api.CaptureSession.takeKey()
        if (!BuildConfig.MOCK_ANALYSIS && key.isNullOrBlank()) { stopSelf(); return START_NOT_STICKY }
        gemini = GeminiClient(key.orEmpty())
        teardown()
        val session = try {
            mpm.getMediaProjection(code, data)
        } catch (_: SecurityException) {
            null // Consent was revoked or the grant was already consumed.
        }
        if (session == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        projection = session
        session.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (projection === session) stopSelf()
            }
        }, handler)
        addFab()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        voice.destroy()
        removeFab()
        removeResult()
        teardown()
        capturedBmp?.recycle()
        capturedBmp = null
        scope.cancel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun resolveDisplayMetrics() {
        screenDpi = resources.displayMetrics.densityDpi
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            screenW = bounds.width()
            screenH = bounds.height()
        } else {
            @Suppress("DEPRECATION")
            DisplayMetrics().also { wm.defaultDisplay.getRealMetrics(it) }.let {
                screenW = it.widthPixels
                screenH = it.heightPixels
                screenDpi = it.densityDpi
            }
        }
    }

    // ── Floating Capture Button ───────────────────────────────────────────────

    private fun addFab() {
        if (fabView != null) return

        if (!Settings.canDrawOverlays(this)) {
            Log.e(TAG, "SYSTEM_ALERT_WINDOW not granted — retrying in 1s")
            handler.postDelayed({ addFab() }, 1000)
            return
        }

        try {
            val v = LayoutInflater.from(overlayContext).inflate(R.layout.floating_button, null)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 24
                y = screenH / 3
            }
            v.setOnTouchListener { _, e -> onTouch(e, params, v); true }
            wm.addView(v, params)
            fabView = v
        } catch (e: Exception) {
            Log.e(TAG, "Could not create capture overlay", e)
            handler.postDelayed({ fabView = null; addFab() }, 800)
        }
    }

    private fun removeFab() {
        fabView?.let {
            runCatching { wm.removeView(it) }
            fabView = null
        }
    }

    private fun onTouch(e: MotionEvent, p: WindowManager.LayoutParams, v: View) {
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                touchX0 = e.rawX
                touchY0 = e.rawY
                fabX0 = p.x
                fabY0 = p.y
            }
            MotionEvent.ACTION_MOVE -> {
                p.x = fabX0 + (e.rawX - touchX0).toInt()
                p.y = fabY0 + (e.rawY - touchY0).toInt()
                wm.updateViewLayout(v, p)
            }
            MotionEvent.ACTION_UP -> {
                val dx = e.rawX - touchX0
                val dy = e.rawY - touchY0
                if (dx * dx + dy * dy < 100) onTap()
            }
        }
    }

    // ── Step 1: Capture Screenshot ────────────────────────────────────────────

    private fun onTap() {
        if (state != State.IDLE) return
        if (projection == null) {
            showText("⚠️ Capture not ready. Open Glimpse app and tap Launch.")
            return
        }
        state = State.CAPTURING
        fabView?.visibility = View.INVISIBLE
        removeResult()
        scope.launch {
            delay(250)
            doCapture()
        }
    }

    private fun doCapture() {
        try {
            val session = checkNotNull(projection) { "Open Glimpse and grant screen capture again." }

            val captured = AtomicBoolean(false)
            val reader = ImageReader.newInstance(screenW, screenH, PixelFormat.RGBA_8888, 2)
            imageReader = reader

            reader.setOnImageAvailableListener({ r ->
                if (!captured.compareAndSet(false, true)) return@setOnImageAvailableListener
                val img: Image? = r.acquireLatestImage()
                if (img != null) {
                    val bmp = toBitmap(img)
                    img.close()
                    cleanupCaptureSurface()
                    onBitmapReady(bmp)
                } else {
                    cleanupCaptureSurface()
                    fabView?.visibility = View.VISIBLE
                    state = State.IDLE
                    showText("⚠️ No frame captured — tap the button again.")
                }
            }, handler)

            // Android 14+ permits one virtual display per consent grant. Detach its
            // surface between taps so we only acquire a frame on explicit request.
            val display = virtualDisplay
            if (display != null) {
                display.surface = reader.surface
            } else virtualDisplay = session.createVirtualDisplay(
                "GlimpseCapture",
                screenW,
                screenH,
                screenDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            ) ?: error("Could not create capture display")

            // Timeout guard if no frame arrives
            handler.postDelayed({
                if (captured.compareAndSet(false, true)) {
                    cleanupCaptureSurface()
                    fabView?.visibility = View.VISIBLE
                    state = State.IDLE
                    showText("⚠️ Capture timed out — tap the button again.")
                }
            }, 2000)
        } catch (e: Exception) {
            Log.e(TAG, "Capture error", e)
            cleanupCaptureSurface()
            fabView?.visibility = View.VISIBLE
            state = State.IDLE
            showText("❌ Capture failed: ${e.localizedMessage}")
        }
    }

    private fun cleanupCaptureSurface() {
        virtualDisplay?.surface = null
        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close()
        imageReader = null
    }

    private fun onBitmapReady(bmp: Bitmap) {
        capturedBmp?.recycle()
        capturedBmp = bmp
        fabView?.visibility = View.VISIBLE

        val externalCallback = customCaptureCallback
        if (externalCallback != null) {
            state = State.IDLE
            externalCallback.onScreenshotCaptured(bmp)
        } else if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            doAnalyse(bmp, null)
        } else {
            startListening(bmp)
        }
    }

    private fun toBitmap(img: Image): Bitmap {
        val plane = img.planes[0]
        val rowPadding = plane.rowStride - plane.pixelStride * screenW
        val padded = Bitmap.createBitmap(
            screenW + rowPadding / plane.pixelStride,
            screenH,
            Bitmap.Config.ARGB_8888
        )
        padded.copyPixelsFromBuffer(plane.buffer)
        val cropped = Bitmap.createBitmap(padded, 0, 0, screenW, screenH)
        if (cropped !== padded) padded.recycle()
        return cropped
    }

    // ── Step 2: Voice Listen ──────────────────────────────────────────────────

    private fun startListening(bmp: Bitmap) {
        state = State.LISTENING
        showText("Listening… Ask about this screen in your own language, then pause.")
        questionJob = scope.launch {
            val clip = try { com.glimpse.app.voice.QuestionRecorder.listen() }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { state = State.IDLE; showText("Microphone unavailable. Check permission and tap again."); return@launch }
            doAnalyse(bmp, clip)
        }
    }

    private fun doAnalyse(bmp: Bitmap, audio: ByteArray?) {
        val lang = resources.configuration.locales[0].toLanguageTag()
        state = State.ANALYSING
        showText(if (audio != null) "Answering your question…" else "Describing the screen…")
        questionJob = scope.launch {
            val result = if (BuildConfig.DEBUG && BuildConfig.MOCK_ANALYSIS) {
                // Inspect the actual frame via adb run-as; overwrite it on each tap.
                // This branch is excluded from release builds and makes no API request.
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    try {
                        val file = java.io.File(cacheDir, "debug-capture.png")
                        check(file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) })
                        GeminiClient.ApiResult(true, "Offline test: captured ${bmp.width} by ${bmp.height} pixels.", detectedLanguage = lang)
                    } catch (_: Exception) {
                        GeminiClient.ApiResult(false, "", "Could not save the local test frame.")
                    }
                }
            } else gemini.analyzeScreenshot(bmp, audio, lang)
            if (result.success) {
                showText(result.response)
                doSpeak(result.response, result.detectedLanguage)
            } else {
                state = State.IDLE
                showText("❌ ${result.error ?: "Gemini error"}")
            }
        }
    }

    // ── Step 4: TTS Read-Aloud ────────────────────────────────────────────────

    private fun doSpeak(text: String, lang: String) {
        state = State.SPEAKING
        voice.speak(text, lang, object : VoiceManager.SpeakCallback {
            override fun onSpeakStart() {}
            override fun onSpeakDone() { state = State.IDLE }
            override fun onSpeakError(message: String) { state = State.IDLE; showText("$text\n\nRead-aloud: $message") }
        })
    }

    // ── Result Overlay ────────────────────────────────────────────────────────

    private fun showText(text: String) {
        handler.post {
            if (resultView == null) {
                val ov = ResultOverlayView(overlayContext) {
                    questionJob?.cancel()
                    voice.stopSpeaking()
                    removeResult()
                    state = State.IDLE
                }
                val params = WindowManager.LayoutParams(
                    (screenW * 0.92).toInt(),
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    y = 100
                }
                wm.addView(ov, params)
                resultView = ov
            }
            resultView?.setText(text)
        }
    }

    private fun removeResult() {
        resultView?.let {
            runCatching { wm.removeView(it) }
            resultView = null
        }
    }

    private fun teardown() {
        cleanupCaptureSurface()
        virtualDisplay?.release()
        virtualDisplay = null
        projection?.stop()
        projection = null
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Glimpse Service",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the floating capture button running"
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotif(): Notification {
        val stopIntent = PendingIntent.getService(
            this,
            0,
            Intent(this, FloatingWindowService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Glimpse is running")
            .setContentText("Tap 📷 → capture → speak → AI answers in your language")
            .setSmallIcon(R.drawable.ic_camera)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(R.drawable.ic_close, "Stop", stopIntent)
            .build()
    }
}
