package app.tvbee.ui

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.CornerPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.SoundEffectConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Paper & honey (day) / graphite & honey (night) design system for 10-foot TV viewing.
 * All dimensions are authored in 1920x1080 canvas coordinates and scaled via [u].
 */
object Ui {
    var scale = 1f
    var soundEnabled = true

    fun u(px: Number): Int = Math.round(px.toFloat() * scale)
    fun uf(px: Number): Float = px.toFloat() * scale

    /**
     * Two palettes with the same roles. Day: paper ground, white plates, ink text and an ink focus plate.
     * Night (living room with the lights off): near-black ground, graphite plates, warm white text and a
     * warm white focus plate. Honey stays the one accent in both. Set once per Activity by [applyTheme].
     */
    var dark = false
        private set
    var BG = 0; var SURFACE = 0; var PLATE = 0; var INK = 0; var SUB = 0; var TER = 0
    var FILL = 0; var FILL2 = 0; var LINE = 0
    var BEE_DEEP = 0; var BEE_TINT = 0; var BEE_SOFT = 0
    var GREEN = 0; var RED = 0; var RED_SOFT = 0; var SCRIM = 0
    /** Text that sits on the focus plate (an INK plate). */
    var ON_INK = 0
    /** A warm honey-washed plate for the one featured block on a page. */
    var HONEY_PLATE = 0
    /** Neutral backing for third-party app icons so transparent logos stay legible in night mode. */
    var ICON_BG = 0
    const val GLASS = 0x00FFFFFF
    const val WHITE = 0xFFFFFFFF.toInt()       // pure white: text on red, QR quiet zone
    const val BLACK = 0xFF000000.toInt()
    const val BORDER = 0
    const val BEE = 0xFFF5B22B.toInt()         // the one accent
    const val BEE_BRIGHT = 0xFFF5B22B.toInt()
    /** Text on a honey plate: always dark, in both palettes. */
    const val ON_BEE = 0xFF1C1C1E.toInt()
    const val GREEN_SOFT = 0                   // status is told by colour of text alone

    init { applyTheme(false) }

    fun applyTheme(night: Boolean) {
        dark = night
        if (!night) {
            BG = 0xFFF4F4F2.toInt(); SURFACE = 0xFFFFFFFF.toInt(); PLATE = SURFACE
            INK = 0xFF1C1C1E.toInt(); SUB = 0xFF55555A.toInt(); TER = 0xFF76767C.toInt()
            FILL = 0x0F1C1C1E; FILL2 = 0x1A1C1C1E; LINE = 0x141C1C1E
            BEE_DEEP = 0xFFA86C08.toInt(); BEE_TINT = 0x0F1C1C1E; BEE_SOFT = 0x38F5B22B
            GREEN = 0xFF2E8A55.toInt(); RED = 0xFFD13B30.toInt(); RED_SOFT = 0x16D13B30
            SCRIM = 0xE6F4F4F2.toInt(); ON_INK = 0xFFFFFFFF.toInt(); HONEY_PLATE = 0xFFFCEFD2.toInt(); ICON_BG = 0xFFFFFFFF.toInt()
        } else {
            BG = 0xFF111113.toInt(); SURFACE = 0xFF1D1D20.toInt(); PLATE = SURFACE
            INK = 0xFFF3F1EC.toInt(); SUB = 0xFFB4B2AD.toInt(); TER = 0xFF8A8985.toInt()
            FILL = 0x17FFFFFF; FILL2 = 0x26FFFFFF; LINE = 0x1AFFFFFF
            BEE_DEEP = 0xFFF5B22B.toInt(); BEE_TINT = 0x17FFFFFF; BEE_SOFT = 0x40F5B22B
            GREEN = 0xFF5BC98A.toInt(); RED = 0xFFFF6E61.toInt(); RED_SOFT = 0x26FF6E61
            SCRIM = 0xEB111113.toInt(); ON_INK = 0xFF111113.toInt(); HONEY_PLATE = 0xFF2A241A.toInt(); ICON_BG = 0x26FFFFFF
        }
    }

    /** Same colour with a new alpha (0–255). */
    fun alpha(c: Int, a: Int): Int = (c and 0x00FFFFFF) or (a.coerceIn(0, 255) shl 24)

