package com.nox.snapask

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast

class CalibrationOverlay(
    private val context: Context,
    private val wm: WindowManager,
    private val prefs: Prefs,
    private val onDone: () -> Unit
) {
    private val density = context.resources.displayMetrics.density
    private val dp = { v: Float -> v * density }

    private var root: FrameLayout? = null
    private var attached = false

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (attached) return
        val bounds = wm.currentWindowMetrics.bounds
        val w = bounds.width().coerceAtLeast(1)
        val h = bounds.height().coerceAtLeast(1)

        val container = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismiss()
                    onDone()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(Color.argb(52, 0, 0, 0))
            isFocusable = true
            isFocusableInTouchMode = true
        }

        val hint = TextView(context).apply {
            text = "请点按 DeepSeek 的「发送」按钮位置\n（点按后自动保存，按返回键取消）"
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.argb(220, 24, 32, 51))
                cornerRadius = dp(16f)
            }
            setPadding(dp(22f).toInt(), dp(14f).toInt(), dp(22f).toInt(), dp(14f).toInt())
        }
        container.addView(
            hint,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        container.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_UP) {
                val cur = wm.currentWindowMetrics.bounds
                val cw = cur.width().coerceAtLeast(1)
                val ch = cur.height().coerceAtLeast(1)
                val landscape = cw > ch
                val rx = ev.rawX / cw.toFloat()
                val ry = ev.rawY / ch.toFloat()
                prefs.saveCalib(landscape, rx, ry)
                val ori = if (landscape) "横屏" else "竖屏"
                Toast.makeText(
                    context,
                    "已保存${ori}发送按钮位置（${(rx * 100).toInt()}%, ${(ry * 100).toInt()}%）",
                    Toast.LENGTH_SHORT
                ).show()
                dismiss()
                onDone()
                true
            } else {
                true
            }
        }

        @Suppress("DEPRECATION")
        val lp = WindowManager.LayoutParams(
            w,
            h,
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

        root = container
        try {
            wm.addView(container, lp)
            attached = true
            container.requestFocus()
        } catch (_: Throwable) {
            onDone()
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
}
