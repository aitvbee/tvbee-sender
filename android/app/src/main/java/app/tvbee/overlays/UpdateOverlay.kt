package app.tvbee.overlays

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
import app.tvbee.BuildConfig
import app.tvbee.MainActivity
import app.tvbee.Overlay
import app.tvbee.R
import app.tvbee.install.InstallManager
import app.tvbee.ui.Looks
import app.tvbee.ui.ProgressBarView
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
import app.tvbee.ui.z
import app.tvbee.update.SelfUpdateSession
import app.tvbee.update.UpdateInfo
import app.tvbee.update.UpdateLevel
import app.tvbee.update.UpdateManager
import app.tvbee.update.UpdateProgress
import app.tvbee.update.UpdateStage

/**
 * Self-update modal dialog supporting 4 reminder tiers:
 * 1. WEAK:       Opened manually from Settings -> Version Update; closable.
 * 2. STANDARD:   Auto-popped on startup; closable; includes "Skip this version" checkbox.
 * 3. SEMI_FORCE: Auto-popped on every startup; closable; NO skip option.
 * 4. FORCE:      Auto-popped on every startup; MUST update or exit the application.
 */
class UpdateOverlay(
    a: MainActivity,
    val info: UpdateInfo,
    private val manual: Boolean = false,
) : Overlay(a) {
    override val isModal = true
    override val root = FrameLayout(a).apply { setBackgroundColor(Ui.SCRIM) }

    val isForce: Boolean get() = info.level == UpdateLevel.FORCE
    private val allowSkip: Boolean get() = info.level == UpdateLevel.STANDARD

    private var skipChecked: Boolean = allowSkip && manual && UpdateManager.isSkipped(info)
    private var stage: UpdateStage = UpdateStage.IDLE
    private var session: SelfUpdateSession? = null
    private var awaitingPermission = false
    private var exitArmedAt = 0L

    private val primaryText = a.label("立即更新", 25, Ui.ON_BEE, W.BOLD)
    private val primaryBtn: LinearLayout
    private val secondaryText = a.label("", 24, if (isForce) Ui.RED else Ui.INK, W.MED)
    private val secondaryBtn: LinearLayout

    private var skipRow: LinearLayout? = null
    private var skipBox: TextView? = null
    private var skipLabel: TextView? = null

    private val progressWrap: LinearLayout
    private val progressBar = ProgressBarView(a, Ui.FILL2, Ui.BEE)
    private val progressL = a.label("", 20, Ui.SUB, W.MED).tnum()
    private val progressR = a.label("", 19, Ui.TER).tnum()

    private val errorBox: LinearLayout
    private val errorTitle = a.label("", 21, Ui.RED, W.MED).apply { maxLines = 2; ellipsize = null }
    private val errorSub = a.label("", 18, Ui.SUB).apply { maxLines = 2; ellipsize = null }

    private val footerHint = a.label("", 19, if (isForce) Ui.RED else Ui.TER).apply {
        gravity = Gravity.CENTER
        maxLines = 2
        ellipsize = null
    }

    init {
        val sheet = a.vbox().apply {
            background = Ui.round(Ui.PLATE, 44, Ui.BORDER, 1)
            setPadding(u(50), u(42), u(50), u(36))
            z(Ui.uf(48))
            clipChildren = false; clipToPadding = false
        }

        // Top header: TVBee icon + tier badge + version transition
        val badgeText = when (info.level) {
            UpdateLevel.FORCE -> "必须更新"
            UpdateLevel.SEMI_FORCE -> "重要更新"
            UpdateLevel.STANDARD -> "发现新版本"
            UpdateLevel.WEAK -> "版本更新"
        }
        val badgeBg = if (isForce) Ui.RED_SOFT else Ui.BEE_SOFT
        val badgeFg = if (isForce) Ui.RED else Ui.BEE_DEEP
        val badge = a.label(badgeText, 19, badgeFg, W.BOLD).apply {
            background = Ui.round(badgeBg, 999)
            setPadding(u(16), u(5), u(16), u(5))
        }

        val verTitle = info.title.takeIf { it.isNotBlank() } ?: "TVBee助手 v${info.versionName.ifEmpty { info.versionCode.toString() }}"
        val sizePart = if (info.size > 0) "  ·  ${mb(info.size)}" else ""
        val verMeta = "当前 v${BuildConfig.VERSION_NAME}  →  新版本 v${info.versionName.ifEmpty { info.versionCode.toString() }}$sizePart"

        sheet.addView(a.hbox(22).apply {
            addView(ImageView(a).apply { setImageResource(R.drawable.ic_launcher) }, lp(u(76), u(76)))
            addView(a.vbox(8).apply {
                addView(a.hbox(12).apply { addView(badge) })
                addView(a.label(verTitle, 34, Ui.INK, W.MED))
                addView(a.label(verMeta, 20, Ui.SUB).tnum())
            }, lp(0, -2, 1f))
        }, lp(-1, -2))

        // Release notes box
        val notesText = info.notes.trim().ifEmpty { "优化系统稳定性与使用体验，建议升级至最新版本。" }
        val notesBody = a.label(notesText, 22, Ui.INK).apply {
            maxLines = 40
            ellipsize = null
            setLineSpacing(0f, 1.35f)
        }
        val notesBox = a.vbox(10).apply {
            background = Ui.round(Ui.BG, 24)
            setPadding(u(26), u(20), u(26), u(22))
            addView(a.label("更新内容", 19, Ui.TER, W.MED))
            val scroll = TvScrollView(a, topSafePx = 12, bottomSafePx = 12).apply {
                addView(notesBody, FrameLayout.LayoutParams(-1, -2))
            }
            addView(scroll, lp(-1, -2))
        }
        // Constrain tall release notes so buttons always stay comfortably inside the 1080p canvas
        val notesMaxH = if (notesText.count { it == '\n' } >= 5 || notesText.length > 160) u(240) else -2
        sheet.addView(notesBox, lp(-1, notesMaxH).apply { topMargin = u(24) })

        // Inline progress block (visible once download/install begins)
        progressWrap = a.vbox(10).apply {
            visibility = View.GONE
            addView(progressBar, lp(-1, u(8)))
            addView(FrameLayout(a).apply {
                addView(progressL, FrameLayout.LayoutParams(-2, -2, Gravity.START))
                addView(progressR, FrameLayout.LayoutParams(-2, -2, Gravity.END))
            }, lp(-1, -2))
        }
        sheet.addView(progressWrap, lp(-1, -2).apply { topMargin = u(22) })

        // Inline error / permission notice block
        errorBox = a.vbox(5).apply {
            visibility = View.GONE
            background = Ui.round(Ui.RED_SOFT, 20)
            setPadding(u(22), u(16), u(22), u(16))
            addView(errorTitle)
            addView(errorSub)
        }
        sheet.addView(errorBox, lp(-1, -2).apply { topMargin = u(18) })

        // Level 2 (STANDARD) ONLY: focusable "Skip this version" checkbox row
        if (allowSkip) {
            val box = a.label("", 20, Ui.ON_BEE, W.BOLD).apply { gravity = Gravity.CENTER }
            val txt = a.label("跳过此版本（v${info.versionName.ifEmpty { info.versionCode.toString() }}），不再自动弹出提醒", 22, Ui.INK, W.MED)
            skipBox = box
            skipLabel = txt
            val row = a.hbox(16).apply {
                setPadding(u(22), u(16), u(22), u(16))
                addView(box, lp(u(32), u(32)))
                addView(txt, lp(0, -2, 1f))
                look(Looks.onWhite(20, Ui.BG, 1.03f) { f -> refreshSkipVisual(f) })
                setOnClickListener {
                    skipChecked = !skipChecked
                    refreshSkipVisual(isFocused)
                    refreshButtons()
                }
            }
            skipRow = row
            sheet.addView(row, lp(-1, -2).apply { topMargin = u(22) })
            refreshSkipVisual(false)
        }

        // Primary & Secondary buttons
        primaryBtn = a.hbox().apply {
            gravity = Gravity.CENTER
            addView(primaryText)
            look(Looks.primary(22, 1.05f))
            setOnClickListener { onPrimaryClick() }
        }
        secondaryBtn = a.hbox().apply {
            gravity = Gravity.CENTER
            addView(secondaryText)
            if (isForce) {
                look(Looks.danger(22, Ui.RED_SOFT, 1.04f) { f ->
                    secondaryText.setTextColor(if (f) Ui.WHITE else Ui.RED)
                })
            } else {
                look(Looks.onWhite(22, Ui.FILL, 1.04f, secondaryText.inverts(Ui.INK, Ui.ON_INK)))
            }
            setOnClickListener { onSecondaryClick() }
        }
        sheet.addView(a.hbox(16).apply {
            clipChildren = false; clipToPadding = false
            addView(primaryBtn, lp(0, u(78), 1.6f))
            addView(secondaryBtn, lp(0, u(78), 1f))
        }, lp(-1, -2).apply { topMargin = u(24) })

        // Quiet tier explanation line
        val hint = when (info.level) {
            UpdateLevel.FORCE -> "当前版本必须更新后才能继续使用，如暂不更新将退出应用"
            UpdateLevel.SEMI_FORCE -> "当前版本不支持跳过，未更新前每次启动均会提醒"
            UpdateLevel.STANDARD -> if (manual) "勾选上方「跳过此版本」后关闭可免除下次启动自动弹窗" else "可按返回键关闭，勾选「跳过此版本」将不再自动弹出"
            UpdateLevel.WEAK -> "新版本包含功能改进与问题修复，可按需选择更新"
        }
        footerHint.text = hint
        sheet.addView(footerHint, lp(-1, -2).apply { topMargin = u(16) })

        root.addView(sheet, FrameLayout.LayoutParams(u(880), -2, Gravity.CENTER))
        sheet.translationY = Ui.uf(32); sheet.scaleX = 0.96f; sheet.scaleY = 0.96f
        sheet.animate().translationY(0f).scaleX(1f).scaleY(1f).setDuration(230).start()

        refreshButtons()
    }

    override fun first(): View = primaryBtn

    private fun refreshSkipVisual(focused: Boolean) {
        val box = skipBox ?: return
        val lbl = skipLabel ?: return
        lbl.setTextColor(if (focused) Ui.ON_INK else Ui.INK)
        if (skipChecked) {
            box.text = "✓"
            box.setTextColor(Ui.ON_BEE)
            box.background = Ui.round(Ui.BEE, 8)
        } else {
            box.text = ""
            box.background = Ui.round(0, 8, if (focused) Ui.ON_INK else Ui.SUB, 2)
        }
    }

    private fun isBusy(): Boolean =
        stage == UpdateStage.DOWNLOADING || stage == UpdateStage.VERIFYING ||
            stage == UpdateStage.INSTALLING_ADB || stage == UpdateStage.INSTALLING_SYSTEM

    private fun refreshButtons() {
        when (stage) {
            UpdateStage.IDLE, UpdateStage.CANCELLED -> {
                primaryBtn.visibility = View.VISIBLE
                primaryBtn.isFocusable = true
                primaryText.text = if (awaitingPermission) "去开启安装权限" else "立即更新"
                secondaryBtn.visibility = View.VISIBLE
                secondaryText.text = when {
                    isForce -> "退出应用"
                    allowSkip && skipChecked -> "跳过并关闭"
                    manual -> "关闭"
                    else -> "稍后再说"
                }
                skipRow?.visibility = if (allowSkip) View.VISIBLE else View.GONE
            }
            UpdateStage.DOWNLOADING -> {
                primaryBtn.visibility = View.VISIBLE
                primaryBtn.isFocusable = true
                primaryText.text = "正在下载…"
                secondaryBtn.visibility = View.VISIBLE
                secondaryText.text = "取消下载"
                skipRow?.visibility = View.GONE
            }
            UpdateStage.VERIFYING -> {
                primaryBtn.visibility = View.VISIBLE
                primaryText.text = "正在校验…"
                secondaryBtn.visibility = View.GONE
                skipRow?.visibility = View.GONE
            }
            UpdateStage.INSTALLING_ADB -> {
                primaryBtn.visibility = View.VISIBLE
                primaryText.text = "正在静默更新…"
                secondaryBtn.visibility = View.GONE
                skipRow?.visibility = View.GONE
            }
            UpdateStage.INSTALLING_SYSTEM -> {
                primaryBtn.visibility = View.VISIBLE
                primaryText.text = "等待系统确认…"
                secondaryBtn.visibility = View.GONE
                skipRow?.visibility = View.GONE
            }
            UpdateStage.DONE -> {
                primaryBtn.visibility = View.VISIBLE
                primaryText.text = "更新完成"
                secondaryBtn.visibility = View.GONE
                skipRow?.visibility = View.GONE
            }
            UpdateStage.FAILED -> {
                primaryBtn.visibility = View.VISIBLE
                primaryBtn.isFocusable = true
                primaryText.text = if (awaitingPermission) "去开启安装权限" else "重试更新"
                secondaryBtn.visibility = View.VISIBLE
                secondaryText.text = when {
                    isForce -> "退出应用"
                    allowSkip && skipChecked -> "跳过并关闭"
                    else -> "稍后再说"
                }
                skipRow?.visibility = if (allowSkip) View.VISIBLE else View.GONE
            }
        }
    }

    private fun onPrimaryClick() {
        if (isBusy()) return
        if (stage == UpdateStage.DONE) {
            a.close(this)
            return
        }
        if (!InstallManager.canInstallNow()) {
            openPermissionSettings()
            return
        }
        startUpdate()
    }

    private fun onSecondaryClick() {
        if (stage == UpdateStage.DOWNLOADING) {
            session?.cancel()
            return
        }
        if (isBusy()) return
        if (isForce) {
            exitApp()
            return
        }
        dismissNormally()
    }

    private fun openPermissionSettings() {
        awaitingPermission = true
        errorBox.visibility = View.VISIBLE
        errorTitle.text = "需要先开启安装权限"
        errorSub.text = if (Build.VERSION.SDK_INT >= 26)
            "在系统设置中打开「允许安装未知应用」，完成后按返回键将自动开始更新"
        else
            "在系统安全设置中打开「未知来源」，完成后按返回键将自动开始更新"
        refreshButtons()
        val ok = if (Build.VERSION.SDK_INT >= 26) {
            runCatching { a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}"))) }.isSuccess
        } else {
            runCatching { a.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }.isSuccess
        }
        if (!ok && !runCatching { a.startActivity(Intent(Settings.ACTION_SETTINGS)) }.isSuccess) {
            a.toast("无法打开系统设置，请手动前往设置开启未知来源权限", 4000)
        }
    }

    private fun startUpdate() {
        awaitingPermission = false
        errorBox.visibility = View.GONE
        progressWrap.visibility = View.VISIBLE
        progressBar.setFillColor(Ui.BEE)
        progressBar.set(0f, false)
        progressL.text = "准备下载更新包…"
        progressR.text = if (info.size > 0) mb(info.size) else ""
        stage = UpdateStage.DOWNLOADING
        refreshButtons()

        session?.cancel()
        val s = SelfUpdateSession(info) { p -> onProgress(p) }
        session = s
        s.start()
    }

    private fun onProgress(p: UpdateProgress) {
        stage = p.stage
        when (p.stage) {
            UpdateStage.DOWNLOADING -> {
                progressWrap.visibility = View.VISIBLE
                progressBar.setFillColor(Ui.BEE)
                progressBar.set(p.progress * 0.9f, animate = false)
                progressL.text = p.message.ifEmpty { "下载中 ${(p.progress * 100).toInt()}%" }
                val totalStr = if (p.totalBytes > 0) "${mb(p.doneBytes)} / ${mb(p.totalBytes)}" else mb(p.doneBytes)
                val spdStr = if (p.speedBps > 1) " · ${mb(p.speedBps.toLong())}/s" else ""
                progressR.text = totalStr + spdStr
            }
            UpdateStage.VERIFYING -> {
                progressWrap.visibility = View.VISIBLE
                progressBar.setFillColor(Ui.BEE)
                progressBar.set(0.93f, animate = true)
                progressL.text = p.message
                progressR.text = ""
            }
            UpdateStage.INSTALLING_ADB, UpdateStage.INSTALLING_SYSTEM -> {
                progressWrap.visibility = View.VISIBLE
                progressBar.setFillColor(Ui.BEE)
                progressBar.set(0.97f, animate = true)
                progressL.text = p.message
                progressR.text = ""
            }
            UpdateStage.DONE -> {
                progressWrap.visibility = View.VISIBLE
                progressBar.setFillColor(Ui.GREEN)
                progressBar.set(1f, animate = true)
                progressL.text = "更新已完成"
                progressR.text = ""
            }
            UpdateStage.CANCELLED -> {
                progressWrap.visibility = View.GONE
                a.toast("已取消下载")
            }
            UpdateStage.FAILED -> {
                progressBar.setFillColor(Ui.RED)
                errorBox.visibility = View.VISIBLE
                errorTitle.text = p.message.ifEmpty { "更新失败，请重试" }
                errorSub.text = buildString {
                    if (!p.errorCode.isNullOrEmpty()) append("诊断码 ${p.errorCode} · ")
                    append("如多次失败，可检查网络或存储空间后重试")
                }
                if (p.errorCode == "E-UNKNOWN-SOURCES") {
                    awaitingPermission = true
                }
            }
            else -> {}
        }
        refreshButtons()
        if (p.stage == UpdateStage.FAILED || p.stage == UpdateStage.CANCELLED) {
            primaryBtn.post { primaryBtn.requestFocus() }
        }
    }

    private fun dismissNormally() {
        if (allowSkip) {
            if (skipChecked) {
                UpdateManager.skipVersion(info.versionCode)
                a.toast("已跳过 v${info.versionName.ifEmpty { info.versionCode.toString() }}，可在「设置 › 版本更新」随时手动更新", 3600)
            } else if (manual && UpdateManager.isSkipped(info)) {
                UpdateManager.clearSkippedVersion()
            }
        }
        a.close(this)
    }

    private fun exitApp() {
        session?.cancel()
        if (Build.VERSION.SDK_INT >= 16) a.finishAffinity() else a.finish()
    }

    override fun onBack(): Boolean {
        if (stage == UpdateStage.VERIFYING || stage == UpdateStage.INSTALLING_ADB || stage == UpdateStage.INSTALLING_SYSTEM) {
            a.toast("正在安装更新，请稍候…")
            return true
        }
        if (stage == UpdateStage.DOWNLOADING) {
            session?.cancel()
            return true
        }
        if (isForce) {
            val now = System.currentTimeMillis()
            if (now - exitArmedAt < 2500L) {
                exitApp()
            } else {
                exitArmedAt = now
                a.toast("当前为强制更新，请更新后使用；再按一次返回键退出应用", 2600)
            }
            return true
        }
        dismissNormally()
        return true
    }

    override fun onResume() {
        if (!awaitingPermission) return
        if (InstallManager.canInstallNow()) {
            awaitingPermission = false
            a.toast("已获得安装权限，开始更新 TVBee助手…")
            startUpdate()
        } else {
            a.toast("尚未开启安装权限，请在系统设置中允许 TVBee助手 安装应用", 3800)
        }
    }

    override fun onClosed() {
        session?.cancel()
    }
}
