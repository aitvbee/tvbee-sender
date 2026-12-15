package app.tvbee.pages

import app.tvbee.ui.z
import app.tvbee.ui.roundClip
import app.tvbee.ui.tz
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.tvbee.MainActivity
import app.tvbee.Page
import app.tvbee.Tab
import app.tvbee.net.Api
import app.tvbee.net.AppInfo
import app.tvbee.net.Async
import app.tvbee.net.Icons
import app.tvbee.net.Installed
import app.tvbee.net.Pm
import app.tvbee.install.InstallManager
import app.tvbee.net.Prefs
import app.tvbee.net.apps
import app.tvbee.net.objects
import app.tvbee.overlays.CreateCodeOverlay
import app.tvbee.overlays.ResultOverlay
import app.tvbee.overlays.makeQrBitmap
import app.tvbee.ui.CollectionFolderIconView
import app.tvbee.ui.HoneycombLoader
import app.tvbee.ui.Looks
import app.tvbee.ui.Ui
import app.tvbee.ui.W
import app.tvbee.ui.hbox
import app.tvbee.ui.hintBar
import app.tvbee.ui.label
import app.tvbee.ui.look
import app.tvbee.ui.lookKey
import app.tvbee.ui.lp
import app.tvbee.ui.mb
import app.tvbee.ui.place
import app.tvbee.ui.playPulsePop
import app.tvbee.ui.tint
import app.tvbee.ui.tnum
import app.tvbee.ui.u
import app.tvbee.ui.vbox
import org.json.JSONObject

class CodePage(a: MainActivity) : Page(a) {
    override val root = FrameLayout(a).apply { clipChildren = false }
    private val code = StringBuilder()
    private val tileRow = a.hbox(40).apply { clipChildren = false }
    private val tiles = mutableListOf<FrameLayout>()
    /** Left column: recent and popular codes. Right column: the lookup result. */
    private val leftBox = a.vbox(6).apply { clipChildren = false; clipToPadding = false }
    private val below = FrameLayout(a).apply { clipChildren = false; clipToPadding = false }
    private val keys = mutableMapOf<String, TextView>()
    private val gridRows = mutableListOf<List<TextView>>()
    private val leftRows = mutableListOf<View>()
    private var lastRightEdgeKey: View? = null
    private var lastLeftEdgeKey: View? = null
    private lateinit var delKey: TextView
    private lateinit var clearKey: TextView
    private lateinit var okKey: TextView
    private var lastResult: JSONObject? = null
    private var isMissState = false
    private var lookupSeq = 0
    private var hot: List<JSONObject> = emptyList()
    private val colAppsCache = mutableMapOf<String, List<AppInfo>>()
    private var caret: ObjectAnimator? = null
    private var foundAction: TextView? = null
    private var foundApps: List<AppInfo> = emptyList()
    private var createQrUrl: String? = null
    private var createQrBmp: android.graphics.Bitmap? = null
    private val installListener: () -> Unit = { updateFoundAction() }

    companion object {
        /** Code alphabet: all ten digits plus letters without I and O (so 0 and 1 are never ambiguous). */
        const val CHARS = "0123456789ABCDEFGHJKLMNPQRSTUVWXYZ"
        /** Keypad order: 1–0 like a phone, then the letters; the last row ends with the actions. */
        const val LAYOUT = "1234567890ABCDEFGHJKLMNPQRSTUVWXYZ"
        const val COLS = 10; const val KEY = 68; const val GAP = 8
        const val PAD_W = KEY * COLS + GAP * (COLS - 1)   // 752
        const val PAD_X = (1920 - PAD_W) / 2
        const val PAD_Y = 560
        const val SIDE_W = 360
    }

    init {
        // Centre column: one quiet line, four large characters, the keypad.
        root.addView(a.label("输入 4 位口令", 30, Ui.SUB).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(-1, -2).apply { topMargin = u(Ui.TOP - 16) })
        repeat(4) {
            val t = FrameLayout(a).apply { clipChildren = false }
            tiles += t
            tileRow.addView(t, lp(u(150), u(200)))
        }
        root.addView(tileRow, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL).apply { topMargin = u(Ui.TOP + 46) })

