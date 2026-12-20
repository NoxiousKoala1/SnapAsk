package com.nox.snapask

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import java.util.concurrent.Executors

class SnapService : AccessibilityService() {

    private lateinit var prefs: Prefs
    private lateinit var wm: WindowManager
    private lateinit var bubble: BubbleController
    private lateinit var autoSender: AutoSender

    private val main = Handler(Looper.getMainLooper())
    private val bg = Executors.newSingleThreadExecutor()

    private var busy = false
    private var captureFromLeft = false
    private var selectionOverlay: SelectionOverlay? = null
    private var activeScreenshot: Bitmap? = null
    private var calibrationOverlay: CalibrationOverlay? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        prefs = Prefs(this)
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        autoSender = AutoSender(this, wm, prefs)
        bubble = BubbleController(
            context = this,
            wm = wm,
            prefs = prefs,
            onTap = { startCapture() },
            onLongPress = { openMain() }
        )
        updateTargetPackage(prefs.dsPackage)
        applyBubbleVisibility()
    }

    fun updateTargetPackage(pkg: String) {
        try {
            val info = serviceInfo ?: return
            info.packageNames = arrayOf(pkg)
            serviceInfo = info
        } catch (_: Throwable) {
        }
    }

    fun applyBubbleVisibility() {
        main.post {
            if (!::bubble.isInitialized) return@post
            if (prefs.bubbleEnabled) {
                bubble.show()
            } else {
                bubble.remove()
            }
        }
    }

    fun isBubbleOnLeft(): Boolean = ::bubble.isInitialized && bubble.isOnLeftSide()

    fun isPackageInSplitScreen(pkg: String): Boolean {
        try {
            val wins = windows ?: return false
            val bounds = wm.currentWindowMetrics.bounds
            val sw = bounds.width().coerceAtLeast(1)
            val sh = bounds.height().coerceAtLeast(1)
            val partialPackages = mutableSetOf<String>()
            var targetPartial = false
            val r = Rect()
            for (w in wins) {
                if (w.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) continue
                val root = w.root ?: continue
                val wPkg = root.packageName?.toString() ?: continue
                w.getBoundsInScreen(r)
                if (r.width() <= 0 || r.height() <= 0) continue
                val isPartial = r.width() < (sw * 0.94f) || r.height() < (sh * 0.94f)
                if (isPartial) {
                    partialPackages.add(wPkg)
                    if (wPkg == pkg) targetPartial = true
                }
            }
            // In split-screen, at least 2 distinct visible app windows occupy partial screen panes
            return targetPartial && partialPackages.size >= 2
        } catch (_: Throwable) {
            return false
        }
    }

    fun isPackageWindowVisible(pkg: String): Boolean {
        try {
            val active = rootInActiveWindow
            if (active != null && active.packageName?.toString() == pkg) return true
        } catch (_: Throwable) {
        }
        try {
            val wins = windows
            if (wins != null) {
                for (w in wins) {
                    val r = w.root ?: continue
                    if (r.packageName?.toString() == pkg) return true
                }
            }
        } catch (_: Throwable) {
        }
        return false
    }

    fun startCapture() {
        main.post {
            if (busy || !::bubble.isInitialized) return@post
            busy = true
            captureFromLeft = bubble.isOnLeftSide()
            calibrationOverlay?.dismiss()
            calibrationOverlay = null
            autoSender.cancel()
            bubble.hideTemporarily()
            main.postDelayed({
                ScreenCapturer.capture(this, allowRootFallback = prefs.rootEnhanceEnabled) { bmp ->
                    if (bmp == null) {
                        Toast.makeText(this, "截图失败，请检查无障碍权限是否正常", Toast.LENGTH_SHORT).show()
                        bubble.restoreAfterCapture()
                        busy = false
                        return@capture
                    }
                    showSelection(bmp)
                }
            }, 120)
        }
    }

    private fun showSelection(bmp: Bitmap) {
        activeScreenshot = bmp
        val overlay = SelectionOverlay(
            context = this,
            wm = wm,
            screenshot = bmp,
            releaseToSend = prefs.releaseToSend,
            onSelected = { rect -> finishSelection(bmp, rect) },
            onCancel = { cancelSelection() }
        )
        selectionOverlay = overlay
        overlay.show()
    }

    private fun finishSelection(src: Bitmap, rect: Rect) {
        selectionOverlay = null
        activeScreenshot = null
        bubble.restoreAfterCapture()
        bg.execute {
            var cropped: Bitmap? = null
            try {
                val safeLeft = rect.left.coerceIn(0, (src.width - 1).coerceAtLeast(0))
                val safeTop = rect.top.coerceIn(0, (src.height - 1).coerceAtLeast(0))
                val safeW = rect.width().coerceIn(1, (src.width - safeLeft).coerceAtLeast(1))
                val safeH = rect.height().coerceIn(1, (src.height - safeTop).coerceAtLeast(1))
                cropped = Bitmap.createBitmap(src, safeLeft, safeTop, safeW, safeH)
                DeepSeekSender.send(this, cropped, prefs, autoSender, alignLeft = captureFromLeft)
            } catch (_: Throwable) {
                main.post {
                    Toast.makeText(this, "裁剪截图失败", Toast.LENGTH_SHORT).show()
                }
            } finally {
                if (cropped != null && cropped !== src && !cropped.isRecycled) {
                    cropped.recycle()
                }
                if (!src.isRecycled) {
                    src.recycle()
                }
                main.post { busy = false }
            }
        }
    }

    private fun cancelSelection() {
        selectionOverlay?.dismiss()
        selectionOverlay = null
        activeScreenshot?.let {
            if (!it.isRecycled) it.recycle()
        }
        activeScreenshot = null
        bubble.restoreAfterCapture()
        busy = false
    }

    fun showCalibration() {
        main.post {
            if (!::wm.isInitialized) return@post
            calibrationOverlay?.dismiss()
            bubble.hideTemporarily()
            val ov = CalibrationOverlay(this, wm, prefs) {
                calibrationOverlay = null
                bubble.restoreAfterCapture()
            }
            calibrationOverlay = ov
            ov.show()
        }
    }

    private fun openMain() {
        try {
            val intent = Intent(this, MainActivity::class.java).apply {
                var flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                if (prefs.hideFromRecents) {
                    flags = flags or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                }
                addFlags(flags)
            }
            startActivity(intent)
        } catch (_: Throwable) {
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (selectionOverlay != null) {
            cancelSelection()
        }
        if (::bubble.isInitialized) {
            bubble.onConfigurationChanged()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Polling-based AutoSender runs only while a send task is active.
    }

    override fun onInterrupt() {
        autoSender.cancel()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        cleanup()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        super.onDestroy()
    }

    private fun cleanup() {
        instance = null
        main.removeCallbacksAndMessages(null)
        if (::autoSender.isInitialized) autoSender.cancel()
        selectionOverlay?.dismiss()
        selectionOverlay = null
        activeScreenshot?.let { if (!it.isRecycled) it.recycle() }
        activeScreenshot = null
        calibrationOverlay?.dismiss()
        calibrationOverlay = null
        if (::bubble.isInitialized) bubble.remove()
    }

    companion object {
        @Volatile
        var instance: SnapService? = null
    }
}
