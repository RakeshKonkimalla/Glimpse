package com.glimpse.app.api

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * GeminiClient
 * Sends a captured screenshot + optional voice question to Gemini Vision.
 * Uses x-goog-api-key header authentication and responds in the user's spoken language.
 */
class GeminiClient(
    private val apiKey: String,
    private val model: String = DEFAULT_MODEL
) {

    companion object {
        private const val TAG = "GeminiClient"
        const val DEFAULT_MODEL = "gemini-2.0-flash"
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"
        private const val MAX_TOKENS = 1024
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    data class ApiResult(
        val success: Boolean,
        val response: String,
        val error: String? = null,
        val detectedLanguage: String = "en"
    )

    suspend fun analyzeScreenshot(
        bitmap: Bitmap,
        voiceQuestion: String = "",
        spokenLanguage: String = "en"
    ): ApiResult = withContext(Dispatchers.IO) {

        if (apiKey.isBlank() || apiKey.contains("your-gemini-api-key") || apiKey.contains("paste-your-key")) {
            return@withContext ApiResult(
                success = false,
                response = "",
                error = "No Gemini API key configured. Add GEMINI_API_KEY to android/local.properties."
            )
        }

        try {
            val b64 = bitmapToBase64(bitmap)
            val prompt = buildPrompt(voiceQuestion, spokenLanguage)
            val body = buildBody(b64, prompt)

            val req = Request.Builder()
                .url("$BASE_URL/$model:generateContent")
                .addHeader("Content-Type", "application/json")
                .addHeader("x-goog-api-key", apiKey)
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()

            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string() ?: ""

                if (!resp.isSuccessful) {
                    Log.e(TAG, "HTTP ${resp.code}: $raw")
                    return@withContext ApiResult(
                        success = false,
                        response = "",
                        error = "Gemini error ${resp.code}: ${parseError(raw)}"
                    )
                }

                ApiResult(
                    success = true,
                    response = parseResponse(raw),
                    detectedLanguage = spokenLanguage
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Network error", e)
            ApiResult(success = false, response = "", error = "Network error: ${e.localizedMessage}")
        }
    }

    private fun buildPrompt(question: String, langCode: String): String {
        val lang = langName(langCode)
        return if (question.isNotBlank()) {
            """
You are Glimpse, a helpful screen-reading and navigation assistant.
The user took a screenshot and asked a question by voice in $lang.

Rules:
- Answer the question based on what you see in the screenshot.
- Write your ENTIRE answer in $lang only.
- Keep it conversational, actionable, and concise — it will be read aloud.
- No markdown, no bullet points, no symbols — plain sentences only.

User's question: "$question"
            """.trimIndent()
        } else {
            """
You are Glimpse, a helpful screen-reading and navigation assistant.
The user took a screenshot. Their language is $lang.

Rules:
- Describe what you see: the app, key information on screen, and what the user can tap or do next.
- Write your ENTIRE response in $lang only.
- Keep it conversational and concise — it will be read aloud.
- No markdown, no bullet points, no symbols — plain sentences only.
            """.trimIndent()
        }
    }

    private fun langName(code: String) = when (code.take(2).lowercase()) {
        "te" -> "Telugu"
        "hi" -> "Hindi"
        "ta" -> "Tamil"
        "kn" -> "Kannada"
        "ml" -> "Malayalam"
        "bn" -> "Bengali"
        "mr" -> "Marathi"
        else -> "English"
    }

    private fun buildBody(b64: String, prompt: String): String {
        val parts = JSONArray().apply {
            put(JSONObject().put("text", prompt))
            put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "image/jpeg")
                        .put("data", b64)
                )
            )
        }
        return JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            .put(
                "generationConfig",
                JSONObject()
                    .put("maxOutputTokens", MAX_TOKENS)
                    .put("temperature", 0.4)
            )
            .toString()
    }

    private fun bitmapToBase64(bmp: Bitmap): String {
        val scaled = scale(bmp, 1280)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        if (scaled !== bmp) scaled.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun scale(bmp: Bitmap, max: Int): Bitmap {
        val w = bmp.width
        val h = bmp.height
        if (w <= max && h <= max) return bmp
        val ratio = max.toFloat() / maxOf(w, h)
        return Bitmap.createScaledBitmap(bmp, (w * ratio).toInt(), (h * ratio).toInt(), true)
    }

    private fun parseResponse(json: String): String = try {
        JSONObject(json)
            .getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content")
            .getJSONArray("parts").getJSONObject(0)
            .getString("text").trim()
    } catch (e: Exception) {
        Log.e(TAG, "Parse error on: $json", e)
        "Could not read response."
    }

    private fun parseError(json: String): String = try {
        JSONObject(json).getJSONObject("error").getString("message")
    } catch (_: Exception) {
        json.take(200)
    }
}
