package com.aigameassistant.telegram.ai

import android.graphics.Bitmap
import android.util.Base64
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
 * Direct Gemini Vision REST client that discovers and tries ALL available Gemini models
 * across both v1beta and v1 endpoints until one succeeds, caching the working endpoint.
 * Security: API key is entered by the user at runtime in Settings and stored locally on device only.
 */
class CloudAIRepository {

    private data class ModelEndpoint(val apiVersion: String, val modelName: String)

    companion object {
        @Volatile
        private var cachedEndpoint: ModelEndpoint? = null
    }

    suspend fun testConnection(apiKey: String?): CloudAIResponse = withContext(Dispatchers.IO) {
        val key = apiKey?.trim().orEmpty()
        if (key.isBlank()) {
            return@withContext CloudAIResponse(false, "", "يرجى لصق مفتاح Gemini API أولاً ثم الضغط على حفظ.")
        }
        cachedEndpoint = null
        val resp = callGeminiExhaustive(
            apiKey = key,
            prompt = "أجب بكلمة واحدة فقط: متصل",
            base64Image = null,
            mimeType = "image/jpeg"
        )
        if (resp.success) {
            val ep = cachedEndpoint
            val label = if (ep != null) "${ep.modelName} (${ep.apiVersion})" else "Gemini"
            CloudAIResponse(true, "✅ الاتصال ناجح! يعمل عبر: $label")
        } else {
            CloudAIResponse(false, "", resp.error ?: "فشل الاتصال — تحقق من المفتاح أو الإنترنت.")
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

            val resp = callGeminiExhaustive(key, prompt, base64Jpeg, "image/jpeg")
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
        callGeminiExhaustive(apiKey.trim(), prompt, croppedBase64Png, "image/png")
    }

    private fun callGeminiExhaustive(
        apiKey: String,
        prompt: String,
        base64Image: String?,
        mimeType: String
    ): CloudAIResponse {
        // 1. Try cached working endpoint first
        cachedEndpoint?.let { ep ->
            val res = callSingleModel(ep.apiVersion, ep.modelName, apiKey, prompt, base64Image, mimeType)
            if (res.success) return res
            if (res.error?.contains("401") == true || res.error?.contains("403") == true || res.error?.contains("VPN") == true) {
                return res
            }
            cachedEndpoint = null
        }

        // 2. Discover ALL live models from both v1beta and v1
        val candidates = LinkedHashSet<ModelEndpoint>()
        discoverAvailableModels("v1beta", apiKey).forEach { candidates.add(ModelEndpoint("v1beta", it)) }
        discoverAvailableModels("v1", apiKey).forEach { candidates.add(ModelEndpoint("v1", it)) }

        // 3. Always append comprehensive fallback list across v1beta and v1 in case discovery was restricted
        val fallbacks = listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.5-pro",
            "gemini-2.0-flash",
            "gemini-2.0-flash-lite",
            "gemini-flash-latest",
            "gemini-pro-latest",
            "gemini-1.5-flash",
            "gemini-1.5-flash-latest",
            "gemini-1.5-pro"
        )
        for (m in fallbacks) {
            candidates.add(ModelEndpoint("v1beta", m))
            candidates.add(ModelEndpoint("v1", m))
        }

        var lastError = "لم يتم العثور على نموذج Gemini متاح لهذا المفتاح"
        for (ep in candidates) {
            val res = callSingleModel(ep.apiVersion, ep.modelName, apiKey, prompt, base64Image, mimeType)
            if (res.success) {
                cachedEndpoint = ep
                return res
            }
            lastError = res.error ?: lastError
            // Stop immediately ONLY on invalid key (401/403), geo-block, or offline network
            if (lastError.contains("401") ||
                lastError.contains("403") ||
                lastError.contains("محجوبة جغرافياً") ||
                lastError.contains("لا يوجد اتصال")
            ) {
                return res
            }
            // Otherwise (404, 429 quota on one model, or model-specific 400) keep trying EVERY next model!
        }
        return CloudAIResponse(false, "", lastError)
    }

    private fun discoverAvailableModels(apiVersion: String, apiKey: String): List<String> {
        return try {
            val url = URL("https://generativelanguage.googleapis.com/$apiVersion/models?key=$apiKey")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 10_000
            }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            conn.disconnect()
            if (code !in 200..299) return emptyList()

            val json = JSONObject(body)
            val arr = json.optJSONArray("models") ?: return emptyList()
            val flashPreferred = ArrayList<String>()
            val otherGemini = ArrayList<String>()

            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                val shortName = m.optString("name", "").removePrefix("models/")
                val lower = shortName.lowercase()
                if (!lower.startsWith("gemini-")) continue
                if (lower.contains("embedding") || lower.contains("tts") || lower.contains("image") ||
                    lower.contains("audio") || lower.contains("robotics") || lower.contains("computer-use")
                ) continue

                val methods = m.optJSONArray("supportedGenerationMethods")
                var supportsGenerate = false
                if (methods != null) {
                    for (j in 0 until methods.length()) {
                        if (methods.optString(j) == "generateContent") {
                            supportsGenerate = true
                            break
                        }
                    }
                }
                if (!supportsGenerate) continue

                if (lower.contains("flash")) flashPreferred.add(shortName) else otherGemini.add(shortName)
            }
            flashPreferred.sortWith(
                compareBy<String>(
                    { it.contains("lite") },
                    { it.contains("preview") || it.contains("exp") },
                    { !it.contains("2.5") && !it.contains("3") }
                )
            )
            flashPreferred + otherGemini
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun callSingleModel(
        apiVersion: String,
        model: String,
        apiKey: String,
        prompt: String,
        base64Image: String?,
        mimeType: String
    ): CloudAIResponse {
        return try {
            val endpoint = URL(
                "https://generativelanguage.googleapis.com/$apiVersion/models/$model:generateContent?key=$apiKey"
            )
            val conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 9_000
                readTimeout = 18_000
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
            val genConfig = JSONObject()
                .put("maxOutputTokens", 90)
                .put("temperature", 0.2)
            if (model.contains("2.5")) {
                genConfig.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
            }
            val payload = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                .put("generationConfig", genConfig)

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
                        "طلب مرفوض ($model - 400)"
                    }
                    401, 403 -> "المفتاح مرفوض أو غير مصرح به (403) — تحقق من المفتاح أو شغّل VPN"
                    404 -> "النموذج غير متاح ($model - 404)"
                    429 -> "تم تجاوز الحد المجاني مؤقتاً ($model - 429)"
                    else -> "خطأ من خادم Gemini ($model - HTTP $code)"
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
        val raw = Bitmap.createBitmap(frame.pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
        val maxH = 640
        val bmp = if (raw.height > maxH) {
            val newW = (raw.width * maxH / raw.height).coerceAtLeast(180)
            Bitmap.createScaledBitmap(raw, newW, maxH, true).also { if (it !== raw) raw.recycle() }
        } else raw
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 58, out)
        bmp.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
