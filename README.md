# 框题搜（SnapAsk）

<p>
  <a href="https://github.com/NoxiousKoala1/SnapAsk/releases/tag/v1.3.2"><img alt="Release" src="https://img.shields.io/badge/Release-v1.3.2-4D6BFE?style=flat-square" /></a>
  <img alt="APK Size" src="https://img.shields.io/badge/APK-~118%20KB-12B76A?style=flat-square" />
  <img alt="Platform" src="https://img.shields.io/badge/Android-11%2B%20%7C%20HyperOS-3A56E8?style=flat-square" />
  <img alt="Dependencies" src="https://img.shields.io/badge/Dependencies-Zero-667085?style=flat-square" />
  <a href="LICENSE"><img alt="License" src="https://img.shields.io/badge/License-MIT-F79009?style=flat-square" /></a>
</p>

专为 Android 平板与手机（已在小米平板 6S Pro / HyperOS / KernelSU 与小米 15 / HyperOS 4.0 免 Root 环境实测）设计的超轻量悬浮框题工具。点击悬浮球即可冻结屏幕、框选题目，松手后自动通过系统分享发送给 DeepSeek 客户端并自动点击发送。

![框题搜使用流程](docs/images/hero-workflow.png)

- **APK 体积**：约 118 KB（纯原生 View + Kotlin，无 AndroidX 及任何第三方依赖，Release 开启 R8 混淆与资源裁剪）
- **低资源占用**：所有功能运行在一个 `AccessibilityService`（`SnapService`）内，使用 `TYPE_ACCESSIBILITY_OVERLAY` 窗口，**无需悬浮窗权限、无前台服务、无常驻通知**；仅在发起发送后的最多 20 秒内每 300ms 轮询一次 DeepSeek 界面，空闲时 CPU 占用为 0。

---

## Root 与免 Root 功能对比（v1.3 新增独立开关）

没有 Root 权限也可以完整使用全部核心功能；有 Root 的设备可在设置页「**启用 Root 增强功能**」中按需开启或关闭。

| 功能 | 免 Root（标准模式） | Root（增强模式） |
| --- | :---: | :---: |
| 悬浮球框选截屏（`takeScreenshot`） | ✅ | ✅（失败时 `screencap` 兜底） |
| 分享至 DeepSeek 并自动发送 | ✅ | ✅ |
| 小窗模式直接拉起（支持竖屏/横屏/手机适配） | ✅（视机型支持） | ✅（命令兜底） |
| 分屏状态下保留原分屏窗口（不破坏分屏） | ✅ | ✅ |
| 小窗显示位置设置（智能跟随/居中/靠左/靠右） | ✅ | ✅ |
| 已有小窗跨侧自动平移 / 旋转后自动调整尺寸 | — | ✅ |
| 在最近任务中隐藏 | ✅ | ✅ |
| 一键开启无障碍与静默防掉线 | —（手动开启） | ✅ |

---

## 界面与效果预览

### HyperOS 原生小窗框题效果

从左侧悬浮球触发框选后，DeepSeek 直接以 HyperOS 原生悬浮小窗在**屏幕左侧**弹出解答（从右侧触发则直接出现在右侧），底层题目完全不遮挡（已去除状态栏等无关信息，真实平板截图渲染）：

![HyperOS 小窗模式框题效果](docs/images/freeform-preview.png)

### 平板分屏智能保留效果（v1.3.1+）

当笔记与 DeepSeek 已处于左右/上下分屏时，即使开启了「小窗模式」，框选后也会直接发送至原分屏窗口并自动解答，**不会破坏分屏布局拉成小窗**（免 Root 与 Root 均生效，真实平板截图渲染）：

![平板分屏智能保留效果](docs/images/split-screen-preview.png)

### 手机竖屏小窗实测（免 Root 标准模式）

针对 HyperOS / MIUI 竖屏手机自动补偿系统 `0.70×` 小窗缩放（以小米 15 实测为例），免 Root 下也能稳稳居中弹出、排版清晰且自动点击发送（已去除状态栏，真实手机截图渲染）：

![手机竖屏小窗效果](docs/images/phone-preview.png)

### 主界面与功能设置

集中展示运行模式、Root 与免 Root 功能说明、小窗模式与显示位置、最近任务隐藏、附带提示语与高级校准配置（真实平板界面合成，已移除状态栏与悬浮球遮挡）：

![框题搜设置界面](docs/images/settings-ui.png)

---

## 工作原理

