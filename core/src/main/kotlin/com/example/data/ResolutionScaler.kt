package com.example.data

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Per-device local coordinate calibration applied seamlessly on top of [ResolutionScaler.forMacro]
 * (and inverted cleanly during authoring/marker placement).
 *
 * Stored strictly locally on each device — never exported into `.zip`/`.wjm` bundles and never
 * alters or invalidates locked/encrypted macros.
 */
@Serializable
data class DeviceScreenCalibration(
    /** Master switch for this device's local calibration (preserves saved values when toggled off). */
    val enabled: Boolean = false,
    /** Horizontal shift on this device in physical pixels (-400..+400). Positive = right. */
    val offsetX: Int = 0,
    /** Vertical shift on this device in physical pixels (-400..+400). Positive = down. */
    val offsetY: Int = 0,
    /** Horizontal fine stretch/shrink factor around viewport center (0.75..1.30; 1.0 = neutral). */
    val scaleX: Float = 1.0f,
    /** Vertical fine stretch/shrink factor around viewport center (0.75..1.30; 1.0 = neutral). */
    val scaleY: Float = 1.0f,
    /**
     * Optional local override for [Macro.scaleMode] on this device (especially useful when running
     * read-only `.wjm` macros in Wjust Player on devices with a different aspect ratio).
     * Null = follow the macro's own [Macro.scaleMode].
     */
    val scaleModeOverride: ResolutionScaleMode? = null,
    /**
     * Optional playable game viewport margins on this device (left/top/right/bottom px) to exclude
     * camera notch, navigation bar, or letterbox black bars (0..500 px each).
     */
    val insetLeft: Int = 0,
    val insetTop: Int = 0,
    val insetRight: Int = 0,
    val insetBottom: Int = 0
) {
    val hasActiveAdjustment: Boolean
        get() = enabled && (
            offsetX != 0 ||
                offsetY != 0 ||
                abs(scaleX - 1.0f) >= 0.001f ||
                abs(scaleY - 1.0f) >= 0.001f ||
                scaleModeOverride != null ||
                insetLeft > 0 ||
                insetTop > 0 ||
                insetRight > 0 ||
                insetBottom > 0
            )

    fun sanitized(): DeviceScreenCalibration = copy(
        offsetX = offsetX.coerceIn(-400, 400),
        offsetY = offsetY.coerceIn(-400, 400),
        scaleX = scaleX.coerceIn(0.75f, 1.30f),
        scaleY = scaleY.coerceIn(0.75f, 1.30f),
        insetLeft = insetLeft.coerceIn(0, 500),
        insetTop = insetTop.coerceIn(0, 500),
        insetRight = insetRight.coerceIn(0, 500),
        insetBottom = insetBottom.coerceIn(0, 500)
    )

    /** Scales physical-screen pixel offsets/insets into capture-frame coordinates when frame != live screen. */
    fun scaledToFrame(liveW: Int, liveH: Int, frameW: Int, frameH: Int): DeviceScreenCalibration {
        if (!hasActiveAdjustment || liveW <= 0 || liveH <= 0 || frameW <= 0 || frameH <= 0) return this
        if (liveW == frameW && liveH == frameH) return this
        val rx = frameW.toDouble() / liveW.toDouble()
        val ry = frameH.toDouble() / liveH.toDouble()
        return copy(
            offsetX = (offsetX * rx).roundToInt(),
            offsetY = (offsetY * ry).roundToInt(),
            insetLeft = (insetLeft * rx).roundToInt(),
            insetTop = (insetTop * ry).roundToInt(),
            insetRight = (insetRight * rx).roundToInt(),
            insetBottom = (insetBottom * ry).roundToInt()
        )
    }

    fun describe(): String {
        if (!enabled) return "Kalibrasi OFF"
        val parts = mutableListOf<String>()
        scaleModeOverride?.let { parts += "Mode: ${it.label}" }
        if (offsetX != 0 || offsetY != 0) {
            val sx = if (offsetX >= 0) "+$offsetX" else "$offsetX"
            val sy = if (offsetY >= 0) "+$offsetY" else "$offsetY"
            parts += "Offset ($sx, $sy)px"
        }
        if (abs(scaleX - 1.0f) >= 0.001f || abs(scaleY - 1.0f) >= 0.001f) {
            parts += "Skala (${(scaleX * 100f).roundToInt()}%, ${(scaleY * 100f).roundToInt()}%)"
        }
        if (insetLeft > 0 || insetTop > 0 || insetRight > 0 || insetBottom > 0) {
            parts += "Margin ($insetLeft,$insetTop,$insetRight,$insetBottom)px"
        }
        return if (parts.isEmpty()) "Kalibrasi ON (Netral)" else parts.joinToString(" • ")
    }
}