    /** Layout rhythm: generous side margin and the y where page content starts. */
    const val MX = 160
    const val TOP = 250

    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val bold: Typeface = Typeface.create("sans-serif", Typeface.BOLD)
    val light: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
    val thin: Typeface = Typeface.create("sans-serif-thin", Typeface.NORMAL)

    fun round(color: Int, radius: Number, stroke: Int = 0, strokeW: Number = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(color); cornerRadius = uf(radius)
            if (stroke != 0) setStroke(u(strokeW).coerceAtLeast(1), stroke)
        }

    fun oval(color: Int): GradientDrawable = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    fun clickSound(v: View?) {
        if (soundEnabled) v?.playSoundEffect(SoundEffectConstants.CLICK)
    }

    /** Crisp horizontal shake feedback for invalid input or blocked action. */
    fun shake(v: View) {
        val d = uf(14)
        ObjectAnimator.ofFloat(v, View.TRANSLATION_X, 0f, -d, d, -d * 0.6f, d * 0.6f, 0f)
            .apply { duration = 300; start() }
    }
}

fun u(px: Number) = Ui.u(px)

enum class W { REG, MED, BOLD, LIGHT, THIN }

fun Context.label(text: CharSequence = "", size: Number = 24, color: Int = Ui.INK, w: W = W.REG, spacing: Float = 0f): TextView =
    TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_PX, Ui.uf(size))
        setTextColor(color)
        typeface = when (w) { W.REG -> Ui.regular; W.MED -> Ui.medium; W.BOLD -> Ui.bold; W.LIGHT -> Ui.light; W.THIN -> Ui.thin }
        if (Compat.L) letterSpacing = spacing
        includeFontPadding = false
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

fun TextView.tnum(): TextView { if (Compat.L) fontFeatureSettings = "tnum"; return this }

/**
 * Android 4.4 (API 19) support. Shadows, outline clipping and letter spacing are Android 5.0+ features;
 * on older boxes they are skipped and focus is carried by the surface swap, ink ring and lift alone.
 */
object Compat {
    val L = android.os.Build.VERSION.SDK_INT >= 21
}

/** Shadow depth; no-op before Android 5.0. */
fun View.z(px: Float) { if (Compat.L) elevation = px }

/** Clip content (icons) to the rounded background; no-op before Android 5.0. */
fun View.roundClip() { if (Compat.L) { outlineProvider = android.view.ViewOutlineProvider.BACKGROUND; clipToOutline = true } }

/** Animated shadow lift; no-op before Android 5.0. */
fun android.view.ViewPropertyAnimator.tz(px: Float): android.view.ViewPropertyAnimator = if (Compat.L) translationZ(px) else this

fun Context.hbox(gap: Number = 0, gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL; this.gravity = gravity
    if (gap.toFloat() > 0) { showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE; dividerDrawable = Spacer(u(gap), 0) }
}

fun Context.vbox(gap: Number = 0, gravity: Int = Gravity.START): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL; this.gravity = gravity
    if (gap.toFloat() > 0) { showDividers = LinearLayout.SHOW_DIVIDER_MIDDLE; dividerDrawable = Spacer(0, u(gap)) }
}

/** Quiet bottom-left remote legend: key in medium grey, action in light grey, no keycaps. */
fun Context.hintBar(vararg items: Pair<String, String>): LinearLayout = hbox(44).apply {
    for ((k, t) in items) {
        addView(hbox(10).apply {
            addView(label(k, 20, Ui.SUB, W.MED))
            addView(label(t, 20, Ui.TER))
        })
    }
}

class Spacer(private val w: Int, private val h: Int) : Drawable() {
    override fun draw(canvas: Canvas) {}
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSPARENT
    override fun getIntrinsicWidth() = w
    override fun getIntrinsicHeight() = h
}

fun FrameLayout.place(v: View, x: Number, y: Number, w: Int = ViewGroup.LayoutParams.WRAP_CONTENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT): View {
    addView(v, FrameLayout.LayoutParams(w, h).apply { leftMargin = u(x); topMargin = u(y) })
    return v
}

