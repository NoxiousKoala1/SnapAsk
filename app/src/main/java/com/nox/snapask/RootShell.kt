package com.nox.snapask

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.WindowManager
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import kotlin.math.abs

object RootShell {

    fun exec(cmd: String, timeoutSec: Long = 10): Pair<Int, String> {
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            val out = ByteArrayOutputStream()
            val t = Thread {
                try {
                    p.inputStream.copyTo(out)
                } catch (_: Throwable) {
                }
            }
            t.start()
            val finished = p.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                p.destroyForcibly()
                return -1 to "timeout"
            }
            t.join(1000)
            p.exitValue() to out.toString("UTF-8").trim()
        } catch (t: Throwable) {
            -1 to (t.message ?: "error")
        }
    }

    fun execBytes(cmd: String, timeoutSec: Long = 10): ByteArray? {
        return try {
            val p = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
            val out = ByteArrayOutputStream()
            val t = Thread {
                try {
                    p.inputStream.copyTo(out)
                } catch (_: Throwable) {
                }
            }
            t.start()
            val finished = p.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                p.destroyForcibly()
                return null
            }
            t.join(2000)
            if (p.exitValue() == 0) out.toByteArray() else null
        } catch (_: Throwable) {
            null
        }
    }

    fun isRoot(): Boolean {
        val (code, out) = exec("id", 5)
        return code == 0 && out.contains("uid=0")
    }

    private fun buildEnabledServices(ctx: Context): String {
        val target = ComponentName(ctx, SnapService::class.java).flattenToString()
        val current = Settings.Secure.getString(
            ctx.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        )
        val list = if (current.isNullOrBlank() || current == "null") {
            mutableListOf()
        } else {
            current.split(':').filter { it.isNotBlank() }.toMutableList()
        }
        val exists = list.any { it.equals(target, ignoreCase = true) ||
            ComponentName.unflattenFromString(it) == ComponentName(ctx, SnapService::class.java) }
        if (!exists) list.add(target)
        return list.joinToString(":")
    }

    fun enableA11y(ctx: Context): Boolean {
        val pkg = ctx.packageName
        val services = buildEnabledServices(ctx).replace("'", "'\\''")
        val cmd = buildString {
            append("settings put secure enabled_accessibility_services '")
            append(services)
            append("'; ")
            append("settings put secure accessibility_enabled 1; ")
            append("pm grant ")
            append(pkg)
            append(" android.permission.WRITE_SECURE_SETTINGS 2>/dev/null; ")
            append("appops set ")
            append(pkg)
            append(" 10021 allow 2>/dev/null || true")
        }
        val (code, _) = exec(cmd, 10)
        return code == 0
    }

    fun enableA11yNoRoot(ctx: Context): Boolean {
        if (ctx.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return try {
            val services = buildEnabledServices(ctx)
            Settings.Secure.putString(
                ctx.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                services
            )
            Settings.Secure.putInt(
                ctx.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                1
            )
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun isServiceEnabledInSettings(ctx: Context): Boolean {
        val target = ComponentName(ctx, SnapService::class.java)
        val current = Settings.Secure.getString(
            ctx.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return current.split(':').any {
            ComponentName.unflattenFromString(it) == target
        }
    }

    private val SAFE_COMPONENT_REGEX = Regex("^[a-zA-Z0-9_.\$]+/[a-zA-Z0-9_.\$]+$")
    private val TASK_BOUNDS_REGEX = Regex("""taskId=(\d+):.*bounds=\[(\d+),(\d+)\]\[(\d+),(\d+)\]""")

    data class TaskInfo(
        val taskId: Int,
        val isFreeform: Boolean,
        val l: Int,
        val t: Int,
        val r: Int,
        val b: Int
    )

    fun inspectTaskState(pkg: String): TaskInfo? {
        val (code, out) = exec("cmd activity stack list", 4)
        if (code != 0) return null
        return parseTaskInfo(out, pkg)
    }

    fun resizeTaskPreservingSize(ctx: Context, info: TaskInfo, alignLeft: Boolean): Boolean {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val screen = wm.currentWindowMetrics.bounds
        val screenW = screen.width().coerceAtLeast(1)
        val screenH = screen.height().coerceAtLeast(1)

        var curW = info.r - info.l
        var curH = info.b - info.t
        var targetT = info.t
        if (curW < 400 || curW >= (screenW * 0.85f).toInt() || curH < 400 || curH > screenH) {
            if (screenW > screenH) {
                curH = (screenH * 0.87f).toInt().coerceAtLeast(900)
                curW = (curH * 9f / 16f).toInt().coerceIn(600, (screenW * 0.42f).toInt())
            } else {
                curW = (screenW * 0.72f).toInt().coerceAtLeast(540)
                curH = (screenH * 0.65f).toInt().coerceAtLeast(800)
            }
            targetT = (screenH - curH) / 2
        }

        val marginX = (screenW * 0.02f).toInt().coerceIn(36, 80)
        val newL: Int
        val newR: Int
        if (alignLeft) {
            newL = marginX
            newR = (newL + curW).coerceAtMost(screenW)
        } else {
            newR = (screenW - marginX).coerceAtLeast(curW)
            newL = (newR - curW).coerceAtLeast(0)
        }
        val newT = targetT.coerceIn(48, (screenH - curH).coerceAtLeast(48))
        val newB = (newT + curH).coerceAtMost(screenH)

        if (abs(info.l - newL) <= 24 && abs(info.t - newT) <= 24) {
            return true
        }
        val (code, _) = exec("cmd activity task resize ${info.taskId} $newL $newT $newR $newB", 4)
        return code == 0
    }

    /**
     * Fallback: launches or converts the target package's main task into Freeform (small-window) mode
     * (WINDOWING_MODE_FREEFORM = 5) via root shell, then docks it to the left or right side.
     */
    fun launchPackageInFreeform(ctx: Context, pkg: String, alignLeft: Boolean = false): Boolean {
        val comp = ctx.packageManager.getLaunchIntentForPackage(pkg)?.component ?: return false
        val flat = comp.flattenToShortString()
        if (!SAFE_COMPONENT_REGEX.matches(flat)) return false

        val (code, out) = exec("am start -W --windowingMode 5 -n $flat; echo '---STACK---'; cmd activity stack list", 6)
        if (code != 0 || out.contains("Error:", ignoreCase = true) || out.contains("Exception", ignoreCase = true)) {
            return false
        }

        val stackText = out.substringAfter("---STACK---", "")
        var taskInfo = parseTaskInfo(stackText, pkg)
        if (taskInfo == null) {
            try {
                Thread.sleep(120)
            } catch (_: InterruptedException) {
            }
            taskInfo = inspectTaskState(pkg)
        }

        if (taskInfo != null) {
            resizeTaskPreservingSize(ctx, taskInfo, alignLeft)
        }
        return true
    }

    private fun parseTaskInfo(stackList: String, pkg: String): TaskInfo? {
        val prefix = "$pkg/"
        var currentRootIsFreeform = false
        for (line in stackList.lineSequence()) {
            if (line.startsWith("RootTask ")) {
                currentRootIsFreeform = false
                continue
            }
            if (line.contains("mWindowingMode=")) {
                currentRootIsFreeform = line.contains("mWindowingMode=freeform")
                continue
            }
            if (!line.contains(prefix)) continue
            val m = TASK_BOUNDS_REGEX.find(line) ?: continue
            val tid = m.groupValues[1].toIntOrNull() ?: continue
            val l = m.groupValues[2].toIntOrNull() ?: continue
            val t = m.groupValues[3].toIntOrNull() ?: continue
            val r = m.groupValues[4].toIntOrNull() ?: continue
            val b = m.groupValues[5].toIntOrNull() ?: continue
            return TaskInfo(tid, currentRootIsFreeform, l, t, r, b)
        }
        return null
    }
}
