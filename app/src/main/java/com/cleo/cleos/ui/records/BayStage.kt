package com.cleo.cleos.ui.records

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Normalised camera projection from Blender: the real curved glass and the easel. */
internal class BayProjection(raw: JSONObject) {
    val cardX = point(raw, "card").first
    val cardY = point(raw, "card").second
    val prevX = point(raw, "prev").first
    val nextX = point(raw, "next").first
    private val glass: FloatArray = raw.getJSONArray("glass").let { arr ->
        FloatArray(arr.length() * 2) { i ->
            val p = arr.getJSONArray(i / 2)
            p.getDouble(i % 2).toFloat()
        }
    }

    fun glassPoints(): FloatArray = glass.copyOf()

    /** Ray-casting in camera space; no rectangular approximation around the bow window. */
    fun insideGlass(nx: Float, ny: Float): Boolean {
        var inside = false
        var j = glass.size - 2
        var i = 0
        while (i < glass.size) {
            val xi = glass[i]
            val yi = glass[i + 1]
            val xj = glass[j]
            val yj = glass[j + 1]
            if ((yi > ny) != (yj > ny) && nx < (xj - xi) * (ny - yi) / (yj - yi) + xi) inside = !inside
            j = i
            i += 2
        }
        return inside
    }

    private companion object {
        fun point(raw: JSONObject, name: String): Pair<Float, Float> =
            raw.getJSONArray(name).let { it.getDouble(0).toFloat() to it.getDouble(1).toFloat() }
    }
}

internal fun loadBayProjection(context: Context): BayProjection =
    context.assets.open("serein/bay/projection.json").bufferedReader().use { BayProjection(JSONObject(it.readText())) }

/** The three approved rasters for one theme. [dew] is shared by all eight. */
internal class BayScene(
    val theme: Int,
    val far: Bitmap,
    val near: Bitmap,
    val room: Bitmap,
    val dew: Bitmap,
) {
    fun recycle() {
        for (b in listOf(far, near, room)) if (!b.isRecycled) b.recycle()
    }
}

internal fun loadDew(context: Context): Bitmap =
    context.assets.open("serein/bay/dew.webp").use { requireNotNull(BitmapFactory.decodeStream(it)) }

internal fun loadBayScene(context: Context, theme: Int, dew: Bitmap): BayScene {
    val names = if (theme == 7) {
        listOf("distance.jpg", "flowers.webp", "interior.webp")
    } else {
        listOf("far$theme.webp", "near$theme.webp", "in$theme.webp")
    }
    fun bitmap(name: String): Bitmap =
        context.assets.open("serein/bay/$name").use { input ->
            requireNotNull(BitmapFactory.decodeStream(input)) { "Cannot decode $name" }
        }
    return BayScene(theme, bitmap(names[0]), bitmap(names[1]), bitmap(names[2]), dew)
}

/**
 * Native view of the approved Blender scene. Painting here avoids the WebView canvas path that
 * stayed black on the phone, and lets the walls/curtains cover rain exactly where the room is
 * opaque. Page flip and lift are physical animations, not still overlays.
 */
internal class BayStageView(context: Context) : View(context) {
    var onTapCard: (() -> Unit)? = null
    var onTapGlass: (() -> Unit)? = null
    var onTapLifted: (() -> Unit)? = null
    var onLower: (() -> Unit)? = null
    var onPage: ((Int) -> Unit)? = null

    private var projection: BayProjection? = null
    private var scene: BayScene? = null
    private var oldScene: BayScene? = null
    private var fade = 1f
    private var lifted = false
    private var lift = 0f
    private var flipAt = -10_000L
    private var flipDir = 1
    private var paused = false
    private var attached = false
    private var topFadeStart = 0f
    private var topFadeEnd = 0f
    private var bottomOpaqueDist = 0f
    private var bottomClearDist = 0f
    private val edgePaint = Paint()

    // Drag-to-turn, matching the study's draggable room: the whole interior turns in
    // perspective (walls, curtains, bay window, exterior and easel together).
    private var lookX = 0f
    private var lookY = 0f
    private var aimX = 0f
    private var aimY = 0f
    private var startAimX = 0f
    private var startAimY = 0f
    private var dragMode = 0 // 0 undecided, 1 turn room, 2 page-scrub on the easel
    private var downOnEasel = false
    private val tiltCamera = Camera().apply { setLocation(0f, 0f, -14f) }
    private val sceneMatrix = Matrix()
    private val inverseMatrix = Matrix()

