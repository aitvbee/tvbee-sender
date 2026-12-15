package app.tvbee.pages

import app.tvbee.ui.z
import app.tvbee.ui.roundClip
import app.tvbee.ui.tz
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import app.tvbee.MainActivity
import app.tvbee.Page
import app.tvbee.net.Api
import app.tvbee.net.AppInfo
import app.tvbee.net.apps
import app.tvbee.net.Async
import app.tvbee.net.Icons
import app.tvbee.net.Installed
import app.tvbee.net.Pm
import app.tvbee.net.Prefs
import app.tvbee.net.objects
import app.tvbee.overlays.ResultOverlay
import app.tvbee.ui.CollectionFolderIconView
import app.tvbee.ui.HoneycombLoader
import app.tvbee.ui.Looks
import app.tvbee.ui.TvScrollView
import app.tvbee.ui.Ui
import app.tvbee.ui.W
import app.tvbee.ui.hbox
import app.tvbee.ui.hintBar
import app.tvbee.ui.label
import app.tvbee.ui.look
import app.tvbee.ui.lookKey
import app.tvbee.ui.lp
import app.tvbee.ui.place
import app.tvbee.ui.tnum
import app.tvbee.ui.u
import app.tvbee.ui.vbox
import org.json.JSONObject
import java.net.URLEncoder

class SearchPage(a: MainActivity) : Page(a) {
    override val root = FrameLayout(a).apply { clipChildren = false }
    private val q = StringBuilder()
    private val typed = a.label("", 44, Ui.INK, W.MED, 0.08f)
    private val placeholder = a.label("拼音首字母或全拼", 32, Ui.TER, W.REG)
    private val keys = mutableMapOf<String, TextView>()
    private val keyRows = mutableListOf<List<TextView>>()
    private val recent = a.hbox(12).apply { clipChildren = false; clipToPadding = false }
    private val head = a.label("", 44, Ui.INK, W.LIGHT)
    private val headSub = a.label("", 21, Ui.TER).tnum()
    private val list = a.vbox(18).apply {
        clipChildren = false; clipToPadding = false
        setPadding(u(12), u(12), u(16), u(40))
    }
    private val resultScroll = TvScrollView(a, topSafePx = 36, bottomSafePx = 64).apply { addView(list) }
    private val resultRows = mutableListOf<View>()
    private var hotItems: List<JSONObject> = emptyList()
    private val colAppsByCode = mutableMapOf<String, List<AppInfo>>()
    private var seq = 0
    private var lastTyped = "A"
    private var lastRightEdgeKey: View? = null
    private var pending: Runnable? = null

