package com.example

import com.example.automation.ActionTestCapabilities
import com.example.automation.LogLevel
import com.example.automation.MacroRunner
import com.example.automation.MacroRuntime
import com.example.automation.PrismSwitchRequest
import com.example.automation.VisualDebugEvent
import com.example.data.AccountProfile
import com.example.data.AccountSwitchConfig
import com.example.data.AccountSwitchMethod
import com.example.data.BranchConditionType
import com.example.data.BranchNavigationMode
import com.example.data.BranchOutcomeAction
import com.example.data.BranchRouteRule
import com.example.data.BranchRouterAction
import com.example.data.CheckVariableAction
import com.example.data.ClickAction
import com.example.data.ColorAction
import com.example.data.ContainerRef
import com.example.data.FinishMacroAction
import com.example.data.FinishMacroMode
import com.example.data.GoToBranchAction
import com.example.data.ImageAction
import com.example.data.JumpAction
import com.example.data.JumpMode
import com.example.data.LoopAction
import com.example.data.Macro
import com.example.data.MacroBranch
import com.example.data.NotFoundMode
import com.example.data.RecordedGesture
import com.example.data.Region
import com.example.data.RestartAction
import com.example.data.RunMacroAction
import com.example.data.SelectAccountAction
import com.example.data.Slot
import com.example.data.StopAction
import com.example.data.SwipeAction
import com.example.data.SwitchAccountAction
import com.example.data.TextAction
import com.example.data.TextCompareMode
import com.example.data.VariableAction
import com.example.data.VariableCompareOp
import com.example.data.VariableOperation
import com.example.data.WaitAction
import com.example.data.branchIdOfAction
import com.example.data.findAnyAction
import com.example.data.findAnyActionWithSlot
import com.example.data.insertIntoAnyContainer
import com.example.vision.Frame
import com.example.vision.OcrBlock
import com.example.vision.PreparedTemplate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies:
 * 1. Bug fixes for "Aksi target tidak ditemukan" on Swipe / Click / nested branch targets across
 *    named branches, accountSwitch.switchActions, stuckActions, and Then/Else/Body containers.
 * 2. Per-action testing via [MacroRunner.testSingleAction] in both Dry-Run ("Cek Saja") and
 *    Full-Run ("Uji Penuh") modes with Visual Debug telemetry.
 */
class SwipeBranchAndActionTestTest {

