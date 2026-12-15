package app.tvbee.overlays

import app.tvbee.ui.z
import app.tvbee.ui.roundClip
import app.tvbee.ui.tz
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.tvbee.MainActivity
import app.tvbee.Overlay
import app.tvbee.install.InstallManager
import app.tvbee.install.Stage
import app.tvbee.install.Task
import app.tvbee.net.AppInfo
import app.tvbee.net.Icons
import app.tvbee.net.Installed
import app.tvbee.net.Pm
import app.tvbee.net.apps
import app.tvbee.ui.CollectionCascadeStackView
import app.tvbee.ui.CollectionFolderIconView
import app.tvbee.ui.Looks
import app.tvbee.ui.TvHorizontalScrollView
import app.tvbee.ui.Ui
import app.tvbee.ui.W
import app.tvbee.ui.WarmCanvasDrawable
import app.tvbee.ui.hbox
import app.tvbee.ui.inverts
import app.tvbee.ui.label
import app.tvbee.ui.look
import app.tvbee.ui.lp
import app.tvbee.ui.mb
import app.tvbee.ui.place
import app.tvbee.ui.tnum
import app.tvbee.ui.u
import app.tvbee.ui.vbox
import app.tvbee.ui.tint
import org.json.JSONObject

/** What a code points to: one app, a collection (with multi-select & horizontal scroll), or a temporary code. */
class ResultOverlay(a: MainActivity, private val j: JSONObject, private val sourceLabel: String = "口令") : Overlay(a) {
    override val root = FrameLayout(a).apply { background = WarmCanvasDrawable(); clipChildren = false }
    private val apps: List<AppInfo> = j.optJSONArray("apps").apps()
    private val type = j.optString("type")
    private val codeStr = j.optString("code")
    private val isCollection = type == "collection"

    private lateinit var primary: LinearLayout
    private lateinit var primaryIcon: TextView
    private lateinit var primaryText: TextView
    private lateinit var primarySub: TextView
    private var selectBtnText: TextView? = null
    private lateinit var shelfSub: TextView

    private var selectMode = false
    private val selectedPkgs = mutableSetOf<String>()
    private val cards = mutableListOf<Triple<AppInfo, LinearLayout, TextView>>()
    private val icons = mutableListOf<Pair<AppInfo, ImageView>>()
    private val iconInstalled = mutableMapOf<ImageView, Boolean>()
    private val listener = { refresh() }

