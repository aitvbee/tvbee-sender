package app.tvbee.pages

import app.tvbee.ui.z
import app.tvbee.ui.roundClip
import app.tvbee.ui.tz
import android.Manifest
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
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
import app.tvbee.MainActivity
import app.tvbee.Overlay
import app.tvbee.Page
import app.tvbee.R
import app.tvbee.install.InstallManager
import app.tvbee.install.Task
import app.tvbee.net.Api
import app.tvbee.net.AppInfo
import app.tvbee.net.Async
import app.tvbee.net.Icons
import app.tvbee.net.Pm
import app.tvbee.net.apps
import app.tvbee.overlays.ResultOverlay
import app.tvbee.ui.HoneycombLoader
import app.tvbee.ui.Looks
import app.tvbee.ui.ProgressBarView
import app.tvbee.ui.TvScrollView
import app.tvbee.ui.Ui
import app.tvbee.ui.W
import app.tvbee.ui.hbox
import app.tvbee.ui.hintBar
import app.tvbee.ui.inverts
import app.tvbee.ui.label
import app.tvbee.ui.look
import app.tvbee.ui.lp
import app.tvbee.ui.mb
import app.tvbee.ui.tnum
import app.tvbee.ui.u
import app.tvbee.ui.vbox
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AppsPage(a: MainActivity) : Page(a) {
    data class Local(val pkg: String, val label: String, val version: String, val size: Long, val sourceApk: String, val installedAt: Long, val system: Boolean)
    data class Apk(val file: File, val label: String, val pkg: String, val version: String, val installed: Boolean, val fromUsb: Boolean, val icon: Drawable)

    override val root = FrameLayout(a).apply { clipChildren = false }
    private val body = a.vbox().apply {
        clipChildren = false; clipToPadding = false
        setPadding(u(Ui.MX), u(206), u(Ui.MX), u(132))
    }
    private val scroll = TvScrollView(a, topSafePx = 200, bottomSafePx = 116).apply { addView(body) }
    private val count = a.label("", 22, Ui.TER).tnum()
    private val storeText = a.label("", 22, Ui.SUB, W.MED).tnum()
    private val storeBar = ProgressBarView(a, Ui.FILL2, Ui.INK)
    private val seg = a.hbox(4).apply { background = Ui.round(Ui.FILL, 999); setPadding(u(6), u(6), u(6), u(6)); clipChildren = false }
    private val segButtons = mutableListOf<TextView>()
    private val updBtnText = a.label("", 22, Ui.INK, W.BOLD)
    private val updBtn = a.hbox(12).apply { setPadding(u(26), u(12), u(26), u(12)); addView(updBtnText); look(Looks.primary(999, 1.07f)) }
    private val grid = a.vbox(30).apply { clipChildren = false; clipToPadding = false }
    private var mode = 0 // 0 recent, 1 size, 2 name, 3 local packages
    private var apps: List<Local> = emptyList()
    private var updates: Map<String, AppInfo> = emptyMap()
    private var firstTile: View? = null

    val updateCount: Int get() = updates.size

    init {
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        body.addView(FrameLayout(a).apply {
            addView(a.hbox(18).apply {
                gravity = Gravity.BOTTOM
                addView(a.label("我的应用", 52, Ui.INK, W.LIGHT))
                addView(count)
            }, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.BOTTOM))
            addView(a.vbox(10, Gravity.END).apply {
                addView(storeText)
                addView(storeBar, lp(u(360), u(6)))
            }, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.BOTTOM))
        }, lp(-1, -2))

        listOf("最近安装", "占用空间", "名称", "U 盘与本地包").forEachIndexed { i, t ->
            val b = a.label(t, 22, Ui.SUB, W.MED).apply {
                setPadding(u(26), u(10), u(26), u(10)); gravity = Gravity.CENTER
                look(Looks.card(999, 1.07f, 0) { styleSeg() })
                setOnClickListener { mode = i; styleSeg(); render() }
            }
            segButtons += b; seg.addView(b)
        }
        updBtn.setOnClickListener { updateAll() }
        body.addView(FrameLayout(a).apply {
            clipChildren = false; clipToPadding = false; setPadding(0, u(10), u(10), u(10))
            addView(seg, FrameLayout.LayoutParams(-2, -2, Gravity.START))
            addView(updBtn, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
        }, lp(-1, -2).apply { topMargin = u(28) })
        body.addView(grid, lp(-1, -2).apply { topMargin = u(24) })

        // Always-visible safe-zone frosted porcelain pill hint bar: stays razor-sharp even over bright app icons!
        val bottomFade = FrameLayout(a).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Ui.BG, Ui.alpha(Ui.BG, 0xF0), Ui.alpha(Ui.BG, 0))
            )
        }
        root.addView(bottomFade, FrameLayout.LayoutParams(-1, u(132), Gravity.BOTTOM))
        styleSeg()
    }

    private fun styleSeg() {
        segButtons.forEachIndexed { i, b ->
            val on = i == mode
            if (!b.isFocused) {
                b.background = if (on) Ui.round(Ui.PLATE, 999, Ui.BORDER, 1) else null
                b.setTextColor(if (on) Ui.INK else Ui.SUB)
            } else {
                b.setTextColor(Ui.ON_INK)
            }
            b.typeface = if (on || b.isFocused) Ui.bold else Ui.medium
        }
    }

    override fun first(): View? = firstTile ?: segButtons[mode]
    override fun onShow() { load() }

    fun onUsbChanged() {
        if (root.visibility == View.VISIBLE && mode == 3) renderLocal()
    }

    private fun load() {
        val st = StatFs(Environment.getDataDirectory().path)
        val avail = st.availableBytes; val total = st.totalBytes.coerceAtLeast(1L)
        val usedRatio = 1f - avail.toFloat() / total
        val low = avail < 1024L * 1024 * 1024 || usedRatio > 0.85f
        val warn = !low && usedRatio > 0.75f
        storeBar.setFillColor(when { low -> Ui.RED; warn -> Ui.BEE_DEEP; else -> Ui.INK })
        storeBar.set(usedRatio, false)
        storeText.setTextColor(if (low) Ui.RED else Ui.SUB)
        storeText.text = (if (low) "空间紧张 · " else "") + "可用 ${mb(avail)} / 共 ${mb(total)}"

        Async.run({ installed() }) { r ->
            apps = r.getOrDefault(emptyList())
            count.text = "${apps.size} 个 · 长按 OK 管理"
            render()
            checkUpdates()
        }
    }

    private fun installed(): List<Local> {
        val pm = a.packageManager
        val pkgs = linkedSetOf<String>()
        for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(cat), 0).forEach { pkgs += it.activityInfo.packageName }
        }
        pkgs.remove(a.packageName)
        return pkgs.mapNotNull { p ->
            runCatching {
                val pi = pm.getPackageInfo(p, 0); val ai = pi.applicationInfo ?: return@runCatching null
                val system = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 && (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                Local(p, ai.loadLabel(pm).toString(), pi.versionName ?: "", Pm.appSize(ai), ai.sourceDir, pi.lastUpdateTime, system)
            }.getOrNull()
        }.filter { !it.system }
    }

    private fun checkUpdates() {
        val bodyJson = JSONObject()
        apps.forEach { l -> Pm.info(l.pkg)?.let { bodyJson.put(l.pkg, Pm.versionOf(it)) } }
        Async.run({ Api.post("/api/updates", JSONObject().put("installed", bodyJson)) }) { r ->
            r.onSuccess { j ->
                updates = j.optJSONArray("updates").apps().associateBy { it.pkg }
                a.refreshBadges()
                render()
            }
        }
    }

    private fun render() {
        val focusedIndex = a.currentFocus?.let { f -> tiles().indexOf(f) } ?: -1
        renderGrid()
        if (focusedIndex >= 0) (tiles().getOrNull(focusedIndex) ?: tiles().lastOrNull() ?: segButtons[mode]).requestFocus()
    }

    private fun tiles(): List<View> = (0 until grid.childCount).flatMap { r ->
        (grid.getChildAt(r) as? LinearLayout)?.let { row -> (0 until row.childCount).map { row.getChildAt(it) } } ?: emptyList()
    }

    private fun renderGrid() {
        grid.removeAllViews(); firstTile = null
        updBtn.visibility = if (updates.isNotEmpty() && mode != 3) View.VISIBLE else View.GONE
        updBtnText.text = "↻ 全部更新（${updates.size}）"
        if (mode == 3) { renderLocal(); return }
        val sorted = when (mode) {
            1 -> apps.sortedByDescending { it.size }
            2 -> apps.sortedBy { it.label }
            else -> apps.sortedByDescending { it.installedAt }
        }
        if (sorted.isEmpty()) {
            grid.addView(a.label("还没有通过电视安装第三方应用。去「口令」或「装机必备」试试吧", 25, Ui.SUB))
            return
        }
        sorted.chunked(6).forEach { chunk ->
            val row = a.hbox(28).apply { clipChildren = false; clipToPadding = false }
            chunk.forEach { l -> row.addView(tile(l), lp(u(252), u(228))) }
            grid.addView(row)
        }
    }

    private fun relativeDay(ts: Long): String {
        val diff = ((System.currentTimeMillis() - ts) / 86400000L).coerceAtLeast(0)
        return when {
            diff == 0L -> "今天"
            diff == 1L -> "昨天"
            diff < 7L -> "${diff} 天前"
            else -> SimpleDateFormat("M 月 d 日", Locale.CHINA).format(Date(ts))
        }
    }

    private fun tile(l: Local): View {
        val iv = ImageView(a).apply { setImageDrawable(Icons.ofPackage(l.pkg, l.label)); scaleType = ImageView.ScaleType.FIT_CENTER }
        val subText = when (mode) {
            1 -> mb(l.size)
            2 -> if (l.version.isNotEmpty()) "v${l.version}" else ""
            else -> relativeDay(l.installedAt)
        }
        val menuHint = a.label("≡", 20, Ui.TER, W.BOLD).apply {
            gravity = Gravity.CENTER
            background = Ui.round(Ui.FILL, 999)
            alpha = 0f
        }
        val hasUpd = updates.containsKey(l.pkg)
        val t = FrameLayout(a).apply {
            clipChildren = false
            addView(a.vbox(12, Gravity.CENTER_HORIZONTAL).apply {
                gravity = Gravity.CENTER
                addView(iv, lp(u(96), u(96)))
                addView(a.label(l.label, 23, Ui.INK, W.MED).apply { gravity = Gravity.CENTER }, lp(u(220), -2))
                addView(a.label(if (hasUpd) "可更新" else subText, 19, if (hasUpd) Ui.BEE_DEEP else Ui.TER, if (hasUpd) W.BOLD else W.REG).tnum().apply { gravity = Gravity.CENTER })
            }, FrameLayout.LayoutParams(-1, -1))
            if (hasUpd) {
                addView(View(a).apply { background = Ui.oval(Ui.BEE) }, FrameLayout.LayoutParams(u(14), u(14), Gravity.START or Gravity.TOP).apply { topMargin = u(18); leftMargin = u(18) })
            }
            addView(menuHint, FrameLayout.LayoutParams(u(34), u(34), Gravity.END or Gravity.TOP).apply { topMargin = u(14); rightMargin = u(14) })
            look(Looks.card(30, 1.05f) { f -> menuHint.alpha = if (f) 1f else 0f })
            setOnClickListener { ResultOverlay.launch(a, l.pkg, l.label) }
            setOnLongClickListener { menu(l); true }
            setTag(R.id.tag_menu, { menu(l) } as () -> Unit)
        }
        if (firstTile == null) firstTile = t
        return t
    }

    private fun menu(l: Local) { a.open(AppMenu(a, l, updates[l.pkg]) { load() }) }

    private fun updateAll() {
        if (updates.isEmpty()) return
        a.install(updates.values.map { Task(it, null, it.name, "更新到 ${it.versionName}", code = it.code) })
    }

    // ---------------- local packages (USB drives & Download folder, Android 5–14 compatible) ----------------
    private fun hasStorageAccess(): Boolean = when {
        Build.VERSION.SDK_INT >= 30 -> Environment.isExternalStorageManager()
        Build.VERSION.SDK_INT >= 23 -> a.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        else -> true
    }

    private fun requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${a.packageName}"))
            runCatching { a.startActivity(intent) }.onFailure {
                runCatching { a.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                    .onFailure { a.toast("请在系统设置里允许 TVBee 访问所有文件") }
            }
        } else if (Build.VERSION.SDK_INT >= 23) {
            a.requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 7)
        }
    }

    private fun renderLocal() {
        if (!hasStorageAccess()) {
            grid.addView(a.vbox(16).apply {
                setPadding(0, u(16), 0, 0)
                addView(a.label("读取 U 盘和下载目录需要文件访问权限", 28, Ui.INK, W.MED))
                addView(a.label(if (Build.VERSION.SDK_INT >= 30) "Android 11 及以上系统需要在系统设置中允许 TVBee 管理所有文件" else "授权后即可自动发现 U 盘根目录与 TVBee 文件夹里的 .apk 安装包", 22, Ui.SUB))
                val allowBtn = a.label("前往授权", 23, Ui.INK, W.BOLD).apply {
                    setPadding(u(32), u(16), u(32), u(16))
                    look(Looks.primary(999, 1.07f))
                    setOnClickListener { requestStorageAccess() }
                }
                firstTile = allowBtn
                addView(allowBtn, lp().apply { topMargin = u(10) })
            })
            return
        }
        grid.addView(a.hbox(18).apply {
            setPadding(0, u(20), 0, 0)
            addView(HoneycombLoader(a))
            addView(a.label("正在扫描 U 盘和本机下载目录…", 24, Ui.SUB))
        })
        Async.run({ scan() }) { r ->
            if (mode != 3) return@run
            grid.removeAllViews(); firstTile = null
            val list = r.getOrDefault(emptyList())
            a.usbApkCount = list.count { it.fromUsb }
            a.refreshBadges()
            if (list.isEmpty()) {
                grid.addView(a.vbox(10).apply {
                    setPadding(0, u(16), 0, 0)
                    addView(a.label("没有找到 .apk 安装包", 28, Ui.INK, W.MED))
                    addView(a.label("插入 U 盘后会自动检测。请把 .apk 放在 U 盘根目录、TVBee 或 Download 文件夹中", 23, Ui.SUB).apply { maxLines = 2 })
                })
                return@run
            }
            list.chunked(4).forEach { chunk ->
                val row = a.hbox(28).apply { clipChildren = false; clipToPadding = false }
                chunk.forEach { apk -> row.addView(apkCard(apk), lp(u(390), u(204))) }
                grid.addView(row)
            }
        }
    }

    private fun scan(): List<Apk> {
        val roots = mutableListOf<Pair<File, Boolean>>(
            File(Environment.getExternalStorageDirectory(), "Download") to false,
            File(Environment.getExternalStorageDirectory(), "TVBee") to false,
            File(Environment.getExternalStorageDirectory(), "Download/TVBee") to false,
        )
        File("/storage").listFiles()?.filter { it.isDirectory && it.name != "emulated" && it.name != "self" }?.forEach { drive ->
            roots += drive to true
            roots += File(drive, "TVBee") to true
            roots += File(drive, "Download") to true
        }
        val pm = a.packageManager
        val found = mutableListOf<Apk>()
        for ((dir, isUsb) in roots) {
            dir.listFiles()?.filter { it.isFile && it.name.endsWith(".apk", true) }?.take(40)?.forEach { f ->
                val info = pm.getPackageArchiveInfo(f.path, 0) ?: return@forEach
                info.applicationInfo?.let { it.sourceDir = f.path; it.publicSourceDir = f.path }
                val label = info.applicationInfo?.loadLabel(pm)?.toString() ?: f.nameWithoutExtension
                val icon = Icons.ofApkFile(f, label)
                found += Apk(f, label, info.packageName, info.versionName ?: "", Pm.info(info.packageName) != null, isUsb, icon)
            }
        }
        return found.distinctBy { it.file.canonicalPath }.sortedByDescending { it.fromUsb }
    }

    private fun apkCard(apk: Apk): View {
        val iv = ImageView(a).apply { setImageDrawable(apk.icon); scaleType = ImageView.ScaleType.FIT_CENTER }
        val badge = a.label(if (apk.fromUsb) "U 盘" else "本机", 17, if (apk.fromUsb) Ui.INK else Ui.SUB, W.BOLD).apply {
            background = Ui.round(if (apk.fromUsb) Ui.BEE_TINT else Ui.FILL, 999)
            setPadding(u(12), u(3), u(12), u(3))
        }
        val c = a.hbox(18).apply {
            setPadding(u(24), u(22), u(24), u(22))
            addView(iv, lp(u(86), u(86)))
            addView(a.vbox(7).apply {
                addView(a.hbox(10).apply { addView(badge); if (apk.installed) addView(a.label("可覆盖更新", 17, Ui.GREEN, W.MED)) })
                addView(a.label(apk.label, 25, Ui.INK, W.MED))
                addView(a.label("${apk.version.ifEmpty { "本地包" }} · ${mb(apk.file.length())}", 19, Ui.TER).tnum())
            }, lp(0, -2, 1f))
            look(Looks.card(28, 1.055f))
            setOnClickListener {
                a.install(listOf(Task(null, apk.file, apk.label, (if (apk.fromUsb) "U 盘 · " else "本机 · ") + (apk.file.parentFile?.name ?: ""))))
            }
            val openDel = { a.open(LocalApkMenu(a, apk) { renderLocal() }) }
            setOnLongClickListener { openDel(); true }
            setTag(R.id.tag_menu, openDel)
        }
        if (firstTile == null) firstTile = c
        return c
    }
}

