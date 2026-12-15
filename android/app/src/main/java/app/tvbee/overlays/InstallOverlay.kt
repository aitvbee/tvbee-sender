package app.tvbee.overlays

import app.tvbee.ui.z
import app.tvbee.ui.roundClip
import app.tvbee.ui.tz
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.tvbee.MainActivity
import app.tvbee.Overlay
import app.tvbee.install.Channel
import app.tvbee.install.InstallManager
import app.tvbee.install.Stage
import app.tvbee.install.Task
import app.tvbee.net.Icons
import app.tvbee.net.Prefs
import app.tvbee.ui.Looks
import app.tvbee.ui.Monogram
import app.tvbee.ui.ProgressBarView
import app.tvbee.ui.TvScrollView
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

/**
 * Full-screen install cockpit with zero-rebuild incremental updates (butter smooth at 10Hz ticks),
 * scrollable focusable queue for inspecting any failed task, active download cancellation,
 * and one-click "uninstall old & reinstall" recovery for signature conflicts.
 */
class InstallOverlay(a: MainActivity) : Overlay(a) {
    override val root = FrameLayout(a).apply { background = WarmCanvasDrawable(); clipChildren = false }

    private val icon = ImageView(a).apply {
        roundClip()
        scaleType = ImageView.ScaleType.FIT_CENTER
        background = Ui.round(Ui.ICON_BG, 44)
    }
    private val eyebrow = a.label("", 22, Ui.BEE_DEEP, W.MED, 0.04f)
    private val title = a.label("", 64, Ui.INK, W.LIGHT, -0.01f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val sub = a.label("", 22, Ui.TER).tnum()
    private val bar = ProgressBarView(a)
    private val barL = a.label("", 21, Ui.SUB).tnum()
    private val barR = a.label("", 21, Ui.TER).tnum()

    // Reusable 4-step pipeline holders (created once, updated in-place!)
    private class StepHolder(val col: LinearLayout, val rule: TopRule, val badge: TextView, val name: TextView, val detail: TextView)
    private val stepHolders = mutableListOf<StepHolder>()

    private val notice = a.hbox(20).apply {
        background = Ui.round(Ui.PLATE, 24)
        setPadding(u(28), u(22), u(24), u(22))
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false; clipToPadding = false
    }
    private val noticeIcon = a.label("i", 22, Ui.INK, W.BOLD).apply { gravity = Gravity.CENTER; background = Ui.oval(Ui.BEE) }
    private val noticeTitle = a.label("", 23, Ui.INK, W.MED).apply { maxLines = 2 }
    private val noticeSub = a.label("", 20, Ui.SUB).apply { maxLines = 2 }
    private val noticeBtnText = a.label("", 21, Ui.INK, W.MED)
    private val noticeBtn = a.hbox().apply { setPadding(u(24), u(14), u(24), u(14)); addView(noticeBtnText) }
    private var noticeAction: (() -> Unit)? = null

    private val qHead = a.label("", 20, Ui.TER).tnum()
    private val qList = a.vbox(8).apply { clipChildren = false; clipToPadding = false; setPadding(u(6), u(6), u(6), u(14)) }
    private val qScroll = TvScrollView(a, topSafePx = 20, bottomSafePx = 28).apply { addView(qList) }

    private class QueueHolder(
        val task: Task,
        val row: LinearLayout,
        val iv: ImageView,
        val title: TextView,
        val sub: TextView,
        val miniBar: ProgressBarView,
        val state: TextView,
        var iconLoadedDone: Boolean = false
    )
    private val queueHolders = mutableListOf<QueueHolder>()
    private var lastTaskIds: List<Int> = emptyList()
    private var inspectedTask: Task? = null

    private val mainText = a.label("在后台继续", 23, Ui.INK, W.MED)
    private val mainBtn = a.hbox().apply { gravity = Gravity.CENTER; addView(mainText) }
    private val secText = a.label("", 22, Ui.SUB)
    private val secBtn = a.hbox().apply { gravity = Gravity.CENTER; addView(secText) }

    private val listener = { refresh() }
    private var shownIconFor: String? = null
    private var mainAction: () -> Unit = { a.close(this) }
    private var secAction: () -> Unit = {}

    init {
        root.place(a.label("‹  返回键转到后台，安装不中断", 20, Ui.TER), Ui.MX, 74)

        root.place(icon, Ui.MX, Ui.TOP - 40, u(180), u(180))
        root.place(a.vbox().apply {
            addView(eyebrow)
            addView(title, lp().apply { topMargin = u(10) })
            addView(sub, lp().apply { topMargin = u(12) })
        }, Ui.MX + 180 + 48, Ui.TOP - 26, u(800))

        root.place(a.vbox().apply {
            addView(bar, lp(-1, u(6)))
            addView(FrameLayout(a).apply {
                addView(barL, FrameLayout.LayoutParams(-2, -2, Gravity.START))
                addView(barR, FrameLayout.LayoutParams(-2, -2, Gravity.END))
            }, lp(-1, -2).apply { topMargin = u(14) })
        }, Ui.MX, 520, u(1000))

        // Build 4 reusable step indicators once
        val stepsRow = a.hbox(18)
        listOf("下载安装包", "签名与完整性", "静默 / 系统安装", "自动清理").forEach { stepTitle ->
            val rule = TopRule(Ui.LINE, u(2))
            val badge = a.label("•", 18, Ui.TER, W.MED).apply { gravity = Gravity.CENTER }
            val name = a.label(stepTitle, 21, Ui.TER, W.MED)
            val detail = a.label("", 18, Ui.TER).tnum()
            val col = a.vbox(10).apply {
                setPadding(0, u(20), 0, 0)
                background = rule
                addView(a.hbox(10).apply { addView(badge, lp(u(24), u(24))); addView(name) })
                addView(detail)
            }
            stepHolders += StepHolder(col, rule, badge, name, detail)
            stepsRow.addView(col, lp(0, -2, 1f))
        }
        root.place(stepsRow, Ui.MX, 640, u(1000))

        notice.addView(noticeIcon, lp(u(34), u(34)))
        notice.addView(a.vbox(6).apply { addView(noticeTitle); addView(noticeSub) }, lp(0, -2, 1f))
        noticeBtn.look(Looks.primary(999, 1.05f))
        noticeBtn.setOnClickListener { noticeAction?.invoke() }
        notice.addView(noticeBtn)
        root.place(notice, Ui.MX, 800, u(1000))

        // Right-side scrollable queue card
        val queueCard = a.vbox().apply {
            setPadding(0, 0, 0, 0)
            clipChildren = false; clipToPadding = false
        }
        queueCard.addView(FrameLayout(a).apply {
            setPadding(u(16), 0, u(16), 0)
            addView(a.label("队列", 22, Ui.TER, W.MED), FrameLayout.LayoutParams(-2, -2, Gravity.START))
            addView(qHead, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.BOTTOM))
        }, lp(-1, -2))
        queueCard.addView(qScroll, lp(-1, 0, 1f).apply { topMargin = u(16) })

        mainBtn.look(Looks.primary(999, 1.05f))
        mainBtn.setOnClickListener { mainAction() }
        secBtn.look(Looks.onWhite(999, Ui.FILL, 1.05f))
        secBtn.setOnClickListener { secAction() }

        queueCard.addView(mainBtn, lp(-1, u(72)).apply { topMargin = u(14) })
        queueCard.addView(secBtn, lp(-1, u(68)).apply { topMargin = u(12) })
        root.place(queueCard, 1920 - Ui.MX - 500, Ui.TOP - 40, u(500), u(1080 - Ui.TOP + 40 - 64))

        InstallManager.listen(listener)
        refresh()
    }