    init {
        val panel = a.vbox(22).apply {
            background = Ui.round(Ui.GLASS, 44, Ui.BORDER, 1)
            setPadding(u(32), u(32), u(32), u(30))
            clipChildren = false; clipToPadding = false
            z(Ui.uf(4))
        }
        val caret = View(a).apply { background = Ui.round(Ui.BEE, 2) }
        ObjectAnimator.ofFloat(caret, View.ALPHA, 1f, 1f, 0f, 0f).apply {
            duration = 1050; repeatCount = ValueAnimator.INFINITE; start()
        }
        panel.addView(a.hbox(16).apply {
            background = Ui.round(Ui.PLATE, 24); setPadding(u(24), 0, u(24), 0)
            addView(a.label("⌕", 34, Ui.TER))
            addView(FrameLayout(a).apply {
                addView(typed, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL))
                addView(placeholder, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_VERTICAL))
            })
            addView(caret, lp(u(4), u(46)))
        }, lp(-1, u(90)))
        panel.addView(a.label("首字母或全拼，例如 ystjg、yunshiting；分类如 ys、tp", 20, Ui.TER))

        val letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        var row = a.hbox(11).apply { clipChildren = false }
        var rowKeys = mutableListOf<TextView>()
        val grid = a.vbox(11).apply { clipChildren = false }
        letters.forEach { ch ->
            val s = ch.toString()
            val k = key(s) { type(s) }
            keys[s] = k; rowKeys += k
            row.addView(k, lp(0, u(70), 1f))
            if (row.childCount == 6) {
                grid.addView(row, lp(-1, -2)); keyRows += rowKeys
                row = a.hbox(11).apply { clipChildren = false }; rowKeys = mutableListOf()
            }
        }
        val delBtn = key("删除") { erase() }
        val clrBtn = key("清空") { clear() }
        rowKeys += delBtn; rowKeys += clrBtn
        row.addView(delBtn, lp(0, u(70), 2f))
        row.addView(clrBtn, lp(0, u(70), 2f))
        grid.addView(row, lp(-1, -2)); keyRows += rowKeys

        panel.addView(grid, lp(-1, -2))
        panel.addView(recent, lp(-1, -2))
        root.place(panel, Ui.MX - 32, 200, u(646))

        val res = a.vbox().apply { clipChildren = false; clipToPadding = false }
        res.addView(a.hbox(20).apply {
            gravity = Gravity.BOTTOM
            setPadding(u(12), 0, u(16), 0)
            addView(head); addView(headSub)
        })
        res.addView(resultScroll, lp(-1, u(690)).apply { topMargin = u(20) })
        root.place(res, 860, 200, u(1920 - Ui.MX - 860))

        root.addView(
            a.hintBar("← →" to "键盘与结果切换", "返回" to "删除字母"),
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM).apply { leftMargin = u(Ui.MX); bottomMargin = u(56) }
        )
        renderQuery(); empty()
    }

    private fun key(text: String, click: () -> Unit) = a.label(text, if (text.length > 1) 23 else 27, Ui.INK, W.MED).apply {
        gravity = Gravity.CENTER
        lookKey(18, 0, Ui.SUB, 1.12f)
        setOnClickListener { click() }
    }

    override fun first(): View? = keys[lastTyped] ?: keys["A"]

    override fun onShow() {
        renderRecent()
        if (hotItems.isEmpty()) loadHot()
    }

    private fun isInside(v: View?, parent: View): Boolean {
        var cur: Any? = v
        while (cur is View) { if (cur === parent) return true; cur = cur.parent }
        return false
    }

    override fun onBack(): Boolean {
        val f = a.currentFocus
        if (isInside(f, resultScroll)) {
            first()?.requestFocus()
            return true
        }
        if (q.isNotEmpty()) {
            erase()
            return true
        }
        return false
    }

    override fun onKey(keyCode: Int, e: KeyEvent): Boolean {
        val f = a.currentFocus
        // Smooth focus transition between keypad and results list, preserving lastTyped key!
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && isInside(f, resultScroll)) {
            val target = lastRightEdgeKey?.takeIf { it.isShown } ?: keyRows.firstOrNull()?.lastOrNull() ?: first()
            lastRightEdgeKey = null
            target?.requestFocus()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            for (r in keyRows) {
                if (f === r.last()) {
                    val target = resultRows.firstOrNull()?.takeIf { it.isShown && it.isFocusable }
                    if (target != null) {
                        lastRightEdgeKey = f
                        target.requestFocus()
                    }
                    return true
                }
            }
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            for (r in keyRows) {
                if (f === r.first()) { r.last().requestFocus(); return true }
            }
        }
        if (keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
            type(('A' + (keyCode - KeyEvent.KEYCODE_A)).toString())
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_DEL) { erase(); return true }
        return false
    }

    private fun type(ch: String) { if (q.length >= 12) return; q.append(ch.lowercase()); lastTyped = ch; renderQuery(); schedule() }
    private fun erase() { if (q.isEmpty()) return; q.setLength(q.length - 1); renderQuery(); schedule() }
    private fun clear() { q.setLength(0); renderQuery(); schedule() }

    private fun renderQuery() {
        typed.text = q.toString().uppercase()
        placeholder.visibility = if (q.isEmpty()) View.VISIBLE else View.GONE
        keys.forEach { (k, v) ->
            if (!v.isFocused) {
                val active = k == lastTyped && q.isNotEmpty()
                v.background = if (active) Ui.round(Ui.FILL, 18) else null
                v.setTextColor(if (active) Ui.BEE_DEEP else Ui.SUB)
            }
        }
    }

    private fun schedule() {
        Async.cancel(pending)
        pending = Async.later(160) { search() }
    }

    private fun loadHot() {
        Async.run({ Api.get("/api/featured") }) { r ->
            r.onSuccess { j ->
                for (c in j.optJSONArray("collections").objects()) {
                    val code = c.optString("code")
                    val list = c.optJSONArray("apps").apps()
                    if (code.isNotEmpty() && list.isNotEmpty()) colAppsByCode[code] = list
                }
                hotItems = j.optJSONArray("hot").objects().take(6)
                if (q.isEmpty()) empty()
            }
        }
    }

    private fun renderRecent() {
        recent.removeAllViews()
        val items = Prefs.recentQueries
        if (items.isEmpty()) return
        recent.addView(a.label("最近", 20, Ui.TER, W.MED))
        for (r in items.take(4)) {
            val t = a.label(r.uppercase(), 20, Ui.INK, W.MED, 0.06f).apply {
                setPadding(u(16), u(8), u(16), u(8))
                lookKey(12, Ui.BEE_TINT, Ui.INK, 1.09f)
                setOnClickListener { q.setLength(0); q.append(r); renderQuery(); search() }
            }
            recent.addView(t)
        }
    }

    private fun empty() {
        head.text = "按拼音找口令"
        headSub.text = "忘了口令也能直接装"
        list.removeAllViews(); resultRows.clear()
        if (hotItems.isEmpty()) {
            list.addView(a.label("输入应用名的拼音首字母，例如 YSTJG 找「云视听极光」，YS 看全部影视应用", 25, Ui.SUB).apply { maxLines = 2 })
            return
        }
        list.addView(a.label("大家都在找 · 按 → 可直接选择", 22, Ui.TER, W.MED))
        hotItems.chunked(2).forEach { pair ->
            val r = a.hbox(18).apply { clipChildren = false; clipToPadding = false }
            pair.forEach { h ->
                val c = h.optString("code"); val name = h.optString("name"); val isCol = h.optString("kind") == "collection"
                val rawApps = h.optJSONArray("apps").apps()
                val cachedCol = colAppsByCode[c]
                val apps = if (isCol && cachedCol != null && cachedCol.size > rawApps.size) cachedCol else rawApps
                val iconView: View = if (isCol) {
                    CollectionFolderIconView(a, apps)
                } else {
                    ImageView(a).apply {
                        roundClip()
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        background = Ui.round(Ui.ICON_BG, 14)
                        apps.firstOrNull()?.let { app -> Icons.load(app) { setImageDrawable(it) } }
                    }
                }
                val card = a.hbox(16).apply {
                    setPadding(u(22), u(20), u(22), u(20))
                    addView(iconView, lp(u(52), u(52)))
                    addView(a.vbox(4).apply {
                        addView(a.label(name, 26, Ui.INK, W.MED))
                        addView(a.hbox(10).apply {
                            addView(a.label(c, 18, Ui.INK, W.BOLD, 0.08f).tnum().apply {
                                background = Ui.round(Ui.FILL, 8)
                                setPadding(u(9), u(2), u(9), u(2))
                            })
                            addView(a.label(if (isCol) "精选合集" else "热门应用", 19, Ui.TER))
                        })
                    }, lp(0, -2, 1f))
                    addView(a.label("›", 34, Ui.TER, W.LIGHT))
                    look(Looks.card(26, 1.04f))
                    setOnClickListener { lookup(c) }
                }
                resultRows += card
                r.addView(card, lp(0, -2, 1f))
            }
            if (pair.size == 1) r.addView(View(a), lp(0, 1, 1f))
            list.addView(r, lp(-1, -2))
        }
    }

    private fun search() {
        val query = q.toString()
        if (query.isEmpty()) { empty(); return }
        val s = ++seq
        list.removeAllViews(); resultRows.clear()
        list.addView(a.hbox(18).apply {
            setPadding(u(6), u(24), 0, 0)
            addView(HoneycombLoader(a))
            addView(a.label("正在搜索「${query.uppercase()}」…", 24, Ui.SUB))
        })
        Async.run({ Api.get("/api/search?q=" + URLEncoder.encode(query, "UTF-8")) }) { r ->
            if (s != seq) return@run
            r.onSuccess { j -> show(query, j) }
            r.onFailure { e -> head.text = "搜索失败"; headSub.text = e.message ?: ""; list.removeAllViews(); resultRows.clear() }
        }
    }

    private fun show(query: String, j: JSONObject) {
        val results = j.optJSONArray("results").objects()
        val cols = j.optJSONArray("collections").objects()
        val named = cols.filter { it.optBoolean("matched") }
        head.text = "“${query.uppercase()}” 的结果"
        headSub.text = listOfNotNull(named.size.takeIf { it > 0 }?.let { "$it 个合集" }, results.size.takeIf { it > 0 }?.let { "$it 个应用" }).joinToString(" · ")
        list.removeAllViews(); resultRows.clear()
        resultScroll.scrollTo(0, 0)
        if (results.isEmpty() && named.isEmpty()) {
            list.addView(a.vbox(12).apply {
                setPadding(u(8), u(18), 0, 0)
                addView(a.label("没有找到匹配的应用", 28, Ui.INK, W.MED))
                addView(a.label("试试少输入几个字母，或输入分类的首字母，如 YS（影视）、TP（投屏）", 23, Ui.SUB))
            })
            return
        }
        // A collection whose name matches comes first: one code then installs the whole set.
        for (c in named) addCollection(c, null)
        results.forEachIndexed { idx, o ->
            val r = row(o, query, idx + 1, results.size)
            resultRows += r
            list.addView(r, lp(-1, u(136)))
        }
        if (named.isEmpty()) cols.firstOrNull()?.let { c -> addCollection(c, results.first().optString("name")) }
    }

    private fun addCollection(c: JSONObject, containing: String?) {
        val t = a.label("", 22, Ui.INK).apply {
            maxLines = 2
            text = SpannableStringBuilder(if (containing != null) "$containing 也收录在合集 " else "合集 ").apply {
                val st = length; append(" ${c.optString("code")} ")
                setSpan(BackgroundColorSpan(Ui.BEE_SOFT), st, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(" ${c.optString("name")}，一次装好 ${c.optInt("count")} 个应用")
            }
        }
        val colCode = c.optString("code")
        val rawColApps = c.optJSONArray("apps").apps()
        val cachedCol = colAppsByCode[colCode]
        val colApps = if (cachedCol != null && cachedCol.size > rawColApps.size) cachedCol else rawColApps
        val banner = a.hbox(20).apply {
            setPadding(u(24), u(20), u(28), u(20))
            addView(CollectionFolderIconView(a, colApps), lp(u(56), u(56)))
            addView(t, lp(0, -2, 1f))
            addView(a.label("查看合集 ›", 21, Ui.INK, W.MED))
            look(Looks.card(26, 1.03f, Ui.PLATE, Ui.BEE_DEEP))
            setOnClickListener { lookup(c.optString("code")) }
        }
        resultRows += banner
        list.addView(banner, lp(-1, -2).apply { topMargin = u(8); bottomMargin = u(if (containing == null) 8 else 0) })
    }

    private fun remember() {
        val query = q.toString()
        if (query.length >= 2) Prefs.recentQueries = (listOf(query) + Prefs.recentQueries.filter { it != query })
    }

    /** Fixed-slot action layout eliminates horizontal column jumping when focus moves across rows. */
    private fun row(o: JSONObject, query: String, index: Int, total: Int): View {
        val app = AppInfo.from(o)
        val iv = ImageView(a).apply {
            roundClip()
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = Ui.round(Ui.ICON_BG, 24); z(Ui.uf(4))
        }
        Icons.load(app) { iv.setImageDrawable(it) }
        val st = Pm.state(app)

        val statusBadge = when (st) {
            Installed.SAME, Installed.NEWER -> a.label("✓ 已安装", 18, Ui.GREEN, W.MED).apply {
                background = Ui.round(Ui.GREEN_SOFT, 999); setPadding(u(12), u(4), u(12), u(4))
            }
            Installed.OLDER -> a.label("可更新", 18, Ui.INK, W.BOLD).apply {
                background = Ui.round(Ui.BEE_TINT, 999); setPadding(u(12), u(4), u(12), u(4))
            }
            else -> null
        }

        val btnLabel = when (st) {
            Installed.SAME, Installed.NEWER -> "▶ 打开"
            Installed.OLDER -> "↻ 更新"
            else -> "↓ 查看"
        }
        val btn = a.label(btnLabel.drop(2), 21, Ui.INK, W.MED).apply {
            gravity = Gravity.CENTER
            background = Ui.round(Ui.BEE, 999)
            setPadding(u(24), u(13), u(24), u(13))
            alpha = 0f
        }
        val chev = a.label("›", 38, Ui.TER, W.LIGHT).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        val actionSlot = FrameLayout(a).apply {
            addView(chev, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
            addView(btn, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
        }

        return a.hbox(24).apply {
            setPadding(u(24), 0, u(26), 0); clipChildren = false
            addView(iv, lp(u(90), u(90)))
            addView(a.vbox(8).apply {
                addView(a.hbox(12).apply {
                    addView(a.label(app.name, 31, Ui.INK, W.MED))
                    statusBadge?.let { addView(it) }
                })
                addView(a.label(pinyin(app.tokens, query), 21, Ui.SUB, W.REG, 0.02f))
            }, lp(0, -2, 1f))
            addView(a.vbox(4, Gravity.END).apply {
                addView(a.label("口令", 18, Ui.TER, W.MED, 0.08f))
                addView(a.label(app.code ?: "", 32, Ui.INK, W.MED, 0.12f).tnum())
            }, lp(u(126), -2))
            addView(actionSlot, lp(u(144), u(56)))
            look(Looks.card(28, 1.03f) { f ->
                btn.animate().alpha(if (f) 1f else 0f).setDuration(150).start()
                chev.animate().alpha(if (f) 0f else 1f).setDuration(150).start()
                if (f) headSub.text = "第 $index / $total 个"
            })
            setOnClickListener { app.code?.let { lookup(it) } }
        }
    }

    private fun lookup(code: String) {
        remember()
        Async.run({ Api.get("/api/code/$code") }) { r ->
            r.onSuccess { a.open(ResultOverlay(a, it, "查询")) }
            r.onFailure { a.toast(it.message ?: "打开失败") }
        }
    }

    /** Highlights initials, full pinyin, mixed pinyin, AND partial prefix of a token (e.g. "fen" -> "Fen"). */
    private fun pinyin(tokens: List<String>, query: String): CharSequence {
        val sb = SpannableStringBuilder()
        var rest = query.lowercase()
        tokens.forEachIndexed { i, t ->
            if (i > 0) sb.append(' ')
            val start = sb.length
            sb.append(t.replaceFirstChar { it.uppercase() })
            val hl = when {
                rest.isEmpty() -> 0
                rest.startsWith(t) -> t.length
                t.startsWith(rest) -> rest.length
                rest[0] == t[0] -> 1
                else -> { rest = ""; 0 }
            }
            if (hl > 0) {
                sb.setSpan(BackgroundColorSpan(Ui.BEE_SOFT), start, start + hl, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(ForegroundColorSpan(Ui.INK), start, start + hl, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                rest = rest.drop(hl)
            }
        }
        return sb
    }
}
