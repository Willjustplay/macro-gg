package com.example

import com.example.automation.LogLevel
import com.example.automation.MacroRunner
import com.example.automation.MacroRuntime
import com.example.data.ClickAction
import com.example.data.ContainerRef
import com.example.data.ImageAction
import com.example.data.LocalStore
import com.example.data.LoopAction
import com.example.data.Macro
import com.example.data.MacroBundleCodec
import com.example.data.RecordedGesture
import com.example.data.Region
import com.example.data.Slot
import com.example.data.TextAction
import com.example.data.TextCompareMode
import com.example.data.WaitAction
import com.example.data.reorderInContainer
import com.example.vision.Frame
import com.example.vision.OcrBlock
import com.example.vision.PreparedTemplate
import com.example.vision.TextConditionEvaluator
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class TextDetectionTest {

    @Test
    fun smartNumberExtractionHandlesFormatsAndSuffixes() {
        assertEquals(listOf(450.0, 1000.0), TextConditionEvaluator.extractNumbers("HP: 450 / 1000"))
        assertEquals(listOf(12_500.0), TextConditionEvaluator.extractNumbers("Gold 12.5K"))
        assertEquals(listOf(2_000_000.0), TextConditionEvaluator.extractNumbers("2M"))
        assertEquals(listOf(1_250_000.0), TextConditionEvaluator.extractNumbers("Rp 1.250.000"))
        assertEquals(listOf(1250.0), TextConditionEvaluator.extractNumbers("Score: 1,250"))
        assertEquals(listOf(-5.5), TextConditionEvaluator.extractNumbers("Delta -5.5"))
    }

    @Test
    fun evaluatesTextAndNumericLessGreaterConditions() {
        val blocks = listOf(
            OcrBlock("HP: 320", 100, 50, 220, 90),
            OcrBlock("Victory!", 300, 400, 500, 460)
        )

        val textMatch = TextConditionEvaluator.evaluate(
            TextAction(compareMode = TextCompareMode.CONTAINS, query = "victory"),
            blocks
        )
        assertTrue(textMatch.matched)
        assertEquals(400, textMatch.matchedBlock?.centerX)

        val lessThanMatch = TextConditionEvaluator.evaluate(
            TextAction(compareMode = TextCompareMode.LESS_THAN, targetNumber = 500.0),
            blocks
        )
        assertTrue(lessThanMatch.matched)
        assertEquals(320.0, lessThanMatch.parsedNumber!!, 0.001)

        val greaterThanFail = TextConditionEvaluator.evaluate(
            TextAction(compareMode = TextCompareMode.GREATER_THAN, targetNumber = 500.0),
            blocks
        )
        assertFalse(greaterThanFail.matched)
    }

    @Test
    fun macroRunnerExecutesTextActionThenAndElseBranches() = runTest {
        val clicks = mutableListOf<Pair<Int, Int>>()
        var fakeBlocks = listOf(OcrBlock("Stamina 15", 200, 100, 300, 140))

        val runtime = object : MacroRuntime {
            override fun isStopped() = false
            override suspend fun waitIfPaused() {}
            override suspend fun sleep(ms: Long) {}
            override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
                clicks += x to y
                return true
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = true
            override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float) = true
            override fun captureFrame(): Frame? = null
            override fun samplePixelArgb(x: Int, y: Int): Int? = null
            override suspend fun recognizeText(region: Region?): List<OcrBlock> = fakeBlocks
            override fun loadTemplate(name: String): PreparedTemplate? = null
            override fun log(level: LogLevel, message: String) {}
        }

        val macro = Macro(
            name = "Low Stamina Refill",
            loopCount = 1,
            loopDelayMs = 0,
            actions = listOf(
                TextAction(
                    compareMode = TextCompareMode.LESS_THAN,
                    targetNumber = 20.0,
                    timeoutMs = 0,
                    clickOnFound = true,
                    thenActions = listOf(ClickAction(x = 800, y = 900, delayAfterMs = 0)),
                    elseActions = listOf(ClickAction(x = 111, y = 222, delayAfterMs = 0)),
                    delayAfterMs = 0
                )
            )
        )

        MacroRunner(runtime).run(macro)
        // First click = matched block center (250, 120), second click = thenActions (800, 900)
        assertEquals(listOf(250 to 120, 800 to 900), clicks)

        // Now stamina is 80 (not < 20) -> should execute elseActions (111, 222)
        clicks.clear()
        fakeBlocks = listOf(OcrBlock("Stamina 80", 200, 100, 300, 140))
        MacroRunner(runtime).run(macro)
        assertEquals(listOf(111 to 222), clicks)
    }

    @Test
    fun folderAwareImageNormalizationAndZipBundlePreservesFolders() {
        assertEquals("boss/tombol_play.png", LocalStore.normalizeImageName("boss/tombol_play.png"))
        assertEquals("Boss_1/skill.png", LocalStore.normalizeImageName("Boss 1/skill.png"))
        assertEquals("root_btn.png", LocalStore.normalizeImageName("root_btn.png"))

        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 10, 20)
        val macro = Macro(
            id = "m1",
            name = "Folder Macro",
            actions = listOf(ImageAction(imageName = "boss/attack.png"))
        )
        val out = ByteArrayOutputStream()
        val exp = MacroBundleCodec.writeMacroZip(
            root = macro,
            lookupMacro = { null },
            loadImage = { name -> if (name == "boss/attack.png") name to fakePng else null },
            output = out
        )
        assertEquals(1, exp.imagesExported)

        val decoded = MacroBundleCodec.readBundle(ByteArrayInputStream(out.toByteArray()))
        assertTrue("boss/attack.png" in decoded.images.keys)
    }

    @Test
    fun dragAndDropReorderWorksForRootAndNestedBranches() {
        val c1 = ClickAction(id = "c1", x = 10, y = 10)
        val c2 = ClickAction(id = "c2", x = 20, y = 20)
        val c3 = ClickAction(id = "c3", x = 30, y = 30)
        val e1 = WaitAction(id = "e1", durationMs = 100)
        val e2 = WaitAction(id = "e2", durationMs = 200)
        val img = ImageAction(
            id = "img1",
            imageName = "btn.png",
            thenActions = listOf(c1, c2, c3),
            elseActions = listOf(e1, e2)
        )
        val b1 = ClickAction(id = "b1", x = 1, y = 1)
        val b2 = ClickAction(id = "b2", x = 2, y = 2)
        val loop = LoopAction(id = "loop1", count = 3, actions = listOf(b1, b2))
        val tail = WaitAction(id = "w1", durationMs = 500)

        val root = listOf(img, loop, tail)

        // Root drag: move index 0 -> index 2
        val rootReordered = root.reorderInContainer(ContainerRef.ROOT, 0, 2)
        assertEquals(listOf("loop1", "w1", "img1"), rootReordered.map { it.id })

        // Nested THEN drag: move index 2 -> index 0
        val thenReordered = rootReordered.reorderInContainer(ContainerRef("img1", Slot.THEN), 2, 0)
        val updatedImg = thenReordered.last() as ImageAction
        assertEquals(listOf("c3", "c1", "c2"), updatedImg.thenActions.map { it.id })

        // Nested ELSE drag: swap 0 <-> 1
        val elseReordered = thenReordered.reorderInContainer(ContainerRef("img1", Slot.ELSE), 0, 1)
        val updatedImg2 = elseReordered.last() as ImageAction
        assertEquals(listOf("e2", "e1"), updatedImg2.elseActions.map { it.id })

        // Nested LOOP BODY drag: swap 1 -> 0
        val bodyReordered = elseReordered.reorderInContainer(ContainerRef("loop1", Slot.BODY), 1, 0)
        val updatedLoop = bodyReordered.first() as LoopAction
        assertEquals(listOf("b2", "b1"), updatedLoop.actions.map { it.id })

        // Out-of-bounds / no-op safety
        assertEquals(bodyReordered, bodyReordered.reorderInContainer(ContainerRef.ROOT, -1, 5))
        assertEquals(bodyReordered, bodyReordered.reorderInContainer(ContainerRef.ROOT, 1, 1))
    }

    @Test
    fun parsesSpaceThousandsDotThousandsAndOcrConfusedGameDigits() {
        // Space-separated game HUD thousands (Clash of Clans gold/elixir style)
        assertEquals(listOf(450_000.0), TextConditionEvaluator.extractNumbers("450 000"))
        assertEquals(listOf(1_250_000.0), TextConditionEvaluator.extractNumbers("1 250 000"))
        assertEquals(listOf(450_000.0, 1_000_000.0), TextConditionEvaluator.extractNumbers("450 000 / 1 000 000"))

        // Indonesian/European single-dot thousands vs true decimals & K suffix
        assertEquals(listOf(500_000.0), TextConditionEvaluator.extractNumbers("500.000"))
        assertEquals(listOf(1_500.0), TextConditionEvaluator.extractNumbers("1.500"))
        assertEquals(listOf(10_000.0), TextConditionEvaluator.extractNumbers("10.000"))
        assertEquals(listOf(0.125), TextConditionEvaluator.extractNumbers("0.125"))
        assertEquals(listOf(12.5), TextConditionEvaluator.extractNumbers("12.5"))
        assertEquals(listOf(1_250.0), TextConditionEvaluator.extractNumbers("1.250K"))
        assertEquals(listOf(450_000.0), TextConditionEvaluator.extractNumbers("450, 000"))

        // Game-font OCR digit confusions (O->0, I/l->1, S->5, inner B->8) without mangling pure words
        assertEquals(listOf(450_000.0), TextConditionEvaluator.extractNumbers("Gold 45O 000"))
        assertEquals(listOf(450_000.0), TextConditionEvaluator.extractNumbers("450 OOO"))
        assertEquals(listOf(150_000.0), TextConditionEvaluator.extractNumbers("I50,000"))
        assertEquals(listOf(500_000.0), TextConditionEvaluator.extractNumbers("S00.000"))
        assertEquals(listOf(480_000.0), TextConditionEvaluator.extractNumbers("4B0 000"))
        assertEquals(listOf(2_000_000_000.0), TextConditionEvaluator.extractNumbers("2B"))
        assertEquals(emptyList<Double>(), TextConditionEvaluator.extractNumbers("BOSS GOLD SKIP"))

        // User target input smart parsing
        assertEquals(500_000.0, TextConditionEvaluator.parseSmartNumber("500.000")!!, 0.001)
        assertEquals(1_000_000.0, TextConditionEvaluator.parseSmartNumber("1.000.000")!!, 0.001)
        assertEquals(500_000.0, TextConditionEvaluator.parseSmartNumber("500K")!!, 0.001)
        assertEquals(1_500_000.0, TextConditionEvaluator.parseSmartNumber("1.5M")!!, 0.001)
    }

    @Test
    fun mergedSameLineBlocksEvaluateGreaterAndLessWithoutFragmentFalsePositives() {
        // ML Kit split "450 000" into two adjacent blocks on the same row
        val splitLoot = listOf(
            OcrBlock("450", 100, 50, 160, 80),
            OcrBlock("000", 168, 50, 228, 80)
        )

        val gtMatch = TextConditionEvaluator.evaluate(
            TextAction(compareMode = TextCompareMode.GREATER_THAN, targetNumber = 300_000.0),
            splitLoot
        )
        assertTrue(gtMatch.matched)
        assertEquals(450_000.0, gtMatch.parsedNumber!!, 0.001)

        // MUST NOT false-match "< 100000" on the unmerged "450" or "000" fragments!
        val ltShouldNotMatch = TextConditionEvaluator.evaluate(
            TextAction(compareMode = TextCompareMode.LESS_THAN, targetNumber = 100_000.0),
            splitLoot
        )
        assertFalse(ltShouldNotMatch.matched)

        // When loot actually drops to 85 000, "< 100000" MUST match!
        val lowLoot = listOf(
            OcrBlock("85", 100, 50, 140, 80),
            OcrBlock("000", 148, 50, 208, 80)
        )
        val ltMatch = TextConditionEvaluator.evaluate(
            TextAction(compareMode = TextCompareMode.LESS_THAN, targetNumber = 100_000.0),
            lowLoot
        )
        assertTrue(ltMatch.matched)
        assertEquals(85_000.0, ltMatch.parsedNumber!!, 0.001)
    }

    @Test
    fun ocrTolerantTextMatchingAndEnhancedOcrFallbackInMacroRunner() = runTest {
        // OCR-confusable text match ("C1aim!" matches "Claim", "Attack  Now" matches "Attack Now")
        val fuzzy1 = TextConditionEvaluator.evaluate(
            TextAction(compareMode = TextCompareMode.CONTAINS, query = "Claim"),
            listOf(OcrBlock("C1aim!", 50, 50, 180, 90))
        )
        assertTrue(fuzzy1.matched)

        val fuzzy2 = TextConditionEvaluator.evaluate(
            TextAction(compareMode = TextCompareMode.EQUALS, query = "Attack Now"),
            listOf(OcrBlock("Attack  Now", 50, 50, 220, 90))
        )
        assertTrue(fuzzy2.matched)

        // MacroRunner automatically retries with enhanced=true HUD OCR when fast RGB pass returns empty/missed
        val clicks = mutableListOf<Pair<Int, Int>>()
        val calls = mutableListOf<Boolean>()
        val runtime = object : MacroRuntime {
            override fun isStopped() = false
            override suspend fun waitIfPaused() {}
            override suspend fun sleep(ms: Long) {}
            override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
                clicks += x to y
                return true
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = true
            override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float) = true
            override fun captureFrame(): Frame? = null
            override fun samplePixelArgb(x: Int, y: Int): Int? = null
            override suspend fun recognizeText(region: Region?): List<OcrBlock> = emptyList()
            override suspend fun recognizeText(region: Region?, enhanced: Boolean): List<OcrBlock> {
                calls += enhanced
                return if (enhanced) listOf(OcrBlock("620 000", 120, 40, 260, 80)) else emptyList()
            }
            override fun loadTemplate(name: String): PreparedTemplate? = null
            override fun log(level: LogLevel, message: String) {}
        }

        val macro = Macro(
            loopCount = 1,
            actions = listOf(
                TextAction(
                    compareMode = TextCompareMode.GREATER_THAN,
                    targetNumber = 500_000.0,
                    timeoutMs = 0,
                    clickOnFound = false,
                    thenActions = listOf(ClickAction(x = 700, y = 800, delayAfterMs = 0)),
                    delayAfterMs = 0
                )
            )
        )

        MacroRunner(runtime).run(macro)

        assertEquals(listOf(false, true), calls)
        assertEquals(listOf(700 to 800), clicks)

        // Wide narrow HUD strip (500x40) must be upscaled (>= 3f) while staying pixel-budget efficient
        assertTrue(com.example.vision.ScreenTextRecognizer.computeAdaptiveScale(500, 40, isCropped = true) >= 3.0f)
    }

    @Test
    fun rejectsSymbolsBordersWordsAndLowConfidenceIconsAsNumbers() {
        // Pipes / UI borders must never become digit 1
        assertEquals(listOf(50.0), TextConditionEvaluator.extractNumbers("|50|"))
        assertEquals(listOf(100.0, 200.0), TextConditionEvaluator.extractNumbers("100|200"))
        assertEquals(listOf(450_000.0), TextConditionEvaluator.extractNumbers("| 450 000 |"))

        // Duration units and glued word prefixes must never corrupt digits
        assertEquals(listOf(10.0), TextConditionEvaluator.extractNumbers("10s"))
        assertEquals(listOf(120.0), TextConditionEvaluator.extractNumbers("120s"))
        assertEquals(listOf(5.0, 30.0), TextConditionEvaluator.extractNumbers("5m 30s"))
        assertEquals(listOf(100.0), TextConditionEvaluator.extractNumbers("coins100"))
        assertEquals(listOf(1.0), TextConditionEvaluator.extractNumbers("BOSS1"))
        assertEquals(listOf(2.0), TextConditionEvaluator.extractNumbers("skill2"))
        assertEquals(listOf(5.0), TextConditionEvaluator.extractNumbers("bonus5"))
        assertEquals(listOf(1.0), TextConditionEvaluator.extractNumbers("S1"))
        assertEquals(listOf(1.0), TextConditionEvaluator.extractNumbers("B1"))
        assertEquals(listOf(500_000.0), TextConditionEvaluator.extractNumbers("HP500K"))

        // OCR-misread letters inside words must never emit phantom 0/1/8055 numbers
        assertEquals(emptyList<Double>(), TextConditionEvaluator.extractNumbers("B0SS"))
        assertEquals(emptyList<Double>(), TextConditionEvaluator.extractNumbers("G0LD"))
        assertEquals(emptyList<Double>(), TextConditionEvaluator.extractNumbers("C1AIM"))
        assertEquals(emptyList<Double>(), TextConditionEvaluator.extractNumbers("W1N"))

        // Range/label hyphens must NOT become negative numbers
        assertEquals(listOf(10.0, 20.0), TextConditionEvaluator.extractNumbers("10-20"))
        assertEquals(listOf(5.0), TextConditionEvaluator.extractNumbers("Lv-5"))
        assertEquals(listOf(500.0), TextConditionEvaluator.extractNumbers("HP - 500"))
        assertEquals(listOf(-5.5), TextConditionEvaluator.extractNumbers("Delta -5.5"))

        // Currency / HUD icons adjacent to numbers
        assertEquals(listOf(100.0), TextConditionEvaluator.extractNumbers("$100"))
        assertEquals(listOf(50.0), TextConditionEvaluator.extractNumbers("©50"))
        assertEquals(listOf(250.0), TextConditionEvaluator.extractNumbers("★ 250"))

        // Low-confidence single-digit icon hallucination must be ignored, while crisp high-confidence digit matches
        val fakeIconOutcome = TextConditionEvaluator.evaluate(
            TextAction(compareMode = TextCompareMode.LESS_THAN, targetNumber = 10.0),
            listOf(
                OcrBlock("8", 10, 10, 30, 30, confidence = 0.42f),
                OcrBlock("$#@|5", 40, 10, 90, 30, confidence = 0.90f)
            )
        )
        assertFalse(fakeIconOutcome.matched)
        assertTrue(fakeIconOutcome.allNumbers.isEmpty())

        val realDigitOutcome = TextConditionEvaluator.evaluate(
            TextAction(compareMode = TextCompareMode.LESS_THAN, targetNumber = 10.0),
            listOf(OcrBlock("8", 10, 10, 30, 30, confidence = 0.92f))
        )
        assertTrue(realDigitOutcome.matched)
        assertEquals(8.0, realDigitOutcome.parsedNumber!!, 0.001)
    }

    @Test
    fun numericTextActionSkipsEnhancedAndFastExitsOnStableNonMatchingNumber() = runTest {
        var fakeClock = 0L
        var totalSlept = 0L
        val enhancedCalls = mutableListOf<Boolean>()
        val clicks = mutableListOf<Pair<Int, Int>>()

        val runtime = object : MacroRuntime {
            override fun isStopped() = false
            override suspend fun waitIfPaused() {}
            override fun nowMs(): Long = fakeClock
            override suspend fun sleep(ms: Long) {
                fakeClock += ms
                totalSlept += ms
            }
            override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
                clicks += x to y
                return true
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = true
            override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float) = true
            override fun captureFrame(): Frame? = null
            override fun samplePixelArgb(x: Int, y: Int): Int? = null
            override suspend fun recognizeText(region: Region?, enhanced: Boolean, numericHint: Boolean): List<OcrBlock> {
                enhancedCalls += enhanced
                // Static non-matching number 120 000 with crisp confidence
                return listOf(OcrBlock("120 000", 100, 40, 220, 75, confidence = 0.95f))
            }
            override fun loadTemplate(name: String): PreparedTemplate? = null
            override fun log(level: LogLevel, message: String) {}
        }

        val macro = Macro(
            loopCount = 1,
            actions = listOf(
                TextAction(
                    compareMode = TextCompareMode.GREATER_THAN,
                    targetNumber = 500_000.0,
                    timeoutMs = 3000L,
                    fastExitOnMismatch = true,
                    thenActions = listOf(ClickAction(x = 1, y = 1, delayAfterMs = 0)),
                    elseActions = listOf(ClickAction(x = 999, y = 888, delayAfterMs = 0)),
                    delayAfterMs = 0
                )
            )
        )

        MacroRunner(runtime).run(macro)

        // Must NOT waste time calling enhanced=true when fast pass already read confident 120 000
        assertEquals(listOf(false, false), enhancedCalls)
        // Must fast-exit in ~85ms instead of stalling for full 3000ms timeout
        assertTrue("Expected fast exit well under 3000ms, slept=${totalSlept}ms", totalSlept < 500L)
        assertEquals(listOf(999 to 888), clicks)
    }

    @Test
    fun numericTextActionStillWaitsForCountdownWhenFastExitDisabled() = runTest {
        var fakeClock = 0L
        var pollIndex = 0
        val clicks = mutableListOf<Pair<Int, Int>>()

        val runtime = object : MacroRuntime {
            override fun isStopped() = false
            override suspend fun waitIfPaused() {}
            override fun nowMs(): Long = fakeClock
            override suspend fun sleep(ms: Long) { fakeClock += ms }
            override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
                clicks += x to y
                return true
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = true
            override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float) = true
            override fun captureFrame(): Frame? = null
            override fun samplePixelArgb(x: Int, y: Int): Int? = null
            override suspend fun recognizeText(region: Region?, enhanced: Boolean, numericHint: Boolean): List<OcrBlock> {
                pollIndex++
                val value = if (pollIndex >= 5) "0" else "3"
                return listOf(OcrBlock(value, 100, 40, 140, 75, confidence = 0.94f))
            }
            override fun loadTemplate(name: String): PreparedTemplate? = null
            override fun log(level: LogLevel, message: String) {}
        }

        val macro = Macro(
            loopCount = 1,
            actions = listOf(
                TextAction(
                    compareMode = TextCompareMode.NUMBER_EQUALS,
                    targetNumber = 0.0,
                    timeoutMs = 3000L,
                    fastExitOnMismatch = false,
                    thenActions = listOf(ClickAction(x = 777, y = 666, delayAfterMs = 0)),
                    elseActions = listOf(ClickAction(x = 1, y = 1, delayAfterMs = 0)),
                    delayAfterMs = 0
                )
            )
        )

        MacroRunner(runtime).run(macro)
        assertEquals(listOf(777 to 666), clicks)
    }
}
