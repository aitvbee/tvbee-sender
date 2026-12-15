package app.tvbee.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import kotlin.math.PI
import kotlin.math.sin

/**
 * Cold-start splash screen for TVBee Transfer (Proposal 15 · Neo Mascot).
 * Pure Canvas + ValueAnimator (zero third-party animation deps, API 19+ safe).
 * Horizontal layout: animated geometric bee mark on the left, two-line brand + slogan on the right.
 */
class SplashOverlay(context: Context, private val onFinished: () -> Unit) : FrameLayout(context) {

    private val iconView: BeeSplashIconView
    private val brandRow: View
    private val sloganView: View
    private var animator: ValueAnimator? = null
    private var pendingStart: Runnable? = null
    private var startedAt = 0L
    private var dismissing = false

    init {
        clipChildren = false
        clipToPadding = false
        isClickable = true
        isFocusable = true
        background = SplashBackdropDrawable()

        // Left icon + right two-line text column (brand on top, slogan left-aligned beneath).
        val row = context.hbox(34, Gravity.CENTER_VERTICAL).apply {
            clipChildren = false
            clipToPadding = false
        }

        iconView = BeeSplashIconView(context)
        row.addView(iconView, lp(u(132), u(132)))

        val textCol = context.vbox(12, Gravity.START).apply {
            clipChildren = false
            clipToPadding = false
        }

        val beeAccent = if (Ui.dark) 0xFFFFB800.toInt() else 0xFFD98A00.toInt()
        val wordmark = SpannableString("TVBee").apply {
            setSpan(ForegroundColorSpan(beeAccent), 2, 5, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        brandRow = context.hbox(8, Gravity.CENTER_VERTICAL).apply {
            alpha = 0f
            translationX = -Ui.uf(22)
            addView(context.label(wordmark, 54, Ui.INK, W.BOLD, -0.025f))
            addView(context.label("助手", 44, Ui.alpha(Ui.INK, 0xD6), W.MED, 0.01f).apply {
                translationY = Ui.uf(1)
            })
        }

        sloganView = context.label(
            "蜂速直传，大屏秒装",
            24,
            Ui.alpha(Ui.INK, if (Ui.dark) 0x9E else 0x96),
            W.REG,
            0.16f
        ).apply {
            alpha = 0f
            translationX = -Ui.uf(18)
        }

        textCol.addView(brandRow)
        textCol.addView(sloganView)
        row.addView(textCol)

        addView(row, LayoutParams(WRAP, WRAP, Gravity.CENTER))
    }

    fun start(delayMs: Long = 160L) {
        if (dismissing) return
        val launch = Runnable {
            pendingStart = null
            if (dismissing) return@Runnable
            startedAt = System.currentTimeMillis()
            val anim = ValueAnimator.ofFloat(0f, 2400f).apply {
                duration = 2400L
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    val ms = va.animatedValue as Float
                    iconView.updateTime(ms)

                    // Right-side brand row slides out from icon at 720..1220ms
                    val bp = easeOutCubic(norm(ms, 720f, 1220f))
                    brandRow.alpha = bp
                    brandRow.translationX = -Ui.uf(22) * (1f - bp)

                    // Slogan row follows staggered at 940..1440ms
                    val sp = easeOutCubic(norm(ms, 940f, 1440f))
                    sloganView.alpha = sp
                    sloganView.translationX = -Ui.uf(18) * (1f - sp)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        dismiss()
                    }
                })
            }
            animator = anim
            anim.start()
        }
        pendingStart = launch
        if (delayMs > 0L) postDelayed(launch, delayMs) else post(launch)
    }

    fun canSkipByKey(): Boolean = startedAt > 0L && (System.currentTimeMillis() - startedAt) >= 480L

    fun dismiss() {
        if (dismissing) return
        dismissing = true
        pendingStart?.let { removeCallbacks(it) }
        pendingStart = null
        animator?.cancel()
        animator = null
        animate()
            .alpha(0f)
            .scaleX(1.025f)
            .scaleY(1.025f)
            .setDuration(280L)
            .setInterpolator(DecelerateInterpolator(1.6f))
            .withEndAction { onFinished() }
            .start()
    }

    override fun onDetachedFromWindow() {
        pendingStart?.let { removeCallbacks(it) }
        pendingStart = null
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    private class SplashBackdropDrawable : android.graphics.drawable.Drawable() {
        private val basePaint = Paint()
        private val honeyGlow = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        private val blueGlow = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

        override fun onBoundsChange(b: android.graphics.Rect) {
            val w = b.width().toFloat().coerceAtLeast(1f)
            val h = b.height().toFloat().coerceAtLeast(1f)
            // Match app ground palette so fade-out into home has zero background shift.
            basePaint.color = if (Ui.dark) 0xFF111113.toInt() else 0xFFF4F4F2.toInt()
            if (Compat.L) {
                val honeyA = if (Ui.dark) 0x24 else 0x26
                val blueA = if (Ui.dark) 0x1A else 0x14
                honeyGlow.shader = RadialGradient(
                    w * 0.44f, h * 0.48f, w * 0.34f,
                    intArrayOf(Ui.alpha(0xFFB800, honeyA), 0),
                    null, Shader.TileMode.CLAMP
                )
                blueGlow.shader = RadialGradient(
                    w * 0.58f, h * 0.55f, w * 0.36f,
                    intArrayOf(Ui.alpha(0x38BDF8, blueA), 0),
                    null, Shader.TileMode.CLAMP
                )
            } else {
                // Skip wide radial washes on Android 4.4 low-bit-depth displays to avoid banding rings.
                honeyGlow.shader = null
                blueGlow.shader = null
            }
        }

        override fun draw(canvas: Canvas) {
            canvas.drawRect(bounds, basePaint)
            if (honeyGlow.shader != null) canvas.drawRect(bounds, honeyGlow)
            if (blueGlow.shader != null) canvas.drawRect(bounds, blueGlow)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
    }

    /**
     * Parts-level Canvas renderer for Proposal 15 Transfer icon (120x120 logical grid).
     * Draws speed streak, expanding wireless rings, fluttering wings, animated >> chevrons,
     * blinking eye, popping sky-blue transfer badge and glass sheen sweep.
     */
    private class BeeSplashIconView(context: Context) : View(context) {
        private var ms = 0f

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val bgShaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val badgeShaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val streakPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)

        private val cardRect = RectF(4f, 4f, 116f, 116f)
        private val borderRect = RectF(4.75f, 4.75f, 115.25f, 115.25f)
        private val bodyRect = RectF(24f, 42f, 96f, 92f)
        private val ringRect = RectF()

        private val cardClip = Path().apply { addRoundRect(cardRect, 28f, 28f, Path.Direction.CW) }
        private val bodyClip = Path().apply { addRoundRect(bodyRect, 25f, 25f, Path.Direction.CW) }
        private val chevron1 = Path().apply { moveTo(35f, 39f); lineTo(47f, 67f); lineTo(35f, 95f) }
        private val chevron2 = Path().apply { moveTo(52f, 39f); lineTo(64f, 67f); lineTo(52f, 95f) }
        private val arrowPath = Path().apply {
            moveTo(86f, 97f); lineTo(97.5f, 85.5f)
            moveTo(89.5f, 85.5f); lineTo(97.5f, 85.5f); lineTo(97.5f, 93.5f)
        }

        init {
            bgShaderPaint.shader = LinearGradient(
                0f, 4f, 0f, 116f,
                0xFFFFD038.toInt(), 0xFFF59E0B.toInt(),
                Shader.TileMode.CLAMP
            )
            badgeShaderPaint.shader = LinearGradient(
                77f, 76f, 107f, 106f,
                0xFF38BDF8.toInt(), 0xFF0284C7.toInt(),
                Shader.TileMode.CLAMP
            )
            streakPaint.shader = LinearGradient(
                0f, 0f, 130f, 0f,
                intArrayOf(0x0038BDF8, 0xE638BDF8.toInt(), 0xFFFFD038.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            sheenPaint.shader = LinearGradient(
                0f, 0f, 44f, 0f,
                intArrayOf(0x00FFFFFF, 0x80FFFFFF.toInt(), 0x00FFFFFF),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        fun updateTime(timeMs: Float) {
            ms = timeMs
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val s = minOf(width, height) / 120f
            if (s <= 0f) return
            canvas.save()
            canvas.scale(s, s)

            // 1. Expanding wireless signal rings behind the icon (680..1680ms)
            drawRing(canvas, norm(ms, 680f, 1580f), 0x38BDF8, 0.72f)
            drawRing(canvas, norm(ms, 820f, 1780f), 0xFFB800, 0.54f)

            // 2. Diagonal speed streak (20..520ms)
            val st = norm(ms, 20f, 520f)
            if (st in 0.001f..0.999f) {
                val alpha = if (st < 0.35f) st / 0.35f else (1f - st) / 0.65f
                val tx = -110f + st * 175f
                val ty = 74f - st * 36f
                val sx = if (st < 0.35f) 0.2f + (st / 0.35f) * 0.9f else 1.1f - ((st - 0.35f) / 0.65f) * 0.85f
                streakPaint.alpha = (alpha.coerceIn(0f, 1f) * 235).toInt()
                canvas.save()
                canvas.translate(tx, ty)
                canvas.rotate(-14f)
                canvas.scale(sx, 1f)
                canvas.drawRoundRect(RectF(0f, -3f, 130f, 3f), 3f, 3f, streakPaint)
                canvas.restore()
            }

            // 3. Icon root entrance (40..640ms) with subtle glide + gentle settle
            val enter = norm(ms, 40f, 640f)
            val ePos = easeOutCubic(enter)
            val eScale = if (enter < 0.68f) {
                0.62f + easeOutCubic(enter / 0.68f) * 0.42f
            } else {
                1.04f - easeOutCubic((enter - 0.68f) / 0.32f) * 0.04f
            }
            val eRot = if (enter < 0.68f) {
                -8f + easeOutCubic(enter / 0.68f) * 9.5f
            } else {
                1.5f - easeOutCubic((enter - 0.68f) / 0.32f) * 1.5f
            }
            val rootAlpha = (norm(ms, 40f, 220f) * 255).toInt().coerceIn(0, 255)
            if (rootAlpha == 0) {
                canvas.restore()
                return
            }

            canvas.save()
            canvas.translate(-32f * (1f - ePos), 14f * (1f - ePos))
            canvas.scale(eScale, eScale, 60f, 60f)
            canvas.rotate(eRot, 60f, 60f)

            // Base rounded honey plate + subtle inner highlight border
            bgShaderPaint.alpha = rootAlpha
            canvas.drawRoundRect(cardRect, 28f, 28f, bgShaderPaint)
            strokePaint.color = Ui.alpha(0xFFFFFF, (0.34f * rootAlpha).toInt())
            strokePaint.strokeWidth = 1.5f
            canvas.drawRoundRect(borderRect, 27.25f, 27.25f, strokePaint)

            // 4. Twin geometric wings with dual high-frequency flutter (300..860ms)
            val wf = norm(ms, 300f, 860f)
            val flap = if (wf in 0.001f..0.999f) sin(wf * 2f * PI.toFloat() * 2f).coerceAtLeast(0f) else 0f
            // Left wing
            canvas.save()
            canvas.rotate(-15f * flap, 48f, 46f)
            canvas.translate(0f, -3f * flap)
            fillPaint.color = Ui.alpha(0xFFFFFF, rootAlpha)
            canvas.drawCircle(44f, 37f, 14f, fillPaint)
            canvas.restore()
            // Right wing
            canvas.save()
            canvas.rotate(15f * flap, 72f, 46f)
            canvas.translate(0f, -3f * flap)
            fillPaint.color = Ui.alpha(0xFFFFFF, (0.86f * rootAlpha).toInt())
            canvas.drawCircle(76f, 37f, 14f, fillPaint)
            canvas.restore()

            // 5. Obsidian-brown capsule bee body
            fillPaint.color = Ui.alpha(0x1A130B, rootAlpha)
            canvas.drawRoundRect(bodyRect, 25f, 25f, fillPaint)

            // 6. >> transfer chevrons sliding in sequentially (340..780ms)
            canvas.save()
            canvas.clipPath(bodyClip)
            val c1 = easeOutCubic(norm(ms, 340f, 680f))
            if (c1 > 0f) {
                canvas.save()
                canvas.translate(-16f * (1f - c1), 0f)
                strokePaint.color = Ui.alpha(0xFFB800, (c1 * rootAlpha).toInt())
                strokePaint.strokeWidth = 9.5f
                canvas.drawPath(chevron1, strokePaint)
                canvas.restore()
            }
            val c2 = easeOutCubic(norm(ms, 460f, 800f))
            if (c2 > 0f) {
                canvas.save()
                canvas.translate(-16f * (1f - c2), 0f)
                strokePaint.color = Ui.alpha(0x38BDF8, (c2 * rootAlpha).toInt())
                strokePaint.strokeWidth = 9.5f
                canvas.drawPath(chevron2, strokePaint)
                canvas.restore()
            }
            canvas.restore()

            // 7. Expressive eye with quick blink (600..900ms)
            val blink = norm(ms, 600f, 900f)
            val eyeScaleY = if (blink in 0.001f..0.999f) {
                1f - 0.88f * sin(blink * PI.toFloat())
            } else 1f
            canvas.save()
            canvas.scale(1f, eyeScaleY, 79f, 63f)
            fillPaint.color = Ui.alpha(0xFFFFFF, rootAlpha)
            canvas.drawCircle(79f, 63f, 6f, fillPaint)
            fillPaint.color = Ui.alpha(0x1A130B, rootAlpha)
            canvas.drawCircle(81f, 61f, 2f, fillPaint)
            canvas.restore()

            // 8. Glass sheen sweep across icon plate (1380..1920ms)
            val sh = norm(ms, 1380f, 1920f)
            if (sh in 0.001f..0.999f) {
                val shAlpha = sin(sh * PI.toFloat())
                sheenPaint.alpha = (shAlpha * 165).toInt()
                canvas.save()
                canvas.clipPath(cardClip)
                canvas.translate(-55f + sh * 210f, 0f)
                canvas.skew(-0.38f, 0f)
                canvas.drawRect(0f, 0f, 44f, 120f, sheenPaint)
                canvas.restore()
            }

            // 9. Bottom-right sky-blue transfer micro-badge pop + 45-deg arrow shoot (620..1120ms)
            val bp = norm(ms, 620f, 1060f)
            if (bp > 0f) {
                val bs = easeOutBack(bp)
                canvas.save()
                canvas.scale(bs, bs, 92f, 91f)
                fillPaint.color = Ui.alpha(0xF59E0B, rootAlpha)
                canvas.drawCircle(92f, 91f, 18f, fillPaint)
                badgeShaderPaint.alpha = rootAlpha
                canvas.drawCircle(92f, 91f, 15f, badgeShaderPaint)

                val ap = easeOutCubic(norm(ms, 760f, 1080f))
                if (ap > 0f) {
                    canvas.save()
                    canvas.translate(-6f * (1f - ap), 6f * (1f - ap))
                    strokePaint.color = Ui.alpha(0xFFFFFF, (ap * rootAlpha).toInt())
                    strokePaint.strokeWidth = 3.4f
                    canvas.drawPath(arrowPath, strokePaint)
                    canvas.restore()
                }
                canvas.restore()
            }

            canvas.restore()
            canvas.restore()
        }

        private fun drawRing(canvas: Canvas, t: Float, rgb: Int, maxAlpha: Float) {
            if (t <= 0.001f || t >= 0.999f) return
            val p = easeOutCubic(t)
            val sc = 0.95f + p * 0.72f
            val alpha = ((1f - p) * maxAlpha * 255).toInt().coerceIn(0, 255)
            strokePaint.color = Ui.alpha(rgb, alpha)
            strokePaint.strokeWidth = 2.4f
            val half = 56f * sc
            ringRect.set(60f - half, 60f - half, 60f + half, 60f + half)
            canvas.drawRoundRect(ringRect, 28f * sc, 28f * sc, strokePaint)
        }
    }
}

private fun norm(ms: Float, start: Float, end: Float): Float =
    ((ms - start) / (end - start)).coerceIn(0f, 1f)

private fun easeOutCubic(t: Float): Float {
    val u = 1f - t
    return 1f - u * u * u
}

private fun easeOutBack(t: Float): Float {
    val c1 = 1.70158f
    val c3 = c1 + 1f
    val x = t - 1f
    return 1f + c3 * x * x * x + c1 * x * x
}
