package app.tvbee.overlays

import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import app.tvbee.MainActivity
import app.tvbee.Overlay
import app.tvbee.net.Async
import app.tvbee.ui.Looks
import app.tvbee.ui.Ui
import app.tvbee.ui.W
import app.tvbee.ui.hbox
import app.tvbee.ui.label
import app.tvbee.ui.look
import app.tvbee.ui.lp
import app.tvbee.ui.tnum
import app.tvbee.ui.u
import app.tvbee.ui.vbox
import app.tvbee.ui.z
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

fun makeQrBitmap(text: String, size: Int): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 0))
    val px = IntArray(size * size)
    for (y in 0 until size) for (x in 0 until size) px[y * size + x] = if (m.get(x, y)) Ui.BLACK else Ui.WHITE
    return Bitmap.createBitmap(px, size, size, Bitmap.Config.RGB_565)
}

/**
 * Modal QR guide for creating a 4-char share code on phone/PC browser (/create).
 * Keeps a bright white quiet-zone plate behind the QR so scanning works reliably in dark theme too.
 */
class CreateCodeOverlay(a: MainActivity) : Overlay(a) {
    override val isModal = true
    override val root = FrameLayout(a).apply { setBackgroundColor(Ui.SCRIM) }
    private lateinit var closeBtn: View

    init {
        val url = a.createCodeUrl()
        val cleanUrl = url.removePrefix("http://").removePrefix("https://")
        val isLan = cleanUrl.startsWith("192.168.") || cleanUrl.startsWith("10.") ||
            cleanUrl.startsWith("172.") || cleanUrl.startsWith("127.")

        val sheet = a.hbox(44, Gravity.CENTER_VERTICAL).apply {
            background = Ui.round(Ui.PLATE, 46, Ui.BORDER, 1)
            setPadding(u(52), u(44), u(48), u(44))
            z(Ui.uf(48))
            clipChildren = false; clipToPadding = false
        }

        // Left: concise value & 3 steps
        val left = a.vbox(0).apply { clipChildren = false; clipToPadding = false }
        left.addView(a.label(
            if (isLan) "同一 Wi-Fi 下扫码 · 免登录" else "手机浏览器扫码 · 免登录",
            19, Ui.BEE_DEEP, W.MED
        ).apply {
            background = Ui.round(Ui.BEE_TINT, 999)
            setPadding(u(18), u(7), u(18), u(7))
        }, lp(-2, -2))

        left.addView(a.label("创建你的 4 位口令", 46, Ui.INK, W.LIGHT), lp().apply { topMargin = u(18) })
        left.addView(a.label("把自己的安装包分享给家人，或把常用软件拼成一个合集码。", 21, Ui.SUB).apply { maxLines = 2 }, lp().apply { topMargin = u(10) })

        val steps = a.vbox(16)
        listOf(
            "上传 .apk 生成临时口令" to "小于 100 MB · 24 小时有效 · 最多 10 次；官方库同签名版本自动给永久码",
            "自选官方库拼成合集码" to "任选 2–15 个已审核应用 · 30 天有效 · 不限次数，一码装全套",
            "回到电视输入 4 位口令" to "在本页输码即可静默安装，本机浏览器可随时查看余量或销毁"
        ).forEachIndexed { i, (title, desc) ->
            steps.addView(a.hbox(16, Gravity.TOP).apply {
                addView(a.label("${i + 1}", 18, Ui.INK, W.BOLD).apply {
                    gravity = Gravity.CENTER; background = Ui.oval(Ui.BEE)
                }, lp(u(34), u(34)).apply { topMargin = u(2) })
                addView(a.vbox(3).apply {
                    addView(a.label(title, 23, Ui.INK, W.MED))
                    addView(a.label(desc, 19, Ui.SUB).apply { maxLines = 2 })
                }, lp(0, -2, 1f))
            })
        }
        left.addView(steps, lp(-1, -2).apply { topMargin = u(28) })

        closeBtn = a.label("知道了 · 返回输入口令", 23, Ui.INK, W.BOLD).apply {
            gravity = Gravity.CENTER
            setPadding(u(34), u(16), u(34), u(16))
            look(Looks.primary(999, 1.05f))
            setOnClickListener { a.close(this@CreateCodeOverlay) }
        }
        left.addView(closeBtn, lp(-2, -2).apply { topMargin = u(34) })
        sheet.addView(left, lp(0, -2, 1f))

        // Right: large white-plated QR code readable from 3 meters away
        val qrView = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        Async.run({ makeQrBitmap(url, Ui.u(316)) }) { r -> r.getOrNull()?.let { qrView.setImageBitmap(it) } }
        val qrPlate = FrameLayout(a).apply {
            background = Ui.round(Ui.WHITE, 28, Ui.BORDER, 1)
            setPadding(u(18), u(18), u(18), u(18))
            addView(qrView, FrameLayout.LayoutParams(u(316), u(316), Gravity.CENTER))
        }
        val right = a.vbox(14, Gravity.CENTER_HORIZONTAL).apply {
            background = Ui.round(Ui.BG, 34, Ui.BORDER, 1)
            setPadding(u(28), u(28), u(28), u(24))
            addView(qrPlate, lp(u(352), u(352)))
            addView(a.label("手机扫码打开创建页", 22, Ui.INK, W.MED).apply { gravity = Gravity.CENTER }, lp(-1, -2).apply { topMargin = u(2) })
            addView(a.label(cleanUrl, 19, Ui.TER).tnum().apply { gravity = Gravity.CENTER; maxLines = 2 }, lp(-1, -2))
        }
        sheet.addView(right, lp(u(408), -2))

        root.addView(sheet, FrameLayout.LayoutParams(u(1160), -2, Gravity.CENTER))
    }

    override fun first(): View = closeBtn
}
