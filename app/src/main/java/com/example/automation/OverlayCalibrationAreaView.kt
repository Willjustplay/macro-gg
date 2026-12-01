package com.example.automation

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Full-screen interactive viewport calibration overlay.
 * Lets the user visually hug the actual playable game screen (excluding camera notch,
 * navigation bar, or letterbox black bars) on this device to compute pixel-exact
 * [insetLeft], [insetTop], [insetRight], and [insetBottom] margins.
 */
@SuppressLint("ViewConstructor")
class OverlayCalibrationAreaView(
    context: Context,
    private val screenWidth: Int,
    private val screenHeight: Int,
    initialLeft: Int,
    initialTop: Int,
    initialRight: Int,
    initialBottom: Int,
    private val onDetectNotch: () -> IntArray,
    private val onSave: (insetLeft: Int, insetTop: Int, insetRight: Int, insetBottom: Int) -> Unit,
    private val onCancel: () -> Unit
) : FrameLayout(context) {

    private val d = resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * d).toInt()

    private val fullW = screenWidth.coerceAtLeast(1)
    private val fullH = screenHeight.coerceAtLeast(1)
    private val maxInsetX = (fullW / 3).coerceAtLeast(16)
    private val maxInsetY = (fullH / 3).coerceAtLeast(16)

    private var rectLeft = initialLeft.coerceIn(0, maxInsetX).toFloat()
    private var rectTop = initialTop.coerceIn(0, maxInsetY).toFloat()
    private var rectRight = (fullW - initialRight.coerceIn(0, maxInsetX)).toFloat().coerceAtLeast(rectLeft + 64f)
    private var rectBottom = (fullH - initialBottom.coerceIn(0, maxInsetY)).toFloat().coerceAtLeast(rectTop + 64f)

    private val infoLabel: TextView
    private val canvasView: ViewportCanvasView

    init {
        canvasView = ViewportCanvasView(context)
        addView(canvasView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE0A1020"))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.parseColor("#22D3EE"))
            }
            elevation = dp(6).toFloat()
        }

        panel.addView(TextView(context).apply {
            text = "📐 Sesuaikan Kotak dengan Area Layar Game"
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        })

        infoLabel = TextView(context).apply {
            setTextColor(Color.parseColor("#7DD3FC"))
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(6))
        }
        panel.addView(infoLabel)

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        fun actionBtn(label: String, bgHex: String, marginEndDp: Int = 6, onClick: () -> Unit): TextView =
            TextView(context).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(6), dp(10), dp(6))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(bgHex))
                    cornerRadius = dp(12).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(marginEndDp) }
                setOnClickListener { onClick() }
            }

        btnRow.addView(actionBtn("Notch", "#0369A1") {
            val ins = onDetectNotch()
            if (ins.size >= 4) {
                rectLeft = ins[0].coerceIn(0, maxInsetX).toFloat()
                rectTop = ins[1].coerceIn(0, maxInsetY).toFloat()
                rectRight = (fullW - ins[2].coerceIn(0, maxInsetX)).toFloat().coerceAtLeast(rectLeft + 64f)
                rectBottom = (fullH - ins[3].coerceIn(0, maxInsetY)).toFloat().coerceAtLeast(rectTop + 64f)
                updateLabel()
                canvasView.invalidate()
            }
        })
        btnRow.addView(actionBtn("Reset", "#334155") {
            rectLeft = 0f
            rectTop = 0f
            rectRight = fullW.toFloat()
            rectBottom = fullH.toFloat()
            updateLabel()
            canvasView.invalidate()
        })
        btnRow.addView(actionBtn("Batal", "#475569") { onCancel() })
        btnRow.addView(actionBtn("Simpan", "#0D9488", marginEndDp = 0) {
            val iL = rectLeft.roundToInt().coerceIn(0, maxInsetX)
            val iT = rectTop.roundToInt().coerceIn(0, maxInsetY)
            val iR = (fullW - rectRight.roundToInt()).coerceIn(0, maxInsetX)
            val iB = (fullH - rectBottom.roundToInt()).coerceIn(0, maxInsetY)
            onSave(iL, iT, iR, iB)
        })
        panel.addView(btnRow)

        addView(
            panel,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
            }
        )
        updateLabel()
    }

    private fun updateLabel() {
        val iL = rectLeft.roundToInt().coerceIn(0, maxInsetX)
        val iT = rectTop.roundToInt().coerceIn(0, maxInsetY)
        val iR = (fullW - rectRight.roundToInt()).coerceIn(0, maxInsetX)
        val iB = (fullH - rectBottom.roundToInt()).coerceIn(0, maxInsetY)
        val vpW = (fullW - iL - iR).coerceAtLeast(1)
        val vpH = (fullH - iT - iB).coerceAtLeast(1)
        infoLabel.text = "Area ${vpW}×${vpH} | Kiri:$iL Atas:$iT Kanan:$iR Bawah:$iB"
    }

    private inner class ViewportCanvasView(context: Context) : View(context) {
        private val dimPaint = Paint().apply {
            color = Color.argb(145, 2, 6, 23)
            style = Paint.Style.FILL
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#22D3EE")
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat().coerceAtLeast(2f)
        }
        private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(95, 34, 211, 238)
            style = Paint.Style.STROKE
            strokeWidth = dp(1).toFloat().coerceAtLeast(1f)
        }
        private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#22D3EE")
            style = Paint.Style.FILL
        }
        private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
        }

        private val loc = IntArray(2)
        private val boxRect = RectF()
        private var dragMode = 0 // 1=TL, 2=TR, 3=BL, 4=BR, 5=L, 6=R, 7=T, 8=B
        private var lastX = 0f
        private var lastY = 0f

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            getLocationOnScreen(loc)
            val ox = loc[0].toFloat()
            val oy = loc[1].toFloat()

            val l = rectLeft - ox
            val t = rectTop - oy
            val r = rectRight - ox
            val b = rectBottom - oy
            val w = width.toFloat()
            val h = height.toFloat()

            // Shaded excluded margins outside the game viewport
            canvas.drawRect(0f, 0f, w, t.coerceAtLeast(0f), dimPaint)
            canvas.drawRect(0f, b.coerceAtMost(h), w, h, dimPaint)
            canvas.drawRect(0f, t, l.coerceAtLeast(0f), b, dimPaint)
            canvas.drawRect(r.coerceAtMost(w), t, w, b, dimPaint)

            boxRect.set(l, t, r, b)
            canvas.drawRect(boxRect, borderPaint)

            // Center cross guides
            val cx = (l + r) * 0.5f
            val cy = (t + b) * 0.5f
            canvas.drawLine(cx, t, cx, b, guidePaint)
            canvas.drawLine(l, cy, r, cy, guidePaint)

            val hr = dp(11).toFloat()
            val corners = arrayOf(l to t, r to t, l to b, r to b)
            for ((px, py) in corners) {
                canvas.drawCircle(px, py, hr, handlePaint)
                canvas.drawCircle(px, py, hr, handleStroke)
            }
            // Edge midpoint handles
            val mids = arrayOf(l to cy, r to cy, cx to t, cx to b)
            val mr = dp(7).toFloat()
            for ((px, py) in mids) {
                canvas.drawCircle(px, py, mr, handlePaint)
                canvas.drawCircle(px, py, mr, handleStroke)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            getLocationOnScreen(loc)
            val sx = event.x + loc[0]
            val sy = event.y + loc[1]
            val hitR = dp(34).toFloat()

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragMode = when {
                        hypot(sx - rectLeft, sy - rectTop) <= hitR -> 1
                        hypot(sx - rectRight, sy - rectTop) <= hitR -> 2
                        hypot(sx - rectLeft, sy - rectBottom) <= hitR -> 3
                        hypot(sx - rectRight, sy - rectBottom) <= hitR -> 4
                        abs(sx - rectLeft) <= hitR && sy in rectTop..rectBottom -> 5
                        abs(sx - rectRight) <= hitR && sy in rectTop..rectBottom -> 6
                        abs(sy - rectTop) <= hitR && sx in rectLeft..rectRight -> 7
                        abs(sy - rectBottom) <= hitR && sx in rectLeft..rectRight -> 8
                        else -> 0
                    }
                    lastX = sx
                    lastY = sy
                    return dragMode != 0
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragMode == 0) return false
                    val dx = sx - lastX
                    val dy = sy - lastY
                    lastX = sx
                    lastY = sy
                    val minW = fullW * 0.34f
                    val minH = fullH * 0.34f
                    when (dragMode) {
                        1 -> {
                            rectLeft = (rectLeft + dx).coerceIn(0f, minOf(maxInsetX.toFloat(), rectRight - minW))
                            rectTop = (rectTop + dy).coerceIn(0f, minOf(maxInsetY.toFloat(), rectBottom - minH))
                        }
                        2 -> {
                            rectRight = (rectRight + dx).coerceIn(maxOf(rectLeft + minW, (fullW - maxInsetX).toFloat()), fullW.toFloat())
                            rectTop = (rectTop + dy).coerceIn(0f, minOf(maxInsetY.toFloat(), rectBottom - minH))
                        }
                        3 -> {
                            rectLeft = (rectLeft + dx).coerceIn(0f, minOf(maxInsetX.toFloat(), rectRight - minW))
                            rectBottom = (rectBottom + dy).coerceIn(maxOf(rectTop + minH, (fullH - maxInsetY).toFloat()), fullH.toFloat())
                        }
                        4 -> {
                            rectRight = (rectRight + dx).coerceIn(maxOf(rectLeft + minW, (fullW - maxInsetX).toFloat()), fullW.toFloat())
                            rectBottom = (rectBottom + dy).coerceIn(maxOf(rectTop + minH, (fullH - maxInsetY).toFloat()), fullH.toFloat())
                        }
                        5 -> rectLeft = (rectLeft + dx).coerceIn(0f, minOf(maxInsetX.toFloat(), rectRight - minW))
                        6 -> rectRight = (rectRight + dx).coerceIn(maxOf(rectLeft + minW, (fullW - maxInsetX).toFloat()), fullW.toFloat())
                        7 -> rectTop = (rectTop + dy).coerceIn(0f, minOf(maxInsetY.toFloat(), rectBottom - minH))
                        8 -> rectBottom = (rectBottom + dy).coerceIn(maxOf(rectTop + minH, (fullH - maxInsetY).toFloat()), fullH.toFloat())
                    }
                    updateLabel()
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragMode = 0
                    return true
                }
            }
            return false
        }
    }
}
