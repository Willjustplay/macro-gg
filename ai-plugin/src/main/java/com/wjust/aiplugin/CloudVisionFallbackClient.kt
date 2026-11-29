package com.wjust.aiplugin

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.example.data.AiErrorType
import com.example.data.AiRecoveryAction
import com.example.data.AiRecoveryKind
import com.example.data.AiScreenDiagnosis
import com.example.vision.Frame
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

enum class CloudVisionProvider(val label: String) {
    OFF("Nonaktif (100% Offline)"),
    GEMINI("Google Gemini Vision (BYOK)"),
    OPENAI_COMPAT("OpenAI-Compatible Vision (BYOK)")
}

data class CloudVisionSettings(
    val provider: CloudVisionProvider = CloudVisionProvider.OFF,
    val apiKey: String = "",
    val modelName: String = "gemini-2.5-flash",
    val baseUrl: String = "https://api.openai.com/v1",
    val cooldownSec: Int = 90
) {
    val isConfigured: Boolean
        get() = provider != CloudVisionProvider.OFF && apiKey.isNotBlank()
}

/**
 * Opt-in Tier 3 Cloud Vision BYOK fallback client (OFF by default).
 * Only invoked when Offline Tier 1 & Tier 2 could not identify a severe stuck screen and the macro
 * explicitly enabled `cloudFallbackEnabled`. Sends a compact 640px JPEG and parses strict JSON.
 */
class CloudVisionFallbackClient(context: Context) {

    private val prefs = context.getSharedPreferences("wjust_ai_cloud_prefs", Context.MODE_PRIVATE)
    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var lastCallEpochMs: Long = 0L

    fun loadSettings(): CloudVisionSettings {
        val provName = prefs.getString("provider", CloudVisionProvider.OFF.name).orEmpty()
        val provider = CloudVisionProvider.entries.firstOrNull { it.name == provName } ?: CloudVisionProvider.OFF
        return CloudVisionSettings(
            provider = provider,
            apiKey = prefs.getString("api_key", "").orEmpty().trim(),
            modelName = prefs.getString("model", defaultModelFor(provider)).orEmpty().ifBlank { defaultModelFor(provider) },
            baseUrl = prefs.getString("base_url", "https://api.openai.com/v1").orEmpty().ifBlank { "https://api.openai.com/v1" },
            cooldownSec = prefs.getInt("cooldown_sec", 90).coerceIn(15, 3600)
        )
    }

    fun saveSettings(settings: CloudVisionSettings) {
        prefs.edit()
            .putString("provider", settings.provider.name)
            .putString("api_key", settings.apiKey.trim())
            .putString("model", settings.modelName.trim())
            .putString("base_url", settings.baseUrl.trim())
            .putInt("cooldown_sec", settings.cooldownSec.coerceIn(15, 3600))
            .apply()
    }

    fun diagnoseIfAllowed(
        frame: Frame,
        actionLabel: String,
        foregroundPackage: String,
        macroCooldownSec: Int
    ): AiScreenDiagnosis? {
        val cfg = loadSettings()
        if (!cfg.isConfigured) return null

        val now = System.currentTimeMillis()
        val effCooldownMs = maxOf(cfg.cooldownSec, macroCooldownSec).coerceIn(15, 3600) * 1000L
        if (now - lastCallEpochMs < effCooldownMs) return null
        lastCallEpochMs = now

        val (jpegB64, scaledW, scaledH) = encodeScaledJpegBase64(frame) ?: return null
        val prompt = buildPrompt(frame.width, frame.height, scaledW, scaledH, actionLabel, foregroundPackage)

        val rawText = when (cfg.provider) {
            CloudVisionProvider.GEMINI -> callGemini(cfg, prompt, jpegB64)
            CloudVisionProvider.OPENAI_COMPAT -> callOpenAiCompat(cfg, prompt, jpegB64)
            CloudVisionProvider.OFF -> null
        } ?: return null

        return parseDiagnosisJson(rawText, frame.width, frame.height)
    }

    private fun buildPrompt(
        origW: Int,
        origH: Int,
        imgW: Int,
        imgH: Int,
        actionLabel: String,
        foregroundPackage: String
    ): String = """
        You are an Android game automation error diagnostician.
        The macro got stuck during action: "$actionLabel" (foreground app: "$foregroundPackage").
        Original screen size: ${origW}x${origH} px (attached image scaled to ${imgW}x${imgH}).
        Reply ONLY with valid JSON (no markdown, no explanation outside JSON):
        {
          "errorType": "NONE|VISUAL_DEADLOCK|SCREEN_FROZEN|POPUP_OBSTRUCTION|NETWORK_ERROR|MAINTENANCE|APP_CRASHED_TO_HOME|UNEXPECTED_SCREEN",
          "confidence": 0.0-1.0,
          "headline": "Short Indonesian summary <= 80 chars",
          "details": "Short Indonesian reason <= 140 chars",
          "recoveryKind": "NONE|CLICK_POINT|PRESS_BACK|WAIT_RETRY|RELAUNCH_APP|FORCE_STOP_AND_RELAUNCH",
          "x": 0..${origW - 1},
          "y": 0..${origH - 1},
          "waitMs": 1000,
          "label": "Short button label"
        }
        Use original screen pixel coordinates (${origW}x${origH}) for x and y when recoveryKind is CLICK_POINT.
        NEVER suggest clicking purchase/shop/delete buttons. Prefer closing popups (X/Skip/Close) or clicking Retry.
    """.trimIndent()

