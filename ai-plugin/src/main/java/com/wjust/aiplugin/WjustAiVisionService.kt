package com.wjust.aiplugin

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.SharedMemory
import com.example.data.AiMatchCandidate
import com.example.data.AiPluginConfig
import com.example.data.AiPluginStatus
import com.example.data.VisionAiProtocol
import com.example.vision.Frame
import com.example.vision.OcrBlock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.nio.ByteOrder

/**
 * Isolated Bound Service hosted inside `Wjust-AI-Plugin.apk` (`com.wjust.aiplugin`).
 * Accepts high-speed frame transfers over Android `SharedMemory` (API 27+) or `ParcelFileDescriptor`
 * (API 24–26) from authorized Wjust host apps (`Wjust macro` & `Wjust Player`).
 */
class WjustAiVisionService : Service() {

    private lateinit var packStore: WjaiPackStore
    private lateinit var cloudClient: CloudVisionFallbackClient
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override fun onCreate() {
        super.onCreate()
        packStore = WjaiPackStore(applicationContext).also { it.reloadAll() }
        cloudClient = CloudVisionFallbackClient(applicationContext)
        AiPluginDiagnosticsLog.record("🤖 Layanan Wjust Vision AI dimulai (${packStore.listManifests().size} pack aktif).")
    }

    override fun onBind(intent: Intent?): IBinder = serviceBinder

    private fun isCallerAuthorized(): Boolean {
        val uid = Binder.getCallingUid()
        if (uid == android.os.Process.myUid()) return true
        val pkgs = packageManager.getPackagesForUid(uid) ?: return false
        return pkgs.any { it in VisionAiProtocol.ALLOWED_HOST_PACKAGES }
    }

