package com.wjust.aiplugin

import com.example.data.AiErrorType
import com.example.data.AiPluginConfig
import com.example.data.AiRecoveryAction
import com.example.data.AiRecoveryKind
import com.example.data.AiScreenDiagnosis
import com.example.data.VisionAiProtocol
import com.example.data.WjaiErrorRule
import com.example.vision.Frame
import com.example.vision.OcrBlock
import com.example.vision.PreparedTemplate
import com.example.vision.TemplateMatcher
import com.example.vision.VisionAiHash
import kotlin.math.abs

/**
 * Pure-Kotlin Offline On-Device Screen Error, Popup, Crash, Freeze & Deadlock Classifier.
 *
 * Evaluates in deterministic priority order (< 15 ms offline):
 * 1. Foreground package crash / unexpected jump to Launcher/Home.
 * 2. Solid black/white screen freeze (`VisionAiHash.isSolidFreezeScreen`).
 * 3. Prioritized `.wjai` pack OCR rules (Maintenance, Network/Reconnect, ANR, Promo/Popup).
 * 4. `.wjai` pack popup PNG templates (`popup_templates/<name>.png`).
 * 5. Visual high-contrast close icon (`×`) corner detector when stuck / popup suspected.
 * 6. Visual Deadlock fallback when repeated gestures produce zero screen change.
 */
object OfflineErrorAiEngine {