        delKey = a.label("删除", 21, Ui.SUB).apply {
            gravity = Gravity.CENTER; lookKey(18, Ui.FILL, Ui.SUB, 1.06f); setOnClickListener { erase() }
            setOnLongClickListener { clear(); true }
        }
        clearKey = a.label("清空", 21, Ui.SUB).apply {
            gravity = Gravity.CENTER; lookKey(18, Ui.FILL, Ui.SUB, 1.06f); setOnClickListener { clear() }
        }
        okKey = a.label("确定", 21, Ui.INK, W.MED).apply {
            gravity = Gravity.CENTER; setOnClickListener { confirm() }
        }

        val pad = a.vbox(GAP).apply { clipChildren = false; clipToPadding = false }
        LAYOUT.chunked(COLS).forEachIndexed { r, chunk ->
            val line = a.hbox(GAP).apply { clipChildren = false }
            val rowList = mutableListOf<TextView>()
            for (ch in chunk.map { it.toString() }) {
                val digit = ch[0].isDigit()
                val k = a.label(ch, 30, if (digit) Ui.INK else Ui.SUB, if (digit) W.MED else W.REG).apply {
                    gravity = Gravity.CENTER
                    lookKey(18, 0, if (digit) Ui.INK else Ui.SUB, 1.12f)
                    setOnClickListener { type(ch) }
                }
                keys[ch] = k
                rowList += k
                line.addView(k, lp(u(KEY), u(KEY)))
            }
            if (chunk.length < COLS) {
                // Last row: the remaining cells hold delete and confirm, half each. Long-press delete clears.
                val free = COLS - chunk.length
                fun span(n: Int) = KEY * n + GAP * (n - 1)
                line.addView(delKey, lp(u(span(free / 2)), u(KEY)))
                line.addView(okKey, lp(u(span(free - free / 2)), u(KEY)))
                rowList += delKey; rowList += okKey
            }
            gridRows += rowList
            pad.addView(line)
        }
        root.place(pad, PAD_X, PAD_Y, u(PAD_W))

        root.place(leftBox, Ui.MX, PAD_Y, u(SIDE_W))
        root.place(below, 1920 - Ui.MX - SIDE_W, PAD_Y, u(SIDE_W))

