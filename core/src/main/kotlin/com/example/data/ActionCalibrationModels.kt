package com.example.data

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** Supported action categories for Per-Action Calibration (strictly Image & Number OCR actions). */
@Serializable
enum class ActionCalibrationKind(val label: String) {
    IMAGE("Aksi Gambar"),
    NUMBER("Aksi Angka (OCR)")
}

/**
 * Creator-configured per-action calibration permission stored inside [Macro.actionCalibrations]
 * keyed by [Action.id]. Travels inside `.zip` and `.wjm` exports so locked/encrypted macros can
 * selectively allow players to recalibrate ONLY explicitly approved Image / Number actions without
 * exposing macro logic or breaking tamper seals.
 */
@Serializable
data class ActionCalibrationSpec(
    /** Master creator switch ON/OFF for this action (default OFF). */
    val enabled: Boolean = false,
    /**
     * Stable key preserved across `.zip`/`.wjm` export & re-import ID remapping so a player's
     * saved local calibration survives macro updates / deadline extensions.
     */
    val stableKey: String = "",
    /** Safe user-facing label shown in Wjust Player (e.g. "Tombol Serang", "Batas Gold"). */
    val label: String = "",
    /** Action category: strictly IMAGE or NUMBER. */
    val kind: ActionCalibrationKind = ActionCalibrationKind.IMAGE,
    /** For IMAGE: allow player to crop/replace the local target PNG template on their device. */
    val allowReplaceImage: Boolean = true,
    /** For NUMBER (numeric TextAction): allow player to change the target threshold number. */
    val allowEditNumber: Boolean = true,
    /** For IMAGE & NUMBER: allow player to adjust the screen search / OCR reading region. */
    val allowAdjustRegion: Boolean = true
) {
    fun effectiveStableKey(fallbackActionId: String): String =
        stableKey.trim().ifBlank { fallbackActionId.trim() }

    fun displayLabel(fallback: String): String =
        label.trim().ifBlank { fallback }
}

/**
 * Device-local override for a single calibratable Image or Number action.
 * Stored strictly locally on the device (`LocalStore` / `PlayerStore`) — NEVER exported into
 * `.zip` or `.wjm` bundles and NEVER mutates the encrypted macro JSON or tamper seal.
 */
@Serializable
data class ActionCalibrationOverride(
    /** Local ON/OFF toggle on the player's device (preserves values when temporarily switched off). */
    val enabled: Boolean = true,
    /** Physical screen width/height when this override was captured (for 1:1 template & region scaling). */
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
    /** Local PNG file name inside `action_cal_images/` (blank = use original `.wjm` template). */
    val overrideImageFile: String = "",
    /** Local target number override for numeric [TextAction] (null = use original `.wjm` targetNumber). */
    val targetNumber: Double? = null,
    /** Local search / OCR region in device physical pixels (null = use original `.wjm` region). */
    val region: Region? = null,
    /** True when the player explicitly chose "Seluruh Layar" as their region override. */
    val fullScreenRegionOverride: Boolean = false,
    val updatedAt: Long = 0L
) {
    fun hasImageOverride(): Boolean = overrideImageFile.isNotBlank()
    fun hasNumberOverride(): Boolean = targetNumber != null
    fun hasRegionOverride(): Boolean = fullScreenRegionOverride || region != null
    fun hasAnyOverride(): Boolean = hasImageOverride() || hasNumberOverride() || hasRegionOverride()

    /** Maps the saved device-pixel [region] into target [dstW]x[dstH] (1:1 when sizes match). */
    fun scaledRegionFor(dstW: Int, dstH: Int): Region? {
        if (fullScreenRegionOverride) return null
        val r = region ?: return null
        val safeDstW = dstW.coerceAtLeast(4)
        val safeDstH = dstH.coerceAtLeast(4)
        val srcW = if (screenWidth > 10) screenWidth else safeDstW
        val srcH = if (screenHeight > 10) screenHeight else safeDstH
        val rx = safeDstW.toDouble() / srcW.toDouble()
        val ry = safeDstH.toDouble() / srcH.toDouble()
        val l = (r.left * rx).roundToInt().coerceIn(0, safeDstW - 2)
        val t = (r.top * ry).roundToInt().coerceIn(0, safeDstH - 2)
        val ri = (r.right * rx).roundToInt().coerceIn(l + 2, safeDstW)
        val bo = (r.bottom * ry).roundToInt().coerceIn(t + 2, safeDstH)
        return Region(l, t, ri, bo)
    }

    /** Computes template scale factors from calibrated screen size to current capture frame size (1.0 when equal). */
    fun templateScaleForFrame(frameW: Int, frameH: Int): Pair<Double, Double> {
        if (screenWidth <= 10 || screenHeight <= 10 || frameW <= 10 || frameH <= 10) {
            return 1.0 to 1.0
        }
        val sx = (frameW.toDouble() / screenWidth.toDouble()).coerceIn(0.35, 3.0)
        val sy = (frameH.toDouble() / screenHeight.toDouble()).coerceIn(0.35, 3.0)
        return sx to sy
    }
}