    override fun first(): View = mainBtn

    override fun onClosed() {
        InstallManager.unlisten(listener)
        if (!InstallManager.busy()) InstallManager.clearFinished()
        else a.toast("安装在后台继续，右上角可随时查看进度")
    }

    private fun refresh() {
        val all = InstallManager.active()
        if (all.isEmpty()) { a.close(this); return }

        val running = all.firstOrNull { !it.finished && it.stage != Stage.QUEUED } ?: all.firstOrNull { !it.finished }
        val allFinished = running == null
        val doneCount = all.count { it.stage == Stage.DONE || it.stage == Stage.SKIPPED }
        val failed = all.filter { it.stage == Stage.FAILED }

        // If user focused a specific task in the queue, show its details; otherwise track current active or last task
        val cur = inspectedTask?.takeIf { it in all } ?: running ?: failed.firstOrNull() ?: all.last()
        val idx = all.indexOf(cur) + 1

        val iconKey = "${cur.pkg}:${cur.title}:${cur.stage == Stage.DONE}"
        if (shownIconFor != iconKey) {
            shownIconFor = iconKey
            val app = cur.app
            val local = cur.localFile
            when {
                app != null -> Icons.load(app) { icon.setImageDrawable(it) }
                local != null && local.exists() -> Icons.loadLocalApk(local, cur.title) { icon.setImageDrawable(it) }
                cur.pkg.isNotEmpty() -> icon.setImageDrawable(Icons.ofPackage(cur.pkg, cur.title))
                else -> icon.setImageDrawable(Monogram(cur.title))
            }
            icon.scaleX = 0.92f; icon.scaleY = 0.92f; icon.animate().scaleX(1f).scaleY(1f).setDuration(220).start()
        }

        if (allFinished && inspectedTask == null) {
            val allOk = failed.isEmpty()
            eyebrow.text = if (allOk) "✓ 安装完成" else "安装结束"
            eyebrow.setTextColor(if (allOk) Ui.GREEN else Ui.RED)
            title.text = when {
                allOk && all.size == 1 -> "${cur.title} 装好了"
                allOk -> "全部 ${all.size} 个应用装好了"
                else -> "装好 $doneCount 个，${failed.size} 个未成功"
            }
            sub.text = if (allOk) "已在电视桌面就绪" + if (Prefs.autoDelete) " · 安装包已自动清理" else ""
            else "可在右侧队列选中失败项查看具体诊断，处理后一键重试"
            bar.setFillColor(if (allOk) Ui.GREEN else Ui.BEE)
            bar.set(1f)
            barL.text = "$doneCount / ${all.size} 完成"
            barR.text = if (failed.isNotEmpty()) "${failed.size} 个失败" else ""

            val singleDone = all.singleOrNull()?.takeIf { it.stage == Stage.DONE }
            if (singleDone != null) {
                mainText.text = "打开 ${singleDone.title}"
                mainAction = { ResultOverlay.launch(a, singleDone.pkg, singleDone.title); a.close(this) }
                secBtn.visibility = View.VISIBLE
                secText.text = "返回上一页"
                secAction = { a.close(this) }
            } else if (failed.isNotEmpty()) {
                mainText.text = "重试失败的 ${failed.size} 个"
                mainAction = {
                    inspectedTask = null
                    InstallManager.enqueue(failed.map { Task(it.app, it.localFile, it.title, it.source, it.pushId, it.code) })
                }
                secBtn.visibility = View.VISIBLE
                secText.text = "关闭"
                secAction = { a.close(this) }
            } else {
                mainText.text = "完成"
                mainAction = { a.close(this) }
                secBtn.visibility = View.GONE
            }
        } else {
            eyebrow.text = if (cur.stage == Stage.FAILED) "安装失败 · 第 $idx 个，共 ${all.size} 个"
            else if (cur.stage == Stage.DONE) "✓ 已装好 · 第 $idx 个，共 ${all.size} 个"
            else "正在安装 · 第 $idx 个，共 ${all.size} 个"
            eyebrow.setTextColor(when (cur.stage) { Stage.FAILED -> Ui.RED; Stage.DONE -> Ui.GREEN; else -> Ui.BEE_DEEP })
            title.text = cur.title
            sub.text = listOfNotNull(mb(cur.total).takeIf { cur.total > 0 }, cur.source).joinToString(" · ")

            bar.setFillColor(when (cur.stage) { Stage.FAILED -> Ui.RED; Stage.DONE -> Ui.GREEN; else -> Ui.BEE })
            bar.set(
                when (cur.stage) {
                    Stage.DOWNLOADING -> cur.progress * 0.9f
                    Stage.QUEUED -> 0f
                    Stage.VERIFYING -> 0.92f
                    Stage.INSTALLING -> 0.96f
                    Stage.CLEANING, Stage.DONE, Stage.SKIPPED -> 1f
                    else -> cur.progress
                },
                animate = cur.stage != Stage.DOWNLOADING
            )
            barL.text = when (cur.stage) {
                Stage.DOWNLOADING -> "下载中 ${(cur.progress * 100).toInt()}%"
                Stage.VERIFYING -> "正在核对 SHA-256 与签名"
                Stage.INSTALLING -> if (cur.awaitingApproval) "等待你在电视弹窗允许调试" else "正在安装 · ${cur.channel?.label ?: ""}"
                Stage.FAILED -> cur.error ?: "安装失败"
                else -> cur.stage.label
            }
            barR.text = if (cur.stage == Stage.DOWNLOADING && cur.speed > 1) {
                "剩余约 ${((cur.total - cur.done) / cur.speed).toInt().coerceAtLeast(1)} 秒 · ${mb(cur.speed.toLong())}/s"
            } else ""

            if (allFinished) {
                mainText.text = if (failed.isNotEmpty()) "重试失败项" else "完成"
                mainAction = {
                    if (failed.isNotEmpty()) {
                        inspectedTask = null
                        InstallManager.enqueue(failed.map { Task(it.app, it.localFile, it.title, it.source, it.pushId, it.code) })
                    } else a.close(this)
                }
                secBtn.visibility = View.VISIBLE
                secText.text = "返回"
                secAction = { a.close(this) }
            } else {
                mainText.text = "在后台继续"
                mainAction = { a.close(this) }
                val cancellable = all.count { it.stage == Stage.QUEUED || it.stage == Stage.DOWNLOADING }
                if (cancellable > 0) {
                    secBtn.visibility = View.VISIBLE
                    val pending = all.count { it.stage == Stage.QUEUED }
                    secText.text = if (pending > 0) "取消下载与剩余 $pending 个" else "取消当前下载"
                    secAction = { InstallManager.cancelActiveOrPending() }
                } else {
                    secBtn.visibility = View.GONE
                }
            }
        }

        updateSteps(cur)
        updateNotice(cur, if (allFinished && inspectedTask == null) failed.firstOrNull() else null)
        qHead.text = "$doneCount / ${all.size} 完成"
        updateQueue(all, cur, allFinished)
    }

