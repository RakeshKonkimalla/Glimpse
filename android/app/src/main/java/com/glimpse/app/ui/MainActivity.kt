package com.glimpse.app.ui

import android.text.InputType
import android.widget.EditText
import android.view.WindowManager
import com.glimpse.app.BuildConfig
import com.glimpse.app.api.CaptureSession
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.glimpse.app.databinding.ActivityMainBinding
import com.glimpse.app.service.FloatingWindowService

/**
 * MainActivity — Permission wizard + launcher for Glimpse.
 *
 * Permissions managed:
 *   1. SYSTEM_ALERT_WINDOW  — floating overlay button
 *   2. RECORD_AUDIO         — multilingual voice input
 *   3. POST_NOTIFICATIONS   — foreground service notification (Android 13+)
 *   4. MediaProjection      — fresh screen-capture token requested on Launch
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var mpm: MediaProjectionManager
    private val handler = Handler(Looper.getMainLooper())

    private val micLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshUI()
        if (!granted) {
            Toast.makeText(this, "Microphone denied — voice input won't work.", Toast.LENGTH_LONG).show()
        }
    }

    private val notifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshUI()
    }

    private val projLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            launchService(result.resultCode, result.data!!)
        } else {
            CaptureSession.pendingKey = null
            updateStatus("⚠️ Screen recording denied.\nTap Launch and allow it when asked.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        binding.btnTestVoice.setOnClickListener {
            val voice = previewVoice ?: com.glimpse.app.voice.VoiceManager(this).also { previewVoice = it }
            voice.speak("ఉదయం 8:30, ఉదయం 9:00.", "te", object : com.glimpse.app.voice.VoiceManager.SpeakCallback {
                override fun onSpeakStart() { updateStatus("Playing the Telugu sample…") }
                override fun onSpeakDone() { updateStatus("Sample finished. If you heard nothing, check media volume and Bluetooth output.") }
                override fun onSpeakError(message: String) { updateStatus(message) }
            })
        }
        binding.btnGrantPermissions.setOnClickListener { handleGrant() }
        binding.btnLaunch.setOnClickListener { if (BuildConfig.MOCK_ANALYSIS) requestProjection() else askForKey() }
        binding.btnLaunch.isEnabled = false
    }

    override fun onResume() {
        super.onResume()
        refreshUI()
    }

    private var previewVoice: com.glimpse.app.voice.VoiceManager? = null
    override fun onStop() { previewVoice?.destroy(); previewVoice = null; super.onStop() }

    private fun hasOverlay() = Settings.canDrawOverlays(this)

    private fun hasMic() = ContextCompat.checkSelfPermission(
        this, Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    private fun hasNotif(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

    private fun refreshUI() {
        when {
            !hasOverlay() -> {
                updateStatus("First — Tap 'Grant Permissions' to allow the floating button.")
                binding.btnLaunch.isEnabled = false
            }
            !hasNotif() -> {
                updateStatus("Next — Tap 'Grant Permissions' to allow the service notification.")
                binding.btnLaunch.isEnabled = false
            }
            else -> {
                updateStatus(
                    "✅ Ready!\n\n" +
                        "Tap Launch, then approve screen sharing. Microphone is optional; tap Grant Permissions to enable voice.\n\n" +
                        "Tap 📷 anywhere → screenshot → speak in Telugu / Hindi / Tamil / English\n" +
                        "→ Glimpse answers in your language + reads it aloud 🔊"
                )
                binding.btnLaunch.isEnabled = true
            }
        }
    }

    private fun handleGrant() {
        when {
            !hasOverlay() -> showOverlayDialog()
            !hasNotif() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            !hasMic() -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            else -> Toast.makeText(this, "All permissions granted ✅", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showOverlayDialog() {
        AlertDialog.Builder(this)
            .setTitle("Allow Floating Button")
            .setMessage(
                "Glimpse needs to draw over other apps to show the floating 📷 button.\n\n" +
                    "On the next screen, find 'Glimpse' and turn on 'Allow display over other apps'."
            )
            .setPositiveButton("Open Settings") { _, _ ->
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askForKey() {
        val field = EditText(this).apply {
            hint = "Gemini API key"
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            isSaveEnabled = false
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Connect Gemini")
            .setMessage("Use your own Gemini API key. It stays in memory for this session only. Google may charge your account for requests.")
            .setView(field).setNegativeButton("Cancel", null).setPositiveButton("Next", null).create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnShowListener {
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val key = field.text.toString().trim()
                if (key.isBlank() || key.any(Char::isWhitespace)) {
                    field.error = "Enter a key with no spaces"
                } else {
                    CaptureSession.pendingKey = key
                    field.text.clear()
                    dialog.dismiss()
                    requestProjection()
                }
            }
        }
        dialog.show()
    }

    private fun requestProjection() {
        if (!hasOverlay()) {
            Toast.makeText(this, "Grant overlay permission first.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Share a screenshot with Gemini?")
            .setMessage("While Glimpse is running, each tap on the floating camera sends a screenshot and a short microphone recording of your question, if you allow the mic, to Google Gemini. Speak after tapping; recording stops after a pause or 12 seconds. Without speech, Glimpse describes the screen in your phone’s language. Avoid capturing passwords or private conversations. Stop sharing from the Glimpse notification.")
            .setOnCancelListener { CaptureSession.pendingKey = null }
            .setNegativeButton("Cancel") { _, _ -> CaptureSession.pendingKey = null }
            .setPositiveButton("Continue") { _, _ ->
                updateStatus("Waiting for screen capture permission…")
                projLauncher.launch(mpm.createScreenCaptureIntent())
            }.show()
    }

    private fun launchService(code: Int, data: Intent) {
        stopService(Intent(this, FloatingWindowService::class.java))
        startForegroundService(FloatingWindowService.buildIntent(this, code, data))
        updateStatus(
            "✅ Glimpse is running!\n\n" +
                "The 📷 button will appear on screen in a moment.\n" +
                "You can minimize this app now."
        )
        Toast.makeText(this, "Glimpse active! Tap 📷 anywhere.", Toast.LENGTH_LONG).show()
        handler.postDelayed({ moveTaskToBack(true) }, 600)
    }

    private fun updateStatus(msg: String) {
        binding.tvStatus.text = msg
    }
}
