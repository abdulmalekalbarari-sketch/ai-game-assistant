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
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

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
 * Direct Gemini Vision REST client with automatic model fallback (gemini-2.0-flash -> gemini-2.5-flash),
 * clear Arabic diagnostics (key / VPN / quota), and live connection test for Settings.
 * Security: API key is entered by the user at runtime in Settings and stored locally on device only.
 */
class CloudAIRepository {

    suspend fun testConnection(apiKey: String?): CloudAIResponse = withContext(Dispatchers.IO) {
        val key = apiKey?.trim().orEmpty()
        if (key.isBlank()) {
            return@withContext CloudAIResponse(false, "", "يرجى لصق مفتاح Gemini API أولاً ثم الضغط على حفظ.")
        }
        val resp = callGeminiWithFallback(
            apiKey = key,
            prompt = "أجب بكلمة واحدة فقط: متصل",
            base64Image = null,
            mimeType = "image/jpeg"
        )
        if (resp.success) {
            CloudAIResponse(true, "✅ الاتصال ناجح! مفتاح Gemini يعمل وجاهز للعب.")
        } else {
            CloudAIResponse(false, "", resp.error ?: "فشل الاتصال — جرّب تشغيل VPN أو تأكد من المفتاح.")
        }
    }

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
                labelAr = "أدخل مفتاح Gemini في الإعدادات أولاً",
                reasonAr = "لا يوجد مفتاح API محفوظ",
                error = "Missing API key"
            )
        }

        try {
            val base64Jpeg = encodeFrameToBase64Jpeg(frame)
            val prompt = """
                أنت مستشار ألعاب خبير تشاهد لقطة شاشة من لعبة "$gameNameAr" ($gameNameEn) على الهاتف.
                اقرأ اللوحة بدقة وأعطِ اللاعب أفضل حركة واحدة فقط ليلعبها الآن بوضوح شديد وبالعربية المختصرة.
                أجب بصيغة JSON فقط بدون أي نص إضافي:
                {
                  "action": "advice",
                  "labelAr": "الحركة الأفضل بوضوح (مثال: حرك الحصان من g1 إلى f3 أو العب في العمود 4)",
                  "reasonAr": "سبب قصير جداً"
                }
            """.trimIndent()

            val resp = callGeminiWithFallback(key, prompt, base64Jpeg, "image/jpeg")
            if (!resp.success) {
                return@withContext CloudMoveDecision(
                    success = false,
                    labelAr = resp.error ?: "تعذّر الاتصال بـ Gemini",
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
                val cleanText = raw.replace("\n", " ").take(110)
                return@withContext CloudMoveDecision(
                    success = true,
                    labelAr = cleanText.ifBlank { "لم يظهر اقتراح واضح — حاول مجدداً" },
                    reasonAr = cleanText,
                    action = null
                )
            }

            val obj = JSONObject(raw.substring(startBrace, endBrace + 1))
            val labelAr = obj.optString("labelAr", "حركة مقترحة من Gemini")
            val reasonAr = obj.optString("reasonAr", "")
            val combined = if (reasonAr.isNotBlank() && reasonAr != labelAr) "$labelAr — $reasonAr" else labelAr

            CloudMoveDecision(
                success = true,
                labelAr = combined.take(140),
                reasonAr = reasonAr,
                action = null
            )
        } catch (t: Throwable) {
            CloudMoveDecision(
                success = false,
                labelAr = "خطأ أثناء التحليل: ${t.localizedMessage ?: "تحقق من الإنترنت"}",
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
        if (!cloudEnabled) return@withContext CloudAIResponse(false, "", "الذكاء السحابي معطل في الإعدادات.")
        if (!explicitUserConsent) return@withContext CloudAIResponse(false, "", "مطلوب موافقة المستخدم.")
        if (apiKey.isNullOrBlank()) return@withContext CloudAIResponse(false, "", "لم يتم حفظ مفتاح Gemini API.")
        callGeminiWithFallback(apiKey.trim(), prompt, croppedBase64Png, "image/png")
    }

    private fun callGeminiWithFallback(
        apiKey: String,
        prompt: String,
        base64Image: String?,
        mimeType: String
    ): CloudAIResponse {
        val models = listOf("gemini-2.0-flash", "gemini-2.5-flash", "gemini-1.5-flash")
        var lastError = "فشل الاتصال بـ Gemini"
        for (model in models) {
            val res = callSingleModel(model, apiKey, prompt, base64Image, mimeType)
            if (res.success) return res
            lastError = res.error ?: lastError
            // Retry next model only if 404 (model not available on this key/version)
            if (!lastError.contains("404")) {
                return res
            }
        }
        return CloudAIResponse(false, "", lastError)
    }

    private fun callSingleModel(
        model: String,
        apiKey: String,
        prompt: String,
        base64Image: String?,
        mimeType: String
    ): CloudAIResponse {
        return try {
            val endpoint = URL(
                "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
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
                val friendly = when (code) {
                    400 -> if (body.contains("location", ignoreCase = true) || body.contains("country", ignoreCase = true)) {
                        "الخدمة محجوبة جغرافياً — شغّل VPN وحاول مجدداً (400)"
                    } else {
                        "المفتاح غير صحيح أو الطلب مرفوض (400)"
                    }
                    401, 403 -> "المفتاح مرفوض أو غير مصرح به (403) — تحقق من المفتاح أو شغّل VPN"
                    404 -> "النموذج غير متاح (404)"
                    429 -> "تم تجاوز الحد المجاني مؤقتاً — انتظر دقيقة (429)"
                    else -> "خطأ من خادم Gemini (HTTP $code)"
                }
                return CloudAIResponse(false, "", friendly)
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
        } catch (_: UnknownHostException) {
            CloudAIResponse(false, "", "لا يوجد اتصال بالإنترنت أو الخادم محجوب — شغّل VPN")
        } catch (_: SocketTimeoutException) {
            CloudAIResponse(false, "", "انتهت مهلة الاتصال — الإنترنت بطيء أو يحتاج VPN")
        } catch (t: Throwable) {
            CloudAIResponse(false, "", "خطأ شبكة: ${t.localizedMessage ?: "جرّب تشغيل VPN"}")
        }
    }

    private fun encodeFrameToBase64Jpeg(frame: FrameData): String {
        val bmp = Bitmap.createBitmap(frame.pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
        bmp.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
