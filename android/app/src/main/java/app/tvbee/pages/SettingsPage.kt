package app.tvbee.pages

import app.tvbee.net.Pm
import app.tvbee.ui.z
import app.tvbee.ui.roundClip
import app.tvbee.ui.tz
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.tvbee.BuildConfig
import app.tvbee.MainActivity
import app.tvbee.Overlay
import app.tvbee.Page
import app.tvbee.install.InstallManager
import app.tvbee.net.Async
import app.tvbee.net.Prefs
import app.tvbee.overlays.UpdateOverlay
import app.tvbee.update.UpdateManager
import app.tvbee.ui.Looks
import app.tvbee.ui.SwitchView
import app.tvbee.ui.TvScrollView
import app.tvbee.ui.Ui
import app.tvbee.ui.W
import app.tvbee.ui.hbox
import app.tvbee.ui.inverts
import app.tvbee.ui.label
import app.tvbee.ui.look
import app.tvbee.ui.lp
import app.tvbee.ui.mb
import app.tvbee.ui.tnum
import app.tvbee.ui.u
import app.tvbee.ui.vbox
import app.tvbee.ui.place
import app.tvbee.ui.tint
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File

/**
 * Settings, tvOS style: a short list of categories on the left, the chosen category's options on the right.
 * Every option is the same row: title + one line of explanation on the left, state / switch / value on the right.
 */
class SettingsPage(a: MainActivity) : Page(a) {
    override val root = FrameLayout(a).apply { clipChildren = false }

    private enum class Cat(val title: String) { INSTALL("安装方式"), DISPLAY("显示与声音"), STORAGE("存储"), DEVICE("这台电视"), ABOUT("关于与诊断") }

    private var current = Cat.INSTALL
    private val catRows = mutableMapOf<Cat, LinearLayout>()
    private val catSubs = mutableMapOf<Cat, TextView>()
    private var aboutDot: View? = null
    private val panelHead = a.label("", 40, Ui.INK, W.LIGHT)
    private val panelSub = a.label("", 21, Ui.TER)
    private val list = a.vbox(12).apply { clipChildren = false; clipToPadding = false; setPadding(u(24), u(8), u(24), u(40)) }
    private var diagQrKey: String? = null
    private var diagQrBmp: Bitmap? = null
    private var cacheText = "正在计算…"
    private val listener = { if (root.visibility == View.VISIBLE) { refreshSummaries(); if (current == Cat.INSTALL) renderPanel(keepFocus = true) } }

    companion object {
        const val LEFT_W = 400
        const val GAP = 96
        const val LIST_Y = 330
    }

    init {
        root.place(a.label("设置", 52, Ui.INK, W.LIGHT), Ui.MX, Ui.TOP - 44)

        // Left: categories
        val cats = a.vbox(6).apply { clipChildren = false; clipToPadding = false }
        for (c in Cat.values()) {
            val sub = a.label("", 19, Ui.TER).tnum()
            val titleView: View = if (c == Cat.ABOUT) {
                val dot = View(a).apply {
                    background = Ui.oval(Ui.RED)
                    visibility = View.GONE
                }
                aboutDot = dot
                a.hbox(10).apply {
                    addView(a.label(c.title, 26, Ui.INK, W.MED))
                    addView(dot, lp(u(10), u(10)))
                }
            } else {
                a.label(c.title, 26, Ui.INK, W.MED)
            }
            val row = a.vbox(4).apply {
                setPadding(u(28), u(18), u(28), u(18))
                addView(titleView)
                addView(sub)
            }
            row.look(app.tvbee.ui.Look(
                { if (c == current) Ui.round(Ui.PLATE, 22) else null },
                { Ui.round(Ui.INK, 22) },
                1.03f, 12
                , onChange = { f -> if (f && current != c) select(c) }))
            row.setOnClickListener { firstIn(list)?.requestFocus() }
            catRows[c] = row; catSubs[c] = sub
            cats.addView(row, lp(-1, -2))
        }
        root.place(cats, Ui.MX - 28, LIST_Y - 18, u(LEFT_W))

        // Right: the chosen category
        val px = Ui.MX + LEFT_W + GAP
        root.place(a.vbox(8).apply { addView(panelHead); addView(panelSub) }, px, LIST_Y - 14, u(1920 - Ui.MX - px))
        val scroll = TvScrollView(a, topSafePx = 30, bottomSafePx = 60).apply { addView(list) }
        root.place(scroll, px - 24, LIST_Y + 86, u(1920 - Ui.MX - px + 48), u(1080 - LIST_Y - 86 - 40))

        refreshSummaries()
        renderPanel()
        InstallManager.listen(listener)
    }

