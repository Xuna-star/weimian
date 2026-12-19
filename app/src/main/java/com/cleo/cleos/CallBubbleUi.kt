package com.cleo.cleos

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Canvas
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import com.cleo.cleos.glass.GlassMotion
import com.cleo.cleos.glass.GlassPalette
import com.cleo.cleos.glass.GlassPalettes
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.LocalGlassAutoTint
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.glass.backdropSource
import com.cleo.cleos.glass.liquidGlass
import com.cleo.cleos.glass.rememberBackdrop
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

/** What the bubble shows, kept as one value so the call flow can replace it atomically. */
internal data class BubbleState(
    val picture: Bitmap? = null,
    val letter: String = "TA",
    val ringing: Boolean = false,
    val speaking: Boolean = false,
    val level: Float = 0f,
)

/**
 * The bubble's window content: a [ComposeView] so the small call uses the same glass as the
 * rest of the app ([liquidGlass]) instead of a second, hand-painted one.
 *
 * Touches are taken here, not by Compose: the window moves under the finger while dragging,
 * so deltas have to come from screen coordinates ([MotionEvent.rawX]) while the glass's touch
 * glow needs them in view coordinates ([MotionEvent.x]). Intercepting every gesture also keeps
 * tap, drag and long-press from fighting each other.
 */
internal class BubbleHost(context: Context) : FrameLayout(context) {
    private val compose = ComposeView(context)
    private val owner = BubbleLifecycleOwner()
    private val handler = Handler(Looper.getMainLooper())
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressMs = ViewConfiguration.getLongPressTimeout().toLong()

    /** The finger, in this view's coordinates, for the glass to light up around. */
    var press by mutableStateOf(Offset.Zero)
        private set

    /** A finger is down: the glass glows and swells, as it does for every button in the app. */
    var held by mutableStateOf(false)
        private set

    var onDrag: ((Float, Float) -> Unit)? = null
    var onDrop: (() -> Unit)? = null
    var onExpand: (() -> Unit)? = null
    var onHangUp: (() -> Unit)? = null

    private var downX = 0f
    private var downY = 0f
    private var startX = 0f
    private var startY = 0f
    private var dragging = false
    private var hungUp = false
    private val longPress = Runnable {
        hungUp = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onHangUp?.invoke()
    }

    init {
        addView(compose, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // On the host, not the ComposeView: window recomposers look the owner up from the
        // window's root view, which here is this host (an Activity's is its DecorView).
        setViewTreeLifecycleOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        owner.create()
    }

    fun setContent(content: @Composable () -> Unit) = compose.setContent(content)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        owner.start()
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(longPress)
        owner.destroy()
        super.onDetachedFromWindow()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = true

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                startX = event.rawX
                startY = event.rawY
                dragging = false
                hungUp = false
                press = Offset(event.x, event.y)
                held = true
                handler.postDelayed(longPress, longPressMs)
            }
            MotionEvent.ACTION_MOVE -> {
                press = Offset(event.x, event.y)
                if (!dragging && hypot(event.rawX - startX, event.rawY - startY) > slop) {
                    dragging = true
                    handler.removeCallbacks(longPress)
                }
                if (dragging) {
                    onDrag?.invoke(event.rawX - downX, event.rawY - downY)
                    downX = event.rawX
                    downY = event.rawY
                }
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress)
                held = false
                if (!hungUp) {
                    if (dragging) onDrop?.invoke() else onExpand?.invoke()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress)
                held = false
            }
        }
        return true
    }
}

/** A lifecycle a window that is not an Activity can still give Compose. */
private class BubbleLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val controller = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry

    fun create() {
        controller.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
    }

    fun start() {
        if (registry.currentState == Lifecycle.State.CREATED) registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        registry.currentState = Lifecycle.State.DESTROYED
    }
}

/**
 * The picture, the app's liquid glass over it, and the rings that say the call is alive.
 *
 * The picture is recorded as the backdrop and the glass is laid over it as a sibling — never
 * inside it — which is the one rule glass has: a lens may look at a source, not sit in it.
 */
