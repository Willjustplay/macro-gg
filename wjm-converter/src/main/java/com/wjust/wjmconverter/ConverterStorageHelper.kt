package com.wjust.wjmconverter

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale

/**
 * Android 7–16 & Redfinger CloudPhone storage helper for scanning `.wjm` inputs and saving
 * converted `.zip` files directly into `Download/WjustMacro/` plus a verified internal share copy.
 */
object ConverterStorageHelper {

    private const val SUBFOLDER = "WjustMacro"

    data class LocalWjmEntry(
        val displayName: String,
        val displayPath: String,
        val sizeBytes: Long,
        val modifiedMs: Long,
        val uri: Uri? = null,
        val file: File? = null
    )

    data class SavedZipEntry(
        val fileName: String,
        val displayPath: String,
        val sizeBytes: Long,
        val modifiedMs: Long,
        val localFile: File,
        val shareUri: Uri
    )

    fun listLocalWjmFiles(context: Context): List<LocalWjmEntry> {
        val entries = ArrayList<LocalWjmEntry>()
        val seen = HashSet<String>()

        fun addUnique(entry: LocalWjmEntry) {
            val key = "${entry.displayName.lowercase(Locale.ROOT)}|${entry.sizeBytes}"
            if (seen.add(key)) entries += entry
        }

        // 1. MediaStore.Downloads on Android 10+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                val projection = arrayOf(
                    MediaStore.Downloads._ID,
                    MediaStore.Downloads.DISPLAY_NAME,
                    MediaStore.Downloads.SIZE,
                    MediaStore.Downloads.DATE_MODIFIED,
                    MediaStore.Downloads.RELATIVE_PATH
                )
                val sortOrder = "${MediaStore.Downloads.DATE_MODIFIED} DESC"
                context.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    projection,
                    null,
                    null,
                    sortOrder
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                    val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                    val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
                    val modCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_MODIFIED)
                    val pathCol = cursor.getColumnIndexOrThrow(MediaStore.Downloads.RELATIVE_PATH)
                    while (cursor.moveToNext()) {
                        val name = cursor.getString(nameCol)?.trim().orEmpty()
                        if (!isWjmFileName(name)) continue
                        val id = cursor.getLong(idCol)
                        val size = cursor.getLong(sizeCol)
                        val modMs = cursor.getLong(modCol) * 1000L
                        val rel = cursor.getString(pathCol)?.trimEnd('/').orEmpty().ifBlank { "Download" }
                        val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                        addUnique(
                            LocalWjmEntry(
                                displayName = name,
                                displayPath = "$rel/$name",
                                sizeBytes = size,
                                modifiedMs = modMs,
                                uri = uri
                            )
                        )
                    }
                }
            }
        }

        // 2. Public Download/WjustMacro, Download/, Documents/, and app external Downloads
        val candidateDirs = buildList {
            runCatching {
                @Suppress("DEPRECATION")
                val pubDl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                add(File(pubDl, SUBFOLDER) to "Download/$SUBFOLDER")
                add(pubDl to "Download")
            }
            runCatching {
                @Suppress("DEPRECATION")
                val pubDocs = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
                add(File(pubDocs, SUBFOLDER) to "Documents/$SUBFOLDER")
                add(pubDocs to "Documents")
            }
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.let { extDl ->
                add(File(extDl, SUBFOLDER) to "App/Download/$SUBFOLDER")
            }
        }
        for ((dir, label) in candidateDirs) {
            runCatching {
                dir.listFiles { f -> f.isFile && isWjmFileName(f.name) }
                    .orEmpty()
                    .forEach { file ->
                        addUnique(
                            LocalWjmEntry(
                                displayName = file.name,
                                displayPath = "$label/${file.name}",
                                sizeBytes = file.length(),
                                modifiedMs = file.lastModified(),
                                file = file
                            )
                        )
                    }
            }
        }

        return entries.sortedByDescending { it.modifiedMs }
    }

    fun openWjmStream(context: Context, entry: LocalWjmEntry): InputStream? {
        entry.uri?.let { u ->
            runCatching { context.contentResolver.openInputStream(u) }.getOrNull()?.let { return it }
        }
        entry.file?.takeIf { it.exists() && it.canRead() }?.let { f ->
            return f.inputStream()
        }
        return null
    }

    fun resolveDisplayName(context: Context, uri: Uri): String {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)?.trim()
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.trim().orEmpty().ifBlank { "macro.wjm" }
    }

    /**
     * Saves converted `.zip` bytes to both the app's verified history folder (for instant Sharing /
     * Save-As) and `Download/WjustMacro/<outputFileName>` so Wjust macro can import it directly via
     * "Impor dr Download".
     */
    fun saveConvertedZip(context: Context, outputFileName: String, zipBytes: ByteArray): SavedZipEntry {
        val safeName = WjmZipConverter.deriveZipFileName(outputFileName)

        // Always keep a verified internal copy so Share / Save-As works even on scoped storage devices
        val archiveDir = ConvertedZipProvider.convertedDir(context)
        val localFile = File(archiveDir, safeName)
        FileOutputStream(localFile).use { out ->
            out.write(zipBytes)
            out.flush()
        }
        runCatching {
            archiveDir.listFiles()
                ?.sortedByDescending { it.lastModified() }
                ?.drop(50)
                ?.forEach { it.delete() }
        }

        val savedPath = publishToDownloads(context, safeName, zipBytes)
        return SavedZipEntry(
            fileName = safeName,
            displayPath = savedPath,
            sizeBytes = localFile.length(),
            modifiedMs = localFile.lastModified(),
            localFile = localFile,
            shareUri = ConvertedZipProvider.buildShareUri(safeName)
        )
    }

    private fun publishToDownloads(context: Context, fileName: String, zipBytes: ByteArray): String {
        // Tier 1: Android 10+ MediaStore.Downloads -> /sdcard/Download/WjustMacro/<fileName>
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val msPath = runCatching {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: error("MediaStore unavailable")
                try {
                    resolver.openOutputStream(itemUri)?.use { out ->
                        out.write(zipBytes)
                        out.flush()
                    } ?: error("Cannot open MediaStore output stream")
                    resolver.update(
                        itemUri,
                        ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) },
                        null,
                        null
                    )
                    val actualName = resolveDisplayName(context, itemUri)
                    "Download/$SUBFOLDER/$actualName"
                } catch (t: Throwable) {
                    runCatching { resolver.delete(itemUri, null, null) }
                    throw t
                }
            }.getOrNull()
            if (msPath != null) return msPath
        }

        // Tier 2: Direct public /sdcard/Download/WjustMacro/<fileName>
        val pubOk = runCatching {
            @Suppress("DEPRECATION")
            val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val targetDir = File(dl, SUBFOLDER).apply { mkdirs() }
            FileOutputStream(File(targetDir, fileName)).use { out ->
                out.write(zipBytes)
                out.flush()
            }
        }.isSuccess
        if (pubOk) return "Download/$SUBFOLDER/$fileName"

        // Tier 3: Always-writable app external Downloads folder
        val extBase = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        val targetDir = File(extBase, SUBFOLDER).apply { mkdirs() }
        runCatching {
            FileOutputStream(File(targetDir, fileName)).use { out ->
                out.write(zipBytes)
                out.flush()
            }
        }
        return "Android/data/${context.packageName}/files/Download/$SUBFOLDER/$fileName"
    }

    fun listConvertedZips(context: Context): List<SavedZipEntry> {
        val dir = ConvertedZipProvider.convertedDir(context)
        return dir.listFiles { f -> f.isFile && f.name.lowercase(Locale.ROOT).endsWith(".zip") }
            .orEmpty()
            .sortedByDescending { it.lastModified() }
            .map { f ->
                SavedZipEntry(
                    fileName = f.name,
                    displayPath = "Download/$SUBFOLDER/${f.name}",
                    sizeBytes = f.length(),
                    modifiedMs = f.lastModified(),
                    localFile = f,
                    shareUri = ConvertedZipProvider.buildShareUri(f.name)
                )
            }
    }

    fun deleteLocalHistoryCopy(entry: SavedZipEntry): Boolean =
        runCatching { entry.localFile.delete() }.getOrDefault(false)

    private fun isWjmFileName(name: String): Boolean =
        name.trim().lowercase(Locale.ROOT).endsWith(".wjm")
}