/** Modal context menu for an installed app: Open, Update, Export APK to USB/Download, Info, Silent Uninstall. */
class AppMenu(a: MainActivity, private val l: AppsPage.Local, private val update: AppInfo?, private val changed: () -> Unit) : Overlay(a) {
    override val isModal = true
    override val root = FrameLayout(a).apply { setBackgroundColor(Ui.SCRIM) }
    private lateinit var firstItem: View
    private var armed = false

    init {
        val m = a.vbox(6).apply {
            background = Ui.round(Ui.PLATE, 36, Ui.BORDER, 1); setPadding(u(16), u(16), u(16), u(16)); z(Ui.uf(44))
            clipChildren = false; clipToPadding = false
        }
        m.addView(a.hbox(18).apply {
            setPadding(u(20), u(14), u(20), u(18))
            addView(ImageView(a).apply { setImageDrawable(Icons.ofPackage(l.pkg, l.label)) }, lp(u(68), u(68)))
            addView(a.vbox(5).apply {
                addView(a.label(l.label, 27, Ui.INK, W.MED))
                addView(a.label("v${l.version} · ${mb(l.size)} · ${SimpleDateFormat("M 月 d 日", Locale.CHINA).format(Date(l.installedAt))}", 19, Ui.TER).tnum())
            })
        })
        m.addView(View(a).apply { setBackgroundColor(Ui.LINE) }, lp(-1, 1).apply { bottomMargin = u(8) })

        firstItem = item(m, "▶  打开") { a.close(this); ResultOverlay.launch(a, l.pkg, l.label) }
        if (update != null) {
            item(m, "↻  更新应用", "v${update.versionName}", Ui.INK, honey = true) {
                a.close(this)
                a.install(listOf(Task(update, null, update.name, "更新到 ${update.versionName}", code = update.code)))
            }
        }
        item(m, "↗  备份安装包到 U 盘 / 下载") {
            a.close(this)
            exportApk(l)
        }
        item(m, "ⓘ  系统应用详情") {
            a.close(this)
            runCatching { a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${l.pkg}"))) }
                .onFailure { a.toast("这台设备打不开系统应用详情") }
        }

        // Destructive action clearly separated & auto-resets armed state on focus loss
        m.addView(View(a).apply { setBackgroundColor(Ui.LINE) }, lp(-1, 1).apply { topMargin = u(6); bottomMargin = u(6) })
        val uninstallText = a.label("✕  卸载", 24, Ui.RED, W.MED)
        val uninstallRow = a.hbox(12).apply {
            setPadding(u(22), 0, u(22), 0)
            addView(uninstallText, lp(0, -2, 1f))
            look(Looks.danger(20, 0, 1.035f) { f ->
                if (!f && armed) { armed = false; uninstallText.text = "✕  卸载" }
                uninstallText.setTextColor(if (f) Ui.WHITE else Ui.RED)
            })
            setOnClickListener {
                if (!armed) { armed = true; uninstallText.text = "确认卸载 ${l.label}？再按一次"; return@setOnClickListener }
                a.close(this@AppMenu)
                InstallManager.uninstallSilently(l.pkg) { ok ->
                    if (ok) { a.toast("已静默卸载 ${l.label}"); changed() }
                    else runCatching { a.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${l.pkg}"))) }
                }
            }
        }
        m.addView(uninstallRow, lp(-1, u(72)))

        root.addView(m, FrameLayout.LayoutParams(u(500), -2, Gravity.CENTER))
        m.scaleX = 0.94f; m.scaleY = 0.94f
        m.animate().scaleX(1f).scaleY(1f).setDuration(200).start()
    }

    private fun exportApk(l: AppsPage.Local) {
        a.toast("正在导出 ${l.label} 安装包…")
        Async.run({
            val usb = File("/storage").listFiles()?.firstOrNull { it.isDirectory && it.name != "emulated" && it.name != "self" && it.canWrite() }
            val dir = File(usb ?: File(Environment.getExternalStorageDirectory(), "Download"), "TVBee").apply { mkdirs() }
            val safeName = l.label.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val dest = File(dir, "${safeName}_${l.version.ifEmpty { "backup" }}.apk")
            File(l.sourceApk).copyTo(dest, overwrite = true)
            (if (usb != null) "U 盘/TVBee" else "Download/TVBee") + "/${dest.name}"
        }) { r ->
            r.onSuccess { path -> a.toast("已备份到 $path", 4000) }
            r.onFailure { a.toast("导出失败：请先在「U 盘与本地包」允许文件权限") }
        }
    }

    private fun item(parent: LinearLayout, text: String, sub: String? = null, color: Int = Ui.INK, honey: Boolean = false, click: () -> Unit): View {
        val t = a.label(text, 24, color, W.MED)
        val s = sub?.let { a.label(it, 18, Ui.INK, W.BOLD).apply { background = Ui.round(if (honey) Ui.BEE else Ui.FILL, 999); setPadding(u(12), u(4), u(12), u(4)) } }
        val v = a.hbox(12).apply {
            setPadding(u(22), 0, u(22), 0)
            addView(t, lp(0, -2, 1f)); s?.let { addView(it) }
            look(Looks.onWhite(20, 0, 1.035f, t.inverts(color, if (color == Ui.RED) Ui.WHITE else Ui.ON_INK)))
            setOnClickListener { click() }
        }
        parent.addView(v, lp(-1, u(72)))
        return v
    }

    override fun first(): View = firstItem
}

/** Modal context menu for a local/USB APK file: Install or Delete file to free storage. */
class LocalApkMenu(a: MainActivity, private val apk: AppsPage.Apk, private val changed: () -> Unit) : Overlay(a) {
    override val isModal = true
    override val root = FrameLayout(a).apply { setBackgroundColor(Ui.SCRIM) }
    private val firstItem: View
    private var armed = false

    init {
        val m = a.vbox(8).apply {
            background = Ui.round(Ui.PLATE, 34, Ui.BORDER, 1); setPadding(u(18), u(18), u(18), u(18)); z(Ui.uf(42))
            clipChildren = false; clipToPadding = false
        }
        m.addView(a.vbox(4).apply {
            setPadding(u(18), u(10), u(18), u(14))
            addView(a.label(apk.label, 26, Ui.INK, W.MED))
            addView(a.label("${apk.file.name} · ${mb(apk.file.length())}", 19, Ui.TER).tnum())
        })
        val installT = a.label("↓  立即安装", 24, Ui.INK, W.BOLD)
        firstItem = a.hbox().apply {
            setPadding(u(22), 0, u(22), 0); addView(installT)
            look(Looks.primary(20, 1.035f))
            setOnClickListener {
                a.close(this@LocalApkMenu)
                a.install(listOf(Task(null, apk.file, apk.label, if (apk.fromUsb) "U 盘安装包" else "本地安装包")))
            }
        }
        m.addView(firstItem, lp(-1, u(72)))

        val delT = a.label("✕  删除此安装包文件", 23, Ui.RED, W.MED)
        val delRow = a.hbox().apply {
            setPadding(u(22), 0, u(22), 0); addView(delT)
            look(Looks.danger(20, 0, 1.035f) { f ->
                if (!f && armed) { armed = false; delT.text = "✕  删除此安装包文件" }
                delT.setTextColor(if (f) Ui.WHITE else Ui.RED)
            })
            setOnClickListener {
                if (!armed) { armed = true; delT.text = "确认永久删除该文件？再按一次"; return@setOnClickListener }
                val ok = runCatching { apk.file.delete() }.getOrDefault(false)
                a.close(this@LocalApkMenu)
                a.toast(if (ok) "已删除 ${apk.file.name}" else "删除失败，可能为只读 U 盘")
                if (ok) changed()
            }
        }
        m.addView(delRow, lp(-1, u(72)))
        root.addView(m, FrameLayout.LayoutParams(u(480), -2, Gravity.CENTER))
    }

    override fun first(): View = firstItem
}
