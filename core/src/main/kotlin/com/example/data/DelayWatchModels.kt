package com.example.data

import kotlinx.serialization.Serializable

/** Condition kind evaluated inside a [DelayWatchRule] during an action's delay or [WaitAction]. */
@Serializable
enum class DelayWatchConditionType(val label: String, val shortLabel: String) {
    IMAGE("Cari Gambar", "Gambar"),
    VARIABLE("Cek Variabel", "Variabel")
}

/** Flow behavior after a [DelayWatchRule] triggers and finishes its optional click / [DelayWatchRule.onMatchActions]. */
@Serializable
enum class DelayWatchAfterMatch(
    val label: String,
    val shortLabel: String,
    val description: String
) {
    END_DELAY_CONTINUE(
        "Akhiri Jeda → Lanjut Aksi Berikutnya",
        "Akhiri Jeda",
        "Segera hentikan sisa jeda setelah aksi dijalankan lalu langsung lanjut ke aksi berikutnya."
    ),
    CONTINUE_REMAINING_DELAY(
        "Lanjutkan Sisa Jeda",
        "Lanjut Sisa Jeda",
        "Setelah aksi selesai, teruskan menghitung sisa waktu jeda sampai habis (cocok untuk tutup iklan/popup)."
    ),
    RESET_DELAY(
        "Reset Timer Jeda dari Awal",
        "Reset Jeda",
        "Mulai ulang hitungan waktu jeda penuh dari awal setelah aksi dijalankan."
    ),
    SWITCH_BRANCH(
        "Pindah ke Jalur Cabang (Permanen)",
        "Pindah Cabang",
        "Akhiri jeda dan langsung beralih permanen ke jalur cabang tujuan."
    ),
    CALL_BRANCH_RETURN(
        "Singgah ke Jalur Cabang → Lanjut Sisa Jeda",
        "Singgah Cabang",
        "Jalankan seluruh langkah di jalur cabang tujuan lalu kembali meneruskan sisa waktu jeda."
    ),
    RESTART_MACRO(
        "Ulangi Macro dari Awal",
        "Ulangi Macro",
        "Akhiri jeda dan langsung ulangi macro dari langkah pertama."
    ),
    STOP_MACRO(
        "Hentikan Macro",
        "Stop Macro",
        "Akhiri jeda dan hentikan eksekusi macro."
    )
}

/**
 * Single image or variable condition monitored while waiting during a [WaitAction] or an action's
 * post-execution [Action.delayAfterMs].
 */
@Serializable
data class DelayWatchRule(
    val id: String = newId(),
    val enabled: Boolean = true,
    /** Optional creator-friendly label (e.g. "Popup Iklan", "Stamina Penuh"). */
    val label: String = "",
    /** What to monitor during the delay: an image template or a macro variable (optionally updated via live OCR). */
    val conditionType: DelayWatchConditionType = DelayWatchConditionType.IMAGE,

    // --- IMAGE condition fields ---
    /** Template filename inside the image library when [conditionType] == IMAGE. */
    val imageName: String = "",
    /** Similarity threshold 0.50..0.99 for IMAGE matching. */
    val threshold: Float = 0.80f,
    /** Verification mode controlling shape & RGB color matching for IMAGE. */
    val matchMode: ImageMatchMode = ImageMatchMode.SHAPE_AND_COLOR,
    /** Tap automatically at the center of the detected image before executing [onMatchActions]. */
    val clickOnFound: Boolean = true,
    /** Optional authoring-pixel X/Y offset applied when [clickOnFound] is true. */
    val clickOffsetX: Int = 0,
    val clickOffsetY: Int = 0,

    // --- VARIABLE condition fields ---
    val variableName: String = "hitung",
    val variableScope: VariableScope = VariableScope.SESSION,
    val variableOp: VariableCompareOp = VariableCompareOp.GREATER_OR_EQUAL,
    val targetValue: Double = 1.0,
    /** When non-blank, compares [variableName] against the live value of [compareToVariable] instead of [targetValue]. */
    val compareToVariable: String = "",
    /**
     * Optional live OCR update for VARIABLE rules: on each scan tick, reads an OCR number from [region]
     * (or whole screen) and updates [variableName] before evaluating [variableOp].
     */
    val readOcrBeforeCheck: Boolean = false,

    // --- Optional restricted screen scan region (used by IMAGE and VARIABLE+OCR) ---
    val region: Region? = null,

    // --- Reaction & flow control when condition matches ---
    /** Arbitrary actions executed whenever this rule triggers during the delay. */
    val onMatchActions: List<Action> = emptyList(),
    /** Controls whether the delay ends, continues remaining time, resets, switches branch, restarts, or stops. */
    val afterMatch: DelayWatchAfterMatch = DelayWatchAfterMatch.END_DELAY_CONTINUE,
    /** Target [MacroBranch.id] (empty = Jalur Utama) when [afterMatch] is SWITCH_BRANCH or CALL_BRANCH_RETURN. */
    val targetBranchId: String = "",
    val targetBranchName: String = "",

    // --- Anti-spam controls when remaining delay continues ---
    /** Minimum cooldown (ms) before this same rule can trigger again within the same delay window. */
    val cooldownMs: Long = 1000L,
    /** Max times this rule can trigger within a single delay window (0 = unlimited). */
    val maxTriggers: Int = 0
) {
    fun displayLabel(orderIndex: Int = 1): String {
        val clean = label.trim()
        if (clean.isNotBlank()) return clean
        return when (conditionType) {
            DelayWatchConditionType.IMAGE -> {
                val base = imageName.substringAfterLast('/').removeSuffix(".png").trim()
                if (base.isNotBlank()) base else "Gambar #$orderIndex"
            }
            DelayWatchConditionType.VARIABLE -> {
                val v = variableName.trim().ifBlank { "hitung" }
                val rhs = compareToVariable.trim().ifBlank { formatDelayWatchNumber(targetValue) }
                "$v ${variableOp.symbol} $rhs"
            }
        }
    }

    fun conditionSummary(): String = when (conditionType) {
        DelayWatchConditionType.IMAGE -> {
            val img = imageName.substringAfterLast('/').removeSuffix(".png").ifBlank { "(belum pilih gambar)" }
            val clickTag = if (clickOnFound) " • klik" else ""
            val areaTag = if (region != null) " • area" else ""
            "🖼️ $img (${(threshold * 100).toInt()}%$clickTag$areaTag)"
        }
        DelayWatchConditionType.VARIABLE -> {
            val v = variableName.trim().ifBlank { "hitung" }
            val rhs = compareToVariable.trim().ifBlank { formatDelayWatchNumber(targetValue) }
            val ocrTag = if (readOcrBeforeCheck) " [OCR]" else ""
            "🔢 $v ${variableOp.symbol} $rhs$ocrTag"
        }
    }

    fun withNewIds(): DelayWatchRule = copy(
        id = newId(),
        onMatchActions = onMatchActions.cloneWithRemappedIds()
    )

    internal fun withMappedIds(idMap: Map<String, String>): DelayWatchRule = copy(
        id = newId(),
        onMatchActions = onMatchActions.map { it.withMappedIds(idMap) }
    )
}