/**
 * Pure-Kotlin resolution auto-scaling + per-device calibration engine so macros authored on ANY screen
 * (phones 16:9..21:9, tablets 16:10/4:3, foldables, emulators, or cloud phones like Redfinger)
 * map accurately onto ANY other device screen across clicks, swipes, long-presses, pinch zooms,
 * recorded gestures, color points, regions, overlay markers, and image templates.
 */
object ResolutionScaler {

    data class DevicePreset(
        val label: String,
        val width: Int,
        val height: Int
    )

    data class ScreenTransform(
        val srcW: Int,
        val srcH: Int,
        val dstW: Int,
        val dstH: Int,
        val mode: ResolutionScaleMode,
        val enabled: Boolean,
        val calibration: DeviceScreenCalibration = DeviceScreenCalibration()
    ) {
        private val cleanCal: DeviceScreenCalibration = calibration.sanitized()
        val hasCalibration: Boolean = cleanCal.hasActiveAdjustment

        val vpLeft: Int = if (hasCalibration && dstW > 0) cleanCal.insetLeft.coerceIn(0, (dstW / 3).coerceAtLeast(0)) else 0
        val vpTop: Int = if (hasCalibration && dstH > 0) cleanCal.insetTop.coerceIn(0, (dstH / 3).coerceAtLeast(0)) else 0
        val vpRight: Int = if (hasCalibration && dstW > 0) {
            (dstW - cleanCal.insetRight.coerceIn(0, (dstW / 3).coerceAtLeast(0))).coerceAtLeast(vpLeft + 16).coerceAtMost(dstW)
        } else dstW
        val vpBottom: Int = if (hasCalibration && dstH > 0) {
            (dstH - cleanCal.insetBottom.coerceIn(0, (dstH / 3).coerceAtLeast(0))).coerceAtLeast(vpTop + 16).coerceAtMost(dstH)
        } else dstH
        val vpW: Int = (vpRight - vpLeft).coerceAtLeast(1)
        val vpH: Int = (vpBottom - vpTop).coerceAtLeast(1)

        val effectiveMode: ResolutionScaleMode =
            if (cleanCal.enabled && cleanCal.scaleModeOverride != null) cleanCal.scaleModeOverride else mode

        private val calOffsetX: Double = if (hasCalibration) cleanCal.offsetX.toDouble() else 0.0
        private val calOffsetY: Double = if (hasCalibration) cleanCal.offsetY.toDouble() else 0.0
        private val calScaleX: Double = if (hasCalibration) cleanCal.scaleX.toDouble() else 1.0
        private val calScaleY: Double = if (hasCalibration) cleanCal.scaleY.toDouble() else 1.0

        private val resolutionScaling: Boolean =
            enabled && srcW > 0 && srcH > 0 && dstW > 0 && dstH > 0 && (srcW != vpW || srcH != vpH)

        val isScaling: Boolean =
            dstW > 0 && dstH > 0 && (resolutionScaling || hasCalibration)

        val scaleX: Double = if (resolutionScaling) vpW.toDouble() / srcW.toDouble() else 1.0
        val scaleY: Double = if (resolutionScaling) vpH.toDouble() / srcH.toDouble() else 1.0

        /** Uniform scale driven by the short side (matches Unity CanvasScaler & letterboxed games). */
        val uniformScale: Double =
            if (resolutionScaling) min(vpW, vpH).toDouble() / min(srcW, srcH).toDouble() else 1.0

        /** Strict fit-inside scale guaranteeing every source point fits inside target viewport with zero clipping. */
        val fitInsideScale: Double =
            if (resolutionScaling) min(scaleX, scaleY) else 1.0

        /**
         * Piecewise-linear edge-anchored adaptive axis mapping:
         * - Keeps outer 25% edge HUD controls at uniform-scaled physical inset from nearest edge
         * - Maps center 50% smoothly and symmetrically (always preserving exact screen center)
         * - Strictly monotonic, continuous, zero-clipping, and 100% invertible across ANY aspect ratio!
         */
        private fun adaptiveForwardAxis(v: Double, srcLen: Double, dstLen: Double): Double {
            val edgeSrc = srcLen * 0.25
            val edgeDst = (edgeSrc * uniformScale).coerceIn(dstLen * 0.08, dstLen * 0.36)
            return when {
                v <= edgeSrc -> (v / edgeSrc) * edgeDst
                v >= srcLen - edgeSrc -> dstLen - ((srcLen - v) / edgeSrc) * edgeDst
                else -> edgeDst + ((v - edgeSrc) / (srcLen - 2.0 * edgeSrc)) * (dstLen - 2.0 * edgeDst)
            }
        }

        private fun adaptiveInverseAxis(v: Double, srcLen: Double, dstLen: Double): Double {
            val edgeSrc = srcLen * 0.25
            val edgeDst = (edgeSrc * uniformScale).coerceIn(dstLen * 0.08, dstLen * 0.36)
            return when {
                v <= edgeDst -> (v / edgeDst) * edgeSrc
                v >= dstLen - edgeDst -> srcLen - ((dstLen - v) / edgeDst) * edgeSrc
                else -> edgeSrc + ((v - edgeDst) / (dstLen - 2.0 * edgeDst)) * (srcLen - 2.0 * edgeSrc)
            }
        }

        private val fallbackVpRatioX: Double =
            if (!resolutionScaling && hasCalibration && dstW > 0 && !(enabled && srcW == vpW && srcH == vpH)) {
                vpW.toDouble() / dstW.toDouble()
            } else 1.0
        private val fallbackVpRatioY: Double =
            if (!resolutionScaling && hasCalibration && dstH > 0 && !(enabled && srcW == vpW && srcH == vpH)) {
                vpH.toDouble() / dstH.toDouble()
            } else 1.0

        private fun forwardPointRaw(x: Double, y: Double): Pair<Double, Double> {
            val baseX: Double
            val baseY: Double
            if (resolutionScaling) {
                when (effectiveMode) {
                    ResolutionScaleMode.ADAPTIVE -> {
                        baseX = adaptiveForwardAxis(x, srcW.toDouble(), vpW.toDouble())
                        baseY = adaptiveForwardAxis(y, srcH.toDouble(), vpH.toDouble())
                    }
                    ResolutionScaleMode.PROPORTIONAL -> {
                        baseX = x * scaleX
                        baseY = y * scaleY
                    }
                    ResolutionScaleMode.FIT_INSIDE -> {
                        baseX = vpW / 2.0 + (x - srcW / 2.0) * fitInsideScale
                        baseY = vpH / 2.0 + (y - srcH / 2.0) * fitInsideScale
                    }
                    ResolutionScaleMode.CENTER_FIT -> {
                        baseX = vpW / 2.0 + (x - srcW / 2.0) * uniformScale
                        baseY = vpH / 2.0 + (y - srcH / 2.0) * uniformScale
                    }
                }
            } else {
                baseX = x * fallbackVpRatioX
                baseY = y * fallbackVpRatioY
            }
            if (!hasCalibration) return baseX to baseY
            val cx = vpLeft + vpW / 2.0
            val cy = vpTop + vpH / 2.0
            val fx = cx + (baseX - vpW / 2.0) * calScaleX + calOffsetX
            val fy = cy + (baseY - vpH / 2.0) * calScaleY + calOffsetY
            return fx to fy
        }

        private fun inversePointRaw(x: Double, y: Double): Pair<Double, Double> {
            val baseX: Double
            val baseY: Double
            if (hasCalibration) {
                val cx = vpLeft + vpW / 2.0
                val cy = vpTop + vpH / 2.0
                baseX = vpW / 2.0 + (x - calOffsetX - cx) / calScaleX.coerceAtLeast(1e-6)
                baseY = vpH / 2.0 + (y - calOffsetY - cy) / calScaleY.coerceAtLeast(1e-6)
            } else {
                baseX = x
                baseY = y
            }
            if (!resolutionScaling) {
                return (baseX / fallbackVpRatioX.coerceAtLeast(1e-6)) to
                    (baseY / fallbackVpRatioY.coerceAtLeast(1e-6))
            }
            val ox: Double
            val oy: Double
            when (effectiveMode) {
                ResolutionScaleMode.ADAPTIVE -> {
                    ox = adaptiveInverseAxis(baseX, srcW.toDouble(), vpW.toDouble())
                    oy = adaptiveInverseAxis(baseY, srcH.toDouble(), vpH.toDouble())
                }
                ResolutionScaleMode.PROPORTIONAL -> {
                    ox = baseX / scaleX
                    oy = baseY / scaleY
                }
                ResolutionScaleMode.FIT_INSIDE -> {
                    val s = fitInsideScale.coerceAtLeast(1e-6)
                    ox = srcW / 2.0 + (baseX - vpW / 2.0) / s
                    oy = srcH / 2.0 + (baseY - vpH / 2.0) / s
                }
                ResolutionScaleMode.CENTER_FIT -> {
                    val s = uniformScale.coerceAtLeast(1e-6)
                    ox = srcW / 2.0 + (baseX - vpW / 2.0) / s
                    oy = srcH / 2.0 + (baseY - vpH / 2.0) / s
                }
            }
            return ox to oy
        }

        fun scalePoint(x: Int, y: Int): Pair<Int, Int> {
            if (!isScaling) return x to y
            val (fx, fy) = forwardPointRaw(x.toDouble(), y.toDouble())
            return fx.roundToInt().coerceIn(0, dstW - 1) to fy.roundToInt().coerceAtLeast(0).coerceAtMost(dstH - 1)
        }

        /** Maps a live screen coordinate back into the macro's authored [srcW]x[srcH] coordinate space. */
        fun unscalePoint(x: Int, y: Int): Pair<Int, Int> {
            if (!isScaling) return x to y
            val (ox, oy) = inversePointRaw(x.toDouble(), y.toDouble())
            val maxW = (if (srcW > 0) srcW else dstW) - 1
            val maxH = (if (srcH > 0) srcH else dstH) - 1
            return ox.roundToInt().coerceIn(0, maxW.coerceAtLeast(0)) to
                oy.roundToInt().coerceIn(0, maxH.coerceAtLeast(0))
        }

        /** Scales relative pixel offsets (such as ImageAction.offsetX / offsetY). */
        fun scaleDelta(dx: Int, dy: Int): Pair<Int, Int> {
            if (!isScaling) return dx to dy
            val (bx, by) = if (resolutionScaling) {
                when (effectiveMode) {
                    ResolutionScaleMode.ADAPTIVE -> (dx * uniformScale) to (dy * uniformScale)
                    ResolutionScaleMode.PROPORTIONAL -> (dx * scaleX) to (dy * scaleY)
                    ResolutionScaleMode.FIT_INSIDE -> (dx * fitInsideScale) to (dy * fitInsideScale)
                    ResolutionScaleMode.CENTER_FIT -> (dx * uniformScale) to (dy * uniformScale)
                }
            } else {
                (dx * fallbackVpRatioX) to (dy * fallbackVpRatioY)
            }
            return (bx * calScaleX).roundToInt() to (by * calScaleY).roundToInt()
        }

        /** Scales radial/linear pixel distances (such as ZoomAction.distancePx or jitterPx). */
        fun scaleDistance(px: Int): Int {
            if (!isScaling || px <= 0) return px
            val baseFactor = if (resolutionScaling) {
                when (effectiveMode) {
                    ResolutionScaleMode.ADAPTIVE -> fitInsideScale
                    ResolutionScaleMode.PROPORTIONAL -> min(scaleX, scaleY)
                    ResolutionScaleMode.FIT_INSIDE -> fitInsideScale
                    ResolutionScaleMode.CENTER_FIT -> uniformScale
                }
            } else min(fallbackVpRatioX, fallbackVpRatioY)
            val calFactor = min(calScaleX, calScaleY)
            return (px * baseFactor * calFactor).roundToInt().coerceAtLeast(1)
        }

        fun scaleRegion(region: Region): Region {
            if (!isScaling) return region
            val (fl, ft) = forwardPointRaw(region.left.toDouble(), region.top.toDouble())
            val (fr, fb) = forwardPointRaw(region.right.toDouble(), region.bottom.toDouble())
            val l = fl.roundToInt().coerceIn(0, (dstW - 1).coerceAtLeast(0))
            val t = ft.roundToInt().coerceIn(0, (dstH - 1).coerceAtLeast(0))
            val r = fr.roundToInt().coerceIn(l + 1, dstW.coerceAtLeast(l + 1))
            val b = fb.roundToInt().coerceIn(t + 1, dstH.coerceAtLeast(t + 1))
            return Region(l, t, r, b)
        }

        fun unscaleRegion(region: Region): Region {
            if (!isScaling) return region
            val maxW = if (srcW > 0) srcW else dstW
            val maxH = if (srcH > 0) srcH else dstH
            val (ol, ot) = inversePointRaw(region.left.toDouble(), region.top.toDouble())
            val (or, ob) = inversePointRaw(region.right.toDouble(), region.bottom.toDouble())
            val l = ol.roundToInt().coerceIn(0, (maxW - 1).coerceAtLeast(0))
            val t = ot.roundToInt().coerceIn(0, (maxH - 1).coerceAtLeast(0))
            val r = or.roundToInt().coerceIn(l + 1, maxW.coerceAtLeast(l + 1))
            val b = ob.roundToInt().coerceIn(t + 1, maxH.coerceAtLeast(t + 1))
            return Region(l, t, r, b)
        }

        fun scaleRecordedGesture(gesture: RecordedGesture): RecordedGesture {
            if (!isScaling) return gesture
            return gesture.copy(
                strokes = gesture.strokes.map { stroke ->
                    val scaled = ArrayList<Int>(stroke.points.size)
                    var i = 0
                    while (i + 1 < stroke.points.size) {
                        val (nx, ny) = scalePoint(stroke.points[i], stroke.points[i + 1])
                        scaled += nx
                        scaled += ny
                        i += 2
                    }
                    stroke.copy(points = scaled)
                }
            )
        }

        fun unscaleRecordedGesture(gesture: RecordedGesture): RecordedGesture {
            if (!isScaling) return gesture
            return gesture.copy(
                strokes = gesture.strokes.map { stroke ->
                    val orig = ArrayList<Int>(stroke.points.size)
                    var i = 0
                    while (i + 1 < stroke.points.size) {
                        val (ox, oy) = unscalePoint(stroke.points[i], stroke.points[i + 1])
                        orig += ox
                        orig += oy
                        i += 2
                    }
                    stroke.copy(points = orig)
                }
            )
        }

        /**
         * Ordered (scaleX, scaleY) candidates for matching a cropped image template across
         * any device resolution (phones, tablets, foldables, emulators, cloud phones).
         */
        fun templateScaleCandidates(): List<Pair<Double, Double>> {
            if (!isScaling) return listOf(1.0 to 1.0)
            val result = ArrayList<Pair<Double, Double>>(6)
            fun addUnique(sx: Double, sy: Double) {
                if (sx <= 0.1 || sy <= 0.1 || sx > 6.0 || sy > 6.0) return
                if (result.none { abs(it.first - sx) < 0.025 && abs(it.second - sy) < 0.025 }) {
                    result += sx to sy
                }
            }
            addUnique(uniformScale * calScaleX, uniformScale * calScaleY)
            addUnique(fitInsideScale * calScaleX, fitInsideScale * calScaleY)
            addUnique(scaleX * calScaleX, scaleY * calScaleY)
            if (resolutionScaling) {
                val longScale = max(vpW, vpH).toDouble() / max(srcW, srcH).toDouble()
                addUnique(longScale, longScale)
            }
            addUnique(1.0, 1.0)
            return result
        }

        fun describe(): String {
            val base = if (srcW > 0 && srcH > 0) "${srcW}×${srcH} → ${dstW}×${dstH} (${effectiveMode.label})" else "${dstW}×${dstH}"
            return if (hasCalibration) "$base + ${cleanCal.describe()}" else base
        }
    }