    override fun first(): View? = catRows[current]

    override fun onKey(keyCode: Int, e: android.view.KeyEvent): Boolean {
        val f = a.currentFocus ?: return false
        val inCats = catRows.values.any { it === f }
        val inList = isInside(f, list)
        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && inCats) { firstIn(list)?.requestFocus(); return true }
        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_LEFT && inList) { catRows[current]?.requestFocus(); return true }
        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT && inList) return true
        if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_UP && inList && f === firstIn(list)) { a.focusTab(); return true }
        return false
    }

    override fun onShow() {
        if (root.visibility != View.VISIBLE) return
        InstallManager.probeAdb()
        refreshCache()
        refreshSummaries()
        renderPanel(keepFocus = true)
    }

    fun onUpdateStateChanged() {
        refreshSummaries()
        if (root.visibility == View.VISIBLE && current == Cat.ABOUT) {
            renderPanel(keepFocus = true)
        }
    }

    private fun isInside(v: View, parent: View): Boolean {
        var cur: Any? = v
        while (cur is View) { if (cur === parent) return true; cur = cur.parent }
        return false
    }

    private fun firstIn(v: View): View? {
        if (v.isFocusable && v.isShown) return v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) firstIn(v.getChildAt(i))?.let { return it }
        return null
    }

    /** Opens a category by name (after the screen was rebuilt for a new palette). */
    fun showCategory(name: String) {
        val c = Cat.values().firstOrNull { it.name == name } ?: return
        select(c); catRows[c]?.post { catRows[c]?.requestFocus() }
    }

    val categoryName get() = current.name

    private fun select(c: Cat) {
        val old = current
        current = c
        catRows[old]?.let { if (!it.isFocused) it.background = null }
        renderPanel()
    }

    // ---------------- summaries on the left ----------------
    private fun refreshSummaries() {
        catSubs[Cat.INSTALL]?.text = when (InstallManager.adbState) {
            InstallManager.AdbState.READY -> "静默安装已就绪"
            InstallManager.AdbState.NEEDS_APPROVAL -> "静默安装待授权"
            InstallManager.AdbState.UNAVAILABLE -> if (InstallManager.systemInstallerAllowed()) "使用系统安装器" else "需要开启一种安装方式"
            else -> "正在检测…"
        }
        catSubs[Cat.DISPLAY]?.text = "${if (Ui.dark) "深色" else "浅色"} · 安全区 ${Prefs.overscan}% · 音效${if (Prefs.soundEnabled) "开" else "关"}"
        catSubs[Cat.STORAGE]?.text = "可用 ${mb(StatFs(Environment.getDataDirectory().path).availableBytes)}"
        catSubs[Cat.DEVICE]?.text = Prefs.tvName
        val upd = UpdateManager.latest?.takeIf { UpdateManager.hasUpdate() }
        aboutDot?.visibility = if (UpdateManager.shouldShowBadge()) View.VISIBLE else View.GONE
        catSubs[Cat.ABOUT]?.text = when {
            upd != null && UpdateManager.isSkipped(upd) -> "v${BuildConfig.VERSION_NAME} · 有新版 v${upd.versionName}"
            upd != null -> "发现新版本 v${upd.versionName}"
            else -> "TVBee助手 ${BuildConfig.VERSION_NAME}"
        }
    }

    // ---------------- right panel ----------------
    private fun renderPanel(keepFocus: Boolean = false) {
        val focusIdx = if (keepFocus) (0 until list.childCount).indexOfFirst { list.getChildAt(it).hasFocus() } else -1
        list.removeAllViews()
        when (current) {
            Cat.INSTALL -> install()
            Cat.DISPLAY -> display()
            Cat.STORAGE -> storage()
            Cat.DEVICE -> device()
            Cat.ABOUT -> about()
        }
        if (focusIdx >= 0) (list.getChildAt(focusIdx.coerceAtMost(list.childCount - 1))?.let { firstIn(it) } ?: firstIn(list))?.requestFocus()
    }

    private fun head(title: String, sub: String) { panelHead.text = title; panelSub.text = sub }

    /** The one row used everywhere on this page. trailing: a value / state label, a switch, or nothing. */
    private fun row(title: String, sub: String, trailing: View?, click: (() -> Unit)?): View =
        row(title, sub, trailing, false, click)

    private fun row(title: String, sub: String, trailing: View?, redDot: Boolean, click: (() -> Unit)?): View {
        val titleView: View = if (redDot) {
            a.hbox(10).apply {
                addView(a.label(title, 25, Ui.INK, W.MED))
                addView(View(a).apply { background = Ui.oval(Ui.RED) }, lp(u(10), u(10)))
            }
        } else {
            a.label(title, 25, Ui.INK, W.MED)
        }
        val r = a.hbox(24).apply {
            setPadding(u(32), u(22), u(32), u(22))
            addView(a.vbox(6).apply {
                addView(titleView)
                addView(a.label(sub, 19, Ui.TER).apply { maxLines = 2; ellipsize = null })
            }, lp(0, -2, 1f))
            if (trailing != null) addView(trailing)
        }
        if (click != null) {
            r.look(Looks.card(22, 1.02f, Ui.PLATE))
            r.setOnClickListener { click() }
        } else {
            r.background = null
        }
        list.addView(r, lp(-1, -2))
        return r
    }

    private fun value(text: String, color: Int = Ui.SUB) = a.label(text, 22, color).tnum()

    private fun sw(on: Boolean) = SwitchView(a).apply { this.on = on; layoutParams = lp(u(76), u(44)) }

    private fun install() {
        head("安装方式", "按顺序尝试，能静默就不弹窗")
        val adb = InstallManager.adbState
        row("本机 ADB 静默安装",
            when (adb) {
                InstallManager.AdbState.READY -> "安装和卸载都在后台完成，不需要再确认"
                InstallManager.AdbState.NEEDS_APPROVAL -> "电视上会弹一次确认，选「始终允许」"
                InstallManager.AdbState.UNAVAILABLE -> "这台电视没有开网络调试，已自动跳过"
                else -> "正在检测本机调试通道"
            },
            when (adb) {
                InstallManager.AdbState.READY -> value("已就绪", Ui.GREEN)
                InstallManager.AdbState.NEEDS_APPROVAL -> value("立即授权", Ui.BEE_DEEP)
                InstallManager.AdbState.UNAVAILABLE -> value("开启教程", Ui.BEE_DEEP)
                else -> value("检测中", Ui.TER)
            }
        ) {
            when (adb) {
                InstallManager.AdbState.NEEDS_APPROVAL -> {
                    a.toast("请在电视弹窗里勾选「始终允许」并点确定", 6000)
                    InstallManager.authorizeAdb(onDialog = {}) { ok, err ->
                        a.toast(if (ok) "授权完成，以后安装与卸载都无需再确认" else err ?: "未获得授权")
                    }
                }
                InstallManager.AdbState.UNAVAILABLE -> a.open(AdbGuideOverlay(a))
                else -> InstallManager.probeAdb { st -> a.toast(if (st == InstallManager.AdbState.READY) "本机 ADB 正常" else "仍未检测到本机 ADB") }
            }
        }
        val sys = InstallManager.systemInstallerAllowed()
        row("系统安装器", if (sys) "没有 ADB 时，用系统窗口确认安装" else "需要允许 TVBee 安装未知来源应用",
            if (sys) value("已允许", Ui.GREEN) else value("去开启", Ui.BEE_DEEP)
        ) {
            if (Build.VERSION.SDK_INT >= 26) runCatching { a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}"))) }
            else runCatching { a.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }.onFailure { a.toast("请在 设置 › 安全 里打开「未知来源」") }
        }
    }

    private fun display() {
        head("显示与声音", "按你的电视调整")
        row("外观", "夜间用深色，关灯看电视不刺眼", value(themeText())) {
            Prefs.theme = (Prefs.theme + 1) % 3
            a.applyThemeIfChanged(reason = themeText())
        }
        val overscan = value(overscanText())
        row("屏幕边缘安全区", "画面四周被电视裁掉时调大，立即生效", overscan) {
            Prefs.overscan = when (Prefs.overscan) { 0 -> 3; 3 -> 5; else -> 0 }
            a.applyOverscan(true)
            overscan.tint(Ui.SUB); overscan.text = overscanText()
            refreshSummaries()
        }
        val s = sw(Prefs.soundEnabled)
        row("按键音效", "确认时播放轻微提示音", s) {
            Prefs.soundEnabled = !Prefs.soundEnabled
            Ui.soundEnabled = Prefs.soundEnabled
            s.on = Prefs.soundEnabled
            refreshSummaries()
        }
    }

    private fun themeText() = when (Prefs.theme) { 1 -> "始终浅色"; 2 -> "始终深色"; else -> "自动 · 19 点后深色" }

    private fun overscanText() = when (Prefs.overscan) { 3 -> "适中 3%"; 5 -> "防裁切 5%"; else -> "标准 0%" }

    private fun storage() {
        head("存储", "安装包用完即删，不占电视空间")
        val s = sw(Prefs.autoDelete)
        row("安装后删除安装包", "关闭后会留在缓存里，方便离线重装", s) {
            Prefs.autoDelete = !Prefs.autoDelete
            s.on = Prefs.autoDelete
        }
        row("清理安装包缓存", cacheText, value("清理")) { clearApkCache() }
        val st = StatFs(Environment.getDataDirectory().path)
        row("电视存储", "可用 ${mb(st.availableBytes)}，共 ${mb(st.totalBytes)}", null, null)
    }

    private fun device() {
        head("这台电视", "手机推送时看到的信息")
        val name = value(Prefs.tvName)
        row("设备名称", "按 OK 切换名称", name) {
            val idx = PushPage.TV_NAMES.indexOf(Prefs.tvName)
            Prefs.tvName = PushPage.TV_NAMES[(idx + 1) % PushPage.TV_NAMES.size]
            name.text = Prefs.tvName
            refreshSummaries()
            a.registerTv { }
        }
        val state = value(if (a.serverOk == false) "未连接" else "正常", if (a.serverOk == false) Ui.RED else Ui.GREEN)
        val backupCount = (Prefs.apiCandidates().size - 1).coerceAtLeast(0)
        val serverSub = Prefs.server.removePrefix("https://").removePrefix("http://") +
            if (backupCount > 0) " · 已配置 $backupCount 个容灾备选节点" else ""
        row("接口服务器", serverSub, state) {
            a.toast("正在检测服务器连接…")
            a.registerTv {
                state.text = if (a.serverOk == true) "正常" else "未连接"
                state.tint(if (a.serverOk == true) Ui.GREEN else Ui.RED)
                a.toast(if (a.serverOk == true) "服务器连接正常（${Prefs.server.removePrefix("https://")}）" else "无法连接服务器，已自动尝试容灾节点")
            }
        }
        row("推送码", "在「推送」页可以刷新", value(a.pushCode?.let { "${it.substring(0, 3)} ${it.substring(3)}" } ?: "未连接"), null)
    }

    private fun about() {
        head("关于与诊断", "检查版本更新，或把诊断码发给技术支持")
        val upd = UpdateManager.latest?.takeIf { UpdateManager.hasUpdate() }
        val showDot = UpdateManager.shouldShowBadge()
        val updSub = when {
            UpdateManager.checking -> "正在连接服务器检查新版本…"
            upd != null -> {
                val sizeStr = if (upd.size > 0) " · ${mb(upd.size)}" else ""
                val skipStr = if (UpdateManager.isSkipped(upd)) "（已跳过自动弹窗）" else ""
                "当前 v${BuildConfig.VERSION_NAME} → 最新 v${upd.versionName.ifEmpty { upd.versionCode.toString() }}$sizeStr$skipStr"
            }
            UpdateManager.checkedOnce && UpdateManager.lastError == null -> "当前 v${BuildConfig.VERSION_NAME} · 已是最新版本，按 OK 重新检查"
            else -> "当前 v${BuildConfig.VERSION_NAME} · 按 OK 检查更新"
        }
        val updTrail = when {
            UpdateManager.checking -> value("检查中", Ui.TER)
            upd != null -> value("去更新", if (showDot) Ui.RED else Ui.BEE_DEEP)
            else -> value("检查更新", Ui.SUB)
        }
        row("版本更新", updSub, updTrail, redDot = showDot) {
            if (UpdateManager.checking) return@row
            val curUpd = UpdateManager.latest?.takeIf { UpdateManager.hasUpdate() }
            if (curUpd != null) {
                a.open(UpdateOverlay(a, curUpd, manual = true))
                return@row
            }
            a.toast("正在检查更新…")
            UpdateManager.check { r ->
                r.onSuccess { info ->
                    if (info != null) {
                        a.open(UpdateOverlay(a, info, manual = true))
                    } else {
                        a.toast("当前已是最新版本 v${BuildConfig.VERSION_NAME}")
                    }
                }.onFailure { e ->
                    a.toast(e.message ?: "检查更新失败，请检查网络连接")
                }
            }
        }
        val specs = listOf(
            "型号" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "系统" to "Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）",
            "架构" to Pm.abis.joinToString(" / "),
            "版本" to "TVBee助手 ${BuildConfig.VERSION_NAME}",
        )
        val qrView = ImageView(a)
        val box = a.hbox(56, Gravity.TOP).apply {
            setPadding(u(32), u(26), u(32), u(26))
            background = null
            addView(a.vbox(16).apply {
                for ((k, v) in specs) addView(a.hbox(24).apply {
                    addView(a.label(k, 20, Ui.TER), lp(u(80), -2))
                    addView(a.label(v, 21, Ui.INK).tnum())
                })
            }, lp(0, -2, 1f))
            addView(a.vbox(10, Gravity.CENTER_HORIZONTAL).apply {
                addView(qrView, lp(u(150), u(150)))
                addView(a.label("诊断码", 18, Ui.TER))
            })
        }
        list.addView(box, lp(-1, -2))
        val diagText = "TVBee ${BuildConfig.VERSION_NAME}\nModel: ${Build.MANUFACTURER} ${Build.MODEL}\nAndroid: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\nABI: ${Pm.abis.joinToString(",")}\nADB: ${InstallManager.adbState.name}\nServer: ${Prefs.server}"
        val cached = diagQrBmp
        if (cached != null && diagQrKey == diagText) {
            qrView.setImageBitmap(cached)
        } else {
            Async.run({
                val sz = Ui.u(150)
                val m = QRCodeWriter().encode(diagText, BarcodeFormat.QR_CODE, sz, sz, mapOf(EncodeHintType.MARGIN to 0))
                val px = IntArray(sz * sz)
                for (y in 0 until sz) for (x in 0 until sz) px[y * sz + x] = if (m.get(x, y)) Ui.BLACK else Ui.WHITE
                Bitmap.createBitmap(px, sz, sz, Bitmap.Config.RGB_565)
            }) { r ->
                r.getOrNull()?.let { bmp ->
                    diagQrKey = diagText
                    diagQrBmp = bmp
                    qrView.setImageBitmap(bmp)
                }
            }
        }
    }

    // ---------------- cache ----------------
    private fun refreshCache() {
        Async.run({
            val files = File(a.filesDir, "apks").listFiles() ?: emptyArray()
            files.size to files.sumOf { it.length() }
        }) { r ->
            val (cnt, bytes) = r.getOrDefault(0 to 0L)
            cacheText = if (cnt == 0) "没有残留的安装包" else "$cnt 个安装包，占用 ${mb(bytes)}"
            if (current == Cat.STORAGE) renderPanel(keepFocus = true)
        }
    }

    private fun clearApkCache() {
        Async.run({
            var freed = 0L
            File(a.filesDir, "apks").listFiles()?.forEach { f -> freed += f.length(); f.delete() }
            freed
        }) { r ->
            val freed = r.getOrDefault(0L)
            a.toast(if (freed > 0) "已清理 ${mb(freed)}" else "没有可清理的安装包")
            refreshCache()
        }
    }
}