    /** Zero-allocation in-place update of the 4 step columns. */
    private fun updateSteps(t: Task) {
        val order = listOf(Stage.DOWNLOADING, Stage.VERIFYING, Stage.INSTALLING, Stage.CLEANING)
        val at = when (t.stage) {
            Stage.DONE, Stage.SKIPPED -> 4
            Stage.QUEUED -> -1
            Stage.FAILED, Stage.CANCELLED -> -2
            else -> order.indexOf(t.stage)
        }
        val details = listOf(
            if (t.app == null) "本地安装包" else listOfNotNull(mb(t.total).takeIf { t.total > 0 }, if (t.app.official) t.app.origin else "断点续传").joinToString(" · "),
            if (t.app?.official == true) "包名与官方签名比对" else "SHA-256 与签名比对",
            t.channel?.label ?: if (InstallManager.adbState == InstallManager.AdbState.READY) "本机 ADB 静默" else "自动选择通道",
            if (Prefs.autoDelete) "成功后自动删除" else "保留安装包"
        )
        val failedAt = when {
            t.channel != null -> 2
            t.done >= t.total && t.total > 0 -> 1
            else -> 0
        }
        stepHolders.forEachIndexed { i, h ->
            val state = when { at == -2 && i == failedAt -> 3; i < at -> 0; i == at -> 1; else -> 2 }
            h.rule.setColor(when (state) { 0 -> Ui.GREEN; 1 -> Ui.BEE; 3 -> Ui.RED; else -> Ui.LINE })
            when (state) {
                0 -> { h.badge.text = "✓"; h.badge.setTextColor(Ui.GREEN) }
                1 -> { h.badge.text = "●"; h.badge.setTextColor(Ui.BEE) }
                3 -> { h.badge.text = "!"; h.badge.setTextColor(Ui.RED) }
                else -> { h.badge.text = "○"; h.badge.setTextColor(Ui.TER) }
            }
            h.name.setTextColor(if (state == 2) Ui.TER else Ui.INK)
            h.detail.text = details[i]
        }
    }