fun lp(w: Int = ViewGroup.LayoutParams.WRAP_CONTENT, h: Int = ViewGroup.LayoutParams.WRAP_CONTENT, weight: Float = 0f) =
    LinearLayout.LayoutParams(w, h, weight)

fun View.pad(l: Number, t: Number = l, r: Number = l, b: Number = t): View { setPadding(u(l), u(t), u(r), u(b)); return this }

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

/**
 * 10-foot focus appearance: combines clear surface transition, unmistakable focus ring or color
 * inversion, tactile spring lift, and elevation shadow.
 */
class Look(
    val rest: () -> Drawable?,
    val focus: () -> Drawable?,
    val scale: Float = 1.05f,
    val z: Number = 20,
    val onChange: ((Boolean) -> Unit)? = null,
    /** Text colour (alpha kept) for everything inside while at rest, e.g. dark text on a honey plate. */
    val restText: Int? = null,
)

object Looks {
    /** Flat white plate at rest -> solid ink on focus; text inside inverts automatically. */
    fun card(radius: Number, scale: Float = 1.035f, restBg: Int = Ui.SURFACE, @Suppress("UNUSED_PARAMETER") stroke: Int = Ui.INK, onChange: ((Boolean) -> Unit)? = null) = Look(
        { if (restBg == 0) null else Ui.round(restBg, radius) },
        { Ui.round(Ui.INK, radius) },
        scale, 8, onChange
    )

    /** Keypad key: no plate at rest (or a faint one), ink on focus. */
    fun key(radius: Number, scale: Float = 1.08f, restBg: Int = 0, onChange: ((Boolean) -> Unit)? = null) = Look(
        { if (restBg == 0) null else Ui.round(restBg, radius) },
        { Ui.round(Ui.INK, radius) },
        scale, 6, onChange
    )

    fun onWhite(radius: Number, rest: Int = Ui.FILL, scale: Float = 1.03f, onChange: ((Boolean) -> Unit)? = null) = Look(
        { if (rest == 0) null else Ui.round(rest, radius) },
        { Ui.round(Ui.INK, radius) },
        scale, 6, onChange
    )

    /** The one honey action on a screen: honey at rest, ink on focus. */
    fun primary(radius: Number, scale: Float = 1.04f, onChange: ((Boolean) -> Unit)? = null) = Look(
        { Ui.round(Ui.BEE, radius) },
        { Ui.round(Ui.INK, radius) },
        scale, 10, onChange, Ui.ON_BEE
    )

    fun danger(radius: Number, rest: Int = 0, scale: Float = 1.03f, onChange: ((Boolean) -> Unit)? = null) = Look(
        { if (rest == 0) null else Ui.round(rest, radius) },
        { Ui.round(Ui.RED, radius) },
        scale, 6, onChange
    )
}

/**
 * Text colour for the focus plate. Day: the plate is ink, so dark greys turn white at a matching strength.
 * Night: the plate is warm white, so light greys turn near-black. Saturated colours flip fully.
 */
fun invertForInk(c: Int): Int {
    val a = (c ushr 24) and 0xff
    val r = (c shr 16) and 0xff; val g = (c shr 8) and 0xff; val b = c and 0xff
    val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
    val sat = (maxOf(r, g, b) - minOf(r, g, b)) / 255f
    if (!Ui.dark) {
        if (lum > 0.8f) return c
        val k = if (sat > 0.3f) 0.95f else (1f - (lum - 0.12f).coerceAtLeast(0f) * 1.15f).coerceIn(0.55f, 1f)
        return ((a * k).toInt() shl 24) or 0xFFFFFF
    }
    if (lum < 0.22f) return c
    val k = if (sat > 0.3f) 0.95f else (0.4f + lum * 0.6f).coerceIn(0.58f, 1f)
    return ((a * k).toInt() shl 24) or (Ui.ON_INK and 0xFFFFFF)
}

