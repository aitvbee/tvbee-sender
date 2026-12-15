package app.tvbee.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import app.tvbee.net.AppInfo
import app.tvbee.net.Icons

/**
 * Collection folder icon (100x100 logical grid, API 19+ safe).
 * - When real member apps are available: draws a clean folder frame housing a 2x2 grid of up to 4
 *   real rounded app icons (clipped via Canvas.clipPath so Android 4.4 stays crisp too).
 * - When no member apps are available (or none can be resolved): draws a refined two-layer honey
 *   folder mark matching TVBee's Proposal 15 visual language.
 */
class CollectionFolderIconView(
    context: Context,
    apps: List<AppInfo>,
) : View(context) {

    private val members = apps.take(4)
    private val drawables = arrayOfNulls<Drawable>(4)
    private var loadedCount = 0

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f
    }
    private val frontGradPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val backPath = Path()
    private val cellClip = Path()
    private val savedBounds = android.graphics.Rect()
    private val bodyRect = RectF(4f, 19f, 96f, 95f)
    private val fallbackFrontRect = RectF(4f, 27f, 96f, 92f)
    private val paperRect = RectF(13f, 21f, 87f, 36f)
    private val cellRect = RectF()

    init {
        // Folder back silhouette with rounded top-left tab (100x100 space)
        backPath.apply {
            moveTo(18f, 8f)
            lineTo(39f, 8f)
            quadTo(46f, 8f, 50f, 15f)
            lineTo(53f, 19f)
            lineTo(82f, 19f)
            quadTo(96f, 19f, 96f, 33f)
            lineTo(96f, 80f)
            quadTo(96f, 95f, 81f, 95f)
            lineTo(19f, 95f)
            quadTo(4f, 95f, 4f, 80f)
            lineTo(4f, 22f)
            quadTo(4f, 8f, 18f, 8f)
            close()
        }

        frontGradPaint.shader = LinearGradient(
            0f, 27f, 0f, 92f,
            0xFFFFD038.toInt(), 0xFFF59E0B.toInt(),
            Shader.TileMode.CLAMP
        )

        members.forEachIndexed { idx, app ->
            Icons.load(app) { d ->
                if (drawables[idx] == null) loadedCount++
                // Clone the cached Drawable so setBounds() here never mutates shared ImageViews elsewhere.
                drawables[idx] = d.constantState?.newDrawable(resources)?.mutate() ?: d
                invalidate()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height) / 100f
        if (s <= 0f) return
        canvas.save()
        canvas.scale(s, s)

        if (members.isNotEmpty()) {
            drawPreviewFolder(canvas)
        } else {
            drawFallbackFolder(canvas)
        }

        canvas.restore()
    }

    /** Folder container with 2x2 real app mini-icons inside. */
    private fun drawPreviewFolder(canvas: Canvas) {
        // 1. Top-left honey folder tab & back rim
        fillPaint.color = if (Ui.dark) 0xFFD99A18.toInt() else 0xFFF5B22B.toInt()
        canvas.drawPath(backPath, fillPaint)

        // 2. Frosted folder pocket front surface
        fillPaint.color = if (Ui.dark) 0xFF26262C.toInt() else 0xFFFFFBF2.toInt()
        canvas.drawRoundRect(bodyRect, 15f, 15f, fillPaint)
        strokePaint.color = if (Ui.dark) 0x4DF5B22B else 0x80EAB84B.toInt()
        canvas.drawRoundRect(bodyRect, 15f, 15f, strokePaint)

        // 3. 2x2 real mini icons (30x30 each, 6px gap, crisp rounded clip)
        val cellSize = 30f
        val xs = floatArrayOf(17f, 53f)
        val ys = floatArrayOf(24f, 60f)
        val radius = 7.5f

        for (i in 0 until 4) {
            val col = i % 2
            val row = i / 2
            val l = xs[col]
            val t = ys[row]
            cellRect.set(l, t, l + cellSize, t + cellSize)

            val d = drawables[i]
            if (d != null) {
                // Clean backing so transparent PNG logos stay crisp in both themes
                fillPaint.color = if (Ui.dark) 0xFF34343C.toInt() else 0xFFFFFFFF.toInt()
                canvas.drawRoundRect(cellRect, radius, radius, fillPaint)

                cellClip.reset()
                cellClip.addRoundRect(cellRect, radius, radius, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(cellClip)
                savedBounds.set(d.bounds)
                d.setBounds(l.toInt(), t.toInt(), (l + cellSize).toInt(), (t + cellSize).toInt())
                d.draw(canvas)
                d.bounds = savedBounds
                canvas.restore()
            } else if (i < members.size) {
                // Pending icon placeholder while network/disk load finishes
                fillPaint.color = if (Ui.dark) 0x26FFFFFF else 0x1A1C1C1E
                canvas.drawRoundRect(cellRect, radius, radius, fillPaint)
            } else {
                // Empty 2x2 slot (when collection has 2 or 3 apps): quiet subtle dot tile
                fillPaint.color = if (Ui.dark) 0x12FFFFFF else 0x0C1C1C1E
                canvas.drawRoundRect(cellRect, radius, radius, fillPaint)
            }
        }
    }

    /** Fallback: pure two-layer honey folder mark when real contents cannot be shown. */
    private fun drawFallbackFolder(canvas: Canvas) {
        // Back tab layer (deep warm amber)
        fillPaint.color = 0xFFD98A08.toInt()
        canvas.drawPath(backPath, fillPaint)

        // Crisp peeking paper sheet between back and front flaps
        fillPaint.color = 0xFFFFFDF7.toInt()
        canvas.drawRoundRect(paperRect, 6f, 6f, fillPaint)

        // Front honey flap with soft gradient + top rim highlight
        canvas.drawRoundRect(fallbackFrontRect, 15f, 15f, frontGradPaint)
        strokePaint.color = 0x55FFFFFF
        canvas.drawLine(18f, 29f, 82f, 29f, strokePaint)

        // Minimal obsidian-brown clasp bar echoing TVBee Proposal 15 bee stripe
        fillPaint.color = 0xFF1A130B.toInt()
        canvas.drawRoundRect(RectF(36f, 56f, 64f, 63f), 3.5f, 3.5f, fillPaint)
    }
}

/**
 * Rightward cascading icon stack for collection detail headers (scales to actual app count, max 6).
 * Matches the borderless rounded-square icon style of single-app detail pages (radius ~22.3%,
 * clean Ui.ICON_BG backing plate, no outer frame) while cascading smoothly to the right.
 */
class CollectionCascadeStackView(
    context: Context,
    apps: List<AppInfo>,
) : View(context) {

    private val members = apps.take(6)
    private val drawables = arrayOfNulls<Drawable>(members.size)

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val clipPath = Path()
    private val rect = RectF()
    private val savedBounds = android.graphics.Rect()

    // Logical specs (1920x1080 design units): front-left to back-right (up to 6 icons, max width 432)
    private val sizes = floatArrayOf(220f, 198f, 178f, 160f, 144f, 130f)
    private val offsets = floatArrayOf(0f, 76f, 144f, 204f, 256f, 302f)
    private val alphas = intArrayOf(255, 250, 240, 226, 210, 192)

    val logicalWidth: Int = when (members.size) {
        0 -> 220
        1 -> 220
        else -> (offsets[members.size - 1] + sizes[members.size - 1]).toInt()
    }
    val logicalHeight: Int = 224

    init {
        members.forEachIndexed { idx, app ->
            Icons.load(app) { d ->
                drawables[idx] = d.constantState?.newDrawable(resources)?.mutate() ?: d
                invalidate()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (members.isEmpty()) return
        val s = Ui.scale
        if (s <= 0f) return
        canvas.save()
        canvas.scale(s, s)

        val plateColor = Ui.ICON_BG

        // Draw back-to-front (rightmost first, leftmost on top) for guaranteed Z-order on API 19+
        for (i in members.lastIndex downTo 0) {
            val sz = sizes[i]
            val x = offsets[i]
            val y = (logicalHeight - sz) * 0.5f
            val r = sz * (58f / 260f)
            val alpha = alphas[i]

            rect.set(x, y, x + sz, y + sz)

            // Same clean backing plate as single-app detail icon (no outer frame)
            bgPaint.color = Ui.alpha(plateColor, alpha)
            canvas.drawRoundRect(rect, r, r, bgPaint)

            // Clipped app icon drawable (fit-center inside the rounded square, borderless)
            val d = drawables[i]
            if (d != null) {
                clipPath.reset()
                clipPath.addRoundRect(rect, r, r, Path.Direction.CW)
                canvas.save()
                canvas.clipPath(clipPath)
                savedBounds.set(d.bounds)
                val oldAlpha = d.alpha
                d.alpha = alpha
                d.setBounds(x.toInt(), y.toInt(), (x + sz).toInt(), (y + sz).toInt())
                d.draw(canvas)
                d.alpha = oldAlpha
                d.bounds = savedBounds
                canvas.restore()
            }
        }

        canvas.restore()
    }
}
