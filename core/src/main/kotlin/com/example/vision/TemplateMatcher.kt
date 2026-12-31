package com.example.vision

import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Controls how strictly [TemplateMatcher] verifies image shape (edges/contours) and image color (RGB/chromaticity).
 */
enum class TemplateMatchMode {
    /**
     * Default balanced mode: verifies BOTH fine shape/edge contours AND true chromatic RGB color fidelity.
     * Rejects wrong-color decoys (e.g. red vs green button, grayed-out disabled button, dimmed cooldown)
     * and wrong-shape decoys while tolerating normal ±15-22 brightness shifts & multi-scale resampling.
     */
    SHAPE_AND_COLOR,

    /**
     * Strict precision mode: tighter shape-edge alignment, tighter RGB/chroma tolerance, and stricter
     * luminance/contrast verification (distinguishes subtle color shades & minor glyph/icon differences).
     */
    STRICT,

    /**
     * Shape-only mode: verifies grayscale intensity + Sobel edge/gradient structure while ignoring
     * color hue/tint shifts (ideal when icons are dynamically recolored by lighting or team tints).
     */
    SHAPE_ONLY
}

/** Single-channel projection used during coarse-to-fine NCC search (auto-selects opponent chroma on isoluminant icons). */
internal enum class SearchChannel {
    LUMA,
    OPPONENT_RG,
    OPPONENT_YB
}

