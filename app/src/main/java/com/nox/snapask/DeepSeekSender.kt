package com.nox.snapask

import android.app.ActivityOptions
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.WindowManager
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream

object DeepSeekSender {
    private val main = Handler(Looper.getMainLooper())

    fun send(
        ctx: Context,
        bitmap: Bitmap,
        prefs: Prefs,
        autoSender: AutoSender?,
        alignLeft: Boolean = false
    ) {
        val dsPkg = prefs.dsPackage
        val prompt = prefs.prompt.trim()
        val delayMs = prefs.preSendDelayMs
        val smallWindow = prefs.openInSmallWindow

        val shotFile = saveShotToCache(ctx, bitmap)
        if (shotFile == null) {
            main.post {
                Toast.makeText(ctx, "保存截图失败", Toast.LENGTH_SHORT).show()
            }
            return
        }

        val uri = Uri.parse("content://${ctx.packageName}.shots/${shotFile.name}")
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            setPackage(dsPkg)
            putExtra(Intent.EXTRA_STREAM, uri)
            if (prompt.isNotEmpty()) {
                putExtra(Intent.EXTRA_TEXT, prompt)
            }
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        val resolved = intent.resolveActivity(ctx.packageManager)
        if (resolved == null) {
            val savedOk = saveToGallery(ctx, bitmap)
            val freeformBundle = if (smallWindow) buildFreeformOptions(ctx, alignLeft) else null
            main.post {
                val msg = if (savedOk) {
                    "DeepSeek 不支持直接分享，图片已保存到相册"
                } else {
                    "DeepSeek 不支持直接分享，且保存到相册失败"
                }
                Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
                val launch = ctx.packageManager.getLaunchIntentForPackage(dsPkg)
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        if (freeformBundle != null) {
                            ctx.startActivity(launch, freeformBundle)
                        } else {
                            ctx.startActivity(launch)
                        }
                    } catch (_: Throwable) {
                        if (smallWindow) {
                            Thread { RootShell.launchPackageInFreeform(ctx, dsPkg, alignLeft) }.start()
                        }
                    }
                } else if (smallWindow) {
                    Thread { RootShell.launchPackageInFreeform(ctx, dsPkg, alignLeft) }.start()
                }
            }
            return
        }

        try {
            ctx.grantUriPermission(dsPkg, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Throwable) {
        }

        var sendOptions: Bundle? = null
        if (smallWindow) {
            val targetRect = computeFreeformBounds(ctx, alignLeft)
            val freeformBundle = buildFreeformOptions(ctx, alignLeft)
            sendOptions = freeformBundle

            val existing = RootShell.inspectTaskState(dsPkg)
            if (existing != null && existing.isFreeform) {
                // Already in freeform: reposition before ACTION_SEND so it doesn't stay on the wrong side
                if (kotlin.math.abs(existing.l - targetRect.left) > 24) {
                    RootShell.resizeTaskPreservingSize(ctx, existing, alignLeft)
                }
                sendOptions = null
            } else {
                // Cold start or existing fullscreen task: launch MainActivity directly into freeform at left/right bounds
                val mainLaunch = ctx.packageManager.getLaunchIntentForPackage(dsPkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                var startedDirect = false
                if (mainLaunch != null && freeformBundle != null) {
                    try {
                        ctx.startActivity(mainLaunch, freeformBundle)
                        startedDirect = true
                    } catch (_: Throwable) {
                    }
                }
                if (startedDirect) {
                    // Wait briefly for MainActivity's freeform task to register before firing ShareProxyActivity
                    var freeformReady = false
                    var sawRoot = existing != null
                    for (i in 0 until 10) {
                        try {
                            Thread.sleep(60)
                        } catch (_: InterruptedException) {
                            break
                        }
                        val state = RootShell.inspectTaskState(dsPkg)
                        if (state != null) {
                            sawRoot = true
                            if (state.isFreeform) {
                                freeformReady = true
                                break
                            }
                        } else if (!sawRoot && i >= 3) {
                            // No root available; ~240ms is enough head start for MainActivity
                            freeformReady = true
                            break
                        }
                    }
                    if (!freeformReady) {
                        RootShell.launchPackageInFreeform(ctx, dsPkg, alignLeft)
                        try {
                            Thread.sleep(100)
                        } catch (_: InterruptedException) {
                        }
                        sendOptions = null
                    }
                } else {
                    val rootOk = RootShell.launchPackageInFreeform(ctx, dsPkg, alignLeft)
                    if (rootOk) {
                        try {
                            Thread.sleep(100)
                        } catch (_: InterruptedException) {
                        }
                        sendOptions = null
                    }
                }
            }
        }

        main.post {
            try {
                if (sendOptions != null) {
                    ctx.startActivity(intent, sendOptions)
                } else {
                    ctx.startActivity(intent)
                }
                if (prefs.autoClickSend) {
                    autoSender?.start(dsPkg, prompt, delayMs)
                }
            } catch (t: Throwable) {
                Toast.makeText(
                    ctx,
                    "无法拉起 DeepSeek，请在 HyperOS 权限中允许「后台弹出界面」",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    fun computeFreeformBounds(ctx: Context, alignLeft: Boolean = false): Rect {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val b = wm.currentWindowMetrics.bounds
        val sw = b.width().coerceAtLeast(1)
        val sh = b.height().coerceAtLeast(1)
        val marginX = (sw * 0.02f).toInt().coerceIn(36, 80)
        return if (sw > sh) {
            // Landscape tablet: match HyperOS native portrait freeform proportion (e.g., 996x1770 on 3048x2032)
            val fh = (sh * 0.87f).toInt().coerceAtLeast(900)
            val fw = (fh * 9f / 16f).toInt().coerceIn(600, (sw * 0.42f).toInt())
            val left = if (alignLeft) marginX else (sw - fw - marginX).coerceAtLeast(0)
            val top = ((sh - fh) / 2).coerceAtLeast(48)
            Rect(left, top, left + fw, top + fh)
        } else {
            val fw = (sw * 0.72f).toInt().coerceAtLeast(540)
            val fh = (sh * 0.65f).toInt().coerceAtLeast(800)
            val left = if (alignLeft) marginX else (sw - fw - marginX).coerceAtLeast(0)
            val top = ((sh - fh) / 2).coerceAtLeast(64)
            Rect(left, top, left + fw, top + fh)
        }
    }

    fun buildFreeformOptions(ctx: Context, alignLeft: Boolean = false): Bundle? {
        return try {
            val rect = computeFreeformBounds(ctx, alignLeft)
            ActivityOptions.makeBasic().setLaunchBounds(rect).toBundle().apply {
                putInt("android.activity.windowingMode", 5)
                putInt("key_miui_config_flag", 2)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun saveShotToCache(ctx: Context, bitmap: Bitmap): File? {
        return try {
            val dir = File(ctx.cacheDir, "shots")
            if (!dir.exists()) dir.mkdirs()
            val file = File(dir, "q_${System.currentTimeMillis()}.png")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.flush()
            }
            // Keep only latest 3 files
            val existing = dir.listFiles { f -> f.isFile && f.name.endsWith(".png") }
                ?.sortedByDescending { it.lastModified() }
                ?: emptyList()
            for (i in 3 until existing.size) {
                existing[i].delete()
            }
            file
        } catch (_: Throwable) {
            null
        }
    }

    private fun saveToGallery(ctx: Context, bitmap: Bitmap): Boolean {
        return try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "snapask_${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/框题搜"
                )
            }
            val uri = ctx.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                values
            ) ?: return false
            ctx.contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: return false
            true
        } catch (_: Throwable) {
            false
        }
    }
}
