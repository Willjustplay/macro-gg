package com.wjust.aiplugin

import com.example.data.AiMatchCandidate
import com.example.data.AiMatchVerdict
import com.example.data.AiPluginConfig
import com.example.data.WjaiTuning
import com.example.vision.Frame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-Kotlin Offline On-Device Vision AI Refiner & Active-vs-Disabled Button Guard.
 *
 * Combines three complementary visual descriptors over lighting-normalized 32×32 patches:
 * 1. **HOG-lite (4×4 cells × 8 unsigned gradient bins = 128-dim)** — invariant to glow, brightness,
 *    shading, and color tint changes.
 * 2. **Center-Weighted HSV Chromatic Descriptor (20-dim)** — suppresses moving/transparent background
 *    borders while preserving button/icon foreground color identity.
 * 3. **Lighting-Normalized Structural Similarity (SSIM-lite)** — verifies fine spatial layout.
 * 4. **Active-vs-Disabled Guard** — rejects grayed-out / dimmed cooldown buttons that fool grayscale NCC.
 */
object OfflineImageAiEngine {

    private const val PATCH_SIZE = 32
    private const val CELLS = 4
    private const val BINS = 8

    private data class PatchFeatures(
        val normLuma: FloatArray,
        val hog: FloatArray,
        val hsvHist: FloatArray,
        val centerSatMean: Double,
        val centerValMean: Double,
        val centerLumaStd: Double
    )

    fun evaluateCandidates(
        frame: Frame,
        templateFrame: Frame,
        candidates: List<AiMatchCandidate>,
        requestedThreshold: Double,
        config: AiPluginConfig,
        tuning: WjaiTuning = WjaiTuning()
    ): AiMatchVerdict {
        if (candidates.isEmpty()) {
            return AiMatchVerdict(
                accepted = false,
                aiScore = 0.0,
                bestX = 0,
                bestY = 0,
                width = templateFrame.width,
                height = templateFrame.height,
                reason = "Tidak ada kandidat area untuk dievaluasi AI."
            )
        }

        val tplFeat = extractFeatures(templateFrame)
        val wHog = tuning.hogWeight.toDouble().coerceAtLeast(0.05)
        val wColor = tuning.colorWeight.toDouble().coerceAtLeast(0.05)
        val wSsim = tuning.ssimWeight.toDouble().coerceAtLeast(0.05)
        val wSum = wHog + wColor + wSsim

        var bestVerdict: AiMatchVerdict? = null

        for (cand in candidates) {
            val crop = frame.crop(cand.x, cand.y, cand.width.coerceAtLeast(4), cand.height.coerceAtLeast(4))
            val candFeat = extractFeatures(crop)

            val hogSim = cosineSimilarity(tplFeat.hog, candFeat.hog).coerceIn(0.0, 1.0)
            val colorSim = cosineSimilarity(tplFeat.hsvHist, candFeat.hsvHist).coerceIn(0.0, 1.0)
            val ssimSim = normalizedCorrelation(tplFeat.normLuma, candFeat.normLuma).coerceIn(0.0, 1.0)

            // Active-vs-Disabled Button Guard (catches grayed-out / darkened cooldown buttons)
            var isDisabled = false
            var disabledReason = ""
            if (config.guardDisabledButtons) {
                val satRatio = if (tplFeat.centerSatMean > 0.01) candFeat.centerSatMean / tplFeat.centerSatMean else 1.0
                val valRatio = if (tplFeat.centerValMean > 0.01) candFeat.centerValMean / tplFeat.centerValMean else 1.0
                val stdRatio = if (tplFeat.centerLumaStd > 2.0) candFeat.centerLumaStd / tplFeat.centerLumaStd else 1.0

                if (tplFeat.centerSatMean >= 0.24 &&
                    satRatio < tuning.disabledSatRatioMin &&
                    (tplFeat.centerSatMean - candFeat.centerSatMean) >= 0.15
                ) {
                    isDisabled = true
                    disabledReason = "tombol abu-abu/non-aktif (saturasi ${(candFeat.centerSatMean * 100).toInt()}% vs ${(tplFeat.centerSatMean * 100).toInt()}%)"
                } else if (tplFeat.centerValMean >= 0.35 &&
                    valRatio < 0.56 &&
                    stdRatio < tuning.disabledContrastRatioMin
                ) {
                    isDisabled = true
                    disabledReason = "tombol redup/cooldown (kecerahan ${(candFeat.centerValMean * 100).toInt()}% vs ${(tplFeat.centerValMean * 100).toInt()}%)"
                }
            }

            val fusedScore = ((wHog * hogSim + wColor * colorSim + wSsim * ssimSim) / wSum).coerceIn(0.0, 1.0)
            val tier1Passed = cand.nccScore >= requestedThreshold
            val tier2MinScore = max(tuning.aiAcceptThreshold.toDouble(), (requestedThreshold - 0.12).coerceAtLeast(0.64))
            val accepted = when {
                isDisabled -> false
                tier1Passed -> true
                config.enhanceImageDetection -> fusedScore >= tier2MinScore && hogSim >= 0.62 && ssimSim >= 0.55
                else -> false
            }

            val reason = when {
                isDisabled -> disabledReason
                tier1Passed -> "terverifikasi aktif (HOG ${(hogSim * 100).toInt()}%, Warna ${(colorSim * 100).toInt()}%)"
                accepted -> "cocok adaptif (HOG ${(hogSim * 100).toInt()}%, Warna ${(colorSim * 100).toInt()}%, Struktur ${(ssimSim * 100).toInt()}%)"
                else -> "skor AI ${(fusedScore * 100).toInt()}% < ${(tier2MinScore * 100).toInt()}% (HOG ${(hogSim * 100).toInt()}%)"
            }

            val suggestedThreshold = if (!tier1Passed && accepted && cand.nccScore in 0.45..0.95) {
                (cand.nccScore - 0.03).toFloat().coerceIn(0.50f, 0.90f)
            } else null

            val verdict = AiMatchVerdict(
                accepted = accepted,
                aiScore = if (tier1Passed && !isDisabled) max(cand.nccScore, fusedScore) else fusedScore,
                bestX = cand.x,
                bestY = cand.y,
                width = cand.width,
                height = cand.height,
                isDisabledButton = isDisabled,
                reason = reason,
                suggestedThreshold = suggestedThreshold,
                fromAiEngine = true
            )

            val prev = bestVerdict
            if (prev == null ||
                (verdict.accepted && !prev.accepted) ||
                (verdict.accepted == prev.accepted && verdict.aiScore > prev.aiScore)
            ) {
                bestVerdict = verdict
            }
        }

        return bestVerdict!!
    }

