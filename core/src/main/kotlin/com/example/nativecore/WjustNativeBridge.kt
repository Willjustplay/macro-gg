package com.example.nativecore

import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure-JVM / Android JNI bridge to the Rust `libwjust_core.so` native engine.
 *
 * - Attempts to load `wjust_core` lazily once; if unavailable (e.g. unsupported ABI or plain JVM
 *   without host `.so`), [isAvailable] stays `false` and callers seamlessly use the Kotlin fallback.
 * - All Rust entrypoints are panic-safe (`catch_unwind`) so native issues never crash the app.
 */
object WjustNativeBridge {

    private const val LIB_NAME = "wjust_core"
    private val loadAttempted = AtomicBoolean(false)

    @Volatile
    private var loaded: Boolean = false

    @Volatile
    private var lastLoadError: String? = null

    /** True when `libwjust_core.so` is loaded and passed JNI self-test. */
    val isAvailable: Boolean
        get() {
            ensureLoaded()
            return loaded
        }

    /** Diagnostic message if native library loading failed, or `null` when loaded cleanly. */
    val loadError: String?
        get() {
            ensureLoaded()
            return lastLoadError
        }

    private fun ensureLoaded() {
        if (loadAttempted.get()) return
        synchronized(this) {
            if (loadAttempted.get()) return
            try {
                System.loadLibrary(LIB_NAME)
                val check = nativeSelfTest(10, 7)
                if (check == expectedSelfTestChecksum(10, 7)) {
                    loaded = true
                    lastLoadError = null
                } else {
                    loaded = false
                    lastLoadError = "Native self-test mismatch: got $check"
                }
            } catch (t: Throwable) {
                loaded = false
                lastLoadError = t.message ?: t::class.java.simpleName
            } finally {
                loadAttempted.set(true)
            }
        }
    }

    /** Returns the Rust native core version string, or `null` when running in Kotlin fallback mode. */
    fun version(): String? = if (isAvailable) runCatching { nativeVersion() }.getOrNull() else null

    /** Executes the deterministic JNI round-trip checksum, or `null` when native is unavailable. */
    fun selfTest(a: Int, b: Int): Int? = if (isAvailable) runCatching { nativeSelfTest(a, b) }.getOrNull() else null

    internal fun expectedSelfTestChecksum(a: Int, b: Int): Int = a * 31 + b + 0x574A

    // ---- Fase 1: WJM1 Crypto & MacroSecurity ----

    fun wjmEncrypt(zipBytes: ByteArray): ByteArray? =
        if (isAvailable) runCatching { nativeWjmEncrypt(zipBytes) }.getOrNull() else null

    fun wjmDecrypt(wjmBytes: ByteArray): ByteArray? =
        if (isAvailable) runCatching { nativeWjmDecrypt(wjmBytes) }.getOrNull() else null

    fun hashPassword(password: String, salt: String): String? =
        if (isAvailable) runCatching { nativeHashPassword(password, salt) }.getOrNull() else null

    fun computeMacroSeal(
        isLocked: Boolean,
        isPassive: Boolean,
        passiveEnabled: Boolean,
        expiresAtEpochMs: Long,
        lockPasswordHash: String,
        lockSalt: String,
        oneTimeImportToken: String
    ): String? = if (isAvailable) {
        runCatching {
            nativeComputeMacroSeal(
                isLocked,
                isPassive,
                passiveEnabled,
                expiresAtEpochMs,
                lockPasswordHash,
                lockSalt,
                oneTimeImportToken
            )
        }.getOrNull()
    } else null

    fun computeLegacySealV27(
        isLocked: Boolean,
        isPassive: Boolean,
        expiresAtEpochMs: Long,
        lockPasswordHash: String,
        lockSalt: String
    ): String? = if (isAvailable) {
        runCatching {
            nativeComputeLegacySealV27(isLocked, isPassive, expiresAtEpochMs, lockPasswordHash, lockSalt)
        }.getOrNull()
    } else null

