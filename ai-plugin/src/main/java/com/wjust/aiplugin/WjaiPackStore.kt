package com.wjust.aiplugin

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import com.example.data.WjaiErrorRule
import com.example.data.WjaiPack
import com.example.data.WjaiPackManifest
import com.example.data.WjaiTuning
import com.example.vision.Frame
import com.example.vision.LoadedWjaiPack
import com.example.vision.PreparedTemplate
import com.example.vision.WjaiPackCodec
import java.io.ByteArrayInputStream
import java.io.File
import java.io.OutputStream

/**
 * Manages built-in and user-imported `.wjai` game packs inside `Wjust-AI-Plugin`'s private storage.
 */
class WjaiPackStore(private val context: Context) {

    data class ActivePackBundle(
        val rules: List<WjaiErrorRule>,
        val tuning: WjaiTuning,
        val popupTemplates: List<PreparedTemplate>,
        val packIds: List<String>
    )

    private val packsDir: File = File(context.filesDir, "wjai_packs").apply { mkdirs() }
    private val loadedCache = LinkedHashMap<String, Pair<LoadedWjaiPack, List<PreparedTemplate>>>()

    @Synchronized
    fun reloadAll() {
        loadedCache.clear()
        val builtIn = LoadedWjaiPack(pack = WjaiPackCodec.defaultUniversalPack())
        loadedCache[builtIn.pack.manifest.id] = builtIn to emptyList()

        packsDir.listFiles { f -> f.isFile && f.name.endsWith(".wjai", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                runCatching {
                    file.inputStream().use { ins ->
                        val decoded = WjaiPackCodec.decode(ins, verifyIntegrity = true)
                        val tpls = decodePopupTemplates(decoded.popupTemplatePngs)
                        loadedCache[decoded.pack.manifest.id] = decoded to tpls
                    }
                }.onFailure { err ->
                    AiPluginDiagnosticsLog.record("Gagal memuat pack '${file.name}': ${err.message}")
                }
            }
    }

    @Synchronized
    fun listManifests(): List<WjaiPackManifest> {
        if (loadedCache.isEmpty()) reloadAll()
        return loadedCache.values.map { it.first.pack.manifest }
    }

    @Synchronized
    fun importFromUri(uri: Uri): WjaiPackManifest {
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalArgumentException("Tidak dapat membaca file .wjai dari URI.")
        val decoded = WjaiPackCodec.decode(ByteArrayInputStream(rawBytes), verifyIntegrity = true)
        val safeId = decoded.pack.manifest.id
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .ifBlank { "pack_${System.currentTimeMillis()}" }
        val targetFile = File(packsDir, "$safeId.wjai")
        targetFile.writeBytes(rawBytes)
        val tpls = decodePopupTemplates(decoded.popupTemplatePngs)
        loadedCache[decoded.pack.manifest.id] = decoded to tpls
        AiPluginDiagnosticsLog.record("📥 Pack '${decoded.pack.manifest.name}' (${decoded.pack.rules.size} aturan) berhasil diimpor.")
        return decoded.pack.manifest
    }

    @Synchronized
    fun deleteCustomPack(packId: String): Boolean {
        if (packId == WjaiPackCodec.defaultUniversalPack().manifest.id) return false
        val safeId = packId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val f = File(packsDir, "$safeId.wjai")
        val deleted = if (f.exists()) f.delete() else false
        loadedCache.remove(packId)
        if (deleted) {
            AiPluginDiagnosticsLog.record("🗑 Pack '$packId' dihapus.")
        }
        return deleted
    }

    fun exportUniversalTemplatePack(output: OutputStream) {
        val samplePack: WjaiPack = WjaiPackCodec.defaultUniversalPack()
        WjaiPackCodec.encode(samplePack, output)
    }

    @Synchronized
    fun resolveBundleFor(foregroundPackage: String, preferredPackId: String): ActivePackBundle {
        if (loadedCache.isEmpty()) reloadAll()
        val chosen = ArrayList<Pair<LoadedWjaiPack, List<PreparedTemplate>>>()

        // 1. Explicitly requested pack first
        if (preferredPackId.isNotBlank()) {
            loadedCache[preferredPackId]?.let { chosen += it }
        }
        // 2. Game-specific packs targeting foregroundPackage
        if (foregroundPackage.isNotBlank()) {
            loadedCache.values.forEach { entry ->
                val m = entry.first.pack.manifest
                if (m.id != preferredPackId && m.targetPackages.any { it.equals(foregroundPackage, ignoreCase = true) }) {
                    chosen += entry
                }
            }
        }
        // 3. Universal pack always acts as base fallback
        loadedCache[WjaiPackCodec.defaultUniversalPack().manifest.id]?.let { univ ->
            if (chosen.none { it.first.pack.manifest.id == univ.first.pack.manifest.id }) {
                chosen += univ
            }
        }

        val tuning = chosen.firstOrNull()?.first?.pack?.tuning ?: WjaiTuning()
        val rules = chosen.flatMap { it.first.pack.rules }
            .distinctBy { it.id }
            .sortedByDescending { it.priority }
        val templates = chosen.flatMap { it.second }
        val ids = chosen.map { it.first.pack.manifest.id }
        return ActivePackBundle(rules = rules, tuning = tuning, popupTemplates = templates, packIds = ids)
    }

    private fun decodePopupTemplates(pngs: Map<String, ByteArray>): List<PreparedTemplate> {
        if (pngs.isEmpty()) return emptyList()
        val out = ArrayList<PreparedTemplate>(pngs.size)
        for ((name, bytes) in pngs) {
            runCatching {
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching
                try {
                    val pixels = IntArray(bmp.width * bmp.height)
                    bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
                    out += PreparedTemplate(name, Frame(bmp.width, bmp.height, pixels))
                } finally {
                    bmp.recycle()
                }
            }
        }
        return out
    }
}
