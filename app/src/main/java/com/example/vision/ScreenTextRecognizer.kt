package com.example.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.example.data.Region
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 100% offline on-device OCR wrapper using ML Kit bundled Latin/digits Text Recognition.
 *
 * Speed & accuracy optimizations:
 * 1. Direct cropped-region input ([recognizeCrop]) avoiding full-screen ARGB copies.
 * 2. Pixel-budget-capped adaptive upscaling so tiny narrow HUD strips reach crisp glyph height
 *    without inflating large boxes into slow megapixel inputs.
 * 3. Single-polarity auto-contrast binarization selected from border luminance (never unions
 *    opposite polarities together, eliminating inverted background/icon "ghost digits").
 * 4. ML Kit per-element & per-symbol confidence + tilt-angle filtering so icons, borders, and
 *    ornamental symbols next to HUD numbers are stripped before numeric evaluation.
 */
object ScreenTextRecognizer {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val noiseSymbolChars = setOf(
        '|', '¦', '§', '¤', '¢', '€', '£', '¥', '$', '©', '®', '°', '•', '·',
        '★', '☆', '♦', '♣', '♠', '♥', '✓', '✔', '✕', '✖', '✗', '✘',
        '▲', '▼', '◀', '▶', '→', '←', '↑', '↓', '[', ']', '{', '}', '(', ')',
        '<', '>', '@', '#', '*', '^', '~', '_', '\\'
    )

    suspend fun recognize(
        fullScreenshot: Bitmap,
        region: Region?,
        enhanced: Boolean = false,
        numericHint: Boolean = false
    ): List<OcrBlock> = withContext(Dispatchers.Default) {
        val cropX: Int
        val cropY: Int
        val cropW: Int
        val cropH: Int
        if (region != null && region.width >= 8 && region.height >= 8) {
            cropX = region.left.coerceIn(0, (fullScreenshot.width - 1).coerceAtLeast(0))
            cropY = region.top.coerceIn(0, (fullScreenshot.height - 1).coerceAtLeast(0))
            cropW = region.width.coerceAtMost(fullScreenshot.width - cropX).coerceAtLeast(1)
            cropH = region.height.coerceAtMost(fullScreenshot.height - cropY).coerceAtLeast(1)
        } else {
            cropX = 0
            cropY = 0
            cropW = fullScreenshot.width
            cropH = fullScreenshot.height
        }

        val isCropped = !(cropX == 0 && cropY == 0 && cropW == fullScreenshot.width && cropH == fullScreenshot.height)
        var cropped: Bitmap? = null
        try {
            val source = if (!isCropped) {
                fullScreenshot
            } else {
                Bitmap.createBitmap(fullScreenshot, cropX, cropY, cropW, cropH).also { cropped = it }
            }
            recognizeCropInternal(source, cropX, cropY, cropW, cropH, isCropped, enhanced, numericHint)
        } catch (_: Throwable) {
            emptyList()
        } finally {
            cropped?.recycle()
        }
    }

