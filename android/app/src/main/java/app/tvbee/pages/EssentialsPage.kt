package app.tvbee.pages

import app.tvbee.ui.roundClip
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.tvbee.MainActivity
import app.tvbee.Page
import app.tvbee.net.Api
import app.tvbee.net.AppInfo
import app.tvbee.net.Async
import app.tvbee.net.Icons
import app.tvbee.net.Installed
import app.tvbee.net.Pm
import app.tvbee.net.apps
import app.tvbee.net.objects
import app.tvbee.overlays.ResultOverlay
import app.tvbee.ui.HoneycombLoader
import app.tvbee.ui.Looks
import app.tvbee.ui.TvHorizontalScrollView
import app.tvbee.ui.TvScrollView
import app.tvbee.ui.Ui
import app.tvbee.ui.W
import app.tvbee.ui.hbox
import app.tvbee.ui.label
import app.tvbee.ui.look
import app.tvbee.ui.lp
import app.tvbee.ui.mb
import app.tvbee.ui.tint
import app.tvbee.ui.tnum
import app.tvbee.ui.u
import app.tvbee.ui.vbox
import org.json.JSONObject

/**
 * The shop window. Top to bottom: this week's featured collection as one big block, scene collections
 * ("for parents", "for kids"…), the most-installed apps ranked, then every category. Every tile shows its
 * code, because the code is what people share; every app says where its package comes from.
 */
class EssentialsPage(a: MainActivity) : Page(a) {
    override val root = FrameLayout(a).apply { clipChildren = false }
    private val body = a.vbox().apply {
        clipChildren = false; clipToPadding = false
        setPadding(u(Ui.MX), u(206), u(Ui.MX), u(120))
    }
    private val scroll = TvScrollView(a, topSafePx = 248, bottomSafePx = 100).apply { isFillViewport = true; addView(body) }
    private var firstCard: View? = null
    private var loaded = false

    private enum class RowKind { HERO, SHELF, GRID }
    private class FocusRow(val kind: RowKind, val items: List<View>, var lastCol: Int = 0)
    private val focusRows = mutableListOf<FocusRow>()
    private val posOf = mutableMapOf<View, Pair<Int, Int>>()
    private var preferredGridCol: Int? = null

    private val appBadges = mutableListOf<Pair<AppInfo, TextView>>()
    private val colBadges = mutableListOf<Pair<List<AppInfo>, TextView>>()

    companion object {
        const val COLS = 4; const val GAP = 24
        const val CARD_W = (1600 - GAP * (COLS - 1)) / COLS   // 382
    }

    init {
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        showLoading()
    }

    private fun showLoading() {
        body.removeAllViews()
        body.addView(a.hbox(20).apply {
            setPadding(0, u(40), 0, 0)
            addView(HoneycombLoader(a))
            addView(a.label("正在加载精选应用…", 26, Ui.SUB, W.MED))
        })
    }

    override fun first(): View? = firstCard
    override fun onShow() { if (!loaded) load() else refreshStates() }

    private fun registerRow(kind: RowKind, items: List<View>) {
        if (items.isEmpty()) return
        val r = focusRows.size
        focusRows += FocusRow(kind, items)
        items.forEachIndexed { c, v -> posOf[v] = r to c }
    }

    private fun screenBoundsX(v: View): Pair<Int, Int> {
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return loc[0] to (loc[0] + v.width)
    }

    private fun pickVerticalCol(fromRow: FocusRow, fromCol: Int, toRow: FocusRow): Int {
        if (toRow.kind == RowKind.HERO || toRow.items.size <= 1) return 0
        if (fromRow.kind == RowKind.HERO) {
            preferredGridCol = null
            return toRow.lastCol.coerceIn(0, toRow.items.lastIndex)
        }
        if (fromRow.kind == RowKind.GRID && toRow.kind == RowKind.GRID) {
            val anchor = preferredGridCol ?: fromCol
            preferredGridCol = anchor
            return anchor.coerceIn(0, toRow.items.lastIndex)
        }
        // Shelf <-> Shelf or Shelf <-> Grid: align vertically by on-screen visual X center.
        preferredGridCol = null
        val (fl, fr) = screenBoundsX(fromRow.items[fromCol])
        val srcCx = (fl + fr) / 2
        val minVis = u(80)
        val maxVis = u(1840)
        var bestVisible = -1
        var bestVisibleDist = Int.MAX_VALUE
        var bestAny = -1
        var bestAnyDist = Int.MAX_VALUE
        toRow.items.forEachIndexed { i, v ->
            val (l, r) = screenBoundsX(v)
            if (r <= l) return@forEachIndexed
            val cx = (l + r) / 2
            val dist = kotlin.math.abs(cx - srcCx)
            if (dist < bestAnyDist) { bestAnyDist = dist; bestAny = i }
            val mostlyVisible = r > minVis && l < maxVis && cx in minVis..maxVis
            if (mostlyVisible && dist < bestVisibleDist) { bestVisibleDist = dist; bestVisible = i }
        }
        return when {
            bestVisible >= 0 -> bestVisible
            bestAny >= 0 -> bestAny
            else -> toRow.lastCol.coerceIn(0, toRow.items.lastIndex)
        }
    }

