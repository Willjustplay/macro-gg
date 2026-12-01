package com.wjust.wjmconverter

import com.example.data.MacroBundleCodec
import com.example.data.WjmCrypto
import com.example.data.WjmFormatException
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Pure-Kotlin converter from Wjust encrypted `.wjm` macro bundles back to standard portable `.zip`
 * bundles importable by Wjust macro Studio. Preserves decrypted ZIP bytes bit-for-bit so all
 * target PNG assets, linked sub-macros, icons, and security metadata remain intact.
 */
object WjmZipConverter {

    data class BundleInspection(
        val primaryName: String,
        val macroCount: Int,
        val setCount: Int,
        val imageCount: Int,
        val iconCount: Int,
        val scriptCount: Int,
        val isSingleUse: Boolean
    ) {
        fun summaryText(): String {
            val parts = ArrayList<String>(5)
            if (setCount > 0) parts += "$setCount set"
            if (macroCount > 0) parts += "$macroCount macro"
            if (imageCount > 0) parts += "$imageCount gambar"
            if (iconCount > 0) parts += "$iconCount ikon"
            if (scriptCount > 0) parts += "$scriptCount script"
            val counts = if (parts.isEmpty()) "bundle ZIP valid" else parts.joinToString(" • ")
            val prefix = if (primaryName.isNotBlank()) "$primaryName ($counts)" else counts
            return if (isSingleUse) "$prefix • 1× Impor" else prefix
        }
    }

    data class ConversionResult(
        val outputFileName: String,
        val zipBytes: ByteArray,
        val inspection: BundleInspection
    )

    fun isZipHeader(bytes: ByteArray): Boolean =
        bytes.size >= 2 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte()

    /**
     * Derives a safe `.zip` filename from a `.wjm` source filename (strips path components,
     * sanitizes special characters, and replaces `.wjm` extension with `.zip`).
     */
    fun deriveZipFileName(sourceName: String): String {
        val rawLeaf = sourceName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
        val sanitized = rawLeaf
            .replace(Regex("[^A-Za-z0-9._ -]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim()
        val withoutExt = when {
            sanitized.lowercase(Locale.ROOT).endsWith(".wjm") -> sanitized.dropLast(4)
            sanitized.lowercase(Locale.ROOT).endsWith(".zip") -> sanitized.dropLast(4)
            else -> sanitized
        }.trim().trimStart('.').trimEnd('.').trim()
        val base = withoutExt.ifBlank { "converted_macro" }
        return "$base.zip"
    }

    /**
     * Decrypts and validates a `.wjm` payload, verifies the inner ZIP structure, and returns the
     * exact original `.zip` bytes together with an inspection summary.
     */
    fun convertWjmToZip(wjmBytes: ByteArray, sourceFileName: String = "macro.wjm"): ConversionResult {
        if (wjmBytes.isEmpty()) {
            throw WjmFormatException("File kosong atau tidak dapat dibaca.")
        }
        if (isZipHeader(wjmBytes)) {
            throw WjmFormatException("File ini sudah berformat .zip (bukan file terenkripsi .wjm).")
        }
        val zipBytes = WjmCrypto.decryptZipBytes(wjmBytes)
        if (!isZipHeader(zipBytes)) {
            throw WjmFormatException("Hasil dekripsi bukan arsip .zip yang valid.")
        }

        val inspection = inspectZipBytes(zipBytes)
        return ConversionResult(
            outputFileName = deriveZipFileName(sourceFileName),
            zipBytes = zipBytes,
            inspection = inspection
        )
    }

    private fun inspectZipBytes(zipBytes: ByteArray): BundleInspection {
        // First ensure ZIP stream is structurally readable
        var entryCount = 0
        var fallbackMacros = 0
        var fallbackSets = 0
        var fallbackImages = 0
        var fallbackIcons = 0
        var fallbackScripts = 0
        var hasBundleMeta = false

        try {
            ZipInputStream(zipBytes.inputStream()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory) {
                        entryCount++
                        val name = entry.name
                        when {
                            name == "bundle_meta.json" -> hasBundleMeta = true
                            name == "macro_set.json" || (name.startsWith("macro_sets/") && name.endsWith(".json")) -> fallbackSets++
                            name == "macro.json" ||
                                (name.startsWith("macros/") && name.endsWith(".json")) ||
                                (name.startsWith("linked_macros/") && name.endsWith(".json")) -> fallbackMacros++
                            name.startsWith("scripts/") && name.endsWith(".json") -> fallbackScripts++
                            name.startsWith("macro_icons/") -> fallbackIcons++
                            name.endsWith(".png", ignoreCase = true) ||
                                name.endsWith(".jpg", ignoreCase = true) ||
                                name.endsWith(".jpeg", ignoreCase = true) ||
                                name.endsWith(".webp", ignoreCase = true) -> fallbackImages++
                        }
                    }
                    zis.closeEntry()
                }
            }
        } catch (t: Throwable) {
            throw WjmFormatException("Struktur arsip .zip di dalam file .wjm rusak.", t)
        }

        if (entryCount == 0) {
            throw WjmFormatException("Arsip .zip di dalam file .wjm kosong.")
        }

        val decoded = runCatching { MacroBundleCodec.readBundle(zipBytes.inputStream()) }.getOrNull()
        if (decoded != null) {
            val primary = decoded.macroSets.firstOrNull()?.name?.takeIf { it.isNotBlank() }
                ?: decoded.macros.firstOrNull()?.name?.takeIf { it.isNotBlank() }
                ?: ""
            return BundleInspection(
                primaryName = primary,
                macroCount = decoded.macros.size,
                setCount = decoded.macroSets.size,
                imageCount = decoded.images.size,
                iconCount = decoded.macroIcons.size,
                scriptCount = decoded.scripts.size,
                isSingleUse = decoded.bundleMeta?.singleUseImport == true
            )
        }

        return BundleInspection(
            primaryName = "",
            macroCount = fallbackMacros,
            setCount = fallbackSets,
            imageCount = fallbackImages,
            iconCount = fallbackIcons,
            scriptCount = fallbackScripts,
            isSingleUse = hasBundleMeta
        )
    }
}