    /** Recognizes text directly on an already-cropped bitmap region without re-cropping full screenshots. */
    suspend fun recognizeCrop(
        cropBitmap: Bitmap,
        cropX: Int,
        cropY: Int,
        cropW: Int,
        cropH: Int,
        isCropped: Boolean,
        enhanced: Boolean = false,
        numericHint: Boolean = false
    ): List<OcrBlock> = withContext(Dispatchers.Default) {
        try {
            recognizeCropInternal(cropBitmap, cropX, cropY, cropW, cropH, isCropped, enhanced, numericHint)
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private suspend fun recognizeCropInternal(
        source: Bitmap,
        cropX: Int,
        cropY: Int,
        cropW: Int,
        cropH: Int,
        isCropped: Boolean,
        enhanced: Boolean,
        numericHint: Boolean
    ): List<OcrBlock> {
        val scale = computeAdaptiveScale(source.width, source.height, isCropped)
        val pad = if (isCropped) computeQuietPad(source.width, source.height, scale) else 0
        val borderColor = sampleBorderColor(source)
        val borderLuma = (77 * Color.red(borderColor) + 150 * Color.green(borderColor) + 29 * Color.blue(borderColor)) ushr 8
        // Dark/midtone HUD -> bright text on dark background; bright paper/dialog -> dark text on light background
        val preferBright = borderLuma < 145

        if (!enhanced) {
            val rawBlocks = runRgbPass(source, scale, pad, borderColor, cropX, cropY, cropW, cropH, numericHint)
            if (rawBlocks.isNotEmpty() && (!numericHint || hasAnyDigit(rawBlocks))) {
                return rawBlocks
            }
            // Fast single-polarity contrast fallback ONLY when raw RGB produced nothing usable
            val primaryContrast = runBinarizedPass(
                source, scale, pad, cropX, cropY, cropW, cropH, isCropped,
                brightOnDark = preferBright, numericHint = numericHint
            )
            if (primaryContrast.isNotEmpty() && (!numericHint || hasAnyDigit(primaryContrast))) {
                return primaryContrast
            }
            return if (rawBlocks.isNotEmpty()) rawBlocks else primaryContrast
        } else {
            // Single best polarity first (never union inverted polarities — avoids icon/border ghost digits!)
            val primary = runBinarizedPass(
                source, scale, pad, cropX, cropY, cropW, cropH, isCropped,
                brightOnDark = preferBright, numericHint = numericHint
            )
            if (primary.isNotEmpty() && (!numericHint || hasAnyDigit(primary))) {
                return primary
            }
            val secondary = runBinarizedPass(
                source, scale, pad, cropX, cropY, cropW, cropH, isCropped,
                brightOnDark = !preferBright, numericHint = numericHint
            )
            return if (secondary.isNotEmpty()) secondary else primary
        }
    }

    private fun hasAnyDigit(blocks: List<OcrBlock>): Boolean =
        blocks.any { b -> b.text.any { it.isDigit() } }

    /**
     * Computes upscale factor so tiny HUD strips (e.g. 500x40) reach crisp ML Kit glyph height
     * while capping total pixel count so larger regions remain fast on cloud-phone CPUs.
     */
    internal fun computeAdaptiveScale(width: Int, height: Int, isCropped: Boolean): Float {
        if (!isCropped) return 1f
        val shortSide = min(width, height).coerceAtLeast(1)
        val longSide = max(width, height).coerceAtLeast(1)
        val desired = when {
            shortSide < 48 -> 3.0f
            shortSide < 80 -> 2.25f
            shortSide < 125 -> 1.75f
            shortSide < 170 -> 1.35f
            else -> 1f
        }
        val maxByLongSide = (1500f / longSide.toFloat()).coerceAtLeast(1f)
        val area = (width.toLong() * height.toLong()).coerceAtLeast(1L).toFloat()
        val maxByPixels = sqrt(360_000f / area).coerceAtLeast(1f)
        return min(desired, min(maxByLongSide, maxByPixels))
    }

    private fun computeQuietPad(width: Int, height: Int, scale: Float): Int {
        val scaledMin = (min(width, height) * scale).roundToInt()
        return (scaledMin / 5).coerceIn(14, 28)
    }

    private suspend fun runRgbPass(
        source: Bitmap,
        scale: Float,
        pad: Int,
        borderColor: Int,
        cropX: Int,
        cropY: Int,
        cropW: Int,
        cropH: Int,
        numericHint: Boolean
    ): List<OcrBlock> {
        var prepared: Bitmap? = null
        return try {
            val targetW = (source.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (source.height * scale).roundToInt().coerceAtLeast(1)
            val inputBmp = if (scale > 1.01f || pad > 0) {
                val out = Bitmap.createBitmap(targetW + pad * 2, targetH + pad * 2, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(out)
                canvas.drawColor(borderColor)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(
                    source,
                    null,
                    Rect(pad, pad, pad + targetW, pad + targetH),
                    paint
                )
                prepared = out
                out
            } else {
                source
            }
            recognizeBitmap(inputBmp, scale, pad, cropX, cropY, cropW, cropH, numericHint)
        } finally {
            prepared?.recycle()
        }
    }

    private suspend fun runBinarizedPass(
        source: Bitmap,
        scale: Float,
        pad: Int,
        cropX: Int,
        cropY: Int,
        cropW: Int,
        cropH: Int,
        isCropped: Boolean,
        brightOnDark: Boolean,
        numericHint: Boolean
    ): List<OcrBlock> {
        var scaledBmp: Bitmap? = null
        var binaryBmp: Bitmap? = null
        return try {
            // Downscale full-screen binarization to <= 960px longest side to avoid slow 2.6MP Otsu loops
            val effectiveScale = if (!isCropped && max(source.width, source.height) > 960) {
                960f / max(source.width, source.height).toFloat()
            } else {
                scale
            }
            val targetW = (source.width * effectiveScale).roundToInt().coerceAtLeast(1)
            val targetH = (source.height * effectiveScale).roundToInt().coerceAtLeast(1)
            val work = if (abs(effectiveScale - 1f) > 0.01f) {
                Bitmap.createScaledBitmap(source, targetW, targetH, true).also { scaledBmp = it }
            } else {
                source
            }
            val w = work.width
            val h = work.height
            val n = w * h
            val pixels = IntArray(n)
            work.getPixels(pixels, 0, w, 0, 0, w, h)

            val metric = IntArray(n)
            val hist = IntArray(256)
            if (brightOnDark) {
                // max(R, G, B) preserves bright white, yellow, gold, green, cyan, and pink game HUD text equally!
                for (i in 0 until n) {
                    val p = pixels[i]
                    val r = (p ushr 16) and 0xFF
                    val g = (p ushr 8) and 0xFF
                    val b = p and 0xFF
                    val v = max(r, max(g, b))
                    metric[i] = v
                    hist[v]++
                }
            } else {
                for (i in 0 until n) {
                    val p = pixels[i]
                    val r = (p ushr 16) and 0xFF
                    val g = (p ushr 8) and 0xFF
                    val b = p and 0xFF
                    val y = (77 * r + 150 * g + 29 * b) ushr 8
                    metric[i] = y
                    hist[y]++
                }
            }

            val rawThresh = computeOtsuThreshold(hist, n)
            val thresh = if (brightOnDark) rawThresh.coerceIn(142, 228) else rawThresh.coerceIn(50, 168)

            val outPad = max(pad, 16)
            val outW = w + outPad * 2
            val outH = h + outPad * 2
            val outPixels = IntArray(outW * outH) { Color.WHITE }
            var blackCount = 0
            for (y in 0 until h) {
                val srcRow = y * w
                val dstRow = (y + outPad) * outW + outPad
                if (brightOnDark) {
                    for (x in 0 until w) {
                        if (metric[srcRow + x] >= thresh) {
                            outPixels[dstRow + x] = Color.BLACK
                            blackCount++
                        }
                    }
                } else {
                    for (x in 0 until w) {
                        if (metric[srcRow + x] <= thresh) {
                            outPixels[dstRow + x] = Color.BLACK
                            blackCount++
                        }
                    }
                }
            }
            // Abort immediately if the binarized image is > 72% solid black (inverted background polarity!)
            if (n > 64 && blackCount > (n * 72) / 100) {
                return emptyList()
            }
            val out = Bitmap.createBitmap(outPixels, outW, outH, Bitmap.Config.ARGB_8888).also { binaryBmp = it }
            recognizeBitmap(out, effectiveScale, outPad, cropX, cropY, cropW, cropH, numericHint)
        } finally {
            binaryBmp?.recycle()
            scaledBmp?.recycle()
        }
    }

    private fun sampleBorderColor(bmp: Bitmap): Int {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return Color.BLACK
        val samples = intArrayOf(
            bmp.getPixel(0, 0),
            bmp.getPixel(w - 1, 0),
            bmp.getPixel(0, h - 1),
            bmp.getPixel(w - 1, h - 1),
            bmp.getPixel(w / 2, 0),
            bmp.getPixel(w / 2, h - 1),
            bmp.getPixel(0, h / 2),
            bmp.getPixel(w - 1, h / 2)
        )
        var rSum = 0
        var gSum = 0
        var bSum = 0
        for (p in samples) {
            rSum += (p ushr 16) and 0xFF
            gSum += (p ushr 8) and 0xFF
            bSum += p and 0xFF
        }
        return Color.rgb(rSum / samples.size, gSum / samples.size, bSum / samples.size)
    }

    private fun computeOtsuThreshold(hist: IntArray, total: Int): Int {
        if (total <= 0) return 128
        var sumAll = 0.0
        for (i in 0..255) sumAll += i * hist[i].toDouble()
        var sumBg = 0.0
        var weightBg = 0
        var bestVar = -1.0
        var bestT = 128
        for (t in 0..255) {
            weightBg += hist[t]
            if (weightBg == 0) continue
            val weightFg = total - weightBg
            if (weightFg == 0) break
            sumBg += t * hist[t].toDouble()
            val meanBg = sumBg / weightBg
            val meanFg = (sumAll - sumBg) / weightFg
            val diff = meanBg - meanFg
            val betweenVar = weightBg.toDouble() * weightFg.toDouble() * diff * diff
            if (betweenVar > bestVar) {
                bestVar = betweenVar
                bestT = t
            }
        }
        return bestT
    }

    private fun safeConf(raw: Float): Float =
        if (raw.isFinite() && raw > 0f) raw.coerceIn(0f, 1f) else 1f

    private fun cleanNumericElementText(element: Text.Element): String {
        val syms = element.symbols
        if (syms.size < 2) return element.text.trim()
        var start = 0
        var end = syms.size
        // Strip leading/trailing pure UI symbol glyphs (|, $, ©, ★, brackets, etc.)
        while (start < end && syms[start].text.length == 1 && syms[start].text[0] in noiseSymbolChars) start++
        while (end > start && syms[end - 1].text.length == 1 && syms[end - 1].text[0] in noiseSymbolChars) end--
        if (start >= end) return ""

        // Strip a single ultra-low-confidence non-digit glyph glued to high-confidence digits (e.g. coin icon read as 'O'/'S')
        var digitSum = 0f
        var digitCount = 0
        for (i in start until end) {
            val st = syms[i].text
            if (st.length == 1 && st[0].isDigit()) {
                digitSum += safeConf(syms[i].confidence)
                digitCount++
            }
        }
        if (digitCount >= 1 && (digitSum / digitCount) >= 0.80f && (end - start) >= 2) {
            val firstSym = syms[start]
            val firstCh = firstSym.text.firstOrNull()
            if (firstCh != null && !firstCh.isDigit() && firstCh != '-' && firstCh != '+' &&
                safeConf(firstSym.confidence) < 0.42f
            ) {
                start++
            }
            if (end - start >= 2) {
                val lastSym = syms[end - 1]
                val lastCh = lastSym.text.firstOrNull()
                if (lastCh != null && !lastCh.isDigit() && lastCh !in "KkMmBb" &&
                    safeConf(lastSym.confidence) < 0.42f
                ) {
                    end--
                }
            }
        }
        val sb = StringBuilder(end - start)
        for (i in start until end) sb.append(syms[i].text)
        return sb.toString().trim()
    }

    private suspend fun recognizeBitmap(
        inputBmp: Bitmap,
        scale: Float,
        pad: Int,
        cropX: Int,
        cropY: Int,
        cropW: Int,
        cropH: Int,
        numericHint: Boolean
    ): List<OcrBlock> {
        val image = InputImage.fromBitmap(inputBmp, 0)
        val visionText = suspendCancellableCoroutine<Text?> { cont ->
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result)
                }
                .addOnFailureListener {
                    if (cont.isActive) cont.resume(null)
                }
        } ?: return emptyList()

        val blocks = ArrayList<OcrBlock>()
        val maxX = cropX + cropW
        val maxY = cropY + cropH
        for (textBlock in visionText.textBlocks) {
            for (line in textBlock.lines) {
                val lineConf = safeConf(line.confidence)
                val angleNorm = abs(line.angle) % 180f
                val tiltDeg = min(angleNorm, 180f - angleNorm)
                // Heavily rotated low-confidence detections are almost always game icons/weapons/decorations
                if (tiltDeg > 30f && lineConf < 0.78f) continue

                val elements = line.elements
                val resolvedText: String
                val resolvedBox: Rect?
                val resolvedConf: Float
                if (elements.isNotEmpty()) {
                    val maxElConf = elements.maxOf { safeConf(it.confidence) }
                    val keptTexts = ArrayList<String>(elements.size)
                    var unionBox: Rect? = null
                    var confSum = 0f
                    var confCount = 0
                    for (el in elements) {
                        val elConf = safeConf(el.confidence)
                        if (elConf < 0.38f) continue
                        val txt = if (numericHint) cleanNumericElementText(el) else el.text.trim()
                        if (txt.isEmpty()) continue
                        if (numericHint) {
                            val hasAlnum = txt.any { it.isLetterOrDigit() }
                            if (!hasAlnum) continue
                            // Drop low-confidence 1-char icon hallucination sitting beside a sharp number on the same line
                            if (txt.length == 1 && elConf < 0.58f && maxElConf >= 0.80f) continue
                        }
                        keptTexts += txt
                        confSum += elConf
                        confCount++
                        val eb = el.boundingBox
                        if (eb != null) {
                            unionBox = if (unionBox == null) Rect(eb) else Rect(
                                min(unionBox.left, eb.left),
                                min(unionBox.top, eb.top),
                                max(unionBox.right, eb.right),
                                max(unionBox.bottom, eb.bottom)
                            )
                        }
                    }
                    if (keptTexts.isEmpty()) continue
                    resolvedText = keptTexts.joinToString(" ")
                    resolvedBox = unionBox ?: line.boundingBox
                    resolvedConf = if (confCount > 0) (confSum / confCount) else lineConf
                } else {
                    if (lineConf < 0.38f) continue
                    resolvedText = line.text.trim()
                    if (resolvedText.isEmpty()) continue
                    resolvedBox = line.boundingBox
                    resolvedConf = lineConf
                }

                if (resolvedBox != null) {
                    val left = (cropX + ((resolvedBox.left - pad) / scale).roundToInt()).coerceIn(cropX, maxX)
                    val top = (cropY + ((resolvedBox.top - pad) / scale).roundToInt()).coerceIn(cropY, maxY)
                    val right = (cropX + ((resolvedBox.right - pad) / scale).roundToInt()).coerceIn(left, maxX)
                    val bottom = (cropY + ((resolvedBox.bottom - pad) / scale).roundToInt()).coerceIn(top, maxY)
                    blocks += OcrBlock(
                        text = resolvedText,
                        left = left,
                        top = top,
                        right = right,
                        bottom = bottom,
                        confidence = resolvedConf
                    )
                } else {
                    blocks += OcrBlock(
                        text = resolvedText,
                        left = cropX,
                        top = cropY,
                        right = maxX,
                        bottom = maxY,
                        confidence = resolvedConf
                    )
                }
            }
        }
        return blocks
    }
}
