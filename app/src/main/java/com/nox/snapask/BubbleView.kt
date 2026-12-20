package com.nox.snapask

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs

class BubbleController(
    private val context: Context,
    private val wm: WindowManager,
    private val prefs: Prefs,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit
) {
    private val density = context.resources.displayMetrics.density
    private val dp = { v: Float -> v * density }

    private val bubbleView = BubbleView(context)
    private val params: WindowManager.LayoutParams
    private var attached = false
    private var snapAnim: ValueAnimator? = null
    private val handler = Handler(Looper.getMainLooper())
    private val dimRunnable = Runnable {
        bubbleView.animate().alpha(0.55f).setDuration(250).start()
    }

    private val viewSizePx = dp(46f + 12f).toInt()
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false
    private var longPressed = false

    private val longPressRunnable = Runnable {
        if (!dragging) {
            longPressed = true
            bubbleView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            onLongPress()
        }
    }

    init {
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val b = wm.currentWindowMetrics.bounds
            val ins = safeInsets()
            val edgePad = dp(2f).toInt()
            val minY = ins.top.coerceAtLeast(dp(24f).toInt())
            val maxY = (b.height() - viewSizePx - ins.bottom.coerceAtLeast(dp(16f).toInt())).coerceAtLeast(minY)
            // One-time migration from legacy absolute coordinates
            val legacyX = prefs.bubbleX
            val legacyY = prefs.bubbleY
            if (legacyX != Int.MIN_VALUE && legacyY != Int.MIN_VALUE) {
                prefs.bubbleOnLeft = (legacyX + viewSizePx / 2) < (b.width() / 2)
                prefs.bubbleYRatio = (legacyY.toFloat() / b.height().coerceAtLeast(1).toFloat()).coerceIn(0.05f, 0.92f)
                prefs.bubbleX = Int.MIN_VALUE
                prefs.bubbleY = Int.MIN_VALUE
            }
            x = if (prefs.bubbleOnLeft) {
                ins.left + edgePad
            } else {
                (b.width() - viewSizePx - ins.right - edgePad).coerceAtLeast(0)
            }
            y = (b.height() * prefs.bubbleYRatio).toInt().coerceIn(minY, maxY)
        }

        setupTouch()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTouch() {
        bubbleView.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnim?.cancel()
                    handler.removeCallbacks(dimRunnable)
                    bubbleView.animate().alpha(1f).setDuration(100).start()
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startX = params.x
                    startY = params.y
                    dragging = false
                    longPressed = false
                    handler.postDelayed(longPressRunnable, longPressTimeout)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                        handler.removeCallbacks(longPressRunnable)
                    }
                    if (dragging) {
                        val b = wm.currentWindowMetrics.bounds
                        val ins = safeInsets()
                        val minY = ins.top.coerceAtLeast(dp(24f).toInt())
                        val maxY = (b.height() - viewSizePx - ins.bottom.coerceAtLeast(dp(16f).toInt())).coerceAtLeast(minY)
                        params.x = (startX + dx.toInt()).coerceIn(-dp(4f).toInt(), b.width() - viewSizePx + dp(4f).toInt())
                        params.y = (startY + dy.toInt()).coerceIn(minY, maxY)
                        safeUpdate()
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(longPressRunnable)
                    if (dragging) {
                        snapToEdge()
                    } else if (!longPressed && ev.actionMasked == MotionEvent.ACTION_UP) {
                        onTap()
                    }
                    scheduleDim()
                    true
                }

                else -> false
            }
        }
    }

    fun show() {
        if (!attached) {
            try {
                wm.addView(bubbleView, params)
                attached = true
                bubbleView.alpha = 1f
                scheduleDim()
            } catch (_: Throwable) {
            }
        } else {
            bubbleView.visibility = View.VISIBLE
            bubbleView.alpha = 1f
            scheduleDim()
        }
    }

    fun hideTemporarily() {
        if (attached) {
            bubbleView.visibility = View.GONE
        }
    }

    fun restoreAfterCapture() {
        if (attached && prefs.bubbleEnabled) {
            bubbleView.visibility = View.VISIBLE
            bubbleView.alpha = 1f
            scheduleDim()
        }
    }

    fun remove() {
        handler.removeCallbacksAndMessages(null)
        snapAnim?.cancel()
        if (attached) {
            try {
                wm.removeView(bubbleView)
            } catch (_: Throwable) {
            }
            attached = false
        }
    }

    fun onConfigurationChanged() {
        if (!attached) return
        val b = wm.currentWindowMetrics.bounds
        val ins = safeInsets()
        val edgePad = dp(2f).toInt()
        val minY = ins.top.coerceAtLeast(dp(24f).toInt())
        val maxY = (b.height() - viewSizePx - ins.bottom.coerceAtLeast(dp(16f).toInt())).coerceAtLeast(minY)
        snapAnim?.cancel()
        params.x = if (prefs.bubbleOnLeft) {
            ins.left + edgePad
        } else {
            (b.width() - viewSizePx - ins.right - edgePad).coerceAtLeast(0)
        }
        params.y = (b.height() * prefs.bubbleYRatio).toInt().coerceIn(minY, maxY)
        safeUpdate()
    }

    fun isOnLeftSide(): Boolean {
        val b = wm.currentWindowMetrics.bounds
        val center = params.x + viewSizePx / 2
        return center < b.width() / 2
    }

    private fun safeInsets(): android.graphics.Insets {
        return wm.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.statusBars() or
                WindowInsets.Type.navigationBars() or
                WindowInsets.Type.displayCutout()
        )
    }

    private fun snapToEdge() {
        val b = wm.currentWindowMetrics.bounds
        val ins = safeInsets()
        val edgePad = dp(2f).toInt()
        val minY = ins.top.coerceAtLeast(dp(24f).toInt())
        val maxY = (b.height() - viewSizePx - ins.bottom.coerceAtLeast(dp(16f).toInt())).coerceAtLeast(minY)
        params.y = params.y.coerceIn(minY, maxY)

        val onLeft = params.x + viewSizePx / 2 < b.width() / 2
        val targetX = if (onLeft) {
            ins.left + edgePad
        } else {
            (b.width() - viewSizePx - ins.right - edgePad).coerceAtLeast(0)
        }
        val fromX = params.x
        snapAnim?.cancel()
        snapAnim = ValueAnimator.ofInt(fromX, targetX).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                safeUpdate()
            }
            start()
        }
        prefs.bubbleOnLeft = onLeft
        prefs.bubbleYRatio = (params.y.toFloat() / b.height().coerceAtLeast(1).toFloat()).coerceIn(0.05f, 0.92f)
    }

    private fun safeUpdate() {
        if (attached) {
            try {
                wm.updateViewLayout(bubbleView, params)
            } catch (_: Throwable) {
            }
        }
    }

    private fun scheduleDim() {
        handler.removeCallbacks(dimRunnable)
        handler.postDelayed(dimRunnable, 2500)
    }

    private inner class BubbleView(context: Context) : View(context) {
        private val radius = dp(23f)
        private val pad = dp(6f)
        private val size = ((radius + pad) * 2).toInt()

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            setShadowLayer(dp(4.5f), 0f, dp(2f), Color.argb(95, 26, 44, 128))
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(2f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val iconPath = Path()

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
            contentDescription = "框题搜悬浮球"
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(size, size)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            val cx = w / 2f
            val cy = h / 2f
            bgPaint.shader = LinearGradient(
                cx - radius, cy - radius,
                cx + radius, cy + radius,
                Color.parseColor("#5B7CFF"),
                Color.parseColor("#3A56E8"),
                Shader.TileMode.CLAMP
            )
            val half = dp(8.5f)
            val len = dp(4.5f)
            iconPath.reset()
            // Top-left corner
            iconPath.moveTo(cx - half, cy - half + len)
            iconPath.lineTo(cx - half, cy - half)
            iconPath.lineTo(cx - half + len, cy - half)
            // Top-right corner
            iconPath.moveTo(cx + half - len, cy - half)
            iconPath.lineTo(cx + half, cy - half)
            iconPath.lineTo(cx + half, cy - half + len)
            // Bottom-right corner
            iconPath.moveTo(cx + half, cy + half - len)
            iconPath.lineTo(cx + half, cy + half)
            iconPath.lineTo(cx + half - len, cy + half)
            // Bottom-left corner
            iconPath.moveTo(cx - half + len, cy + half)
            iconPath.lineTo(cx - half, cy + half)
            iconPath.lineTo(cx - half, cy + half - len)
        }

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            canvas.drawCircle(cx, cy, radius, bgPaint)
            canvas.drawPath(iconPath, strokePaint)
            canvas.drawCircle(cx, cy, dp(2.3f), dotPaint)
        }
    }
}