    private fun callGemini(cfg: CloudVisionSettings, prompt: String, jpegB64: String): String? {
        val model = cfg.modelName.ifBlank { "gemini-2.5-flash" }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${cfg.apiKey}"
        val bodyObj = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", prompt) })
                        add(buildJsonObject {
                            put("inline_data", buildJsonObject {
                                put("mime_type", "image/jpeg")
                                put("data", jpegB64)
                            })
                        })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.1)
                put("responseMimeType", "application/json")
            })
        }
        val req = Request.Builder()
            .url(url)
            .post(bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    AiPluginDiagnosticsLog.record("Cloud Gemini HTTP ${resp.code}")
                    return null
                }
                val raw = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(raw).jsonObject
                root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("content")?.jsonObject
                    ?.get("parts")?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("text")?.jsonPrimitive?.contentOrNull
            }
        }.onFailure {
            AiPluginDiagnosticsLog.record("Cloud Gemini gagal: ${it.message}")
        }.getOrNull()
    }

    private fun callOpenAiCompat(cfg: CloudVisionSettings, prompt: String, jpegB64: String): String? {
        val base = cfg.baseUrl.trimEnd('/')
        val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
        val model = cfg.modelName.ifBlank { "gpt-4o-mini" }
        val bodyObj = buildJsonObject {
            put("model", model)
            put("temperature", 0.1)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", prompt)
                        })
                        add(buildJsonObject {
                            put("type", "image_url")
                            put("image_url", buildJsonObject {
                                put("url", "data:image/jpeg;base64,$jpegB64")
                            })
                        })
                    })
                })
            })
        }
        val req = Request.Builder()
            .url(url)
            .addHeader("Authorization", "Bearer ${cfg.apiKey}")
            .post(bodyObj.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    AiPluginDiagnosticsLog.record("Cloud OpenAI HTTP ${resp.code}")
                    return null
                }
                val raw = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(raw).jsonObject
                root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("message")?.jsonObject
                    ?.get("content")?.jsonPrimitive?.contentOrNull
            }
        }.onFailure {
            AiPluginDiagnosticsLog.record("Cloud OpenAI gagal: ${it.message}")
        }.getOrNull()
    }

    @Serializable
    private data class CloudDiagnosisDto(
        val errorType: String = "NONE",
        val confidence: Float = 0.75f,
        val headline: String = "",
        val details: String = "",
        val recoveryKind: String = "NONE",
        val x: Int = 0,
        val y: Int = 0,
        val waitMs: Long = 1500L,
        val label: String = ""
    )

    internal fun parseDiagnosisJson(raw: String, screenW: Int, screenH: Int): AiScreenDiagnosis? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val dto = runCatching {
            json.decodeFromString<CloudDiagnosisDto>(cleaned.substring(start, end + 1))
        }.getOrNull() ?: return null

        val errType = AiErrorType.entries.firstOrNull { it.name.equals(dto.errorType.trim(), ignoreCase = true) }
            ?: AiErrorType.NONE
        val recKind = AiRecoveryKind.entries.firstOrNull { it.name.equals(dto.recoveryKind.trim(), ignoreCase = true) }
            ?: AiRecoveryKind.NONE

        return AiScreenDiagnosis(
            errorType = errType,
            confidence = dto.confidence.coerceIn(0f, 1f),
            headline = dto.headline.take(100),
            details = dto.details.take(180),
            recovery = AiRecoveryAction(
                kind = recKind,
                x = dto.x.coerceIn(1, (screenW - 1).coerceAtLeast(1)),
                y = dto.y.coerceIn(1, (screenH - 1).coerceAtLeast(1)),
                waitMs = dto.waitMs.coerceIn(500L, 15_000L),
                label = dto.label.take(32)
            ),
            fromCloud = true
        )
    }

    private fun encodeScaledJpegBase64(frame: Frame): Triple<String, Int, Int>? = runCatching {
        val src = Bitmap.createBitmap(frame.pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
        try {
            val maxDim = 640
            val scale = if (maxOf(src.width, src.height) > maxDim) {
                maxDim.toFloat() / maxOf(src.width, src.height).toFloat()
            } else 1f
            val tw = (src.width * scale).toInt().coerceAtLeast(32)
            val th = (src.height * scale).toInt().coerceAtLeast(32)
            val scaled = if (scale < 0.99f) Bitmap.createScaledBitmap(src, tw, th, true) else src
            try {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 65, out)
                Triple(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP), tw, th)
            } finally {
                if (scaled !== src) scaled.recycle()
            }
        } finally {
            src.recycle()
        }
    }.getOrNull()

    companion object {
        fun defaultModelFor(provider: CloudVisionProvider): String = when (provider) {
            CloudVisionProvider.GEMINI -> "gemini-2.5-flash"
            CloudVisionProvider.OPENAI_COMPAT -> "gpt-4o-mini"
            CloudVisionProvider.OFF -> ""
        }
    }
}