    fun computeSetSeal(
        isLocked: Boolean,
        expiresAtEpochMs: Long,
        lockPasswordHash: String,
        lockSalt: String,
        oneTimeImportToken: String
    ): String? = if (isAvailable) {
        runCatching {
            nativeComputeSetSeal(isLocked, expiresAtEpochMs, lockPasswordHash, lockSalt, oneTimeImportToken)
        }.getOrNull()
    } else null

    fun computeOneTimeSeal(
        kind: Int,
        token: String,
        originId: String,
        exportedAtEpochMs: Long = 0L
    ): String? = if (isAvailable) {
        runCatching { nativeComputeOneTimeSeal(kind, token, originId, exportedAtEpochMs) }.getOrNull()
    } else null

    fun constantTimeEquals(a: String, b: String): Boolean? =
        if (isAvailable) runCatching { nativeConstantTimeEquals(a, b) }.getOrNull() else null

    // ---- Fase 2: Vision Hot Kernels ----

    fun dHash64(pixels: IntArray, width: Int, height: Int): Long? =
        if (isAvailable) runCatching { nativeDHash64(pixels, width, height) }.getOrNull() else null

    fun isSolidFreezeScreen(pixels: IntArray, width: Int, height: Int, maxAvgDeviation: Double): Boolean? =
        if (isAvailable) runCatching { nativeIsSolidFreezeScreen(pixels, width, height, maxAvgDeviation) }.getOrNull() else null

    fun frameChannelDownsampled(
        pixels: IntArray,
        fw: Int,
        fh: Int,
        left: Int,
        top: Int,
        w: Int,
        h: Int,
        factor: Int,
        channelOrdinal: Int
    ): FloatArray? = if (isAvailable) {
        runCatching {
            nativeFrameChannelDownsampled(pixels, fw, fh, left, top, w, h, factor, channelOrdinal)
        }.getOrNull()
    } else null

    fun scoreMap(
        imgData: FloatArray,
        iw: Int,
        ih: Int,
        zmData: FloatArray,
        tw: Int,
        th: Int,
        tMean: Float,
        zmSum: Double,
        tEnergy: Double,
        x0: Int,
        y0: Int,
        ow: Int,
        oh: Int,
        maxWorkers: Int
    ): FloatArray? = if (isAvailable) {
        runCatching {
            nativeScoreMap(imgData, iw, ih, zmData, tw, th, tMean, zmSum, tEnergy, x0, y0, ow, oh, maxWorkers)
        }.getOrNull()
    } else null

    fun verifyShapeAndColor(
        pixels: IntArray,
        fw: Int,
        fh: Int,
        rx: Int,
        ry: Int,
        tplW: Int,
        tplH: Int,
        pw: Int,
        ph: Int,
        stride: Int,
        hasColor: Boolean,
        tLuma: FloatArray,
        tRg: FloatArray?,
        tYb: FloatArray?,
        tChromaMag: FloatArray?,
        tGrayGx: FloatArray,
        tGrayGy: FloatArray,
        tGrayGradEnergy: Double,
        tRgbGrad: FloatArray?,
        tRgbGradEnergy: Double,
        rawNccScore: Double,
        matchModeOrdinal: Int
    ): Double? = if (isAvailable) {
        runCatching {
            nativeVerifyShapeAndColor(
                pixels, fw, fh, rx, ry, tplW, tplH, pw, ph, stride, hasColor,
                tLuma, tRg, tYb, tChromaMag, tGrayGx, tGrayGy, tGrayGradEnergy,
                tRgbGrad, tRgbGradEnergy, rawNccScore, matchModeOrdinal
            )
        }.getOrNull()
    } else null

    // ---- Fase 3: MovingObjectTracker & Zero-Copy Frame Capture ----