/**
 * Per-action delay monitoring configuration stored inside [Macro.delayWatchers] keyed by [Action.id].
 * Active during [WaitAction.durationMs] (for WaitAction) or [Action.delayAfterMs] (for all other actions).
 */
@Serializable
data class DelayWatchConfig(
    /** Master ON/OFF switch for monitoring during this action's delay. */
    val enabled: Boolean = false,
    /** Scan interval in milliseconds (150..5000 ms, default 400 ms). */
    val checkIntervalMs: Long = 400L,
    /** Ordered priority list of Image / Variable watch rules evaluated during the delay. */
    val rules: List<DelayWatchRule> = emptyList()
) {
    fun activeRules(): List<DelayWatchRule> = if (!enabled) emptyList() else rules.filter { it.enabled }

    fun hasActiveWatchers(): Boolean = enabled && rules.any { it.enabled }

    fun withNewIds(): DelayWatchConfig = copy(rules = rules.map { it.withNewIds() })

    internal fun withMappedIds(idMap: Map<String, String>): DelayWatchConfig =
        copy(rules = rules.map { it.withMappedIds(idMap) })
}

/** Helper functions for [DelayWatchConfig] & [DelayWatchRule]. */
object DelayWatchSupport {
    private const val RULE_TARGET_PREFIX = "__DELAY_WATCH_RULE__:"

    /** True for actions that can have a monitored delay (WaitAction or actions with post-action delay). */
    fun supportsDelayWatch(action: Action): Boolean = when (action) {
        is StopAction, is RestartAction -> false
        else -> true
    }

    /** Returns the configured base delay duration (ms) that this watcher monitors for [action]. */
    fun configuredDelayMs(action: Action): Long = when (action) {
        is WaitAction -> action.durationMs.coerceAtLeast(0L)
        else -> action.delayAfterMs.coerceAtLeast(0L)
    }

    /** Encodes a composite target ID so overlay Crop & Region pickers bind directly to a [DelayWatchRule]. */
    fun encodeRuleTargetId(actionId: String, ruleId: String): String =
        "$RULE_TARGET_PREFIX$actionId:$ruleId"

    /** Decodes [encodeRuleTargetId] back to `(actionId, ruleId)`, or null if not a Delay Watch rule target. */
    fun parseRuleTargetId(raw: String?): Pair<String, String>? {
        if (raw.isNullOrBlank() || !raw.startsWith(RULE_TARGET_PREFIX)) return null
        val rest = raw.removePrefix(RULE_TARGET_PREFIX)
        val sep = rest.indexOf(':')
        if (sep <= 0 || sep >= rest.lastIndex) return null
        val actionId = rest.substring(0, sep).trim()
        val ruleId = rest.substring(sep + 1).trim()
        if (actionId.isEmpty() || ruleId.isEmpty()) return null
        return actionId to ruleId
    }