```mermaid
flowchart LR
    A["轻点悬浮球"] --> B["隐藏球体并截屏<br/>(takeScreenshot / Root 兜底)"]
    B --> C["全屏框选与裁剪<br/>(TYPE_ACCESSIBILITY_OVERLAY)"]
    C --> D["经 ShotProvider 分享至 DeepSeek<br/>(分屏则保留原分屏；否则同侧/居中直启小窗)"]
    D --> E["AutoSender 跨窗口自动点击发送<br/>(最长 20s 轮询，空闲 0 占用)"]
```

---

## 功能特性

1. **轻巧悬浮球**：支持拖动、松手自动吸附左右边缘、空闲 2.5 秒后自动半透明（0.55）。
   - **轻点**：隐藏悬浮球 → 截取屏幕 → 进入框选模式。
   - **长按**：打开设置页面。
   - **下拉快捷磁贴**：可随时一键开启 / 隐藏悬浮球。
2. **全屏框选层**：支持实时尺寸角标、返回键取消、顶部「全屏」按钮与「✕」取消按钮；可切换「松手即发送」或「选完点确认发送」。
3. **直连 DeepSeek 官方客户端**：
   - 使用系统分享（`ACTION_SEND`，`image/png`）配合内置只读 `ShotProvider` 将裁剪截图安全传给 DeepSeek（`com.deepseek.chat.ShareProxyActivity`），并附带自定义提示语（`EXTRA_TEXT`）。
   - **实测行为（DeepSeek versionCode 309）**：若 DeepSeek 当前处于某个对话中，分享图片会**直接发送到当前对话**；若 DeepSeek 未打开/无当前对话（冷启动），则会**新建对话**并解答。
   - 缓存目录 `cache/shots/` 仅保留最近 3 张临时截图；若目标应用不支持直接分享，则自动回退保存到相册 `Pictures/框题搜/`。
4. **小窗模式打开 DeepSeek（v1.3 完善竖屏/手机端与免 Root）**：
   - 开启后，无论是冷启动还是 DeepSeek 原本处于全屏后台，都会通过 `ActivityOptions`（`android:activity.launchBounds`、`android.activity.windowingMode=5`、`key_miui_config_flag=2`）直接以原生悬浮小窗拉起并发送题目，**免 Root 可直接运行**。
   - **分屏智能保留（v1.3.1）**：若检测到 DeepSeek 与笔记等应用已处于**上下分屏或左右分屏**状态，即使开启了小窗模式也会直接将图片发送到原分屏窗口，不会把分屏破坏拉成小窗（免 Root 与 Root 均支持）。
   - **平板/手机与横竖屏自适应（v1.3.2）**：平板与横屏支持 9:16 左右停靠小窗；针对 HyperOS/MIUI 竖屏手机（如小米 15 实测）自动补偿 `0.70×` 视觉缩放——传入完整逻辑宽度（`sw`）并按缩放后视觉尺寸精准居中，彻底解决不传边界时变成 `sw180dp` 极小窗或自定义边界偏左遮挡的问题（免 Root 下同样生效）。
   - **悬浮球与框选栏安全区适配（v1.3）**：悬浮球改为按左右边与纵向比例记忆位置，横竖屏切换不再跑偏；框选顶部工具栏自动避开手机挖孔/状态栏并适配窄屏宽度。
   - 若开启 Root 增强且 DeepSeek 已在另一侧以小窗打开，发送前会自动平移至对应一侧并按当前方向修正尺寸。
   - 自动发送模块支持跨多窗口（`AccessibilityService.getWindows()`）检索小窗节点，即使底层笔记应用处于焦点状态也能准确点击发送。
5. **在最近任务中隐藏（v1.1 新增）**：
   - 可随时动态开启 / 关闭（`AppTask.setExcludeFromRecents`），开启后在系统最近任务列表中隐藏「框题搜」卡片，切换应用更清爽且避免误划掉。
6. **自动点击发送与校准兜底**：
   - 优先通过无障碍节点树匹配 DeepSeek 发送按钮（`id=chat_send` / `desc="发送"`）并自动点击（支持无障碍点击与手势点击兜底）。
   - 已避开平板横屏下 DeepSeek 左侧栏的搜索框（`搜索对话内容...`），不会误填提示语。
   - 支持按横/竖屏分别校准备用发送坐标；超时未找到按钮时会输出节点树到 `Android/data/com.nox.snapask/files/last_dump.txt` 方便排查。

---

## 安装与首次设置

