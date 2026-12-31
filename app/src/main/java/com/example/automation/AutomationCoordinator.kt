package com.example.automation

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import com.example.data.Action
import com.example.data.ClickAction
import com.example.data.ColorAction
import com.example.data.ContainerRef
import com.example.data.ExitAppMode
import com.example.data.FinishMacroAction
import com.example.data.FinishMacroMode
import com.example.data.ImageAction
import com.example.data.LocalStore
import com.example.data.LongPressAction
import com.example.data.LuaScript
import com.example.data.Macro
import com.example.data.MacroSecurity
import com.example.data.RecentsSwipeDirection
import com.example.data.RecordAction
import com.example.data.RecordedGesture
import com.example.data.Region
import com.example.data.ResolutionScaleMode
import com.example.data.ResolutionScaler
import com.example.data.RunMacroAction
import com.example.data.StuckRecoveryMode
import com.example.data.SwipeAction
import com.example.data.TextAction
import com.example.data.TrackInteractionMode
import com.example.data.TrackObjectAction
import com.example.data.ZoomAction
import com.example.data.actionsForBranch
import com.example.data.allActionsSequence
import com.example.data.insertInto
import com.example.data.insertIntoAnyContainer
import com.example.data.kind
import com.example.data.moveActionToBranch
import com.example.data.moveAnyAction
import com.example.data.removeAnyAction
import com.example.data.updateAnyAction
import com.example.data.updateBranchActions
import com.example.data.updateDelayWatchRule
import com.example.data.walk
import com.example.vision.Frame
import com.example.vision.MatchResult
import com.example.vision.OcrBlock
import com.example.vision.PreparedTemplate
import com.example.vision.ScreenTextRecognizer
import com.example.vision.TemplateMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

enum class EngineState(val label: String) {
    IDLE("Siap"),
    RUNNING("Berjalan"),
    PAUSED("Dijeda"),
    ERROR("Error")
}

enum class AutomationMode {
    MACRO, LUA
}

data class PickedPixel(
    val x: Int,
    val y: Int,
    val hexColor: String
)

