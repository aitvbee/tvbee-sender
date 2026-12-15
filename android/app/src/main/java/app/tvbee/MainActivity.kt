package app.tvbee

import app.tvbee.ui.z
import app.tvbee.ui.roundClip
import app.tvbee.ui.tz
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.FocusFinder
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.tvbee.analytics.Umeng
import app.tvbee.install.InstallManager
import app.tvbee.net.Api
import app.tvbee.net.Async
import app.tvbee.net.Prefs
import app.tvbee.overlays.InstallOverlay
import app.tvbee.overlays.PushSheet
import app.tvbee.overlays.UpdateOverlay
import app.tvbee.update.UpdateLevel
import app.tvbee.update.UpdateManager
import app.tvbee.pages.AppsPage
import app.tvbee.pages.CodePage
import app.tvbee.pages.EssentialsPage
import app.tvbee.pages.PushPage
import app.tvbee.pages.SearchPage
import app.tvbee.pages.SettingsPage
import app.tvbee.ui.SplashOverlay
import app.tvbee.ui.TabActiveDrawable
import app.tvbee.ui.Ui
import app.tvbee.ui.W
import app.tvbee.ui.WarmCanvasDrawable
import app.tvbee.ui.hbox
import app.tvbee.ui.label
import app.tvbee.ui.lp
import app.tvbee.ui.u
import org.json.JSONObject
import java.io.File

abstract class Page(val a: MainActivity) {
    abstract val root: View
    var lastFocus: View? = null
    open fun first(): View? = null
    open fun onShow() {}
    open fun onHide() {}
    open fun onKey(keyCode: Int, e: KeyEvent): Boolean = false
    /** Back pressed while focus is inside the page. Return true if the page used it. */
    open fun onBack(): Boolean = false
}

abstract class Overlay(val a: MainActivity) {
    abstract val root: View
    /** Modal overlays keep the underlying page visible and recessed behind a translucent scrim. */
    open val isModal: Boolean = false
    var lastFocus: View? = null
    open fun first(): View? = null
    /** Return true if the overlay handled Back itself. */
    open fun onBack(): Boolean = false
    open fun onClosed() {}
    open fun onKey(keyCode: Int, e: KeyEvent): Boolean = false
    /** TVBee came back to the front (e.g. from system settings) while this overlay is on top. */
    open fun onResume() {}
}

enum class Tab(val title: String) {
    CODE("口令"), SEARCH("查询"), PUSH("推送"), ESSENTIALS("装机必备"), APPS("我的应用"), SETTINGS("设置")
}

class MainActivity : Activity() {
    lateinit var root: FrameLayout
    private lateinit var stage: FrameLayout
    private lateinit var pageHost: FrameLayout
    private lateinit var topBarWrap: FrameLayout
    private lateinit var overlayHost: FrameLayout
    private lateinit var tabBar: LinearLayout
    private val tabHolders = mutableMapOf<Tab, FrameLayout>()
    private val tabLabels = mutableMapOf<Tab, TextView>()
    private val tabBadges = mutableMapOf<Tab, View>()
    private lateinit var toastWrap: LinearLayout
    private lateinit var toastText: TextView
    private var toastHide: Runnable? = null

    val pages = mutableMapOf<Tab, Page>()
    var current = Tab.CODE
        private set
    private val overlays = ArrayDeque<Overlay>()
    private var splash: SplashOverlay? = null
    private var switchPending: Runnable? = null
    private var exitArmedAt = 0L
    private var resumed = false
    private var pendingStartupUpdateCheck = false
    private var startupUpdatePrompted = false

    // Push & device state shared across pages
    var serverBase: String? = null
    var pushCode: String? = null
    var pushUrl: String? = null
    var pushExpiresAt = 0L