    /**
     * Builds a [ScreenTransform] for [macro] on a screen of [dstW]x[dstH], optionally composed
     * with per-device local [calibration].
     * Automatically aligns Portrait/Landscape orientation so macros authored for a landscape game
     * while saved from a portrait app UI never squash across swapped axes.
     */
    fun forMacro(
        macro: Macro,
        dstW: Int,
        dstH: Int,
        calibration: DeviceScreenCalibration = DeviceScreenCalibration()
    ): ScreenTransform {
        val cleanCal = calibration.sanitized()
        if (dstW <= 0 || dstH <= 0) {
            return ScreenTransform(
                srcW = macro.sourceWidth,
                srcH = macro.sourceHeight,
                dstW = dstW,
                dstH = dstH,
                mode = macro.scaleMode,
                enabled = false,
                calibration = cleanCal
            )
        }
        if (!macro.autoScaleResolution || macro.sourceWidth <= 0 || macro.sourceHeight <= 0) {
            return ScreenTransform(
                srcW = if (cleanCal.hasActiveAdjustment) dstW else macro.sourceWidth,
                srcH = if (cleanCal.hasActiveAdjustment) dstH else macro.sourceHeight,
                dstW = dstW,
                dstH = dstH,
                mode = macro.scaleMode,
                enabled = cleanCal.hasActiveAdjustment,
                calibration = cleanCal
            )
        }
        var effSrcW = macro.sourceWidth
        var effSrcH = macro.sourceHeight
        if ((effSrcW > effSrcH) != (dstW > dstH)) {
            val tmp = effSrcW
            effSrcW = effSrcH
            effSrcH = tmp
        }
        return ScreenTransform(
            srcW = effSrcW,
            srcH = effSrcH,
            dstW = dstW,
            dstH = dstH,
            mode = macro.scaleMode,
            enabled = true,
            calibration = cleanCal
        )
    }