    init {
        root.place(a.label("‹  返回$sourceLabel", 20, Ui.TER), Ui.MX, 74)

        val hero = a.vbox().apply { clipChildren = false; clipToPadding = false }
        val singleApp = apps.singleOrNull()
        val kind = when (type) { "collection" -> "合集"; "temp" -> "临时口令"; else -> "口令" }
        hero.addView(a.label("$kind  $codeStr", 22, Ui.TER, W.MED, 0.08f).tnum())
        hero.addView(a.label(j.optString("name"), 76, Ui.INK, W.LIGHT, -0.01f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END },
            lp(u(1060), -2).apply { topMargin = u(14) })

        val total = apps.sumOf { it.size }
        val upgrade = if (singleApp != null && Pm.state(singleApp) == Installed.OLDER)
            " · 当前 v${Pm.info(singleApp.pkg)?.versionName ?: "旧版"}，可升级" else ""
        val sizeTxt = if (apps.isNotEmpty() && apps.all { it.size > 0 }) mb(total) else null
        val meta = if (isCollection) listOfNotNull("${apps.size} 个应用", sizeTxt, "「${j.optString("creator")}」整理").joinToString(" · ")
        else singleApp?.let { listOfNotNull(it.versionName.takeIf { v -> v.isNotEmpty() }?.let { v -> "v$v" }, it.size.takeIf { z -> z > 0 }?.let { z -> mb(z) }, it.category, it.vendor.takeIf { v -> v.isNotEmpty() }).joinToString(" · ") + upgrade } ?: ""
        hero.addView(a.label(meta, 24, Ui.SUB).tnum(), lp().apply { topMargin = u(20) })

        val blurb = if (isCollection) j.optString("tagline") else singleApp?.desc ?: ""
        if (blurb.isNotEmpty()) {
            hero.addView(a.label(blurb, 24, Ui.SUB).apply {
                maxLines = 2; setLineSpacing(0f, 1.3f)
            }, lp(u(900), -2).apply { topMargin = u(12) })
        }

        val reviewed = apps.all { it.reviewed }
        val trust = a.hbox(10)
        trust.addView(View(a).apply { background = Ui.oval(if (reviewed) Ui.GREEN else Ui.RED) }, lp(u(8), u(8)))
        val allOfficial = apps.isNotEmpty() && apps.all { it.official }
        trust.addView(a.label(when {
            type == "temp" -> "临时口令，未经人工审核"
            singleApp != null && singleApp.official -> "从${singleApp.origin}下载 · 已人工审核 · 安装前核对包名与签名"
            allOfficial -> "全部从各开发者官方渠道下载 · 已人工审核 · 安装前核对包名与签名"
            reviewed -> "已人工审核 · 安装前核对签名"
            else -> "待审核 · 安装前核对完整性与签名"
        }, 20, Ui.SUB))
        // Permissions are only known once the package was read (library apps, or official ones after ingest).
        if (!isCollection && singleApp != null && (!singleApp.official || singleApp.versionCode > 0)) {
            val (permTxt, clean) = Pm.permSummary(singleApp.perms)
            trust.addView(a.label("· $permTxt", 20, if (clean) Ui.TER else Ui.BEE_DEEP))
        }
        hero.addView(trust, lp().apply { topMargin = u(18) })

        val actions = a.hbox(16).apply { clipChildren = false; clipToPadding = false; setPadding(0, u(10), u(30), u(10)) }
        primaryIcon = a.label("", 24, Ui.INK, W.MED).apply { visibility = View.GONE }
        primaryText = a.label("", 25, Ui.INK, W.MED)
        primarySub = a.label("", 21, Ui.alpha(Ui.ON_BEE, 0x99)).tnum()
        primary = a.hbox(12).apply {
            setPadding(u(44), 0, u(44), 0); clipChildren = false
            addView(primaryIcon); addView(primaryText); addView(primarySub)
            look(Looks.primary(999, 1.05f))
            pivotX = 0f
            setOnClickListener { primaryAction() }
        }
        actions.addView(primary, lp(-2, u(76)))

        if (isCollection) {
            val selT = a.label("自选安装", 24, Ui.SUB)
            selectBtnText = selT
            actions.addView(a.hbox().apply {
                setPadding(u(36), 0, u(36), 0); addView(selT)
                look(Looks.card(999, 1.05f, Ui.FILL))
                setOnClickListener { toggleSelectMode() }
            }, lp(-2, u(76)))
        }
        hero.addView(actions, lp().apply { topMargin = u(44) })
        root.place(hero, Ui.MX, Ui.TOP - 50, u(1100))

        // Right: single app shows its icon; collection shows rightward cascading app icons.
        if (isCollection) {
            if (apps.isNotEmpty()) {
                val cascade = CollectionCascadeStackView(a, apps)
                root.addView(
                    a.vbox(12, Gravity.END).apply {
                        clipChildren = false
                        addView(cascade, lp(u(cascade.logicalWidth), u(cascade.logicalHeight)))
                        addView(
                            a.label("共 ${apps.size} 个应用", 22, Ui.TER, W.MED).tnum(),
                            lp().apply { rightMargin = u(10) }
                        )
                    },
                    FrameLayout.LayoutParams(-2, -2, Gravity.END).apply {
                        rightMargin = u(Ui.MX)
                        topMargin = u(Ui.TOP - 24)
                    }
                )
            } else {
                root.addView(
                    CollectionFolderIconView(a, emptyList()),
                    FrameLayout.LayoutParams(u(220), u(220), Gravity.END).apply {
                        rightMargin = u(Ui.MX)
                        topMargin = u(Ui.TOP - 24)
                    }
                )
            }
        } else singleApp?.let { app ->
            val iv = ImageView(a).apply { roundClip(); scaleType = ImageView.ScaleType.FIT_CENTER; background = Ui.round(Ui.ICON_BG, 58) }
            Icons.load(app) { iv.setImageDrawable(it) }
            icons += app to iv
            root.addView(iv, FrameLayout.LayoutParams(u(260), u(260), Gravity.END).apply { rightMargin = u(Ui.MX); topMargin = u(Ui.TOP - 30) })
        }

        val shelfHeader = a.hbox(16).apply {
            addView(a.label(if (isCollection) "合集内容" else "详细信息", 22, Ui.TER, W.MED))
            shelfSub = a.label("", 20, Ui.TER).tnum()
            addView(shelfSub)
        }
        root.place(shelfHeader, Ui.MX, 690, u(1600))

        if (isCollection) {
            val grid = a.hbox(20).apply {
                clipChildren = false; clipToPadding = false
                setPadding(u(Ui.MX - 24), u(16), u(Ui.MX), u(36))
            }
            apps.forEachIndexed { idx, app ->
                grid.addView(card(app, idx + 1, apps.size), lp(u(236), u(236)))
            }
            val hScroll = TvHorizontalScrollView(a, edgePx = Ui.MX).apply { addView(grid) }
            root.place(hScroll, 0, 730, u(1920), u(330))
        } else singleApp?.let { app ->
            val grid = a.hbox(96).apply { clipChildren = false; clipToPadding = false; setPadding(0, u(20), 0, u(24)) }
            val chips = listOf(
                "版本" to app.versionName.ifEmpty { "官方最新版" },
                "大小" to (if (app.size > 0) mb(app.size) else "以官方为准"),
                "系统要求" to (if (app.minSdk > 1) "Android ${Pm.sdkName(app.minSdk)}+" else "安卓电视"),
                "来源" to app.origin.removeSuffix("渠道"),
                "口令" to (app.code ?: codeStr)
            )
            for ((k, v) in chips) grid.addView(a.vbox(10).apply {
                addView(a.label(v, 34, Ui.INK).tnum())
                addView(a.label(k, 20, Ui.TER))
            })
            root.place(grid, Ui.MX, 730, u(1600))
        }

        refresh()
        InstallManager.listen(listener)
    }