    private fun extractFeatures(src: Frame): PatchFeatures {
        val patch = resampleToPatch(src, PATCH_SIZE)
        val n = PATCH_SIZE * PATCH_SIZE
        val luma = FloatArray(n)
        val hsvHist = FloatArray(20) // 12 hue + 4 sat + 4 val

        var lumaSum = 0.0
        var cSatSum = 0.0
        var cValSum = 0.0
        var cLumaSum = 0.0
        var cLumaSqSum = 0.0
        var cCount = 0

        val cMin = PATCH_SIZE / 6
        val cMax = PATCH_SIZE - cMin

        for (y in 0 until PATCH_SIZE) {
            val dy = (y - (PATCH_SIZE - 1) * 0.5f) / (PATCH_SIZE * 0.5f)
            for (x in 0 until PATCH_SIZE) {
                val dx = (x - (PATCH_SIZE - 1) * 0.5f) / (PATCH_SIZE * 0.5f)
                val distSq = dx * dx + dy * dy
                val centerWeight = if (distSq <= 0.55f) 1.0f else 0.28f

                val idx = y * PATCH_SIZE + x
                val argb = patch[idx]
                val r = ((argb shr 16) and 0xFF) / 255f
                val g = ((argb shr 8) and 0xFF) / 255f
                val b = (argb and 0xFF) / 255f

                val lum = (r * 0.299f + g * 0.587f + b * 0.114f) * 255f
                luma[idx] = lum
                lumaSum += lum

                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val delta = maxC - minC
                val sat = if (maxC > 1e-4f) delta / maxC else 0f
                val value = maxC

                if (x in cMin until cMax && y in cMin until cMax) {
                    cSatSum += sat
                    cValSum += value
                    cLumaSum += lum
                    cLumaSqSum += lum * lum
                    cCount++
                }

                // Hue bin only weighted when chromatic enough
                if (sat >= 0.14f && delta > 1e-4f) {
                    var hue = when (maxC) {
                        r -> ((g - b) / delta) % 6f
                        g -> (b - r) / delta + 2f
                        else -> (r - g) / delta + 4f
                    }
                    if (hue < 0f) hue += 6f
                    val hBin = ((hue / 6f) * 12f).toInt().coerceIn(0, 11)
                    hsvHist[hBin] += centerWeight * (0.4f + sat)
                }
                val sBin = (sat * 4f).toInt().coerceIn(0, 3)
                val vBin = (value * 4f).toInt().coerceIn(0, 3)
                hsvHist[12 + sBin] += centerWeight * 0.45f
                hsvHist[16 + vBin] += centerWeight * 0.35f
            }
        }

        // Zero-mean, unit-variance luminance patch (lighting & glow invariant)
        val meanL = (lumaSum / n).toFloat()
        var varL = 0.0
        for (i in 0 until n) {
            val d = luma[i] - meanL
            varL += d * d
        }
        val stdL = sqrt(varL / n).toFloat().coerceAtLeast(1e-3f)
        val normLuma = FloatArray(n) { i -> (luma[i] - meanL) / stdL }

        // HOG-lite over 4×4 cells × 8 unsigned orientation bins (0..180 deg)
        val hog = FloatArray(CELLS * CELLS * BINS)
        val cellSize = PATCH_SIZE / CELLS
        for (y in 1 until PATCH_SIZE - 1) {
            val cy = (y / cellSize).coerceIn(0, CELLS - 1)
            for (x in 1 until PATCH_SIZE - 1) {
                val cx = (x / cellSize).coerceIn(0, CELLS - 1)
                val gx = luma[y * PATCH_SIZE + (x + 1)] - luma[y * PATCH_SIZE + (x - 1)]
                val gy = luma[(y + 1) * PATCH_SIZE + x] - luma[(y - 1) * PATCH_SIZE + x]
                val mag = hypot(gx.toDouble(), gy.toDouble()).toFloat()
                if (mag < 1.5f) continue
                var angle = atan2(gy.toDouble(), gx.toDouble())
                if (angle < 0.0) angle += PI
                val bin = ((angle / PI) * BINS).toInt().coerceIn(0, BINS - 1)
                hog[(cy * CELLS + cx) * BINS + bin] += mag
            }
        }
        // Per-cell L2 normalization for local lighting/glow invariance
        for (cell in 0 until CELLS * CELLS) {
            val off = cell * BINS
            var sq = 0.0
            for (b in 0 until BINS) sq += hog[off + b] * hog[off + b]
            val inv = (1.0 / sqrt(sq + 1e-4)).toFloat()
            for (b in 0 until BINS) hog[off + b] *= inv
        }

        val cDenom = cCount.coerceAtLeast(1).toDouble()
        val cMeanL = cLumaSum / cDenom
        val cVarL = (cLumaSqSum / cDenom - cMeanL * cMeanL).coerceAtLeast(0.0)

        return PatchFeatures(
            normLuma = normLuma,
            hog = hog,
            hsvHist = hsvHist,
            centerSatMean = cSatSum / cDenom,
            centerValMean = cValSum / cDenom,
            centerLumaStd = sqrt(cVarL)
        )
    }