    /** Returns true if [macro] contains any action with screen coordinates or search regions. */
    fun hasCoordinateActions(macro: Macro): Boolean = macro.allActionsSequence().any { a ->
        when (a) {
            is ClickAction, is LongPressAction, is SwipeAction, is ZoomAction, is ColorAction -> true
            is RecordAction -> a.gestures.isNotEmpty()
            is ImageAction -> a.region != null || a.allTargetImageNames().isNotEmpty()
            is TrackObjectAction -> a.region != null || a.allTemplateNames().isNotEmpty() ||
                a.interactionMode == TrackInteractionMode.DRAG_TO_POINT ||
                a.interactionMode == TrackInteractionMode.DRAG_FROM_POINT_TO_OBJECT
            is TextAction -> a.region != null
            is SelectAccountAction -> a.region != null
            is VariableAction -> a.region != null
            else -> false
        }
    }

    /**
     * Infers the true Portrait/Landscape source resolution of a legacy macro (with `sourceWidth == 0`)
     * on a device whose screen is [deviceW]x[deviceH] by checking whether any stored coordinates
     * extend past the short side along X (landscape) or Y (portrait).
     */
    fun inferSourceSizeForDevice(macro: Macro, deviceW: Int, deviceH: Int): Pair<Int, Int> {
        if (deviceW <= 0 || deviceH <= 0) return 0 to 0
        val shortSide = min(deviceW, deviceH)
        val longSide = max(deviceW, deviceH)
        var maxX = 0
        var maxY = 0
        for (a in macro.allActionsSequence()) {
            when (a) {
                is ClickAction -> {
                    maxX = max(maxX, a.x)
                    maxY = max(maxY, a.y)
                }
                is LongPressAction -> {
                    maxX = max(maxX, a.x)
                    maxY = max(maxY, a.y)
                }
                is SwipeAction -> {
                    maxX = max(maxX, max(a.x1, a.x2))
                    maxY = max(maxY, max(a.y1, a.y2))
                }
                is ZoomAction -> {
                    maxX = max(maxX, a.cx)
                    maxY = max(maxY, a.cy)
                }
                is ColorAction -> {
                    maxX = max(maxX, a.x)
                    maxY = max(maxY, a.y)
                }
                is ImageAction -> a.region?.let {
                    maxX = max(maxX, it.right)
                    maxY = max(maxY, it.bottom)
                }
                is TrackObjectAction -> {
                    if (a.interactionMode == TrackInteractionMode.DRAG_TO_POINT ||
                        a.interactionMode == TrackInteractionMode.DRAG_FROM_POINT_TO_OBJECT
                    ) {
                        maxX = max(maxX, a.targetX)
                        maxY = max(maxY, a.targetY)
                    }
                    a.region?.let {
                        maxX = max(maxX, it.right)
                        maxY = max(maxY, it.bottom)
                    }
                }
                is TextAction -> a.region?.let {
                    maxX = max(maxX, it.right)
                    maxY = max(maxY, it.bottom)
                }
                is SelectAccountAction -> a.region?.let {
                    maxX = max(maxX, it.right)
                    maxY = max(maxY, it.bottom)
                }
                is VariableAction -> a.region?.let {
                    maxX = max(maxX, it.right)
                    maxY = max(maxY, it.bottom)
                }
                is RecordAction -> a.gestures.forEach { g ->
                    g.strokes.forEach { s ->
                        var i = 0
                        while (i + 1 < s.points.size) {
                            maxX = max(maxX, s.points[i])
                            maxY = max(maxY, s.points[i + 1])
                            i += 2
                        }
                    }
                }
                else -> Unit
            }
        }
        return when {
            maxX > shortSide && maxY <= shortSide -> longSide to shortSide
            maxY > shortSide && maxX <= shortSide -> shortSide to longSide
            else -> deviceW to deviceH
        }
    }

