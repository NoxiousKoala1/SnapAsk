package com.nox.snapask

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max
import kotlin.math.min

class SelectionOverlay(
    private val context: Context,
    private val wm: WindowManager,
    private val screenshot: Bitmap,
    private val releaseToSend: Boolean,
    private val onSelected: (Rect) -> Unit,
    private val onCancel: () -> Unit
) {
    private val density = context.resources.displayMetrics.density
    private val dp = { v: Float -> v * density }

    private var root: FrameLayout? = null
    private var attached = false
    private lateinit var selectView: SelectView
    private lateinit var confirmBar: LinearLayout
    private var pendingRect: Rect? = null

    fun show() {
        if (attached) return
        val metrics = wm.currentWindowMetrics
        val bounds = metrics.bounds
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()
        )
        val safeTop = insets.top.coerceAtLeast(dp(24f).toInt())
        val isNarrow = (bounds.width() / density) < 420f
        val container = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismiss()
                    onCancel()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }

        selectView = SelectView(context)
        container.addView(
            selectView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val toolbar = buildToolbar(isNarrow)
        container.addView(
            toolbar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = safeTop + dp(12f).toInt()
                leftMargin = dp(12f).toInt()
                rightMargin = dp(12f).toInt()
            }
        )

        confirmBar = buildConfirmBar()
        confirmBar.visibility = View.GONE
        container.addView(
            confirmBar,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            )
        )

        @Suppress("DEPRECATION")
        val lp = WindowManager.LayoutParams(
            bounds.width(),
            bounds.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_FULLSCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        }

        container.isFocusable = true
        container.isFocusableInTouchMode = true

        root = container
        try {
            wm.addView(container, lp)
            attached = true
            container.requestFocus()
        } catch (_: Throwable) {
            onCancel()
        }
    }

    fun dismiss() {
        val r = root ?: return
        if (attached) {
            try {
                wm.removeView(r)
            } catch (_: Throwable) {
            }
            attached = false
        }
        root = null
    }

    private fun buildToolbar(isNarrow: Boolean): LinearLayout {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(215, 22, 28, 42))
                cornerRadius = dp(24f)
            }
            setPadding(dp(if (isNarrow) 12f else 16f).toInt(), dp(8f).toInt(), dp(10f).toInt(), dp(8f).toInt())
            elevation = dp(6f)
        }

        val hint = TextView(context).apply {
            text = when {
                isNarrow && releaseToSend -> "框选题目，松手发送"
                isNarrow -> "框选题目"
                releaseToSend -> "拖动框选题目，松手发送"
                else -> "拖动框选题目"
            }
            setTextColor(Color.WHITE)
            textSize = if (isNarrow) 12f else 13f
            setPadding(0, 0, dp(10f).toInt(), 0)
        }
        bar.addView(hint)

        val btnFull = makeChipButton("全屏", Color.argb(255, 77, 107, 254)) {
            val rect = Rect(0, 0, screenshot.width, screenshot.height)
            dismiss()
            onSelected(rect)
        }
        bar.addView(btnFull, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(8f).toInt() })

        val btnClose = makeChipButton("✕", Color.argb(120, 255, 255, 255)) {
            dismiss()
            onCancel()
        }
        bar.addView(btnClose)

        return bar
    }

    private fun buildConfirmBar(): LinearLayout {
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.argb(225, 22, 28, 42))
                cornerRadius = dp(22f)
            }
            setPadding(dp(10f).toInt(), dp(6f).toInt(), dp(10f).toInt(), dp(6f).toInt())
            elevation = dp(8f)
        }

        val btnReselect = makeChipButton("↺ 重选", Color.argb(80, 255, 255, 255)) {
            pendingRect = null
            selectView.clearSelection()
            confirmBar.visibility = View.GONE
        }
        bar.addView(btnReselect, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(8f).toInt() })

        val btnSend = makeChipButton("✓ 发送", Color.argb(255, 77, 107, 254)) {
            val rect = pendingRect ?: return@makeChipButton
            dismiss()
            onSelected(rect)
        }
        bar.addView(btnSend)
        return bar
    }

    private fun makeChipButton(label: String, bgColor: Int, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(bgColor)
                cornerRadius = dp(16f)
            }
            setPadding(dp(12f).toInt(), dp(5f).toInt(), dp(12f).toInt(), dp(5f).toInt())
            setOnClickListener { onClick() }
        }
    }

    private fun positionConfirmBar(sel: RectF) {
        val container = root ?: return
        confirmBar.measure(
            View.MeasureSpec.makeMeasureSpec(container.width, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(container.height, View.MeasureSpec.AT_MOST)
        )
        val bw = confirmBar.measuredWidth
        val bh = confirmBar.measuredHeight
        val margin = dp(10f)
        var left = (sel.centerX() - bw / 2f).toInt()
        left = left.coerceIn(dp(12f).toInt(), (container.width - bw - dp(12f).toInt()).coerceAtLeast(0))
        var top = (sel.bottom + margin).toInt()
        if (top + bh > container.height - dp(20f).toInt()) {
            top = (sel.top - bh - margin).toInt()
                .coerceAtLeast(dp(84f).toInt())
        }
        val lp = confirmBar.layoutParams as FrameLayout.LayoutParams
        lp.leftMargin = left
        lp.topMargin = top
        confirmBar.layoutParams = lp
        confirmBar.visibility = View.VISIBLE
    }

    private inner class SelectView(context: Context) : View(context) {
        private val dimPaint = Paint().apply {
            color = Color.argb(140, 0, 0, 0)
            style = Paint.Style.FILL
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4D6BFE")
            style = Paint.Style.STROKE
            strokeWidth = dp(2f)
        }
        private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(3.5f)
            strokeCap = Paint.Cap.ROUND
        }
        private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(200, 22, 28, 42)
            style = Paint.Style.FILL
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = dp(11.5f)
        }

        private val maskPath = Path().apply { fillType = Path.FillType.EVEN_ODD }
        private val loc = IntArray(2)
        private val sel = RectF()
        private var hasSel = false
        private var startX = 0f
        private var startY = 0f
        private val minSize = dp(24f)

        fun clearSelection() {
            hasSel = false
            invalidate()
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    confirmBar.visibility = View.GONE
                    pendingRect = null
                    startX = event.x.coerceIn(0f, width.toFloat())
                    startY = event.y.coerceIn(0f, height.toFloat())
                    sel.set(startX, startY, startX, startY)
                    hasSel = true
                    invalidate()
                    return true
                }

                MotionEvent.ACTION_MOVE -> {
                    val curX = event.x.coerceIn(0f, width.toFloat())
                    val curY = event.y.coerceIn(0f, height.toFloat())
                    sel.set(
                        min(startX, curX),
                        min(startY, curY),
                        max(startX, curX),
                        max(startY, curY)
                    )
                    invalidate()
                    return true
                }

                MotionEvent.ACTION_UP -> {
                    if (sel.width() < minSize || sel.height() < minSize) {
                        hasSel = false
                        pendingRect = null
                        confirmBar.visibility = View.GONE
                        invalidate()
                        return true
                    }
                    getLocationOnScreen(loc)
                    val screenRect = Rect(
                        (sel.left + loc[0]).toInt(),
                        (sel.top + loc[1]).toInt(),
                        (sel.right + loc[0]).toInt(),
                        (sel.bottom + loc[1]).toInt()
                    )
                    val clipped = Rect(
                        screenRect.left.coerceIn(0, screenshot.width),
                        screenRect.top.coerceIn(0, screenshot.height),
                        screenRect.right.coerceIn(0, screenshot.width),
                        screenRect.bottom.coerceIn(0, screenshot.height)
                    )
                    if (clipped.width() < 8 || clipped.height() < 8) {
                        hasSel = false
                        invalidate()
                        return true
                    }
                    if (releaseToSend) {
                        dismiss()
                        onSelected(clipped)
                    } else {
                        pendingRect = clipped
                        positionConfirmBar(sel)
                    }
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        override fun onDraw(canvas: Canvas) {
            getLocationOnScreen(loc)
            val ox = loc[0].toFloat()
            val oy = loc[1].toFloat()

            // Frozen screenshot aligned to real screen coordinates
            canvas.drawBitmap(screenshot, -ox, -oy, null)

            if (hasSel && sel.width() > 2f && sel.height() > 2f) {
                maskPath.reset()
                maskPath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
                maskPath.addRect(sel, Path.Direction.CW)
                canvas.drawPath(maskPath, dimPaint)

                canvas.drawRect(sel, borderPaint)

                // Bold corner ticks
                val cl = min(dp(18f), min(sel.width(), sel.height()) / 2f)
                // Top-left
                canvas.drawLine(sel.left, sel.top + cl, sel.left, sel.top, cornerPaint)
                canvas.drawLine(sel.left, sel.top, sel.left + cl, sel.top, cornerPaint)
                // Top-right
                canvas.drawLine(sel.right - cl, sel.top, sel.right, sel.top, cornerPaint)
                canvas.drawLine(sel.right, sel.top, sel.right, sel.top + cl, cornerPaint)
                // Bottom-right
                canvas.drawLine(sel.right, sel.bottom - cl, sel.right, sel.bottom, cornerPaint)
                canvas.drawLine(sel.right - cl, sel.bottom, sel.right, sel.bottom, cornerPaint)
                // Bottom-left
                canvas.drawLine(sel.left, sel.bottom - cl, sel.left, sel.bottom, cornerPaint)
                canvas.drawLine(sel.left, sel.bottom, sel.left + cl, sel.bottom, cornerPaint)

                // Dimensions badge
                val dimText = "${sel.width().toInt()} × ${sel.height().toInt()}"
                val tw = labelPaint.measureText(dimText)
                val padX = dp(7f)
                val padY = dp(4f)
                val bh = dp(20f)
                val bx = sel.left.coerceIn(dp(4f), (width - tw - padX * 2 - dp(4f)).coerceAtLeast(dp(4f)))
                val by = if (sel.top > bh + dp(6f)) sel.top - bh - dp(4f) else sel.top + dp(6f)
                val badge = RectF(bx, by, bx + tw + padX * 2, by + bh)
                canvas.drawRoundRect(badge, dp(6f), dp(6f), labelBgPaint)
                canvas.drawText(dimText, badge.left + padX, badge.bottom - padY - dp(1f), labelPaint)
            } else {
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
            }
        }
    }
}
