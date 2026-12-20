package com.nox.snapask

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.view.Display
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

object ScreenCapturer {
    private val bg = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun capture(
        svc: AccessibilityService,
        allowRootFallback: Boolean = true,
        cb: (Bitmap?) -> Unit
    ) {
        try {
            svc.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                svc.mainExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                        var soft: Bitmap? = null
                        val hb = screenshot.hardwareBuffer
                        try {
                            val wrapped = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)
                            if (wrapped != null) {
                                soft = wrapped.copy(Bitmap.Config.ARGB_8888, false)
                                wrapped.recycle()
                            }
                        } catch (_: Throwable) {
                        } finally {
                            try {
                                hb.close()
                            } catch (_: Throwable) {
                            }
                        }
                        if (soft != null) {
                            cb(soft)
                        } else if (allowRootFallback) {
                            fallbackRootCapture(cb)
                        } else {
                            cb(null)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        if (allowRootFallback) fallbackRootCapture(cb) else cb(null)
                    }
                }
            )
        } catch (_: Throwable) {
            if (allowRootFallback) fallbackRootCapture(cb) else cb(null)
        }
    }

    private fun fallbackRootCapture(cb: (Bitmap?) -> Unit) {
        bg.execute {
            val bmp = tryRawScreencap() ?: tryPngScreencap()
            main.post { cb(bmp) }
        }
    }

    private fun tryRawScreencap(): Bitmap? {
        val bytes = RootShell.execBytes("screencap", 10) ?: return null
        if (bytes.size < 16) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val w = bb.getInt(0)
        val h = bb.getInt(4)
        // format at offset 8
        if (w <= 0 || h <= 0 || w > 16384 || h > 16384) return null
        val pixelBytesLong = w.toLong() * h.toLong() * 4L
        val headerLong = bytes.size.toLong() - pixelBytesLong
        if (headerLong != 12L && headerLong != 16L) return null
        return try {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val pixels = ByteBuffer.wrap(bytes, headerLong.toInt(), pixelBytesLong.toInt())
            bmp.copyPixelsFromBuffer(pixels)
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    private fun tryPngScreencap(): Bitmap? {
        val bytes = RootShell.execBytes("screencap -p", 12) ?: return null
        if (bytes.isEmpty()) return null
        return try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Throwable) {
            null
        }
    }
}
