package com.glimpse.app.ui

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
            updateStatus("⚠️ Screen recording denied.\nTap Launch and allow it when asked.")
        }
    }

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
                updateStatus("Step 1 of 3 — Tap 'Grant Permissions' to allow the floating button.")
                binding.btnLaunch.isEnabled = false
            }
            !hasMic() -> {
                updateStatus("Step 2 of 3 — Tap 'Grant Permissions' to allow the microphone.")
                binding.btnLaunch.isEnabled = false
            }
            !hasNotif() -> {
                updateStatus("Step 3 of 3 — Tap 'Grant Permissions' to allow the service notification.")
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
            !hasMic() -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            !hasNotif() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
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

    private fun requestProjection() {
        if (!hasOverlay()) {
            Toast.makeText(this, "Grant overlay permission first.", Toast.LENGTH_SHORT).show()
            return
        }
        updateStatus("⏳ Waiting for screen recording permission…")
        projLauncher.launch(mpm.createScreenCaptureIntent())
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