        root.addView(
            a.hintBar("0–9" to "遥控器数字键直接输入", "返回" to "删除一位", "长按删除" to "清空"),
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = u(56) }
        )

        renderTiles()
        styleOkKey()
        renderBelow()
        InstallManager.listen(installListener)
    }

    private fun styleOkKey() {
        val ready = code.length == 4
        okKey.text = when {
            ready && lastResult != null -> "查看结果"
            ready -> "查找"
            else -> "确定"
        }
        okKey.setTag(app.tvbee.R.id.tag_color, null)
        if (ready) {
            okKey.setTextColor(Ui.INK)
            okKey.look(Looks.primary(18, 1.06f))
        } else {
            okKey.setTextColor(Ui.TER)
            okKey.look(Looks.key(18, 1.06f, Ui.FILL))
        }
        if (okKey.isFocused) {
            okKey.background = Ui.round(Ui.INK, 18)
            okKey.setTextColor(Ui.ON_INK)
        }
    }

    override fun first(): View? = keys[code.lastOrNull()?.toString() ?: "1"] ?: keys["1"]

    override fun onShow() {
        if (hot.isEmpty()) loadHot()
        else if (code.length < 4) renderBelow()
        updateFoundAction()
    }

    private fun isOnKeypad(v: View?): Boolean =
        v != null && (v in keys.values || v === delKey || v === clearKey || v === okKey)

    /** Unified backspace: pressing Back while typing OR after a 4-char miss deletes the last char. */
    override fun onBack(): Boolean {
        val f = a.currentFocus
        if (code.isEmpty()) return false
        if (isOnKeypad(f) || isMissState || isInsideView(f, below) || isInsideView(f, leftBox)) {
            erase()
            if (!isOnKeypad(f)) first()?.requestFocus()
            return true
        }
        return false
    }

    private fun isInsideView(v: View?, parent: View): Boolean {
        var cur: Any? = v
        while (cur is View) { if (cur === parent) return true; cur = cur.parent }
        return false
    }

    private fun focusablesIn(v: View, out: MutableList<View> = mutableListOf()): List<View> {
        if (v.isFocusable && v.isShown) out += v
        else if (v is ViewGroup) {
            for (i in 0 until v.childCount) focusablesIn(v.getChildAt(i), out)
        }
        return out
    }

    private fun firstFocusableIn(v: View): View? = focusablesIn(v).firstOrNull()

    private fun loadHot() {
        Async.run({ Api.get("/api/featured") }) { r ->
            r.onSuccess { j ->
                for (c in j.optJSONArray("collections").objects()) {
                    val code = c.optString("code")
                    val list = c.optJSONArray("apps").apps()
                    if (code.isNotEmpty() && list.isNotEmpty()) colAppsCache[code] = list
                }
                hot = j.optJSONArray("hot").objects().take(6)
                renderLeft()
            }
        }
    }

    // ---------------- input ----------------
    fun type(ch: String) {
        val c = ch.uppercase().replace("O", "0").replace("I", "1")
        if (c !in CHARS.map { it.toString() }) return
        if (code.length >= 4) { code.setLength(0); lastResult = null; isMissState = false }
        code.append(c)
        isMissState = false
        renderTiles()
        styleOkKey()
        if (code.length == 4) lookup() else renderBelow()
    }

    private fun erase() {
        if (code.isEmpty()) return
        code.setLength(code.length - 1); lastResult = null; isMissState = false; lookupSeq++
        renderTiles(); styleOkKey(); renderBelow()
    }

    private fun clear() {
        code.setLength(0); lastResult = null; isMissState = false; lookupSeq++
        renderTiles(); styleOkKey(); renderBelow()
    }

    private fun confirm() {
        when {
            code.length < 4 -> { Ui.shake(tileRow); a.toast("还差 ${4 - code.length} 位即可查询") }
            lastResult != null -> openResult()
            else -> lookup()
        }
    }

    override fun onKey(keyCode: Int, e: KeyEvent): Boolean {
        val f = a.currentFocus
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                for (row in gridRows) {
                    val idx = row.indexOf(f)
                    if (idx >= 0) {
                        if (idx < row.lastIndex) {
                            row[idx + 1].requestFocus()
                        } else {
                            val side = firstFocusableIn(below)
                            if (side != null) {
                                lastRightEdgeKey = f
                                side.requestFocus()
                            }
                        }
                        return true
                    }
                }
                if (isInsideView(f, below)) return true
                if (isInsideView(f, leftBox)) {
                    val li = leftRows.indexOfFirst { it === f || isInsideView(f, it) }
                    val target = lastLeftEdgeKey?.takeIf { it.isShown }
                        ?: gridRows[(if (li >= 0) li else 0).coerceIn(0, gridRows.lastIndex)].first()
                    lastLeftEdgeKey = null
                    target.requestFocus()
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                for (r in gridRows.indices) {
                    val row = gridRows[r]
                    val idx = row.indexOf(f)
                    if (idx >= 0) {
                        if (idx > 0) {
                            row[idx - 1].requestFocus()
                        } else {
                            val side = leftRows.getOrNull(r.coerceIn(0, (leftRows.size - 1).coerceAtLeast(0)))
                                ?: firstFocusableIn(leftBox)
                            if (side != null) {
                                lastLeftEdgeKey = f
                                side.requestFocus()
                            }
                        }
                        return true
                    }
                }
                if (isInsideView(f, leftBox)) return true
                if (isInsideView(f, below)) {
                    val target = lastRightEdgeKey?.takeIf { it.isShown }
                        ?: if (code.length == 4) okKey else gridRows[0].last()
                    lastRightEdgeKey = null
                    target.requestFocus()
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_UP -> {
                if (isInsideView(f, leftBox)) {
                    val li = leftRows.indexOfFirst { it === f || isInsideView(f, it) }
                    if (li > 0) {
                        lastLeftEdgeKey = null
                        leftRows[li - 1].requestFocus()
                    } else {
                        a.focusTab()
                    }
                    return true
                }
                if (isInsideView(f, below)) {
                    val items = focusablesIn(below)
                    val bi = items.indexOf(f)
                    if (bi > 0) items[bi - 1].requestFocus() else a.focusTab()
                    return true
                }
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (isInsideView(f, leftBox)) {
                    val li = leftRows.indexOfFirst { it === f || isInsideView(f, it) }
                    if (li >= 0 && li < leftRows.lastIndex) {
                        lastLeftEdgeKey = null
                        leftRows[li + 1].requestFocus()
                    }
                    return true
                }
                if (isInsideView(f, below)) {
                    val items = focusablesIn(below)
                    val bi = items.indexOf(f)
                    if (bi >= 0 && bi < items.lastIndex) items[bi + 1].requestFocus()
                    return true
                }
            }
        }
        val d = when (keyCode) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        if (d >= 0) {
            val hadKeyFocus = f in keys.values
            type(d.toString())
            if (hadKeyFocus && code.length < 4) keys[d.toString()]?.requestFocus()
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_DEL) { erase(); return true }
        return false
    }

    // ---------------- lookup ----------------
    private fun lookup() {
        val q = code.toString(); val seq = ++lookupSeq
        isMissState = false
        showLoading(q)
        Async.run({ Api.get("/api/code/$q") }) { r ->
            if (seq != lookupSeq) return@run
            r.onSuccess { j ->
                lastResult = j
                Prefs.noteCode(q, j.optString("name"))
                styleOkKey()
                showFound(j)
            }
            r.onFailure { e ->
                isMissState = true
                if ((e as? app.tvbee.net.ApiError)?.status == 404 || (e as? app.tvbee.net.ApiError)?.status == 410) Prefs.forgetCode(q)
                renderTiles(error = true)
                Ui.shake(tileRow)
                showMiss(q, e.message ?: "查询失败", (e as? app.tvbee.net.ApiError)?.status == 404)
            }
        }
    }

    private fun openResult() { lastResult?.let { a.open(ResultOverlay(a, it, "口令")) } }

    // ---------------- rendering ----------------
    private fun renderTiles(error: Boolean = false) {
        caret?.cancel()
        tiles.forEachIndexed { i, t ->
            t.removeAllViews()
            t.background = null
            val full = i < code.length
            val cur = i == code.length
            val lineColor = when {
                error -> Ui.RED
                cur -> Ui.BEE
                full -> Ui.alpha(Ui.INK, 0x33)
                else -> Ui.alpha(Ui.INK, 0x1A)
            }
            t.addView(View(a).apply { background = Ui.round(lineColor, 2) },
                FrameLayout.LayoutParams(-1, u(if (cur || error) 5 else 3), Gravity.BOTTOM))
            if (full) {
                t.addView(a.label(code[i].toString(), 140, if (error) Ui.RED else Ui.INK, W.LIGHT).tnum().apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                }, FrameLayout.LayoutParams(-1, -1).apply { bottomMargin = u(14) })
                if (!error && i == code.length - 1) playPulsePop(t)
            } else if (cur) {
                val bar = View(a).apply { background = Ui.round(Ui.INK, 2) }
                t.addView(bar, FrameLayout.LayoutParams(u(4), u(104), Gravity.CENTER).apply { bottomMargin = u(14) })
                caret = ObjectAnimator.ofFloat(bar, View.ALPHA, 1f, 1f, 0f, 0f).apply {
                    duration = 1050; repeatCount = ValueAnimator.INFINITE; start()
                }
            }
        }
    }

    /**
     * Left column: what people type most. Up to two of your recent codes, then the popular ones with
     * a rank, the app icon and the code itself, so a code seen in a video can be matched at a glance.
     */
    private fun renderLeft() {
        leftBox.removeAllViews()
        leftRows.clear()
        val recent = Prefs.recentCodes.take(2)
        val hotFiltered = hot.filter { h -> recent.none { it.first == h.optString("code") } }.take(5 - recent.size)
        if (recent.isEmpty() && hotFiltered.isEmpty()) return
        fun header(t: String, top: Int) = leftBox.addView(a.label(t, 20, Ui.TER, W.MED), lp().apply { leftMargin = u(20); topMargin = u(top); bottomMargin = u(6) })
        fun row(rank: String?, c: String, name: String, isCollection: Boolean, apps: List<AppInfo>) {
            val iconView: View? = when {
                isCollection -> CollectionFolderIconView(a, apps)
                apps.isNotEmpty() -> ImageView(a).apply {
                    roundClip()
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    background = Ui.round(Ui.ICON_BG, 12)
                    Icons.load(apps.first()) { setImageDrawable(it) }
                }
                else -> null
            }
            val item = a.hbox(14).apply {
                setPadding(u(16), u(9), u(18), u(9))
                if (rank != null) addView(a.label(rank, 21, if (rank.toInt() <= 3) Ui.BEE_DEEP else Ui.TER, W.BOLD).tnum().apply { gravity = Gravity.CENTER }, lp(u(24), -2))
                if (iconView != null) addView(iconView, lp(u(44), u(44)))
                addView(a.vbox(2).apply {
                    addView(a.label(name, 21, Ui.INK, W.MED))
                    addView(a.label(c, 19, Ui.SUB, W.MED, 0.12f).tnum())
                }, lp(0, -2, 1f))
                look(Looks.card(16, 1.04f, 0))
                setOnClickListener { code.setLength(0); code.append(c); renderTiles(); styleOkKey(); lookup() }
            }
            leftRows += item
            leftBox.addView(item, lp(-1, -2))
        }
        if (recent.isNotEmpty()) {
            header("最近输入", 0)
            for ((rc, rname) in recent) {
                val mh = hot.firstOrNull { it.optString("code") == rc }
                val cachedCol = colAppsCache[rc]
                val isCol = mh?.optString("kind") == "collection" || cachedCol != null ||
                    rname.contains("合集") || rname.contains("必备") || rname.contains("全家桶")
                val hotApps = mh?.optJSONArray("apps").apps()
                val apps = if (isCol && cachedCol != null && cachedCol.size > hotApps.size) cachedCol else hotApps.ifEmpty { cachedCol.orEmpty() }
                row(null, rc, rname, isCol, apps)
            }
        }
        if (hotFiltered.isNotEmpty()) {
            header("热门口令", if (recent.isEmpty()) 0 else 18)
            hotFiltered.forEachIndexed { i, h ->
                val hc = h.optString("code")
                val isCol = h.optString("kind") == "collection"
                val hotApps = h.optJSONArray("apps").apps()
                val cachedCol = colAppsCache[hc]
                val apps = if (isCol && cachedCol != null && cachedCol.size > hotApps.size) cachedCol else hotApps
                row("${i + 1}", hc, h.optString("name"), isCol, apps)
            }
        }
    }

    fun onServerBaseChanged() {
        val url = a.createCodeUrl()
        if (url != createQrUrl) {
            createQrUrl = null
            createQrBmp = null
            if (code.length < 4 && lastResult == null && !isMissState) renderCreateCard()
        }
    }

    private fun renderBelow() {
        renderLeft()
        if (code.length < 4 && lastResult == null && !isMissState) renderCreateCard()
        else below.removeAllViews()
    }

    /** Right column idle state: subtle QR card for creating a 4-char share code on phone/PC. */
    private fun renderCreateCard() {
        below.removeAllViews()
        val url = a.createCodeUrl()
        val cleanUrl = url.removePrefix("http://").removePrefix("https://")
        val qrIv = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        if (createQrUrl == url && createQrBmp != null) {
            qrIv.setImageBitmap(createQrBmp)
        } else {
            createQrUrl = url
            Async.run({ makeQrBitmap(url, Ui.u(144)) }) { r ->
                r.getOrNull()?.let { bmp ->
                    if (createQrUrl == url) {
                        createQrBmp = bmp
                        qrIv.setImageBitmap(bmp)
                    }
                }
            }
        }
        val qrPlate = FrameLayout(a).apply {
            background = Ui.round(Ui.WHITE, 18, Ui.BORDER, 1)
            setPadding(u(10), u(10), u(10), u(10))
            addView(qrIv, FrameLayout.LayoutParams(u(144), u(144), Gravity.CENTER))
        }
        val card = a.vbox(0, Gravity.CENTER_HORIZONTAL).apply {
            setPadding(u(24), u(22), u(24), u(20)); clipChildren = false
            addView(a.hbox(8).apply {
                addView(View(a).apply { background = Ui.oval(Ui.BEE) }, lp(u(9), u(9)))
                addView(a.label("创建我的口令", 22, Ui.INK, W.MED))
            }, lp(-2, -2))
            addView(qrPlate, lp(u(164), u(164)).apply { topMargin = u(16) })
            addView(a.label("扫码上传 APK 或拼合集", 19, Ui.SUB).apply { gravity = Gravity.CENTER }, lp(-1, -2).apply { topMargin = u(14) })
            addView(a.label(cleanUrl, 17, Ui.TER).tnum().apply { gravity = Gravity.CENTER }, lp(-1, -2).apply { topMargin = u(4) })
            addView(a.label("按确定放大扫码 →", 19, Ui.BEE_DEEP, W.MED).apply { gravity = Gravity.CENTER }, lp(-1, -2).apply { topMargin = u(12) })
            look(Looks.card(28, 1.04f))
            setOnClickListener { a.open(CreateCodeOverlay(a)) }
        }
        below.addView(card, FrameLayout.LayoutParams(-1, -2))
    }

    private fun showLoading(q: String) {
        below.removeAllViews()
        below.addView(a.vbox(18).apply {
            setPadding(u(4), u(8), 0, 0)
            addView(HoneycombLoader(a))
            addView(a.label("正在查找 $q", 22, Ui.TER))
        })
    }

    private fun showFound(j: JSONObject, focus: Boolean = true) {
        below.removeAllViews()
        val list = j.optJSONArray("apps").apps()
        foundApps = list
        val type = j.optString("type")
        if (type == "collection") {
            val cKey = j.optString("code").ifEmpty { code.toString() }
            if (cKey.isNotEmpty()) colAppsCache[cKey] = list
        }
        val meta = when (type) {
            "collection" -> "${list.size} 个应用的合集"
            "temp" -> "临时口令 · 还能用 ${j.optInt("usesLeft")} 次"
            else -> list.firstOrNull()?.let { app -> listOf(app.category, app.versionName.takeIf { it.isNotEmpty() }?.let { "v$it" }, app.size.takeIf { it > 0 }?.let { mb(it) }).filterNotNull().joinToString(" · ") } ?: ""
        }
        // Who stands behind this code, in one line: the trust signal no other code app shows.
        val single = list.singleOrNull()
        val trust = when {
            type == "temp" -> "手机临时上传 · 未经审核"
            single != null && single.official -> "${single.origin} · 已审核"
            type == "collection" -> "${j.optString("creator").ifEmpty { "TVBee 官方" }}整理 · 已审核"
            list.all { it.reviewed } -> "TVBee 应用库 · 已审核"
            else -> "待审核 · 安装前核对签名"
        }
        val action = a.label("", 22, Ui.BEE_DEEP, W.MED)
        foundAction = action
        val card = a.vbox(0).apply {
            setPadding(u(30), u(30), u(30), u(28)); clipChildren = false
            if (type == "collection") {
                addView(CollectionFolderIconView(a, list), lp(u(88), u(88)))
            } else {
                addView(stack(list), lp(u(84), u(88)))
            }
            addView(a.label(j.optString("name"), 30, Ui.INK, W.MED).apply { maxLines = 2 }, lp().apply { topMargin = u(22) })
            addView(a.label(meta, 20, Ui.SUB), lp().apply { topMargin = u(6) })
            addView(a.hbox(8).apply {
                addView(View(a).apply { background = Ui.oval(if (type == "temp") Ui.BEE else Ui.GREEN) }, lp(u(8), u(8)))
                addView(a.label(trust, 19, Ui.TER))
            }, lp().apply { topMargin = u(10) })
            addView(action, lp().apply { topMargin = u(22) })
            look(Looks.card(28, 1.04f))
            setOnClickListener { openResult() }
        }
        updateFoundAction()
        below.addView(card, FrameLayout.LayoutParams(-1, -2))
        if (!focus) return
        lastRightEdgeKey = null
        card.alpha = 0f; card.translationY = Ui.uf(12)
        card.animate().alpha(1f).translationY(0f).setDuration(220).start()
        card.post { card.requestFocus() }
    }

    /** The card's call to action follows what is on the TV right now (installed, partly, updating). */
    private fun updateFoundAction() {
        val action = foundAction ?: return
        if (lastResult == null || code.length < 4) return
        val list = foundApps
        val running = InstallManager.active().count { t -> !t.finished && list.any { it.pkg == t.pkg } }
        val ok = list.count { Pm.state(it).let { s -> s == Installed.SAME || s == Installed.NEWER } }
        val upd = list.count { Pm.state(it) == Installed.OLDER }
        action.tint(when {
            running > 0 || ok == list.size -> Ui.GREEN
            else -> Ui.BEE_DEEP
        })
        action.text = when {
            running > 0 -> "正在安装 · 查看进度"
            list.isEmpty() -> "查看详情"
            ok == list.size -> if (list.size == 1) "✓ 已安装 · 打开" else "✓ 已全部安装 · 查看"
            upd > 0 && ok + upd == list.size -> "↻ 有 $upd 个可更新"
            ok > 0 -> "已装 $ok 个 · 继续安装其余 ${list.size - ok} 个"
            else -> "查看并安装"
        }
    }

    private fun stack(list: List<AppInfo>): View {
        val f = FrameLayout(a).apply { clipChildren = false }
        list.take(3).withIndex().reversed().forEach { (i, app) ->
            val iv = ImageView(a).apply {
                background = Ui.round(Ui.PLATE, 22); setPadding(u(3), u(3), u(3), u(3))
                roundClip()
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            Icons.load(app) { d: Drawable -> iv.setImageDrawable(d) }
            f.addView(iv, FrameLayout.LayoutParams(u(84), u(84)).apply { leftMargin = u(i * 24); topMargin = u(2) })
        }
        return f
    }

    private fun showMiss(q: String, msg: String, notFound: Boolean) {
        below.removeAllViews()
        val box = a.vbox(0).apply { clipChildren = false; clipToPadding = false }
        box.addView(a.label(if (notFound) "没有找到 $q" else msg, 28, Ui.INK, W.MED), lp().apply { leftMargin = u(4) })
        box.addView(a.label(if (notFound) "核对一下，或按应用名查找" else "可以稍后重试", 20, Ui.TER), lp().apply { leftMargin = u(4); topMargin = u(8); bottomMargin = u(26) })
        val fixBtn = a.label("删除最后一位", 22, Ui.INK, W.MED).apply {
            gravity = Gravity.CENTER
            look(Looks.primary(999, 1.05f))
            setOnClickListener { erase(); first()?.requestFocus() }
        }
        val altBtn = a.label(if (notFound) "按应用名查找" else "重试", 22, Ui.SUB).apply {
            gravity = Gravity.CENTER
            look(Looks.card(999, 1.05f, Ui.FILL))
            setOnClickListener { if (notFound) a.select(Tab.SEARCH, focusPage = true) else lookup() }
        }
        box.addView(fixBtn, lp(-1, u(66)))
        box.addView(altBtn, lp(-1, u(66)).apply { topMargin = u(12) })
        below.addView(box, FrameLayout.LayoutParams(-1, -2))
        lastRightEdgeKey = null
        fixBtn.post { fixBtn.requestFocus() }
    }
}
