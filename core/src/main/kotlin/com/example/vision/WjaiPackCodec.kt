package com.example.vision

import com.example.data.AiErrorType
import com.example.data.AiRecoveryKind
import com.example.data.WjaiErrorRule
import com.example.data.WjaiPack
import com.example.data.WjaiPackManifest
import com.example.data.WjaiTuning
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Decoded binary payload of an imported `.wjai` Vision AI pack (rules, tuning, optional PNG popup
 * templates, and optional `.tflite` model bytes).
 */
data class LoadedWjaiPack(
    val pack: WjaiPack,
    val popupTemplatePngs: Map<String, ByteArray> = emptyMap(),
    val tfliteModelBytes: ByteArray? = null
)

/**
 * Portable `.wjai` (ZIP) codec and built-in Universal Game AI pack (Indonesian + English).
 * Format:
 * - `manifest.json`       — pack metadata & SHA-256 integrity digest
 * - `error_rules.json`    — prioritized OCR/context error & popup detection rules
 * - `tuning.json`         — HOG / HSV / SSIM / Disabled Guard / Deadlock sensitivity tuning
 * - `popup_templates/<name>.png` (optional) — game-specific close/popup button templates
 * - `models/<name>.tflite`       (optional) — game-specific quantized TFLite model
 */
object WjaiPackCodec {
    const val FILE_EXTENSION = "wjai"
    private const val ENTRY_MANIFEST = "manifest.json"
    private const val ENTRY_RULES = "error_rules.json"
    private const val ENTRY_TUNING = "tuning.json"
    private const val MAX_PACK_BYTES = 32 * 1024 * 1024 // 32 MB safety limit

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun encode(
        pack: WjaiPack,
        output: OutputStream,
        popupTemplatePngs: Map<String, ByteArray> = emptyMap(),
        tfliteModelBytes: ByteArray? = null
    ) {
        val rulesBytes = json.encodeToString(pack.rules).toByteArray(Charsets.UTF_8)
        val tuningBytes = json.encodeToString(pack.tuning).toByteArray(Charsets.UTF_8)
        val digest = computeContentSha256(rulesBytes, tuningBytes, popupTemplatePngs, tfliteModelBytes)
        val cleanManifest = pack.manifest.copy(sha256 = digest)
        val manifestBytes = json.encodeToString(cleanManifest).toByteArray(Charsets.UTF_8)

        ZipOutputStream(output).use { zos ->
            writeZipEntry(zos, ENTRY_MANIFEST, manifestBytes)
            writeZipEntry(zos, ENTRY_RULES, rulesBytes)
            writeZipEntry(zos, ENTRY_TUNING, tuningBytes)
            popupTemplatePngs.entries.sortedBy { it.key }.forEach { (name, bytes) ->
                val cleanName = name.substringAfterLast('/').ifBlank { "popup.png" }
                writeZipEntry(zos, "popup_templates/$cleanName", bytes)
            }
            if (tfliteModelBytes != null && tfliteModelBytes.isNotEmpty()) {
                writeZipEntry(zos, "models/embedder.tflite", tfliteModelBytes)
            }
        }
    }

