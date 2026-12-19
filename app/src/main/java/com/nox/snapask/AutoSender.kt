package com.nox.snapask

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import java.io.File
import java.util.ArrayDeque

class AutoSender(
    private val svc: AccessibilityService,
    private val wm: WindowManager,
    private val prefs: Prefs
) {
    private val handler = Handler(Looper.getMainLooper())
    private var active = false
    private var startWall = 0L
    private var firstSeenDs = 0L
    private var promptFilled = false
    private var sendClicked = false
    private var targetPkg = Prefs.DEFAULT_DS_PACKAGE
    private var targetPrompt = ""
    private var preSendDelayMs = 1200

    private val busyRegex =
        Regex("上传中|解析中|识别中|处理中|uploading|processing", RegexOption.IGNORE_CASE)

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!active) return
            val now = SystemClock.uptimeMillis()
            if (now - startWall > TIMEOUT_MS) {
                onTimeout()
                return
            }

            val root = findTargetRoot()
            if (root == null) {
                handler.postDelayed(this, POLL_INTERVAL_MS)
                return
            }

            if (firstSeenDs == 0L) {
                firstSeenDs = now
            }

            val nodes = collectNodes(root)
            val bounds = wm.currentWindowMetrics.bounds
            val screenW = bounds.width().coerceAtLeast(1)
            val screenH = bounds.height().coerceAtLeast(1)

            val winRect = Rect()
            root.getBoundsInScreen(winRect)
            if (winRect.width() <= 0 || winRect.height() <= 0) {
                winRect.set(0, 0, screenW, screenH)
            }

            // 1. Fill prompt only into the chat input box (never sidebar search box).
            // DeepSeek natively accepts EXTRA_TEXT into the chat composer, so this is only a fallback.
            if (!promptFilled && targetPrompt.isNotEmpty()) {
                val input = findChatInput(nodes, winRect)
                if (input != null) {
                    val curText = input.text?.toString()?.trim().orEmpty()
                    val hint = input.hintText?.toString()?.trim().orEmpty()
                    if (curText.isEmpty() || (hint.isNotEmpty() && curText == hint)) {
                        val args = Bundle().apply {
                            putCharSequence(
                                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                targetPrompt
                            )
                        }
                        input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    }
                    promptFilled = true
                }
            }

            val elapsedDs = now - firstSeenDs
            val isUploading = nodes.any { n ->
                val t = n.text?.toString().orEmpty()
                val d = n.contentDescription?.toString().orEmpty()
                (t.isNotEmpty() && busyRegex.containsMatchIn(t)) ||
                    (d.isNotEmpty() && busyRegex.containsMatchIn(d))
            }

            if (!isUploading && elapsedDs >= preSendDelayMs && !sendClicked) {
                val sendNode = findBestSendButton(nodes, winRect)
                if (sendNode != null) {
                    if (!sendNode.isEnabled) {
                        // Button visible but disabled (still uploading/preparing)
                        handler.postDelayed(this, POLL_INTERVAL_MS)
                        return
                    }
                    sendClicked = true
                    val clicked = clickNodeOrGesture(sendNode)
                    if (clicked) {
                        finishWithToast("✓ 已发送到 DeepSeek")
                        return
                    } else {
                        sendClicked = false
                    }
                } else {
                    val landscape = screenW > screenH
                    val calib = prefs.getCalib(landscape)
                    val calibWait = maxOf(preSendDelayMs.toLong(), 2500L)
                    if (calib != null && elapsedDs >= calibWait) {
                        sendClicked = true
                        tapAt(calib.first * screenW, calib.second * screenH)
                        finishWithToast("✓ 已按校准位置点击发送")
                        return
                    }
                }
            }

            handler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    /**
     * Locates DeepSeek's window root across both active fullscreen and freeform small-window
     * modes (even if another underlying app currently holds input focus).
     */
    private fun findTargetRoot(): AccessibilityNodeInfo? {
        try {
            val activeRoot = svc.rootInActiveWindow
            if (activeRoot != null && activeRoot.packageName?.toString() == targetPkg) {
                return activeRoot
            }
        } catch (_: Throwable) {
        }
        try {
            val windows = svc.windows
            if (windows != null) {
                for (w in windows) {
                    val r = w.root ?: continue
                    if (r.packageName?.toString() == targetPkg) {
                        return r
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return null
    }

    fun start(dsPkg: String, prompt: String, delayMs: Int) {
        cancel()
        targetPkg = dsPkg
        targetPrompt = prompt
        preSendDelayMs = delayMs
        startWall = SystemClock.uptimeMillis()
        firstSeenDs = 0L
        promptFilled = false
        sendClicked = false
        active = true
        handler.postDelayed(pollRunnable, 400)
    }

    fun cancel() {
        active = false
        handler.removeCallbacks(pollRunnable)
    }

    private fun finishWithToast(msg: String) {
        active = false
        handler.removeCallbacks(pollRunnable)
        Toast.makeText(svc, msg, Toast.LENGTH_SHORT).show()
    }

    private fun onTimeout() {
        active = false
        handler.removeCallbacks(pollRunnable)
        dumpTreeToFile()
        Toast.makeText(
            svc,
            "未自动找到发送按钮，请手动点击发送（可在设置中校准）",
            Toast.LENGTH_LONG
        ).show()
    }

    private fun collectNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val list = ArrayList<AccessibilityNodeInfo>(128)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var count = 0
        while (queue.isNotEmpty() && count < 600) {
            val n = queue.removeFirst()
            list.add(n)
            count++
            for (i in 0 until n.childCount) {
                val c = n.getChild(i) ?: continue
                queue.add(c)
            }
        }
        return list
    }

    private fun findChatInput(
        nodes: List<AccessibilityNodeInfo>,
        winRect: Rect
    ): AccessibilityNodeInfo? {
        val rect = Rect()
        val searchRegex = Regex("搜索|search", RegexOption.IGNORE_CASE)
        val minCenterY = winRect.top + winRect.height() * 0.45f
        var best: AccessibilityNodeInfo? = null
        var bestY = -1
        for (n in nodes) {
            if (!n.isVisibleToUser) continue
            val isEdit = n.isEditable || n.className?.toString()?.contains("EditText", true) == true
            if (!isEdit) continue
            val hint = n.hintText?.toString().orEmpty()
            val desc = n.contentDescription?.toString().orEmpty()
            if (searchRegex.containsMatchIn(hint) || searchRegex.containsMatchIn(desc)) continue
            n.getBoundsInScreen(rect)
            // Skip top search bars within DeepSeek's window (works in both fullscreen and freeform)
            if (rect.centerY() < minCenterY) continue
            if (rect.centerY() > bestY) {
                bestY = rect.centerY()
                best = n
            }
        }
        return best
    }

    private fun findBestSendButton(
        nodes: List<AccessibilityNodeInfo>,
        winRect: Rect
    ): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestScore = 0
        var bestPos = -1f
        val rect = Rect()
        val stopRegex = Regex("停止|stop", RegexOption.IGNORE_CASE)
        val winW = winRect.width().coerceAtLeast(1).toFloat()
        val winH = winRect.height().coerceAtLeast(1).toFloat()

        for (n in nodes) {
            if (!n.isVisibleToUser) continue
            val id = n.viewIdResourceName?.lowercase().orEmpty()
            val text = n.text?.toString()?.trim().orEmpty()
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            if (stopRegex.containsMatchIn(text) || stopRegex.containsMatchIn(desc)) continue

            var score = 0
            if (id.contains("send")) score += 3
            if (text.contains("发送") || text.equals("send", ignoreCase = true) ||
                desc.contains("发送") || desc.equals("send", ignoreCase = true)
            ) {
                score += 3
            }
            if (score < 3) continue

            // Avoid matching input hints or long sentences mentioning "发送"
            if (n.isEditable) continue
            if (text.length > 10 && desc.length > 10) continue

            n.getBoundsInScreen(rect)
            if (rect.width() <= 0 || rect.height() <= 0) continue

            // Prefer bottom-right within DeepSeek's window on tie
            val pos = ((rect.centerX() - winRect.left) / winW) +
                ((rect.centerY() - winRect.top) / winH)
            if (score > bestScore || (score == bestScore && pos > bestPos)) {
                bestScore = score
                bestPos = pos
                best = n
            }
        }
        return best
    }

    private fun clickNodeOrGesture(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isClickable && cur.isEnabled) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
            }
            cur = cur.parent
            depth++
        }
        val r = Rect()
        node.getBoundsInScreen(r)
        if (!r.isEmpty) {
            return tapAt(r.exactCenterX(), r.exactCenterY())
        }
        return false
    }

    private fun tapAt(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 50)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return svc.dispatchGesture(gesture, null, null)
    }

    private fun dumpTreeToFile() {
        try {
            val root = findTargetRoot() ?: svc.rootInActiveWindow ?: return
            val sb = StringBuilder()
            dumpNode(root, 0, sb)
            val dir = svc.getExternalFilesDir(null) ?: return
            val f = File(dir, "last_dump.txt")
            f.writeText(sb.toString(), Charsets.UTF_8)
        } catch (_: Throwable) {
        }
    }

    private fun dumpNode(node: AccessibilityNodeInfo, depth: Int, sb: StringBuilder) {
        if (depth > 30 || sb.length > 100_000) return
        val r = Rect()
        node.getBoundsInScreen(r)
        repeat(depth) { sb.append("  ") }
        sb.append(node.className?.toString()?.substringAfterLast('.') ?: "?")
        node.viewIdResourceName?.let { sb.append(" id=").append(it) }
        node.text?.let { sb.append(" text=\"").append(it.toString().replace('\n', ' ')).append('"') }
        node.contentDescription?.let {
            sb.append(" desc=\"").append(it.toString().replace('\n', ' ')).append('"')
        }
        sb.append(" bounds=").append(r.toShortString())
        sb.append(" click=").append(node.isClickable)
        sb.append(" edit=").append(node.isEditable)
        sb.append(" en=").append(node.isEnabled)
        sb.append(" vis=").append(node.isVisibleToUser)
        sb.append('\n')
        for (i in 0 until node.childCount) {
            val c = node.getChild(i) ?: continue
            dumpNode(c, depth + 1, sb)
        }
    }

    companion object {
        private const val POLL_INTERVAL_MS = 300L
        private const val TIMEOUT_MS = 20_000L
    }
}
