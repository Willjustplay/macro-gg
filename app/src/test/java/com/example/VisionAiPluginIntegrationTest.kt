package com.example

import com.example.automation.LogLevel
import com.example.automation.MacroRunner
import com.example.automation.MacroRuntime
import com.example.automation.VisualDebugEvent
import com.example.data.AiErrorType
import com.example.data.AiMatchCandidate
import com.example.data.AiMatchVerdict
import com.example.data.AiPluginConfig
import com.example.data.AiRecoveryAction
import com.example.data.AiRecoveryKind
import com.example.data.AiScreenDiagnosis
import com.example.data.BannedImageMode
import com.example.data.ClickAction
import com.example.data.ImageAction
import com.example.data.Macro
import com.example.data.RecordedGesture
import com.example.data.Region
import com.example.data.StuckRecoveryMode
import com.example.vision.Frame
import com.example.vision.OcrBlock
import com.example.vision.PreparedTemplate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies end-to-end integration of the external Wjust Vision AI Plugin hooks inside [MacroRunner]:
 * - Tier 1 Active-vs-Disabled Button Guard
 * - Tier 2 AI Image Refiner rescue + purple Visual Debug telemetry
 * - 64-bit dHash Visual Deadlock detection & safe Banned-Guard-protected AI recovery
 * - StuckRecoveryMode.AI_SMART_RECOVER
 * - Overlay Action Tester diagnostic attachment
 */
class VisionAiPluginIntegrationTest {