    private fun updateNotice(cur: Task, fallbackFailed: Task?) {
        val failTask = if (cur.stage == Stage.FAILED) cur else fallbackFailed
        noticeAction = null
        when {
            failTask != null -> {
                notice.visibility = View.VISIBLE
                notice.background = Ui.round(Ui.PLATE, 24)
                noticeIcon.text = "!"; noticeIcon.background = Ui.oval(Ui.RED_SOFT); noticeIcon.setTextColor(Ui.RED)
                noticeTitle.text = "${failTask.title}：${failTask.error}"
                noticeSub.text = "诊断码 ${failTask.errorCode} · ${Build.MODEL} · Android ${Build.VERSION.RELEASE}"
                when (failTask.errorCode) {
                    "E-SIGN" -> {
                        noticeBtnText.text = "卸载旧版并重装"
                        noticeBtn.visibility = View.VISIBLE
                        noticeAction = {
                            a.toast("正在卸载旧版并准备重装 ${failTask.title}…")
                            InstallManager.reinstallAfterUninstall(
                                failTask,
                                onFallbackSystemUninstall = { pkg ->
                                    a.toast("请在系统弹窗确认卸载旧版，完成后点重试", 4500)
                                    runCatching { a.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg"))) }
                                },
                                onRequeued = {
                                    inspectedTask = null
                                    a.toast("已静默卸载旧版，正在重新安装 ${failTask.title}")
                                }
                            )
                        }
                    }
                    "E-UNKNOWN-SOURCES" -> {
                        if (Build.VERSION.SDK_INT >= 26) {
                            noticeBtnText.text = "去开启权限"
                            noticeBtn.visibility = View.VISIBLE
                            noticeAction = {
                                runCatching { a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}"))) }
                                    .onFailure { a.toast("请在系统设置里找到「安装未知应用」") }
                            }
                        } else {
                            // Android 4.4–7: one global "Unknown sources" switch under Security
                            noticeBtnText.text = "去打开「未知来源」"
                            noticeBtn.visibility = View.VISIBLE
                            noticeAction = {
                                runCatching { a.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
                                    .onFailure { a.toast("请在 设置 › 安全 里打开「未知来源」") }
                            }
                        }
                    }
                    else -> {
                        noticeBtnText.text = "单独重试"
                        noticeBtn.visibility = View.VISIBLE
                        noticeAction = {
                            inspectedTask = null
                            InstallManager.enqueue(listOf(Task(failTask.app, failTask.localFile, failTask.title, failTask.source, failTask.pushId, failTask.code)))
                        }
                    }
                }
            }
            cur.notice != null -> {
                notice.visibility = View.VISIBLE
                notice.background = Ui.round(Ui.PLATE, 24)
                noticeIcon.text = "i"; noticeIcon.background = Ui.oval(Ui.BEE); noticeIcon.setTextColor(Ui.INK)
                val n = cur.notice!!
                noticeTitle.text = if (cur.awaitingApproval) "请在电视弹窗里选择「始终允许」" else n.substringBefore("，")
                noticeSub.text = if (cur.awaitingApproval) "这一步只需确认一次，以后安装与卸载都将全自动静默完成" else n.substringAfter("，", "")
                noticeBtn.visibility = View.GONE
            }
            else -> notice.visibility = View.INVISIBLE
        }
    }

    /** Rebuilds queue rows ONLY when task list changes; otherwise updates in-place with zero flicker. */
    private fun updateQueue(all: List<Task>, cur: Task, allFinished: Boolean) {
        val ids = all.map { System.identityHashCode(it) }
        if (ids != lastTaskIds) {
            lastTaskIds = ids
            qList.removeAllViews(); queueHolders.clear()
            for (t in all) {
                val iv = ImageView(a).apply {
                    roundClip()
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    background = Ui.round(Ui.PLATE, 14)
                }
                when {
                    t.app != null -> Icons.load(t.app) { iv.setImageDrawable(it) }
                    t.localFile != null && t.localFile.exists() -> Icons.loadLocalApk(t.localFile, t.title) { iv.setImageDrawable(it) }
                    else -> iv.setImageDrawable(Monogram(t.title))
                }
                val titleV = a.label(t.title, 22, Ui.INK, W.MED)
                val subV = a.label("", 18, Ui.TER).tnum()
                val miniBar = ProgressBarView(a)
                val stateV = a.label("", 19, Ui.TER, W.MED).tnum()
                val row = a.hbox(16).apply {
                    setPadding(u(16), u(10), u(16), u(10)); clipChildren = false
                    addView(iv, lp(u(54), u(54)))
                    addView(a.vbox(5).apply { addView(titleV); addView(subV); addView(miniBar, lp(-1, u(5))) }, lp(0, -2, 1f))
                    addView(stateV)
                    look(Looks.card(20, 1.03f, 0) { f ->
                        if (f) { inspectedTask = t; refresh() }
                    })
                    setOnClickListener {
                        inspectedTask = t
                        if (t.stage == Stage.DONE && t.pkg.isNotEmpty()) ResultOverlay.launch(a, t.pkg, t.title)
                        else if (t.stage == Stage.FAILED) {
                            inspectedTask = null
                            InstallManager.enqueue(listOf(Task(t.app, t.localFile, t.title, t.source, t.pushId, t.code)))
                        }
                    }
                }
                queueHolders += QueueHolder(t, row, iv, titleV, subV, miniBar, stateV)
                qList.addView(row, lp(-1, u(82)))
            }
        }
        for (h in queueHolders) {
            val t = h.task
            val active = t === cur && !allFinished
            if (t.stage == Stage.DONE && !h.iconLoadedDone && t.app != null) {
                h.iconLoadedDone = true
                Icons.load(t.app) { h.iv.setImageDrawable(it) }
            }
            if (!h.row.isFocused) {
                h.row.background = when {
                    active -> Ui.round(Ui.PLATE, 20)
                    t.stage == Stage.FAILED -> Ui.round(Ui.RED_SOFT, 20)
                    else -> null
                }
            }
            val downloading = t.stage == Stage.DOWNLOADING
            h.miniBar.visibility = if (downloading) View.VISIBLE else View.GONE
            h.sub.visibility = if (downloading) View.GONE else View.VISIBLE
            if (downloading) {
                h.miniBar.set(t.progress, false)
            } else {
                h.sub.text = when (t.stage) {
                    Stage.QUEUED -> if (t.total > 0) mb(t.total) else "排队中"
                    Stage.FAILED -> t.error ?: "失败"
                    Stage.DONE -> if (t.channel == Channel.ADB) "静默安装完成" else "安装完成"
                    else -> t.stage.label
                }
                h.sub.tint(if (t.stage == Stage.FAILED) Ui.RED else Ui.TER)
            }
            h.state.text = when (t.stage) {
                Stage.DONE, Stage.SKIPPED -> "✓ 完成"
                Stage.FAILED -> "✕ 失败"
                Stage.CANCELLED -> "已取消"
                Stage.QUEUED -> "等待"
                Stage.DOWNLOADING -> "${(t.progress * 100).toInt()}%"
                else -> t.stage.label
            }
            h.state.tint(when (t.stage) {
                Stage.FAILED -> Ui.RED
                Stage.DONE, Stage.SKIPPED -> Ui.GREEN
                Stage.DOWNLOADING -> Ui.INK
                else -> Ui.TER
            })
        }
    }
}

/** Coloured top accent rule with live color mutation (avoids drawable reallocation). */
class TopRule(color: Int, private val h: Int) : android.graphics.drawable.Drawable() {
    private val p = android.graphics.Paint().apply { this.color = color }
    fun setColor(c: Int) { if (p.color != c) { p.color = c; invalidateSelf() } }
    override fun draw(c: android.graphics.Canvas) { c.drawRect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), (bounds.top + h).toFloat(), p) }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