/**
 * Safe read-only projection of a creator-approved calibratable action exposed to Wjust Player
 * and locked Studio macros (intentionally omits branches, thresholds, images, and secret logic).
 */
data class CalibratableActionItem(
    val macroId: String,
    val macroOriginId: String,
    val macroName: String,
    val actionId: String,
    val stableKey: String,
    val storageKey: String,
    val displayLabel: String,
    val kind: ActionCalibrationKind,
    val spec: ActionCalibrationSpec,
    /** Present only for numeric [TextAction]. */
    val compareMode: TextCompareMode? = null,
    val defaultTargetNumber: Double? = null,
    /** True when the action is a numeric [TextAction] whose target number can be edited. */
    val supportsNumberEdit: Boolean = false,
    val defaultRegion: Region? = null,
    val defaultImageName: String = ""
)

/**
 * Pure-Kotlin helper restricting Per-Action Calibration strictly to Image ([ImageAction]) and
 * Number OCR ([TextAction] with numeric compareMode, and [VariableAction] with READ_OCR_NUMBER).
 */
object ActionCalibrationSupport {

    fun supportsCalibration(action: Action): Boolean = kindFor(action) != null

    fun kindFor(action: Action): ActionCalibrationKind? = when {
        action is ImageAction -> ActionCalibrationKind.IMAGE
        action is TextAction && action.compareMode.isNumeric -> ActionCalibrationKind.NUMBER
        action is VariableAction && action.operation == VariableOperation.READ_OCR_NUMBER -> ActionCalibrationKind.NUMBER
        else -> null
    }

    fun supportsNumberEdit(action: Action): Boolean =
        action is TextAction && action.compareMode.isNumeric

    fun defaultSpecFor(action: Action): ActionCalibrationSpec? {
        val kind = kindFor(action) ?: return null
        return ActionCalibrationSpec(
            enabled = false,
            stableKey = action.id,
            label = "",
            kind = kind,
            allowReplaceImage = kind == ActionCalibrationKind.IMAGE,
            allowEditNumber = supportsNumberEdit(action),
            allowAdjustRegion = true
        )
    }

    fun defaultLabelFor(action: Action, orderIndex: Int = 1): String = when {
        action is ImageAction -> {
            val clean = action.imageName.substringAfterLast('/').removeSuffix(".png").trim()
            if (clean.isNotBlank()) "Gambar: $clean" else "Aksi Gambar #$orderIndex"
        }
        action is TextAction && action.compareMode.isNumeric ->
            "Angka ${action.compareMode.shortLabel} #$orderIndex"
        action is VariableAction && action.operation == VariableOperation.READ_OCR_NUMBER ->
            "Baca Angka OCR #$orderIndex"
        else -> "Kalibrasi #$orderIndex"
    }

