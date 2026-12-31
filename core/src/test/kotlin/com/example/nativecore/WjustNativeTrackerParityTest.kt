package com.example.nativecore

import com.example.vision.Frame
import com.example.vision.MovingObjectTracker
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import kotlin.math.abs

class WjustNativeTrackerParityTest {

    private fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    private fun makeGrassField(w: Int, h: Int): Frame {
        val px = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val checker = ((x / 16) + (y / 16)) and 1
                val jitter = ((x * 13 + y * 7) % 11) - 5
                val r = (56 + checker * 10 + jitter).coerceIn(0, 255)
                val g = (142 + checker * 14 + jitter).coerceIn(0, 255)
                val b = (48 + checker * 8 + jitter).coerceIn(0, 255)
                px[y * w + x] = rgb(r, g, b)
            }
        }
        return Frame(w, h, px)
    }

    /** Draws a realistic multi-color COC Dragon sprite (crimson body + orange wings + yellow eyes) over grass border. */
    private fun makeDragonTemplate(w: Int = 56, h: Int = 56): Frame {
        val f = makeGrassField(w, h)
        val cx = w / 2
        val cy = h / 2
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = x - cx
                val dy = y - cy
                val d2 = dx * dx + dy * dy
                when {
                    d2 < 11 * 11 -> f.pixels[y * w + x] = rgb(215, 36, 32) // crimson body
                    abs(dx) in 10..20 && abs(dy) <= 10 -> f.pixels[y * w + x] = rgb(238, 124, 28) // wings
                    dx in -4..4 && dy in -15..-9 -> f.pixels[y * w + x] = rgb(250, 215, 40) // crest
                }
            }
        }
        return f
    }

    private fun stampSprite(bg: Frame, sprite: Frame, dstX: Int, dstY: Int) {
        for (y in 0 until sprite.height) {
            val ty = dstY + y
            if (ty !in 0 until bg.height) continue
            for (x in 0 until sprite.width) {
                val tx = dstX + x
                if (tx !in 0 until bg.width) continue
                bg.pixels[ty * bg.width + tx] = sprite.pixels[y * sprite.width + x]
            }
        }
    }

    @Test
    fun computeMotionFieldMatchesKotlinBitForBit() {
        val requireNative = System.getProperty("wjust.requireNative")?.equals("true", ignoreCase = true) == true
        if (requireNative) {
            assertTrue("Expected native Rust loaded: ${WjustNativeBridge.loadError}", WjustNativeBridge.isAvailable)
        }
        if (!WjustNativeBridge.isAvailable) return

        val f0 = makeGrassField(640, 360)
        val f1 = makeGrassField(640, 360)
        val dragon = makeDragonTemplate()

        // Static building at (50, 50) in both frames
        for (y in 50 until 110) {
            for (x in 50 until 110) {
                val c = rgb(160, 145, 120)
                f0.pixels[y * f0.width + x] = c
                f1.pixels[y * f1.width + x] = c
            }
        }
        // Moving dragon from (180, 120) -> (265, 145)
        stampSprite(f0, dragon, 180, 120)
        stampSprite(f1, dragon, 265, 145)

        val kt = MovingObjectTracker.computeMotionFieldKotlin(f0, f1, 0, 0, 640, 360)
        val rs = MovingObjectTracker.computeMotionField(f0, f1, 0, 0, 640, 360)
        assertNotNull(kt)
        assertNotNull(rs)
        kt!!; rs!!

        assertEquals(kt.regionLeft, rs.regionLeft)
        assertEquals(kt.regionTop, rs.regionTop)
        assertEquals(kt.cellSize, rs.cellSize)
        assertEquals(kt.gridW, rs.gridW)
        assertEquals(kt.gridH, rs.gridH)
        assertEquals(kt.movingFraction, rs.movingFraction, 1e-6f)
        assertEquals(kt.isGlobalCameraMotion, rs.isGlobalCameraMotion)
        assertEquals(kt.blobs, rs.blobs)
        assertArrayEquals(kt.integral, rs.integral)

        // Same-frame fast path (prev === curr)
        val sameKt = MovingObjectTracker.computeMotionFieldKotlin(f1, f1, 0, 0, 640, 360)!!
        val sameRs = MovingObjectTracker.computeMotionField(f1, f1, 0, 0, 640, 360)!!
        assertEquals(0f, sameRs.movingFraction, 0f)
        assertTrue(sameRs.blobs.isEmpty())
        assertArrayEquals(sameKt.integral, sameRs.integral)

        // Global camera pan guard (>32% changed)
        val panned = Frame(640, 360, IntArray(640 * 360) { rgb(220, 40, 200) })
        val panKt = MovingObjectTracker.computeMotionFieldKotlin(f0, panned, 0, 0, 640, 360)!!
        val panRs = MovingObjectTracker.computeMotionField(f0, panned, 0, 0, 640, 360)!!
        assertTrue(panRs.isGlobalCameraMotion)
        assertEquals(panKt.isGlobalCameraMotion, panRs.isGlobalCameraMotion)
        assertTrue(panRs.blobs.isEmpty())
    }

    @Test
    fun scoreColorWindowAndCoreRgbNccMatchKotlin() {
        if (!WjustNativeBridge.isAvailable) return

        val screen = makeGrassField(480, 320)
        val dragon = makeDragonTemplate()
        stampSprite(screen, dragon, 210, 130)
        val sig = MovingObjectTracker.buildSignature("dragon.png", dragon)

        val coords = listOf(
            intArrayOf(210, 130, 56, 56),
            intArrayOf(214, 128, 64, 64),
            intArrayOf(20, 20, 56, 56),
            intArrayOf(-8, -5, 56, 56),
            intArrayOf(450, 290, 56, 56)
        )
        for (c in coords) {
            val ktColor = MovingObjectTracker.scoreColorWindowKotlin(screen, sig, c[0], c[1], c[2], c[3])
            val rsColor = MovingObjectTracker.scoreColorWindow(screen, sig, c[0], c[1], c[2], c[3])
            assertEquals("scoreColorWindow mismatch at ${c.toList()}", ktColor, rsColor, 1e-5)

            val ktNcc = MovingObjectTracker.scoreCoreRgbNccKotlin(screen, sig.corePatch, c[0], c[1], c[2], c[3])
            val rsNcc = MovingObjectTracker.scoreCoreRgbNcc(screen, sig.corePatch, c[0], c[1], c[2], c[3])
            assertEquals("scoreCoreRgbNcc mismatch at ${c.toList()}", ktNcc, rsNcc, 1e-5)
        }
    }

    @Test
    fun findHybridInBoundsMatchesKotlinAcrossMotionAndScales() {
        if (!WjustNativeBridge.isAvailable) return

        val f0 = makeGrassField(720, 420)
        val f1 = makeGrassField(720, 420)
        val dragon = makeDragonTemplate()
        stampSprite(f0, dragon, 150, 140)
        stampSprite(f1, dragon, 360, 190)

        val sig = MovingObjectTracker.buildSignature("dragon.png", dragon)
        val motion = MovingObjectTracker.computeMotionField(f0, f1, 0, 0, 720, 420)!!
        val livePatch = MovingObjectTracker.captureLivePatch(f1, 388, 218, 56, 56, sig.fgWeight)
        val scales = doubleArrayOf(1.0, 0.82, 1.22)

        for (prioritizeMotion in booleanArrayOf(false, true)) {
            for (matchMirror in booleanArrayOf(false, true)) {
                var ktBest = 0.0
                var rsBest = 0.0
                val kt = MovingObjectTracker.findHybridInBoundsKotlin(
                    frame = f1, sig = sig, threshold = 0.55,
                    rLeft = 0, rTop = 0, rRight = 720, rBottom = 420,
                    scales = scales, motion = motion, livePatch = livePatch,
                    matchMirrorX = matchMirror, prioritizeMotion = prioritizeMotion,
                    requireMovingBlob = prioritizeMotion,
                    onBestScore = { if (it > ktBest) ktBest = it }
                )
                val rs = MovingObjectTracker.findHybridInBounds(
                    frame = f1, sig = sig, threshold = 0.55,
                    rLeft = 0, rTop = 0, rRight = 720, rBottom = 420,
                    scales = scales, motion = motion, livePatch = livePatch,
                    matchMirrorX = matchMirror, prioritizeMotion = prioritizeMotion,
                    requireMovingBlob = prioritizeMotion,
                    onBestScore = { if (it > rsBest) rsBest = it }
                )
                assertNotNull("Expected Kotlin hit (prioritizeMotion=$prioritizeMotion)", kt)
                assertNotNull("Expected Rust hit (prioritizeMotion=$prioritizeMotion)", rs)
                kt!!; rs!!

                assertEquals(kt.match.x, rs.match.x)
                assertEquals(kt.match.y, rs.match.y)
                assertEquals(kt.match.width, rs.match.width)
                assertEquals(kt.match.height, rs.match.height)
                assertEquals(kt.match.score, rs.match.score, 1e-5)
                assertEquals(kt.usedScale, rs.usedScale, 1e-6)
                assertEquals(kt.colorScore, rs.colorScore, 1e-5)
                assertEquals(kt.structScore, rs.structScore, 1e-5)
                assertEquals(kt.motionRatio, rs.motionRatio, 1e-6)
                assertEquals(ktBest, rsBest, 1e-5)
            }
        }
    }

    @Test
    fun zeroCopyRgbaBufferToArgbAndDownsampleWorkWithPaddingAndShortLastRow() {
        if (!WjustNativeBridge.isAvailable) return

        val w = 17
        val h = 9
        val pixelStride = 4
        val rowStride = 80 // 17 * 4 = 68 bytes + 12 bytes GPU padding per row
        // Simulate Mali/Redfinger/Gralloc4 buffer where final row omits trailing 12-byte padding
        val totalBytes = (h - 1) * rowStride + w * pixelStride
        val direct = ByteBuffer.allocateDirect(totalBytes)
        val expectedOpaque = IntArray(w * h)
        val expectedAlpha = IntArray(w * h)

        for (y in 0 until h) {
            val rowOff = y * rowStride
            for (x in 0 until w) {
                val r = (x * 13 + y * 7) and 0xFF
                val g = (x * 5 + y * 23) and 0xFF
                val b = (x * 19 + y * 11) and 0xFF
                val a = if ((x + y) % 2 == 0) 0x80 else 0xFF
                val off = rowOff + x * 4
                direct.put(off, r.toByte())
                direct.put(off + 1, g.toByte())
                direct.put(off + 2, b.toByte())
                direct.put(off + 3, a.toByte())
                expectedOpaque[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                expectedAlpha[y * w + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        direct.position(0)
        direct.limit(totalBytes)

        val dstOpaque = IntArray(w * h)
        assertTrue(
            WjustNativeBridge.rgbaBufferToArgb(
                direct, direct.limit(), w, h, pixelStride, rowStride, forceOpaque = true, dstArgb = dstOpaque
            )
        )
        assertArrayEquals(expectedOpaque, dstOpaque)

        val dstAlpha = IntArray(w * h)
        assertTrue(
            WjustNativeBridge.rgbaBufferToArgb(
                direct, direct.limit(), w, h, pixelStride, rowStride, forceOpaque = false, dstArgb = dstAlpha
            )
        )
        assertArrayEquals(expectedAlpha, dstAlpha)

        // Heap ByteBuffer (non-direct) safely returns false
        val heapBuf = ByteBuffer.allocate(totalBytes)
        assertFalse(
            WjustNativeBridge.rgbaBufferToArgb(
                heapBuf, heapBuf.limit(), w, h, pixelStride, rowStride, forceOpaque = true, dstArgb = dstOpaque
            )
        )

        // Downsample ARGB sanity check
        val solid = IntArray(120 * 80) { rgb(44, 155, 222) }
        val scaled = WjustNativeBridge.downsampleArgb(solid, 120, 80, 30, 20)
        assertNotNull(scaled)
        assertEquals(600, scaled!!.size)
        assertTrue(scaled.all { it == rgb(44, 155, 222) })
    }

    @Test
    fun stressTest1000FramesAndBenchmarkHdTrackerRustVsKotlin() {
        if (!WjustNativeBridge.isAvailable) return

        // 1) 1,000-frame zero-leak stress loop (DirectByteBuffer -> ARGB + MotionField + Hybrid search)
        val sw = 320
        val sh = 180
        val rowStride = sw * 4 + 32
        val direct = ByteBuffer.allocateDirect(sh * rowStride)
        val dragon = makeDragonTemplate(40, 40)
        val sig = MovingObjectTracker.buildSignature("dragon_stress.png", dragon)
        val scales = doubleArrayOf(1.0, 0.85, 1.15)
        val dstA = IntArray(sw * sh)
        val dstB = IntArray(sw * sh)
        val prevFrame = Frame(sw, sh, dstA)
        val currFrame = Frame(sw, sh, dstB)

        // Pre-fill grass into DirectByteBuffer once
        val baseGrass = makeGrassField(sw, sh)
        for (y in 0 until sh) {
            val rowOff = y * rowStride
            for (x in 0 until sw) {
                val p = baseGrass.pixels[y * sw + x]
                direct.put(rowOff + x * 4, ((p ushr 16) and 0xFF).toByte())
                direct.put(rowOff + x * 4 + 1, ((p ushr 8) and 0xFF).toByte())
                direct.put(rowOff + x * 4 + 2, (p and 0xFF).toByte())
                direct.put(rowOff + x * 4 + 3, 0xFF.toByte())
            }
        }
        assertTrue(WjustNativeBridge.rgbaBufferToArgb(direct, direct.limit(), sw, sh, 4, rowStride, true, dstA))

        var stressHits = 0
        for (i in 0 until 1000) {
            assertTrue(WjustNativeBridge.rgbaBufferToArgb(direct, direct.limit(), sw, sh, 4, rowStride, true, dstB))
            val tx = 40 + (i * 3) % (sw - 90)
            val ty = 30 + (i * 2) % (sh - 80)
            stampSprite(currFrame, dragon, tx, ty)
            val motion = MovingObjectTracker.computeMotionField(prevFrame, currFrame, 0, 0, sw, sh)
            assertNotNull(motion)
            val hit = MovingObjectTracker.findHybridInBounds(
                currFrame, sig, 0.55, 0, 0, sw, sh, scales, motion, null, true, true, false
            )
            if (hit != null) stressHits++
            System.arraycopy(dstB, 0, dstA, 0, dstA.size)
        }
        assertTrue("Expected high hit rate over 1000 stress frames, got $stressHits", stressHits >= 950)

        // 2) HD (1080x1920) Benchmark: Rust vs Kotlin (computeMotionField + full-screen findHybridInBounds)
        val hdW = 1080
        val hdH = 1920
        val hdF0 = makeGrassField(hdW, hdH)
        val hdF1 = makeGrassField(hdW, hdH)
        val hdDragon = makeDragonTemplate(72, 72)
        val hdSig = MovingObjectTracker.buildSignature("hd_dragon.png", hdDragon)
        stampSprite(hdF0, hdDragon, 300, 600)
        stampSprite(hdF1, hdDragon, 620, 1180)
        val hdScales = doubleArrayOf(1.0, 0.82, 1.22, 0.68, 1.42)

        // Warmup
        repeat(3) {
            val m = MovingObjectTracker.computeMotionFieldKotlin(hdF0, hdF1, 0, 0, hdW, hdH)
            MovingObjectTracker.findHybridInBoundsKotlin(hdF1, hdSig, 0.55, 0, 0, hdW, hdH, hdScales, m, null, true, true)
            val mr = MovingObjectTracker.computeMotionField(hdF0, hdF1, 0, 0, hdW, hdH)
            MovingObjectTracker.findHybridInBounds(hdF1, hdSig, 0.55, 0, 0, hdW, hdH, hdScales, mr, null, true, true)
        }

        val runs = 15
        var ktMotionNs = 0L
        var ktHybridNs = 0L
        var ktHit: MovingObjectTracker.HybridMatch? = null
        repeat(runs) {
            val t0 = System.nanoTime()
            val m = MovingObjectTracker.computeMotionFieldKotlin(hdF0, hdF1, 0, 0, hdW, hdH)
            val t1 = System.nanoTime()
            ktHit = MovingObjectTracker.findHybridInBoundsKotlin(hdF1, hdSig, 0.55, 0, 0, hdW, hdH, hdScales, m, null, true, true)
            val t2 = System.nanoTime()
            ktMotionNs += (t1 - t0)
            ktHybridNs += (t2 - t1)
        }
        val ktMotionMs = ktMotionNs / 1e6 / runs
        val ktHybridMs = ktHybridNs / 1e6 / runs
        val ktMs = ktMotionMs + ktHybridMs

        var rsMotionNs = 0L
        var rsHybridNs = 0L
        var rsHit: MovingObjectTracker.HybridMatch? = null
        repeat(runs) {
            val t0 = System.nanoTime()
            val m = MovingObjectTracker.computeMotionField(hdF0, hdF1, 0, 0, hdW, hdH)
            val t1 = System.nanoTime()
            rsHit = MovingObjectTracker.findHybridInBounds(hdF1, hdSig, 0.55, 0, 0, hdW, hdH, hdScales, m, null, true, true)
            val t2 = System.nanoTime()
            rsMotionNs += (t1 - t0)
            rsHybridNs += (t2 - t1)
        }
        val rsMotionMs = rsMotionNs / 1e6 / runs
        val rsHybridMs = rsHybridNs / 1e6 / runs
        val rsMs = rsMotionMs + rsHybridMs

        val ktRes = ktHit
        val rsRes = rsHit
        assertNotNull(ktRes)
        assertNotNull(rsRes)
        assertEquals(ktRes!!.match.x, rsRes!!.match.x)
        assertEquals(ktRes.match.y, rsRes.match.y)
        assertEquals(ktRes.match.score, rsRes.match.score, 1e-5)

        // Benchmark DirectByteBuffer -> ARGB on full HD 1080x1920 with stride padding
        val hdRowStride = hdW * 4 + 64
        val hdDirect = ByteBuffer.allocateDirect(hdH * hdRowStride)
        val hdDst = IntArray(hdW * hdH)
        repeat(3) {
            WjustNativeBridge.rgbaBufferToArgb(hdDirect, hdDirect.limit(), hdW, hdH, 4, hdRowStride, true, hdDst)
        }
        val tCap0 = System.nanoTime()
        repeat(runs) {
            assertTrue(
                WjustNativeBridge.rgbaBufferToArgb(hdDirect, hdDirect.limit(), hdW, hdH, 4, hdRowStride, true, hdDst)
            )
        }
        val capMs = (System.nanoTime() - tCap0) / 1e6 / runs

        println(
            "[BENCHMARK Fase 3 HD 1080x1920] Motion: Kt=%.2fms Rs=%.2fms (%.2fx) | Hybrid: Kt=%.2fms Rs=%.2fms (%.2fx) | Total: Kt=%.2fms Rs=%.2fms (%.2fx) | RGBA->ARGB=%.2fms"
                .format(
                    ktMotionMs, rsMotionMs, ktMotionMs / rsMotionMs.coerceAtLeast(0.001),
                    ktHybridMs, rsHybridMs, ktHybridMs / rsHybridMs.coerceAtLeast(0.001),
                    ktMs, rsMs, ktMs / rsMs.coerceAtLeast(0.001),
                    capMs
                )
        )
    }
}