data class MatchHighlight(
    val match: MatchResult,
    val label: String,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Central state machine coordinating the active Macro / Lua script,
 * Android system services, Floating Overlay markers, and local persistence.
 */
object AutomationCoordinator {
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val botScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, _ -> }
    )
    private var activeJob: Job? = null
    private val runGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private val stopRequested = AtomicBoolean(false)
    private val pausedFlag = AtomicBoolean(false)
    private val skipAccountRequested = AtomicBoolean(false)

    @Volatile
    private var store: LocalStore? = null
    @Volatile
    private var appCtx: Context? = null

    private val _engineState = MutableStateFlow(EngineState.IDLE)
    val engineState: StateFlow<EngineState> = _engineState.asStateFlow()

    private val _activeMode = MutableStateFlow(AutomationMode.MACRO)
    val activeMode: StateFlow<AutomationMode> = _activeMode.asStateFlow()

    private val _activeMacro = MutableStateFlow(Macro(name = "Auto Clicker Cepat"))
    val activeMacro: StateFlow<Macro> = _activeMacro.asStateFlow()

    private val _activeLuaScript = MutableStateFlow<LuaScript?>(null)
    val activeLuaScript: StateFlow<LuaScript?> = _activeLuaScript.asStateFlow()

    private val _isOverlayActive = MutableStateFlow(false)
    val isOverlayActive: StateFlow<Boolean> = _isOverlayActive.asStateFlow()

    private val _lastPickedPixel = MutableStateFlow<PickedPixel?>(null)
    val lastPickedPixel: StateFlow<PickedPixel?> = _lastPickedPixel.asStateFlow()

    private val _matchHighlight = MutableStateFlow<MatchHighlight?>(null)
    val matchHighlight: StateFlow<MatchHighlight?> = _matchHighlight.asStateFlow()

    private val _currentLoop = MutableStateFlow(0)
    val currentLoop: StateFlow<Int> = _currentLoop.asStateFlow()

    private val _actionsExecuted = MutableStateFlow(0)
    val actionsExecuted: StateFlow<Int> = _actionsExecuted.asStateFlow()

    private val _activeAccountLabel = MutableStateFlow("")
    val activeAccountLabel: StateFlow<String> = _activeAccountLabel.asStateFlow()

    private val _visualDebugEnabled = MutableStateFlow(false)
    val visualDebugEnabled: StateFlow<Boolean> = _visualDebugEnabled.asStateFlow()

    private val _debugEvents = kotlinx.coroutines.flow.MutableSharedFlow<VisualDebugEvent>(extraBufferCapacity = 48)
    val debugEvents: kotlinx.coroutines.flow.SharedFlow<VisualDebugEvent> = _debugEvents

    private val _liveVariables = MutableStateFlow<Map<String, Double>>(emptyMap())
    val liveVariables: StateFlow<Map<String, Double>> = _liveVariables.asStateFlow()

    private val _humanBreakRemainingSec = MutableStateFlow(0)
    val humanBreakRemainingSec: StateFlow<Int> = _humanBreakRemainingSec.asStateFlow()

    private val _liveSessionStats = MutableStateFlow<com.example.data.LiveSessionStats?>(null)
    val liveSessionStats: StateFlow<com.example.data.LiveSessionStats?> = _liveSessionStats.asStateFlow()

    private val _afkBlackScreenActive = MutableStateFlow(false)
    val afkBlackScreenActive: StateFlow<Boolean> = _afkBlackScreenActive.asStateFlow()

    private val _deviceHealth = MutableStateFlow<com.example.data.DeviceHealthSnapshot?>(null)
    val deviceHealth: StateFlow<com.example.data.DeviceHealthSnapshot?> = _deviceHealth.asStateFlow()

    private val _thermalPaused = MutableStateFlow(false)
    val thermalPaused: StateFlow<Boolean> = _thermalPaused.asStateFlow()

    private var activeTestJob: Job? = null
    private val testStopRequested = AtomicBoolean(false)

    private val _isTestingAction = MutableStateFlow(false)
    val isTestingAction: StateFlow<Boolean> = _isTestingAction.asStateFlow()

    private val _lastActionTestResult = MutableStateFlow<ActionTestResult?>(null)
    val lastActionTestResult: StateFlow<ActionTestResult?> = _lastActionTestResult.asStateFlow()

    fun clearLastActionTestResult() {
        _lastActionTestResult.value = null
    }

    fun cancelActionTest() {
        testStopRequested.set(true)
        activeTestJob?.cancel()
        activeTestJob = null
    }

    private val _lastAiDiagnosis = MutableStateFlow<com.example.data.AiScreenDiagnosis?>(null)
    val lastAiDiagnosis: StateFlow<com.example.data.AiScreenDiagnosis?> = _lastAiDiagnosis.asStateFlow()

    fun isAiPluginInstalled(): Boolean = VisionAiPluginClient.isInstalled(appCtx)

    fun toggleAfkBlackScreen(): Boolean {
        val next = !_afkBlackScreenActive.value
        _afkBlackScreenActive.value = next
        if (next) {
            _deviceHealth.value = DeviceHealthReader.read(appCtx)
            ExecutionLogBus.info("🌙 Mode Layar Hitam AFK AKTIF — layar diredupkan hemat baterai.")
        } else {
            ExecutionLogBus.info("☀ Mode Layar Hitam AFK dimatikan.")
        }
        return next
    }

    fun setAfkBlackScreenActive(active: Boolean) {
        if (_afkBlackScreenActive.value == active) return
        _afkBlackScreenActive.value = active
        if (active) {
            _deviceHealth.value = DeviceHealthReader.read(appCtx)
        }
    }

    fun refreshDeviceHealth(): com.example.data.DeviceHealthSnapshot? {
        val snap = DeviceHealthReader.read(appCtx)
        _deviceHealth.value = snap
        return snap
    }

    fun runScheduledMacro(schedule: com.example.data.MacroSchedule) {
        val localStore = store ?: return
        val target = localStore.getMacroById(schedule.macroId)
        val schedTitle = schedule.label.ifBlank { schedule.macroName.ifBlank { "Jadwal" } }
        if (target == null) {
            ExecutionLogBus.error("⏰ Jadwal '$schedTitle' gagal: macro tidak ditemukan.")
            return
        }
        val effectiveNow = localStore.effectiveNowMs()
        val parentSet = localStore.getMacroSetById(target.setId)
        MacroSecurity.checkDirectRun(target, effectiveNow, parentSet)?.let { denial ->
            ExecutionLogBus.error("⏰ Jadwal '$schedTitle' ditolak: ${MacroSecurity.denialMessage(target, denial, parentSet)}")
            return
        }
        if (!MacroAccessibilityService.isConnected.value) {
            val msg = "Jadwal '$schedTitle' tidak bisa jalan karena Aksesibilitas belum aktif."
            ExecutionLogBus.error("⏰ $msg")
            val cfg = localStore.notificationConfig.value
            if (cfg.notifyOnError || cfg.alarmOnError) {
                PhoneAlarmAndNotifyManager.dispatchAsync(
                    context = appCtx,
                    config = cfg,
                    title = "Jadwal Gagal — $schedTitle",
                    message = msg,
                    level = com.example.data.NotifyLevel.WARNING,
                    sendRemote = cfg.notifyOnError,
                    includeScreenshot = false,
                    triggerPhoneAlarm = cfg.alarmOnError
                )
            }
            return
        }

        ExecutionLogBus.info("⏰ Memulai jadwal '$schedTitle' → macro '${target.name}'...")
        engineScope.launch {
            val pkg = schedule.launchAppPackage.trim()
            if (pkg.isNotBlank()) {
                val ctx = appCtx
                if (ctx != null) {
                    val launched = PrismClonerBridge.launchPackageRobust(
                        context = ctx,
                        packageName = pkg,
                        freshStart = false,
                        launchActivity = { intent -> MacroAccessibilityService.launchActivityIntent(intent) },
                        logInfo = { ExecutionLogBus.info(it) },
                        logWarn = { ExecutionLogBus.warn(it) },
                        logError = { ExecutionLogBus.error(it) }
                    )
                    if (launched) {
                        ExecutionLogBus.info("⏰ Membuka '${schedule.launchAppLabel.ifBlank { pkg }}', menunggu ${schedule.launchWaitSec}d...")
                        delay(schedule.launchWaitSec.coerceIn(1, 60) * 1000L)
                    }
                }
            }
            val effectiveMacro = if (schedule.stopAfterMinutes > 0) {
                target.copy(maxDurationMin = schedule.stopAfterMinutes)
            } else target
            val (sw, sh) = liveScreenSize(ScreenCaptureService.captureWidth, ScreenCaptureService.captureHeight)
            runMacro(
                macro = effectiveMacro,
                screenWidth = sw,
                screenHeight = sh,
                startInBlackScreen = schedule.enableBlackScreenOnStart
            )
        }
    }

    fun toggleVisualDebug(): Boolean {
        val next = !_visualDebugEnabled.value
        _visualDebugEnabled.value = next
        ExecutionLogBus.info(
            if (next) "🐞 Debug Visual AKTIF — kotak deteksi, skor %, OCR & kurva swipe ditampilkan di layar."
            else "🐞 Debug Visual dimatikan."
        )
        return next
    }

    fun setVisualDebugEnabled(enabled: Boolean) {
        _visualDebugEnabled.value = enabled
    }

    fun requestSkipAccount() {
        if (_engineState.value == EngineState.RUNNING || _engineState.value == EngineState.PAUSED) {
            skipAccountRequested.set(true)
            ExecutionLogBus.info("⏭ Permintaan lompat ke akun berikutnya diterima...")
        }
    }

    private val remoteBotListener = RemoteBotListener { msg -> ExecutionLogBus.info(msg) }
    val remoteBotStatus: StateFlow<RemoteBotListenerStatus> = remoteBotListener.status

    fun syncRemoteBotListener(allowed: Boolean = true) {
        val cfg = store?.notificationConfig?.value ?: com.example.data.NotificationConfig()
        remoteBotListener.sync(
            scope = botScope,
            config = cfg,
            allowed = allowed,
            hostProvider = { buildRemoteControlHost() }
        )
    }

    suspend fun sendRemoteBotPanelNow(config: com.example.data.NotificationConfig): RemoteHostOpResult =
        withContext(Dispatchers.IO) {
            RemoteBotApiClient.sendPanelNow(config, buildRemoteControlHost())
        }

    private fun buildRemoteControlHost(): RemoteControlHost = object : RemoteControlHost {
        override val appDisplayName: String = "Wjust macro"
        override val deviceTag: String
            get() = store?.notificationConfig?.value?.remoteBot?.deviceTag.orEmpty()

        override fun listMacros(): List<Macro> = store?.macros?.value.orEmpty()

        override fun runningMacroId(): String? =
            if (_engineState.value == EngineState.RUNNING || _engineState.value == EngineState.PAUSED) {
                _activeMacro.value.id
            } else null

        override fun liveStats(): com.example.data.LiveSessionStats? = _liveSessionStats.value

        override fun deviceHealth(): com.example.data.DeviceHealthSnapshot? = refreshDeviceHealth()

        override fun isAfkBlackScreenActive(): Boolean = _afkBlackScreenActive.value

        override fun startActiveMacro(macro: Macro): RemoteHostOpResult {
            val s = store ?: return RemoteHostOpResult(false, "Penyimpanan belum siap.")
            val latest = s.getMacroById(macro.id) ?: macro
            if (latest.isPassive) {
                return RemoteHostOpResult(false, "Macro '${latest.name}' adalah Macro Pasif — gunakan toggle Pasif.")
            }
            if ((_engineState.value == EngineState.RUNNING || _engineState.value == EngineState.PAUSED) &&
                _activeMacro.value.id == latest.id
            ) {
                return RemoteHostOpResult(true, "Macro Aktif '${latest.name}' sudah berjalan (ON).")
            }
            val parentSet = s.getMacroSetById(latest.setId)
            MacroSecurity.checkDirectRun(latest, s.effectiveNowMs(), parentSet)?.let { denial ->
                return RemoteHostOpResult(false, MacroSecurity.denialMessage(latest, denial, parentSet))
            }
            if (!MacroAccessibilityService.isConnected.value) {
                return RemoteHostOpResult(false, "Aksesibilitas belum aktif di HP.")
            }
            val (sw, sh) = liveScreenSize(ScreenCaptureService.captureWidth, ScreenCaptureService.captureHeight)
            runMacro(latest, sw, sh)
            return RemoteHostOpResult(true, "Macro Aktif '${latest.name}' (`${latest.remoteId}`) dinyalakan (ON).")
        }

        override fun stopActiveMacro(macro: Macro): RemoteHostOpResult {
            val runningId = runningMacroId()
            return if (runningId == macro.id) {
                stop()
                RemoteHostOpResult(true, "Macro Aktif '${macro.name}' (`${macro.remoteId}`) dihentikan (OFF).")
            } else {
                RemoteHostOpResult(true, "Macro Aktif '${macro.name}' (`${macro.remoteId}`) sudah berhenti (OFF).")
            }
        }

        override fun setPassiveMacroEnabled(macro: Macro, enabled: Boolean): RemoteHostOpResult {
            val s = store ?: return RemoteHostOpResult(false, "Penyimpanan belum siap.")
            val latest = s.getMacroById(macro.id) ?: macro
            if (!latest.isPassive) {
                return RemoteHostOpResult(false, "Macro '${latest.name}' bukan Macro Pasif.")
            }
            if (MacroSecurity.isTampered(latest)) {
                return RemoteHostOpResult(false, "Macro '${latest.name}' gagal verifikasi integritas.")
            }
            val updated = MacroSecurity.togglePassiveEnabled(latest, enabled)
            s.saveMacro(updated)
            if (_activeMacro.value.id == updated.id) _activeMacro.value = updated
            ExecutionLogBus.info("🤖 Bot mengubah Macro Pasif '${updated.name}' → ${if (enabled) "ON" else "OFF"}.")
            return RemoteHostOpResult(
                true,
                "Macro Pasif '${updated.name}' (`${updated.remoteId}`) → ${if (enabled) "ON (Dapat Ditarik)" else "OFF (Dilewati)"}."
            )
        }

        override fun setActionRemoteActive(macro: Macro, actionId: String, active: Boolean): RemoteHostOpResult {
            val s = store ?: return RemoteHostOpResult(false, "Penyimpanan belum siap.")
            val latest = s.getMacroById(macro.id) ?: macro
            val ctrl = latest.actionRemoteControls[actionId]
                ?: return RemoteHostOpResult(false, "Pengaturan bot aksi tidak ditemukan.")
            if (!ctrl.enabled) {
                return RemoteHostOpResult(false, "Aksi ini tidak diaktifkan untuk kontrol bot.")
            }
            val updated = MacroSecurity.setRemoteActionActive(latest, actionId, active)
            s.saveMacro(updated)
            if (_activeMacro.value.id == updated.id) _activeMacro.value = updated
            val label = ctrl.displayName(ctrl.remoteId)
            val statusTxt = when {
                ctrl.mode == com.example.data.RemoteActionMode.ONE_SHOT && active -> "SIAP DIPICU 1× (otomatis kembali OFF)"
                ctrl.mode == com.example.data.RemoteActionMode.ONE_SHOT -> "OFF (Dibatalkan)"
                active -> "ON (Aktif)"
                else -> "OFF (Pasif / Dilewati)"
            }
            ExecutionLogBus.info("🤖 Bot mengubah aksi '$label' di '${updated.name}' → $statusTxt.")
            return RemoteHostOpResult(true, "Aksi '$label' (`${ctrl.remoteId}`) → $statusTxt.")
        }

        override fun setAfkBlackScreen(enabled: Boolean): RemoteHostOpResult {
            setAfkBlackScreenActive(enabled)
            ExecutionLogBus.info(
                if (enabled) "🤖 Bot menyalakan Mode Layar Hitam AFK (ON)."
                else "🤖 Bot mematikan Mode Layar Hitam AFK (OFF)."
            )
            return RemoteHostOpResult(
                true,
                if (enabled) "Mode Layar Hitam AFK dinyalakan (ON)." else "Mode Layar Hitam AFK dimatikan (OFF)."
            )
        }

        override fun captureScreenshotJpeg(): ByteArray? {
            if (!ScreenCaptureService.isCapturing.value) return null
            val first = ScreenCaptureService.captureScaledJpeg(maxDimPx = 960, quality = 70)
            if (first != null && first.isNotEmpty()) return first
            // Brief single retry if a frame was momentarily being swapped during display rotation
            runCatching { Thread.sleep(120L) }
            return if (ScreenCaptureService.isCapturing.value) {
                ScreenCaptureService.captureScaledJpeg(maxDimPx = 960, quality = 70)
            } else null
        }
    }

    fun attachStore(context: Context) {
        appCtx = context.applicationContext
        if (store == null) {
            store = LocalStore.get(context)
        }
        _deviceHealth.value = DeviceHealthReader.read(appCtx)
        MacroSchedulerManager.syncAlarms(context)
        syncRemoteBotListener()
    }

    fun getStore(): LocalStore? = store

    fun setOverlayActive(active: Boolean) {
        _isOverlayActive.value = active
    }

    fun activeTargetName(): String = when (_activeMode.value) {
        AutomationMode.MACRO -> _activeMacro.value.name.ifBlank { "Macro" }
        AutomationMode.LUA -> _activeLuaScript.value?.name?.ifBlank { "Lua" } ?: "Lua"
    }

    fun selectMacro(macro: Macro) {
        _activeMode.value = AutomationMode.MACRO
        _activeMacro.value = macro
    }

    fun selectLuaScript(script: LuaScript) {
        _activeMode.value = AutomationMode.LUA
        _activeLuaScript.value = script
    }

    fun updateActiveMacro(persist: Boolean = true, transform: (Macro) -> Macro) {
        val next = transform(_activeMacro.value)
        _activeMacro.value = next
        if (persist) {
            store?.saveMacro(next)
        }
    }

    private fun rejectIfActiveMacroLocked(): Boolean {
        val cur = _activeMacro.value
        val parentSet = store?.getMacroSetById(cur.setId)
        if (MacroSecurity.isEffectivelyLocked(cur, parentSet)) {
            ExecutionLogBus.warn("Macro '${cur.name}' dikunci dengan sandi — buka kunci di aplikasi untuk mengubah.")
            return true
        }
        return false
    }

    private fun resolveScreenSize(screenW: Int, screenH: Int): Pair<Int, Int> {
        if (screenW > 0 && screenH > 0) return screenW to screenH
        return store?.currentScreenSize() ?: (ScreenCaptureService.captureWidth to ScreenCaptureService.captureHeight)
    }

    private fun liveScreenSize(fallbackW: Int, fallbackH: Int): Pair<Int, Int> {
        val ctx = appCtx
        if (ctx != null) {
            val dm = runCatching { ctx.getSystemService(DisplayManager::class.java) }.getOrNull()
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            if (display != null) {
                val metrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                display.getRealMetrics(metrics)
                if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                    return metrics.widthPixels to metrics.heightPixels
                }
            }
        }
        if (ScreenCaptureService.isCapturing.value && ScreenCaptureService.captureWidth > 0 && ScreenCaptureService.captureHeight > 0) {
            return ScreenCaptureService.captureWidth to ScreenCaptureService.captureHeight
        }
        return store?.currentScreenSize() ?: (fallbackW.coerceAtLeast(1) to fallbackH.coerceAtLeast(1))
    }

    /** Reads exact live display rotation (Surface.ROTATION_*) and real dimensions directly from DisplayManager. */
    private fun readLiveDisplayState(fallbackW: Int, fallbackH: Int): Triple<Int, Int, Int> {
        val ctx = appCtx
        if (ctx != null) {
            val dm = runCatching { ctx.getSystemService(DisplayManager::class.java) }.getOrNull()
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            if (display != null) {
                val rot = display.rotation
                val metrics = DisplayMetrics()
                @Suppress("DEPRECATION")
                display.getRealMetrics(metrics)
                if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                    return Triple(rot, metrics.widthPixels, metrics.heightPixels)
                }
            }
        }
        val (w, h) = liveScreenSize(fallbackW, fallbackH)
        val rot = if (w > h) RecentsDismissGeometry.ROTATION_90 else RecentsDismissGeometry.ROTATION_0
        return Triple(rot, w, h)
    }

    fun deviceCalibration(): com.example.data.DeviceScreenCalibration =
        store?.settings?.value?.screenCalibration ?: com.example.data.DeviceScreenCalibration()

    fun updateDeviceCalibration(calibration: com.example.data.DeviceScreenCalibration): com.example.data.DeviceScreenCalibration {
        val clean = calibration.sanitized()
        store?.saveScreenCalibration(clean)
        ExecutionLogBus.info("🎯 Kalibrasi perangkat disimpan: ${clean.describe()}")
        return clean
    }

    fun addQuickClickMarker(x: Int, y: Int, screenW: Int = 0, screenH: Int = 0): ClickAction? {
        if (rejectIfActiveMacroLocked()) return null
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        val settings = store?.settings?.value
        val tapMs = settings?.defaultTapDurationMs ?: 50L
        var created: ClickAction? = null
        _activeMode.value = AutomationMode.MACRO
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val (ox, oy) = t.unscalePoint(x, y)
            val action = ClickAction(x = ox, y = oy, durationMs = tapMs, delayAfterMs = 300L)
            created = action
            base.copy(actions = base.actions + action)
        }
        ExecutionLogBus.info("Titik klik ditambahkan di ($x, $y).")
        return created
    }

    fun addQuickSwipeMarker(
        x1: Int,
        y1: Int,
        x2: Int,
        y2: Int,
        screenW: Int = 0,
        screenH: Int = 0
    ): SwipeAction? {
        if (rejectIfActiveMacroLocked()) return null
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        var created: SwipeAction? = null
        _activeMode.value = AutomationMode.MACRO
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val (ox1, oy1) = t.unscalePoint(x1, y1)
            val (ox2, oy2) = t.unscalePoint(x2, y2)
            val action = SwipeAction(x1 = ox1, y1 = oy1, x2 = ox2, y2 = oy2, durationMs = 350L, delayAfterMs = 300L)
            created = action
            base.copy(actions = base.actions + action)
        }
        ExecutionLogBus.info("Swipe ditambahkan ($x1,$y1) → ($x2,$y2).")
        return created
    }

    fun addQuickImageAction(
        imageName: String,
        threshold: Float = 0.80f,
        region: Region? = null,
        screenW: Int = 0,
        screenH: Int = 0
    ) {
        if (rejectIfActiveMacroLocked()) return
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        _activeMode.value = AutomationMode.MACRO
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val storedRegion = region?.let { t.unscaleRegion(it) }
            base.copy(
                actions = base.actions + ImageAction(
                    imageName = imageName,
                    threshold = threshold,
                    timeoutMs = 3000L,
                    region = storedRegion,
                    clickOnFound = true
                )
            )
        }
        ExecutionLogBus.image("Aksi Deteksi Gambar '$imageName' ditambahkan ke '${_activeMacro.value.name}'.")
    }

    fun bindImageToAction(actionId: String, imageName: String, appendExtraFrame: Boolean = false) {
        _activeMode.value = AutomationMode.MACRO
        val delayWatchTarget = com.example.data.DelayWatchSupport.parseRuleTargetId(actionId)
        if (delayWatchTarget != null) {
            val (ownerActionId, ruleId) = delayWatchTarget
            updateActiveMacro(persist = true) { macro ->
                macro.updateDelayWatchRule(ownerActionId, ruleId) { rule ->
                    rule.copy(
                        conditionType = com.example.data.DelayWatchConditionType.IMAGE,
                        imageName = imageName
                    )
                }
            }
            ExecutionLogBus.image("Gambar '$imageName' dipasang ke Pantau Selama Jeda.")
            return
        }
        updateActiveMacro(persist = true) { macro ->
            macro.updateAnyAction(actionId) { a ->
                when (a) {
                    is ImageAction -> {
                        if (appendExtraFrame && a.imageName.isNotBlank()) {
                            val updatedExtras = (a.extraImageNames + imageName)
                                .map { it.trim() }
                                .filter { it.isNotBlank() && it != a.imageName }
                                .distinct()
                                .take(9)
                            a.copy(extraImageNames = updatedExtras)
                        } else {
                            a.copy(
                                imageName = imageName,
                                extraImageNames = a.extraImageNames.filter { it != imageName }
                            )
                        }
                    }
                    is TrackObjectAction -> {
                        if (appendExtraFrame && a.imageName.isNotBlank()) {
                            val updatedExtras = (a.extraImageNames + imageName)
                                .map { it.trim() }
                                .filter { it.isNotBlank() && it != a.imageName }
                                .distinct()
                                .take(3)
                            a.copy(extraImageNames = updatedExtras)
                        } else {
                            a.copy(
                                imageName = imageName,
                                extraImageNames = a.extraImageNames.filter { it != imageName }
                            )
                        }
                    }
                    else -> a
                }
            }
        }
        ExecutionLogBus.image(
            if (appendExtraFrame) "Gambar tambahan '$imageName' ditambahkan ke aksi multi-scan."
            else "Gambar '$imageName' dipasang ke aksi deteksi."
        )
    }

    fun bindRegionToAction(actionId: String, region: Region, screenW: Int = 0, screenH: Int = 0) {
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        _activeMode.value = AutomationMode.MACRO
        val delayWatchTarget = com.example.data.DelayWatchSupport.parseRuleTargetId(actionId)
        if (delayWatchTarget != null) {
            val (ownerActionId, ruleId) = delayWatchTarget
            updateActiveMacro(persist = true) { macro ->
                val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
                val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
                val storedRegion = t.unscaleRegion(region)
                base.updateDelayWatchRule(ownerActionId, ruleId) { rule ->
                    rule.copy(region = storedRegion)
                }
            }
            ExecutionLogBus.info("Area Pantau Selama Jeda (${region.left},${region.top})–(${region.right},${region.bottom}) disimpan.")
            return
        }
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val storedRegion = t.unscaleRegion(region)
            base.updateAnyAction(actionId) { a ->
                when (a) {
                    is TextAction -> a.copy(region = storedRegion)
                    is ImageAction -> a.copy(region = storedRegion)
                    is TrackObjectAction -> a.copy(region = storedRegion)
                    is com.example.data.SelectAccountAction -> a.copy(region = storedRegion)
                    is com.example.data.VariableAction -> a.copy(region = storedRegion)
                    else -> a
                }
            }
        }
        ExecutionLogBus.info("Area baca (${region.left},${region.top})–(${region.right},${region.bottom}) disimpan.")
    }

    fun addRecordedGestures(gestures: List<RecordedGesture>, screenW: Int = 0, screenH: Int = 0) {
        if (gestures.isEmpty()) return
        if (rejectIfActiveMacroLocked()) return
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        _activeMode.value = AutomationMode.MACRO
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val storedGestures = gestures.map { t.unscaleRecordedGesture(it) }
            base.copy(actions = base.actions + RecordAction(gestures = storedGestures))
        }
        ExecutionLogBus.action("Rekaman (${gestures.size} gestur) ditambahkan ke '${_activeMacro.value.name}'.")
    }

    fun addQuickZoomMarker(cx: Int, cy: Int, zoomIn: Boolean = true, screenW: Int = 0, screenH: Int = 0) {
        if (rejectIfActiveMacroLocked()) return
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        _activeMode.value = AutomationMode.MACRO
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val (ox, oy) = t.unscalePoint(cx, cy)
            base.copy(actions = base.actions + ZoomAction(cx = ox, cy = oy, zoomIn = zoomIn))
        }
        ExecutionLogBus.info("${if (zoomIn) "Zoom In" else "Zoom Out"} ditambahkan di ($cx, $cy).")
    }

    private fun unscaleActionForStorage(t: ResolutionScaler.ScreenTransform, action: Action): Action = when (action) {
        is ClickAction -> {
            val (ox, oy) = t.unscalePoint(action.x, action.y)
            action.copy(x = ox, y = oy)
        }
        is LongPressAction -> {
            val (ox, oy) = t.unscalePoint(action.x, action.y)
            action.copy(x = ox, y = oy)
        }
        is SwipeAction -> {
            val (ox1, oy1) = t.unscalePoint(action.x1, action.y1)
            val (ox2, oy2) = t.unscalePoint(action.x2, action.y2)
            action.copy(x1 = ox1, y1 = oy1, x2 = ox2, y2 = oy2)
        }
        is ZoomAction -> {
            val (ox, oy) = t.unscalePoint(action.cx, action.cy)
            action.copy(cx = ox, cy = oy)
        }
        is ColorAction -> {
            val (ox, oy) = t.unscalePoint(action.x, action.y)
            action.copy(x = ox, y = oy)
        }
        else -> action
    }

    fun addActionFromOverlay(
        ref: ContainerRef,
        action: Action,
        screenW: Int = 0,
        screenH: Int = 0,
        branchId: String = ""
    ) {
        if (rejectIfActiveMacroLocked()) return
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        _activeMode.value = AutomationMode.MACRO
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val storedAction = unscaleActionForStorage(t, action)
            base.insertIntoAnyContainer(ref, storedAction, branchId)
        }
    }

    fun moveActionToBranchFromOverlay(actionId: String, targetBranchId: String) {
        if (rejectIfActiveMacroLocked()) return
        updateActiveMacro(persist = true) { macro ->
            macro.moveActionToBranch(actionId, targetBranchId)
        }
    }

    fun addBannedImageToActiveMacro(imageName: String) {
        if (rejectIfActiveMacroLocked()) return
        val clean = imageName.trim()
        if (clean.isBlank()) return
        updateActiveMacro(persist = true) { macro ->
            macro.copy(
                bannedGuardEnabled = true,
                bannedImages = (macro.bannedImages + clean).distinct()
            )
        }
        ExecutionLogBus.image("⛔ Gambar terlarang '$clean' ditambahkan ke Guard Banned (selalu aktif).")
    }

    fun addBannedColorToActiveMacro(
        screenX: Int,
        screenY: Int,
        hexColor: String,
        screenW: Int = 0,
        screenH: Int = 0,
        tolerance: Int = 22,
        matchSamplePointOnly: Boolean = false,
        label: String = ""
    ) {
        if (rejectIfActiveMacroLocked()) return
        val parsed = com.example.vision.ColorUtil.parseHex(hexColor) ?: return
        val cleanHex = com.example.vision.ColorUtil.toHex(parsed)
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val (ax, ay) = if (screenX >= 0 && screenY >= 0) t.unscalePoint(screenX, screenY) else (-1 to -1)
            val entry = com.example.data.BannedColor(
                colorHex = cleanHex,
                label = label.trim(),
                sampleX = ax,
                sampleY = ay,
                tolerance = tolerance.coerceIn(0, 100),
                matchSamplePointOnly = matchSamplePointOnly && ax >= 0 && ay >= 0
            )
            val exists = base.bannedColors.any {
                it.colorHex.equals(cleanHex, ignoreCase = true) && it.sampleX == ax && it.sampleY == ay
            }
            val nextColors = if (exists) base.bannedColors else base.bannedColors + entry
            base.copy(
                bannedGuardEnabled = true,
                bannedColors = nextColors
            )
        }
        val ptTag = if (screenX >= 0 && screenY >= 0) " dari titik ($screenX, $screenY)" else ""
        ExecutionLogBus.color("⛔ Warna terlarang $cleanHex$ptTag ditambahkan ke Guard Banned (selalu aktif).")
    }

    fun addBannedColorToImageAction(
        actionId: String,
        screenX: Int,
        screenY: Int,
        hexColor: String,
        screenW: Int = 0,
        screenH: Int = 0,
        tolerance: Int = 22,
        matchSamplePointOnly: Boolean = false
    ) {
        if (rejectIfActiveMacroLocked()) return
        val parsed = com.example.vision.ColorUtil.parseHex(hexColor) ?: return
        val cleanHex = com.example.vision.ColorUtil.toHex(parsed)
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val (ax, ay) = if (screenX >= 0 && screenY >= 0) t.unscalePoint(screenX, screenY) else (-1 to -1)
            val entry = com.example.data.BannedColor(
                colorHex = cleanHex,
                sampleX = ax,
                sampleY = ay,
                tolerance = tolerance.coerceIn(0, 100),
                matchSamplePointOnly = matchSamplePointOnly && ax >= 0 && ay >= 0
            )
            base.updateAnyAction(actionId) { a ->
                if (a is ImageAction) {
                    val exists = a.bannedColors.any {
                        it.colorHex.equals(cleanHex, ignoreCase = true) && it.sampleX == ax && it.sampleY == ay
                    }
                    if (exists) a else a.copy(bannedColors = a.bannedColors + entry)
                } else a
            }
        }
        ExecutionLogBus.color("⛔ Warna terlarang $cleanHex ($screenX, $screenY) ditambahkan ke aksi Deteksi Gambar.")
    }

    fun addColorActionFromOverlay(
        screenX: Int,
        screenY: Int,
        hexColor: String,
        screenW: Int = 0,
        screenH: Int = 0,
        tolerance: Int = 18
    ) {
        if (rejectIfActiveMacroLocked()) return
        val parsed = com.example.vision.ColorUtil.parseHex(hexColor) ?: return
        val cleanHex = com.example.vision.ColorUtil.toHex(parsed)
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        _activeMode.value = AutomationMode.MACRO
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val (ax, ay) = t.unscalePoint(screenX, screenY)
            base.copy(
                actions = base.actions + ColorAction(
                    x = ax,
                    y = ay,
                    color = cleanHex,
                    tolerance = tolerance.coerceIn(0, 100)
                )
            )
        }
        ExecutionLogBus.color("Deteksi Warna $cleanHex di ($screenX, $screenY) ditambahkan.")
    }

    fun addStuckActionFromOverlay(ref: ContainerRef, action: Action, screenW: Int = 0, screenH: Int = 0) {
        if (rejectIfActiveMacroLocked()) return
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        _activeMode.value = AutomationMode.MACRO
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val storedAction = unscaleActionForStorage(t, action)
            val wasEmpty = base.stuckActions.isEmpty()
            base.copy(
                stuckActions = base.stuckActions.insertInto(ref, storedAction),
                stuckRecoveryMode = if (wasEmpty) StuckRecoveryMode.RUN_WATCHDOG_ACTIONS else base.stuckRecoveryMode,
                autoRecoverStuckSec = if (wasEmpty && base.autoRecoverStuckSec <= 0) 60 else base.autoRecoverStuckSec
            )
        }
    }

    fun addSwitchAccountActionFromOverlay(ref: ContainerRef, action: Action, screenW: Int = 0, screenH: Int = 0) {
        if (rejectIfActiveMacroLocked()) return
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        _activeMode.value = AutomationMode.MACRO
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val storedAction = unscaleActionForStorage(t, action)
            base.copy(
                accountSwitch = base.accountSwitch.copy(
                    enabled = true,
                    switchActions = base.accountSwitch.switchActions.insertInto(ref, storedAction)
                )
            )
        }
    }

    /**
     * Updates Auto-Scale settings on the active macro WITHOUT password even when [Macro.isLocked] is true,
     * preserving locked actions and security integrity seal.
     */
    fun updateAutoScaleWithoutUnlock(
        autoScaleResolution: Boolean,
        sourceWidth: Int,
        sourceHeight: Int,
        scaleMode: ResolutionScaleMode
    ): Macro {
        val current = _activeMacro.value
        val updated = MacroSecurity.updateAutoScale(
            macro = current,
            autoScaleResolution = autoScaleResolution,
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            scaleMode = scaleMode
        )
        val saved = store?.saveMacro(updated) ?: updated
        _activeMacro.value = saved
        return saved
    }

    fun moveActionFromOverlay(actionId: String, delta: Int) {
        if (rejectIfActiveMacroLocked()) return
        updateActiveMacro(persist = true) { macro ->
            macro.moveAnyAction(actionId, delta)
        }
    }

    fun updateMarkerPosition(
        actionId: String,
        newX: Int,
        newY: Int,
        isEndNode: Boolean = false,
        screenW: Int = 0,
        screenH: Int = 0
    ) {
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val (ox, oy) = t.unscalePoint(newX, newY)
            base.updateAnyAction(actionId) { a ->
                when (a) {
                    is ClickAction -> a.copy(x = ox, y = oy)
                    is LongPressAction -> a.copy(x = ox, y = oy)
                    is SwipeAction -> if (isEndNode) a.copy(x2 = ox, y2 = oy) else a.copy(x1 = ox, y1 = oy)
                    is ZoomAction -> a.copy(cx = ox, cy = oy)
                    is ColorAction -> a.copy(x = ox, y = oy)
                    is TrackObjectAction -> a.copy(targetX = ox, targetY = oy)
                    else -> a
                }
            }
        }
    }

    fun updateTargetFromScreen(
        actionId: String,
        screenX1: Int,
        screenY1: Int,
        screenX2: Int,
        screenY2: Int,
        hexColor: String?,
        screenW: Int,
        screenH: Int
    ) {
        if (rejectIfActiveMacroLocked()) return
        val (sw, sh) = resolveScreenSize(screenW, screenH)
        updateActiveMacro(persist = true) { macro ->
            val base = ResolutionScaler.ensureAuthoringResolution(macro, sw, sh)
            val t = ResolutionScaler.forMacro(base, sw, sh, deviceCalibration())
            val (ox1, oy1) = t.unscalePoint(screenX1, screenY1)
            val (ox2, oy2) = t.unscalePoint(screenX2, screenY2)
            base.updateAnyAction(actionId) { cur ->
                when (cur) {
                    is ClickAction -> cur.copy(x = ox1, y = oy1)
                    is LongPressAction -> cur.copy(x = ox1, y = oy1)
                    is SwipeAction -> cur.copy(x1 = ox1, y1 = oy1, x2 = ox2, y2 = oy2)
                    is ZoomAction -> cur.copy(cx = ox1, cy = oy1)
                    is ColorAction -> cur.copy(x = ox1, y = oy1, color = hexColor ?: cur.color)
                    is TrackObjectAction -> {
                        if (cur.interactionMode == TrackInteractionMode.DRAG_BY_OFFSET) {
                            cur.copy(dragOffsetX = ox2 - ox1, dragOffsetY = oy2 - oy1)
                        } else {
                            cur.copy(targetX = ox1, targetY = oy1)
                        }
                    }
                    else -> cur
                }
            }
        }
    }

    fun updateActionFromOverlay(actionId: String, transform: (Action) -> Action) {
        if (rejectIfActiveMacroLocked()) return
        updateActiveMacro(persist = true) { macro ->
            macro.updateAnyAction(actionId, transform)
        }
    }

    fun removeActionFromOverlay(actionId: String) {
        if (rejectIfActiveMacroLocked()) return
        updateActiveMacro(persist = true) { macro ->
            macro.removeAnyAction(actionId)
        }
    }

    fun publishPickedPixel(x: Int, y: Int, hex: String) {
        _lastPickedPixel.value = PickedPixel(x, y, hex)
        ExecutionLogBus.color("Color Spy: ($x, $y) → $hex")
    }

    fun macroNeedsScreenCapture(macro: Macro): Boolean {
        val localStore = store
        val now = localStore?.effectiveNowMs() ?: System.currentTimeMillis()
        val visited = HashSet<String>()
        fun check(m: Macro): Boolean {
            if (!visited.add(m.id)) return false
            if (m.hasActiveBannedGuard()) return true
            if (m.aiConfig.enabled && (m.aiConfig.detectVisualDeadlock || m.aiConfig.autoRecoverErrors) && VisionAiPluginClient.isInstalled(appCtx)) {
                return true
            }
            val isNoOcrAccountMethod = m.accountSwitch.method == com.example.data.AccountSwitchMethod.CLONE_APP ||
                m.accountSwitch.method == com.example.data.AccountSwitchMethod.PRISM_ROOT
            if (m.accountSwitch.enabled && !isNoOcrAccountMethod && m.accountSwitch.accounts.any { it.enabled }) return true
            for (a in m.allActionsSequence()) {
                val selectUsesOcr = a is com.example.data.SelectAccountAction &&
                    (a.methodOverride ?: m.accountSwitch.method).let {
                        it != com.example.data.AccountSwitchMethod.CLONE_APP &&
                            it != com.example.data.AccountSwitchMethod.PRISM_ROOT
                    }
                if (a is ImageAction || a is TrackObjectAction || a is TextAction || a is ColorAction || a is com.example.data.BranchRouterAction ||
                    (a is com.example.data.VariableAction && a.operation == com.example.data.VariableOperation.READ_OCR_NUMBER) ||
                    selectUsesOcr ||
                    (a is com.example.data.NotifyAction && a.includeScreenshot)
                ) return true
                if (a is RunMacroAction && a.targetMacroId.isNotBlank()) {
                    val linked = localStore?.getMacroById(a.targetMacroId)
                    val linkedSet = if (linked != null) localStore.getMacroSetById(linked.setId) else null
                    if (linked != null && MacroSecurity.checkLinkedRun(linked, now, linkedSet) == null && check(linked)) {
                        return true
                    }
                } else if (a is FinishMacroAction &&
                    a.mode == FinishMacroMode.SWITCH_TO_SPECIFIC_ACTIVE &&
                    a.targetMacroId.isNotBlank()
                ) {
                    val linked = localStore?.getMacroById(a.targetMacroId)
                    val linkedSet = if (linked != null) localStore.getMacroSetById(linked.setId) else null
                    if (linked != null && MacroSecurity.checkDirectRun(linked, now, linkedSet) == null && check(linked)) {
                        return true
                    }
                }
            }
            return false
        }
        return check(macro)
    }

    fun actionNeedsScreenCapture(macro: Macro, action: Action, dryRun: Boolean = false): Boolean {
        val localStore = store
        val visitedActions = HashSet<String>()
        val hasBannedGuard = macro.hasActiveBannedGuard()

        fun checkAction(a: Action, isDry: Boolean): Boolean {
            if (!visitedActions.add("${a.id}:$isDry")) return false
            return when (a) {
                is ImageAction, is TrackObjectAction, is TextAction, is ColorAction -> true
                is com.example.data.BranchRouterAction ->
                    a.rules.any { it.conditionType != com.example.data.BranchConditionType.VARIABLE } ||
                        (hasBannedGuard && a.rules.any { it.clickOnFound })
                is ClickAction, is LongPressAction -> hasBannedGuard
                is com.example.data.VariableAction ->
                    a.operation == com.example.data.VariableOperation.READ_OCR_NUMBER
                is com.example.data.NotifyAction -> a.includeScreenshot
                is com.example.data.SelectAccountAction -> {
                    val eff = a.methodOverride ?: macro.accountSwitch.method
                    val usesOcr = eff != com.example.data.AccountSwitchMethod.CLONE_APP &&
                        eff != com.example.data.AccountSwitchMethod.PRISM_ROOT
                    usesOcr || (!isDry && (a.thenActions.any { checkAction(it, false) } || a.elseActions.any { checkAction(it, false) }))
                }
                is com.example.data.SwitchAccountAction -> {
                    if (isDry) return false
                    val isNoOcr = macro.accountSwitch.method == com.example.data.AccountSwitchMethod.CLONE_APP ||
                        macro.accountSwitch.method == com.example.data.AccountSwitchMethod.PRISM_ROOT
                    !isNoOcr || macro.accountSwitch.switchActions.walk().any { checkAction(it, false) }
                }
                is com.example.data.CheckVariableAction ->
                    !isDry && (a.thenActions.any { checkAction(it, false) } || a.elseActions.any { checkAction(it, false) })
                is com.example.data.LoopAction ->
                    a.actions.any { checkAction(it, isDry) }
                is com.example.data.GoToBranchAction ->
                    !isDry && macro.actionsForBranch(a.targetBranchId).any { checkAction(it, false) }
                is RunMacroAction -> {
                    if (isDry || a.targetMacroId.isBlank()) return false
                    val linked = localStore?.getMacroById(a.targetMacroId) ?: return false
                    macroNeedsScreenCapture(linked)
                }
                else -> false
            }
        }
        return checkAction(action, dryRun)
    }

    fun actionNeedsAccessibility(macro: Macro, action: Action, dryRun: Boolean = false): Boolean {
        val visited = HashSet<String>()
        fun check(a: Action, isDry: Boolean): Boolean {
            if (!visited.add("${a.id}:$isDry")) return false
            return when (a) {
                is ClickAction, is LongPressAction, is SwipeAction -> !isDry
                is ZoomAction, is RecordAction, is com.example.data.ExitAppAction -> true
                is TrackObjectAction -> !isDry
                is ImageAction -> !isDry && (a.clickOnFound || a.thenActions.any { check(it, false) } || a.elseActions.any { check(it, false) })
                is TextAction -> !isDry && (a.clickOnFound || a.thenActions.any { check(it, false) } || a.elseActions.any { check(it, false) })
                is ColorAction -> !isDry && (a.clickOnFound || a.thenActions.any { check(it, false) } || a.elseActions.any { check(it, false) })
                is com.example.data.BranchRouterAction ->
                    !isDry && a.rules.any {
                        it.clickOnFound || it.outcome == com.example.data.BranchOutcomeAction.CALL_BRANCH_RETURN
                    }
                is com.example.data.CheckVariableAction ->
                    !isDry && (a.thenActions.any { check(it, false) } || a.elseActions.any { check(it, false) })
                is com.example.data.LoopAction ->
                    a.actions.any { check(it, isDry) }
                is com.example.data.SelectAccountAction -> {
                    if (isDry) return false
                    val eff = a.methodOverride ?: macro.accountSwitch.method
                    val usesOcr = eff != com.example.data.AccountSwitchMethod.CLONE_APP &&
                        eff != com.example.data.AccountSwitchMethod.PRISM_ROOT
                    usesOcr || a.thenActions.any { check(it, false) } || a.elseActions.any { check(it, false) }
                }
                is com.example.data.SwitchAccountAction ->
                    !isDry && macro.accountSwitch.switchActions.any { check(it, false) }
                is com.example.data.GoToBranchAction ->
                    !isDry && macro.actionsForBranch(a.targetBranchId).any { check(it, false) }
                is RunMacroAction -> !isDry
                else -> false
            }
        }
        return check(action, dryRun)
    }

    /**
     * Runs or dry-runs a single [action] from the Floating Overlay Action Tester using the exact
     * same Android runtime, resolution scaling, Humanizer, OCR, Vision, and PRISM Root logic as
     * full macro execution. Automatically enables Visual Debug for the duration of the test.
     */
    suspend fun testSingleActionFromOverlay(
        action: Action,
        screenWidth: Int = ScreenCaptureService.captureWidth,
        screenHeight: Int = ScreenCaptureService.captureHeight,
        dryRun: Boolean = false
    ): ActionTestResult {
        val kindLabel = action.kind.label
        if (_engineState.value == EngineState.RUNNING || _engineState.value == EngineState.PAUSED) {
            return ActionTestResult(
                actionId = action.id,
                actionKindLabel = kindLabel,
                dryRun = dryRun,
                success = false,
                headline = "Hentikan macro yang sedang berjalan terlebih dahulu."
            ).also { _lastActionTestResult.value = it }
        }
        if (_isTestingAction.value) {
            return ActionTestResult(
                actionId = action.id,
                actionKindLabel = kindLabel,
                dryRun = dryRun,
                success = false,
                headline = "Pengujian aksi lain masih berjalan."
            )
        }
        val macro = _activeMacro.value
        if (actionNeedsAccessibility(macro, action, dryRun) && !MacroAccessibilityService.isConnected.value) {
            return ActionTestResult(
                actionId = action.id,
                actionKindLabel = kindLabel,
                dryRun = dryRun,
                success = false,
                headline = "Layanan Aksesibilitas belum aktif. Aktifkan dulu untuk menguji aksi ini."
            ).also { _lastActionTestResult.value = it }
        }
        val needsCapture = actionNeedsScreenCapture(macro, action, dryRun)
        if (needsCapture && !ScreenCaptureService.isCapturing.value) {
            return ActionTestResult(
                actionId = action.id,
                actionKindLabel = kindLabel,
                dryRun = dryRun,
                success = false,
                headline = "Tangkap Layar belum aktif — aktifkan izin layar untuk pengujian visual/OCR."
            ).also { _lastActionTestResult.value = it }
        }

        _isTestingAction.value = true
        testStopRequested.set(false)
        val prevVisualDebug = _visualDebugEnabled.value
        val prevHighFreq = ScreenCaptureService.highFrequencyCapture
        _visualDebugEnabled.value = true
        if (needsCapture) {
            ScreenCaptureService.highFrequencyCapture = true
        }

        val startedAt = System.currentTimeMillis()
        val result = try {
            withContext(Dispatchers.Default) {
                activeTestJob = coroutineContext[Job]
                val runtime = buildMacroRuntime(
                    macro = macro,
                    localStore = store,
                    fallbackWidth = screenWidth,
                    fallbackHeight = screenHeight,
                    isStoppedCheck = { testStopRequested.get() || !isActive },
                    waitIfPausedFn = {},
                    sleepFn = { ms -> cooperativeTestDelay(ms) },
                    isVisualDebugForced = true,
                    onVariablesChangedFn = { vars -> _liveVariables.value = vars },
                    onMatchFoundFn = { match, label -> flashMatchHighlight(match, label) }
                )
                MacroRunner(runtime).testSingleAction(
                    macro = macro,
                    action = action,
                    dryRun = dryRun,
                    initialVariables = _liveVariables.value
                )
            }
        } catch (_: CancellationException) {
            ActionTestResult(
                actionId = action.id,
                actionKindLabel = kindLabel,
                dryRun = dryRun,
                success = false,
                headline = "Pengujian dibatalkan.",
                elapsedMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L),
                cancelled = true
            )
        } catch (t: Throwable) {
            val msg = t.message ?: t::class.java.simpleName
            ExecutionLogBus.error("Uji aksi gagal: $msg")
            ActionTestResult(
                actionId = action.id,
                actionKindLabel = kindLabel,
                dryRun = dryRun,
                success = false,
                headline = "Error saat menguji: $msg",
                elapsedMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
            )
        } finally {
            ScreenCaptureService.trackingCaptureMode = false
            ScreenCaptureService.highFrequencyCapture = prevHighFreq
            _visualDebugEnabled.value = prevVisualDebug
            activeTestJob = null
            testStopRequested.set(false)
            _isTestingAction.value = false
        }
        _lastActionTestResult.value = result
        return result
    }

    fun togglePlayPause(screenWidth: Int, screenHeight: Int) {
        when (_engineState.value) {
            EngineState.RUNNING -> pause()
            EngineState.PAUSED -> resume()
            EngineState.IDLE, EngineState.ERROR -> {
                if (_activeMode.value == AutomationMode.LUA) {
                    val script = _activeLuaScript.value
                    if (script == null || script.code.isBlank()) {
                        ExecutionLogBus.warn("Pilih atau tulis script Lua terlebih dahulu.")
                        return
                    }
                    runLuaScript(script, screenWidth, screenHeight)
                } else {
                    val macro = _activeMacro.value
                    if (macro.actions.isEmpty()) {
                        ExecutionLogBus.warn("Tambahkan minimal 1 aksi (Klik / Gambar / Rekam) terlebih dahulu.")
                        return
                    }
                    runMacro(macro, screenWidth, screenHeight)
                }
            }
        }
    }

    fun runMacro(
        macro: Macro,
        screenWidth: Int = ScreenCaptureService.captureWidth,
        screenHeight: Int = ScreenCaptureService.captureHeight,
        startInBlackScreen: Boolean = false
    ) {
        stop()
        val effectiveNow = store?.effectiveNowMs() ?: System.currentTimeMillis()
        val parentSet = store?.getMacroSetById(macro.setId)
        MacroSecurity.checkDirectRun(macro, effectiveNow, parentSet)?.let { denial ->
            ExecutionLogBus.error(MacroSecurity.denialMessage(macro, denial, parentSet))
            return
        }
        if (!MacroAccessibilityService.isConnected.value) {
            _engineState.value = EngineState.ERROR
            ExecutionLogBus.error("Accessibility Service belum aktif! Aktifkan di Pengaturan Aksesibilitas.")
            return
        }
        if (macroNeedsScreenCapture(macro) && !ScreenCaptureService.isCapturing.value) {
            ExecutionLogBus.warn("Tangkap layar belum aktif — deteksi gambar/teks/warna tidak dapat melihat layar.")
        }

        selectMacro(macro)
        stopRequested.set(false)
        pausedFlag.set(false)
        skipAccountRequested.set(false)
        _currentLoop.value = 0
        _actionsExecuted.value = 0
        _activeAccountLabel.value = ""
        _liveVariables.value = emptyMap()
        _humanBreakRemainingSec.value = 0
        _thermalPaused.value = false
        _deviceHealth.value = DeviceHealthReader.read(appCtx)
        if (startInBlackScreen) {
            _afkBlackScreenActive.value = true
        }
        _engineState.value = EngineState.RUNNING
        ScreenCaptureService.highFrequencyCapture = true

        val startedAt = System.currentTimeMillis()
        val counter = AtomicInteger(0)
        val watchdogCount = AtomicInteger(0)
        val bannedCount = AtomicInteger(0)
        val accountSwitchCount = AtomicInteger(0)
        val humanBreakCount = AtomicInteger(0)
        val lastVarsRef = java.util.concurrent.atomic.AtomicReference<Map<String, Double>>(emptyMap())
        val localStore = store

        fun publishLiveStats() {
            _liveSessionStats.value = com.example.data.LiveSessionStats(
                macroName = _activeMacro.value.name.ifBlank { macro.name },
                startedAtMs = startedAt,
                loopsCompleted = _currentLoop.value,
                actionsExecuted = counter.get(),
                watchdogRecoveries = watchdogCount.get(),
                bannedBlocks = bannedCount.get(),
                accountSwitches = accountSwitchCount.get(),
                humanBreaks = humanBreakCount.get()
            )
        }
        publishLiveStats()

        val myRunId = runGeneration.incrementAndGet()
        activeJob = engineScope.launch {
            ExecutionLogBus.info(
                "Memulai '${macro.name}' (${macro.actions.size} aksi, loop=${if (macro.loopCount <= 0) "∞" else macro.loopCount})."
            )
            var lastPeriodicReportAt = startedAt
            val periodicReportJob = launch {
                while (isActive && !stopRequested.get()) {
                    delay(15_000L)
                    val cfg = localStore?.notificationConfig?.value ?: continue
                    val intervalMin = cfg.periodicReportMinutes
                    if (intervalMin <= 0 || !cfg.hasAnyRemoteConfigured()) continue
                    val now = System.currentTimeMillis()
                    if (now - lastPeriodicReportAt >= intervalMin * 60_000L) {
                        lastPeriodicReportAt = now
                        val dur = (now - startedAt).coerceAtLeast(0L)
                        val loops = _currentLoop.value
                        val acts = counter.get()
                        val rateL = com.example.data.FarmingStatsCalculator.formatRate(
                            com.example.data.FarmingStatsCalculator.ratePerHour(loops, dur)
                        )
                        val accLine = _activeAccountLabel.value.takeIf { it.isNotBlank() }?.let { "\nAkun: $it" } ?: ""
                        val msg = "Durasi: ${com.example.data.FarmingStatsCalculator.formatDuration(dur)} • Loop: $loops ($rateL/jam) • Aksi: $acts" +
                            "\nWatchdog: ${watchdogCount.get()} • Banned dicegah: ${bannedCount.get()}$accLine"
                        PhoneAlarmAndNotifyManager.dispatchAsync(
                            context = appCtx,
                            config = cfg,
                            title = "Laporan Berkala — ${_activeMacro.value.name.ifBlank { macro.name }}",
                            message = msg,
                            level = com.example.data.NotifyLevel.INFO,
                            sendRemote = true,
                            includeScreenshot = cfg.attachScreenshotOnEvents,
                            triggerPhoneAlarm = false,
                            captureJpeg = { ScreenCaptureService.captureScaledJpeg() }
                        )
                    }
                }
            }
            val deviceGuardJob = launch {
                while (isActive && !stopRequested.get()) {
                    val snap = DeviceHealthReader.read(appCtx)
                    if (snap != null) {
                        _deviceHealth.value = snap
                        val gCfg = localStore?.afkGuardConfig?.value ?: com.example.data.AfkAndDeviceGuardConfig()
                        val decision = com.example.data.DeviceGuardEvaluator.evaluate(gCfg, snap, _thermalPaused.value)
                        val nCfg = localStore?.notificationConfig?.value ?: com.example.data.NotificationConfig()
                        val macroTitle = _activeMacro.value.name.ifBlank { macro.name }
                        when (decision) {
                            com.example.data.DeviceGuardDecision.STOP_LOW_BATTERY -> {
                                val msg = "Baterai ${snap.batteryPercent}% (batas ${gCfg.minBatteryPercent}%, tidak dicas) — macro dihentikan demi keamanan baterai."
                                ExecutionLogBus.warn("🔋 $msg")
                                if (gCfg.notifyOnGuardTrigger) {
                                    PhoneAlarmAndNotifyManager.dispatchAsync(
                                        context = appCtx,
                                        config = nCfg,
                                        title = "Guard Baterai Lemah — $macroTitle",
                                        message = msg,
                                        level = com.example.data.NotifyLevel.WARNING,
                                        sendRemote = nCfg.hasAnyRemoteConfigured(),
                                        includeScreenshot = false,
                                        triggerPhoneAlarm = true
                                    )
                                }
                                stopRequested.set(true)
                                activeJob?.cancel()
                                break
                            }
                            com.example.data.DeviceGuardDecision.STOP_OVERHEAT -> {
                                val tempTxt = com.example.data.DeviceGuardEvaluator.formatTemp(snap.tempCelsius)
                                val msg = "Suhu HP mencapai $tempTxt (batas ${gCfg.maxTempCelsius}°C) — macro dihentikan otomatis."
                                ExecutionLogBus.warn("🌡 $msg")
                                if (gCfg.notifyOnGuardTrigger) {
                                    PhoneAlarmAndNotifyManager.dispatchAsync(
                                        context = appCtx,
                                        config = nCfg,
                                        title = "Guard Suhu Panas — $macroTitle",
                                        message = msg,
                                        level = com.example.data.NotifyLevel.CRITICAL,
                                        sendRemote = nCfg.hasAnyRemoteConfigured(),
                                        includeScreenshot = false,
                                        triggerPhoneAlarm = true
                                    )
                                }
                                stopRequested.set(true)
                                activeJob?.cancel()
                                break
                            }
                            com.example.data.DeviceGuardDecision.PAUSE_OVERHEAT -> {
                                val tempTxt = com.example.data.DeviceGuardEvaluator.formatTemp(snap.tempCelsius)
                                _thermalPaused.value = true
                                pausedFlag.set(true)
                                _engineState.value = EngineState.PAUSED
                                val msg = "Suhu HP $tempTxt (≥ ${gCfg.maxTempCelsius}°C) — macro dijeda sementara untuk mendinginkan HP."
                                ExecutionLogBus.warn("🌡 $msg")
                                if (gCfg.notifyOnGuardTrigger) {
                                    PhoneAlarmAndNotifyManager.dispatchAsync(
                                        context = appCtx,
                                        config = nCfg,
                                        title = "Jeda Pendinginan HP — $macroTitle",
                                        message = msg,
                                        level = com.example.data.NotifyLevel.WARNING,
                                        sendRemote = nCfg.hasAnyRemoteConfigured(),
                                        includeScreenshot = false,
                                        triggerPhoneAlarm = false
                                    )
                                }
                            }
                            com.example.data.DeviceGuardDecision.RESUME_COOLED -> {
                                val tempTxt = com.example.data.DeviceGuardEvaluator.formatTemp(snap.tempCelsius)
                                _thermalPaused.value = false
                                pausedFlag.set(false)
                                _engineState.value = EngineState.RUNNING
                                ExecutionLogBus.info("❄ Suhu HP turun ke $tempTxt — macro dilanjutkan otomatis.")
                            }
                            com.example.data.DeviceGuardDecision.STAY_THERMAL_PAUSED,
                            com.example.data.DeviceGuardDecision.OK -> Unit
                        }
                    }
                    delay(10_000L)
                }
            }
            val autoBlackScreenJob = launch {
                val sec = localStore?.afkGuardConfig?.value?.autoBlackScreenAfterSec ?: 0
                if (sec > 0 && !_afkBlackScreenActive.value) {
                    cooperativeDelay(sec.coerceIn(5, 3600) * 1000L)
                    if (isActive && !stopRequested.get() && _engineState.value == EngineState.RUNNING) {
                        _afkBlackScreenActive.value = true
                        ExecutionLogBus.info("🌙 Layar Hitam AFK otomatis aktif setelah ${sec}d.")
                    }
                }
            }
            val runtime = buildMacroRuntime(
                macro = macro,
                localStore = localStore,
                fallbackWidth = screenWidth,
                fallbackHeight = screenHeight,
                isStoppedCheck = { stopRequested.get() || !isActive },
                waitIfPausedFn = { this@AutomationCoordinator.waitIfPaused() },
                sleepFn = { ms -> cooperativeDelay(ms) },
                isVisualDebugForced = false,
                onActiveMacroSwitchedFn = { target ->
                    selectMacro(target)
                    _currentLoop.value = 0
                },
                onActiveAccountChangedFn = { accountIndex, totalEnabled, account ->
                    _activeAccountLabel.value = if (account != null && totalEnabled > 0) {
                        "👤 $accountIndex/$totalEnabled • ${account.label.ifBlank { "Akun $accountIndex" }}"
                    } else ""
                },
                onAccountStateUpdatedFn = { macroId, lastAccountId, completedAccountId, lastUsedAtMs ->
                    val s = localStore ?: return@buildMacroRuntime
                    val cur = s.getMacroById(macroId) ?: return@buildMacroRuntime
                    val nextAccounts = if (completedAccountId.isNotBlank()) {
                        cur.accountSwitch.accounts.map { acc ->
                            if (acc.id == completedAccountId) acc.copy(lastUsedAt = lastUsedAtMs) else acc
                        }
                    } else cur.accountSwitch.accounts
                    val updated = cur.copy(
                        accountSwitch = cur.accountSwitch.copy(
                            lastAccountId = lastAccountId,
                            accounts = nextAccounts
                        )
                    )
                    s.saveMacro(updated)
                    if (_activeMacro.value.id == updated.id) {
                        _activeMacro.value = updated
                    }
                },
                consumeManualSkipFn = { skipAccountRequested.getAndSet(false) },
                onVariablesChangedFn = { variables ->
                    lastVarsRef.set(variables)
                    _liveVariables.value = variables
                },
                onHumanBreakChangedFn = { remainingSec ->
                    _humanBreakRemainingSec.value = remainingSec.coerceAtLeast(0)
                },
                onWatchdogTriggeredFn = { modeLabel ->
                    val count = watchdogCount.incrementAndGet()
                    publishLiveStats()
                    val cfg = localStore?.notificationConfig?.value ?: return@buildMacroRuntime
                    if (cfg.notifyOnWatchdog && cfg.hasAnyRemoteConfigured()) {
                        PhoneAlarmAndNotifyManager.dispatchAsync(
                            context = appCtx,
                            config = cfg,
                            title = "Watchdog Anti-Macet — ${_activeMacro.value.name.ifBlank { macro.name }}",
                            message = "Recovery #$count ($modeLabel) pada loop #${_currentLoop.value}.",
                            level = com.example.data.NotifyLevel.WARNING,
                            sendRemote = true,
                            includeScreenshot = cfg.attachScreenshotOnEvents,
                            triggerPhoneAlarm = false,
                            captureJpeg = { ScreenCaptureService.captureScaledJpeg() }
                        )
                    }
                },
                onBannedBlockedFn = {
                    bannedCount.incrementAndGet()
                    publishLiveStats()
                },
                onAccountSwitchedFn = { accountLabel ->
                    val count = accountSwitchCount.incrementAndGet()
                    publishLiveStats()
                    val cfg = localStore?.notificationConfig?.value ?: return@buildMacroRuntime
                    if (cfg.notifyOnAccountSwitch && cfg.hasAnyRemoteConfigured()) {
                        PhoneAlarmAndNotifyManager.dispatchAsync(
                            context = appCtx,
                            config = cfg,
                            title = "Ganti Akun — ${_activeMacro.value.name.ifBlank { macro.name }}",
                            message = "Beralih ke akun '$accountLabel' (perpindahan #$count, loop #${_currentLoop.value}).",
                            level = com.example.data.NotifyLevel.INFO,
                            sendRemote = true,
                            includeScreenshot = false,
                            triggerPhoneAlarm = false
                        )
                    }
                },
                onHumanBreakStartedFn = {
                    humanBreakCount.incrementAndGet()
                    publishLiveStats()
                },
                onMatchFoundFn = { match, label ->
                    if (!_visualDebugEnabled.value && localStore?.settings?.value?.showDebugMatchBox != false) {
                        flashMatchHighlight(match, label)
                    }
                },
                onLoopChangedFn = { loop ->
                    _currentLoop.value = loop
                    publishLiveStats()
                },
                onActionExecutedFn = {
                    _actionsExecuted.value = counter.incrementAndGet()
                    publishLiveStats()
                },
                onOneShotConsumedFn = { macroId, actionId ->
                    val s = localStore ?: return@buildMacroRuntime
                    val cur = s.getMacroById(macroId) ?: return@buildMacroRuntime
                    val updated = MacroSecurity.setRemoteActionActive(cur, actionId, false)
                    if (updated !== cur) {
                        s.saveMacro(updated)
                        if (_activeMacro.value.id == updated.id) _activeMacro.value = updated
                    }
                }
            )

            var endReason = "Selesai"
            var errorDetail = ""
            try {
                // Brief settle delay so releasing the floating Play button never cancels action #1
                cooperativeDelay(140L)
                MacroRunner(runtime).run(macro)
                if (stopRequested.get()) {
                    endReason = "Dihentikan"
                }
            } catch (_: CancellationException) {
                endReason = "Dihentikan"
                ExecutionLogBus.info("Macro dihentikan.")
            } catch (t: Throwable) {
                endReason = "Error"
                errorDetail = t.message ?: t::class.java.simpleName
                if (runGeneration.get() == myRunId) {
                    _engineState.value = EngineState.ERROR
                }
                ExecutionLogBus.error("Error: $errorDetail")
            } finally {
                periodicReportJob.cancel()
                deviceGuardJob.cancel()
                autoBlackScreenJob.cancel()
                localStore?.flushClockWatermark()
                val endedAt = System.currentTimeMillis()
                val elapsed = (endedAt - startedAt).coerceAtLeast(0L)
                val finalLoops = _currentLoop.value
                val finalActions = counter.get()
                val finalMacroName = _activeMacro.value.name.ifBlank { macro.name }
                if (elapsed >= 500L || finalActions > 0 || finalLoops > 0 || endReason == "Error") {
                    localStore?.recordFarmingSession(
                        com.example.data.FarmingSessionRecord(
                            macroId = macro.id,
                            macroName = finalMacroName,
                            startedAtMs = startedAt,
                            endedAtMs = endedAt,
                            durationMs = elapsed,
                            loopsCompleted = finalLoops,
                            actionsExecuted = finalActions,
                            watchdogRecoveries = watchdogCount.get(),
                            bannedBlocks = bannedCount.get(),
                            accountSwitches = accountSwitchCount.get(),
                            humanBreaks = humanBreakCount.get(),
                            endReason = endReason,
                            finalVariables = lastVarsRef.get()
                        )
                    )
                }
                val cfg = localStore?.notificationConfig?.value
                if (cfg != null) {
                    val durTxt = com.example.data.FarmingStatsCalculator.formatDuration(elapsed)
                    if (endReason == "Error" && (cfg.notifyOnError || cfg.alarmOnError)) {
                        PhoneAlarmAndNotifyManager.dispatchAsync(
                            context = appCtx,
                            config = cfg,
                            title = "Macro Error — $finalMacroName",
                            message = "$errorDetail\nDurasi: $durTxt • Loop: $finalLoops • Aksi: $finalActions",
                            level = com.example.data.NotifyLevel.CRITICAL,
                            sendRemote = cfg.notifyOnError,
                            includeScreenshot = cfg.attachScreenshotOnEvents,
                            triggerPhoneAlarm = cfg.alarmOnError,
                            captureJpeg = { ScreenCaptureService.captureScaledJpeg() }
                        )
                    } else if (endReason == "Selesai" && (cfg.notifyOnComplete || cfg.alarmOnComplete)) {
                        PhoneAlarmAndNotifyManager.dispatchAsync(
                            context = appCtx,
                            config = cfg,
                            title = "Macro Selesai — $finalMacroName",
                            message = "Durasi: $durTxt • Loop: $finalLoops • Aksi: $finalActions" +
                                "\nWatchdog: ${watchdogCount.get()} • Banned dicegah: ${bannedCount.get()}",
                            level = com.example.data.NotifyLevel.SUCCESS,
                            sendRemote = cfg.notifyOnComplete,
                            includeScreenshot = cfg.attachScreenshotOnEvents,
                            triggerPhoneAlarm = cfg.alarmOnComplete,
                            captureJpeg = { ScreenCaptureService.captureScaledJpeg() }
                        )
                    }
                }
                if (runGeneration.get() == myRunId) {
                    ScreenCaptureService.trackingCaptureMode = false
                    ScreenCaptureService.highFrequencyCapture = false
                    _liveVariables.value = emptyMap()
                    _humanBreakRemainingSec.value = 0
                    _liveSessionStats.value = null
                    _thermalPaused.value = false
                    _afkBlackScreenActive.value = false
                    if (_engineState.value != EngineState.ERROR) {
                        _engineState.value = EngineState.IDLE
                    }
                    pausedFlag.set(false)
                }
                ExecutionLogBus.info("Selesai ($finalActions aksi dalam ${elapsed}ms).")
            }
        }
    }

    fun runLuaScript(script: LuaScript, screenWidth: Int, screenHeight: Int) {
        stop()
        if (!MacroAccessibilityService.isConnected.value) {
            _engineState.value = EngineState.ERROR
            ExecutionLogBus.error("Accessibility Service belum aktif! Aktifkan terlebih dahulu.")
            return
        }

        selectLuaScript(script)
        stopRequested.set(false)
        pausedFlag.set(false)
        _actionsExecuted.value = 0
        _engineState.value = EngineState.RUNNING
        ScreenCaptureService.highFrequencyCapture = true

        val startedAt = System.currentTimeMillis()
        val counter = AtomicInteger(0)
        val localStore = store
        val jitter = localStore?.settings?.value?.defaultJitterPx ?: 0

        activeJob = engineScope.launch {
            ExecutionLogBus.lua("Menjalankan script Lua '${script.name}'...")
            val bridge = object : LuaBridge {
                override val screenWidth: Int = screenWidth
                override val screenHeight: Int = screenHeight
                override fun isStopped(): Boolean = stopRequested.get() || !isActive
                override fun isPaused(): Boolean = pausedFlag.get()

                override fun click(x: Int, y: Int, durationMs: Int): Boolean {
                    val dx = if (jitter > 0) Random.nextInt(-jitter, jitter + 1) else 0
                    val dy = if (jitter > 0) Random.nextInt(-jitter, jitter + 1) else 0
                    val tx = (x + dx).coerceAtLeast(0)
                    val ty = (y + dy).coerceAtLeast(0)
                    ExecutionLogBus.action("Lua click($tx, $ty, ${durationMs}ms)")
                    val ok = runBlocking {
                        FloatingOverlayService.withTouchPassthroughIfNeeded(tx, ty, tx, ty) {
                            MacroAccessibilityService.dispatchClick(tx.toFloat(), ty.toFloat(), durationMs.toLong())
                        }
                    }
                    if (ok) _actionsExecuted.value = counter.incrementAndGet()
                    return ok
                }

                override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean {
                    ExecutionLogBus.action("Lua swipe($x1,$y1 → $x2,$y2, ${durationMs}ms)")
                    val ok = runBlocking {
                        FloatingOverlayService.withTouchPassthroughIfNeeded(x1, y1, x2, y2) {
                            MacroAccessibilityService.dispatchSwipe(
                                x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), durationMs.toLong()
                            )
                        }
                    }
                    if (ok) _actionsExecuted.value = counter.incrementAndGet()
                    return ok
                }

                override fun zoom(cx: Int, cy: Int, zoomIn: Boolean, distancePx: Int, durationMs: Int): Boolean {
                    ExecutionLogBus.action("Lua ${if (zoomIn) "zoomIn" else "zoomOut"}($cx,$cy, ${distancePx}px)")
                    val half = (distancePx.coerceIn(80, 900) / 2) + 20
                    val ok = runBlocking {
                        FloatingOverlayService.withTouchPassthroughIfNeeded(cx - half, cy - half, cx + half, cy + half) {
                            MacroAccessibilityService.dispatchZoom(cx.toFloat(), cy.toFloat(), zoomIn, distancePx, durationMs.toLong())
                        }
                    }
                    if (ok) _actionsExecuted.value = counter.incrementAndGet()
                    return ok
                }

                override fun sleepCooperative(ms: Long) {
                    var remaining = ms
                    while (remaining > 0L) {
                        while (pausedFlag.get() && !stopRequested.get()) Thread.sleep(30L)
                        if (stopRequested.get() || !isActive) throw LuaStopSignal(graceful = false)
                        val chunk = minOf(remaining, 50L)
                        Thread.sleep(chunk)
                        remaining -= chunk
                    }
                }

                override fun getColorArgb(x: Int, y: Int): Int? {
                    val (sw, sh) = resolveScreenSize(0, 0)
                    val argb = ScreenCaptureService.samplePixelArgb(x, y, sw, sh)
                    if (argb == null) ExecutionLogBus.warn("getColor($x,$y): Tangkap layar belum aktif.")
                    return argb
                }

                private val luaScaleCache = HashMap<String, Double>()

                override fun findImage(name: String, threshold: Double, region: Region?): MatchResult? {
                    val tpl = localStore?.loadTemplate(name)
                    if (tpl == null) {
                        ExecutionLogBus.warn("findImage('$name'): gambar tidak ada di pustaka.")
                        return null
                    }
                    val frame = ScreenCaptureService.captureFrame()
                    if (frame == null) {
                        ExecutionLogBus.warn("findImage('$name'): Tangkap layar belum aktif.")
                        return null
                    }
                    val rLeft = region?.left ?: 0
                    val rTop = region?.top ?: 0
                    val rRight = region?.right ?: frame.width
                    val rBottom = region?.bottom ?: frame.height
                    val cacheKey = "$name@${frame.width}x${frame.height}"
                    val cachedScale = luaScaleCache[cacheKey]
                    val triedScales = ArrayList<Double>(2)
                    var match: MatchResult? = null
                    if (cachedScale != null) {
                        triedScales += cachedScale
                        val scaledTpl = tpl.scaled(cachedScale, cachedScale)
                        match = TemplateMatcher.find(frame, scaledTpl, threshold, rLeft, rTop, rRight, rBottom)
                    }
                    if (match == null && (cachedScale == null || kotlin.math.abs(cachedScale - 1.0) >= 0.02)) {
                        triedScales += 1.0
                        match = TemplateMatcher.find(frame, tpl, threshold, rLeft, rTop, rRight, rBottom)
                        if (match != null) luaScaleCache[cacheKey] = 1.0
                    }
                    if (match == null) {
                        val ms = TemplateMatcher.findMultiScale(
                            frame = frame,
                            template = tpl,
                            threshold = threshold,
                            regionLeft = rLeft,
                            regionTop = rTop,
                            regionRight = rRight,
                            regionBottom = rBottom,
                            skipScales = triedScales
                        )
                        if (ms.match != null) {
                            match = ms.match
                            luaScaleCache[cacheKey] = ms.bestScale
                        }
                    }
                    if (match != null && localStore.settings.value.showDebugMatchBox) {
                        flashMatchHighlight(match, "$name ${(match.score * 100).toInt()}%")
                    }
                    return match
                }

                override fun findAllImages(name: String, threshold: Double, maxResults: Int, region: Region?): List<MatchResult> {
                    val tpl = localStore?.loadTemplate(name) ?: return emptyList()
                    val frame = ScreenCaptureService.captureFrame() ?: return emptyList()
                    return if (region != null) {
                        TemplateMatcher.findAll(frame, tpl, threshold, maxResults, region.left, region.top, region.right, region.bottom)
                    } else {
                        TemplateMatcher.findAll(frame, tpl, threshold, maxResults)
                    }
                }

                override fun launchApp(packageName: String, freshStart: Boolean): Boolean {
                    val ctx = appCtx ?: return false
                    val ok = runBlocking {
                        PrismClonerBridge.launchPackageRobust(
                            context = ctx,
                            packageName = packageName,
                            freshStart = freshStart,
                            launchActivity = { intent -> MacroAccessibilityService.launchActivityIntent(intent) },
                            logInfo = { ExecutionLogBus.lua(it) },
                            logWarn = { ExecutionLogBus.warn(it) },
                            logError = { ExecutionLogBus.error(it) }
                        )
                    }
                    if (ok) _actionsExecuted.value = counter.incrementAndGet()
                    return ok
                }

                override fun exitApp(packageName: String, mode: String): Boolean {
                    val ctx = appCtx
                    val clean = packageName.trim()
                    val resolved = if (ctx != null && clean.isNotBlank()) {
                        PrismClonerBridge.resolveUnderlyingTargetPackage(ctx, clean)
                    } else clean
                    val effectivePkg = resolved.ifBlank { MacroAccessibilityService.lastForegroundPackage }
                    val ok = runBlocking {
                        when (mode.lowercase()) {
                            "home" -> MacroAccessibilityService.dispatchGlobalHome()
                            "force_stop" -> {
                                val s = if (effectivePkg.isNotBlank()) {
                                    MacroAccessibilityService.forceStopPackageViaSettings(effectivePkg)
                                } else false
                                MacroAccessibilityService.dispatchGlobalHome() || s
                            }
                            else -> {
                                val rec = MacroAccessibilityService.dispatchGlobalRecents()
                                if (rec) delay(600L)
                                MacroAccessibilityService.dispatchGlobalHome() || rec
                            }
                        }
                    }
                    if (ok) _actionsExecuted.value = counter.incrementAndGet()
                    return ok
                }

                override fun switchPrismAccount(request: PrismSwitchRequest): Boolean {
                    val ctx = appCtx ?: return false
                    val ok = runBlocking {
                        PrismClonerBridge.triggerPrismSwitch(
                            context = ctx,
                            request = request,
                            launchActivity = { intent -> MacroAccessibilityService.launchActivityIntent(intent) },
                            logInfo = { ExecutionLogBus.lua(it) },
                            logWarn = { ExecutionLogBus.warn(it) },
                            logError = { ExecutionLogBus.error(it) }
                        )
                    }
                    if (ok) _actionsExecuted.value = counter.incrementAndGet()
                    return ok
                }

                override fun log(message: String) = ExecutionLogBus.lua(message)
            }

            val result = SandboxedLuaEngine.execute(script.code, bridge)
            val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
            val isError = result.isFailure && result.exceptionOrNull() !is LuaStopSignal && !stopRequested.get()
            if (isError) {
                ExecutionLogBus.error("Lua Error: ${result.exceptionOrNull()?.message}")
            }
            ScreenCaptureService.highFrequencyCapture = false
            _engineState.value = if (isError) EngineState.ERROR else EngineState.IDLE
            pausedFlag.set(false)
            ExecutionLogBus.info("Lua selesai (${counter.get()} aksi dalam ${elapsed}ms).")
        }
    }

    private fun flashMatchHighlight(match: MatchResult, label: String) {
        val highlight = MatchHighlight(match, label)
        _matchHighlight.value = highlight
        engineScope.launch {
            delay(750L)
            _matchHighlight.update { cur -> if (cur?.timestampMs == highlight.timestampMs) null else cur }
        }
    }

    fun pause() {
        if (_engineState.value == EngineState.RUNNING) {
            pausedFlag.set(true)
            _engineState.value = EngineState.PAUSED
            ExecutionLogBus.info("Dijeda.")
        }
    }

    fun resume() {
        if (_engineState.value == EngineState.PAUSED) {
            pausedFlag.set(false)
            _thermalPaused.value = false
            _engineState.value = EngineState.RUNNING
            ExecutionLogBus.info("Dilanjutkan.")
        }
    }

    fun stop() {
        cancelActionTest()
        stopRequested.set(true)
        pausedFlag.set(false)
        skipAccountRequested.set(false)
        _activeAccountLabel.value = ""
        _liveVariables.value = emptyMap()
        _humanBreakRemainingSec.value = 0
        _liveSessionStats.value = null
        _thermalPaused.value = false
        _afkBlackScreenActive.value = false
        ScreenCaptureService.highFrequencyCapture = false
        activeJob?.cancel()
        activeJob = null
        if (_engineState.value != EngineState.IDLE) {
            _engineState.value = EngineState.IDLE
            ExecutionLogBus.info("Dihentikan.")
        }
    }

    private suspend fun waitIfPaused() {
        while (pausedFlag.get() && !stopRequested.get()) {
            delay(40L)
        }
    }

    private suspend fun cooperativeDelay(totalMs: Long) {
        var remaining = totalMs
        while (remaining > 0L && !stopRequested.get()) {
            waitIfPaused()
            val chunk = minOf(remaining, 50L)
            delay(chunk)
            remaining -= chunk
        }
    }

    private suspend fun cooperativeTestDelay(totalMs: Long) {
        var remaining = totalMs
        while (remaining > 0L && !testStopRequested.get()) {
            val chunk = minOf(remaining, 40L)
            delay(chunk)
            remaining -= chunk
        }
    }

    @Suppress("LongParameterList")
    private fun buildMacroRuntime(
        macro: Macro,
        localStore: LocalStore?,
        fallbackWidth: Int,
        fallbackHeight: Int,
        isStoppedCheck: () -> Boolean,
        waitIfPausedFn: suspend () -> Unit,
        sleepFn: suspend (Long) -> Unit,
        isVisualDebugForced: Boolean,
        onActiveMacroSwitchedFn: (Macro) -> Unit = {},
        onActiveAccountChangedFn: (Int, Int, com.example.data.AccountProfile?) -> Unit = { _, _, _ -> },
        onAccountStateUpdatedFn: (String, String, String, Long) -> Unit = { _, _, _, _ -> },
        consumeManualSkipFn: () -> Boolean = { false },
        onVariablesChangedFn: (Map<String, Double>) -> Unit = {},
        onHumanBreakChangedFn: (Int) -> Unit = {},
        onWatchdogTriggeredFn: (String) -> Unit = {},
        onBannedBlockedFn: (String) -> Unit = {},
        onAccountSwitchedFn: (String) -> Unit = {},
        onHumanBreakStartedFn: (Int) -> Unit = {},
        onMatchFoundFn: (MatchResult, String) -> Unit = { _, _ -> },
        onLoopChangedFn: (Int) -> Unit = {},
        onActionExecutedFn: () -> Unit = {},
        onOneShotConsumedFn: (String, String) -> Unit = { _, _ -> }
    ): MacroRuntime = object : MacroRuntime {
        override val screenWidth: Int get() = liveScreenSize(fallbackWidth, fallbackHeight).first
        override val screenHeight: Int get() = liveScreenSize(fallbackWidth, fallbackHeight).second
        override fun screenCalibration(): com.example.data.DeviceScreenCalibration = deviceCalibration()
        override fun isStopped(): Boolean = isStoppedCheck()
        override suspend fun waitIfPaused() = waitIfPausedFn()
        override suspend fun sleep(ms: Long) = sleepFn(ms)
        override suspend fun click(x: Int, y: Int, durationMs: Long): Boolean =
            FloatingOverlayService.withTouchPassthroughIfNeeded(x, y, x, y) {
                MacroAccessibilityService.dispatchClick(x.toFloat(), y.toFloat(), durationMs)
            }

        override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean =
            FloatingOverlayService.withTouchPassthroughIfNeeded(
                minOf(x1, x2), minOf(y1, y2), maxOf(x1, x2), maxOf(y1, y2)
            ) {
                MacroAccessibilityService.dispatchSwipe(x1.toFloat(), y1.toFloat(), x2.toFloat(), y2.toFloat(), durationMs)
            }

        override suspend fun swipeCurved(
            x1: Int,
            y1: Int,
            cx: Int,
            cy: Int,
            x2: Int,
            y2: Int,
            durationMs: Long
        ): Boolean = FloatingOverlayService.withTouchPassthroughIfNeeded(
            minOf(x1, cx, x2), minOf(y1, cy, y2), maxOf(x1, cx, x2), maxOf(y1, cy, y2)
        ) {
            MacroAccessibilityService.dispatchCurvedSwipe(
                x1.toFloat(), y1.toFloat(), cx.toFloat(), cy.toFloat(), x2.toFloat(), y2.toFloat(), durationMs
            )
        }

        override suspend fun zoom(cx: Int, cy: Int, zoomIn: Boolean, distancePx: Int, durationMs: Long): Boolean {
            val reach = (distancePx.coerceIn(80, 900) / 2) + 12
            return FloatingOverlayService.withTouchPassthroughIfNeeded(
                cx - reach, cy - reach, cx + reach, cy + reach
            ) {
                MacroAccessibilityService.dispatchZoom(cx.toFloat(), cy.toFloat(), zoomIn, distancePx, durationMs)
            }
        }

        override suspend fun playRecordedGesture(gesture: RecordedGesture, speed: Float): Boolean {
            var minX = Int.MAX_VALUE
            var minY = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE
            var maxY = Int.MIN_VALUE
            for (s in gesture.strokes) {
                var i = 0
                while (i + 1 < s.points.size) {
                    val px = s.points[i]
                    val py = s.points[i + 1]
                    if (px < minX) minX = px
                    if (py < minY) minY = py
                    if (px > maxX) maxX = px
                    if (py > maxY) maxY = py
                    i += 2
                }
            }
            if (minX > maxX || minY > maxY) {
                return MacroAccessibilityService.dispatchRecordedGesture(gesture, speed)
            }
            return FloatingOverlayService.withTouchPassthroughIfNeeded(minX, minY, maxX, maxY) {
                MacroAccessibilityService.dispatchRecordedGesture(gesture, speed)
            }
        }

        override suspend fun exitApp(
            mode: ExitAppMode,
            packageName: String,
            recentsSwipeDirection: RecentsSwipeDirection,
            forceStopBackground: Boolean
        ): Boolean {
            val cleanPkg = packageName.trim()
            val resolvedPkg = appCtx?.let { ctx ->
                if (cleanPkg.isNotBlank()) PrismClonerBridge.resolveUnderlyingTargetPackage(ctx, cleanPkg) else ""
            }.orEmpty().ifBlank { cleanPkg }
            val effectivePkg = resolvedPkg.ifBlank { MacroAccessibilityService.lastForegroundPackage }
            val resolvedAppLabel = if (effectivePkg.isNotBlank()) {
                runCatching {
                    val pm = appCtx?.packageManager
                    val ai = pm?.getApplicationInfo(effectivePkg, 0)
                    if (ai != null) pm.getApplicationLabel(ai).toString() else ""
                }.getOrDefault("")
            } else ""

            val ok = when (mode) {
                ExitAppMode.HOME_ONLY -> {
                    val h = MacroAccessibilityService.dispatchGlobalHome()
                    sleepFn(350L)
                    h
                }
                ExitAppMode.BACK_THEN_HOME -> {
                    MacroAccessibilityService.dispatchGlobalBack()
                    sleepFn(250L)
                    MacroAccessibilityService.dispatchGlobalBack()
                    sleepFn(250L)
                    val h = MacroAccessibilityService.dispatchGlobalHome()
                    sleepFn(350L)
                    h
                }
                ExitAppMode.FORCE_STOP_APP -> {
                    val stopped = if (effectivePkg.isNotBlank()) {
                        MacroAccessibilityService.forceStopPackageViaSettings(effectivePkg)
                    } else {
                        ExecutionLogBus.warn("Paksa Berhenti: belum ada aplikasi target terdeteksi — kembali ke Home.")
                        false
                    }
                    sleepFn(250L)
                    val h = MacroAccessibilityService.dispatchGlobalHome()
                    sleepFn(350L)
                    stopped || h
                }
                ExitAppMode.CLOSE_RECENT_AND_HOME -> {
                    val (beforeRot, beforeW, beforeH) = readLiveDisplayState(fallbackWidth, fallbackHeight)
                    val openedRecents = MacroAccessibilityService.dispatchGlobalRecents()
                    if (openedRecents) {
                        sleepFn(900L)
                        val dismissedByNode = if (resolvedAppLabel.isNotBlank()) {
                            MacroAccessibilityService.tryDismissRecentCard(resolvedAppLabel)
                        } else false
                        if (dismissedByNode) {
                            ExecutionLogBus.action("Tutup Recent langsung via kartu '$resolvedAppLabel'.")
                        } else {
                            val (afterRot, afterW, afterH) = readLiveDisplayState(fallbackWidth, fallbackHeight)
                            val swipe = RecentsDismissGeometry.computeSwipe(
                                beforeRotation = beforeRot,
                                beforeWidth = beforeW,
                                beforeHeight = beforeH,
                                afterRotation = afterRot,
                                afterWidth = afterW,
                                afterHeight = afterH,
                                sdkInt = Build.VERSION.SDK_INT,
                                direction = recentsSwipeDirection
                            )
                            ExecutionLogBus.action(
                                "Tutup Recent (${swipe.description}, rot ${RecentsDismissGeometry.rotationDegrees(beforeRot)}°→${RecentsDismissGeometry.rotationDegrees(afterRot)}°, ${afterW}×${afterH}) fling (${swipe.x1.toInt()},${swipe.y1.toInt()})→(${swipe.x2.toInt()},${swipe.y2.toInt()})"
                            )
                            MacroAccessibilityService.dispatchSwipe(swipe.x1, swipe.y1, swipe.x2, swipe.y2, 145L)
                        }
                        sleepFn(500L)
                    }
                    if (forceStopBackground && effectivePkg.isNotBlank()) {
                        MacroAccessibilityService.forceStopPackageViaSettings(effectivePkg)
                        sleepFn(220L)
                    }
                    val h = MacroAccessibilityService.dispatchGlobalHome()
                    sleepFn(350L)
                    openedRecents || h
                }
            }
            if (effectivePkg.isNotBlank()) {
                runCatching {
                    val am = appCtx?.getSystemService(ActivityManager::class.java)
                    @Suppress("DEPRECATION")
                    am?.killBackgroundProcesses(effectivePkg)
                }
            }
            return ok
        }

        override suspend fun launchApp(packageName: String, freshStart: Boolean): Boolean {
            val ctx = appCtx ?: return false
            return PrismClonerBridge.launchPackageRobust(
                context = ctx,
                packageName = packageName,
                freshStart = freshStart,
                launchActivity = { intent -> MacroAccessibilityService.launchActivityIntent(intent) },
                logInfo = { ExecutionLogBus.action(it) },
                logWarn = { ExecutionLogBus.warn(it) },
                logError = { ExecutionLogBus.error(it) }
            )
        }

        override fun isPrismRootPackage(packageName: String): Boolean {
            val ctx = appCtx ?: return PrismProtocol.isPrismStubPackageName(packageName)
            return PrismClonerBridge.isRootDelegationPackage(ctx, packageName)
        }

        override suspend fun switchPrismAccount(request: PrismSwitchRequest): Boolean {
            val ctx = appCtx ?: return false
            return PrismClonerBridge.triggerPrismSwitch(
                context = ctx,
                request = request,
                launchActivity = { intent -> MacroAccessibilityService.launchActivityIntent(intent) },
                logInfo = { ExecutionLogBus.action(it) },
                logWarn = { ExecutionLogBus.warn(it) },
                logError = { ExecutionLogBus.error(it) }
            )
        }

        override fun setTrackingBoost(enabled: Boolean) {
            ScreenCaptureService.trackingCaptureMode = enabled
        }

        override fun captureFrame(): Frame? = ScreenCaptureService.captureFrame()
        override fun samplePixelArgb(x: Int, y: Int): Int? =
            ScreenCaptureService.samplePixelArgb(x, y, screenWidth, screenHeight)
        private val ocrCache = LinkedHashMap<String, Triple<Long, Long, List<OcrBlock>>>(8, 0.75f, true)

        override suspend fun recognizeText(region: Region?): List<OcrBlock> =
            recognizeText(region, enhanced = false, numericHint = false)

        override suspend fun recognizeText(region: Region?, enhanced: Boolean): List<OcrBlock> =
            recognizeText(region, enhanced = enhanced, numericHint = false)

        override suspend fun recognizeText(
            region: Region?,
            enhanced: Boolean,
            numericHint: Boolean
        ): List<OcrBlock> {
            val liveW = screenWidth.coerceAtLeast(1)
            val liveH = screenHeight.coerceAtLeast(1)
            val cacheKey = "${region?.left ?: -1},${region?.top ?: -1},${region?.right ?: -1},${region?.bottom ?: -1}|$enhanced|$numericHint"
            val nowMs = System.currentTimeMillis()
            val cached = synchronized(ocrCache) {
                ocrCache[cacheKey]?.takeIf { nowMs - it.second <= 2500L }
            }
            val cap = ScreenCaptureService.captureOcrRegion(
                region = region,
                liveW = liveW,
                liveH = liveH,
                skipIfFingerprintEquals = cached?.first
            ) ?: return emptyList()

            if (cap.bitmap == null && cached != null && cap.fingerprint == cached.first) {
                return cached.third
            }
            val cropBmp = cap.bitmap ?: return emptyList()
            return try {
                val rawBlocks = ScreenTextRecognizer.recognizeCrop(
                    cropBitmap = cropBmp,
                    cropX = cap.cropX,
                    cropY = cap.cropY,
                    cropW = cap.cropW,
                    cropH = cap.cropH,
                    isCropped = cap.isCropped,
                    enhanced = enhanced,
                    numericHint = numericHint
                )
                val sizeMismatch = cap.fullW != liveW || cap.fullH != liveH
                val mappedBlocks = if (sizeMismatch && rawBlocks.isNotEmpty()) {
                    val invX = liveW.toDouble() / cap.fullW.coerceAtLeast(1).toDouble()
                    val invY = liveH.toDouble() / cap.fullH.coerceAtLeast(1).toDouble()
                    rawBlocks.map { b ->
                        OcrBlock(
                            text = b.text,
                            left = (b.left * invX).toInt(),
                            top = (b.top * invY).toInt(),
                            right = (b.right * invX).toInt(),
                            bottom = (b.bottom * invY).toInt(),
                            confidence = b.confidence
                        )
                    }
                } else {
                    rawBlocks
                }
                synchronized(ocrCache) {
                    ocrCache[cacheKey] = Triple(cap.fingerprint, System.currentTimeMillis(), mappedBlocks)
                    if (ocrCache.size > 6) {
                        val oldest = ocrCache.keys.firstOrNull()
                        if (oldest != null) ocrCache.remove(oldest)
                    }
                }
                mappedBlocks
            } finally {
                cropBmp.recycle()
            }
        }

        override fun loadTemplate(name: String): PreparedTemplate? = localStore?.loadTemplate(name)
        override fun loadMacro(id: String): Macro? = localStore?.getMacroById(id)
        override fun loadMacroSet(id: String): com.example.data.MacroSet? = localStore?.getMacroSetById(id)
        override fun onActiveMacroSwitched(target: Macro) = onActiveMacroSwitchedFn(target)
        override fun onActiveAccountChanged(
            accountIndex: Int,
            totalEnabled: Int,
            account: com.example.data.AccountProfile?
        ) = onActiveAccountChangedFn(accountIndex, totalEnabled, account)

        override fun onAccountStateUpdated(
            macroId: String,
            lastAccountId: String,
            completedAccountId: String,
            lastUsedAtMs: Long
        ) = onAccountStateUpdatedFn(macroId, lastAccountId, completedAccountId, lastUsedAtMs)

        override fun consumeManualSkipAccountRequest(): Boolean = consumeManualSkipFn()
        override fun isVisualDebugEnabled(): Boolean = isVisualDebugForced || _visualDebugEnabled.value
        override fun onVisualDebug(event: VisualDebugEvent) {
            _debugEvents.tryEmit(event)
        }
        override fun onVariablesChanged(variables: Map<String, Double>) = onVariablesChangedFn(variables)
        override fun onHumanBreakChanged(remainingSec: Int) = onHumanBreakChangedFn(remainingSec)
        override fun onWatchdogTriggered(modeLabel: String) = onWatchdogTriggeredFn(modeLabel)
        override fun onBannedBlocked(imageName: String) = onBannedBlockedFn(imageName)
        override fun onAccountSwitched(accountLabel: String) = onAccountSwitchedFn(accountLabel)
        override fun onHumanBreakStarted(durationSec: Int) = onHumanBreakStartedFn(durationSec)
        override suspend fun sendNotification(
            title: String,
            message: String,
            level: com.example.data.NotifyLevel,
            sendRemote: Boolean,
            includeScreenshot: Boolean,
            triggerPhoneAlarm: Boolean
        ) {
            val cfg = localStore?.notificationConfig?.value ?: com.example.data.NotificationConfig()
            PhoneAlarmAndNotifyManager.dispatchAsync(
                context = appCtx,
                config = cfg,
                title = title,
                message = message,
                level = level,
                sendRemote = sendRemote,
                includeScreenshot = includeScreenshot,
                triggerPhoneAlarm = triggerPhoneAlarm,
                captureJpeg = { ScreenCaptureService.captureScaledJpeg() }
            )
        }

        override fun onMatchFound(match: MatchResult, label: String) = onMatchFoundFn(match, label)
        override fun onLoopChanged(loop: Int) = onLoopChangedFn(loop)
        override fun onActionExecuted() = onActionExecutedFn()
        override fun resolveRemoteActionControl(
            macro: Macro,
            actionId: String
        ): com.example.data.ActionRemoteControl? =
            localStore?.getMacroById(macro.id)?.actionRemoteControls?.get(actionId)
                ?: macro.actionRemoteControls[actionId]

        override fun onOneShotRemoteActionConsumed(macroId: String, actionId: String) =
            onOneShotConsumedFn(macroId, actionId)

        override fun resolveActionCalibration(
            macro: Macro,
            actionId: String
        ): com.example.data.ActionCalibrationOverride? =
            localStore?.resolveActionCalibration(macro, actionId)

        override fun loadCalibrationTemplate(fileName: String): PreparedTemplate? =
            localStore?.loadCalibrationTemplate(fileName)

        override suspend fun pressBack(): Boolean = MacroAccessibilityService.dispatchGlobalBack()

        override fun currentForegroundPackage(): String = MacroAccessibilityService.lastForegroundPackage

        override fun isAiPluginAvailable(): Boolean = VisionAiPluginClient.isInstalled(appCtx)

        override suspend fun aiRefineImageMatch(
            frame: Frame,
            template: PreparedTemplate,
            candidates: List<com.example.data.AiMatchCandidate>,
            threshold: Double,
            config: com.example.data.AiPluginConfig
        ): com.example.data.AiMatchVerdict? = VisionAiPluginClient.refineImageMatch(
            context = appCtx,
            frame = frame,
            template = template,
            candidates = candidates,
            threshold = threshold,
            config = config,
            foregroundPackage = MacroAccessibilityService.lastForegroundPackage
        )

        override suspend fun aiDiagnoseScreenError(
            frame: Frame,
            ocrBlocks: List<OcrBlock>,
            foregroundPackage: String,
            expectedPackage: String,
            actionLabel: String,
            unchangedFrames: Int,
            config: com.example.data.AiPluginConfig,
            allowCloud: Boolean
        ): com.example.data.AiScreenDiagnosis? = VisionAiPluginClient.diagnoseScreenError(
            context = appCtx,
            frame = frame,
            ocrBlocks = ocrBlocks,
            foregroundPackage = foregroundPackage,
            expectedPackage = expectedPackage,
            actionLabel = actionLabel,
            unchangedFrames = unchangedFrames,
            config = config,
            allowCloud = allowCloud
        )

        override fun onAiDiagnosis(diagnosis: com.example.data.AiScreenDiagnosis) {
            _lastAiDiagnosis.value = diagnosis
        }

        override fun log(level: LogLevel, message: String) = ExecutionLogBus.log(level, message)
        override fun nowMs(): Long = localStore?.effectiveNowMs() ?: System.currentTimeMillis()
    }
}