    private fun resampleToPatch(src: Frame, size: Int): IntArray {
        val out = IntArray(size * size)
        val sw = src.width
        val sh = src.height
        val px = src.pixels
        if (sw == size && sh == size) {
            System.arraycopy(px, 0, out, 0, out.size)
            return out
        }
        val xScale = (sw - 1).coerceAtLeast(0).toFloat() / (size - 1).coerceAtLeast(1).toFloat()
        val yScale = (sh - 1).coerceAtLeast(0).toFloat() / (size - 1).coerceAtLeast(1).toFloat()
        for (y in 0 until size) {
            val fy = y * yScale
            val y0 = fy.toInt().coerceIn(0, sh - 1)
            val y1 = (y0 + 1).coerceIn(0, sh - 1)
            val wy = fy - y0
            val r0 = y0 * sw
            val r1 = y1 * sw
            for (x in 0 until size) {
                val fx = x * xScale
                val x0 = fx.toInt().coerceIn(0, sw - 1)
                val x1 = (x0 + 1).coerceIn(0, sw - 1)
                val wx = fx - x0
                val c00 = px[r0 + x0]
                val c10 = px[r0 + x1]
                val c01 = px[r1 + x0]
                val c11 = px[r1 + x1]
                val r = bilerp((c00 shr 16) and 0xFF, (c10 shr 16) and 0xFF, (c01 shr 16) and 0xFF, (c11 shr 16) and 0xFF, wx, wy)
                val g = bilerp((c00 shr 8) and 0xFF, (c10 shr 8) and 0xFF, (c01 shr 8) and 0xFF, (c11 shr 8) and 0xFF, wx, wy)
                val b = bilerp(c00 and 0xFF, c10 and 0xFF, c01 and 0xFF, c11 and 0xFF, wx, wy)
                out[y * size + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return out
    }

    private fun bilerp(c00: Int, c10: Int, c01: Int, c11: Int, wx: Float, wy: Float): Int {
        val top = c00 + (c10 - c00) * wx
        val bot = c01 + (c11 - c01) * wx
        return (top + (bot - top) * wy).toInt().coerceIn(0, 255)
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Double {
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        val len = min(a.size, b.size)
        for (i in 0 until len) {
            val av = a[i].toDouble()
            val bv = b[i].toDouble()
            dot += av * bv
            na += av * av
            nb += bv * bv
        }
        if (na <= 1e-8 || nb <= 1e-8) return 0.0
        return dot / (sqrt(na) * sqrt(nb))
    }

    private fun normalizedCorrelation(a: FloatArray, b: FloatArray): Double {
        // Maps Pearson correlation [-1, 1] -> [0, 1] with emphasis on center pixels
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (y in 0 until PATCH_SIZE) {
            val dy = (y - (PATCH_SIZE - 1) * 0.5) / (PATCH_SIZE * 0.5)
            for (x in 0 until PATCH_SIZE) {
                val dx = (x - (PATCH_SIZE - 1) * 0.5) / (PATCH_SIZE * 0.5)
                val w = if (dx * dx + dy * dy <= 0.60) 1.0 else 0.35
                val idx = y * PATCH_SIZE + x
                val av = a[idx].toDouble()
                val bv = b[idx].toDouble()
                dot += w * av * bv
                na += w * av * av
                nb += w * bv * bv
            }
        }
        if (na <= 1e-8 || nb <= 1e-8) return 0.0
        val corr = (dot / (sqrt(na) * sqrt(nb))).coerceIn(-1.0, 1.0)
        return ((corr + 1.0) * 0.5).coerceIn(0.0, 1.0)
    }
}
