package com.wjust.wjmconverter

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Standalone lightweight Android utility APK (`Wjust WJM Converter`) that converts AES-256-GCM
 * encrypted `.wjm` Wjust Player macro bundles back into standard editable `.zip` bundles for
 * Wjust macro Studio — 100% offline, supporting SAF picker, multi-select, batch Download folder
 * scan (Redfinger / CloudPhone safe), Share/Open-With intents, and direct `Download/WjustMacro/`
 * output.
 */
class ConverterMainActivity : Activity() {

    private companion object {
        const val REQ_PICK_WJM = 8401
        const val REQ_SAVE_ZIP_AS = 8402
        const val REQ_STORAGE_PERM = 8403
    }

    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var statusCard: LinearLayout
    private lateinit var statusTitleView: TextView
    private lateinit var statusDetailView: TextView
    private lateinit var permissionBtn: TextView
    private lateinit var wjmCountLabel: TextView
    private lateinit var convertAllBtn: TextView
    private lateinit var wjmListContainer: LinearLayout
    private lateinit var zipCountLabel: TextView
    private lateinit var zipListContainer: LinearLayout

    private var cachedWjmFiles: List<ConverterStorageHelper.LocalWjmEntry> = emptyList()
    private var pendingSaveAsEntry: ConverterStorageHelper.SavedZipEntry? = null
    private var isConverting: Boolean = false

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * d).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        refreshAllLists()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        updateStoragePermissionButton()
        refreshAllLists()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#080E1A"))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }

        root.setOnApplyWindowInsetsListener { v, insets ->
            val left: Int
            val top: Int
            val right: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val ins = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                left = ins.left; top = ins.top; right = ins.right; bottom = ins.bottom
            } else {
                @Suppress("DEPRECATION")
                left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                right = insets.systemWindowInsetRight
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            v.setPadding(dp(16) + left, dp(16) + top, dp(16) + right, dp(24) + bottom)
            insets
        }

        // Header
        root.addView(TextView(this).apply {
            text = "Wjust WJM Converter"
            setTextColor(Color.WHITE)
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "Konversi .wjm (Wjust Player) → .zip (Wjust macro) • 100% Offline"
            setTextColor(Color.parseColor("#2DD4BF"))
            textSize = 12f
            setPadding(0, dp(3), 0, dp(14))
        })

        // Primary action card
        val actionCard = makeCard("#101B33", "#1E3A5F")
        actionCard.addView(TextView(this).apply {
            text = "Pilih satu atau beberapa file .wjm untuk diubah kembali menjadi .zip utuh (lengkap dengan gambar & sub-macro). Hasil otomatis tersimpan ke Download/WjustMacro/."
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 12f
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, 0, 0, dp(12))
        })

        val pickBtn = makeButton(
            label = "📂  Pilih File .wjm",
            bgHex = "#0D9488",
            textHex = "#FFFFFF",
            large = true
        ) { launchWjmPicker() }
        actionCard.addView(pickBtn)

        permissionBtn = makeButton(
            label = "🔑  Izinkan Akses Folder Download (Scan Otomatis)",
            bgHex = "#1E293B",
            textHex = "#38BDF8",
            large = false
        ) { requestLegacyStoragePermission() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        actionCard.addView(permissionBtn)
        root.addView(actionCard)

        // Status feedback card (initially hidden until first conversion or error)
        statusCard = makeCard("#0D2622", "#10B981").apply {
            visibility = View.GONE
        }
        statusTitleView = TextView(this).apply {
            setTextColor(Color.parseColor("#34D399"))
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
        }
        statusDetailView = TextView(this).apply {
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 12f
            setPadding(0, dp(4), 0, 0)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        statusCard.addView(statusTitleView)
        statusCard.addView(statusDetailView)
        root.addView(statusCard)

        // Section 1: Auto-detected .wjm files in Download/
        val wjmHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(8)
            }
        }
        wjmCountLabel = TextView(this).apply {
            text = "File .wjm di Download (0)"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        wjmHeader.addView(wjmCountLabel)

        convertAllBtn = makePill("Konversi Semua", "#0284C7", "#FFFFFF") {
            convertAllDetectedWjm()
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) }
        }
        wjmHeader.addView(convertAllBtn)
        wjmHeader.addView(makePill("Segarkan", "#1E293B", "#94A3B8") { refreshAllLists() })
        root.addView(wjmHeader)

        wjmListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(wjmListContainer)

        // Section 2: Converted .zip results
        val zipHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(14)
                bottomMargin = dp(8)
            }
        }
        zipCountLabel = TextView(this).apply {
            text = "Hasil Konversi .zip (0)"
            setTextColor(Color.WHITE)
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        zipHeader.addView(zipCountLabel)
        root.addView(zipHeader)

        zipListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(zipListContainer)

        scroll.addView(root)
        setContentView(scroll)
        updateStoragePermissionButton()
    }

    private fun updateStoragePermissionButton() {
        val needsPerm = Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2 &&
            checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        permissionBtn.visibility = if (needsPerm) View.VISIBLE else View.GONE
    }

    private fun requestLegacyStoragePermission() {
        val perms = buildList {
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
        if (perms.isNotEmpty()) {
            requestPermissions(perms.toTypedArray(), REQ_STORAGE_PERM)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_STORAGE_PERM) {
            updateStoragePermissionButton()
            refreshAllLists()
        }
    }

    private fun handleIncomingIntent(inIntent: Intent) {
        when (inIntent.action) {
            Intent.ACTION_VIEW -> {
                inIntent.data?.let { uri -> convertUris(listOf(uri)) }
            }
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    inIntent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    inIntent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) convertUris(listOf(uri))
            }
        }
    }

    private fun launchWjmPicker() {
        val openDoc = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        val launched = runCatching {
            @Suppress("DEPRECATION")
            startActivityForResult(openDoc, REQ_PICK_WJM)
        }.isSuccess
        if (!launched) {
            val fallback = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            val fallbackOk = runCatching {
                @Suppress("DEPRECATION")
                startActivityForResult(fallback, REQ_PICK_WJM)
            }.isSuccess
            if (!fallbackOk) {
                showStatus(
                    isError = true,
                    title = "Pemilih file sistem tidak tersedia",
                    detail = "Letakkan file .wjm di folder Download atau Download/WjustMacro lalu tekan Segarkan di daftar bawah."
                )
            }
        }
    }

    private fun launchSaveZipAs(entry: ConverterStorageHelper.SavedZipEntry) {
        pendingSaveAsEntry = entry
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, entry.fileName)
        }
        val ok = runCatching {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_SAVE_ZIP_AS)
        }.isSuccess
        if (!ok) {
            pendingSaveAsEntry = null
            Toast.makeText(
                this,
                "Pemilih simpan tidak tersedia di perangkat ini. File sudah ada di ${entry.displayPath}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    @Deprecated("Deprecated in Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return

        when (requestCode) {
            REQ_PICK_WJM -> {
                val uris = ArrayList<Uri>()
                val clip = data.clipData
                if (clip != null && clip.itemCount > 0) {
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i)?.uri?.let { uris += it }
                    }
                } else {
                    data.data?.let { uris += it }
                }
                if (uris.isNotEmpty()) convertUris(uris)
            }
            REQ_SAVE_ZIP_AS -> {
                val targetUri = data.data ?: return
                val entry = pendingSaveAsEntry ?: return
                pendingSaveAsEntry = null
                uiScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            contentResolver.openOutputStream(targetUri)?.use { out ->
                                entry.localFile.inputStream().use { input -> input.copyTo(out) }
                                out.flush()
                            } ?: error("Tidak dapat membuka tujuan penyimpanan.")
                        }
                    }
                    result.onSuccess {
                        showStatus(
                            isError = false,
                            title = "✅ Berhasil disimpan ke lokasi pilihan",
                            detail = "${entry.fileName} (${formatKb(entry.sizeBytes)})"
                        )
                    }.onFailure { err ->
                        showStatus(
                            isError = true,
                            title = "Gagal menyimpan file",
                            detail = err.message ?: "Terjadi kesalahan saat menulis file .zip."
                        )
                    }
                }
            }
        }
    }

    private fun convertUris(uris: List<Uri>) {
        if (isConverting) {
            Toast.makeText(this, "Sedang memproses konversi...", Toast.LENGTH_SHORT).show()
            return
        }
        isConverting = true
        showStatus(
            isError = false,
            title = "⏳ Mengonversi ${uris.size} file .wjm...",
            detail = "Mendekripsi AES-256-GCM dan memverifikasi integritas arsip .zip..."
        )
        uiScope.launch {
            val okLines = ArrayList<String>()
            val errLines = ArrayList<String>()
            withContext(Dispatchers.IO) {
                for (uri in uris) {
                    val displayName = ConverterStorageHelper.resolveDisplayName(this@ConverterMainActivity, uri)
                    try {
                        val rawBytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: throw IllegalStateException("Tidak dapat membuka file $displayName.")
                        val converted = WjmZipConverter.convertWjmToZip(rawBytes, displayName)
                        val saved = ConverterStorageHelper.saveConvertedZip(
                            this@ConverterMainActivity,
                            converted.outputFileName,
                            converted.zipBytes
                        )
                        okLines += "• ${saved.fileName} (${formatKb(saved.sizeBytes)})\n  Isi: ${converted.inspection.summaryText()}\n  Lokasi: ${saved.displayPath}"
                    } catch (t: Throwable) {
                        errLines += "• $displayName: ${t.message ?: "Gagal konversi"}"
                    }
                }
            }
            isConverting = false
            presentBatchResult(okLines, errLines)
            refreshAllLists()
        }
    }

    private fun convertSingleEntry(entry: ConverterStorageHelper.LocalWjmEntry) {
        if (isConverting) {
            Toast.makeText(this, "Sedang memproses konversi...", Toast.LENGTH_SHORT).show()
            return
        }
        isConverting = true
        showStatus(
            isError = false,
            title = "⏳ Mengonversi ${entry.displayName}...",
            detail = "Mendekripsi dan menyusun file .zip..."
        )
        uiScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val raw = ConverterStorageHelper.openWjmStream(this@ConverterMainActivity, entry)
                        ?.use { it.readBytes() }
                        ?: throw IllegalStateException("File tidak dapat dibaca (${entry.displayPath}).")
                    val converted = WjmZipConverter.convertWjmToZip(raw, entry.displayName)
                    val saved = ConverterStorageHelper.saveConvertedZip(
                        this@ConverterMainActivity,
                        converted.outputFileName,
                        converted.zipBytes
                    )
                    converted to saved
                }
            }
            isConverting = false
            res.onSuccess { (converted, saved) ->
                showStatus(
                    isError = false,
                    title = "✅ Berhasil dikonversi ke .zip",
                    detail = "${saved.fileName} (${formatKb(saved.sizeBytes)})\n" +
                        "Isi: ${converted.inspection.summaryText()}\n" +
                        "Tersimpan di: ${saved.displayPath}\n" +
                        "Siap diimpor di Wjust macro → Impor dr Download."
                )
            }.onFailure { err ->
                showStatus(
                    isError = true,
                    title = "❌ Gagal mengonversi ${entry.displayName}",
                    detail = err.message ?: "File .wjm tidak valid atau rusak."
                )
            }
            refreshAllLists()
        }
    }

    private fun convertAllDetectedWjm() {
        val snapshot = cachedWjmFiles
        if (snapshot.isEmpty() || isConverting) return
        isConverting = true
        showStatus(
            isError = false,
            title = "⏳ Mengonversi ${snapshot.size} file .wjm...",
            detail = "Mohon tunggu sebentar..."
        )
        uiScope.launch {
            val okLines = ArrayList<String>()
            val errLines = ArrayList<String>()
            withContext(Dispatchers.IO) {
                for (entry in snapshot) {
                    try {
                        val raw = ConverterStorageHelper.openWjmStream(this@ConverterMainActivity, entry)
                            ?.use { it.readBytes() }
                            ?: throw IllegalStateException("File tidak dapat dibaca.")
                        val converted = WjmZipConverter.convertWjmToZip(raw, entry.displayName)
                        val saved = ConverterStorageHelper.saveConvertedZip(
                            this@ConverterMainActivity,
                            converted.outputFileName,
                            converted.zipBytes
                        )
                        okLines += "• ${saved.fileName} (${formatKb(saved.sizeBytes)}) → ${saved.displayPath}"
                    } catch (t: Throwable) {
                        errLines += "• ${entry.displayName}: ${t.message ?: "Gagal"}"
                    }
                }
            }
            isConverting = false
            presentBatchResult(okLines, errLines)
            refreshAllLists()
        }
    }

    private fun presentBatchResult(okLines: List<String>, errLines: List<String>) {
        when {
            okLines.isNotEmpty() && errLines.isEmpty() -> showStatus(
                isError = false,
                title = "✅ ${okLines.size} file berhasil dikonversi ke .zip",
                detail = okLines.joinToString("\n")
            )
            okLines.isNotEmpty() && errLines.isNotEmpty() -> showStatus(
                isError = false,
                title = "⚠ ${okLines.size} berhasil, ${errLines.size} gagal",
                detail = (okLines + listOf("--- Gagal ---") + errLines).joinToString("\n")
            )
            else -> showStatus(
                isError = true,
                title = "❌ Konversi gagal",
                detail = errLines.joinToString("\n").ifBlank { "Tidak ada file .wjm valid yang dipilih." }
            )
        }
    }

    private fun refreshAllLists() {
        uiScope.launch {
            val (wjmList, zipList) = withContext(Dispatchers.IO) {
                ConverterStorageHelper.listLocalWjmFiles(this@ConverterMainActivity) to
                    ConverterStorageHelper.listConvertedZips(this@ConverterMainActivity)
            }
            cachedWjmFiles = wjmList
            renderWjmList(wjmList)
            renderZipList(zipList)
        }
    }

    private fun renderWjmList(items: List<ConverterStorageHelper.LocalWjmEntry>) {
        wjmListContainer.removeAllViews()
        wjmCountLabel.text = "File .wjm di Download (${items.size})"
        convertAllBtn.visibility = if (items.size >= 2) View.VISIBLE else View.GONE

        if (items.isEmpty()) {
            wjmListContainer.addView(TextView(this).apply {
                text = "Belum ada file .wjm terdeteksi di folder Download.\nGunakan tombol 'Pilih File .wjm' di atas atau salin file .wjm ke Download/WjustMacro/."
                setTextColor(Color.parseColor("#64748B"))
                textSize = 12f
                setPadding(dp(4), dp(8), dp(4), dp(12))
                setLineSpacing(dp(2).toFloat(), 1f)
            })
            return
        }

        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())
        for (item in items) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#131E34"))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), Color.parseColor("#1E293B"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            info.addView(TextView(this).apply {
                text = item.displayName
                setTextColor(Color.WHITE)
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
            })
            info.addView(TextView(this).apply {
                text = "${item.displayPath} • ${formatKb(item.sizeBytes)} • ${fmt.format(Date(item.modifiedMs))}"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 11f
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(info)

            row.addView(makePill("→ .zip", "#0D9488", "#FFFFFF") {
                convertSingleEntry(item)
            })
            wjmListContainer.addView(row)
        }
    }

    private fun renderZipList(items: List<ConverterStorageHelper.SavedZipEntry>) {
        zipListContainer.removeAllViews()
        zipCountLabel.text = "Hasil Konversi .zip (${items.size})"

        if (items.isEmpty()) {
            zipListContainer.addView(TextView(this).apply {
                text = "Belum ada hasil konversi .zip."
                setTextColor(Color.parseColor("#64748B"))
                textSize = 12f
                setPadding(dp(4), dp(8), dp(4), dp(12))
            })
            return
        }

        val fmt = SimpleDateFormat("dd MMM HH:mm", Locale.getDefault())
        for (item in items) {
            val card = makeCard("#111C33", "#1E3A5F")
            card.addView(TextView(this).apply {
                text = "📦 ${item.fileName}"
                setTextColor(Color.WHITE)
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
            })
            card.addView(TextView(this).apply {
                text = "${item.displayPath} • ${formatKb(item.sizeBytes)} • ${fmt.format(Date(item.modifiedMs))}"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 11f
                setPadding(0, dp(2), 0, dp(10))
            })

            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            actions.addView(makePill("Simpan Ke...", "#1E3A5F", "#38BDF8") {
                launchSaveZipAs(item)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
            })
            actions.addView(makePill("Bagikan", "#0D9488", "#FFFFFF") {
                shareConvertedZip(item)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
            })
            actions.addView(makePill("Hapus", "#3B1522", "#FCA5A5") {
                ConverterStorageHelper.deleteLocalHistoryCopy(item)
                refreshAllLists()
            })
            card.addView(actions)
            zipListContainer.addView(card)
        }
    }

    private fun shareConvertedZip(item: ConverterStorageHelper.SavedZipEntry) {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, item.shareUri)
            putExtra(Intent.EXTRA_SUBJECT, item.fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching {
            startActivity(Intent.createChooser(shareIntent, "Bagikan ${item.fileName}"))
        }.onFailure {
            Toast.makeText(this, "Tidak ada aplikasi untuk membagikan file.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showStatus(isError: Boolean, title: String, detail: String) {
        statusCard.visibility = View.VISIBLE
        statusCard.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (isError) "#2A1219" else "#0C2520"))
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), Color.parseColor(if (isError) "#EF4444" else "#10B981"))
        }
        statusTitleView.setTextColor(Color.parseColor(if (isError) "#FCA5A5" else "#34D399"))
        statusTitleView.text = title
        statusDetailView.text = detail
    }

    private fun makeCard(bgHex: String, strokeHex: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor(strokeHex))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

    private fun makeButton(label: String, bgHex: String, textHex: String, large: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(textHex))
            textSize = if (large) 14f else 12.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(if (large) 12 else 9), dp(14), dp(if (large) 12 else 9))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(12).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onClick() }
        }

    private fun makePill(label: String, bgHex: String, textHex: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            text = label
            setTextColor(Color.parseColor(textHex))
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(11), dp(6), dp(11), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = dp(9).toFloat()
            }
            setOnClickListener { onClick() }
        }

    private fun formatKb(bytes: Long): String {
        if (bytes >= 1024L * 1024L) {
            return String.format(Locale.US, "%.2f MB", bytes.toDouble() / (1024.0 * 1024.0))
        }
        val kb = ((bytes + 1023L) / 1024L).coerceAtLeast(1L)
        return "$kb KB"
    }
}
