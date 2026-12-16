package com.aigameassistant.telegram.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class CloudAIResponse(
    val success: Boolean,
    val text: String,
    val error: String? = null
)

/**
 * Optional Cloud AI client (Gemini / Firebase AI Logic compatible REST interface).
 *
 * Security & Privacy Rules Enforced:
 * - Zero hardcoded API keys in source or APK (runtime key must be supplied by user or Firebase).
 * - Disabled by default; never called for per-tap real-time gameplay.
 * - Requires explicit user consent before transmitting any cropped game region or rule prompt.
 * - App remains fully functional offline for all locally supported games.
 */
class CloudAIRepository {

    suspend fun explainMoveOrAnalyzeRules(
        apiKey: String?,
        cloudEnabled: Boolean,
        explicitUserConsent: Boolean,
        prompt: String,
        croppedBase64Png: String? = null
    ): CloudAIResponse = withContext(Dispatchers.IO) {
        if (!cloudEnabled) {
            return@withContext CloudAIResponse(
                success = false,
                text = "",
                error = "Cloud AI is disabled in Settings."
            )
        }
        if (!explicitUserConsent) {
            return@withContext CloudAIResponse(
                success = false,
                text = "",
                error = "Explicit user consent is required before sending cropped game data."
            )
        }
        if (apiKey.isNullOrBlank()) {
            return@withContext CloudAIResponse(
                success = false,
                text = "",
                error = "No Gemini API key configured. Configure Firebase AI Logic or enter a key in Settings."
            )
        }

        try {
            val endpoint = URL(
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=$apiKey"
            )
            val conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 15_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }

            val parts = JSONArray().apply {
                put(JSONObject().put("text", prompt))
                if (!croppedBase64Png.isNullOrBlank()) {
                    put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject()
                                .put("mime_type", "image/png")
                                .put("data", croppedBase64Png)
                        )
                    )
                }
            }
            val payload = JSONObject().put(
                "contents",
                JSONArray().put(JSONObject().put("parts", parts))
            )

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(payload.toString())
            }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()

            if (code !in 200..299) {
                return@withContext CloudAIResponse(false, "", "HTTP $code: $body")
            }

            val json = JSONObject(body)
            val text = json.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")
                .orEmpty()

            CloudAIResponse(success = true, text = text)
        } catch (t: Throwable) {
            CloudAIResponse(success = false, text = "", error = t.localizedMessage ?: "Network error")
        }
    }
}