/** Immutable ARGB pixel buffer (row-major). Pure Kotlin so it can be unit-tested on the JVM. */
class Frame(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(width > 0 && height > 0 && pixels.size >= width * height) { "Invalid frame ${width}x$height" }
    }

    @Volatile
    private var coarseCache: ConcurrentHashMap<String, GrayImage>? = null

    fun argbAt(x: Int, y: Int): Int = pixels[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)]

    /**
     * Caches downsampled grayscale projections per (region, factor) on this [Frame] so checking
     * multiple templates or scale probes on the same screenshot avoids redundant full-screen downsampling.
     */
    fun cachedDownsampledGray(left: Int, top: Int, w: Int, h: Int, factor: Int): GrayImage =
        cachedDownsampledChannel(left, top, w, h, factor, SearchChannel.LUMA)

    internal fun cachedDownsampledChannel(
        left: Int,
        top: Int,
        w: Int,
        h: Int,
        factor: Int,
        channel: SearchChannel
    ): GrayImage {
        val map = coarseCache ?: synchronized(this) {
            coarseCache ?: ConcurrentHashMap<String, GrayImage>(4).also { coarseCache = it }
        }
        val prefix = if (channel == SearchChannel.LUMA) "$left,$top,$w,$h" else "${channel.ordinal}:$left,$top,$w,$h"
        val key = "$prefix,$factor"
        map[key]?.let { return it }
        val computed = when {
            factor == 8 -> map["$prefix,4"]?.downsample(2)
                ?: GrayImage.fromFrameChannelDownsampled(this, left, top, w, h, factor, channel)
            factor == 4 -> map["$prefix,2"]?.downsample(2)
                ?: GrayImage.fromFrameChannelDownsampled(this, left, top, w, h, factor, channel)
            else -> GrayImage.fromFrameChannelDownsampled(this, left, top, w, h, factor, channel)
        }
        if (map.size < 24) {
            map.putIfAbsent(key, computed)
        }
        return computed
    }

    /** Clears cached downsampled projections if [pixels] was mutated in place (e.g. in tests). */
    fun invalidateCache() {
        coarseCache?.clear()
    }

    fun crop(left: Int, top: Int, w: Int, h: Int): Frame {
        val l = left.coerceIn(0, width - 1)
        val t = top.coerceIn(0, height - 1)
        val cw = w.coerceIn(1, width - l)
        val ch = h.coerceIn(1, height - t)
        val out = IntArray(cw * ch)
        for (row in 0 until ch) {
            System.arraycopy(pixels, (t + row) * width + l, out, row * cw, cw)
        }
        return Frame(cw, ch, out)
    }

    /** Center-aligned bilinear RGB resize preserving color fidelity for scaled template variants. */
    fun resizeBilinear(newWidth: Int, newHeight: Int): Frame {
        val nw = newWidth.coerceAtLeast(1)
        val nh = newHeight.coerceAtLeast(1)
        if (nw == width && nh == height) return this
        val out = IntArray(nw * nh)
        val xRatio = width.toFloat() / nw.toFloat()
        val yRatio = height.toFloat() / nh.toFloat()
        val maxSrcX = (width - 1).toFloat()
        val maxSrcY = (height - 1).toFloat()
        for (y in 0 until nh) {
            val srcY = ((y + 0.5f) * yRatio - 0.5f).coerceIn(0f, maxSrcY)
            val y0 = srcY.toInt()
            val y1 = min(y0 + 1, height - 1)
            val wy = srcY - y0
            val iwy = 1f - wy
            val row0 = y0 * width
            val row1 = y1 * width
            val dstRow = y * nw
            for (x in 0 until nw) {
                val srcX = ((x + 0.5f) * xRatio - 0.5f).coerceIn(0f, maxSrcX)
                val x0 = srcX.toInt()
                val x1 = min(x0 + 1, width - 1)
                val wx = srcX - x0
                val iwx = 1f - wx
                val w00 = iwx * iwy
                val w10 = wx * iwy
                val w01 = iwx * wy
                val w11 = wx * wy
                val p00 = pixels[row0 + x0]
                val p10 = pixels[row0 + x1]
                val p01 = pixels[row1 + x0]
                val p11 = pixels[row1 + x1]
                val r = (((p00 shr 16) and 0xFF) * w00 + ((p10 shr 16) and 0xFF) * w10 +
                    ((p01 shr 16) and 0xFF) * w01 + ((p11 shr 16) and 0xFF) * w11).roundToInt().coerceIn(0, 255)
                val g = (((p00 shr 8) and 0xFF) * w00 + ((p10 shr 8) and 0xFF) * w10 +
                    ((p01 shr 8) and 0xFF) * w01 + ((p11 shr 8) and 0xFF) * w11).roundToInt().coerceIn(0, 255)
                val b = ((p00 and 0xFF) * w00 + (p10 and 0xFF) * w10 +
                    (p01 and 0xFF) * w01 + (p11 and 0xFF) * w11).roundToInt().coerceIn(0, 255)
                out[dstRow + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Frame(nw, nh, out)
    }

    /** Horizontally mirrored copy preserving RGB color channels for flipped templates. */
    fun flipHorizontal(): Frame {
        val out = IntArray(width * height)
        for (y in 0 until height) {
            val rowOff = y * width
            for (x in 0 until width) {
                out[rowOff + x] = pixels[rowOff + (width - 1 - x)]
            }
        }
        return Frame(width, height, out)
    }
}

/**
 * Triple-buffered reusable ARGB pixel pool to avoid multi-megabyte IntArray GC churn during
 * high-FPS (30-60 FPS) desktop screen capture & moving-troop tracking.
 */
class ReusableFramePool(private val slots: Int = 3) {
    private val buffers = Array<IntArray?>(slots.coerceAtLeast(2)) { null }
    private var cursor = 0

    @Synchronized
    fun acquire(pixelCount: Int): IntArray {
        val idx = cursor
        cursor = (cursor + 1) % buffers.size
        val existing = buffers[idx]
        if (existing != null && existing.size == pixelCount) {
            return existing
        }
        val fresh = IntArray(pixelCount)
        buffers[idx] = fresh
        return fresh
    }
}

/** Single-channel float image. */
class GrayImage(val width: Int, val height: Int, val data: FloatArray) {
    operator fun get(x: Int, y: Int): Float = data[y * width + x]

    companion object {
        fun fromFrame(frame: Frame, left: Int = 0, top: Int = 0, w: Int = frame.width, h: Int = frame.height): GrayImage =
            fromFrameChannel(frame, left, top, w, h, SearchChannel.LUMA)

        internal fun fromFrameChannel(
            frame: Frame,
            left: Int = 0,
            top: Int = 0,
            w: Int = frame.width,
            h: Int = frame.height,
            channel: SearchChannel
        ): GrayImage {
            if (w > 0 && h > 0) {
                com.example.nativecore.WjustNativeBridge.frameChannelDownsampled(
                    pixels = frame.pixels,
                    fw = frame.width,
                    fh = frame.height,
                    left = left,
                    top = top,
                    w = w,
                    h = h,
                    factor = 1,
                    channelOrdinal = channel.ordinal
                )?.let { data ->
                    if (data.size == w * h) return GrayImage(w, h, data)
                }
            }
            return fromFrameChannelKotlin(frame, left, top, w, h, channel)
        }

        internal fun fromFrameChannelKotlin(
            frame: Frame,
            left: Int = 0,
            top: Int = 0,
            w: Int = frame.width,
            h: Int = frame.height,
            channel: SearchChannel
        ): GrayImage {
            val out = FloatArray(w * h)
            val src = frame.pixels
            val fw = frame.width
            when (channel) {
                SearchChannel.LUMA -> {
                    for (y in 0 until h) {
                        var si = (top + y) * fw + left
                        var di = y * w
                        for (x in 0 until w) {
                            val p = src[si++]
                            out[di++] = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000f
                        }
                    }
                }
                SearchChannel.OPPONENT_RG -> {
                    for (y in 0 until h) {
                        var si = (top + y) * fw + left
                        var di = y * w
                        for (x in 0 until w) {
                            val p = src[si++]
                            val r = (p shr 16) and 0xFF
                            val g = (p shr 8) and 0xFF
                            out[di++] = (r - g) * 0.5f + 127.5f
                        }
                    }
                }
                SearchChannel.OPPONENT_YB -> {
                    for (y in 0 until h) {
                        var si = (top + y) * fw + left
                        var di = y * w
                        for (x in 0 until w) {
                            val p = src[si++]
                            val r = (p shr 16) and 0xFF
                            val g = (p shr 8) and 0xFF
                            val b = p and 0xFF
                            out[di++] = ((r + g) * 0.5f - b) * 0.5f + 127.5f
                        }
                    }
                }
            }
            return GrayImage(w, h, out)
        }

        /**
         * Directly converts & box-downsamples a region of [frame] by power-of-2 [factor] in a single pass,
         * avoiding a full-resolution ~10 MB FloatArray allocation when scanning for an absent template.
         */
        fun fromFrameDownsampled(
            frame: Frame,
            left: Int,
            top: Int,
            w: Int,
            h: Int,
            factor: Int
        ): GrayImage = fromFrameChannelDownsampled(frame, left, top, w, h, factor, SearchChannel.LUMA)

        internal fun fromFrameChannelDownsampled(
            frame: Frame,
            left: Int,
            top: Int,
            w: Int,
            h: Int,
            factor: Int,
            channel: SearchChannel
        ): GrayImage {
            if (factor <= 1) return fromFrameChannel(frame, left, top, w, h, channel)
            val nw = max(1, w / factor)
            val nh = max(1, h / factor)
            com.example.nativecore.WjustNativeBridge.frameChannelDownsampled(
                pixels = frame.pixels,
                fw = frame.width,
                fh = frame.height,
                left = left,
                top = top,
                w = w,
                h = h,
                factor = factor,
                channelOrdinal = channel.ordinal
            )?.let { data ->
                if (data.size == nw * nh) return GrayImage(nw, nh, data)
            }
            return fromFrameChannelDownsampledKotlin(frame, left, top, w, h, factor, channel)
        }

        internal fun fromFrameChannelDownsampledKotlin(
            frame: Frame,
            left: Int,
            top: Int,
            w: Int,
            h: Int,
            factor: Int,
            channel: SearchChannel
        ): GrayImage {
            if (factor <= 1) return fromFrameChannelKotlin(frame, left, top, w, h, channel)
            val nw = max(1, w / factor)
            val nh = max(1, h / factor)
            val out = FloatArray(nw * nh)
            val src = frame.pixels
            val fw = frame.width
            val area = (factor * factor).toFloat()
            when (channel) {
                SearchChannel.LUMA -> {
                    val inv = 1f / (1000f * area)
                    for (y in 0 until nh) {
                        val baseY = top + y * factor
                        val rowOut = y * nw
                        for (x in 0 until nw) {
                            val baseX = left + x * factor
                            var sum = 0
                            for (dy in 0 until factor) {
                                var si = (baseY + dy) * fw + baseX
                                for (dx in 0 until factor) {
                                    val p = src[si++]
                                    sum += ((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114
                                }
                            }
                            out[rowOut + x] = sum * inv
                        }
                    }
                }
                SearchChannel.OPPONENT_RG -> {
                    val inv = 0.5f / area
                    for (y in 0 until nh) {
                        val baseY = top + y * factor
                        val rowOut = y * nw
                        for (x in 0 until nw) {
                            val baseX = left + x * factor
                            var sum = 0
                            for (dy in 0 until factor) {
                                var si = (baseY + dy) * fw + baseX
                                for (dx in 0 until factor) {
                                    val p = src[si++]
                                    sum += ((p shr 16) and 0xFF) - ((p shr 8) and 0xFF)
                                }
                            }
                            out[rowOut + x] = sum * inv + 127.5f
                        }
                    }
                }
                SearchChannel.OPPONENT_YB -> {
                    val inv = 0.25f / area
                    for (y in 0 until nh) {
                        val baseY = top + y * factor
                        val rowOut = y * nw
                        for (x in 0 until nw) {
                            val baseX = left + x * factor
                            var sum = 0
                            for (dy in 0 until factor) {
                                var si = (baseY + dy) * fw + baseX
                                for (dx in 0 until factor) {
                                    val p = src[si++]
                                    sum += ((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) - 2 * (p and 0xFF)
                                }
                            }
                            out[rowOut + x] = sum * inv + 127.5f
                        }
                    }
                }
            }
            return GrayImage(nw, nh, out)
        }
    }

    /** Box-filter downsample by power-of-2 integer [factor]. */
    fun downsample(factor: Int): GrayImage {
        if (factor <= 1) return this
        val nw = max(1, width / factor)
        val nh = max(1, height / factor)
        val out = FloatArray(nw * nh)
        val inv = 1f / (factor * factor)
        for (y in 0 until nh) {
            val sy = y * factor
            for (x in 0 until nw) {
                val sx = x * factor
                var s = 0f
                for (dy in 0 until factor) {
                    var idx = (sy + dy) * width + sx
                    for (dx in 0 until factor) s += data[idx++]
                }
                out[y * nw + x] = s * inv
            }
        }
        return GrayImage(nw, nh, out)
    }

    /** Center-aligned bilinear resize for cross-resolution template auto-scaling. */
    fun resizeBilinear(newWidth: Int, newHeight: Int): GrayImage {
        val nw = newWidth.coerceAtLeast(1)
        val nh = newHeight.coerceAtLeast(1)
        if (nw == width && nh == height) return this
        val out = FloatArray(nw * nh)
        val xRatio = width.toFloat() / nw.toFloat()
        val yRatio = height.toFloat() / nh.toFloat()
        val maxSrcX = (width - 1).toFloat()
        val maxSrcY = (height - 1).toFloat()
        for (y in 0 until nh) {
            val srcY = ((y + 0.5f) * yRatio - 0.5f).coerceIn(0f, maxSrcY)
            val y0 = srcY.toInt()
            val y1 = min(y0 + 1, height - 1)
            val wy = srcY - y0
            val row0 = y0 * width
            val row1 = y1 * width
            val dstRow = y * nw
            for (x in 0 until nw) {
                val srcX = ((x + 0.5f) * xRatio - 0.5f).coerceIn(0f, maxSrcX)
                val x0 = srcX.toInt()
                val x1 = min(x0 + 1, width - 1)
                val wx = srcX - x0
                val v00 = data[row0 + x0]
                val v10 = data[row0 + x1]
                val v01 = data[row1 + x0]
                val v11 = data[row1 + x1]
                val top = v00 + (v10 - v00) * wx
                val bot = v01 + (v11 - v01) * wx
                out[dstRow + x] = top + (bot - top) * wy
            }
        }
        return GrayImage(nw, nh, out)
    }

    fun crop(left: Int, top: Int, w: Int, h: Int): GrayImage {
        val out = FloatArray(w * h)
        for (row in 0 until h) System.arraycopy(data, (top + row) * width + left, out, row * w, w)
        return GrayImage(w, h, out)
    }

    /** Horizontally mirrored copy (left <-> right) for matching moving characters that turn around. */
    fun flipHorizontal(): GrayImage {
        val out = FloatArray(width * height)
        for (y in 0 until height) {
            val rowOff = y * width
            for (x in 0 until width) {
                out[rowOff + x] = data[rowOff + (width - 1 - x)]
            }
        }
        return GrayImage(width, height, out)
    }
}

data class MatchResult(
    /** Top-left corner of the match in screen pixels. */
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    /** Normalized cross-correlation similarity, 0..1. */
    val score: Double
) {
    val centerX: Int get() = x + width / 2
    val centerY: Int get() = y + height / 2
}

data class SearchOutcome(
    val match: MatchResult?,
    val bestScore: Double
)

data class MultiScaleOutcome(
    val match: MatchResult?,
    val bestScore: Double,
    val bestScale: Double
)

/**
 * Lazily precomputed compact shape (3×3 Sobel oriented gradients) + spatial RGB/opponent-chroma
 * signature cached once per [PreparedTemplate] for sub-millisecond full-resolution verification.
 */
internal class ShapeColorProfile(gray: GrayImage, colorFrame: Frame?) {
    val width: Int = gray.width
    val height: Int = gray.height
    val hasColor: Boolean = colorFrame != null && colorFrame.width == width && colorFrame.height == height

    /** Box-averaging stride keeping verification grid <= ~56px on the longest side (~0.02-0.04ms per candidate). */
    val stride: Int = run {
        val longest = max(width, height)
        when {
            longest <= 52 -> 1
            longest <= 112 -> 2
            longest <= 168 -> 3
            else -> 4
        }
    }
    val pw: Int = if (stride == 1) width else max(1, width / stride)
    val ph: Int = if (stride == 1) height else max(1, height / stride)
    val n: Int = pw * ph

    val tLuma = FloatArray(n)
    val tR: FloatArray? = if (hasColor) FloatArray(n) else null
    val tG: FloatArray? = if (hasColor) FloatArray(n) else null
    val tB: FloatArray? = if (hasColor) FloatArray(n) else null
    val tRg: FloatArray? = if (hasColor) FloatArray(n) else null
    val tYb: FloatArray? = if (hasColor) FloatArray(n) else null
    val tChromaMag: FloatArray? = if (hasColor) FloatArray(n) else null

    val lumaStd: Double
    val preferredColorChannel: SearchChannel

    // 3×3 Sobel gradients on inner (pw-2) × (ph-2) grid
    val gradW: Int = max(0, pw - 2)
    val gradH: Int = max(0, ph - 2)
    val gradCount: Int = gradW * gradH
    val tGrayGx = FloatArray(gradCount)
    val tGrayGy = FloatArray(gradCount)
    val tGrayGradEnergy: Double

    // 6-channel RGB 3×3 Sobel gradients (Rx, Ry, Gx, Gy, Bx, By) when colorFrame is present
    val tRgbGrad: FloatArray? = if (hasColor && gradCount > 0) FloatArray(gradCount * 6) else null
    val tRgbGradEnergy: Double

    /** 3×3 cell average (R, G, B) = 27 floats for 5µs color-aware coarse peak pre-ranking. */
    val coarseCellsRgb: FloatArray? = if (hasColor) FloatArray(27) else null

    init {
        val invArea = 1f / (stride * stride)
        var lSum = 0.0
        var lSq = 0.0
        var rgSum = 0.0
        var rgSq = 0.0
        var ybSum = 0.0
        var ybSq = 0.0

        if (hasColor && colorFrame != null) {
            val px = colorFrame.pixels
            val tr = tR!!
            val tg = tG!!
            val tb = tB!!
            val trg = tRg!!
            val tyb = tYb!!
            val tcm = tChromaMag!!
            for (gy in 0 until ph) {
                val baseY = gy * stride
                val dstRow = gy * pw
                for (gx in 0 until pw) {
                    val baseX = gx * stride
                    val r: Float
                    val g: Float
                    val b: Float
                    if (stride == 1) {
                        val p = px[baseY * width + baseX]
                        r = ((p shr 16) and 0xFF).toFloat()
                        g = ((p shr 8) and 0xFF).toFloat()
                        b = (p and 0xFF).toFloat()
                    } else {
                        var sr = 0
                        var sg = 0
                        var sb = 0
                        for (dy in 0 until stride) {
                            var si = (baseY + dy) * width + baseX
                            for (dx in 0 until stride) {
                                val p = px[si++]
                                sr += (p shr 16) and 0xFF
                                sg += (p shr 8) and 0xFF
                                sb += p and 0xFF
                            }
                        }
                        r = sr * invArea
                        g = sg * invArea
                        b = sb * invArea
                    }
                    val idx = dstRow + gx
                    tr[idx] = r
                    tg[idx] = g
                    tb[idx] = b
                    val lum = (r * 0.299f + g * 0.587f + b * 0.114f)
                    tLuma[idx] = lum
                    val rg = r - g
                    val yb = 0.5f * (r + g) - b
                    trg[idx] = rg
                    tyb[idx] = yb
                    tcm[idx] = sqrt(rg * rg + yb * yb)

                    lSum += lum; lSq += lum * lum
                    rgSum += rg; rgSq += rg * rg
                    ybSum += yb; ybSq += yb * yb
                }
            }
            // Build 3×3 spatial color cells over the compact grid
            val cells = coarseCellsRgb!!
            for (cy in 0 until 3) {
                val y0 = (cy * ph) / 3
                val y1 = max(y0 + 1, ((cy + 1) * ph) / 3).coerceAtMost(ph)
                for (cx in 0 until 3) {
                    val x0 = (cx * pw) / 3
                    val x1 = max(x0 + 1, ((cx + 1) * pw) / 3).coerceAtMost(pw)
                    var sr = 0f
                    var sg = 0f
                    var sb = 0f
                    var cnt = 0
                    for (yy in y0 until y1) {
                        val ro = yy * pw
                        for (xx in x0 until x1) {
                            val idx = ro + xx
                            sr += tr[idx]
                            sg += tg[idx]
                            sb += tb[idx]
                            cnt++
                        }
                    }
                    val cIdx = (cy * 3 + cx) * 3
                    if (cnt > 0) {
                        cells[cIdx] = sr / cnt
                        cells[cIdx + 1] = sg / cnt
                        cells[cIdx + 2] = sb / cnt
                    }
                }
            }
        } else {
            val gData = gray.data
            for (gy in 0 until ph) {
                val baseY = gy * stride
                val dstRow = gy * pw
                for (gx in 0 until pw) {
                    val baseX = gx * stride
                    val lum = if (stride == 1) {
                        gData[baseY * width + baseX]
                    } else {
                        var s = 0f
                        for (dy in 0 until stride) {
                            var si = (baseY + dy) * width + baseX
                            for (dx in 0 until stride) s += gData[si++]
                        }
                        s * invArea
                    }
                    tLuma[dstRow + gx] = lum
                    lSum += lum; lSq += lum * lum
                }
            }
        }

        val invN = 1.0 / n.coerceAtLeast(1)
        val lMean = lSum * invN
        lumaStd = sqrt((lSq * invN - lMean * lMean).coerceAtLeast(0.0))

        preferredColorChannel = if (hasColor) {
            val rgMean = rgSum * invN
            val ybMean = ybSum * invN
            val rgStd = sqrt((rgSq * invN - rgMean * rgMean).coerceAtLeast(0.0))
            val ybStd = sqrt((ybSq * invN - ybMean * ybMean).coerceAtLeast(0.0))
            val bestChromaStd = max(rgStd, ybStd)
            if (lumaStd < 12.0 && bestChromaStd >= max(16.0, lumaStd * 1.6)) {
                if (rgStd >= ybStd) SearchChannel.OPPONENT_RG else SearchChannel.OPPONENT_YB
            } else {
                SearchChannel.LUMA
            }
        } else {
            SearchChannel.LUMA
        }

        // Precompute 3×3 Sobel gradients on luma (for SHAPE_ONLY) and RGB (for SHAPE_AND_COLOR / STRICT)
        var gEnergy = 0.0
        var rgbEnergy = 0.0
        if (gradCount > 0) {
            val rgbOut = tRgbGrad
            val tr = tR
            val tg = tG
            val tb = tB
            var gi = 0
            for (y in 1 until ph - 1) {
                val rPrev = (y - 1) * pw
                val rCurr = y * pw
                val rNext = (y + 1) * pw
                for (x in 1 until pw - 1) {
                    val lgx = (tLuma[rPrev + x + 1] + 2f * tLuma[rCurr + x + 1] + tLuma[rNext + x + 1]) -
                        (tLuma[rPrev + x - 1] + 2f * tLuma[rCurr + x - 1] + tLuma[rNext + x - 1])
                    val lgy = (tLuma[rNext + x - 1] + 2f * tLuma[rNext + x] + tLuma[rNext + x + 1]) -
                        (tLuma[rPrev + x - 1] + 2f * tLuma[rPrev + x] + tLuma[rPrev + x + 1])
                    tGrayGx[gi] = lgx
                    tGrayGy[gi] = lgy
                    gEnergy += lgx.toDouble() * lgx + lgy.toDouble() * lgy

                    if (rgbOut != null && tr != null && tg != null && tb != null) {
                        val rx = (tr[rPrev + x + 1] + 2f * tr[rCurr + x + 1] + tr[rNext + x + 1]) -
                            (tr[rPrev + x - 1] + 2f * tr[rCurr + x - 1] + tr[rNext + x - 1])
                        val ry = (tr[rNext + x - 1] + 2f * tr[rNext + x] + tr[rNext + x + 1]) -
                            (tr[rPrev + x - 1] + 2f * tr[rPrev + x] + tr[rPrev + x + 1])
                        val gxVal = (tg[rPrev + x + 1] + 2f * tg[rCurr + x + 1] + tg[rNext + x + 1]) -
                            (tg[rPrev + x - 1] + 2f * tg[rCurr + x - 1] + tg[rNext + x - 1])
                        val gyVal = (tg[rNext + x - 1] + 2f * tg[rNext + x] + tg[rNext + x + 1]) -
                            (tg[rPrev + x - 1] + 2f * tg[rPrev + x] + tg[rPrev + x + 1])
                        val bx = (tb[rPrev + x + 1] + 2f * tb[rCurr + x + 1] + tb[rNext + x + 1]) -
                            (tb[rPrev + x - 1] + 2f * tb[rCurr + x - 1] + tb[rNext + x - 1])
                        val by = (tb[rNext + x - 1] + 2f * tb[rNext + x] + tb[rNext + x + 1]) -
                            (tb[rPrev + x - 1] + 2f * tb[rPrev + x] + tb[rPrev + x + 1])
                        val o = gi * 6
                        rgbOut[o] = rx
                        rgbOut[o + 1] = ry
                        rgbOut[o + 2] = gxVal
                        rgbOut[o + 3] = gyVal
                        rgbOut[o + 4] = bx
                        rgbOut[o + 5] = by
                        rgbEnergy += rx.toDouble() * rx + ry.toDouble() * ry +
                            gxVal.toDouble() * gxVal + gyVal.toDouble() * gyVal +
                            bx.toDouble() * bx + by.toDouble() * by
                    }
                    gi++
                }
            }
        }
        tGrayGradEnergy = gEnergy
        tRgbGradEnergy = rgbEnergy
    }
}

/** Template prepared once (gray + optional ARGB color frame + power-of-2 pyramid levels) and cached across searches. */
class PreparedTemplate private constructor(
    val name: String,
    val gray: GrayImage,
    val colorFrame: Frame? = null
) {
    constructor(name: String, frame: Frame) : this(name, GrayImage.fromFrame(frame), frame)

    val width = gray.width
    val height = gray.height

    /**
     * Strictly power-of-2 coarse downsample factor (1, 2, 4, or 8) chosen by both short side and
     * pixel area so coarse templates always keep >= 8px on the short side and >= 80 coarse pixels.
     */
    val coarseFactor: Int = run {
        val minDim = min(width, height)
        val area = width * height
        when {
            minDim >= 80 && area >= 8000 -> 8
            minDim >= 32 && area >= 1400 -> 4
            minDim >= 16 -> 2
            else -> 1
        }
    }

    /** More aggressive coarse factor used purely for fast multi-scale screening (always >= 4px short side, >= 40 coarse px). */
    internal val probeCoarseFactor: Int = run {
        val minDim = min(width, height)
        val area = width * height
        when {
            minDim >= 44 && area >= 2800 -> 8
            minDim >= 16 && area >= 550 -> 4
            minDim >= 10 -> 2
            else -> 1
        }
    }

    private val levels = HashMap<Int, TemplateLevel>()
    private val channelGrays = HashMap<SearchChannel, GrayImage>()
    private val channelLevels = HashMap<Int, TemplateLevel>()
    private val scaledVariants = HashMap<Long, PreparedTemplate>()
    private var mirroredVariant: PreparedTemplate? = null
    private var centerFocusedVariant: PreparedTemplate? = null

    @Volatile
    private var cachedProfile: ShapeColorProfile? = null

    internal fun shapeColorProfile(): ShapeColorProfile {
        cachedProfile?.let { return it }
        return synchronized(this) {
            cachedProfile ?: ShapeColorProfile(gray, colorFrame).also { cachedProfile = it }
        }
    }

    internal fun searchChannelFor(mode: TemplateMatchMode): SearchChannel {
        if (mode == TemplateMatchMode.SHAPE_ONLY || colorFrame == null) return SearchChannel.LUMA
        return shapeColorProfile().preferredColorChannel
    }

    @Synchronized
    fun level(factor: Int): TemplateLevel = levels.getOrPut(factor) { TemplateLevel(gray.downsample(factor)) }

    @Synchronized
    internal fun channelLevel(channel: SearchChannel, factor: Int): TemplateLevel {
        if (channel == SearchChannel.LUMA || colorFrame == null) return level(factor)
        val key = (channel.ordinal shl 8) or factor
        return channelLevels.getOrPut(key) {
            val base = channelGrays.getOrPut(channel) {
                GrayImage.fromFrameChannel(colorFrame, 0, 0, colorFrame.width, colorFrame.height, channel)
            }
            TemplateLevel(base.downsample(factor))
        }
    }

    /** Returns a cached bilinear-resized copy of this template (preserving RGB colorFrame) for cross-resolution matching. */
    @Synchronized
    fun scaled(scaleX: Double, scaleY: Double): PreparedTemplate {
        val nw = (width * scaleX).roundToInt().coerceAtLeast(4)
        val nh = (height * scaleY).roundToInt().coerceAtLeast(4)
        if (nw == width && nh == height) return this
        val key = (nw.toLong() shl 32) or (nh.toLong() and 0xFFFF_FFFFL)
        return scaledVariants.getOrPut(key) {
            val resizedColor = colorFrame?.resizeBilinear(nw, nh)
            val resizedGray = if (resizedColor != null) GrayImage.fromFrame(resizedColor) else gray.resizeBilinear(nw, nh)
            PreparedTemplate("$name@${nw}x$nh", resizedGray, resizedColor)
        }
    }

    /** Returns a cached horizontally mirrored (left <-> right) template (preserving RGB colorFrame) for moving characters. */
    @Synchronized
    fun mirroredX(): PreparedTemplate {
        mirroredVariant?.let { return it }
        val built = PreparedTemplate("$name#mirrorX", gray.flipHorizontal(), colorFrame?.flipHorizontal())
        mirroredVariant = built
        return built
    }

    /**
     * Returns a cached central core crop (~60% inner width/height, trimming 20% off each edge)
     * that discards outer background padding while keeping the exact center alignment.
     * Significantly improves matching when a moving object crosses changing backgrounds.
     */
    @Synchronized
    fun centerFocused(): PreparedTemplate {
        centerFocusedVariant?.let { return it }
        if (width < 20 || height < 20) return this
        val mx = (width * 0.20f).roundToInt().coerceAtMost((width - 12) / 2).coerceAtLeast(0)
        val my = (height * 0.20f).roundToInt().coerceAtMost((height - 12) / 2).coerceAtLeast(0)
        if (mx == 0 && my == 0) return this
        val cw = width - mx * 2
        val ch = height - my * 2
        val built = PreparedTemplate("$name#core", gray.crop(mx, my, cw, ch), colorFrame?.crop(mx, my, cw, ch))
        centerFocusedVariant = built
        return built
    }
}

/** Zero-mean template data + its energy, ready for NCC. */
class TemplateLevel(val img: GrayImage) {
    val n = img.width * img.height
    val mean: Float
    val zeroMean: FloatArray
    val zmSum: Double
    val energy: Double // sum((t - mean)^2)

    init {
        var s = 0.0
        for (v in img.data) s += v
        mean = (s / n).toFloat()
        zeroMean = FloatArray(n) { img.data[it] - mean }
        var zs = 0.0
        var e = 0.0
        for (v in zeroMean) {
            val d = v.toDouble()
            zs += d
            e += d * d
        }
        zmSum = zs
        energy = e
    }
}

/**
 * Coarse-to-fine Shape + Color normalized cross-correlation (NCC) template matcher.
 *
 * 1. Direct single-pass downsampled coarse NCC search (with automatic opponent-chroma channel
 *    selection on isoluminant templates and 5µs 3×3 color-aware peak pre-ranking so wrong-color
 *    decoys never crowd out or hijack the true-colored target).
 * 2. Exact 2x pyramid refinement (8 -> 4 -> 2 -> 1) on a tightly bounded local patch around each
 *    candidate, with power-of-2 phase alignment and tight NMS.
 * 3. Full-resolution Shape (3×3 oriented Sobel gradient cosine + contrast guard) and Color
 *    (spatial opponent-chroma + vivid-region + brightness-level fidelity) verification so BOTH
 *    contour shape AND true RGB color must match accurately.
 * 4. Shared-pyramid single-pass multi-scale matching in [findMultiScale] with sub-millisecond
 *    local-patch fine scale refinement (±1.5%..±4%) preserving full RGB color verification.
 */
object TemplateMatcher {
    private const val FLAT_EPS = 1e-2
    private const val MAX_CANDIDATES = 16
    private const val COLOR_MAX_CANDIDATES = 24
    private const val MULTI_SCALE_MAX_CANDIDATES = 8
    private const val EARLY_EXIT_SCORE = 0.92
    private const val COARSE_REFINE_RADIUS = 3
    private const val FULL_REFINE_RADIUS = 2
    private const val PARALLEL_WORK_THRESHOLD = 1_500_000L

    /** Enables multi-threaded row-parallel NCC matching on multi-core CPUs (3x-5x faster on HD/4K PC screens). */
    @Volatile
    var parallelMatchingEnabled: Boolean = true

    /** Max worker threads used for parallel coarse matching (defaults to available CPU cores capped at 8). */
    @Volatile
    var maxWorkerThreads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)

    private val workerPool: ExecutorService by lazy {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
        val counter = AtomicInteger(1)
        Executors.newFixedThreadPool(threads) { r ->
            Thread(r, "wjust-vision-${counter.getAndIncrement()}").apply { isDaemon = true }
        }
    }

    /** Dense logarithmic scale grid (~7-8% spacing) covering 0.42x..1.85x across phones, tablets, foldables & emulators. */
    private val AUTO_SCALE_GRID = doubleArrayOf(
        1.00, 0.93, 1.08, 0.87, 0.80, 0.73, 0.67, 0.62, 0.56, 0.50, 0.44, 1.16, 1.25, 1.35, 1.50, 1.68, 1.85
    )

    private data class CoarsePeak(
        val x: Int,
        val y: Int,
        val rawScore: Double,
        val rankScore: Double
    )

    private data class ScaleProbe(
        val scale: Double,
        val template: PreparedTemplate,
        val channel: SearchChannel,
        val factor: Int,
        val bestRank: Double,
        val candidates: List<CoarsePeak>
    )

    fun find(
        frame: Frame,
        template: PreparedTemplate,
        threshold: Double,
        regionLeft: Int = 0,
        regionTop: Int = 0,
        regionRight: Int = frame.width,
        regionBottom: Int = frame.height,
        matchMode: TemplateMatchMode = TemplateMatchMode.SHAPE_AND_COLOR
    ): MatchResult? = findWithStats(
        frame, template, threshold, regionLeft, regionTop, regionRight, regionBottom, matchMode
    ).match

    fun findWithStats(
        frame: Frame,
        template: PreparedTemplate,
        threshold: Double,
        regionLeft: Int = 0,
        regionTop: Int = 0,
        regionRight: Int = frame.width,
        regionBottom: Int = frame.height,
        matchMode: TemplateMatchMode = TemplateMatchMode.SHAPE_AND_COLOR
    ): SearchOutcome {
        val left = regionLeft.coerceIn(0, frame.width)
        val top = regionTop.coerceIn(0, frame.height)
        val right = regionRight.coerceIn(left, frame.width)
        val bottom = regionBottom.coerceIn(top, frame.height)
        val rw = right - left
        val rh = bottom - top
        if (rw < template.width || rh < template.height) return SearchOutcome(null, 0.0)

        val channel = template.searchChannelFor(matchMode)
        val factor = template.coarseFactor
        val coarseImg = frame.cachedDownsampledChannel(left, top, rw, rh, factor, channel)
        return findWithPrecomputedCoarse(frame, left, top, rw, rh, template, channel, factor, coarseImg, threshold, matchMode)
    }

    /**
     * Fast shared-pyramid multi-scale search across 0.44x..1.85x with local-patch fine scale refinement
     * and full shape + color verification.
     */
    fun findMultiScale(
        frame: Frame,
        template: PreparedTemplate,
        threshold: Double,
        regionLeft: Int = 0,
        regionTop: Int = 0,
        regionRight: Int = frame.width,
        regionBottom: Int = frame.height,
        skipScales: List<Double> = emptyList(),
        matchMode: TemplateMatchMode = TemplateMatchMode.SHAPE_AND_COLOR
    ): MultiScaleOutcome {
        val left = regionLeft.coerceIn(0, frame.width)
        val top = regionTop.coerceIn(0, frame.height)
        val right = regionRight.coerceIn(left, frame.width)
        val bottom = regionBottom.coerceIn(top, frame.height)
        val rw = right - left
        val rh = bottom - top
        if (rw < 8 || rh < 8) return MultiScaleOutcome(null, 0.0, 1.0)

        val channel = template.searchChannelFor(matchMode)
        fun coarseScreen(factor: Int): GrayImage = frame.cachedDownsampledChannel(left, top, rw, rh, factor, channel)

        val probeCoarseMin = (threshold - 0.48).coerceIn(0.18, 0.42)
        val earlyExitTarget = max(threshold, EARLY_EXIT_SCORE)
        val probes = ArrayList<ScaleProbe>(AUTO_SCALE_GRID.size)

        var bestScore = 0.0
        var bestScale = 1.0
        var bestMatch: MatchResult? = null
        var bestCenterX = -1
        var bestCenterY = -1

        fun recordCandidate(cand: PreparedTemplate, scale: Double, relX: Int, relY: Int, rawScore: Double) {
            val score = verifyShapeAndColor(frame, left + relX, top + relY, cand, rawScore, matchMode)
            if (score > bestScore) {
                bestScore = score
                bestScale = scale
                bestCenterX = left + relX + cand.width / 2
                bestCenterY = top + relY + cand.height / 2
                if (score >= threshold) {
                    bestMatch = MatchResult(left + relX, top + relY, cand.width, cand.height, score)
                }
            }
        }

        // Phase 1: Single-pass coarse screening across scales (preserving color-ranked top candidates)
        for (s in AUTO_SCALE_GRID) {
            if (skipScales.any { abs(it - s) < 0.015 }) continue
            val cand = template.scaled(s, s)
            if (cand.width < 8 || cand.height < 8 || cand.width > rw || cand.height > rh) continue
            val pf = cand.probeCoarseFactor
            val cImg = coarseScreen(pf)
            val cTpl = cand.channelLevel(channel, pf)
            if (cImg.width < cTpl.img.width || cImg.height < cTpl.img.height) continue
            val peaks = coarseSearch(
                frame, left, top, pf, cImg, cTpl, cand, probeCoarseMin, MULTI_SCALE_MAX_CANDIDATES, matchMode
            )
            if (peaks.isEmpty()) continue
            val topPeak = peaks.first()
            if (topPeak.rawScore < probeCoarseMin * 0.75) continue

            // Immediate fast-path verification if coarse shape+color rank is already overwhelmingly strong
            if (topPeak.rankScore >= 0.86) {
                val refined = if (pf <= 1) {
                    refineFull(cImg, cand, channel, topPeak.x, topPeak.y, radius = FULL_REFINE_RADIUS)
                } else {
                    refineCandidateFromFrame(frame, left, top, rw, rh, cand, channel, pf, topPeak.x, topPeak.y)
                }
                recordCandidate(cand, s, refined.first, refined.second, refined.third)
                if (bestMatch != null && bestScore >= earlyExitTarget) {
                    return refineScaleLocally(
                        frame, template, channel, left, top, right, bottom, threshold,
                        bestScale, bestCenterX, bestCenterY, bestScore, bestMatch, matchMode
                    )
                }
            }
            probes += ScaleProbe(s, cand, channel, pf, topPeak.rankScore, peaks)
        }

        if (probes.isEmpty()) {
            return MultiScaleOutcome(bestMatch, bestScore, bestScale)
        }
        probes.sortByDescending { it.bestRank }

        // Phase 2: Verify top 3 coarse-ranked scales directly from their saved coarse peaks
        val topCount = min(3, probes.size)
        for (i in 0 until topCount) {
            val probe = probes[i]
            val cImg = coarseScreen(probe.factor)
            val topRank = probe.bestRank
            for ((idx, c) in probe.candidates.withIndex()) {
                if (idx >= 3 && c.rankScore < topRank - 0.28) break
                val refined = if (probe.factor <= 1) {
                    refineFull(cImg, probe.template, probe.channel, c.x, c.y, radius = FULL_REFINE_RADIUS)
                } else {
                    refineCandidateFromFrame(
                        frame, left, top, rw, rh, probe.template, probe.channel, probe.factor, c.x, c.y
                    )
                }
                recordCandidate(probe.template, probe.scale, refined.first, refined.second, refined.third)
                if (bestMatch != null && bestScore >= earlyExitTarget) break
            }
            if (bestMatch != null && bestScore >= earlyExitTarget) break
        }

        // Phase 3: Ultra-fast local-patch fine scale refinement (±1.5%..±4% around best discovered center)
        if (bestCenterX >= 0 && bestScore >= max(0.32, threshold - 0.35) &&
            (bestMatch == null || bestScore < max(threshold + 0.08, 0.94))
        ) {
            return refineScaleLocally(
                frame, template, channel, left, top, right, bottom, threshold,
                bestScale, bestCenterX, bestCenterY, bestScore, bestMatch, matchMode
            )
        }
        return MultiScaleOutcome(bestMatch, bestScore, bestScale)
    }

    /**
     * Evaluates fine scale perturbations around [anchorScale] ONLY inside a small local patch around
     * ([centerX], [centerY]), narrowing worst-case scale error to <= 1% in ~1-2ms.
     */
    private fun refineScaleLocally(
        frame: Frame,
        template: PreparedTemplate,
        channel: SearchChannel,
        regionLeft: Int,
        regionTop: Int,
        regionRight: Int,
        regionBottom: Int,
        threshold: Double,
        anchorScale: Double,
        centerX: Int,
        centerY: Int,
        initialScore: Double,
        initialMatch: MatchResult?,
        matchMode: TemplateMatchMode
    ): MultiScaleOutcome {
        var bestScore = initialScore
        var bestScale = anchorScale
        var bestMatch = initialMatch
        var bestCx = centerX
        var bestCy = centerY
        if (bestScore >= 0.97 && bestMatch != null) {
            return MultiScaleOutcome(bestMatch, bestScore, bestScale)
        }

        val maxScale = (anchorScale * 1.05).coerceAtMost(2.05)
        val maxW = (template.width * maxScale).roundToInt().coerceAtLeast(8)
        val maxH = (template.height * maxScale).roundToInt().coerceAtLeast(8)
        val pad = 14
        val patchLeft = (centerX - maxW / 2 - pad).coerceIn(regionLeft, max(regionLeft, regionRight - 1))
        val patchTop = (centerY - maxH / 2 - pad).coerceIn(regionTop, max(regionTop, regionBottom - 1))
        val patchRight = (centerX + (maxW + 1) / 2 + pad).coerceIn(patchLeft + 1, regionRight)
        val patchBottom = (centerY + (maxH + 1) / 2 + pad).coerceIn(patchTop + 1, regionBottom)
        val patchW = patchRight - patchLeft
        val patchH = patchBottom - patchTop
        if (patchW < 8 || patchH < 8) return MultiScaleOutcome(bestMatch, bestScore, bestScale)

        val patchGray = GrayImage.fromFrameChannel(frame, patchLeft, patchTop, patchW, patchH, channel)
        val tried = ArrayList<Double>(6)
        tried += anchorScale

        fun probeFine(s: Double): Boolean {
            if (s < 0.38 || s > 2.05) return false
            if (tried.any { abs(it - s) < 0.008 }) return false
            tried += s
            val cand = template.scaled(s, s)
            if (cand.width < 8 || cand.height < 8 || cand.width > patchW || cand.height > patchH) return false
            val estX = (bestCx - cand.width / 2 - patchLeft).coerceIn(0, patchW - cand.width)
            val estY = (bestCy - cand.height / 2 - patchTop).coerceIn(0, patchH - cand.height)
            // Use quick 2x pre-centering inside the tiny patch if template is large, then exact full-res ±3px
            val refined = if (min(cand.width, cand.height) >= 48 && patchW >= cand.width + 8 && patchH >= cand.height + 8) {
                val c2 = refineAt(patchGray, cand, channel, 2, estX / 2, estY / 2, radius = 4)
                refineFull(patchGray, cand, channel, c2.first * 2, c2.second * 2, radius = 2)
            } else {
                refineFull(patchGray, cand, channel, estX, estY, radius = 6)
            }
            val verified = verifyShapeAndColor(
                frame, patchLeft + refined.first, patchTop + refined.second, cand, refined.third, matchMode
            )
            if (verified > bestScore) {
                bestScore = verified
                bestScale = s
                bestCx = patchLeft + refined.first + cand.width / 2
                bestCy = patchTop + refined.second + cand.height / 2
                if (verified >= threshold) {
                    bestMatch = MatchResult(
                        patchLeft + refined.first,
                        patchTop + refined.second,
                        cand.width,
                        cand.height,
                        verified
                    )
                }
                return true
            }
            return false
        }

        // First bracket ±3%, then narrow by ±1.5% toward the winning direction
        val downImproved = probeFine(anchorScale * 0.97)
        val upImproved = probeFine(anchorScale * 1.03)
        if (bestScore < 0.96) {
            when {
                downImproved && !upImproved -> {
                    probeFine(anchorScale * 0.95)
                    probeFine(anchorScale * 0.985)
                }
                upImproved -> {
                    probeFine(anchorScale * 1.05)
                    probeFine(anchorScale * 1.015)
                }
                else -> {
                    probeFine(anchorScale * 0.985)
                    probeFine(anchorScale * 1.015)
                }
            }
        }
        return MultiScaleOutcome(bestMatch, bestScore, bestScale)
    }

    private fun findWithPrecomputedCoarse(
        frame: Frame,
        left: Int,
        top: Int,
        rw: Int,
        rh: Int,
        template: PreparedTemplate,
        channel: SearchChannel,
        factor: Int,
        coarseImg: GrayImage,
        threshold: Double,
        matchMode: TemplateMatchMode
    ): SearchOutcome {
        val coarseTpl = template.channelLevel(channel, factor)
        if (coarseImg.width < coarseTpl.img.width || coarseImg.height < coarseTpl.img.height) {
            return SearchOutcome(null, 0.0)
        }

        val coarseMin = (threshold - 0.45).coerceIn(0.15, 0.48)
        val maxCands = if (matchMode != TemplateMatchMode.SHAPE_ONLY && template.colorFrame != null) {
            COLOR_MAX_CANDIDATES
        } else {
            MAX_CANDIDATES
        }
        val candidates = coarseSearch(
            frame, left, top, factor, coarseImg, coarseTpl, template, coarseMin, maxCands, matchMode
        )
        if (candidates.isEmpty()) return SearchOutcome(null, 0.0)

        var bestScore = 0.0
        var bestMatch: MatchResult? = null
        val earlyExitTarget = max(threshold, EARLY_EXIT_SCORE)
        val topRank = candidates.first().rankScore

        for ((idx, c) in candidates.withIndex()) {
            if (idx >= 4 && c.rankScore < topRank - 0.30) break
            val refined = if (factor <= 1) {
                refineFull(coarseImg, template, channel, c.x, c.y, radius = FULL_REFINE_RADIUS)
            } else {
                refineCandidateFromFrame(frame, left, top, rw, rh, template, channel, factor, c.x, c.y)
            }
            val verified = verifyShapeAndColor(
                frame, refined.first + left, refined.second + top, template, refined.third, matchMode
            )
            if (verified > bestScore) {
                bestScore = verified
                if (verified >= threshold) {
                    bestMatch = MatchResult(
                        refined.first + left, refined.second + top, template.width, template.height, verified
                    )
                }
            }
            if (bestMatch != null && (bestScore >= earlyExitTarget || (idx >= 2 && bestScore >= threshold + 0.05))) break
        }
        return SearchOutcome(bestMatch, bestScore)
    }

    fun findAll(
        frame: Frame,
        template: PreparedTemplate,
        threshold: Double,
        maxResults: Int = 10,
        regionLeft: Int = 0,
        regionTop: Int = 0,
        regionRight: Int = frame.width,
        regionBottom: Int = frame.height,
        matchMode: TemplateMatchMode = TemplateMatchMode.SHAPE_AND_COLOR
    ): List<MatchResult> = findAllInternal(
        frame, template, threshold, maxResults, regionLeft, regionTop, regionRight, regionBottom, matchMode, verify = true
    )

    /** Raw coarse-to-fine NCC candidate extractor for Tier 2 Vision AI Refiner (which runs its own HOG+HSV+SSIM). */
    internal fun findAllRawNcc(
        frame: Frame,
        template: PreparedTemplate,
        threshold: Double,
        maxResults: Int = 24,
        regionLeft: Int = 0,
        regionTop: Int = 0,
        regionRight: Int = frame.width,
        regionBottom: Int = frame.height
    ): List<MatchResult> = findAllInternal(
        frame, template, threshold, maxResults, regionLeft, regionTop, regionRight, regionBottom,
        TemplateMatchMode.SHAPE_ONLY, verify = false
    )

    private fun findAllInternal(
        frame: Frame,
        template: PreparedTemplate,
        threshold: Double,
        maxResults: Int,
        regionLeft: Int,
        regionTop: Int,
        regionRight: Int,
        regionBottom: Int,
        matchMode: TemplateMatchMode,
        verify: Boolean
    ): List<MatchResult> {
        val left = regionLeft.coerceIn(0, frame.width)
        val top = regionTop.coerceIn(0, frame.height)
        val right = regionRight.coerceIn(left, frame.width)
        val bottom = regionBottom.coerceIn(top, frame.height)
        val rw = right - left
        val rh = bottom - top
        if (rw < template.width || rh < template.height) return emptyList()

        val channel = if (verify) template.searchChannelFor(matchMode) else SearchChannel.LUMA
        val factor = template.coarseFactor
        val coarseImg = frame.cachedDownsampledChannel(left, top, rw, rh, factor, channel)
        val coarseTpl = template.channelLevel(channel, factor)
        if (coarseImg.width < coarseTpl.img.width || coarseImg.height < coarseTpl.img.height) return emptyList()

        val coarseMin = (threshold - 0.38).coerceIn(0.18, 0.50)
        val wanted = min(max(COLOR_MAX_CANDIDATES, maxResults * 2), 64)
        val candidates = coarseSearch(
            frame, left, top, factor, coarseImg, coarseTpl, template, coarseMin, wanted,
            if (verify) matchMode else TemplateMatchMode.SHAPE_ONLY
        )
        if (candidates.isEmpty()) return emptyList()

        val minNmsX = max(4, template.width / 2)
        val minNmsY = max(4, template.height / 2)
        val results = ArrayList<MatchResult>()
        val topRank = candidates.first().rankScore
        val softCoarseFloor = (threshold - 0.30).coerceAtLeast(0.18)
        var consecutiveMisses = 0
        var distinctAccepted = 0

        for ((idx, c) in candidates.withIndex()) {
            // Stop refining noisy low-scoring tail peaks once top peaks have been checked and keep missing
            if (idx >= 8 && consecutiveMisses >= 8 && c.rankScore < softCoarseFloor) break
            if (idx >= 12 && consecutiveMisses >= 10 && c.rankScore < topRank - 0.25) break

            val (fx, fy, rawScore) = if (factor <= 1) {
                Triple(c.x, c.y, c.rawScore.coerceIn(0.0, 1.0))
            } else {
                refineCandidateFromFrame(frame, left, top, rw, rh, template, channel, factor, c.x, c.y)
            }
            val score = if (verify) {
                verifyShapeAndColor(frame, fx + left, fy + top, template, rawScore, matchMode)
            } else {
                rawScore.coerceIn(0.0, 1.0)
            }
            if (score >= threshold) {
                val mx = fx + left
                val my = fy + top
                val isDuplicate = results.any { p -> abs(p.x - mx) < minNmsX && abs(p.y - my) < minNmsY }
                results += MatchResult(mx, my, template.width, template.height, score)
                consecutiveMisses = 0
                if (!isDuplicate) {
                    distinctAccepted++
                    if (distinctAccepted >= maxResults) break
                }
            } else {
                consecutiveMisses++
            }
        }

        results.sortByDescending { it.score }
        val picked = ArrayList<MatchResult>()
        for (r in results) {
            val overlaps = picked.any { p ->
                abs(p.x - r.x) < minNmsX && abs(p.y - r.y) < minNmsY
            }
            if (!overlaps) picked += r
            if (picked.size >= maxResults) break
        }
        return picked
    }

    /**
     * Full-resolution dual-cue verifier combining:
     * 1. **Shape fidelity (`shapeScore`)**: 3×3 Sobel oriented gradient cosine similarity
     *    (6-channel RGB-Sobel in [TemplateMatchMode.SHAPE_AND_COLOR]/[TemplateMatchMode.STRICT],
     *    luma-Sobel in [TemplateMatchMode.SHAPE_ONLY]) plus an edge-magnitude contrast guard.
     * 2. **Color fidelity (`colorScore`)**: per-pixel spatial opponent-chroma (`R-G`, `(R+G)/2-B`)
     *    strongly weighted on vivid pixels + vivid-region fidelity + deadzoned brightness-level similarity.
     */
    internal fun verifyShapeAndColor(
        frame: Frame,
        rx: Int,
        ry: Int,
        template: PreparedTemplate,
        rawNccScore: Double,
        matchMode: TemplateMatchMode
    ): Double {
        val ncc = rawNccScore.coerceIn(0.0, 1.0)
        if (ncc < 0.30) return ncc
        if (rx < 0 || ry < 0 || rx + template.width > frame.width || ry + template.height > frame.height) {
            return ncc
        }
        if (com.example.nativecore.WjustNativeBridge.isAvailable) {
            val profile = template.shapeColorProfile()
            com.example.nativecore.WjustNativeBridge.verifyShapeAndColor(
                pixels = frame.pixels,
                fw = frame.width,
                fh = frame.height,
                rx = rx,
                ry = ry,
                tplW = template.width,
                tplH = template.height,
                pw = profile.pw,
                ph = profile.ph,
                stride = profile.stride,
                hasColor = profile.hasColor,
                tLuma = profile.tLuma,
                tRg = profile.tRg,
                tYb = profile.tYb,
                tChromaMag = profile.tChromaMag,
                tGrayGx = profile.tGrayGx,
                tGrayGy = profile.tGrayGy,
                tGrayGradEnergy = profile.tGrayGradEnergy,
                tRgbGrad = profile.tRgbGrad,
                tRgbGradEnergy = profile.tRgbGradEnergy,
                rawNccScore = ncc,
                matchModeOrdinal = matchMode.ordinal
            )?.let { return it }
        }
        return verifyShapeAndColorKotlin(frame, rx, ry, template, rawNccScore, matchMode)
    }

    internal fun verifyShapeAndColorKotlin(
        frame: Frame,
        rx: Int,
        ry: Int,
        template: PreparedTemplate,
        rawNccScore: Double,
        matchMode: TemplateMatchMode
    ): Double {
        val ncc = rawNccScore.coerceIn(0.0, 1.0)
        if (ncc < 0.30) return ncc
        if (rx < 0 || ry < 0 || rx + template.width > frame.width || ry + template.height > frame.height) {
            return ncc
        }

        val profile = template.shapeColorProfile()
        val pw = profile.pw
        val ph = profile.ph
        val stride = profile.stride
        val n = profile.n
        val useColor = matchMode != TemplateMatchMode.SHAPE_ONLY && profile.hasColor
        val strict = matchMode == TemplateMatchMode.STRICT

        val srcPx = frame.pixels
        val fw = frame.width
        val invArea = 1f / (stride * stride)

        val cLuma = FloatArray(n)
        val cR = if (useColor) FloatArray(n) else null
        val cG = if (useColor) FloatArray(n) else null
        val cB = if (useColor) FloatArray(n) else null

        val chromaDeadzone = if (strict) 8.0 else 15.0
        var weightedChromaErrSum = 0.0
        var weightSum = 0.0
        var vividChromaErrSum = 0.0
        var vividCount = 0
        var absLumaDiffSum = 0.0

        val tLuma = profile.tLuma
        val tRg = profile.tRg
        val tYb = profile.tYb
        val tChromaMag = profile.tChromaMag

        for (gy in 0 until ph) {
            val baseY = ry + gy * stride
            val dstRow = gy * pw
            for (gx in 0 until pw) {
                val baseX = rx + gx * stride
                val r: Float
                val g: Float
                val b: Float
                if (stride == 1) {
                    val p = srcPx[baseY * fw + baseX]
                    r = ((p shr 16) and 0xFF).toFloat()
                    g = ((p shr 8) and 0xFF).toFloat()
                    b = (p and 0xFF).toFloat()
                } else {
                    var sr = 0
                    var sg = 0
                    var sb = 0
                    for (dy in 0 until stride) {
                        var si = (baseY + dy) * fw + baseX
                        for (dx in 0 until stride) {
                            val p = srcPx[si++]
                            sr += (p shr 16) and 0xFF
                            sg += (p shr 8) and 0xFF
                            sb += p and 0xFF
                        }
                    }
                    r = sr * invArea
                    g = sg * invArea
                    b = sb * invArea
                }
                val idx = dstRow + gx
                val lum = r * 0.299f + g * 0.587f + b * 0.114f
                cLuma[idx] = lum

                if (useColor && cR != null && cG != null && cB != null &&
                    tRg != null && tYb != null && tChromaMag != null
                ) {
                    cR[idx] = r
                    cG[idx] = g
                    cB[idx] = b

                    val rg = r - g
                    val yb = 0.5f * (r + g) - b
                    val dRg = (rg - tRg[idx]).toDouble()
                    val dYb = (yb - tYb[idx]).toDouble()
                    val chromaDist = sqrt(dRg * dRg + dYb * dYb)
                    val effChroma = (chromaDist - chromaDeadzone).coerceAtLeast(0.0)
                    val cMag = sqrt(rg.toDouble() * rg + yb.toDouble() * yb)
                    val maxChroma = max(tChromaMag[idx].toDouble(), cMag)
                    val w = 1.0 + 3.0 * (maxChroma / 255.0).coerceAtMost(1.5)
                    weightedChromaErrSum += w * effChroma
                    weightSum += w
                    if (maxChroma >= 36.0) {
                        vividChromaErrSum += effChroma
                        vividCount++
                    }
                    absLumaDiffSum += abs(lum.toDouble() - tLuma[idx].toDouble())
                }
            }
        }

        // 1. Shape score via 3×3 oriented Sobel gradient cosine similarity + contrast energy guard
        val shapeScore: Double = if (profile.gradCount > 0) {
            if (useColor && profile.tRgbGrad != null && cR != null && cG != null && cB != null) {
                val tEnergy = profile.tRgbGradEnergy
                if (tEnergy < 48.0) {
                    ncc
                } else {
                    val tGrad = profile.tRgbGrad
                    var dot = 0.0
                    var cEnergy = 0.0
                    var gi = 0
                    for (y in 1 until ph - 1) {
                        val rPrev = (y - 1) * pw
                        val rCurr = y * pw
                        val rNext = (y + 1) * pw
                        for (x in 1 until pw - 1) {
                            val crx = ((cR[rPrev + x + 1] + 2f * cR[rCurr + x + 1] + cR[rNext + x + 1]) -
                                (cR[rPrev + x - 1] + 2f * cR[rCurr + x - 1] + cR[rNext + x - 1])).toDouble()
                            val cry = ((cR[rNext + x - 1] + 2f * cR[rNext + x] + cR[rNext + x + 1]) -
                                (cR[rPrev + x - 1] + 2f * cR[rPrev + x] + cR[rPrev + x + 1])).toDouble()
                            val cgx = ((cG[rPrev + x + 1] + 2f * cG[rCurr + x + 1] + cG[rNext + x + 1]) -
                                (cG[rPrev + x - 1] + 2f * cG[rCurr + x - 1] + cG[rNext + x - 1])).toDouble()
                            val cgy = ((cG[rNext + x - 1] + 2f * cG[rNext + x] + cG[rNext + x + 1]) -
                                (cG[rPrev + x - 1] + 2f * cG[rPrev + x] + cG[rPrev + x + 1])).toDouble()
                            val cbx = ((cB[rPrev + x + 1] + 2f * cB[rCurr + x + 1] + cB[rNext + x + 1]) -
                                (cB[rPrev + x - 1] + 2f * cB[rCurr + x - 1] + cB[rNext + x - 1])).toDouble()
                            val cby = ((cB[rNext + x - 1] + 2f * cB[rNext + x] + cB[rNext + x + 1]) -
                                (cB[rPrev + x - 1] + 2f * cB[rPrev + x] + cB[rPrev + x + 1])).toDouble()
                            val o = gi * 6
                            dot += tGrad[o] * crx + tGrad[o + 1] * cry +
                                tGrad[o + 2] * cgx + tGrad[o + 3] * cgy +
                                tGrad[o + 4] * cbx + tGrad[o + 5] * cby
                            cEnergy += crx * crx + cry * cry + cgx * cgx + cgy * cgy + cbx * cbx + cby * cby
                            gi++
                        }
                    }
                    if (cEnergy < 48.0) {
                        0.0
                    } else {
                        val rawCos = (dot / sqrt(tEnergy * cEnergy)).coerceIn(0.0, 1.0)
                        val ampRatio = sqrt(min(cEnergy, tEnergy) / max(cEnergy, tEnergy))
                        val minAmp = if (strict) 0.68 else 0.50
                        val ampFactor = if (ampRatio >= minAmp) 1.0 else (ampRatio / minAmp).coerceIn(0.0, 1.0)
                        rawCos * (0.45 + 0.55 * ampFactor)
                    }
                }
            } else {
                val tEnergy = profile.tGrayGradEnergy
                if (tEnergy < 16.0) {
                    ncc
                } else {
                    val tGx = profile.tGrayGx
                    val tGy = profile.tGrayGy
                    var dot = 0.0
                    var cEnergy = 0.0
                    var gi = 0
                    for (y in 1 until ph - 1) {
                        val rPrev = (y - 1) * pw
                        val rCurr = y * pw
                        val rNext = (y + 1) * pw
                        for (x in 1 until pw - 1) {
                            val gx = ((cLuma[rPrev + x + 1] + 2f * cLuma[rCurr + x + 1] + cLuma[rNext + x + 1]) -
                                (cLuma[rPrev + x - 1] + 2f * cLuma[rCurr + x - 1] + cLuma[rNext + x - 1])).toDouble()
                            val gy = ((cLuma[rNext + x - 1] + 2f * cLuma[rNext + x] + cLuma[rNext + x + 1]) -
                                (cLuma[rPrev + x - 1] + 2f * cLuma[rPrev + x] + cLuma[rPrev + x + 1])).toDouble()
                            dot += tGx[gi] * gx + tGy[gi] * gy
                            cEnergy += gx * gx + gy * gy
                            gi++
                        }
                    }
                    if (cEnergy < 16.0) {
                        0.0
                    } else {
                        val rawCos = (dot / sqrt(tEnergy * cEnergy)).coerceIn(0.0, 1.0)
                        val ampRatio = sqrt(min(cEnergy, tEnergy) / max(cEnergy, tEnergy))
                        val ampFactor = if (ampRatio >= 0.45) 1.0 else (ampRatio / 0.45).coerceIn(0.0, 1.0)
                        rawCos * (0.50 + 0.50 * ampFactor)
                    }
                }
            }
        } else {
            ncc
        }

        if (!useColor) {
            // SHAPE_ONLY mode: luminance NCC + oriented Sobel shape edges (ignores hue/color differences)
            val weighted = 0.56 * ncc + 0.44 * shapeScore
            val shapeGated = ncc * (0.45 + 0.55 * shapeScore)
            return min(weighted, shapeGated).coerceIn(0.0, 1.0)
        }

        // 2. Color score: spatial opponent-chroma + vivid-region emphasis + brightness-level guard
        val meanChromaErr = if (weightSum > 0.0) weightedChromaErrSum / weightSum else 0.0
        val chromaScale = if (strict) 82.0 else 125.0
        val globalChromaSim = (1.0 - meanChromaErr / chromaScale).coerceIn(0.0, 1.0)
        val minVividPixels = max(4, n / 25)
        val chromaSim = if (vividCount >= minVividPixels) {
            val vividMeanErr = vividChromaErrSum / vividCount
            val vividScale = if (strict) 95.0 else 145.0
            val vividSim = (1.0 - vividMeanErr / vividScale).coerceIn(0.0, 1.0)
            min(globalChromaSim, 0.35 * globalChromaSim + 0.65 * vividSim)
        } else {
            globalChromaSim
        }

        val meanLumaDiff = absLumaDiffSum / n.coerceAtLeast(1)
        val lumaDeadzone = if (strict) 12.0 else 24.0
        val lumaScale = if (strict) 78.0 else 120.0
        val lumaLevelSim = (1.0 - (meanLumaDiff - lumaDeadzone).coerceAtLeast(0.0) / lumaScale).coerceIn(0.0, 1.0)

        val colorScore = min(chromaSim, lumaLevelSim) * 0.55 + (0.65 * chromaSim + 0.35 * lumaLevelSim) * 0.45

        return if (strict) {
            val structScore = 0.48 * ncc + 0.52 * shapeScore
            val weighted = 0.34 * ncc + 0.34 * shapeScore + 0.32 * colorScore
            val colorGated = structScore * (0.15 + 0.85 * colorScore)
            val shapeGated = ncc * (0.28 + 0.72 * shapeScore)
            min(weighted, min(colorGated, shapeGated)).coerceIn(0.0, 1.0)
        } else {
            val structScore = 0.58 * ncc + 0.42 * shapeScore
            val weighted = 0.44 * ncc + 0.26 * shapeScore + 0.30 * colorScore
            val colorGated = structScore * (0.25 + 0.75 * colorScore)
            val shapeGated = ncc * (0.45 + 0.55 * shapeScore)
            min(weighted, min(colorGated, shapeGated)).coerceIn(0.0, 1.0)
        }
    }

    /**
     * Ultra-fast (~0.2µs) 3×3 spatial RGB similarity estimate used only to sort coarse peaks so
     * true-colored targets jump ahead of wrong-color decoys of identical shape before refinement.
     */
    private fun quickCoarseColorSim(
        frame: Frame,
        baseX: Int,
        baseY: Int,
        template: PreparedTemplate
    ): Double {
        val cells = template.shapeColorProfile().coarseCellsRgb ?: return 1.0
        val tw = template.width
        val th = template.height
        if (baseX < 0 || baseY < 0 || baseX + tw > frame.width || baseY + th > frame.height) return 1.0
        val px = frame.pixels
        val fw = frame.width
        var errSum = 0.0
        for (cy in 0 until 3) {
            val yA = baseY + ((cy * 4 + 1) * th) / 12
            val yB = (baseY + ((cy * 4 + 3) * th) / 12).coerceAtMost(baseY + th - 1)
            val rowA = yA * fw
            val rowB = yB * fw
            for (cx in 0 until 3) {
                val xA = baseX + ((cx * 4 + 1) * tw) / 12
                val xB = (baseX + ((cx * 4 + 3) * tw) / 12).coerceAtMost(baseX + tw - 1)
                val p0 = px[rowA + xA]
                val p1 = px[rowA + xB]
                val p2 = px[rowB + xA]
                val p3 = px[rowB + xB]
                val cR = (((p0 shr 16) and 0xFF) + ((p1 shr 16) and 0xFF) + ((p2 shr 16) and 0xFF) + ((p3 shr 16) and 0xFF)) * 0.25f
                val cG = (((p0 shr 8) and 0xFF) + ((p1 shr 8) and 0xFF) + ((p2 shr 8) and 0xFF) + ((p3 shr 8) and 0xFF)) * 0.25f
                val cB = ((p0 and 0xFF) + (p1 and 0xFF) + (p2 and 0xFF) + (p3 and 0xFF)) * 0.25f
                val o = (cy * 3 + cx) * 3
                val tR = cells[o]
                val tG = cells[o + 1]
                val tB = cells[o + 2]
                val dRg = abs((cR - cG) - (tR - tG)).toDouble()
                val dYb = abs((0.5f * (cR + cG) - cB) - (0.5f * (tR + tG) - tB)).toDouble()
                val dLum = abs((cR + cG + cB) - (tR + tG + tB)) / 3.0
                errSum += (0.5 * (dRg + dYb) + 0.35 * (dLum - 18.0).coerceAtLeast(0.0))
            }
        }
        val avgErr = errSum / 9.0
        return (1.0 - (avgErr - 12.0).coerceAtLeast(0.0) / 135.0).coerceIn(0.0, 1.0)
    }

    /**
     * Converts only the small local patch around a coarse candidate from [frame] into full-res channel image
     * with exact power-of-2 phase alignment, avoiding a full-screen 10 MB FloatArray allocation.
     */
    private fun refineCandidateFromFrame(
        frame: Frame,
        regionLeft: Int,
        regionTop: Int,
        rw: Int,
        rh: Int,
        template: PreparedTemplate,
        channel: SearchChannel,
        startFactor: Int,
        startX: Int,
        startY: Int
    ): Triple<Int, Int, Double> {
        val pad = startFactor * (COARSE_REFINE_RADIUS + 1)
        val maxRelX0 = ((rw - template.width).coerceAtLeast(0) / startFactor) * startFactor
        val maxRelY0 = ((rh - template.height).coerceAtLeast(0) / startFactor) * startFactor
        val relX0 = (((startX * startFactor) - pad).coerceAtLeast(0) / startFactor * startFactor).coerceAtMost(maxRelX0)
        val relY0 = (((startY * startFactor) - pad).coerceAtLeast(0) / startFactor * startFactor).coerceAtMost(maxRelY0)
        val relX1 = max(relX0 + template.width, startX * startFactor + template.width + pad).coerceAtMost(rw)
        val relY1 = max(relY0 + template.height, startY * startFactor + template.height + pad).coerceAtMost(rh)

        val patchGray = GrayImage.fromFrameChannel(
            frame = frame,
            left = regionLeft + relX0,
            top = regionTop + relY0,
            w = relX1 - relX0,
            h = relY1 - relY0,
            channel = channel
        )
        val localStartX = (startX - relX0 / startFactor).coerceAtLeast(0)
        val localStartY = (startY - relY0 / startFactor).coerceAtLeast(0)
        val refined = refineCandidate(patchGray, template, channel, startFactor, localStartX, localStartY)
        return Triple(refined.first + relX0, refined.second + relY0, refined.third)
    }

    private fun refineCandidate(
        fullGray: GrayImage,
        template: PreparedTemplate,
        channel: SearchChannel,
        startFactor: Int,
        startX: Int,
        startY: Int
    ): Triple<Int, Int, Double> {
        var cx = startX
        var cy = startY
        var f = startFactor
        while (f > 1) {
            val next = f / 2 // Exact because startFactor is a power of 2
            val px = cx * 2
            val py = cy * 2
            val refined = refineAt(fullGray, template, channel, next, px, py, radius = COARSE_REFINE_RADIUS)
            cx = refined.first
            cy = refined.second
            f = next
        }
        return refineFull(fullGray, template, channel, cx, cy, radius = FULL_REFINE_RADIUS)
    }

    /** Exhaustive NCC over all coarse positions; returns top color-ranked peaks with tight NMS. */
    private fun coarseSearch(
        frame: Frame,
        regionLeft: Int,
        regionTop: Int,
        factor: Int,
        img: GrayImage,
        tpl: TemplateLevel,
        template: PreparedTemplate,
        minScore: Double,
        maxCount: Int,
        matchMode: TemplateMatchMode
    ): List<CoarsePeak> {
        val tw = tpl.img.width
        val th = tpl.img.height
        val ow = img.width - tw + 1
        val oh = img.height - th + 1
        if (ow <= 0 || oh <= 0) return emptyList()
        val scores = scoreMap(img, tpl, 0, 0, ow, oh)
        val rankWithColor = matchMode != TemplateMatchMode.SHAPE_ONLY && template.colorFrame != null

        val found = ArrayList<CoarsePeak>()
        val fallbackPeaks = ArrayList<CoarsePeak>()
        for (y in 0 until oh) {
            val rowOff = y * ow
            for (x in 0 until ow) {
                val s = scores[rowOff + x]
                if (s < 0.05f) continue
                var isMax = true
                loop@ for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= oh) continue
                    val nRow = ny * ow
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx in 0 until ow && scores[nRow + nx] > s) {
                            isMax = false; break@loop
                        }
                    }
                }
                if (isMax) {
                    val raw = s.toDouble()
                    val rank = if (rankWithColor) {
                        val cSim = quickCoarseColorSim(frame, regionLeft + x * factor, regionTop + y * factor, template)
                        raw * (0.50 + 0.50 * cSim)
                    } else {
                        raw
                    }
                    val item = CoarsePeak(x, y, raw, rank)
                    if (raw >= minScore) found += item else fallbackPeaks += item
                }
            }
        }
        val pool = if (found.isNotEmpty()) {
            found.sortByDescending { it.rankScore }
            found
        } else {
            fallbackPeaks.sortByDescending { it.rankScore }
            fallbackPeaks.take(6)
        }
        val picked = ArrayList<CoarsePeak>()
        // Keep NMS radius tight so adjacent UI icons/troop cards never suppress each other
        val nmsX = max(2, min(tw / 3, 6))
        val nmsY = max(2, min(th / 3, 6))
        for (item in pool) {
            val x = item.x
            val y = item.y
            if (picked.none { abs(it.x - x) < nmsX && abs(it.y - y) < nmsY }) {
                picked += item
                if (picked.size >= maxCount) break
            }
        }
        return picked
    }

    /**
     * Numerically stable NCC score map for top-left positions in [x0, x0+ow) × [y0, y0+oh).
     * Exploits zero-mean template identity sum((I - wMean) * zm) = sum(I * zm) - wMean * zmSum
     * to eliminate per-pixel subtraction inside the inner loop.
     */
    internal fun scoreMap(img: GrayImage, tpl: TemplateLevel, x0: Int, y0: Int, ow: Int, oh: Int): FloatArray {
        if (com.example.nativecore.WjustNativeBridge.isAvailable) {
            val workers = if (parallelMatchingEnabled) {
                min(maxWorkerThreads, Runtime.getRuntime().availableProcessors()).coerceIn(1, 8)
            } else 1
            com.example.nativecore.WjustNativeBridge.scoreMap(
                imgData = img.data,
                iw = img.width,
                ih = img.height,
                zmData = tpl.zeroMean,
                tw = tpl.img.width,
                th = tpl.img.height,
                tMean = tpl.mean,
                zmSum = tpl.zmSum,
                tEnergy = tpl.energy,
                x0 = x0,
                y0 = y0,
                ow = ow,
                oh = oh,
                maxWorkers = workers
            )?.let { nativeOut ->
                if (nativeOut.size == ow * oh) return nativeOut
            }
        }
        return scoreMapKotlin(img, tpl, x0, y0, ow, oh)
    }

    internal fun scoreMapKotlin(img: GrayImage, tpl: TemplateLevel, x0: Int, y0: Int, ow: Int, oh: Int): FloatArray {
        val tw = tpl.img.width
        val th = tpl.img.height
        val iw = img.width
        val aw = ow + tw - 1
        val ah = oh + th - 1
        val sum = DoubleArray((aw + 1) * (ah + 1))
        val sq = DoubleArray((aw + 1) * (ah + 1))
        val stride = aw + 1
        val data = img.data
        for (y in 0 until ah) {
            var rowS = 0.0
            var rowQ = 0.0
            val base = (y0 + y) * iw + x0
            val prevRow = y * stride
            val curRow = prevRow + stride
            for (x in 0 until aw) {
                val v = data[base + x].toDouble()
                rowS += v
                rowQ += v * v
                val i = curRow + x + 1
                sum[i] = sum[prevRow + x + 1] + rowS
                sq[i] = sq[prevRow + x + 1] + rowQ
            }
        }
        val n = tpl.n.toDouble()
        val tEnergy = tpl.energy
        val tFlat = tEnergy / n < FLAT_EPS
        val zm = tpl.zeroMean
        val zmSum = tpl.zmSum
        val out = FloatArray(ow * oh)

        fun computeRows(yStart: Int, yEnd: Int) {
            for (y in yStart until yEnd) {
                val rowOut = y * ow
                val aRow = y * stride
                val cRow = (y + th) * stride
                val imgBaseY = y0 + y
                for (x in 0 until ow) {
                    val a = aRow + x
                    val b = a + tw
                    val c = cRow + x
                    val d = c + tw
                    val ws = sum[d] - sum[b] - sum[c] + sum[a]
                    val wq = sq[d] - sq[b] - sq[c] + sq[a]
                    val wMean = ws / n
                    val wVar = (wq - ws * wMean).coerceAtLeast(0.0)
                    val score: Double
                    if (tFlat || wVar / n < FLAT_EPS) {
                        score = if (tFlat && wVar / n < 4.0) 1.0 - abs(wMean - tpl.mean) / 255.0 else 0.0
                    } else {
                        var cross = 0.0
                        var ti = 0
                        val imgBaseX = x0 + x
                        for (ty in 0 until th) {
                            var ii = (imgBaseY + ty) * iw + imgBaseX
                            var rowCross = 0f
                            val end = ti + tw
                            while (ti < end) {
                                rowCross += data[ii++] * zm[ti++]
                            }
                            cross += rowCross
                        }
                        cross -= wMean * zmSum
                        score = (cross / sqrt(wVar * tEnergy)).coerceIn(-1.0, 1.0)
                    }
                    out[rowOut + x] = score.toFloat()
                }
            }
        }

        val workers = if (parallelMatchingEnabled) {
            min(maxWorkerThreads, Runtime.getRuntime().availableProcessors()).coerceIn(1, 8)
        } else 1
        val workOps = ow.toLong() * oh.toLong() * tw.toLong() * th.toLong()
        if (workers > 1 && oh >= 16 && workOps >= PARALLEL_WORK_THRESHOLD) {
            val slices = min(workers, oh / 8).coerceAtLeast(2)
            val tasks = ArrayList<Callable<Unit>>(slices)
            for (s in 0 until slices) {
                val ys = (oh * s) / slices
                val ye = (oh * (s + 1)) / slices
                if (ys < ye) {
                    tasks += Callable { computeRows(ys, ye) }
                }
            }
            val futures = workerPool.invokeAll(tasks)
            for (f in futures) f.get()
        } else {
            computeRows(0, oh)
        }
        return out
    }

    private fun refineAt(
        full: GrayImage,
        template: PreparedTemplate,
        channel: SearchChannel,
        factor: Int,
        px: Int,
        py: Int,
        radius: Int
    ): Pair<Int, Int> {
        val tl = template.channelLevel(channel, factor)
        val tw = tl.img.width
        val th = tl.img.height
        val levelW = full.width / factor
        val levelH = full.height / factor
        val x0 = (px - radius).coerceIn(0, max(0, levelW - tw))
        val y0 = (py - radius).coerceIn(0, max(0, levelH - th))
        val x1 = (px + radius).coerceIn(0, max(0, levelW - tw))
        val y1 = (py + radius).coerceIn(0, max(0, levelH - th))
        val areaW = x1 - x0 + tw
        val areaH = y1 - y0 + th
        val sub = full.crop(
            x0 * factor,
            y0 * factor,
            min(areaW * factor, full.width - x0 * factor),
            min(areaH * factor, full.height - y0 * factor)
        ).downsample(factor)
        val ow = sub.width - tw + 1
        val oh = sub.height - th + 1
        if (ow <= 0 || oh <= 0) return px.coerceIn(0, max(0, levelW - tw)) to py.coerceIn(0, max(0, levelH - th))
        val scores = scoreMap(sub, tl, 0, 0, ow, oh)
        var best = 0
        for (i in scores.indices) if (scores[i] > scores[best]) best = i
        return (x0 + best % ow) to (y0 + best / ow)
    }

    private fun refineFull(
        full: GrayImage,
        template: PreparedTemplate,
        channel: SearchChannel,
        px: Int,
        py: Int,
        radius: Int
    ): Triple<Int, Int, Double> {
        val tl = template.channelLevel(channel, 1)
        val maxX = full.width - template.width
        val maxY = full.height - template.height
        val x0 = (px - radius).coerceIn(0, maxX)
        val y0 = (py - radius).coerceIn(0, maxY)
        val x1 = (px + radius).coerceIn(0, maxX)
        val y1 = (py + radius).coerceIn(0, maxY)
        val ow = x1 - x0 + 1
        val oh = y1 - y0 + 1
        val scores = scoreMap(full, tl, x0, y0, ow, oh)
        var best = 0
        for (i in scores.indices) if (scores[i] > scores[best]) best = i
        var bx = x0 + best % ow
        var by = y0 + best / ow
        var bScore = scores[best].toDouble().coerceIn(0.0, 1.0)
        // If peak hit the edge of the search window (and there's room outside), follow 1 step further
        if (radius <= 2 && ((bx == x0 && x0 > 0) || (bx == x1 && x1 < maxX) || (by == y0 && y0 > 0) || (by == y1 && y1 < maxY))) {
            val fx0 = (bx - 1).coerceIn(0, maxX)
            val fy0 = (by - 1).coerceIn(0, maxY)
            val fx1 = (bx + 1).coerceIn(0, maxX)
            val fy1 = (by + 1).coerceIn(0, maxY)
            val fow = fx1 - fx0 + 1
            val foh = fy1 - fy0 + 1
            val fScores = scoreMap(full, tl, fx0, fy0, fow, foh)
            var fb = 0
            for (i in fScores.indices) if (fScores[i] > fScores[fb]) fb = i
            val fs = fScores[fb].toDouble().coerceIn(0.0, 1.0)
            if (fs > bScore) {
                bx = fx0 + fb % fow
                by = fy0 + fb / fow
                bScore = fs
            }
        }
        return Triple(bx, by, bScore)
    }
}