    fun diagnose(
        frame: Frame,
        ocrBlocks: List<OcrBlock>,
        foregroundPackage: String,
        expectedPackage: String,
        actionLabel: String,
        unchangedFrames: Int,
        config: AiPluginConfig,
        rules: List<WjaiErrorRule>,
        popupTemplates: List<PreparedTemplate> = emptyList()
    ): AiScreenDiagnosis {
        val fg = foregroundPackage.trim()
        val exp = expectedPackage.trim()

        // 1. Foreground app crash / jumped back to Launcher or different app
        if (exp.isNotBlank() && fg.isNotBlank() && !isSameOrAllowedPackage(fg, exp)) {
            val isLauncher = fg.contains("launcher", ignoreCase = true) ||
                fg.contains("home", ignoreCase = true) ||
                fg == "com.android.launcher3" ||
                fg == "com.sec.android.app.launcher" ||
                fg == "com.miui.home"
            val headline = if (isLauncher) {
                "Aplikasi target keluar ke Home/Launcher ($fg)"
            } else {
                "Layar berpindah ke aplikasi lain ($fg, target $exp)"
            }
            return AiScreenDiagnosis(
                errorType = AiErrorType.APP_CRASHED_TO_HOME,
                confidence = if (isLauncher) 0.95f else 0.86f,
                headline = headline,
                details = "Aksi '$actionLabel' berjalan saat aplikasi target tidak di depan.",
                recovery = AiRecoveryAction(
                    kind = AiRecoveryKind.RELAUNCH_APP,
                    waitMs = 2500L,
                    label = "Buka ulang $exp"
                )
            )
        }

        // 2. Solid black/white freeze screen (unless a high-contrast corner '×' indicates a dark interstitial ad)
        if (unchangedFrames >= 2 && VisionAiHash.isSolidFreezeScreen(frame)) {
            val adClosePt = detectCornerCloseX(frame)
            if (adClosePt != null) {
                return AiScreenDiagnosis(
                    errorType = AiErrorType.POPUP_OBSTRUCTION,
                    confidence = 0.80f,
                    headline = "Iklan layar penuh gelap — tombol × terdeteksi di (${adClosePt.first},${adClosePt.second})",
                    details = "Layar gelap dengan tombol tutup × di sudut kanan atas.",
                    recovery = AiRecoveryAction(
                        kind = AiRecoveryKind.CLICK_POINT,
                        x = adClosePt.first,
                        y = adClosePt.second,
                        waitMs = 800L,
                        label = "Tutup Iklan (×)"
                    )
                )
            }
            return AiScreenDiagnosis(
                errorType = AiErrorType.SCREEN_FROZEN,
                confidence = 0.91f,
                headline = "Layar terdeteksi membeku / hitam polos ($unchangedFrames×)",
                details = "Variasi piksel layar hampir 0 setelah '$actionLabel'.",
                recovery = AiRecoveryAction(
                    kind = AiRecoveryKind.FORCE_STOP_AND_RELAUNCH,
                    waitMs = 3000L,
                    label = "Restart aplikasi yang freeze"
                )
            )
        }

        // 3. Prioritized .wjai OCR rules
        val fullTextLower = ocrBlocks.joinToString(" ") { it.text }.lowercase()
        if (fullTextLower.isNotBlank()) {
            for (rule in rules.sortedByDescending { it.priority }) {
                if (rule.keywords.isEmpty()) continue
                val matched = if (rule.requireAllKeywords) {
                    rule.keywords.all { kw -> kw.isNotBlank() && fullTextLower.contains(kw.lowercase()) }
                } else {
                    rule.keywords.any { kw -> kw.isNotBlank() && fullTextLower.contains(kw.lowercase()) }
                }
                if (!matched) continue

                val hitKw = rule.keywords.firstOrNull { kw -> kw.isNotBlank() && fullTextLower.contains(kw.lowercase()) }.orEmpty()
                var recovery = AiRecoveryAction(
                    kind = rule.recoveryKind,
                    waitMs = rule.waitMs,
                    label = rule.label.ifBlank { rule.errorType.label }
                )

                if (rule.recoveryKind == AiRecoveryKind.CLICK_POINT) {
                    val btnBlock = findBestClickBlock(ocrBlocks, rule.clickKeywords)
                    if (btnBlock != null) {
                        recovery = recovery.copy(
                            x = btnBlock.centerX,
                            y = btnBlock.centerY,
                            label = btnBlock.text.take(24)
                        )
                    } else if (rule.errorType == AiErrorType.POPUP_OBSTRUCTION) {
                        val closePt = findPopupTemplateOrCornerClose(frame, popupTemplates)
                        recovery = if (closePt != null) {
                            recovery.copy(x = closePt.first, y = closePt.second, label = "Tutup (×)")
                        } else {
                            recovery.copy(kind = AiRecoveryKind.PRESS_BACK, label = "Back tutup pop-up")
                        }
                    } else {
                        recovery = recovery.copy(kind = AiRecoveryKind.WAIT_RETRY, waitMs = rule.waitMs.coerceAtLeast(2500L))
                    }
                }

                return AiScreenDiagnosis(
                    errorType = rule.errorType,
                    confidence = 0.88f,
                    headline = rule.label.ifBlank { "${rule.errorType.label} ('$hitKw')" },
                    details = "Pola OCR cocok dengan kata kunci '$hitKw' (aturan: ${rule.id}).",
                    recovery = recovery
                )
            }
        }

        // 4. Popup templates bundled in .wjai packs
        if (popupTemplates.isNotEmpty()) {
            for (tpl in popupTemplates) {
                val m = TemplateMatcher.find(frame, tpl, threshold = 0.78)
                if (m != null) {
                    return AiScreenDiagnosis(
                        errorType = AiErrorType.POPUP_OBSTRUCTION,
                        confidence = m.score.toFloat().coerceIn(0.75f, 0.99f),
                        headline = "Pop-up terdeteksi oleh template AI ('${tpl.name}')",
                        details = "Tombol tutup ditemukan di (${m.centerX},${m.centerY}) skor ${(m.score * 100).toInt()}%.",
                        recovery = AiRecoveryAction(
                            kind = AiRecoveryKind.CLICK_POINT,
                            x = m.centerX,
                            y = m.centerY,
                            waitMs = 700L,
                            label = "Tutup (${tpl.name})"
                        )
                    )
                }
            }
        }

        // 5. Visual corner close-icon (×) heuristic when stuck / deadlock
        val deadlockLimit = config.deadlockRepeatThreshold.coerceIn(2, 20)
        if (unchangedFrames >= 2) {
            val closePt = detectCornerCloseX(frame)
            if (closePt != null) {
                return AiScreenDiagnosis(
                    errorType = AiErrorType.POPUP_OBSTRUCTION,
                    confidence = 0.76f,
                    headline = "Kemungkinan pop-up menghalangi — tombol × terdeteksi di (${closePt.first},${closePt.second})",
                    details = "Layar diam $unchangedFrames× dan ditemukan ikon silang kontras tinggi di sudut atas.",
                    recovery = AiRecoveryAction(
                        kind = AiRecoveryKind.CLICK_POINT,
                        x = closePt.first,
                        y = closePt.second,
                        waitMs = 700L,
                        label = "Tutup (×)"
                    )
                )
            }
        }

        // 6. Visual Deadlock fallback
        if (unchangedFrames >= deadlockLimit) {
            return AiScreenDiagnosis(
                errorType = AiErrorType.VISUAL_DEADLOCK,
                confidence = 0.80f,
                headline = "Visual Deadlock: layar tidak berubah $unchangedFrames× berturut-turut",
                details = "Aksi '$actionLabel' tidak mengubah tampilan layar — mencoba Back ringan.",
                recovery = AiRecoveryAction(
                    kind = AiRecoveryKind.PRESS_BACK,
                    waitMs = 900L,
                    label = "Back keluar deadlock"
                )
            )
        }

        return AiScreenDiagnosis(errorType = AiErrorType.NONE)
    }

    private fun isSameOrAllowedPackage(fg: String, expected: String): Boolean {
        if (fg.equals(expected, ignoreCase = true)) return true
        if (fg in VisionAiProtocol.ALLOWED_HOST_PACKAGES) return true
        if (fg == VisionAiProtocol.PLUGIN_PACKAGE) return true
        if (fg == "com.android.systemui" || fg == "app.prism.cloner") return true
        if (expected.startsWith("app.prism.c.") && !fg.contains("launcher", ignoreCase = true)) return true
        return false
    }

