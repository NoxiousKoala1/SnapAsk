package com.nox.snapask

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors

class MainActivity : Activity() {

    private lateinit var prefs: Prefs
    private val bg = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private lateinit var dotA11y: View
    private lateinit var txtA11y: TextView
    private lateinit var btnEnableA11y: Button
    private lateinit var dotRoot: View
    private lateinit var txtRoot: TextView
    private lateinit var dotDs: View
    private lateinit var txtDs: TextView
    private lateinit var dotShare: View
    private lateinit var txtShare: TextView
    private lateinit var btnMiuiPerm: Button

    private lateinit var swBubble: Switch
    private lateinit var swReleaseSend: Switch
    private lateinit var swAutoSend: Switch
    private lateinit var swSmallWindow: Switch
    private lateinit var rowDockMode: View
    private lateinit var txtDockMode: TextView
    private lateinit var btnDockMode: Button
    private lateinit var swHideRecents: Switch
    private lateinit var swRootEnhance: Switch
    private lateinit var txtRootEnhanceDesc: TextView
    private lateinit var edtPrompt: EditText
    private lateinit var edtDelay: EditText
    private lateinit var edtPkg: EditText
    private lateinit var txtCalib: TextView
    private lateinit var btnCalibrate: Button
    private lateinit var btnTest: Button

