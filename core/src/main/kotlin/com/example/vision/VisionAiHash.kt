package com.example.vision

import kotlin.math.abs

/**
 * Ultra-fast perceptual hashing (`dHash 64-bit`) and solid-screen freeze detector (< 1 ms per frame).
 * Used for Visual Deadlock and Screen Freeze detection without allocating temporary bitmaps.
 */
object VisionAiHash {

    /**
     * Computes a 64-bit horizontal-gradient perceptual hash (9×8 sampled luminance grid).
     * Robust to minor sub-pixel jitter, FPS counter flickers, and brightness shifts.
     */
    fun dHash64(frame: Frame): Long {
        com.example.nativecore.WjustNativeBridge.dHash64(frame.pixels, frame.width, frame.height)?.let { return it }
        return dHash64Kotlin(frame)
    }

    internal fun dHash64Kotlin(frame: Frame): Long {
        val w = frame.width
        val h = frame.height
        val pixels = frame.pixels
        // Sample interior 88% to avoid status bar clock / battery ticks causing false diffs
        val startX = (w * 0.06f).toInt().coerceIn(0, (w - 1).coerceAtLeast(0))
        val endX = (w * 0.94f).toInt().coerceIn(startX + 1, w)
        val startY = (h * 0.06f).toInt().coerceIn(0, (h - 1).coerceAtLeast(0))
        val endY = (h * 0.94f).toInt().coerceIn(startY + 1, h)
        val spanW = (endX - startX).coerceAtLeast(1)
        val spanH = (endY - startY).coerceAtLeast(1)

        var hash = 0L
        var bit = 0
        for (row in 0 until 8) {
            val y = (startY + ((row + 0.5f) * spanH / 8f).toInt()).coerceIn(0, h - 1)
            val rowOff = y * w
            var prevLuma = lumaAt(pixels[rowOff + (startX + (0.5f * spanW / 9f).toInt()).coerceIn(0, w - 1)])
            for (col in 1 until 9) {
                val x = (startX + ((col + 0.5f) * spanW / 9f).toInt()).coerceIn(0, w - 1)
                val curLuma = lumaAt(pixels[rowOff + x])
                if (curLuma > prevLuma) {
                    hash = hash or (1L shl bit)
                }
                prevLuma = curLuma
                bit++
            }
        }
        return hash
    }

    /** Number of differing bits (0..64) between two 64-bit hashes. */
    fun hammingDistance(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /**
     * Returns true when the screen interior is effectively a single solid color (e.g., black loading/freeze
     * or white crash screen) based on a fast 16×16 interior grid sample.
     */
    fun isSolidFreezeScreen(frame: Frame, maxAvgDeviation: Double = 4.5): Boolean {
        com.example.nativecore.WjustNativeBridge
            .isSolidFreezeScreen(frame.pixels, frame.width, frame.height, maxAvgDeviation)
            ?.let { return it }
        return isSolidFreezeScreenKotlin(frame, maxAvgDeviation)
    }

    internal fun isSolidFreezeScreenKotlin(frame: Frame, maxAvgDeviation: Double = 4.5): Boolean {
        val w = frame.width
        val h = frame.height
        val pixels = frame.pixels
        val startX = (w * 0.08f).toInt().coerceIn(0, (w - 1).coerceAtLeast(0))
        val endX = (w * 0.92f).toInt().coerceIn(startX + 1, w)
        val startY = (h * 0.08f).toInt().coerceIn(0, (h - 1).coerceAtLeast(0))
        val endY = (h * 0.92f).toInt().coerceIn(startY + 1, h)
        val spanW = (endX - startX).coerceAtLeast(1)
        val spanH = (endY - startY).coerceAtLeast(1)

        val samples = IntArray(256)
        var sum = 0L
        var idx = 0
        for (r in 0 until 16) {
            val y = (startY + ((r + 0.5f) * spanH / 16f).toInt()).coerceIn(0, h - 1)
            val rowOff = y * w
            for (c in 0 until 16) {
                val x = (startX + ((c + 0.5f) * spanW / 16f).toInt()).coerceIn(0, w - 1)
                val lum = lumaAt(pixels[rowOff + x])
                samples[idx++] = lum
                sum += lum
            }
        }
        val mean = sum.toDouble() / samples.size.toDouble()
        var absDev = 0.0
        for (lum in samples) {
            absDev += abs(lum - mean)
        }
        return (absDev / samples.size.toDouble()) <= maxAvgDeviation
    }

    private fun lumaAt(argb: Int): Int {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (r * 299 + g * 587 + b * 114) / 1000
    }
}