private fun invertTexts(v: View, on: Boolean) {
    if (v is TextView) {
        if (on) {
            val orig = v.currentTextColor
            val inv = invertForInk(orig)
            v.setTag(app.tvbee.R.id.tag_color, orig); v.setTag(app.tvbee.R.id.tag_color_inv, inv)
            v.setTextColor(inv)
        } else {
            val orig = v.getTag(app.tvbee.R.id.tag_color) as? Int
            val inv = v.getTag(app.tvbee.R.id.tag_color_inv) as? Int
            if (orig != null && v.currentTextColor == inv) v.setTextColor(orig)
            v.setTag(app.tvbee.R.id.tag_color, null); v.setTag(app.tvbee.R.id.tag_color_inv, null)
        }
    }
    if (v is ViewGroup) for (i in 0 until v.childCount) invertTexts(v.getChildAt(i), on)
}

/** Set a text colour that stays readable if the view currently sits on an ink focus plate. */
fun TextView.tint(c: Int) {
    if (getTag(app.tvbee.R.id.tag_color) != null) {
        val inv = invertForInk(c)
        setTag(app.tvbee.R.id.tag_color, c); setTag(app.tvbee.R.id.tag_color_inv, inv); setTextColor(inv)
    } else setTextColor(c)
}

private fun recolor(v: View, c: Int) {
    if (v is TextView) v.setTextColor((v.currentTextColor and 0xFF000000.toInt()) or (c and 0xFFFFFF))
    if (v is ViewGroup) for (i in 0 until v.childCount) recolor(v.getChildAt(i), c)
}

private val focusEase = DecelerateInterpolator(2.2f)

fun View.look(l: Look): View {
    isFocusable = true
    isClickable = true
    val restBg = l.rest()
    val focusBg = l.focus()
    val liftZ = Ui.uf(l.z)
    background = restBg
    l.restText?.let { recolor(this, it) }
    setOnFocusChangeListener { v, f ->
        v.background = if (f) focusBg else restBg
        invertTexts(v, f)
        v.z(if (f) liftZ else 0f)
        v.animate()
            .scaleX(if (f) l.scale else 1f)
            .scaleY(if (f) l.scale else 1f)
            .setDuration(if (f) 100L else 80L)
            .setInterpolator(focusEase)
            .start()
        l.onChange?.invoke(f)
    }
    setTag(app.tvbee.R.id.tag_scale, l.scale)
    return this
}

/** Convenience for a TextView styled as an inverting key (flips text to white on ink focus). */
fun TextView.lookKey(radius: Number = 18, restBg: Int = 0, restColor: Int = Ui.INK, scale: Float = 1.1f, extra: ((Boolean) -> Unit)? = null): TextView {
    setTextColor(restColor)
    look(Looks.key(radius, scale, restBg) { f -> extra?.invoke(f) })
    return this
}

fun TextView.inverts(rest: Int, focused: Int): (Boolean) -> Unit = { f -> setTextColor(if (f) focused else rest) }

/** Flat paper ground. (Name kept for callers.) */
class WarmCanvasDrawable : Drawable() {
    private val base = Paint().apply { color = Ui.BG }
    override fun draw(canvas: Canvas) { canvas.drawRect(bounds, base) }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.OPAQUE
}

