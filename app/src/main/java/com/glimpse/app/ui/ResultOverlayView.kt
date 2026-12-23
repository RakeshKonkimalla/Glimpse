package com.glimpse.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import com.glimpse.app.databinding.ViewResultOverlayBinding

/**
 * ResultOverlayView
 * Floating card shown over all apps with the Gemini response.
 * Supports scrollable text, copy-to-clipboard, and dismiss.
 */
class ResultOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0,
    private val onDismiss: (() -> Unit)? = null
) : FrameLayout(context, attrs, defStyle) {

    private val binding = ViewResultOverlayBinding.inflate(LayoutInflater.from(context), this, true)

    init {
        binding.btnClose.setOnClickListener { onDismiss?.invoke() }
        binding.btnCopy.setOnClickListener  { copyText() }
    }

    fun setText(text: String) {
        binding.tvResult.text = text
        // Hide copy button during loading/listening states
        binding.btnCopy.visibility =
            if (text.startsWith("🎤") || text.startsWith("🤖") || text.startsWith("⏳"))
                View.GONE else View.VISIBLE
    }

    private fun copyText() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Glimpse", binding.tvResult.text))
        Toast.makeText(context, "Copied!", Toast.LENGTH_SHORT).show()
    }
}
