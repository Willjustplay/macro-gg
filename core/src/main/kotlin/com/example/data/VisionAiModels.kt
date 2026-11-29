package com.example.data

import kotlinx.serialization.Serializable

/**
 * Shared IPC constants and package identifiers for the standalone **Wjust Vision AI Plugin**
 * (`Wjust-AI-Plugin.apk`, package `com.wjust.aiplugin`) and portable `.wjai` game pack files.
 */
object VisionAiProtocol {
    const val PLUGIN_PACKAGE = "com.wjust.aiplugin"
    const val ACTION_BIND_SERVICE = "com.wjust.aiplugin.ACTION_BIND_VISION_AI"
    const val ACTION_OPEN_SETTINGS = "com.wjust.aiplugin.ACTION_OPEN_SETTINGS"
    const val ACTION_IMPORT_PACK = "com.wjust.aiplugin.ACTION_IMPORT_PACK"
    const val EXTRA_PACK_URI = "extra_pack_uri"
    const val PROTOCOL_VERSION = 1

    const val INTERFACE_DESCRIPTOR = "com.wjust.aiplugin.IWjustVisionAiService"
    const val TX_GET_STATUS = 1
    const val TX_REFINE_IMAGE_MATCH = 2
    const val TX_DIAGNOSE_ERROR = 3
    const val TX_LIST_PACKS = 4

    /** Allowed host apps that may bind to the Vision AI Plugin service. */
    val ALLOWED_HOST_PACKAGES: Set<String> = setOf(
        "com.aistudio.taplua.kxmzqr",
        "com.willjustplay.wjustplayer"
    )
}

/**
 * Per-macro configuration for the optional external **Wjust Vision AI Plugin** (`Wjust-AI-Plugin.apk`)
 * and imported `.wjai` game packs. Safe default (`enabled = false`) keeps legacy macros 100% unchanged.
 */
@Serializable
data class AiPluginConfig(
    /** Master switch enabling external AI Vision assistance for this macro. */
    val enabled: Boolean = false,
    /** Tier 2 AI refinement when Tier 1 NCC fails or scores in the uncertain band (0.50..threshold). */
    val enhanceImageDetection: Boolean = true,
    /** Verify Tier 1 matches are not grayed-out / cooldown / disabled buttons before clicking. */
    val guardDisabledButtons: Boolean = true,
    /** Detect repeated no-change frames (visual deadlock / screen freeze) using fast 64-bit dHash. */
    val detectVisualDeadlock: Boolean = true,
    /** Automatically diagnose & recover from popups (×), network reconnect dialogs, or app crashes. */
    val autoRecoverErrors: Boolean = true,
    /** Consecutive interactive actions with near-identical frames before triggering deadlock diagnosis. */
    val deadlockRepeatThreshold: Int = 4,
    /** Optional Tier 3 Cloud Vision BYOK fallback (configured inside Wjust-AI-Plugin) on severe stuck. */
    val cloudFallbackEnabled: Boolean = false,
    /** Minimum cooldown (seconds) between Cloud Vision fallback calls to keep latency & cost low. */
    val cloudCooldownSec: Int = 90,
    /** Optional specific `.wjai` pack ID to prefer (blank = auto-match by foreground app / universal). */
    val activePackId: String = ""
)

@Serializable
data class AiMatchCandidate(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val nccScore: Double,
    val scale: Double = 1.0
)

@Serializable
data class AiMatchVerdict(
    val accepted: Boolean,
    val aiScore: Double,
    val bestX: Int,
    val bestY: Int,
    val width: Int,
    val height: Int,
    val isDisabledButton: Boolean = false,
    val reason: String = "",
    val suggestedThreshold: Float? = null,
    val fromAiEngine: Boolean = true
)