/** Active-but-unfocused top tab indicator: whisper-light surface + bottom honey gold pill bar. */
class TabActiveDrawable : Drawable() {
    private val pill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.BEE }
    override fun draw(canvas: Canvas) {
        val b = bounds
        canvas.drawCircle(b.exactCenterX(), b.bottom - Ui.uf(4), Ui.uf(4), pill)
    }
    override fun setAlpha(alpha: Int) { pill.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * Vertical TV ScrollView that keeps focused children clear of the top floating navigation bar,
 * enables viewport culling for off-screen rows, and uses a retargetable smooth animator so rapid
 * D-pad presses glide smoothly instead of stalling on Android's 250ms ANIMATED_SCROLL_GAP.
 */
class TvScrollView(ctx: Context, private val topSafePx: Int = 200, private val bottomSafePx: Int = 100) : ScrollView(ctx) {
    private var scrollAnim: ValueAnimator? = null
    private var targetY = 0
    private val tmpRect = Rect()

    init {
        isVerticalScrollBarEnabled = false
        clipChildren = true
        clipToPadding = false
        overScrollMode = OVER_SCROLL_NEVER
    }

    fun glideTo(y: Int) {
        val maxY = if (childCount > 0) (getChildAt(0).height - height).coerceAtLeast(0) else 0
        val clamped = y.coerceIn(0, maxY)
        if (clamped == scrollY && scrollAnim?.isRunning != true) return
        if (scrollAnim?.isRunning == true && clamped == targetY) return
        targetY = clamped
        scrollAnim?.cancel()
        val dist = kotlin.math.abs(clamped - scrollY)
        val dur = (130L + (dist / 12L)).coerceIn(135L, 210L)
        scrollAnim = ValueAnimator.ofInt(scrollY, clamped).apply {
            duration = dur
            interpolator = focusEase
            addUpdateListener { scrollTo(scrollX, it.animatedValue as Int) }
            start()
        }
    }

    private fun deltaFor(rect: Rect, baseScrollY: Int): Int {
        if (childCount == 0) return 0
        val height = height
        val topSafe = u(topSafePx)
        val bottomSafe = u(bottomSafePx)
        val screenTop = baseScrollY + topSafe
        val screenBottom = baseScrollY + height - bottomSafe
        var delta = 0
        if (rect.bottom > screenBottom && rect.top > screenTop) {
            delta += if (rect.height() > (height - topSafe - bottomSafe)) rect.top - screenTop else rect.bottom - screenBottom
            val bottom = getChildAt(0).bottom
            val distanceToBottom = bottom - (baseScrollY + height)
            delta = minOf(delta, distanceToBottom)
        } else if (rect.top < screenTop && rect.bottom < screenBottom) {
            delta -= if (rect.height() > (height - topSafe - bottomSafe)) screenBottom - rect.bottom else screenTop - rect.top
            delta = maxOf(delta, -baseScrollY)
        }
        return delta
    }

    override fun requestChildRectangleOnScreen(child: View, rectangle: Rect, immediate: Boolean): Boolean {
        tmpRect.set(rectangle)
        tmpRect.offset(child.left - child.scrollX, child.top - child.scrollY)
        val base = if (!immediate && scrollAnim?.isRunning == true) targetY else scrollY
        val delta = deltaFor(tmpRect, base)
        if (delta == 0) return false
        if (immediate) {
            scrollAnim?.cancel()
            scrollBy(0, delta)
        } else {
            glideTo(base + delta)
        }
        return true
    }

    override fun onDetachedFromWindow() {
        scrollAnim?.cancel()
        scrollAnim = null
        super.onDetachedFromWindow()
    }

    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int = deltaFor(rect, scrollY)
}

/** Horizontal TV ScrollView with retargetable smooth glide and generous edge margins. */
class TvHorizontalScrollView(ctx: Context, private val edgePx: Int = 136) : HorizontalScrollView(ctx) {
    private var scrollAnim: ValueAnimator? = null
    private var targetX = 0
    private val tmpRect = Rect()

    init {
        isHorizontalScrollBarEnabled = false
        clipChildren = true
        clipToPadding = false
        overScrollMode = OVER_SCROLL_NEVER
    }

    fun glideTo(x: Int) {
        val maxX = if (childCount > 0) (getChildAt(0).width - width).coerceAtLeast(0) else 0
        val clamped = x.coerceIn(0, maxX)
        if (clamped == scrollX && scrollAnim?.isRunning != true) return
        if (scrollAnim?.isRunning == true && clamped == targetX) return
        targetX = clamped
        scrollAnim?.cancel()
        val dist = kotlin.math.abs(clamped - scrollX)
        val dur = (120L + (dist / 14L)).coerceIn(125L, 195L)
        scrollAnim = ValueAnimator.ofInt(scrollX, clamped).apply {
            duration = dur
            interpolator = focusEase
            addUpdateListener { scrollTo(it.animatedValue as Int, scrollY) }
            start()
        }
    }

    private fun deltaFor(rect: Rect, baseScrollX: Int): Int {
        if (childCount == 0) return 0
        val width = width
        val edge = u(edgePx)
        val screenLeft = baseScrollX + edge
        val screenRight = baseScrollX + width - edge
        var delta = 0
        if (rect.right > screenRight && rect.left > screenLeft) {
            delta += if (rect.width() > (width - edge * 2)) rect.left - screenLeft else rect.right - screenRight
            val right = getChildAt(0).right
            delta = minOf(delta, right - (baseScrollX + width))
        } else if (rect.left < screenLeft && rect.right < screenRight) {
            delta -= if (rect.width() > (width - edge * 2)) screenRight - rect.right else screenLeft - rect.left
            delta = maxOf(delta, -baseScrollX)
        }
        return delta
    }

    override fun requestChildRectangleOnScreen(child: View, rectangle: Rect, immediate: Boolean): Boolean {
        tmpRect.set(rectangle)
        tmpRect.offset(child.left - child.scrollX, child.top - child.scrollY)
        val base = if (!immediate && scrollAnim?.isRunning == true) targetX else scrollX
        val delta = deltaFor(tmpRect, base)
        if (delta == 0) return false
        if (immediate) {
            scrollAnim?.cancel()
            scrollBy(delta, 0)
        } else {
            glideTo(base + delta)
        }
        return true
    }

    override fun onDetachedFromWindow() {
        scrollAnim?.cancel()
        scrollAnim = null
        super.onDetachedFromWindow()
    }

    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int = deltaFor(rect, scrollX)
}

/** Three pulsing honey hexagons echoing TVBee's honeycomb brand mark for calm loading states. */
class HoneycombLoader(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.BEE; pathEffect = CornerPathEffect(Ui.uf(4)) }
    private var phase = 0f
    private val anim = ValueAnimator.ofFloat(0f, 3f).apply {
        duration = 1200; repeatCount = ValueAnimator.INFINITE
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(u(108), u(36)) }
    override fun onDraw(c: Canvas) {
        val r = Ui.uf(12)
        val cy = height / 2f
        for (i in 0..2) {
            val cx = Ui.uf(18 + i * 36)
            val dist = minOf(kotlin.math.abs(phase - i), kotlin.math.abs(phase - i - 3f), kotlin.math.abs(phase - i + 3f))
            val t = (1f - (dist / 1.1f).coerceIn(0f, 1f))
            paint.alpha = (80 + t * 175).toInt()
            val sr = r * (0.78f + t * 0.28f)
            val p = Path()
            for (k in 0..5) {
                val ang = Math.toRadians(60.0 * k - 30.0)
                val x = cx + (sr * kotlin.math.cos(ang)).toFloat()
                val y = cy + (sr * kotlin.math.sin(ang)).toFloat()
                if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            p.close()
            c.drawPath(p, paint)
        }
    }
}

/** Live status dot with optional gentle breathing pulse ring. */
class PulseDot(ctx: Context, color: Int = Ui.BEE) : View(ctx) {
    private val core = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private var pulse = 0f
    private var pulsing = false
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1600; repeatCount = ValueAnimator.INFINITE
        addUpdateListener { pulse = it.animatedValue as Float; invalidate() }
    }
    fun setState(color: Int, shouldPulse: Boolean) {
        core.color = color; halo.color = color
        if (pulsing != shouldPulse) {
            pulsing = shouldPulse
            if (shouldPulse && isAttachedToWindow) anim.start() else anim.cancel()
        }
        invalidate()
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (pulsing) anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val baseR = minOf(cx, cy) * 0.56f
        if (pulsing) {
            halo.alpha = ((1f - pulse) * 110).toInt()
            c.drawCircle(cx, cy, baseR + (minOf(cx, cy) - baseR) * pulse, halo)
        }
        c.drawCircle(cx, cy, baseR, core)
    }
}