/** Per-channel colour comparison helpers shared by macro runner and Lua API. */
object ColorUtil {
    fun toHex(argb: Int): String = String.format("#%02X%02X%02X", (argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)

    fun parseHex(hex: String): Int? {
        val clean = hex.trim().removePrefix("#")
        if (clean.length != 6) return null
        return clean.toIntOrNull(16)?.let { it or (0xFF shl 24) }
    }

    fun matches(actualArgb: Int, targetHex: String, tolerance: Int): Boolean {
        val target = parseHex(targetHex) ?: return false
        val tol = tolerance.coerceIn(0, 255)
        return abs(((actualArgb shr 16) and 0xFF) - ((target shr 16) and 0xFF)) <= tol &&
            abs(((actualArgb shr 8) and 0xFF) - ((target shr 8) and 0xFF)) <= tol &&
            abs((actualArgb and 0xFF) - (target and 0xFF)) <= tol
    }

    /**
     * Maps a physical screen pixel coordinate ([x], [y]) in `[0..screenW-1, 0..screenH-1]` to the
     * exact corresponding bitmap/frame pixel index in `[0..bmpW-1, 0..bmpH-1]` using unbiased
     * pixel-center projection (`floor((x + 0.5) * bmpW / screenW)`).
     */
    fun mapScreenPointToBitmap(
        x: Int,
        y: Int,
        screenW: Int,
        screenH: Int,
        bmpW: Int,
        bmpH: Int
    ): Pair<Int, Int> {
        val safeBmpW = bmpW.coerceAtLeast(1)
        val safeBmpH = bmpH.coerceAtLeast(1)
        val bx = if (screenW > 0 && screenW != safeBmpW) {
            val clampedX = x.coerceIn(0, screenW - 1)
            (((2L * clampedX + 1L) * safeBmpW) / (2L * screenW)).toInt()
        } else {
            x
        }.coerceIn(0, safeBmpW - 1)
        val by = if (screenH > 0 && screenH != safeBmpH) {
            val clampedY = y.coerceIn(0, screenH - 1)
            (((2L * clampedY + 1L) * safeBmpH) / (2L * screenH)).toInt()
        } else {
            y
        }.coerceIn(0, safeBmpH - 1)
        return bx to by
    }
}
