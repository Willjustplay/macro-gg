package com.example

import com.example.automation.LogLevel
import com.example.automation.MacroRunner
import com.example.automation.MacroRuntime
import com.example.data.ActionCalibrationKind
import com.example.data.ActionCalibrationOverride
import com.example.data.ActionCalibrationSpec
import com.example.data.ActionCalibrationSupport
import com.example.data.CheckVariableAction
import com.example.data.ClickAction
import com.example.data.ColorAction
import com.example.data.ImageAction
import com.example.data.LongPressAction
import com.example.data.LoopAction
import com.example.data.Macro
import com.example.data.MacroBundleCodec
import com.example.data.MacroSecurity
import com.example.data.NotFoundMode
import com.example.data.RecordAction
import com.example.data.Region
import com.example.data.RunMacroAction
import com.example.data.SwipeAction
import com.example.data.TextAction
import com.example.data.TextCompareMode
import com.example.data.TrackObjectAction
import com.example.data.VariableAction
import com.example.data.VariableCompareOp
import com.example.data.VariableOperation
import com.example.data.WaitAction
import com.example.data.ZoomAction
import com.example.data.pruneOrphanActionCalibrations
import com.example.data.withActionCalibration
import com.example.vision.Frame
import com.example.vision.OcrBlock
import com.example.vision.PreparedTemplate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class ActionCalibrationTest {

    private class FakeCalRuntime(
        private var frameProvider: () -> Frame? = { null },
        private val templates: Map<String, PreparedTemplate> = emptyMap(),
        private val calTemplates: Map<String, PreparedTemplate> = emptyMap(),
        private val calOverrides: Map<String, ActionCalibrationOverride> = emptyMap(),
        private val ocrProvider: (Region?) -> List<OcrBlock> = { emptyList() },
        override val screenWidth: Int = 200,
        override val screenHeight: Int = 200
    ) : MacroRuntime {
        val events = mutableListOf<String>()
        val ocrRegionsSeen = mutableListOf<Region?>()
        var clockMs = 1000L

        override fun isStopped(): Boolean = false
        override suspend fun waitIfPaused() {}
        override suspend fun sleep(ms: Long) { clockMs += ms }
        override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
            events += "click($x,$y)"
            return true
        }
        override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean = true
        override suspend fun playRecordedGesture(gesture: com.example.data.RecordedGesture, speed: Float): Boolean = true
        override fun samplePixelArgb(x: Int, y: Int): Int? = null
        override fun captureFrame(): Frame? = frameProvider()
        override fun loadTemplate(name: String): PreparedTemplate? = templates[name]
        override fun loadCalibrationTemplate(fileName: String): PreparedTemplate? = calTemplates[fileName]
        override fun resolveActionCalibration(macro: Macro, actionId: String): ActionCalibrationOverride? {
            val key = ActionCalibrationSupport.storageKey(macro, actionId) ?: return null
            return calOverrides[key]
        }
        override suspend fun recognizeText(region: Region?, enhanced: Boolean): List<OcrBlock> {
            ocrRegionsSeen += region
            return ocrProvider(region)
        }
        override fun log(level: LogLevel, message: String) {}
        override fun nowMs(): Long = clockMs
    }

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

    @Test
    fun supportsCalibration_strictlyAllowsOnlyImageAndNumberOcrActions() {
        // Allowed: ImageAction
        val img = ImageAction(imageName = "btn.png")
        assertTrue(ActionCalibrationSupport.supportsCalibration(img))
        assertEquals(ActionCalibrationKind.IMAGE, ActionCalibrationSupport.kindFor(img))
        assertFalse(ActionCalibrationSupport.supportsNumberEdit(img))

        // Allowed: Numeric TextAction modes
        val numericModes = listOf(
            TextCompareMode.LESS_THAN,
            TextCompareMode.LESS_OR_EQUAL,
            TextCompareMode.GREATER_THAN,
            TextCompareMode.GREATER_OR_EQUAL,
            TextCompareMode.NUMBER_EQUALS
        )
        for (mode in numericModes) {
            val t = TextAction(compareMode = mode, targetNumber = 500.0)
            assertTrue("Expected numeric TextAction($mode) to be calibratable", ActionCalibrationSupport.supportsCalibration(t))
            assertEquals(ActionCalibrationKind.NUMBER, ActionCalibrationSupport.kindFor(t))
            assertTrue(ActionCalibrationSupport.supportsNumberEdit(t))
        }

        // Allowed: VariableAction with READ_OCR_NUMBER (region only)
        val readOcr = VariableAction(variableName = "gold", operation = VariableOperation.READ_OCR_NUMBER)
        assertTrue(ActionCalibrationSupport.supportsCalibration(readOcr))
        assertEquals(ActionCalibrationKind.NUMBER, ActionCalibrationSupport.kindFor(readOcr))
        assertFalse(ActionCalibrationSupport.supportsNumberEdit(readOcr))

        // STRICTLY DISALLOWED: Click, Swipe, LongPress, Zoom, Color, Record, Wait, Loop, non-numeric Text, non-OCR Variable, etc.
        val disallowed = listOf(
            ClickAction(x = 100, y = 200),
            SwipeAction(x1 = 10, y1 = 20, x2 = 30, y2 = 40),
            LongPressAction(x = 10, y = 20),
            ZoomAction(cx = 100, cy = 100),
            ColorAction(x = 10, y = 20, color = "#FF0000"),
            RecordAction(),
            WaitAction(durationMs = 500),
            LoopAction(count = 3),
            RunMacroAction(targetMacroId = "m2"),
            TextAction(compareMode = TextCompareMode.CONTAINS, query = "Start"),
            TextAction(compareMode = TextCompareMode.EQUALS, query = "OK"),
            VariableAction(variableName = "x", operation = VariableOperation.SET, value = 1.0),
            VariableAction(variableName = "x", operation = VariableOperation.ADD, value = 1.0),
            CheckVariableAction(variableName = "x", operator = VariableCompareOp.GREATER_THAN, targetValue = 5.0),
            TrackObjectAction(imageName = "troop.png")
        )
        for (act in disallowed) {
            assertFalse("Action ${act::class.simpleName} must NOT support calibration", ActionCalibrationSupport.supportsCalibration(act))
            assertEquals(null, ActionCalibrationSupport.kindFor(act))
        }

        // withActionCalibration must reject ClickAction and pruneOrphanActionCalibrations cleans up switched/deleted actions
        val click = ClickAction(id = "click_1", x = 10, y = 20)
        val numText = TextAction(id = "num_1", compareMode = TextCompareMode.GREATER_THAN, targetNumber = 100.0)
        var macro = Macro(id = "m1", actions = listOf(click, img, numText))
        macro = macro
            .withActionCalibration(click, ActionCalibrationSpec(enabled = true, label = "Illegal"))
            .withActionCalibration(img, ActionCalibrationSpec(enabled = true, label = "Tombol"))
            .withActionCalibration(numText, ActionCalibrationSpec(enabled = true, label = "Gold"))
        assertFalse(click.id in macro.actionCalibrations)
        assertTrue(img.id in macro.actionCalibrations)
        assertTrue(numText.id in macro.actionCalibrations)

        // Switching numText to CONTAINS (non-numeric) should prune its calibration entry
        val switched = macro.copy(actions = listOf(click, img, numText.copy(compareMode = TextCompareMode.CONTAINS)))
            .pruneOrphanActionCalibrations()
        assertTrue(img.id in switched.actionCalibrations)
        assertFalse(numText.id in switched.actionCalibrations)
    }

    @Test
    fun lockedWjmExportAndReimport_preservesStableKeysAndTamperSeal() {
        val imgAct = ImageAction(id = "act_img_orig", imageName = "serang.png")
        val numAct = TextAction(id = "act_num_orig", compareMode = TextCompareMode.GREATER_OR_EQUAL, targetNumber = 500000.0)
        val clickAct = ClickAction(id = "act_click_orig", x = 50, y = 60)

        val base = Macro(
            id = "macro_creator_1",
            originId = "origin_farm_01",
            name = "Auto Farm Terkunci",
            actions = listOf(imgAct, numAct, clickAct)
        )
            .withActionCalibration(
                imgAct,
                ActionCalibrationSpec(enabled = true, label = "Tombol Serang", allowReplaceImage = true, allowAdjustRegion = true)
            )
            .withActionCalibration(
                numAct,
                ActionCalibrationSpec(enabled = true, label = "Minimal Gold", allowEditNumber = true, allowAdjustRegion = true)
            )

        val locked = MacroSecurity.applySecurity(
            macro = base,
            isLocked = true,
            isPassive = false,
            expiresAtEpochMs = 0L,
            expiryLabel = "",
            newPassword = "rahasia123"
        )
        assertTrue(locked.isLocked)
        assertFalse(MacroSecurity.isTampered(locked))

        val origImgStorageKey = ActionCalibrationSupport.storageKey(locked, imgAct.id)!!
        val origNumStorageKey = ActionCalibrationSupport.storageKey(locked, numAct.id)!!

        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
        val out = ByteArrayOutputStream()
        MacroBundleCodec.writeEncryptedMacroWjm(
            root = locked,
            lookupMacro = { null },
            loadImage = { if (it == "serang.png") it to fakePng else null },
            output = out
        )

        val importedBundle = MacroBundleCodec.readEncryptedWjm(out.toByteArray().inputStream())
        val imported = importedBundle.macros.single()

        assertTrue("Imported .wjm macro remains locked", imported.isLocked)
        assertFalse("Tamper seal must stay valid after export/import with actionCalibrations", MacroSecurity.isTampered(imported))

        val items = ActionCalibrationSupport.collectCalibratableItems(imported, listOf(imported))
        assertEquals(2, items.size)
        assertEquals("Tombol Serang", items[0].displayLabel)
        assertEquals(ActionCalibrationKind.IMAGE, items[0].kind)
        assertEquals("Minimal Gold", items[1].displayLabel)
        assertEquals(ActionCalibrationKind.NUMBER, items[1].kind)

        // Action IDs were freshly remapped on import, yet storageKey MUST remain identical so local overrides survive updates!
        assertNotEquals(imgAct.id, items[0].actionId)
        assertNotEquals(numAct.id, items[1].actionId)
        assertEquals(origImgStorageKey, items[0].storageKey)
        assertEquals(origNumStorageKey, items[1].storageKey)

        // Overwriting existing macro (e.g. deadline extension) must preserve tamper seal & calibration storageKey
        val overwritten = MacroSecurity.mergeOverwrittenMacro(imported, imported, nowMs = 1_700_000_000_000L).merged
        assertFalse(MacroSecurity.isTampered(overwritten))
        val itemsAfterOverwrite = ActionCalibrationSupport.collectCalibratableItems(overwritten, listOf(overwritten))
        assertEquals(origImgStorageKey, itemsAfterOverwrite[0].storageKey)
        assertEquals(origNumStorageKey, itemsAfterOverwrite[1].storageKey)
    }

    @Test
    fun imageAction_usesLocalReplacementTemplateAt1to1ScaleAndRespectsToggles() = runTest {
        val screen = Frame(200, 200, IntArray(200 * 200) { 0xFF000000.toInt() })
        val origIcon = pattern(24, 24, seed = 1)
        val localIcon = pattern(24, 24, seed = 5)
        // Paint ONLY localIcon at (110, 60) -> center (122, 72)
        for (y in 0 until 24) {
            for (x in 0 until 24) {
                screen.pixels[(60 + y) * 200 + (110 + x)] = localIcon.pixels[y * 24 + x]
            }
        }

        val imgAct = ImageAction(
            id = "img_boss",
            imageName = "orig.png",
            region = Region(0, 0, 60, 60), // Original region does NOT cover (110, 60)
            threshold = 0.88f,
            timeoutMs = 0L,
            clickOnFound = true,
            delayAfterMs = 0L,
            elseActions = listOf(ClickAction(x = 9, y = 9, delayAfterMs = 0L))
        )
        // Author macro at a totally different resolution (1080x2400) with Auto-Scale ON to prove local PNG runs 1:1 on 200x200!
        val macro = Macro(
            id = "m_img",
            originId = "orig_img",
            sourceWidth = 1080,
            sourceHeight = 2400,
            autoScaleResolution = true,
            loopCount = 1,
            actions = listOf(imgAct)
        ).withActionCalibration(
            imgAct,
            ActionCalibrationSpec(enabled = true, stableKey = "k_img", label = "Boss", allowReplaceImage = true, allowAdjustRegion = true)
        )
        val storageKey = ActionCalibrationSupport.storageKey(macro, imgAct.id)!!

        // Case 1: Local override ON -> finds localIcon inside calibrated region at 1:1 device scale and clicks (122, 72)
        val overrideOn = ActionCalibrationOverride(
            enabled = true,
            screenWidth = 200,
            screenHeight = 200,
            overrideImageFile = "cal_local.png",
            region = Region(100, 50, 160, 110)
        )
        val rtOn = FakeCalRuntime(
            frameProvider = { screen },
            templates = mapOf("orig.png" to PreparedTemplate("orig.png", origIcon)),
            calTemplates = mapOf("cal_local.png" to PreparedTemplate("cal_local.png", localIcon)),
            calOverrides = mapOf(storageKey to overrideOn)
        )
        MacroRunner(rtOn).run(macro)
        assertEquals(listOf("click(122,72)"), rtOn.events)

        // Case 2: User toggles override OFF -> falls back to orig.png & orig region -> not found -> runs elseActions
        val rtUserOff = FakeCalRuntime(
            frameProvider = { screen },
            templates = mapOf("orig.png" to PreparedTemplate("orig.png", origIcon)),
            calTemplates = mapOf("cal_local.png" to PreparedTemplate("cal_local.png", localIcon)),
            calOverrides = mapOf(storageKey to overrideOn.copy(enabled = false))
        )
        MacroRunner(rtUserOff).run(macro)
        assertTrue("Expected elseActions click when user turns calibration OFF", rtUserOff.events.isNotEmpty())
        assertNotEquals("click(122,72)", rtUserOff.events.first())

        // Case 3: Creator disables calibration on macro -> override is ignored completely
        val macroCreatorOff = macro.copy(actionCalibrations = emptyMap())
        val rtCreatorOff = FakeCalRuntime(
            frameProvider = { screen },
            templates = mapOf("orig.png" to PreparedTemplate("orig.png", origIcon)),
            calTemplates = mapOf("cal_local.png" to PreparedTemplate("cal_local.png", localIcon)),
            calOverrides = mapOf(storageKey to overrideOn)
        )
        MacroRunner(rtCreatorOff).run(macroCreatorOff)
        assertNotEquals(listOf("click(122,72)"), rtCreatorOff.events)
    }

    @Test
    fun numericTextAction_usesCalibratedTargetNumberAndRegionAndRespectsPermissions() = runTest {
        val textAct = TextAction(
            id = "txt_gold",
            compareMode = TextCompareMode.GREATER_THAN,
            targetNumber = 1000.0,
            region = Region(0, 0, 50, 50),
            timeoutMs = 0L,
            clickOnFound = false,
            thenActions = listOf(ClickAction(x = 77, y = 88, delayAfterMs = 0L)),
            elseActions = listOf(ClickAction(x = 11, y = 22, delayAfterMs = 0L)),
            delayAfterMs = 0L
        )
        val calRegion = Region(100, 100, 180, 140)
        val macro = Macro(
            id = "m_num",
            originId = "orig_num",
            loopCount = 1,
            actions = listOf(textAct)
        ).withActionCalibration(
            textAct,
            ActionCalibrationSpec(enabled = true, stableKey = "k_gold", label = "Gold", allowEditNumber = true, allowAdjustRegion = true)
        )
        val storageKey = ActionCalibrationSupport.storageKey(macro, textAct.id)!!
        val overrideOn = ActionCalibrationOverride(
            enabled = true,
            screenWidth = 200,
            screenHeight = 200,
            targetNumber = 300.0,
            region = calRegion
        )
        val ocrAtCalRegion: (Region?) -> List<OcrBlock> = { reg ->
            if (reg == calRegion) listOf(OcrBlock("450", 120, 110, 160, 130)) else emptyList()
        }

        // Case 1: Both number & region calibrated -> reads 450 > 300 -> runs thenActions (77, 88)
        val rt1 = FakeCalRuntime(calOverrides = mapOf(storageKey to overrideOn), ocrProvider = ocrAtCalRegion)
        MacroRunner(rt1).run(macro)
        assertEquals(listOf("click(77,88)"), rt1.events)
        assertEquals(calRegion, rt1.ocrRegionsSeen.first())

        // Case 2: User turns override OFF -> uses original region (0,0,50,50) & 1000.0 -> elseActions (11, 22)
        val rt2 = FakeCalRuntime(calOverrides = mapOf(storageKey to overrideOn.copy(enabled = false)), ocrProvider = ocrAtCalRegion)
        MacroRunner(rt2).run(macro)
        assertEquals(listOf("click(11,22)"), rt2.events)
        assertEquals(Region(0, 0, 50, 50), rt2.ocrRegionsSeen.first())

        // Case 3: Creator disallows editing number (allowEditNumber = false, allowAdjustRegion = true) -> reads 450 in calRegion, but checks against original 1000.0 -> false -> elseActions (11, 22)
        val macroRegionOnly = macro.withActionCalibration(
            textAct,
            ActionCalibrationSpec(enabled = true, stableKey = "k_gold", label = "Gold", allowEditNumber = false, allowAdjustRegion = true)
        )
        val rt3 = FakeCalRuntime(calOverrides = mapOf(storageKey to overrideOn), ocrProvider = ocrAtCalRegion)
        MacroRunner(rt3).run(macroRegionOnly)
        assertEquals(listOf("click(11,22)"), rt3.events)
        assertEquals(calRegion, rt3.ocrRegionsSeen.first())
    }

    @Test
    fun variableReadOcrNumberAction_usesCalibratedRegionWhenEnabled() = runTest {
        val readAct = VariableAction(
            id = "var_ocr_1",
            variableName = "gold",
            operation = VariableOperation.READ_OCR_NUMBER,
            region = Region(0, 0, 20, 20),
            ocrTimeoutMs = 0L,
            delayAfterMs = 0L
        )
        val checkAct = CheckVariableAction(
            variableName = "gold",
            operator = VariableCompareOp.GREATER_OR_EQUAL,
            targetValue = 500.0,
            thenActions = listOf(ClickAction(x = 55, y = 66, delayAfterMs = 0L)),
            elseActions = listOf(ClickAction(x = 1, y = 2, delayAfterMs = 0L)),
            delayAfterMs = 0L
        )
        val calRegion = Region(20, 30, 120, 70)
        val macro = Macro(
            id = "m_var",
            originId = "orig_var",
            loopCount = 1,
            actions = listOf(readAct, checkAct)
        ).withActionCalibration(
            readAct,
            ActionCalibrationSpec(enabled = true, stableKey = "k_var_gold", label = "Area Gold", allowAdjustRegion = true)
        )
        val storageKey = ActionCalibrationSupport.storageKey(macro, readAct.id)!!
        val ocrProvider: (Region?) -> List<OcrBlock> = { reg ->
            if (reg == calRegion) listOf(OcrBlock("750", 40, 40, 90, 60)) else listOf(OcrBlock("100", 5, 5, 15, 15))
        }

        val rtOn = FakeCalRuntime(
            calOverrides = mapOf(
                storageKey to ActionCalibrationOverride(enabled = true, screenWidth = 200, screenHeight = 200, region = calRegion)
            ),
            ocrProvider = ocrProvider
        )
        MacroRunner(rtOn).run(macro)
        assertEquals(listOf("click(55,66)"), rtOn.events)

        val rtOff = FakeCalRuntime(
            calOverrides = mapOf(
                storageKey to ActionCalibrationOverride(enabled = false, screenWidth = 200, screenHeight = 200, region = calRegion)
            ),
            ocrProvider = ocrProvider
        )
        MacroRunner(rtOff).run(macro)
        assertEquals(listOf("click(1,2)"), rtOff.events)
    }
}