    private fun findBestClickBlock(blocks: List<OcrBlock>, clickKeywords: List<String>): OcrBlock? {
        if (blocks.isEmpty() || clickKeywords.isEmpty()) return null
        var best: OcrBlock? = null
        var bestScore = -1
        for (kw in clickKeywords) {
            val cleanKw = kw.trim().lowercase()
            if (cleanKw.isEmpty()) continue
            for (b in blocks) {
                val t = b.text.trim().lowercase()
                if (t.isEmpty()) continue
                val score = when {
                    t == cleanKw -> 100
                    t.length <= cleanKw.length + 4 && t.contains(cleanKw) -> 80
                    t.contains(cleanKw) -> 50 - (t.length - cleanKw.length).coerceAtMost(35)
                    else -> -1
                }
                if (score > bestScore) {
                    bestScore = score
                    best = b
                }
            }
        }
        return best
    }

    private fun findPopupTemplateOrCornerClose(
        frame: Frame,
        popupTemplates: List<PreparedTemplate>
    ): Pair<Int, Int>? {
        for (tpl in popupTemplates) {
            val m = TemplateMatcher.find(frame, tpl, threshold = 0.76)
            if (m != null) return m.centerX to m.centerY
        }
        return detectCornerCloseX(frame)
    }

    /**
     * Lightweight visual detector for high-contrast diagonal '×' close buttons in upper-right
     * popup corners (scans top-right 30%×25% quadrant at coarse stride for < 4 ms execution).
     */
    internal fun detectCornerCloseX(frame: Frame): Pair<Int, Int>? {
        val w = frame.width
        val h = frame.height
        if (w < 120 || h < 120) return null

        val minX = (w * 0.68f).toInt()
        val maxX = (w * 0.96f).toInt()
        val minY = (h * 0.04f).toInt()
        val maxY = (h * 0.28f).toInt()
        val half = (minOf(w, h) * 0.018f).toInt().coerceIn(8, 22)
        val step = (half / 4).coerceIn(2, 4)

        var bestX = -1
        var bestY = -1
        var bestScore = 0.0

        fun luma(x: Int, y: Int): Int {
            val p = frame.argbAt(x, y)
            return (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        }

        var cy = minY + half
        while (cy < maxY - half) {
            var cx = minX + half
            while (cx < maxX - half) {
                var axisSum = 0.0
                var axisCount = 0
                var axisMin = 255
                var axisMax = 0
                for (k in (half / 2).coerceAtLeast(3)..half step 2) {
                    val a1 = luma(cx, cy - k)
                    val a2 = luma(cx, cy + k)
                    val a3 = luma(cx - k, cy)
                    val a4 = luma(cx + k, cy)
                    axisMin = minOf(axisMin, a1, a2, a3, a4)
                    axisMax = maxOf(axisMax, a1, a2, a3, a4)
                    axisSum += (a1 + a2 + a3 + a4)
                    axisCount += 4
                }
                // Background gaps between the 4 X-arms must be clean/uniform (rejects noisy grass/HUD textures)
                if (axisCount > 0 && (axisMax - axisMin) <= 48) {
                    val axisMean = axisSum / axisCount
                    val cLuma = luma(cx, cy)
                    val sign = if (cLuma >= axisMean) 1.0 else -1.0
                    if ((cLuma - axisMean) * sign >= 65.0) {
                        var diagSum = 0.0
                        var diagCount = 0
                        var allArmsValid = true
                        for (k in 2..half step 2) {
                            val d1 = luma(cx - k, cy - k)
                            val d2 = luma(cx + k, cy + k)
                            val d3 = luma(cx + k, cy - k)
                            val d4 = luma(cx - k, cy + k)
                            if ((d1 - axisMean) * sign < 55.0 ||
                                (d2 - axisMean) * sign < 55.0 ||
                                (d3 - axisMean) * sign < 55.0 ||
                                (d4 - axisMean) * sign < 55.0
                            ) {
                                allArmsValid = false
                                break
                            }
                            diagSum += (d1 + d2 + d3 + d4)
                            diagCount += 4
                        }
                        if (allArmsValid && diagCount > 0) {
                            val diagMean = diagSum / diagCount
                            val contrast = abs(diagMean - axisMean)
                            val centerConsistency = abs(cLuma - diagMean)
                            if (contrast >= 72.0 && centerConsistency <= 40.0) {
                                val score = contrast - centerConsistency * 0.5
                                if (score > bestScore) {
                                    bestScore = score
                                    bestX = cx
                                    bestY = cy
                                }
                            }
                        }
                    }
                }
                cx += step
            }
            cy += step
        }
        return if (bestX > 0 && bestScore >= 65.0) bestX to bestY else null
    }
}
