package com.example

import com.example.vision.ColorUtil
import com.example.vision.Frame
import com.example.vision.PreparedTemplate
import com.example.vision.TemplateMatchMode
import com.example.vision.TemplateMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TemplateMatcherTest {

    private fun makePatternFrame(w: Int, h: Int, seed: Int = 1): Frame {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val r = ((x * (7 + seed) + y * (3 + seed * 2)) and 0xFF)
                val g = (((x + seed * 17) * 5 xor (y + seed * 9) * 11) and 0xFF)
                val b = ((x * 13 + y * (17 + seed * 3) + seed * 29) and 0xFF)
                px[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Frame(w, h, px)
    }

    private fun stamp(bg: Frame, sprite: Frame, dstX: Int, dstY: Int, brightnessShift: Int = 0) {
        for (y in 0 until sprite.height) {
            for (x in 0 until sprite.width) {
                val p = sprite.pixels[y * sprite.width + x]
                val r = (((p shr 16) and 0xFF) + brightnessShift).coerceIn(0, 255)
                val g = (((p shr 8) and 0xFF) + brightnessShift).coerceIn(0, 255)
                val b = ((p and 0xFF) + brightnessShift).coerceIn(0, 255)
                bg.pixels[(dstY + y) * bg.width + (dstX + x)] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        bg.invalidateCache()
    }

    @Test
    fun find_locatesExactAndSlightlyBrightnessShiftedTemplate() {
        val screen = Frame(320, 480, IntArray(320 * 480) { 0xFF1A2230.toInt() })
        val icon = makePatternFrame(48, 36)
        stamp(screen, icon, dstX = 137, dstY = 249, brightnessShift = 10)

        val tpl = PreparedTemplate("icon.png", icon)
        val match = TemplateMatcher.find(screen, tpl, threshold = 0.90)

        assertNotNull(match)
        assertTrue("x=${match!!.x}", abs(match.x - 137) <= 1)
        assertTrue("y=${match.y}", abs(match.y - 249) <= 1)
        assertTrue("score=${match.score}", match.score > 0.95)
        assertEquals(match.x + 24, match.centerX)
        assertEquals(match.y + 18, match.centerY)
    }

    @Test
    fun find_locatesRealWorldNonPowerOfTwoTemplatesAtArbitraryPhoneCoords() {
        // Regression test: previously non-power-of-2 coarseFactor (e.g. 5, 7, 9, 10) caused massive
        // integer-division coordinate drift and failed to detect real cropped game buttons.
        val screen = Frame(1080, 1920, IntArray(1080 * 1920) { 0xFF1E293B.toInt() })
        val cases = listOf(
            Triple(65 to 65, 513 to 877, "btn_65.png"),
            Triple(108 to 93, 731 to 1423, "btn_108.png"),
            Triple(155 to 110, 419 to 311, "btn_155.png"),
            Triple(22 to 18, 901 to 1655, "btn_22.png")
        )
        cases.forEachIndexed { idx, (size, pos, name) ->
            val icon = makePatternFrame(size.first, size.second, seed = idx + 1)
            stamp(screen, icon, dstX = pos.first, dstY = pos.second, brightnessShift = 6)
            val tpl = PreparedTemplate(name, icon)
            val outcome = TemplateMatcher.findWithStats(screen, tpl, threshold = 0.85)
            val m = outcome.match
            assertNotNull("Failed to find $name (bestScore=${outcome.bestScore})", m)
            assertTrue("x drift for $name: ${m!!.x} vs ${pos.first}", abs(m.x - pos.first) <= 1)
            assertTrue("y drift for $name: ${m.y} vs ${pos.second}", abs(m.y - pos.second) <= 1)
        }
    }

    @Test
    fun find_respectsSearchRegion() {
        val screen = Frame(300, 300, IntArray(300 * 300) { 0xFF101010.toInt() })
        val icon = makePatternFrame(32, 32)
        stamp(screen, icon, dstX = 200, dstY = 200)

        val tpl = PreparedTemplate("btn.png", icon)
        val missed = TemplateMatcher.find(screen, tpl, threshold = 0.85, regionLeft = 0, regionTop = 0, regionRight = 150, regionBottom = 150)
        assertNull(missed)

        val found = TemplateMatcher.find(screen, tpl, threshold = 0.85, regionLeft = 180, regionTop = 180, regionRight = 260, regionBottom = 260)
        assertNotNull(found)
        assertTrue(abs(found!!.x - 200) <= 1)
        assertTrue(abs(found.y - 200) <= 1)
    }

    @Test
    fun findAll_detectsMultipleDistinctOccurrences() {
        val screen = Frame(360, 360, IntArray(360 * 360) { 0xFF0E172A.toInt() })
        val icon = makePatternFrame(36, 36)
        stamp(screen, icon, 30, 40)
        stamp(screen, icon, 220, 250)

        val tpl = PreparedTemplate("coin.png", icon)
        val all = TemplateMatcher.findAll(screen, tpl, threshold = 0.90, maxResults = 5)
        assertEquals(2, all.size)
    }

    @Test
    fun colorUtil_parsesAndMatchesWithTolerance() {
        val argb = 0xFF2DD4BF.toInt()
        assertEquals("#2DD4BF", ColorUtil.toHex(argb))
        assertTrue(ColorUtil.matches(argb, "#2AD0BC", tolerance = 6))
        assertFalse(ColorUtil.matches(argb, "#FF0000", tolerance = 20))
    }

    @Test
    fun directDownsample_matchesTwoStepDownsampleAndFindsEdgeTemplates() {
        val screen = makePatternFrame(400, 300, seed = 7)
        for (factor in listOf(2, 4, 8)) {
            val expected = com.example.vision.GrayImage.fromFrame(screen, 13, 19, 321, 241).downsample(factor)
            val direct = com.example.vision.GrayImage.fromFrameDownsampled(screen, 13, 19, 321, 241, factor)
            assertEquals(expected.width, direct.width)
            assertEquals(expected.height, direct.height)
            for (i in expected.data.indices) {
                assertTrue(
                    "Mismatch at factor=$factor idx=$i: ${expected.data[i]} vs ${direct.data[i]}",
                    abs(expected.data[i] - direct.data[i]) < 0.01f
                )
            }
        }

        // Verify local-patch refinement works even when template touches right/bottom edge of frame
        val canvas = Frame(320, 240, IntArray(320 * 240) { 0xFF0F172A.toInt() })
        val edgeIcon = makePatternFrame(64, 60, seed = 11)
        stamp(canvas, edgeIcon, dstX = 320 - 64, dstY = 240 - 60)
        val tpl = PreparedTemplate("edge.png", edgeIcon)
        val outcome = TemplateMatcher.findWithStats(canvas, tpl, threshold = 0.90)
        val edgeMatch = outcome.match
        assertNotNull("Expected match at bottom-right edge", edgeMatch)
        assertTrue("x=${edgeMatch!!.x}", abs(edgeMatch.x - (320 - 64)) <= 1)
        assertTrue("y=${edgeMatch.y}", abs(edgeMatch.y - (240 - 60)) <= 1)
        assertTrue("score=${outcome.bestScore}", outcome.bestScore >= 0.96)

        // Verify absent template returns cleanly without false positives
        val blank = Frame(320, 240, IntArray(320 * 240) { 0xFF111827.toInt() })
        val absent = TemplateMatcher.findWithStats(blank, tpl, threshold = 0.85)
        assertNull(absent.match)
    }

    @Test
    fun findMultiScale_detectsScaledIconsAcrossArbitraryDeviceAndDpiRatios() {
        // Synthesize a structured button icon (border + inner badge + gradient)
        fun makeButton(w: Int, h: Int): Frame {
            val px = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val nx = x.toFloat() / w
                    val ny = y.toFloat() / h
                    val luma = when {
                        nx < 0.08f || nx > 0.92f || ny < 0.10f || ny > 0.90f -> 28
                        (nx - 0.35f) * (nx - 0.35f) + (ny - 0.50f) * (ny - 0.50f) < 0.045f -> 245
                        nx > 0.55f && ny in 0.30f..0.70f -> 210
                        else -> (80 + (nx * 90 + ny * 40).toInt()).coerceIn(0, 255)
                    }
                    px[y * w + x] = (0xFF shl 24) or (luma shl 16) or (luma shl 8) or luma
                }
            }
            return Frame(w, h, px)
        }

        val origTpl = PreparedTemplate("battle_btn.png", makeButton(120, 90))

        // Test awkward non-grid scales (0.67x, 0.71x, 0.85x, 0.95x, 1.15x) where 1.0x single-scale drops below 50%
        for (scale in listOf(0.67, 0.71, 0.85, 0.95, 1.15)) {
            val screen = Frame(640, 480, IntArray(640 * 480) { 0xFF202A38.toInt() })
            val scaledW = kotlin.math.round(120 * scale).toInt()
            val scaledH = kotlin.math.round(90 * scale).toInt()
            val placed = makeButton(scaledW, scaledH)
            stamp(screen, placed, dstX = 213, dstY = 177)

            val res = TemplateMatcher.findMultiScale(screen, origTpl, threshold = 0.80)
            assertNotNull("Expected findMultiScale match at scale=$scale (best=${res.bestScore})", res.match)
            assertTrue("Expected score >= 0.85 at scale=$scale, got ${res.bestScore}", res.bestScore >= 0.85)
            val m = res.match!!
            assertTrue("Center X drift at scale=$scale: ${m.centerX} vs ${213 + scaledW / 2}", abs(m.centerX - (213 + scaledW / 2)) <= 3)
            assertTrue("Center Y drift at scale=$scale: ${m.centerY} vs ${177 + scaledH / 2}", abs(m.centerY - (177 + scaledH / 2)) <= 3)
        }
    }

    /** Helper creating a structured colored game button with a crisp dark border and selectable inner icon shape. */
    private fun makeColoredButton(
        w: Int,
        h: Int,
        fillArgb: Int,
        iconShape: String = "PLUS",
        iconArgb: Int = 0xFFFFFFFF.toInt(),
        borderArgb: Int = 0xFF111827.toInt()
    ): Frame {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val nx = x.toFloat() / w
                val ny = y.toFloat() / h
                val isBorder = nx < 0.08f || nx > 0.92f || ny < 0.10f || ny > 0.90f
                val isIcon = when (iconShape) {
                    "PLUS" -> (nx in 0.42f..0.58f && ny in 0.22f..0.78f) || (nx in 0.24f..0.76f && ny in 0.42f..0.58f)
                    "RING" -> {
                        val dx = (nx - 0.5f) * 2f
                        val dy = (ny - 0.5f) * 2f
                        val r2 = dx * dx + dy * dy
                        r2 in 0.16f..0.38f
                    }
                    "DIAG_X" -> {
                        val d1 = abs((nx - 0.5f) - (ny - 0.5f))
                        val d2 = abs((nx - 0.5f) + (ny - 0.5f))
                        (nx in 0.24f..0.76f && ny in 0.22f..0.78f) && (d1 < 0.09f || d2 < 0.09f)
                    }
                    else -> false
                }
                px[y * w + x] = when {
                    isBorder -> borderArgb
                    isIcon -> iconArgb
                    else -> fillArgb
                }
            }
        }
        return Frame(w, h, px)
    }

    @Test
    fun shapeAndColor_rejectsWrongColorDecoysAndFindsTrueColorInCrowdedGrid() {
        val greenBtn = makeColoredButton(48, 36, fillArgb = 0xFF22C55E.toInt(), iconShape = "PLUS")
        val redBtn = makeColoredButton(48, 36, fillArgb = 0xFFEF4444.toInt(), iconShape = "PLUS")
        val blueBtn = makeColoredButton(48, 36, fillArgb = 0xFF3B82F6.toInt(), iconShape = "PLUS")

        // Screen with ONLY red & blue decoys of the exact same shape -> must return NO match!
        val decoyOnlyScreen = Frame(320, 240, IntArray(320 * 240) { 0xFF0F172A.toInt() })
        stamp(decoyOnlyScreen, redBtn, 30, 40)
        stamp(decoyOnlyScreen, blueBtn, 160, 120)
        val tpl = PreparedTemplate("btn_green.png", greenBtn)

        val decoyOutcome = TemplateMatcher.findWithStats(decoyOnlyScreen, tpl, threshold = 0.78)
        assertNull("Wrong-color decoy must NOT match (score=${decoyOutcome.bestScore})", decoyOutcome.match)
        assertTrue("Wrong-color score should be low (<0.65), got ${decoyOutcome.bestScore}", decoyOutcome.bestScore < 0.65)

        // Crowded 5x4 grid: 19 RED decoys + 1 GREEN target at bottom-right -> color-aware coarse ranking finds GREEN!
        val crowded = Frame(420, 320, IntArray(420 * 320) { 0xFF0F172A.toInt() })
        for (row in 0 until 4) {
            for (col in 0 until 5) {
                val px = 20 + col * 72
                val py = 20 + row * 68
                val sprite = if (row == 3 && col == 4) greenBtn else redBtn
                stamp(crowded, sprite, px, py)
            }
        }
        val expectedX = 20 + 4 * 72
        val expectedY = 20 + 3 * 68

        val found = TemplateMatcher.find(crowded, tpl, threshold = 0.85)
        assertNotNull("Expected to locate the single green button among 19 identical-shape red decoys", found)
        assertTrue("Expected X=$expectedX, got ${found!!.x}", abs(found.x - expectedX) <= 1)
        assertTrue("Expected Y=$expectedY, got ${found.y}", abs(found.y - expectedY) <= 1)
        assertTrue("Expected score >= 0.95, got ${found.score}", found.score >= 0.95)

        val allMatches = TemplateMatcher.findAll(crowded, tpl, threshold = 0.82, maxResults = 10)
        assertEquals("findAll must return ONLY the 1 green target, not any of the 19 red decoys", 1, allMatches.size)
        assertTrue(abs(allMatches.single().x - expectedX) <= 1)
    }

    @Test
    fun shapeAndColor_rejectsGrayedOutDisabledAndDimmedCooldownButtons() {
        val activeGreen = makeColoredButton(60, 44, fillArgb = 0xFF22C55E.toInt(), iconShape = "PLUS")
        // Same-luminance desaturated gray disabled button (luma ~145, exact same shape!)
        val disabledGray = makeColoredButton(60, 44, fillArgb = 0xFF919191.toInt(), iconShape = "PLUS")
        // Heavily dimmed 0.42x cooldown copy of the active green button
        val dimmedPx = IntArray(activeGreen.pixels.size) { i ->
            val p = activeGreen.pixels[i]
            val r = (((p shr 16) and 0xFF) * 0.42f).toInt()
            val g = (((p shr 8) and 0xFF) * 0.42f).toInt()
            val b = ((p and 0xFF) * 0.42f).toInt()
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val dimmedCooldown = Frame(60, 44, dimmedPx)

        val screen = Frame(320, 220, IntArray(320 * 220) { 0xFF111827.toInt() })
        stamp(screen, disabledGray, 30, 50)
        stamp(screen, dimmedCooldown, 170, 50)

        val tpl = PreparedTemplate("active_skill.png", activeGreen)
        val outcome = TemplateMatcher.findWithStats(screen, tpl, threshold = 0.78)
        assertNull("Disabled gray / dimmed cooldown button must NOT match active template (score=${outcome.bestScore})", outcome.match)
        assertTrue("Expected disabled/dimmed score < 0.70, got ${outcome.bestScore}", outcome.bestScore < 0.70)
    }

    @Test
    fun shapeAndColor_rejectsWrongInnerShapeEvenWithIdenticalCardFrameAndColor() {
        val plusCard = makeColoredButton(56, 56, fillArgb = 0xFF10B981.toInt(), iconShape = "PLUS")
        val ringCard = makeColoredButton(56, 56, fillArgb = 0xFF10B981.toInt(), iconShape = "RING")
        val diagCard = makeColoredButton(56, 56, fillArgb = 0xFF10B981.toInt(), iconShape = "DIAG_X")

        val screen = Frame(320, 200, IntArray(320 * 200) { 0xFF0B1120.toInt() })
        stamp(screen, ringCard, 25, 40)
        stamp(screen, diagCard, 120, 40)

        val tpl = PreparedTemplate("plus_card.png", plusCard)
        val wrongOutcome = TemplateMatcher.findWithStats(screen, tpl, threshold = 0.80)
        assertNull("Different inner shapes (RING / DIAG_X) must NOT match PLUS card (score=${wrongOutcome.bestScore})", wrongOutcome.match)

        // Now place the true PLUS card next to the wrong shapes -> finds ONLY PLUS!
        stamp(screen, plusCard, 220, 40)
        val trueMatch = TemplateMatcher.find(screen, tpl, threshold = 0.85)
        assertNotNull("Expected to match true PLUS card", trueMatch)
        assertTrue("Expected X=220, got ${trueMatch!!.x}", abs(trueMatch.x - 220) <= 1)
    }

    @Test
    fun shapeAndColor_distinguishesSmallColoredGemInsideIdenticalDarkFrame() {
        fun makeGemCard(gemArgb: Int): Frame {
            val w = 60
            val h = 60
            val px = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val isBorder = x < 4 || x >= w - 4 || y < 4 || y >= h - 4
                    val dx = x - 30
                    val dy = y - 30
                    val inGem = dx * dx + dy * dy <= 11 * 11 // ~10.5% of card area
                    px[y * w + x] = when {
                        isBorder -> 0xFFCBD5E1.toInt()
                        inGem -> gemArgb
                        else -> 0xFF1E293B.toInt()
                    }
                }
            }
            return Frame(w, h, px)
        }

        val redGemCard = makeGemCard(0xFFEF4444.toInt())
        val blueGemCard = makeGemCard(0xFF3B82F6.toInt())
        val screen = Frame(280, 180, IntArray(280 * 180) { 0xFF0F172A.toInt() })
        stamp(screen, blueGemCard, 30, 50)

        val redTpl = PreparedTemplate("red_gem.png", redGemCard)
        val blueOnly = TemplateMatcher.findWithStats(screen, redTpl, threshold = 0.80)
        assertNull("Blue gem inside identical dark card must NOT match Red gem template (score=${blueOnly.bestScore})", blueOnly.match)

        stamp(screen, redGemCard, 170, 50)
        val hit = TemplateMatcher.find(screen, redTpl, threshold = 0.85)
        assertNotNull("Expected to match Red gem card", hit)
        assertTrue("Expected X=170, got ${hit!!.x}", abs(hit.x - 170) <= 1)
    }

    @Test
    fun shapeAndColor_detectsIsoluminantColoredSymbolViaOpponentChromaChannel() {
        // Red (210, 60, 60) -> luma = 104.8; Green (50, 140, 65) -> luma = 104.5 (virtually flat in grayscale!)
        val isoRed = 0xFFD23C3C.toInt()
        val isoGreen = 0xFF328C41.toInt()
        val symbol = makeColoredButton(
            44, 44,
            fillArgb = isoGreen,
            iconShape = "PLUS",
            iconArgb = isoRed,
            borderArgb = isoGreen
        )
        val screen = Frame(280, 220, IntArray(280 * 220) { isoGreen })
        stamp(screen, symbol, 143, 97)

        val tpl = PreparedTemplate("iso_plus.png", symbol)
        val hit = TemplateMatcher.find(screen, tpl, threshold = 0.90)
        assertNotNull("Isoluminant red-on-green symbol must be detected accurately via opponent-chroma channel", hit)
        assertTrue("Expected X=143, got ${hit!!.x}", abs(hit.x - 143) <= 1)
        assertTrue("Expected Y=97, got ${hit.y}", abs(hit.y - 97) <= 1)
        assertTrue("Expected score >= 0.95, got ${hit.score}", hit.score >= 0.95)
    }

    @Test
    fun matchModes_shapeOnlyAllowsRecolorWhileStrictRejectsSubtleHueShift() {
        val cyanBtn = makeColoredButton(48, 36, fillArgb = 0xFF06B6D4.toInt(), iconShape = "PLUS")
        val tealBlueBtn = makeColoredButton(48, 36, fillArgb = 0xFF2563EB.toInt(), iconShape = "PLUS")
        val redWrongShape = makeColoredButton(48, 36, fillArgb = 0xFFEF4444.toInt(), iconShape = "RING")

        val tpl = PreparedTemplate("cyan_plus.png", cyanBtn)

        val recoloredScreen = Frame(240, 180, IntArray(240 * 180) { 0xFF0F172A.toInt() })
        stamp(recoloredScreen, tealBlueBtn, 90, 60)

        // STRICT rejects cyan vs royal-blue shift
        val strictRes = TemplateMatcher.findWithStats(
            recoloredScreen, tpl, threshold = 0.80, matchMode = TemplateMatchMode.STRICT
        )
        assertNull("STRICT mode must reject Cyan vs Blue shift (score=${strictRes.bestScore})", strictRes.match)

        // SHAPE_ONLY matches same-shape recolored button
        val shapeOnlyRes = TemplateMatcher.findWithStats(
            recoloredScreen, tpl, threshold = 0.85, matchMode = TemplateMatchMode.SHAPE_ONLY
        )
        assertNotNull("SHAPE_ONLY must match recolored same-shape button (score=${shapeOnlyRes.bestScore})", shapeOnlyRes.match)

        // SHAPE_ONLY still rejects wrong inner shape!
        val wrongShapeScreen = Frame(240, 180, IntArray(240 * 180) { 0xFF0F172A.toInt() })
        stamp(wrongShapeScreen, redWrongShape, 90, 60)
        val wrongShapeRes = TemplateMatcher.findWithStats(
            wrongShapeScreen, tpl, threshold = 0.80, matchMode = TemplateMatchMode.SHAPE_ONLY
        )
        assertNull("SHAPE_ONLY must still reject wrong shape (score=${wrongShapeRes.bestScore})", wrongShapeRes.match)
    }

    @Test
    fun findMultiScale_preservesColorVerificationAcrossScaledTemplates() {
        val greenBtn = makeColoredButton(80, 60, fillArgb = 0xFF22C55E.toInt(), iconShape = "PLUS")
        val redBtnScaled = makeColoredButton(60, 45, fillArgb = 0xFFEF4444.toInt(), iconShape = "PLUS") // 0.75x wrong color
        val greenBtnScaled = makeColoredButton(60, 45, fillArgb = 0xFF22C55E.toInt(), iconShape = "PLUS") // 0.75x right color

        val screen = Frame(400, 300, IntArray(400 * 300) { 0xFF0F172A.toInt() })
        stamp(screen, redBtnScaled, 40, 60)
        stamp(screen, greenBtnScaled, 260, 150)

        val tpl = PreparedTemplate("btn_green_ms.png", greenBtn)
        val ms = TemplateMatcher.findMultiScale(screen, tpl, threshold = 0.80)
        assertNotNull("findMultiScale must locate scaled green button (best=${ms.bestScore})", ms.match)
        val m = ms.match!!
        assertTrue("findMultiScale must pick GREEN at (260,150), not RED at (40,60); got (${m.x},${m.y})", abs(m.centerX - 290) <= 4 && abs(m.centerY - 172) <= 4)
    }
}