@Composable
internal fun BubbleContent(host: BubbleHost, state: BubbleState) {
    val dark = isSystemInDarkTheme()
    val palette = remember(dark) { GlassPalettes.build(dark = dark) }
    val backdrop = rememberBackdrop()
    val motion = remember { GlassMotion() }

    val glow by animateFloatAsState(
        if (host.held) 1f else 0f,
        tween(if (host.held) 130 else 480),
        label = "glow",
    )
    val swell by animateFloatAsState(
        if (host.held) 2.2f else 0f,
        spring(dampingRatio = 0.42f, stiffness = 520f),
        label = "swell",
    )
    SideEffect {
        motion.touch = host.press
        motion.glow = glow
        motion.swellX = swell
        motion.swellY = swell
    }

    // Chrome glass is the app's lens material; its tint is thinned so the face stays legible.
    val lens = remember(palette) {
        palette.chrome.copy(
            blur = 0.dp,
            refraction = 16.dp,
            bevel = 11.dp,
            dispersion = 0.30f,
            highlight = 0.55f,
            tint = palette.chrome.tint.copy(alpha = 0.14f),
            shadowAlpha = 0.12f,
            shadowRadius = 10.dp,
            shadowOffsetY = 3.dp,
        )
    }

    CompositionLocalProvider(
        LocalGlassPalette provides palette,
        LocalGlassAutoTint provides false,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = "通话中的 TA，点一下回到通话，长按挂断" },
        ) {
            CallRings(state)
            Box(Modifier.fillMaxSize().padding(12.dp).backdropSource(backdrop)) {
                AvatarDisc(state, palette)
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(12.dp)
                    .liquidGlass(backdrop, lens, GlassShape.Capsule, motion),
            )
        }
    }
}

@Composable
private fun AvatarDisc(state: BubbleState, palette: GlassPalette) {
    val image = remember(state.picture) { state.picture?.asImageBitmap() }
    Box(
        Modifier.fillMaxSize().clip(CircleShape).background(palette.accent),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(image, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            val two = state.letter.codePointCount(0, state.letter.length) > 1
            Text(
                state.letter,
                color = Color.White,
                fontSize = if (two) 24.sp else 30.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/** Rings round the glass: two going out while it rings, then one swelling with the voice. */
@Composable
private fun CallRings(state: BubbleState) {
    val live = state.ringing || state.speaking || state.level > 0.01f
    var clock by remember { mutableLongStateOf(0L) }
    LaunchedEffect(live) {
        if (!live) return@LaunchedEffect
        while (true) clock = withFrameNanos { it }
    }
    Canvas(Modifier.fillMaxSize()) {
        val r = size.minDimension / 2f - 12.dp.toPx()
        val stroke = Stroke(2.dp.toPx())
        val white = Color.White
        if (state.ringing) {
            val beat = (clock % RING_BEAT_NS) / RING_BEAT_NS.toFloat()
            for (k in 0..1) {
                val t = (beat + k * 0.5f) % 1f
                drawCircle(
                    white.copy(alpha = 0.55f * (1f - t)),
                    r + 3.dp.toPx() + 9.dp.toPx() * t,
                    style = stroke,
                )
            }
        } else {
            val breath = if (state.speaking) 0.5f + 0.5f * sin(clock / BREATH_NS.toFloat() * 2 * PI).toFloat() else 0f
            val swell = maxOf(state.level, breath * 0.35f)
            drawCircle(
                white.copy(alpha = 0.22f + 0.35f * swell),
                r + 2.dp.toPx() + 7.dp.toPx() * swell,
                style = stroke,
            )
            drawCircle(
                white.copy(alpha = 0.10f + 0.14f * swell),
                r + 1.dp.toPx() + 3.dp.toPx() * swell,
                style = stroke,
            )
        }
    }
}

private const val RING_BEAT_NS = 2_400_000_000L
private const val BREATH_NS = 1_800_000_000L