@Serializable
enum class AiErrorType(val label: String) {
    NONE("Normal"),
    VISUAL_DEADLOCK("Klik Tidak Berefek (Deadlock)"),
    SCREEN_FROZEN("Layar Macet / Freeze"),
    POPUP_OBSTRUCTION("Terhalang Pop-up / Iklan"),
    NETWORK_ERROR("Gangguan Koneksi / Reconnect"),
    MAINTENANCE("Maintenance / Update Server"),
    APP_CRASHED_TO_HOME("Aplikasi Keluar / Crash"),
    UNEXPECTED_SCREEN("Layar Tidak Terduga")
}

@Serializable
enum class AiRecoveryKind(val label: String) {
    NONE("Tidak Ada Tindakan"),
    CLICK_POINT("Klik Tombol Pemulihan"),
    PRESS_BACK("Tekan Tombol Back"),
    WAIT_RETRY("Tunggu & Coba Lagi"),
    RELAUNCH_APP("Buka Ulang Aplikasi Target"),
    FORCE_STOP_AND_RELAUNCH("Paksa Berhenti & Buka Ulang")
}

@Serializable
data class AiRecoveryAction(
    val kind: AiRecoveryKind = AiRecoveryKind.NONE,
    val x: Int = 0,
    val y: Int = 0,
    val waitMs: Long = 1500L,
    val label: String = ""
)

@Serializable
data class AiScreenDiagnosis(
    val errorType: AiErrorType = AiErrorType.NONE,
    val confidence: Float = 0f,
    val headline: String = "",
    val details: String = "",
    val recovery: AiRecoveryAction = AiRecoveryAction(),
    val fromCloud: Boolean = false
) {
    val hasIssue: Boolean get() = errorType != AiErrorType.NONE
}

@Serializable
data class WjaiPackManifest(
    val id: String = "universal-game-v1",
    val name: String = "Universal Game Pack",
    val version: String = "1.0.0",
    val description: String = "Aturan AI deteksi gambar & pemulihan error/pop-up umum (ID & EN).",
    val targetPackages: List<String> = emptyList(),
    val minPluginVersion: Int = 1,
    val sha256: String = ""
)

@Serializable
data class WjaiErrorRule(
    val id: String = newId(),
    val errorType: AiErrorType = AiErrorType.POPUP_OBSTRUCTION,
    /** Case-insensitive OCR keywords that trigger this rule. */
    val keywords: List<String> = emptyList(),
    /** When true, every keyword in [keywords] must appear; when false, any keyword matches. */
    val requireAllKeywords: Boolean = false,
    val recoveryKind: AiRecoveryKind = AiRecoveryKind.CLICK_POINT,
    /** Optional OCR button keywords to locate the click target automatically (e.g. "retry", "coba lagi", "tutup"). */
    val clickKeywords: List<String> = emptyList(),
    val waitMs: Long = 2000L,
    val label: String = "",
    val priority: Int = 10
)

@Serializable
data class WjaiTuning(
    val hogWeight: Float = 0.45f,
    val colorWeight: Float = 0.30f,
    val ssimWeight: Float = 0.25f,
    val disabledSatRatioMin: Float = 0.42f,
    val disabledContrastRatioMin: Float = 0.48f,
    val aiAcceptThreshold: Float = 0.72f,
    val deadlockHammingMax: Int = 2
)

@Serializable
data class WjaiPack(
    val manifest: WjaiPackManifest = WjaiPackManifest(),
    val rules: List<WjaiErrorRule> = emptyList(),
    val tuning: WjaiTuning = WjaiTuning(),
    val popupTemplateNames: List<String> = emptyList(),
    val hasTfliteModel: Boolean = false
)

@Serializable
data class AiOcrItem(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

@Serializable
data class AiPluginStatus(
    val installed: Boolean = false,
    val connected: Boolean = false,
    val pluginVersion: String = "",
    val protocolVersion: Int = 0,
    val loadedPacks: List<WjaiPackManifest> = emptyList(),
    val cloudConfigured: Boolean = false,
    val cloudProvider: String = ""
)
