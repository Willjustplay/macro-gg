package com.example.nativecore

import com.example.data.Macro
import com.example.data.MacroSecurity
import com.example.data.MacroSet
import com.example.vision.Frame
import com.example.vision.GrayImage
import com.example.vision.PreparedTemplate
import com.example.vision.TemplateMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class WjustNativePlaystoreParityTest {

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

    @Test
    fun macroSecurityHashesAndSealsMatchKotlinBitForBit() {
        val requireNative = System.getProperty("wjust.requireNative")?.equals("true", ignoreCase = true) == true
        if (requireNative) {
            assertTrue("Expected Rust native loaded: ${WjustNativeBridge.loadError}", WjustNativeBridge.isAvailable)
        }
        if (!WjustNativeBridge.isAvailable) return

        val hKt = MacroSecurity.hashPasswordKotlin("secret123", "salt-ps-01")
        val hRs = MacroSecurity.hashPassword("secret123", "salt-ps-01")
        assertEquals(hKt, hRs)

        val macro = Macro(
            id = "m1",
            name = "Farm",
            isLocked = true,
            isPassive = true,
            passiveEnabled = true,
            expiresAtEpochMs = 1_800_000_000_000L,
            lockPasswordHash = hRs,
            lockSalt = "salt-ps-01",
            oneTimeImportToken = "tok-xyz"
        )
        assertEquals(MacroSecurity.computeSealKotlin(macro), MacroSecurity.computeSeal(macro))
        assertEquals(MacroSecurity.computeOneTimeTokenSealKotlin("tok-xyz", "orig"), MacroSecurity.computeOneTimeTokenSeal("tok-xyz", "orig"))
        assertEquals(MacroSecurity.computeOneTimeBundleSealKotlin("tok-xyz", 123456L, "orig"), MacroSecurity.computeOneTimeBundleSeal("tok-xyz", 123456L, "orig"))

        val set = MacroSet(
            id = "s1",
            name = "Set",
            isLocked = true,
            expiresAtEpochMs = 1_800_000_000_000L,
            lockPasswordHash = hRs,
            lockSalt = "salt-ps-01",
            oneTimeImportToken = "tok-set"
        )
        assertEquals(MacroSecurity.computeSetSealKotlin(set), MacroSecurity.computeSetSeal(set))
        assertEquals(MacroSecurity.computeSetOneTimeTokenSealKotlin("tok-set", "orig"), MacroSecurity.computeSetOneTimeTokenSeal("tok-set", "orig"))
    }

    @Test
    fun grayImageDownsampleAndScoreMapMatchKotlin() {
        if (!WjustNativeBridge.isAvailable) return

        val screen = makePatternFrame(320, 240, seed = 4)
        val icon = makePatternFrame(48, 40, seed = 9)
        for (y in 0 until icon.height) {
            for (x in 0 until icon.width) {
                screen.pixels[(90 + y) * screen.width + (120 + x)] = icon.pixels[y * icon.width + x]
            }
        }

        for (factor in intArrayOf(1, 2, 4)) {
            val kt = GrayImage.fromFrameDownsampledKotlin(screen, 10, 12, 280, 200, factor)
            val rs = GrayImage.fromFrameDownsampled(screen, 10, 12, 280, 200, factor)
            assertEquals(kt.width, rs.width)
            assertEquals(kt.height, rs.height)
            var maxDiff = 0f
            for (i in kt.data.indices) {
                val d = abs(kt.data[i] - rs.data[i])
                if (d > maxDiff) maxDiff = d
            }
            assertTrue("GrayImage maxDiff=$maxDiff for factor=$factor", maxDiff < 1e-3f)
        }

        val tpl = PreparedTemplate("icon.png", icon)
        val coarseScreen = GrayImage.fromFrameDownsampled(screen, 0, 0, screen.width, screen.height, 2)
        val coarseTpl = tpl.level(2)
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
        assertTrue("scoreMap maxDiff=$maxScoreDiff", maxScoreDiff < 1e-4f)
    }
}
