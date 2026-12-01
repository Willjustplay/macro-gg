package com.example

import com.example.automation.LogLevel
import com.example.automation.MacroRunner
import com.example.automation.MacroRuntime
import com.example.data.BranchConditionType
import com.example.data.BranchRouteRule
import com.example.data.BranchRouterAction
import com.example.data.ClickAction
import com.example.data.ColorAction
import com.example.data.DeviceScreenCalibration
import com.example.data.ImageAction
import com.example.data.LongPressAction
import com.example.data.Macro
import com.example.data.MacroBundleCodec
import com.example.data.MacroSecurity
import com.example.data.RecordAction
import com.example.data.RecordedGesture
import com.example.data.RecordedStroke
import com.example.data.Region
import com.example.data.ResolutionScaleMode
import com.example.data.ResolutionScaler
import com.example.data.RunMacroAction
import com.example.data.SwipeAction
import com.example.data.TextAction
import com.example.data.ZoomAction
import com.example.vision.Frame
import com.example.vision.MatchResult
import com.example.vision.OcrBlock
import com.example.vision.PreparedTemplate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.abs

class ResolutionAutoScaleTest {

    @Test
    fun proportionalAutoScaleMapsPhoneToRedfingerAcrossAllActions() = runTest {
        val clicks = mutableListOf<Triple<Int, Int, Long>>()
        val swipes = mutableListOf<List<Int>>()
        val zooms = mutableListOf<Triple<Int, Int, Int>>()
        val recorded = mutableListOf<RecordedGesture>()
        val sampledColors = mutableListOf<Pair<Int, Int>>()
        val ocrRegions = mutableListOf<Region?>()
        val logs = mutableListOf<String>()

        // Authored on a 1080x2400 phone
        val phoneMacro = Macro(
            id = "phone_farm",
            name = "Farm Ponsel",
            sourceWidth = 1080,
            sourceHeight = 2400,
            autoScaleResolution = true,
            scaleMode = ResolutionScaleMode.PROPORTIONAL,
            loopCount = 1,
            loopDelayMs = 0,
            actions = listOf(
                ClickAction(x = 540, y = 1200, durationMs = 50, delayAfterMs = 0),
                LongPressAction(x = 810, y = 1800, durationMs = 500, delayAfterMs = 0),
                SwipeAction(x1 = 270, y1 = 1800, x2 = 810, y2 = 600, durationMs = 300, delayAfterMs = 0),
                ZoomAction(cx = 540, cy = 1200, zoomIn = true, distancePx = 300, durationMs = 400, delayAfterMs = 0),
                RecordAction(
                    gestures = listOf(
                        RecordedGesture(
                            delayBeforeMs = 0,
                            strokes = listOf(RecordedStroke(0, 100, listOf(540, 600, 540, 1800)))
                        )
                    ),
                    delayAfterMs = 0
                ),
                ColorAction(x = 108, y = 240, color = "#FF0000", timeoutMs = 0, clickOnFound = true, delayAfterMs = 0),
                TextAction(query = "READY", region = Region(108, 240, 972, 1200), timeoutMs = 0, clickOnFound = false, delayAfterMs = 0)
            )
        )

        // Executed on Redfinger 720x1280 (sx = 2/3, sy = 8/15)
        val runtime = object : MacroRuntime {
            override val screenWidth: Int = 720
            override val screenHeight: Int = 1280
            override fun isStopped() = false
            override suspend fun waitIfPaused() {}
            override suspend fun sleep(ms: Long) {}
            override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
                clicks += Triple(x, y, durationMs)
                return true
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean {
                swipes += listOf(x1, y1, x2, y2)
                return true
            }
            override suspend fun zoom(cx: Int, cy: Int, zoomIn: Boolean, distancePx: Int, durationMs: Long): Boolean {
                zooms += Triple(cx, cy, distancePx)
                return true
            }
            override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float): Boolean {
                recorded += gesture
                return true
            }
            override fun captureFrame(): Frame? = null
            override fun samplePixelArgb(x: Int, y: Int): Int {
                sampledColors += x to y
                return 0xFFFF0000.toInt()
            }
            override suspend fun recognizeText(region: Region?): List<OcrBlock> {
                ocrRegions += region
                return listOf(OcrBlock("READY", 100, 200, 200, 240))
            }
            override fun loadTemplate(name: String): PreparedTemplate? = null
            override fun log(level: LogLevel, message: String) { logs += message }
        }

        MacroRunner(runtime).run(phoneMacro)