    override fun first(): View = primary
    override fun onClosed() { InstallManager.unlisten(listener) }

    override fun onBack(): Boolean {
        if (selectMode) {
            selectMode = false
            selectedPkgs.clear()
            refresh()
            primary.requestFocus()
            return true
        }
        return false
    }

    private fun toggleSelectMode() {
        selectMode = !selectMode
        if (selectMode) {
            selectedPkgs.clear()
            todo().forEach { selectedPkgs += it.pkg }
            refresh()
            cards.firstOrNull()?.second?.requestFocus()
            a.toast("自选模式：按 OK 勾选或取消应用，选好后按上方按钮安装")
        } else {
            selectedPkgs.clear()
            refresh()
        }
    }

    private fun card(app: AppInfo, index: Int, total: Int): LinearLayout {
        val icon = ImageView(a).apply { roundClip(); scaleType = ImageView.ScaleType.FIT_CENTER; background = Ui.round(Ui.ICON_BG, 22) }
        icons += app to icon
        val name = a.label(app.name, 24, Ui.INK, W.MED).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        val size = a.label(if (app.size > 0) "v${app.versionName} · ${mb(app.size)}" else "口令 ${app.code ?: ""} · ${app.vendor.ifEmpty { app.category }}", 18, Ui.TER).tnum()
        val chip = a.label("", 19, Ui.SUB, W.MED)
        val c = a.vbox().apply {
            setPadding(u(24), u(24), u(24), u(22)); clipChildren = false
            addView(icon, lp(u(84), u(84)))
            addView(name, lp().apply { topMargin = u(20) })
            addView(size, lp().apply { topMargin = u(6) })
            addView(View(a), lp(1, 0, 1f))
            addView(chip, lp(-2, -2))
            look(Looks.card(28, 1.05f) { f ->
                if (f) shelfSub.text = "$index / $total" + if (selectMode) " · OK 切换勾选" else " · OK 单独安装或打开"
                else shelfSub.text = ""
            })
            setOnClickListener { cardAction(app) }
        }
        cards += Triple(app, c, chip)
        return c
    }

    private fun stateOf(app: AppInfo): Triple<String, Int, Int> {
        if (selectMode) {
            Pm.compatible(app)?.let { return Triple("不兼容", Ui.RED_SOFT, Ui.RED) }
            val picked = app.pkg in selectedPkgs
            return if (picked) Triple("☑ 已选中", Ui.BEE, Ui.INK) else Triple("☐ 未选择", Ui.FILL, Ui.SUB)
        }
        val t = InstallManager.active().lastOrNull { it.pkg == app.pkg }
        if (t != null && !t.finished) return Triple(if (t.stage == Stage.QUEUED) "排队中" else "${t.stage.label} ${(t.progress * 100).toInt()}%", Ui.BEE_SOFT, Ui.INK)
        Pm.compatible(app)?.let { return Triple("不兼容", Ui.RED_SOFT, Ui.RED) }
        return when (Pm.state(app)) {
            Installed.SAME, Installed.NEWER -> Triple("✓ 已安装", Ui.GREEN_SOFT, Ui.GREEN)
            Installed.OLDER -> Triple("↻ 可更新", Ui.BEE, Ui.INK)
            Installed.NONE -> Triple("待安装", Ui.FILL, Ui.SUB)
        }
    }

