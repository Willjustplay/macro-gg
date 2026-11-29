package com.wjust.aiplugin

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.data.VisionAiProtocol
import com.example.vision.WjaiPackCodec

/**
 * Companion dashboard for **Wjust Vision AI Plugin** (`Wjust-AI-Plugin.apk`):
 * - Displays live plugin connection status & host app visibility
 * - Manages imported `.wjai` game packs (Import / Export Universal Pack / Delete)
 * - Configures optional Tier 3 Cloud Vision BYOK (OFF / Gemini / OpenAI-Compatible)
 * - Shows recent AI diagnosis & image verification log
 */
class AiPluginMainActivity : Activity() {

    private companion object {
        const val REQ_IMPORT_WJAI = 9101
        const val REQ_EXPORT_WJAI = 9102
    }

    private lateinit var packStore: WjaiPackStore
    private lateinit var cloudClient: CloudVisionFallbackClient
    private lateinit var rootContainer: LinearLayout
    private lateinit var packsListContainer: LinearLayout
    private lateinit var logTextView: TextView

    private val d get() = resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * d).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        packStore = WjaiPackStore(applicationContext).also { it.reloadAll() }
        cloudClient = CloudVisionFallbackClient(applicationContext)

        buildUi()
        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshPacksAndLog()
    }

    private fun handleIncomingIntent(inIntent: Intent) {
        when (inIntent.action) {
            VisionAiProtocol.ACTION_IMPORT_PACK -> {
                val uriStr = inIntent.getStringExtra(VisionAiProtocol.EXTRA_PACK_URI)
                if (!uriStr.isNullOrBlank()) {
                    importPackUri(Uri.parse(uriStr))
                } else {
                    launchImportPicker()
                }
            }
            Intent.ACTION_VIEW -> {
                inIntent.data?.let { importPackUri(it) }
            }
        }
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0A1020"))
            isFillViewport = true
        }
        rootContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(36), dp(16), dp(28))
        }

        // Header
        rootContainer.addView(TextView(this).apply {
            text = "🤖 Wjust Vision AI Plugin"
            setTextColor(Color.WHITE)
            textSize = 21f
            typeface = Typeface.DEFAULT_BOLD
        })
        rootContainer.addView(TextView(this).apply {
            text = "Plugin AI eksternal v1.0.0 • Terisolasi proses untuk Wjust macro & Wjust Player"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
            setPadding(0, dp(3), 0, dp(14))
        })

        // Status Card
        val hostInstalled = VisionAiProtocol.ALLOWED_HOST_PACKAGES.filter { pkg ->
            runCatching { packageManager.getPackageInfo(pkg, 0) }.isSuccess
        }
        val statusCard = makeCard("#0F1D32", "#22D3EE")
        statusCard.addView(TextView(this).apply {
            text = "✅ Layanan AI Siap & Aktif"
            setTextColor(Color.parseColor("#22D3EE"))
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
        })
        statusCard.addView(TextView(this).apply {
            text = buildString {
                append("• Mode Utama: 100% Offline On-Device (HOG + HSV + SSIM + Guard Disabled + Deadlock dHash + Auto-Tutup Pop-up)\n")
                append("• Aplikasi Host Terdeteksi: ")
                append(if (hostInstalled.isEmpty()) "Belum ada (instal Wjust macro / Wjust Player)" else hostInstalled.joinToString(", "))
                append("\n• Jalur IPC: Android SharedMemory (${if (Build.VERSION.SDK_INT >= 27) "Ashmem Zero-Copy" else "Pipe Fallback"})")
            }
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 11.5f
            setPadding(0, dp(6), 0, 0)
        })
        rootContainer.addView(statusCard)

        // .wjai Game Packs Card
        val packsCard = makeCard("#16132B", "#A855F7")
        packsCard.addView(TextView(this).apply {
            text = "📦 Pack AI Per Game (.wjai)"
            setTextColor(Color.parseColor("#D8B4FE"))
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        packsCard.addView(TextView(this).apply {
            text = "Impor file .wjai berisi aturan OCR error/reconnect, template pop-up (×), dan tuning deteksi khusus game Anda."
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 11.5f
            setPadding(0, dp(4), 0, dp(8))
        })
        packsListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        packsCard.addView(packsListContainer)

        val packBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        packBtnRow.addView(
            makeBtn("📥 Import .wjai", "#7C3AED") { launchImportPicker() },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) }
        )
        packBtnRow.addView(
            makeBtn("📤 Ekspor Contoh .wjai", "#0F766E") { launchExportSamplePicker() },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        packsCard.addView(packBtnRow)
        rootContainer.addView(packsCard)

        // Cloud Vision BYOK Card (Optional Tier 3)
        val cloudCard = makeCard("#111C2E", "#38BDF8")
        cloudCard.addView(TextView(this).apply {
            text = "☁️ Mode Hybrid — Cloud Vision BYOK (Opsional)"
            setTextColor(Color.parseColor("#7DD3FC"))
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
        })
        cloudCard.addView(TextView(this).apply {
            text = "Mati secara default (100% offline). Jika diaktifkan, hanya dipanggil saat layar macet berat yang tidak dikenali detektor offline."
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 11f
            setPadding(0, dp(4), 0, dp(8))
        })

        var curSettings = cloudClient.loadSettings()
        val provBtns = mutableListOf<Pair<CloudVisionProvider, TextView>>()
        val provRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val modelField = makeInput("Nama Model (mis. gemini-2.5-flash / gpt-4o-mini)", curSettings.modelName)
        val apiKeyField = makeInput("API Key Anda (disimpan lokal hanya di plugin ini)", curSettings.apiKey, isPassword = true)
        val baseUrlField = makeInput("Base URL (khusus OpenAI-Compatible)", curSettings.baseUrl)
        val cooldownField = makeInput("Cooldown minimal antar panggilan Cloud (detik)", curSettings.cooldownSec.toString(), isNumber = true)

        fun refreshCloudVisibility() {
            provBtns.forEach { (p, btn) ->
                (btn.background as? GradientDrawable)?.setColor(
                    Color.parseColor(if (p == curSettings.provider) "#0284C7" else "#1E293B")
                )
            }
            val showFields = curSettings.provider != CloudVisionProvider.OFF
            val vis = if (showFields) View.VISIBLE else View.GONE
            modelField.visibility = vis
            apiKeyField.visibility = vis
            cooldownField.visibility = vis
            baseUrlField.visibility = if (curSettings.provider == CloudVisionProvider.OPENAI_COMPAT) View.VISIBLE else View.GONE
        }

        CloudVisionProvider.entries.forEach { prov ->
            val btn = makeBtn(prov.label, "#1E293B") {
                curSettings = curSettings.copy(provider = prov)
                if (prov != CloudVisionProvider.OFF && modelField.text.toString().isBlank()) {
                    modelField.setText(CloudVisionFallbackClient.defaultModelFor(prov))
                }
                refreshCloudVisibility()
            }
            provBtns += prov to btn
            provRow.addView(btn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) })
        }
        cloudCard.addView(provRow)
        cloudCard.addView(modelField)
        cloudCard.addView(apiKeyField)
        cloudCard.addView(baseUrlField)
        cloudCard.addView(cooldownField)
        refreshCloudVisibility()

        cloudCard.addView(makeBtn("💾 Simpan Setelan Cloud BYOK", "#059669") {
            val next = CloudVisionSettings(
                provider = curSettings.provider,
                apiKey = apiKeyField.text.toString().trim(),
                modelName = modelField.text.toString().trim().ifBlank { CloudVisionFallbackClient.defaultModelFor(curSettings.provider) },
                baseUrl = baseUrlField.text.toString().trim().ifBlank { "https://api.openai.com/v1" },
                cooldownSec = (cooldownField.text.toString().toIntOrNull() ?: 90).coerceIn(15, 3600)
            )
            cloudClient.saveSettings(next)
            curSettings = next
            AiPluginDiagnosticsLog.record("☁️ Setelan Cloud disimpan: ${next.provider.label}")
            Toast.makeText(this, "Setelan Cloud disimpan (${next.provider.label})", Toast.LENGTH_SHORT).show()
            refreshPacksAndLog()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        })
        rootContainer.addView(cloudCard)

        // Diagnostics Log Card
        val logCard = makeCard("#0F172A", "#334155")
        val logHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        logHeader.addView(TextView(this).apply {
            text = "📋 Log Keputusan AI Terakhir"
            setTextColor(Color.WHITE)
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        logHeader.addView(makeBtn("Bersihkan", "#334155") {
            AiPluginDiagnosticsLog.clear()
            refreshPacksAndLog()
        })
        logCard.addView(logHeader)
        logTextView = TextView(this).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(8), 0, 0)
        }
        logCard.addView(logTextView)
        rootContainer.addView(logCard)

        scroll.addView(rootContainer)
        setContentView(scroll)
        refreshPacksAndLog()
    }

    private fun refreshPacksAndLog() {
        packStore.reloadAll()
        packsListContainer.removeAllViews()
        val universalId = WjaiPackCodec.defaultUniversalPack().manifest.id
        packStore.listManifests().forEach { m ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#0F172A"))
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), Color.parseColor("#334155"))
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = "${m.name} (v${m.version})"
                setTextColor(Color.WHITE)
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
            })
            info.addView(TextView(this).apply {
                val pkgs = if (m.targetPackages.isEmpty()) "Semua Game (Universal)" else m.targetPackages.joinToString(", ")
                text = "${m.description}\nTarget: $pkgs"
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 10.5f
            })
            row.addView(info)
            if (m.id != universalId) {
                row.addView(makeBtn("✕", "#991B1B") {
                    packStore.deleteCustomPack(m.id)
                    refreshPacksAndLog()
                })
            }
            packsListContainer.addView(row)
        }

        val logs = AiPluginDiagnosticsLog.snapshot()
        logTextView.text = if (logs.isEmpty()) {
            "Belum ada aktivitas AI. Aktifkan 'Plugin AI' di setelan macro pada Wjust macro / Wjust Player."
        } else {
            logs.take(18).joinToString("\n")
        }
    }

    private fun launchImportPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        runCatching { startActivityForResult(intent, REQ_IMPORT_WJAI) }
            .onFailure { Toast.makeText(this, "Gagal membuka pemilih file: ${it.message}", Toast.LENGTH_SHORT).show() }
    }

    private fun launchExportSamplePicker() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_TITLE, "universal-game-v1.wjai")
        }
        runCatching { startActivityForResult(intent, REQ_EXPORT_WJAI) }
            .onFailure { Toast.makeText(this, "Gagal membuka dialog simpan: ${it.message}", Toast.LENGTH_SHORT).show() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        val uri = data.data!!
        when (requestCode) {
            REQ_IMPORT_WJAI -> importPackUri(uri)
            REQ_EXPORT_WJAI -> {
                runCatching {
                    contentResolver.openOutputStream(uri)?.use { out ->
                        packStore.exportUniversalTemplatePack(out)
                    } ?: error("Tidak dapat membuka file tujuan.")
                }.onSuccess {
                    Toast.makeText(this, "Contoh pack .wjai berhasil diekspor!", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(this, "Gagal ekspor: ${it.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun importPackUri(uri: Uri) {
        runCatching { packStore.importFromUri(uri) }
            .onSuccess { m ->
                Toast.makeText(this, "Pack AI '${m.name}' berhasil diimpor!", Toast.LENGTH_SHORT).show()
                refreshPacksAndLog()
            }
            .onFailure { err ->
                Toast.makeText(this, "Gagal impor .wjai: ${err.message}", Toast.LENGTH_LONG).show()
            }
    }

    private fun makeCard(bgHex: String, strokeHex: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(12), dp(12), dp(12))
        background = GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), Color.parseColor(strokeHex))
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
    }

    private fun makeBtn(label: String, bgHex: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(9), dp(10), dp(9))
        background = GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(8).toFloat()
        }
        setOnClickListener { onClick() }
    }

    private fun makeInput(
        hintText: String,
        initial: String,
        isPassword: Boolean = false,
        isNumber: Boolean = false
    ): EditText = EditText(this).apply {
        hint = hintText
        setText(initial)
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#64748B"))
        textSize = 12f
        isSingleLine = true
        inputType = when {
            isPassword -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isNumber -> InputType.TYPE_CLASS_NUMBER
            else -> InputType.TYPE_CLASS_TEXT
        }
        setPadding(dp(10), dp(8), dp(10), dp(8))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#0A1020"))
            cornerRadius = dp(8).toFloat()
            setStroke(dp(1), Color.parseColor("#334155"))
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(6) }
    }
}