        // Click: (540, 1200) -> (360, 640); LongPress: (810, 1800) -> (540, 960); Color click: (108, 240) -> (72, 128)
        assertEquals(listOf(Triple(360, 640, 50L), Triple(540, 960, 500L), Triple(72, 128, 50L)), clicks)
        // Swipe: (270, 1800) -> (810, 600) becomes (180, 960) -> (540, 320)
        assertEquals(listOf(listOf(180, 960, 540, 320)), swipes)
        // Zoom: center (360, 640), distance 300 * min(2/3, 8/15) = 160
        assertEquals(listOf(Triple(360, 640, 160)), zooms)
        // Recorded stroke: (540,600)->(540,1800) becomes (360,320)->(360,960)
        assertEquals(listOf(360, 320, 360, 960), recorded.single().strokes.single().points)
        // Color sample point: (72, 128)
        assertEquals(listOf(72 to 128), sampledColors)
        // OCR Region: (108, 240, 972, 1200) -> (72, 128, 648, 640)
        assertEquals(Region(72, 128, 648, 640), ocrRegions.single())
        assertTrue(logs.any { it.contains("Auto-Scale") && it.contains("1080×2400 → 720×1280") })
    }

    @Test
    fun centerFitMaps20By9LetterboxedGameAccuratelyTo16By9RedfingerAndRoundTrips() {
        val macro = Macro(
            sourceWidth = 2400,
            sourceHeight = 1080,
            autoScaleResolution = true,
            scaleMode = ResolutionScaleMode.CENTER_FIT
        )
        val t = ResolutionScaler.forMacro(macro, 1280, 720)
        assertTrue(t.isScaling)

        // Left edge of centered 16:9 viewport on 2400x1080 is x=240; center=1200; right=2160
        assertEquals(0 to 360, t.scalePoint(240, 540))
        assertEquals(640 to 360, t.scalePoint(1200, 540))
        assertEquals(1279 to 360, t.scalePoint(2160, 540)) // clamped inside [0, 1279]

        // Mid-canvas point round-trips cleanly via unscalePoint
        val scaled = t.scalePoint(1500, 810)
        assertEquals(840 to 540, scaled)
        val back = t.unscalePoint(scaled.first, scaled.second)
        assertTrue("Expected ~1500, got ${back.first}", abs(back.first - 1500) <= 1)
        assertTrue("Expected ~810, got ${back.second}", abs(back.second - 810) <= 1)

        // Region round-trip
        val reg = Region(600, 270, 1800, 810)
        val scaledReg = t.scaleRegion(reg)
        assertEquals(Region(240, 180, 1040, 540), scaledReg)
        val backReg = t.unscaleRegion(scaledReg)
        assertEquals(reg, backReg)
    }

    @Test
    fun orientationAlignmentProtectsLandscapeGameAuthoredFromPortraitApp() {
        // Saved with portrait dims 1080x2400, executed in landscape game
        val macro = Macro(sourceWidth = 1080, sourceHeight = 2400, autoScaleResolution = true)

        // On the same phone in Landscape (2400x1080): aligned source becomes 2400x1080 -> 1:1 identity!
        val samePhoneLandscape = ResolutionScaler.forMacro(macro, 2400, 1080)
        assertFalse(samePhoneLandscape.isScaling)
        assertEquals(2100 to 900, samePhoneLandscape.scalePoint(2100, 900))

        // On Redfinger Landscape (1280x720): aligned source 2400x1080 -> 1280x720
        val redfingerLandscape = ResolutionScaler.forMacro(macro, 1280, 720)
        assertTrue(redfingerLandscape.isScaling)
        assertEquals(2400, redfingerLandscape.srcW)
        assertEquals(1080, redfingerLandscape.srcH)
        assertEquals(640 to 360, redfingerLandscape.scalePoint(1200, 540))
    }

    @Test
    fun inferSourceSizeDetectsPortraitVsLandscapeForLegacyMacros() {
        val legacyLandscape = Macro(
            sourceWidth = 0,
            sourceHeight = 0,
            actions = listOf(ClickAction(x = 2050, y = 800))
        )
        assertEquals(2400 to 1080, ResolutionScaler.inferSourceSizeForDevice(legacyLandscape, 1080, 2400))

        val legacyPortrait = Macro(
            sourceWidth = 0,
            sourceHeight = 0,
            actions = listOf(SwipeAction(x1 = 500, y1 = 1900, x2 = 500, y2 = 600))
        )
        assertEquals(1080 to 2400, ResolutionScaler.inferSourceSizeForDevice(legacyPortrait, 1080, 2400))
    }

    @Test
    fun imageActionAutoScalesTemplateAndOffsetsAcrossResolutions() = runTest {
        // Build a distinctive textured 48x48 button pattern (as cropped on a 1080x1920 phone)
        fun makeButtonFrame(size: Int): Frame {
            val px = IntArray(size * size)
            for (y in 0 until size) {
                for (x in 0 until size) {
                    val nx = x.toFloat() / size
                    val ny = y.toFloat() / size
                    val luma = when {
                        nx < 0.15f || nx > 0.85f || ny < 0.15f || ny > 0.85f -> 30
                        (nx - 0.5f) * (nx - 0.5f) + (ny - 0.5f) * (ny - 0.5f) < 0.06f -> 240
                        nx > ny -> 190
                        else -> 95
                    }
                    px[y * size + x] = (0xFF shl 24) or (luma shl 16) or (luma shl 8) or luma
                }
            }
            return Frame(size, size, px)
        }

        val phoneTemplate = PreparedTemplate("btn_ok.png", makeButtonFrame(48))

        // Render the same button scaled down to 32x32 (factor 2/3) inside a 720x1280 Redfinger screen at (400, 700)
        val rfW = 720
        val rfH = 1280
        val rfPixels = IntArray(rfW * rfH) { 0xFF181C24.toInt() }
        val scaledBtn = makeButtonFrame(32)
        val placeX = 400
        val placeY = 700
        for (y in 0 until scaledBtn.height) {
            for (x in 0 until scaledBtn.width) {
                rfPixels[(placeY + y) * rfW + (placeX + x)] = scaledBtn.pixels[y * scaledBtn.width + x]
            }
        }
        val rfFrame = Frame(rfW, rfH, rfPixels)

        val clicks = mutableListOf<Pair<Int, Int>>()
        val macro = Macro(
            name = "Image AutoScale",
            sourceWidth = 1080,
            sourceHeight = 1920,
            autoScaleResolution = true,
            loopCount = 1,
            loopDelayMs = 0,
            actions = listOf(
                ImageAction(
                    imageName = "btn_ok.png",
                    threshold = 0.85f,
                    timeoutMs = 0,
                    region = Region(540, 960, 780, 1200), // scales to (360, 640, 520, 800) which contains (400..432, 700..732)
                    clickOnFound = true,
                    offsetX = 30, // scales to +20 on 720x1280
                    offsetY = -15, // scales to -10 on 720x1280
                    delayAfterMs = 0
                )
            )
        )

        val runtime = object : MacroRuntime {
            override val screenWidth: Int = rfW
            override val screenHeight: Int = rfH
            override fun isStopped() = false
            override suspend fun waitIfPaused() {}
            override suspend fun sleep(ms: Long) {}
            override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
                clicks += x to y
                return true
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = true
            override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float) = true
            override fun captureFrame(): Frame = rfFrame
            override fun samplePixelArgb(x: Int, y: Int): Int? = null
            override fun loadTemplate(name: String): PreparedTemplate? = if (name == "btn_ok.png") phoneTemplate else null
            override fun log(level: LogLevel, message: String) {}
        }

        MacroRunner(runtime).run(macro)

        assertEquals("Scaled template must match on Redfinger screen", 1, clicks.size)
        val expectedX = placeX + scaledBtn.width / 2 + 20 // 416 + 20 = 436
        val expectedY = placeY + scaledBtn.height / 2 - 10 // 716 - 10 = 706
        assertTrue("Expected click X near $expectedX, got ${clicks[0].first}", abs(clicks[0].first - expectedX) <= 2)
        assertTrue("Expected click Y near $expectedY, got ${clicks[0].second}", abs(clicks[0].second - expectedY) <= 2)
    }

    @Test
    fun linkedSubMacroUsesItsOwnSourceResolutionAndAutoScaleOffDisablesScaling() = runTest {
        val clicks = mutableListOf<Pair<Int, Int>>()

        // Sub-macro authored on 1080x1920
        val subMacro = Macro(
            id = "sub_1080_1920",
            name = "Sub 16:9",
            sourceWidth = 1080,
            sourceHeight = 1920,
            autoScaleResolution = true,
            loopCount = 1,
            loopDelayMs = 0,
            actions = listOf(ClickAction(x = 540, y = 960, delayAfterMs = 0))
        )

        // Master macro authored on 1080x2400
        val masterMacro = Macro(
            id = "master_20_9",
            name = "Master 20:9",
            sourceWidth = 1080,
            sourceHeight = 2400,
            autoScaleResolution = true,
            loopCount = 1,
            loopDelayMs = 0,
            actions = listOf(
                ClickAction(x = 540, y = 1200, delayAfterMs = 0),
                RunMacroAction(targetMacroId = subMacro.id, targetMacroName = subMacro.name, returnAfter = true, delayAfterMs = 0)
            )
        )

        val runtime = object : MacroRuntime {
            override val screenWidth: Int = 720
            override val screenHeight: Int = 1280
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
            override fun loadTemplate(name: String): PreparedTemplate? = null
            override fun loadMacro(id: String): Macro? = if (id == subMacro.id) subMacro else null
            override fun log(level: LogLevel, message: String) {}
        }

        MacroRunner(runtime).run(masterMacro)
        // Both centers map accurately to (360, 640) on 720x1280 even though source heights differed (2400 vs 1920)
        assertEquals(listOf(360 to 640, 360 to 640), clicks)

        // When autoScaleResolution = false, raw coordinates pass through untouched
        clicks.clear()
        val disabledMacro = masterMacro.copy(autoScaleResolution = false, actions = listOf(ClickAction(x = 540, y = 1200, delayAfterMs = 0)))
        MacroRunner(runtime).run(disabledMacro)
        assertEquals(listOf(540 to 1200), clicks)
    }

    @Test
    fun zipExportImportPreservesSourceResolutionWithoutBreakingSecuritySeal() {
        val sealed = MacroSecurity.applySecurity(
            macro = Macro(
                id = "locked_scaled",
                name = "Locked AutoScale",
                sourceWidth = 1080,
                sourceHeight = 2400,
                autoScaleResolution = true,
                scaleMode = ResolutionScaleMode.CENTER_FIT,
                actions = listOf(ClickAction(x = 540, y = 1200))
            ),
            isLocked = true,
            isPassive = true,
            expiresAtEpochMs = 1_800_000_000_000L,
            expiryLabel = "7 Hari",
            newPassword = "secret"
        )

        val out = ByteArrayOutputStream()
        MacroBundleCodec.writeMacroZip(
            root = sealed,
            lookupMacro = { null },
            loadImage = { null },
            output = out
        )
        val decoded = MacroBundleCodec.readBundle(ByteArrayInputStream(out.toByteArray())).macros.first()
        assertEquals(1080, decoded.sourceWidth)
        assertEquals(2400, decoded.sourceHeight)
        assertTrue(decoded.autoScaleResolution)
        assertEquals(ResolutionScaleMode.CENTER_FIT, decoded.scaleMode)
        assertFalse(MacroSecurity.isTampered(decoded))
        assertTrue(MacroSecurity.verifyPassword(decoded, "secret"))
    }

    @Test
    fun legacyMacroWithUnknownSourceResolutionDiscoversTemplateScaleAutomatically() = runTest {
        fun makeIcon(w: Int, h: Int): Frame {
            val px = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val nx = x.toFloat() / w
                    val ny = y.toFloat() / h
                    val luma = when {
                        nx < 0.1f || nx > 0.9f || ny < 0.1f || ny > 0.9f -> 25
                        (nx - 0.5f) * (nx - 0.5f) + (ny - 0.5f) * (ny - 0.5f) < 0.08f -> 240
                        nx > ny -> 185
                        else -> 90
                    }
                    px[y * w + x] = (0xFF shl 24) or (luma shl 16) or (luma shl 8) or luma
                }
            }
            return Frame(w, h, px)
        }

        // Template cropped at 96x72, screen displays it at 0.75x (72x54) on a legacy macro with sourceWidth=0!
        val tpl = PreparedTemplate("legacy_btn.png", makeIcon(96, 72))
        val screenW = 640
        val screenH = 480
        val pixels = IntArray(screenW * screenH) { 0xFF1A202C.toInt() }
        val scaledBtn = makeIcon(72, 54)
        for (y in 0 until scaledBtn.height) {
            for (x in 0 until scaledBtn.width) {
                pixels[(180 + y) * screenW + (260 + x)] = scaledBtn.pixels[y * scaledBtn.width + x]
            }
        }
        val frame = Frame(screenW, screenH, pixels)

        val clicks = mutableListOf<Pair<Int, Int>>()
        val logs = mutableListOf<String>()
        val legacyMacro = Macro(
            name = "Legacy Imported Macro",
            sourceWidth = 0,
            sourceHeight = 0,
            autoScaleResolution = true,
            loopCount = 1,
            loopDelayMs = 0,
            actions = listOf(
                ImageAction(
                    imageName = "legacy_btn.png",
                    threshold = 0.80f,
                    timeoutMs = 0,
                    clickOnFound = true,
                    delayAfterMs = 0
                )
            )
        )

        val runtime = object : MacroRuntime {
            override val screenWidth: Int = screenW
            override val screenHeight: Int = screenH
            override fun isStopped() = false
            override suspend fun waitIfPaused() {}
            override suspend fun sleep(ms: Long) {}
            override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
                clicks += x to y
                return true
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = true
            override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float) = true
            override fun captureFrame(): Frame = frame
            override fun samplePixelArgb(x: Int, y: Int): Int? = null
            override fun loadTemplate(name: String): PreparedTemplate? = if (name == "legacy_btn.png") tpl else null
            override fun log(level: LogLevel, message: String) { logs += message }
        }

        MacroRunner(runtime).run(legacyMacro)
        assertEquals("Legacy macro must detect scaled template automatically", 1, clicks.size)
        assertTrue("Expected X near 296, got ${clicks[0].first}", abs(clicks[0].first - 296) <= 3)
        assertTrue("Expected Y near 207, got ${clicks[0].second}", abs(clicks[0].second - 207) <= 3)
        assertTrue("Expected scale info in log: $logs", logs.any { it.contains("skala ") })
    }

    @Test
    fun adaptiveAndFitInsideMapAcrossAllDeviceFormFactorsAndRoundTrip() {
        val targetDevices = listOf(
            "16:9 HD" to (720 to 1280),
            "16:9 540p" to (540 to 960),
            "HP QHD+ 20:9" to (1440 to 3200),
            "HP 21:9" to (1080 to 2520),
            "Tablet 16:10" to (1600 to 2560),
            "Tablet 4:3" to (1536 to 2048),
            "Foldable" to (1812 to 2176),
            "Tablet Landscape" to (2560 to 1600)
        )
        val samplePoints = listOf(
            54 to 120,     // Top-left edge HUD
            1026 to 120,   // Top-right edge HUD
            540 to 1200,   // Exact center
            54 to 2280,    // Bottom-left edge HUD
            1026 to 2280,  // Bottom-right edge HUD
            350 to 800     // Interior mid-point
        )

        for ((label, dims) in targetDevices) {
            val (dw, dh) = dims
            for (mode in listOf(ResolutionScaleMode.ADAPTIVE, ResolutionScaleMode.FIT_INSIDE)) {
                val macro = Macro(
                    sourceWidth = 1080,
                    sourceHeight = 2400,
                    autoScaleResolution = true,
                    scaleMode = mode
                )
                val t = ResolutionScaler.forMacro(macro, dw, dh)
                assertTrue("$label $mode should scale", t.isScaling)

                // Exact center always maps to exact target center
                val (cx, cy) = t.scalePoint(t.srcW / 2, t.srcH / 2)
                assertTrue("$label $mode center X", abs(cx - dw / 2) <= 1)
                assertTrue("$label $mode center Y", abs(cy - dh / 2) <= 1)

                // Every point stays in bounds and round-trips accurately via unscalePoint
                for ((px, py) in samplePoints) {
                    val ax = if (t.srcW > t.srcH) py else px
                    val ay = if (t.srcW > t.srcH) px else py
                    val (nx, ny) = t.scalePoint(ax, ay)
                    assertTrue("$label $mode X in bounds: $nx", nx in 0 until dw)
                    assertTrue("$label $mode Y in bounds: $ny", ny in 0 until dh)
                    val (bx, by) = t.unscalePoint(nx, ny)
                    assertTrue("$label $mode round-trip X ($ax -> $nx -> $bx)", abs(bx - ax) <= 3)
                    assertTrue("$label $mode round-trip Y ($ay -> $ny -> $by)", abs(by - ay) <= 3)
                }

                // Region round-trip stays valid
                val reg = Region(t.srcW / 10, t.srcH / 10, t.srcW * 9 / 10, t.srcH * 9 / 10)
                val scaledReg = t.scaleRegion(reg)
                assertTrue("$label $mode scaled region valid", scaledReg.width > 0 && scaledReg.height > 0)
                val backReg = t.unscaleRegion(scaledReg)
                assertTrue("$label $mode region left round-trip", abs(backReg.left - reg.left) <= 4)
                assertTrue("$label $mode region right round-trip", abs(backReg.right - reg.right) <= 4)
            }
        }
    }

    @Test
    fun lockedMacroAllowsAutoScaleUpdateWithoutBreakingSecuritySeal() {
        val locked = MacroSecurity.applySecurity(
            macro = Macro(
                id = "locked_1",
                name = "Macro Terkunci",
                sourceWidth = 1080,
                sourceHeight = 2400,
                autoScaleResolution = true,
                scaleMode = ResolutionScaleMode.PROPORTIONAL,
                actions = listOf(ClickAction(x = 540, y = 1200))
            ),
            isLocked = true,
            isPassive = false,
            expiresAtEpochMs = 1_900_000_000_000L,
            expiryLabel = "30 Hari",
            newPassword = "pw123"
        )

        // Update Auto-Scale without unlocking or passing password
        val updated = MacroSecurity.updateAutoScale(
            macro = locked,
            autoScaleResolution = true,
            sourceWidth = 1536,
            sourceHeight = 2048,
            scaleMode = ResolutionScaleMode.ADAPTIVE
        )
        assertTrue(updated.isLocked)
        assertEquals(1536, updated.sourceWidth)
        assertEquals(2048, updated.sourceHeight)
        assertEquals(ResolutionScaleMode.ADAPTIVE, updated.scaleMode)
        assertFalse("Security seal must remain valid after Auto-Scale edit", MacroSecurity.isTampered(updated))
        assertTrue("Password must still verify", MacroSecurity.verifyPassword(updated, "pw123"))

        // Tampered macro refuses updateAutoScale
        val tampered = locked.copy(isLocked = false)
        assertTrue(MacroSecurity.isTampered(tampered))
        val refused = MacroSecurity.updateAutoScale(tampered, false, 720, 1280, ResolutionScaleMode.FIT_INSIDE)
        assertEquals(tampered.sourceWidth, refused.sourceWidth)
    }

    @Test
    fun deviceCalibration_appliesOffsetFineScaleInsetsAndInvertsCleanly() {
        val macro = Macro(
            sourceWidth = 1080,
            sourceHeight = 2400,
            autoScaleResolution = true,
            scaleMode = ResolutionScaleMode.PROPORTIONAL
        )
        val cal = DeviceScreenCalibration(
            enabled = true,
            offsetX = 18,
            offsetY = -24,
            scaleX = 1.05f,
            scaleY = 0.96f,
            insetLeft = 60,
            insetTop = 90,
            insetRight = 40,
            insetBottom = 80
        )

        // Test exact round-trip across ALL 4 scale modes
        for (mode in ResolutionScaleMode.entries) {
            val t = ResolutionScaler.forMacro(macro.copy(scaleMode = mode), 1200, 2600, cal)
            assertTrue("$mode should be scaling with calibration", t.isScaling)
            assertTrue("$mode should report hasCalibration", t.hasCalibration)
            assertEquals(60, t.vpLeft)
            assertEquals(90, t.vpTop)
            assertEquals(1160, t.vpRight)
            assertEquals(2520, t.vpBottom)

            val samplePoints = listOf(220 to 500, 540 to 1200, 860 to 1900)
            for ((sx, sy) in samplePoints) {
                val (dx, dy) = t.scalePoint(sx, sy)
                val (bx, by) = t.unscalePoint(dx, dy)
                assertTrue("$mode point X round-trip ($sx -> $dx -> $bx)", abs(bx - sx) <= 2)
                assertTrue("$mode point Y round-trip ($sy -> $dy -> $by)", abs(by - sy) <= 2)
            }

            val reg = Region(200, 400, 880, 1800)
            val scaledReg = t.scaleRegion(reg)
            val backReg = t.unscaleRegion(scaledReg)
            assertTrue("$mode region left round-trip", abs(backReg.left - reg.left) <= 2)
            assertTrue("$mode region top round-trip", abs(backReg.top - reg.top) <= 2)
            assertTrue("$mode region right round-trip", abs(backReg.right - reg.right) <= 2)
            assertTrue("$mode region bottom round-trip", abs(backReg.bottom - reg.bottom) <= 2)

            val gesture = RecordedGesture(
                delayBeforeMs = 0,
                strokes = listOf(RecordedStroke(0, 150, listOf(300, 600, 700, 1600)))
            )
            val scaledG = t.scaleRecordedGesture(gesture)
            val backG = t.unscaleRecordedGesture(scaledG)
            val pts = backG.strokes.single().points
            assertTrue("$mode gesture x1 round-trip", abs(pts[0] - 300) <= 2)
            assertTrue("$mode gesture y1 round-trip", abs(pts[1] - 600) <= 2)
            assertTrue("$mode gesture x2 round-trip", abs(pts[2] - 700) <= 2)
            assertTrue("$mode gesture y2 round-trip", abs(pts[3] - 1600) <= 2)
        }
    }

    @Test
    fun deviceCalibration_appliesEvenWhenSourceMatchesDestinationOrAutoScaleOff() {
        // Case 1: Same resolution with offset calibration
        val sameResMacro = Macro(sourceWidth = 1080, sourceHeight = 2400, autoScaleResolution = true)
        val offsetCal = DeviceScreenCalibration(enabled = true, offsetX = 15, offsetY = -20)
        val tSame = ResolutionScaler.forMacro(sameResMacro, 1080, 2400, offsetCal)
        assertTrue(tSame.isScaling)
        assertEquals(555 to 1180, tSame.scalePoint(540, 1200))
        assertEquals(540 to 1200, tSame.unscalePoint(555, 1180))

        // Case 2: autoScaleResolution = false with symmetric black-bar insets preserves screen center cleanly
        val disabledMacro = Macro(sourceWidth = 1080, sourceHeight = 2400, autoScaleResolution = false)
        val barCal = DeviceScreenCalibration(
            enabled = true,
            insetLeft = 80,
            insetRight = 80,
            insetTop = 100,
            insetBottom = 100
        )
        val tBars = ResolutionScaler.forMacro(disabledMacro, 1080, 2400, barCal)
        assertTrue(tBars.isScaling)
        // Center of 1080x2400 stays at exact center (540, 1200) under symmetric margins!
        assertEquals(540 to 1200, tBars.scalePoint(540, 1200))
        // Edges map cleanly to viewport bounds [80..1000] x [100..2300]
        assertEquals(80 to 100, tBars.scalePoint(0, 0))
        assertEquals(1000 to 2300, tBars.scalePoint(1080, 2400))
        // Arbitrary interior point round-trips cleanly
        val (px, py) = tBars.scalePoint(270, 600)
        val (rx, ry) = tBars.unscalePoint(px, py)
        assertTrue("Expected ~270, got $rx", abs(rx - 270) <= 2)
        assertTrue("Expected ~600, got $ry", abs(ry - 600) <= 2)

        // Case 3: calibration disabled -> completely neutral (1:1)
        val offCal = barCal.copy(enabled = false)
        val tOff = ResolutionScaler.forMacro(disabledMacro, 1080, 2400, offCal)
        assertFalse(tOff.isScaling)
        assertEquals(270 to 600, tOff.scalePoint(270, 600))
    }

    @Test
    fun deviceCalibration_scaleModeOverrideOverridesMacroScaleMode() {
        val macro = Macro(
            sourceWidth = 2400,
            sourceHeight = 1080,
            autoScaleResolution = true,
            scaleMode = ResolutionScaleMode.PROPORTIONAL
        )
        val cal = DeviceScreenCalibration(
            enabled = true,
            scaleModeOverride = ResolutionScaleMode.CENTER_FIT
        )
        val tOverride = ResolutionScaler.forMacro(macro, 1280, 720, cal)
        val tDirectCenterFit = ResolutionScaler.forMacro(
            macro.copy(scaleMode = ResolutionScaleMode.CENTER_FIT),
            1280,
            720
        )
        assertEquals(ResolutionScaleMode.CENTER_FIT, tOverride.effectiveMode)
        // Left edge of 16:9 viewport in 2400x1080 is x=240 -> maps to x=0 in CENTER_FIT (whereas PROPORTIONAL gives 128)
        assertEquals(tDirectCenterFit.scalePoint(240, 540), tOverride.scalePoint(240, 540))
        assertEquals(0 to 360, tOverride.scalePoint(240, 540))
    }

    @Test
    fun deviceCalibration_scaledToFrameMapsOffsetsAndInsetsProportionally() {
        val raw = DeviceScreenCalibration(
            enabled = true,
            offsetX = 100,
            offsetY = -50,
            scaleX = 1.1f,
            scaleY = 0.9f,
            insetLeft = 80,
            insetTop = 100,
            insetRight = 40,
            insetBottom = 60
        )
        // Downscaled capture frame (half resolution: 540x1200 vs live 1080x2400)
        val scaled = raw.scaledToFrame(1080, 2400, 540, 1200)
        assertEquals(50, scaled.offsetX)
        assertEquals(-25, scaled.offsetY)
        assertEquals(40, scaled.insetLeft)
        assertEquals(50, scaled.insetTop)
        assertEquals(20, scaled.insetRight)
        assertEquals(30, scaled.insetBottom)
        assertEquals(1.1f, scaled.scaleX, 0.0001f)
        assertEquals(0.9f, scaled.scaleY, 0.0001f)

        // Sanitized clamps out-of-range values
        val clamped = DeviceScreenCalibration(
            enabled = true,
            offsetX = 999,
            offsetY = -999,
            scaleX = 2.5f,
            scaleY = 0.1f,
            insetLeft = 900,
            insetTop = -20
        ).sanitized()
        assertEquals(400, clamped.offsetX)
        assertEquals(-400, clamped.offsetY)
        assertEquals(1.30f, clamped.scaleX, 0.0001f)
        assertEquals(0.75f, clamped.scaleY, 0.0001f)
        assertEquals(500, clamped.insetLeft)
        assertEquals(0, clamped.insetTop)
    }

    @Test
    fun macroRunner_appliesRuntimeScreenCalibrationToClicksSwipesColorsAndRegions() = runTest {
        val clicks = mutableListOf<Pair<Int, Int>>()
        val swipes = mutableListOf<List<Int>>()
        val sampledColors = mutableListOf<Pair<Int, Int>>()
        val ocrRegions = mutableListOf<Region?>()
        val logs = mutableListOf<String>()

        val macro = Macro(
            id = "cal_test",
            name = "Calibrated Run",
            sourceWidth = 1080,
            sourceHeight = 2400,
            autoScaleResolution = true,
            scaleMode = ResolutionScaleMode.PROPORTIONAL,
            loopCount = 1,
            loopDelayMs = 0,
            actions = listOf(
                ClickAction(x = 540, y = 1200, durationMs = 50, delayAfterMs = 0),
                SwipeAction(x1 = 270, y1 = 1800, x2 = 810, y2 = 600, durationMs = 200, delayAfterMs = 0),
                ColorAction(x = 540, y = 600, color = "#00FF00", timeoutMs = 0, clickOnFound = true, delayAfterMs = 0),
                TextAction(query = "OK", region = Region(100, 200, 980, 1200), timeoutMs = 0, clickOnFound = false, delayAfterMs = 0)
            )
        )

        val cal = DeviceScreenCalibration(
            enabled = true,
            offsetX = 20,
            offsetY = -30
        )

        val runtime = object : MacroRuntime {
            override val screenWidth: Int = 1080
            override val screenHeight: Int = 2400
            override fun screenCalibration(): DeviceScreenCalibration = cal
            override fun isStopped() = false
            override suspend fun waitIfPaused() {}
            override suspend fun sleep(ms: Long) {}
            override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
                clicks += x to y
                return true
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean {
                swipes += listOf(x1, y1, x2, y2)
                return true
            }
            override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float) = true
            override fun captureFrame(): Frame? = null
            override fun samplePixelArgb(x: Int, y: Int): Int {
                sampledColors += x to y
                return 0xFF00FF00.toInt()
            }
            override suspend fun recognizeText(region: Region?): List<OcrBlock> {
                ocrRegions += region
                return listOf(OcrBlock("OK", 200, 300, 300, 350))
            }
            override fun loadTemplate(name: String): PreparedTemplate? = null
            override fun log(level: LogLevel, message: String) { logs += message }
        }

        MacroRunner(runtime).run(macro)

        // Click (540, 1200) + (+20, -30) -> (560, 1170); Color click (540, 600) -> (560, 570)
        assertEquals(listOf(560 to 1170, 560 to 570), clicks)
        assertEquals(listOf(listOf(290, 1770, 830, 570)), swipes)
        assertEquals(listOf(560 to 570), sampledColors)
        assertEquals(Region(120, 170, 1000, 1170), ocrRegions.single())
        assertTrue(logs.any { it.contains("Offset (+20, -30)px") })
    }

    @Test
    fun imageActionMapsCaptureFrameMatchToLiveScreenCoordinates() = runTest {
        // Capture frame is 720x1280 while live display is 1080x1920 (1.5x ratio)
        val frameW = 720
        val frameH = 1280
        val liveW = 1080
        val liveH = 1920

        fun makePattern(w: Int, h: Int): Frame {
            val px = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val luma = if ((x / 6 + y / 6) % 2 == 0) 235 else 45
                    px[y * w + x] = (0xFF shl 24) or (luma shl 16) or (luma shl 8) or luma
                }
            }
            return Frame(w, h, px)
        }

        val tplFrame = makePattern(48, 48)
        val tpl = PreparedTemplate("rf_btn.png", tplFrame)
        val pixels = IntArray(frameW * frameH) { 0xFF101820.toInt() }
        val placeX = 200
        val placeY = 400
        for (y in 0 until tplFrame.height) {
            for (x in 0 until tplFrame.width) {
                pixels[(placeY + y) * frameW + (placeX + x)] = tplFrame.pixels[y * tplFrame.width + x]
            }
        }
        val captureFrame = Frame(frameW, frameH, pixels)

        val clicks = mutableListOf<Pair<Int, Int>>()
        val highlights = mutableListOf<MatchResult>()

        val macro = Macro(
            id = "rf_frame_mismatch",
            name = "Redfinger Frame Sync",
            sourceWidth = 720,
            sourceHeight = 1280,
            autoScaleResolution = true,
            loopCount = 1,
            loopDelayMs = 0,
            actions = listOf(
                ImageAction(
                    imageName = "rf_btn.png",
                    threshold = 0.85f,
                    timeoutMs = 0,
                    clickOnFound = true,
                    offsetX = 10, // scaled to +15 on 1080x1920
                    offsetY = -20, // scaled to -30 on 1080x1920
                    delayAfterMs = 0
                )
            )
        )

        val runtime = object : MacroRuntime {
            override val screenWidth: Int = liveW
            override val screenHeight: Int = liveH
            override fun isStopped() = false
            override suspend fun waitIfPaused() {}
            override suspend fun sleep(ms: Long) {}
            override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
                clicks += x to y
                return true
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = true
            override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float) = true
            override fun captureFrame(): Frame = captureFrame
            override fun samplePixelArgb(x: Int, y: Int): Int? = null
            override fun loadTemplate(name: String): PreparedTemplate? = if (name == "rf_btn.png") tpl else null
            override fun onMatchFound(match: MatchResult, label: String) { highlights += match }
            override fun log(level: LogLevel, message: String) {}
        }

        MacroRunner(runtime).run(macro)

        assertEquals(1, clicks.size)
        // Frame center = (224, 424) -> Live center = (336, 636) -> + scaled offset (+15, -30) = (351, 606)
        assertTrue("Expected live X near 351, got ${clicks[0].first}", abs(clicks[0].first - 351) <= 2)
        assertTrue("Expected live Y near 606, got ${clicks[0].second}", abs(clicks[0].second - 606) <= 2)
        assertEquals(1, highlights.size)
        assertTrue("Match highlight should map to live X~300, got ${highlights[0].x}", abs(highlights[0].x - 300) <= 2)
        assertTrue("Match highlight should map to live Y~600, got ${highlights[0].y}", abs(highlights[0].y - 600) <= 2)
    }

    @Test
    fun branchRouterTextRuleScalesRegionToLiveScreenNotCaptureFrame() = runTest {
        val capturedRegions = mutableListOf<Region?>()
        val clicks = mutableListOf<Pair<Int, Int>>()

        val macro = Macro(
            id = "rf_router_text",
            name = "Router OCR Live Region",
            sourceWidth = 720,
            sourceHeight = 1280,
            autoScaleResolution = true,
            scaleMode = ResolutionScaleMode.PROPORTIONAL,
            loopCount = 1,
            loopDelayMs = 0,
            branches = listOf(com.example.data.MacroBranch(id = "done", name = "Done")),
            actions = listOf(
                BranchRouterAction(
                    timeoutMs = 0,
                    rules = listOf(
                        BranchRouteRule(
                            label = "Cari OK",
                            conditionType = BranchConditionType.TEXT,
                            textQuery = "OK",
                            region = Region(100, 200, 300, 400),
                            clickOnFound = true,
                            targetBranchId = "done"
                        )
                    ),
                    delayAfterMs = 0
                )
            )
        )

        val smallFrame = Frame(720, 1280, IntArray(720 * 1280))
        val runtime = object : MacroRuntime {
            override val screenWidth: Int = 1080
            override val screenHeight: Int = 1920
            override fun isStopped() = false
            override suspend fun waitIfPaused() {}
            override suspend fun sleep(ms: Long) {}
            override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean {
                clicks += x to y
                return true
            }
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = true
            override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float) = true
            override fun captureFrame(): Frame = smallFrame
            override fun samplePixelArgb(x: Int, y: Int): Int? = null
            override suspend fun recognizeText(region: Region?): List<OcrBlock> {
                capturedRegions += region
                return listOf(OcrBlock("OK", 200, 350, 260, 410))
            }
            override fun loadTemplate(name: String): PreparedTemplate? = null
            override fun log(level: LogLevel, message: String) {}
        }

        MacroRunner(runtime).run(macro)

        // Region (100,200,300,400) from 720x1280 must scale to live 1080x1920 -> (150,300,450,600)
        assertEquals(Region(150, 300, 450, 600), capturedRegions.single())
        assertEquals(listOf(230 to 380), clicks)
    }

    @Test
    fun redfingerCrossInstanceScalingAndMissingAutoScaleWarnings() = runTest {
        // 1. Redfinger VIP (720x1280) -> Redfinger KVIP (1080x1920) exact 1.5x mapping
        val vipMacro = Macro(
            id = "rf_vip_to_kvip",
            name = "Redfinger Farm",
            sourceWidth = 720,
            sourceHeight = 1280,
            autoScaleResolution = true,
            scaleMode = ResolutionScaleMode.ADAPTIVE,
            loopCount = 1,
            loopDelayMs = 0,
            actions = listOf(ClickAction(x = 360, y = 1000, delayAfterMs = 0))
        )
        val tKv = ResolutionScaler.forMacro(vipMacro, 1080, 1920)
        assertEquals(540 to 1500, tKv.scalePoint(360, 1000))

        // 2. Redfinger A (720x1280 full-screen) -> Redfinger B (720x1280 with 96px software nav bar via Calibration)
        val navBarCal = DeviceScreenCalibration(enabled = true, insetBottom = 96)
        val tNav = ResolutionScaler.forMacro(vipMacro, 720, 1280, navBarCal)
        val (nx, ny) = tNav.scalePoint(360, 1280)
        assertEquals(360, nx)
        assertTrue("Bottom button must move above 96px nav bar (<= 1184), got $ny", ny <= 1184)

        // 3. Running with autoScaleResolution=false on a smaller Redfinger emits clear diagnostics
        val warnLogs = mutableListOf<String>()
        val unscaledBigMacro = Macro(
            id = "rf_unscaled",
            name = "Unscaled Macro",
            sourceWidth = 1080,
            sourceHeight = 1920,
            autoScaleResolution = false,
            loopCount = 1,
            loopDelayMs = 0,
            actions = listOf(ClickAction(x = 980, y = 1800, delayAfterMs = 0))
        )
        val runtime = object : MacroRuntime {
            override val screenWidth: Int = 720
            override val screenHeight: Int = 1280
            override fun isStopped() = false
            override suspend fun waitIfPaused() {}
            override suspend fun sleep(ms: Long) {}
            override suspend fun click(x: Int, y: Int, durationMs: Long) = true
            override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = true
            override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float) = true
            override fun captureFrame(): Frame? = null
            override fun samplePixelArgb(x: Int, y: Int): Int? = null
            override fun loadTemplate(name: String): PreparedTemplate? = null
            override fun log(level: LogLevel, message: String) {
                if (level == LogLevel.WARN) warnLogs += message
            }
        }
        MacroRunner(runtime).run(unscaledBigMacro)
        assertTrue("Must warn when Auto-Scale is OFF on mismatched screen size", warnLogs.any { it.contains("Auto-Scale OFF") })
        assertTrue("Must warn when click exceeds live screen bounds", warnLogs.any { it.contains("di luar layar 720×1280") })
    }
}