1. 从 [GitHub Releases](https://github.com/NoxiousKoala1/SnapAsk/releases) 下载最新的 `SnapAsk-v1.3.2.apk` 并安装。
2. **无 Root 用户**：打开「框题搜」→ 点击「**去系统设置**」手动开启「框题搜」无障碍服务即可直接使用。
3. **Root 用户（可选）**：在 KernelSU / Magisk 中为「框题搜」授予超级用户权限后，点击「**Root 一键开启**」无障碍服务（同时自动授予 `WRITE_SECURE_SETTINGS` 与后台弹出界面权限）。
4. 在 App 内点击「打开设置」检查「后台弹出与省电权限」：建议允许「**后台弹出界面**」，省电策略改为「**无限制**」。
5. **第一次框选发送时**，部分系统（如 HyperOS）会弹出关联启动确认框「`框题搜 想要打开 DeepSeek，是否允许？`」，请选择「**始终允许**」。

---

## 使用方法

1. 在任意学习/文档/浏览器界面，**轻点悬浮球**。
2. 在冻结的画面上**拖动框选题目**：
   - 默认开启「松手即发送」：松手后自动跳转 DeepSeek 并发送。
   - 若关闭「松手即发送」：松手后可点选框下方的「✓ 发送」或「↺ 重选」。
   - 顶部可点「全屏」发送整张屏幕，或点「✕」/ 按返回键取消。
3. 如需调整提示语、发送前等待时间（默认 1200ms）或 DeepSeek 包名，**长按悬浮球**即可进入设置页。

---

## 发送按钮校准

当 DeepSeek 更新界面导致自动识别不到发送按钮时：

1. 长按悬浮球打开「框题搜」设置页。
2. 点击「**校准发送按钮**」（会自动打开 DeepSeek）。
3. 1.5 秒后出现半透明引导层，**点按 DeepSeek 发送按钮所在位置**即可保存（横屏与竖屏坐标独立保存）。

---

## 从源码构建

项目已配置腾讯云 Gradle 镜像与阿里云 Maven 镜像（`settings.gradle.kts`），Windows PowerShell 构建命令如下：

```powershell
$env:JAVA_HOME = 'D:\DevTools\jdk-17'
$env:ANDROID_HOME = 'D:\DevTools\Android'
$env:GRADLE_USER_HOME = 'D:\DevTools\gradle-home'
cd d:\A\AI\projects\APPs\DeepSeekSnap
.\gradlew.bat assembleRelease --no-daemon
```

产物路径：`app\build\outputs\apk\release\app-release.apk`。

---

## 更新日志

### v1.3.2（2026-12-20）
- **修复**：补偿 HyperOS / MIUI 竖屏手机系统 `0.70×` 小窗视觉缩放（小米 15 / HyperOS 4.0 / 免 Root 实测），传入完整逻辑宽度并按缩放后视觉尺寸精准居中，彻底解决极小窗（`sw180dp`）、按键重叠与偏左遮挡问题。

### v1.3.1（2026-12-20）
- **修复**：分屏状态智能保留——检测到 DeepSeek 已与其他应用处于上下或左右分屏（含 HyperOS `SoSc` 分屏）时，直接发送至原分屏窗口，不再将其破坏拉成小窗（免 Root 与 Root 均生效）。

### v1.3（2026-12-20）
- **新增**：明确区分「免 Root 标准模式」与「Root 增强模式」，新增「**启用 Root 增强功能**」独立开关与功能说明卡片；关闭或未检测到 Root 时不调用 `su` 命令，避免无意义弹窗。
- **新增**：**小窗显示位置**选项（智能跟随 / 居中 / 靠左 / 靠右）。
- **优化**：平板竖屏与手机端全面适配——悬浮球改为按左右边与纵向比例记忆位置并避开 `WindowInsets` 安全区；框选顶部工具栏适配挖孔/状态栏与窄屏；设置页智能显示「`Root 一键开启`」或「`去系统设置`」，并将原「HyperOS / MIUI 权限」更名为「后台弹出与省电权限」。

### v1.2
- **优化**：小窗启动时直接通过 `ActivityOptions`（`launchBounds`、`windowingMode=5`、`key_miui_config_flag=2`）停靠到与悬浮球同侧的左/右侧，消除先居中再平移的闪烁。

### v1.1
- **新增**：以小窗模式打开 DeepSeek 开关、在最近任务中隐藏开关。

### v1.0
- 首个可用版本：悬浮球触发框选截屏、系统分享直连 DeepSeek、跨窗口自动点击发送、发送按钮坐标校准、快捷磁贴。

---

## 为什么没有使用 LSPosed？

本项目通过 `AccessibilityService`（`takeScreenshot` + `TYPE_ACCESSIBILITY_OVERLAY` + 节点点击）配合系统原生 `ACTION_SEND` 分享即可完整实现低占用框选与自动发送，不依赖 Hook DeepSeek 内部混淆类，因此在 DeepSeek 频繁版本更新时兼容性更稳、维护成本更低。

---

## 开源协议

本项目基于 [MIT License](LICENSE) 开源。