    fun decode(input: InputStream, verifyIntegrity: Boolean = true): LoadedWjaiPack {
        var manifestBytes: ByteArray? = null
        var rulesBytes: ByteArray? = null
        var tuningBytes: ByteArray? = null
        val popupPngs = LinkedHashMap<String, ByteArray>()
        var modelBytes: ByteArray? = null
        var totalRead = 0

        ZipInputStream(input).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val name = entry.name.replace('\\', '/').trimStart('/')
                    if (!name.contains("..")) {
                        val bytes = readBounded(zis, MAX_PACK_BYTES - totalRead)
                        totalRead += bytes.size
                        when {
                            name == ENTRY_MANIFEST -> manifestBytes = bytes
                            name == ENTRY_RULES -> rulesBytes = bytes
                            name == ENTRY_TUNING -> tuningBytes = bytes
                            name.startsWith("popup_templates/") && name.endsWith(".png", ignoreCase = true) -> {
                                popupPngs[name.substringAfterLast('/')] = bytes
                            }
                            name.startsWith("models/") && name.endsWith(".tflite", ignoreCase = true) -> {
                                if (modelBytes == null) modelBytes = bytes
                            }
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val rawManifest = manifestBytes ?: throw IllegalArgumentException("File .wjai tidak valid: manifest.json tidak ditemukan.")
        val manifest = json.decodeFromString<WjaiPackManifest>(rawManifest.toString(Charsets.UTF_8))
        val rules = rulesBytes?.let { json.decodeFromString<List<WjaiErrorRule>>(it.toString(Charsets.UTF_8)) } ?: emptyList()
        val tuning = tuningBytes?.let { json.decodeFromString<WjaiTuning>(it.toString(Charsets.UTF_8)) } ?: WjaiTuning()

        val rBytes = rulesBytes
        val tBytes = tuningBytes
        val mBytes = modelBytes
        if (verifyIntegrity && manifest.sha256.isNotBlank() && rBytes != null && tBytes != null) {
            val expected = computeContentSha256(rBytes, tBytes, popupPngs, mBytes)
            if (!expected.equals(manifest.sha256, ignoreCase = true)) {
                throw IllegalArgumentException("Integritas file .wjai gagal diverifikasi (SHA-256 tidak cocok).")
            }
        }

        val pack = WjaiPack(
            manifest = manifest,
            rules = rules.sortedByDescending { it.priority },
            tuning = tuning,
            popupTemplateNames = popupPngs.keys.toList(),
            hasTfliteModel = mBytes != null && mBytes.isNotEmpty()
        )
        return LoadedWjaiPack(pack = pack, popupTemplatePngs = popupPngs, tfliteModelBytes = modelBytes)
    }

    /** Built-in universal pack covering Indonesian & English game errors, disconnects, and popups. */
    fun defaultUniversalPack(): WjaiPack = WjaiPack(
        manifest = WjaiPackManifest(
            id = "universal-game-v1",
            name = "Universal Game AI Pack (ID & EN)",
            version = "1.0.0",
            description = "Deteksi otomatis koneksi putus/reconnect, maintenance, pop-up iklan/promo, dan crash aplikasi.",
            targetPackages = emptyList(),
            minPluginVersion = 1
        ),
        rules = listOf(
            WjaiErrorRule(
                id = "univ_maintenance",
                errorType = AiErrorType.MAINTENANCE,
                keywords = listOf(
                    "maintenance", "pemeliharaan", "server sedang diperbaiki",
                    "under maintenance", "server update", "pembaruan wajib"
                ),
                recoveryKind = AiRecoveryKind.WAIT_RETRY,
                waitMs = 15_000L,
                label = "Server sedang maintenance — tunggu sebelum coba lagi",
                priority = 95
            ),
            WjaiErrorRule(
                id = "univ_network_retry",
                errorType = AiErrorType.NETWORK_ERROR,
                keywords = listOf(
                    "connection lost", "koneksi terputus", "network error", "kesalahan jaringan",
                    "reconnect", "menghubungkan kembali", "failed to connect", "gagal terhubung",
                    "no internet", "tidak ada koneksi", "timeout", "terputus dari server",
                    "reload game", "muat ulang"
                ),
                recoveryKind = AiRecoveryKind.CLICK_POINT,
                clickKeywords = listOf("retry", "coba lagi", "reconnect", "reload", "muat ulang", "ok", "confirm", "oke"),
                waitMs = 3000L,
                label = "Gangguan koneksi — klik Retry / Coba Lagi",
                priority = 90
            ),
            WjaiErrorRule(
                id = "univ_session_login",
                errorType = AiErrorType.NETWORK_ERROR,
                keywords = listOf(
                    "another device", "perangkat lain", "session expired", "sesi berakhir",
                    "logged in elsewhere", "login expired"
                ),
                recoveryKind = AiRecoveryKind.WAIT_RETRY,
                waitMs = 8000L,
                label = "Sesi terputus / login perangkat lain",
                priority = 85
            ),
            WjaiErrorRule(
                id = "univ_anr_crash",
                errorType = AiErrorType.APP_CRASHED_TO_HOME,
                keywords = listOf(
                    "isn't responding", "tidak menanggapi", "keeps stopping", "terus berhenti",
                    "has stopped", "telah berhenti"
                ),
                recoveryKind = AiRecoveryKind.FORCE_STOP_AND_RELAUNCH,
                waitMs = 2000L,
                label = "Dialog Force Close / ANR — buka ulang aplikasi",
                priority = 92
            ),
            WjaiErrorRule(
                id = "univ_popup_skip_close",
                errorType = AiErrorType.POPUP_OBSTRUCTION,
                keywords = listOf(
                    "special offer", "penawaran spesial", "promo", "limited time", "waktu terbatas",
                    "rate us", "beri nilai", "watch ad", "tonton iklan", "iklan",
                    "skip ad", "lewati iklan", "no thanks", "lain kali", "nanti saja",
                    "daily bonus", "promo spesial", "beli sekarang", "top up"
                ),
                recoveryKind = AiRecoveryKind.CLICK_POINT,
                clickKeywords = listOf("skip", "lewati", "close", "tutup", "no thanks", "lain kali", "nanti", "later", "cancel", "batal", "x"),
                waitMs = 800L,
                label = "Pop-up / iklan menghalangi layar — tutup otomatis",
                priority = 70
            )
        ),
        tuning = WjaiTuning()
    )

    private fun writeZipEntry(zos: ZipOutputStream, name: String, data: ByteArray) {
        zos.putNextEntry(ZipEntry(name))
        zos.write(data)
        zos.closeEntry()
    }

    private fun readBounded(input: InputStream, maxRemaining: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var readTotal = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            readTotal += n
            if (readTotal > maxRemaining) {
                throw IllegalArgumentException("Ukuran file .wjai melebihi batas aman 32 MB.")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun computeContentSha256(
        rulesBytes: ByteArray,
        tuningBytes: ByteArray,
        popupPngs: Map<String, ByteArray>,
        modelBytes: ByteArray?
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(rulesBytes)
        md.update(tuningBytes)
        popupPngs.entries.sortedBy { it.key }.forEach { (k, v) ->
            md.update(k.toByteArray(Charsets.UTF_8))
            md.update(v)
        }
        if (modelBytes != null) {
            md.update(modelBytes)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
