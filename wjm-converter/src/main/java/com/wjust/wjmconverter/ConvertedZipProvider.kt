package com.wjust.wjmconverter

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Read-only internal ContentProvider that lets converted `.zip` files stored inside the converter's
 * verified history folder be shared directly to Wjust macro, WhatsApp, Telegram, or file managers.
 */
class ConvertedZipProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "application/zip"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols)
        val ctx = context ?: return cursor
        val file = resolveFile(ctx, uri)
        val name = file?.name ?: uri.lastPathSegment.orEmpty().ifBlank { "converted_macro.zip" }
        val size = file?.length() ?: 0L
        val row = Array<Any?>(cols.size) { i ->
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> name
                OpenableColumns.SIZE -> size
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = context ?: throw FileNotFoundException("Context unavailable")
        val file = resolveFile(ctx, uri) ?: throw FileNotFoundException("Converted zip not found: $uri")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun resolveFile(ctx: Context, uri: Uri): File? {
        val leaf = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast('\\')?.trim().orEmpty()
        if (leaf.isBlank() || leaf == "." || leaf == "..") return null
        val dir = convertedDir(ctx)
        val candidate = File(dir, leaf)
        return if (candidate.parentFile?.canonicalPath == dir.canonicalPath && candidate.isFile) {
            candidate
        } else {
            null
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "com.wjust.wjmconverter.provider"

        fun convertedDir(ctx: Context): File =
            File(ctx.filesDir, "converted_zips").apply { mkdirs() }

        fun buildShareUri(fileName: String): Uri =
            Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("zip")
                .appendPath(fileName)
                .build()
    }
}