    private var rootFailed = false
    private var rootChecked = false
    private var hasRoot = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = Prefs(this)
        applyExcludeFromRecents(prefs.hideFromRecents)
        bindViews()
        loadPrefsIntoViews()
        bindListeners()
        checkRootAsync()
    }

    override fun onResume() {
        super.onResume()
        applyExcludeFromRecents(prefs.hideFromRecents)
        // If we have WRITE_SECURE_SETTINGS and service was disabled, restore silently
        if (SnapService.instance == null && !RootShell.isServiceEnabledInSettings(this)) {
            if (RootShell.enableA11yNoRoot(this)) {
                main.postDelayed({ refreshStatus() }, 400)
            }
        }
        refreshStatus()
        updateCalibSummary()
    }

    override fun onPause() {
        super.onPause()
        applyExcludeFromRecents(prefs.hideFromRecents)
        saveTextFields()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun bindViews() {
        dotA11y = findViewById(R.id.dotA11y)
        txtA11y = findViewById(R.id.txtA11y)
        btnEnableA11y = findViewById(R.id.btnEnableA11y)
        dotRoot = findViewById(R.id.dotRoot)
        txtRoot = findViewById(R.id.txtRoot)
        dotDs = findViewById(R.id.dotDs)
        txtDs = findViewById(R.id.txtDs)
        dotShare = findViewById(R.id.dotShare)
        txtShare = findViewById(R.id.txtShare)
        btnMiuiPerm = findViewById(R.id.btnMiuiPerm)

        swBubble = findViewById(R.id.swBubble)
        swReleaseSend = findViewById(R.id.swReleaseSend)
        swAutoSend = findViewById(R.id.swAutoSend)
        swSmallWindow = findViewById(R.id.swSmallWindow)
        rowDockMode = findViewById(R.id.rowDockMode)
        txtDockMode = findViewById(R.id.txtDockMode)
        btnDockMode = findViewById(R.id.btnDockMode)
        swHideRecents = findViewById(R.id.swHideRecents)
        swRootEnhance = findViewById(R.id.swRootEnhance)
        txtRootEnhanceDesc = findViewById(R.id.txtRootEnhanceDesc)
        edtPrompt = findViewById(R.id.edtPrompt)
        edtDelay = findViewById(R.id.edtDelay)
        edtPkg = findViewById(R.id.edtPkg)
        txtCalib = findViewById(R.id.txtCalib)
        btnCalibrate = findViewById(R.id.btnCalibrate)
        btnTest = findViewById(R.id.btnTest)
    }

    private fun loadPrefsIntoViews() {
        swBubble.isChecked = prefs.bubbleEnabled
        swReleaseSend.isChecked = prefs.releaseToSend
        swAutoSend.isChecked = prefs.autoClickSend
        swSmallWindow.isChecked = prefs.openInSmallWindow
        swHideRecents.isChecked = prefs.hideFromRecents
        swRootEnhance.isChecked = prefs.rootEnhanceEnabled
        updateDockModeUI()
        edtPrompt.setText(prefs.prompt)
        edtDelay.setText(prefs.preSendDelayMs.toString())
        edtPkg.setText(prefs.dsPackage)
    }

    private fun bindListeners() {
        btnEnableA11y.setOnClickListener {
            if (!hasRoot || !prefs.rootEnhanceEnabled || rootFailed) {
                openAccessibilitySettings()
                return@setOnClickListener
            }
            btnEnableA11y.isEnabled = false
            btnEnableA11y.text = "开启中…"
            bg.execute {
                val ok = RootShell.enableA11y(this)
                main.post {
                    btnEnableA11y.isEnabled = true
                    if (ok) {
                        hasRoot = true
                        rootChecked = true
                        Toast.makeText(this, "已开启无障碍服务", Toast.LENGTH_SHORT).show()
                        main.postDelayed({ refreshStatus() }, 500)
                    } else {
                        rootFailed = true
                        hasRoot = false
                        rootChecked = true
                        Toast.makeText(
                            this,
                            "Root 开启失败，请先授权或在系统设置中手动开启",
                            Toast.LENGTH_LONG
                        ).show()
                        refreshStatus()
                    }
                }
            }
        }

        btnMiuiPerm.setOnClickListener { openMiuiPermissionPage() }

        swRootEnhance.setOnCheckedChangeListener { _, checked ->
            if (checked && rootChecked && !hasRoot) {
                swRootEnhance.isChecked = false
                Toast.makeText(
                    this,
                    "未检测到 Root 权限，当前以无 Root 标准模式运行（所有核心功能均可正常使用）",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnCheckedChangeListener
            }
            prefs.rootEnhanceEnabled = checked
            refreshStatus()
        }

        swBubble.setOnCheckedChangeListener { _, checked ->
            prefs.bubbleEnabled = checked
            val svc = SnapService.instance
            if (svc != null) {
                svc.applyBubbleVisibility()
            } else if (checked) {
                Toast.makeText(this, "请先开启无障碍服务", Toast.LENGTH_SHORT).show()
            }
        }

        swReleaseSend.setOnCheckedChangeListener { _, checked ->
            prefs.releaseToSend = checked
        }

        swAutoSend.setOnCheckedChangeListener { _, checked ->
            prefs.autoClickSend = checked
        }

        swSmallWindow.setOnCheckedChangeListener { _, checked ->
            prefs.openInSmallWindow = checked
            updateDockModeUI()
            if (checked && rootChecked && (!hasRoot || !prefs.rootEnhanceEnabled)) {
                Toast.makeText(
                    this,
                    "已开启小窗模式（免 Root 支持直接拉起，部分机型若不支持将自动全屏）",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        val dockClick = View.OnClickListener {
            if (!prefs.openInSmallWindow) return@OnClickListener
            showDockModeDialog()
        }
        rowDockMode.setOnClickListener(dockClick)
        btnDockMode.setOnClickListener(dockClick)

        swHideRecents.setOnCheckedChangeListener { _, checked ->
            prefs.hideFromRecents = checked
            applyExcludeFromRecents(checked)
            val tip = if (checked) "已在最近任务中隐藏「框题搜」" else "已恢复在最近任务中显示"
            Toast.makeText(this, tip, Toast.LENGTH_SHORT).show()
        }

        val focusSaver = View.OnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) saveTextFields()
        }
        edtPrompt.onFocusChangeListener = focusSaver
        edtDelay.onFocusChangeListener = focusSaver
        edtPkg.onFocusChangeListener = focusSaver

        btnCalibrate.setOnClickListener {
            saveTextFields()
            val svc = SnapService.instance
            if (svc == null) {
                Toast.makeText(this, "请先开启无障碍服务", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val pkg = prefs.dsPackage
            val launch = packageManager.getLaunchIntentForPackage(pkg)
            if (launch == null) {
                Toast.makeText(this, "未找到 DeepSeek（$pkg）", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (prefs.openInSmallWindow) {
                val alignLeft = SnapService.instance?.isBubbleOnLeft() ?: false
                val dockMode = prefs.smallWindowDockMode
                val useCustom = DeepSeekSender.shouldUseCustomBounds(this, dockMode)
                val targetRect = if (useCustom) DeepSeekSender.computeFreeformBounds(this, alignLeft, dockMode) else null
                val opts = DeepSeekSender.buildFreeformOptions(this, alignLeft, dockMode)
                moveTaskToBack(true)
                var directOk = false
                try {
                    if (opts != null) {
                        startActivity(launch, opts)
                        directOk = true
                    }
                } catch (_: Throwable) {
                }
                if (directOk) {
                    main.postDelayed({ SnapService.instance?.showCalibration() }, 1200)
                } else if (prefs.rootEnhanceEnabled && hasRoot) {
                    bg.execute {
                        val rootOk = RootShell.launchPackageInFreeform(this, pkg, targetRect)
                        main.post {
                            if (rootOk) {
                                main.postDelayed({ SnapService.instance?.showCalibration() }, 1200)
                            } else {
                                Toast.makeText(this, "无法打开 DeepSeek", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                } else {
                    try {
                        startActivity(launch)
                        main.postDelayed({ SnapService.instance?.showCalibration() }, 1500)
                    } catch (_: Throwable) {
                        Toast.makeText(this, "无法打开 DeepSeek", Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                try {
                    startActivity(launch)
                    main.postDelayed({ SnapService.instance?.showCalibration() }, 1500)
                } catch (_: Throwable) {
                    Toast.makeText(this, "无法打开 DeepSeek", Toast.LENGTH_SHORT).show()
                }
            }
        }

        btnTest.setOnClickListener {
            saveTextFields()
            val svc = SnapService.instance
            if (svc == null) {
                Toast.makeText(this, "请先开启无障碍服务", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            moveTaskToBack(true)
            main.postDelayed({ SnapService.instance?.startCapture() }, 350)
        }
    }

    private fun applyExcludeFromRecents(exclude: Boolean) {
        try {
            val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
            am.appTasks?.forEach { task ->
                task.setExcludeFromRecents(exclude)
            }
        } catch (_: Throwable) {
        }
    }

    private fun saveTextFields() {
        prefs.prompt = edtPrompt.text.toString()
        val delay = edtDelay.text.toString().trim().toIntOrNull()
        if (delay != null) {
            prefs.preSendDelayMs = delay
        }
        val oldPkg = prefs.dsPackage
        val newPkg = edtPkg.text.toString().trim().ifEmpty { Prefs.DEFAULT_DS_PACKAGE }
        prefs.dsPackage = newPkg
        if (newPkg != oldPkg) {
            SnapService.instance?.updateTargetPackage(newPkg)
            refreshStatus()
        }
    }

    private fun checkRootAsync() {
        bg.execute {
            val ok = RootShell.isRoot()
            main.post {
                rootChecked = true
                hasRoot = ok
                if (!ok && swRootEnhance.isChecked) {
                    swRootEnhance.isChecked = false
                } else if (ok) {
                    swRootEnhance.isChecked = prefs.rootEnhanceEnabled
                }
                refreshStatus()
            }
        }
    }

    private fun refreshStatus() {
        val svcRunning = SnapService.instance != null
        val svcEnabled = RootShell.isServiceEnabledInSettings(this)
        val useRoot = hasRoot && prefs.rootEnhanceEnabled && !rootFailed
        if (svcRunning) {
            setDot(dotA11y, R.color.status_ok)
            txtA11y.text = "运行中（无前台通知，零后台轮询）"
            btnEnableA11y.visibility = View.GONE
        } else if (svcEnabled) {
            setDot(dotA11y, R.color.status_warn)
            txtA11y.text = "已勾选，等待系统绑定…"
            btnEnableA11y.visibility = View.VISIBLE
            btnEnableA11y.text = if (useRoot) "重新开启" else "去系统设置"
        } else {
            setDot(dotA11y, R.color.status_bad)
            txtA11y.text = "未开启"
            btnEnableA11y.visibility = View.VISIBLE
            btnEnableA11y.text = if (useRoot) "Root 一键开启" else "去系统设置"
        }

        if (!rootChecked) {
            setDot(dotRoot, R.color.status_warn)
            txtRoot.text = "检测中…"
            txtRootEnhanceDesc.text = "正在检测设备 Root 状态…"
        } else if (hasRoot && prefs.rootEnhanceEnabled) {
            setDot(dotRoot, R.color.status_ok)
            txtRoot.text = "Root 增强模式（已授权）"
            txtRootEnhanceDesc.text = "已启用：一键开启无障碍、已有小窗跨侧平移、命令兜底"
        } else if (hasRoot) {
            setDot(dotRoot, R.color.brand)
            txtRoot.text = "无 Root 标准模式（已手动关闭 Root 增强）"
            txtRootEnhanceDesc.text = "当前不调用 su，所有核心功能均正常可用"
        } else {
            setDot(dotRoot, R.color.brand)
            txtRoot.text = "无 Root 标准模式（核心功能完整可用）"
            txtRootEnhanceDesc.text = "未检测到 Root，已自动使用纯免 Root 标准模式"
        }

        val pkg = prefs.dsPackage
        val installed = isPackageInstalled(pkg)
        if (installed) {
            setDot(dotDs, R.color.status_ok)
            txtDs.text = "已安装（$pkg）"
        } else {
            setDot(dotDs, R.color.status_bad)
            txtDs.text = "未检测到 $pkg"
        }

        val shareOk = canReceiveImageShare(pkg)
        if (shareOk) {
            setDot(dotShare, R.color.status_ok)
            txtShare.text = "支持接收图片分享（ACTION_SEND image/png）"
        } else {
            setDot(dotShare, if (installed) R.color.status_warn else R.color.status_bad)
            txtShare.text = if (installed) "未声明接收图片分享，将自动保存到相册" else "未检测到客户端"
        }
    }

    private fun updateDockModeUI() {
        val enabled = prefs.openInSmallWindow
        rowDockMode.alpha = if (enabled) 1f else 0.45f
        btnDockMode.isEnabled = enabled
        txtDockMode.text = dockModeLabel(prefs.smallWindowDockMode)
    }

    private fun dockModeLabel(mode: Int): String = when (mode) {
        Prefs.DOCK_CENTER -> "始终居中"
        Prefs.DOCK_LEFT -> "始终靠左"
        Prefs.DOCK_RIGHT -> "始终靠右"
        else -> "智能跟随（平板左右 / 手机居中）"
    }

    private fun showDockModeDialog() {
        val items = arrayOf(
            "智能跟随（平板左右 / 手机居中）",
            "始终居中",
            "始终靠左",
            "始终靠右"
        )
        AlertDialog.Builder(this)
            .setTitle("选择小窗显示位置")
            .setSingleChoiceItems(items, prefs.smallWindowDockMode) { dialog, which ->
                prefs.smallWindowDockMode = which
                updateDockModeUI()
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun updateCalibSummary() {
        val land = prefs.getCalib(true)
        val port = prefs.getCalib(false)
        val lStr = land?.let { "横屏(${(it.first * 100).toInt()}%,${(it.second * 100).toInt()}%)" } ?: "横屏未校准"
        val pStr = port?.let { "竖屏(${(it.first * 100).toInt()}%,${(it.second * 100).toInt()}%)" } ?: "竖屏未校准"
        txtCalib.text = "校准坐标：$lStr · $pStr（自动识别失败时作为备用点击位置）"
    }

    private fun setDot(view: View, colorRes: Int) {
        view.backgroundTintList = ColorStateList.valueOf(getColor(colorRes))
    }

    private fun isPackageInstalled(pkg: String): Boolean {
        return try {
            packageManager.getPackageInfo(pkg, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun canReceiveImageShare(pkg: String): Boolean {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            setPackage(pkg)
        }
        val list = packageManager.queryIntentActivities(intent, 0)
        return list.isNotEmpty()
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: Throwable) {
            Toast.makeText(this, "无法打开无障碍设置", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openMiuiPermissionPage() {
        try {
            val miui = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                putExtra("extra_pkgname", packageName)
            }
            startActivity(miui)
        } catch (_: Throwable) {
            try {
                val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(appInfo)
            } catch (_: Throwable) {
                Toast.makeText(this, "无法打开权限设置页", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