    fun macroOriginKey(macro: Macro): String =
        macro.originId.trim().ifBlank { macro.id.trim() }

    fun storageKey(macroOriginId: String, stableKey: String): String =
        "${macroOriginId.trim()}|${stableKey.trim()}"

    fun storageKey(macro: Macro, actionId: String): String? {
        val spec = macro.actionCalibrations[actionId] ?: return null
        if (!spec.enabled) return null
        return storageKey(macroOriginKey(macro), spec.effectiveStableKey(actionId))
    }

    /**
     * Collects all creator-approved calibratable Image & Number actions across [rootMacro], its
     * linked sub-macros (`RunMacroAction` / `FinishMacroAction`), and (when [includeSetSiblings]
     * is true) all member macros of the same [MacroSet].
     */
    fun collectCalibratableItems(
        rootMacro: Macro,
        allMacros: List<Macro>,
        includeSetSiblings: Boolean = true
    ): List<CalibratableActionItem> {
        val byId = allMacros.associateBy { it.id }
        val orderedMacros = ArrayList<Macro>()
        val seenMacroIds = LinkedHashSet<String>()

        fun visitMacro(m: Macro) {
            if (!seenMacroIds.add(m.id)) return
            orderedMacros += m
            for (act in m.allActionsSequence()) {
                when {
                    act is RunMacroAction && act.targetMacroId.isNotBlank() ->
                        byId[act.targetMacroId]?.let { visitMacro(it) }
                    act is FinishMacroAction &&
                        act.mode == FinishMacroMode.SWITCH_TO_SPECIFIC_ACTIVE &&
                        act.targetMacroId.isNotBlank() ->
                        byId[act.targetMacroId]?.let { visitMacro(it) }
                }
            }
        }
        visitMacro(rootMacro)
        if (includeSetSiblings && rootMacro.setId.isNotBlank()) {
            allMacros.filter { it.setId == rootMacro.setId }.forEach { visitMacro(it) }
        }

        val items = ArrayList<CalibratableActionItem>()
        var idx = 0
        for (m in orderedMacros) {
            if (m.actionCalibrations.isEmpty()) continue
            val originKey = macroOriginKey(m)
            val seenActionIds = HashSet<String>()
            for (act in m.allActionsSequence()) {
                if (!seenActionIds.add(act.id)) continue
                val kind = kindFor(act) ?: continue
                val spec = m.actionCalibrations[act.id] ?: continue
                if (!spec.enabled) continue
                idx++
                val stableKey = spec.effectiveStableKey(act.id)
                val fallbackLabel = defaultLabelFor(act, idx)
                val normSpec = spec.copy(
                    stableKey = stableKey,
                    kind = kind,
                    allowReplaceImage = if (kind == ActionCalibrationKind.IMAGE) spec.allowReplaceImage else false,
                    allowEditNumber = if (supportsNumberEdit(act)) spec.allowEditNumber else false
                )
                items += CalibratableActionItem(
                    macroId = m.id,
                    macroOriginId = originKey,
                    macroName = m.name,
                    actionId = act.id,
                    stableKey = stableKey,
                    storageKey = storageKey(originKey, stableKey),
                    displayLabel = normSpec.displayLabel(fallbackLabel),
                    kind = kind,
                    spec = normSpec,
                    compareMode = (act as? TextAction)?.compareMode,
                    defaultTargetNumber = (act as? TextAction)?.targetNumber,
                    supportsNumberEdit = supportsNumberEdit(act),
                    defaultRegion = when (act) {
                        is ImageAction -> act.region
                        is TextAction -> act.region
                        is VariableAction -> act.region
                        else -> null
                    },
                    defaultImageName = (act as? ImageAction)?.imageName.orEmpty()
                )
            }
        }
        return items
    }
}
