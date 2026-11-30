package com.example

import com.example.automation.LogLevel
import com.example.automation.MacroRunner
import com.example.automation.MacroRuntime
import com.example.data.BannedColor
import com.example.data.BannedImageMode
import com.example.data.BranchConditionType
import com.example.data.BranchNavigationMode
import com.example.data.BranchOutcomeAction
import com.example.data.BranchRouteRule
import com.example.data.BranchRouterAction
import com.example.data.ClickAction
import com.example.data.GoToBranchAction
import com.example.data.ImageAction
import com.example.data.ImageMatchMode
import com.example.data.LongPressAction
import com.example.data.Macro
import com.example.data.MacroBranch
import com.example.data.MacroBundleCodec
import com.example.data.MultiImageScanMode
import com.example.data.NotFoundMode
import com.example.data.RecordedGesture
import com.example.data.Region
import com.example.data.TextAction
import com.example.data.TextCompareMode
import com.example.data.TrackInteractionMode
import com.example.data.TrackObjectAction
import com.example.data.branchIdOfAction
import com.example.data.imageNames
import com.example.data.moveActionToBranch
import com.example.vision.ColorUtil
import com.example.vision.Frame
import com.example.vision.OcrBlock
import com.example.vision.PreparedTemplate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

class BranchAndBannedImageTest {