    private fun todo(): List<AppInfo> = apps.filter { Pm.compatible(it) == null && Pm.state(it).let { s -> s == Installed.NONE || s == Installed.OLDER } }

    private fun refresh() {
        for ((app, iv) in icons) {
            val inst = Pm.info(app.pkg) != null
            if (iconInstalled[iv] != inst) { iconInstalled[iv] = inst; Icons.load(app) { iv.setImageDrawable(it) } }
        }
        for ((app, _, chip) in cards) {
            val (t, bg, fg) = stateOf(app)
            chip.text = t
            val col = if (fg == Ui.INK) Ui.BEE_DEEP else fg
            chip.tint(col)
        }
        selectBtnText?.text = if (selectMode) "退出自选" else "自选安装"

        val todo = todo()
        val updates = todo.count { Pm.state(it) == Installed.OLDER }
        val single = apps.singleOrNull()
        when {
            single != null && Pm.state(single).let { it == Installed.SAME || it == Installed.NEWER } -> {
                primaryIcon.text = ""; primaryText.text = "打开"; primarySub.text = ""
            }
            single != null && Pm.compatible(single) != null -> {
                primaryIcon.text = "!"; primaryText.text = "无法安装"; primarySub.text = Pm.compatible(single)
            }
            single != null -> {
                primaryIcon.text = if (updates > 0) "↻" else "↓"
                primaryText.text = if (updates > 0) "更新" else "安装"
                primarySub.text = if (single.size > 0) mb(single.size) else ""
            }
            selectMode -> {
                val chosen = apps.filter { it.pkg in selectedPkgs && Pm.compatible(it) == null }
                primaryIcon.text = "↓"
                primaryText.text = if (chosen.isEmpty()) "请先勾选应用" else "安装已选 ${chosen.size} 个"
                primarySub.text = if (chosen.isEmpty() || chosen.any { it.size <= 0 }) "" else mb(chosen.sumOf { it.size })
            }
            todo.isEmpty() -> {
                primaryIcon.text = ""; primaryText.text = "全部已安装"; primarySub.text = ""
            }
            else -> {
                primaryIcon.text = "↓"; primaryText.text = "全部安装"
                primarySub.text = "${todo.size} 个"
            }
        }
    }

    private fun source() = if (isCollection) "来自合集 $codeStr" else "口令 $codeStr"

    private fun primaryAction() {
        val single = apps.singleOrNull()
        if (single != null) { cardAction(single); return }
        if (selectMode) {
            val chosen = apps.filter { it.pkg in selectedPkgs && Pm.compatible(it) == null }
            if (chosen.isEmpty()) { a.toast("请先在下方勾选要安装的应用"); return }
            selectMode = false
            a.install(chosen.map { Task(it, null, it.name, source(), code = codeStr) })
            return
        }
        val todo = todo()
        if (todo.isEmpty()) { a.toast("合集里的应用都已经装好了"); return }
        a.install(todo.map { Task(it, null, it.name, source(), code = codeStr) })
    }

    private fun cardAction(app: AppInfo) {
        Pm.compatible(app)?.let { a.toast(it); return }
        if (selectMode) {
            if (!selectedPkgs.remove(app.pkg)) selectedPkgs.add(app.pkg)
            refresh()
            return
        }
        when (Pm.state(app)) {
            Installed.SAME, Installed.NEWER -> launch(a, app.pkg, app.name)
            else -> a.install(listOf(Task(app, null, app.name, source(), code = codeStr)))
        }
    }

    companion object {
        fun launch(a: MainActivity, pkg: String, name: String) {
            val pm = a.packageManager
            val i: Intent? = (if (android.os.Build.VERSION.SDK_INT >= 21) pm.getLeanbackLaunchIntentForPackage(pkg) else null) ?: pm.getLaunchIntentForPackage(pkg)
            if (i == null) { a.toast("$name 没有可以打开的界面"); return }
            try { a.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { a.toast("打不开 $name") }
        }
    }
}