    private class FakeTestRuntime(
        override val screenWidth: Int = 200,
        override val screenHeight: Int = 200,
        var frame: Frame? = null,
        val templates: MutableMap<String, PreparedTemplate> = mutableMapOf(),
        val macrosById: MutableMap<String, Macro> = mutableMapOf(),
        var ocrBlocks: List<OcrBlock> = emptyList(),
        var pixelColorArgb: Int? = null,
        var visualDebugOn: Boolean = true
    ) : MacroRuntime {
        var now: Long = 1_700_000_000_000L
        var stopped: Boolean = false

        val clicks = mutableListOf<Triple<Int, Int, Long>>()
        val swipes = mutableListOf<List<Int>>()
        val debugEvents = mutableListOf<VisualDebugEvent>()
        val prismSwitches = mutableListOf<PrismSwitchRequest>()
        val logs = mutableListOf<Pair<LogLevel, String>>()

        override fun isStopped(): Boolean = stopped
        override suspend fun waitIfPaused() {}
        override suspend fun sleep(ms: Long) { now += ms }
        override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
            clicks += Triple(x, y, durationMs)
            return true
        }
        override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean {
            swipes += listOf(x1, y1, x2, y2)
            return true
        }
        override suspend fun swipeCurved(
            x1: Int, y1: Int, cx: Int, cy: Int, x2: Int, y2: Int, durationMs: Long
        ): Boolean {
            swipes += listOf(x1, y1, x2, y2)
            return true
        }
        override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float): Boolean = true
        override fun captureFrame(): Frame? = frame
        override fun samplePixelArgb(x: Int, y: Int): Int? = pixelColorArgb
        override suspend fun recognizeText(region: Region?): List<OcrBlock> = ocrBlocks
        override fun loadTemplate(name: String): PreparedTemplate? = templates[name]
        override fun loadMacro(id: String): Macro? = macrosById[id]
        override fun isVisualDebugEnabled(): Boolean = visualDebugOn
        override fun onVisualDebug(event: VisualDebugEvent) { debugEvents += event }
        override suspend fun switchPrismAccount(request: PrismSwitchRequest): Boolean {
            prismSwitches += request
            return true
        }
        override fun log(level: LogLevel, message: String) { logs += level to message }
        override fun nowMs(): Long = now
    }

    private fun buildPatternFrameAndTemplate(
        frameW: Int = 120,
        frameH: Int = 120,
        patchX: Int = 40,
        patchY: Int = 40,
        patchSize: Int = 20
    ): Pair<Frame, PreparedTemplate> {
        val pixels = IntArray(frameW * frameH) { 0xFF101820.toInt() }
        val tplPixels = IntArray(patchSize * patchSize)
        for (py in 0 until patchSize) {
            for (px in 0 until patchSize) {
                val r = ((px * 12) % 255)
                val g = ((py * 12) % 255)
                val b = (((px + py) * 9) % 255)
                val argb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                tplPixels[py * patchSize + px] = argb
                pixels[(patchY + py) * frameW + (patchX + px)] = argb
            }
        }
        val frame = Frame(frameW, frameH, pixels)
        val tpl = PreparedTemplate("target.png", Frame(patchSize, patchSize, tplPixels))
        return frame to tpl
    }

    // ---- 1. Bug Fix Tests: Swipe / Target Lookup Across All Containers ----

    @Test
    fun findAnyActionWithSlot_findsSwipeInNamedBranchSwitchAccountWatchdogAndNestedSlots() {
        val mainSwipe = SwipeAction(id = "sw_main", x1 = 100, y1 = 500, x2 = 100, y2 = 200)
        val branchTopSwipe = SwipeAction(id = "sw_branch_top", x1 = 200, y1 = 800, x2 = 200, y2 = 300)
        val branchThenSwipe = SwipeAction(id = "sw_branch_then", x1 = 300, y1 = 900, x2 = 700, y2 = 900)
        val branchElseSwipe = SwipeAction(id = "sw_branch_else", x1 = 700, y1 = 900, x2 = 300, y2 = 900)
        val stuckSwipe = SwipeAction(id = "sw_stuck", x1 = 500, y1 = 1200, x2 = 500, y2 = 400)
        val switchSwipe = SwipeAction(id = "sw_switch", x1 = 540, y1 = 1500, x2 = 540, y2 = 600)
        val switchThenSwipe = SwipeAction(id = "sw_switch_then", x1 = 200, y1 = 400, x2 = 600, y2 = 400)

        val macro = Macro(
            name = "Multi-Container Macro",
            actions = listOf(mainSwipe),
            branches = listOf(
                MacroBranch(
                    id = "br_farm",
                    name = "Cabang Farm",
                    actions = listOf(
                        branchTopSwipe,
                        ImageAction(
                            id = "img_br",
                            imageName = "loot.png",
                            thenActions = listOf(branchThenSwipe),
                            elseActions = listOf(branchElseSwipe)
                        )
                    )
                )
            ),
            stuckActions = listOf(stuckSwipe),
            accountSwitch = AccountSwitchConfig(
                enabled = true,
                switchActions = listOf(
                    switchSwipe,
                    SelectAccountAction(
                        id = "sel_acc",
                        thenActions = listOf(switchThenSwipe)
                    )
                )
            )
        )

        assertEquals(mainSwipe to null, macro.findAnyActionWithSlot("sw_main"))
        assertEquals(branchTopSwipe to null, macro.findAnyActionWithSlot("sw_branch_top"))
        assertEquals(branchThenSwipe to Slot.THEN, macro.findAnyActionWithSlot("sw_branch_then"))
        assertEquals(branchElseSwipe to Slot.ELSE, macro.findAnyActionWithSlot("sw_branch_else"))
        assertEquals(stuckSwipe to null, macro.findAnyActionWithSlot("sw_stuck"))
        assertEquals(switchSwipe to null, macro.findAnyActionWithSlot("sw_switch"))
        assertEquals(switchThenSwipe to Slot.THEN, macro.findAnyActionWithSlot("sw_switch_then"))
        assertNull(macro.findAnyActionWithSlot("does_not_exist"))

        assertEquals("br_farm", macro.branchIdOfAction("sw_branch_then"))
        assertEquals("", macro.branchIdOfAction("sw_main"))
    }

    @Test
    fun insertIntoAnyContainer_insertsSwipeIntoNamedBranchAndSwitchSlotsEvenWhenDefaultBranchIsMain() {
        val branchImg = ImageAction(id = "img_in_branch", imageName = "btn.png")
        val switchSelect = SelectAccountAction(id = "sel_in_switch")
        val stuckCheck = CheckVariableAction(id = "chk_in_stuck", variableName = "retry")
        val macro = Macro(
            name = "Insert Test",
            branches = listOf(MacroBranch(id = "br_1", name = "Farm", actions = listOf(branchImg))),
            stuckActions = listOf(stuckCheck),
            accountSwitch = AccountSwitchConfig(enabled = true, switchActions = listOf(switchSelect))
        )

        val sw1 = SwipeAction(id = "new_sw_branch", x1 = 100, y1 = 900, x2 = 100, y2 = 300)
        val sw2 = SwipeAction(id = "new_sw_switch", x1 = 500, y1 = 800, x2 = 500, y2 = 200)
        val sw3 = ClickAction(id = "new_clk_stuck", x = 320, y = 640)

        // Notice defaultBranchId is "" (Jalur Utama), simulating a stale/default branchId from overlay
        val updated = macro
            .insertIntoAnyContainer(ContainerRef("img_in_branch", Slot.THEN), sw1, defaultBranchId = "")
            .insertIntoAnyContainer(ContainerRef("sel_in_switch", Slot.ELSE), sw2, defaultBranchId = "")
            .insertIntoAnyContainer(ContainerRef("chk_in_stuck", Slot.THEN), sw3, defaultBranchId = "")

        assertEquals(sw1 to Slot.THEN, updated.findAnyActionWithSlot("new_sw_branch"))
        assertEquals("br_1", updated.branchIdOfAction("new_sw_branch"))
        assertEquals(sw2 to Slot.ELSE, updated.findAnyActionWithSlot("new_sw_switch"))
        assertEquals(sw3 to Slot.THEN, updated.findAnyActionWithSlot("new_clk_stuck"))
        assertNotNull(updated.findAnyAction("new_sw_branch"))
    }

    // ---- 2. Per-Action Overlay Tester (MacroRunner.testSingleAction) ----

    @Test
    fun testSingleAction_swipeExecutesLiveAndEmitsVisualPath_andDryRunSkipsPhysicalSwipe() = runBlocking {
        val rt = FakeTestRuntime(screenWidth = 1080, screenHeight = 2400)
        val swipe = SwipeAction(id = "sw1", x1 = 200, y1 = 1600, x2 = 200, y2 = 600, durationMs = 300)
        val macro = Macro(name = "Swipe Test", sourceWidth = 1080, sourceHeight = 2400, actions = listOf(swipe))

        // Live test dispatches swipe and draws SwipePath visual debug event
        val liveRes = MacroRunner(rt).testSingleAction(macro, swipe, dryRun = false)
        assertTrue(liveRes.success)
        assertFalse(liveRes.dryRun)
        assertEquals(1, rt.swipes.size)
        assertEquals(listOf(200, 1600, 200, 600), rt.swipes.first())
        assertTrue(rt.debugEvents.any { it is VisualDebugEvent.SwipePath })

        // Dry-run emits VisualDebugEvent.SwipePath without dispatching a physical swipe
        rt.swipes.clear()
        rt.debugEvents.clear()
        val dryRes = MacroRunner(rt).testSingleAction(macro, swipe, dryRun = true)
        assertTrue(dryRes.success)
        assertTrue(dryRes.dryRun)
        assertEquals(0, rt.swipes.size)
        assertTrue(rt.debugEvents.any { it is VisualDebugEvent.SwipePath })
    }

    @Test
    fun testSingleAction_imageDryRunDetectsWithoutClickingOrRunningThenBranch_fullRunClicksAndRunsBranch() = runBlocking {
        val (frame, tpl) = buildPatternFrameAndTemplate()
        val rt = FakeTestRuntime(
            screenWidth = frame.width,
            screenHeight = frame.height,
            frame = frame,
            templates = mutableMapOf("target.png" to tpl)
        )
        val childClick = ClickAction(id = "then_clk", x = 10, y = 10)
        val imgAction = ImageAction(
            id = "img1",
            imageName = "target.png",
            threshold = 0.85f,
            timeoutMs = 1500,
            clickOnFound = true,
            thenActions = listOf(childClick)
        )
        val macro = Macro(
            name = "Img Test",
            sourceWidth = frame.width,
            sourceHeight = frame.height,
            actions = listOf(imgAction)
        )

        // Dry-Run ("Cek Saja"): detects target, draws ImageCheck + TapPoint, skips physical click & child branch
        val dryRes = MacroRunner(rt).testSingleAction(macro, imgAction, dryRun = true)
        assertTrue("Expected dry-run image match to succeed, got: ${dryRes.headline}", dryRes.success)
        assertTrue(dryRes.dryRun)
        assertEquals(0, rt.clicks.size)
        assertTrue(rt.debugEvents.any { it is VisualDebugEvent.ImageCheck && it.found })
        assertTrue(rt.debugEvents.any { it is VisualDebugEvent.TapPoint })
        assertTrue(dryRes.headline.contains("1 aksi cabang"))

        // Full-Run ("Uji Penuh"): clicks found image AND executes thenActions child click
        rt.clicks.clear()
        rt.debugEvents.clear()
        val fullRes = MacroRunner(rt).testSingleAction(macro, imgAction, dryRun = false)
        assertTrue(fullRes.success)
        assertEquals(2, rt.clicks.size) // 1 for image center + 1 for then_clk
    }

    @Test
    fun testSingleAction_textAndColorAndVariableAndCheckVariable() = runBlocking {
        val rt = FakeTestRuntime(
            screenWidth = 400,
            screenHeight = 400,
            ocrBlocks = listOf(OcrBlock("Gold 1500", 50, 50, 180, 90)),
            pixelColorArgb = 0xFF10B981.toInt()
        )
        val macro = Macro(name = "Logic Test", sourceWidth = 400, sourceHeight = 400)

        // TextAction numeric check in dry-run (clickOnFound=true shouldn't click in dry-run)
        val txtAct = TextAction(
            id = "txt1",
            compareMode = TextCompareMode.GREATER_OR_EQUAL,
            targetNumber = 1000.0,
            clickOnFound = true,
            timeoutMs = 500
        )
        val txtRes = MacroRunner(rt).testSingleAction(macro, txtAct, dryRun = true)
        assertTrue(txtRes.success)
        assertEquals(0, rt.clicks.size)
        assertTrue(rt.debugEvents.any { it is VisualDebugEvent.OcrCheck && it.matched })

        // ColorAction dry-run match
        val colAct = ColorAction(
            id = "col1",
            x = 100,
            y = 100,
            color = "#10B981",
            tolerance = 10,
            clickOnFound = true,
            timeoutMs = 500
        )
        val colRes = MacroRunner(rt).testSingleAction(macro, colAct, dryRun = true)
        assertTrue(colRes.success)
        assertEquals(0, rt.clicks.size)
        assertTrue(rt.debugEvents.any { it is VisualDebugEvent.ColorCheck && it.matched })

        // VariableAction increments variable and reports before -> after in headline
        val varAct = VariableAction(id = "var1", variableName = "runs", operation = VariableOperation.ADD, value = 5.0)
        val varRes = MacroRunner(rt).testSingleAction(macro, varAct, dryRun = false, initialVariables = mapOf("runs" to 10.0))
        assertTrue(varRes.success)
        assertTrue(varRes.headline.contains("10 → 15"))

        // CheckVariableAction evaluates against initialVariables in dry-run without running thenActions
        val chkAct = CheckVariableAction(
            id = "chk1",
            variableName = "runs",
            operator = VariableCompareOp.GREATER_OR_EQUAL,
            targetValue = 15.0,
            thenActions = listOf(ClickAction(id = "c_chk", x = 50, y = 50))
        )
        val chkRes = MacroRunner(rt).testSingleAction(macro, chkAct, dryRun = true, initialVariables = mapOf("runs" to 15.0))
        assertTrue(chkRes.success)
        assertEquals(0, rt.clicks.size)
    }

    @Test
    fun testSingleAction_routingFlowControlAndPrismAccountActions() = runBlocking {
        val rt = FakeTestRuntime()
        val subMacro = Macro(id = "m_sub", name = "Sub Farm", actions = listOf(WaitAction(durationMs = 10)))
        rt.macrosById[subMacro.id] = subMacro

        val branchClick = ClickAction(id = "br_clk", x = 100, y = 100)
        val jumpTarget = ClickAction(id = "jmp_target", x = 120, y = 120)
        val jumpAct = JumpAction(id = "jmp1", mode = JumpMode.JUMP_TO_ACTION, targetActionId = "jmp_target")
        val badJump = JumpAction(id = "jmp_bad", mode = JumpMode.JUMP_TO_ACTION, targetActionId = "missing_id")

        val macro = Macro(
            name = "Router & Account Test",
            branches = listOf(
                MacroBranch(id = "br_boss", name = "Lawan Boss", actions = listOf(branchClick)),
                MacroBranch(id = "br_jump", name = "Uji Loncat", actions = listOf(jumpTarget, jumpAct))
            ),
            accountSwitch = AccountSwitchConfig(
                enabled = true,
                method = AccountSwitchMethod.PRISM_ROOT,
                accounts = listOf(
                    AccountProfile(
                        id = "acc1",
                        label = "Akun 1",
                        packageName = "app.prism.c.slot1",
                        prismSlotOrder = 1,
                        prismTargetPackage = "com.supercell.clashofclans"
                    )
                )
            )
        )

        // BranchRouterAction dry-run reports planned switch without executing branch
        val router = BranchRouterAction(
            id = "r1",
            timeoutMs = 300,
            rules = listOf(
                BranchRouteRule(
                    label = "Cek Skor",
                    conditionType = BranchConditionType.VARIABLE,
                    variableName = "boss_ready",
                    variableOp = VariableCompareOp.EQUALS,
                    variableTargetValue = 1.0,
                    outcome = BranchOutcomeAction.CALL_BRANCH_RETURN,
                    targetBranchId = "br_boss"
                )
            )
        )
        val routerRes = MacroRunner(rt).testSingleAction(macro, router, dryRun = true, initialVariables = mapOf("boss_ready" to 1.0))
        assertTrue(routerRes.success)
        assertEquals(0, rt.clicks.size)
        assertTrue(routerRes.headline.contains("Lawan Boss"))

        // GoToBranchAction dry-run vs full-run vs missing branch
        val goGood = GoToBranchAction(id = "go1", mode = BranchNavigationMode.SWITCH, targetBranchId = "br_boss")
        val goDry = MacroRunner(rt).testSingleAction(macro, goGood, dryRun = true)
        assertTrue(goDry.success)
        assertEquals(0, rt.clicks.size)
        val goLive = MacroRunner(rt).testSingleAction(macro, goGood, dryRun = false)
        assertTrue(goLive.success)
        assertEquals(1, rt.clicks.size)

        val goMissing = GoToBranchAction(id = "go_bad", targetBranchId = "nonexistent", targetBranchName = "Hilang")
        assertFalse(MacroRunner(rt).testSingleAction(macro, goMissing, dryRun = true).success)

        // JumpAction finds target inside named branch and rejects missing target
        assertTrue(MacroRunner(rt).testSingleAction(macro, jumpAct, dryRun = false).success)
        assertFalse(MacroRunner(rt).testSingleAction(macro, badJump, dryRun = false).success)

        // RunMacroAction, FinishMacroAction, RestartAction, StopAction
        assertTrue(MacroRunner(rt).testSingleAction(macro, RunMacroAction(targetMacroId = "m_sub"), dryRun = true).success)
        assertFalse(MacroRunner(rt).testSingleAction(macro, RunMacroAction(targetMacroId = "missing"), dryRun = true).success)
        assertTrue(MacroRunner(rt).testSingleAction(macro, FinishMacroAction(mode = FinishMacroMode.SWITCH_TO_SPECIFIC_ACTIVE, targetMacroId = "m_sub"), dryRun = false).success)
        assertTrue(MacroRunner(rt).testSingleAction(macro, RestartAction(), dryRun = false).success)
        assertTrue(MacroRunner(rt).testSingleAction(macro, StopAction(), dryRun = false).success)

        // SelectAccountAction PRISM_ROOT dry-run validates without broadcasting switch
        val selAcc = SelectAccountAction(id = "sel_prism")
        val selDry = MacroRunner(rt).testSingleAction(macro, selAcc, dryRun = true)
        assertTrue(selDry.success)
        assertEquals(0, rt.prismSwitches.size)
        assertTrue(selDry.headline.contains("PRISM"))

        // SwitchAccountAction dry-run validates active accounts
        val swAcc = SwitchAccountAction(id = "sw_acc")
        assertTrue(MacroRunner(rt).testSingleAction(macro, swAcc, dryRun = true).success)

        // LoopAction dry-run runs 1 iteration without physical clicks
        rt.clicks.clear()
        val loop = LoopAction(id = "lp1", count = 5, actions = listOf(ClickAction(x = 50, y = 50)))
        val lpDry = MacroRunner(rt).testSingleAction(macro, loop, dryRun = true)
        assertTrue(lpDry.success)
        assertEquals(0, rt.clicks.size)

        // Capability matrix check
        assertTrue(ActionTestCapabilities.supportsDryRunToggle(ImageAction(imageName = "a.png")))
        assertTrue(ActionTestCapabilities.supportsDryRunToggle(SelectAccountAction()))
        assertFalse(ActionTestCapabilities.supportsDryRunToggle(SwipeAction(x1 = 0, y1 = 0, x2 = 10, y2 = 10)))
        assertFalse(ActionTestCapabilities.supportsDryRunToggle(ClickAction(x = 0, y = 0)))
    }
}