    override fun onKey(keyCode: Int, e: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT &&
            keyCode != KeyEvent.KEYCODE_DPAD_RIGHT &&
            keyCode != KeyEvent.KEYCODE_DPAD_UP &&
            keyCode != KeyEvent.KEYCODE_DPAD_DOWN
        ) return false
        val f = a.currentFocus ?: return false
        val (r, c) = posOf[f] ?: return false
        val row = focusRows.getOrNull(r) ?: return false
        row.lastCol = c

        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                preferredGridCol = null
                if (c > 0) {
                    row.lastCol = c - 1
                    row.items[c - 1].requestFocus()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                preferredGridCol = null
                if (c < row.items.lastIndex) {
                    row.lastCol = c + 1
                    row.items[c + 1].requestFocus()
                }
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (r == 0) {
                    preferredGridCol = null
                    a.focusTab()
                    return true
                }
                val targetRow = focusRows[r - 1]
                val targetCol = pickVerticalCol(row, c, targetRow)
                targetRow.lastCol = targetCol
                targetRow.items[targetCol].requestFocus()
                if (r - 1 == 0) scroll.post { scroll.glideTo(0) }
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (r < focusRows.lastIndex) {
                    val targetRow = focusRows[r + 1]
                    val targetCol = pickVerticalCol(row, c, targetRow)
                    targetRow.lastCol = targetCol
                    targetRow.items[targetCol].requestFocus()
                }
                return true
            }
        }
        return false
    }

    private fun load() {
        showLoading()
        Async.run({ Api.get("/api/featured") }) { r ->
            r.onSuccess { loaded = true; render(it) }
            r.onFailure { e ->
                body.removeAllViews(); focusRows.clear(); posOf.clear(); preferredGridCol = null; firstCard = null
                body.addView(a.label(e.message ?: "加载失败", 30, Ui.INK, W.MED))
                body.addView(a.label("请检查网络连接后重试", 22, Ui.SUB), lp().apply { topMargin = u(10) })
                val retry = a.label("重新加载", 23, Ui.INK, W.MED).apply {
                    setPadding(u(30), u(15), u(30), u(15))
                    look(Looks.primary(999, 1.07f))
                    setOnClickListener { load() }
                }
                firstCard = retry
                registerRow(RowKind.HERO, listOf(retry))
                body.addView(retry, lp().apply { topMargin = u(26) })
            }
        }
    }

    private fun icon(app: AppInfo, size: Int, radius: Int): ImageView = ImageView(a).apply {
        roundClip(); scaleType = ImageView.ScaleType.FIT_CENTER; background = Ui.round(Ui.ICON_BG, radius)
        Icons.load(app) { setImageDrawable(it) }
        layoutParams = lp(u(size), u(size))
    }

    private fun sectionHead(title: String, note: String, top: Int = 52) = body.addView(a.hbox(16).apply {
        gravity = Gravity.BOTTOM
        addView(a.label(title, 28, Ui.INK, W.MED))
        addView(a.label(note, 21, Ui.TER))
    }, lp().apply { topMargin = u(top) })

    private fun shelf(row: LinearLayout) {
        val h = TvHorizontalScrollView(a, edgePx = Ui.MX).apply { addView(row) }
        body.addView(h, lp(u(1920), -2).apply { leftMargin = -u(Ui.MX); rightMargin = -u(Ui.MX) })
    }

    private fun shelfRow(gap: Int) = a.hbox(gap).apply {
        clipChildren = false; clipToPadding = false
        setPadding(u(Ui.MX), u(24), u(Ui.MX), u(30))
    }

    private fun render(j: JSONObject) {
        body.removeAllViews(); appBadges.clear(); colBadges.clear()
        focusRows.clear(); posOf.clear(); preferredGridCol = null; firstCard = null

        body.addView(a.hbox(22).apply {
            gravity = Gravity.BOTTOM
            addView(a.label("装机必备", 52, Ui.INK, W.LIGHT))
            addView(a.label("官方渠道下载 · 人工审核 · 每个应用都有口令", 22, Ui.TER))
        })

        j.optJSONObject("hero")?.let { hero(it) }

        // Scene collections: one code installs a whole set.
        val heroCode = j.optJSONObject("hero")?.optString("code")
        val scenes = j.optJSONArray("collections").objects().filter { it.optString("code") != heroCode }
        if (scenes.isNotEmpty()) {
            sectionHead("场景合集", "一个口令装好一整套")
            val row = shelfRow(28)
            val cards = mutableListOf<View>()
            for (c in scenes) {
                val card = sceneCard(c)
                cards += card
                row.addView(card, lp(u(520), -2))
            }
            registerRow(RowKind.SHELF, cards)
            shelf(row)
        }

        // Ranking: most installed through TVBee; the editors' order breaks ties.
        val rank = j.optJSONArray("rank").objects()
        if (rank.isNotEmpty()) {
            sectionHead("热门榜", "按 TVBee 用户的实际安装排序", 34)
            val row = shelfRow(22)
            val cards = mutableListOf<View>()
            rank.forEachIndexed { i, r ->
                val app = r.optJSONArray("apps").apps().firstOrNull() ?: return@forEachIndexed
                val card = rankCard(i + 1, app)
                cards += card
                row.addView(card, lp(u(386), u(150)))
            }
            registerRow(RowKind.SHELF, cards)
            shelf(row)
        }

        for (s in j.optJSONArray("sections").objects()) {
            val list = s.optJSONArray("apps").apps()
            sectionHead(s.optString("title"), "${list.size} 个", 34)
            var row = gridRow()
            var rowCards = mutableListOf<View>()
            list.forEachIndexed { i, app ->
                val card = appCard(app)
                rowCards += card
                row.addView(card, lp(u(CARD_W), u(250)))
                if ((i + 1) % COLS == 0 && i != list.lastIndex) {
                    registerRow(RowKind.GRID, rowCards)
                    body.addView(row)
                    row = gridRow()
                    rowCards = mutableListOf()
                }
            }
            registerRow(RowKind.GRID, rowCards)
            body.addView(row)
        }
        refreshStates()
    }

    private fun gridRow() = a.hbox(GAP).apply { clipChildren = false; clipToPadding = false; setPadding(0, u(18), 0, u(6)) }

    /** The featured collection: a honey-washed block with the code large enough to read from the sofa. */
    private fun hero(c: JSONObject) {
        val list = c.optJSONArray("apps").apps()
        val chip = a.label("", 21, Ui.INK, W.MED).tnum()
        colBadges += list to chip
        val icons = a.vbox(16).apply {
            list.take(8).chunked(4).forEach { line ->
                addView(a.hbox(16).apply { line.forEach { app -> addView(icon(app, 92, 24)) } })
            }
        }
        val card = a.hbox(0).apply {
            setPadding(u(56), u(48), u(56), u(48)); clipChildren = false
            addView(a.vbox(0).apply {
                addView(a.hbox(14).apply {
                    addView(a.label("本周推荐", 21, Ui.ON_BEE, W.MED).apply { background = Ui.round(Ui.BEE, 999); setPadding(u(16), u(6), u(16), u(6)) })
                    addView(a.label("口令", 22, Ui.SUB))
                    addView(a.label(c.optString("code"), 30, Ui.INK, W.BOLD, 0.16f).tnum())
                })
                addView(a.label(c.optString("name"), 58, Ui.INK, W.MED), lp().apply { topMargin = u(22) })
                addView(a.label(c.optString("tagline").ifEmpty { "${list.size} 个应用，一次装好" }, 25, Ui.SUB).apply { maxLines = 2; ellipsize = null; setLineSpacing(0f, 1.25f) },
                    lp(u(760), -2).apply { topMargin = u(12) })
                addView(a.hbox(20).apply {
                    addView(a.label("${list.size} 个应用 · ${totalSize(list)} · ${c.optString("creator")}整理", 21, Ui.TER).tnum())
                    addView(chip)
                }, lp().apply { topMargin = u(30) })
            }, lp(0, -2, 1f))
            addView(icons)
            look(app.tvbee.ui.Look({ Ui.round(Ui.HONEY_PLATE, 40) }, { Ui.round(Ui.INK, 40) }, 1.018f, 10))
            setOnClickListener { open(c.optString("code")) }
        }
        firstCard = card
        registerRow(RowKind.HERO, listOf(card))
        body.addView(card, lp(-1, -2).apply { topMargin = u(34) })
    }

    private fun totalSize(list: List<AppInfo>): String {
        val known = list.filter { it.size > 0 }
        return if (known.size == list.size && known.isNotEmpty()) mb(known.sumOf { it.size }) else "官方渠道"
    }

    private fun sceneCard(c: JSONObject): View {
        val list = c.optJSONArray("apps").apps()
        val chip = a.label("", 19, Ui.SUB, W.MED).tnum()
        colBadges += list to chip
        return a.vbox(0).apply {
            setPadding(u(32), u(28), u(32), u(26))
            addView(FrameLayout(a).apply {
                addView(a.label(c.optString("code"), 24, Ui.INK, W.BOLD, 0.14f).tnum(), FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL))
                addView(chip, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
            }, lp(-1, -2))
            addView(a.label(c.optString("name"), 34, Ui.INK, W.MED), lp().apply { topMargin = u(14) })
            addView(a.label(c.optString("tagline").ifEmpty { "由「${c.optString("creator")}」整理" }, 20, Ui.SUB), lp(-1, -2).apply { topMargin = u(6) })
            addView(a.hbox(12).apply {
                list.take(5).forEach { addView(icon(it, 64, 18)) }
                if (list.size > 5) addView(a.label("+${list.size - 5}", 20, Ui.SUB, W.BOLD).tnum().apply {
                    gravity = Gravity.CENTER; background = Ui.round(Ui.FILL, 18)
                }, lp(u(64), u(64)))
            }, lp().apply { topMargin = u(22) })
            look(Looks.card(32, 1.032f))
            setOnClickListener { open(c.optString("code")) }
            if (firstCard == null) firstCard = this
        }
    }

    private fun rankCard(n: Int, app: AppInfo): View = a.hbox(16).apply {
        setPadding(u(20), u(20), u(24), u(20))
        addView(a.label("$n", if (n >= 10) 42 else 50, if (n <= 3) Ui.BEE_DEEP else Ui.TER, W.BOLD).tnum().apply { gravity = Gravity.CENTER; ellipsize = null }, lp(u(64), -2))
        addView(icon(app, 76, 20))
        addView(a.vbox(4).apply {
            addView(a.label(app.name, 24, Ui.INK, W.MED))
            addView(a.label("口令 ${app.code}", 20, Ui.SUB, W.MED, 0.06f).tnum())
        }, lp(0, -2, 1f))
        look(Looks.card(26, 1.035f))
        setOnClickListener { app.code?.let { open(it) } }
    }

    private fun appCard(app: AppInfo): View {
        val status = a.label("", 19, Ui.TER).tnum()
        appBadges += app to status
        val hint = a.label("OK 查看", 19, Ui.BEE_DEEP, W.MED).apply { alpha = 0f }
        return a.vbox().apply {
            setPadding(u(26), u(24), u(26), u(22))
            addView(a.hbox(18).apply {
                addView(icon(app, 84, 22))
                addView(a.vbox(6).apply {
                    addView(a.label(app.name, 26, Ui.INK, W.MED))
                    addView(a.label("口令 ${app.code}", 21, Ui.SUB, W.MED, 0.06f).tnum())
                }, lp(0, -2, 1f))
            })
            addView(a.label(app.desc.ifEmpty { "已通过人工审核的电视端应用" }, 21, Ui.SUB).apply {
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1.24f)
            }, lp(-1, -2).apply { topMargin = u(16) })
            addView(View(a), lp(1, 0, 1f))
            addView(FrameLayout(a).apply {
                addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL))
                addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
            }, lp(-1, u(30)))
            look(Looks.card(30, 1.035f) { f -> hint.alpha = if (f) 1f else 0f })
            setOnClickListener { app.code?.let { open(it) } }
            if (firstCard == null) firstCard = this
        }
    }

    private fun refreshStates() {
        for ((list, chip) in colBadges) {
            val done = list.count { Pm.state(it).let { s -> s == Installed.SAME || s == Installed.NEWER } }
            when {
                done == list.size && list.isNotEmpty() -> { chip.text = "✓ 已全部安装"; chip.tint(Ui.GREEN) }
                done > 0 -> { chip.text = "已装 $done / ${list.size}"; chip.tint(Ui.SUB) }
                else -> { chip.text = "一键全装"; chip.tint(Ui.BEE_DEEP) }
            }
        }
        for ((app, status) in appBadges) {
            when (Pm.state(app)) {
                Installed.SAME, Installed.NEWER -> { status.text = "✓ 已安装"; status.tint(Ui.GREEN) }
                Installed.OLDER -> { status.text = "↻ 可更新"; status.tint(Ui.BEE_DEEP) }
                Installed.NONE -> { status.text = app.origin; status.tint(Ui.TER) }
            }
        }
    }

    private fun open(code: String) {
        Async.run({ Api.get("/api/code/$code") }) { r ->
            r.onSuccess { a.open(ResultOverlay(a, it, "装机必备")) }
            r.onFailure { a.toast(it.message ?: "打开失败") }
        }
    }
}