    private var cardTitle = ""
    private var cardDate = ""
    private var cardSub = ""
    private var cardKey = ""
    private var pageShift = 0f

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint().apply { color = Color.argb(110, 36, 28, 39) }
    private val paperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FAF2E4") }
    private val paperShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(76, 39, 25, 33) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.5f
        color = Color.parseColor("#AC8C62")
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val glassPath = Path()
    private var glassPathKey: BayProjection? = null

    private val drops = List(26) { i ->
        val rnd = Random(71 + i * 13)
        BotDrop(
            x = 310f + rnd.nextFloat() * 510f,
            y0 = 250f + rnd.nextFloat() * 110f,
            run = 740f + rnd.nextFloat() * 190f,
            speed = 8f + rnd.nextFloat() * 14f,
            phase = rnd.nextFloat(),
            r = 2.1f + rnd.nextFloat() * 2.9f,
            drift = 0.085f + rnd.nextFloat() * 0.04f,
        )
    }

    private data class BotDrop(val x: Float, val y0: Float, val run: Float, val speed: Float, val phase: Float, val r: Float, val drift: Float)

    private val tick = object : Runnable {
        override fun run() {
            if (!attached || paused || !isShown) return
            invalidate()
            postDelayed(this, 33L)
        }
    }

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var moved = false

    init {
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = true
        isFocusable = true
    }

    /** Pixel distances from the top/bottom for the wallpaper transitions under the glass bars. */
    fun setFade(topStart: Float, topEnd: Float, bottomOpaque: Float, bottomClear: Float) {
        if (topStart == topFadeStart && topEnd == topFadeEnd && bottomOpaque == bottomOpaqueDist && bottomClear == bottomClearDist) return
        topFadeStart = topStart
        topFadeEnd = topEnd
        bottomOpaqueDist = bottomOpaque
        bottomClearDist = bottomClear
        invalidate()
    }

    fun setProjection(value: BayProjection) {
        if (projection !== value) {
            projection = value
            glassPathKey = null
        }
    }

    fun setScene(value: BayScene?) {
        if (scene === value) return
        val previous = scene
        scene = value
        if (value != null && previous != null && previous.theme != value.theme) {
            oldScene?.recycle()
            oldScene = previous
            fade = 0f
            aimX = 0f
            aimY = 0f
        } else if (value != null && previous == null) {
            fade = 1f
        } else if (value != null && previous != null && previous.theme == value.theme) {
            previous.recycle()
        }
        flipAt = -10_000L
        invalidate()
    }

    fun setCard(title: String, date: String, sub: String, key: String) {
        if (title == cardTitle && date == cardDate && sub == cardSub && key == cardKey) return
        cardTitle = title
        cardDate = date
        cardSub = sub
        cardKey = key
        var h = 17
        for (c in key) h = h * 31 + c.code
        pageShift = ((h and 0x3fffffff) % 1000) / 500f - 1f
        invalidate()
    }

    fun setLifted(value: Boolean) {
        if (lifted != value) {
            lifted = value
            invalidate()
        }
    }

    fun pageFlip(direction: Int) {
        flipDir = if (direction < 0) -1 else 1
        flipAt = SystemClock.uptimeMillis()
        // Each newly read page returns to the approved straight-on framing.
        aimX = 0f
        aimY = 0f
        invalidate()
    }

    fun setPaused(value: Boolean) {
        if (paused == value) return
        paused = value
        removeCallbacks(tick)
        if (!value && attached) postDelayed(tick, 33L)
    }

    fun release() {
        attached = false
        paused = true
        removeCallbacks(tick)
        oldScene?.recycle()
        oldScene = null
        scene?.recycle()
        scene = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
        removeCallbacks(tick)
        if (!paused) postDelayed(tick, 33L)
    }

    override fun onDetachedFromWindow() {
        attached = false
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        removeCallbacks(tick)
        if (visibility == VISIBLE && attached && !paused) postDelayed(tick, 33L)
    }

    private fun sceneTransform(): FloatArray {
        val s = max(width / 900f, height / 1600f)
        return floatArrayOf(s, (width - 900f * s) * .5f, (height - 1600f * s) * .5f)
    }

