package com.aigameassistant.telegram.ai

import android.graphics.Bitmap
import android.util.Base64
import com.aigameassistant.telegram.domain.model.NormalizedPoint
import com.aigameassistant.telegram.domain.model.TouchAction
import com.aigameassistant.telegram.vision.FrameData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

data class CloudAIResponse(
    val success: Boolean,
    val text: String,
    val error: String? = null
)

data class CloudMoveDecision(
    val success: Boolean,
    val labelAr: String,
    val reasonAr: String,
    val action: TouchAction? = null,
    val error: String? = null
)

/**
 * Direct Gemini Vision REST client for turn-based board/card games (Chess, Connect Four, Square, UNO, Baloot, etc.).
 * Security: API key is entered by the user at runtime in Settings and stored locally on device only — zero hardcoded keys.
 */
class CloudAIRepository {

    suspend fun analyzeGameScreenshot(
        apiKey: String?,
        gameNameAr: String,
        gameNameEn: String,
        frame: FrameData
    ): CloudMoveDecision = withContext(Dispatchers.IO) {
        val key = apiKey?.trim().orEmpty()
        if (key.isBlank()) {
            return@withContext CloudMoveDecision(
                success = false,
                labelAr = "أدخل مفتاح Gemini API في الإعدادات أولاً",
                reasonAr = "لا يوجد مفتاح API محفوظ",
                error = "Missing API key"
            )
        }

        try {
            val base64Jpeg = encodeFrameToBase64Jpeg(frame)
            val prompt = """
                You are an expert game-playing assistant looking at a mobile screenshot of the game "$gameNameEn" ($gameNameAr).
                Analyze the current board carefully and pick the SINGLE BEST legal move right now.
                Coordinates are normalized from 0.0 (left/top) to 1.0 (right/bottom) of the image.
                Respond ONLY with valid JSON (no markdown fences, no extra text):
                {
                  "action": "tap" | "double_tap_move" | "swipe" | "advice",
                  "x": 0.50,
                  "y": 0.50,
                  "endX": 0.50,
                  "endY": 0.50,
                  "labelAr": "وصف قصير جداً بالعربية للحركة (أقل من 6 كلمات)",
                  "reasonAr": "سبب مختصر بالعربية"
                }
                Rules:
                - For Connect Four / Square / Chips / Numbers / Similarity / UNO / Ludo: use "tap" at exact target (x, y).
                - For Chess: use "double_tap_move" with source square (x, y) and destination square (endX, endY).
                - For Soccer / Snowball: use "swipe" from (x, y) to (endX, endY).
                - For Billiards or if it's not the player's turn: use "advice" and give concise Arabic advice in labelAr.
            """.trimIndent()

            val resp = callGemini(key, prompt, base64Jpeg, "image/jpeg")
            if (!resp.success) {
                return@withContext CloudMoveDecision(
                    success = false,
                    labelAr = "فشل الاتصال بـ Gemini",
                    reasonAr = resp.error ?: "خطأ في الشبكة",
                    error = resp.error
                )
            }

            val raw = resp.text.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val startBrace = raw.indexOf('{')
            val endBrace = raw.lastIndexOf('}')
            if (startBrace < 0 || endBrace <= startBrace) {
                return@withContext CloudMoveDecision(
                    success = true,
                    labelAr = raw.take(45),
                    reasonAr = raw,
                    action = null
                )
            }

            val obj = JSONObject(raw.substring(startBrace, endBrace + 1))
            val actionType = obj.optString("action", "advice").lowercase()
            val x = obj.optDouble("x", 0.5).toFloat().coerceIn(0.03f, 0.97f)
            val y = obj.optDouble("y", 0.5).toFloat().coerceIn(0.08f, 0.95f)
            val endX = obj.optDouble("endX", x.toDouble()).toFloat().coerceIn(0.03f, 0.97f)
            val endY = obj.optDouble("endY", y.toDouble()).toFloat().coerceIn(0.08f, 0.95f)
            val labelAr = obj.optString("labelAr", "حركة مقترحة من Gemini")
            val reasonAr = obj.optString("reasonAr", "")

            val touchAction: TouchAction? = when (actionType) {
                "tap" -> TouchAction.Tap(
                    target = NormalizedPoint(x, y),
                    holdDurationMs = 45L,
                    descriptionAr = labelAr,
                    descriptionEn = "Gemini tap"
                )
                "double_tap_move" -> TouchAction.Sequence(
                    steps = listOf(
                        TouchAction.Tap(NormalizedPoint(x, y), 45L, "اختيار القطعة", "Select source"),
                        TouchAction.Tap(NormalizedPoint(endX, endY), 45L, "نقل للهدف", "Tap destination")
                    ),
                    delayBetweenStepsMs = 260L,
                    descriptionAr = labelAr,
                    descriptionEn = "Gemini two-tap move"
                )
                "swipe" -> TouchAction.Swipe(
                    start = NormalizedPoint(x, y),
                    end = NormalizedPoint(endX, endY),
                    durationMs = 260L,
                    descriptionAr = labelAr,
                    descriptionEn = "Gemini swipe"
                )
                else -> null
            }

            CloudMoveDecision(
                success = true,
                labelAr = labelAr,
                reasonAr = reasonAr,
                action = touchAction
            )
        } catch (t: Throwable) {
            CloudMoveDecision(
                success = false,
                labelAr = "خطأ أثناء التحليل السحابي",
                reasonAr = t.localizedMessage ?: "خطأ غير متوقع",
                error = t.localizedMessage
            )
        }
    }

    suspend fun explainMoveOrAnalyzeRules(
        apiKey: String?,
        cloudEnabled: Boolean,
        explicitUserConsent: Boolean,
        prompt: String,
        croppedBase64Png: String? = null
    ): CloudAIResponse = withContext(Dispatchers.IO) {
        if (!cloudEnabled) return@withContext CloudAIResponse(false, "", "Cloud AI is disabled in Settings.")
        if (!explicitUserConsent) return@withContext CloudAIResponse(false, "", "Explicit user consent is required.")
        if (apiKey.isNullOrBlank()) return@withContext CloudAIResponse(false, "", "No Gemini API key configured.")
        callGemini(apiKey.trim(), prompt, croppedBase64Png, "image/png")
    }

    private fun callGemini(
        apiKey: String,
        prompt: String,
        base64Image: String?,
        mimeType: String
    ): CloudAIResponse {
        return try {
            val endpoint = URL(
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=$apiKey"
            )
            val conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }

            val parts = JSONArray().apply {
                put(JSONObject().put("text", prompt))
                if (!base64Image.isNullOrBlank()) {
                    put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject()
                                .put("mime_type", mimeType)
                                .put("data", base64Image)
                        )
                    )
                }
            }
            val payload = JSONObject().put(
                "contents",
                JSONArray().put(JSONObject().put("parts", parts))
            )

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()

            if (code !in 200..299) {
                return CloudAIResponse(false, "", "HTTP $code")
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
            CloudAIResponse(false, "", t.localizedMessage ?: "Network error")
        }
    }

    private fun encodeFrameToBase64Jpeg(frame: FrameData): String {
        val bmp = Bitmap.createBitmap(frame.pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 72, out)
        bmp.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