    private class FakeRuntime(
        private val frameProvider: () -> Frame? = { null },
        private val templates: Map<String, PreparedTemplate> = emptyMap(),
        private val textProvider: () -> List<OcrBlock> = { emptyList() },
        private val pixelProvider: (Int, Int) -> Int? = { x, y ->
            val f = frameProvider()
            if (f != null && x in 0 until f.width && y in 0 until f.height) {
                f.pixels[y * f.width + x]
            } else null
        },
        override val screenWidth: Int = 200,
        override val screenHeight: Int = 200
    ) : MacroRuntime {
        val clicks = mutableListOf<Triple<Int, Int, Long>>()
        val logs = mutableListOf<String>()
        val templateLoadCounts = mutableMapOf<String, Int>()
        var frameCaptureCount = 0
        var stopped = false
        var fakeClockMs = 1_000L

        override fun isStopped(): Boolean = stopped
        override suspend fun waitIfPaused() {}
        override suspend fun sleep(ms: Long) { fakeClockMs += ms }
        override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
            clicks += Triple(x, y, durationMs)
            return true
        }
        override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean = true
        override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float): Boolean = true
        override fun captureFrame(): Frame? {
            frameCaptureCount++
            return frameProvider()
        }
        override fun samplePixelArgb(x: Int, y: Int): Int? = pixelProvider(x, y)
        override suspend fun recognizeText(region: Region?): List<OcrBlock> = textProvider()
        override fun loadTemplate(name: String): PreparedTemplate? {
            templateLoadCounts[name] = (templateLoadCounts[name] ?: 0) + 1
            return templates[name]
        }
        override fun log(level: LogLevel, message: String) { logs += message }
        override fun nowMs(): Long = fakeClockMs
    }

    /** Generates a distinct, high-contrast pattern patch so NCC matching is deterministic and unambiguous. */
    private fun makePatternFrame(w: Int, h: Int, seed: Int): Frame {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val v = when (seed) {
                    1 -> {
                        // Diagonal + checkerboard bright cyan/navy target
                        val chk = ((x / 3) + (y / 3)) % 2 == 0
                        if (chk) 0xFF00E5FF.toInt() else 0xFF102A43.toInt()
                    }
                    2 -> {
                        // Distinct red/yellow cross warning icon (banned)
                        val cross = (x == y) || (x + y == w - 1) || (x in (w / 2 - 2)..(w / 2 + 2))
                        if (cross) 0xFFFF1744.toInt() else 0xFFFFEA00.toInt()
                    }
                    else -> {
                        val stripe = (y / 4) % 2 == 0
                        if (stripe) 0xFF00E676.toInt() else 0xFF311B92.toInt()
                    }
                }
                px[y * w + x] = v
            }
        }
        return Frame(w, h, px)
    }

    private fun blankScreen(w: Int = 200, h: Int = 200, bgColor: Int = 0xFF1E293B.toInt()): Frame {
        return Frame(w, h, IntArray(w * h) { bgColor })
    }

    private fun stamp(screen: Frame, patch: Frame, dstX: Int, dstY: Int) {
        for (y in 0 until patch.height) {
            val sy = dstY + y
            if (sy !in 0 until screen.height) continue
            for (x in 0 until patch.width) {
                val sx = dstX + x
                if (sx !in 0 until screen.width) continue
                screen.pixels[sy * screen.width + sx] = patch.pixels[y * patch.width + x]
            }
        }
    }

    @Test
    fun branchRouter_matchesConditionAndSwitchesBranchPermanently() = runTest {
        val screen = blankScreen(200, 200, bgColor = 0xFF111111.toInt())
        // Paint green pixel at (50, 60)
        screen.pixels[60 * 200 + 50] = 0xFF00FF00.toInt()

        val rt = FakeRuntime(frameProvider = { screen })
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 200,
            sourceHeight = 200,
            actions = listOf(
                ClickAction(x = 1, y = 1, delayAfterMs = 0),
                BranchRouterAction(
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    rules = listOf(
                        BranchRouteRule(
                            label = "Teks Kalah",
                            conditionType = BranchConditionType.TEXT,
                            textQuery = "DEFEAT",
                            outcome = BranchOutcomeAction.SWITCH_BRANCH,
                            targetBranchId = "b_lose",
                            targetBranchName = "Kalah"
                        ),
                        BranchRouteRule(
                            label = "Warna Hijau Menang",
                            conditionType = BranchConditionType.COLOR,
                            x = 50,
                            y = 60,
                            color = "#00FF00",
                            tolerance = 10,
                            clickOnFound = true,
                            outcome = BranchOutcomeAction.SWITCH_BRANCH,
                            targetBranchId = "b_win",
                            targetBranchName = "Menang"
                        )
                    ),
                    fallbackOutcome = BranchOutcomeAction.SWITCH_BRANCH,
                    fallbackBranchId = "b_fallback"
                ),
                // Must NOT run because SWITCH_BRANCH permanently left Jalur Utama
                ClickAction(x = 99, y = 99, delayAfterMs = 0)
            ),
            branches = listOf(
                MacroBranch(
                    id = "b_win",
                    name = "Menang",
                    actions = listOf(ClickAction(x = 77, y = 77, delayAfterMs = 0))
                ),
                MacroBranch(
                    id = "b_lose",
                    name = "Kalah",
                    actions = listOf(ClickAction(x = 88, y = 88, delayAfterMs = 0))
                ),
                MacroBranch(
                    id = "b_fallback",
                    name = "Fallback",
                    actions = listOf(ClickAction(x = 66, y = 66, delayAfterMs = 0))
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(
            listOf(1 to 1, 50 to 60, 77 to 77),
            rt.clicks.map { it.first to it.second }
        )
    }

    @Test
    fun branchRouter_fallbackTriggersWhenScreenResultDoesNotMatch() = runTest {
        val screen = blankScreen(200, 200, bgColor = 0xFF111111.toInt())
        val rt = FakeRuntime(
            frameProvider = { screen },
            textProvider = { listOf(OcrBlock("LOADING...", 10, 10, 120, 40)) }
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 200,
            sourceHeight = 200,
            actions = listOf(
                BranchRouterAction(
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    rules = listOf(
                        BranchRouteRule(
                            label = "Hasil Diharapkan",
                            conditionType = BranchConditionType.TEXT,
                            compareMode = TextCompareMode.CONTAINS,
                            textQuery = "VICTORY",
                            outcome = BranchOutcomeAction.CONTINUE
                        )
                    ),
                    fallbackOutcome = BranchOutcomeAction.CALL_BRANCH_RETURN,
                    fallbackBranchId = "b_fix_dir",
                    fallbackBranchName = "Perbaiki Arah"
                ),
                // Because fallback is CALL_BRANCH_RETURN, after b_fix_dir finishes, this MUST run!
                ClickAction(x = 120, y = 120, delayAfterMs = 0)
            ),
            branches = listOf(
                MacroBranch(
                    id = "b_fix_dir",
                    name = "Perbaiki Arah",
                    actions = listOf(
                        ClickAction(x = 40, y = 40, delayAfterMs = 0),
                        ClickAction(x = 45, y = 45, delayAfterMs = 0)
                    )
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(
            listOf(40 to 40, 45 to 45, 120 to 120),
            rt.clicks.map { it.first to it.second }
        )
    }

    @Test
    fun goToBranch_callAndReturnRunsBranchThenResumesCaller() = runTest {
        val rt = FakeRuntime()
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 200,
            sourceHeight = 200,
            actions = listOf(
                ClickAction(x = 10, y = 10, delayAfterMs = 0),
                GoToBranchAction(
                    targetBranchId = "b_sub",
                    targetBranchName = "SubRute",
                    mode = BranchNavigationMode.CALL_AND_RETURN,
                    delayAfterMs = 0
                ),
                ClickAction(x = 30, y = 30, delayAfterMs = 0)
            ),
            branches = listOf(
                MacroBranch(
                    id = "b_sub",
                    name = "SubRute",
                    actions = listOf(ClickAction(x = 20, y = 20, delayAfterMs = 0))
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(
            listOf(10 to 10, 20 to 20, 30 to 30),
            rt.clicks.map { it.first to it.second }
        )
    }

    @Test
    fun imageAction_notFoundSwitchesToRecoveryBranch() = runTest {
        val screen = blankScreen(200, 200)
        val targetPatch = makePatternFrame(24, 24, seed = 1)
        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf("missing.png" to PreparedTemplate("missing.png", targetPatch))
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 200,
            sourceHeight = 200,
            actions = listOf(
                ImageAction(
                    imageName = "missing.png",
                    threshold = 0.85f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    notFound = NotFoundMode.SWITCH_BRANCH,
                    notFoundBranchId = "b_recover"
                ),
                // Skipped because SWITCH_BRANCH changed sequence permanently
                ClickAction(x = 99, y = 99, delayAfterMs = 0)
            ),
            branches = listOf(
                MacroBranch(
                    id = "b_recover",
                    name = "Recovery",
                    actions = listOf(ClickAction(x = 55, y = 55, delayAfterMs = 0))
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(listOf(55 to 55), rt.clicks.map { it.first to it.second })
    }

    @Test
    fun imageAction_repeatedClicksFiresExactCountAndDuration() = runTest {
        val screen = blankScreen(200, 200)
        val targetPatch = makePatternFrame(24, 24, seed = 1)
        stamp(screen, targetPatch, 80, 60) // center = (92, 72)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf("btn.png" to PreparedTemplate("btn.png", targetPatch))
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 200,
            sourceHeight = 200,
            actions = listOf(
                ImageAction(
                    imageName = "btn.png",
                    threshold = 0.80f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true,
                    clickCount = 4,
                    clickIntervalMs = 60L,
                    clickDurationMs = 75L
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(4, rt.clicks.size)
        rt.clicks.forEach { (x, y, dur) ->
            assertTrue("Expected click X near 92, got $x", kotlin.math.abs(x - 92) <= 2)
            assertTrue("Expected click Y near 72, got $y", kotlin.math.abs(y - 72) <= 2)
            assertEquals(75L, dur)
        }
    }

    @Test
    fun imageAction_bannedBlockIfPresentCancelsClickAndRunsElse() = runTest {
        val screen = blankScreen(200, 200)
        val targetPatch = makePatternFrame(24, 24, seed = 1)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)
        stamp(screen, targetPatch, 30, 30)
        stamp(screen, bannedPatch, 140, 140)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "target.png" to PreparedTemplate("target.png", targetPatch),
                "banned.png" to PreparedTemplate("banned.png", bannedPatch)
            )
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 200,
            sourceHeight = 200,
            actions = listOf(
                ImageAction(
                    imageName = "target.png",
                    threshold = 0.80f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true,
                    bannedImages = listOf("banned.png"),
                    bannedThreshold = 0.80f,
                    bannedMode = BannedImageMode.BLOCK_IF_PRESENT,
                    elseActions = listOf(ClickAction(x = 180, y = 180, delayAfterMs = 0))
                )
            )
        )

        MacroRunner(rt).run(macro)

        // Target at (42,42) must NOT be clicked; only elseAction at (180,180) runs!
        assertEquals(listOf(180 to 180), rt.clicks.map { it.first to it.second })
    }

    @Test
    fun imageAction_bannedAvoidMatchAreaSkipsBannedTargetAndClicksSafeCopy() = runTest {
        val screen = blankScreen(240, 160)
        val targetPatch = makePatternFrame(24, 24, seed = 1)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)

        // Copy #1 of target at (30, 40) -> center (42, 52), right next to banned icon at (56, 40) -> MUST BE AVOIDED!
        stamp(screen, targetPatch, 30, 40)
        stamp(screen, bannedPatch, 56, 40)

        // Copy #2 of target at (170, 90) -> center (182, 102), far from banned icon -> SAFE TO CLICK!
        stamp(screen, targetPatch, 170, 90)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "target.png" to PreparedTemplate("target.png", targetPatch),
                "banned.png" to PreparedTemplate("banned.png", bannedPatch)
            ),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            actions = listOf(
                ImageAction(
                    imageName = "target.png",
                    threshold = 0.80f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true,
                    clickCount = 2,
                    clickIntervalMs = 40L,
                    bannedImages = listOf("banned.png"),
                    bannedThreshold = 0.80f,
                    bannedMode = BannedImageMode.AVOID_MATCH_AREA,
                    bannedAvoidRadiusPx = 45
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals("Should click the safe copy twice", 2, rt.clicks.size)
        rt.clicks.forEach { (x, y, _) ->
            assertTrue("Expected safe click X near 182 (avoiding 42), got $x", kotlin.math.abs(x - 182) <= 3)
            assertTrue("Expected safe click Y near 102 (avoiding 52), got $y", kotlin.math.abs(y - 102) <= 3)
        }
    }

    @Test
    fun wjmBundlePreservesBranchesBannedImagesAndRouterImages() {
        val macro = Macro(
            id = "m_branch_test",
            name = "Macro Cabang & Banned",
            actions = listOf(
                ImageAction(
                    imageName = "btn_play.png",
                    clickCount = 3,
                    clickIntervalMs = 120L,
                    bannedImages = listOf("icon_bom.png"),
                    bannedMode = BannedImageMode.AVOID_MATCH_AREA,
                    notFound = NotFoundMode.SWITCH_BRANCH,
                    notFoundBranchId = "branch_alt"
                )
            ),
            branches = listOf(
                MacroBranch(
                    id = "branch_alt",
                    name = "Jalur Alternatif",
                    colorHex = "#06B6D4",
                    actions = listOf(
                        BranchRouterAction(
                            rules = listOf(
                                BranchRouteRule(
                                    label = "Cek Bonus",
                                    conditionType = BranchConditionType.IMAGE,
                                    imageName = "bonus.png",
                                    outcome = BranchOutcomeAction.SWITCH_BRANCH,
                                    targetBranchId = ""
                                )
                            ),
                            fallbackOutcome = BranchOutcomeAction.STOP_MACRO
                        )
                    )
                )
            )
        )

        val referenced = macro.imageNames()
        assertEquals(setOf("btn_play.png", "icon_bom.png", "bonus.png"), referenced)

        val fakePngs = mapOf(
            "btn_play.png" to byteArrayOf(1, 2, 3, 4),
            "icon_bom.png" to byteArrayOf(5, 6, 7, 8),
            "bonus.png" to byteArrayOf(9, 10, 11, 12)
        )

        val out = ByteArrayOutputStream()
        val exportRes = MacroBundleCodec.writeEncryptedMacroWjm(
            root = macro,
            lookupMacro = { null },
            loadImage = { name -> fakePngs[name]?.let { name to it } },
            output = out
        )
        assertEquals(3, exportRes.imagesExported)

        val decoded = MacroBundleCodec.readEncryptedWjm(out.toByteArray().inputStream())
        val restored = decoded.macros.single()
        assertEquals(1, restored.branches.size)
        assertEquals("Jalur Alternatif", restored.branches.first().name)
        val restoredImg = restored.actions.first() as ImageAction
        assertEquals(3, restoredImg.clickCount)
        assertEquals(120L, restoredImg.clickIntervalMs)
        assertEquals(listOf("icon_bom.png"), restoredImg.bannedImages)
        assertEquals("branch_alt", restoredImg.notFoundBranchId)
        assertArrayEquals(fakePngs["icon_bom.png"], decoded.images["icon_bom.png"])
        assertArrayEquals(fakePngs["bonus.png"], decoded.images["bonus.png"])
    }

    @Test
    fun globalBannedGuard_avoidMatchAreaBlocksClickOnBannedImageButAllowsSafeClick() = runTest {
        val screen = blankScreen(200, 200)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)
        // Stamp banned icon at (40, 40) -> covers [40..64, 40..64], center (52, 52)
        stamp(screen, bannedPatch, 40, 40)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf("banned.png" to PreparedTemplate("banned.png", bannedPatch))
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 200,
            sourceHeight = 200,
            bannedGuardEnabled = true,
            bannedImages = listOf("banned.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 25,
            actions = listOf(
                ClickAction(x = 52, y = 52, delayAfterMs = 0),   // directly on banned image -> BLOCKED!
                ClickAction(x = 170, y = 170, delayAfterMs = 0)  // far from banned image -> ALLOWED!
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(listOf(170 to 170), rt.clicks.map { it.first to it.second })
        assertTrue(rt.logs.any { it.contains("DIBLOKIR") })
    }

    @Test
    fun globalBannedGuard_blockIfPresentBlocksClickAndLongPressAnywhereOnScreen() = runTest {
        val screen = blankScreen(200, 200)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)
        stamp(screen, bannedPatch, 140, 140)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf("banned.png" to PreparedTemplate("banned.png", bannedPatch))
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 200,
            sourceHeight = 200,
            bannedGuardEnabled = true,
            bannedImages = listOf("banned.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.BLOCK_IF_PRESENT,
            actions = listOf(
                ClickAction(x = 15, y = 15, delayAfterMs = 0),
                LongPressAction(x = 30, y = 30, durationMs = 400L, delayAfterMs = 0)
            )
        )

        MacroRunner(rt).run(macro)

        assertTrue("All clicks must be blocked when global BLOCK_IF_PRESENT image is visible", rt.clicks.isEmpty())
    }

    @Test
    fun globalBannedGuard_integratesWithImageActionToAvoidBannedCopy() = runTest {
        val screen = blankScreen(240, 160)
        val targetPatch = makePatternFrame(24, 24, seed = 1)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)

        // Copy #1 near banned icon -> avoided by global guard even though ImageAction.bannedImages is empty!
        stamp(screen, targetPatch, 30, 40)
        stamp(screen, bannedPatch, 56, 40)
        // Copy #2 far away -> safe!
        stamp(screen, targetPatch, 170, 90)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "target.png" to PreparedTemplate("target.png", targetPatch),
                "banned.png" to PreparedTemplate("banned.png", bannedPatch)
            ),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            bannedGuardEnabled = true,
            bannedImages = listOf("banned.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 45,
            actions = listOf(
                ImageAction(
                    imageName = "target.png",
                    threshold = 0.80f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(1, rt.clicks.size)
        val (cx, cy, _) = rt.clicks.single()
        assertTrue("Expected safe click X near 182, got $cx", kotlin.math.abs(cx - 182) <= 3)
        assertTrue("Expected safe click Y near 102, got $cy", kotlin.math.abs(cy - 102) <= 3)
    }

    @Test
    fun moveActionToBranch_movesBetweenMainAndNamedBranchesAndWjmBundlesGlobalBannedImages() {
        val click1 = ClickAction(id = "a_move", x = 10, y = 20)
        val click2 = ClickAction(id = "a_stay", x = 30, y = 40)
        val initial = Macro(
            id = "m_move_test",
            name = "Move & Global Ban",
            bannedGuardEnabled = true,
            bannedImages = listOf("global_ban.png"),
            bannedThreshold = 0.85f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 75,
            actions = listOf(click1, click2),
            branches = listOf(MacroBranch(id = "b_alt", name = "Alternatif"))
        )

        assertEquals("", initial.branchIdOfAction("a_move"))
        val movedToAlt = initial.moveActionToBranch("a_move", "b_alt")
        assertEquals(listOf("a_stay"), movedToAlt.actions.map { it.id })
        assertEquals(listOf("a_move"), movedToAlt.branches.single().actions.map { it.id })
        assertEquals("b_alt", movedToAlt.branchIdOfAction("a_move"))

        val movedBack = movedToAlt.moveActionToBranch("a_move", "")
        assertEquals(listOf("a_stay", "a_move"), movedBack.actions.map { it.id })
        assertTrue(movedBack.branches.single().actions.isEmpty())
        assertEquals("", movedBack.branchIdOfAction("a_move"))

        // Global bannedImages must be bundled into .wjm and restored cleanly!
        assertEquals(setOf("global_ban.png"), movedBack.imageNames())
        val fakePngs = mapOf("global_ban.png" to byteArrayOf(7, 8, 9, 10))
        val out = ByteArrayOutputStream()
        val exportRes = MacroBundleCodec.writeEncryptedMacroWjm(
            root = movedBack,
            lookupMacro = { null },
            loadImage = { n -> fakePngs[n]?.let { n to it } },
            output = out
        )
        assertEquals(1, exportRes.imagesExported)

        val decoded = MacroBundleCodec.readEncryptedWjm(out.toByteArray().inputStream())
        val restored = decoded.macros.single()
        assertTrue(restored.bannedGuardEnabled)
        assertEquals(listOf("global_ban.png"), restored.bannedImages)
        assertEquals(0.85f, restored.bannedThreshold)
        assertEquals(75, restored.bannedAvoidRadiusPx)
        assertArrayEquals(fakePngs["global_ban.png"], decoded.images["global_ban.png"])
    }

    @Test
    fun globalBannedGuard_clickActionNearBannedRedirectsToSafeSimilarObject() = runTest {
        val screen = blankScreen(240, 160)
        val buttonPatch = makePatternFrame(24, 24, seed = 1)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)

        // Button #1 at (30, 40) -> center (42, 52), right next to banned icon at (58, 40)
        stamp(screen, buttonPatch, 30, 40)
        stamp(screen, bannedPatch, 58, 40)
        // Button #2 (visually identical!) at (170, 90) -> center (182, 102), safe from banned icon!
        stamp(screen, buttonPatch, 170, 90)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf("banned.png" to PreparedTemplate("banned.png", bannedPatch)),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            bannedGuardEnabled = true,
            bannedImages = listOf("banned.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 45,
            actions = listOf(
                ClickAction(x = 42, y = 52, delayAfterMs = 0)
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals("Should redirect click to safe similar object instead of canceling", 1, rt.clicks.size)
        val (cx, cy, _) = rt.clicks.single()
        assertTrue("Expected redirected click X near 182, got $cx", kotlin.math.abs(cx - 182) <= 3)
        assertTrue("Expected redirected click Y near 102, got $cy", kotlin.math.abs(cy - 102) <= 3)
        assertTrue(rt.logs.any { it.contains("dialihkan ke objek serupa aman") })
    }

    @Test
    fun globalBannedGuard_clickActionNearBannedBlocksWhenNoSafeSimilarExists() = runTest {
        val screen = blankScreen(240, 160)
        val buttonPatch = makePatternFrame(24, 24, seed = 1)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)

        // Only Button #1 next to banned icon — no safe copy anywhere on screen!
        stamp(screen, buttonPatch, 30, 40)
        stamp(screen, bannedPatch, 58, 40)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf("banned.png" to PreparedTemplate("banned.png", bannedPatch)),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            bannedGuardEnabled = true,
            bannedImages = listOf("banned.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 45,
            actions = listOf(
                ClickAction(x = 42, y = 52, delayAfterMs = 0)
            )
        )

        MacroRunner(rt).run(macro)

        assertTrue("Click must remain blocked when no safe similar target exists", rt.clicks.isEmpty())
        assertTrue(rt.logs.any { it.contains("DIBLOKIR") })
    }

    @Test
    fun imageAction_offsetLandingOnBannedSkipsFirstCopyAndClicksSafeSecondCopy() = runTest {
        val screen = blankScreen(260, 180)
        val targetPatch = makePatternFrame(24, 24, seed = 1)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)

        // Copy #1 at (20, 40) -> center (32, 52); offset +40 lands at (72, 52) right on banned icon [60..84]!
        // Notice target box [20..44] itself does NOT overlap [60..84] ± 10 — only the click offset does!
        stamp(screen, targetPatch, 20, 40)
        stamp(screen, bannedPatch, 60, 40)
        // Copy #2 at (150, 100) -> center (162, 112); offset +40 lands safely at (202, 112)
        stamp(screen, targetPatch, 150, 100)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "target.png" to PreparedTemplate("target.png", targetPatch),
                "banned.png" to PreparedTemplate("banned.png", bannedPatch)
            ),
            screenWidth = 260,
            screenHeight = 180
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 260,
            sourceHeight = 180,
            bannedGuardEnabled = true,
            bannedImages = listOf("banned.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 10,
            actions = listOf(
                ImageAction(
                    imageName = "target.png",
                    threshold = 0.80f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true,
                    offsetX = 40,
                    offsetY = 0
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(1, rt.clicks.size)
        val (cx, cy, _) = rt.clicks.single()
        assertTrue("Expected safe offset click X near 202, got $cx", kotlin.math.abs(cx - 202) <= 3)
        assertTrue("Expected safe offset click Y near 112, got $cy", kotlin.math.abs(cy - 112) <= 3)
    }

    @Test
    fun imageAction_multiScaleAvoidsBannedCopyAndClicksSafeScaledCopy() = runTest {
        val screen = blankScreen(240, 160)
        // High-res 32x32 target template with smooth large geometric features (no 3px checkerboard aliasing)
        fun makeGeometricTarget(size: Int): Frame {
            val px = IntArray(size * size)
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val nx = x.toDouble() / size
                    val ny = y.toDouble() / size
                    val argb = when {
                        nx < 0.14 || nx > 0.86 || ny < 0.14 || ny > 0.86 -> 0xFF00E5FF.toInt()
                        nx < 0.5 && ny < 0.5 -> 0xFF102A43.toInt()
                        nx >= 0.5 && ny >= 0.5 -> 0xFF0284C7.toInt()
                        kotlin.math.abs(nx - ny) < 0.16 -> 0xFFF8FAFC.toInt()
                        else -> 0xFF1E3A8A.toInt()
                    }
                    px[y * size + x] = argb
                }
            }
            return Frame(size, size, px)
        }
        val bigTargetTplFrame = makeGeometricTarget(32)
        val exactScaledPatch = makeGeometricTarget(24)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)

        // Copy #1 at (30, 40) next to banned icon at (58, 40)
        stamp(screen, exactScaledPatch, 30, 40)
        stamp(screen, bannedPatch, 58, 40)
        // Copy #2 at (170, 90) safe!
        stamp(screen, exactScaledPatch, 170, 90)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "target_big.png" to PreparedTemplate("target_big.png", bigTargetTplFrame),
                "banned.png" to PreparedTemplate("banned.png", bannedPatch)
            ),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            autoScaleResolution = true,
            bannedGuardEnabled = true,
            bannedImages = listOf("banned.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 45,
            actions = listOf(
                ImageAction(
                    imageName = "target_big.png",
                    threshold = 0.78f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals("Multi-scale search should click the safe scaled copy", 1, rt.clicks.size)
        val (cx, cy, _) = rt.clicks.single()
        assertTrue("Expected safe multi-scale click X near 182, got $cx", kotlin.math.abs(cx - 182) <= 5)
        assertTrue("Expected safe multi-scale click Y near 102, got $cy", kotlin.math.abs(cy - 102) <= 5)
    }

    @Test
    fun branchRouter_imageRuleAvoidsBannedCopyAndClicksSafeCopy() = runTest {
        val screen = blankScreen(240, 160)
        val targetPatch = makePatternFrame(24, 24, seed = 1)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)

        stamp(screen, targetPatch, 30, 40)
        stamp(screen, bannedPatch, 58, 40)
        stamp(screen, targetPatch, 170, 90)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "target.png" to PreparedTemplate("target.png", targetPatch),
                "banned.png" to PreparedTemplate("banned.png", bannedPatch)
            ),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            bannedGuardEnabled = true,
            bannedImages = listOf("banned.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 45,
            actions = listOf(
                BranchRouterAction(
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    rules = listOf(
                        BranchRouteRule(
                            label = "Cari Target Aman",
                            conditionType = BranchConditionType.IMAGE,
                            imageName = "target.png",
                            threshold = 0.80f,
                            clickOnFound = true,
                            outcome = BranchOutcomeAction.CONTINUE
                        )
                    ),
                    fallbackOutcome = BranchOutcomeAction.CONTINUE
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(1, rt.clicks.size)
        val (cx, cy, _) = rt.clicks.single()
        assertTrue("Expected router safe click X near 182, got $cx", kotlin.math.abs(cx - 182) <= 3)
        assertTrue("Expected router safe click Y near 102, got $cy", kotlin.math.abs(cy - 102) <= 3)
    }

    @Test
    fun textAction_ocrAvoidsTextBlockNearBannedAndClicksSafeCopy() = runTest {
        val screen = blankScreen(240, 160)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)
        stamp(screen, bannedPatch, 58, 40)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf("banned.png" to PreparedTemplate("banned.png", bannedPatch)),
            textProvider = {
                listOf(
                    // First "Claim" sits right next to banned icon at (58, 40) -> MUST BE SKIPPED!
                    OcrBlock("Claim", left = 25, top = 42, right = 55, bottom = 60),
                    // Second "Claim" is far from banned icon -> SAFE TO CLICK!
                    OcrBlock("Claim", left = 165, top = 92, right = 205, bottom = 112)
                )
            },
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            bannedGuardEnabled = true,
            bannedImages = listOf("banned.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 45,
            actions = listOf(
                TextAction(
                    query = "Claim",
                    compareMode = TextCompareMode.CONTAINS,
                    clickOnFound = true,
                    timeoutMs = 0,
                    delayAfterMs = 0
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(1, rt.clicks.size)
        val (cx, cy, _) = rt.clicks.single()
        assertTrue("Expected safe OCR click X near 185, got $cx", kotlin.math.abs(cx - 185) <= 3)
        assertTrue("Expected safe OCR click Y near 102, got $cy", kotlin.math.abs(cy - 102) <= 3)
    }

    @Test
    fun trackObjectAction_avoidsBannedCopyAndLocksOntoSafeCopy() = runTest {
        val screen = blankScreen(240, 160)
        val targetPatch = makePatternFrame(24, 24, seed = 1)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)

        stamp(screen, targetPatch, 30, 40)
        stamp(screen, bannedPatch, 58, 40)
        stamp(screen, targetPatch, 170, 90)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "target.png" to PreparedTemplate("target.png", targetPatch),
                "banned.png" to PreparedTemplate("banned.png", bannedPatch)
            ),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            bannedGuardEnabled = true,
            bannedImages = listOf("banned.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 45,
            actions = listOf(
                TrackObjectAction(
                    imageName = "target.png",
                    threshold = 0.80f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    interactionMode = TrackInteractionMode.TAP_ONCE,
                    useColorMatch = false,
                    prioritizeMotion = false
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(1, rt.clicks.size)
        val (cx, cy, _) = rt.clicks.single()
        assertTrue("Expected TrackObject safe click X near 182, got $cx", kotlin.math.abs(cx - 182) <= 3)
        assertTrue("Expected TrackObject safe click Y near 102, got $cy", kotlin.math.abs(cy - 102) <= 3)
    }

    @Test
    fun imageAction_multiImageSequentialFallbackOnMissingFirst() = runTest {
        val screen = blankScreen(240, 160)
        val img1Patch = makePatternFrame(24, 24, seed = 1)
        val img2Patch = makePatternFrame(24, 24, seed = 3)
        // Only img2 is present on screen at (160, 80) -> center (172, 92); img1 is absent!
        stamp(screen, img2Patch, 160, 80)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "img1.png" to PreparedTemplate("img1.png", img1Patch),
                "img2.png" to PreparedTemplate("img2.png", img2Patch)
            ),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            actions = listOf(
                ImageAction(
                    imageName = "img1.png",
                    extraImageNames = listOf("img2.png"),
                    multiImageMode = MultiImageScanMode.SEQUENTIAL_FALLBACK,
                    threshold = 0.80f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(1, rt.clicks.size)
        val (cx, cy, _) = rt.clicks.single()
        assertTrue("Expected fallback click on img2 X near 172, got $cx", kotlin.math.abs(cx - 172) <= 3)
        assertTrue("Expected fallback click on img2 Y near 92, got $cy", kotlin.math.abs(cy - 92) <= 3)
        assertTrue(rt.logs.any { it.contains("Multi-Gambar Fallback") && it.contains("img2.png") })
    }

    @Test
    fun imageAction_multiImageSequentialFallbackWhenFirstHitByBan() = runTest {
        val screen = blankScreen(240, 160)
        val img1Patch = makePatternFrame(24, 24, seed = 1)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)
        val img2Patch = makePatternFrame(24, 24, seed = 3)

        // img1 at (30, 40) IS on screen, but right next to banned icon at (58, 40) -> HIT BY BAN!
        stamp(screen, img1Patch, 30, 40)
        stamp(screen, bannedPatch, 58, 40)
        // img2 at (165, 95) -> center (177, 107), far from banned icon -> SAFE FALLBACK!
        stamp(screen, img2Patch, 165, 95)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "img1.png" to PreparedTemplate("img1.png", img1Patch),
                "img2.png" to PreparedTemplate("img2.png", img2Patch),
                "banned.png" to PreparedTemplate("banned.png", bannedPatch)
            ),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            bannedGuardEnabled = true,
            bannedImages = listOf("banned.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 45,
            actions = listOf(
                ImageAction(
                    imageName = "img1.png",
                    extraImageNames = listOf("img2.png"),
                    multiImageMode = MultiImageScanMode.SEQUENTIAL_FALLBACK,
                    threshold = 0.80f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals("Should skip banned img1 and click safe img2", 1, rt.clicks.size)
        val (cx, cy, _) = rt.clicks.single()
        assertTrue("Expected click on img2 X near 177, got $cx", kotlin.math.abs(cx - 177) <= 3)
        assertTrue("Expected click on img2 Y near 107, got $cy", kotlin.math.abs(cy - 107) <= 3)
        assertTrue(rt.logs.any { it.contains("Multi-Gambar Fallback") && it.contains("ban") })
    }

    @Test
    fun imageAction_multiImageRandomProbabilityRespectsWeights() = runTest {
        val screen = blankScreen(240, 160)
        val img1Patch = makePatternFrame(24, 24, seed = 1)
        val img2Patch = makePatternFrame(24, 24, seed = 3)
        // Both img1 at (30, 40) -> (42, 52) and img2 at (170, 90) -> (182, 102) are visible!
        stamp(screen, img1Patch, 30, 40)
        stamp(screen, img2Patch, 170, 90)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "img1.png" to PreparedTemplate("img1.png", img1Patch),
                "img2.png" to PreparedTemplate("img2.png", img2Patch)
            ),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 120,
            sourceWidth = 240,
            sourceHeight = 160,
            actions = listOf(
                ImageAction(
                    imageName = "img1.png",
                    extraImageNames = listOf("img2.png"),
                    multiImageMode = MultiImageScanMode.RANDOM_PROBABILITY,
                    imageProbabilities = mapOf("img1.png" to 80, "img2.png" to 20),
                    randomFallbackToOthers = true,
                    threshold = 0.80f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true
                )
            )
        )

        MacroRunner(rt, random = Random(42)).run(macro)

        assertEquals(120, rt.clicks.size)
        val hitsImg1 = rt.clicks.count { (x, _, _) -> kotlin.math.abs(x - 42) <= 4 }
        val hitsImg2 = rt.clicks.count { (x, _, _) -> kotlin.math.abs(x - 182) <= 4 }
        assertEquals(120, hitsImg1 + hitsImg2)
        assertTrue("Expected both img1 ($hitsImg1) and img2 ($hitsImg2) to be selected", hitsImg1 > 0 && hitsImg2 > 0)
        assertTrue("Expected 80%-weighted img1 ($hitsImg1) to strongly outnumber 20%-weighted img2 ($hitsImg2)", hitsImg1 > hitsImg2 * 2)
    }

    @Test
    fun imageAction_multiImageRandomProbabilityFallbacksWhenRolledTargetIsBanned() = runTest {
        val screen = blankScreen(240, 160)
        val img1Patch = makePatternFrame(24, 24, seed = 1)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)
        val img2Patch = makePatternFrame(24, 24, seed = 3)

        // img1 is next to banned icon; img2 is safe!
        stamp(screen, img1Patch, 30, 40)
        stamp(screen, bannedPatch, 58, 40)
        stamp(screen, img2Patch, 170, 90)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "img1.png" to PreparedTemplate("img1.png", img1Patch),
                "img2.png" to PreparedTemplate("img2.png", img2Patch),
                "banned.png" to PreparedTemplate("banned.png", bannedPatch)
            ),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 5,
            sourceWidth = 240,
            sourceHeight = 160,
            bannedGuardEnabled = true,
            bannedImages = listOf("banned.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 45,
            actions = listOf(
                ImageAction(
                    imageName = "img1.png",
                    extraImageNames = listOf("img2.png"),
                    multiImageMode = MultiImageScanMode.RANDOM_PROBABILITY,
                    imageProbabilities = mapOf("img1.png" to 99, "img2.png" to 1),
                    randomFallbackToOthers = true,
                    threshold = 0.80f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true
                )
            )
        )

        MacroRunner(rt, random = Random(7)).run(macro)

        assertEquals("Every run should fall back to safe img2 when rolled img1 is banned", 5, rt.clicks.size)
        rt.clicks.forEach { (x, y, _) ->
            assertTrue("Expected safe fallback X near 182, got $x", kotlin.math.abs(x - 182) <= 3)
            assertTrue("Expected safe fallback Y near 102, got $y", kotlin.math.abs(y - 102) <= 3)
        }
    }

    @Test
    fun imageAction_multiImageRandomProbabilityStrictSingleRollSkipsOthersWhenDisabled() = runTest {
        val screen = blankScreen(240, 160)
        val img1Patch = makePatternFrame(24, 24, seed = 1)
        val img2Patch = makePatternFrame(24, 24, seed = 3)
        // Only img2 is on screen; img1 is absent!
        stamp(screen, img2Patch, 170, 90)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "img1.png" to PreparedTemplate("img1.png", img1Patch),
                "img2.png" to PreparedTemplate("img2.png", img2Patch)
            ),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            actions = listOf(
                ImageAction(
                    imageName = "img1.png",
                    extraImageNames = listOf("img2.png"),
                    multiImageMode = MultiImageScanMode.RANDOM_PROBABILITY,
                    imageProbabilities = mapOf("img1.png" to 100, "img2.png" to 1),
                    randomFallbackToOthers = false,
                    threshold = 0.80f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true,
                    elseActions = listOf(ClickAction(x = 15, y = 15, delayAfterMs = 0))
                )
            )
        )

        // Seed 1 picks img1 (weight 100 vs 1) -> since randomFallbackToOthers = false and img1 is absent, elseAction runs!
        MacroRunner(rt, random = Random(1)).run(macro)

        assertEquals(listOf(15 to 15), rt.clicks.map { it.first to it.second })
    }

    @Test
    fun imageAction_multiImageWjmBundlePreservesFieldsAndAllTargetImages() {
        val macro = Macro(
            id = "m_multi_img",
            name = "Multi Image Bundle",
            actions = listOf(
                ImageAction(
                    imageName = "a.png",
                    extraImageNames = listOf("b.png", "c.png"),
                    multiImageMode = MultiImageScanMode.RANDOM_PROBABILITY,
                    imageProbabilities = mapOf("a.png" to 60, "b.png" to 30, "c.png" to 10),
                    randomFallbackToOthers = false
                )
            )
        )
        assertEquals(setOf("a.png", "b.png", "c.png"), macro.imageNames())

        val fakePngs = mapOf(
            "a.png" to byteArrayOf(1, 2),
            "b.png" to byteArrayOf(3, 4),
            "c.png" to byteArrayOf(5, 6)
        )
        val out = ByteArrayOutputStream()
        val exportRes = MacroBundleCodec.writeEncryptedMacroWjm(
            root = macro,
            lookupMacro = { null },
            loadImage = { n -> fakePngs[n]?.let { n to it } },
            output = out
        )
        assertEquals(3, exportRes.imagesExported)

        val decoded = MacroBundleCodec.readEncryptedWjm(out.toByteArray().inputStream())
        val restored = decoded.macros.single().actions.single() as ImageAction
        assertEquals(listOf("b.png", "c.png"), restored.extraImageNames)
        assertEquals(MultiImageScanMode.RANDOM_PROBABILITY, restored.multiImageMode)
        assertEquals(mapOf("a.png" to 60, "b.png" to 30, "c.png" to 10), restored.imageProbabilities)
        assertFalse(restored.randomFallbackToOthers)
        assertArrayEquals(fakePngs["b.png"], decoded.images["b.png"])
        assertArrayEquals(fakePngs["c.png"], decoded.images["c.png"])
    }

    @Test
    fun bannedGuard_imageActionTargetFirstSkipsBannedScanWhenTargetAbsent() = runTest {
        val screen = blankScreen(240, 160)
        val targetPatch = makePatternFrame(24, 24, seed = 1)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)
        // Target is NOT on screen; 3 banned templates are configured globally.
        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "target.png" to PreparedTemplate("target.png", targetPatch),
                "ban1.png" to PreparedTemplate("ban1.png", bannedPatch),
                "ban2.png" to PreparedTemplate("ban2.png", bannedPatch),
                "ban3.png" to PreparedTemplate("ban3.png", bannedPatch)
            ),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            bannedGuardEnabled = true,
            bannedImages = listOf("ban1.png", "ban2.png", "ban3.png"),
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            actions = listOf(
                ImageAction(
                    imageName = "target.png",
                    threshold = 0.80f,
                    timeoutMs = 360L,
                    delayAfterMs = 0,
                    clickOnFound = true
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertTrue("Multiple polling ticks should have run", rt.frameCaptureCount >= 3)
        assertEquals("Target-first scan must NOT scan ban1.png when target is absent", 0, rt.templateLoadCounts["ban1.png"] ?: 0)
        assertEquals("Target-first scan must NOT scan ban2.png when target is absent", 0, rt.templateLoadCounts["ban2.png"] ?: 0)
        assertEquals("Target-first scan must NOT scan ban3.png when target is absent", 0, rt.templateLoadCounts["ban3.png"] ?: 0)
    }

    @Test
    fun bannedGuard_imageActionVerifiedSafeFirstTapAvoidsDuplicateCaptureAndRescan() = runTest {
        val screen = blankScreen(240, 160)
        val targetPatch = makePatternFrame(24, 24, seed = 1)
        val bannedPatch = makePatternFrame(24, 24, seed = 2)
        // Target is present and completely safe; banned icon is far away.
        stamp(screen, targetPatch, 30, 40)   // center (42, 52)
        stamp(screen, bannedPatch, 190, 110)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "target.png" to PreparedTemplate("target.png", targetPatch),
                "banned.png" to PreparedTemplate("banned.png", bannedPatch)
            ),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            bannedGuardEnabled = true,
            bannedImages = listOf("banned.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 30,
            actions = listOf(
                ImageAction(
                    imageName = "target.png",
                    threshold = 0.80f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true,
                    clickCount = 1
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(1, rt.clicks.size)
        val (cx, cy, _) = rt.clicks.single()
        assertTrue("Expected click X near 42, got $cx", kotlin.math.abs(cx - 42) <= 2)
        assertTrue("Expected click Y near 52, got $cy", kotlin.math.abs(cy - 52) <= 2)
        assertEquals("Should capture only 1 frame (no redundant second capture in guardedClick)", 1, rt.frameCaptureCount)
        assertEquals("Should probe banned.png exactly once via local ROI", 1, rt.templateLoadCounts["banned.png"] ?: 0)
    }

    @Test
    fun bannedGuard_largeTexturedScreenLocalRoiIsFastAndAccurate() = runTest {
        val w = 1080
        val h = 1920
        val rng = Random(1234)
        // Realistic textured background (not flat solid color) so NCC matching exercises coarse search
        val bgPixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val r = (35 + ((x * 7 + y * 3) % 45) + rng.nextInt(12)).coerceIn(0, 255)
            val g = (40 + ((x * 5 + y * 11) % 45) + rng.nextInt(12)).coerceIn(0, 255)
            val b = (55 + ((x * 13 + y * 5) % 45) + rng.nextInt(12)).coerceIn(0, 255)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val screen = Frame(w, h, bgPixels)
        val buttonPatch = makePatternFrame(48, 48, seed = 1)
        val bannedPatch1 = makePatternFrame(48, 48, seed = 2)
        val bannedPatch2 = makePatternFrame(48, 48, seed = 3)

        // Button A at (200, 400) -> center (224, 424), right next to bannedPatch1 at (260, 400) -> center (284, 424)
        stamp(screen, buttonPatch, 200, 400)
        stamp(screen, bannedPatch1, 260, 400)
        // Safe identical Button B at (760, 1400) -> center (784, 1424)
        stamp(screen, buttonPatch, 760, 1400)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf(
                "ban1.png" to PreparedTemplate("ban1.png", bannedPatch1),
                "ban2.png" to PreparedTemplate("ban2.png", bannedPatch2)
            ),
            screenWidth = w,
            screenHeight = h
        )
        val actions = buildList {
            // 10 safe clicks across a 1080x1920 textured screen
            for (i in 0 until 10) {
                add(ClickAction(x = 120 + i * 80, y = 150 + i * 60, delayAfterMs = 0))
            }
            // Click directly on bannedPatch1 -> must be BLOCKED!
            add(ClickAction(x = 284, y = 424, delayAfterMs = 0))
            // Click on Button A near bannedPatch1 -> must REDIRECT to safe Button B at (784, 1424)!
            add(ClickAction(x = 224, y = 424, delayAfterMs = 0))
        }
        val macro = Macro(
            loopCount = 1,
            sourceWidth = w,
            sourceHeight = h,
            bannedGuardEnabled = true,
            bannedImages = listOf("ban1.png", "ban2.png"),
            bannedThreshold = 0.80f,
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 65,
            actions = actions
        )

        val t0 = System.nanoTime()
        MacroRunner(rt).run(macro)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L

        assertEquals("Expected 10 safe clicks + 1 redirected click (direct banned click blocked)", 11, rt.clicks.size)
        val redirected = rt.clicks.last()
        assertTrue("Expected redirected X near 784, got ${redirected.first}", kotlin.math.abs(redirected.first - 784) <= 6)
        assertTrue("Expected redirected Y near 1424, got ${redirected.second}", kotlin.math.abs(redirected.second - 1424) <= 6)
        assertTrue("Expected 12 guarded clicks on 1080x1920 textured frame to finish swiftly (<2500ms), took ${elapsedMs}ms", elapsedMs < 2500L)
    }

    private fun solidPatch(w: Int, h: Int, argb: Int): Frame = Frame(w, h, IntArray(w * h) { argb })

    @Test
    fun bannedColor_clickActionBlocksDirectHitAndRedirectsNearBannedColorToSafeSimilar() = runTest {
        val screen = blankScreen(240, 160)
        val buttonPatch = makePatternFrame(24, 24, seed = 1)
        val redBadge = solidPatch(20, 20, 0xFFE11D48.toInt())

        // Button #1 at (30, 40) -> center (42, 52), right next to crimson badge at [58..78, 40..60]
        stamp(screen, buttonPatch, 30, 40)
        stamp(screen, redBadge, 58, 40)
        // Identical safe Button #2 at (170, 90) -> center (182, 102)
        stamp(screen, buttonPatch, 170, 90)

        val rt = FakeRuntime(
            frameProvider = { screen },
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            bannedGuardEnabled = true,
            bannedColors = listOf(
                BannedColor(
                    colorHex = "#E11D48",
                    sampleX = 68,
                    sampleY = 50,
                    tolerance = 20,
                    matchSamplePointOnly = false
                )
            ),
            bannedMode = BannedImageMode.AVOID_MATCH_AREA,
            bannedAvoidRadiusPx = 45,
            actions = listOf(
                ClickAction(x = 68, y = 50, delayAfterMs = 0), // directly ON crimson badge -> BLOCKED!
                ClickAction(x = 42, y = 52, delayAfterMs = 0)  // on Button #1 near crimson badge -> REDIRECT to Button #2!
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals("Direct click on banned color must be blocked; click near it must redirect to safe Button #2", 1, rt.clicks.size)
        val (cx, cy, _) = rt.clicks.single()
        assertTrue("Expected redirected X near 182, got $cx", kotlin.math.abs(cx - 182) <= 3)
        assertTrue("Expected redirected Y near 102, got $cy", kotlin.math.abs(cy - 102) <= 3)
        assertTrue(rt.logs.any { it.contains("DIBLOKIR") })
        assertTrue(rt.logs.any { it.contains("dialihkan ke objek serupa aman") })
    }

    @Test
    fun bannedColor_samplePointOnlyMonitorsExactScaledPointInBlockIfPresentMode() = runTest {
        // Authoring resolution 240x160 -> live screen 480x320 (2x scale).
        // Sample point (180, 30) scales to (360, 60) on live screen!
        val activeWarnScreen = blankScreen(480, 320)
        stamp(activeWarnScreen, solidPatch(16, 16, 0xFFFF1744.toInt()), 352, 52) // covers (360, 60)

        val safeScreen = blankScreen(480, 320)
        // Put the exact same crimson color elsewhere at (40, 260) — NOT at sample point (360, 60)!
        stamp(safeScreen, solidPatch(24, 24, 0xFFFF1744.toInt()), 40, 260)

        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            autoScaleResolution = true,
            bannedGuardEnabled = true,
            bannedColors = listOf(
                BannedColor(
                    colorHex = "#FF1744",
                    label = "HP Kritis",
                    sampleX = 180,
                    sampleY = 30,
                    tolerance = 18,
                    matchSamplePointOnly = true
                )
            ),
            bannedMode = BannedImageMode.BLOCK_IF_PRESENT,
            actions = listOf(ClickAction(x = 50, y = 50, delayAfterMs = 0))
        )

        val rtBlocked = FakeRuntime(frameProvider = { activeWarnScreen }, screenWidth = 480, screenHeight = 320)
        MacroRunner(rtBlocked).run(macro)
        assertTrue("Click must be blocked when sampled HUD point shows banned color", rtBlocked.clicks.isEmpty())

        val rtAllowed = FakeRuntime(frameProvider = { safeScreen }, screenWidth = 480, screenHeight = 320)
        MacroRunner(rtAllowed).run(macro)
        assertEquals("Click must be allowed when sampled HUD point is clear even if color exists elsewhere", 1, rtAllowed.clicks.size)
    }

    @Test
    fun bannedColor_imageActionPerActionAvoidsCopyNearBannedColorAndClicksSafeCopy() = runTest {
        val screen = blankScreen(240, 160)
        val targetPatch = makePatternFrame(24, 24, seed = 1)
        val crimsonDot = solidPatch(16, 16, 0xFFE11D48.toInt())

        // Copy #1 at (30, 40) next to crimson dot at (58, 44) -> AVOIDED by per-action bannedColors!
        stamp(screen, targetPatch, 30, 40)
        stamp(screen, crimsonDot, 58, 44)
        // Copy #2 at (170, 90) -> SAFE!
        stamp(screen, targetPatch, 170, 90)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf("target.png" to PreparedTemplate("target.png", targetPatch)),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            bannedGuardEnabled = false,
            actions = listOf(
                ImageAction(
                    imageName = "target.png",
                    threshold = 0.80f,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true,
                    bannedColors = listOf(
                        BannedColor(colorHex = "#E11D48", sampleX = 64, sampleY = 50, tolerance = 20)
                    ),
                    bannedMode = BannedImageMode.AVOID_MATCH_AREA,
                    bannedAvoidRadiusPx = 40
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(1, rt.clicks.size)
        val (cx, cy, _) = rt.clicks.single()
        assertTrue("Expected safe copy X near 182, got $cx", kotlin.math.abs(cx - 182) <= 3)
        assertTrue("Expected safe copy Y near 102, got $cy", kotlin.math.abs(cy - 102) <= 3)
    }

    @Test
    fun bannedColor_wjmBundlePreservesGlobalAndPerActionBannedColors() {
        val globalColor = BannedColor(
            colorHex = "#E11D48",
            label = "Merah Bahaya",
            sampleX = 320,
            sampleY = 540,
            tolerance = 24,
            matchSamplePointOnly = true
        )
        val localColor = BannedColor(
            colorHex = "#64748B",
            sampleX = 120,
            sampleY = 220,
            tolerance = 16,
            matchSamplePointOnly = false
        )
        val macro = Macro(
            id = "m_banned_colors",
            name = "Macro Banned Warna",
            bannedGuardEnabled = true,
            bannedColors = listOf(globalColor),
            actions = listOf(
                ImageAction(
                    imageName = "btn.png",
                    bannedColors = listOf(localColor)
                )
            )
        )
        assertTrue(macro.hasActiveBannedGuard())
        assertEquals(1, macro.totalBannedRuleCount())

        val fakePngs = mapOf("btn.png" to byteArrayOf(1, 2, 3))
        val out = ByteArrayOutputStream()
        MacroBundleCodec.writeEncryptedMacroWjm(
            root = macro,
            lookupMacro = { null },
            loadImage = { n -> fakePngs[n]?.let { n to it } },
            output = out
        )
        val restored = MacroBundleCodec.readEncryptedWjm(out.toByteArray().inputStream()).macros.single()
        assertEquals(1, restored.bannedColors.size)
        val rc = restored.bannedColors.single()
        assertEquals("#E11D48", rc.colorHex)
        assertEquals("Merah Bahaya", rc.label)
        assertEquals(320, rc.sampleX)
        assertEquals(540, rc.sampleY)
        assertEquals(24, rc.tolerance)
        assertTrue(rc.matchSamplePointOnly)

        val restoredImg = restored.actions.single() as ImageAction
        assertEquals(1, restoredImg.bannedColors.size)
        val rlc = restoredImg.bannedColors.single()
        assertEquals("#64748B", rlc.colorHex)
        assertEquals(120, rlc.sampleX)
        assertEquals(220, rlc.sampleY)
        assertEquals(16, rlc.tolerance)
        assertFalse(rlc.matchSamplePointOnly)
    }

    @Test
    fun colorUtil_mapScreenPointToBitmapMapsEdgesCenterAndDownscaledResolutionsAccurately() {
        // 1:1 native resolution
        assertEquals(0 to 0, ColorUtil.mapScreenPointToBitmap(0, 0, 1080, 2400, 1080, 2400))
        assertEquals(540 to 1200, ColorUtil.mapScreenPointToBitmap(540, 1200, 1080, 2400, 1080, 2400))
        assertEquals(1079 to 2399, ColorUtil.mapScreenPointToBitmap(1079, 2399, 1080, 2400, 1080, 2400))
        assertEquals(0 to 0, ColorUtil.mapScreenPointToBitmap(-15, -4, 1080, 2400, 1080, 2400))
        assertEquals(1079 to 2399, ColorUtil.mapScreenPointToBitmap(1200, 2600, 1080, 2400, 1080, 2400))

        // Downscaled 1080x2400 -> 720x1600 (2/3 scale)
        assertEquals(0 to 0, ColorUtil.mapScreenPointToBitmap(0, 0, 1080, 2400, 720, 1600))
        assertEquals(360 to 800, ColorUtil.mapScreenPointToBitmap(540, 1200, 1080, 2400, 720, 1600))
        assertEquals(719 to 1599, ColorUtil.mapScreenPointToBitmap(1079, 2399, 1080, 2400, 720, 1600))

        // Half-scale 1080x1920 -> 540x960
        assertEquals(100 to 150, ColorUtil.mapScreenPointToBitmap(200, 300, 1080, 1920, 540, 960))
        assertEquals(100 to 150, ColorUtil.mapScreenPointToBitmap(201, 301, 1080, 1920, 540, 960))
        assertEquals(539 to 959, ColorUtil.mapScreenPointToBitmap(1079, 1919, 1080, 1920, 540, 960))
    }

    @Test
    fun branchRouter_colorRuleSamplesScaledFramePixelAndClicksExactLiveScreenCoordinate() = runTest {
        // Live physical screen is 1080x1920, while captured frame is half-scale 540x960.
        val frame = blankScreen(540, 960)
        // Paint ONLY the single exact mapped pixel (150, 225) corresponding to live screen (300, 450).
        val targetArgb = ColorUtil.parseHex("#22C55E")!!
        frame.pixels[225 * frame.width + 150] = targetArgb

        val rt = FakeRuntime(
            frameProvider = { frame },
            screenWidth = 1080,
            screenHeight = 1920
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 1080,
            sourceHeight = 1920,
            actions = listOf(
                BranchRouterAction(
                    rules = listOf(
                        BranchRouteRule(
                            label = "Hijau Akurat",
                            conditionType = BranchConditionType.COLOR,
                            x = 300,
                            y = 450,
                            color = "#22C55E",
                            tolerance = 5,
                            clickOnFound = true,
                            outcome = BranchOutcomeAction.CONTINUE
                        )
                    ),
                    fallbackOutcome = BranchOutcomeAction.STOP_MACRO,
                    delayAfterMs = 0
                )
            )
        )

        MacroRunner(rt).run(macro)

        assertEquals(1, rt.clicks.size)
        val (clickX, clickY, _) = rt.clicks.single()
        assertEquals(300, clickX)
        assertEquals(450, clickY)
    }

    @Test
    fun imageAction_matchModeRespectsShapeAndColorAndPersistsInWjmBundle() = runTest {
        fun makeSolidIcon(fillArgb: Int): Frame {
            val w = 36
            val h = 36
            val px = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val isBorder = x < 3 || x >= w - 3 || y < 3 || y >= h - 3
                    val isPlus = (x in 15..20 && y in 8..27) || (x in 8..27 && y in 15..20)
                    px[y * w + x] = when {
                        isBorder -> 0xFF0F172A.toInt()
                        isPlus -> 0xFFFFFFFF.toInt()
                        else -> fillArgb
                    }
                }
            }
            return Frame(w, h, px)
        }

        val greenIcon = makeSolidIcon(0xFF22C55E.toInt())
        val redIcon = makeSolidIcon(0xFFEF4444.toInt())
        val screen = blankScreen(240, 160)
        // Put RED decoy on left (20, 50) and GREEN target on right (160, 50)
        stamp(screen, redIcon, 20, 50)
        stamp(screen, greenIcon, 160, 50)

        val rt = FakeRuntime(
            frameProvider = { screen },
            templates = mapOf("ok_green.png" to PreparedTemplate("ok_green.png", greenIcon)),
            screenWidth = 240,
            screenHeight = 160
        )
        val macro = Macro(
            loopCount = 1,
            sourceWidth = 240,
            sourceHeight = 160,
            actions = listOf(
                ImageAction(
                    imageName = "ok_green.png",
                    threshold = 0.80f,
                    matchMode = ImageMatchMode.SHAPE_AND_COLOR,
                    timeoutMs = 0,
                    delayAfterMs = 0,
                    clickOnFound = true
                )
            )
        )
        MacroRunner(rt).run(macro)
        assertEquals(1, rt.clicks.size)
        val (cx, cy, _) = rt.clicks.single()
        assertTrue("Expected click on GREEN button around X=178 (not RED at X=38), got $cx", kotlin.math.abs(cx - 178) <= 2)
        assertTrue("Expected click Y around 68, got $cy", kotlin.math.abs(cy - 68) <= 2)

        // Verify .wjm round-trip preserves STRICT and SHAPE_ONLY match modes
        val strictMacro = Macro(
            id = "m_match_mode",
            name = "Match Mode Test",
            actions = listOf(
                ImageAction(imageName = "ok_green.png", matchMode = ImageMatchMode.STRICT),
                BranchRouterAction(
                    rules = listOf(
                        BranchRouteRule(
                            label = "ShapeOnly",
                            conditionType = BranchConditionType.IMAGE,
                            imageName = "ok_green.png",
                            imageMatchMode = ImageMatchMode.SHAPE_ONLY
                        )
                    )
                )
            )
        )
        val out = ByteArrayOutputStream()
        MacroBundleCodec.writeEncryptedMacroWjm(
            root = strictMacro,
            lookupMacro = { null },
            loadImage = { n -> if (n == "ok_green.png") n to byteArrayOf(1, 2, 3) else null },
            output = out
        )
        val restored = MacroBundleCodec.readEncryptedWjm(out.toByteArray().inputStream()).macros.single()
        assertEquals(ImageMatchMode.STRICT, (restored.actions[0] as ImageAction).matchMode)
        assertEquals(ImageMatchMode.SHAPE_ONLY, (restored.actions[1] as BranchRouterAction).rules.single().imageMatchMode)
    }
}