    private fun buildGlassPath(p: BayProjection): Path {
        if (glassPathKey === p) return glassPath
        glassPath.reset()
        glassPathKey = p
        val raw = p.glassPoints()
        if (raw.isNotEmpty()) {
            glassPath.moveTo(raw[0] * 900f, raw[1] * 1600f)
            var i = 2
            while (i < raw.size) {
                glassPath.lineTo(raw[i] * 900f, raw[i + 1] * 1600f)
                i += 2
            }
            glassPath.close()
        }
        return glassPath
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        val now = SystemClock.uptimeMillis()
        val target = if (lifted) 1f else 0f
        val diff = target - lift
        if (abs(diff) > .001f) lift += diff * .2f else lift = target
        if (fade < 1f) fade = min(1f, fade + .075f)
        val aimDx = aimX - lookX
        val aimDy = aimY - lookY
        if (abs(aimDx) > .0006f || abs(aimDy) > .0006f) {
            lookX += aimDx * .2f
            lookY += aimDy * .2f
        } else {
            lookX = aimX
            lookY = aimY
        }

        val t = sceneTransform()
        val s = t[0]
        val ox = t[1]
        val oy = t[2]
        val l = lift

        if (l > .01f) {
            scrimPaint.alpha = (l * .43f * 255f).toInt().coerceIn(0, 255)
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
        }

        canvas.save()
        canvas.translate(ox, oy)
        canvas.scale(s, s)
        val lxNow = lookX
        val lyNow = lookY
        if (abs(lxNow) > .002f || abs(lyNow) > .002f) {
            buildLookMatrix(sceneMatrix, lxNow, lyNow)
            canvas.concat(sceneMatrix)
        }

        val current = scene
        val p = projection
        if (current != null && p != null) {
            bitmapPaint.alpha = 255
            // Far -> flowers -> static dew -> live drops -> room, all under one room transform
            // so the whole interior turns together. The room's transparent openings expose the
            // rain; opaque curtains, sill and furniture naturally cover it.
            canvas.drawBitmap(current.far, 0f, 0f, bitmapPaint)
            canvas.drawBitmap(current.near, 0f, 0f, bitmapPaint)
            canvas.drawBitmap(current.dew, 0f, 0f, bitmapPaint)
            drawLiveGlass(canvas, current, p, now / 1000f)
            canvas.drawBitmap(current.room, 0f, 0f, bitmapPaint)
            bitmapPaint.alpha = 255
            drawEasel(canvas, current, p, now)
            oldScene?.let { old ->
                val a = ((1f - fade).coerceIn(0f, 1f) * 255f).toInt()
                if (a > 0) {
                    bitmapPaint.alpha = a
                    drawOldScene(canvas, old, now)
                    bitmapPaint.alpha = 255
                }
            }
        } else {
            bitmapPaint.alpha = 255
        }
        canvas.restore()

        applyFadeEdges(canvas)
        canvas.restoreToCount(layer)

        if (fade >= 1f && oldScene != null) {
            oldScene?.recycle()
            oldScene = null
        }
    }

