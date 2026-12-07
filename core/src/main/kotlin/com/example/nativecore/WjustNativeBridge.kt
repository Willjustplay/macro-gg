package com.example.nativecore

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
}
