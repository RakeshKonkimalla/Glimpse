package com.glimpse.app.api

/** Main-thread handoff from the launcher to the same-process capture service. Never persisted. */
internal object CaptureSession {
    var pendingKey: String? = null
    fun takeKey(): String? = pendingKey.also { pendingKey = null }
}
