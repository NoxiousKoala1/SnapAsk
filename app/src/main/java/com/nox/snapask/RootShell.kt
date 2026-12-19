package com.nox.snapask

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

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

    /**
     * Launches or converts the target package's main task into Freeform (small-window) mode
     * (WINDOWING_MODE_FREEFORM = 5) via root shell `am start -W --windowingMode 5`.
     */
    fun launchPackageInFreeform(ctx: Context, pkg: String): Boolean {
        val comp = ctx.packageManager.getLaunchIntentForPackage(pkg)?.component ?: return false
        val flat = comp.flattenToShortString()
        if (!SAFE_COMPONENT_REGEX.matches(flat)) return false
        val (code, out) = exec("am start -W --windowingMode 5 -n $flat", 5)
        if (code != 0 || out.contains("Error:", ignoreCase = true) || out.contains("Exception", ignoreCase = true)) {
            return false
        }
        return true
    }
}
