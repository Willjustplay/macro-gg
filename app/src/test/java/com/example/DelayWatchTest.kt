package com.example

import com.example.automation.LogLevel
import com.example.automation.MacroRunner
import com.example.automation.MacroRuntime
import com.example.data.ClickAction
import com.example.data.DelayWatchAfterMatch
import com.example.data.DelayWatchConditionType
import com.example.data.DelayWatchConfig
import com.example.data.DelayWatchRule
import com.example.data.DelayWatchSupport
import com.example.data.ImageAction
import com.example.data.JumpAction
import com.example.data.JumpMode
import com.example.data.Macro
import com.example.data.MacroBranch
import com.example.data.MacroBundleCodec
import com.example.data.MacroSecurity
import com.example.data.RecordedGesture
import com.example.data.Region
import com.example.data.VariableAction
import com.example.data.VariableCompareOp
import com.example.data.VariableOperation
import com.example.data.WaitAction
import com.example.data.findAnyAction
import com.example.data.imageNames
import com.example.data.pruneOrphanDelayWatchers
import com.example.data.removeAnyAction
import com.example.data.withDelayWatcher
import com.example.vision.Frame
import com.example.vision.OcrBlock
import com.example.vision.PreparedTemplate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class DelayWatchTest {

    private class FakeDelayRuntime(
        private var frameProvider: (Long) -> Frame? = { null },
        private val templates: Map<String, PreparedTemplate> = emptyMap(),
        private val ocrProvider: (Long, Region?) -> List<OcrBlock> = { _, _ -> emptyList() },
        override val screenWidth: Int = 200,
        override val screenHeight: Int = 200
    ) : MacroRuntime {
        val events = mutableListOf<String>()
        var lastVars: Map<String, Double> = emptyMap()
        var clockMs: Long = 0L

        override fun isStopped(): Boolean = false
        override suspend fun waitIfPaused() {}
        override suspend fun sleep(ms: Long) { clockMs += ms }
        override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
            events += "click($x,$y)@$clockMs"
            return true
        }
        override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean = true
        override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float): Boolean = true
        override fun samplePixelArgb(x: Int, y: Int): Int? = null
        override fun captureFrame(): Frame? = frameProvider(clockMs)
        override fun loadTemplate(name: String): PreparedTemplate? = templates[name]
        override suspend fun recognizeText(region: Region?, enhanced: Boolean): List<OcrBlock> =
            ocrProvider(clockMs, region)
        override fun onVariablesChanged(variables: Map<String, Double>) {
            if (variables.isNotEmpty()) lastVars = variables
        }
        override fun log(level: LogLevel, message: String) {}
        override fun nowMs(): Long = clockMs
    }

    private fun solidFrame(w: Int, h: Int, argb: Int = 0xFF101010.toInt()): Frame =
        Frame(w, h, IntArray(w * h) { argb })

    private fun pattern(w: Int, h: Int, seed: Int = 1): Frame {
        val px = IntArray(w * h) { i ->
            val x = i % w
            val y = i / w
            val r = (x * 19 * seed + y * 7 + seed * 31) and 0xFF
            val g = ((x * 5 + seed * 13) xor (y * 17)) and 0xFF
            val b = (x * 11 + y * 23 + seed * 7) and 0xFF
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        return Frame(w, h, px)
    }

    private fun stamp(bg: Frame, patch: Frame, dx: Int, dy: Int): Frame {
        val out = bg.pixels.copyOf()
        for (py in 0 until patch.height) {
            for (px in 0 until patch.width) {
                val tx = dx + px
                val ty = dy + py
                if (tx in 0 until bg.width && ty in 0 until bg.height) {
                    out[ty * bg.width + tx] = patch.pixels[py * patch.width + px]
                }
            }
        }
        return Frame(bg.width, bg.height, out)
    }

    @Test
    fun delayAfterMs_imageAppearsMidDelay_clicksAndRunsOnMatchActions_endsDelayEarly() = runTest {
        val popupPatch = pattern(20, 20, seed = 7)
        val blankFrame = solidFrame(200, 200)
        val frameWithPopup = stamp(blankFrame, popupPatch, dx = 120, dy = 80) // center = (130, 90)
        val tpl = PreparedTemplate("popup.png", popupPatch)

        val act1 = ClickAction(id = "a1", x = 10, y = 10, delayAfterMs = 30_000L)
        val act2 = ClickAction(id = "a2", x = 90, y = 90, delayAfterMs = 0L)
        val reactionClick = ClickAction(id = "rx1", x = 50, y = 50, delayAfterMs = 0L)

        val macro = Macro(
            id = "m_delay",
            sourceWidth = 200,
            sourceHeight = 200,
            actions = listOf(act1, act2)
        ).withDelayWatcher(
            act1.id,
            DelayWatchConfig(
                enabled = true,
                checkIntervalMs = 500L,
                rules = listOf(
                    DelayWatchRule(
                        id = "r1",
                        label = "Popup",
                        conditionType = DelayWatchConditionType.IMAGE,
                        imageName = "popup.png",
                        threshold = 0.85f,
                        clickOnFound = true,
                        onMatchActions = listOf(reactionClick),
                        afterMatch = DelayWatchAfterMatch.END_DELAY_CONTINUE
                    )
                )
            )
        )

        val rt = FakeDelayRuntime(
            frameProvider = { now -> if (now >= 2_000L) frameWithPopup else blankFrame },
            templates = mapOf("popup.png" to tpl)
        )
        MacroRunner(rt).run(macro)

        assertEquals(
            listOf("click(10,10)@0", "click(130,90)@2000", "click(50,50)@2000", "click(90,90)@2000"),
            rt.events
        )
        assertTrue("Delay must end early instead of waiting full 30s (was ${rt.clockMs}ms)", rt.clockMs < 5_000L)
    }

    @Test
    fun waitAction_continueRemainingDelay_respectsMaxTriggersAndFinishesFullWait() = runTest {
        val adPatch = pattern(18, 18, seed = 3)
        val frameWithAd = stamp(solidFrame(200, 200), adPatch, dx = 40, dy = 60) // center = (49, 69)
        val tpl = PreparedTemplate("ad.png", adPatch)

        val act1 = ClickAction(id = "a1", x = 15, y = 15, delayAfterMs = 0L)
        val wait = WaitAction(id = "w1", durationMs = 3_000L, randomMs = 0L)
        val act2 = ClickAction(id = "a2", x = 180, y = 180, delayAfterMs = 0L)

        val macro = Macro(
            id = "m_wait",
            sourceWidth = 200,
            sourceHeight = 200,
            actions = listOf(act1, wait, act2)
        ).withDelayWatcher(
            wait.id,
            DelayWatchConfig(
                enabled = true,
                checkIntervalMs = 500L,
                rules = listOf(
                    DelayWatchRule(
                        id = "r_ad",
                        conditionType = DelayWatchConditionType.IMAGE,
                        imageName = "ad.png",
                        threshold = 0.85f,
                        clickOnFound = true,
                        afterMatch = DelayWatchAfterMatch.CONTINUE_REMAINING_DELAY,
                        cooldownMs = 1_000L,
                        maxTriggers = 1
                    )
                )
            )
        )

        val rt = FakeDelayRuntime(
            frameProvider = { frameWithAd },
            templates = mapOf("ad.png" to tpl)
        )
        MacroRunner(rt).run(macro)

        assertEquals(3, rt.events.size)
        assertEquals("click(15,15)@0", rt.events[0])
        assertEquals("click(49,69)@0", rt.events[1])
        assertEquals("click(180,180)@3000", rt.events[2])
        assertEquals(3_000L, rt.clockMs)
    }

    @Test
    fun variableWithLiveOcr_updatesVariableDuringDelay_andSwitchesBranch() = runTest {
        val wait = WaitAction(id = "w_ocr", durationMs = 5_000L)
        val afterWait = ClickAction(id = "a_main", x = 90, y = 90, delayAfterMs = 0L)
        val bossBranch = MacroBranch(
            id = "b_boss",
            name = "Serang Boss",
            actions = listOf(ClickAction(id = "a_boss", x = 77, y = 77, delayAfterMs = 0L))
        )

        val macro = Macro(
            id = "m_var_ocr",
            sourceWidth = 200,
            sourceHeight = 200,
            actions = listOf(wait, afterWait),
            branches = listOf(bossBranch)
        ).withDelayWatcher(
            wait.id,
            DelayWatchConfig(
                enabled = true,
                checkIntervalMs = 500L,
                rules = listOf(
                    DelayWatchRule(
                        id = "r_energy",
                        conditionType = DelayWatchConditionType.VARIABLE,
                        variableName = "energi",
                        variableOp = VariableCompareOp.GREATER_OR_EQUAL,
                        targetValue = 20.0,
                        readOcrBeforeCheck = true,
                        region = Region(10, 10, 80, 40),
                        afterMatch = DelayWatchAfterMatch.SWITCH_BRANCH,
                        targetBranchId = bossBranch.id,
                        targetBranchName = bossBranch.name
                    )
                )
            )
        )

        val rt = FakeDelayRuntime(
            ocrProvider = { now, _ ->
                val text = when {
                    now < 500L -> "5"
                    now < 1_000L -> "14"
                    else -> "24"
                }
                listOf(OcrBlock(text = text, left = 12, top = 12, right = 42, bottom = 28, confidence = 0.95f))
            }
        )
        MacroRunner(rt).run(macro)

        assertEquals(24.0, rt.lastVars["energi"] ?: -1.0, 1e-6)
        assertEquals(listOf("click(77,77)@1000"), rt.events)
    }

    @Test
    fun resetDelay_andInMemoryVariableTrigger_restartsCountdownCleanly() = runTest {
        val setVar = VariableAction(id = "v1", variableName = "flag", operation = VariableOperation.SET, value = 1.0, delayAfterMs = 0L)
        val act1 = ClickAction(id = "a1", x = 10, y = 10, delayAfterMs = 1_000L)
        val act2 = ClickAction(id = "a2", x = 90, y = 90, delayAfterMs = 0L)

        val macro = Macro(
            id = "m_reset",
            sourceWidth = 200,
            sourceHeight = 200,
            actions = listOf(setVar, act1, act2)
        ).withDelayWatcher(
            act1.id,
            DelayWatchConfig(
                enabled = true,
                checkIntervalMs = 200L,
                rules = listOf(
                    DelayWatchRule(
                        id = "r_reset",
                        conditionType = DelayWatchConditionType.VARIABLE,
                        variableName = "flag",
                        variableOp = VariableCompareOp.EQUALS,
                        targetValue = 1.0,
                        onMatchActions = listOf(
                            VariableAction(id = "v_clear", variableName = "flag", operation = VariableOperation.SET, value = 0.0, delayAfterMs = 0L),
                            ClickAction(id = "c_mid", x = 33, y = 33, delayAfterMs = 0L)
                        ),
                        afterMatch = DelayWatchAfterMatch.RESET_DELAY
                    )
                )
            )
        )

        val rt = FakeDelayRuntime()
        MacroRunner(rt).run(macro)

        assertEquals(listOf("click(10,10)@0", "click(33,33)@0", "click(90,90)@1000"), rt.events)
        assertEquals(0.0, rt.lastVars["flag"] ?: -1.0, 1e-6)
    }

    @Test
    fun jumpFromWatcher_andRecursionGuard_workSafely() = runTest {
        val setFlag = VariableAction(id = "v0", variableName = "go", operation = VariableOperation.SET, value = 1.0, delayAfterMs = 0L)
        val act1 = ClickAction(id = "a1", x = 10, y = 10, delayAfterMs = 2_000L)
        val act2 = ClickAction(id = "a2", x = 20, y = 20, delayAfterMs = 0L)
        val act3 = ClickAction(id = "a3", x = 30, y = 30, delayAfterMs = 0L)
        val childClick = ClickAction(id = "child_c", x = 40, y = 40, delayAfterMs = 400L)
        val jumpTo3 = JumpAction(id = "j3", mode = JumpMode.JUMP_TO_ACTION, targetActionId = act3.id)

        val macro = Macro(
            id = "m_jump",
            sourceWidth = 200,
            sourceHeight = 200,
            actions = listOf(setFlag, act1, act2, act3)
        )
            .withDelayWatcher(
                act1.id,
                DelayWatchConfig(
                    enabled = true,
                    checkIntervalMs = 200L,
                    rules = listOf(
                        DelayWatchRule(
                            id = "r_jump",
                            conditionType = DelayWatchConditionType.VARIABLE,
                            variableName = "go",
                            variableOp = VariableCompareOp.EQUALS,
                            targetValue = 1.0,
                            onMatchActions = listOf(childClick, jumpTo3),
                            afterMatch = DelayWatchAfterMatch.END_DELAY_CONTINUE
                        )
                    )
                )
            )
            // Attach a nested watcher on childClick to verify recursion guard skips nested watchers safely
            .withDelayWatcher(
                childClick.id,
                DelayWatchConfig(
                    enabled = true,
                    checkIntervalMs = 150L,
                    rules = listOf(
                        DelayWatchRule(
                            id = "r_nested",
                            conditionType = DelayWatchConditionType.VARIABLE,
                            variableName = "go",
                            variableOp = VariableCompareOp.EQUALS,
                            targetValue = 1.0,
                            onMatchActions = listOf(ClickAction(id = "never_runs", x = 99, y = 99, delayAfterMs = 0L)),
                            afterMatch = DelayWatchAfterMatch.END_DELAY_CONTINUE
                        )
                    )
                )
            )

        val rt = FakeDelayRuntime()
        MacroRunner(rt).run(macro)

        assertEquals(listOf("click(10,10)@0", "click(40,40)@0", "click(30,30)@400"), rt.events)
    }

    @Test
    fun bundleExportImport_remapsDelayWatchers_collectsImages_andPreservesTamperSeal() {
        val act1 = ClickAction(id = "orig_a1", x = 50, y = 50, delayAfterMs = 30_000L)
        val nestedImg = ImageAction(id = "orig_child_img", imageName = "inside_match.png")
        val raw = Macro(
            id = "orig_macro",
            originId = "origin_dw_01",
            name = "Delay Watch Terkunci",
            actions = listOf(act1)
        ).withDelayWatcher(
            act1.id,
            DelayWatchConfig(
                enabled = true,
                checkIntervalMs = 350L,
                rules = listOf(
                    DelayWatchRule(
                        id = "orig_rule_1",
                        conditionType = DelayWatchConditionType.IMAGE,
                        imageName = "watch_banner.png",
                        onMatchActions = listOf(nestedImg),
                        afterMatch = DelayWatchAfterMatch.END_DELAY_CONTINUE
                    )
                )
            )
        )
        val locked = MacroSecurity.applySecurity(
            macro = raw,
            isLocked = true,
            isPassive = false,
            expiresAtEpochMs = 0L,
            expiryLabel = "",
            newPassword = "secret"
        )

        val imgNames = locked.imageNames()
        assertTrue("watch_banner.png" in imgNames)
        assertTrue("inside_match.png" in imgNames)
        assertNotNull(locked.findAnyAction("orig_child_img"))

        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val out = ByteArrayOutputStream()
        val exportRes = MacroBundleCodec.writeEncryptedMacroWjm(
            root = locked,
            lookupMacro = { null },
            loadImage = { name -> name to fakePng },
            output = out
        )
        assertEquals(2, exportRes.imagesExported)

        val decoded = MacroBundleCodec.readEncryptedWjm(out.toByteArray().inputStream())
        val imported = decoded.macros.single()
        val remappedAct1 = imported.actions.single()

        assertNotEquals(act1.id, remappedAct1.id)
        assertFalse(MacroSecurity.isTampered(imported))
        val remappedCfg = imported.delayWatchers[remappedAct1.id]
        assertNotNull("DelayWatchConfig must be remapped to new owner action ID", remappedCfg)
        assertEquals(1, remappedCfg!!.rules.size)
        val remappedRule = remappedCfg.rules.single()
        assertNotEquals("orig_rule_1", remappedRule.id)
        assertEquals("watch_banner.png", remappedRule.imageName)
        assertNotEquals(nestedImg.id, remappedRule.onMatchActions.single().id)

        // Deleting owner action prunes orphan delay watcher
        val afterRemove = imported.removeAnyAction(remappedAct1.id).pruneOrphanDelayWatchers()
        assertTrue(afterRemove.delayWatchers.isEmpty())

        // Composite target ID round-trip
        val encoded = DelayWatchSupport.encodeRuleTargetId("act_99", "rule_77")
        assertEquals("act_99" to "rule_77", DelayWatchSupport.parseRuleTargetId(encoded))
        assertFalse(DelayWatchSupport.supportsDelayWatch(com.example.data.StopAction()))
        assertTrue(DelayWatchSupport.supportsDelayWatch(WaitAction()))
    }
}