    /** Dissolve into the app wallpaper behind the floating top and bottom glass controls. */
    private fun applyFadeEdges(canvas: Canvas) {
        val h = height.toFloat()
        val w = width.toFloat()
        if (h <= 0f || w <= 0f) return
        edgePaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        if (topFadeEnd > 0f) {
            val end = topFadeEnd.coerceIn(1f, h)
            val stop = (topFadeStart / end).coerceIn(0f, 1f)
            edgePaint.shader = LinearGradient(
                0f, 0f, 0f, end,
                intArrayOf(Color.TRANSPARENT, Color.BLACK),
                floatArrayOf(stop, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, end, edgePaint)
        }
        val opaqueY = (h - bottomOpaqueDist).coerceIn(0f, h)
        val clearY = (h - bottomClearDist).coerceIn(opaqueY, h)
        if (clearY > opaqueY) {
            edgePaint.shader = LinearGradient(
                0f, opaqueY, 0f, clearY,
                intArrayOf(Color.BLACK, Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, opaqueY, w, h, edgePaint)
        } else if (bottomClearDist > 0f) {
            edgePaint.color = Color.TRANSPARENT
            canvas.drawRect(0f, opaqueY, w, h, edgePaint)
        }
        edgePaint.shader = null
        edgePaint.xfermode = null
    }

    /**
     * The room turns as one rigid picture around its centre: yaw from horizontal drag,
     * pitch from vertical drag, following the finger, with a gentle zoom so rotated corners
     * always stay outside the frame (verified for every look in [-1, 1]).
     */
    private fun buildLookMatrix(out: Matrix, lx: Float, ly: Float) {
        tiltCamera.save()
        tiltCamera.rotateX(-ly * 4f)
        tiltCamera.rotateY(lx * 6f)
        tiltCamera.getMatrix(out)
        tiltCamera.restore()
        val cx = 450f
        val cy = 800f
        val tx = cx + lx * 30f
        val ty = cy + ly * 18f
        val zoom = 1f + .28f * max(abs(lx), abs(ly))
        out.preTranslate(-cx, -cy)
        out.postTranslate(tx, ty)
        out.postScale(zoom, zoom, tx, ty)
    }

    /** View pixel -> untouched layer/scene coordinates, undoing the room turn if it is rotated. */
    private fun scenePoint(x: Float, y: Float): Pair<Float, Float>? {
        projection ?: return null
        val t = sceneTransform()
        var sx = (x - t[1]) / t[0]
        var sy = (y - t[2]) / t[0]
        if (abs(lookX) > .0005f || abs(lookY) > .0005f) {
            buildLookMatrix(sceneMatrix, lookX, lookY)
            if (sceneMatrix.invert(inverseMatrix)) {
                val pt = floatArrayOf(sx, sy)
                inverseMatrix.mapPoints(pt)
                sx = pt[0]
                sy = pt[1]
            }
        }
        return sx to sy
    }

    private fun drawOldScene(canvas: Canvas, old: BayScene, @Suppress("UNUSED_PARAMETER") now: Long) {
        if (old.far.isRecycled || old.near.isRecycled || old.room.isRecycled) return
        canvas.drawBitmap(old.far, 0f, 0f, bitmapPaint)
        canvas.drawBitmap(old.near, 0f, 0f, bitmapPaint)
        canvas.drawBitmap(old.dew, 0f, 0f, bitmapPaint)
        canvas.drawBitmap(old.room, 0f, 0f, bitmapPaint)
    }

    private fun drawLiveGlass(canvas: Canvas, scene: BayScene, p: BayProjection, seconds: Float) {
        val path = buildGlassPath(p)
        canvas.save()
        canvas.clipPath(path)
        val source = Rect()
        val dest = RectF()
        for (d in drops) {
            val span = (d.phase + seconds * d.speed / d.run) % 1f
            val y = d.y0 + span * d.run
            val x = d.x - (y - 250f) * d.drift + sin(y * .052f) * 1.15f
            val r = d.r
            val h = r * 1.55f
            // Tiny refracted sample from the scene actually behind this droplet.
            source.set(
                (x - r + 5f).toInt().coerceIn(0, 899),
                (y - h + 2f).toInt().coerceIn(0, 1599),
                (x + r + 7f).toInt().coerceIn(1, 900),
                (y + h + 4f).toInt().coerceIn(1, 1600),
            )
            dest.set(x - r, y - h, x + r, y + h)
            if (source.width() > 1 && source.height() > 1) {
                canvas.drawBitmap(scene.far, source, dest, bitmapPaint)
                canvas.drawBitmap(scene.near, source, dest, bitmapPaint)
            }
            // Rim highlight and a thin sliding trace.
            linePaint.color = Color.argb(150, 244, 251, 255)
            linePaint.strokeWidth = r * .34f
            canvas.drawArc(dest, 195f, 165f, false, linePaint)
            linePaint.color = Color.argb(72, 242, 251, 255)
            linePaint.strokeWidth = r * .42f
            canvas.drawLine(x + r * .22f, y - h, x + r * .5f + 0.6f * sin(y * .031f), y - h - 36f - r * 9f, linePaint)
            linePaint.color = Color.argb(55, 235, 248, 255)
            linePaint.strokeWidth = r * .28f
            canvas.drawLine(x + 1f, y - h, x + 2.5f, y - h - 19f, linePaint)
        }
        canvas.restore()
    }

    private fun drawEasel(canvas: Canvas, scene: BayScene, p: BayProjection, now: Long) {
        val cx = p.cardX * 900f
        val cy = p.cardY * 1600f - 3f
        val lift = this.lift
        val elapsed = (now - flipAt).coerceAtLeast(0L)
        val turn = if (elapsed < 690L) sin(Math.PI.toFloat() * (elapsed / 690f).coerceIn(0f, 1f)) else 0f
        val k = 1f + lift * 4.65f

        val tx = cx + (450f - cx) * lift
        val ty = cy + (770f - cy) * lift - turn * 8f
        canvas.save()
        canvas.translate(tx, ty)
        canvas.rotate(turn * flipDir * 11f)
        canvas.scale(k * (1f - .24f * turn), k)

        if (lift > .01f) {
            canvas.drawRect(-58f, -50f, 58f, 53f, paperShadowPaint)
            canvas.drawRect(-58f, -50f, 58f, 53f, paperPaint)
            canvas.drawRect(-56f, -48f, 56f, 51f, borderPaint)
        }

        val title = cardTitle.ifBlank { "窗影" }
        val cps = title.codePoints().toArray()
        val lines = if (cps.size > 14) {
            val first = String(cps, 0, 14)
            val restCount = min(14, cps.size - 14)
            val rest = String(cps, 14, restCount) + if (cps.size > 28) "…" else ""
            listOf(first, rest)
        } else listOf(title)
        val multi = lines.size > 1
        val p = lift.coerceIn(0f, 1f)
        // Raised layout: the picture keeps its own 7:6 frame, with a clean caption strip
        // underneath so the title never sits on top of the painting. Smaller picture when
        // the title needs two lines.
        val halfW = if (multi) 41f else 45f
        val imgH = halfW * 2f * 6f / 7f
        if (!scene.far.isRecycled) {
            // Keep the painting at 7:6 so it matches the 98 x 84 frame exactly; clamping the
            // right/bottom independently used to stretch the lifted picture vertically.
            val srcW = 406
            val srcH = 348
            val left = (301f + pageShift * 38f).toInt().coerceIn(0, 900 - srcW)
            val top = (492f + pageShift * 18f).toInt().coerceIn(0, 1600 - srcH)
            val src = Rect(left, top, left + srcW, top + srcH)
            val dstLeft = -49f + (-halfW + 49f) * p
            val dstRight = 49f + (halfW - 49f) * p
            val dstTop = -42f + (-46f + 42f) * p
            val dstBottom = 42f + (-46f + imgH - 42f) * p
            val dst = RectF(dstLeft, dstTop, dstRight, dstBottom)
            canvas.drawBitmap(scene.far, src, dst, bitmapPaint)
        }

        if (lift > .3f) {
            textPaint.color = Color.parseColor("#45363B")
            textPaint.textSize = if (multi) 5.8f else 6.4f
            val step = if (multi) 7f else 0f
            var baseY = if (multi) 33.7f else 40.4f
            for (line in lines) {
                canvas.drawText(line, 0f, baseY, textPaint)
                baseY += step
            }
            val note = listOf(cardDate, cardSub).filter { it.isNotBlank() }.joinToString("  ·  ")
            if (note.isNotBlank()) {
                textPaint.color = Color.parseColor("#725856")
                textPaint.textSize = 5.4f
                canvas.drawText(note.take(32), 0f, 47.9f, textPaint)
            }
        }
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                moved = false
                dragMode = 0
                startAimX = aimX
                startAimY = aimY
                downOnEasel = projection?.let { p ->
                    scenePoint(event.x, event.y)?.let { (_, sy) ->
                        abs(sy / 1600f - p.cardY) < .05f
                    } ?: false
                } ?: false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (!moved && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                    moved = true
                    // A horizontal scrub that starts on the easel still flips pages; dragging
                    // the window or wall turns the view like the study's orbit drag.
                    dragMode = if (downOnEasel && abs(dx) > abs(dy)) 2 else 1
                }
                if (moved && dragMode == 1) {
                    aimX = (startAimX + dx / (width * .34f)).coerceIn(-1f, 1f)
                    aimY = (startAimY + dy / (height * .34f)).coerceIn(-1f, 1f)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
            MotionEvent.ACTION_UP -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (dragMode == 2 &&
                    abs(dx) > 24f * resources.displayMetrics.density &&
                    abs(dx) > abs(dy)
                ) {
                    onPage?.invoke(if (dx < 0) 1 else -1)
                    return true
                }
                if (moved && dragMode == 1) return true
                if (moved && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) return true
                tap(event.x, event.y)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun tap(x: Float, y: Float) {
        val p = projection ?: return
        val (sx, sy) = scenePoint(x, y) ?: return
        val nx = sx / 900f
        val ny = sy / 1600f
        if (lifted) {
            if (abs(sx - 450f) < 300f && abs(sy - 770f) < 265f) onTapLifted?.invoke() else onLower?.invoke()
            return
        }
        val cx = p.cardX * 900f
        val cy = p.cardY * 1600f
        if (abs(sx - cx) < 54f && abs(sy - cy) < 44f) {
            onTapCard?.invoke()
            return
        }
        if (abs(ny - p.cardY) < .038f) {
            if (abs(nx - p.prevX) < .053f) { onPage?.invoke(-1); return }
            if (abs(nx - p.nextX) < .053f) { onPage?.invoke(1); return }
        }
        // Keep the easel strip exclusive so a tap near the sill never pages unexpectedly.
        if (abs(ny - p.cardY) < .038f) return
        if (p.insideGlass(nx, ny)) onTapGlass?.invoke()
    }
}