    fun computeMotionField(
        prevPixels: IntArray,
        currPixels: IntArray,
        fw: Int,
        fh: Int,
        regionLeft: Int,
        regionTop: Int,
        regionRight: Int,
        regionBottom: Int
    ): IntArray? = if (isAvailable) {
        runCatching {
            nativeComputeMotionField(
                prevPixels, currPixels, fw, fh, regionLeft, regionTop, regionRight, regionBottom
            )
        }.getOrNull()
    } else null

    fun scoreCoreRgbNcc(
        pixels: IntArray,
        fw: Int,
        fh: Int,
        pw: Int,
        ph: Int,
        weights: FloatArray,
        totalWeight: Float,
        rZm: FloatArray,
        gZm: FloatArray,
        bZm: FloatArray,
        energy: Double,
        left: Int,
        top: Int,
        winW: Int,
        winH: Int
    ): Double? = if (isAvailable) {
        runCatching {
            nativeScoreCoreRgbNcc(
                pixels, fw, fh, pw, ph, weights, totalWeight, rZm, gZm, bZm, energy, left, top, winW, winH
            )
        }.getOrNull()
    } else null

    fun scoreColorWindow(
        pixels: IntArray,
        fw: Int,
        fh: Int,
        fgWeight: FloatArray,
        sqrtFgDistinct: FloatArray,
        expectedFgDensity: Float,
        left: Int,
        top: Int,
        winW: Int,
        winH: Int
    ): Double? = if (isAvailable) {
        runCatching {
            nativeScoreColorWindow(
                pixels, fw, fh, fgWeight, sqrtFgDistinct, expectedFgDensity, left, top, winW, winH
            )
        }.getOrNull()
    } else null

    fun findHybridInBounds(
        pixels: IntArray,
        fw: Int,
        fh: Int,
        sigW: Int,
        sigH: Int,
        fgWeight: FloatArray,
        sqrtFgDistinct: FloatArray,
        expectedFgDensity: Float,
        hasChromaticSignature: Boolean,
        cpW: Int,
        cpH: Int,
        cpWeights: FloatArray,
        cpTotalWeight: Float,
        cpRZm: FloatArray,
        cpGZm: FloatArray,
        cpBZm: FloatArray,
        cpEnergy: Double,
        mpW: Int,
        mpH: Int,
        mpWeights: FloatArray,
        mpTotalWeight: Float,
        mpRZm: FloatArray,
        mpGZm: FloatArray,
        mpBZm: FloatArray,
        mpEnergy: Double,
        lpW: Int,
        lpH: Int,
        lpWeights: FloatArray?,
        lpTotalWeight: Float,
        lpRZm: FloatArray?,
        lpGZm: FloatArray?,
        lpBZm: FloatArray?,
        lpEnergy: Double,
        hasMotion: Boolean,
        mRegionLeft: Int,
        mRegionTop: Int,
        mCellSize: Int,
        mGridW: Int,
        mGridH: Int,
        mIsGlobalPan: Boolean,
        mIntegral: IntArray?,
        threshold: Double,
        rLeft: Int,
        rTop: Int,
        rRight: Int,
        rBottom: Int,
        scales: DoubleArray,
        matchMirrorX: Boolean,
        prioritizeMotion: Boolean,
        requireMovingBlob: Boolean
    ): DoubleArray? = if (isAvailable) {
        runCatching {
            nativeFindHybridInBounds(
                pixels, fw, fh, sigW, sigH, fgWeight, sqrtFgDistinct, expectedFgDensity, hasChromaticSignature,
                cpW, cpH, cpWeights, cpTotalWeight, cpRZm, cpGZm, cpBZm, cpEnergy,
                mpW, mpH, mpWeights, mpTotalWeight, mpRZm, mpGZm, mpBZm, mpEnergy,
                lpW, lpH, lpWeights, lpTotalWeight, lpRZm, lpGZm, lpBZm, lpEnergy,
                hasMotion, mRegionLeft, mRegionTop, mCellSize, mGridW, mGridH, mIsGlobalPan, mIntegral,
                threshold, rLeft, rTop, rRight, rBottom, scales, matchMirrorX, prioritizeMotion, requireMovingBlob
            )
        }.getOrNull()
    } else null

