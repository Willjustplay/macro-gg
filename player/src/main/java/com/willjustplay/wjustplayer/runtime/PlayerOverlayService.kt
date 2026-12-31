package com.willjustplay.wjustplayer.runtime

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.example.data.ActionCalibrationKind
import com.example.data.ActionCalibrationOverride
import com.example.data.ActionCalibrationSupport
import com.example.data.DeviceScreenCalibration
import com.example.data.ResolutionScaleMode
import com.example.data.ResolutionScaler
import com.example.vision.TextConditionEvaluator
import com.willjustplay.wjustplayer.R
import com.willjustplay.wjustplayer.data.PlayerStore
import com.willjustplay.wjustplayer.ui.PlayerMainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Play-Only floating control bar for Wjust Player.
 * Contains playback, safe status controls, and local per-device screen calibration
 * (Play/Pause, Stop, AFK, Calibration, Hide Bar, Safe Log, Home, Close).
 * Intentionally omits all macro creation, editing, target markers, crop, record, and `.wjm` mutation controls.
 */
class PlayerOverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var controlBarView: View? = null
    private var controlBarParams: WindowManager.LayoutParams? = null
    private var playPauseBtn: TextView? = null
    private var titleLabel: TextView? = null
    private var statusDot: View? = null
    private var activeAccountRow: LinearLayout? = null
    private var activeAccountBadgeView: TextView? = null
    private var humanBreakBadgeView: TextView? = null
    private var afkBtn: TextView? = null
    private var calibrationBtn: TextView? = null
    private var afkController: PlayerAfkBlackScreenController? = null

    private var hiddenBubbleView: View? = null
    private var hiddenBubbleParams: WindowManager.LayoutParams? = null
    private var logOverlayView: View? = null
    private var logTextView: TextView? = null
    private var logScrollView: ScrollView? = null
    private var calibrationPanelView: View? = null
    private var calibrationAreaView: PlayerCalibrationAreaView? = null
    private var calibrationReopenPanel: Boolean = false
    private var actionCropView: PlayerActionCropView? = null
    private var actionCropScreenshot: Bitmap? = null

    private var isOverlayHidden = false
    private var screenWidth = 1080
    private var screenHeight = 2400

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        PlayerCoordinator.attach(this)
        activeInstance = this
        refreshScreenSize()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            PlayerCoordinator.stop()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Aktifkan izin Overlay (Tampilkan di atas aplikasi lain) terlebih dahulu.", Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }

        if (!startForegroundSafe()) {
            stopSelf()
            return START_NOT_STICKY
        }

        if (controlBarView == null) {
            buildControlBar()
            observeCoordinator()
            PlayerCoordinator.setOverlayActive(true)
        }
        when (intent?.action) {
            ACTION_OPEN_CALIBRATION -> {
                mainHandler.postDelayed({ launchCalibrationAreaPicker(reopenPanel = false) }, 180L)
            }
            ACTION_CALIBRATE_ACTION_IMAGE -> {
                val storageKey = intent.getStringExtra(EXTRA_CAL_STORAGE_KEY).orEmpty()
                val label = intent.getStringExtra(EXTRA_CAL_LABEL).orEmpty()
                if (storageKey.isNotBlank()) {
                    mainHandler.postDelayed(
                        { launchActionCropOverlay(storageKey, label, isImageCrop = true, reopenPanel = false) },
                        180L
                    )
                }
            }
            ACTION_CALIBRATE_ACTION_REGION -> {
                val storageKey = intent.getStringExtra(EXTRA_CAL_STORAGE_KEY).orEmpty()
                val label = intent.getStringExtra(EXTRA_CAL_LABEL).orEmpty()
                if (storageKey.isNotBlank()) {
                    mainHandler.postDelayed(
                        { launchActionCropOverlay(storageKey, label, isImageCrop = false, reopenPanel = false) },
                        180L
                    )
                }
            }
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshScreenSize()
        controlBarView?.let { v ->
            controlBarParams?.let { p ->
                p.x = p.x.coerceIn(0, (screenWidth - dp(40)).coerceAtLeast(0))
                p.y = p.y.coerceIn(0, (screenHeight - dp(40)).coerceAtLeast(0))
                runCatching { windowManager.updateViewLayout(v, p) }
            }
        }
        hiddenBubbleView?.let { v ->
            hiddenBubbleParams?.let { p ->
                p.x = p.x.coerceIn(0, (screenWidth - dp(32)).coerceAtLeast(0))
                p.y = p.y.coerceIn(0, (screenHeight - dp(32)).coerceAtLeast(0))
                runCatching { windowManager.updateViewLayout(v, p) }
            }
        }
        if (calibrationAreaView != null) {
            val reopen = calibrationReopenPanel
            launchCalibrationAreaPicker(reopenPanel = reopen)
        }
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        PlayerCoordinator.setOverlayActive(false)
        PlayerCoordinator.setAfkBlackScreenActive(false)
        afkController?.dismiss()
        afkController = null
        dismissActionCropOverlay()
        dismissCalibrationAreaPicker()
        dismissCalibrationPanel()
        serviceScope.cancel()
        removeViewSafe(controlBarView)
        removeViewSafe(hiddenBubbleView)
        removeViewSafe(logOverlayView)
        controlBarView = null
        hiddenBubbleView = null
        hiddenBubbleParams = null
        logOverlayView = null
        super.onDestroy()
    }

    private fun startForegroundSafe(): Boolean {
        return runCatching {
            val mgr = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notif_channel_overlay),
                    NotificationManager.IMPORTANCE_LOW
                )
                mgr.createNotificationChannel(ch)
            }
            val notif: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_player)
                .setContentTitle(getString(R.string.notif_overlay_title))
                .setContentText(getString(R.string.notif_overlay_text))
                .setOngoing(true)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
            true
        }.getOrDefault(false)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun applyFullScreenCutout(params: WindowManager.LayoutParams) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.fitInsetsTypes = 0
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    private fun readSystemBarInsets(): Rect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val ins = windowManager.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
            )
            return Rect(ins.left, ins.top, ins.right, ins.bottom)
        }
        val real = DisplayMetrics()
        val usable = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(real)
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getMetrics(usable)

        val statusResId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusH = if (statusResId > 0) resources.getDimensionPixelSize(statusResId) else dp(28)
        val navResId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val navFallback = if (navResId > 0) resources.getDimensionPixelSize(navResId) else dp(48)

        val bottomGap = (real.heightPixels - usable.heightPixels).coerceAtLeast(0)
        val sideGap = (real.widthPixels - usable.widthPixels).coerceAtLeast(0)
        val bottomInset = if (bottomGap > 0) bottomGap else if (real.heightPixels >= real.widthPixels) navFallback else 0
        val rightInset = if (sideGap > 0) sideGap else if (real.widthPixels > real.heightPixels) navFallback else 0
        return Rect(0, statusH, rightInset, bottomInset)
    }

    /** Measures actual active system bars/cutouts for Calibration Auto-Detect (avoids fake margins on full-screen Redfinger). */
    private fun detectVisibleSystemBarInsets(): Rect {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wmInsets = windowManager.currentWindowMetrics.windowInsets
            val vis = wmInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            if (vis.left > 0 || vis.top > 0 || vis.right > 0 || vis.bottom > 0) {
                return Rect(vis.left, vis.top, vis.right, vis.bottom)
            }
            val cut = wmInsets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
            return Rect(cut.left, cut.top, cut.right, cut.bottom)
        }
        val real = DisplayMetrics()
        val usable = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(real)
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getMetrics(usable)
        val bottomGap = (real.heightPixels - usable.heightPixels).coerceAtLeast(0)
        val sideGap = (real.widthPixels - usable.widthPixels).coerceAtLeast(0)
        val cutTop = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { windowManager.defaultDisplay.cutout?.safeInsetTop ?: 0 }.getOrDefault(0)
        } else 0
        val cutLeft = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { windowManager.defaultDisplay.cutout?.safeInsetLeft ?: 0 }.getOrDefault(0)
        } else 0
        val cutRight = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { windowManager.defaultDisplay.cutout?.safeInsetRight ?: 0 }.getOrDefault(0)
        } else 0
        val cutBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { windowManager.defaultDisplay.cutout?.safeInsetBottom ?: 0 }.getOrDefault(0)
        } else 0
        return Rect(cutLeft, cutTop, maxOf(sideGap, cutRight), maxOf(bottomGap, cutBottom))
    }

    private fun refreshScreenSize() {
        val dm = runCatching { getSystemService(DisplayManager::class.java) }.getOrNull()
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        if (display != null) {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            display.getRealMetrics(metrics)
            if (metrics.widthPixels > 0 && metrics.heightPixels > 0) {
                screenWidth = metrics.widthPixels
                screenHeight = metrics.heightPixels
                return
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val b = windowManager.currentWindowMetrics.bounds
                screenWidth = b.width().coerceAtLeast(1)
                screenHeight = b.height().coerceAtLeast(1)
            } else {
                val m = DisplayMetrics()
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay.getRealMetrics(m)
                screenWidth = m.widthPixels.coerceAtLeast(1)
                screenHeight = m.heightPixels.coerceAtLeast(1)
            }
        }
    }

    private fun safeAddView(view: View, params: WindowManager.LayoutParams): Boolean {
        return runCatching {
            windowManager.addView(view, params)
            true
        }.getOrDefault(false)
    }

    private fun removeViewSafe(view: View?) {
        if (view != null) {
            runCatching { windowManager.removeView(view) }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildControlBar() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(7), dp(6), dp(7), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E80B1224"))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.parseColor("#22D3EE"))
            }
            elevation = dp(8).toFloat()
        }

        // Compact header showing active macro title + status dot (drag handle)
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) }
        }
        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(5) }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#94A3B8"))
            }
        }
        statusDot = dot
        val title = TextView(this).apply {
            text = PlayerCoordinator.activeMacro.value?.name ?: "Wjust Player"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(180)
        }
        titleLabel = title
        headerRow.addView(dot)
        headerRow.addView(title)
        root.addView(headerRow)

        val accountRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(6), dp(3), dp(4), dp(3))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#11263F"))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.parseColor("#0284C7"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) }
        }
        val accountBadge = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#7DD3FC"))
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4)
            }
        }
        val skipAccBtn = TextView(this).apply {
            text = "⏭"
            setTextColor(Color.WHITE)
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0284C7"))
                cornerRadius = dp(6).toFloat()
            }
            setOnClickListener {
                PlayerCoordinator.requestSkipAccount()
                Toast.makeText(this@PlayerOverlayService, "Pindah ke akun berikutnya...", Toast.LENGTH_SHORT).show()
            }
        }
        accountRow.addView(accountBadge)
        accountRow.addView(skipAccBtn)
        activeAccountRow = accountRow
        activeAccountBadgeView = accountBadge
        root.addView(accountRow)

        val breakBadge = TextView(this).apply {
            text = ""
            visibility = View.GONE
            setTextColor(Color.parseColor("#FDE68A"))
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(3), dp(6), dp(3))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#3B2506"))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.parseColor("#F59E0B"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) }
        }
        humanBreakBadgeView = breakBadge
        root.addView(breakBadge)

        // Single clean playback row: [▶/⏸] [■] [👁] [≡] [⌂] [✕]
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val btnPlay = makeBtn("▶", "#059669") {
            refreshScreenSize()
            val state = PlayerCoordinator.engineState.value
            val active = PlayerCoordinator.activeMacro.value
            if ((state == PlayerEngineState.IDLE || state == PlayerEngineState.ERROR) &&
                active != null &&
                PlayerCoordinator.macroNeedsScreenCapture(active) &&
                !PlayerScreenCaptureService.isCapturing.value
            ) {
                PlayerScreenCapturePermissionActivity.request(this) {
                    serviceScope.launch {
                        PlayerCoordinator.togglePlayPause(screenWidth, screenHeight)
                    }
                }
            } else {
                PlayerCoordinator.togglePlayPause(screenWidth, screenHeight)
            }
        }
        playPauseBtn = btnPlay
        row.addView(btnPlay)

        row.addView(makeBtn("■", "#DC2626") {
            PlayerCoordinator.stop()
        })

        val btnAfk = makeBtn("🌙", "#1E293B") {
            PlayerCoordinator.toggleAfkBlackScreen()
        }
        afkBtn = btnAfk
        row.addView(btnAfk)

        val btnCal = makeBtn("🎯", if (PlayerCoordinator.deviceCalibration().hasActiveAdjustment) "#0891B2" else "#1E293B") {
            toggleCalibrationPanel()
        }
        calibrationBtn = btnCal
        row.addView(btnCal)

        row.addView(makeBtn("👁", "#475569") {
            enterHideButtonsMode()
        })

        row.addView(makeBtn("≡", "#334155") {
            toggleLogConsole()
        })

        row.addView(makeBtn("⌂", "#1E293B") {
            val intent = Intent(this, PlayerMainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(intent)
        })

        row.addView(makeBtn("✕", "#1E293B", marginEndDp = 0) {
            PlayerCoordinator.stop()
            stopSelf()
        })

        root.addView(row)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(90)
        }

        attachDrag(root, params)
        if (safeAddView(root, params)) {
            controlBarView = root
            controlBarParams = params
        }
    }

    private fun makeBtn(symbol: String, hexColor: String, marginEndDp: Int = 4, onClick: () -> Unit): TextView {
        val size = dp(32)
        return TextView(this).apply {
            text = symbol
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                setColor(Color.parseColor(hexColor))
                cornerRadius = dp(9).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                if (marginEndDp > 0) marginEnd = dp(marginEndDp)
            }
            setOnClickListener { onClick() }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDrag(view: View, params: WindowManager.LayoutParams) {
        var initX = 0
        var initY = 0
        var tx = 0f
        var ty = 0f
        view.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    tx = ev.rawX
                    ty = ev.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - tx).toInt()
                    val dy = (ev.rawY - ty).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) {
                        params.x = (initX + dx).coerceIn(0, (screenWidth - dp(40)).coerceAtLeast(0))
                        params.y = (initY + dy).coerceIn(0, (screenHeight - dp(40)).coerceAtLeast(0))
                        runCatching { windowManager.updateViewLayout(view, params) }
                        true
                    } else false
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun enterHideButtonsMode() {
        if (isOverlayHidden) return
        isOverlayHidden = true
        dismissCalibrationPanel()
        controlBarView?.visibility = View.GONE
        logOverlayView?.visibility = View.GONE

        val bubbleSize = dp(32)
        val bubble = TextView(this).apply {
            text = "👁"
            setTextColor(Color.WHITE)
            textSize = 12f
            gravity = Gravity.CENTER
            alpha = 0.5f
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#CC0B1224"))
                setStroke(dp(1), Color.parseColor("#22D3EE"))
            }
        }
        val params = WindowManager.LayoutParams(
            bubbleSize,
            bubbleSize,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (controlBarParams?.x ?: dp(10)).coerceIn(0, (screenWidth - bubbleSize).coerceAtLeast(0))
            y = (controlBarParams?.y ?: dp(90)).coerceIn(0, (screenHeight - bubbleSize).coerceAtLeast(0))
        }
        var initX = 0
        var initY = 0
        var tx = 0f
        var ty = 0f
        var dragged = false
        bubble.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x; initY = params.y; tx = ev.rawX; ty = ev.rawY; dragged = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - tx).toInt()
                    val dy = (ev.rawY - ty).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) {
                        dragged = true
                        params.x = (initX + dx).coerceIn(0, (screenWidth - bubbleSize).coerceAtLeast(0))
                        params.y = (initY + dy).coerceIn(0, (screenHeight - bubbleSize).coerceAtLeast(0))
                        runCatching { windowManager.updateViewLayout(bubble, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) exitHideButtonsMode()
                    true
                }
                else -> false
            }
        }
        if (safeAddView(bubble, params)) {
            hiddenBubbleView = bubble
            hiddenBubbleParams = params
        } else {
            exitHideButtonsMode()
        }
    }

    private fun exitHideButtonsMode() {
        isOverlayHidden = false
        removeViewSafe(hiddenBubbleView)
        hiddenBubbleView = null
        hiddenBubbleParams = null
        controlBarView?.visibility = View.VISIBLE
        logOverlayView?.visibility = View.VISIBLE
    }

    private fun toggleLogConsole() {
        if (logOverlayView != null) {
            removeViewSafe(logOverlayView)
            logOverlayView = null
            logTextView = null
            logScrollView = null
            return
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E00B1224"))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#334155"))
            }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(this).apply {
            text = "Status Wjust Player"
            setTextColor(Color.parseColor("#22D3EE"))
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 12f
            setPadding(dp(6), dp(2), dp(4), dp(2))
            setOnClickListener { toggleLogConsole() }
        })
        box.addView(header)

        val tv = TextView(this).apply {
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 10f
            typeface = Typeface.MONOSPACE
        }
        logTextView = tv
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(230), dp(110))
            addView(tv)
        }
        logScrollView = scroll
        box.addView(scroll)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = controlBarParams?.x ?: dp(12)
            y = ((controlBarParams?.y ?: dp(90)) + dp(74)).coerceAtMost((screenHeight - dp(150)).coerceAtLeast(0))
        }
        attachDrag(box, params)
        if (safeAddView(box, params)) {
            logOverlayView = box
            renderLogs(PlayerSafeLogBus.logs.value)
        }
    }

    private fun renderLogs(entries: List<SafeLogEntry>) {
        val tv = logTextView ?: return
        val text = if (entries.isEmpty()) {
            "Siap menjalankan macro."
        } else {
            entries.takeLast(14).joinToString("\n") { "[${it.timestamp}] ${it.message}" }
        }
        tv.text = text
        logScrollView?.post { logScrollView?.fullScroll(View.FOCUS_DOWN) }
    }

    private fun observeCoordinator() {
        serviceScope.launch {
            PlayerCoordinator.engineState.collectLatest { st ->
                val playText = if (st == PlayerEngineState.RUNNING) "⏸" else "▶"
                val playColor = when (st) {
                    PlayerEngineState.RUNNING -> "#D97706"
                    else -> "#059669"
                }
                playPauseBtn?.apply {
                    text = playText
                    (background as? GradientDrawable)?.setColor(Color.parseColor(playColor))
                }
                val dotColor = when (st) {
                    PlayerEngineState.RUNNING -> "#10B981"
                    PlayerEngineState.PAUSED -> "#F59E0B"
                    PlayerEngineState.ERROR -> "#EF4444"
                    PlayerEngineState.IDLE -> "#22D3EE"
                }
                (statusDot?.background as? GradientDrawable)?.setColor(Color.parseColor(dotColor))
            }
        }
        serviceScope.launch {
            PlayerCoordinator.activeMacro.collectLatest { m ->
                titleLabel?.text = m?.name?.ifBlank { "Wjust Player" } ?: "Wjust Player"
            }
        }
        serviceScope.launch {
            PlayerCoordinator.activeAccountLabel.collectLatest { label ->
                if (label.isBlank()) {
                    activeAccountRow?.visibility = View.GONE
                } else {
                    activeAccountBadgeView?.text = "👤 $label"
                    activeAccountRow?.visibility = View.VISIBLE
                }
            }
        }
        serviceScope.launch {
            kotlinx.coroutines.flow.combine(
                PlayerCoordinator.humanBreakRemainingSec,
                PlayerCoordinator.thermalPaused,
                PlayerCoordinator.deviceHealth
            ) { remSec, thermal, health -> Triple(remSec, thermal, health) }.collectLatest { (remSec, thermal, health) ->
                if (thermal) {
                    val tempTxt = health?.let { com.example.data.DeviceGuardEvaluator.formatTemp(it.tempCelsius) } ?: ""
                    humanBreakBadgeView?.text = "❄ Pendinginan HP ($tempTxt)..."
                    humanBreakBadgeView?.setTextColor(Color.parseColor("#7DD3FC"))
                    humanBreakBadgeView?.visibility = View.VISIBLE
                } else if (remSec > 0) {
                    val m = remSec / 60
                    val s = remSec % 60
                    humanBreakBadgeView?.text = String.format("☕ Istirahat: %02d:%02d", m, s)
                    humanBreakBadgeView?.setTextColor(Color.parseColor("#FDE68A"))
                    humanBreakBadgeView?.visibility = View.VISIBLE
                } else {
                    humanBreakBadgeView?.visibility = View.GONE
                }
            }
        }
        serviceScope.launch {
            PlayerCoordinator.afkBlackScreenActive.collectLatest { active ->
                (afkBtn?.background as? GradientDrawable)?.setColor(
                    Color.parseColor(if (active) "#6366F1" else "#1E293B")
                )
                if (active) {
                    refreshScreenSize()
                    controlBarView?.visibility = View.GONE
                    logOverlayView?.visibility = View.GONE
                    hiddenBubbleView?.visibility = View.GONE
                    val ctrl = afkController ?: PlayerAfkBlackScreenController(
                        context = this@PlayerOverlayService,
                        windowManager = windowManager,
                        scope = serviceScope,
                        onWake = { PlayerCoordinator.setAfkBlackScreenActive(false) },
                        onStopMacro = { PlayerCoordinator.stop() }
                    ).also { afkController = it }
                    val m = PlayerCoordinator.activeMacro.value
                    val needsVision = m != null && PlayerCoordinator.macroNeedsScreenCapture(m)
                    val cfg = com.willjustplay.wjustplayer.data.PlayerNotificationStore.get(this@PlayerOverlayService).afkGuardConfig.value
                    ctrl.show(
                        config = cfg,
                        macroName = m?.name ?: "Wjust Player",
                        macroNeedsVision = needsVision,
                        screenWidth = screenWidth,
                        screenHeight = screenHeight
                    )
                    ctrl.updateHud(
                        loop = PlayerCoordinator.currentLoop.value,
                        health = PlayerCoordinator.refreshDeviceHealth(),
                        thermalPaused = PlayerCoordinator.thermalPaused.value,
                        humanBreakSec = PlayerCoordinator.humanBreakRemainingSec.value
                    )
                } else {
                    afkController?.dismiss()
                    if (isOverlayHidden) {
                        hiddenBubbleView?.visibility = View.VISIBLE
                    } else {
                        controlBarView?.visibility = View.VISIBLE
                    }
                }
            }
        }
        serviceScope.launch {
            kotlinx.coroutines.flow.combine(
                PlayerCoordinator.currentLoop,
                PlayerCoordinator.deviceHealth,
                PlayerCoordinator.thermalPaused,
                PlayerCoordinator.humanBreakRemainingSec
            ) { loop, health, thermal, brk -> listOf(loop, health, thermal, brk) }.collectLatest {
                if (afkController?.isShowing == true) {
                    afkController?.updateHud(
                        loop = PlayerCoordinator.currentLoop.value,
                        health = PlayerCoordinator.deviceHealth.value,
                        thermalPaused = PlayerCoordinator.thermalPaused.value,
                        humanBreakSec = PlayerCoordinator.humanBreakRemainingSec.value
                    )
                }
            }
        }
        serviceScope.launch {
            while (true) {
                kotlinx.coroutines.delay(20_000L)
                PlayerSchedulerManager.checkAndRunDueSchedules(this@PlayerOverlayService)
            }
        }
        serviceScope.launch {
            PlayerSafeLogBus.logs.collectLatest { list ->
                renderLogs(list)
            }
        }
        serviceScope.launch {
            val st = PlayerStore.get(this@PlayerOverlayService)
            kotlinx.coroutines.flow.combine(
                st.screenCalibration,
                st.actionCalibrations
            ) { cal, actionCals ->
                cal.hasActiveAdjustment || actionCals.values.any { it.enabled && it.hasAnyOverride() }
            }.collectLatest { active ->
                (calibrationBtn?.background as? GradientDrawable)?.setColor(
                    Color.parseColor(if (active) "#0891B2" else "#1E293B")
                )
            }
        }
    }

    // ---- In-Overlay Per-Device Calibration Panel & Visual Game Area Picker ----

    private fun toggleCalibrationPanel() {
        if (calibrationPanelView != null) {
            dismissCalibrationPanel()
            return
        }
        showCalibrationPanel()
    }

    private fun dismissCalibrationPanel() {
        removeViewSafe(calibrationPanelView)
        calibrationPanelView = null
    }

    private fun showCalibrationPanel() {
        dismissCalibrationPanel()
        refreshScreenSize()
        var draft = PlayerCoordinator.deviceCalibration().sanitized()
        val activeMacro = PlayerCoordinator.activeMacro.value

        fun miniBtn(label: String, bgHex: String, marginEndDp: Int = 4, onClick: () -> Unit): TextView =
            TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(5), dp(8), dp(5))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(bgHex))
                    cornerRadius = dp(8).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { if (marginEndDp > 0) marginEnd = dp(marginEndDp) }
                setOnClickListener { onClick() }
            }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F40B1224"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#22D3EE"))
            }
            elevation = dp(10).toFloat()
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }
        header.addView(TextView(this).apply {
            text = "🎯 Kalibrasi Perangkat (Lokal)"
            setTextColor(Color.parseColor("#22D3EE"))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 13f
            setPadding(dp(8), dp(2), dp(4), dp(2))
            setOnClickListener { dismissCalibrationPanel() }
        })
        root.addView(header)

        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body)

        body.addView(TextView(this).apply {
            text = "Khusus HP ini (tidak mengubah file .wjm). Layar: ${screenWidth}×${screenHeight}"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 9.8f
            setPadding(0, 0, 0, dp(4))
        })

        val enableCheck = CheckBox(this).apply {
            text = "Aktifkan Kalibrasi Perangkat Ini"
            isChecked = draft.enabled
            setTextColor(Color.WHITE)
            textSize = 11f
        }
        body.addView(enableCheck)

        val previewTv = TextView(this).apply {
            textSize = 10f
            setPadding(0, dp(2), 0, dp(5))
        }
        body.addView(previewTv)

        val oxTv = TextView(this)
        val oyTv = TextView(this)
        val sxTv = TextView(this)
        val syTv = TextView(this)
        val insetTv = TextView(this).apply {
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 9.8f
            setPadding(0, dp(3), 0, dp(5))
        }
        val modeBtns = mutableListOf<Pair<ResolutionScaleMode?, TextView>>()

        fun refreshUi() {
            draft = draft.sanitized()
            enableCheck.isChecked = draft.enabled
            oxTv.text = "Geser X: ${if (draft.offsetX >= 0) "+${draft.offsetX}" else "${draft.offsetX}"} px"
            oyTv.text = "Geser Y: ${if (draft.offsetY >= 0) "+${draft.offsetY}" else "${draft.offsetY}"} px"
            sxTv.text = "Skala X: ${(draft.scaleX * 100f).roundToInt()}%"
            syTv.text = "Skala Y: ${(draft.scaleY * 100f).roundToInt()}%"
            insetTv.text = "Margin Area Game: Kiri ${draft.insetLeft} • Atas ${draft.insetTop} • Kanan ${draft.insetRight} • Bawah ${draft.insetBottom}"
            modeBtns.forEach { (m, tv) ->
                (tv.background as? GradientDrawable)?.setColor(
                    Color.parseColor(if (draft.scaleModeOverride == m) "#0284C7" else "#1E293B")
                )
            }
            previewTv.text = if (activeMacro != null) {
                val t = ResolutionScaler.forMacro(activeMacro, screenWidth, screenHeight, draft)
                "Pratinjau: ${if (t.isScaling) t.describe() else "1:1 (${screenWidth}×${screenHeight})"}"
            } else if (draft.hasActiveAdjustment) {
                "Aktif: ${draft.describe()}"
            } else {
                "Default (0 geser, 100%)"
            }
            previewTv.setTextColor(Color.parseColor(if (draft.hasActiveAdjustment) "#22D3EE" else "#94A3B8"))
        }

        enableCheck.setOnCheckedChangeListener { _, checked ->
            if (draft.enabled != checked) {
                draft = draft.copy(enabled = checked)
                refreshUi()
            }
        }

        body.addView(TextView(this).apply {
            text = "Mode Skala Khusus HP Ini:"
            setTextColor(Color.parseColor("#CBD5E1"))
            textSize = 9.8f
            setPadding(0, dp(2), 0, dp(3))
        })
        val modeScroll = HorizontalScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val modeOptions: List<Pair<ResolutionScaleMode?, String>> =
            listOf(null to "Ikuti Macro") + ResolutionScaleMode.entries.map { it to it.label }
        modeOptions.forEach { (m, lbl) ->
            val b = miniBtn(lbl, "#1E293B", marginEndDp = 4) {
                draft = draft.copy(enabled = if (m != null) true else draft.enabled, scaleModeOverride = m)
                refreshUi()
            }
            modeBtns += m to b
            modeRow.addView(b)
        }
        modeScroll.addView(modeRow)
        body.addView(modeScroll)

        fun stepperRow(tv: TextView, steps: List<Pair<String, () -> Unit>>): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4) }
            }
            tv.apply {
                setTextColor(Color.WHITE)
                textSize = 10.2f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(tv)
            steps.forEachIndexed { idx, (lbl, act) ->
                row.addView(miniBtn(lbl, "#1E293B", marginEndDp = if (idx == steps.lastIndex) 0 else 3) {
                    act()
                    refreshUi()
                })
            }
            return row
        }

        body.addView(stepperRow(oxTv, listOf(
            "-10" to { draft = draft.copy(enabled = true, offsetX = draft.offsetX - 10) },
            "-1" to { draft = draft.copy(enabled = true, offsetX = draft.offsetX - 1) },
            "+1" to { draft = draft.copy(enabled = true, offsetX = draft.offsetX + 1) },
            "+10" to { draft = draft.copy(enabled = true, offsetX = draft.offsetX + 10) }
        )))
        body.addView(stepperRow(oyTv, listOf(
            "-10" to { draft = draft.copy(enabled = true, offsetY = draft.offsetY - 10) },
            "-1" to { draft = draft.copy(enabled = true, offsetY = draft.offsetY - 1) },
            "+1" to { draft = draft.copy(enabled = true, offsetY = draft.offsetY + 1) },
            "+10" to { draft = draft.copy(enabled = true, offsetY = draft.offsetY + 10) }
        )))
        body.addView(stepperRow(sxTv, listOf(
            "-5%" to { draft = draft.copy(enabled = true, scaleX = draft.scaleX - 0.05f) },
            "-1%" to { draft = draft.copy(enabled = true, scaleX = draft.scaleX - 0.01f) },
            "+1%" to { draft = draft.copy(enabled = true, scaleX = draft.scaleX + 0.01f) },
            "+5%" to { draft = draft.copy(enabled = true, scaleX = draft.scaleX + 0.05f) }
        )))
        body.addView(stepperRow(syTv, listOf(
            "-5%" to { draft = draft.copy(enabled = true, scaleY = draft.scaleY - 0.05f) },
            "-1%" to { draft = draft.copy(enabled = true, scaleY = draft.scaleY - 0.01f) },
            "+1%" to { draft = draft.copy(enabled = true, scaleY = draft.scaleY + 0.01f) },
            "+5%" to { draft = draft.copy(enabled = true, scaleY = draft.scaleY + 0.05f) }
        )))

        body.addView(insetTv)
        val toolRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(7) }
        }
        toolRow.addView(miniBtn("🔍 Deteksi Notch", "#0369A1", marginEndDp = 5) {
            val r = detectVisibleSystemBarInsets()
            draft = draft.copy(
                enabled = true,
                insetLeft = r.left,
                insetTop = r.top,
                insetRight = r.right,
                insetBottom = r.bottom
            )
            refreshUi()
            Toast.makeText(this, "Notch/Bar: L${r.left} T${r.top} R${r.right} B${r.bottom}", Toast.LENGTH_SHORT).show()
        })
        toolRow.addView(miniBtn("📐 Pilih Area Game", "#0284C7", marginEndDp = 0) {
            PlayerCoordinator.updateDeviceCalibration(draft.sanitized())
            dismissCalibrationPanel()
            launchCalibrationAreaPicker(reopenPanel = true)
        })
        body.addView(toolRow)

        val playerStore = PlayerStore.get(this)
        val calRootMacro = activeMacro
            ?: playerStore.macros.value.firstOrNull { !it.isPassive }
            ?: playerStore.macros.value.firstOrNull()
        val calibratableItems = if (calRootMacro != null) {
            ActionCalibrationSupport.collectCalibratableItems(calRootMacro, playerStore.macros.value)
        } else {
            emptyList()
        }
        val hasEditableNumberInput = calibratableItems.any {
            it.kind == ActionCalibrationKind.NUMBER && it.supportsNumberEdit && it.spec.allowEditNumber
        }

        if (calibratableItems.isNotEmpty()) {
            body.addView(View(this).apply {
                setBackgroundColor(Color.parseColor("#1E293B"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(1).coerceAtLeast(1)
                ).apply {
                    topMargin = dp(6)
                    bottomMargin = dp(6)
                }
            })
            body.addView(TextView(this).apply {
                text = "🎯 Kalibrasi Aksi (${calibratableItems.size})"
                setTextColor(Color.parseColor("#22D3EE"))
                textSize = 11.2f
                typeface = Typeface.DEFAULT_BOLD
            })
            body.addView(TextView(this).apply {
                text = "Hanya aksi Gambar & Angka (OCR) yang diizinkan pembuat .wjm. Disimpan lokal di HP ini."
                setTextColor(Color.parseColor("#94A3B8"))
                textSize = 9.5f
                setPadding(0, dp(1), 0, dp(5))
            })

            for (item in calibratableItems) {
                val existing = playerStore.getActionCalibration(item.storageKey)
                val hasOverride = existing?.hasAnyOverride() == true
                val accentHex = if (item.kind == ActionCalibrationKind.IMAGE) "#06B6D4" else "#F59E0B"
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#111C33"))
                        cornerRadius = dp(10).toFloat()
                        setStroke(dp(1), Color.parseColor(if (hasOverride && existing?.enabled == true) accentHex else "#334155"))
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                }

                val titleRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val icon = if (item.kind == ActionCalibrationKind.IMAGE) "🖼" else "🔢"
                titleRow.addView(TextView(this).apply {
                    text = "$icon ${item.displayLabel}"
                    setTextColor(Color.WHITE)
                    textSize = 10.8f
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (hasOverride) {
                    titleRow.addView(CheckBox(this).apply {
                        text = if (existing?.enabled == true) "ON" else "OFF"
                        isChecked = existing?.enabled == true
                        setTextColor(Color.parseColor(if (isChecked) "#34D399" else "#94A3B8"))
                        textSize = 9.8f
                        setOnCheckedChangeListener { _, checked ->
                            playerStore.setActionCalibrationEnabled(item.storageKey, checked)
                            showCalibrationPanel()
                        }
                    })
                }
                card.addView(titleRow)

                val statusParts = buildList {
                    if (calRootMacro != null && item.macroId != calRootMacro.id) add("Macro: ${item.macroName}")
                    if (existing == null || !existing.hasAnyOverride()) {
                        add("Bawaan .wjm")
                    } else {
                        if (!existing.enabled) add("Nonaktif (pakai bawaan)")
                        if (existing.hasImageOverride()) add("Gambar lokal")
                        if (existing.hasNumberOverride()) {
                            val n = existing.targetNumber!!
                            val ns = if (n == n.toLong().toDouble()) n.toLong().toString()
                            else java.math.BigDecimal.valueOf(n).stripTrailingZeros().toPlainString()
                            add("Angka ${item.compareMode?.shortLabel.orEmpty()} $ns")
                        }
                        if (existing.fullScreenRegionOverride) add("Area: Layar Penuh")
                        else if (existing.region != null) add("Area: ${existing.region!!.width}×${existing.region!!.height}")
                    }
                }
                card.addView(TextView(this).apply {
                    text = statusParts.joinToString(" • ")
                    setTextColor(Color.parseColor(if (hasOverride && existing?.enabled == true) "#7DD3FC" else "#94A3B8"))
                    textSize = 9.5f
                    setPadding(0, dp(2), 0, dp(4))
                })

                if (item.kind == ActionCalibrationKind.NUMBER && item.supportsNumberEdit && item.spec.allowEditNumber) {
                    val numRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(4) }
                    }
                    val curVal = existing?.targetNumber ?: item.defaultTargetNumber ?: 0.0
                    val numText = if (curVal == curVal.toLong().toDouble()) curVal.toLong().toString()
                    else java.math.BigDecimal.valueOf(curVal).stripTrailingZeros().toPlainString()
                    val numEt = EditText(this).apply {
                        hint = "Nilai (${item.compareMode?.shortLabel ?: "="}), cth 500K"
                        setText(numText)
                        setTextColor(Color.WHITE)
                        setHintTextColor(Color.parseColor("#64748B"))
                        textSize = 10.8f
                        isSingleLine = true
                        setPadding(dp(8), dp(4), dp(8), dp(4))
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#0A1020"))
                            cornerRadius = dp(7).toFloat()
                            setStroke(dp(1), Color.parseColor("#334155"))
                        }
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(4)
                        }
                    }
                    numRow.addView(numEt)
                    numRow.addView(miniBtn("Simpan", "#0D9488", marginEndDp = 0) {
                        val parsed = TextConditionEvaluator.parseSmartNumber(numEt.text.toString())
                        if (parsed == null) {
                            Toast.makeText(this, "Angka tidak valid (cth: 500000 / 500K)", Toast.LENGTH_SHORT).show()
                        } else {
                            val cur = playerStore.getActionCalibration(item.storageKey) ?: ActionCalibrationOverride()
                            playerStore.saveActionCalibration(
                                item.storageKey,
                                cur.copy(
                                    enabled = true,
                                    screenWidth = if (cur.screenWidth > 0) cur.screenWidth else screenWidth,
                                    screenHeight = if (cur.screenHeight > 0) cur.screenHeight else screenHeight,
                                    targetNumber = parsed
                                )
                            )
                            PlayerSafeLogBus.info("Kalibrasi angka '${item.displayLabel}' disimpan.")
                            Toast.makeText(this, "Nilai '${item.displayLabel}' dikalibrasi.", Toast.LENGTH_SHORT).show()
                            showCalibrationPanel()
                        }
                    })
                    card.addView(numRow)
                }

                val actionBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                if (item.kind == ActionCalibrationKind.IMAGE && item.spec.allowReplaceImage) {
                    actionBtns.addView(miniBtn("✂ Ganti Gambar", "#0891B2", marginEndDp = 4) {
                        PlayerCoordinator.updateDeviceCalibration(draft.sanitized())
                        dismissCalibrationPanel()
                        launchActionCropOverlay(item.storageKey, item.displayLabel, isImageCrop = true, reopenPanel = true)
                    })
                }
                if (item.spec.allowAdjustRegion) {
                    val regLabel = if (item.kind == ActionCalibrationKind.IMAGE) "📐 Area" else "📐 Area OCR"
                    actionBtns.addView(miniBtn(regLabel, "#0284C7", marginEndDp = 4) {
                        PlayerCoordinator.updateDeviceCalibration(draft.sanitized())
                        dismissCalibrationPanel()
                        launchActionCropOverlay(item.storageKey, item.displayLabel, isImageCrop = false, reopenPanel = true)
                    })
                }
                if (hasOverride) {
                    actionBtns.addView(miniBtn("Reset", "#475569", marginEndDp = 0) {
                        playerStore.resetActionCalibration(item.storageKey)
                        PlayerSafeLogBus.info("Kalibrasi '${item.displayLabel}' direset ke bawaan .wjm.")
                        Toast.makeText(this, "Kalibrasi '${item.displayLabel}' direset.", Toast.LENGTH_SHORT).show()
                        showCalibrationPanel()
                    })
                }
                card.addView(actionBtns)
                body.addView(card)
            }
        }

        val maxH = (screenHeight * 0.68f).toInt().coerceIn(dp(220), dp(460))
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, maxH))

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        footer.addView(miniBtn("Reset", "#334155", marginEndDp = 6) {
            draft = DeviceScreenCalibration()
            PlayerCoordinator.updateDeviceCalibration(draft)
            refreshUi()
            Toast.makeText(this, "Kalibrasi layar direset.", Toast.LENGTH_SHORT).show()
        })
        footer.addView(miniBtn("Simpan", "#0D9488", marginEndDp = 0) {
            val saved = PlayerCoordinator.updateDeviceCalibration(draft.sanitized())
            Toast.makeText(
                this,
                if (saved.hasActiveAdjustment) "Kalibrasi disimpan: ${saved.describe()}" else "Kalibrasi layar dimatikan.",
                Toast.LENGTH_SHORT
            ).show()
            dismissCalibrationPanel()
        })
        root.addView(footer)

        refreshUi()

        val panelW = minOf(dp(320), (screenWidth - dp(24)).coerceAtLeast(dp(220)))
        val winFlags = if (hasEditableNumberInput) {
            WindowManager.LayoutParams.FLAG_DIM_BEHIND
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_DIM_BEHIND
        }
        val params = WindowManager.LayoutParams(
            panelW,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            winFlags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            dimAmount = 0.45f
            if (hasEditableNumberInput) {
                @Suppress("DEPRECATION")
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            }
        }
        if (safeAddView(root, params)) {
            calibrationPanelView = root
        }
    }

    private fun launchCalibrationAreaPicker(reopenPanel: Boolean = false) {
        dismissCalibrationAreaPicker()
        dismissCalibrationPanel()
        if (isOverlayHidden) exitHideButtonsMode()
        refreshScreenSize()
        calibrationReopenPanel = reopenPanel

        val cur = PlayerCoordinator.deviceCalibration()
        val overlay = PlayerCalibrationAreaView(
            context = this,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            initialLeft = cur.insetLeft,
            initialTop = cur.insetTop,
            initialRight = cur.insetRight,
            initialBottom = cur.insetBottom,
            onDetectNotch = {
                val r = detectVisibleSystemBarInsets()
                intArrayOf(r.left, r.top, r.right, r.bottom)
            },
            onSave = { inL, inT, inR, inB ->
                val updated = PlayerCoordinator.deviceCalibration().copy(
                    enabled = true,
                    insetLeft = inL,
                    insetTop = inT,
                    insetRight = inR,
                    insetBottom = inB
                )
                val saved = PlayerCoordinator.updateDeviceCalibration(updated)
                dismissCalibrationAreaPicker()
                Toast.makeText(this, "Area game dikalibrasi: ${saved.describe()}", Toast.LENGTH_SHORT).show()
                if (reopenPanel) {
                    mainHandler.postDelayed({ showCalibrationPanel() }, 120L)
                }
            },
            onCancel = {
                dismissCalibrationAreaPicker()
                if (reopenPanel) {
                    mainHandler.postDelayed({ showCalibrationPanel() }, 120L)
                }
            }
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).also { applyFullScreenCutout(it) }

        controlBarView?.visibility = View.INVISIBLE
        logOverlayView?.visibility = View.INVISIBLE
        if (safeAddView(overlay, params)) {
            calibrationAreaView = overlay
        } else {
            dismissCalibrationAreaPicker()
        }
    }

    private fun dismissCalibrationAreaPicker() {
        removeViewSafe(calibrationAreaView)
        calibrationAreaView = null
        calibrationReopenPanel = false
        if (!isOverlayHidden && afkController?.isShowing != true) {
            controlBarView?.visibility = View.VISIBLE
            logOverlayView?.visibility = View.VISIBLE
        }
    }

    private fun launchActionCropOverlay(
        storageKey: String,
        label: String,
        isImageCrop: Boolean,
        reopenPanel: Boolean
    ) {
        dismissActionCropOverlay()
        dismissCalibrationAreaPicker()
        dismissCalibrationPanel()
        if (isOverlayHidden) exitHideButtonsMode()
        refreshScreenSize()

        if (isImageCrop && !PlayerScreenCaptureService.isCapturing.value) {
            Toast.makeText(this, "Izinkan tangkap layar untuk crop gambar kalibrasi.", Toast.LENGTH_SHORT).show()
            PlayerScreenCapturePermissionActivity.request(this) {
                mainHandler.post {
                    launchActionCropOverlay(storageKey, label, isImageCrop = true, reopenPanel = reopenPanel)
                }
            }
            return
        }

        val playerStore = PlayerStore.get(this)
        val existing = playerStore.getActionCalibration(storageKey)

        fun showOverlayWith(snapshot: Bitmap?) {
            actionCropScreenshot = snapshot
            val capW = snapshot?.width?.takeIf { it > 16 } ?: screenWidth
            val capH = snapshot?.height?.takeIf { it > 16 } ?: screenHeight
            val overlay = PlayerActionCropView(
                context = this,
                titleLabel = label,
                screenWidth = screenWidth,
                screenHeight = screenHeight,
                screenshot = snapshot,
                initialRegion = if (!isImageCrop) existing?.scaledRegionFor(screenWidth, screenHeight) else null,
                onSaveImage = { cropped, rect ->
                    playerStore.saveActionCalibrationImage(
                        storageKey = storageKey,
                        bitmap = cropped,
                        screenWidth = capW,
                        screenHeight = capH
                    )
                    cropped.recycle()
                    val title = label.ifBlank { "Aksi" }
                    PlayerSafeLogBus.info("Gambar kalibrasi '$title' disimpan (${rect.width}×${rect.height}).")
                    Toast.makeText(this, "🎯 Gambar '$title' disimpan (${rect.width}×${rect.height})", Toast.LENGTH_SHORT).show()
                    dismissActionCropOverlay()
                    if (reopenPanel) mainHandler.postDelayed({ showCalibrationPanel() }, 120L)
                },
                onSaveRegion = { pickedRegion ->
                    val cur = playerStore.getActionCalibration(storageKey) ?: ActionCalibrationOverride()
                    playerStore.saveActionCalibration(
                        storageKey = storageKey,
                        override = cur.copy(
                            enabled = true,
                            screenWidth = screenWidth,
                            screenHeight = screenHeight,
                            region = pickedRegion,
                            fullScreenRegionOverride = pickedRegion == null
                        )
                    )
                    val title = label.ifBlank { "Aksi" }
                    val msg = if (pickedRegion == null) {
                        "Area '$title' diatur ke Layar Penuh"
                    } else {
                        "Area '$title' disimpan (${pickedRegion.width}×${pickedRegion.height})"
                    }
                    PlayerSafeLogBus.info(msg)
                    Toast.makeText(this, "🎯 $msg", Toast.LENGTH_SHORT).show()
                    dismissActionCropOverlay()
                    if (reopenPanel) mainHandler.postDelayed({ showCalibrationPanel() }, 120L)
                },
                onCancel = {
                    dismissActionCropOverlay()
                    if (reopenPanel) mainHandler.postDelayed({ showCalibrationPanel() }, 120L)
                }
            )

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).also { applyFullScreenCutout(it) }

            controlBarView?.visibility = View.INVISIBLE
            logOverlayView?.visibility = View.INVISIBLE
            if (safeAddView(overlay, params)) {
                actionCropView = overlay
            } else {
                dismissActionCropOverlay()
            }
        }

        if (!isImageCrop) {
            showOverlayWith(null)
            return
        }

        // Hide overlay chrome briefly so the screenshot contains ONLY the live game screen
        controlBarView?.visibility = View.INVISIBLE
        logOverlayView?.visibility = View.INVISIBLE
        serviceScope.launch {
            delay(150L)
            val snapshot = withContext(Dispatchers.Default) {
                PlayerScreenCaptureService.captureBitmapCopy()
            }
            if (snapshot == null) {
                if (!isOverlayHidden && afkController?.isShowing != true) {
                    controlBarView?.visibility = View.VISIBLE
                    logOverlayView?.visibility = View.VISIBLE
                }
                Toast.makeText(this@PlayerOverlayService, "Gagal mengambil tangkapan layar. Coba lagi.", Toast.LENGTH_SHORT).show()
                if (reopenPanel) mainHandler.postDelayed({ showCalibrationPanel() }, 120L)
                return@launch
            }
            showOverlayWith(snapshot)
        }
    }

    private fun dismissActionCropOverlay() {
        removeViewSafe(actionCropView)
        actionCropView = null
        actionCropScreenshot?.let { bmp ->
            if (!bmp.isRecycled) runCatching { bmp.recycle() }
        }
        actionCropScreenshot = null
        if (!isOverlayHidden && afkController?.isShowing != true) {
            controlBarView?.visibility = View.VISIBLE
            logOverlayView?.visibility = View.VISIBLE
        }
    }

    private data class PassThroughState(
        val view: View,
        val origFlags: Int,
        val origAlpha: Float
    )

    private fun enablePassThroughForOverlappingWindows(
        minX: Int,
        minY: Int,
        maxX: Int,
        maxY: Int
    ): List<PassThroughState> {
        val candidates = listOfNotNull(
            controlBarView,
            logOverlayView,
            hiddenBubbleView,
            afkController?.activePillView()
        )
        if (candidates.isEmpty()) return emptyList()
        val toggled = ArrayList<PassThroughState>(2)
        val loc = IntArray(2)
        val pad = 14
        for (v in candidates) {
            if (!v.isAttachedToWindow || v.visibility != View.VISIBLE || v.width <= 0 || v.height <= 0) continue
            val lp = v.layoutParams as? WindowManager.LayoutParams ?: continue
            if ((lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) continue
            v.getLocationOnScreen(loc)
            val l = loc[0] - pad
            val t = loc[1] - pad
            val r = loc[0] + v.width + pad
            val b = loc[1] + v.height + pad
            if (maxX >= l && minX <= r && maxY >= t && minY <= b) {
                val origFlags = lp.flags
                val origAlpha = lp.alpha
                lp.flags = origFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                // Android 12+ drops touches passing through TYPE_APPLICATION_OVERLAY windows with alpha > 0.8f
                lp.alpha = 0f
                runCatching { windowManager.updateViewLayout(v, lp) }.onSuccess {
                    toggled += PassThroughState(v, origFlags, origAlpha)
                }
            }
        }
        return toggled
    }

    private fun restorePassThroughWindows(toggled: List<PassThroughState>) {
        for (st in toggled) {
            if (!st.view.isAttachedToWindow) continue
            val lp = st.view.layoutParams as? WindowManager.LayoutParams ?: continue
            lp.flags = st.origFlags
            lp.alpha = st.origAlpha
            runCatching { windowManager.updateViewLayout(st.view, lp) }
        }
    }

    companion object {
        private const val CHANNEL_ID = "wjust_player_overlay_ch"
        private const val NOTIF_ID = 4102
        const val ACTION_START = "com.willjustplay.wjustplayer.action.START_OVERLAY"
        const val ACTION_STOP = "com.willjustplay.wjustplayer.action.STOP_OVERLAY"
        const val ACTION_OPEN_CALIBRATION = "com.willjustplay.wjustplayer.action.OPEN_CALIBRATION"
        const val ACTION_CALIBRATE_ACTION_IMAGE = "com.willjustplay.wjustplayer.action.CALIBRATE_ACTION_IMAGE"
        const val ACTION_CALIBRATE_ACTION_REGION = "com.willjustplay.wjustplayer.action.CALIBRATE_ACTION_REGION"
        const val EXTRA_CAL_STORAGE_KEY = "cal_storage_key"
        const val EXTRA_CAL_LABEL = "cal_label"

        @Volatile
        private var activeInstance: PlayerOverlayService? = null

        /**
         * Ensures synthetic gestures landing beneath the floating Player bar or log console pass
         * straight through to the game (especially vital on 720×1280 Redfinger screens & Android 12+
         * untrusted touch rules), with 0ms overhead whenever non-overlapping.
         */
        suspend fun <T> withTouchPassthroughIfNeeded(
            minX: Int,
            minY: Int,
            maxX: Int,
            maxY: Int,
            block: suspend () -> T
        ): T {
            val svc = activeInstance ?: return block()
            val x1 = minOf(minX, maxX)
            val y1 = minOf(minY, maxY)
            val x2 = maxOf(minX, maxX)
            val y2 = maxOf(minY, maxY)
            val toggled = withContext(Dispatchers.Main.immediate) {
                svc.enablePassThroughForOverlappingWindows(x1, y1, x2, y2)
            }
            if (toggled.isEmpty()) return block()
            return try {
                delay(28L)
                block()
            } finally {
                withContext(NonCancellable + Dispatchers.Main.immediate) {
                    svc.restorePassThroughWindows(toggled)
                }
            }
        }

        fun start(context: Context) {
            val intent = Intent(context, PlayerOverlayService::class.java).apply { action = ACTION_START }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun openCalibration(context: Context) {
            val intent = Intent(context, PlayerOverlayService::class.java).apply {
                action = ACTION_OPEN_CALIBRATION
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun openActionCalibration(
            context: Context,
            storageKey: String,
            label: String,
            isImageCrop: Boolean
        ) {
            val intent = Intent(context, PlayerOverlayService::class.java).apply {
                action = if (isImageCrop) ACTION_CALIBRATE_ACTION_IMAGE else ACTION_CALIBRATE_ACTION_REGION
                putExtra(EXTRA_CAL_STORAGE_KEY, storageKey)
                putExtra(EXTRA_CAL_LABEL, label)
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, PlayerOverlayService::class.java))
            }
        }
    }
}