/** Smoothly animated toggle switch. */
class SwitchView(ctx: Context) : View(ctx) {
    private var pos = 0f
    private var anim: ValueAnimator? = null
    var on = false
        set(v) {
            val changed = field != v
            field = v
            anim?.cancel()
            val target = if (v) 1f else 0f
            if (!changed || !isAttachedToWindow) { pos = target; invalidate(); return }
            anim = ValueAnimator.ofFloat(pos, target).apply {
                duration = 200; interpolator = DecelerateInterpolator(1.6f)
                addUpdateListener { pos = it.animatedValue as Float; invalidate() }
                start()
            }
        }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val w = width.toFloat()
        p.color = blendColor(Ui.alpha(Ui.INK, 0x3D), Ui.BEE, pos)
        c.drawRoundRect(RectF(0f, 0f, w, h), h / 2, h / 2, p)
        p.color = Ui.WHITE
        val r = h / 2 - Ui.uf(4)
        val cx = h / 2 + (w - h) * pos
        c.drawCircle(cx, h / 2, r, p)
    }
}

private fun blendColor(a: Int, b: Int, t: Float): Int {
    val aa = (a ushr 24) and 0xff; val ar = (a ushr 16) and 0xff; val ag = (a ushr 8) and 0xff; val ab = a and 0xff
    val ba = (b ushr 24) and 0xff; val br = (b ushr 16) and 0xff; val bg = (b ushr 8) and 0xff; val bb = b and 0xff
    return ((aa + ((ba - aa) * t).toInt()) shl 24) or
        ((ar + ((br - ar) * t).toInt()) shl 16) or
        ((ag + ((bg - ag) * t).toInt()) shl 8) or
        (ab + ((bb - ab) * t).toInt())
}

