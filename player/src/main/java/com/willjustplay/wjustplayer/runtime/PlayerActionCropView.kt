package com.willjustplay.wjustplayer.runtime

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.data.Region
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Full-screen interactive overlay for Wjust Player Per-Action Calibration (strictly Image & Number OCR).
 *
 * - When [screenshot] is non-null (`isImageCrop = true`): renders the frozen game frame so the player
 *   can crop a 1:1 replacement PNG target image on their device without editing the encrypted `.wjm`.
 * - When [screenshot] is null (`isImageCrop = false`): renders transparently over the live screen so
 *   the player can drag a search / OCR reading rectangle (or pick "Layar Penuh").
 */
@SuppressLint("ViewConstructor")
class PlayerActionCropView(
    context: Context,
    private val titleLabel: String,
    private val screenWidth: Int,
    private val screenHeight: Int,
    private val screenshot: Bitmap?,
    initialRegion: Region? = null,
    private val onSaveImage: ((cropped: Bitmap, region: Region) -> Unit)? = null,
    private val onSaveRegion: ((region: Region?) -> Unit)? = null,
    private val onCancel: () -> Unit
) : FrameLayout(context) {

    private val isImageCrop = screenshot != null
    private val d = resources.displayMetrics.density
    private fun dp(v: Int): Int = (v * d).toInt()

    private val fullW = screenWidth.coerceAtLeast(16)
    private val fullH = screenHeight.coerceAtLeast(16)
    private val minBoxPx = dp(20).toFloat().coerceAtLeast(16f)

    private var rectLeft: Float
    private var rectTop: Float
    private var rectRight: Float
    private var rectBottom: Float

    private val infoLabel: TextView
    private val canvasView: CropCanvasView
    private val panel: LinearLayout
    private val panelLp: LayoutParams

    init {
        if (initialRegion != null && initialRegion.width >= 8 && initialRegion.height >= 8) {
            rectLeft = initialRegion.left.toFloat().coerceIn(0f, fullW - minBoxPx)
            rectTop = initialRegion.top.toFloat().coerceIn(0f, fullH - minBoxPx)
            rectRight = initialRegion.right.toFloat().coerceIn(rectLeft + minBoxPx, fullW.toFloat())
            rectBottom = initialRegion.bottom.toFloat().coerceIn(rectTop + minBoxPx, fullH.toFloat())
        } else {
            val defaultW = (fullW * if (isImageCrop) 0.24f else 0.42f).coerceIn(minBoxPx * 2f, fullW * 0.7f)
            val defaultH = (fullH * if (isImageCrop) 0.14f else 0.20f).coerceIn(minBoxPx * 2f, fullH * 0.5f)
            rectLeft = ((fullW - defaultW) * 0.5f).coerceIn(0f, fullW - minBoxPx)
            rectTop = ((fullH - defaultH) * 0.5f).coerceIn(0f, fullH - minBoxPx)
            rectRight = (rectLeft + defaultW).coerceAtMost(fullW.toFloat())
            rectBottom = (rectTop + defaultH).coerceAtMost(fullH.toFloat())
        }

        canvasView = CropCanvasView(context)
        addView(canvasView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val accentHex = if (isImageCrop) "#22D3EE" else "#F59E0B"
        panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#EE0A1020"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor(accentHex))
            }
            elevation = dp(6).toFloat()
        }

        val prefix = if (isImageCrop) "✂ Crop Gambar" else "📐 Pilih Area"
        panel.addView(TextView(context).apply {
            text = "$prefix: ${titleLabel.ifBlank { "Kalibrasi" }}"
            setTextColor(Color.WHITE)
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
        })

        infoLabel = TextView(context).apply {
            setTextColor(Color.parseColor("#7DD3FC"))
            textSize = 10.2f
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
                    cornerRadius = dp(10).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { if (marginEndDp > 0) marginEnd = dp(marginEndDp) }
                setOnClickListener { onClick() }
            }

        if (!isImageCrop) {
            btnRow.addView(actionBtn("Layar Penuh", "#0369A1") {
                onSaveRegion?.invoke(null)
            })
        }
        btnRow.addView(actionBtn("Batal", "#475569") { onCancel() })
        btnRow.addView(actionBtn(if (isImageCrop) "Simpan Gambar" else "Simpan Area", "#0D9488", marginEndDp = 0) {
            if (isImageCrop) {
                saveCroppedImage()
            } else {
                val r = currentRegion()
                onSaveRegion?.invoke(r)
            }
        })
        panel.addView(btnRow)

        panelLp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = dp(42)
            bottomMargin = dp(42)
        }
        addView(panel, panelLp)
        updateLabelAndToolbarPosition()
    }

    private fun currentRegion(): Region {
        val l = rectLeft.roundToInt().coerceIn(0, fullW - 4)
        val t = rectTop.roundToInt().coerceIn(0, fullH - 4)
        val r = rectRight.roundToInt().coerceIn(l + 4, fullW)
        val b = rectBottom.roundToInt().coerceIn(t + 4, fullH)
        return Region(l, t, r, b)
    }

    private fun saveCroppedImage() {
        val src = screenshot ?: return
        val reg = currentRegion()
        val sx = src.width.toFloat() / fullW.toFloat()
        val sy = src.height.toFloat() / fullH.toFloat()
        val cl = (reg.left * sx).roundToInt().coerceIn(0, (src.width - 4).coerceAtLeast(0))
        val ct = (reg.top * sy).roundToInt().coerceIn(0, (src.height - 4).coerceAtLeast(0))
        val cr = (reg.right * sx).roundToInt().coerceIn(cl + 4, src.width)
        val cb = (reg.bottom * sy).roundToInt().coerceIn(ct + 4, src.height)
        val cw = (cr - cl).coerceAtLeast(4)
        val ch = (cb - ct).coerceAtLeast(4)
        val cropped = runCatching {
            Bitmap.createBitmap(src, cl, ct, cw, ch)
        }.getOrNull() ?: return
        onSaveImage?.invoke(cropped, reg)
    }

    private fun updateLabelAndToolbarPosition() {
        val r = currentRegion()
        infoLabel.text = "${r.width}×${r.height} px • (${r.left}, ${r.top})–(${r.right}, ${r.bottom})"
        val boxMidY = (rectTop + rectBottom) * 0.5f
        val wantBottom = boxMidY < fullH * 0.42f
        val targetGravity = (if (wantBottom) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
        if (panelLp.gravity != targetGravity) {
            panelLp.gravity = targetGravity
            panel.layoutParams = panelLp
        }
    }

    private inner class CropCanvasView(context: Context) : View(context) {
        private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val dimPaint = Paint().apply {
            color = Color.argb(if (isImageCrop) 155 else 135, 2, 6, 23)
            style = Paint.Style.FILL
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(if (isImageCrop) "#22D3EE" else "#F59E0B")
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat().coerceAtLeast(2f)
        }
        private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(95, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = dp(1).toFloat().coerceAtLeast(1f)
        }
        private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor(if (isImageCrop) "#22D3EE" else "#F59E0B")
            style = Paint.Style.FILL
        }
        private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
        }

        private val loc = IntArray(2)
        private val srcRect = Rect()
        private val dstRect = RectF()
        private val boxRect = RectF()
        private var dragMode = 0 // 1=TL, 2=TR, 3=BL, 4=BR, 5=L, 6=R, 7=T, 8=B, 9=MOVE
        private var lastX = 0f
        private var lastY = 0f

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            getLocationOnScreen(loc)
            val ox = loc[0].toFloat()
            val oy = loc[1].toFloat()
            val w = width.toFloat()
            val h = height.toFloat()

            screenshot?.let { bmp ->
                if (!bmp.isRecycled) {
                    srcRect.set(0, 0, bmp.width, bmp.height)
                    dstRect.set(-ox, -oy, fullW - ox, fullH - oy)
                    canvas.drawBitmap(bmp, srcRect, dstRect, bmpPaint)
                }
            }

            val l = rectLeft - ox
            val t = rectTop - oy
            val r = rectRight - ox
            val b = rectBottom - oy

            canvas.drawRect(0f, 0f, w, t.coerceAtLeast(0f), dimPaint)
            canvas.drawRect(0f, b.coerceAtMost(h), w, h, dimPaint)
            canvas.drawRect(0f, t, l.coerceAtLeast(0f), b, dimPaint)
            canvas.drawRect(r.coerceAtMost(w), t, w, b, dimPaint)

            boxRect.set(l, t, r, b)
            canvas.drawRect(boxRect, borderPaint)

            val cx = (l + r) * 0.5f
            val cy = (t + b) * 0.5f
            canvas.drawLine(cx, t, cx, b, guidePaint)
            canvas.drawLine(l, cy, r, cy, guidePaint)

            val hr = dp(10).toFloat()
            for ((px, py) in arrayOf(l to t, r to t, l to b, r to b)) {
                canvas.drawCircle(px, py, hr, handlePaint)
                canvas.drawCircle(px, py, hr, handleStroke)
            }
            val mr = dp(6).toFloat()
            for ((px, py) in arrayOf(l to cy, r to cy, cx to t, cx to b)) {
                canvas.drawCircle(px, py, mr, handlePaint)
                canvas.drawCircle(px, py, mr, handleStroke)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            getLocationOnScreen(loc)
            val sx = event.x + loc[0]
            val sy = event.y + loc[1]
            val hitR = dp(30).toFloat()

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
                        sx in rectLeft..rectRight && sy in rectTop..rectBottom -> 9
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
                    when (dragMode) {
                        1 -> {
                            rectLeft = (rectLeft + dx).coerceIn(0f, rectRight - minBoxPx)
                            rectTop = (rectTop + dy).coerceIn(0f, rectBottom - minBoxPx)
                        }
                        2 -> {
                            rectRight = (rectRight + dx).coerceIn(rectLeft + minBoxPx, fullW.toFloat())
                            rectTop = (rectTop + dy).coerceIn(0f, rectBottom - minBoxPx)
                        }
                        3 -> {
                            rectLeft = (rectLeft + dx).coerceIn(0f, rectRight - minBoxPx)
                            rectBottom = (rectBottom + dy).coerceIn(rectTop + minBoxPx, fullH.toFloat())
                        }
                        4 -> {
                            rectRight = (rectRight + dx).coerceIn(rectLeft + minBoxPx, fullW.toFloat())
                            rectBottom = (rectBottom + dy).coerceIn(rectTop + minBoxPx, fullH.toFloat())
                        }
                        5 -> rectLeft = (rectLeft + dx).coerceIn(0f, rectRight - minBoxPx)
                        6 -> rectRight = (rectRight + dx).coerceIn(rectLeft + minBoxPx, fullW.toFloat())
                        7 -> rectTop = (rectTop + dy).coerceIn(0f, rectBottom - minBoxPx)
                        8 -> rectBottom = (rectBottom + dy).coerceIn(rectTop + minBoxPx, fullH.toFloat())
                        9 -> {
                            val bw = rectRight - rectLeft
                            val bh = rectBottom - rectTop
                            val nl = (rectLeft + dx).coerceIn(0f, (fullW - bw).coerceAtLeast(0f))
                            val nt = (rectTop + dy).coerceIn(0f, (fullH - bh).coerceAtLeast(0f))
                            rectLeft = nl
                            rectTop = nt
                            rectRight = nl + bw
                            rectBottom = nt + bh
                        }
                    }
                    updateLabelAndToolbarPosition()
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