    fun createCodeUrl(): String = "${(serverBase ?: Prefs.server).trimEnd('/')}/create"
    var trusted: List<JSONObject> = emptyList()
    var blocked: List<JSONObject> = emptyList()
    var serverOk: Boolean? = null
    var phoneConnectedAt = 0L
    private val seenPushes = mutableSetOf<String>()
    private var pushThread: Thread? = null
    val deferred = mutableListOf<JSONObject>()
    var usbApkCount = 0

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == Intent.ACTION_MEDIA_MOUNTED) {
                Async.later(900) { scanUsbHotPlug(mounted = true) }
            } else if (action == Intent.ACTION_MEDIA_UNMOUNTED || action == Intent.ACTION_MEDIA_EJECT) {
                usbApkCount = 0
                refreshBadges()
                (pages[Tab.APPS] as? AppsPage)?.onUsbChanged()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFormat(android.graphics.PixelFormat.RGBA_8888)
        val dm = resources.displayMetrics
        Ui.scale = minOf(dm.widthPixels / 1920f, dm.heightPixels / 1080f)
        Ui.soundEnabled = Prefs.soundEnabled
        Ui.applyTheme(Prefs.nightNow())
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Ui.BG))
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

        root = FrameLayout(this).apply { background = WarmCanvasDrawable(); clipChildren = false }
        stage = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        root.addView(stage, FrameLayout.LayoutParams(u(1920), u(1080), Gravity.CENTER))

        pageHost = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        overlayHost = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }
        stage.addView(pageHost, FrameLayout.LayoutParams(-1, -1))
        buildTopBar()
        stage.addView(overlayHost, FrameLayout.LayoutParams(-1, -1))

        // Top-center floating toast pill: never collides with keypad, results, or system bottom toasts.
        toastText = label("", 22, Ui.ON_INK).apply { maxLines = 2 }
        toastWrap = hbox(14).apply {
            background = Ui.round(Ui.INK, 999)
            setPadding(u(28), u(15), u(32), u(15))
            z(Ui.uf(42))
            alpha = 0f
            translationY = -Ui.uf(16)
            addView(View(context).apply { background = Ui.oval(Ui.BEE) }, lp(u(8), u(8)))
            addView(toastText)
        }
        stage.addView(toastWrap, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = u(142) })

        setContentView(root)
        applyOverscan(animate = false)

        val restore = intent.getStringExtra("tab")?.let { n -> Tab.values().firstOrNull { it.name == n } }
        intent.removeExtra("tab")
        val isThemeRecreate = intent.getBooleanExtra("themeRecreate", false)
        intent.removeExtra("themeRecreate")
        page(Tab.CODE)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now -> rememberFocus(now) }
        InstallManager.listen(statusListener)
        UpdateManager.listen(updateListener)
        InstallManager.probeAdb()
        select(restore ?: Tab.CODE, focusPage = true)
        intent.getStringExtra("cat")?.let { c -> intent.removeExtra("cat"); (pages[Tab.SETTINGS] as? SettingsPage)?.showCategory(c) }

        val skipSplash = intent.getBooleanExtra("skipSplash", false)
        intent.removeExtra("skipSplash")
        if (savedInstanceState == null && restore == null && !skipSplash) {
            val sp = SplashOverlay(this) {
                splash?.let { root.removeView(it) }
                splash = null
                focusPage()
                maybePromptStartupUpdate()
            }
            sp.z(Ui.uf(100))
            splash = sp
            root.addView(sp, FrameLayout.LayoutParams(-1, -1))
            sp.start()
        }

        refreshBadges()
        if (savedInstanceState == null && !isThemeRecreate) {
            UpdateManager.cleanupOldApks()
            pendingStartupUpdateCheck = true
            UpdateManager.check { r ->
                if (r.getOrNull() != null) maybePromptStartupUpdate()
            }
        } else if (UpdateManager.hasUpdate() && UpdateManager.latest?.level == UpdateLevel.FORCE) {
            root.post { maybePromptStartupUpdate() }
        }

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addDataScheme("file")
        }
        registerReceiverCompat(usbReceiver, filter, exported = true)
    }

    private fun registerReceiverCompat(receiver: BroadcastReceiver, filter: IntentFilter, exported: Boolean) {
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, if (exported) Context.RECEIVER_EXPORTED else Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(receiver, filter)
        }
    }

    /** Rebuilds the screen in the other palette when the setting or the clock says so. */
    fun applyThemeIfChanged(reason: String? = null) {
        if (Prefs.nightNow() == Ui.dark) { reason?.let { toast("外观：$it") }; (pages[Tab.SETTINGS] as? SettingsPage)?.onShow(); return }
        if (overlays.isNotEmpty() && reason == null) return
        intent.putExtra("tab", current.name)
        intent.putExtra("skipSplash", true)
        intent.putExtra("themeRecreate", true)
        (pages[Tab.SETTINGS] as? SettingsPage)?.let { if (current == Tab.SETTINGS) intent.putExtra("cat", it.categoryName) }
        reason?.let { intent.putExtra("toast", "外观：$it") }
        recreate()
    }

    /** Real-time TV overscan safe-zone calibration (0% / 3% / 5%) without restarting. */
    fun applyOverscan(animate: Boolean = true) {
        val factor = 1f - (Prefs.overscan / 100f)
        if (!animate) { stage.scaleX = factor; stage.scaleY = factor; return }
        stage.animate().scaleX(factor).scaleY(factor).setDuration(220).setInterpolator(DecelerateInterpolator(1.6f)).start()
    }

    // ---------------- top bar ----------------
    private fun buildTopBar() {
        topBarWrap = FrameLayout(this).apply { clipChildren = false }
        // Warm porcelain fade scrim behind top bar so scrolled cards glide softly beneath.
        topBarWrap.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Ui.BG, Ui.alpha(Ui.BG, 0xF2), Ui.alpha(Ui.BG, 0))
            )
        }, FrameLayout.LayoutParams(-1, u(184)))

        val bar = FrameLayout(this).apply { clipChildren = false }
        topBarWrap.addView(bar, FrameLayout.LayoutParams(-1, u(72)).apply { topMargin = u(64) })

        // Left group: Brand + TabBar in horizontal flow (zero risk of colliding with right status pill).
        val beeAccent = if (Ui.dark) 0xFFFFB800.toInt() else 0xFFD98A00.toInt()
        val brandWordmark = android.text.SpannableString("TVBee").apply {
            setSpan(android.text.style.ForegroundColorSpan(beeAccent), 2, 5, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val brand = hbox(14).apply {
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_launcher)
            }, lp(u(42), u(42)))
            addView(hbox(5, Gravity.CENTER_VERTICAL).apply {
                addView(label(brandWordmark, 28, Ui.INK, W.BOLD, -0.025f))
                addView(label("助手", 24, Ui.alpha(Ui.INK, 0xD6), W.MED, 0.01f).apply {
                    translationY = Ui.uf(0.5f)
                })
            })
        }

        tabBar = hbox(4).apply { clipChildren = false }
        for (t in Tab.values()) {
            val tv = label(t.title, 24, Ui.TER, W.MED).apply {
                gravity = Gravity.CENTER
                setPadding(u(24), u(12), u(24), u(14))
            }
            val isRedDot = t == Tab.SETTINGS
            val dotSize = if (isRedDot) u(10) else u(8)
            val dot = View(this).apply {
                background = Ui.oval(if (isRedDot) Ui.RED else Ui.BEE)
                visibility = View.GONE
            }
            val holder = FrameLayout(this).apply {
                isFocusable = true; isClickable = true; clipChildren = false
                addView(tv, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                addView(dot, FrameLayout.LayoutParams(dotSize, dotSize, Gravity.END or Gravity.TOP).apply { topMargin = u(10); rightMargin = u(12) })
                setTag(R.id.tag_scale, 1.05f)
                setOnFocusChangeListener { v, f ->
                    styleTab(t)
                    v.animate().cancel()
                    v.animate()
                        .scaleX(if (f) 1.05f else 1f)
                        .scaleY(if (f) 1.05f else 1f)
                        .setDuration(if (f) 170 else 130)
                        .setInterpolator(DecelerateInterpolator(1.8f))
                        .start()
                    if (f && t != current) scheduleSwitch(t)
                }
                setOnClickListener { select(t, focusPage = true) }
            }
            tabHolders[t] = holder
            tabLabels[t] = tv
            tabBadges[t] = dot
            tabBar.addView(holder)
        }

        val leftCluster = hbox(56).apply { clipChildren = false; addView(brand); addView(tabBar) }
        bar.addView(leftCluster, FrameLayout.LayoutParams(-2, -1, Gravity.START).apply { leftMargin = u(Ui.MX) })
        stage.addView(topBarWrap, FrameLayout.LayoutParams(-1, u(184)))
    }

    /** Clean 3-state separation: unfocused active tab gets a subtle honey bottom bar; focused tab flips to solid obsidian. */
    private fun styleTab(t: Tab) {
        val h = tabHolders[t] ?: return
        val tv = tabLabels[t] ?: return
        val focused = h.isFocused
        val active = t == current
        h.background = when {
            focused -> Ui.round(Ui.INK, 999)
            active -> TabActiveDrawable()
            else -> null
        }
        tv.setTextColor(when {
            focused -> Ui.ON_INK
            active -> Ui.INK
            else -> Ui.TER
        })
        tv.typeface = Ui.medium
    }

    private fun scheduleSwitch(t: Tab) {
        Async.cancel(switchPending)
        switchPending = Async.later(130) { if (tabHolders[t]?.isFocused == true) select(t, focusPage = false) }
    }

    fun page(t: Tab): Page = pages[t] ?: when (t) {
        Tab.CODE -> CodePage(this)
        Tab.SEARCH -> SearchPage(this)
        Tab.PUSH -> PushPage(this)
        Tab.ESSENTIALS -> EssentialsPage(this)
        Tab.APPS -> AppsPage(this)
        Tab.SETTINGS -> SettingsPage(this)
    }.also { p ->
        pages[t] = p
        p.root.visibility = View.GONE
        pageHost.addView(p.root, FrameLayout.LayoutParams(-1, -1))
    }

    fun select(t: Tab, focusPage: Boolean) {
        val dir = if (t.ordinal >= current.ordinal) 1f else -1f
        if (t != current) {
            pages[current]?.let { it.onHide(); it.root.visibility = View.GONE }
            current = t
        }
        val p = page(t)
        if (p.root.visibility != View.VISIBLE) {
            p.root.visibility = View.VISIBLE
            p.root.alpha = 0f
            p.root.translationX = dir * Ui.uf(26)
            p.root.translationY = 0f
            p.root.animate().alpha(1f).translationX(0f).setDuration(210).setInterpolator(DecelerateInterpolator(1.8f)).start()
            p.onShow()
        }
        Tab.values().forEach { styleTab(it) }
        Umeng.onTabChanged(t.name)
        if (focusPage) focusPage()
    }

    fun focusPage() {
        val p = pages[current] ?: return
        val target = p.lastFocus?.takeIf { it.isShown && it.isFocusable } ?: p.first()
        if (target == null || !target.requestFocus()) tabHolders[current]?.requestFocus()
    }

    fun focusTab() { tabHolders[current]?.requestFocus() }

    private fun rememberFocus(v: View?) {
        v ?: return
        overlays.lastOrNull()?.let { if (isInside(v, it.root)) it.lastFocus = v; return }
        pages[current]?.let { if (isInside(v, it.root)) it.lastFocus = v }
    }

    private fun isInside(v: View, parent: View): Boolean {
        var p: Any? = v
        while (p is View) { if (p === parent) return true; p = p.parent }
        return false
    }

    // ---------------- status + badges + clock ----------------
    fun refreshBadges() {
        tabBadges[Tab.PUSH]?.visibility = if (deferred.isNotEmpty()) View.VISIBLE else View.GONE
        val appsPage = pages[Tab.APPS] as? AppsPage
        val hasAppBadge = usbApkCount > 0 || (appsPage?.updateCount ?: 0) > 0
        tabBadges[Tab.APPS]?.visibility = if (hasAppBadge) View.VISIBLE else View.GONE
        tabBadges[Tab.SETTINGS]?.visibility = if (UpdateManager.shouldShowBadge()) View.VISIBLE else View.GONE
    }

    private fun maybePromptStartupUpdate() {
        if (splash != null || isFinishing) return
        val info = UpdateManager.latest ?: return
        if (!UpdateManager.hasUpdate()) return
        if (find(UpdateOverlay::class.java) != null) return
        val isForce = info.level == UpdateLevel.FORCE
        if (!isForce && (!pendingStartupUpdateCheck || startupUpdatePrompted)) return
        pendingStartupUpdateCheck = false
        if (!UpdateManager.shouldAutoPrompt(info)) return
        startupUpdatePrompted = true
        open(UpdateOverlay(this, info, manual = false))
    }

    fun refreshStatus() {
        refreshBadges()
    }

    fun toast(msg: String, ms: Long = 2800) {
        toastText.text = msg
        toastWrap.animate().cancel()
        toastWrap.animate().alpha(1f).translationY(0f).setDuration(190).setInterpolator(DecelerateInterpolator(1.6f)).start()
        Async.cancel(toastHide)
        toastHide = Async.later(ms) {
            toastWrap.animate().alpha(0f).translationY(-Ui.uf(16)).setDuration(220).start()
        }
    }

    // ---------------- overlays ----------------
    fun open(o: Overlay) {
        overlays.addLast(o)
        overlayHost.addView(o.root, FrameLayout.LayoutParams(-1, -1))
        o.root.alpha = 0f
        if (o.isModal) {
            o.root.animate().alpha(1f).setDuration(200).start()
            pageHost.animate().scaleX(0.985f).scaleY(0.985f).setDuration(220).setInterpolator(DecelerateInterpolator(1.6f)).start()
        } else {
            o.root.scaleX = 1.018f; o.root.scaleY = 1.018f
            o.root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).setInterpolator(DecelerateInterpolator(1.8f)).start()
            pageHost.animate().alpha(0f).setDuration(150).start()
            topBarWrap.animate().alpha(0f).setDuration(150).start()
        }
        o.root.post { (o.first() ?: firstFocusable(o.root))?.requestFocus() }
    }

    fun close(o: Overlay) {
        if (!overlays.remove(o)) return
        o.root.animate().alpha(0f).setDuration(160).withEndAction { overlayHost.removeView(o.root) }.start()
        o.onClosed()
        val top = overlays.lastOrNull()
        val hasFullscreen = overlays.any { !it.isModal }
        if (!hasFullscreen) {
            pageHost.animate().alpha(1f).scaleX(if (top?.isModal == true) 0.985f else 1f).scaleY(if (top?.isModal == true) 0.985f else 1f).setDuration(200).start()
            topBarWrap.animate().alpha(1f).setDuration(200).start()
        }
        if (top != null) (top.lastFocus?.takeIf { it.isShown && it.isFocusable } ?: top.first() ?: firstFocusable(top.root))?.requestFocus()
        else focusPage()
    }

    fun top(): Overlay? = overlays.lastOrNull()
    fun <T : Overlay> find(c: Class<T>): T? = overlays.filterIsInstance(c).firstOrNull()

    /** Every install starts here: checks permission first, so a new TV never downloads only to fail. */
    fun install(list: List<app.tvbee.install.Task>, show: Boolean = true) {
        if (list.isEmpty()) return
        if (!InstallManager.canInstallNow()) {
            find(app.tvbee.overlays.PermissionGate::class.java)?.let { close(it) }
            open(app.tvbee.overlays.PermissionGate(this, list)); return
        }
        InstallManager.enqueue(list)
        if (show) openInstalls()
    }

    fun openInstalls() {
        find(InstallOverlay::class.java)?.let { return }
        open(InstallOverlay(this))
    }

    private fun firstFocusable(v: View): View? {
        if (v.isFocusable && v.isShown) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) firstFocusable(v.getChildAt(i))?.let { return it }
        return null
    }

    // ---------------- keys ----------------
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        splash?.let {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0 && it.canSkipByKey()) it.dismiss()
            return true
        }
        val code = e.keyCode
        if (e.action == KeyEvent.ACTION_DOWN) {
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    if (top()?.onKey(code, e) == true) return true
                    if (top() == null && pages[current]?.onKey(code, e) == true) return true
                    return moveFocus(code)
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    currentFocus?.let { v ->
                        if (e.repeatCount == 0) {
                            press(v, true)
                            Ui.clickSound(v)
                        }
                    }
                }
                KeyEvent.KEYCODE_MENU -> {
                    @Suppress("UNCHECKED_CAST")
                    (currentFocus?.getTag(R.id.tag_menu) as? (() -> Unit))?.let { Ui.clickSound(currentFocus); it(); return true }
                }
                KeyEvent.KEYCODE_BACK -> { if (e.repeatCount == 0) back(); return true }
            }
            if (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 || code in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9) {
                if (top()?.onKey(code, e) == true) return true
                if (top() == null) {
                    val digit = if (code in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) code - KeyEvent.KEYCODE_0 else code - KeyEvent.KEYCODE_NUMPAD_0
                    if (current != Tab.CODE) {
                        // Any digit from another tab jumps to the code page and starts typing there.
                        if (digit in 0..9) {
                            select(Tab.CODE, focusPage = true)
                            if (page(Tab.CODE).onKey(code, e)) return true
                        }
                    } else if (page(Tab.CODE).onKey(code, e)) return true
                }
            }
            if (top()?.onKey(code, e) == true) return true
            if (top() == null && pages[current]?.onKey(code, e) == true) return true
        } else if (e.action == KeyEvent.ACTION_UP) {
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
                currentFocus?.let { press(it, false) }
            }
            if (code == KeyEvent.KEYCODE_BACK) return true
        }
        return super.dispatchKeyEvent(e)
    }

    private fun press(v: View, down: Boolean) {
        val s = (v.getTag(R.id.tag_scale) as? Float) ?: return
        val target = if (down) s * 0.945f else s
        v.animate().scaleX(target).scaleY(target).setDuration(if (down) 75 else 145).start()
    }

    /** FocusFinder throws (Android 4.4) when the focused view is outside the scope, so check first. */
    private fun nextIn(scope: ViewGroup, f: View, dir: Int): View? =
        if (isInside(f, scope)) FocusFinder.getInstance().findNextFocus(scope, f, dir) else null

    private fun moveFocus(code: Int): Boolean {
        val dir = when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP
            KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN
            KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
            else -> View.FOCUS_RIGHT
        }
        val f = currentFocus
        val o = top()
        if (o != null) {
            val scope = o.root as ViewGroup
            if (f == null || !isInside(f, scope)) { (o.lastFocus ?: o.first() ?: firstFocusable(scope))?.requestFocus(); return true }
            nextIn(scope, f, dir)?.requestFocus()
            return true
        }
        val page = pages[current]!!
        if (f == null) { focusPage(); return true }
        if (isInside(f, tabBar)) {
            when (dir) {
                View.FOCUS_DOWN -> { focusPage(); return true }
                View.FOCUS_UP -> return true
                else -> { nextIn(tabBar, f, dir)?.requestFocus(); return true }
            }
        }
        val scope = page.root as ViewGroup
        val next = nextIn(scope, f, dir)
        if (next != null) { next.requestFocus(); return true }
        if (dir == View.FOCUS_UP) focusTab()
        return true
    }

    private fun back() {
        val o = top()
        if (o != null) { if (!o.onBack()) close(o); return }
        val f = currentFocus
        if (f != null && isInside(f, pages[current]!!.root)) { if (!pages[current]!!.onBack()) focusTab(); return }
        if (current != Tab.CODE) { select(Tab.CODE, focusPage = false); focusTab(); return }
        val now = System.currentTimeMillis()
        if (now - exitArmedAt < 2200) { finish(); return }
        exitArmedAt = now
        toast(if (InstallManager.busy()) "再按一次返回键退出，正在进行的安装会被中断" else "再按一次返回键退出 TVBee助手")
    }

    // ---------------- USB hot-plug ----------------
    private fun scanUsbHotPlug(mounted: Boolean) {
        Async.run({
            var n = 0
            File("/storage").listFiles()?.filter { it.isDirectory && it.name != "emulated" && it.name != "self" }?.forEach { drive ->
                listOf(drive, File(drive, "TVBee"), File(drive, "Download")).forEach { dir ->
                    n += dir.listFiles()?.count { it.isFile && it.name.endsWith(".apk", true) } ?: 0
                }
            }
            n
        }) { r ->
            usbApkCount = r.getOrDefault(0)
            refreshBadges()
            (pages[Tab.APPS] as? AppsPage)?.onUsbChanged()
            if (mounted && usbApkCount > 0) {
                toast("已接入 U 盘 · 发现 $usbApkCount 个安装包，可到「我的应用 › 本地安装包」查看", 4500)
            } else if (mounted) {
                toast("已接入 U 盘，未在根目录或 TVBee 文件夹找到 .apk")
            }
        }
    }

    // ---------------- push listening (only while TVBee is open) ----------------
    /**
     * Debug builds only: `am broadcast -a app.tvbee.SNAP` writes TVBee's own window to
     * <external cache>/snap.png at half size. Some boxes (HiSilicon) can't run screencap without root.
     */
    private val snapReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: android.content.Intent) {
            val v = window.decorView
            if (v.width == 0) return
            val bmp = android.graphics.Bitmap.createBitmap(v.width / 2, v.height / 2, android.graphics.Bitmap.Config.RGB_565)
            val canvas = android.graphics.Canvas(bmp); canvas.scale(0.5f, 0.5f); v.draw(canvas)
            val out = java.io.File(externalCacheDir, "snap.png")
            out.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        Umeng.onResume(this, current.name)
        app.tvbee.install.LegacyInstaller.resumedAt = System.currentTimeMillis()
        if (BuildConfig.DEBUG) registerReceiverCompat(snapReceiver, IntentFilter("app.tvbee.SNAP"), exported = true)
        pages[current]?.onShow()
        overlays.lastOrNull()?.onResume()
        InstallManager.probeAdb()
        InstallManager.resumeBlocked().let { n -> if (n > 0) { toast("已获得安装权限，继续安装 $n 个应用"); openInstalls() } }
        startPush()
        intent.getStringExtra("toast")?.let { intent.removeExtra("toast"); Async.later(400) { toast(it) } }
        Async.later(300) { applyThemeIfChanged() }
    }

    override fun onPause() {
        resumed = false
        Umeng.onPause(this)
        if (BuildConfig.DEBUG) runCatching { unregisterReceiver(snapReceiver) }
        stopPush()
        super.onPause()
    }

    fun registerTv(refresh: Boolean = false, done: (() -> Unit)? = null) {
        Async.run({
            Api.post(
                "/api/tv/register",
                JSONObject()
                    .put("tvId", Prefs.tvId)
                    .put("name", Prefs.tvName)
                    .put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
                    .put("versionCode", BuildConfig.VERSION_CODE)
                    .put("versionName", BuildConfig.VERSION_NAME)
                    .put("sdk", Build.VERSION.SDK_INT)
                    .put("abi", app.tvbee.net.Pm.abis.joinToString(","))
                    .put("refresh", refresh)
            )
        }) { r ->
            r.onSuccess { j ->
                serverOk = true
                val webBase = j.optString("webBase").ifEmpty { j.optString("base") }
                if (webBase.isNotEmpty()) serverBase = webBase
                val apiBase = j.optString("apiBase").takeIf { it.isNotEmpty() }
                val backupsArr = j.optJSONArray("backupApis")
                val backups = if (backupsArr == null) emptyList() else List(backupsArr.length()) { backupsArr.optString(it) }
                Prefs.applyRemoteApiConfig(apiBase, backups)
                pushCode = j.optString("pushCode")
                pushUrl = j.optString("pushUrl")
                pushExpiresAt = j.optLong("expiresAt")
                val arr = j.optJSONArray("trusted")
                trusted = if (arr == null) emptyList() else List(arr.length()) { arr.getJSONObject(it) }
                val barr = j.optJSONArray("blocked")
                blocked = if (barr == null) emptyList() else List(barr.length()) { barr.getJSONObject(it) }
            }.onFailure { serverOk = false }
            refreshStatus()
            (pages[Tab.CODE] as? CodePage)?.onServerBaseChanged()
            (pages[Tab.PUSH] as? PushPage)?.render()
            (pages[Tab.SETTINGS] as? SettingsPage)?.onShow()
            done?.invoke()
        }
    }

    fun restartPushPolling() {
        stopPush()
        if (resumed) startPush()
    }

    private fun stopPush() {
        pushThread?.interrupt()
        pushThread = null
    }

    private fun startPush() {
        if (pushThread != null) return
        registerTv()
        if (!Prefs.pushEnabled) return
        pushThread = Thread({
            while (!Thread.currentThread().isInterrupted) {
                try {
                    val j = Api.get("/api/tv/${Prefs.tvId}/events", timeout = 35000)
                    if (serverOk != true) Async.ui { serverOk = true; refreshStatus() }
                    val ev = j.optJSONArray("events")
                    if (ev != null) for (i in 0 until ev.length()) {
                        val o = ev.getJSONObject(i)
                        if (o.optString("type") == "connected") {
                            Async.ui {
                                phoneConnectedAt = System.currentTimeMillis()
                                (pages[Tab.PUSH] as? PushPage)?.onPhoneConnected()
                            }
                            continue
                        }
                        val id = o.optString("id")
                        if (id.isNotEmpty() && seenPushes.add(id)) Async.ui { onPush(o) }
                    }
                } catch (e: Exception) {
                    if (e is app.tvbee.net.ApiError && e.status == 404) { Async.ui { registerTv() } }
                    Async.ui { if (serverOk != false) { serverOk = false; refreshStatus() } }
                    try { Thread.sleep(4000) } catch (_: InterruptedException) { return@Thread }
                }
            }
        }, "tvbee-push").apply { isDaemon = true; start() }
    }

    private fun onPush(o: JSONObject) {
        if (!Prefs.pushEnabled) return
        if (find(UpdateOverlay::class.java)?.isForce == true) return
        Umeng.event("push_received", mapOf("trusted" to o.optBoolean("trusted")))
        if (o.optBoolean("trusted")) {
            PushSheet.accept(this, o, trust = false)
            toast("「${o.optJSONObject("from")?.optString("name")}」推送了 ${o.optJSONObject("app")?.optString("name")}，正在安装")
            return
        }
        open(PushSheet(this, o))
    }

    private val statusListener: () -> Unit = { refreshStatus() }
    private val updateListener: () -> Unit = {
        refreshBadges()
        (pages[Tab.SETTINGS] as? SettingsPage)?.onUpdateStateChanged()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(usbReceiver) }
        InstallManager.unlisten(statusListener)
        UpdateManager.unlisten(updateListener)
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        pages[current]?.onShow(); focusPage()
    }

}