    /** Zero-copy converts a direct RGBA_8888 [ByteBuffer] (e.g. ImageReader plane) into packed ARGB [dstArgb]. */
    fun rgbaBufferToArgb(
        rgbaDirectBuffer: ByteBuffer,
        bufferLimit: Int,
        width: Int,
        height: Int,
        pixelStride: Int,
        rowStride: Int,
        forceOpaque: Boolean,
        dstArgb: IntArray
    ): Boolean {
        if (!isAvailable || !rgbaDirectBuffer.isDirect) return false
        return runCatching {
            nativeRgbaBufferToArgb(
                rgbaDirectBuffer, bufferLimit, width, height, pixelStride, rowStride, forceOpaque, dstArgb
            )
        }.getOrDefault(false)
    }

    /** Bilinear downsampler for packed ARGB pixels (used by low-RAM `/ss` JPEG capture). */
    fun downsampleArgb(
        srcPixels: IntArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): IntArray? = if (isAvailable) {
        runCatching { nativeDownsampleArgb(srcPixels, srcW, srcH, dstW, dstH) }.getOrNull()
    } else null

    @JvmStatic
    private external fun nativeVersion(): String?

    @JvmStatic
    private external fun nativeSelfTest(a: Int, b: Int): Int

    @JvmStatic
    private external fun nativeWjmEncrypt(zipBytes: ByteArray): ByteArray?

    @JvmStatic
    private external fun nativeWjmDecrypt(wjmBytes: ByteArray): ByteArray?

    @JvmStatic
    private external fun nativeHashPassword(password: String, salt: String): String?

    @JvmStatic
    private external fun nativeComputeMacroSeal(
        isLocked: Boolean,
        isPassive: Boolean,
        passiveEnabled: Boolean,
        expiresAtEpochMs: Long,
        lockPasswordHash: String,
        lockSalt: String,
        oneTimeImportToken: String
    ): String?

    @JvmStatic
    private external fun nativeComputeLegacySealV27(
        isLocked: Boolean,
        isPassive: Boolean,
        expiresAtEpochMs: Long,
        lockPasswordHash: String,
        lockSalt: String
    ): String?

    @JvmStatic
    private external fun nativeComputeSetSeal(
        isLocked: Boolean,
        expiresAtEpochMs: Long,
        lockPasswordHash: String,
        lockSalt: String,
        oneTimeImportToken: String
    ): String?

    @JvmStatic
    private external fun nativeComputeOneTimeSeal(
        kind: Int,
        token: String,
        originId: String,
        exportedAtEpochMs: Long
    ): String?

    @JvmStatic
    private external fun nativeConstantTimeEquals(a: String, b: String): Boolean

    @JvmStatic
    private external fun nativeDHash64(pixels: IntArray, width: Int, height: Int): Long

    @JvmStatic
    private external fun nativeIsSolidFreezeScreen(
        pixels: IntArray,
        width: Int,
        height: Int,
        maxAvgDeviation: Double
    ): Boolean

    @JvmStatic
    private external fun nativeFrameChannelDownsampled(
        pixels: IntArray,
        fw: Int,
        fh: Int,
        left: Int,
        top: Int,
        w: Int,
        h: Int,
        factor: Int,
        channelOrdinal: Int
    ): FloatArray?

    @JvmStatic
    private external fun nativeScoreMap(
        imgData: FloatArray,
        iw: Int,
        ih: Int,
        zmData: FloatArray,
        tw: Int,
        th: Int,
        tMean: Float,
        zmSum: Double,
        tEnergy: Double,
        x0: Int,
        y0: Int,
        ow: Int,
        oh: Int,
        maxWorkers: Int
    ): FloatArray?