    /** Human-readable compact duration string (e.g. "30d", "1.5d", "500ms"). */
    fun formatDurationShort(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        if (safe < 1000L) return "${safe}ms"
        val sec = safe / 1000.0
        return if (safe % 1000L == 0L) {
            "${safe / 1000L}d"
        } else {
            val rounded = java.math.BigDecimal.valueOf(sec).setScale(1, java.math.RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString()
            "${rounded}d"
        }
    }

    /** Builds a compact badge text for action cards when [config] has active watch rules. */
    fun badgeSummary(action: Action, config: DelayWatchConfig?): String? {
        if (config == null || !config.hasActiveWatchers()) return null
        val active = config.activeRules()
        val imgCount = active.count { it.conditionType == DelayWatchConditionType.IMAGE }
        val varCount = active.count { it.conditionType == DelayWatchConditionType.VARIABLE }
        val parts = ArrayList<String>(2)
        if (imgCount > 0) parts += "🖼️ $imgCount gambar"
        if (varCount > 0) parts += "🔢 $varCount variabel"
        val durMs = configuredDelayMs(action)
        val durTag = if (durMs > 0L) " (${formatDurationShort(durMs)})" else " (atur jeda!)"
        return "⏱️ Pantau Jeda$durTag: ${parts.joinToString(" • ")}"
    }

    /** Collects all distinct variable names already configured anywhere inside [macro] for UI suggestions. */
    fun knownVariableNames(macro: Macro): List<String> = buildSet {
        for (a in macro.allActionsSequence()) {
            when (a) {
                is VariableAction -> a.variableName.trim().takeIf { it.isNotBlank() }?.let(::add)
                is CheckVariableAction -> {
                    a.variableName.trim().takeIf { it.isNotBlank() }?.let(::add)
                    a.compareToVariable.trim().takeIf { it.isNotBlank() }?.let(::add)
                }
                is BranchRouterAction -> {
                    a.rules.forEach { r ->
                        if (r.conditionType == BranchConditionType.VARIABLE) {
                            r.variableName.trim().takeIf { it.isNotBlank() }?.let(::add)
                            r.variableCompareToVar.trim().takeIf { it.isNotBlank() }?.let(::add)
                        }
                    }
                }
                else -> Unit
            }
        }
        macro.delayWatchers.values.forEach { cfg ->
            cfg.rules.forEach { r ->
                if (r.conditionType == DelayWatchConditionType.VARIABLE) {
                    r.variableName.trim().takeIf { it.isNotBlank() }?.let(::add)
                    r.compareToVariable.trim().takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
    }.toList()
}

private fun formatDelayWatchNumber(v: Double): String =
    if (v == v.toLong().toDouble()) {
        v.toLong().toString()
    } else {
        java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()
    }

/** Updates [WaitAction.durationMs] or [Action.delayAfterMs] for any delay-capable action. */
fun Action.withConfiguredDelayMs(ms: Long): Action {
    val safe = ms.coerceAtLeast(0L)
    return when (this) {
        is WaitAction -> copy(durationMs = safe)
        is ClickAction -> copy(delayAfterMs = safe)
        is LongPressAction -> copy(delayAfterMs = safe)
        is SwipeAction -> copy(delayAfterMs = safe)
        is ZoomAction -> copy(delayAfterMs = safe)
        is ImageAction -> copy(delayAfterMs = safe)
        is TrackObjectAction -> copy(delayAfterMs = safe)
        is ColorAction -> copy(delayAfterMs = safe)
        is TextAction -> copy(delayAfterMs = safe)
        is LoopAction -> copy(delayAfterMs = safe)
        is RunMacroAction -> copy(delayAfterMs = safe)
        is RecordAction -> copy(delayAfterMs = safe)
        is FinishMacroAction -> copy(delayAfterMs = safe)
        is JumpAction -> copy(delayAfterMs = safe)
        is ExitAppAction -> copy(delayAfterMs = safe)
        is LaunchAppAction -> copy(delayAfterMs = safe)
        is GoToBranchAction -> copy(delayAfterMs = safe)
        is BranchRouterAction -> copy(delayAfterMs = safe)
        is SwitchAccountAction -> copy(delayAfterMs = safe)
        is SelectAccountAction -> copy(delayAfterMs = safe)
        is VariableAction -> copy(delayAfterMs = safe)
        is CheckVariableAction -> copy(delayAfterMs = safe)
        is NotifyAction -> copy(delayAfterMs = safe)
        is StopAction, is RestartAction -> this
    }
}