/** An icon tile: real icon when we have one, else a warm obsidian squircle with the name's first character. */
/** A brand-coloured tile with a short mark (up to [chars] characters, e.g. "极光", "UC") until the real icon arrives. */
class Monogram(private val text: String, private val bg: Int = Ui.BEE, private val fg: Int = Ui.ON_BEE, private val radiusRatio: Float = 0.27f, private val chars: Int = 1) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fg; typeface = Ui.medium; textAlign = Paint.Align.CENTER }
    override fun draw(canvas: Canvas) {
        val b = bounds
        val r = b.width() * radiusRatio
        paint.color = bg
        canvas.drawRoundRect(RectF(b), r, r, paint)
        val ch = text.trim().take(chars).ifEmpty { "?" }
        // Latin letters are narrow: two CJK or three Latin characters still fit the tile.
        val units = ch.sumOf { c -> if (c.code < 0x2E80) 0.62 else 1.0 }.coerceAtLeast(1.0)
        tp.textSize = b.height() * minOf(0.44f, 0.76f / units.toFloat())
        tp.typeface = if (units > 1.0) Ui.bold else Ui.medium
        val y = b.exactCenterY() - (tp.descent() + tp.ascent()) / 2
        canvas.drawText(ch, b.exactCenterX(), y, tp)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha; tp.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Thin rounded horizontal progress bar with animated transitions and dynamic fill color. */
class ProgressBarView(ctx: Context, private val track: Int = Ui.FILL2, private var fill: Int = Ui.BEE) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var value = 0f
    private var anim: ValueAnimator? = null
    fun setFillColor(color: Int) { if (fill != color) { fill = color; invalidate() } }
    fun set(v: Float, animate: Boolean = true) {
        val target = v.coerceIn(0f, 1f)
        if (!animate) { anim?.cancel(); value = target; invalidate(); return }
        if (kotlin.math.abs(target - value) < 0.002f) return
        anim?.cancel()
        anim = ValueAnimator.ofFloat(value, target).apply {
            duration = 220; addUpdateListener { value = it.animatedValue as Float; invalidate() }; start()
        }
    }
    override fun onDraw(c: Canvas) {
        val r = height / 2f
        p.color = track; c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), r, r, p)
        if (value > 0f) { p.color = fill; c.drawRoundRect(RectF(0f, 0f, maxOf(height.toFloat(), width * value), height.toFloat()), r, r, p) }
    }
}

fun mb(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format("%.1f GB", bytes / 1073741824.0)
    bytes >= 1024L * 1024 -> String.format("%.1f MB", bytes / 1048576.0)
    else -> String.format("%d KB", (bytes / 1024).coerceAtLeast(1))
}

fun playPulsePop(v: View) {
    AnimatorSet().apply {
        playTogether(
            ObjectAnimator.ofFloat(v, View.SCALE_X, 0.92f, 1.03f, 1f),
            ObjectAnimator.ofFloat(v, View.SCALE_Y, 0.92f, 1.03f, 1f)
        )
        duration = 220; start()
    }
}
