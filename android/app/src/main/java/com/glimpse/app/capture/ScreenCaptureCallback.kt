package com.glimpse.app.capture

import android.graphics.Bitmap

/**
 * Callback interface invoked whenever [com.glimpse.app.service.FloatingWindowService]
 * captures a screenshot Bitmap via MediaProjection.
 *
 * Implement this interface to plug in Gemini, OpenAI, or any custom AI upload pipeline.
 */
fun interface ScreenCaptureCallback {
    fun onScreenshotCaptured(bitmap: Bitmap)
}
