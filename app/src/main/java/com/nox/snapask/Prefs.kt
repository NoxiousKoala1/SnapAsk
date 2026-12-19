package com.nox.snapask

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("snap_prefs", Context.MODE_PRIVATE)

    var bubbleEnabled: Boolean
        get() = sp.getBoolean("bubble_enabled", true)
        set(value) = sp.edit().putBoolean("bubble_enabled", value).apply()

    var bubbleX: Int
        get() = sp.getInt("bubble_x", Int.MIN_VALUE)
        set(value) = sp.edit().putInt("bubble_x", value).apply()

    var bubbleY: Int
        get() = sp.getInt("bubble_y", Int.MIN_VALUE)
        set(value) = sp.edit().putInt("bubble_y", value).apply()

    var releaseToSend: Boolean
        get() = sp.getBoolean("release_to_send", true)
        set(value) = sp.edit().putBoolean("release_to_send", value).apply()

    var autoClickSend: Boolean
        get() = sp.getBoolean("auto_click_send", true)
        set(value) = sp.edit().putBoolean("auto_click_send", value).apply()

    var openInSmallWindow: Boolean
        get() = sp.getBoolean("open_in_small_window", false)
        set(value) = sp.edit().putBoolean("open_in_small_window", value).apply()

    var hideFromRecents: Boolean
        get() = sp.getBoolean("hide_from_recents", false)
        set(value) = sp.edit().putBoolean("hide_from_recents", value).apply()

    var prompt: String
        get() = sp.getString("prompt", DEFAULT_PROMPT) ?: DEFAULT_PROMPT
        set(value) = sp.edit().putString("prompt", value).apply()

    var dsPackage: String
        get() = sp.getString("ds_package", DEFAULT_DS_PACKAGE)?.trim().takeUnless { it.isNullOrEmpty() }
            ?: DEFAULT_DS_PACKAGE
        set(value) = sp.edit().putString(
            "ds_package",
            value.trim().ifEmpty { DEFAULT_DS_PACKAGE }
        ).apply()

    var preSendDelayMs: Int
        get() = sp.getInt("pre_send_delay_ms", 1200).coerceIn(0, 15000)
        set(value) = sp.edit().putInt("pre_send_delay_ms", value.coerceIn(0, 15000)).apply()

    fun saveCalib(landscape: Boolean, xRatio: Float, yRatio: Float) {
        val e = sp.edit()
        if (landscape) {
            e.putFloat("calib_lx", xRatio.coerceIn(0f, 1f))
            e.putFloat("calib_ly", yRatio.coerceIn(0f, 1f))
        } else {
            e.putFloat("calib_px", xRatio.coerceIn(0f, 1f))
            e.putFloat("calib_py", yRatio.coerceIn(0f, 1f))
        }
        e.apply()
    }

    fun getCalib(landscape: Boolean): Pair<Float, Float>? {
        val x = sp.getFloat(if (landscape) "calib_lx" else "calib_px", -1f)
        val y = sp.getFloat(if (landscape) "calib_ly" else "calib_py", -1f)
        return if (x in 0f..1f && y in 0f..1f) x to y else null
    }

    companion object {
        const val DEFAULT_DS_PACKAGE = "com.deepseek.chat"
        const val DEFAULT_PROMPT = "请解答这道题，给出详细的解题思路、步骤和最终答案。"
    }
}
