package com.example.nativecore

import com.example.vision.Frame
import com.example.vision.GrayImage
import com.example.vision.PreparedTemplate
import com.example.vision.SearchChannel
import com.example.vision.TemplateMatchMode
import com.example.vision.TemplateMatcher
import com.example.vision.VisionAiHash
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class WjustNativeVisionParityTest {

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

    private fun stamp(bg: Frame, sprite: Frame, dstX: Int, dstY: Int, shiftR: Int = 0, shiftG: Int = 0, shiftB: Int = 0) {
        for (y in 0 until sprite.height) {
            for (x in 0 until sprite.width) {
                val p = sprite.pixels[y * sprite.width + x]
                val r = (((p shr 16) and 0xFF) + shiftR).coerceIn(0, 255)
                val g = (((p shr 8) and 0xFF) + shiftG).coerceIn(0, 255)
                val b = ((p and 0xFF) + shiftB).coerceIn(0, 255)
                bg.pixels[(dstY + y) * bg.width + (dstX + x)] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        bg.invalidateCache()
    }

    @Test
    fun visionAiHashMatchesKotlinBitForBit() {
        val requireNative = System.getProperty("wjust.requireNative")?.equals("true", ignoreCase = true) == true
        if (requireNative) {
            assertTrue("Expected native Rust loaded: ${WjustNativeBridge.loadError}", WjustNativeBridge.isAvailable)
        }
        if (!WjustNativeBridge.isAvailable) return

        val solid = Frame(360, 640, IntArray(360 * 640) { 0xFF141B29.toInt() })
        val rich = makePatternFrame(480, 800, seed = 5)

        assertEquals(VisionAiHash.dHash64Kotlin(solid), VisionAiHash.dHash64(solid))
        assertEquals(VisionAiHash.dHash64Kotlin(rich), VisionAiHash.dHash64(rich))
        assertEquals(VisionAiHash.isSolidFreezeScreenKotlin(solid, 4.5), VisionAiHash.isSolidFreezeScreen(solid, 4.5))
        assertEquals(VisionAiHash.isSolidFreezeScreenKotlin(rich, 4.5), VisionAiHash.isSolidFreezeScreen(rich, 4.5))
    }

    @Test
    fun grayImageDownsamplingMatchesKotlinAcrossAllChannelsAndFactors() {
        if (!WjustNativeBridge.isAvailable) return
        val frame = makePatternFrame(256, 192, seed = 3)
        for (ch in SearchChannel.entries) {
            for (factor in intArrayOf(1, 2, 4, 8)) {
                val kt = GrayImage.fromFrameChannelDownsampledKotlin(frame, 13, 17, 220, 160, factor, ch)
                val rs = GrayImage.fromFrameChannelDownsampled(frame, 13, 17, 220, 160, factor, ch)
                assertEquals(kt.width, rs.width)
                assertEquals(kt.height, rs.height)
                var maxDiff = 0f
                for (i in kt.data.indices) {
                    val d = abs(kt.data[i] - rs.data[i])
                    if (d > maxDiff) maxDiff = d
                }
                assertTrue("Max diff $maxDiff for ch=$ch factor=$factor", maxDiff < 1e-3f)
            }
        }
    }

    @Test
    fun scoreMapAndVerifyShapeAndColorMatchKotlinAcrossModesAndDecoys() {
        if (!WjustNativeBridge.isAvailable) return
        val screen = makePatternFrame(320, 320, seed = 9)
        val icon = makePatternFrame(64, 52, seed = 2)
        // Stamp true match at (80, 90) and red-tinted decoy at (200, 210)
        stamp(screen, icon, dstX = 80, dstY = 90, shiftR = 6, shiftG = 6, shiftB = 6)
        stamp(screen, icon, dstX = 200, dstY = 210, shiftR = 90, shiftG = -80, shiftB = -80)

        val tpl = PreparedTemplate("btn.png", icon)
        val coarseScreen = GrayImage.fromFrameChannelDownsampled(screen, 0, 0, screen.width, screen.height, 4, SearchChannel.LUMA)
        val coarseTpl = tpl.level(4)
        val ow = coarseScreen.width - coarseTpl.img.width + 1
        val oh = coarseScreen.height - coarseTpl.img.height + 1

        val ktMap = TemplateMatcher.scoreMapKotlin(coarseScreen, coarseTpl, 0, 0, ow, oh)
        val rsMap = TemplateMatcher.scoreMap(coarseScreen, coarseTpl, 0, 0, ow, oh)
        assertEquals(ktMap.size, rsMap.size)
        var maxScoreDiff = 0f
        for (i in ktMap.indices) {
            val d = abs(ktMap[i] - rsMap[i])
            if (d > maxScoreDiff) maxScoreDiff = d
        }
        assertTrue("scoreMap max diff=$maxScoreDiff", maxScoreDiff < 1e-4f)

        // Compare verifyShapeAndColor on BOTH true match and color decoy across all 3 match modes
        for (mode in TemplateMatchMode.entries) {
            val ktTrue = TemplateMatcher.verifyShapeAndColorKotlin(screen, 80, 90, tpl, 0.96, mode)
            val rsTrue = TemplateMatcher.verifyShapeAndColor(screen, 80, 90, tpl, 0.96, mode)
            assertTrue("True verify diff for $mode: kt=$ktTrue rs=$rsTrue", abs(ktTrue - rsTrue) < 1e-4)

            val ktDecoy = TemplateMatcher.verifyShapeAndColorKotlin(screen, 200, 210, tpl, 0.90, mode)
            val rsDecoy = TemplateMatcher.verifyShapeAndColor(screen, 200, 210, tpl, 0.90, mode)
            assertTrue("Decoy verify diff for $mode: kt=$ktDecoy rs=$rsDecoy", abs(ktDecoy - rsDecoy) < 1e-4)
        }
    }

    @Test
    fun benchmarkHdScoreMapRustVsKotlin() {
        if (!WjustNativeBridge.isAvailable) return
        val screenPx = IntArray(1080 * 1920) { i ->
            val x = i % 1080
            val y = i / 1080
            val r = (24 + (x / 20) % 28)
            val g = (34 + (y / 24) % 30)
            val b = (52 + ((x + y) / 30) % 26)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val screen = Frame(1080, 1920, screenPx)
        // Realistic button icon: golden border, bright cyan emblem, crimson core (no 8x8 aliasing)
        val iconPx = IntArray(96 * 96) { i ->
            val x = i % 96
            val y = i / 96
            when {
                x < 8 || x >= 88 || y < 8 || y >= 88 -> 0xFFF59E0B.toInt()
                (x - 48) * (x - 48) + (y - 48) * (y - 48) < 22 * 22 -> 0xFFEF4444.toInt()
                x > y -> 0xFF22D3EE.toInt()
                else -> 0xFF1E3A8A.toInt()
            }
        }
        val icon = Frame(96, 96, iconPx)
        stamp(screen, icon, dstX = 513, dstY = 877, shiftR = 5, shiftG = 5, shiftB = 5)
        val tpl = PreparedTemplate("hd_icon.png", icon)

        // Verify full end-to-end TemplateMatcher.find on 1080x1920
        val outcome = TemplateMatcher.findWithStats(screen, tpl, threshold = 0.85)
        val found = outcome.match
        assertNotNull("Expected HD icon match (bestScore=${outcome.bestScore})", found)
        assertTrue(abs(found!!.x - 513) <= 1 && abs(found.y - 877) <= 1)

        // Benchmark heavy 2x coarse scoreMap (540x960 vs 48x48 = ~480M ops)
        val img2 = GrayImage.fromFrameChannelDownsampled(screen, 0, 0, screen.width, screen.height, 2, SearchChannel.LUMA)
        val tpl2 = tpl.level(2)
        val ow = img2.width - tpl2.img.width + 1
        val oh = img2.height - tpl2.img.height + 1

        // Warmup
        TemplateMatcher.scoreMapKotlin(img2, tpl2, 0, 0, ow, oh)
        TemplateMatcher.scoreMap(img2, tpl2, 0, 0, ow, oh)

        val t0 = System.nanoTime()
        val kt = TemplateMatcher.scoreMapKotlin(img2, tpl2, 0, 0, ow, oh)
        val ktMs = (System.nanoTime() - t0) / 1_000_000.0

        val t1 = System.nanoTime()
        val rs = TemplateMatcher.scoreMap(img2, tpl2, 0, 0, ow, oh)
        val rsMs = (System.nanoTime() - t1) / 1_000_000.0

        var maxDiff = 0f
        for (i in kt.indices) {
            val d = abs(kt[i] - rs[i])
            if (d > maxDiff) maxDiff = d
        }
        println(String.format("BENCHMARK HD 540x960 NCC scoreMap: Kotlin=%.2f ms, Rust=%.2f ms, speedup=%.2fx, maxDiff=%.6f", ktMs, rsMs, ktMs / rsMs.coerceAtLeast(0.01), maxDiff))
        assertTrue("HD scoreMap maxDiff=$maxDiff", maxDiff < 1e-4f)
    }
}
