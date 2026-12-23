package com.glimpse.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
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
 * Three permissions needed:
 *   1. SYSTEM_ALERT_WINDOW  — floating overlay
 *   2. RECORD_AUDIO         — voice input
 *   3. MediaProjection      — fresh token requested on every Launch tap
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var mpm: MediaProjectionManager
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    // Request RECORD_AUDIO at runtime
    private val micLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshUI()
        if (!granted) Toast.makeText(this,
            "Microphone denied — voice input won't work.", Toast.LENGTH_LONG).show()
    }

    // Request fresh MediaProjection token on every Launch tap
    private val projLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            launchService(result.resultCode, result.data!!)
        } else {
            updateStatus("⚠️ Screen recording denied.\nTap Launch and allow it when asked.")
        }
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager

        binding.btnGrantPermissions.setOnClickListener { handleGrant() }
        binding.btnLaunch.setOnClickListener { requestProjection() }
        binding.btnLaunch.isEnabled = false
    }

    override fun onResume() {
        super.onResume()
        refreshUI()
    }

    // ── Permission flow ───────────────────────────────────────────────────────

    private fun hasMic() = ContextCompat.checkSelfPermission(
        this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun hasOverlay() = Settings.canDrawOverlays(this)

    private fun refreshUI() {
        when {
            !hasOverlay() -> {
                updateStatus("Step 1 of 2 — Tap 'Grant Permissions' to allow the floating button.")
                binding.btnLaunch.isEnabled = false
            }
            !hasMic() -> {
                updateStatus("Step 2 of 2 — Tap 'Grant Permissions' to allow the microphone.")
                binding.btnLaunch.isEnabled = false
            }
            else -> {
                updateStatus(
                    "✅ Ready!\n\n" +
                    "Tap Launch → allow screen recording → the 📷 button appears on screen.\n\n" +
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
            !hasMic()     -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            else          -> Toast.makeText(this, "All permissions granted ✅", Toast.LENGTH_SHORT).show()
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
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Always request a fresh token — never reuse old ones */
    private fun requestProjection() {
        if (!hasOverlay()) {
            Toast.makeText(this, "Grant overlay permission first.", Toast.LENGTH_SHORT).show()
            return
        }
        updateStatus("⏳ Waiting for screen recording permission…")
        projLauncher.launch(mpm.createScreenCaptureIntent())
    }

    // ── Start service ─────────────────────────────────────────────────────────

    private fun launchService(code: Int, data: Intent) {
        stopService(Intent(this, FloatingWindowService::class.java))
        startForegroundService(FloatingWindowService.buildIntent(this, code, data))
        updateStatus("✅ Glimpse is running!\n\nThe 📷 button will appear on screen in a moment.\nYou can minimize this app now.")
        Toast.makeText(this, "Glimpse active! Tap 📷 anywhere.", Toast.LENGTH_LONG).show()
        // Move app to background so the floating button is visible
        handler.postDelayed({ moveTaskToBack(true) }, 600)
    }

    // ── UI ────────────────────────────────────────────────────────────────────

    private fun updateStatus(msg: String) { binding.tvStatus.text = msg }
}