    private val serviceBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(VisionAiProtocol.INTERFACE_DESCRIPTOR)
                return true
            }
            if (!isCallerAuthorized()) {
                throw SecurityException("Caller tidak diizinkan mengakses Wjust Vision AI Plugin.")
            }

            return when (code) {
                VisionAiProtocol.TX_GET_STATUS -> {
                    data.enforceInterface(VisionAiProtocol.INTERFACE_DESCRIPTOR)
                    val cloudCfg = cloudClient.loadSettings()
                    val status = AiPluginStatus(
                        installed = true,
                        connected = true,
                        pluginVersion = "1.0.0",
                        protocolVersion = VisionAiProtocol.PROTOCOL_VERSION,
                        loadedPacks = packStore.listManifests(),
                        cloudConfigured = cloudCfg.isConfigured,
                        cloudProvider = cloudCfg.provider.label
                    )
                    reply?.writeNoException()
                    reply?.writeString(json.encodeToString(status))
                    true
                }

                VisionAiProtocol.TX_LIST_PACKS -> {
                    data.enforceInterface(VisionAiProtocol.INTERFACE_DESCRIPTOR)
                    packStore.reloadAll()
                    reply?.writeNoException()
                    reply?.writeString(json.encodeToString(packStore.listManifests()))
                    true
                }

                VisionAiProtocol.TX_REFINE_IMAGE_MATCH -> {
                    data.enforceInterface(VisionAiProtocol.INTERFACE_DESCRIPTOR)
                    val startedMs = System.currentTimeMillis()
                    val frameW = data.readInt()
                    val frameH = data.readInt()
                    val framePixels = readIntArrayFromTransport(data, frameW * frameH)
                    val tplW = data.readInt()
                    val tplH = data.readInt()
                    val tplPixels = readIntArrayFromTransport(data, tplW * tplH)
                    val candidatesJson = data.readString().orEmpty()
                    val threshold = data.readDouble()
                    val configJson = data.readString().orEmpty()
                    val fgPkg = data.readString().orEmpty()

                    val resultJson = if (framePixels != null && tplPixels != null && frameW > 0 && frameH > 0 && tplW > 0 && tplH > 0) {
                        val candidates = runCatching { json.decodeFromString<List<AiMatchCandidate>>(candidatesJson) }.getOrDefault(emptyList())
                        val cfg = runCatching { json.decodeFromString<AiPluginConfig>(configJson) }.getOrDefault(AiPluginConfig())
                        val bundle = packStore.resolveBundleFor(fgPkg, cfg.activePackId)
                        val verdict = OfflineImageAiEngine.evaluateCandidates(
                            frame = Frame(frameW, frameH, framePixels),
                            templateFrame = Frame(tplW, tplH, tplPixels),
                            candidates = candidates,
                            requestedThreshold = threshold,
                            config = cfg,
                            tuning = bundle.tuning
                        )
                        val elapsed = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
                        AiPluginDiagnosticsLog.record(
                            "🎯 Image AI (${elapsed}ms): ${if (verdict.accepted) "COCOK" else "TOLAK"} ${(verdict.aiScore * 100).toInt()}% — ${verdict.reason}"
                        )
                        json.encodeToString(verdict)
                    } else ""

                    reply?.writeNoException()
                    reply?.writeString(resultJson)
                    true
                }

                VisionAiProtocol.TX_DIAGNOSE_ERROR -> {
                    data.enforceInterface(VisionAiProtocol.INTERFACE_DESCRIPTOR)
                    val startedMs = System.currentTimeMillis()
                    val frameW = data.readInt()
                    val frameH = data.readInt()
                    val framePixels = readIntArrayFromTransport(data, frameW * frameH)
                    val ocrJson = data.readString().orEmpty()
                    val fgPkg = data.readString().orEmpty()
                    val expectedPkg = data.readString().orEmpty()
                    val actionLabel = data.readString().orEmpty()
                    val unchangedFrames = data.readInt()
                    val configJson = data.readString().orEmpty()
                    val allowCloud = data.readInt() != 0

                    val resultJson = if (framePixels != null && frameW > 0 && frameH > 0) {
                        val frame = Frame(frameW, frameH, framePixels)
                        val ocrItems = runCatching {
                            json.decodeFromString<List<com.example.data.AiOcrItem>>(ocrJson)
                        }.getOrDefault(emptyList())
                        val ocrBlocks = ocrItems.map { OcrBlock(it.text, it.left, it.top, it.right, it.bottom) }
                        val cfg = runCatching { json.decodeFromString<AiPluginConfig>(configJson) }.getOrDefault(AiPluginConfig())
                        val bundle = packStore.resolveBundleFor(expectedPkg.ifBlank { fgPkg }, cfg.activePackId)

                        var diagnosis = OfflineErrorAiEngine.diagnose(
                            frame = frame,
                            ocrBlocks = ocrBlocks,
                            foregroundPackage = fgPkg,
                            expectedPackage = expectedPkg,
                            actionLabel = actionLabel,
                            unchangedFrames = unchangedFrames,
                            config = cfg,
                            rules = bundle.rules,
                            popupTemplates = bundle.popupTemplates
                        )

                        // Optional Tier 3 Cloud Vision BYOK only when offline engine found no specific cause & allowed
                        if (!diagnosis.hasIssue && allowCloud && cfg.cloudFallbackEnabled) {
                            cloudClient.diagnoseIfAllowed(
                                frame = frame,
                                actionLabel = actionLabel,
                                foregroundPackage = fgPkg,
                                macroCooldownSec = cfg.cloudCooldownSec
                            )?.let { cloudDiag ->
                                diagnosis = cloudDiag
                            }
                        }

                        val elapsed = (System.currentTimeMillis() - startedMs).coerceAtLeast(0L)
                        if (diagnosis.hasIssue) {
                            val tag = if (diagnosis.fromCloud) "Cloud" else "Offline"
                            AiPluginDiagnosticsLog.record(
                                "🛡 Error AI [$tag ${elapsed}ms]: ${diagnosis.errorType.label} — ${diagnosis.headline}"
                            )
                        }
                        json.encodeToString(diagnosis)
                    } else ""

                    reply?.writeNoException()
                    reply?.writeString(resultJson)
                    true
                }

                else -> super.onTransact(code, data, reply, flags)
            }
        }
    }

    /**
     * Reads ARGB pixels from either:
     * - transportType 1: inline ByteArray (for small template patches <= 128 KB)
     * - transportType 2: Android `SharedMemory` (API 27+, zero-copy Ashmem)
     * - transportType 3: `ParcelFileDescriptor` (API 24–26 fallback)
     */
    private fun readIntArrayFromTransport(data: Parcel, expectedCount: Int): IntArray? {
        if (expectedCount <= 0 || expectedCount > 16_000_000) return null
        val transportType = data.readInt()
        return when (transportType) {
            1 -> {
                val bytes = data.createByteArray() ?: return null
                if (bytes.size < expectedCount * 4) return null
                val out = IntArray(expectedCount)
                val bb = java.nio.ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                bb.asIntBuffer().get(out)
                out
            }
            2 -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return null
                val shm = SharedMemory.CREATOR.createFromParcel(data)
                try {
                    val buf = shm.mapReadOnly().order(ByteOrder.LITTLE_ENDIAN)
                    try {
                        if (buf.remaining() < expectedCount * 4) return null
                        val out = IntArray(expectedCount)
                        buf.asIntBuffer().get(out)
                        out
                    } finally {
                        SharedMemory.unmap(buf)
                    }
                } finally {
                    shm.close()
                }
            }
            3 -> {
                val pfd = ParcelFileDescriptor.CREATOR.createFromParcel(data)
                try {
                    ParcelFileDescriptor.AutoCloseInputStream(pfd).use { ins ->
                        val raw = DataInputStream(ins).let { dis ->
                            val b = ByteArray(expectedCount * 4)
                            dis.readFully(b)
                            b
                        }
                        val out = IntArray(expectedCount)
                        java.nio.ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(out)
                        out
                    }
                } catch (_: Throwable) {
                    null
                }
            }
            else -> null
        }
    }
}