/** Brand-aware 3-step guide modal helping TV owners turn on ADB silent install without guesswork. */
class AdbGuideOverlay(a: MainActivity) : Overlay(a) {
    override val isModal = true
    override val root = FrameLayout(a).apply { setBackgroundColor(Ui.SCRIM) }
    private val closeBtn: View

    init {
        val sheet = a.vbox(20).apply {
            background = Ui.round(Ui.PLATE, 42, Ui.BORDER, 1)
            setPadding(u(48), u(42), u(48), u(38))
            z(Ui.uf(46))
            clipChildren = false; clipToPadding = false
        }
        sheet.addView(a.label("开启静默安装", 21, Ui.TER, W.MED))
        sheet.addView(a.label("打开 ADB 调试，安装就不再弹窗", 38, Ui.INK, W.LIGHT))

        val guides = listOf(
            "通用安卓电视 / 当贝盒子" to "系统设置 › 关于本机 › 连续按「型号 / 版本号」5 次打开开发者模式 › 开启「ADB 调试」或「网络调试」。",
            "小米电视 / 盒子" to "设置 › 账号与安全 › 开启「ADB 调试」，同时允许安装未知来源应用。",
            "海信 / TCL / 创维电视" to "进入系统设置 › 通用或安全 › 开启「ADB 调试」；部分机型需在「商场/工程模式」中打开。"
        )
        for ((brand, text) in guides) {
            sheet.addView(a.vbox(6).apply {
                background = Ui.round(Ui.BG, 22); setPadding(u(24), u(18), u(24), u(18))
                addView(a.label(brand, 23, Ui.INK, W.BOLD))
                addView(a.label(text, 20, Ui.SUB).apply { maxLines = 3; setLineSpacing(0f, 1.25f) })
            }, lp(-1, -2))
        }

        val devBtn = a.label("尝试打开系统开发者选项", 23, Ui.INK, W.BOLD).apply {
            gravity = Gravity.CENTER; setPadding(u(30), u(16), u(30), u(16))
            look(Looks.primary(999, 1.05f))
            setOnClickListener {
                runCatching { a.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }
                    .onFailure {
                        runCatching { a.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                            .onFailure { a.toast("请按遥控器主页键进入电视系统设置") }
                    }
            }
        }
        val closeText = a.label("知道了", 23, Ui.INK, W.MED)
        closeBtn = a.hbox().apply {
            gravity = Gravity.CENTER; setPadding(u(34), u(16), u(34), u(16)); addView(closeText)
            look(Looks.onWhite(999, Ui.FILL, 1.05f, closeText.inverts(Ui.INK, Ui.ON_INK)))
            setOnClickListener { a.close(this@AdbGuideOverlay) }
        }
        sheet.addView(a.hbox(18).apply {
            clipChildren = false; clipToPadding = false
            addView(devBtn, lp(0, u(68), 1f))
            addView(closeBtn, lp(-2, u(68)))
        }, lp(-1, -2).apply { topMargin = u(8) })

        root.addView(sheet, FrameLayout.LayoutParams(u(920), -2, Gravity.CENTER))
    }

    override fun first(): View = closeBtn
}
