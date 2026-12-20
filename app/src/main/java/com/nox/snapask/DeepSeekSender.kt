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
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs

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
        val useRoot = prefs.rootEnhanceEnabled
        val dockMode = prefs.smallWindowDockMode
        if (resolved == null) {
            val savedOk = saveToGallery(ctx, bitmap)
            val targetRect = if (smallWindow) computeFreeformBounds(ctx, alignLeft, dockMode) else null
            val freeformBundle = if (smallWindow) buildFreeformOptions(ctx, alignLeft, dockMode) else null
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
                        if (smallWindow && useRoot && targetRect != null) {
                            Thread { RootShell.launchPackageInFreeform(ctx, dsPkg, targetRect) }.start()
                        }
                    }
                } else if (smallWindow && useRoot && targetRect != null) {
                    Thread { RootShell.launchPackageInFreeform(ctx, dsPkg, targetRect) }.start()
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
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val screenBounds = wm.currentWindowMetrics.bounds
            val sw = screenBounds.width().coerceAtLeast(1)
            val sh = screenBounds.height().coerceAtLeast(1)

            // 1. If DeepSeek is already in split-screen (top/bottom or left/right), keep it in split-screen!
            val a11ySplit = SnapService.instance?.isPackageInSplitScreen(dsPkg) == true
            val existing = if (useRoot) RootShell.inspectTaskState(dsPkg) else null
            val rootSplit = existing != null && (
                existing.isSplitScreen || (
                    !existing.isFreeform &&
                        existing.isVisible &&
                        ((existing.r - existing.l) < (sw * 0.92f) || (existing.b - existing.t) < (sh * 0.92f))
                    )
                )

            if (a11ySplit || rootSplit) {
                // Deliver ACTION_SEND directly into the existing split-screen pane without changing window mode
                sendOptions = null
            } else {
                val useCustomBounds = shouldUseCustomBounds(ctx, dockMode)
                val targetRect = computeFreeformBounds(ctx, alignLeft, dockMode)
                val freeformBundle = buildFreeformOptions(ctx, alignLeft, dockMode)
                sendOptions = freeformBundle

                if (useRoot) {
                    if (existing != null && existing.isFreeform) {
                        // Already in freeform: only reposition/resize when custom left/right bounds are used
                        if (useCustomBounds) {
                            val curW = existing.r - existing.l
                            if (abs(existing.l - targetRect.left) > 36 ||
                                abs(curW - targetRect.width()) > 160
                            ) {
                                RootShell.resizeTaskToRect(existing.taskId, targetRect)
                            }
                        }
                        sendOptions = null
                    } else {
                        // Cold start or existing fullscreen task: launch MainActivity directly into freeform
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
                                    freeformReady = true
                                    break
                                }
                            }
                            if (!freeformReady) {
                                RootShell.launchPackageInFreeform(
                                    ctx,
                                    dsPkg,
                                    if (useCustomBounds) targetRect else null
                                )
                                try {
                                    Thread.sleep(100)
                                } catch (_: InterruptedException) {
                                }
                                sendOptions = null
                            }
                        } else {
                            val rootOk = RootShell.launchPackageInFreeform(
                                ctx,
                                dsPkg,
                                if (useCustomBounds) targetRect else null
                            )
                            if (rootOk) {
                                try {
                                    Thread.sleep(100)
                                } catch (_: InterruptedException) {
                                }
                                sendOptions = null
                            }
                        }
                    }
                } else {
                    // Pure No-Root Standard Mode: never invoke su.
                    val mainLaunch = ctx.packageManager.getLaunchIntentForPackage(dsPkg)?.apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    if (mainLaunch != null && freeformBundle != null) {
                        try {
                            ctx.startActivity(mainLaunch, freeformBundle)
                            try {
                                Thread.sleep(150)
                            } catch (_: InterruptedException) {
                            }
                            val svc = SnapService.instance
                            if (svc != null) {
                                for (i in 0 until 8) {
                                    if (svc.isPackageWindowVisible(dsPkg)) break
                                    try {
                                        Thread.sleep(60)
                                    } catch (_: InterruptedException) {
                                        break
                                    }
                                }
                            }
                        } catch (_: Throwable) {
                        }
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

    private fun isXiaomiOs(): Boolean {
        return try {
            val cls = Class.forName("android.os.SystemProperties")
            val get = cls.getMethod("get", String::class.java, String::class.java)
            val hyper = get.invoke(null, "ro.mi.os.version.name", "") as? String
            val miui = get.invoke(null, "ro.miui.ui.version.name", "") as? String
            hyper?.isNotEmpty() == true || miui?.isNotEmpty() == true
        } catch (_: Throwable) {
            android.os.Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true) ||
                android.os.Build.BRAND.equals("Redmi", ignoreCase = true) ||
                android.os.Build.BRAND.equals("POCO", ignoreCase = true)
        }
    }

    /**
     * HyperOS on portrait phones scales freeform tasks by ~0.70x around (left, top),
     * while keeping the app's logical layout width/height equal to the unscaled task bounds.
     * - If launchBounds is null, HyperOS defaults to a tiny 584x1200 (sw180dp) box!
     * - If launchBounds is too small (e.g. 80% of sw), the app is squeezed and shifted top-left.
     * So on HyperOS portrait phones we pass full phone width (fw = sw, ~sw369dp) x generous height
     * (fh = 0.80 * sh), and position (left, top) using the visual scaled size (fw * 0.70, fh * 0.70).
     */
    fun computeFreeformBounds(
        ctx: Context,
        alignLeft: Boolean = false,
        dockMode: Int = Prefs.DOCK_AUTO
    ): Rect {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = wm.currentWindowMetrics
        val b = metrics.bounds
        val sw = b.width().coerceAtLeast(1)
        val sh = b.height().coerceAtLeast(1)
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
            WindowInsets.Type.statusBars() or
                WindowInsets.Type.navigationBars() or
                WindowInsets.Type.displayCutout()
        )
        val density = ctx.resources.displayMetrics.density.coerceAtLeast(1f)
        val safeTop = insets.top.coerceAtLeast((24f * density).toInt())
        val safeBottom = insets.bottom.coerceAtLeast((16f * density).toInt())
        val usableH = (sh - safeTop - safeBottom).coerceAtLeast((sh * 0.70f).toInt())

        val smallestWidthDp = minOf(sw, sh) / density
        val isTablet = smallestWidthDp >= 600f
        val isLandscape = sw > sh

        val effectiveDock = if (dockMode == Prefs.DOCK_AUTO) {
            when {
                !isTablet && !isLandscape -> Prefs.DOCK_CENTER
                alignLeft -> Prefs.DOCK_LEFT
                else -> Prefs.DOCK_RIGHT
            }
        } else {
            dockMode
        }

        val marginX = (sw * 0.025f).toInt().coerceIn((12f * density).toInt(), (36f * density).toInt())

        // HyperOS / MIUI portrait phone: compensate for ~0.70x visual scale anchored at (left, top)
        if (!isTablet && !isLandscape && isXiaomiOs()) {
            val scale = 0.70f
            val fw = sw
            val fh = (sh * 0.80f).toInt().coerceIn((sw * 1.45f).toInt(), usableH)
            val visW = (fw * scale).toInt()
            val visH = (fh * scale).toInt()
            val left = when (effectiveDock) {
                Prefs.DOCK_LEFT -> marginX
                Prefs.DOCK_RIGHT -> (sw - visW - marginX).coerceAtLeast(0)
                else -> ((sw - visW) / 2).coerceAtLeast(0)
            }
            val top = safeTop + ((usableH - visH) * 0.42f).toInt().coerceAtLeast(0)
            return Rect(left, top, left + fw, top + fh)
        }

        val fw: Int
        val fh: Int
        when {
            isTablet && isLandscape -> {
                fh = (usableH * 0.88f).toInt().coerceIn((sh * 0.75f).toInt(), (sh * 0.90f).toInt())
                fw = (fh * 9f / 16f).toInt().coerceIn((sw * 0.28f).toInt(), (sw * 0.42f).toInt())
            }
            isTablet && !isLandscape -> {
                fw = (sw * 0.50f).toInt().coerceIn((sw * 0.44f).toInt(), (sw * 0.56f).toInt())
                fh = (fw * 16f / 9f).toInt().coerceAtMost((usableH * 0.64f).toInt())
            }
            !isTablet && !isLandscape -> {
                fw = (sw * 0.84f).toInt()
                fh = (fw * 16f / 9f).toInt().coerceAtMost((usableH * 0.70f).toInt())
            }
            else -> {
                fh = (usableH * 0.86f).toInt()
                fw = (fh * 9f / 16f).toInt().coerceIn((sw * 0.30f).toInt(), (sw * 0.46f).toInt())
            }
        }

        val left = when (effectiveDock) {
            Prefs.DOCK_CENTER -> ((sw - fw) / 2).coerceAtLeast(0)
            Prefs.DOCK_LEFT -> marginX
            else -> (sw - fw - marginX).coerceAtLeast(0)
        }
        val top = if (isLandscape) {
            safeTop + ((usableH - fh) / 2).coerceAtLeast(0)
        } else {
            safeTop + ((usableH - fh) * 0.38f).toInt().coerceAtLeast(0)
        }
        val right = (left + fw).coerceAtMost(sw)
        val bottom = (top + fh).coerceAtMost((sh - safeBottom).coerceAtLeast(top + 100))
        return Rect(left, top, right, bottom)
    }

    /**
     * Always pass explicit bounds when using HyperOS (otherwise HyperOS phones fall back to a
     * broken 584x1200 / sw180dp default box). Only omit bounds on non-Xiaomi portrait phones
     * when centered.
     */
    fun shouldUseCustomBounds(ctx: Context, dockMode: Int = Prefs.DOCK_AUTO): Boolean {
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val b = wm.currentWindowMetrics.bounds
        val density = ctx.resources.displayMetrics.density.coerceAtLeast(1f)
        val smallestWidthDp = minOf(b.width(), b.height()) / density
        val isTablet = smallestWidthDp >= 600f
        val isLandscape = b.width() > b.height()
        if (!isTablet && !isLandscape && isXiaomiOs()) {
            return true
        }
        if (dockMode == Prefs.DOCK_CENTER) return false
        return isTablet || isLandscape
    }

    fun buildFreeformOptions(
        ctx: Context,
        alignLeft: Boolean = false,
        dockMode: Int = Prefs.DOCK_AUTO
    ): Bundle? {
        return try {
            val base = if (shouldUseCustomBounds(ctx, dockMode)) {
                val rect = computeFreeformBounds(ctx, alignLeft, dockMode)
                ActivityOptions.makeBasic().setLaunchBounds(rect).toBundle()
            } else {
                ActivityOptions.makeBasic().toBundle()
            }
            base.apply {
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