    private class FakeAiRuntime(
        override val screenWidth: Int = 120,
        override val screenHeight: Int = 120,
        var frame: Frame? = null,
        val templates: MutableMap<String, PreparedTemplate> = mutableMapOf(),
        var pluginAvailable: Boolean = true,
        var refineHandler: ((List<AiMatchCandidate>) -> AiMatchVerdict?)? = null,
        var diagnoseHandler: ((Int, String) -> AiScreenDiagnosis?)? = null
    ) : MacroRuntime {
        var now = 1_700_000_000_000L
        var stopped = false

        val clicks = mutableListOf<Pair<Int, Int>>()
        var backPresses = 0
        val debugEvents = mutableListOf<VisualDebugEvent>()
        val diagnoses = mutableListOf<AiScreenDiagnosis>()
        val logs = mutableListOf<String>()

        override fun isStopped(): Boolean = stopped
        override suspend fun waitIfPaused() {}
        override suspend fun sleep(ms: Long) { now += ms }
        override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
            clicks += x to y
            return true
        }
        override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean = true
        override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float): Boolean = true
        override suspend fun pressBack(): Boolean {
            backPresses++
            return true
        }
        override fun captureFrame(): Frame? = frame
        override fun samplePixelArgb(x: Int, y: Int): Int? = null
        override suspend fun recognizeText(region: Region?): List<OcrBlock> = emptyList()
        override fun loadTemplate(name: String): PreparedTemplate? = templates[name]
        override fun isVisualDebugEnabled(): Boolean = true
        override fun onVisualDebug(event: VisualDebugEvent) { debugEvents += event }
        override fun isAiPluginAvailable(): Boolean = pluginAvailable
        override suspend fun aiRefineImageMatch(
            frame: Frame,
            template: PreparedTemplate,
            candidates: List<AiMatchCandidate>,
            threshold: Double,
            config: AiPluginConfig
        ): AiMatchVerdict? = refineHandler?.invoke(candidates)

        override suspend fun aiDiagnoseScreenError(
            frame: Frame,
            ocrBlocks: List<OcrBlock>,
            foregroundPackage: String,
            expectedPackage: String,
            actionLabel: String,
            unchangedFrames: Int,
            config: AiPluginConfig,
            allowCloud: Boolean
        ): AiScreenDiagnosis? = diagnoseHandler?.invoke(unchangedFrames, actionLabel)

        override fun onAiDiagnosis(diagnosis: AiScreenDiagnosis) {
            diagnoses += diagnosis
        }
        override fun log(level: LogLevel, message: String) { logs += message }
        override fun nowMs(): Long = now
    }

    private fun buildPattern(patchSize: Int = 20, offsetX: Int = 40, offsetY: Int = 40): Pair<Frame, PreparedTemplate> {
        val w = 120
        val h = 120
        val pixels = IntArray(w * h) { 0xFF101820.toInt() }
        val tplPx = IntArray(patchSize * patchSize)
        for (y in 0 until patchSize) {
            for (x in 0 until patchSize) {
                val argb = (0xFF shl 24) or (((x * 13) % 255) shl 16) or (((y * 11) % 255) shl 8) or (((x + y) * 7) % 255)
                tplPx[y * patchSize + x] = argb
                pixels[(offsetY + y) * w + (offsetX + x)] = argb
            }
        }
        return Frame(w, h, pixels) to PreparedTemplate("btn.png", Frame(patchSize, patchSize, tplPx))
    }

    @Test
    fun macroRunner_tier1DisabledGuardBlocksGrayedOutButtonClick() = runBlocking {
        val (frame, tpl) = buildPattern()
        val rt = FakeAiRuntime(
            frame = frame,
            templates = mutableMapOf("btn.png" to tpl),
            refineHandler = { cands ->
                val c = cands.first()
                AiMatchVerdict(
                    accepted = false,
                    aiScore = 0.55,
                    bestX = c.x,
                    bestY = c.y,
                    width = c.width,
                    height = c.height,
                    isDisabledButton = true,
                    reason = "tombol abu-abu / cooldown"
                )
            }
        )
        val macro = Macro(
            name = "Disabled Guard Test",
            sourceWidth = 120,
            sourceHeight = 120,
            loopCount = 1,
            aiConfig = AiPluginConfig(enabled = true, guardDisabledButtons = true, autoRecoverErrors = false),
            actions = listOf(ImageAction(imageName = "btn.png", threshold = 0.80f, timeoutMs = 100, clickOnFound = true))
        )

        MacroRunner(rt).run(macro)
        assertEquals(0, rt.clicks.size)
        assertTrue(rt.debugEvents.any { it is VisualDebugEvent.AiVerdict && !it.accepted })
    }

    @Test
    fun macroRunner_tier2AiRescuesMissedImageAndEmitsAiVerdict() = runBlocking {
        val (frame, tpl) = buildPattern()
        // Add subtle noise so NCC drops below 0.99 threshold, allowing Tier 2 candidate extraction & rescue
        val noisy = frame.pixels.copyOf()
        for (i in noisy.indices step 3) noisy[i] = noisy[i] xor 0x00242424
        val noisyFrame = Frame(frame.width, frame.height, noisy)

        val rt = FakeAiRuntime(
            frame = noisyFrame,
            templates = mutableMapOf("btn.png" to tpl),
            refineHandler = { cands ->
                val c = cands.first()
                AiMatchVerdict(
                    accepted = true,
                    aiScore = 0.91,
                    bestX = c.x,
                    bestY = c.y,
                    width = c.width,
                    height = c.height,
                    reason = "cocok adaptif"
                )
            }
        )
        val macro = Macro(
            name = "AI Rescue Test",
            sourceWidth = 120,
            sourceHeight = 120,
            loopCount = 1,
            aiConfig = AiPluginConfig(enabled = true, enhanceImageDetection = true, guardDisabledButtons = false),
            actions = listOf(ImageAction(imageName = "btn.png", threshold = 0.99f, timeoutMs = 100, clickOnFound = true))
        )

        MacroRunner(rt).run(macro)
        assertEquals(1, rt.clicks.size)
        assertTrue(rt.debugEvents.any { it is VisualDebugEvent.AiVerdict && it.accepted })
    }

    @Test
    fun macroRunner_visualDeadlockTriggersAiRecoveryAndRespectsBannedGuard() = runBlocking {
        val (frame, bannedTpl) = buildPattern(patchSize = 20, offsetX = 50, offsetY = 50)
        val rt = FakeAiRuntime(
            frame = frame,
            templates = mutableMapOf("ban.png" to bannedTpl),
            diagnoseHandler = { unchanged, _ ->
                if (unchanged >= 2) {
                    AiScreenDiagnosis(
                        errorType = AiErrorType.POPUP_OBSTRUCTION,
                        confidence = 0.88f,
                        headline = "Pop-up di area banned",
                        recovery = AiRecoveryAction(kind = AiRecoveryKind.CLICK_POINT, x = 60, y = 60, label = "Tutup")
                    )
                } else null
            }
        )
        val macro = Macro(
            name = "Deadlock + Banned Guard",
            sourceWidth = 120,
            sourceHeight = 120,
            loopCount = 1,
            bannedGuardEnabled = true,
            bannedImages = listOf("ban.png"),
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 20,
            aiConfig = AiPluginConfig(
                enabled = true,
                detectVisualDeadlock = true,
                autoRecoverErrors = true,
                deadlockRepeatThreshold = 2
            ),
            actions = listOf(
                ClickAction(x = 10, y = 10, delayAfterMs = 0),
                ClickAction(x = 10, y = 10, delayAfterMs = 0),
                ClickAction(x = 10, y = 10, delayAfterMs = 0)
            )
        )

        MacroRunner(rt).run(macro)
        // AI diagnosis fired from identical frames, but its suggested click at (60,60) was BLOCKED by Banned Guard!
        assertEquals(1, rt.diagnoses.size)
        assertTrue(rt.clicks.none { it == (60 to 60) })
        assertTrue(rt.debugEvents.any { it is VisualDebugEvent.BannedBlocked })
    }

    @Test
    fun testSingleAction_attachesAiErrorDiagnosisToOverlayResult() = runBlocking {
        val blank = Frame(120, 120, IntArray(120 * 120) { 0xFF1F2937.toInt() })
        val (_, tpl) = buildPattern()
        val rt = FakeAiRuntime(
            frame = blank,
            templates = mutableMapOf("btn.png" to tpl),
            diagnoseHandler = { _, _ ->
                AiScreenDiagnosis(
                    errorType = AiErrorType.POPUP_OBSTRUCTION,
                    confidence = 0.90f,
                    headline = "Pop-up promo menutupi layar",
                    details = "Tombol tutup × terdeteksi di (100,15)",
                    recovery = AiRecoveryAction(kind = AiRecoveryKind.CLICK_POINT, x = 100, y = 15, label = "×")
                )
            }
        )
        val imgAct = ImageAction(id = "img_test", imageName = "btn.png", timeoutMs = 100, clickOnFound = true)
        val macro = Macro(
            name = "Overlay AI Diag",
            sourceWidth = 120,
            sourceHeight = 120,
            stuckRecoveryMode = StuckRecoveryMode.AI_SMART_RECOVER,
            aiConfig = AiPluginConfig(enabled = true, autoRecoverErrors = true, enhanceImageDetection = false),
            actions = listOf(imgAct)
        )

        val result = MacroRunner(rt).testSingleAction(macro, imgAct, dryRun = true)
        assertFalse(result.success)
        assertTrue("Expected AI diagnosis in headline: ${result.headline}", result.headline.contains("Pop-up promo"))
        assertEquals(0, rt.clicks.size) // dryRun never physically clicks recovery button
    }

    @Test
    fun tier2AiRefiner_filtersOutBannedCandidatesAndRescuesSafeCopy() = runBlocking {
        // Build 240x160 frame with:
        // - Copy #1 (exact match, NCC ~1.0) at (25, 30), right next to banned icon at (50, 30)
        // - Copy #2 (slightly noisy/glowing copy, NCC ~0.72 < 0.90) at (170, 95), FAR from banned icon!
        val w = 240
        val h = 160
        val pixels = IntArray(w * h) { 0xFF101820.toInt() }
        val patchSize = 20
        val tplPx = IntArray(patchSize * patchSize)
        val banPx = IntArray(patchSize * patchSize)
        for (y in 0 until patchSize) {
            for (x in 0 until patchSize) {
                val isBorder = x < 3 || x >= patchSize - 3 || y < 3 || y >= patchSize - 3
                val isDiag = kotlin.math.abs(x - y) <= 2
                val isCross = (x in 8..11) && (y in 5..14)
                val targetArgb = when {
                    isBorder -> 0xFF00E5FF.toInt()
                    isCross -> 0xFFFFFFFF.toInt()
                    isDiag -> 0xFF38BDF8.toInt()
                    else -> 0xFF0F172A.toInt()
                }
                val banArgb = if ((x == y) || (x + y == patchSize - 1)) 0xFFFF1744.toInt() else 0xFFFFEA00.toInt()
                tplPx[y * patchSize + x] = targetArgb
                banPx[y * patchSize + x] = banArgb
                // Stamp Copy #1 near banned icon
                pixels[(30 + y) * w + (25 + x)] = targetArgb
                pixels[(30 + y) * w + (50 + x)] = banArgb
                // Stamp Copy #2 with realistic glowing highlight overlay on one corner so Tier 1 NCC ~0.78 < 0.92
                val glowed = if (x in 11..16 && y in 4..10) 0xFFFEF08A.toInt() else targetArgb
                pixels[(95 + y) * w + (170 + x)] = glowed
            }
        }
        val frame = Frame(w, h, pixels)
        val tpl = PreparedTemplate("btn.png", Frame(patchSize, patchSize, tplPx))
        val banTpl = PreparedTemplate("ban.png", Frame(patchSize, patchSize, banPx))
        var seenCandidates: List<AiMatchCandidate> = emptyList()
        val rt = FakeAiRuntime(
            screenWidth = w,
            screenHeight = h,
            frame = frame,
            templates = mutableMapOf("btn.png" to tpl, "ban.png" to banTpl),
            refineHandler = { cands ->
                seenCandidates = cands
                val c = cands.first()
                AiMatchVerdict(
                    accepted = true,
                    aiScore = 0.89,
                    bestX = c.x,
                    bestY = c.y,
                    width = c.width,
                    height = c.height,
                    reason = "AI rescue safe copy"
                )
            }
        )
        val macro = Macro(
            name = "AI + Banned Safe Copy",
            sourceWidth = w,
            sourceHeight = h,
            bannedGuardEnabled = true,
            bannedImages = listOf("ban.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 40,
            aiConfig = AiPluginConfig(enabled = true, enhanceImageDetection = true, guardDisabledButtons = false),
            actions = listOf(
                ImageAction(
                    imageName = "btn.png",
                    threshold = 0.92f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertTrue("AI should receive only safe candidates away from banned icon, got $seenCandidates", seenCandidates.isNotEmpty())
        assertTrue(
            "Banned copy near (25,30) must have been filtered out before AI call: $seenCandidates",
            seenCandidates.none { it.x < 60 && it.y < 60 }
        )
        assertEquals(1, rt.clicks.size)
        val (cx, cy) = rt.clicks.single()
        assertTrue("Expected AI-rescued safe click X near 180, got $cx", kotlin.math.abs(cx - 180) <= 4)
        assertTrue("Expected AI-rescued safe click Y near 105, got $cy", kotlin.math.abs(cy - 105) <= 4)
    }
}
