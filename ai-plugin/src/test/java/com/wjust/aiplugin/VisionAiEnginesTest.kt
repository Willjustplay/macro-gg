package com.wjust.aiplugin

import com.example.data.AiErrorType
import com.example.data.AiMatchCandidate
import com.example.data.AiPluginConfig
import com.example.data.AiRecoveryKind
import com.example.data.WjaiErrorRule
import com.example.data.WjaiPack
import com.example.data.WjaiPackManifest
import com.example.data.WjaiTuning
import com.example.vision.Frame
import com.example.vision.OcrBlock
import com.example.vision.VisionAiHash
import com.example.vision.WjaiPackCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class VisionAiEnginesTest {

    private fun makeVividButtonPatch(size: Int = 32): Frame {
        val px = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val border = x < 3 || x >= size - 3 || y < 3 || y >= size - 3
                val innerArrow = y in 10..21 && x in (10 + (y - 10) / 2)..(24 - (y - 10) / 2)
                px[y * size + x] = when {
                    border -> 0xFF14532D.toInt()       // dark emerald frame
                    innerArrow -> 0xFFFEF08A.toInt()   // bright yellow play icon
                    else -> 0xFF10B981.toInt()         // vivid emerald button body
                }
            }
        }
        return Frame(size, size, px)
    }

    private fun embedPatchInFrame(
        frameW: Int,
        frameH: Int,
        patch: Frame,
        ox: Int,
        oy: Int,
        transformPixel: (Int) -> Int = { it }
    ): Frame {
        val pixels = IntArray(frameW * frameH) { 0xFF111827.toInt() }
        for (y in 0 until patch.height) {
            for (x in 0 until patch.width) {
                pixels[(oy + y) * frameW + (ox + x)] = transformPixel(patch.pixels[y * patch.width + x])
            }
        }
        return Frame(frameW, frameH, pixels)
    }

    @Test
    fun offlineImageAi_rescuesGlowingBrightenedButton() {
        val tpl = makeVividButtonPatch(32)
        // Simulate a glowing/brightened hover effect (+45 RGB boost clamped to 255)
        val screen = embedPatchInFrame(160, 160, tpl, 50, 60) { argb ->
            val r = (((argb shr 16) and 0xFF) + 45).coerceAtMost(255)
            val g = (((argb shr 8) and 0xFF) + 45).coerceAtMost(255)
            val b = ((argb and 0xFF) + 30).coerceAtMost(255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }

        val cand = AiMatchCandidate(x = 50, y = 60, width = 32, height = 32, nccScore = 0.68)
        val verdict = OfflineImageAiEngine.evaluateCandidates(
            frame = screen,
            templateFrame = tpl,
            candidates = listOf(cand),
            requestedThreshold = 0.80,
            config = AiPluginConfig(enabled = true, enhanceImageDetection = true, guardDisabledButtons = true)
        )

        assertTrue("Expected AI to rescue glowing button, got: ${verdict.reason}", verdict.accepted)
        assertFalse(verdict.isDisabledButton)
        assertTrue(verdict.aiScore >= 0.72)
        assertNotNull(verdict.suggestedThreshold)
    }

    @Test
    fun offlineImageAi_rejectsGrayedOutDisabledButtonEvenWhenNccIsHigh() {
        val tpl = makeVividButtonPatch(32)
        // Convert button to grayscale (simulating disabled / cooldown button with identical luminance structure!)
        val screen = embedPatchInFrame(160, 160, tpl, 40, 40) { argb ->
            val r = (argb shr 16) and 0xFF
            val g = (argb shr 8) and 0xFF
            val b = argb and 0xFF
            val gray = (r * 299 + g * 587 + b * 114) / 1000
            (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
        }

        val cand = AiMatchCandidate(x = 40, y = 40, width = 32, height = 32, nccScore = 0.96)
        val verdict = OfflineImageAiEngine.evaluateCandidates(
            frame = screen,
            templateFrame = tpl,
            candidates = listOf(cand),
            requestedThreshold = 0.80,
            config = AiPluginConfig(enabled = true, enhanceImageDetection = true, guardDisabledButtons = true)
        )

        assertFalse("Expected Disabled Guard to reject grayed-out button", verdict.accepted)
        assertTrue(verdict.isDisabledButton)
    }

    @Test
    fun offlineErrorAi_detectsNetworkRetryPopupCornerXFreezeCrashAndDeadlock() {
        val rules = WjaiPackCodec.defaultUniversalPack().rules
        val cfg = AiPluginConfig(enabled = true, autoRecoverErrors = true, detectVisualDeadlock = true, deadlockRepeatThreshold = 3)
        val normalFrame = Frame(300, 600, IntArray(300 * 600) { i -> (0xFF000000.toInt() or ((i * 37) and 0xFFFFFF)) })

        // 1. Crash to launcher
        val crashDiag = OfflineErrorAiEngine.diagnose(
            frame = normalFrame,
            ocrBlocks = emptyList(),
            foregroundPackage = "com.android.launcher3",
            expectedPackage = "com.supercell.clashofclans",
            actionLabel = "Cari Tombol",
            unchangedFrames = 0,
            config = cfg,
            rules = rules
        )
        assertEquals(AiErrorType.APP_CRASHED_TO_HOME, crashDiag.errorType)
        assertEquals(AiRecoveryKind.RELAUNCH_APP, crashDiag.recovery.kind)

        // 2. Solid black freeze screen
        val blackFrame = Frame(200, 200, IntArray(200 * 200) { 0xFF000000.toInt() })
        assertTrue(VisionAiHash.isSolidFreezeScreen(blackFrame))
        val freezeDiag = OfflineErrorAiEngine.diagnose(
            frame = blackFrame,
            ocrBlocks = emptyList(),
            foregroundPackage = "com.game.test",
            expectedPackage = "com.game.test",
            actionLabel = "Klik",
            unchangedFrames = 2,
            config = cfg,
            rules = rules
        )
        assertEquals(AiErrorType.SCREEN_FROZEN, freezeDiag.errorType)
        assertEquals(AiRecoveryKind.FORCE_STOP_AND_RELAUNCH, freezeDiag.recovery.kind)

        // 3. Network disconnect OCR rule locates exact Retry button coordinates
        val netDiag = OfflineErrorAiEngine.diagnose(
            frame = normalFrame,
            ocrBlocks = listOf(
                OcrBlock("Koneksi terputus dari server", 40, 200, 260, 240),
                OcrBlock("Coba Lagi", 100, 320, 200, 360)
            ),
            foregroundPackage = "com.game.test",
            expectedPackage = "com.game.test",
            actionLabel = "Cari Loot",
            unchangedFrames = 0,
            config = cfg,
            rules = rules
        )
        assertEquals(AiErrorType.NETWORK_ERROR, netDiag.errorType)
        assertEquals(AiRecoveryKind.CLICK_POINT, netDiag.recovery.kind)
        assertEquals(150, netDiag.recovery.x)
        assertEquals(340, netDiag.recovery.y)

        // 4. Visual corner '×' close icon on top-right of screen when stuck
        val popupPx = IntArray(300 * 400) { 0xFF18181B.toInt() }
        val xCx = 260
        val xCy = 50
        for (k in -8..8) {
            for (t in -1..1) {
                popupPx[(xCy + k) * 300 + (xCx + k + t)] = 0xFFFFFFFF.toInt()
                popupPx[(xCy + k) * 300 + (xCx - k + t)] = 0xFFFFFFFF.toInt()
            }
        }
        val popupFrame = Frame(300, 400, popupPx)
        val xDiag = OfflineErrorAiEngine.diagnose(
            frame = popupFrame,
            ocrBlocks = emptyList(),
            foregroundPackage = "com.game.test",
            expectedPackage = "com.game.test",
            actionLabel = "Klik",
            unchangedFrames = 2,
            config = cfg,
            rules = rules
        )
        assertEquals(AiErrorType.POPUP_OBSTRUCTION, xDiag.errorType)
        assertEquals(AiRecoveryKind.CLICK_POINT, xDiag.recovery.kind)
        assertTrue(kotlin.math.abs(xDiag.recovery.x - xCx) <= 14)
        assertTrue(kotlin.math.abs(xDiag.recovery.y - xCy) <= 14)

        // 5. Visual Deadlock fallback
        val deadDiag = OfflineErrorAiEngine.diagnose(
            frame = normalFrame,
            ocrBlocks = emptyList(),
            foregroundPackage = "com.game.test",
            expectedPackage = "com.game.test",
            actionLabel = "Klik",
            unchangedFrames = 4,
            config = cfg,
            rules = rules
        )
        assertEquals(AiErrorType.VISUAL_DEADLOCK, deadDiag.errorType)
        assertEquals(AiRecoveryKind.PRESS_BACK, deadDiag.recovery.kind)
    }

    @Test
    fun wjaiPackCodec_roundTripsAndVerifiesSha256Integrity() {
        val pack = WjaiPack(
            manifest = WjaiPackManifest(
                id = "custom-rpg-v1",
                name = "RPG Helper Pack",
                version = "1.2.0",
                targetPackages = listOf("com.rpg.example")
            ),
            rules = listOf(
                WjaiErrorRule(
                    id = "rpg_popup",
                    errorType = AiErrorType.POPUP_OBSTRUCTION,
                    keywords = listOf("battle pass"),
                    recoveryKind = AiRecoveryKind.CLICK_POINT,
                    clickKeywords = listOf("tutup"),
                    priority = 80
                )
            ),
            tuning = WjaiTuning(aiAcceptThreshold = 0.74f)
        )
        val baos = ByteArrayOutputStream()
        WjaiPackCodec.encode(pack, baos, popupTemplatePngs = mapOf("close_x.png" to byteArrayOf(1, 2, 3, 4)))

        val decoded = WjaiPackCodec.decode(ByteArrayInputStream(baos.toByteArray()), verifyIntegrity = true)
        assertEquals("custom-rpg-v1", decoded.pack.manifest.id)
        assertEquals(1, decoded.pack.rules.size)
        assertEquals(0.74f, decoded.pack.tuning.aiAcceptThreshold, 0.001f)
        assertEquals(listOf("close_x.png"), decoded.pack.popupTemplateNames)
        assertTrue(decoded.pack.manifest.sha256.length == 64)
    }
}