    @JvmStatic
    private external fun nativeVerifyShapeAndColor(
        pixels: IntArray,
        fw: Int,
        fh: Int,
        rx: Int,
        ry: Int,
        tplW: Int,
        tplH: Int,
        pw: Int,
        ph: Int,
        stride: Int,
        hasColor: Boolean,
        tLuma: FloatArray,
        tRg: FloatArray?,
        tYb: FloatArray?,
        tChromaMag: FloatArray?,
        tGrayGx: FloatArray,
        tGrayGy: FloatArray,
        tGrayGradEnergy: Double,
        tRgbGrad: FloatArray?,
        tRgbGradEnergy: Double,
        rawNccScore: Double,
        matchModeOrdinal: Int
    ): Double

    @JvmStatic
    private external fun nativeComputeMotionField(
        prevPixels: IntArray,
        currPixels: IntArray,
        fw: Int,
        fh: Int,
        regionLeft: Int,
        regionTop: Int,
        regionRight: Int,
        regionBottom: Int
    ): IntArray?

    @JvmStatic
    private external fun nativeScoreCoreRgbNcc(
        pixels: IntArray,
        fw: Int,
        fh: Int,
        pw: Int,
        ph: Int,
        weights: FloatArray,
        totalWeight: Float,
        rZm: FloatArray,
        gZm: FloatArray,
        bZm: FloatArray,
        energy: Double,
        left: Int,
        top: Int,
        winW: Int,
        winH: Int
    ): Double

    @JvmStatic
    private external fun nativeScoreColorWindow(
        pixels: IntArray,
        fw: Int,
        fh: Int,
        fgWeight: FloatArray,
        sqrtFgDistinct: FloatArray,
        expectedFgDensity: Float,
        left: Int,
        top: Int,
        winW: Int,
        winH: Int
    ): Double

    @JvmStatic
    private external fun nativeFindHybridInBounds(
        pixels: IntArray,
        fw: Int,
        fh: Int,
        sigW: Int,
        sigH: Int,
        fgWeight: FloatArray,
        sqrtFgDistinct: FloatArray,
        expectedFgDensity: Float,
        hasChromaticSignature: Boolean,
        cpW: Int,
        cpH: Int,
        cpWeights: FloatArray,
        cpTotalWeight: Float,
        cpRZm: FloatArray,
        cpGZm: FloatArray,
        cpBZm: FloatArray,
        cpEnergy: Double,
        mpW: Int,
        mpH: Int,
        mpWeights: FloatArray,
        mpTotalWeight: Float,
        mpRZm: FloatArray,
        mpGZm: FloatArray,
        mpBZm: FloatArray,
        mpEnergy: Double,
        lpW: Int,
        lpH: Int,
        lpWeights: FloatArray?,
        lpTotalWeight: Float,
        lpRZm: FloatArray?,
        lpGZm: FloatArray?,
        lpBZm: FloatArray?,
        lpEnergy: Double,
        hasMotion: Boolean,
        mRegionLeft: Int,
        mRegionTop: Int,
        mCellSize: Int,
        mGridW: Int,
        mGridH: Int,
        mIsGlobalPan: Boolean,
        mIntegral: IntArray?,
        threshold: Double,
        rLeft: Int,
        rTop: Int,
        rRight: Int,
        rBottom: Int,
        scales: DoubleArray,
        matchMirrorX: Boolean,
        prioritizeMotion: Boolean,
        requireMovingBlob: Boolean
    ): DoubleArray?

    @JvmStatic
    private external fun nativeRgbaBufferToArgb(
        rgbaDirectBuffer: ByteBuffer,
        bufferLimit: Int,
        width: Int,
        height: Int,
        pixelStride: Int,
        rowStride: Int,
        forceOpaque: Boolean,
        dstArgb: IntArray
    ): Boolean

    @JvmStatic
    private external fun nativeDownsampleArgb(
        srcPixels: IntArray,
        srcW: Int,
        srcH: Int,
        dstW: Int,
        dstH: Int
    ): IntArray?
}
