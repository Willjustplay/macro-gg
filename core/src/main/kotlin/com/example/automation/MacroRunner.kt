package com.example.automation

import com.example.data.AccountFailBehavior
import com.example.data.AccountOcrMatchMode
import com.example.data.AccountProfile
import com.example.data.AccountRotationMode
import com.example.data.AccountScrollDirection
import com.example.data.AccountSwitchMethod
import com.example.data.AccountTriggerMode
import com.example.data.Action
import com.example.data.ActionCalibrationOverride
import com.example.data.ActionCalibrationSpec
import com.example.data.ActionCalibrationSupport
import com.example.data.ActionRemoteControl
import com.example.data.AiErrorType
import com.example.data.AiMatchCandidate
import com.example.data.AiMatchVerdict
import com.example.data.AiPluginConfig
import com.example.data.AiRecoveryKind
import com.example.data.AiScreenDiagnosis
import com.example.data.BannedColor
import com.example.data.BannedImageMode
import com.example.data.RemoteActionMode
import com.example.data.BranchConditionType
import com.example.data.BranchNavigationMode
import com.example.data.BranchOutcomeAction
import com.example.data.BranchRouteRule
import com.example.data.BranchRouterAction
import com.example.data.CheckVariableAction
import com.example.data.ClickAction
import com.example.data.ColorAction
import com.example.data.DelayWatchAfterMatch
import com.example.data.DelayWatchConditionType
import com.example.data.DelayWatchConfig
import com.example.data.DelayWatchRule
import com.example.data.DelayWatchSupport
import com.example.data.DeviceScreenCalibration
import com.example.data.ExitAppAction
import com.example.data.ExitAppMode
import com.example.data.FarmingStatsCalculator
import com.example.data.FinishMacroAction
import com.example.data.FinishMacroMode
import com.example.data.GoToBranchAction
import com.example.data.HumanizerPreset
import com.example.data.ImageAction
import com.example.data.ImageMatchMode
import com.example.data.JumpAction
import com.example.data.JumpMode
import com.example.data.LaunchAppAction
import com.example.data.LongPressAction
import com.example.data.LoopAction
import com.example.data.Macro
import com.example.data.MacroSecurity
import com.example.data.MacroSet
import com.example.data.MultiImageScanMode
import com.example.data.NotFoundMode
import com.example.data.NotifyAction
import com.example.data.NotifyLevel
import com.example.data.RecordAction
import com.example.data.RecordedGesture
import com.example.data.RecentsSwipeDirection
import com.example.data.RestartAction
import com.example.data.RunMacroAction
import com.example.data.SelectAccountAction
import com.example.data.StopAction
import com.example.data.StuckRecoveryMode
import com.example.data.SwipeAction
import com.example.data.SwitchAccountAction
import com.example.data.TextAction
import com.example.data.TrackInteractionMode
import com.example.data.TrackObjectAction
import com.example.data.VariableAction
import com.example.data.VariableOperation
import com.example.data.VariableScope
import com.example.data.WaitAction
import com.example.data.ZoomAction
import com.example.data.Region
import com.example.data.ResolutionScaler
import com.example.data.actionsForBranch
import com.example.data.branchDisplayName
import com.example.data.findAction
import com.example.data.kind
import com.example.data.ownerListForAction
import com.example.data.summary
import com.example.vision.ColorUtil
import com.example.vision.Frame
import com.example.vision.MatchResult
import com.example.vision.MovingObjectTracker
import com.example.vision.OcrBlock
import com.example.vision.PreparedTemplate
import com.example.vision.TemplateMatchMode
import com.example.vision.TemplateMatcher
import com.example.vision.TextConditionEvaluator
import com.example.vision.VisionAiHash
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.random.Random

/** Abstraction over OS gesture/capture/storage so [MacroRunner] is pure and unit-testable. */
interface MacroRuntime {
    val screenWidth: Int get() = 1080
    val screenHeight: Int get() = 2400
    /** Optional per-device local coordinate calibration (offsets, fine scale, notch/game-area margins). */
    fun screenCalibration(): DeviceScreenCalibration = DeviceScreenCalibration()
    fun isStopped(): Boolean
    suspend fun waitIfPaused()
    suspend fun sleep(ms: Long)
    suspend fun click(x: Int, y: Int, durationMs: Long): Boolean
    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean
    suspend fun swipeCurved(
        x1: Int,
        y1: Int,
        cx: Int,
        cy: Int,
        x2: Int,
        y2: Int,
        durationMs: Long
    ): Boolean = swipe(x1, y1, x2, y2, durationMs)
    suspend fun zoom(cx: Int, cy: Int, zoomIn: Boolean, distancePx: Int, durationMs: Long): Boolean = true
    suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float): Boolean
    /** Dispatches a single Android Back button press (used by AI popup/dialog recovery). */
    suspend fun pressBack(): Boolean = false
    /** Returns the last known foreground package name (used by AI crash-to-home detection). */
    fun currentForegroundPackage(): String = ""
    suspend fun exitApp(mode: ExitAppMode, packageName: String = ""): Boolean = true
    suspend fun exitApp(
        mode: ExitAppMode,
        packageName: String,
        recentsSwipeDirection: RecentsSwipeDirection
    ): Boolean = exitApp(mode, packageName)
    suspend fun exitApp(
        mode: ExitAppMode,
        packageName: String,
        recentsSwipeDirection: RecentsSwipeDirection,
        forceStopBackground: Boolean
    ): Boolean = exitApp(mode, packageName, recentsSwipeDirection)
    suspend fun launchApp(packageName: String, freshStart: Boolean = false): Boolean = true
    /** Returns true when [packageName] is a PRISM Root delegation stub (`app.prism.c.*`) handled via PRISM Cloner. */
    fun isPrismRootPackage(packageName: String): Boolean = PrismProtocol.isPrismStubPackageName(packageName)
    /** Dispatches a direct anti-BAL PRISM Cloner Root account switch (`SWITCH_ACCOUNT` or `SWITCH_NEXT`). */
    suspend fun switchPrismAccount(request: PrismSwitchRequest): Boolean =
        if (request.stubPackage.isNotBlank()) launchApp(request.stubPackage, freshStart = false) else false
    fun setTrackingBoost(enabled: Boolean) {}
    fun captureFrame(): Frame?
    fun samplePixelArgb(x: Int, y: Int): Int?
    suspend fun recognizeText(region: Region?): List<OcrBlock> = emptyList()
    suspend fun recognizeText(region: Region?, enhanced: Boolean): List<OcrBlock> = recognizeText(region)
    suspend fun recognizeText(region: Region?, enhanced: Boolean, numericHint: Boolean): List<OcrBlock> =
        recognizeText(region, enhanced)
    fun loadTemplate(name: String): PreparedTemplate?
    fun loadMacro(id: String): Macro? = null
    fun loadMacroSet(id: String): MacroSet? = null
    fun onActiveMacroSwitched(target: Macro) {}
    fun onActiveAccountChanged(accountIndex: Int, totalEnabled: Int, account: AccountProfile?) {}
    fun onAccountStateUpdated(macroId: String, lastAccountId: String, completedAccountId: String, lastUsedAtMs: Long) {}
    fun consumeManualSkipAccountRequest(): Boolean = false
    fun isVisualDebugEnabled(): Boolean = false
    fun onVisualDebug(event: VisualDebugEvent) {}
    fun onVariablesChanged(variables: Map<String, Double>) {}
    fun onHumanBreakChanged(remainingSec: Int) {}
    fun onWatchdogTriggered(modeLabel: String) {}
    fun onBannedBlocked(imageName: String) {}
    fun onAccountSwitched(accountLabel: String) {}
    fun onHumanBreakStarted(durationSec: Int) {}
    suspend fun sendNotification(
        title: String,
        message: String,
        level: NotifyLevel,
        sendRemote: Boolean,
        includeScreenshot: Boolean,
        triggerPhoneAlarm: Boolean
    ) {}
    fun onMatchFound(match: MatchResult, label: String) {}
    fun onLoopChanged(loop: Int) {}
    fun onActionExecuted() {}
    /** Resolves live per-action Telegram/Discord remote control state (supports hot toggling while running). */
    fun resolveRemoteActionControl(macro: Macro, actionId: String): ActionRemoteControl? =
        loadMacro(macro.id)?.actionRemoteControls?.get(actionId) ?: macro.actionRemoteControls[actionId]
    /** Called when a [RemoteActionMode.ONE_SHOT] action is triggered so live state & storage immediately reset to OFF. */
    fun onOneShotRemoteActionConsumed(macroId: String, actionId: String) {}
    /** Resolves local device-only per-action calibration override for an approved Image or Number action. */
    fun resolveActionCalibration(macro: Macro, actionId: String): ActionCalibrationOverride? = null
    /** Loads a device-local cropped replacement template PNG from `action_cal_images/` (1:1 device resolution). */
    fun loadCalibrationTemplate(fileName: String): PreparedTemplate? = null
    /** Returns true when the external Wjust Vision AI Plugin APK is installed and ready. */
    fun isAiPluginAvailable(): Boolean = false
    /** Tier 2 AI image match verification / refinement over Top-K NCC candidates. */
    suspend fun aiRefineImageMatch(
        frame: Frame,
        template: PreparedTemplate,
        candidates: List<AiMatchCandidate>,
        threshold: Double,
        config: AiPluginConfig
    ): AiMatchVerdict? = null
    /** Tier 2/3 AI screen anomaly, popup, deadlock, network, and crash diagnosis. */
    suspend fun aiDiagnoseScreenError(
        frame: Frame,
        ocrBlocks: List<OcrBlock>,
        foregroundPackage: String,
        expectedPackage: String,
        actionLabel: String,
        unchangedFrames: Int,
        config: AiPluginConfig,
        allowCloud: Boolean
    ): AiScreenDiagnosis? = null
    /** Notifies host UI/Overlay when the AI Plugin emits a non-trivial screen diagnosis. */
    fun onAiDiagnosis(diagnosis: AiScreenDiagnosis) {}
    fun log(level: LogLevel, message: String)
    fun nowMs(): Long = System.currentTimeMillis()
}

private enum class FlowControl {
    NEXT,
    JUMP,
    SWITCH_BRANCH,
    RESTART_MACRO,
    RESTART_ROOT,
    FINISH_TO_ACTIVE_CONTINUE,
    FINISH_TO_ACTIVE_RESTART,
    SWITCH_TO_ACTIVE_MACRO,
    STOP_MACRO
}

private data class PendingJump(
    val mode: JumpMode,
    val targetActionId: String,
    val targetActionLabel: String,
    val stepCount: Int,
    val sourceActionId: String
)

/**
 * Recursive Macrorify-style macro executor supporting:
 * - Multi-point clicks with burst repeat, jitter & Humanizer Engine (Gaussian clicks, Bezier swipes, Human Break)
 * - Long press, swipe, 2-finger pinch Zoom In/Out, wait with random jitter
 * - Exit App & Launch App actions for app lifecycle automation & stuck recovery
 * - Per-action success probability ([Action.chancePercent]) for random events
 * - Automatic screen resolution scaling ([ResolutionScaler]) across all devices
 * - Image (with repeated clicks & banned-image avoidance), OCR Text/Value, Color detection & Live Visual Debugger
 * - Visual Variables & Counters ([VariableAction], [CheckVariableAction], and VARIABLE rules in [BranchRouterAction])
 * - Remote Notifications (Telegram/Discord + Screenshot) & Local Phone Alarm ([NotifyAction])
 * - Named sequence branches ([Macro.branches]), [BranchRouterAction], and [GoToBranchAction] (Switch & Call-Return)
 * - Universal Multi-Account rotation ([Macro.accountSwitch], [SwitchAccountAction], [SelectAccountAction]) via OCR + Auto-Scroll and Clone App switching
 * - Nested loop blocks, [JumpAction] forward/backward jumps, & Chained/Linked Macros ([RunMacroAction]) with cycle protection, Passive Mode & [FinishMacroAction]
 * - Expiration deadline & tamper seal enforcement via [MacroSecurity]
 * - Recorded gesture playback with speed multiplier
 * - Auto-Fix Stuck Macro Watchdog ([Macro.autoRecoverStuckSec], [Macro.stuckActions], [StuckRecoveryMode])
 */
class MacroRunner(
    private val runtime: MacroRuntime,
    private val random: Random = Random.Default
) {
    private val humanizer = HumanizerEngine(random)
    private var lastProgressMs: Long = 0L
    private var rootWatchdogMacro: Macro? = null
    private var inStuckRecovery: Boolean = false
    private var inDelayWatchExecution: Boolean = false
    private var pendingSwitchMacro: Macro? = null
    private var pendingJump: PendingJump? = null
    private var pendingSwitchBranchId: String? = null
    private var branchCallDepth: Int = 0
    /** Live multi-account rotation state for the active root macro. */
    private var currentAccount: AccountProfile? = null
    private var previousAccountPackage: String = ""
    private var accountLoopCounter: Int = 0
    private var accountStartedAtMs: Long = 0L
    private var inAccountSwitchFlow: Boolean = false
    private var lastAccountSelectFailed: Boolean = false
    private val visitedAccountIdsInCycle = LinkedHashSet<String>()
    private val runtimeAccountLastUsed = HashMap<String, Long>()
    /** Visual variables stored per session and per active account. */
    private val sessionVariables = LinkedHashMap<String, Double>()
    private val accountVariables = HashMap<String, LinkedHashMap<String, Double>>()
    /** Scheduled epoch ms for the next Humanizer "Human Break" pause (0 = disabled). */
    private var nextHumanBreakAtMs: Long = 0L
    /** Live counters for notification template expansion (`{loop}`, `{actions}`). */
    private var rootLoopNumber: Int = 0
    private var sessionActionsCounter: Int = 0
    /** Caches discovered winning template scale per (imageName@frameWxH) for instant single-pass re-detection. */
    private val discoveredTemplateScale = HashMap<String, Double>()
    /** Caches discovered macro-wide scale per (macroId@frameWxH) so sibling templates match immediately. */
    private val discoveredMacroScale = HashMap<String, Double>()
    /** Fallback ONE_SHOT tracker when a test runtime does not back [MacroRuntime.loadMacro] with live storage. */
    private val fallbackConsumedOneShots = HashSet<String>()
    /** True while executing a single-action dry-run test from the Overlay Action Tester. */
    private var singleActionDryRun: Boolean = false
    private var lastDryRunBranchNote: String = ""
    /** External Wjust Vision AI Plugin runtime trackers (deadlock dHash, crash package, diagnosis). */
    private var lastActionDHash: Long = 0L
    private var hasActionDHash: Boolean = false
    private var unchangedActionStreak: Int = 0
    private var solidFreezeStreak: Int = 0
    private var lastAiErrorCheckMs: Long = 0L
    private var lastKnownGamePackage: String = ""
    private var lastTestAiDiagnosis: AiScreenDiagnosis? = null
    /** Same-frame caches for global banned checks so repeated checks on identical immutable frames cost ~0ms. */
    private var cachedBannedFrameRef: Frame? = null
    private var cachedBannedGuardKey: String = ""
    private var cachedBannedZonesFull: List<BannedZone> = emptyList()
    private var cachedPresenceFrameRef: Frame? = null
    private var cachedPresenceGuardKey: String = ""
    private var cachedPresenceHit: BannedZone? = null
    /** Prevents spamming out-of-bounds coordinate warnings on every tap in the same run. */
    private var outOfBoundsClickWarned: Boolean = false

    /**
     * Executes or validates a single [action] inside [macro] using the exact same resolution scaling,
     * Humanizer, Vision/OCR, Banned Guard, and PRISM Root logic as a full macro run.
     *
     * When [dryRun] is true, detection/conditional/routing actions evaluate against the live screen
     * and emit Visual Debug telemetry without dispatching clicks/swipes or running child branches.
     */
    suspend fun testSingleAction(
        macro: Macro,
        action: Action,
        dryRun: Boolean = false,
        initialVariables: Map<String, Double> = emptyMap()
    ): ActionTestResult {
        val capture = CapturingMacroRuntime(runtime)
        val tester = MacroRunner(capture, random)
        return tester.runSingleActionTestInternal(macro, action, dryRun, initialVariables, capture)
    }

    private suspend fun runSingleActionTestInternal(
        macro: Macro,
        action: Action,
        dryRun: Boolean,
        initialVariables: Map<String, Double>,
        capture: CapturingMacroRuntime
    ): ActionTestResult {
        val startedAt = runtime.nowMs()
        rootWatchdogMacro = null // Never trigger stuck watchdog during a quick single-action test
        inStuckRecovery = false
        inDelayWatchExecution = false
        inAccountSwitchFlow = false
        lastAccountSelectFailed = false
        pendingJump = null
        pendingSwitchBranchId = null
        pendingSwitchMacro = null
        branchCallDepth = 0
        rootLoopNumber = 1
        sessionActionsCounter = 0
        lastDryRunBranchNote = ""
        lastTestAiDiagnosis = null
        hasActionDHash = false
        unchangedActionStreak = 0
        solidFreezeStreak = 0
        sessionVariables.clear()
        sessionVariables.putAll(initialVariables)
        accountVariables.clear()
        lastProgressMs = startedAt - 1L

        // Pre-select an active account so SelectAccountAction / SwitchAccountAction / per-account vars work cleanly
        val enabledAccounts = macro.accountSwitch.accounts.filter { it.enabled }
        currentAccount = when {
            action is SwitchAccountAction && action.specificAccountId.isNotBlank() ->
                enabledAccounts.firstOrNull { it.id == action.specificAccountId }
            macro.accountSwitch.lastAccountId.isNotBlank() ->
                enabledAccounts.firstOrNull { it.id == macro.accountSwitch.lastAccountId } ?: enabledAccounts.firstOrNull()
            else -> enabledAccounts.firstOrNull()
        }
        if (currentAccount == null && macro.accountSwitch.method == AccountSwitchMethod.PRISM_ROOT) {
            currentAccount = AccountProfile(id = PRISM_VIRTUAL_NEXT_ID, label = "PRISM Next")
        }

        val kindLabel = action.kind.label
        val modeTag = if (dryRun) "Cek Saja" else "Uji Penuh"
        runtime.log(LogLevel.INFO, "🧪 [$modeTag] Menguji aksi '$kindLabel' (${action.summary()})...")

        // Special fast-validation / safe-test handling for pure flow-control & structural actions
        when (action) {
            is RestartAction -> {
                val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
                return ActionTestResult(
                    actionId = action.id,
                    actionKindLabel = kindLabel,
                    dryRun = dryRun,
                    success = true,
                    headline = "Valid — aksi ini akan mengulang macro dari langkah #1.",
                    details = "Macro '${macro.name}' (${macro.actions.size} aksi utama).",
                    elapsedMs = elapsed
                )
            }
            is StopAction -> {
                val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
                return ActionTestResult(
                    actionId = action.id,
                    actionKindLabel = kindLabel,
                    dryRun = dryRun,
                    success = true,
                    headline = "Valid — aksi ini akan menghentikan eksekusi macro.",
                    elapsedMs = elapsed
                )
            }
            is JumpAction -> {
                val ownerList = macro.ownerListForAction(action.id)
                val myIdx = ownerList.indexOfFirst { it.id == action.id || listOf(it).findAction(action.id) != null }
                val (ok, headline) = when (action.mode) {
                    JumpMode.SKIP_AFTER_ACTION, JumpMode.JUMP_TO_ACTION -> {
                        val targetIdx = ownerList.indexOfFirst { it.id == action.targetActionId }
                        if (targetIdx >= 0) {
                            val targetAct = ownerList[targetIdx]
                            val dest = if (action.mode == JumpMode.SKIP_AFTER_ACTION) {
                                "melewati #${targetIdx + 1} (${targetAct.kind.label}) → lanjut #${targetIdx + 2}"
                            } else {
                                "langsung ke #${targetIdx + 1} (${targetAct.kind.label})"
                            }
                            true to "Valid — akan loncat $dest."
                        } else {
                            false to "Target loncat '${action.targetActionLabel.ifBlank { action.targetActionId }}' tidak ditemukan di daftar aksi."
                        }
                    }
                    JumpMode.SKIP_FORWARD_STEPS -> {
                        val destIdx = if (myIdx >= 0) myIdx + 1 + action.stepCount.coerceAtLeast(1) else action.stepCount
                        true to "Valid — akan melewati +${action.stepCount.coerceAtLeast(1)} aksi (menuju #${destIdx + 1})."
                    }
                    JumpMode.JUMP_BACKWARD_STEPS -> {
                        val destIdx = if (myIdx >= 0) (myIdx - action.stepCount.coerceAtLeast(1)).coerceAtLeast(0) else 0
                        true to "Valid — akan kembali -${action.stepCount.coerceAtLeast(1)} aksi (menuju #${destIdx + 1})."
                    }
                }
                val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
                return ActionTestResult(
                    actionId = action.id,
                    actionKindLabel = kindLabel,
                    dryRun = dryRun,
                    success = ok,
                    headline = headline,
                    elapsedMs = elapsed
                )
            }
            is GoToBranchAction -> {
                val targetId = action.targetBranchId.trim()
                val exists = targetId.isBlank() || macro.branches.any { it.id == targetId }
                val branchName = macro.branchDisplayName(targetId)
                val branchActions = macro.actionsForBranch(targetId)
                if (!exists) {
                    val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
                    return ActionTestResult(
                        actionId = action.id,
                        actionKindLabel = kindLabel,
                        dryRun = dryRun,
                        success = false,
                        headline = "Cabang tujuan '${action.targetBranchName.ifBlank { targetId }}' tidak ditemukan.",
                        elapsedMs = elapsed
                    )
                }
                if (dryRun || branchActions.isEmpty()) {
                    val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
                    return ActionTestResult(
                        actionId = action.id,
                        actionKindLabel = kindLabel,
                        dryRun = dryRun,
                        success = true,
                        headline = "Valid — akan ${action.mode.shortLabel} ke '$branchName' (${branchActions.size} aksi).",
                        elapsedMs = elapsed
                    )
                }
                // Full test executes 1 pass of the target branch actions
                executeList(branchActions, macro, startedAt, 60_000L, depth = 1, isBranch = true)
                val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
                return ActionTestResult(
                    actionId = action.id,
                    actionKindLabel = kindLabel,
                    dryRun = false,
                    success = !runtime.isStopped(),
                    headline = if (runtime.isStopped()) "Pengujian dibatalkan." else "Cabang '$branchName' selesai diuji (${capture.executedCount} aksi).",
                    details = capture.recentSummary(),
                    elapsedMs = elapsed,
                    cancelled = runtime.isStopped()
                )
            }
            is FinishMacroAction -> {
                val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
                if (action.mode == FinishMacroMode.SWITCH_TO_SPECIFIC_ACTIVE) {
                    val target = runtime.loadMacro(action.targetMacroId)
                    val ok = target != null && !target.isPassive
                    val headline = if (ok) {
                        "Valid — akan menyelesaikan macro ini dan beralih ke '${target.name}'."
                    } else {
                        "Macro aktif tujuan '${action.targetMacroName.ifBlank { action.targetMacroId }}' tidak ditemukan atau berstatus Pasif."
                    }
                    return ActionTestResult(action.id, kindLabel, dryRun, ok, headline, elapsedMs = elapsed)
                }
                return ActionTestResult(
                    actionId = action.id,
                    actionKindLabel = kindLabel,
                    dryRun = dryRun,
                    success = true,
                    headline = "Valid — ${action.mode.label}.",
                    elapsedMs = elapsed
                )
            }
            is RunMacroAction -> {
                val target = runtime.loadMacro(action.targetMacroId)
                if (target == null) {
                    val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
                    return ActionTestResult(
                        actionId = action.id,
                        actionKindLabel = kindLabel,
                        dryRun = dryRun,
                        success = false,
                        headline = "Macro tujuan '${action.targetMacroName.ifBlank { action.targetMacroId }}' tidak ditemukan.",
                        elapsedMs = elapsed
                    )
                }
                val parentSet = if (target.setId.isNotBlank()) runtime.loadMacroSet(target.setId) else null
                val denial = MacroSecurity.checkLinkedRun(target, startedAt, parentSet)
                if (denial != null) {
                    val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
                    return ActionTestResult(
                        actionId = action.id,
                        actionKindLabel = kindLabel,
                        dryRun = dryRun,
                        success = false,
                        headline = MacroSecurity.denialMessage(target, denial, parentSet),
                        elapsedMs = elapsed
                    )
                }
                if (dryRun) {
                    val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
                    return ActionTestResult(
                        actionId = action.id,
                        actionKindLabel = kindLabel,
                        dryRun = true,
                        success = true,
                        headline = "Valid — siap memanggil '${target.name}' (${target.actions.size} aksi).",
                        elapsedMs = elapsed
                    )
                }
                runInternal(target.copy(loopCount = 1), depth = 1)
                val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
                return ActionTestResult(
                    actionId = action.id,
                    actionKindLabel = kindLabel,
                    dryRun = false,
                    success = !runtime.isStopped(),
                    headline = if (runtime.isStopped()) "Pengujian dibatalkan." else "Sub-macro '${target.name}' selesai 1 siklus (${capture.executedCount} aksi).",
                    details = capture.recentSummary(),
                    elapsedMs = elapsed,
                    cancelled = runtime.isStopped()
                )
            }
            is SelectAccountAction -> {
                val effMethod = action.methodOverride ?: macro.accountSwitch.method
                if (dryRun && (effMethod == AccountSwitchMethod.CLONE_APP || effMethod == AccountSwitchMethod.PRISM_ROOT)) {
                    val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
                    val targetAcc = currentAccount
                    val summary = when (effMethod) {
                        AccountSwitchMethod.PRISM_ROOT -> {
                            val stub = targetAcc?.packageName.orEmpty()
                            val slot = targetAcc?.prismSlotOrder?.takeIf { it in 1..99 }
                                ?: PrismProtocol.parseSlotNumberFromPackage(stub)
                            val game = targetAcc?.prismTargetPackage.orEmpty().ifBlank { action.prismTargetPackage }
                            if (action.prismUseSwitchNext || targetAcc == null || targetAcc.id == PRISM_VIRTUAL_NEXT_ID) {
                                "Valid — siap kirim PRISM SWITCH_NEXT${if (game.isNotBlank()) " ($game)" else ""} via Broadcast Anti-BAL."
                            } else {
                                "Valid — siap pindah PRISM '${targetAcc.label}'${if (slot > 0) " (slot #$slot)" else ""}${if (stub.isNotBlank()) " [$stub]" else ""}."
                            }
                        }
                        else -> {
                            val pkg = targetAcc?.packageName?.trim().orEmpty()
                            if (pkg.isBlank()) {
                                return ActionTestResult(action.id, kindLabel, true, false, "Akun aktif belum memilih aplikasi Clone / PRISM.", elapsedMs = elapsed)
                            }
                            val isPrism = runtime.isPrismRootPackage(pkg)
                            if (isPrism) {
                                "Valid — paket '$pkg' terdeteksi sebagai PRISM Root (akan pakai Anti-BAL Broadcast tanpa Force-Stop stub)."
                            } else {
                                "Valid — siap membuka Clone App '${targetAcc?.appLabel?.ifBlank { pkg }}' ($pkg)."
                            }
                        }
                    }
                    return ActionTestResult(action.id, kindLabel, true, true, summary, elapsedMs = elapsed)
                }
            }
            is SwitchAccountAction -> {
                if (dryRun) {
                    val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
                    val total = enabledAccounts.size
                    val headline = when {
                        total > 0 -> "Valid — siap rotasi ke akun berikutnya ($total akun aktif, metode ${macro.accountSwitch.method.shortLabel})."
                        macro.accountSwitch.method == AccountSwitchMethod.PRISM_ROOT ->
                            "Valid — siap memicu PRISM SWITCH_NEXT otomatis."
                        else ->
                            return ActionTestResult(action.id, kindLabel, true, false, "Belum ada profil akun aktif di Tab Akun.", elapsedMs = elapsed)
                    }
                    return ActionTestResult(action.id, kindLabel, true, true, headline, elapsedMs = elapsed)
                }
            }
            else -> Unit
        }

        // Prepare action for single-action execution (cap long timeouts during dry-run & 1 iteration for Loop dry-run)
        val effectiveAction: Action = when {
            dryRun && action is ImageAction -> action.copy(timeoutMs = action.timeoutMs.coerceAtMost(2500L), clickCount = 1)
            dryRun && action is TrackObjectAction -> action.copy(
                timeoutMs = action.timeoutMs.coerceAtMost(2500L),
                maxTrackDurationMs = 0L,
                interactionMode = if (action.interactionMode == TrackInteractionMode.TAP_CONTINUOUS) {
                    TrackInteractionMode.TAP_ONCE
                } else {
                    action.interactionMode
                }
            )
            dryRun && action is TextAction -> action.copy(timeoutMs = action.timeoutMs.coerceAtMost(2500L))
            dryRun && action is ColorAction -> action.copy(timeoutMs = action.timeoutMs.coerceAtMost(2500L))
            dryRun && action is BranchRouterAction -> action.copy(timeoutMs = action.timeoutMs.coerceAtMost(2500L))
            dryRun && action is LoopAction -> action.copy(count = 1)
            else -> action
        }

        val varBefore: Pair<String, Double>? = if (action is VariableAction && action.variableName.isNotBlank()) {
            val k = normalizeVarName(action.variableName)
            k to readVariable(k, action.scope)
        } else null

        singleActionDryRun = dryRun
        try {
            executeAction(effectiveAction, macro, startedAt, maxDurationMs = 60_000L, depth = 0)
        } finally {
            singleActionDryRun = false
        }

        val elapsed = (runtime.nowMs() - startedAt).coerceAtLeast(0L)
        if (runtime.isStopped()) {
            return ActionTestResult(
                actionId = action.id,
                actionKindLabel = kindLabel,
                dryRun = dryRun,
                success = false,
                headline = "Pengujian dibatalkan.",
                details = capture.recentSummary(),
                elapsedMs = elapsed,
                cancelled = true
            )
        }

        val progressMade = lastProgressMs >= startedAt
        val success = when (action) {
            is ClickAction, is LongPressAction, is SwipeAction, is ZoomAction, is RecordAction ->
                dryRun || capture.executedCount > 0 || progressMade
            is LaunchAppAction, is ExitAppAction ->
                capture.executedCount > 0 || progressMade
            is ImageAction, is TrackObjectAction, is TextAction, is ColorAction, is BranchRouterAction, is CheckVariableAction ->
                progressMade
            is SelectAccountAction, is SwitchAccountAction ->
                !lastAccountSelectFailed && (progressMade || capture.executedCount > 0)
            is VariableAction ->
                progressMade || !capture.hasWarnOrError()
            is WaitAction, is LoopAction, is NotifyAction ->
                !capture.hasError()
            else -> !capture.hasError()
        }

        val headline = when {
            varBefore != null && action is VariableAction -> {
                val afterVal = readVariable(varBefore.first, action.scope)
                if (success) {
                    "Variabel '${varBefore.first}': ${formatPlainNumber(varBefore.second)} → ${formatPlainNumber(afterVal)}"
                } else {
                    capture.lastImportantMessage().ifBlank { "Gagal memperbarui variabel '${varBefore.first}'." }
                }
            }
            action is ImageAction || action is TrackObjectAction || action is TextAction || action is ColorAction || action is BranchRouterAction || action is CheckVariableAction -> {
                val base = if (success) {
                    capture.lastImportantMessage().ifBlank { "Kondisi cocok / target ditemukan." }
                } else {
                    capture.lastImportantMessage().ifBlank { "Target tidak ditemukan pada layar saat ini." }
                }
                if (dryRun && lastDryRunBranchNote.isNotBlank()) "$base ($lastDryRunBranchNote)" else base
            }
            success -> capture.lastImportantMessage().ifBlank { "Aksi '$kindLabel' berhasil dijalankan." }
            else -> capture.lastImportantMessage().ifBlank { "Aksi '$kindLabel' gagal dijalankan." }
        }

        val aiDiag = lastTestAiDiagnosis
        val finalHeadline = if (!success && aiDiag != null && aiDiag.hasIssue) {
            "$headline • 🤖 AI: ${aiDiag.headline}"
        } else {
            headline
        }
        val baseDetails = capture.recentSummary()
        val finalDetails = if (aiDiag != null && aiDiag.hasIssue && aiDiag.details.isNotBlank()) {
            listOf(baseDetails, "🤖 ${aiDiag.errorType.label}: ${aiDiag.details}").filter { it.isNotBlank() }.joinToString("\n")
        } else {
            baseDetails
        }

        return ActionTestResult(
            actionId = action.id,
            actionKindLabel = kindLabel,
            dryRun = dryRun,
            success = success,
            headline = finalHeadline,
            details = finalDetails,
            elapsedMs = elapsed
        )
    }

    suspend fun run(macro: Macro) {
        val now = runtime.nowMs()
        val parentSet = if (macro.setId.isNotBlank()) runtime.loadMacroSet(macro.setId) else null
        MacroSecurity.checkDirectRun(macro, now, parentSet)?.let { denial ->
            runtime.log(LogLevel.ERROR, MacroSecurity.denialMessage(macro, denial, parentSet))
            return
        }
        var currentMacro = macro
        pendingSwitchMacro = null
        pendingJump = null
        pendingSwitchBranchId = null
        branchCallDepth = 0
        while (!runtime.isStopped()) {
            rootWatchdogMacro = currentMacro
            inStuckRecovery = false
            inDelayWatchExecution = false
            inAccountSwitchFlow = false
            lastAccountSelectFailed = false
            currentAccount = null
            previousAccountPackage = ""
            accountLoopCounter = 0
            accountStartedAtMs = runtime.nowMs()
            rootLoopNumber = 0
            sessionActionsCounter = 0
            visitedAccountIdsInCycle.clear()
            runtimeAccountLastUsed.clear()
            sessionVariables.clear()
            accountVariables.clear()
            fallbackConsumedOneShots.clear()
            runtime.onVariablesChanged(emptyMap())
            runtime.onHumanBreakChanged(0)
            val breakInterval = humanizer.nextBreakIntervalMs(currentMacro.humanizer)
            nextHumanBreakAtMs = if (breakInterval > 0L) runtime.nowMs() + breakInterval else 0L
            pendingJump = null
            pendingSwitchBranchId = null
            branchCallDepth = 0
            outOfBoundsClickWarned = false
            lastProgressMs = runtime.nowMs()
            val flow = runInternal(currentMacro, depth = 0)
            if (flow == FlowControl.SWITCH_TO_ACTIVE_MACRO) {
                val nextTarget = pendingSwitchMacro
                pendingSwitchMacro = null
                if (nextTarget != null && !runtime.isStopped()) {
                    runtime.onActiveMacroSwitched(nextTarget)
                    currentMacro = nextTarget
                    continue
                }
            }
            break
        }
        runtime.onHumanBreakChanged(0)
        runtime.onVariablesChanged(emptyMap())
        runtime.onActiveAccountChanged(0, 0, null)
    }

    private fun scaledTransform(macro: Macro, targetW: Int, targetH: Int): ResolutionScaler.ScreenTransform {
        val liveW = runtime.screenWidth.coerceAtLeast(1)
        val liveH = runtime.screenHeight.coerceAtLeast(1)
        val cal = runtime.screenCalibration().scaledToFrame(liveW, liveH, targetW, targetH)
        return ResolutionScaler.forMacro(macro, targetW, targetH, cal)
    }

    /**
     * Maps a point detected on a capture [Frame] ([frameW]×[frameH]) into live display pixels
     * ([liveW]×[liveH]) so taps stay accurate on cloud phones/devices where capture buffers lag
     * behind display resolution or orientation changes.
     */
    private fun mapFramePointToLive(
        fx: Int,
        fy: Int,
        frameW: Int,
        frameH: Int,
        liveW: Int,
        liveH: Int
    ): Pair<Int, Int> {
        val lw = liveW.coerceAtLeast(1)
        val lh = liveH.coerceAtLeast(1)
        if (frameW <= 0 || frameH <= 0 || (frameW == lw && frameH == lh)) {
            return fx.coerceIn(0, lw - 1) to fy.coerceIn(0, lh - 1)
        }
        val lx = (((fx + 0.5) * lw.toDouble()) / frameW.toDouble()).toInt().coerceIn(0, lw - 1)
        val ly = (((fy + 0.5) * lh.toDouble()) / frameH.toDouble()).toInt().coerceIn(0, lh - 1)
        return lx to ly
    }

    private fun mapFrameMatchToLive(
        match: MatchResult,
        frameW: Int,
        frameH: Int,
        liveW: Int,
        liveH: Int
    ): MatchResult {
        val lw = liveW.coerceAtLeast(1)
        val lh = liveH.coerceAtLeast(1)
        if (frameW <= 0 || frameH <= 0 || (frameW == lw && frameH == lh)) return match
        val sx = lw.toDouble() / frameW.toDouble()
        val sy = lh.toDouble() / frameH.toDouble()
        val nx = (match.x * sx).roundToInt().coerceIn(0, lw - 1)
        val ny = (match.y * sy).roundToInt().coerceIn(0, lh - 1)
        val nw = (match.width * sx).roundToInt().coerceIn(1, (lw - nx).coerceAtLeast(1))
        val nh = (match.height * sy).roundToInt().coerceIn(1, (lh - ny).coerceAtLeast(1))
        return MatchResult(x = nx, y = ny, width = nw, height = nh, score = match.score)
    }

    private suspend fun runInternal(macro: Macro, depth: Int): FlowControl {
        if (depth >= MAX_CHAIN_DEPTH) {
            runtime.log(LogLevel.WARN, "Batas kedalaman macro terhubung ($MAX_CHAIN_DEPTH) tercapai — dihentikan untuk mencegah loop tak hingga.")
            return FlowControl.NEXT
        }
        val liveW = runtime.screenWidth.coerceAtLeast(1)
        val liveH = runtime.screenHeight.coerceAtLeast(1)
        val initialTransform = scaledTransform(macro, liveW, liveH)
        if (initialTransform.isScaling) {
            runtime.log(LogLevel.INFO, "Auto-Scale '${macro.name}': ${initialTransform.describe()}")
        } else if (depth == 0 && ResolutionScaler.hasCoordinateActions(macro)) {
            if (macro.sourceWidth <= 0 || macro.sourceHeight <= 0) {
                runtime.log(
                    LogLevel.WARN,
                    "⚠ '${macro.name}' belum memiliki Resolusi Asal (layar ${liveW}×${liveH}). Jika posisi klik bergeser antar HP/Redfinger, atur Resolusi Asal di Auto-Scale atau gunakan 🎯 Kalibrasi Perangkat."
                )
            } else if (!macro.autoScaleResolution) {
                val matchesOrientation = (macro.sourceWidth == liveW && macro.sourceHeight == liveH) ||
                    (macro.sourceWidth == liveH && macro.sourceHeight == liveW)
                if (!matchesOrientation) {
                    runtime.log(
                        LogLevel.WARN,
                        "⚠ Auto-Scale OFF pada '${macro.name}' (asal ${macro.sourceWidth}×${macro.sourceHeight} ≠ layar ${liveW}×${liveH}) — titik klik dapat bergeser! Aktifkan Auto-Scale atau Kalibrasi Perangkat."
                    )
                }
            }
        }
        val startedAt = runtime.nowMs()
        val maxDurationMs = if (macro.maxDurationMin > 0) macro.maxDurationMin * 60_000L else Long.MAX_VALUE
        val maxLoops = if (macro.loopCount <= 0) Int.MAX_VALUE else macro.loopCount

        if (depth == 0 && macro.accountSwitch.enabled) {
            val enabledAccounts = macro.accountSwitch.accounts.filter { it.enabled }
            if (enabledAccounts.isEmpty()) {
                if (macro.accountSwitch.method == AccountSwitchMethod.PRISM_ROOT) {
                    accountLoopCounter = 0
                    accountStartedAtMs = startedAt
                    visitedAccountIdsInCycle.clear()
                    runtime.log(
                        LogLevel.INFO,
                        "🔀 PRISM Root Cloner (Switch Next) aktif — urutan rotasi akun mengikuti daftar di PRISM Cloner."
                    )
                    if (macro.accountSwitch.switchOnStart) {
                        val virtualTarget = AccountProfile(id = PRISM_VIRTUAL_NEXT_ID, label = "PRISM Next")
                        val startSwitchFlow = executeAccountSwitchSequence(macro, virtualTarget, startedAt, maxDurationMs, depth)
                        if (startSwitchFlow == FlowControl.STOP_MACRO) return FlowControl.STOP_MACRO
                    }
                } else {
                    runtime.log(LogLevel.WARN, "👥 Multi-Akun aktif tetapi belum ada profil akun yang aktif. Lanjut tanpa rotasi akun.")
                }
            } else {
                val initial = pickInitialAccount(macro, enabledAccounts, startedAt)
                currentAccount = initial
                accountLoopCounter = 0
                accountStartedAtMs = startedAt
                visitedAccountIdsInCycle.clear()
                if (initial != null) {
                    visitedAccountIdsInCycle += initial.id
                    if (!macro.accountSwitch.switchOnStart && initial.packageName.isNotBlank()) {
                        previousAccountPackage = initial.packageName
                    }
                    notifyActiveAccount(macro, initial)
                    runtime.log(
                        LogLevel.INFO,
                        "👤 Akun aktif awal: '${initial.label}' (${enabledAccounts.indexOfFirst { it.id == initial.id } + 1}/${enabledAccounts.size})."
                    )
                    if (macro.accountSwitch.switchOnStart) {
                        val startSwitchFlow = executeAccountSwitchSequence(macro, initial, startedAt, maxDurationMs, depth)
                        if (startSwitchFlow == FlowControl.STOP_MACRO) return FlowControl.STOP_MACRO
                        if (previousAccountPackage.isBlank() && initial.packageName.isNotBlank()) {
                            previousAccountPackage = initial.packageName
                        }
                    }
                }
            }
        }

        var iteration = 0
        while (!runtime.isStopped() && iteration < maxLoops) {
            val now = runtime.nowMs()
            if (depth == 0) {
                val pSet = if (macro.setId.isNotBlank()) runtime.loadMacroSet(macro.setId) else null
                if (MacroSecurity.isExpired(macro, now) || (pSet != null && MacroSecurity.isSetExpired(pSet, now))) {
                    runtime.log(LogLevel.ERROR, MacroSecurity.denialMessage(macro, com.example.data.RunDenialReason.EXPIRED, pSet))
                    return FlowControl.STOP_MACRO
                }
            } else {
                val liveSub = runtime.loadMacro(macro.id) ?: macro
                val pSet = if (liveSub.setId.isNotBlank()) runtime.loadMacroSet(liveSub.setId) else null
                MacroSecurity.checkLinkedRun(liveSub, now, pSet)?.let { denial ->
                    val level = if (denial == com.example.data.RunDenialReason.PASSIVE_OFF) LogLevel.INFO else LogLevel.WARN
                    runtime.log(level, MacroSecurity.denialMessage(liveSub, denial, pSet))
                    markProgress()
                    return FlowControl.NEXT
                }
            }
            if (now - startedAt >= maxDurationMs) {
                runtime.log(LogLevel.INFO, "Batas waktu ${macro.maxDurationMin} menit tercapai.")
                break
            }
            iteration++
            if (depth == 0) {
                rootLoopNumber = iteration
                runtime.onLoopChanged(iteration)
            }
            runtime.log(LogLevel.INFO, if (depth == 0) "Loop #$iteration dimulai." else "Sub-macro '${macro.name}' loop #$iteration.")

            pendingJump = null
            pendingSwitchBranchId = null
            var activeBranchId = ""
            var branchSwitchCount = 0
            var flow: FlowControl
            while (true) {
                val branchActions = macro.actionsForBranch(activeBranchId)
                flow = executeList(branchActions, macro, startedAt, maxDurationMs, depth, isRootList = true)
                pendingJump = null
                if (flow == FlowControl.SWITCH_BRANCH) {
                    val nextBranchId = pendingSwitchBranchId.orEmpty()
                    pendingSwitchBranchId = null
                    branchSwitchCount++
                    if (branchSwitchCount > MAX_BRANCH_SWITCHES_PER_LOOP) {
                        runtime.log(LogLevel.WARN, "Batas perpindahan jalur cabang ($MAX_BRANCH_SWITCHES_PER_LOOP×) tercapai dalam 1 siklus — dilanjutkan ke siklus berikutnya.")
                        flow = FlowControl.NEXT
                        break
                    }
                    if (nextBranchId.isNotBlank() && macro.branches.none { it.id == nextBranchId }) {
                        runtime.log(LogLevel.WARN, "Jalur cabang tujuan tidak ditemukan — kembali ke Jalur Utama.")
                        activeBranchId = ""
                    } else {
                        activeBranchId = nextBranchId
                    }
                    runtime.log(LogLevel.INFO, "🔀 Beralih arah ke '${macro.branchDisplayName(activeBranchId)}'.")
                    markProgress()
                    continue
                }
                break
            }
            when (flow) {
                FlowControl.STOP_MACRO -> return FlowControl.STOP_MACRO
                FlowControl.SWITCH_TO_ACTIVE_MACRO -> return FlowControl.SWITCH_TO_ACTIVE_MACRO
                FlowControl.FINISH_TO_ACTIVE_CONTINUE -> {
                    if (depth > 0) return FlowControl.FINISH_TO_ACTIVE_CONTINUE
                    runtime.log(LogLevel.INFO, "Siklus '${macro.name}' diselesaikan — lanjut ke siklus berikutnya.")
                    val d = if (macro.loopDelayMs > 0) macro.loopDelayMs else if (maxLoops == Int.MAX_VALUE && runtime.nowMs() == now) 50L else 0L
                    if (d > 0L && !runtime.isStopped()) runtime.sleep(d)
                    continue
                }
                FlowControl.FINISH_TO_ACTIVE_RESTART -> {
                    if (depth > 0) return FlowControl.FINISH_TO_ACTIVE_RESTART
                    runtime.log(LogLevel.INFO, "Macro aktif '${macro.name}' diulang dari aksi pertama tanpa berhenti.")
                    if (maxLoops != Int.MAX_VALUE && iteration >= maxLoops) {
                        iteration = (maxLoops - 1).coerceAtLeast(0)
                    }
                    val d = if (macro.loopDelayMs > 0) macro.loopDelayMs else if (runtime.nowMs() == now) 50L else 0L
                    if (d > 0L && !runtime.isStopped()) runtime.sleep(d)
                    continue
                }
                FlowControl.RESTART_ROOT -> {
                    if (depth > 0) return FlowControl.RESTART_ROOT
                    runtime.log(LogLevel.INFO, "Mengulang '${macro.name}' dari awal...")
                    if (macro.loopDelayMs > 0 && !runtime.isStopped()) runtime.sleep(macro.loopDelayMs)
                    continue
                }
                FlowControl.RESTART_MACRO -> {
                    runtime.log(LogLevel.INFO, "Mengulang '${macro.name}' dari awal...")
                    if (macro.loopDelayMs > 0 && !runtime.isStopped()) runtime.sleep(macro.loopDelayMs)
                    continue
                }
                FlowControl.NEXT, FlowControl.JUMP, FlowControl.SWITCH_BRANCH -> {
                    if (depth == 0 && !runtime.isStopped() && macro.accountSwitch.enabled && !inAccountSwitchFlow) {
                        val accCfg = macro.accountSwitch
                        val hasMultipleAccounts = accCfg.accounts.count { it.enabled } > 0 ||
                            accCfg.method == AccountSwitchMethod.PRISM_ROOT
                        val loopTrigger = accCfg.triggerMode == AccountTriggerMode.AFTER_LOOPS ||
                            accCfg.triggerMode == AccountTriggerMode.LOOPS_OR_MINUTES
                        val minuteTrigger = accCfg.triggerMode == AccountTriggerMode.AFTER_MINUTES ||
                            accCfg.triggerMode == AccountTriggerMode.LOOPS_OR_MINUTES
                        accountLoopCounter++
                        val loopsReached = loopTrigger && accountLoopCounter >= accCfg.loopsPerAccount.coerceAtLeast(1)
                        val minutesReached = minuteTrigger && accCfg.minutesPerAccount > 0 &&
                            (runtime.nowMs() - accountStartedAtMs) >= accCfg.minutesPerAccount * 60_000L
                        val canContinueMoreLoops = iteration < maxLoops
                        if (hasMultipleAccounts && (loopsReached || minutesReached) && (canContinueMoreLoops || accCfg.rotationMode == AccountRotationMode.ONCE_ALL_ACCOUNTS)) {
                            val reason = if (loopsReached) "$accountLoopCounter loop selesai" else "${accCfg.minutesPerAccount} menit tercapai"
                            runtime.log(LogLevel.INFO, "👥 Rotasi akun otomatis ($reason) untuk '${currentAccount?.label.orEmpty()}'...")
                            val swFlow = performAccountSwitch(
                                macro = macro,
                                specificAccountId = "",
                                restartAfterSwitch = false,
                                startedAt = startedAt,
                                maxDurationMs = maxDurationMs,
                                depth = depth
                            )
                            if (swFlow == FlowControl.STOP_MACRO) return FlowControl.STOP_MACRO
                        }
                    }
                    if (!runtime.isStopped() && iteration < maxLoops) {
                        val effectiveDelay = if (macro.loopDelayMs > 0) {
                            macro.loopDelayMs
                        } else if (maxLoops == Int.MAX_VALUE && runtime.nowMs() == now) {
                            // Prevent tight 0ms spin / log flood if every action in an infinite loop was skipped (e.g. Passive OFF)
                            50L
                        } else {
                            0L
                        }
                        if (effectiveDelay > 0L) {
                            val waitFlow = sleepWatchingStuck(effectiveDelay, macro, startedAt, maxDurationMs, depth)
                            if (waitFlow != FlowControl.NEXT) {
                                when (waitFlow) {
                                    FlowControl.STOP_MACRO -> return FlowControl.STOP_MACRO
                                    FlowControl.SWITCH_TO_ACTIVE_MACRO -> return FlowControl.SWITCH_TO_ACTIVE_MACRO
                                    FlowControl.FINISH_TO_ACTIVE_CONTINUE,
                                    FlowControl.FINISH_TO_ACTIVE_RESTART,
                                    FlowControl.RESTART_ROOT -> if (depth > 0) return waitFlow
                                    else -> Unit
                                }
                                continue
                            }
                        }
                    }
                }
            }
        }
        return FlowControl.NEXT
    }

    private fun markProgress() {
        lastProgressMs = runtime.nowMs()
    }

    /** Sleeps in cooperative <= 500ms slices so the stuck-macro watchdog triggers promptly even during long waits. */
    private suspend fun sleepWatchingStuck(
        totalMs: Long,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        var remaining = totalMs
        while (remaining > 0L && !runtime.isStopped()) {
            runtime.waitIfPaused()
            if (runtime.nowMs() - startedAt >= maxDurationMs) return FlowControl.STOP_MACRO
            checkStuckRecovery(macro, startedAt, maxDurationMs, depth)?.let { return it }
            val step = minOf(remaining, 500L)
            runtime.sleep(step)
            remaining -= step
        }
        return if (runtime.isStopped()) FlowControl.STOP_MACRO else FlowControl.NEXT
    }

    /**
     * Waits for [totalMs] while actively monitoring [Macro.delayWatchers] configured on [ownerAction]
     * (works for both [WaitAction.durationMs] and any action's post-execution [Action.delayAfterMs]).
     * Falls back with zero overhead to [sleepWatchingStuck] when no active watch rules exist.
     */
    private suspend fun sleepWatchingDelay(
        ownerAction: Action,
        totalMs: Long,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        val watchCfg = macro.delayWatchers[ownerAction.id]
        val activeRules = watchCfg?.activeRules().orEmpty()
        if (watchCfg == null || activeRules.isEmpty() || inDelayWatchExecution || singleActionDryRun) {
            return sleepWatchingStuck(totalMs, macro, startedAt, maxDurationMs, depth)
        }

        val loadedTemplates = HashMap<String, PreparedTemplate>()
        for (rule in activeRules) {
            if (rule.conditionType == DelayWatchConditionType.IMAGE && rule.imageName.isNotBlank()) {
                if (rule.imageName !in loadedTemplates) {
                    runtime.loadTemplate(rule.imageName)?.let { loadedTemplates[rule.imageName] = it }
                }
            }
        }

        val pollIntervalMs = watchCfg.checkIntervalMs.coerceIn(150L, 5000L)
        var remainingMs = totalMs.coerceAtLeast(0L)
        val triggerCounts = IntArray(activeRules.size)
        val lastTriggerAtMs = LongArray(activeRules.size) { Long.MIN_VALUE }

        runtime.log(
            LogLevel.INFO,
            "⏱️ Pantau Jeda ${DelayWatchSupport.formatDurationShort(remainingMs)} (${activeRules.size} kondisi aktif, interval ${pollIntervalMs}ms)..."
        )

        while (remainingMs > 0L && !runtime.isStopped()) {
            runtime.waitIfPaused()
            if (runtime.isStopped()) return FlowControl.STOP_MACRO
            val tickStartMs = runtime.nowMs()
            if (tickStartMs - startedAt >= maxDurationMs) return FlowControl.STOP_MACRO
            checkStuckRecovery(macro, startedAt, maxDurationMs, depth)?.let { return it }

            val eligibleIndices = ArrayList<Int>(activeRules.size)
            for (i in activeRules.indices) {
                val r = activeRules[i]
                val withinLimit = r.maxTriggers <= 0 || triggerCounts[i] < r.maxTriggers
                val coolOk = lastTriggerAtMs[i] == Long.MIN_VALUE ||
                    r.cooldownMs <= 0L ||
                    (tickStartMs - lastTriggerAtMs[i]) >= r.cooldownMs
                if (withinLimit && coolOk) {
                    eligibleIndices += i
                }
            }

            if (eligibleIndices.isEmpty()) {
                val step = minOf(remainingMs, pollIntervalMs.coerceAtMost(500L))
                runtime.sleep(step)
                remainingMs = (remainingMs - step).coerceAtLeast(0L)
                continue
            }

            val needFrame = eligibleIndices.any { activeRules[it].conditionType == DelayWatchConditionType.IMAGE }
            val frame = if (needFrame) runtime.captureFrame() else null
            val liveW = runtime.screenWidth.coerceAtLeast(4)
            val liveH = runtime.screenHeight.coerceAtLeast(4)
            val liveTransform = scaledTransform(macro, liveW, liveH)
            val frameTransform = if (frame != null) {
                scaledTransform(macro, frame.width, frame.height)
            } else {
                liveTransform
            }
            val globalGuard = activeBannedGuardMacro(macro)
            val globalBlockAll = globalGuard != null &&
                globalGuard.bannedMode == BannedImageMode.BLOCK_IF_PRESENT &&
                frame != null &&
                detectFirstGlobalBannedPresence(globalGuard, frame) != null
            var lazyFullBannedZones: List<BannedZone>? = null
            fun getFullBannedZones(f: Frame): List<BannedZone> {
                lazyFullBannedZones?.let { return it }
                val z = if (globalGuard != null) detectGlobalBannedZones(globalGuard, f) else emptyList()
                lazyFullBannedZones = z
                return z
            }

            var matchedIdx = -1
            var matchedPoint: Pair<Int, Int>? = null
            var matchedLiveHit: MatchResult? = null
            var matchedDesc = ""
            var verifiedSafeForClick = false

            for (i in eligibleIndices) {
                if (runtime.isStopped()) return FlowControl.STOP_MACRO
                val rule = activeRules[i]
                val rLabel = rule.displayLabel(i + 1)
                when (rule.conditionType) {
                    DelayWatchConditionType.IMAGE -> {
                        val tpl = loadedTemplates[rule.imageName] ?: continue
                        val f = frame ?: continue
                        if (globalBlockAll && rule.clickOnFound) continue
                        val ruleMatchMode = rule.matchMode.toVisionMode()
                        val scaledRegion = rule.region?.let { frameTransform.scaleRegion(it) }
                        val avoidBanned = globalGuard != null && globalGuard.bannedMode == BannedImageMode.AVOID_MATCH_AREA
                        var hit: MatchResult? = null
                        for ((sx, sy) in frameTransform.templateScaleCandidates()) {
                            val cand = tpl.scaled(sx, sy)
                            if (cand.width > f.width || cand.height > f.height) continue
                            val firstHit = if (scaledRegion != null &&
                                scaledRegion.width >= cand.width &&
                                scaledRegion.height >= cand.height
                            ) {
                                TemplateMatcher.findWithStats(
                                    f, cand, rule.threshold.toDouble(),
                                    scaledRegion.left, scaledRegion.top, scaledRegion.right, scaledRegion.bottom,
                                    matchMode = ruleMatchMode
                                ).match
                            } else {
                                TemplateMatcher.findWithStats(
                                    f, cand, rule.threshold.toDouble(),
                                    matchMode = ruleMatchMode
                                ).match
                            }
                            if (firstHit != null) {
                                if (!avoidBanned) {
                                    hit = firstHit
                                    break
                                }
                                val localBan = detectGlobalBannedHitNearArea(
                                    globalGuard, f,
                                    firstHit.x, firstHit.y,
                                    firstHit.x + firstHit.width, firstHit.y + firstHit.height
                                )
                                if (localBan == null) {
                                    hit = firstHit
                                    verifiedSafeForClick = true
                                    break
                                }
                                val zones = getFullBannedZones(f)
                                val allHits = if (scaledRegion != null &&
                                    scaledRegion.width >= cand.width &&
                                    scaledRegion.height >= cand.height
                                ) {
                                    TemplateMatcher.findAll(
                                        f, cand, rule.threshold.toDouble(), maxResults = 24,
                                        regionLeft = scaledRegion.left, regionTop = scaledRegion.top,
                                        regionRight = scaledRegion.right, regionBottom = scaledRegion.bottom,
                                        matchMode = ruleMatchMode
                                    )
                                } else {
                                    TemplateMatcher.findAll(
                                        f, cand, rule.threshold.toDouble(), maxResults = 24,
                                        matchMode = ruleMatchMode
                                    )
                                }
                                val safeHit = allHits.firstOrNull { m ->
                                    findMatchOrClickBannedZone(m, m.centerX, m.centerY, zones) == null &&
                                        isMatchOrClickBannedByGlobalColors(globalGuard, f, m, m.centerX, m.centerY) == null
                                }
                                if (safeHit != null) {
                                    hit = safeHit
                                    verifiedSafeForClick = true
                                    break
                                }
                            }
                        }
                        if (hit == null && macro.autoScaleResolution) {
                            val rL = scaledRegion?.left ?: 0
                            val rT = scaledRegion?.top ?: 0
                            val rR = scaledRegion?.right ?: f.width
                            val rB = scaledRegion?.bottom ?: f.height
                            val ms = TemplateMatcher.findMultiScale(
                                f, tpl, rule.threshold.toDouble(), rL, rT, rR, rB,
                                matchMode = ruleMatchMode
                            )
                            val msHit = ms.match
                            if (msHit != null) {
                                if (!avoidBanned) {
                                    hit = msHit
                                } else if (detectGlobalBannedHitNearArea(
                                        globalGuard, f, msHit.x, msHit.y, msHit.x + msHit.width, msHit.y + msHit.height
                                    ) == null
                                ) {
                                    hit = msHit
                                    verifiedSafeForClick = true
                                } else {
                                    val zones = getFullBannedZones(f)
                                    val scaledCand = tpl.scaled(ms.bestScale, ms.bestScale)
                                    if (scaledCand.width <= (rR - rL) && scaledCand.height <= (rB - rT)) {
                                        val safe = TemplateMatcher.findAll(
                                            f, scaledCand, rule.threshold.toDouble(), maxResults = 24,
                                            regionLeft = rL, regionTop = rT, regionRight = rR, regionBottom = rB,
                                            matchMode = ruleMatchMode
                                        ).firstOrNull { m ->
                                            findMatchOrClickBannedZone(m, m.centerX, m.centerY, zones) == null &&
                                                isMatchOrClickBannedByGlobalColors(globalGuard, f, m, m.centerX, m.centerY) == null
                                        }
                                        if (safe != null) {
                                            hit = safe
                                            verifiedSafeForClick = true
                                        }
                                    }
                                }
                            }
                        }
                        if (hit != null) {
                            matchedIdx = i
                            matchedLiveHit = mapFrameMatchToLive(hit, f.width, f.height, liveW, liveH)
                            matchedPoint = mapFramePointToLive(hit.centerX, hit.centerY, f.width, f.height, liveW, liveH)
                            matchedDesc = "$rLabel (gambar '${rule.imageName.substringAfterLast('/')}' ${(hit.score * 100).toInt()}%)"
                            break
                        }
                    }

                    DelayWatchConditionType.VARIABLE -> {
                        val key = normalizeVarName(rule.variableName)
                        if (key.isBlank()) continue
                        if (rule.readOcrBeforeCheck) {
                            val scaledRegion = rule.region?.let { liveTransform.scaleRegion(it) }
                            var parsedNum: Double? = null
                            var ocrBlocks = runtime.recognizeText(scaledRegion, enhanced = false, numericHint = true)
                                .filter { TextConditionEvaluator.isReliableNumericBlock(it) }
                            val fastNums = TextConditionEvaluator.mergeSameLineBlocks(ocrBlocks)
                                .flatMap { TextConditionEvaluator.extractNumbers(it.text) }
                                .ifEmpty { ocrBlocks.flatMap { TextConditionEvaluator.extractNumbers(it.text) } }
                            if (fastNums.isNotEmpty()) {
                                parsedNum = fastNums.first()
                            } else {
                                val enhBlocks = runtime.recognizeText(scaledRegion, enhanced = true, numericHint = true)
                                    .filter { TextConditionEvaluator.isReliableNumericBlock(it) }
                                if (enhBlocks.isNotEmpty()) ocrBlocks = enhBlocks
                                val enhNums = TextConditionEvaluator.mergeSameLineBlocks(enhBlocks)
                                    .flatMap { TextConditionEvaluator.extractNumbers(it.text) }
                                    .ifEmpty { enhBlocks.flatMap { TextConditionEvaluator.extractNumbers(it.text) } }
                                if (enhNums.isNotEmpty()) {
                                    parsedNum = enhNums.first()
                                }
                            }
                            if (runtime.isVisualDebugEnabled()) {
                                runtime.onVisualDebug(
                                    VisualDebugEvent.OcrCheck(
                                        label = "Jeda:$key",
                                        matched = parsedNum != null,
                                        readPreview = parsedNum?.let { formatPlainNumber(it) } ?: "(kosong)",
                                        region = scaledRegion,
                                        blocks = ocrBlocks
                                    )
                                )
                            }
                            if (parsedNum == null) continue
                            writeVariable(key, rule.variableScope, parsedNum)
                        }
                        val actual = readVariable(key, rule.variableScope)
                        val rhsKey = normalizeVarName(rule.compareToVariable)
                        val expected = if (rhsKey.isNotBlank()) readVariable(rhsKey, rule.variableScope) else rule.targetValue
                        if (rule.variableOp.evaluate(actual, expected)) {
                            val rhsText = if (rhsKey.isNotBlank()) "$rhsKey (${formatPlainNumber(expected)})" else formatPlainNumber(expected)
                            matchedIdx = i
                            matchedDesc = "$rLabel ($key=${formatPlainNumber(actual)} ${rule.variableOp.symbol} $rhsText)"
                            break
                        }
                    }
                }
            }

            if (matchedIdx >= 0) {
                val rule = activeRules[matchedIdx]
                val rLabel = rule.displayLabel(matchedIdx + 1)
                triggerCounts[matchedIdx]++
                lastTriggerAtMs[matchedIdx] = runtime.nowMs()
                runtime.log(
                    LogLevel.INFO,
                    "⏱️ [Pantau Jeda] '$matchedDesc' terpicu (sisa ${DelayWatchSupport.formatDurationShort(remainingMs)})!"
                )
                matchedLiveHit?.let { liveHit ->
                    runtime.onMatchFound(liveHit, rLabel)
                    if (runtime.isVisualDebugEnabled()) {
                        runtime.onVisualDebug(
                            VisualDebugEvent.ImageCheck(
                                label = "Jeda: $rLabel",
                                found = true,
                                score = liveHit.score.toFloat(),
                                threshold = rule.threshold,
                                left = liveHit.x,
                                top = liveHit.y,
                                right = liveHit.x + liveHit.width,
                                bottom = liveHit.y + liveHit.height,
                                scanRegion = rule.region?.let { liveTransform.scaleRegion(it) }
                            )
                        )
                    }
                }
                markProgress()

                var reactionFlow = FlowControl.NEXT
                inDelayWatchExecution = true
                try {
                    if (rule.conditionType == DelayWatchConditionType.IMAGE && rule.clickOnFound && matchedPoint != null) {
                        val (ox, oy) = liveTransform.scaleDelta(rule.clickOffsetX, rule.clickOffsetY)
                        val tx = (matchedPoint.first + ox).coerceIn(1, (liveW - 2).coerceAtLeast(1))
                        val ty = (matchedPoint.second + oy).coerceIn(1, (liveH - 2).coerceAtLeast(1))
                        if (guardedClick(
                                macro = macro,
                                x = tx,
                                y = ty,
                                durationMs = 50L,
                                label = "Pantau Jeda: $rLabel",
                                skipPreClickBannedCheck = verifiedSafeForClick,
                                preCapturedFrame = frame
                            )
                        ) {
                            runtime.onActionExecuted()
                            markProgress()
                        }
                    }
                    if (rule.onMatchActions.isNotEmpty() && !runtime.isStopped()) {
                        reactionFlow = executeList(
                            rule.onMatchActions,
                            macro,
                            startedAt,
                            maxDurationMs,
                            depth,
                            isBranch = true
                        )
                    }
                } finally {
                    inDelayWatchExecution = false
                }

                if (runtime.isStopped()) return FlowControl.STOP_MACRO
                if (reactionFlow != FlowControl.NEXT) return reactionFlow

                when (rule.afterMatch) {
                    DelayWatchAfterMatch.END_DELAY_CONTINUE -> {
                        runtime.log(LogLevel.INFO, "⏱️ Jeda diakhiri lebih awal oleh '$rLabel' → lanjut aksi berikutnya.")
                        return FlowControl.NEXT
                    }
                    DelayWatchAfterMatch.SWITCH_BRANCH -> {
                        pendingSwitchBranchId = rule.targetBranchId.trim()
                        return FlowControl.SWITCH_BRANCH
                    }
                    DelayWatchAfterMatch.RESTART_MACRO -> return FlowControl.RESTART_MACRO
                    DelayWatchAfterMatch.STOP_MACRO -> return FlowControl.STOP_MACRO
                    DelayWatchAfterMatch.RESET_DELAY -> {
                        remainingMs = totalMs.coerceAtLeast(0L)
                        runtime.log(
                            LogLevel.INFO,
                            "⏱️ Timer jeda direset kembali ke ${DelayWatchSupport.formatDurationShort(remainingMs)} oleh '$rLabel'."
                        )
                        val step = minOf(remainingMs, pollIntervalMs)
                        if (step > 0L && !runtime.isStopped()) {
                            runtime.sleep(step)
                            remainingMs = (remainingMs - step).coerceAtLeast(0L)
                        }
                    }
                    DelayWatchAfterMatch.CALL_BRANCH_RETURN -> {
                        inDelayWatchExecution = true
                        val brFlow = try {
                            executeNamedBranchCall(rule.targetBranchId.trim(), macro, startedAt, maxDurationMs, depth)
                        } finally {
                            inDelayWatchExecution = false
                        }
                        if (brFlow != FlowControl.NEXT) return brFlow
                        val elapsed = (runtime.nowMs() - tickStartMs).coerceAtLeast(0L)
                        remainingMs = (remainingMs - elapsed).coerceAtLeast(0L)
                        if (remainingMs > 0L && !runtime.isStopped()) {
                            val pad = (pollIntervalMs - elapsed).coerceAtLeast(0L).coerceAtMost(remainingMs)
                            if (pad > 0L) {
                                runtime.sleep(pad)
                                remainingMs = (remainingMs - pad).coerceAtLeast(0L)
                            } else if (elapsed == 0L) {
                                val step = minOf(remainingMs, pollIntervalMs)
                                runtime.sleep(step)
                                remainingMs = (remainingMs - step).coerceAtLeast(0L)
                            }
                        }
                    }
                    DelayWatchAfterMatch.CONTINUE_REMAINING_DELAY -> {
                        val elapsed = (runtime.nowMs() - tickStartMs).coerceAtLeast(0L)
                        remainingMs = (remainingMs - elapsed).coerceAtLeast(0L)
                        if (remainingMs > 0L && !runtime.isStopped()) {
                            val pad = (pollIntervalMs - elapsed).coerceAtLeast(0L).coerceAtMost(remainingMs)
                            if (pad > 0L) {
                                runtime.sleep(pad)
                                remainingMs = (remainingMs - pad).coerceAtLeast(0L)
                            } else if (elapsed == 0L) {
                                val step = minOf(remainingMs, pollIntervalMs)
                                runtime.sleep(step)
                                remainingMs = (remainingMs - step).coerceAtLeast(0L)
                            }
                        }
                    }
                }
            } else {
                val scanElapsed = (runtime.nowMs() - tickStartMs).coerceAtLeast(0L)
                remainingMs = (remainingMs - scanElapsed).coerceAtLeast(0L)
                if (remainingMs > 0L && !runtime.isStopped()) {
                    val sleepStep = (pollIntervalMs - scanElapsed).coerceAtLeast(0L).coerceAtMost(remainingMs)
                    if (sleepStep > 0L) {
                        runtime.sleep(sleepStep)
                        remainingMs = (remainingMs - sleepStep).coerceAtLeast(0L)
                    } else if (scanElapsed == 0L) {
                        val step = minOf(remainingMs, pollIntervalMs)
                        runtime.sleep(step)
                        remainingMs = (remainingMs - step).coerceAtLeast(0L)
                    }
                }
            }
        }

        return if (runtime.isStopped()) FlowControl.STOP_MACRO else FlowControl.NEXT
    }

    /** Checks stuck watchdog (including root watchdog inside sub-macros); runs out-of-band [Macro.stuckActions] when triggered. */
    private suspend fun checkStuckRecovery(
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl? {
        if (inStuckRecovery) return null
        val watchdog = when {
            macro.autoRecoverStuckSec > 0 -> macro
            else -> rootWatchdogMacro?.takeIf { it.autoRecoverStuckSec > 0 }
        } ?: return null

        val sec = watchdog.autoRecoverStuckSec
        val elapsed = runtime.nowMs() - lastProgressMs
        if (elapsed < sec * 1000L) return null

        val isRootTriggered = watchdog === rootWatchdogMacro && depth > 0
        val restartSignal = if (isRootTriggered) FlowControl.RESTART_ROOT else FlowControl.RESTART_MACRO

        val effectiveMode = if (watchdog.stuckRecoveryMode == StuckRecoveryMode.RUN_WATCHDOG_ACTIONS && watchdog.stuckActions.isEmpty()) {
            StuckRecoveryMode.RESTART_MACRO
        } else {
            watchdog.stuckRecoveryMode
        }

        runtime.log(LogLevel.WARN, "Anti-Macet (Watchdog): Aksi utama macet > ${sec}d — mengaktifkan '${effectiveMode.label}'.")
        runtime.onWatchdogTriggered(effectiveMode.label)
        lastProgressMs = runtime.nowMs()

        return when (effectiveMode) {
            StuckRecoveryMode.RUN_WATCHDOG_ACTIONS -> {
                inStuckRecovery = true
                val savedJump = pendingJump
                pendingJump = null
                val recFlow = try {
                    runtime.log(LogLevel.WARN, "Menjalankan ${watchdog.stuckActions.size} aksi Anti-Macet di luar aksi utama...")
                    executeList(watchdog.stuckActions, watchdog, startedAt, maxDurationMs, depth = 0, isRootList = true)
                } finally {
                    pendingJump = savedJump
                    inStuckRecovery = false
                    lastProgressMs = runtime.nowMs()
                }
                when {
                    runtime.isStopped() || recFlow == FlowControl.STOP_MACRO -> FlowControl.STOP_MACRO
                    recFlow == FlowControl.SWITCH_TO_ACTIVE_MACRO -> FlowControl.SWITCH_TO_ACTIVE_MACRO
                    recFlow == FlowControl.FINISH_TO_ACTIVE_RESTART -> restartSignal
                    recFlow == FlowControl.RESTART_MACRO || recFlow == FlowControl.RESTART_ROOT -> restartSignal
                    watchdog.stuckRestartAfter -> restartSignal
                    else -> null
                }
            }
            StuckRecoveryMode.AI_SMART_RECOVER -> {
                val frame = runtime.captureFrame()
                val diag = if (frame != null && runtime.isAiPluginAvailable()) {
                    diagnoseScreenWithAi(
                        frame = frame,
                        macro = watchdog,
                        actionLabel = "Watchdog Macet > ${sec}d",
                        unchangedFrames = unchangedActionStreak.coerceAtLeast(3),
                        allowCloud = watchdog.aiConfig.cloudFallbackEnabled
                    )
                } else null

                if (diag != null && diag.hasIssue && diag.recovery.kind != AiRecoveryKind.NONE) {
                    inStuckRecovery = true
                    try {
                        executeAiRecoveryAction(diag, watchdog)
                    } finally {
                        inStuckRecovery = false
                        lastProgressMs = runtime.nowMs()
                    }
                    if (runtime.isStopped()) FlowControl.STOP_MACRO
                    else if (watchdog.stuckRestartAfter) restartSignal
                    else null
                } else if (watchdog.stuckActions.isNotEmpty()) {
                    inStuckRecovery = true
                    val savedJump = pendingJump
                    pendingJump = null
                    val recFlow = try {
                        runtime.log(LogLevel.WARN, "🤖 AI tidak menemukan pola error khusus — fallback ke ${watchdog.stuckActions.size} aksi Anti-Macet...")
                        executeList(watchdog.stuckActions, watchdog, startedAt, maxDurationMs, depth = 0, isRootList = true)
                    } finally {
                        pendingJump = savedJump
                        inStuckRecovery = false
                        lastProgressMs = runtime.nowMs()
                    }
                    when {
                        runtime.isStopped() || recFlow == FlowControl.STOP_MACRO -> FlowControl.STOP_MACRO
                        recFlow == FlowControl.SWITCH_TO_ACTIVE_MACRO -> FlowControl.SWITCH_TO_ACTIVE_MACRO
                        recFlow == FlowControl.FINISH_TO_ACTIVE_RESTART -> restartSignal
                        recFlow == FlowControl.RESTART_MACRO || recFlow == FlowControl.RESTART_ROOT -> restartSignal
                        watchdog.stuckRestartAfter -> restartSignal
                        else -> null
                    }
                } else {
                    restartSignal
                }
            }
            StuckRecoveryMode.RESTART_MACRO -> restartSignal
            StuckRecoveryMode.TAP_CENTER_AND_RESTART -> {
                runtime.click(runtime.screenWidth / 2, runtime.screenHeight / 2, 50L)
                runtime.sleep(250L)
                lastProgressMs = runtime.nowMs()
                restartSignal
            }
            StuckRecoveryMode.STOP_MACRO -> FlowControl.STOP_MACRO
        }
    }

    private fun rememberGamePackage(pkg: String) {
        val clean = pkg.trim()
        if (clean.isBlank()) return
        if (clean in com.example.data.VisionAiProtocol.ALLOWED_HOST_PACKAGES ||
            clean == com.example.data.VisionAiProtocol.PLUGIN_PACKAGE ||
            clean == "com.android.systemui" ||
            clean.contains("launcher", ignoreCase = true)
        ) return
        lastKnownGamePackage = clean
    }

    private suspend fun diagnoseScreenWithAi(
        frame: Frame,
        macro: Macro,
        actionLabel: String,
        unchangedFrames: Int = 0,
        allowCloud: Boolean = false
    ): AiScreenDiagnosis? {
        if (!runtime.isAiPluginAvailable()) return null
        val fg = runtime.currentForegroundPackage()
        rememberGamePackage(fg)
        val expected = lastKnownGamePackage.ifBlank {
            currentAccount?.prismTargetPackage?.takeIf { it.isNotBlank() }
                ?: currentAccount?.packageName?.takeIf { it.isNotBlank() }
                ?: ""
        }
        val ocrBlocks = runCatching { runtime.recognizeText(null, enhanced = false) }.getOrDefault(emptyList())
        val diag = runCatching {
            runtime.aiDiagnoseScreenError(
                frame = frame,
                ocrBlocks = ocrBlocks,
                foregroundPackage = fg,
                expectedPackage = expected,
                actionLabel = actionLabel,
                unchangedFrames = unchangedFrames,
                config = macro.aiConfig,
                allowCloud = allowCloud
            )
        }.getOrNull() ?: return null

        if (diag.hasIssue) {
            runtime.onAiDiagnosis(diag)
            val srcTag = if (diag.fromCloud) " [Cloud]" else ""
            runtime.log(
                LogLevel.WARN,
                "🤖 AI Diagnosis$srcTag (${diag.errorType.label} ${(diag.confidence * 100).toInt()}%): ${diag.headline}"
            )
            if (runtime.isVisualDebugEnabled()) {
                val r = diag.recovery
                val boxL = if (r.kind == AiRecoveryKind.CLICK_POINT) (r.x - 36).coerceAtLeast(0) else 24
                val boxT = if (r.kind == AiRecoveryKind.CLICK_POINT) (r.y - 36).coerceAtLeast(0) else 120
                val boxR = if (r.kind == AiRecoveryKind.CLICK_POINT) (r.x + 36).coerceAtMost(runtime.screenWidth) else (runtime.screenWidth - 24).coerceAtLeast(100)
                val boxB = if (r.kind == AiRecoveryKind.CLICK_POINT) (r.y + 36).coerceAtMost(runtime.screenHeight) else 210
                runtime.onVisualDebug(
                    VisualDebugEvent.AiVerdict(
                        label = diag.headline.take(36),
                        accepted = false,
                        score = diag.confidence,
                        left = boxL,
                        top = boxT,
                        right = boxR,
                        bottom = boxB,
                        isErrorDiagnosis = true
                    )
                )
            }
        }
        return diag
    }

    /** Executes an AI-recommended recovery action safely (all clicks still pass through Banned Image Guard). */
    private suspend fun executeAiRecoveryAction(diag: AiScreenDiagnosis, macro: Macro): Boolean {
        val rec = diag.recovery
        return when (rec.kind) {
            AiRecoveryKind.NONE -> false
            AiRecoveryKind.CLICK_POINT -> {
                val tx = rec.x.coerceIn(1, (runtime.screenWidth - 1).coerceAtLeast(1))
                val ty = rec.y.coerceIn(1, (runtime.screenHeight - 1).coerceAtLeast(1))
                runtime.log(LogLevel.ACTION, "🤖 AI Pemulihan: klik '${rec.label.ifBlank { "tutup/lanjut" }}' di ($tx,$ty)")
                val ok = guardedClick(macro, tx, ty, 70L, label = "🤖 AI ${rec.label}")
                if (ok) {
                    runtime.onActionExecuted()
                    markProgress()
                    if (rec.waitMs > 0L) runtime.sleep(rec.waitMs.coerceAtMost(10_000L))
                }
                ok
            }
            AiRecoveryKind.PRESS_BACK -> {
                runtime.log(LogLevel.ACTION, "🤖 AI Pemulihan: tekan tombol Back (${rec.label.ifBlank { "tutup dialog" }})")
                val ok = runtime.pressBack()
                if (ok) {
                    runtime.onActionExecuted()
                    markProgress()
                    if (rec.waitMs > 0L) runtime.sleep(rec.waitMs.coerceAtMost(5_000L))
                }
                ok
            }
            AiRecoveryKind.WAIT_RETRY -> {
                val wait = rec.waitMs.coerceIn(500L, 30_000L)
                runtime.log(LogLevel.INFO, "🤖 AI Pemulihan: tunggu ${wait}ms (${rec.label.ifBlank { "menunggu pemulihan" }})")
                runtime.sleep(wait)
                true
            }
            AiRecoveryKind.RELAUNCH_APP -> {
                val pkg = lastKnownGamePackage.ifBlank {
                    currentAccount?.packageName.orEmpty()
                }
                if (pkg.isBlank()) {
                    runtime.log(LogLevel.WARN, "🤖 AI Pemulihan: paket target tidak diketahui untuk dibuka ulang.")
                    false
                } else {
                    runtime.log(LogLevel.ACTION, "🤖 AI Pemulihan: membuka ulang '$pkg'")
                    val ok = runtime.launchApp(pkg, freshStart = false)
                    if (ok) {
                        runtime.onActionExecuted()
                        markProgress()
                        runtime.sleep(rec.waitMs.coerceIn(1000L, 8000L))
                    }
                    ok
                }
            }
            AiRecoveryKind.FORCE_STOP_AND_RELAUNCH -> {
                val pkg = lastKnownGamePackage.ifBlank {
                    currentAccount?.packageName.orEmpty()
                }
                if (pkg.isBlank()) {
                    runtime.log(LogLevel.WARN, "🤖 AI Pemulihan: paket target tidak diketahui untuk restart paksa.")
                    false
                } else {
                    runtime.log(LogLevel.ACTION, "🤖 AI Pemulihan: force-stop & buka ulang '$pkg'")
                    runtime.exitApp(ExitAppMode.FORCE_STOP_APP, pkg, RecentsSwipeDirection.AUTO, true)
                    runtime.sleep(600L)
                    val ok = runtime.launchApp(pkg, freshStart = true)
                    if (ok) {
                        runtime.onActionExecuted()
                        markProgress()
                        runtime.sleep(rec.waitMs.coerceIn(1500L, 10_000L))
                    }
                    ok
                }
            }
        }
    }

    /** Fast 64-bit dHash check after interactive gestures to catch visual deadlocks / screen freezes early. */
    private suspend fun observePostGestureVisualDeadlock(macro: Macro, actionLabel: String) {
        if (singleActionDryRun || inStuckRecovery) return
        val cfg = macro.aiConfig
        if (!cfg.enabled || !cfg.detectVisualDeadlock || !runtime.isAiPluginAvailable()) return
        val frame = runtime.captureFrame() ?: return
        val curHash = VisionAiHash.dHash64(frame)
        val isSolid = VisionAiHash.isSolidFreezeScreen(frame)
        if (isSolid) {
            solidFreezeStreak++
        } else {
            solidFreezeStreak = 0
        }
        if (hasActionDHash && VisionAiHash.hammingDistance(curHash, lastActionDHash) <= 2) {
            unchangedActionStreak++
        } else {
            unchangedActionStreak = 0
        }
        lastActionDHash = curHash
        hasActionDHash = true

        val limit = cfg.deadlockRepeatThreshold.coerceIn(2, 20)
        val now = runtime.nowMs()
        if ((unchangedActionStreak >= limit || solidFreezeStreak >= 2) && now - lastAiErrorCheckMs >= 2500L) {
            val streak = max(unchangedActionStreak, solidFreezeStreak)
            lastAiErrorCheckMs = now
            unchangedActionStreak = 0
            solidFreezeStreak = 0
            runtime.log(LogLevel.WARN, "🤖 AI Deadlock Detector: layar tidak berubah ($streak× berturut-turut) setelah '$actionLabel' — menganalisis...")
            val diag = diagnoseScreenWithAi(
                frame = frame,
                macro = macro,
                actionLabel = actionLabel,
                unchangedFrames = streak,
                allowCloud = cfg.cloudFallbackEnabled
            )
            if (diag != null && diag.hasIssue && cfg.autoRecoverErrors) {
                executeAiRecoveryAction(diag, macro)
            }
        }
    }

    private suspend fun executeList(
        actions: List<Action>,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int,
        isBranch: Boolean = false,
        isRootList: Boolean = false
    ): FlowControl {
        var idx = 0
        var lastJumpClockMs = Long.MIN_VALUE
        var consecutiveZeroTimeJumps = 0

        while (idx < actions.size) {
            runtime.waitIfPaused()
            if (runtime.isStopped()) return FlowControl.STOP_MACRO
            if (runtime.nowMs() - startedAt >= maxDurationMs) return FlowControl.STOP_MACRO
            checkStuckRecovery(macro, startedAt, maxDurationMs, depth)?.let { return it }
            checkAccountAutoOrManualSwitch(macro, startedAt, maxDurationMs, depth)?.let { return it }
            checkHumanBreak(macro, startedAt, maxDurationMs, depth)?.let { return it }

            val action = actions[idx]
            if (!action.enabled) {
                idx++
                continue
            }

            // Live per-action Telegram / Discord bot remote control (TOGGLE ON/OFF & ONE_SHOT trigger)
            val remoteCtrl = runtime.resolveRemoteActionControl(macro, action.id)
            if (remoteCtrl != null && remoteCtrl.enabled) {
                val oneShotKey = "${macro.id}:${action.id}"
                val isLiveBacked = runtime.loadMacro(macro.id) != null
                if (!remoteCtrl.active ||
                    (remoteCtrl.mode == RemoteActionMode.ONE_SHOT && !isLiveBacked && oneShotKey in fallbackConsumedOneShots)
                ) {
                    runtime.log(
                        LogLevel.INFO,
                        "🤖 Aksi '${remoteCtrl.displayName(action.kind.label)}' sedang OFF (Kontrol Bot) — dilewati."
                    )
                    idx++
                    continue
                }
                if (remoteCtrl.mode == RemoteActionMode.ONE_SHOT) {
                    if (!isLiveBacked) fallbackConsumedOneShots += oneShotKey
                    runtime.onOneShotRemoteActionConsumed(macro.id, action.id)
                    runtime.log(
                        LogLevel.INFO,
                        "🤖 Pemicu 1× '${remoteCtrl.displayName(action.kind.label)}' dijalankan (otomatis kembali OFF)."
                    )
                }
            }

            // Per-action Random Event probability roll (0..100%)
            val chance = action.chancePercent.coerceIn(0, 100)
            if (chance < 100) {
                val roll = random.nextInt(100)
                if (roll >= chance) {
                    runtime.log(LogLevel.INFO, "Random Event dilewati (${action.kind.label}, peluang $chance%).")
                    idx++
                    continue
                }
                runtime.log(LogLevel.INFO, "Random Event aktif (${action.kind.label}, peluang $chance%).")
            }

            val flow = executeAction(action, macro, startedAt, maxDurationMs, depth)
            if (flow == FlowControl.JUMP) {
                val jump = pendingJump
                if (jump == null) {
                    idx++
                    continue
                }

                // Resolve target index within this action list, or propagate to an enclosing list
                val resolvedNextIdx: Int? = when (jump.mode) {
                    JumpMode.SKIP_AFTER_ACTION -> {
                        val targetIdx = actions.indexOfFirst { it.id == jump.targetActionId }
                        if (targetIdx >= 0) {
                            pendingJump = null
                            val nextIdx = targetIdx + 1
                            val targetName = "#${targetIdx + 1} (${actions[targetIdx].kind.label})"
                            if (nextIdx < actions.size) {
                                runtime.log(LogLevel.INFO, "Loncat melewati $targetName → lanjut di #${nextIdx + 1} (${actions[nextIdx].kind.label}).")
                            } else {
                                runtime.log(LogLevel.INFO, "Loncat melewati $targetName → selesai siklus ini.")
                            }
                            nextIdx
                        } else if (isRootList) {
                            pendingJump = null
                            runtime.log(LogLevel.WARN, "Loncat Aksi dilewati: aksi tujuan '${jump.targetActionLabel.ifBlank { jump.targetActionId }}' tidak ditemukan.")
                            idx + 1
                        } else {
                            null
                        }
                    }
                    JumpMode.JUMP_TO_ACTION -> {
                        val targetIdx = actions.indexOfFirst { it.id == jump.targetActionId }
                        if (targetIdx >= 0) {
                            pendingJump = null
                            if (targetIdx == idx && actions[idx].id == jump.sourceActionId) {
                                runtime.log(LogLevel.WARN, "Loncat Aksi ke diri sendiri (#${idx + 1}) dilewati agar tidak macet.")
                                idx + 1
                            } else {
                                val dir = if (targetIdx < idx) "kembali ke belakang" else "maju"
                                runtime.log(LogLevel.INFO, "Loncat $dir → #${targetIdx + 1} (${actions[targetIdx].kind.label}).")
                                targetIdx
                            }
                        } else if (isRootList) {
                            pendingJump = null
                            runtime.log(LogLevel.WARN, "Loncat Aksi dilewati: aksi tujuan '${jump.targetActionLabel.ifBlank { jump.targetActionId }}' tidak ditemukan.")
                            idx + 1
                        } else {
                            null
                        }
                    }
                    JumpMode.SKIP_FORWARD_STEPS -> {
                        if (isBranch && !isRootList) {
                            null
                        } else {
                            pendingJump = null
                            val skip = jump.stepCount.coerceAtLeast(1)
                            val nextIdx = idx + 1 + skip
                            if (nextIdx < actions.size) {
                                runtime.log(LogLevel.INFO, "Loncat lewati +$skip aksi → lanjut di #${nextIdx + 1} (${actions[nextIdx].kind.label}).")
                            } else {
                                runtime.log(LogLevel.INFO, "Loncat lewati +$skip aksi → selesai siklus ini.")
                            }
                            nextIdx
                        }
                    }
                    JumpMode.JUMP_BACKWARD_STEPS -> {
                        if (isBranch && !isRootList) {
                            null
                        } else {
                            pendingJump = null
                            val back = jump.stepCount.coerceAtLeast(1)
                            val nextIdx = (idx - back).coerceAtLeast(0)
                            if (nextIdx == idx && actions[idx].id == jump.sourceActionId) {
                                runtime.log(LogLevel.WARN, "Loncat mundur di aksi #1 tidak bisa mundur lagi — lanjut ke berikutnya.")
                                idx + 1
                            } else {
                                runtime.log(LogLevel.INFO, "Loncat kembali -$back aksi ke belakang → #${nextIdx + 1} (${actions[nextIdx].kind.label}).")
                                nextIdx
                            }
                        }
                    }
                }

                if (resolvedNextIdx == null) {
                    return FlowControl.JUMP
                }

                // Cooperative anti-spin guard for zero-delay backward jump loops
                if (resolvedNextIdx <= idx) {
                    val nowClock = runtime.nowMs()
                    if (nowClock == lastJumpClockMs) {
                        consecutiveZeroTimeJumps++
                        if (consecutiveZeroTimeJumps >= 20) {
                            consecutiveZeroTimeJumps = 0
                            runtime.sleep(25L)
                        }
                    } else {
                        lastJumpClockMs = nowClock
                        consecutiveZeroTimeJumps = 0
                    }
                }

                idx = resolvedNextIdx
                continue
            }

            if (flow != FlowControl.NEXT) return flow

            val totalDelay = humanizer.humanizeDelay(action.delayAfterMs, macro.randomDelayMs, macro.humanizer)
            if (totalDelay > 0 && !runtime.isStopped()) {
                val delayFlow = if (action is WaitAction) {
                    sleepWatchingStuck(totalDelay, macro, startedAt, maxDurationMs, depth)
                } else {
                    sleepWatchingDelay(action, totalDelay, macro, startedAt, maxDurationMs, depth)
                }
                if (delayFlow == FlowControl.JUMP) {
                    val jump = pendingJump
                    if (jump != null) {
                        val resolved = when (jump.mode) {
                            JumpMode.SKIP_AFTER_ACTION -> {
                                val tIdx = actions.indexOfFirst { it.id == jump.targetActionId }
                                if (tIdx >= 0) { pendingJump = null; tIdx + 1 } else if (isRootList) { pendingJump = null; idx + 1 } else null
                            }
                            JumpMode.JUMP_TO_ACTION -> {
                                val tIdx = actions.indexOfFirst { it.id == jump.targetActionId }
                                if (tIdx >= 0) { pendingJump = null; tIdx } else if (isRootList) { pendingJump = null; idx + 1 } else null
                            }
                            JumpMode.SKIP_FORWARD_STEPS -> {
                                if (isBranch && !isRootList) null else { pendingJump = null; idx + 1 + jump.stepCount.coerceAtLeast(1) }
                            }
                            JumpMode.JUMP_BACKWARD_STEPS -> {
                                if (isBranch && !isRootList) null else { pendingJump = null; (idx - jump.stepCount.coerceAtLeast(1)).coerceAtLeast(0) }
                            }
                        }
                        if (resolved == null) return FlowControl.JUMP
                        idx = resolved
                        continue
                    }
                } else if (delayFlow != FlowControl.NEXT) {
                    return delayFlow
                }
            }
            idx++
        }
        return FlowControl.NEXT
    }

    private suspend fun executeAction(
        action: Action,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        val liveW = runtime.screenWidth.coerceAtLeast(4)
        val liveH = runtime.screenHeight.coerceAtLeast(4)
        val transform = scaledTransform(macro, liveW, liveH)
        return when (action) {
            is ClickAction -> {
                val (sx, sy) = transform.scalePoint(action.x, action.y)
                val times = action.repeat.coerceAtLeast(1)
                for (i in 0 until times) {
                    if (runtime.isStopped()) return FlowControl.STOP_MACRO
                    runtime.waitIfPaused()
                    val label = if (times > 1) "Klik ${i + 1}/$times" else "Klik"
                    if (guardedClick(macro, sx, sy, action.durationMs, label = label)) {
                        runtime.onActionExecuted()
                        markProgress()
                    }
                    if (i + 1 < times && action.repeatIntervalMs > 0) {
                        val intv = humanizer.humanizeDelay(action.repeatIntervalMs, 0L, macro.humanizer)
                        if (intv > 0L) runtime.sleep(intv)
                    }
                }
                observePostGestureVisualDeadlock(macro, "Klik")
                FlowControl.NEXT
            }

            is LongPressAction -> {
                val (sx, sy) = transform.scalePoint(action.x, action.y)
                val dur = action.durationMs.coerceAtLeast(250L)
                if (guardedClick(macro, sx, sy, dur, isLongPress = true, label = "Tahan")) {
                    runtime.onActionExecuted()
                    markProgress()
                }
                observePostGestureVisualDeadlock(macro, "Tahan")
                FlowControl.NEXT
            }

            is SwipeAction -> {
                val (sx1, sy1) = transform.scalePoint(action.x1, action.y1)
                val (sx2, sy2) = transform.scalePoint(action.x2, action.y2)
                if (humanizedSwipe(macro, sx1, sy1, sx2, sy2, action.durationMs, label = "Swipe")) {
                    runtime.onActionExecuted()
                    markProgress()
                }
                observePostGestureVisualDeadlock(macro, "Swipe")
                FlowControl.NEXT
            }

            is ZoomAction -> {
                val (scx, scy) = transform.scalePoint(action.cx, action.cy)
                val scaledDist = transform.scaleDistance(action.distancePx)
                val label = if (action.zoomIn) "Zoom In" else "Zoom Out"
                runtime.log(LogLevel.ACTION, "$label di ($scx,$scy) jarak=${scaledDist}px")
                if (runtime.zoom(scx, scy, action.zoomIn, scaledDist, action.durationMs)) {
                    runtime.onActionExecuted()
                    markProgress()
                }
                observePostGestureVisualDeadlock(macro, label)
                FlowControl.NEXT
            }

            is WaitAction -> {
                val total = humanizer.humanizeDelay(action.durationMs, action.randomMs, macro.humanizer)
                runtime.log(LogLevel.INFO, "Tunggu ${total}ms")
                if (total > 0) {
                    sleepWatchingDelay(action, total, macro, startedAt, maxDurationMs, depth)
                } else {
                    FlowControl.NEXT
                }
            }

            is ExitAppAction -> {
                val targetName = action.appLabel.ifBlank { action.packageName }.let { if (it.isNotBlank()) " ($it)" else "" }
                runtime.log(LogLevel.ACTION, "Keluar Aplikasi: ${action.mode.label}$targetName")
                if (runtime.exitApp(action.mode, action.packageName, action.recentsSwipeDirection, action.forceStopBackground)) {
                    runtime.onActionExecuted()
                    markProgress()
                }
                FlowControl.NEXT
            }

            is LaunchAppAction -> {
                if (action.packageName.isBlank()) {
                    runtime.log(LogLevel.WARN, "Masuk Aplikasi dilewati: belum ada aplikasi dipilih.")
                    return FlowControl.NEXT
                }
                val label = action.appLabel.ifBlank { action.packageName }
                runtime.log(LogLevel.ACTION, "Masuk Aplikasi: '$label'" + if (action.freshStart) " (fresh)" else "")
                if (runtime.launchApp(action.packageName, action.freshStart)) {
                    rememberGamePackage(action.packageName)
                    runtime.onActionExecuted()
                    markProgress()
                }
                FlowControl.NEXT
            }

            is ImageAction -> executeImageAction(action, macro, startedAt, maxDurationMs, depth)

            is TrackObjectAction -> executeTrackObjectAction(action, macro, startedAt, maxDurationMs, depth)

            is TextAction -> executeTextAction(action, macro, startedAt, maxDurationMs, depth)

            is ColorAction -> executeColorAction(action, macro, startedAt, maxDurationMs, depth)

            is BranchRouterAction -> executeBranchRouterAction(action, macro, startedAt, maxDurationMs, depth)

            is GoToBranchAction -> executeGoToBranchAction(action, macro, startedAt, maxDurationMs, depth)

            is VariableAction -> executeVariableAction(action, macro, startedAt, maxDurationMs, depth)

            is CheckVariableAction -> executeCheckVariableAction(action, macro, startedAt, maxDurationMs, depth)

            is NotifyAction -> {
                val vars = mergedVariablesSnapshot()
                val accName = currentAccount?.label.orEmpty()
                val expandedTitle = FarmingStatsCalculator.expandNotifyTemplate(
                    template = action.title.ifBlank { "Notifikasi Macro" },
                    macroName = macro.name,
                    loop = rootLoopNumber,
                    actionsExecuted = sessionActionsCounter,
                    accountLabel = accName,
                    variables = vars
                )
                val expandedMessage = FarmingStatsCalculator.expandNotifyTemplate(
                    template = action.message,
                    macroName = macro.name,
                    loop = rootLoopNumber,
                    actionsExecuted = sessionActionsCounter,
                    accountLabel = accName,
                    variables = vars
                )
                runtime.log(LogLevel.INFO, "🔔 Notifikasi [${action.level.label}]: $expandedTitle — ${expandedMessage.take(80)}")
                runtime.sendNotification(
                    title = expandedTitle,
                    message = expandedMessage,
                    level = action.level,
                    sendRemote = action.sendRemote,
                    includeScreenshot = action.includeScreenshot,
                    triggerPhoneAlarm = action.triggerPhoneAlarm
                )
                sessionActionsCounter++
                runtime.onActionExecuted()
                markProgress()
                FlowControl.NEXT
            }

            is LoopAction -> {
                val times = action.count.coerceAtLeast(1)
                for (i in 1..times) {
                    if (runtime.isStopped()) return FlowControl.STOP_MACRO
                    runtime.waitIfPaused()
                    runtime.log(LogLevel.INFO, "Blok ulang #$i/$times")
                    val flow = executeList(action.actions, macro, startedAt, maxDurationMs, depth)
                    if (flow != FlowControl.NEXT) return flow
                }
                FlowControl.NEXT
            }

            is RunMacroAction -> {
                if (action.targetMacroId.isBlank()) {
                    runtime.log(LogLevel.WARN, "Hubungkan Macro dilewati: belum ada macro tujuan dipilih.")
                    markProgress()
                    return FlowControl.NEXT
                }
                val target = runtime.loadMacro(action.targetMacroId)
                if (target == null) {
                    runtime.log(LogLevel.WARN, "Macro tujuan '${action.targetMacroName}' tidak ditemukan — dilewati.")
                    markProgress()
                    return FlowControl.NEXT
                }
                // Linked execution allows Passive ON macros; cleanly skips Passive OFF, Expired, or Tampered macros
                // without hanging or triggering the stuck-macro watchdog.
                val targetSet = if (target.setId.isNotBlank()) runtime.loadMacroSet(target.setId) else null
                MacroSecurity.checkLinkedRun(target, runtime.nowMs(), targetSet)?.let { denial ->
                    val level = if (denial == com.example.data.RunDenialReason.PASSIVE_OFF) LogLevel.INFO else LogLevel.WARN
                    runtime.log(level, MacroSecurity.denialMessage(target, denial, targetSet))
                    markProgress()
                    return FlowControl.NEXT
                }
                val tag = if (target.isPassive) "macro pasif" else "macro"
                runtime.log(
                    LogLevel.INFO,
                    if (action.returnAfter) "Memanggil $tag '${target.name}'..."
                    else "Berpindah ke $tag '${target.name}'..."
                )
                markProgress()
                val subFlow = runInternal(target, depth + 1)
                when (subFlow) {
                    FlowControl.RESTART_ROOT -> FlowControl.RESTART_ROOT
                    FlowControl.SWITCH_TO_ACTIVE_MACRO -> FlowControl.SWITCH_TO_ACTIVE_MACRO
                    FlowControl.FINISH_TO_ACTIVE_CONTINUE -> {
                        if (macro.isPassive && depth > 0) {
                            FlowControl.FINISH_TO_ACTIVE_CONTINUE
                        } else {
                            runtime.log(LogLevel.INFO, "Selesai dari '${target.name}' — kembali melanjutkan macro aktif '${macro.name}'.")
                            markProgress()
                            FlowControl.NEXT
                        }
                    }
                    FlowControl.FINISH_TO_ACTIVE_RESTART -> {
                        if (macro.isPassive && depth > 0) {
                            FlowControl.FINISH_TO_ACTIVE_RESTART
                        } else {
                            runtime.log(LogLevel.INFO, "Selesai dari '${target.name}' — kembali mengulang macro aktif '${macro.name}' dari awal.")
                            markProgress()
                            FlowControl.FINISH_TO_ACTIVE_RESTART
                        }
                    }
                    FlowControl.STOP_MACRO -> FlowControl.STOP_MACRO
                    else -> if (!action.returnAfter) FlowControl.STOP_MACRO else FlowControl.NEXT
                }
            }

            is FinishMacroAction -> {
                markProgress()
                when (action.mode) {
                    FinishMacroMode.RETURN_TO_ACTIVE_CONTINUE -> {
                        runtime.log(LogLevel.INFO, "Selesaikan Macro '${macro.name}' — langsung kembali & lanjutkan macro aktif.")
                        FlowControl.FINISH_TO_ACTIVE_CONTINUE
                    }
                    FinishMacroMode.RETURN_TO_ACTIVE_RESTART -> {
                        runtime.log(LogLevel.INFO, "Selesaikan Macro '${macro.name}' — langsung kembali & ulangi macro aktif dari awal.")
                        FlowControl.FINISH_TO_ACTIVE_RESTART
                    }
                    FinishMacroMode.SWITCH_TO_SPECIFIC_ACTIVE -> {
                        if (action.targetMacroId.isBlank()) {
                            runtime.log(LogLevel.WARN, "Selesaikan Macro: macro aktif tujuan belum dipilih — kembali ke macro aktif pemanggil.")
                            FlowControl.FINISH_TO_ACTIVE_CONTINUE
                        } else {
                            val target = runtime.loadMacro(action.targetMacroId)
                            if (target == null) {
                                runtime.log(LogLevel.WARN, "Selesaikan Macro: macro tujuan '${action.targetMacroName}' tidak ditemukan — kembali ke macro aktif pemanggil.")
                                FlowControl.FINISH_TO_ACTIVE_CONTINUE
                            } else {
                                val targetSet = if (target.setId.isNotBlank()) runtime.loadMacroSet(target.setId) else null
                                val denial = MacroSecurity.checkDirectRun(target, runtime.nowMs(), targetSet)
                                if (denial != null) {
                                    runtime.log(LogLevel.WARN, "Selesaikan Macro: ${MacroSecurity.denialMessage(target, denial, targetSet)} — kembali ke macro aktif pemanggil.")
                                    FlowControl.FINISH_TO_ACTIVE_CONTINUE
                                } else {
                                    runtime.log(LogLevel.INFO, "Selesaikan Macro '${macro.name}' — switch langsung ke macro aktif '${target.name}' tanpa berhenti.")
                                    pendingSwitchMacro = target
                                    FlowControl.SWITCH_TO_ACTIVE_MACRO
                                }
                            }
                        }
                    }
                }
            }

            is JumpAction -> {
                val needsTargetId = action.mode == JumpMode.SKIP_AFTER_ACTION || action.mode == JumpMode.JUMP_TO_ACTION
                if (needsTargetId && action.targetActionId.isBlank()) {
                    runtime.log(LogLevel.WARN, "Loncat Aksi dilewati: aksi tujuan belum dipilih.")
                    return FlowControl.NEXT
                }
                if (action.delayAfterMs > 0L && !runtime.isStopped()) {
                    val waitFlow = sleepWatchingStuck(action.delayAfterMs, macro, startedAt, maxDurationMs, depth)
                    if (waitFlow != FlowControl.NEXT) return waitFlow
                }
                pendingJump = PendingJump(
                    mode = action.mode,
                    targetActionId = action.targetActionId,
                    targetActionLabel = action.targetActionLabel,
                    stepCount = action.stepCount.coerceAtLeast(1),
                    sourceActionId = action.id
                )
                FlowControl.JUMP
            }

            is RecordAction -> {
                val speed = action.speed.coerceIn(0.25f, 5f)
                runtime.log(LogLevel.ACTION, "Putar rekaman (${action.gestures.size} gestur, ${speed}x)")
                for (g in action.gestures) {
                    if (runtime.isStopped()) return FlowControl.STOP_MACRO
                    runtime.waitIfPaused()
                    val waitMs = (g.delayBeforeMs / speed).roundToLong().coerceAtLeast(0L)
                    if (waitMs > 0) runtime.sleep(waitMs)
                    if (runtime.isStopped()) return FlowControl.STOP_MACRO
                    var gestureToPlay = transform.scaleRecordedGesture(g)
                    val blockedCheck = if (activeBannedGuardMacro(macro) != null) {
                        val gestureFrame = runtime.captureFrame()
                        if (gestureFrame != null) {
                            gestureToPlay.strokes.firstNotNullOfOrNull { stroke ->
                                if (stroke.points.size >= 2) {
                                    checkBannedAtClick(
                                        macro, stroke.points[0], stroke.points[1],
                                        preCapturedFrame = gestureFrame
                                    )?.let { chk ->
                                        Triple(chk, stroke.points[0], stroke.points[1])
                                    }
                                } else null
                            }
                        } else null
                    } else null
                    if (blockedCheck != null) {
                        val (chk, bx, by) = blockedCheck
                        val singleTap = gestureToPlay.strokes.size == 1 && gestureToPlay.strokes[0].points.size <= 4
                        var redirectedTo: Pair<Int, Int>? = null
                        if (singleTap && chk.guard.bannedMode == BannedImageMode.AVOID_MATCH_AREA) {
                            val frame = chk.frame
                            val fx = if (frame.width != liveW) ((bx.toLong() * frame.width) / liveW).toInt() else bx
                            val fy = if (frame.height != liveH) ((by.toLong() * frame.height) / liveH).toInt() else by
                            val sim = findSafeSimilarClickTarget(frame, fx, fy, chk.zones, guardMacro = chk.guard)
                            if (sim != null && findPointBannedZone(sim.frameX, sim.frameY, chk.zones) == null) {
                                val sx = if (frame.width != liveW) ((sim.frameX.toLong() * liveW) / frame.width).toInt().coerceIn(1, liveW - 2) else sim.frameX.coerceIn(1, liveW - 2)
                                val sy = if (frame.height != liveH) ((sim.frameY.toLong() * liveH) / frame.height).toInt().coerceIn(1, liveH - 2) else sim.frameY.coerceIn(1, liveH - 2)
                                val dx = sx - bx
                                val dy = sy - by
                                val shiftedStrokes = gestureToPlay.strokes.map { st ->
                                    st.copy(
                                        points = st.points.mapIndexed { idx, v ->
                                            if (idx % 2 == 0) (v + dx).coerceIn(1, liveW - 2)
                                            else (v + dy).coerceIn(1, liveH - 2)
                                        }
                                    )
                                }
                                gestureToPlay = gestureToPlay.copy(strokes = shiftedStrokes)
                                redirectedTo = sx to sy
                                if (runtime.isVisualDebugEnabled()) {
                                    runtime.onVisualDebug(
                                        VisualDebugEvent.BannedBlocked(
                                            x = bx,
                                            y = by,
                                            imageName = chk.hit.imageName,
                                            left = chk.hit.box.x,
                                            top = chk.hit.box.y,
                                            right = chk.hit.box.x + chk.hit.box.width,
                                            bottom = chk.hit.box.y + chk.hit.box.height,
                                            redirectedX = sx,
                                            redirectedY = sy
                                        )
                                    )
                                }
                                runtime.log(LogLevel.INFO, "🔄 Guard Banned ('${chk.hit.imageName}'): gestur tap ($bx,$by) dekat objek terlarang → dialihkan ke objek serupa aman di ($sx,$sy) (${(sim.score * 100).toInt()}%).")
                            }
                        }
                        if (redirectedTo == null) {
                            if (runtime.isVisualDebugEnabled()) {
                                runtime.onVisualDebug(
                                    VisualDebugEvent.BannedBlocked(
                                        x = bx,
                                        y = by,
                                        imageName = chk.hit.imageName,
                                        left = chk.hit.box.x,
                                        top = chk.hit.box.y,
                                        right = chk.hit.box.x + chk.hit.box.width,
                                        bottom = chk.hit.box.y + chk.hit.box.height
                                    )
                                )
                            }
                            runtime.log(LogLevel.WARN, "⛔ Gestur rekaman DIBLOKIR oleh Guard Banned Gambar ('${chk.hit.imageName}')!")
                            runtime.onBannedBlocked(chk.hit.imageName)
                            continue
                        }
                    }
                    if (runtime.playRecordedGesture(gestureToPlay, speed)) {
                        runtime.onActionExecuted()
                        markProgress()
                    }
                }
                FlowControl.NEXT
            }

            is SwitchAccountAction -> {
                performAccountSwitch(
                    macro = macro,
                    specificAccountId = action.specificAccountId,
                    restartAfterSwitch = action.restartAfterSwitch,
                    startedAt = startedAt,
                    maxDurationMs = maxDurationMs,
                    depth = depth
                )
            }

            is SelectAccountAction -> {
                executeSelectAccountAction(
                    action = action,
                    macro = macro,
                    startedAt = startedAt,
                    maxDurationMs = maxDurationMs,
                    depth = depth
                )
            }

            is RestartAction -> FlowControl.RESTART_MACRO

            is StopAction -> {
                runtime.log(LogLevel.INFO, "Aksi Hentikan dijalankan.")
                FlowControl.STOP_MACRO
            }
        }
    }

    private fun ImageMatchMode.toVisionMode(): TemplateMatchMode = when (this) {
        ImageMatchMode.SHAPE_AND_COLOR -> TemplateMatchMode.SHAPE_AND_COLOR
        ImageMatchMode.STRICT -> TemplateMatchMode.STRICT
        ImageMatchMode.SHAPE_ONLY -> TemplateMatchMode.SHAPE_ONLY
    }

    /**
     * Resolves an active local per-action calibration override ONLY when:
     * 1) The action is a supported Image or Number OCR action,
     * 2) The macro creator explicitly enabled calibration (`spec.enabled == true`), and
     * 3) The local device override exists and is enabled (`override.enabled == true`).
     */
    private fun activeCalibrationFor(
        macro: Macro,
        action: Action
    ): Pair<ActionCalibrationSpec, ActionCalibrationOverride>? {
        if (!ActionCalibrationSupport.supportsCalibration(action)) return null
        val spec = macro.actionCalibrations[action.id] ?: return null
        if (!spec.enabled) return null
        val ov = runtime.resolveActionCalibration(macro, action.id) ?: return null
        if (!ov.enabled || !ov.hasAnyOverride()) return null
        return spec to ov
    }

    private suspend fun executeImageAction(
        action: ImageAction,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        val visionMatchMode = action.matchMode.toVisionMode()
        val activeCal = activeCalibrationFor(macro, action)
        val calSpec = activeCal?.first
        val calOverride = activeCal?.second
        val targetNames = action.allTargetImageNames()

        data class ScanTarget(
            val name: String,
            val template: PreparedTemplate,
            val weight: Int,
            val isLocalOverride: Boolean = false
        )

        val loadedTargets = ArrayList<ScanTarget>(targetNames.size.coerceAtLeast(1))
        val missingNames = ArrayList<String>()
        val overrideImgFile = if (calSpec?.allowReplaceImage == true && calOverride != null) {
            calOverride.overrideImageFile.trim()
        } else ""
        if (overrideImgFile.isNotBlank()) {
            val localTpl = runtime.loadCalibrationTemplate(overrideImgFile)
            if (localTpl != null) {
                val calName = calSpec?.displayLabel(targetNames.firstOrNull().orEmpty().ifBlank { "Kalibrasi" })
                    ?: "Kalibrasi"
                loadedTargets += ScanTarget(
                    name = "$calName (Kalibrasi)",
                    template = localTpl,
                    weight = 100,
                    isLocalOverride = true
                )
            }
        }
        if (loadedTargets.isEmpty()) {
            if (targetNames.isEmpty()) {
                runtime.log(LogLevel.WARN, "Deteksi Gambar dilewati: belum ada gambar dipilih.")
                return FlowControl.NEXT
            }
            for (name in targetNames) {
                val tpl = runtime.loadTemplate(name)
                if (tpl != null) {
                    loadedTargets += ScanTarget(name, tpl, action.probabilityWeightFor(name))
                } else {
                    missingNames += name
                }
            }
        }
        if (loadedTargets.isEmpty()) {
            runtime.log(LogLevel.WARN, "Gambar '${targetNames.first()}' tidak ditemukan di pustaka.")
            return handleBranch(
                action.elseActions, action.notFound, macro, startedAt, maxDurationMs, depth,
                targetBranchId = action.notFoundBranchId
            )
        }
        if (missingNames.isNotEmpty()) {
            runtime.log(LogLevel.WARN, "Multi-Gambar: melewati gambar yang belum ada di pustaka (${missingNames.joinToString(", ")}).")
        }

        // Determine per-execution scan order: sequential fallback OR weighted random probability draw
        val scanTargets: List<ScanTarget> = if (loadedTargets.size > 1 && action.multiImageMode == MultiImageScanMode.RANDOM_PROBABILITY) {
            val pool = loadedTargets.toMutableList()
            val ordered = ArrayList<ScanTarget>(pool.size)
            val maxPick = if (action.randomFallbackToOthers) pool.size else 1
            while (pool.isNotEmpty() && ordered.size < maxPick) {
                val totalW = pool.sumOf { it.weight.coerceAtLeast(1) }
                var roll = random.nextInt(totalW)
                var chosenIdx = 0
                for (i in pool.indices) {
                    roll -= pool[i].weight.coerceAtLeast(1)
                    if (roll < 0) {
                        chosenIdx = i
                        break
                    }
                }
                ordered += pool.removeAt(chosenIdx)
            }
            val totalAllW = loadedTargets.sumOf { it.weight.coerceAtLeast(1) }.coerceAtLeast(1)
            val firstPct = ((ordered.first().weight * 100.0) / totalAllW).roundToInt()
            val firstShort = ordered.first().name.substringAfterLast('/')
            if (ordered.size > 1) {
                val backupList = ordered.drop(1).joinToString(" → ") { it.name.substringAfterLast('/') }
                runtime.log(LogLevel.IMAGE, "🎲 Multi-Gambar Acak: scan '$firstShort' ($firstPct%) dulu (cadangan: $backupList).")
            } else {
                runtime.log(LogLevel.IMAGE, "🎲 Multi-Gambar Acak: terpilih khusus '$firstShort' ($firstPct%).")
            }
            ordered
        } else {
            loadedTargets
        }

        val displaySummaryName = if (scanTargets.size == 1) {
            scanTargets.first().name
        } else {
            "${scanTargets.size} gambar (${scanTargets.joinToString(", ") { it.name.substringAfterLast('/').removeSuffix(".png") }})"
        }

        // Preload any configured banned/forbidden image templates once
        val bannedTemplates: List<Pair<String, PreparedTemplate>> = action.bannedImages
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .mapNotNull { bName -> runtime.loadTemplate(bName)?.let { bName to it } }

        val deadline = runtime.nowMs() + action.timeoutMs.coerceAtLeast(0L)
        var matched: MatchResult? = null
        var matchedTarget: ScanTarget = scanTargets.first()
        var matchedTargetIdx = 0
        var bestScore = 0.0
        var usedScale = 1.0
        var sawFrame = false
        var lastCapturedFrame: Frame? = null
        var lastScaledRegion: Region? = null
        var lastFrameBannedZones: List<BannedZone> = emptyList()
        var lastFrameZonesComputed = false
        var lastFrameBlockedByPresence = false
        var avoidedByBanCount = 0
        var skippedBannedCountForWinner = 0
        var lastBannedLabel = ""
        val bannedSkippedTargetNames = LinkedHashSet<String>()
        var rejectedByAiDisabled = false
        var aiDisabledReason = ""
        var aiMatchedReason = ""
        val lastMultiScaleByTarget = HashMap<String, Long>()
        val multiScaleCountByTarget = HashMap<String, Int>()

        data class ImageBannedScan(
            val zones: List<BannedZone>,
            val blockedByPresence: Boolean,
            val firstBlockedLabel: String
        )

        fun detectFirstLocalBannedPresence(
            frame: Frame,
            frameTransform: ResolutionScaler.ScreenTransform,
            scaledRegion: Region?,
            fastScales: List<Pair<Double, Double>>
        ): BannedZone? {
            if (bannedTemplates.isEmpty() && action.bannedColors.isEmpty()) return null
            val avoidRadiusPx = frameTransform.scaleDistance(action.bannedAvoidRadiusPx.coerceAtLeast(0))
            val banThreshold = action.bannedThreshold.coerceIn(0.45f, 0.99f).toDouble()
            val expandedRegion = scaledRegion?.let { r ->
                Region(
                    left = (r.left - avoidRadiusPx).coerceAtLeast(0),
                    top = (r.top - avoidRadiusPx).coerceAtLeast(0),
                    right = (r.right + avoidRadiusPx).coerceAtMost(frame.width),
                    bottom = (r.bottom + avoidRadiusPx).coerceAtMost(frame.height)
                )
            }
            if (action.bannedColors.isNotEmpty()) {
                detectBannedColorPresence(
                    action.bannedColors, frame, frameTransform, avoidRadiusPx, expandedRegion
                )?.let { return it }
            }
            for ((bName, bTpl) in bannedTemplates) {
                for ((sx, sy) in fastScales) {
                    val cand = bTpl.scaled(sx, sy)
                    if (cand.width > frame.width || cand.height > frame.height) continue
                    val hit = if (expandedRegion != null &&
                        expandedRegion.width >= cand.width &&
                        expandedRegion.height >= cand.height
                    ) {
                        TemplateMatcher.findWithStats(
                            frame, cand, banThreshold,
                            expandedRegion.left, expandedRegion.top,
                            expandedRegion.right, expandedRegion.bottom
                        ).match
                    } else {
                        TemplateMatcher.findWithStats(frame, cand, banThreshold).match
                    }
                    if (hit != null) return BannedZone(bName, hit, avoidRadiusPx)
                }
            }
            return null
        }

        fun scanBannedZonesOnFrame(
            frame: Frame,
            frameTransform: ResolutionScaler.ScreenTransform,
            scaledRegion: Region?,
            fastScales: List<Pair<Double, Double>>
        ): ImageBannedScan {
            val globalGuard = activeBannedGuardMacro(macro)
            val globalZones = if (globalGuard != null) {
                detectGlobalBannedZones(globalGuard, frame, region = null)
            } else emptyList()
            if (globalGuard != null &&
                globalGuard.bannedMode == BannedImageMode.BLOCK_IF_PRESENT &&
                globalZones.isNotEmpty()
            ) {
                return ImageBannedScan(globalZones, blockedByPresence = true, firstBlockedLabel = globalZones.first().imageName)
            }

            val avoidRadiusPx = frameTransform.scaleDistance(action.bannedAvoidRadiusPx.coerceAtLeast(0))
            val localZones = ArrayList<BannedZone>()
            if (bannedTemplates.isNotEmpty()) {
                val banThreshold = action.bannedThreshold.coerceIn(0.45f, 0.99f).toDouble()
                // Expand per-action banned scan area by avoidRadiusPx so a banned badge sitting just
                // outside action.region's border (yet within avoidRadiusPx of a target inside) is still caught.
                val expandedRegion = scaledRegion?.let { r ->
                    Region(
                        left = (r.left - avoidRadiusPx).coerceAtLeast(0),
                        top = (r.top - avoidRadiusPx).coerceAtLeast(0),
                        right = (r.right + avoidRadiusPx).coerceAtMost(frame.width),
                        bottom = (r.bottom + avoidRadiusPx).coerceAtMost(frame.height)
                    )
                }
                for ((bName, bTpl) in bannedTemplates) {
                    for ((sx, sy) in fastScales) {
                        val cand = bTpl.scaled(sx, sy)
                        if (cand.width > frame.width || cand.height > frame.height) continue
                        val hits = if (expandedRegion != null &&
                            expandedRegion.width >= cand.width &&
                            expandedRegion.height >= cand.height
                        ) {
                            TemplateMatcher.findAll(
                                frame, cand, banThreshold, maxResults = 16,
                                regionLeft = expandedRegion.left, regionTop = expandedRegion.top,
                                regionRight = expandedRegion.right, regionBottom = expandedRegion.bottom
                            )
                        } else {
                            TemplateMatcher.findAll(frame, cand, banThreshold, maxResults = 16)
                        }
                        if (hits.isNotEmpty()) {
                            hits.forEach { localZones += BannedZone(bName, it, avoidRadiusPx) }
                            break
                        }
                    }
                }
            }
            if (action.bannedMode == BannedImageMode.BLOCK_IF_PRESENT && localZones.isNotEmpty()) {
                return ImageBannedScan(globalZones + localZones, blockedByPresence = true, firstBlockedLabel = localZones.first().imageName)
            }
            val combined = if (localZones.isEmpty()) globalZones else globalZones + localZones
            return ImageBannedScan(combined, blockedByPresence = false, firstBlockedLabel = combined.firstOrNull()?.imageName ?: "")
        }

        suspend fun verifyNotDisabledByAi(frame: Frame, target: ScanTarget, m: MatchResult, scale: Double): Boolean {
            if (!macro.aiConfig.enabled || !macro.aiConfig.guardDisabledButtons || !runtime.isAiPluginAvailable()) {
                return true
            }
            val cand = listOf(
                AiMatchCandidate(
                    x = m.x,
                    y = m.y,
                    width = m.width,
                    height = m.height,
                    nccScore = m.score,
                    scale = scale
                )
            )
            val verdict = runCatching {
                runtime.aiRefineImageMatch(frame, target.template, cand, action.threshold.toDouble(), macro.aiConfig)
            }.getOrNull()
            if (verdict != null && verdict.isDisabledButton && !verdict.accepted) {
                rejectedByAiDisabled = true
                aiDisabledReason = verdict.reason.ifBlank { "tombol non-aktif/abu-abu" }
                if (runtime.isVisualDebugEnabled()) {
                    runtime.onVisualDebug(
                        VisualDebugEvent.AiVerdict(
                            label = "Non-Aktif: ${target.name.substringAfterLast('/').removeSuffix(".png")}",
                            accepted = false,
                            score = verdict.aiScore.toFloat(),
                            left = m.x,
                            top = m.y,
                            right = m.x + m.width,
                            bottom = m.y + m.height
                        )
                    )
                }
                runtime.log(LogLevel.IMAGE, "🤖 AI Guard menolak '${target.name}' di (${m.centerX},${m.centerY}): $aiDisabledReason")
                return false
            }
            return true
        }

        while (!runtime.isStopped()) {
            runtime.waitIfPaused()
            checkStuckRecovery(macro, startedAt, maxDurationMs, depth)?.let { return it }
            val frame = runtime.captureFrame()
            if (frame != null) {
                sawFrame = true
                lastCapturedFrame = frame
                val frameTransform = scaledTransform(macro, frame.width, frame.height)
                val scaledRegion = if (calSpec?.allowAdjustRegion == true && calOverride != null && calOverride.hasRegionOverride()) {
                    calOverride.scaledRegionFor(frame.width, frame.height)
                } else {
                    action.region?.let { frameTransform.scaleRegion(it) }
                }
                lastScaledRegion = scaledRegion
                val (frameOffX, frameOffY) = frameTransform.scaleDelta(action.offsetX, action.offsetY)
                val jitterFrameMargin = frameTransform.scaleDistance(macro.jitterPx)
                val macroKey = "${macro.id}@${frame.width}x${frame.height}"

                val baseScales = ArrayList<Pair<Double, Double>>(6)
                fun addBaseScale(sx: Double, sy: Double) {
                    if (baseScales.none { abs(it.first - sx) < 0.02 && abs(it.second - sy) < 0.02 }) {
                        baseScales += sx to sy
                    }
                }
                frameTransform.templateScaleCandidates().forEach { (sx, sy) -> addBaseScale(sx, sy) }
                if (macro.autoScaleResolution) {
                    discoveredMacroScale[macroKey]?.let { addBaseScale(it, it) }
                }

                // Step 1: Fast early-exit for BLOCK_IF_PRESENT only (single-hit findWithStats, zero findAll).
                // For AVOID_MATCH_AREA, do NOT scan banned images up front — use Target-First + tiny Local-ROI!
                lastFrameBannedZones = emptyList()
                lastFrameZonesComputed = false
                lastFrameBlockedByPresence = false

                val globalGuard = activeBannedGuardMacro(macro)
                if (globalGuard != null && globalGuard.bannedMode == BannedImageMode.BLOCK_IF_PRESENT) {
                    val globalBlock = detectFirstGlobalBannedPresence(globalGuard, frame)
                    if (globalBlock != null) {
                        lastFrameBannedZones = listOf(globalBlock)
                        lastFrameZonesComputed = true
                        lastFrameBlockedByPresence = true
                        avoidedByBanCount++
                        lastBannedLabel = globalBlock.imageName
                        if (runtime.nowMs() >= deadline) break
                        runtime.sleep(120L)
                        continue
                    }
                }
                if ((bannedTemplates.isNotEmpty() || action.bannedColors.isNotEmpty()) && action.bannedMode == BannedImageMode.BLOCK_IF_PRESENT) {
                    val localBlock = detectFirstLocalBannedPresence(frame, frameTransform, scaledRegion, baseScales)
                    if (localBlock != null) {
                        lastFrameBannedZones = listOf(localBlock)
                        lastFrameZonesComputed = true
                        lastFrameBlockedByPresence = true
                        avoidedByBanCount++
                        lastBannedLabel = localBlock.imageName
                        if (runtime.nowMs() >= deadline) break
                        runtime.sleep(120L)
                        continue
                    }
                }

                val hasGlobalAvoid = globalGuard != null && globalGuard.bannedMode == BannedImageMode.AVOID_MATCH_AREA
                val hasLocalAvoid = (bannedTemplates.isNotEmpty() || action.bannedColors.isNotEmpty()) && action.bannedMode == BannedImageMode.AVOID_MATCH_AREA
                val anyAvoidBanned = hasGlobalAvoid || hasLocalAvoid
                val localAvoidRadiusPx = if (hasLocalAvoid) frameTransform.scaleDistance(action.bannedAvoidRadiusPx.coerceAtLeast(0)) else 0
                val localBanThreshold = action.bannedThreshold.coerceIn(0.45f, 0.99f).toDouble()

                // Lazily computed at most ONCE per frame, ONLY if a target hit actually collides with a local-ROI banned image/color.
                var lazyFullBannedZones: List<BannedZone>? = null
                fun getFullBannedZones(): List<BannedZone> {
                    lazyFullBannedZones?.let { return it }
                    val zones = if (anyAvoidBanned) {
                        scanBannedZonesOnFrame(frame, frameTransform, scaledRegion, baseScales).zones
                    } else emptyList()
                    lazyFullBannedZones = zones
                    lastFrameBannedZones = zones
                    lastFrameZonesComputed = true
                    return zones
                }

                fun findAnyBannedColorNearMatch(m: MatchResult): BannedZone? {
                    val cx = if (action.clickOnFound) m.centerX + frameOffX else null
                    val cy = if (action.clickOnFound) m.centerY + frameOffY else null
                    val jm = if (action.clickOnFound) jitterFrameMargin else 0
                    if (hasGlobalAvoid && globalGuard.bannedColors.isNotEmpty()) {
                        isMatchOrClickBannedByGlobalColors(globalGuard, frame, m, cx, cy, jm)?.let {
                            lastBannedLabel = it.imageName
                            return it
                        }
                    }
                    if (hasLocalAvoid && action.bannedColors.isNotEmpty()) {
                        detectBannedColorHitNearArea(
                            action.bannedColors, frame, frameTransform, localAvoidRadiusPx,
                            m.x, m.y, m.x + m.width, m.y + m.height
                        )?.let {
                            lastBannedLabel = it.imageName
                            return it
                        }
                        if (cx != null && cy != null) {
                            val clickOutsideOrJitter = jm > 0 ||
                                cx < m.x || cx > m.x + m.width ||
                                cy < m.y || cy > m.y + m.height
                            if (clickOutsideOrJitter) {
                                detectBannedColorHitNearArea(
                                    action.bannedColors, frame, frameTransform, localAvoidRadiusPx,
                                    cx, cy, cx, cy, extraMarginPx = jm
                                )?.let {
                                    lastBannedLabel = it.imageName
                                    return it
                                }
                            }
                        }
                    }
                    return null
                }

                fun isNearBanned(m: MatchResult, zones: List<BannedZone>): Boolean {
                    if (zones.isNotEmpty()) {
                        val hit = findMatchOrClickBannedZone(
                            match = m,
                            clickFrameX = if (action.clickOnFound) m.centerX + frameOffX else null,
                            clickFrameY = if (action.clickOnFound) m.centerY + frameOffY else null,
                            zones = zones,
                            jitterMarginPx = if (action.clickOnFound) jitterFrameMargin else 0
                        )
                        if (hit != null) {
                            lastBannedLabel = hit.imageName
                            return true
                        }
                    }
                    return findAnyBannedColorNearMatch(m) != null
                }

                // Ultra-fast local-ROI banned probe around ONLY the matched target box (and click offset if outside/jittered).
                fun findLocalBannedNearMatch(m: MatchResult): BannedZone? {
                    if (!anyAvoidBanned) return null
                    lazyFullBannedZones?.let { full ->
                        val hit = findMatchOrClickBannedZone(
                            match = m,
                            clickFrameX = if (action.clickOnFound) m.centerX + frameOffX else null,
                            clickFrameY = if (action.clickOnFound) m.centerY + frameOffY else null,
                            zones = full,
                            jitterMarginPx = if (action.clickOnFound) jitterFrameMargin else 0
                        ) ?: findAnyBannedColorNearMatch(m)
                        if (hit != null) lastBannedLabel = hit.imageName
                        return hit
                    }
                    // Fast sub-ms banned color probe first (global + per-action)
                    findAnyBannedColorNearMatch(m)?.let { return it }
                    if (hasGlobalAvoid && globalGuard.bannedImages.isNotEmpty()) {
                        val gHit = detectGlobalBannedHitNearArea(
                            globalGuard, frame, m.x, m.y, m.x + m.width, m.y + m.height
                        )
                        if (gHit != null) {
                            lastBannedLabel = gHit.imageName
                            return gHit
                        }
                    }
                    if (hasLocalAvoid && bannedTemplates.isNotEmpty()) {
                        val lHit = detectTemplateListHitNearArea(
                            bannedTemplates, frame, baseScales, localBanThreshold, localAvoidRadiusPx,
                            m.x, m.y, m.x + m.width, m.y + m.height
                        )
                        if (lHit != null) {
                            lastBannedLabel = lHit.imageName
                            return lHit
                        }
                    }
                    if (action.clickOnFound) {
                        val cx = m.centerX + frameOffX
                        val cy = m.centerY + frameOffY
                        val clickOutsideOrJitter = jitterFrameMargin > 0 ||
                            cx < m.x || cx > m.x + m.width ||
                            cy < m.y || cy > m.y + m.height
                        if (clickOutsideOrJitter) {
                            if (hasGlobalAvoid && globalGuard.bannedImages.isNotEmpty()) {
                                val gHit = detectGlobalBannedHitNearArea(
                                    globalGuard, frame, cx, cy, cx, cy, extraMarginPx = jitterFrameMargin
                                )
                                if (gHit != null) {
                                    lastBannedLabel = gHit.imageName
                                    return gHit
                                }
                            }
                            if (hasLocalAvoid && bannedTemplates.isNotEmpty()) {
                                val lHit = detectTemplateListHitNearArea(
                                    bannedTemplates, frame, baseScales, localBanThreshold, localAvoidRadiusPx,
                                    cx, cy, cx, cy, extraMarginPx = jitterFrameMargin
                                )
                                if (lHit != null) {
                                    lastBannedLabel = lHit.imageName
                                    return lHit
                                }
                            }
                        }
                    }
                    return null
                }

                var skippedBannedThisFrame = 0
                for ((targetIdx, target) in scanTargets.withIndex()) {
                    val template = target.template
                    val tplKey = "${target.name}@${frame.width}x${frame.height}"
                    val fastScales = ArrayList<Pair<Double, Double>>(6)
                    fun addFastScale(sx: Double, sy: Double) {
                        if (fastScales.none { abs(it.first - sx) < 0.02 && abs(it.second - sy) < 0.02 }) {
                            fastScales += sx to sy
                        }
                    }
                    if (target.isLocalOverride && calOverride != null) {
                        val (lsx, lsy) = calOverride.templateScaleForFrame(frame.width, frame.height)
                        addFastScale(lsx, lsy)
                        addFastScale(1.0, 1.0)
                    } else {
                        if (macro.autoScaleResolution) {
                            discoveredTemplateScale[tplKey]?.let { addFastScale(it, it) }
                        }
                        baseScales.forEach { (sx, sy) -> addFastScale(sx, sy) }
                    }

                    var targetHit: MatchResult? = null
                    var targetScale = 1.0
                    var targetBannedSkipped = 0
                    val triedUniformScales = ArrayList<Double>(fastScales.size)

                    for ((sx, sy) in fastScales) {
                        val cand = template.scaled(sx, sy)
                        if (cand.width > frame.width || cand.height > frame.height) continue
                        if (abs(sx - sy) < 0.02) triedUniformScales += sx

                        val outcome = if (scaledRegion != null &&
                            scaledRegion.width >= cand.width &&
                            scaledRegion.height >= cand.height
                        ) {
                            TemplateMatcher.findWithStats(
                                frame, cand, action.threshold.toDouble(),
                                scaledRegion.left, scaledRegion.top, scaledRegion.right, scaledRegion.bottom,
                                matchMode = visionMatchMode
                            )
                        } else {
                            TemplateMatcher.findWithStats(
                                frame, cand, action.threshold.toDouble(),
                                matchMode = visionMatchMode
                            )
                        }
                        if (outcome.bestScore > bestScore) bestScore = outcome.bestScore
                        val firstHit = outcome.match ?: continue
                        val scaleAvg = (sx + sy) / 2.0

                        // Target-first fast path: verify ONLY tiny local ROI around firstHit (~1-2ms).
                        // Zero full-screen banned scans & zero findAll when the best target is safe!
                        val localBan = findLocalBannedNearMatch(firstHit)
                        if (localBan == null && verifyNotDisabledByAi(frame, target, firstHit, scaleAvg)) {
                            targetHit = firstHit
                            targetScale = scaleAvg
                            if (macro.autoScaleResolution && abs(sx - sy) < 0.02) {
                                discoveredTemplateScale[tplKey] = sx
                                if (abs(sx - 1.0) >= 0.02) discoveredMacroScale[macroKey] = sx
                            }
                            break
                        }

                        // Slow path ONLY when firstHit collided with a banned object OR was rejected as disabled by AI:
                        val fullZones = if (anyAvoidBanned) getFullBannedZones() else emptyList()
                        val allHits = if (scaledRegion != null &&
                            scaledRegion.width >= cand.width &&
                            scaledRegion.height >= cand.height
                        ) {
                            TemplateMatcher.findAll(
                                frame, cand, action.threshold.toDouble(), maxResults = 24,
                                regionLeft = scaledRegion.left, regionTop = scaledRegion.top,
                                regionRight = scaledRegion.right, regionBottom = scaledRegion.bottom,
                                matchMode = visionMatchMode
                            )
                        } else {
                            TemplateMatcher.findAll(
                                frame, cand, action.threshold.toDouble(), maxResults = 24,
                                matchMode = visionMatchMode
                            )
                        }
                        allHits.firstOrNull()?.let { if (it.score > bestScore) bestScore = it.score }
                        var bannedSkipped = 0
                        for (hit in allHits) {
                            if (anyAvoidBanned && isNearBanned(hit, fullZones)) {
                                bannedSkipped++
                                continue
                            }
                            if (localBan == null && abs(hit.x - firstHit.x) <= 2 && abs(hit.y - firstHit.y) <= 2) continue
                            if (!verifyNotDisabledByAi(frame, target, hit, scaleAvg)) continue
                            targetHit = hit
                            targetScale = scaleAvg
                            targetBannedSkipped += bannedSkipped
                            if (macro.autoScaleResolution && abs(sx - sy) < 0.02) {
                                discoveredTemplateScale[tplKey] = sx
                                if (abs(sx - 1.0) >= 0.02) discoveredMacroScale[macroKey] = sx
                            }
                            break
                        }
                        if (targetHit != null) break
                        if (bannedSkipped > 0 || localBan != null) {
                            avoidedByBanCount++
                            targetBannedSkipped += bannedSkipped.coerceAtLeast(1)
                        }
                    }

                    // Adaptive multi-scale fallback for this target
                    if (targetHit == null && macro.autoScaleResolution) {
                        val nowMs = runtime.nowMs()
                        val prevMsAt = lastMultiScaleByTarget[target.name] ?: (Long.MIN_VALUE / 2)
                        val prevCount = multiScaleCountByTarget[target.name] ?: 0
                        val msCooldown = if (discoveredMacroScale.containsKey(macroKey)) 750L else 400L
                        if (prevCount == 0 || nowMs - prevMsAt >= msCooldown) {
                            lastMultiScaleByTarget[target.name] = nowMs
                            multiScaleCountByTarget[target.name] = prevCount + 1
                            val validRegion = scaledRegion?.takeIf {
                                it.width >= (template.width * 0.5).toInt().coerceAtLeast(8) &&
                                    it.height >= (template.height * 0.5).toInt().coerceAtLeast(8)
                            }
                            val rLeft = validRegion?.left ?: 0
                            val rTop = validRegion?.top ?: 0
                            val rRight = validRegion?.right ?: frame.width
                            val rBottom = validRegion?.bottom ?: frame.height
                            val ms = TemplateMatcher.findMultiScale(
                                frame = frame,
                                template = template,
                                threshold = action.threshold.toDouble(),
                                regionLeft = rLeft,
                                regionTop = rTop,
                                regionRight = rRight,
                                regionBottom = rBottom,
                                skipScales = triedUniformScales,
                                matchMode = visionMatchMode
                            )
                            if (ms.bestScore > bestScore) bestScore = ms.bestScore
                            val firstMsHit = ms.match
                            if (firstMsHit != null) {
                                val msLocalBan = findLocalBannedNearMatch(firstMsHit)
                                if (msLocalBan == null && verifyNotDisabledByAi(frame, target, firstMsHit, ms.bestScale)) {
                                    targetHit = firstMsHit
                                    targetScale = ms.bestScale
                                    discoveredTemplateScale[tplKey] = ms.bestScale
                                    discoveredMacroScale[macroKey] = ms.bestScale
                                } else {
                                    val fullZones = if (anyAvoidBanned) getFullBannedZones() else emptyList()
                                    val msInitialBanned = if (msLocalBan != null) {
                                        avoidedByBanCount++
                                        1
                                    } else 0
                                    val scaledCand = template.scaled(ms.bestScale, ms.bestScale)
                                    if (scaledCand.width <= (rRight - rLeft) && scaledCand.height <= (rBottom - rTop)) {
                                        val allMsHits = TemplateMatcher.findAll(
                                            frame = frame,
                                            template = scaledCand,
                                            threshold = action.threshold.toDouble(),
                                            maxResults = 24,
                                            regionLeft = rLeft,
                                            regionTop = rTop,
                                            regionRight = rRight,
                                            regionBottom = rBottom,
                                            matchMode = visionMatchMode
                                        )
                                        var loopBanned = 0
                                        for (hit in allMsHits) {
                                            if (anyAvoidBanned && isNearBanned(hit, fullZones)) {
                                                loopBanned++
                                                continue
                                            }
                                            if (msLocalBan == null && abs(hit.x - firstMsHit.x) <= 2 && abs(hit.y - firstMsHit.y) <= 2) continue
                                            if (!verifyNotDisabledByAi(frame, target, hit, ms.bestScale)) continue
                                            targetHit = hit
                                            targetScale = ms.bestScale
                                            discoveredTemplateScale[tplKey] = ms.bestScale
                                            discoveredMacroScale[macroKey] = ms.bestScale
                                            break
                                        }
                                        targetBannedSkipped += max(msInitialBanned, loopBanned)
                                    } else {
                                        targetBannedSkipped += msInitialBanned
                                    }
                                }
                            }
                        }
                    }

                    skippedBannedThisFrame += targetBannedSkipped
                    if (targetHit != null) {
                        matched = targetHit
                        matchedTarget = target
                        matchedTargetIdx = targetIdx
                        usedScale = targetScale
                        break
                    } else if (targetBannedSkipped > 0) {
                        bannedSkippedTargetNames += target.name
                    }
                }

                if (matched != null) {
                    skippedBannedCountForWinner = skippedBannedThisFrame
                    break
                }
            }
            if (runtime.nowMs() >= deadline) break
            runtime.sleep(120L)
        }

        // Tier 2: External Wjust Vision AI Refiner when Tier 1 NCC missed threshold (glow, lighting, slight warp)
        val aiFrame = lastCapturedFrame
        if (matched == null &&
            aiFrame != null &&
            !lastFrameBlockedByPresence &&
            (!rejectedByAiDisabled || avoidedByBanCount > 0 || scanTargets.size > 1) &&
            macro.aiConfig.enabled &&
            macro.aiConfig.enhanceImageDetection &&
            runtime.isAiPluginAvailable()
        ) {
            val aiFrameTransform = scaledTransform(macro, aiFrame.width, aiFrame.height)
            val (aiFrameOffX, aiFrameOffY) = aiFrameTransform.scaleDelta(action.offsetX, action.offsetY)
            val aiJitterMargin = aiFrameTransform.scaleDistance(macro.jitterPx)
            val rLeft = lastScaledRegion?.left ?: 0
            val rTop = lastScaledRegion?.top ?: 0
            val rRight = lastScaledRegion?.right ?: aiFrame.width
            val rBottom = lastScaledRegion?.bottom ?: aiFrame.height
            val minCandScore = (action.threshold.toDouble() - 0.32).coerceIn(0.32, 0.72)

            var lazyAiBannedZones: List<BannedZone>? = if (lastFrameZonesComputed) lastFrameBannedZones else null
            fun getAiBannedZones(): List<BannedZone> {
                lazyAiBannedZones?.let { return it }
                val aiBaseScales = ArrayList<Pair<Double, Double>>(4)
                aiFrameTransform.templateScaleCandidates().forEach { (sx, sy) ->
                    if (aiBaseScales.none { abs(it.first - sx) < 0.02 && abs(it.second - sy) < 0.02 }) {
                        aiBaseScales += sx to sy
                    }
                }
                val z = scanBannedZonesOnFrame(aiFrame, aiFrameTransform, lastScaledRegion, aiBaseScales).zones
                lazyAiBannedZones = z
                return z
            }

            for ((targetIdx, target) in scanTargets.withIndex()) {
                val tpl = target.template
                val rawCands = if (rRight - rLeft >= tpl.width && rBottom - rTop >= tpl.height) {
                    TemplateMatcher.findAllRawNcc(
                        frame = aiFrame,
                        template = tpl,
                        threshold = minCandScore,
                        maxResults = 24,
                        regionLeft = rLeft,
                        regionTop = rTop,
                        regionRight = rRight,
                        regionBottom = rBottom
                    )
                } else emptyList()
                if (rawCands.isEmpty()) continue

                val aiBannedZones = getAiBannedZones()
                val aiGlobalGuard = activeBannedGuardMacro(macro)
                val aiLocalAvoidPx = aiFrameTransform.scaleDistance(action.bannedAvoidRadiusPx.coerceAtLeast(0))
                fun aiColorBanHit(c: MatchResult): BannedZone? {
                    val cx = if (action.clickOnFound) c.centerX + aiFrameOffX else null
                    val cy = if (action.clickOnFound) c.centerY + aiFrameOffY else null
                    val jm = if (action.clickOnFound) aiJitterMargin else 0
                    if (aiGlobalGuard != null && aiGlobalGuard.bannedMode == BannedImageMode.AVOID_MATCH_AREA) {
                        isMatchOrClickBannedByGlobalColors(aiGlobalGuard, aiFrame, c, cx, cy, jm)?.let { return it }
                    }
                    if (action.bannedColors.isNotEmpty() && action.bannedMode == BannedImageMode.AVOID_MATCH_AREA) {
                        detectBannedColorHitNearArea(
                            action.bannedColors, aiFrame, aiFrameTransform, aiLocalAvoidPx,
                            c.x, c.y, c.x + c.width, c.y + c.height
                        )?.let { return it }
                        if (cx != null && cy != null) {
                            detectBannedColorHitNearArea(
                                action.bannedColors, aiFrame, aiFrameTransform, aiLocalAvoidPx,
                                cx, cy, cx, cy, extraMarginPx = jm
                            )?.let { return it }
                        }
                    }
                    return null
                }
                // Filter out ALL candidates near banned zones/colors BEFORE sending to AI so AI rescues a safe copy!
                val safeRawCands = rawCands.filter { c ->
                    val hit = findMatchOrClickBannedZone(
                        match = c,
                        clickFrameX = if (action.clickOnFound) c.centerX + aiFrameOffX else null,
                        clickFrameY = if (action.clickOnFound) c.centerY + aiFrameOffY else null,
                        zones = aiBannedZones,
                        jitterMarginPx = if (action.clickOnFound) aiJitterMargin else 0
                    ) ?: aiColorBanHit(c)
                    if (hit != null) {
                        lastBannedLabel = hit.imageName
                        avoidedByBanCount++
                        bannedSkippedTargetNames += target.name
                        false
                    } else true
                }.take(5)

                if (safeRawCands.isEmpty()) continue
                val aiCands = safeRawCands.map { c ->
                    AiMatchCandidate(
                        x = c.x,
                        y = c.y,
                        width = c.width,
                        height = c.height,
                        nccScore = c.score,
                        scale = usedScale
                    )
                }
                val verdict = runCatching {
                    runtime.aiRefineImageMatch(aiFrame, tpl, aiCands, action.threshold.toDouble(), macro.aiConfig)
                }.getOrNull()
                if (verdict != null) {
                    if (runtime.isVisualDebugEnabled()) {
                        runtime.onVisualDebug(
                            VisualDebugEvent.AiVerdict(
                                label = target.name.substringAfterLast('/').removeSuffix(".png"),
                                accepted = verdict.accepted,
                                score = verdict.aiScore.toFloat(),
                                left = verdict.bestX,
                                top = verdict.bestY,
                                right = verdict.bestX + verdict.width,
                                bottom = verdict.bestY + verdict.height
                            )
                        )
                    }
                    if (verdict.accepted) {
                        val candidateMatch = MatchResult(
                            x = verdict.bestX,
                            y = verdict.bestY,
                            width = verdict.width,
                            height = verdict.height,
                            score = verdict.aiScore
                        )
                        val bannedCheck = findMatchOrClickBannedZone(
                            match = candidateMatch,
                            clickFrameX = if (action.clickOnFound) candidateMatch.centerX + aiFrameOffX else null,
                            clickFrameY = if (action.clickOnFound) candidateMatch.centerY + aiFrameOffY else null,
                            zones = aiBannedZones,
                            jitterMarginPx = if (action.clickOnFound) aiJitterMargin else 0
                        ) ?: aiColorBanHit(candidateMatch)
                        if (bannedCheck == null) {
                            matched = candidateMatch
                            matchedTarget = target
                            matchedTargetIdx = targetIdx
                            aiMatchedReason = verdict.reason
                            if (verdict.aiScore > bestScore) bestScore = verdict.aiScore
                            if (avoidedByBanCount > 0) skippedBannedCountForWinner = avoidedByBanCount
                            break
                        } else {
                            lastBannedLabel = bannedCheck.imageName
                            avoidedByBanCount++
                            bannedSkippedTargetNames += target.name
                        }
                    } else if (verdict.isDisabledButton) {
                        rejectedByAiDisabled = true
                        aiDisabledReason = verdict.reason.ifBlank { "tombol non-aktif/abu-abu" }
                    }
                }
            }
        }

        if (matched != null) {
            val winName = matchedTarget.name
            val pct = (matched.score * 100).toInt()
            val scaleSuffix = if (abs(usedScale - 1.0) >= 0.02) " (skala ${(usedScale * 100).toInt()}%)" else ""
            val aiSuffix = if (aiMatchedReason.isNotBlank()) " [🤖 AI: $aiMatchedReason]" else ""
            if (scanTargets.size > 1 && matchedTargetIdx > 0) {
                val firstImg = scanTargets.first().name.substringAfterLast('/')
                val reasonTag = if (bannedSkippedTargetNames.isNotEmpty() && lastBannedLabel.isNotBlank()) {
                    "gagal/kena ban ('$lastBannedLabel')"
                } else {
                    "tidak ditemukan"
                }
                runtime.log(
                    LogLevel.IMAGE,
                    "🔄 Multi-Gambar Fallback: '$firstImg' $reasonTag → cocok '$winName' (#${matchedTargetIdx + 1}/${scanTargets.size}) di (${matched.centerX},${matched.centerY}) $pct%$scaleSuffix$aiSuffix"
                )
            } else if (skippedBannedCountForWinner > 0 && lastBannedLabel.isNotBlank()) {
                runtime.log(
                    LogLevel.IMAGE,
                    "🛡️ Guard Banned ('$lastBannedLabel'): melewati $skippedBannedCountForWinner kandidat dekat objek terlarang → target serupa aman '$winName' di (${matched.centerX},${matched.centerY}) $pct%$scaleSuffix$aiSuffix"
                )
            } else {
                runtime.log(LogLevel.IMAGE, "Ditemukan '$winName' di (${matched.centerX},${matched.centerY}) $pct%$scaleSuffix$aiSuffix")
            }
            val liveW = runtime.screenWidth.coerceAtLeast(1)
            val liveH = runtime.screenHeight.coerceAtLeast(1)
            val frameW = lastCapturedFrame?.width ?: liveW
            val frameH = lastCapturedFrame?.height ?: liveH
            val liveMatched = mapFrameMatchToLive(matched, frameW, frameH, liveW, liveH)
            runtime.onMatchFound(liveMatched, "$winName $pct%")
            if (runtime.isVisualDebugEnabled() && aiMatchedReason.isBlank()) {
                val clickTransform = scaledTransform(macro, liveW, liveH)
                runtime.onVisualDebug(
                    VisualDebugEvent.ImageCheck(
                        label = winName.substringAfterLast('/').removeSuffix(".png"),
                        found = true,
                        score = liveMatched.score.toFloat(),
                        threshold = action.threshold,
                        left = liveMatched.x,
                        top = liveMatched.y,
                        right = liveMatched.x + liveMatched.width,
                        bottom = liveMatched.y + liveMatched.height,
                        scanRegion = action.region?.let { clickTransform.scaleRegion(it) }
                    )
                )
            }
            markProgress()
            if (action.clickOnFound) {
                val clickTransform = scaledTransform(macro, liveW, liveH)
                val (ox, oy) = clickTransform.scaleDelta(action.offsetX, action.offsetY)
                val taps = action.clickCount.coerceIn(1, 50)
                val intervalMs = action.clickIntervalMs.coerceIn(0L, 5000L)
                val durationMs = action.clickDurationMs.coerceIn(10L, 2000L)
                if (taps > 1) {
                    runtime.log(LogLevel.ACTION, "Klik berulang gambar '$winName' ${taps}× (jeda ${intervalMs}ms).")
                }
                val (baseLiveX, baseLiveY) = mapFramePointToLive(matched.centerX, matched.centerY, frameW, frameH, liveW, liveH)
                var clickTargetX = (baseLiveX + ox).coerceIn(1, (liveW - 2).coerceAtLeast(1))
                var clickTargetY = (baseLiveY + oy).coerceIn(1, (liveH - 2).coerceAtLeast(1))
                val altFinder: (Frame, List<BannedZone>) -> SafeScreenTarget? = { freshFrame, globalZones ->
                    val ft = scaledTransform(macro, freshFrame.width, freshFrame.height)
                    val sr = action.region?.let { ft.scaleRegion(it) }
                    val (fOx, fOy) = ft.scaleDelta(action.offsetX, action.offsetY)
                    val freshLocalPresence = if (action.bannedColors.isNotEmpty() && action.bannedMode == BannedImageMode.BLOCK_IF_PRESENT) {
                        detectFirstLocalBannedPresence(freshFrame, ft, sr, listOf(usedScale to usedScale))
                    } else null
                    val freshBan = if (freshLocalPresence == null && bannedTemplates.isNotEmpty()) {
                        scanBannedZonesOnFrame(freshFrame, ft, sr, listOf(usedScale to usedScale))
                    } else null
                    val combinedZones = when {
                        freshBan == null -> globalZones
                        freshBan.blockedByPresence -> emptyList()
                        else -> freshBan.zones
                    }
                    if (freshLocalPresence != null || freshBan?.blockedByPresence == true) {
                        null
                    } else {
                        val altGlobalGuard = activeBannedGuardMacro(macro)
                        val altLocalAvoidPx = ft.scaleDistance(action.bannedAvoidRadiusPx.coerceAtLeast(0))
                        // Try winning template first, then fall back across remaining multi-scan targets!
                        val candidateOrder = listOf(matchedTarget) + scanTargets.filter { it.name != matchedTarget.name }
                        var foundSafe: SafeScreenTarget? = null
                        for (ct in candidateOrder) {
                            val candTpl = ct.template.scaled(usedScale, usedScale)
                            if (candTpl.width > freshFrame.width || candTpl.height > freshFrame.height) continue
                            val altHits = if (sr != null && sr.width >= candTpl.width && sr.height >= candTpl.height) {
                                TemplateMatcher.findAll(
                                    freshFrame, candTpl, action.threshold.toDouble(), maxResults = 24,
                                    regionLeft = sr.left, regionTop = sr.top,
                                    regionRight = sr.right, regionBottom = sr.bottom,
                                    matchMode = visionMatchMode
                                )
                            } else {
                                TemplateMatcher.findAll(
                                    freshFrame, candTpl, action.threshold.toDouble(), maxResults = 24,
                                    matchMode = visionMatchMode
                                )
                            }
                            val safe = altHits.firstOrNull { h ->
                                val hcx = h.centerX + fOx
                                val hcy = h.centerY + fOy
                                findMatchOrClickBannedZone(h, hcx, hcy, combinedZones) == null &&
                                    isMatchOrClickBannedByGlobalColors(altGlobalGuard, freshFrame, h, hcx, hcy) == null &&
                                    (action.bannedColors.isEmpty() || action.bannedMode != BannedImageMode.AVOID_MATCH_AREA || (
                                        detectBannedColorHitNearArea(action.bannedColors, freshFrame, ft, altLocalAvoidPx, h.x, h.y, h.x + h.width, h.y + h.height) == null &&
                                            detectBannedColorHitNearArea(action.bannedColors, freshFrame, ft, altLocalAvoidPx, hcx, hcy, hcx, hcy) == null
                                        ))
                            }
                            if (safe != null) {
                                val (altLiveX, altLiveY) = mapFramePointToLive(
                                    safe.centerX, safe.centerY,
                                    freshFrame.width, freshFrame.height,
                                    liveW, liveH
                                )
                                val sx = (altLiveX + ox).coerceIn(1, (liveW - 2).coerceAtLeast(1))
                                val sy = (altLiveY + oy).coerceIn(1, (liveH - 2).coerceAtLeast(1))
                                clickTargetX = sx
                                clickTargetY = sy
                                foundSafe = SafeScreenTarget(sx, sy, safe.score)
                                break
                            }
                        }
                        foundSafe
                    }
                }
                val canSkipFirstTapBanCheck = !hasClickJitter(macro) &&
                    ((action.offsetX == 0 && action.offsetY == 0) ||
                        (lastCapturedFrame != null && lastCapturedFrame.width == liveW && lastCapturedFrame.height == liveH))
                for (t in 0 until taps) {
                    if (runtime.isStopped()) return FlowControl.STOP_MACRO
                    runtime.waitIfPaused()
                    if (guardedClick(
                            macro = macro,
                            x = clickTargetX,
                            y = clickTargetY,
                            durationMs = durationMs,
                            label = winName.substringAfterLast('/').removeSuffix(".png"),
                            skipPreClickBannedCheck = (t == 0 && canSkipFirstTapBanCheck),
                            preCapturedFrame = if (t == 0) lastCapturedFrame else null,
                            safeAlternativeFinder = altFinder
                        )
                    ) {
                        runtime.onActionExecuted()
                        markProgress()
                    }
                    if (t < taps - 1 && intervalMs > 0L) {
                        val intv = humanizer.humanizeDelay(intervalMs, 0L, macro.humanizer)
                        val waitFlow = sleepWatchingStuck(intv, macro, startedAt, maxDurationMs, depth)
                        if (waitFlow != FlowControl.NEXT) return waitFlow
                    }
                }
            }
            return handleBranch(
                action.thenActions, action.foundMode, macro, startedAt, maxDurationMs, depth,
                targetBranchId = action.foundBranchId
            )
        } else {
            val reqPct = (action.threshold * 100).toInt()
            val maxPct = (bestScore * 100).toInt()
            if (runtime.isVisualDebugEnabled() && sawFrame) {
                val dbgTransform = scaledTransform(macro, runtime.screenWidth, runtime.screenHeight)
                val scanBox = action.region?.let { dbgTransform.scaleRegion(it) }
                    ?: Region(24, 120, (runtime.screenWidth - 24).coerceAtLeast(100), (runtime.screenHeight - 120).coerceAtLeast(100))
                runtime.onVisualDebug(
                    VisualDebugEvent.ImageCheck(
                        label = displaySummaryName.substringAfterLast('/').removeSuffix(".png"),
                        found = false,
                        score = bestScore.toFloat().coerceIn(0f, 1f),
                        threshold = action.threshold,
                        left = scanBox.left,
                        top = scanBox.top,
                        right = scanBox.right,
                        bottom = scanBox.bottom,
                        scanRegion = action.region?.let { dbgTransform.scaleRegion(it) }
                    )
                )
            }
            if (!sawFrame) {
                runtime.log(LogLevel.WARN, "Deteksi '$displaySummaryName' gagal: Tangkap Layar belum aktif / belum ada frame.")
            } else if (rejectedByAiDisabled) {
                runtime.log(LogLevel.IMAGE, "🤖 AI menolak '$displaySummaryName' karena $aiDisabledReason.")
            } else if (avoidedByBanCount > 0) {
                runtime.log(LogLevel.IMAGE, "⛔ Klik '$displaySummaryName' dihindari karena gambar terlarang '$lastBannedLabel' terdeteksi.")
            } else {
                runtime.log(LogLevel.IMAGE, "Gambar '$displaySummaryName' belum cocok (maks $maxPct% < $reqPct%).")
            }

            // Tier 2/3 AI Error & Popup Diagnosis on missing image
            if (aiFrame != null &&
                !inStuckRecovery &&
                macro.aiConfig.enabled &&
                macro.aiConfig.autoRecoverErrors &&
                runtime.isAiPluginAvailable()
            ) {
                val nowMs = runtime.nowMs()
                if (singleActionDryRun || nowMs - lastAiErrorCheckMs >= 1800L) {
                    lastAiErrorCheckMs = nowMs
                    val diag = diagnoseScreenWithAi(
                        frame = aiFrame,
                        macro = macro,
                        actionLabel = "Cari Gambar '$displaySummaryName'",
                        allowCloud = !singleActionDryRun && macro.aiConfig.cloudFallbackEnabled
                    )
                    if (diag != null && diag.hasIssue) {
                        lastTestAiDiagnosis = diag
                        if (!singleActionDryRun && diag.recovery.kind != AiRecoveryKind.NONE) {
                            executeAiRecoveryAction(diag, macro)
                        }
                    }
                }
            }

            return handleBranch(
                action.elseActions, action.notFound, macro, startedAt, maxDurationMs, depth,
                targetBranchId = action.notFoundBranchId
            )
        }
    }

    private suspend fun executeGoToBranchAction(
        action: GoToBranchAction,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        val targetId = action.targetBranchId.trim()
        val targetName = macro.branchDisplayName(targetId)
        if (targetId.isNotBlank() && macro.branches.none { it.id == targetId }) {
            runtime.log(LogLevel.WARN, "Pindah Jalur dilewati: cabang '${action.targetBranchName.ifBlank { targetId }}' tidak ditemukan.")
            return FlowControl.NEXT
        }
        markProgress()
        return when (action.mode) {
            BranchNavigationMode.SWITCH -> {
                pendingSwitchBranchId = targetId
                runtime.log(LogLevel.INFO, "🔀 Pindah jalur ke '$targetName'.")
                FlowControl.SWITCH_BRANCH
            }
            BranchNavigationMode.CALL_AND_RETURN -> {
                executeNamedBranchCall(targetId, macro, startedAt, maxDurationMs, depth)
            }
        }
    }

    private suspend fun executeBranchRouterAction(
        action: BranchRouterAction,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        val deadline = runtime.nowMs() + action.timeoutMs.coerceAtLeast(0L)
        val loadedTemplates = HashMap<String, PreparedTemplate>()
        for (rule in action.rules) {
            if (rule.conditionType == BranchConditionType.IMAGE && rule.imageName.isNotBlank()) {
                if (rule.imageName !in loadedTemplates) {
                    runtime.loadTemplate(rule.imageName)?.let { loadedTemplates[rule.imageName] = it }
                }
            }
        }

        var matchedRule: BranchRouteRule? = null
        var matchedPoint: Pair<Int, Int>? = null
        var matchedDesc = ""

        while (!runtime.isStopped()) {
            runtime.waitIfPaused()
            checkStuckRecovery(macro, startedAt, maxDurationMs, depth)?.let { return it }

            val frame = runtime.captureFrame()
            val liveW = runtime.screenWidth.coerceAtLeast(1)
            val liveH = runtime.screenHeight.coerceAtLeast(1)
            val frameTransform = if (frame != null) {
                scaledTransform(macro, frame.width, frame.height)
            } else {
                scaledTransform(macro, liveW, liveH)
            }
            val globalGuard = activeBannedGuardMacro(macro)
            val globalBlockAll = globalGuard != null &&
                globalGuard.bannedMode == BannedImageMode.BLOCK_IF_PRESENT &&
                frame != null &&
                detectFirstGlobalBannedPresence(globalGuard, frame) != null
            var lazyFullBannedZones: List<BannedZone>? = null
            fun getFullBannedZones(f: Frame): List<BannedZone> {
                lazyFullBannedZones?.let { return it }
                val z = if (globalGuard != null) detectGlobalBannedZones(globalGuard, f) else emptyList()
                lazyFullBannedZones = z
                return z
            }
            var verifiedSafeForClick = false

            for ((rIdx, rule) in action.rules.withIndex()) {
                val rLabel = rule.label.ifBlank { "Kondisi #${rIdx + 1}" }
                when (rule.conditionType) {
                    BranchConditionType.IMAGE -> {
                        val tpl = loadedTemplates[rule.imageName] ?: continue
                        val f = frame ?: continue
                        if (globalBlockAll && rule.clickOnFound) continue
                        val ruleMatchMode = rule.imageMatchMode.toVisionMode()
                        val scaledRegion = rule.region?.let { frameTransform.scaleRegion(it) }
                        val avoidBanned = globalGuard != null && globalGuard.bannedMode == BannedImageMode.AVOID_MATCH_AREA
                        var hit: MatchResult? = null
                        for ((sx, sy) in frameTransform.templateScaleCandidates()) {
                            val cand = tpl.scaled(sx, sy)
                            if (cand.width > f.width || cand.height > f.height) continue
                            val firstHit = if (scaledRegion != null &&
                                scaledRegion.width >= cand.width &&
                                scaledRegion.height >= cand.height
                            ) {
                                TemplateMatcher.findWithStats(
                                    f, cand, rule.threshold.toDouble(),
                                    scaledRegion.left, scaledRegion.top, scaledRegion.right, scaledRegion.bottom,
                                    matchMode = ruleMatchMode
                                ).match
                            } else {
                                TemplateMatcher.findWithStats(
                                    f, cand, rule.threshold.toDouble(),
                                    matchMode = ruleMatchMode
                                ).match
                            }
                            if (firstHit != null) {
                                if (!avoidBanned) {
                                    hit = firstHit
                                    break
                                }
                                val localBan = detectGlobalBannedHitNearArea(
                                    globalGuard, f,
                                    firstHit.x, firstHit.y,
                                    firstHit.x + firstHit.width, firstHit.y + firstHit.height
                                )
                                if (localBan == null) {
                                    hit = firstHit
                                    verifiedSafeForClick = true
                                    break
                                }
                                val zones = getFullBannedZones(f)
                                val allHits = if (scaledRegion != null &&
                                    scaledRegion.width >= cand.width &&
                                    scaledRegion.height >= cand.height
                                ) {
                                    TemplateMatcher.findAll(
                                        f, cand, rule.threshold.toDouble(), maxResults = 24,
                                        regionLeft = scaledRegion.left, regionTop = scaledRegion.top,
                                        regionRight = scaledRegion.right, regionBottom = scaledRegion.bottom,
                                        matchMode = ruleMatchMode
                                    )
                                } else {
                                    TemplateMatcher.findAll(
                                        f, cand, rule.threshold.toDouble(), maxResults = 24,
                                        matchMode = ruleMatchMode
                                    )
                                }
                                val safeHit = allHits.firstOrNull { m ->
                                    findMatchOrClickBannedZone(m, m.centerX, m.centerY, zones) == null &&
                                        isMatchOrClickBannedByGlobalColors(globalGuard, f, m, m.centerX, m.centerY) == null
                                }
                                if (safeHit != null) {
                                    hit = safeHit
                                    verifiedSafeForClick = true
                                    break
                                }
                            }
                        }
                        if (hit == null && macro.autoScaleResolution) {
                            val rL = scaledRegion?.left ?: 0
                            val rT = scaledRegion?.top ?: 0
                            val rR = scaledRegion?.right ?: f.width
                            val rB = scaledRegion?.bottom ?: f.height
                            val ms = TemplateMatcher.findMultiScale(
                                f, tpl, rule.threshold.toDouble(), rL, rT, rR, rB,
                                matchMode = ruleMatchMode
                            )
                            val msHit = ms.match
                            if (msHit != null) {
                                if (!avoidBanned) {
                                    hit = msHit
                                } else if (detectGlobalBannedHitNearArea(
                                        globalGuard, f, msHit.x, msHit.y, msHit.x + msHit.width, msHit.y + msHit.height
                                    ) == null
                                ) {
                                    hit = msHit
                                    verifiedSafeForClick = true
                                } else {
                                    val zones = getFullBannedZones(f)
                                    val scaledCand = tpl.scaled(ms.bestScale, ms.bestScale)
                                    if (scaledCand.width <= (rR - rL) && scaledCand.height <= (rB - rT)) {
                                        val safe = TemplateMatcher.findAll(
                                            f, scaledCand, rule.threshold.toDouble(), maxResults = 24,
                                            regionLeft = rL, regionTop = rT, regionRight = rR, regionBottom = rB,
                                            matchMode = ruleMatchMode
                                        ).firstOrNull { m ->
                                            findMatchOrClickBannedZone(m, m.centerX, m.centerY, zones) == null &&
                                                isMatchOrClickBannedByGlobalColors(globalGuard, f, m, m.centerX, m.centerY) == null
                                        }
                                        if (safe != null) {
                                            hit = safe
                                            verifiedSafeForClick = true
                                        }
                                    }
                                }
                            }
                        }
                        if (hit != null) {
                            matchedRule = rule
                            val liveHit = mapFrameMatchToLive(hit, f.width, f.height, liveW, liveH)
                            matchedPoint = mapFramePointToLive(hit.centerX, hit.centerY, f.width, f.height, liveW, liveH)
                            matchedDesc = "$rLabel (gambar '${rule.imageName}' ${(hit.score * 100).toInt()}%)"
                            runtime.onMatchFound(liveHit, rLabel)
                            break
                        }
                    }
                    BranchConditionType.COLOR -> {
                        if (ColorUtil.parseHex(rule.color) == null) continue
                        val liveTransform = scaledTransform(macro, liveW, liveH)
                        val (liveX, liveY) = liveTransform.scalePoint(rule.x, rule.y)
                        val sampled = if (frame != null) {
                            val (fx, fy) = ColorUtil.mapScreenPointToBitmap(
                                liveX, liveY, liveW, liveH, frame.width, frame.height
                            )
                            frame.pixels[fy * frame.width + fx]
                        } else {
                            runtime.samplePixelArgb(liveX, liveY)
                        }
                        if (sampled != null && ColorUtil.matches(sampled, rule.color, rule.tolerance)) {
                            matchedRule = rule
                            matchedPoint = liveX to liveY
                            matchedDesc = "$rLabel (warna ${rule.color})"
                            break
                        }
                    }
                    BranchConditionType.TEXT -> {
                        if (globalBlockAll && rule.clickOnFound) continue
                        val liveTransform = scaledTransform(macro, liveW, liveH)
                        val scaledRegion = rule.region?.let { liveTransform.scaleRegion(it) }
                        val isNum = rule.compareMode.isNumeric
                        fun filterRuleBlocks(rawBlocks: List<OcrBlock>): List<OcrBlock> =
                            if (rule.clickOnFound && globalGuard != null && globalGuard.bannedMode == BannedImageMode.AVOID_MATCH_AREA && frame != null && rawBlocks.isNotEmpty()) {
                                val fw = frame.width.coerceAtLeast(1)
                                val fh = frame.height.coerceAtLeast(1)
                                rawBlocks.filter { blk ->
                                    val bx = if (fw != liveW) ((blk.left.toLong() * fw) / liveW).toInt() else blk.left
                                    val by = if (fh != liveH) ((blk.top.toLong() * fh) / liveH).toInt() else blk.top
                                    val bw = if (fw != liveW) ((blk.width.toLong() * fw) / liveW).toInt().coerceAtLeast(1) else blk.width
                                    val bh = if (fh != liveH) ((blk.height.toLong() * fh) / liveH).toInt().coerceAtLeast(1) else blk.height
                                    detectGlobalBannedHitNearArea(globalGuard, frame, bx, by, bx + bw, by + bh) == null
                                }
                            } else rawBlocks

                        val probeAction = TextAction(
                            query = rule.textQuery,
                            targetNumber = rule.targetNumber,
                            compareMode = rule.compareMode,
                            region = rule.region
                        )
                        val fastBlocks = filterRuleBlocks(
                            runtime.recognizeText(scaledRegion, enhanced = false, numericHint = isNum)
                        )
                        var eval = TextConditionEvaluator.evaluate(action = probeAction, blocks = fastBlocks)
                        val needsEnhanced = !eval.matched && (
                            fastBlocks.isEmpty() ||
                                (isNum && (eval.allNumbers.isEmpty() || eval.bestConfidence < 0.72f)) ||
                                (!isNum && (eval.bestConfidence < 0.75f || eval.allText.length < rule.textQuery.trim().length))
                            )
                        if (needsEnhanced) {
                            val enhBlocks = filterRuleBlocks(
                                runtime.recognizeText(scaledRegion, enhanced = true, numericHint = isNum)
                            )
                            if (enhBlocks.isNotEmpty()) {
                                eval = TextConditionEvaluator.evaluate(action = probeAction, blocks = enhBlocks)
                            }
                        }
                        if (eval.matched) {
                            matchedRule = rule
                            matchedPoint = eval.matchedBlock?.let { it.centerX to it.centerY }
                                ?: scaledRegion?.let { (it.left + it.width / 2) to (it.top + it.height / 2) }
                            matchedDesc = "$rLabel (teks '${eval.matchedText}')"
                            if (rule.clickOnFound && eval.matchedBlock != null && globalGuard != null) {
                                verifiedSafeForClick = true
                            }
                            break
                        }
                    }
                    BranchConditionType.VARIABLE -> {
                        val vName = normalizeVarName(rule.variableName)
                        if (vName.isBlank()) continue
                        val actual = readAnyVariable(vName)
                        val rhsName = normalizeVarName(rule.variableCompareToVar)
                        val expected = if (rhsName.isNotBlank()) readAnyVariable(rhsName) else rule.variableTargetValue
                        if (rule.variableOp.evaluate(actual, expected)) {
                            matchedRule = rule
                            matchedPoint = null
                            matchedDesc = "$rLabel (var $vName=${formatPlainNumber(actual)} ${rule.variableOp.symbol} ${formatPlainNumber(expected)})"
                            break
                        }
                    }
                }
            }

            val wonRule = matchedRule
            if (wonRule != null) {
                val wonPoint = matchedPoint
                if (wonRule.clickOnFound && wonPoint != null) {
                    runtime.log(LogLevel.INFO, "✅ Cek Arah cocok: $matchedDesc")
                    markProgress()
                    if (guardedClick(
                            macro = macro,
                            x = wonPoint.first,
                            y = wonPoint.second,
                            durationMs = 60L,
                            label = wonRule.label.ifBlank { "Rute" },
                            skipPreClickBannedCheck = verifiedSafeForClick && !hasClickJitter(macro),
                            preCapturedFrame = frame
                        )
                    ) {
                        runtime.onActionExecuted()
                    }
                    return applyBranchOutcome(
                        outcome = wonRule.outcome,
                        targetBranchId = wonRule.targetBranchId,
                        macro = macro,
                        startedAt = startedAt,
                        maxDurationMs = maxDurationMs,
                        depth = depth
                    )
                }
                break
            }
            if (runtime.nowMs() >= deadline) break
            runtime.sleep(120L)
        }

        if (matchedRule != null) {
            runtime.log(LogLevel.INFO, "✅ Cek Arah cocok: $matchedDesc")
            markProgress()
            if (matchedRule.clickOnFound && matchedPoint != null) {
                if (guardedClick(macro, matchedPoint.first, matchedPoint.second, 60L, label = matchedRule.label.ifBlank { "Rute" })) {
                    runtime.onActionExecuted()
                }
            }
            return applyBranchOutcome(
                outcome = matchedRule.outcome,
                targetBranchId = matchedRule.targetBranchId,
                macro = macro,
                startedAt = startedAt,
                maxDurationMs = maxDurationMs,
                depth = depth
            )
        } else {
            val fbName = macro.branchDisplayName(action.fallbackBranchId)
            runtime.log(LogLevel.WARN, "⚠ Cek Arah: hasil tidak sesuai (${action.rules.size} kondisi) → ${action.fallbackOutcome.shortLabel} ($fbName).")
            return applyBranchOutcome(
                outcome = action.fallbackOutcome,
                targetBranchId = action.fallbackBranchId,
                macro = macro,
                startedAt = startedAt,
                maxDurationMs = maxDurationMs,
                depth = depth
            )
        }
    }

    private suspend fun applyBranchOutcome(
        outcome: BranchOutcomeAction,
        targetBranchId: String,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        if (singleActionDryRun) {
            val bName = macro.branchDisplayName(targetBranchId)
            lastDryRunBranchNote = when (outcome) {
                BranchOutcomeAction.CONTINUE -> "akan lanjut"
                BranchOutcomeAction.SWITCH_BRANCH -> "akan pindah → $bName"
                BranchOutcomeAction.CALL_BRANCH_RETURN -> "akan singgah → $bName"
                BranchOutcomeAction.RESTART_MACRO -> "akan ulang macro"
                BranchOutcomeAction.STOP_MACRO -> "akan berhenti"
            }
            return FlowControl.NEXT
        }
        return when (outcome) {
            BranchOutcomeAction.CONTINUE -> FlowControl.NEXT
            BranchOutcomeAction.SWITCH_BRANCH -> {
                pendingSwitchBranchId = targetBranchId.trim()
                FlowControl.SWITCH_BRANCH
            }
            BranchOutcomeAction.CALL_BRANCH_RETURN ->
                executeNamedBranchCall(targetBranchId.trim(), macro, startedAt, maxDurationMs, depth)
            BranchOutcomeAction.RESTART_MACRO -> FlowControl.RESTART_MACRO
            BranchOutcomeAction.STOP_MACRO -> FlowControl.STOP_MACRO
        }
    }

    private suspend fun executeNamedBranchCall(
        targetBranchId: String,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        if (branchCallDepth >= MAX_BRANCH_CALL_DEPTH) {
            runtime.log(LogLevel.WARN, "Batas kedalaman singgah jalur ($MAX_BRANCH_CALL_DEPTH) tercapai — dilewati.")
            return FlowControl.NEXT
        }
        if (targetBranchId.isNotBlank() && macro.branches.none { it.id == targetBranchId }) {
            runtime.log(LogLevel.WARN, "Singgah jalur dilewati: cabang tujuan tidak ditemukan.")
            return FlowControl.NEXT
        }
        val branchName = macro.branchDisplayName(targetBranchId)
        val branchActions = macro.actionsForBranch(targetBranchId)
        runtime.log(LogLevel.INFO, "↪ Singgah ke jalur '$branchName' (${branchActions.size} aksi)...")
        branchCallDepth++
        val savedJump = pendingJump
        pendingJump = null
        val subFlow = try {
            executeList(branchActions, macro, startedAt, maxDurationMs, depth, isBranch = false, isRootList = true)
        } finally {
            pendingJump = savedJump
            branchCallDepth--
        }
        if (subFlow == FlowControl.NEXT || subFlow == FlowControl.JUMP) {
            runtime.log(LogLevel.INFO, "↩ Selesai singgah '$branchName' — kembali melanjutkan urutan sebelumnya.")
            markProgress()
            return FlowControl.NEXT
        }
        return subFlow
    }

    private data class TrackVariant(
        val template: PreparedTemplate,
        val label: String,
        val cacheKey: String,
        val colorSig: MovingObjectTracker.ColorSignature? = null
    )

    private data class ColorTrackVariant(
        val sig: MovingObjectTracker.ColorSignature,
        val label: String
    )

    private data class TrackHit(
        val match: MatchResult,
        val usedScale: Double,
        val label: String,
        val variantIndex: Int,
        val colorSig: MovingObjectTracker.ColorSignature? = null,
        val colorScore: Double = 0.0,
        val viaHybrid: Boolean = false
    )

    private suspend fun executeTrackObjectAction(
        action: TrackObjectAction,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        val names = action.allTemplateNames()
        val displayTargetName = if (action.trackAnyMotion) "Semua Gerakan" else (names.firstOrNull() ?: "Objek")
        if (!action.trackAnyMotion && names.isEmpty()) {
            runtime.log(LogLevel.WARN, "Kejar Objek dilewati: belum ada tangkapan gambar objek yang dipilih.")
            return FlowControl.NEXT
        }

        val variants = ArrayList<TrackVariant>(names.size * 4)
        val colorVariants = ArrayList<ColorTrackVariant>(names.size)
        if (!action.trackAnyMotion) {
            for (name in names) {
                val raw = runtime.loadTemplate(name) ?: continue
                val shortLabel = name.substringAfterLast('/')
                val colorSig = if (action.useColorMatch && raw.colorFrame != null) {
                    MovingObjectTracker.buildSignature(shortLabel, raw.colorFrame, action.ignoreBackgroundEdges).also {
                        colorVariants += ColorTrackVariant(it, shortLabel)
                    }
                } else null

                if (action.ignoreBackgroundEdges) {
                    val core = raw.centerFocused()
                    variants += TrackVariant(core, shortLabel, "$name#core", colorSig)
                    if (action.matchMirrorX) {
                        variants += TrackVariant(core.mirroredX(), "$shortLabel↔", "$name#core#mirror", colorSig)
                    }
                    if (core !== raw) {
                        variants += TrackVariant(raw, shortLabel, name, colorSig)
                        if (action.matchMirrorX) {
                            variants += TrackVariant(raw.mirroredX(), "$shortLabel↔", "$name#mirror", colorSig)
                        }
                    }
                } else {
                    variants += TrackVariant(raw, shortLabel, name, colorSig)
                    if (action.matchMirrorX) {
                        variants += TrackVariant(raw.mirroredX(), "$shortLabel↔", "$name#mirror", colorSig)
                    }
                }
            }
            if (variants.isEmpty()) {
                runtime.log(LogLevel.WARN, "Gambar objek '$displayTargetName' tidak ditemukan di pustaka.")
                return handleBranch(
                    action.elseActions, action.notFound, macro, startedAt, maxDurationMs, depth,
                    targetBranchId = action.notFoundBranchId
                )
            }
        }

        val threshold = action.threshold.toDouble().coerceIn(0.45, 0.99)
        val pollMs = 45L
        var bestScore = 0.0
        var sawFrame = false
        var lastWinnerIdx = 0
        var lastColorWinnerIdx = 0
        var lastScale = 1.0
        var lastMultiScaleMs = Long.MIN_VALUE / 2
        var multiScaleCount = 0

        fun recordBest(score: Double) {
            if (score > bestScore) bestScore = score
        }

        fun verifyCandidateColorAndMotion(
            frame: Frame,
            match: MatchResult,
            colorSig: MovingObjectTracker.ColorSignature?,
            motion: MovingObjectTracker.MotionField?
        ): Boolean {
            if (action.useColorMatch && colorSig != null && colorSig.hasChromaticSignature) {
                if (!MovingObjectTracker.verifyTemplateMatchColor(frame, match, colorSig)) return false
            }
            if (action.prioritizeMotion && motion != null && !motion.isGlobalCameraMotion && motion.blobs.isNotEmpty()) {
                val mr = motion.motionRatioIn(match.x, match.y, match.x + match.width, match.y + match.height)
                if (mr < 0.02 && match.score < max(threshold + 0.14, 0.85)) return false
            }
            return true
        }

        fun searchVariantsInBounds(
            frame: Frame,
            macroRef: Macro,
            rLeft: Int,
            rTop: Int,
            rRight: Int,
            rBottom: Int,
            allowMultiScale: Boolean,
            minScoreOverride: Double? = null,
            motion: MovingObjectTracker.MotionField? = null,
            bannedZones: List<BannedZone> = emptyList(),
            frameOffX: Int = 0,
            frameOffY: Int = 0
        ): TrackHit? {
            if (rRight <= rLeft || rBottom <= rTop) return null
            val effThreshold = minScoreOverride ?: threshold
            val frameTransform = scaledTransform(macroRef, frame.width, frame.height)
            val macroKey = "${macroRef.id}@${frame.width}x${frame.height}"
            val order = IntArray(variants.size) { i -> (lastWinnerIdx + i) % variants.size }

            val colorGuard = if (bannedZones.isNotEmpty()) activeBannedGuardMacro(macroRef) else null
            fun isSafeCandidate(m: MatchResult): Boolean {
                if (bannedZones.isEmpty()) return true
                return findMatchOrClickBannedZone(
                    match = m,
                    clickFrameX = m.centerX + frameOffX,
                    clickFrameY = m.centerY + frameOffY,
                    zones = bannedZones
                ) == null && isMatchOrClickBannedByGlobalColors(
                    guardMacro = colorGuard,
                    frame = frame,
                    match = m,
                    clickFrameX = m.centerX + frameOffX,
                    clickFrameY = m.centerY + frameOffY
                ) == null
            }

            for (idx in order) {
                val v = variants[idx]
                val tplKey = "${v.cacheKey}@${frame.width}x${frame.height}"
                val fastScales = ArrayList<Pair<Double, Double>>(6)
                fun addScale(sx: Double, sy: Double) {
                    if (fastScales.none { abs(it.first - sx) < 0.02 && abs(it.second - sy) < 0.02 }) {
                        fastScales += sx to sy
                    }
                }
                if (macroRef.autoScaleResolution) {
                    discoveredTemplateScale[tplKey]?.let { addScale(it, it) }
                }
                frameTransform.templateScaleCandidates().forEach { (sx, sy) -> addScale(sx, sy) }
                if (macroRef.autoScaleResolution) {
                    discoveredMacroScale[macroKey]?.let { addScale(it, it) }
                }

                val trackMatchMode = if (action.useColorMatch && !action.ignoreBackgroundEdges) {
                    TemplateMatchMode.SHAPE_AND_COLOR
                } else {
                    TemplateMatchMode.SHAPE_ONLY
                }
                for ((sx, sy) in fastScales) {
                    val cand = v.template.scaled(sx, sy)
                    if (cand.width > (rRight - rLeft) || cand.height > (rBottom - rTop)) continue
                    val matched: MatchResult?
                    if (bannedZones.isNotEmpty()) {
                        val allHits = TemplateMatcher.findAll(
                            frame, cand, effThreshold, maxResults = 32,
                            regionLeft = rLeft, regionTop = rTop,
                            regionRight = rRight, regionBottom = rBottom,
                            matchMode = trackMatchMode
                        )
                        allHits.firstOrNull()?.let { recordBest(it.score) }
                        matched = allHits.firstOrNull { isSafeCandidate(it) && verifyCandidateColorAndMotion(frame, it, v.colorSig, motion) }
                    } else {
                        val outcome = TemplateMatcher.findWithStats(
                            frame, cand, effThreshold, rLeft, rTop, rRight, rBottom,
                            matchMode = trackMatchMode
                        )
                        recordBest(outcome.bestScore)
                        matched = outcome.match?.takeIf { verifyCandidateColorAndMotion(frame, it, v.colorSig, motion) }
                    }
                    if (matched != null) {
                        val scale = (sx + sy) / 2.0
                        if (macroRef.autoScaleResolution && abs(sx - sy) < 0.02) {
                            discoveredTemplateScale[tplKey] = sx
                            if (abs(sx - 1.0) >= 0.02) discoveredMacroScale[macroKey] = sx
                        }
                        lastWinnerIdx = idx
                        lastScale = scale
                        val cScore = if (v.colorSig != null) {
                            MovingObjectTracker.scoreColorWindow(frame, v.colorSig, matched.x, matched.y, matched.width, matched.height)
                        } else 0.0
                        return TrackHit(matched, scale, v.label, idx, v.colorSig, cScore, viaHybrid = false)
                    }
                }
            }

            if (allowMultiScale && macroRef.autoScaleResolution) {
                val trackMatchMode = if (action.useColorMatch && !action.ignoreBackgroundEdges) {
                    TemplateMatchMode.SHAPE_AND_COLOR
                } else {
                    TemplateMatchMode.SHAPE_ONLY
                }
                val nowMs = runtime.nowMs()
                val msCooldown = if (discoveredMacroScale.containsKey(macroKey)) 800L else 450L
                if (multiScaleCount == 0 || nowMs - lastMultiScaleMs >= msCooldown) {
                    lastMultiScaleMs = nowMs
                    multiScaleCount++
                    for (idx in order) {
                        val v = variants[idx]
                        if (rRight - rLeft < (v.template.width * 0.45).toInt().coerceAtLeast(8) ||
                            rBottom - rTop < (v.template.height * 0.45).toInt().coerceAtLeast(8)
                        ) continue
                        val ms = TemplateMatcher.findMultiScale(
                            frame = frame,
                            template = v.template,
                            threshold = effThreshold,
                            regionLeft = rLeft,
                            regionTop = rTop,
                            regionRight = rRight,
                            regionBottom = rBottom,
                            matchMode = trackMatchMode
                        )
                        recordBest(ms.bestScore)
                        var matched = ms.match?.takeIf {
                            isSafeCandidate(it) && verifyCandidateColorAndMotion(frame, it, v.colorSig, motion)
                        }
                        if (matched == null && ms.match != null && bannedZones.isNotEmpty()) {
                            val scaledCand = v.template.scaled(ms.bestScale, ms.bestScale)
                            if (scaledCand.width <= (rRight - rLeft) && scaledCand.height <= (rBottom - rTop)) {
                                matched = TemplateMatcher.findAll(
                                    frame, scaledCand, effThreshold, maxResults = 32,
                                    regionLeft = rLeft, regionTop = rTop,
                                    regionRight = rRight, regionBottom = rBottom,
                                    matchMode = trackMatchMode
                                ).firstOrNull {
                                    isSafeCandidate(it) && verifyCandidateColorAndMotion(frame, it, v.colorSig, motion)
                                }
                            }
                        }
                        if (matched != null) {
                            val tplKey = "${v.cacheKey}@${frame.width}x${frame.height}"
                            discoveredTemplateScale[tplKey] = ms.bestScale
                            discoveredMacroScale[macroKey] = ms.bestScale
                            lastWinnerIdx = idx
                            lastScale = ms.bestScale
                            val cScore = if (v.colorSig != null) {
                                MovingObjectTracker.scoreColorWindow(frame, v.colorSig, matched.x, matched.y, matched.width, matched.height)
                            } else 0.0
                            return TrackHit(matched, ms.bestScale, v.label, idx, v.colorSig, cScore, viaHybrid = false)
                        }
                    }
                }
            }
            return null
        }

        fun searchColorHybridInBounds(
            frame: Frame,
            rLeft: Int,
            rTop: Int,
            rRight: Int,
            rBottom: Int,
            scales: DoubleArray,
            motion: MovingObjectTracker.MotionField?,
            livePatch: MovingObjectTracker.LiveTrackPatch?,
            requireMovingBlob: Boolean,
            bannedZones: List<BannedZone> = emptyList(),
            frameOffX: Int = 0,
            frameOffY: Int = 0
        ): TrackHit? {
            if (colorVariants.isEmpty()) return null
            val order = IntArray(colorVariants.size) { i -> (lastColorWinnerIdx + i) % colorVariants.size }
            var bestTrackHit: TrackHit? = null
            for (idx in order) {
                val cv = colorVariants[idx]
                val hit = MovingObjectTracker.findHybridInBounds(
                    frame = frame,
                    sig = cv.sig,
                    threshold = threshold,
                    rLeft = rLeft,
                    rTop = rTop,
                    rRight = rRight,
                    rBottom = rBottom,
                    scales = scales,
                    motion = motion,
                    livePatch = livePatch,
                    matchMirrorX = action.matchMirrorX,
                    prioritizeMotion = action.prioritizeMotion,
                    requireMovingBlob = requireMovingBlob,
                    onBestScore = ::recordBest
                )
                if (hit != null &&
                    (bannedZones.isEmpty() || findMatchOrClickBannedZone(
                        hit.match, hit.match.centerX + frameOffX, hit.match.centerY + frameOffY, bannedZones
                    ) == null) &&
                    (bestTrackHit == null || hit.match.score > bestTrackHit.match.score)
                ) {
                    lastColorWinnerIdx = idx
                    lastScale = hit.usedScale
                    bestTrackHit = TrackHit(
                        match = hit.match,
                        usedScale = hit.usedScale,
                        label = cv.label,
                        variantIndex = idx,
                        colorSig = cv.sig,
                        colorScore = hit.colorScore,
                        viaHybrid = true
                    )
                }
            }
            return bestTrackHit
        }

        fun searchColorInMovingBlobs(
            frame: Frame,
            motion: MovingObjectTracker.MotionField,
            livePatch: MovingObjectTracker.LiveTrackPatch?,
            fullLeft: Int,
            fullTop: Int,
            fullRight: Int,
            fullBottom: Int,
            bannedZones: List<BannedZone> = emptyList(),
            frameOffX: Int = 0,
            frameOffY: Int = 0
        ): TrackHit? {
            if (colorVariants.isEmpty() || motion.isGlobalCameraMotion || motion.blobs.isEmpty()) return null
            val order = IntArray(colorVariants.size) { i -> (lastColorWinnerIdx + i) % colorVariants.size }
            var bestTrackHit: TrackHit? = null
            for (idx in order) {
                val cv = colorVariants[idx]
                val hit = MovingObjectTracker.findInMovingBlobs(
                    frame = frame,
                    sig = cv.sig,
                    threshold = threshold,
                    motion = motion,
                    livePatch = livePatch,
                    matchMirrorX = action.matchMirrorX,
                    prioritizeMotion = action.prioritizeMotion,
                    regionLeft = fullLeft,
                    regionTop = fullTop,
                    regionRight = fullRight,
                    regionBottom = fullBottom,
                    onBestScore = ::recordBest
                )
                if (hit != null &&
                    (bannedZones.isEmpty() || findMatchOrClickBannedZone(
                        hit.match, hit.match.centerX + frameOffX, hit.match.centerY + frameOffY, bannedZones
                    ) == null) &&
                    (bestTrackHit == null || hit.match.score > bestTrackHit.match.score)
                ) {
                    lastColorWinnerIdx = idx
                    lastScale = hit.usedScale
                    bestTrackHit = TrackHit(
                        match = hit.match,
                        usedScale = hit.usedScale,
                        label = cv.label,
                        variantIndex = idx,
                        colorSig = cv.sig,
                        colorScore = hit.colorScore,
                        viaHybrid = true
                    )
                }
            }
            return bestTrackHit
        }

        fun locateInFrame(
            frame: Frame,
            prevFrame: Frame?,
            lastPos: Pair<Int, Int>?,
            predictedPos: Pair<Int, Int>?,
            radiusMultiplier: Double,
            livePatch: MovingObjectTracker.LiveTrackPatch?,
            allowMultiScale: Boolean,
            preferWaitForMotion: Boolean
        ): TrackHit? {
            val ft = scaledTransform(macro, frame.width, frame.height)
            val region = action.region?.let { ft.scaleRegion(it) }
            val fullLeft = (region?.left ?: 0).coerceIn(0, frame.width)
            val fullTop = (region?.top ?: 0).coerceIn(0, frame.height)
            val fullRight = (region?.right ?: frame.width).coerceIn(fullLeft, frame.width)
            val fullBottom = (region?.bottom ?: frame.height).coerceIn(fullTop, frame.height)
            val (frameOffX, frameOffY) = ft.scaleDelta(action.offsetX, action.offsetY)

            val globalGuard = activeBannedGuardMacro(macro)
            if (globalGuard != null && globalGuard.bannedMode == BannedImageMode.BLOCK_IF_PRESENT) {
                if (detectFirstGlobalBannedPresence(globalGuard, frame) != null) return null
            }

            val motion = if (prevFrame != null && (action.trackAnyMotion || action.prioritizeMotion || action.useColorMatch)) {
                MovingObjectTracker.computeMotionField(prevFrame, frame, fullLeft, fullTop, fullRight, fullBottom)
            } else null

            fun runTiers(bannedZones: List<BannedZone>): TrackHit? {
                // Color-free Any-Motion mode: lock directly onto the strongest/nearest moving troop or army clump
                if (action.trackAnyMotion) {
                    if (motion == null || motion.isGlobalCameraMotion) return null
                    val preferred = predictedPos ?: lastPos
                    val baseRadius = ft.scaleDistance(action.trackRadiusPx.coerceIn(60, 1200)).coerceAtLeast(60)
                    val maxRad = if (preferred != null) {
                        (baseRadius * radiusMultiplier).roundToInt().coerceAtMost(max(frame.width, frame.height))
                    } else {
                        Int.MAX_VALUE
                    }
                    val match = MovingObjectTracker.pickBestMovingBlob(
                        motion = motion,
                        preferredCenter = preferred,
                        maxRadiusPx = maxRad,
                        minCells = 4
                    ) ?: return null
                    if (bannedZones.isNotEmpty() && findMatchOrClickBannedZone(
                            match, match.centerX + frameOffX, match.centerY + frameOffY, bannedZones
                        ) != null
                    ) {
                        return null
                    }
                    recordBest(match.score)
                    return TrackHit(
                        match = match,
                        usedScale = 1.0,
                        label = "Semua Gerakan",
                        variantIndex = 0,
                        colorSig = null,
                        colorScore = 0.0,
                        viaHybrid = true
                    )
                }

                // Tier 1: Fast local predictive ROI tracking around last known / predicted position
                if (lastPos != null) {
                    val center = predictedPos ?: lastPos
                    val baseRadius = ft.scaleDistance(action.trackRadiusPx.coerceIn(60, 1200)).coerceAtLeast(60)
                    val radius = (baseRadius * radiusMultiplier).roundToInt().coerceAtMost(max(frame.width, frame.height))
                    val l = (center.first - radius).coerceIn(fullLeft, fullRight)
                    val t = (center.second - radius).coerceIn(fullTop, fullBottom)
                    val r = (center.first + radius).coerceIn(l, fullRight)
                    val b = (center.second + radius).coerceIn(t, fullBottom)

                    searchVariantsInBounds(
                        frame, macro, l, t, r, b,
                        allowMultiScale = false,
                        motion = motion,
                        bannedZones = bannedZones,
                        frameOffX = frameOffX,
                        frameOffY = frameOffY
                    )?.let { return it }

                    if (colorVariants.isNotEmpty()) {
                        val s0 = lastScale.coerceIn(0.55, 1.55)
                        val localScales = doubleArrayOf(s0, (s0 * 0.86).coerceAtLeast(0.55), (s0 * 1.16).coerceAtMost(1.60))
                        searchColorHybridInBounds(
                            frame = frame,
                            rLeft = l, rTop = t, rRight = r, rBottom = b,
                            scales = localScales,
                            motion = motion,
                            livePatch = livePatch,
                            requireMovingBlob = false,
                            bannedZones = bannedZones,
                            frameOffX = frameOffX,
                            frameOffY = frameOffY
                        )?.let { return it }
                    }
                }

                // Tier 2: Motion-guided global troop acquisition
                if (motion != null && !motion.isGlobalCameraMotion && motion.blobs.isNotEmpty() && colorVariants.isNotEmpty()) {
                    searchColorInMovingBlobs(
                        frame, motion, livePatch, fullLeft, fullTop, fullRight, fullBottom,
                        bannedZones = bannedZones,
                        frameOffX = frameOffX,
                        frameOffY = frameOffY
                    )?.let { return it }
                }

                // Tier 3: Standard TemplateMatcher (with color & motion verification)
                val minExactScore = if (preferWaitForMotion && prevFrame == null) max(threshold, 0.80) else null
                searchVariantsInBounds(
                    frame, macro, fullLeft, fullTop, fullRight, fullBottom,
                    allowMultiScale = allowMultiScale,
                    minScoreOverride = minExactScore,
                    motion = motion,
                    bannedZones = bannedZones,
                    frameOffX = frameOffX,
                    frameOffY = frameOffY
                )?.let { return it }

                // Tier 4: Full-screen color backprojection fallback
                if (colorVariants.isNotEmpty() && (!preferWaitForMotion || prevFrame != null)) {
                    val hasChromatic = colorVariants.any { it.sig.hasChromaticSignature }
                    if (hasChromatic) {
                        val globalScales = doubleArrayOf(1.0, 0.80, 1.22, 0.66, 1.40)
                        searchColorHybridInBounds(
                            frame = frame,
                            rLeft = fullLeft, rTop = fullTop, rRight = fullRight, rBottom = fullBottom,
                            scales = globalScales,
                            motion = motion,
                            livePatch = livePatch,
                            requireMovingBlob = false,
                            bannedZones = bannedZones,
                            frameOffX = frameOffX,
                            frameOffY = frameOffY
                        )?.let { return it }
                    }
                }
                return null
            }

            // Target-first fast path: find target without scanning banned images across the whole screen first!
            val fastHit = runTiers(emptyList()) ?: return null
            if (globalGuard == null || globalGuard.bannedMode == BannedImageMode.BLOCK_IF_PRESENT) {
                return fastHit
            }

            // Verify ONLY the tiny local ROI around fastHit (~1-2ms); only run full-screen banned fallback on collision!
            val m = fastHit.match
            val minX = min(m.x, m.centerX + frameOffX)
            val maxX = max(m.x + m.width, m.centerX + frameOffX)
            val minY = min(m.y, m.centerY + frameOffY)
            val maxY = max(m.y + m.height, m.centerY + frameOffY)
            val localBanned = detectGlobalBannedHitNearArea(globalGuard, frame, minX, minY, maxX, maxY)
                ?: return fastHit

            val imgZones = detectGlobalBannedZones(globalGuard, frame)
            val fullZones = if (localBanned in imgZones) imgZones else imgZones + localBanned
            return runTiers(fullZones)
        }

        fun updateLivePatch(frame: Frame, hit: TrackHit, current: MovingObjectTracker.LiveTrackPatch?): MovingObjectTracker.LiveTrackPatch? {
            val sig = hit.colorSig ?: return current
            // Only adapt live patch when foreground color similarity is solid (prevents drifting onto background!)
            if (hit.colorScore >= 0.45 || (!sig.hasChromaticSignature && hit.match.score >= 0.78)) {
                return MovingObjectTracker.captureLivePatch(
                    frame = frame,
                    cx = hit.match.centerX,
                    cy = hit.match.centerY,
                    width = hit.match.width,
                    height = hit.match.height,
                    fgWeight = sig.fgWeight
                ) ?: current
            }
            return current
        }

        fun predictAim(
            curX: Int,
            curY: Int,
            vx: Double,
            vy: Double,
            leadMs: Long,
            maxLeadPx: Int,
            sw: Int,
            sh: Int
        ): Pair<Int, Int> {
            if (leadMs <= 0L) return curX to curY
            var dx = vx * leadMs
            var dy = vy * leadMs
            val dist = hypot(dx, dy)
            val cap = maxLeadPx.coerceAtLeast(100).toDouble()
            if (dist > cap && dist > 1e-6) {
                val ratio = cap / dist
                dx *= ratio
                dy *= ratio
            }
            val px = (curX + dx.roundToInt()).coerceIn(1, (sw - 2).coerceAtLeast(1))
            val py = (curY + dy.roundToInt()).coerceIn(1, (sh - 2).coerceAtLeast(1))
            return px to py
        }

        suspend fun performInteraction(aimX: Int, aimY: Int, frameW: Int, frameH: Int, hit: TrackHit): Boolean {
            val liveW = runtime.screenWidth.coerceAtLeast(4)
            val liveH = runtime.screenHeight.coerceAtLeast(4)
            val clickTransform = scaledTransform(macro, liveW, liveH)
            val (liveAimX, liveAimY) = mapFramePointToLive(aimX, aimY, frameW, frameH, liveW, liveH)
            val (ox, oy) = clickTransform.scaleDelta(action.offsetX, action.offsetY)
            val gx = (liveAimX + ox).coerceIn(1, (liveW - 2).coerceAtLeast(1))
            val gy = (liveAimY + oy).coerceIn(1, (liveH - 2).coerceAtLeast(1))
            val pct = (hit.match.score * 100).toInt()
            val modeTag = when {
                action.trackAnyMotion -> " [bebas warna]"
                hit.viaHybrid -> " [warna+gerak]"
                else -> ""
            }
            val leadTag = if (aimX != hit.match.centerX || aimY != hit.match.centerY) " (prediksi)" else ""
            val ok = when (action.interactionMode) {
                TrackInteractionMode.TAP_ONCE,
                TrackInteractionMode.TAP_CONTINUOUS -> {
                    val tapDur = action.tapDurationMs.coerceIn(20L, 400L)
                    runtime.log(LogLevel.ACTION, "Kejar '${hit.label}' $pct%$modeTag → Tap ($gx,$gy)$leadTag")
                    guardedClick(macro, gx, gy, tapDur, label = hit.label)
                }
                TrackInteractionMode.DRAG_TO_POINT -> {
                    val (destX, destY) = clickTransform.scalePoint(action.targetX, action.targetY)
                    val cx = destX.coerceIn(1, (liveW - 2).coerceAtLeast(1))
                    val cy = destY.coerceIn(1, (liveH - 2).coerceAtLeast(1))
                    val dur = action.dragDurationMs.coerceIn(60L, 5000L)
                    runtime.log(LogLevel.ACTION, "Kejar '${hit.label}' $pct%$modeTag → Drag ($gx,$gy)→($cx,$cy) ${dur}ms$leadTag")
                    humanizedSwipe(macro, gx, gy, cx, cy, dur, label = hit.label)
                }
                TrackInteractionMode.DRAG_BY_OFFSET -> {
                    val (ddx, ddy) = clickTransform.scaleDelta(action.dragOffsetX, action.dragOffsetY)
                    val cx = (gx + ddx).coerceIn(1, (liveW - 2).coerceAtLeast(1))
                    val cy = (gy + ddy).coerceIn(1, (liveH - 2).coerceAtLeast(1))
                    val dur = action.dragDurationMs.coerceIn(60L, 5000L)
                    runtime.log(LogLevel.ACTION, "Kejar '${hit.label}' $pct%$modeTag → Drag ($gx,$gy)→($cx,$cy) ${dur}ms$leadTag")
                    humanizedSwipe(macro, gx, gy, cx, cy, dur, label = hit.label)
                }
                TrackInteractionMode.DRAG_FROM_POINT_TO_OBJECT -> {
                    val (sx, sy) = clickTransform.scalePoint(action.targetX, action.targetY)
                    val cx = sx.coerceIn(1, (liveW - 2).coerceAtLeast(1))
                    val cy = sy.coerceIn(1, (liveH - 2).coerceAtLeast(1))
                    val dur = action.dragDurationMs.coerceIn(60L, 5000L)
                    runtime.log(LogLevel.ACTION, "Kejar '${hit.label}' $pct%$modeTag → Drag ($cx,$cy)→($gx,$gy) ${dur}ms$leadTag")
                    humanizedSwipe(macro, cx, cy, gx, gy, dur, label = hit.label)
                }
            }
            if (ok) {
                runtime.onActionExecuted()
                markProgress()
            }
            return ok
        }

        runtime.setTrackingBoost(true)
        try {
            // Phase 1: Initial object acquisition (with frame-to-frame motion diff)
            val deadline = runtime.nowMs() + action.timeoutMs.coerceAtLeast(0L)
            var firstHit: TrackHit? = null
            var firstHitTime = 0L
            var firstFrameW = runtime.screenWidth
            var firstFrameH = runtime.screenHeight
            var prevFrame: Frame? = null
            var livePatch: MovingObjectTracker.LiveTrackPatch? = null
            val canWaitForMotion = action.prioritizeMotion && action.timeoutMs >= pollMs * 2L

            while (!runtime.isStopped()) {
                runtime.waitIfPaused()
                checkStuckRecovery(macro, startedAt, maxDurationMs, depth)?.let { return it }
                val frame = runtime.captureFrame()
                if (frame != null) {
                    sawFrame = true
                    firstFrameW = frame.width
                    firstFrameH = frame.height
                    val hit = locateInFrame(
                        frame = frame,
                        prevFrame = prevFrame,
                        lastPos = null,
                        predictedPos = null,
                        radiusMultiplier = 1.0,
                        livePatch = null,
                        allowMultiScale = true,
                        preferWaitForMotion = canWaitForMotion
                    )
                    prevFrame = frame
                    if (hit != null) {
                        firstHit = hit
                        firstHitTime = runtime.nowMs()
                        livePatch = updateLivePatch(frame, hit, livePatch)
                        break
                    }
                }
                if (runtime.nowMs() >= deadline) break
                runtime.sleep(pollMs)
            }

            val acquired = firstHit
            if (acquired == null) {
                val reqPct = (threshold * 100).toInt()
                val maxPct = (bestScore * 100).toInt()
                if (!sawFrame) {
                    runtime.log(LogLevel.WARN, "Kejar Objek '$displayTargetName' gagal: Tangkap Layar belum aktif.")
                } else if (action.trackAnyMotion) {
                    runtime.log(LogLevel.IMAGE, "Belum ada pasukan/objek bergerak terdeteksi di area lacak.")
                } else {
                    runtime.log(LogLevel.IMAGE, "Objek '$displayTargetName' tidak ditemukan (maks $maxPct% < $reqPct%).")
                }
                return handleBranch(
                    action.elseActions, action.notFound, macro, startedAt, maxDurationMs, depth,
                    targetBranchId = action.notFoundBranchId
                )
            }

            val leadMs = action.leadPredictionMs.coerceIn(0L, 400L)
            val initTransform = scaledTransform(macro, firstFrameW, firstFrameH)
            val maxLeadPx = max(140, initTransform.scaleDistance(action.trackRadiusPx.coerceIn(60, 1200)))

            // Phase 2: Optional 2nd frame sample to measure live velocity (vx, vy) for lead prediction
            var curHit = acquired
            var curTime = firstHitTime
            var vx = 0.0
            var vy = 0.0
            var curW = firstFrameW
            var curH = firstFrameH

            if (leadMs > 0L && !runtime.isStopped()) {
                runtime.sleep(pollMs)
                if (!runtime.isStopped()) {
                    runtime.waitIfPaused()
                    val frame2 = runtime.captureFrame()
                    if (frame2 != null) {
                        val hit2 = locateInFrame(
                            frame = frame2,
                            prevFrame = prevFrame,
                            lastPos = acquired.match.centerX to acquired.match.centerY,
                            predictedPos = null,
                            radiusMultiplier = 1.15,
                            livePatch = livePatch,
                            allowMultiScale = false,
                            preferWaitForMotion = false
                        )
                        prevFrame = frame2
                        if (hit2 != null) {
                            val t2 = runtime.nowMs()
                            val dt = t2 - firstHitTime
                            if (dt in 15L..550L) {
                                vx = (hit2.match.centerX - acquired.match.centerX).toDouble() / dt.toDouble()
                                vy = (hit2.match.centerY - acquired.match.centerY).toDouble() / dt.toDouble()
                            }
                            curHit = hit2
                            curTime = t2
                            curW = frame2.width
                            curH = frame2.height
                            livePatch = updateLivePatch(frame2, hit2, livePatch)
                        }
                    }
                }
            }

            if (action.interactionMode != TrackInteractionMode.TAP_CONTINUOUS) {
                val (aimX, aimY) = predictAim(curHit.match.centerX, curHit.match.centerY, vx, vy, leadMs, maxLeadPx, curW, curH)
                val pct = (curHit.match.score * 100).toInt()
                runtime.onMatchFound(curHit.match, "🎯 ${curHit.label} $pct%")
                markProgress()
                performInteraction(aimX, aimY, curW, curH, curHit)
            } else {
                // Continuous predictive chase-and-tap loop until the moving troop disappears or maxTrackDurationMs expires
                val trackDeadline = runtime.nowMs() + action.maxTrackDurationMs.coerceIn(300L, 300_000L)
                val repeatInterval = action.repeatIntervalMs.coerceIn(40L, 5000L)
                val lostGraceMs = max(900L, repeatInterval * 4L).coerceAtMost(3000L)
                var prevX = curHit.match.centerX
                var prevY = curHit.match.centerY
                var prevT = curTime
                var lastSeenMs = curTime
                var lastActionMs = Long.MIN_VALUE / 2
                var chaseCount = 0
                var missedFrames = 0

                // Fire first tap immediately on the acquired (and velocity-predicted) object
                val (initAimX, initAimY) = predictAim(prevX, prevY, vx, vy, leadMs, maxLeadPx, curW, curH)
                runtime.onMatchFound(curHit.match, "🎯 ${curHit.label} ${(curHit.match.score * 100).toInt()}%")
                if (performInteraction(initAimX, initAimY, curW, curH, curHit)) {
                    chaseCount++
                    lastActionMs = runtime.nowMs()
                }

                while (!runtime.isStopped() && runtime.nowMs() < trackDeadline) {
                    runtime.waitIfPaused()
                    checkStuckRecovery(macro, startedAt, maxDurationMs, depth)?.let { return it }
                    runtime.sleep(pollMs)
                    if (runtime.isStopped()) break

                    val frame = runtime.captureFrame() ?: continue
                    val now = runtime.nowMs()
                    val dtPred = (now - prevT).coerceIn(0L, 450L)
                    val predPos = if (dtPred > 0L && (abs(vx) > 0.01 || abs(vy) > 0.01)) {
                        predictAim(prevX, prevY, vx, vy, dtPred, maxLeadPx, frame.width, frame.height)
                    } else {
                        prevX to prevY
                    }
                    val radiusMul = (1.0 + missedFrames * 0.45).coerceAtMost(2.8)
                    val hit = locateInFrame(
                        frame = frame,
                        prevFrame = prevFrame,
                        lastPos = prevX to prevY,
                        predictedPos = predPos,
                        radiusMultiplier = radiusMul,
                        livePatch = livePatch,
                        allowMultiScale = missedFrames >= 3,
                        preferWaitForMotion = false
                    )
                    prevFrame = frame
                    if (hit != null) {
                        val dt = now - prevT
                        if (dt in 15L..700L) {
                            val instVx = (hit.match.centerX - prevX).toDouble() / dt.toDouble()
                            val instVy = (hit.match.centerY - prevY).toDouble() / dt.toDouble()
                            vx = vx * 0.35 + instVx * 0.65
                            vy = vy * 0.35 + instVy * 0.65
                        } else if (dt > 700L) {
                            vx = 0.0
                            vy = 0.0
                        }
                        prevX = hit.match.centerX
                        prevY = hit.match.centerY
                        prevT = now
                        lastSeenMs = now
                        missedFrames = 0
                        livePatch = updateLivePatch(frame, hit, livePatch)
                        runtime.onMatchFound(hit.match, "🎯 ${hit.label} ${(hit.match.score * 100).toInt()}%")
                        if (now - lastActionMs >= repeatInterval) {
                            val (aimX, aimY) = predictAim(prevX, prevY, vx, vy, leadMs, maxLeadPx, frame.width, frame.height)
                            if (performInteraction(aimX, aimY, frame.width, frame.height, hit)) {
                                chaseCount++
                                lastActionMs = runtime.nowMs()
                            }
                        }
                    } else {
                        missedFrames++
                        if (now - lastSeenMs >= lostGraceMs) {
                            runtime.log(LogLevel.IMAGE, "Kejar Objek '$displayTargetName' selesai: objek hilang setelah $chaseCount× aksi.")
                            break
                        }
                    }
                }
            }

            return handleBranch(
                action.thenActions, action.foundMode, macro, startedAt, maxDurationMs, depth,
                targetBranchId = action.foundBranchId
            )
        } finally {
            runtime.setTrackingBoost(false)
        }
    }

    private suspend fun executeColorAction(
        action: ColorAction,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        val transform = scaledTransform(macro, runtime.screenWidth, runtime.screenHeight)
        val (sx, sy) = transform.scalePoint(action.x, action.y)
        val deadline = runtime.nowMs() + action.timeoutMs.coerceAtLeast(0L)
        var matched = false
        var lastArgb: Int? = null
        while (!runtime.isStopped()) {
            runtime.waitIfPaused()
            checkStuckRecovery(macro, startedAt, maxDurationMs, depth)?.let { return it }
            val argb = runtime.samplePixelArgb(sx, sy)
            if (argb != null) lastArgb = argb
            if (argb != null && ColorUtil.matches(argb, action.color, action.tolerance)) {
                matched = true
                break
            }
            if (runtime.nowMs() >= deadline) break
            runtime.sleep(100L)
        }

        if (runtime.isVisualDebugEnabled()) {
            runtime.onVisualDebug(
                VisualDebugEvent.ColorCheck(
                    x = sx,
                    y = sy,
                    matched = matched,
                    actualHex = lastArgb?.let { ColorUtil.toHex(it) } ?: "------",
                    targetHex = action.color
                )
            )
        }

        if (matched) {
            runtime.log(LogLevel.COLOR, "Warna ${action.color} cocok di ($sx,$sy)")
            markProgress()
            if (action.clickOnFound) {
                if (guardedClick(macro, sx, sy, 50L, label = "Warna ${action.color}")) runtime.onActionExecuted()
            }
            return handleBranch(
                action.thenActions, action.foundMode, macro, startedAt, maxDurationMs, depth,
                targetBranchId = action.foundBranchId
            )
        } else {
            val actualTag = lastArgb?.let { " (terbaca ${ColorUtil.toHex(it)} di $sx,$sy)" } ?: " (tangkap layar belum aktif)"
            runtime.log(LogLevel.COLOR, "Warna ${action.color} tidak cocok$actualTag.")
            return handleBranch(
                action.elseActions, action.notFound, macro, startedAt, maxDurationMs, depth,
                targetBranchId = action.notFoundBranchId
            )
        }
    }

    private suspend fun executeTextAction(
        action: TextAction,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        val liveW = runtime.screenWidth.coerceAtLeast(4)
        val liveH = runtime.screenHeight.coerceAtLeast(4)
        val transform = scaledTransform(macro, liveW, liveH)
        val activeCal = activeCalibrationFor(macro, action)
        val calSpec = activeCal?.first
        val calOverride = activeCal?.second
        val effectiveAction = if (action.compareMode.isNumeric && calSpec?.allowEditNumber == true && calOverride?.targetNumber != null) {
            action.copy(targetNumber = calOverride.targetNumber)
        } else {
            action
        }
        val scaledRegion = if (calSpec?.allowAdjustRegion == true && calOverride != null && calOverride.hasRegionOverride()) {
            calOverride.scaledRegionFor(liveW, liveH)
        } else {
            effectiveAction.region?.let { transform.scaleRegion(it) }
        }
        val deadline = runtime.nowMs() + effectiveAction.timeoutMs.coerceAtLeast(0L)
        var lastOutcome = TextConditionEvaluator.evaluate(effectiveAction, emptyList())
        var lastBlocks: List<OcrBlock> = emptyList()
        var sawBlocks = false

        fun updateBestOutcome(candidate: com.example.vision.TextMatchOutcome) {
            if (candidate.matched) {
                lastOutcome = candidate
            } else if (candidate.allNumbers.isNotEmpty() || (!lastOutcome.allNumbers.isNotEmpty() && candidate.allText.isNotBlank())) {
                lastOutcome = candidate
            } else if (lastOutcome.allText.isBlank()) {
                lastOutcome = candidate
            }
        }

        var lastTextBannedFrame: Frame? = null
        var verifiedSafeTextBlock = false
        val isNumericMode = effectiveAction.compareMode.isNumeric
        var lastStableMismatchNumbers: List<Double>? = null
        var stableMismatchStreak = 0

        while (!runtime.isStopped()) {
            runtime.waitIfPaused()
            checkStuckRecovery(macro, startedAt, maxDurationMs, depth)?.let { return it }

            val globalGuard = if (effectiveAction.clickOnFound) activeBannedGuardMacro(macro) else null
            var lazyBannedFrame: Frame? = null
            var capturedForBan = false
            fun getBannedFrame(): Frame? {
                if (!capturedForBan) {
                    capturedForBan = true
                    lazyBannedFrame = runtime.captureFrame()
                }
                return lazyBannedFrame
            }
            if (globalGuard != null && globalGuard.bannedMode == BannedImageMode.BLOCK_IF_PRESENT) {
                val bf = getBannedFrame()
                if (bf != null && detectFirstGlobalBannedPresence(globalGuard, bf) != null) {
                    if (runtime.nowMs() >= deadline) break
                    runtime.sleep(150L)
                    continue
                }
            }

            fun filterSafeBlocks(blocks: List<OcrBlock>): List<OcrBlock> {
                if (globalGuard == null || globalGuard.bannedMode != BannedImageMode.AVOID_MATCH_AREA || blocks.isEmpty()) return blocks
                val bf = getBannedFrame() ?: return blocks
                val fw = bf.width.coerceAtLeast(1)
                val fh = bf.height.coerceAtLeast(1)
                return blocks.filter { blk ->
                    val bx = if (fw != liveW) ((blk.left.toLong() * fw) / liveW).toInt() else blk.left
                    val by = if (fh != liveH) ((blk.top.toLong() * fh) / liveH).toInt() else blk.top
                    val bw = if (fw != liveW) ((blk.width.toLong() * fw) / liveW).toInt().coerceAtLeast(1) else blk.width
                    val bh = if (fh != liveH) ((blk.height.toLong() * fh) / liveH).toInt().coerceAtLeast(1) else blk.height
                    detectGlobalBannedHitNearArea(globalGuard, bf, bx, by, bx + bw, by + bh) == null
                }
            }

            val fastBlocks = filterSafeBlocks(
                runtime.recognizeText(scaledRegion, enhanced = false, numericHint = isNumericMode)
            )
            if (fastBlocks.isNotEmpty()) {
                sawBlocks = true
                lastBlocks = fastBlocks
            }
            val fastOutcome = TextConditionEvaluator.evaluate(effectiveAction, fastBlocks)
            updateBestOutcome(fastOutcome)
            if (fastOutcome.matched) {
                lastTextBannedFrame = lazyBannedFrame
                verifiedSafeTextBlock = globalGuard != null && lazyBannedFrame != null && fastOutcome.matchedBlock != null
                break
            }

            var iterOutcome = fastOutcome

            // Only run enhanced contrast OCR if fast RGB pass produced no clear high-confidence read.
            // When fast RGB already cleanly read a non-matching number (e.g. "120 000" for "> 500 000"),
            // running binarized OCR wastes 200-400ms AND risks turning adjacent icons into fake numbers.
            val shouldRunEnhanced = when {
                fastBlocks.isEmpty() -> true
                isNumericMode -> fastOutcome.allNumbers.isEmpty() || fastOutcome.bestConfidence < 0.72f
                else -> fastOutcome.bestConfidence < 0.75f || fastOutcome.allText.length < effectiveAction.query.trim().length
            }
            if (shouldRunEnhanced) {
                val enhancedBlocks = filterSafeBlocks(
                    runtime.recognizeText(scaledRegion, enhanced = true, numericHint = isNumericMode)
                )
                if (enhancedBlocks.isNotEmpty()) {
                    sawBlocks = true
                    // Evaluate enhanced blocks cleanly on their own so contrast noise cannot merge into fast reads
                    val enhOutcome = TextConditionEvaluator.evaluate(effectiveAction, enhancedBlocks)
                    if (enhOutcome.matched || enhOutcome.allNumbers.isNotEmpty() || fastBlocks.isEmpty()) {
                        lastBlocks = enhancedBlocks
                        iterOutcome = enhOutcome
                    }
                    updateBestOutcome(enhOutcome)
                    if (enhOutcome.matched) {
                        lastTextBannedFrame = lazyBannedFrame
                        verifiedSafeTextBlock = globalGuard != null && lazyBannedFrame != null && enhOutcome.matchedBlock != null
                        break
                    }
                }
            }

            if (runtime.nowMs() >= deadline) break

            // Fast-exit when a clear, stable non-matching number is already displayed on screen
            // (avoids stalling for the entire 3000ms timeout on static non-target numbers).
            if (isNumericMode && effectiveAction.fastExitOnMismatch) {
                val readNums = iterOutcome.allNumbers
                if (readNums.isNotEmpty() && iterOutcome.bestConfidence >= 0.70f) {
                    if (readNums == lastStableMismatchNumbers) {
                        stableMismatchStreak++
                    } else {
                        lastStableMismatchNumbers = readNums
                        stableMismatchStreak = 1
                    }
                    if (stableMismatchStreak >= 2) break
                    runtime.sleep(85L)
                    continue
                } else {
                    lastStableMismatchNumbers = null
                    stableMismatchStreak = 0
                }
            }

            runtime.sleep(100L)
        }

        if (runtime.isVisualDebugEnabled()) {
            val preview = when {
                lastOutcome.matched && effectiveAction.compareMode.isNumeric && lastOutcome.parsedNumber != null ->
                    formatPlainNumber(lastOutcome.parsedNumber!!)
                lastOutcome.matched -> lastOutcome.matchedText.take(28)
                else -> lastOutcome.allText.take(28).ifBlank { "(kosong)" }
            }
            val label = if (effectiveAction.compareMode.isNumeric) {
                "OCR ${effectiveAction.compareMode.shortLabel} ${formatPlainNumber(effectiveAction.targetNumber)}"
            } else {
                "OCR '${effectiveAction.query.take(16)}'"
            }
            runtime.onVisualDebug(
                VisualDebugEvent.OcrCheck(
                    label = label,
                    matched = lastOutcome.matched,
                    readPreview = preview,
                    region = scaledRegion,
                    blocks = lastBlocks
                )
            )
        }

        if (lastOutcome.matched) {
            val detail = if (effectiveAction.compareMode.isNumeric && lastOutcome.parsedNumber != null) {
                val pStr = formatPlainNumber(lastOutcome.parsedNumber!!)
                val tStr = formatPlainNumber(effectiveAction.targetNumber)
                "nilai=$pStr (${effectiveAction.compareMode.shortLabel} $tStr)"
            } else {
                "\"${lastOutcome.matchedText}\""
            }
            runtime.log(LogLevel.INFO, "Teks/Nilai cocok: $detail")
            lastOutcome.matchedBlock?.let { blk ->
                runtime.onMatchFound(
                    MatchResult(blk.left, blk.top, blk.width, blk.height, 1.0),
                    detail.take(28)
                )
            }
            markProgress()
            if (effectiveAction.clickOnFound) {
                val cx = lastOutcome.matchedBlock?.centerX
                    ?: scaledRegion?.let { it.left + it.width / 2 }
                    ?: (liveW / 2)
                val cy = lastOutcome.matchedBlock?.centerY
                    ?: scaledRegion?.let { it.top + it.height / 2 }
                    ?: (liveH / 2)
                if (guardedClick(
                        macro = macro,
                        x = cx,
                        y = cy,
                        durationMs = 80L,
                        label = "OCR",
                        skipPreClickBannedCheck = verifiedSafeTextBlock && !hasClickJitter(macro),
                        preCapturedFrame = lastTextBannedFrame
                    )
                ) runtime.onActionExecuted()
            }
            return handleBranch(
                effectiveAction.thenActions, effectiveAction.foundMode, macro, startedAt, maxDurationMs, depth,
                targetBranchId = effectiveAction.foundBranchId
            )
        } else {
            val readInfo = when {
                !sawBlocks -> "tidak ada teks terbaca (pastikan area baca menutupi teks/angka)"
                effectiveAction.compareMode.isNumeric -> {
                    val numsStr = lastOutcome.allNumbers.take(5).map { formatPlainNumber(it) }
                    val tStr = formatPlainNumber(effectiveAction.targetNumber)
                    "terbaca=\"${lastOutcome.allText.take(36)}\", angka=$numsStr, syarat ${effectiveAction.compareMode.shortLabel} $tStr"
                }
                else -> "terbaca=\"${lastOutcome.allText.take(40)}\""
            }
            runtime.log(LogLevel.INFO, "Teks/Nilai belum cocok ($readInfo).")
            return handleBranch(
                effectiveAction.elseActions, effectiveAction.notFound, macro, startedAt, maxDurationMs, depth,
                targetBranchId = effectiveAction.notFoundBranchId
            )
        }
    }

    /** Returns the active macro carrying an enabled always-on Banned Image/Color Guard (local macro or root active macro). */
    private fun activeBannedGuardMacro(macro: Macro): Macro? {
        fun hasGuard(m: Macro): Boolean =
            m.bannedGuardEnabled && (
                m.bannedImages.any { it.isNotBlank() } ||
                    m.bannedColors.any { ColorUtil.parseHex(it.colorHex) != null }
                )
        return when {
            hasGuard(macro) -> macro
            rootWatchdogMacro?.let(::hasGuard) == true -> rootWatchdogMacro
            else -> null
        }
    }

    /** Detected banned image or color bounding box paired with its effective avoidance radius (in frame pixels). */
    private data class BannedZone(
        val imageName: String,
        val box: MatchResult,
        val avoidRadiusPx: Int
    )

    private fun hasClickJitter(macro: Macro): Boolean =
        macro.jitterPx > 0 || macro.humanizer.effective().gaussianClickRadiusPx > 0

    private fun bannedGuardCacheKey(guardMacro: Macro): String {
        val colorKey = if (guardMacro.bannedColors.isEmpty()) "" else guardMacro.bannedColors.joinToString(";") {
            "${it.colorHex}:${it.sampleX},${it.sampleY}:${it.tolerance}:${it.matchSamplePointOnly}"
        }
        return "${guardMacro.id}|${guardMacro.bannedThreshold}|${guardMacro.bannedAvoidRadiusPx}|${guardMacro.bannedImages.joinToString(",")}|$colorKey"
    }

    private fun matchesRgb(argb: Int, tr: Int, tg: Int, tb: Int, tol: Int): Boolean =
        abs(((argb shr 16) and 0xFF) - tr) <= tol &&
            abs(((argb shr 8) and 0xFF) - tg) <= tol &&
            abs((argb and 0xFF) - tb) <= tol

    /** Verifies a matching pixel is part of a real colored feature (not 1px noise) via its 3x3 neighborhood. */
    private fun isConfirmedColorCluster(
        frame: Frame,
        cx: Int,
        cy: Int,
        tr: Int,
        tg: Int,
        tb: Int,
        tol: Int,
        minPixels: Int = 4
    ): Boolean {
        val pixels = frame.pixels
        val fw = frame.width
        val fh = frame.height
        val y0 = (cy - 1).coerceAtLeast(0)
        val y1 = (cy + 1).coerceAtMost(fh - 1)
        val x0 = (cx - 1).coerceAtLeast(0)
        val x1 = (cx + 1).coerceAtMost(fw - 1)
        var count = 0
        for (y in y0..y1) {
            val rowOff = y * fw
            for (x in x0..x1) {
                if (matchesRgb(pixels[rowOff + x], tr, tg, tb, tol)) {
                    count++
                    if (count >= minPixels) return true
                }
            }
        }
        return false
    }

    /** Estimates the tight bounding box of the contiguous banned-color patch around ([hx], [hy]) in < 0.01ms. */
    private fun estimateColorBlobBox(
        frame: Frame,
        hx: Int,
        hy: Int,
        tr: Int,
        tg: Int,
        tb: Int,
        tol: Int,
        maxExpandPx: Int = 56
    ): MatchResult {
        val pixels = frame.pixels
        val fw = frame.width
        val fh = frame.height
        val maxGap = 3

        var bx0 = hx
        var gap = 0
        val leftLimit = (hx - maxExpandPx).coerceAtLeast(0)
        var x = hx - 1
        while (x >= leftLimit) {
            if (matchesRgb(pixels[hy * fw + x], tr, tg, tb, tol)) {
                bx0 = x
                gap = 0
            } else if (++gap > maxGap) break
            x--
        }

        var bx1 = hx
        gap = 0
        val rightLimit = (hx + maxExpandPx).coerceAtMost(fw - 1)
        x = hx + 1
        while (x <= rightLimit) {
            if (matchesRgb(pixels[hy * fw + x], tr, tg, tb, tol)) {
                bx1 = x
                gap = 0
            } else if (++gap > maxGap) break
            x++
        }

        val xStep = ((bx1 - bx0) / 8).coerceAtLeast(1)
        fun rowHasMatch(ry: Int): Boolean {
            val rowOff = ry * fw
            var rx = bx0
            while (rx <= bx1) {
                if (matchesRgb(pixels[rowOff + rx], tr, tg, tb, tol)) return true
                rx += xStep
            }
            return matchesRgb(pixels[rowOff + bx1], tr, tg, tb, tol)
        }

        var by0 = hy
        gap = 0
        val topLimit = (hy - maxExpandPx).coerceAtLeast(0)
        var y = hy - 1
        while (y >= topLimit) {
            if (rowHasMatch(y)) {
                by0 = y
                gap = 0
            } else if (++gap > maxGap) break
            y--
        }

        var by1 = hy
        gap = 0
        val bottomLimit = (hy + maxExpandPx).coerceAtMost(fh - 1)
        y = hy + 1
        while (y <= bottomLimit) {
            if (rowHasMatch(y)) {
                by1 = y
                gap = 0
            } else if (++gap > maxGap) break
            y++
        }

        val w = (bx1 - bx0 + 1).coerceAtLeast(4).coerceAtMost(fw - bx0)
        val h = (by1 - by0 + 1).coerceAtLeast(4).coerceAtMost(fh - by0)
        return MatchResult(bx0, by0, w, h, 1.0)
    }

    /** Checks whether a sampled screen coordinate ([sx], [sy]) currently displays target RGB within tolerance. */
    private fun matchesAtSamplePoint(frame: Frame, sx: Int, sy: Int, tr: Int, tg: Int, tb: Int, tol: Int): Boolean {
        val fx = sx.coerceIn(0, frame.width - 1)
        val fy = sy.coerceIn(0, frame.height - 1)
        if (matchesRgb(frame.pixels[fy * frame.width + fx], tr, tg, tb, tol)) return true
        // Resilience for ±1px rounding when scaling across different screen resolutions:
        return isConfirmedColorCluster(frame, fx, fy, tr, tg, tb, tol, minPixels = 2)
    }

    /**
     * Sub-millisecond presence check for [BannedColor] entries in [BannedImageMode.BLOCK_IF_PRESENT] mode:
     * - If `matchSamplePointOnly` is true (with valid sample coords), probes ONLY that exact scaled point (< 0.001ms).
     * - Otherwise scans [region] (or full frame) on a fast coarse stride with 3x3 cluster confirmation (~0.4ms on 1080x2400).
     */
    private fun detectBannedColorPresence(
        colors: List<BannedColor>,
        frame: Frame,
        transform: ResolutionScaler.ScreenTransform,
        avoidPx: Int,
        region: Region? = null
    ): BannedZone? {
        if (colors.isEmpty()) return null
        val pixels = frame.pixels
        val fw = frame.width
        val fh = frame.height
        val rL = (region?.left ?: 0).coerceIn(0, fw - 1)
        val rT = (region?.top ?: 0).coerceIn(0, fh - 1)
        val rR = (region?.right ?: fw).coerceIn(rL + 1, fw)
        val rB = (region?.bottom ?: fh).coerceIn(rT + 1, fh)
        val rw = rR - rL
        val rh = rB - rT
        val step = max(3, min(rw, rh) / 160)

        for (bc in colors) {
            val target = ColorUtil.parseHex(bc.colorHex) ?: continue
            val tr = (target shr 16) and 0xFF
            val tg = (target shr 8) and 0xFF
            val tb = target and 0xFF
            val tol = bc.tolerance.coerceIn(0, 100)
            val label = "Warna ${bc.displayLabel()}"

            if (bc.matchSamplePointOnly && bc.hasSamplePoint) {
                val (sx, sy) = transform.scalePoint(bc.sampleX, bc.sampleY)
                if (matchesAtSamplePoint(frame, sx, sy, tr, tg, tb, tol)) {
                    val fx = sx.coerceIn(0, fw - 1)
                    val fy = sy.coerceIn(0, fh - 1)
                    val box = MatchResult((fx - 3).coerceAtLeast(0), (fy - 3).coerceAtLeast(0), min(7, fw), min(7, fh), 1.0)
                    return BannedZone(label, box, avoidPx)
                }
                continue
            }

            // Fast first probe at the sampled point if available (common case: color still sits where user sampled it!)
            if (bc.hasSamplePoint) {
                val (sx, sy) = transform.scalePoint(bc.sampleX, bc.sampleY)
                if (sx in rL until rR && sy in rT until rB &&
                    matchesRgb(pixels[sy * fw + sx], tr, tg, tb, tol) &&
                    isConfirmedColorCluster(frame, sx, sy, tr, tg, tb, tol, minPixels = 4)
                ) {
                    return BannedZone(label, estimateColorBlobBox(frame, sx, sy, tr, tg, tb, tol), avoidPx)
                }
            }

            var y = rT
            while (y < rB) {
                val rowOff = y * fw
                var x = rL
                while (x < rR) {
                    if (matchesRgb(pixels[rowOff + x], tr, tg, tb, tol) &&
                        isConfirmedColorCluster(frame, x, y, tr, tg, tb, tol, minPixels = 5)
                    ) {
                        return BannedZone(label, estimateColorBlobBox(frame, x, y, tr, tg, tb, tol), avoidPx)
                    }
                    x += step
                }
                y += step
            }
        }
        return null
    }

    /**
     * Sub-millisecond local-ROI banned color probe around `[minX..maxX, minY..maxY]` expanded by `avoidPx + extraMarginPx`.
     * Runs in ~0.04ms per target/click, enabling zero-lag color avoidance & safe-similar redirection.
     */
    private fun detectBannedColorHitNearArea(
        colors: List<BannedColor>,
        frame: Frame,
        transform: ResolutionScaler.ScreenTransform,
        avoidPx: Int,
        minX: Int,
        minY: Int,
        maxX: Int,
        maxY: Int,
        extraMarginPx: Int = 0
    ): BannedZone? {
        if (colors.isEmpty()) return null
        val pixels = frame.pixels
        val fw = frame.width
        val fh = frame.height
        val r = avoidPx + extraMarginPx
        val x0 = (minX - r).coerceIn(0, fw - 1)
        val y0 = (minY - r).coerceIn(0, fh - 1)
        val x1 = (maxX + r).coerceIn(x0, fw - 1)
        val y1 = (maxY + r).coerceIn(y0, fh - 1)
        val span = max(x1 - x0 + 1, y1 - y0 + 1)
        val step = when {
            span <= 80 -> 2
            span <= 220 -> 3
            else -> 4
        }
        val isSinglePoint = (minX == maxX && minY == maxY)
        val ptX = minX.coerceIn(0, fw - 1)
        val ptY = minY.coerceIn(0, fh - 1)

        for (bc in colors) {
            val target = ColorUtil.parseHex(bc.colorHex) ?: continue
            val tr = (target shr 16) and 0xFF
            val tg = (target shr 8) and 0xFF
            val tb = target and 0xFF
            val tol = bc.tolerance.coerceIn(0, 100)
            val label = "Warna ${bc.displayLabel()}"

            if (bc.matchSamplePointOnly && bc.hasSamplePoint) {
                val (sx, sy) = transform.scalePoint(bc.sampleX, bc.sampleY)
                if (sx in x0..x1 && sy in y0..y1 && matchesAtSamplePoint(frame, sx, sy, tr, tg, tb, tol)) {
                    val fx = sx.coerceIn(0, fw - 1)
                    val fy = sy.coerceIn(0, fh - 1)
                    val box = estimateColorBlobBox(frame, fx, fy, tr, tg, tb, tol)
                    return BannedZone(label, box, avoidPx)
                }
                continue
            }

            // Direct hit check on exact click point first so clicking ON a banned color always bounds the click pixel!
            if (isSinglePoint &&
                matchesRgb(pixels[ptY * fw + ptX], tr, tg, tb, tol) &&
                isConfirmedColorCluster(frame, ptX, ptY, tr, tg, tb, tol, minPixels = 3)
            ) {
                val box = estimateColorBlobBox(frame, ptX, ptY, tr, tg, tb, tol)
                return BannedZone(label, box, avoidPx)
            }

            // Local ROI scan around the target/click box
            var y = y0
            while (y <= y1) {
                val rowOff = y * fw
                var x = x0
                while (x <= x1) {
                    if (matchesRgb(pixels[rowOff + x], tr, tg, tb, tol) &&
                        isConfirmedColorCluster(frame, x, y, tr, tg, tb, tol, minPixels = 4)
                    ) {
                        val box = estimateColorBlobBox(frame, x, y, tr, tg, tb, tol)
                        return BannedZone(label, box, avoidPx)
                    }
                    x += step
                }
                y += step
            }
        }
        return null
    }

    /** Convenience check verifying a [MatchResult] (and optional click offset) against [guardMacro]'s bannedColors. */
    private fun isMatchOrClickBannedByGlobalColors(
        guardMacro: Macro?,
        frame: Frame,
        match: MatchResult,
        clickFrameX: Int?,
        clickFrameY: Int?,
        jitterMarginPx: Int = 0
    ): BannedZone? {
        if (guardMacro == null || guardMacro.bannedColors.isEmpty()) return null
        val gTransform = scaledTransform(guardMacro, frame.width, frame.height)
        val gAvoidPx = gTransform.scaleDistance(guardMacro.bannedAvoidRadiusPx.coerceAtLeast(0))
        val boxHit = detectBannedColorHitNearArea(
            guardMacro.bannedColors, frame, gTransform, gAvoidPx,
            match.x, match.y, match.x + match.width, match.y + match.height
        )
        if (boxHit != null) return boxHit
        if (clickFrameX != null && clickFrameY != null) {
            val clickOutsideOrJitter = jitterMarginPx > 0 ||
                clickFrameX < match.x || clickFrameX > match.x + match.width ||
                clickFrameY < match.y || clickFrameY > match.y + match.height
            if (clickOutsideOrJitter) {
                return detectBannedColorHitNearArea(
                    guardMacro.bannedColors, frame, gTransform, gAvoidPx,
                    clickFrameX, clickFrameY, clickFrameX, clickFrameY,
                    extraMarginPx = jitterMarginPx
                )
            }
        }
        return null
    }

    private fun resolveBannedFastScales(
        guardMacro: Macro,
        guardTransform: ResolutionScaler.ScreenTransform,
        bName: String,
        frameW: Int,
        frameH: Int
    ): List<Pair<Double, Double>> {
        val fastScales = ArrayList<Pair<Double, Double>>(3)
        fun addScale(sx: Double, sy: Double) {
            if (fastScales.none { abs(it.first - sx) < 0.02 && abs(it.second - sy) < 0.02 }) {
                fastScales += sx to sy
            }
        }
        val tplKey = "$bName@${frameW}x${frameH}"
        if (guardMacro.autoScaleResolution) {
            discoveredTemplateScale[tplKey]?.let { addScale(it, it) }
        }
        guardTransform.templateScaleCandidates().forEach { (sx, sy) -> addScale(sx, sy) }
        if (guardMacro.autoScaleResolution) {
            discoveredMacroScale["${guardMacro.id}@${frameW}x${frameH}"]?.let { addScale(it, it) }
        }
        return fastScales
    }

    /**
     * Ultra-fast early-exit presence check for [BannedImageMode.BLOCK_IF_PRESENT]:
     * checks sub-ms banned colors first, then stops on the very first banned image match using single-hit
     * [TemplateMatcher.findWithStats], with O(1) same-frame caching on identical immutable [Frame] snapshots.
     */
    private fun detectFirstGlobalBannedPresence(guardMacro: Macro, frame: Frame): BannedZone? {
        val names = guardMacro.bannedImages.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        val colors = guardMacro.bannedColors
        if (names.isEmpty() && colors.isEmpty()) return null
        val key = bannedGuardCacheKey(guardMacro)
        if (cachedPresenceFrameRef === frame && cachedPresenceGuardKey == key) {
            return cachedPresenceHit
        }
        val guardTransform = scaledTransform(guardMacro, frame.width, frame.height)
        val avoidPx = guardTransform.scaleDistance(guardMacro.bannedAvoidRadiusPx.coerceAtLeast(0))

        var result: BannedZone? = detectBannedColorPresence(colors, frame, guardTransform, avoidPx)
        if (result == null && names.isNotEmpty()) {
            if (cachedBannedFrameRef === frame && cachedBannedGuardKey == key) {
                result = cachedBannedZonesFull.firstOrNull()
            } else {
                val threshold = guardMacro.bannedThreshold.coerceIn(0.45f, 0.99f).toDouble()
                outer@ for (bName in names) {
                    val tpl = runtime.loadTemplate(bName) ?: continue
                    val fastScales = resolveBannedFastScales(guardMacro, guardTransform, bName, frame.width, frame.height)
                    for ((sx, sy) in fastScales) {
                        val cand = tpl.scaled(sx, sy)
                        if (cand.width > frame.width || cand.height > frame.height) continue
                        val hit = TemplateMatcher.findWithStats(frame, cand, threshold).match
                        if (hit != null) {
                            if (guardMacro.autoScaleResolution && abs(sx - sy) < 0.02) {
                                discoveredTemplateScale["$bName@${frame.width}x${frame.height}"] = sx
                            }
                            result = BannedZone(bName, hit, avoidPx)
                            break@outer
                        }
                    }
                }
            }
        }
        cachedPresenceFrameRef = frame
        cachedPresenceGuardKey = key
        cachedPresenceHit = result
        return result
    }

    /**
     * Ultra-fast local-ROI banned probe around an area `[minX..maxX, minY..maxY]` (in frame pixels).
     * Checks sub-ms banned colors first, then scans ONLY the tiny bounding window where a banned template
     * could mathematically overlap the target area expanded by `avoidRadiusPx + extraMarginPx`.
     */
    private fun detectGlobalBannedHitNearArea(
        guardMacro: Macro,
        frame: Frame,
        minX: Int,
        minY: Int,
        maxX: Int,
        maxY: Int,
        extraMarginPx: Int = 0
    ): BannedZone? {
        val guardTransform = scaledTransform(guardMacro, frame.width, frame.height)
        val avoidPx = guardTransform.scaleDistance(guardMacro.bannedAvoidRadiusPx.coerceAtLeast(0))

        // Fast sub-millisecond check for global banned colors first!
        if (guardMacro.bannedColors.isNotEmpty()) {
            val colorHit = detectBannedColorHitNearArea(
                guardMacro.bannedColors, frame, guardTransform, avoidPx,
                minX, minY, maxX, maxY, extraMarginPx
            )
            if (colorHit != null) return colorHit
        }

        val names = guardMacro.bannedImages.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (names.isEmpty()) return null
        val key = bannedGuardCacheKey(guardMacro)
        if (cachedBannedFrameRef === frame && cachedBannedGuardKey == key) {
            for (z in cachedBannedZonesFull) {
                val r = z.avoidRadiusPx + extraMarginPx
                if (minX <= z.box.x + z.box.width + r &&
                    maxX >= z.box.x - r &&
                    minY <= z.box.y + z.box.height + r &&
                    maxY >= z.box.y - r
                ) {
                    return z
                }
            }
            return null
        }
        val r = avoidPx + extraMarginPx
        val threshold = guardMacro.bannedThreshold.coerceIn(0.45f, 0.99f).toDouble()
        for (bName in names) {
            val tpl = runtime.loadTemplate(bName) ?: continue
            val fastScales = resolveBannedFastScales(guardMacro, guardTransform, bName, frame.width, frame.height)
            for ((sx, sy) in fastScales) {
                val cand = tpl.scaled(sx, sy)
                val bw = cand.width
                val bh = cand.height
                if (bw > frame.width || bh > frame.height) continue
                val roiL = (minX - r - bw - 2).coerceIn(0, frame.width)
                val roiT = (minY - r - bh - 2).coerceIn(0, frame.height)
                val roiR = (maxX + r + bw + 2).coerceIn(roiL, frame.width)
                val roiB = (maxY + r + bh + 2).coerceIn(roiT, frame.height)
                if (roiR - roiL < bw || roiB - roiT < bh) continue

                val first = TemplateMatcher.findWithStats(frame, cand, threshold, roiL, roiT, roiR, roiB).match
                if (first != null) {
                    if (guardMacro.autoScaleResolution && abs(sx - sy) < 0.02) {
                        discoveredTemplateScale["$bName@${frame.width}x${frame.height}"] = sx
                    }
                    val overlaps = minX <= first.x + first.width + r &&
                        maxX >= first.x - r &&
                        minY <= first.y + first.height + r &&
                        maxY >= first.y - r
                    if (overlaps) return BannedZone(bName, first, avoidPx)
                    // Rare edge case: best peak inside the small ROI was just outside the corner; check up to 4 hits in the same tiny ROI.
                    val localHits = TemplateMatcher.findAll(frame, cand, threshold, maxResults = 4, roiL, roiT, roiR, roiB)
                    val hit = localHits.firstOrNull { b ->
                        minX <= b.x + b.width + r && maxX >= b.x - r && minY <= b.y + b.height + r && maxY >= b.y - r
                    }
                    if (hit != null) return BannedZone(bName, hit, avoidPx)
                    break
                }
            }
        }
        return null
    }

    /** Ultra-fast local-ROI probe for per-action banned templates around `[minX..maxX, minY..maxY]`. */
    private fun detectTemplateListHitNearArea(
        templates: List<Pair<String, PreparedTemplate>>,
        frame: Frame,
        fastScales: List<Pair<Double, Double>>,
        threshold: Double,
        avoidPx: Int,
        minX: Int,
        minY: Int,
        maxX: Int,
        maxY: Int,
        extraMarginPx: Int = 0
    ): BannedZone? {
        if (templates.isEmpty()) return null
        val r = avoidPx + extraMarginPx
        for ((bName, bTpl) in templates) {
            for ((sx, sy) in fastScales) {
                val cand = bTpl.scaled(sx, sy)
                val bw = cand.width
                val bh = cand.height
                if (bw > frame.width || bh > frame.height) continue
                val roiL = (minX - r - bw - 2).coerceIn(0, frame.width)
                val roiT = (minY - r - bh - 2).coerceIn(0, frame.height)
                val roiR = (maxX + r + bw + 2).coerceIn(roiL, frame.width)
                val roiB = (maxY + r + bh + 2).coerceIn(roiT, frame.height)
                if (roiR - roiL < bw || roiB - roiT < bh) continue
                val first = TemplateMatcher.findWithStats(frame, cand, threshold, roiL, roiT, roiR, roiB).match
                if (first != null) {
                    val overlaps = minX <= first.x + first.width + r &&
                        maxX >= first.x - r &&
                        minY <= first.y + first.height + r &&
                        maxY >= first.y - r
                    if (overlaps) return BannedZone(bName, first, avoidPx)
                    val localHits = TemplateMatcher.findAll(frame, cand, threshold, maxResults = 4, roiL, roiT, roiR, roiB)
                    val hit = localHits.firstOrNull { b ->
                        minX <= b.x + b.width + r && maxX >= b.x - r && minY <= b.y + b.height + r && maxY >= b.y - r
                    }
                    if (hit != null) return BannedZone(bName, hit, avoidPx)
                    break
                }
            }
        }
        return null
    }

    /** Detects all global banned image bounding boxes on [frame] for [guardMacro]. */
    private fun detectGlobalBannedBoxes(
        guardMacro: Macro,
        frame: Frame,
        region: Region? = null
    ): List<Pair<String, MatchResult>> {
        val names = guardMacro.bannedImages.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (names.isEmpty()) return emptyList()
        val guardTransform = scaledTransform(guardMacro, frame.width, frame.height)
        val threshold = guardMacro.bannedThreshold.coerceIn(0.45f, 0.99f).toDouble()
        val found = ArrayList<Pair<String, MatchResult>>()
        for (bName in names) {
            val tpl = runtime.loadTemplate(bName) ?: continue
            val fastScales = resolveBannedFastScales(guardMacro, guardTransform, bName, frame.width, frame.height)
            for ((sx, sy) in fastScales) {
                val cand = tpl.scaled(sx, sy)
                if (cand.width > frame.width || cand.height > frame.height) continue
                val hits = if (region != null && region.width >= cand.width && region.height >= cand.height) {
                    TemplateMatcher.findAll(
                        frame, cand, threshold, maxResults = 16,
                        regionLeft = region.left, regionTop = region.top,
                        regionRight = region.right, regionBottom = region.bottom
                    )
                } else {
                    TemplateMatcher.findAll(frame, cand, threshold, maxResults = 16)
                }
                if (hits.isNotEmpty()) {
                    if (guardMacro.autoScaleResolution && abs(sx - sy) < 0.02) {
                        discoveredTemplateScale["$bName@${frame.width}x${frame.height}"] = sx
                    }
                    hits.forEach { found += bName to it }
                    break
                }
            }
        }
        return found
    }

    /** Detects all global banned zones (box + scaled avoidance radius in frame pixels) on [frame], with same-frame cache. */
    private fun detectGlobalBannedZones(
        guardMacro: Macro,
        frame: Frame,
        region: Region? = null
    ): List<BannedZone> {
        if (region == null) {
            val key = bannedGuardCacheKey(guardMacro)
            if (cachedBannedFrameRef === frame && cachedBannedGuardKey == key) {
                return cachedBannedZonesFull
            }
            val boxes = detectGlobalBannedBoxes(guardMacro, frame, region = null)
            val avoidPx = scaledTransform(guardMacro, frame.width, frame.height)
                .scaleDistance(guardMacro.bannedAvoidRadiusPx.coerceAtLeast(0))
            val result = if (boxes.isEmpty()) emptyList() else boxes.map { (name, box) -> BannedZone(name, box, avoidPx) }
            cachedBannedFrameRef = frame
            cachedBannedGuardKey = key
            cachedBannedZonesFull = result
            return result
        }
        val boxes = detectGlobalBannedBoxes(guardMacro, frame, region)
        if (boxes.isEmpty()) return emptyList()
        val avoidPx = scaledTransform(guardMacro, frame.width, frame.height)
            .scaleDistance(guardMacro.bannedAvoidRadiusPx.coerceAtLeast(0))
        return boxes.map { (name, box) -> BannedZone(name, box, avoidPx) }
    }

    /** Returns the first [BannedZone] whose expanded area covers point ([fx], [fy]) in frame pixels. */
    private fun findPointBannedZone(
        fx: Int,
        fy: Int,
        zones: List<BannedZone>,
        extraMarginPx: Int = 0
    ): BannedZone? {
        for (z in zones) {
            val r = z.avoidRadiusPx + extraMarginPx
            if (fx in (z.box.x - r)..(z.box.x + z.box.width + r) &&
                fy in (z.box.y - r)..(z.box.y + z.box.height + r)
            ) {
                return z
            }
        }
        return null
    }

    /**
     * Returns the first [BannedZone] that either overlaps [match]'s bounding box (expanded by avoidRadius)
     * OR covers the resulting click target ([clickFrameX], [clickFrameY]) with optional [jitterMarginPx].
     */
    private fun findMatchOrClickBannedZone(
        match: MatchResult,
        clickFrameX: Int?,
        clickFrameY: Int?,
        zones: List<BannedZone>,
        jitterMarginPx: Int = 0
    ): BannedZone? {
        for (z in zones) {
            val r = z.avoidRadiusPx
            val b = z.box
            val boxOverlaps = match.x < b.x + b.width + r &&
                match.x + match.width + r > b.x &&
                match.y < b.y + b.height + r &&
                match.y + match.height + r > b.y
            if (boxOverlaps) return z
            if (clickFrameX != null && clickFrameY != null) {
                val cr = r + jitterMarginPx
                if (clickFrameX in (b.x - cr)..(b.x + b.width + cr) &&
                    clickFrameY in (b.y - cr)..(b.y + b.height + cr)
                ) {
                    return z
                }
            }
        }
        return null
    }

    /** Returns true when ([fx], [fy]) lies directly inside any banned image's own bounding box. */
    private fun isPointInsideAnyBannedBox(fx: Int, fy: Int, zones: List<BannedZone>): Boolean =
        zones.any { z ->
            fx in z.box.x until (z.box.x + z.box.width) &&
                fy in z.box.y until (z.box.y + z.box.height)
        }

    private data class SafeRedirectResult(
        val frameX: Int,
        val frameY: Int,
        val score: Double
    )

    /**
     * When a click at ([fx], [fy]) in [frame] falls inside the avoidance halo of a banned image
     * (but NOT directly on the banned image itself), crops the non-banned object around ([fx], [fy])
     * and searches the frame for a visually similar object that is completely safe from all [zones].
     */
    private fun findSafeSimilarClickTarget(
        frame: Frame,
        fx: Int,
        fy: Int,
        zones: List<BannedZone>,
        jitterMarginPx: Int = 0,
        guardMacro: Macro? = null
    ): SafeRedirectResult? {
        if (zones.isEmpty()) return null
        if (fx !in 0 until frame.width || fy !in 0 until frame.height) return null
        // Never redirect when the user/action clicks directly on top of a banned object itself.
        if (isPointInsideAnyBannedBox(fx, fy, zones)) return null

        val half = (min(frame.width, frame.height) * 0.045).roundToInt().coerceIn(12, 32)
        var pLeft = (fx - half).coerceAtLeast(0)
        var pTop = (fy - half).coerceAtLeast(0)
        var pRight = (fx + half).coerceAtMost(frame.width)
        var pBottom = (fy + half).coerceAtMost(frame.height)

        // Trim the local patch against every banned image/color box so banned pixels never pollute the template.
        for (z in zones) {
            val bx0 = (z.box.x - 1).coerceAtLeast(0)
            val by0 = (z.box.y - 1).coerceAtLeast(0)
            val bx1 = (z.box.x + z.box.width + 1).coerceAtMost(frame.width)
            val by1 = (z.box.y + z.box.height + 1).coerceAtMost(frame.height)
            if (pLeft < bx1 && pRight > bx0 && pTop < by1 && pBottom > by0) {
                var bestArea = -1
                var bestL = pLeft
                var bestT = pTop
                var bestR = pRight
                var bestB = pBottom

                fun consider(nl: Int, nt: Int, nr: Int, nb: Int) {
                    if (fx in nl until nr && fy in nt until nb) {
                        val area = (nr - nl) * (nb - nt)
                        if (area > bestArea) {
                            bestArea = area
                            bestL = nl; bestT = nt; bestR = nr; bestB = nb
                        }
                    }
                }
                if (fx < bx0) consider(pLeft, pTop, min(pRight, bx0), pBottom)
                if (fx >= bx1) consider(max(pLeft, bx1), pTop, pRight, pBottom)
                if (fy < by0) consider(pLeft, pTop, pRight, min(pBottom, by0))
                if (fy >= by1) consider(pLeft, max(pTop, by1), pRight, pBottom)
                if (bestArea <= 0) return null
                pLeft = bestL; pTop = bestT; pRight = bestR; pBottom = bestB
            }
        }

        val pw = pRight - pLeft
        val ph = pBottom - pTop
        if (pw < 12 || ph < 12) return null
        if (fx !in pLeft until pRight || fy !in pTop until pBottom) return null

        val patchFrame = frame.crop(pLeft, pTop, pw, ph)
        val n = patchFrame.pixels.size
        if (n <= 0) return null

        // Reject featureless/flat background patches so we never redirect onto random empty space.
        var lumaSum = 0.0
        var lumaSq = 0.0
        var patchR = 0.0
        var patchG = 0.0
        var patchB = 0.0
        for (p in patchFrame.pixels) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val luma = (r * 299 + g * 587 + b * 114) / 1000.0
            lumaSum += luma
            lumaSq += luma * luma
            patchR += r; patchG += g; patchB += b
        }
        val lumaMean = lumaSum / n
        val lumaStd = sqrt(((lumaSq / n) - lumaMean * lumaMean).coerceAtLeast(0.0))
        if (lumaStd < 12.0) return null
        val meanPatchR = patchR / n
        val meanPatchG = patchG / n
        val meanPatchB = patchB / n

        val patchTpl = PreparedTemplate("banned_safe_redirect", patchFrame)
        val candidates = TemplateMatcher.findAll(frame, patchTpl, threshold = 0.84, maxResults = 24)
        if (candidates.isEmpty()) return null

        val relX = fx - pLeft
        val relY = fy - pTop
        for (m in candidates) {
            val candFx = m.x + relX
            val candFy = m.y + relY
            if (candFx !in 0 until frame.width || candFy !in 0 until frame.height) continue
            // Skip the original blocked spot itself.
            if (abs(candFx - fx) < max(4, pw / 2) && abs(candFy - fy) < max(4, ph / 2)) continue
            // Candidate box AND click point (with jitter margin) must be clear of ALL banned zones & banned colors.
            if (findMatchOrClickBannedZone(m, candFx, candFy, zones, jitterMarginPx) != null) continue
            if (isMatchOrClickBannedByGlobalColors(guardMacro, frame, m, candFx, candFy, jitterMarginPx) != null) continue

            // Verify RGB color consistency so grayed/different-colored clones are rejected.
            var candR = 0.0
            var candG = 0.0
            var candB = 0.0
            var madSum = 0.0
            val fw = frame.width
            val fPixels = frame.pixels
            val pPixels = patchFrame.pixels
            for (row in 0 until ph) {
                val fOff = (m.y + row) * fw + m.x
                val pOff = row * pw
                for (col in 0 until pw) {
                    val fp = fPixels[fOff + col]
                    val pp = pPixels[pOff + col]
                    val fr = (fp shr 16) and 0xFF
                    val fg = (fp shr 8) and 0xFF
                    val fb = fp and 0xFF
                    val pr = (pp shr 16) and 0xFF
                    val pg = (pp shr 8) and 0xFF
                    val pb = pp and 0xFF
                    candR += fr; candG += fg; candB += fb
                    madSum += (abs(fr - pr) + abs(fg - pg) + abs(fb - pb)) / 3.0
                }
            }
            val maxMeanDiff = max(
                abs(candR / n - meanPatchR),
                max(abs(candG / n - meanPatchG), abs(candB / n - meanPatchB))
            )
            val rgbMad = madSum / n
            if (maxMeanDiff > 32.0 || rgbMad > 34.0) continue

            return SafeRedirectResult(candFx, candFy, m.score)
        }
        return null
    }

    private data class BannedHit(val imageName: String, val box: MatchResult)

    private data class BannedClickCheck(
        val guard: Macro,
        val frame: Frame,
        val zones: List<BannedZone>,
        val hit: BannedHit
    )

    private fun checkBannedAtClick(
        macro: Macro,
        clickX: Int,
        clickY: Int,
        preCapturedFrame: Frame? = null,
        loadAllZonesOnHit: Boolean = true
    ): BannedClickCheck? {
        val guard = activeBannedGuardMacro(macro) ?: return null
        val frame = preCapturedFrame ?: runtime.captureFrame() ?: return null
        if (guard.bannedMode == BannedImageMode.BLOCK_IF_PRESENT) {
            val first = detectFirstGlobalBannedPresence(guard, frame) ?: return null
            return BannedClickCheck(guard, frame, listOf(first), BannedHit(first.imageName, first.box))
        }
        val sw = runtime.screenWidth.coerceAtLeast(1)
        val sh = runtime.screenHeight.coerceAtLeast(1)
        val fx = if (frame.width != sw) ((clickX.toLong() * frame.width) / sw).toInt() else clickX
        val fy = if (frame.height != sh) ((clickY.toLong() * frame.height) / sh).toInt() else clickY

        // Fast path: check ONLY the tiny local ROI around (fx, fy) — 30x-50x faster on safe clicks!
        val localHit = detectGlobalBannedHitNearArea(guard, frame, fx, fy, fx, fy) ?: return null

        // Slow path runs ONLY when this click actually landed near a banned image/color:
        // collect full-screen banned image zones AND keep localHit (important when localHit is a banned color patch!).
        val allZones = if (loadAllZonesOnHit) {
            val imgZones = detectGlobalBannedZones(guard, frame)
            if (localHit in imgZones) imgZones else imgZones + localHit
        } else {
            listOf(localHit)
        }
        return BannedClickCheck(guard, frame, allZones, BannedHit(localHit.imageName, localHit.box))
    }

    /**
     * Checks the always-active Banned Image & Color Guard before dispatching any click at ([clickX], [clickY]).
     * Returns the matched banned image/color & bounding box if the click must be BLOCKED, or null when safe.
     */
    private fun findBlockingBannedHit(macro: Macro, clickX: Int, clickY: Int): BannedHit? =
        checkBannedAtClick(macro, clickX, clickY, loadAllZonesOnHit = false)?.hit

    /** Safe redirected target in live screen coordinates returned by a caller-provided [safeAlternativeFinder]. */
    private data class SafeScreenTarget(val x: Int, val y: Int, val score: Double = 0.0)

    /**
     * Always-active Humanizer + Banned Guard click wrapper used across all macro actions.
     * Applies Gaussian scatter & natural tap hold duration (when Humanizer is enabled), checks
     * Banned Image & Color Guard using fast local-ROI detection, automatically searches & redirects to
     * a safe similar object outside banned zones in [BannedImageMode.AVOID_MATCH_AREA] mode,
     * emits Live Visual Debug events, and dispatches the tap.
     */
    private suspend fun guardedClick(
        macro: Macro,
        x: Int,
        y: Int,
        durationMs: Long,
        isLongPress: Boolean = false,
        label: String = "",
        skipPreClickBannedCheck: Boolean = false,
        preCapturedFrame: Frame? = null,
        safeAlternativeFinder: ((Frame, List<BannedZone>) -> SafeScreenTarget?)? = null
    ): Boolean {
        val liveW = runtime.screenWidth.coerceAtLeast(4)
        val liveH = runtime.screenHeight.coerceAtLeast(4)
        if (!outOfBoundsClickWarned && (x < 0 || x >= liveW || y < 0 || y >= liveH)) {
            outOfBoundsClickWarned = true
            runtime.log(
                LogLevel.WARN,
                "⚠ Target klik ($x,$y) berada di luar layar ${liveW}×${liveH} dan dijepit ke tepi. Periksa Resolusi Asal (Auto-Scale) atau 🎯 Kalibrasi Perangkat."
            )
        }
        val transform = scaledTransform(macro, liveW, liveH)
        val legacyJitter = transform.scaleDistance(macro.jitterPx)
        val click = humanizer.humanizeClick(
            x = x,
            y = y,
            baseDurationMs = durationMs,
            screenW = liveW,
            screenH = liveH,
            legacyJitterPx = legacyJitter,
            rawConfig = macro.humanizer,
            isLongPress = isLongPress
        )
        var finalX = click.x
        var finalY = click.y
        var check = if (skipPreClickBannedCheck) null else checkBannedAtClick(macro, finalX, finalY, preCapturedFrame = preCapturedFrame)

        // If random humanizer jitter alone pushed an otherwise safe (x, y) into a banned halo,
        // snap back to the safe un-jittered coordinate instead of falsely blocking.
        if (check != null && (finalX != x || finalY != y)) {
            val baseCheck = checkBannedAtClick(macro, x, y, preCapturedFrame = check.frame, loadAllZonesOnHit = false)
            if (baseCheck == null) {
                finalX = x
                finalY = y
                check = null
            }
        }

        if (check != null) {
            var redirected: SafeScreenTarget? = null
            if (check.guard.bannedMode == BannedImageMode.AVOID_MATCH_AREA) {
                val frame = check.frame
                val fx = if (frame.width != liveW) ((finalX.toLong() * frame.width) / liveW).toInt() else finalX
                val fy = if (frame.height != liveH) ((finalY.toLong() * frame.height) / liveH).toInt() else finalY
                val callerAlt = safeAlternativeFinder?.invoke(frame, check.zones)
                if (callerAlt != null) {
                    val afx = if (frame.width != liveW) ((callerAlt.x.toLong() * frame.width) / liveW).toInt() else callerAlt.x
                    val afy = if (frame.height != liveH) ((callerAlt.y.toLong() * frame.height) / liveH).toInt() else callerAlt.y
                    val gTransform = scaledTransform(check.guard, frame.width, frame.height)
                    val gAvoidPx = gTransform.scaleDistance(check.guard.bannedAvoidRadiusPx.coerceAtLeast(0))
                    if (findPointBannedZone(afx, afy, check.zones) == null &&
                        detectBannedColorHitNearArea(check.guard.bannedColors, frame, gTransform, gAvoidPx, afx, afy, afx, afy) == null
                    ) {
                        redirected = callerAlt
                    }
                } else {
                    val jitterFrameMargin = if (frame.width != liveW) {
                        ((legacyJitter.toLong() * frame.width) / liveW).toInt()
                    } else legacyJitter
                    val sim = findSafeSimilarClickTarget(frame, fx, fy, check.zones, jitterFrameMargin, guardMacro = check.guard)
                    if (sim != null) {
                        val sx = if (frame.width != liveW) {
                            ((sim.frameX.toLong() * liveW) / frame.width).toInt().coerceIn(1, liveW - 2)
                        } else sim.frameX.coerceIn(1, liveW - 2)
                        val sy = if (frame.height != liveH) {
                            ((sim.frameY.toLong() * liveH) / frame.height).toInt().coerceIn(1, liveH - 2)
                        } else sim.frameY.coerceIn(1, liveH - 2)
                        if (findPointBannedZone(sim.frameX, sim.frameY, check.zones) == null) {
                            redirected = SafeScreenTarget(sx, sy, sim.score)
                        }
                    }
                }
            }

            if (redirected != null) {
                if (runtime.isVisualDebugEnabled()) {
                    runtime.onVisualDebug(
                        VisualDebugEvent.BannedBlocked(
                            x = finalX,
                            y = finalY,
                            imageName = check.hit.imageName,
                            left = check.hit.box.x,
                            top = check.hit.box.y,
                            right = check.hit.box.x + check.hit.box.width,
                            bottom = check.hit.box.y + check.hit.box.height,
                            redirectedX = redirected.x,
                            redirectedY = redirected.y
                        )
                    )
                }
                val pctTag = if (redirected.score > 0.0) " (${(redirected.score * 100).toInt()}%)" else ""
                runtime.log(
                    LogLevel.INFO,
                    "🔄 Guard Banned ('${check.hit.imageName}'): klik ($finalX, $finalY) dekat objek terlarang → dialihkan ke objek serupa aman di (${redirected.x}, ${redirected.y})$pctTag."
                )
                finalX = redirected.x
                finalY = redirected.y
            } else {
                if (runtime.isVisualDebugEnabled()) {
                    runtime.onVisualDebug(
                        VisualDebugEvent.BannedBlocked(
                            x = finalX,
                            y = finalY,
                            imageName = check.hit.imageName,
                            left = check.hit.box.x,
                            top = check.hit.box.y,
                            right = check.hit.box.x + check.hit.box.width,
                            bottom = check.hit.box.y + check.hit.box.height
                        )
                    )
                }
                val suffix = if (check.guard.bannedMode == BannedImageMode.AVOID_MATCH_AREA) {
                    " (tidak ada objek serupa aman di layar)"
                } else ""
                runtime.log(LogLevel.WARN, "⛔ Klik ($finalX, $finalY) DIBLOKIR oleh Guard Banned Gambar ('${check.hit.imageName}')!$suffix")
                runtime.onBannedBlocked(check.hit.imageName)
                return false
            }
        }
        if (isLongPress) {
            runtime.log(LogLevel.ACTION, "Tahan ($finalX,$finalY) ${click.durationMs}ms")
        } else if (label.startsWith("Klik")) {
            val hTag = if (click.humanized) " [${click.durationMs}ms]" else ""
            runtime.log(LogLevel.ACTION, "$label di ($finalX,$finalY)$hTag")
        }
        if (runtime.isVisualDebugEnabled()) {
            runtime.onVisualDebug(
                VisualDebugEvent.TapPoint(
                    x = finalX,
                    y = finalY,
                    label = label,
                    humanized = click.humanized
                )
            )
        }
        if (singleActionDryRun) {
            runtime.log(LogLevel.INFO, "🧪 [Cek Saja] Titik sentuh ($finalX,$finalY) ditandai tanpa mengetuk.")
            return true
        }
        val ok = runtime.click(finalX, finalY, click.durationMs)
        if (ok) sessionActionsCounter++
        return ok
    }

    /** Humanizer-aware swipe wrapper supporting curved quadratic Bezier arcs and Live Visual Debug telemetry. */
    private suspend fun humanizedSwipe(
        macro: Macro,
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        durationMs: Long,
        label: String = ""
    ): Boolean {
        val liveW = runtime.screenWidth.coerceAtLeast(4)
        val liveH = runtime.screenHeight.coerceAtLeast(4)
        val sw = humanizer.humanizeSwipe(
            x1 = x1,
            y1 = y1,
            x2 = x2,
            y2 = y2,
            baseDurationMs = durationMs,
            screenW = liveW,
            screenH = liveH,
            rawConfig = macro.humanizer
        )
        if (label == "Swipe") {
            val curveTag = if (sw.curved) " [Bezier]" else ""
            runtime.log(LogLevel.ACTION, "Swipe (${sw.x1},${sw.y1}) → (${sw.x2},${sw.y2}) ${sw.durationMs}ms$curveTag")
        }
        if (runtime.isVisualDebugEnabled()) {
            runtime.onVisualDebug(
                VisualDebugEvent.SwipePath(
                    x1 = sw.x1,
                    y1 = sw.y1,
                    cx = sw.cx,
                    cy = sw.cy,
                    x2 = sw.x2,
                    y2 = sw.y2,
                    curved = sw.curved,
                    label = label
                )
            )
        }
        if (singleActionDryRun) {
            runtime.log(LogLevel.INFO, "🧪 [Cek Saja] Jalur swipe (${sw.x1},${sw.y1}) → (${sw.x2},${sw.y2}) ditandai tanpa menggeser.")
            return true
        }
        val ok = if (sw.curved) {
            runtime.swipeCurved(sw.x1, sw.y1, sw.cx, sw.cy, sw.x2, sw.y2, sw.durationMs)
        } else {
            runtime.swipe(sw.x1, sw.y1, sw.x2, sw.y2, sw.durationMs)
        }
        if (ok) sessionActionsCounter++
        return ok
    }

    /** Triggers a natural Humanizer "Human Break" AFK pause when scheduled; updates Watchdog progress so Watchdog never misfires. */
    private suspend fun checkHumanBreak(
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl? {
        if (depth != 0 || inStuckRecovery || inAccountSwitchFlow) return null
        if (nextHumanBreakAtMs <= 0L) return null
        val now = runtime.nowMs()
        if (now < nextHumanBreakAtMs) return null

        val breakDurMs = humanizer.nextBreakDurationMs(macro.humanizer)
        if (breakDurMs <= 0L) {
            nextHumanBreakAtMs = 0L
            return null
        }

        val totalSec = ((breakDurMs + 999L) / 1000L).toInt().coerceAtLeast(1)
        runtime.log(LogLevel.INFO, "☕ Human Break dimulai (${totalSec} dtk) — istirahat alami agar terlihat seperti manusia...")
        runtime.onHumanBreakStarted(totalSec)
        var remMs = breakDurMs
        try {
            while (remMs > 0L && !runtime.isStopped()) {
                runtime.waitIfPaused()
                if (runtime.nowMs() - startedAt >= maxDurationMs) {
                    return FlowControl.STOP_MACRO
                }
                val remSec = ((remMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                runtime.onHumanBreakChanged(remSec)
                val slice = minOf(remMs, 1000L)
                runtime.sleep(slice)
                remMs -= slice
                markProgress()
            }
        } finally {
            runtime.onHumanBreakChanged(0)
        }

        if (runtime.isStopped()) return FlowControl.STOP_MACRO
        val nextInterval = humanizer.nextBreakIntervalMs(macro.humanizer)
        nextHumanBreakAtMs = if (nextInterval > 0L) runtime.nowMs() + nextInterval else 0L
        runtime.log(LogLevel.INFO, "☕ Human Break selesai — melanjutkan macro.")
        markProgress()
        return null
    }

    // ---- Visual Variables & Counters Engine (No-Code) ----

    private fun normalizeVarName(raw: String): String = raw.trim().lowercase()

    private fun activeAccountVarKey(): String = currentAccount?.id?.takeIf { it.isNotBlank() } ?: "_default"

    private fun readVariable(name: String, scope: VariableScope): Double {
        val key = normalizeVarName(name)
        if (key.isBlank()) return 0.0
        return when (scope) {
            VariableScope.SESSION -> sessionVariables[key] ?: 0.0
            VariableScope.PER_ACCOUNT -> accountVariables[activeAccountVarKey()]?.get(key) ?: 0.0
        }
    }

    private fun readAnyVariable(name: String): Double {
        val key = normalizeVarName(name)
        if (key.isBlank()) return 0.0
        return accountVariables[activeAccountVarKey()]?.get(key) ?: sessionVariables[key] ?: 0.0
    }

    private fun writeVariable(name: String, scope: VariableScope, value: Double) {
        val key = normalizeVarName(name)
        if (key.isBlank()) return
        val safe = if (value.isFinite()) value else 0.0
        when (scope) {
            VariableScope.SESSION -> sessionVariables[key] = safe
            VariableScope.PER_ACCOUNT -> accountVariables.getOrPut(activeAccountVarKey()) { LinkedHashMap() }[key] = safe
        }
        publishVariablesSnapshot()
    }

    private fun mergedVariablesSnapshot(): Map<String, Double> {
        val merged = LinkedHashMap<String, Double>(sessionVariables.size + 4)
        merged.putAll(sessionVariables)
        accountVariables[activeAccountVarKey()]?.forEach { (k, v) ->
            val displayKey = if (k in merged) "👤$k" else k
            merged[displayKey] = v
        }
        return merged
    }

    private fun publishVariablesSnapshot() {
        runtime.onVariablesChanged(mergedVariablesSnapshot())
    }

    private suspend fun executeVariableAction(
        action: VariableAction,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        if (action.operation == VariableOperation.RESET_ALL) {
            when (action.scope) {
                VariableScope.SESSION -> sessionVariables.clear()
                VariableScope.PER_ACCOUNT -> accountVariables[activeAccountVarKey()]?.clear()
            }
            publishVariablesSnapshot()
            runtime.log(LogLevel.INFO, "🔄 Semua variabel (${action.scope.shortLabel}) direset ke 0.")
            runtime.onActionExecuted()
            markProgress()
            return FlowControl.NEXT
        }

        val key = normalizeVarName(action.variableName)
        if (key.isBlank()) {
            runtime.log(LogLevel.WARN, "Variabel dilewati: nama variabel masih kosong.")
            return FlowControl.NEXT
        }

        when (action.operation) {
            VariableOperation.SET -> {
                writeVariable(key, action.scope, action.value)
                runtime.log(LogLevel.INFO, "🔢 Variabel '$key' = ${formatPlainNumber(action.value)}")
            }
            VariableOperation.ADD -> {
                val next = readVariable(key, action.scope) + action.value
                writeVariable(key, action.scope, next)
                runtime.log(LogLevel.INFO, "🔢 Variabel '$key' + ${formatPlainNumber(action.value)} → ${formatPlainNumber(next)}")
            }
            VariableOperation.SUBTRACT -> {
                val next = readVariable(key, action.scope) - action.value
                writeVariable(key, action.scope, next)
                runtime.log(LogLevel.INFO, "🔢 Variabel '$key' - ${formatPlainNumber(action.value)} → ${formatPlainNumber(next)}")
            }
            VariableOperation.MULTIPLY -> {
                val next = readVariable(key, action.scope) * action.value
                writeVariable(key, action.scope, next)
                runtime.log(LogLevel.INFO, "🔢 Variabel '$key' × ${formatPlainNumber(action.value)} → ${formatPlainNumber(next)}")
            }
            VariableOperation.READ_OCR_NUMBER -> {
                val liveW = runtime.screenWidth.coerceAtLeast(4)
                val liveH = runtime.screenHeight.coerceAtLeast(4)
                val transform = scaledTransform(macro, liveW, liveH)
                val activeCal = activeCalibrationFor(macro, action)
                val calSpec = activeCal?.first
                val calOverride = activeCal?.second
                val scaledRegion = if (calSpec?.allowAdjustRegion == true && calOverride != null && calOverride.hasRegionOverride()) {
                    calOverride.scaledRegionFor(liveW, liveH)
                } else {
                    action.region?.let { transform.scaleRegion(it) }
                }
                val deadline = runtime.nowMs() + action.ocrTimeoutMs.coerceAtLeast(0L)
                var parsedNumber: Double? = null
                var lastBlocks: List<OcrBlock> = emptyList()

                while (!runtime.isStopped()) {
                    runtime.waitIfPaused()
                    checkStuckRecovery(macro, startedAt, maxDurationMs, depth)?.let { return it }

                    val fastBlocks = runtime.recognizeText(scaledRegion, enhanced = false, numericHint = true)
                        .filter { TextConditionEvaluator.isReliableNumericBlock(it) }
                    if (fastBlocks.isNotEmpty()) lastBlocks = fastBlocks
                    val fastNums = TextConditionEvaluator.mergeSameLineBlocks(fastBlocks)
                        .flatMap { TextConditionEvaluator.extractNumbers(it.text) }
                        .ifEmpty { fastBlocks.flatMap { TextConditionEvaluator.extractNumbers(it.text) } }
                    if (fastNums.isNotEmpty()) {
                        parsedNumber = fastNums.first()
                        break
                    }

                    val enhancedBlocks = runtime.recognizeText(scaledRegion, enhanced = true, numericHint = true)
                        .filter { TextConditionEvaluator.isReliableNumericBlock(it) }
                    if (enhancedBlocks.isNotEmpty()) {
                        lastBlocks = enhancedBlocks
                        val enhNums = TextConditionEvaluator.mergeSameLineBlocks(enhancedBlocks)
                            .flatMap { TextConditionEvaluator.extractNumbers(it.text) }
                            .ifEmpty { enhancedBlocks.flatMap { TextConditionEvaluator.extractNumbers(it.text) } }
                        if (enhNums.isNotEmpty()) {
                            parsedNumber = enhNums.first()
                            break
                        }
                    }

                    if (runtime.nowMs() >= deadline) break
                    runtime.sleep(100L)
                }

                if (runtime.isVisualDebugEnabled()) {
                    runtime.onVisualDebug(
                        VisualDebugEvent.OcrCheck(
                            label = "Var:$key",
                            matched = parsedNumber != null,
                            readPreview = parsedNumber?.let { formatPlainNumber(it) } ?: "(kosong)",
                            region = scaledRegion,
                            blocks = lastBlocks
                        )
                    )
                }

                if (parsedNumber != null) {
                    writeVariable(key, action.scope, parsedNumber)
                    runtime.log(LogLevel.INFO, "🔢 Variabel '$key' ← OCR = ${formatPlainNumber(parsedNumber)}")
                } else if (action.useFallbackOnOcrFail) {
                    writeVariable(key, action.scope, action.fallbackValue)
                    runtime.log(LogLevel.WARN, "⚠️ OCR angka untuk '$key' kosong — memakai nilai cadangan ${formatPlainNumber(action.fallbackValue)}.")
                } else {
                    runtime.log(LogLevel.WARN, "⚠️ OCR angka untuk '$key' tidak terbaca — mempertahankan nilai ${formatPlainNumber(readVariable(key, action.scope))}.")
                }
            }
            VariableOperation.RESET_ALL -> Unit
        }

        runtime.onActionExecuted()
        markProgress()
        return FlowControl.NEXT
    }

    private suspend fun executeCheckVariableAction(
        action: CheckVariableAction,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        val key = normalizeVarName(action.variableName)
        if (key.isBlank()) {
            runtime.log(LogLevel.WARN, "Cek Variabel dilewati: nama variabel masih kosong.")
            return FlowControl.NEXT
        }
        val actual = readVariable(key, action.scope)
        val rhsKey = normalizeVarName(action.compareToVariable)
        val expected = if (rhsKey.isNotBlank()) readVariable(rhsKey, action.scope) else action.targetValue
        val rhsText = if (rhsKey.isNotBlank()) "$rhsKey (${formatPlainNumber(expected)})" else formatPlainNumber(expected)
        val matched = action.operator.evaluate(actual, expected)

        if (matched) {
            runtime.log(LogLevel.INFO, "✅ Cek Variabel: $key (${formatPlainNumber(actual)}) ${action.operator.symbol} $rhsText → BENAR")
            markProgress()
            return handleBranch(
                action.thenActions, action.foundMode, macro, startedAt, maxDurationMs, depth,
                targetBranchId = action.foundBranchId
            )
        } else {
            runtime.log(LogLevel.INFO, "ℹ️ Cek Variabel: $key (${formatPlainNumber(actual)}) ${action.operator.symbol} $rhsText → SALAH")
            return handleBranch(
                action.elseActions, action.notFound, macro, startedAt, maxDurationMs, depth,
                targetBranchId = action.notFoundBranchId
            )
        }
    }

    // ---- Universal Multi-Account Switcher Engine (OCR + Auto-Scroll & Clone App / Hybrid) ----

    private fun accountEffectiveLastUsed(acc: AccountProfile): Long =
        max(acc.lastUsedAt, runtimeAccountLastUsed[acc.id] ?: 0L)

    private fun remainingCooldownMs(acc: AccountProfile, nowMs: Long): Long {
        if (acc.cooldownMinutes <= 0) return 0L
        val last = accountEffectiveLastUsed(acc)
        if (last <= 0L) return 0L
        val rem = (last + acc.cooldownMinutes * 60_000L) - nowMs
        return rem.coerceAtLeast(0L)
    }

    private fun notifyActiveAccount(macro: Macro, account: AccountProfile?) {
        val enabled = macro.accountSwitch.accounts.filter { it.enabled }
        if (account == null || enabled.isEmpty()) {
            runtime.onActiveAccountChanged(0, enabled.size, null)
        } else {
            val idx = enabled.indexOfFirst { it.id == account.id }.let { if (it >= 0) it + 1 else 1 }
            runtime.onActiveAccountChanged(idx, enabled.size, account)
        }
        publishVariablesSnapshot()
    }

    private fun pickInitialAccount(
        macro: Macro,
        enabledAccounts: List<AccountProfile>,
        nowMs: Long
    ): AccountProfile? {
        if (enabledAccounts.isEmpty()) return null
        val savedId = macro.accountSwitch.lastAccountId
        if (savedId.isNotBlank()) {
            val saved = enabledAccounts.firstOrNull { it.id == savedId }
            if (saved != null && remainingCooldownMs(saved, nowMs) == 0L) return saved
        }
        return enabledAccounts.firstOrNull { remainingCooldownMs(it, nowMs) == 0L }
            ?: enabledAccounts.minByOrNull { remainingCooldownMs(it, nowMs) }
    }

    private suspend fun checkAccountAutoOrManualSwitch(
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl? {
        if (depth != 0 || inAccountSwitchFlow || inStuckRecovery || !macro.accountSwitch.enabled) return null
        val cfg = macro.accountSwitch
        val manualSkip = runtime.consumeManualSkipAccountRequest()
        val minuteTrigger = (cfg.triggerMode == AccountTriggerMode.AFTER_MINUTES ||
            cfg.triggerMode == AccountTriggerMode.LOOPS_OR_MINUTES) &&
            cfg.minutesPerAccount > 0 &&
            (runtime.nowMs() - accountStartedAtMs) >= cfg.minutesPerAccount * 60_000L
        if (!manualSkip && !minuteTrigger) return null
        val reason = if (manualSkip) "tombol Skip Akun di overlay" else "batas ${cfg.minutesPerAccount} menit per akun"
        runtime.log(LogLevel.INFO, "⏭ Pindah akun dipicu ($reason)...")
        return performAccountSwitch(
            macro = macro,
            specificAccountId = "",
            restartAfterSwitch = cfg.restartMainAfterSwitch,
            startedAt = startedAt,
            maxDurationMs = maxDurationMs,
            depth = depth
        )
    }

    private suspend fun performAccountSwitch(
        macro: Macro,
        specificAccountId: String,
        restartAfterSwitch: Boolean,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        if (inAccountSwitchFlow) return FlowControl.NEXT
        val cfg = macro.accountSwitch
        val enabledAccounts = cfg.accounts.filter { it.enabled }
        if (enabledAccounts.isEmpty()) {
            if (cfg.method == AccountSwitchMethod.PRISM_ROOT) {
                accountLoopCounter = 0
                accountStartedAtMs = runtime.nowMs()
                lastAccountSelectFailed = false
                val virtualTarget = AccountProfile(id = PRISM_VIRTUAL_NEXT_ID, label = "PRISM Next")
                runtime.log(LogLevel.INFO, "🔀 PRISM Root: beralih ke akun berikutnya (SWITCH_NEXT)...")
                val switchFlow = executeAccountSwitchSequence(macro, virtualTarget, startedAt, maxDurationMs, depth)
                if (switchFlow == FlowControl.STOP_MACRO || runtime.isStopped()) return FlowControl.STOP_MACRO
                if (!lastAccountSelectFailed) {
                    runtime.onAccountSwitched("PRISM Next")
                    markProgress()
                    return if (restartAfterSwitch) FlowControl.RESTART_ROOT else FlowControl.NEXT
                }
                return when (cfg.onFail) {
                    AccountFailBehavior.STOP_MACRO -> {
                        runtime.log(LogLevel.ERROR, "⛔ Gagal PRISM Switch Next — macro dihentikan sesuai aturan gagal.")
                        FlowControl.STOP_MACRO
                    }
                    AccountFailBehavior.CONTINUE_CURRENT, AccountFailBehavior.SKIP_TO_NEXT -> {
                        runtime.log(LogLevel.WARN, "⚠️ Gagal PRISM Switch Next — tetap melanjutkan macro.")
                        FlowControl.NEXT
                    }
                }
            }
            runtime.log(LogLevel.WARN, "👥 Ganti Akun dilewati: belum ada profil akun yang aktif di Tab Akun.")
            return FlowControl.NEXT
        }

        // Mark completed timestamp for previous account
        val prev = currentAccount
        val nowStart = runtime.nowMs()
        if (prev != null) {
            runtimeAccountLastUsed[prev.id] = nowStart
        }

        val triedIds = HashSet<String>()
        val maxAttempts = if (specificAccountId.isNotBlank()) 1 else enabledAccounts.size.coerceAtLeast(1)

        for (attempt in 0 until maxAttempts) {
            if (runtime.isStopped()) return FlowControl.STOP_MACRO
            val nowMs = runtime.nowMs()
            val chosen: AccountProfile? = if (specificAccountId.isNotBlank()) {
                enabledAccounts.firstOrNull { it.id == specificAccountId }
            } else {
                val candidates = enabledAccounts.filter { it.id !in triedIds }
                if (candidates.isEmpty()) null
                else when (cfg.rotationMode) {
                    AccountRotationMode.ONCE_ALL_ACCOUNTS -> {
                        val unvisited = candidates.filter { it.id !in visitedAccountIdsInCycle }
                        if (unvisited.isEmpty()) {
                            runtime.log(LogLevel.INFO, "✅ Semua ${enabledAccounts.size} akun telah selesai 1 putaran penuh — macro berhenti.")
                            return FlowControl.STOP_MACRO
                        }
                        val ready = unvisited.filter { remainingCooldownMs(it, nowMs) == 0L }
                        ready.firstOrNull() ?: waitUntilEarliestCooldown(unvisited, startedAt, maxDurationMs)
                    }
                    AccountRotationMode.RANDOM -> {
                        val ready = candidates.filter { remainingCooldownMs(it, nowMs) == 0L }
                        val pool = when {
                            ready.size > 1 -> ready.filter { it.id != currentAccount?.id }
                            ready.isNotEmpty() -> ready
                            else -> listOfNotNull(waitUntilEarliestCooldown(candidates, startedAt, maxDurationMs))
                        }
                        if (pool.isEmpty()) null else pool[random.nextInt(pool.size)]
                    }
                    AccountRotationMode.SEQUENTIAL_LOOP -> {
                        val curIdx = enabledAccounts.indexOfFirst { it.id == currentAccount?.id }
                        val ordered = ArrayList<AccountProfile>(enabledAccounts.size)
                        val startOffset = if (curIdx >= 0) curIdx + 1 else 0
                        for (i in enabledAccounts.indices) {
                            val cand = enabledAccounts[(startOffset + i) % enabledAccounts.size]
                            if (cand.id !in triedIds) ordered += cand
                        }
                        val ready = ordered.firstOrNull { remainingCooldownMs(it, nowMs) == 0L }
                        ready ?: waitUntilEarliestCooldown(ordered, startedAt, maxDurationMs)
                    }
                }
            }

            if (chosen == null) {
                if (runtime.isStopped()) return FlowControl.STOP_MACRO
                runtime.log(LogLevel.WARN, "👥 Tidak ada akun tujuan yang tersedia untuk pindah akun.")
                return FlowControl.NEXT
            }

            triedIds += chosen.id
            currentAccount = chosen
            visitedAccountIdsInCycle += chosen.id
            accountLoopCounter = 0
            accountStartedAtMs = runtime.nowMs()
            notifyActiveAccount(macro, chosen)
            runtime.onAccountStateUpdated(
                macroId = macro.id,
                lastAccountId = chosen.id,
                completedAccountId = prev?.id.orEmpty(),
                lastUsedAtMs = nowStart
            )

            val idxLabel = "${enabledAccounts.indexOfFirst { it.id == chosen.id } + 1}/${enabledAccounts.size}"
            runtime.log(LogLevel.INFO, "👥 Beralih ke Akun $idxLabel: '${chosen.label}' (${cfg.method.shortLabel})...")

            lastAccountSelectFailed = false
            val switchFlow = executeAccountSwitchSequence(macro, chosen, startedAt, maxDurationMs, depth)
            if (switchFlow == FlowControl.STOP_MACRO || runtime.isStopped()) return FlowControl.STOP_MACRO

            if (!lastAccountSelectFailed) {
                runtime.onAccountSwitched(chosen.label)
                markProgress()
                return if (restartAfterSwitch) FlowControl.RESTART_ROOT else FlowControl.NEXT
            }

            // Switch step failed to locate/open this account -> apply configured failure policy
            when (cfg.onFail) {
                AccountFailBehavior.STOP_MACRO -> {
                    runtime.log(LogLevel.ERROR, "⛔ Gagal pindah ke '${chosen.label}' — macro dihentikan sesuai aturan gagal.")
                    return FlowControl.STOP_MACRO
                }
                AccountFailBehavior.CONTINUE_CURRENT -> {
                    runtime.log(LogLevel.WARN, "⚠️ Gagal pindah ke '${chosen.label}' — tetap melanjutkan macro.")
                    return FlowControl.NEXT
                }
                AccountFailBehavior.SKIP_TO_NEXT -> {
                    runtime.log(LogLevel.WARN, "⏭ Gagal pindah ke '${chosen.label}' — melompat ke akun berikutnya...")
                    continue
                }
            }
        }
        return if (restartAfterSwitch) FlowControl.RESTART_ROOT else FlowControl.NEXT
    }

    private suspend fun waitUntilEarliestCooldown(
        candidates: List<AccountProfile>,
        startedAt: Long,
        maxDurationMs: Long
    ): AccountProfile? {
        if (candidates.isEmpty()) return null
        val nowMs = runtime.nowMs()
        val earliest = candidates.minByOrNull { remainingCooldownMs(it, nowMs) } ?: return null
        val waitMs = remainingCooldownMs(earliest, nowMs)
        if (waitMs <= 0L) return earliest
        val waitMin = ((waitMs + 59_999L) / 60_000L).coerceAtLeast(1L)
        runtime.log(LogLevel.INFO, "⏳ Semua akun sedang cooldown — menunggu ~${waitMin} menit untuk '${earliest.label}'...")
        var rem = waitMs
        while (rem > 0L && !runtime.isStopped()) {
            runtime.waitIfPaused()
            if (runtime.nowMs() - startedAt >= maxDurationMs) return null
            if (runtime.consumeManualSkipAccountRequest()) return earliest
            val slice = minOf(rem, 1000L)
            runtime.sleep(slice)
            rem -= slice
            markProgress()
        }
        return if (runtime.isStopped()) null else earliest
    }

    private suspend fun executeAccountSwitchSequence(
        macro: Macro,
        target: AccountProfile,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        val steps = macro.accountSwitch.switchActions.ifEmpty {
            listOf(SelectAccountAction(methodOverride = macro.accountSwitch.method))
        }
        inAccountSwitchFlow = true
        return try {
            executeList(steps, macro, startedAt, maxDurationMs, depth, isBranch = true)
        } finally {
            inAccountSwitchFlow = false
        }
    }

    private suspend fun executeSelectAccountAction(
        action: SelectAccountAction,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int
    ): FlowControl {
        val effectiveMethod = action.methodOverride ?: macro.accountSwitch.method
        val target = currentAccount ?: macro.accountSwitch.accounts.firstOrNull { it.enabled }

        // Direct PRISM Root Cloner mode (supports both targeted slot/stub switching and zero-config SWITCH_NEXT)
        if (effectiveMethod == AccountSwitchMethod.PRISM_ROOT) {
            val stubPkg = target?.packageName?.trim().orEmpty()
            val targetGamePkg = target?.prismTargetPackage?.trim().orEmpty()
                .ifBlank { action.prismTargetPackage.trim() }
            val slotOrder = target?.prismSlotOrder?.takeIf { it in 1..99 }
                ?: PrismProtocol.parseSlotNumberFromPackage(stubPkg)
            val profileId = target?.prismProfileId?.trim().orEmpty()
            val useSwitchNext = action.prismUseSwitchNext ||
                target == null ||
                target.id == PRISM_VIRTUAL_NEXT_ID ||
                (stubPkg.isBlank() && slotOrder <= 0 && profileId.isBlank())

            val displayLabel = target?.appLabel?.ifBlank { target.label }.orEmpty().ifBlank { "PRISM Next" }
            val req = PrismSwitchRequest(
                targetPackage = targetGamePkg,
                slotOrder = if (useSwitchNext) 0 else slotOrder,
                profileId = if (useSwitchNext) "" else profileId,
                displayLabel = displayLabel,
                stubPackage = if (useSwitchNext) "" else stubPkg,
                switchNext = useSwitchNext
            )
            if (runtime.isStopped()) return FlowControl.STOP_MACRO
            runtime.log(
                LogLevel.ACTION,
                if (useSwitchNext) {
                    "🔀 PRISM Root: pindah akun berikutnya (SWITCH_NEXT)${if (targetGamePkg.isNotBlank()) " [$targetGamePkg]" else ""}..."
                } else {
                    "🔀 PRISM Root: pindah ke '$displayLabel'${if (slotOrder > 0) " (slot #$slotOrder)" else ""}${if (stubPkg.isNotBlank()) " [$stubPkg]" else ""}..."
                }
            )
            val switched = runtime.switchPrismAccount(req)
            if (!switched) {
                runtime.log(LogLevel.WARN, "⚠️ Gagal berpindah akun lewat PRISM Root untuk '$displayLabel'.")
                lastAccountSelectFailed = true
                return handleBranch(
                    action.elseActions, action.notFound, macro, startedAt, maxDurationMs, depth,
                    targetBranchId = action.notFoundBranchId
                )
            }
            if (stubPkg.isNotBlank()) {
                previousAccountPackage = stubPkg
            } else if (targetGamePkg.isNotBlank()) {
                previousAccountPackage = targetGamePkg
            }
            runtime.onActionExecuted()
            markProgress()
            if (action.launchWaitMs > 0L && !runtime.isStopped()) {
                val wFlow = sleepWatchingStuck(action.launchWaitMs, macro, startedAt, maxDurationMs, depth)
                if (wFlow != FlowControl.NEXT) return wFlow
            }
            return if (action.thenActions.isNotEmpty()) {
                executeList(action.thenActions, macro, startedAt, maxDurationMs, depth, isBranch = true)
            } else {
                FlowControl.NEXT
            }
        }

        if (target == null) {
            runtime.log(LogLevel.WARN, "Pilih Akun dilewati: belum ada profil akun aktif di Tab Akun.")
            lastAccountSelectFailed = true
            return handleBranch(
                action.elseActions, action.notFound, macro, startedAt, maxDurationMs, depth,
                targetBranchId = action.notFoundBranchId
            )
        }

        val liveW = runtime.screenWidth.coerceAtLeast(4)
        val liveH = runtime.screenHeight.coerceAtLeast(4)
        val transform = scaledTransform(macro, liveW, liveH)

        // Step 1: Clone App / Dual App package switching (for CLONE_APP and HYBRID when package differs)
        val shouldSwitchPackage = when (effectiveMethod) {
            AccountSwitchMethod.CLONE_APP -> true
            AccountSwitchMethod.HYBRID -> target.packageName.isNotBlank() && target.packageName != previousAccountPackage
            AccountSwitchMethod.OCR_LIST -> false
            AccountSwitchMethod.PRISM_ROOT -> false
        }

        if (shouldSwitchPackage) {
            val pkg = target.packageName.trim()
            if (pkg.isBlank()) {
                runtime.log(LogLevel.WARN, "⚠️ Akun '${target.label}' belum memilih aplikasi Clone App.")
                lastAccountSelectFailed = true
                return handleBranch(
                    action.elseActions, action.notFound, macro, startedAt, maxDurationMs, depth,
                    targetBranchId = action.notFoundBranchId
                )
            }
            val isPrismRootTarget = runtime.isPrismRootPackage(pkg)
            if (action.exitPreviousApp) {
                val prevIsPrismOrSameGame = previousAccountPackage.isBlank() ||
                    runtime.isPrismRootPackage(previousAccountPackage)
                if (isPrismRootTarget && prevIsPrismOrSameGame) {
                    // PRISM's Root engine cleanly force-stops the real target game (am force-stop + pidof + sync)
                    // before swapping vaults; running Recents/Settings force-stop on a headless stub package
                    // opens the wrong App Info screen and causes account switches to fail.
                    runtime.log(
                        LogLevel.INFO,
                        "🔀 Paket PRISM Root terdeteksi ('$pkg') — penutupan & pemindahan sesi game ditangani langsung oleh PRISM Root."
                    )
                } else {
                    runtime.log(LogLevel.ACTION, "🚪 Menutup aplikasi sebelumnya sebelum membuka '${target.appLabel.ifBlank { pkg }}'...")
                    runtime.exitApp(
                        mode = action.exitMode,
                        packageName = previousAccountPackage,
                        recentsSwipeDirection = action.recentsSwipeDirection,
                        forceStopBackground = action.exitMode == ExitAppMode.CLOSE_RECENT_AND_HOME
                    )
                    if (action.exitWaitMs > 0L && !runtime.isStopped()) {
                        runtime.sleep(action.exitWaitMs)
                    }
                }
            }
            if (runtime.isStopped()) return FlowControl.STOP_MACRO
            val opened = if (isPrismRootTarget) {
                val slotOrder = target.prismSlotOrder.takeIf { it in 1..99 }
                    ?: PrismProtocol.parseSlotNumberFromPackage(pkg)
                val targetGamePkg = target.prismTargetPackage.trim().ifBlank { action.prismTargetPackage.trim() }
                runtime.log(
                    LogLevel.ACTION,
                    "🔀 Membuka akun PRISM Root '${target.label}': ${target.appLabel.ifBlank { pkg }} (Anti-BAL Broadcast)..."
                )
                runtime.switchPrismAccount(
                    PrismSwitchRequest(
                        targetPackage = targetGamePkg,
                        slotOrder = slotOrder,
                        profileId = target.prismProfileId.trim(),
                        displayLabel = target.appLabel.ifBlank { target.label },
                        stubPackage = pkg,
                        switchNext = false
                    )
                )
            } else {
                runtime.log(LogLevel.ACTION, "🚀 Membuka Clone App akun '${target.label}': ${target.appLabel.ifBlank { pkg }}")
                runtime.launchApp(pkg, freshStart = false)
            }
            if (!opened) {
                runtime.log(LogLevel.WARN, "⚠️ Gagal membuka aplikasi Clone '$pkg' untuk akun '${target.label}'.")
                lastAccountSelectFailed = true
                return handleBranch(
                    action.elseActions, action.notFound, macro, startedAt, maxDurationMs, depth,
                    targetBranchId = action.notFoundBranchId
                )
            }
            previousAccountPackage = pkg
            runtime.onActionExecuted()
            markProgress()
            if (action.launchWaitMs > 0L && !runtime.isStopped()) {
                val wFlow = sleepWatchingStuck(action.launchWaitMs, macro, startedAt, maxDurationMs, depth)
                if (wFlow != FlowControl.NEXT) return wFlow
            }
            if (effectiveMethod == AccountSwitchMethod.CLONE_APP) {
                return if (action.thenActions.isNotEmpty()) {
                    executeList(action.thenActions, macro, startedAt, maxDurationMs, depth, isBranch = true)
                } else {
                    FlowControl.NEXT
                }
            }
        }

        // Step 2: OCR Daftar Akun + Auto-Scroll (+ optional Fallback Image) for OCR_LIST and HYBRID
        val keyword = target.ocrKeyword.trim()
        val fallbackImgName = target.fallbackImageName.trim()
        if (keyword.isBlank() && fallbackImgName.isBlank()) {
            if (effectiveMethod == AccountSwitchMethod.HYBRID && target.packageName.isNotBlank()) {
                return if (action.thenActions.isNotEmpty()) {
                    executeList(action.thenActions, macro, startedAt, maxDurationMs, depth, isBranch = true)
                } else {
                    FlowControl.NEXT
                }
            }
            runtime.log(LogLevel.WARN, "⚠️ Akun '${target.label}' belum mengisi Kata Kunci OCR atau Gambar Fallback.")
            lastAccountSelectFailed = true
            return handleBranch(
                action.elseActions, action.notFound, macro, startedAt, maxDurationMs, depth,
                targetBranchId = action.notFoundBranchId
            )
        }

        val scaledRegion = action.region?.let { transform.scaleRegion(it) }
        val offsetX = transform.scaleDistance(action.clickOffsetX)
        val offsetY = transform.scaleDistance(action.clickOffsetY)
        val fallbackTemplate = if (fallbackImgName.isNotBlank()) runtime.loadTemplate(fallbackImgName) else null

        val boxL = scaledRegion?.left ?: (liveW * 0.12f).toInt()
        val boxT = scaledRegion?.top ?: (liveH * 0.18f).toInt()
        val boxR = scaledRegion?.right ?: (liveW * 0.88f).toInt()
        val boxB = scaledRegion?.bottom ?: (liveH * 0.82f).toInt()
        val boxCx = ((boxL + boxR) / 2).coerceIn(2, liveW - 2)
        val boxCy = ((boxT + boxB) / 2).coerceIn(2, liveH - 2)
        val boxW = (boxR - boxL).coerceAtLeast(40)
        val boxH = (boxB - boxT).coerceAtLeast(40)
        val ratio = action.scrollDistanceRatio.coerceIn(0.15f, 0.85f)
        val maxScrolls = action.maxScrolls.coerceIn(0, 30)

        var reversed = false
        var prevSignature = ""
        var totalPasses = 0
        val maxTotalPasses = 1 + maxScrolls * (if (action.reverseOnEnd) 2 else 1)
        var scrollsUsedInCurrentDir = 0

        runtime.log(
            LogLevel.INFO,
            "🔍 Mencari akun '${target.label}' di layar (OCR: '${keyword.ifBlank { "-" }}', ${action.scrollDirection.shortLabel}, maks ${maxScrolls}× scroll)..."
        )

        while (totalPasses < maxTotalPasses && !runtime.isStopped()) {
            runtime.waitIfPaused()
            if (runtime.nowMs() - startedAt >= maxDurationMs) return FlowControl.STOP_MACRO
            totalPasses++

            // 2a. OCR search across individual blocks & same-line merged blocks
            if (keyword.isNotBlank()) {
                val blocks = runtime.recognizeText(scaledRegion, enhanced = true)
                val matched = findMatchingAccountBlock(blocks, keyword, action.matchMode)
                if (runtime.isVisualDebugEnabled()) {
                    runtime.onVisualDebug(
                        VisualDebugEvent.OcrCheck(
                            label = "Akun: ${target.label.take(16)}",
                            matched = matched != null,
                            readPreview = matched?.text?.take(28) ?: blocks.joinToString(" ") { it.text }.take(28).ifBlank { "(kosong)" },
                            region = scaledRegion,
                            blocks = blocks
                        )
                    )
                }
                if (matched != null) {
                    val tx = (matched.centerX + offsetX).coerceIn(1, liveW - 2)
                    val ty = (matched.centerY + offsetY).coerceIn(1, liveH - 2)
                    runtime.log(LogLevel.INFO, "👤 Akun '${target.label}' ditemukan via OCR ('${matched.text}') → klik ($tx, $ty).")
                    if (guardedClick(macro, tx, ty, 60L, label = "Akun ${target.label}")) {
                        runtime.onActionExecuted()
                        markProgress()
                        return if (action.thenActions.isNotEmpty()) {
                            executeList(action.thenActions, macro, startedAt, maxDurationMs, depth, isBranch = true)
                        } else {
                            FlowControl.NEXT
                        }
                    }
                }
                val sig = blocks.joinToString("|") { it.text.trim().lowercase() }
                if (prevSignature.isNotEmpty() && sig == prevSignature && scrollsUsedInCurrentDir > 0) {
                    if (action.reverseOnEnd && !reversed) {
                        reversed = true
                        scrollsUsedInCurrentDir = 0
                        runtime.log(LogLevel.INFO, "🔄 Ujung daftar tercapai — membalik arah scroll untuk mencari '${target.label}'...")
                    } else {
                        break
                    }
                }
                prevSignature = sig
            }

            // 2b. Optional fallback cropped image search (for stylized game fonts)
            if (fallbackTemplate != null) {
                val frame = runtime.captureFrame()
                if (frame != null) {
                    val globalGuard = activeBannedGuardMacro(macro)
                    val blockedAll = globalGuard != null &&
                        globalGuard.bannedMode == BannedImageMode.BLOCK_IF_PRESENT &&
                        detectFirstGlobalBannedPresence(globalGuard, frame) != null
                    val avoidBanned = globalGuard != null && globalGuard.bannedMode == BannedImageMode.AVOID_MATCH_AREA
                    val scaleX = liveW.toDouble() / frame.width.coerceAtLeast(1)
                    val scaleY = liveH.toDouble() / frame.height.coerceAtLeast(1)
                    val frameOffX = if (scaleX > 0.0) (offsetX / scaleX).roundToInt() else offsetX
                    val frameOffY = if (scaleY > 0.0) (offsetY / scaleY).roundToInt() else offsetY
                    var m: MatchResult? = null
                    if (!blockedAll) {
                        val firstHit = if (scaledRegion != null) {
                            TemplateMatcher.findWithStats(
                                frame, fallbackTemplate, action.fallbackThreshold.toDouble(),
                                scaledRegion.left, scaledRegion.top, scaledRegion.right, scaledRegion.bottom
                            ).match
                        } else {
                            TemplateMatcher.findWithStats(frame, fallbackTemplate, action.fallbackThreshold.toDouble()).match
                        }
                        if (firstHit != null) {
                            val localBan = if (avoidBanned) {
                                val cx = firstHit.centerX + frameOffX
                                val cy = firstHit.centerY + frameOffY
                                detectGlobalBannedHitNearArea(
                                    globalGuard, frame, firstHit.x, firstHit.y,
                                    firstHit.x + firstHit.width, firstHit.y + firstHit.height
                                ) ?: detectGlobalBannedHitNearArea(globalGuard, frame, cx, cy, cx, cy)
                            } else null
                            if (localBan == null) {
                                m = firstHit
                            } else {
                                val imgZones = detectGlobalBannedZones(globalGuard!!, frame)
                                val zones = if (localBan in imgZones) imgZones else imgZones + localBan
                                val allMatches = if (scaledRegion != null) {
                                    TemplateMatcher.findAll(
                                        frame, fallbackTemplate, action.fallbackThreshold.toDouble(), maxResults = 16,
                                        regionLeft = scaledRegion.left, regionTop = scaledRegion.top,
                                        regionRight = scaledRegion.right, regionBottom = scaledRegion.bottom
                                    )
                                } else {
                                    TemplateMatcher.findAll(
                                        frame, fallbackTemplate, action.fallbackThreshold.toDouble(), maxResults = 16
                                    )
                                }
                                m = allMatches.firstOrNull { cand ->
                                    findMatchOrClickBannedZone(
                                        match = cand,
                                        clickFrameX = cand.centerX + frameOffX,
                                        clickFrameY = cand.centerY + frameOffY,
                                        zones = zones
                                    ) == null && isMatchOrClickBannedByGlobalColors(
                                        guardMacro = globalGuard,
                                        frame = frame,
                                        match = cand,
                                        clickFrameX = cand.centerX + frameOffX,
                                        clickFrameY = cand.centerY + frameOffY
                                    ) == null
                                }
                            }
                        }
                    }
                    if (m != null) {
                        val tx = ((m.centerX * scaleX).roundToInt() + offsetX).coerceIn(1, liveW - 2)
                        val ty = ((m.centerY * scaleY).roundToInt() + offsetY).coerceIn(1, liveH - 2)
                        runtime.log(LogLevel.INFO, "👤 Akun '${target.label}' ditemukan via gambar cadangan (${(m.score * 100).toInt()}%) → klik ($tx, $ty).")
                        if (guardedClick(
                                macro = macro,
                                x = tx,
                                y = ty,
                                durationMs = 60L,
                                label = "Akun ${target.label}",
                                skipPreClickBannedCheck = !hasClickJitter(macro),
                                preCapturedFrame = frame
                            )
                        ) {
                            runtime.onActionExecuted()
                            markProgress()
                            return if (action.thenActions.isNotEmpty()) {
                                executeList(action.thenActions, macro, startedAt, maxDurationMs, depth, isBranch = true)
                            } else {
                                FlowControl.NEXT
                            }
                        }
                    }
                }
            }

            // 2c. Auto-scroll to next slice of the account list
            if (scrollsUsedInCurrentDir >= maxScrolls) {
                if (action.reverseOnEnd && !reversed && maxScrolls > 0) {
                    reversed = true
                    scrollsUsedInCurrentDir = 0
                    prevSignature = ""
                    runtime.log(LogLevel.INFO, "🔄 Batas scroll tercapai — membalik arah scroll untuk mencari '${target.label}'...")
                } else {
                    break
                }
            }
            if (maxScrolls == 0) break

            val halfSpan = when (action.scrollDirection) {
                AccountScrollDirection.VERTICAL -> ((boxH * ratio) / 2f).roundToInt().coerceAtLeast(30)
                AccountScrollDirection.HORIZONTAL -> ((boxW * ratio) / 2f).roundToInt().coerceAtLeast(30)
            }
            val (sx1, sy1, sx2, sy2) = when (action.scrollDirection) {
                AccountScrollDirection.VERTICAL -> {
                    val lowY = (boxCy + halfSpan).coerceIn(4, liveH - 4)
                    val highY = (boxCy - halfSpan).coerceIn(4, liveH - 4)
                    if (!reversed) intArrayOf(boxCx, lowY, boxCx, highY) else intArrayOf(boxCx, highY, boxCx, lowY)
                }
                AccountScrollDirection.HORIZONTAL -> {
                    val rightX = (boxCx + halfSpan).coerceIn(4, liveW - 4)
                    val leftX = (boxCx - halfSpan).coerceIn(4, liveW - 4)
                    if (!reversed) intArrayOf(rightX, boxCy, leftX, boxCy) else intArrayOf(leftX, boxCy, rightX, boxCy)
                }
            }
            scrollsUsedInCurrentDir++
            runtime.log(LogLevel.ACTION, "↕ Auto-Scroll akun #$scrollsUsedInCurrentDir (${if (reversed) "balik" else "maju"}): ($sx1,$sy1) → ($sx2,$sy2)")
            humanizedSwipe(macro, sx1, sy1, sx2, sy2, action.scrollDurationMs.coerceIn(120L, 2000L), label = "Scroll Akun")
            markProgress()
            val settle = action.scrollSettleMs.coerceIn(100L, 5000L)
            if (settle > 0L && !runtime.isStopped()) {
                runtime.sleep(settle)
            }
        }

        runtime.log(LogLevel.WARN, "⚠️ Akun '${target.label}' tidak ditemukan di layar setelah auto-scroll.")
        lastAccountSelectFailed = true
        return handleBranch(
            action.elseActions, action.notFound, macro, startedAt, maxDurationMs, depth,
            targetBranchId = action.notFoundBranchId
        )
    }

    private fun findMatchingAccountBlock(
        blocks: List<OcrBlock>,
        keyword: String,
        mode: AccountOcrMatchMode
    ): OcrBlock? {
        if (blocks.isEmpty() || keyword.isBlank()) return null
        // 1. Direct match on individual OCR blocks
        blocks.firstOrNull { matchesAccountKeyword(it.text, keyword, mode) }?.let { return it }
        // 2. Group blocks on the same horizontal line (in case OCR splits "TH15" and "Farm2")
        val sorted = blocks.sortedWith(compareBy<OcrBlock> { it.top }.thenBy { it.left })
        val lines = ArrayList<MutableList<OcrBlock>>()
        for (b in sorted) {
            val existing = lines.firstOrNull { line ->
                val ref = line.first()
                val refH = (ref.bottom - ref.top).coerceAtLeast(16)
                abs(b.centerY - ref.centerY) <= refH
            }
            if (existing != null) existing += b else lines += mutableListOf(b)
        }
        for (line in lines) {
            if (line.size < 2) continue
            val ordered = line.sortedBy { it.left }
            val mergedText = ordered.joinToString(" ") { it.text.trim() }
            if (matchesAccountKeyword(mergedText, keyword, mode)) {
                return OcrBlock(
                    text = mergedText,
                    left = ordered.minOf { it.left },
                    top = ordered.minOf { it.top },
                    right = ordered.maxOf { it.right },
                    bottom = ordered.maxOf { it.bottom }
                )
            }
        }
        return null
    }

    private fun matchesAccountKeyword(text: String, keyword: String, mode: AccountOcrMatchMode): Boolean {
        val normText = text.trim().lowercase().replace(Regex("\\s+"), " ")
        val normKey = keyword.trim().lowercase().replace(Regex("\\s+"), " ")
        if (normText.isEmpty() || normKey.isEmpty()) return false
        val compactText = normText.replace(" ", "")
        val compactKey = normKey.replace(" ", "")
        return when (mode) {
            AccountOcrMatchMode.EXACT -> normText == normKey || compactText == compactKey
            AccountOcrMatchMode.CONTAINS -> {
                if (normText.contains(normKey) || compactText.contains(compactKey)) return true
                // Light OCR lookalike tolerance (0<->o, 1<->l<->i, 5<->s) for game fonts when keyword >= 4 chars
                if (compactKey.length >= 4) {
                    ocrFuzzyFold(compactText).contains(ocrFuzzyFold(compactKey))
                } else false
            }
        }
    }

    private fun ocrFuzzyFold(s: String): String = buildString(s.length) {
        for (c in s) {
            append(
                when (c) {
                    '0' -> 'o'
                    '1', 'i' -> 'l'
                    '5' -> 's'
                    else -> c
                }
            )
        }
    }

    private fun formatPlainNumber(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString()
        else java.math.BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()

    private suspend fun handleBranch(
        branchActions: List<Action>,
        endMode: NotFoundMode,
        macro: Macro,
        startedAt: Long,
        maxDurationMs: Long,
        depth: Int,
        targetBranchId: String = ""
    ): FlowControl {
        if (singleActionDryRun) {
            val parts = ArrayList<String>(2)
            if (branchActions.isNotEmpty()) {
                parts += "${branchActions.size} aksi cabang"
            }
            when (endMode) {
                NotFoundMode.CONTINUE -> Unit
                NotFoundMode.SWITCH_BRANCH -> parts += "pindah → ${macro.branchDisplayName(targetBranchId)}"
                NotFoundMode.CALL_BRANCH_RETURN -> parts += "singgah → ${macro.branchDisplayName(targetBranchId)}"
                NotFoundMode.RESTART -> parts += "ulang macro"
                NotFoundMode.FINISH -> parts += "selesai macro"
                NotFoundMode.STOP -> parts += "berhenti"
            }
            if (parts.isNotEmpty()) {
                lastDryRunBranchNote = "akan jalankan: ${parts.joinToString(" + ")}"
            }
            return FlowControl.NEXT
        }
        val childFlow = executeList(branchActions, macro, startedAt, maxDurationMs, depth, isBranch = true)
        if (childFlow != FlowControl.NEXT) return childFlow
        return when (endMode) {
            NotFoundMode.CONTINUE -> FlowControl.NEXT
            NotFoundMode.SWITCH_BRANCH -> {
                pendingSwitchBranchId = targetBranchId.trim()
                FlowControl.SWITCH_BRANCH
            }
            NotFoundMode.CALL_BRANCH_RETURN ->
                executeNamedBranchCall(targetBranchId.trim(), macro, startedAt, maxDurationMs, depth)
            NotFoundMode.RESTART -> FlowControl.RESTART_MACRO
            NotFoundMode.FINISH -> {
                markProgress()
                runtime.log(LogLevel.INFO, "Cabang selesai — selesaikan '${macro.name}' & kembali ke macro aktif.")
                FlowControl.FINISH_TO_ACTIVE_CONTINUE
            }
            NotFoundMode.STOP -> FlowControl.STOP_MACRO
        }
    }

    private fun applyJitter(x: Int, y: Int, jitterPx: Int): Pair<Int, Int> {
        if (jitterPx <= 0) return x.coerceAtLeast(0) to y.coerceAtLeast(0)
        val dx = random.nextInt(-jitterPx, jitterPx + 1)
        val dy = random.nextInt(-jitterPx, jitterPx + 1)
        return (x + dx).coerceAtLeast(0) to (y + dy).coerceAtLeast(0)
    }

    private class CapturingMacroRuntime(
        private val delegate: MacroRuntime
    ) : MacroRuntime by delegate {
        private val logs = ArrayList<Pair<LogLevel, String>>()
        @Volatile
        var executedCount: Int = 0
            private set

        override fun log(level: LogLevel, message: String) {
            synchronized(logs) {
                logs += level to message
            }
            delegate.log(level, message)
        }

        override fun onActionExecuted() {
            executedCount++
            delegate.onActionExecuted()
        }

        fun hasError(): Boolean = synchronized(logs) {
            logs.any { it.first == LogLevel.ERROR }
        }

        fun hasWarnOrError(): Boolean = synchronized(logs) {
            logs.any { it.first == LogLevel.ERROR || it.first == LogLevel.WARN }
        }

        fun lastImportantMessage(): String = synchronized(logs) {
            val nonHeader = logs.filter { !it.second.startsWith("🧪 [") || !it.second.contains("Menguji aksi") }
            val primary = nonHeader.lastOrNull { !it.second.startsWith("🧪 ") }
            (primary ?: nonHeader.lastOrNull())?.second.orEmpty()
        }

        fun recentSummary(): String = synchronized(logs) {
            val nonHeader = logs.filter { !it.second.startsWith("🧪 [") || !it.second.contains("Menguji aksi") }
            nonHeader.takeLast(4).joinToString("\n") { it.second }
        }
    }

    companion object {
        private const val MAX_CHAIN_DEPTH = 5
        private const val MAX_BRANCH_CALL_DEPTH = 16
        private const val MAX_BRANCH_SWITCHES_PER_LOOP = 64
        private const val PRISM_VIRTUAL_NEXT_ID = "__prism_next__"
    }
}