    /** Ensures [macro] has a source resolution when authoring coordinates on a screen of [screenW]x[screenH]. */
    fun ensureAuthoringResolution(macro: Macro, screenW: Int, screenH: Int): Macro {
        if (screenW <= 0 || screenH <= 0) return macro
        if (macro.sourceWidth <= 0 || macro.sourceHeight <= 0) {
            return macro.copy(sourceWidth = screenW, sourceHeight = screenH)
        }
        if (!hasCoordinateActions(macro)) {
            return macro.copy(sourceWidth = screenW, sourceHeight = screenH)
        }
        return macro
    }

    /** Broad presets covering Phones (16:9..21:9, HD..QHD+), Tablets (16:10/4:3), Foldables & Emulators/CloudPhones (Redfinger). */
    val DEVICE_PRESETS: List<DevicePreset> = listOf(
        DevicePreset("Redfinger VIP 16:9 (720×1280)", 720, 1280),
        DevicePreset("Redfinger 18:9 (720×1440)", 720, 1440),
        DevicePreset("Redfinger KVIP FHD (1080×1920)", 1080, 1920),
        DevicePreset("Redfinger 18:9 FHD+ (1080×2160)", 1080, 2160),
        DevicePreset("HP 20:9 (1080×2400)", 1080, 2400),
        DevicePreset("HP 19.5:9 (1080×2340)", 1080, 2340),
        DevicePreset("HP 1.5K (1220×2712)", 1220, 2712),
        DevicePreset("HP QHD+ (1440×3200)", 1440, 3200),
        DevicePreset("HP 21:9 (1080×2520)", 1080, 2520),
        DevicePreset("HD+ 20:9 (720×1600)", 720, 1600),
        DevicePreset("16:9 540p (540×960)", 540, 960),
        DevicePreset("Tablet 16:10 (1600×2560)", 1600, 2560),
        DevicePreset("Tablet 16:10 (1200×1920)", 1200, 1920),
        DevicePreset("Tablet 4:3 (1536×2048)", 1536, 2048),
        DevicePreset("Foldable (1812×2176)", 1812, 2176)
    )

    /** Backward-compatible list of (width, height) presets. */
    val COMMON_PRESETS: List<Pair<Int, Int>> = DEVICE_PRESETS.map { it.width to it.height }
}
