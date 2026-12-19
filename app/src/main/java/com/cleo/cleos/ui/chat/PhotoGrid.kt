package com.cleo.cleos.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangedIgnoreConsumed
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.cleo.cleos.ai.PhotoGen
import com.cleo.cleos.data.GallerySaver
import com.cleo.cleos.data.MessageImage
import com.cleo.cleos.glass.GlassButton
import com.cleo.cleos.glass.GlassIconButton
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.glass.LocalWallpaperBackdrop
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.PI

/** Corner of a card in the deck. */
private val FanCorner = 12.dp

/* ---- The deck: one upright card, the others folded away behind it ---- */
//
// Where a card sits is given by its distance from the front card, in card sizes. The first step
// out is a thin sliver; the second leans a little further, so it reads as a stack and not as a
// stripe. In the middle of a deck there is one on each side.

private const val DeckStepNear = 0.125f   // x of the first card out, of the card's width
private const val DeckStepFar = 0.135f    // x added by every further card
private const val DeckShrinkStep = 0.09f  // scale lost per step out
private const val DeckTiltNear = 2.1f     // degrees of the first step out
private const val DeckTiltFar = 2f        // degrees added by every further card
private const val DeckRoom = 1.5f         // room the whole deck takes, in cards
private const val DeckShape = 4f / 3f       // a card's height, of its width; the same for every picture
private const val DeckEachSide = 1        // cards kept on either side of the front one

/** How far out a card [d] steps from the front one sits. x/y are pixels. */
private class DeckPlace(val scale: Float, val tilt: Float, val x: Float, val y: Float)

/**
 * WeChat-style card peel: at a whole step the deck keeps its folded silhouette; halfway through
 * a turn the outgoing card pulls far out, tilts and drops slightly, while the incoming card only
 * leans a little. `peelSide` says which way the deck is travelling: +1 when the card on the left
 * is leaving, -1 when the card on the right is leaving.
 */
private fun deckPlace(d: Float, peelSide: Float, cardPx: Float): DeckPlace {
    val side = if (d < 0f) -1f else 1f
    val out = abs(d)
    val far = (out - 1f).coerceAtLeast(0f)
    val wave = if (out < 1f) sin(PI.toFloat() * out).coerceAtLeast(0f) else 0f
    val outgoing = peelSide != 0f && side * peelSide < 0f
    val weight = if (outgoing) 1f else 0.16f
    val peel = wave * weight
    val baseScale = 1f - DeckShrinkStep * out
    return DeckPlace(
        scale = (baseScale - 0.07f * peel).coerceAtLeast(0.5f),
        tilt = side * (DeckTiltNear * minOf(out, 1f) + DeckTiltFar * far) +
            side * (if (outgoing) 10.5f else -3.5f) * peel,
        x = side * cardPx * (DeckStepNear * minOf(out, 1f) + DeckStepFar * far) +
            side * cardPx * 0.72f * peel,
        y = cardPx * 0.05f * wave,
    )
}

/**
 * Pictures sent with one message: the front card upright, the rest folded behind it to the
 * right, the count beside it. A sideways flick walks the deck one card at a time, so in the
 * middle one shows on each side. The count, "展开 11", opens the full-screen preview where every
 * picture can be swiped through; nothing spreads out inside the chat, so the stack never grows
 * past its room and never pushes the speaker's face out. Tapping a card opens the preview at
 * that picture. There is no separate "展开全部" line above it.
 *
 * The card is one fixed size, 3:4, whatever the photograph's own shape: a wide one is cropped
 * to fit rather than given a wide card, so every message sits the same in the chat.
 */
@Composable
internal fun PictureGroup(pictures: List<MessageImage>, onLongPress: () -> Unit, chipFirst: Boolean = false, faceAfter: Boolean = false) {
    if (pictures.isEmpty()) return
    var preview by remember(pictures) { mutableStateOf<Int?>(null) }
    var front by remember(pictures) { mutableIntStateOf(0) }
    BoxWithConstraints {
    // With several pictures the card yields to the room: the count and the whole deck have to
    // fit in what is left of the row, whatever the screen, and never crowd out the speaker's
    // own face, which stands after the message. 92dp is the count, the gap and the deck's margin.
    val cardWidth = if (pictures.size == 1) minOf(bubbleMaxWidth(), 190.dp)
        else ((maxWidth - (if (faceAfter) AvatarSize + AvatarGap else 0.dp) - 92.dp) / DeckRoom).coerceIn(80.dp, 156.dp)
    val cardHeight = cardWidth * DeckShape
    // A picture the TA had made is not a photograph in a deck: it is shown whole, in its own
    // shape, and kept to a size that leaves most of the screen to the chat.
    if (pictures.size == 1 && pictures[0].source == PhotoGen.SOURCE) {
        val picture = pictures[0]
        val shape = (if (picture.width > 0 && picture.height > 0) picture.width.toFloat() / picture.height else DeckShape).coerceIn(0.5f, 3f)
        val limit = minOf(bubbleMaxWidth(), WholeSide)
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val images = appContainer().images
        val glass = LocalGlassPalette.current
        val wallpaper = LocalWallpaperBackdrop.current
        var saving by remember(picture.file) { mutableStateOf(false) }
        Box(
            Modifier.widthIn(max = limit).heightIn(max = WholeSide).aspectRatio(shape)
                .clip(RoundedCornerShape(FanCorner))
                .combinedClickable(onClick = { preview = 0 }, onLongClick = onLongPress),
        ) {
            FanPicture(picture.file, 0, whole = true)
            // 生成的图片：右下角原生磨砂玻璃下载键，存进手机相册
            GlassIconButton(
                icon = if (saving) Icons.Rounded.HourglassEmpty else Icons.Rounded.Download,
                contentDescription = "保存图片",
                onClick = {
                    if (!saving) {
                        saving = true
                        scope.launch {
                            val ok = GallerySaver.save(context, images.file(picture.file))
                            saving = false
                            android.widget.Toast.makeText(context, if (ok) "已保存到相册" else "保存失败", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                backdrop = wallpaper,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                style = glass.chrome,
                tint = glass.content,
                size = 34.dp,
            )
        }
    } else if (pictures.size == 1) {
        // One picture is just a picture: it sits flush on this side of the row, lined up with
        // the words above and below, with no deck margin around it.
        Box(
            Modifier.size(cardWidth, cardHeight)
                .clip(RoundedCornerShape(FanCorner))
                .combinedClickable(onClick = { preview = 0 }, onLongClick = onLongPress),
        ) { FanPicture(pictures[0].file, 0) }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (chipFirst) CountChip(pictures.size) { preview = front }
            FoldDeck(
                pictures = pictures, front = front, onFront = { front = it },
                cardWidth = cardWidth, cardHeight = cardHeight,
                onOpen = { preview = it }, onLongPress = onLongPress,
            )
            if (!chipFirst) CountChip(pictures.size) { preview = front }
        }
    }
    preview?.let { start -> PhotoPreview(pictures, start, onDismiss = { preview = null }) }
    }
}

/** "展开 11": the count of what is folded away, and the way into the full-screen preview. */
@Composable
private fun CountChip(count: Int, onClick: () -> Unit) {
    val palette = LocalGlassPalette.current
    GlassButton(
        onClick = onClick,
        backdrop = LocalWallpaperBackdrop.current,
        style = palette.chrome,
        contentColor = palette.contentSecondary,
        shape = GlassShape.Capsule,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text("展开 $count", fontSize = 13.sp, letterSpacing = 2.sp)
    }
}

/**
 * The deck itself, shared by the chat and the album. WeChat-style: cards follow the finger 1:1
 * while dragging, then settle onto a page with a light spring; a quick flick turns the page even
 * when the drag was short. Only cards near the front are composed; the rest wait their turn.
 */
@Composable
private fun FoldDeck(
    pictures: List<MessageImage>,
    front: Int,
    onFront: (Int) -> Unit,
    cardWidth: Dp,
    cardHeight: Dp,
    onOpen: (Int) -> Unit,
    onLongPress: () -> Unit,
    fillWidth: Boolean = false,
) {
    val last = pictures.lastIndex
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val cardPx = with(density) { cardWidth.toPx() }.coerceAtLeast(1f)
    // Light and quick, with just a hint of overshoot — not the heavy, stuck feeling of a stiff spring.
    val settle = spring(dampingRatio = 0.68f, stiffness = 430f, visibilityThreshold = 0.0005f)
    val biasSpring = spring(dampingRatio = 0.82f, stiffness = 520f, visibilityThreshold = 0.001f)
    // Continuous deck position, in card units. Written directly during a drag for a 1:1 feel.
    var settled by remember { mutableFloatStateOf(front.toFloat()) }
    // +1 means the left card is peeling away, -1 the right card. Crossfades when a gesture reverses.
    var peelSide by remember { mutableFloatStateOf(1f) }
    var animating by remember { mutableStateOf<Job?>(null) }
    var biasAnimating by remember { mutableStateOf<Job?>(null) }
    // The finger sets the peel side immediately; the settle crossfades it if the page snaps back.
    fun aimPeel(side: Float) {
        if (side == 0f || side == peelSide) return
        biasAnimating?.cancel()
        biasAnimating = scope.launch {
            animate(peelSide, side, 0f, biasSpring) { value, _ -> peelSide = value }
        }
    }
    fun snapPeel(side: Float) {
        if (side == 0f) return
        biasAnimating?.cancel()
        peelSide = side
    }
    // Settle to a page, cancelling any earlier settle so a quick swipe never fights itself.
    fun settleTo(target: Float) {
        animating?.cancel()
        animating = scope.launch {
            val from = settled
            animate(from, target, 0f, settle) { value, _ -> settled = value }
        }
    }
    // Follow an outside change (a refreshed list resets `front`) without fighting a live drag.
    LaunchedEffect(front, last) {
        if (abs(settled - front) > 0.02f) settleTo(front.toFloat())
    }
    // The gesture is set up once, so it must read where the deck is now, not where it was then.
    val current by rememberUpdatedState(front)
    // Drag far enough to commit a page (a fraction of a card), or flick fast enough.
    val commit = 0.22f
    val flick = 380f // px/s

    Box(
        (if (fillWidth) Modifier.fillMaxWidth() else Modifier.width(cardWidth * DeckRoom + 8.dp))
            .height(cardHeight + 12.dp)
            .pointerInput(last, cardPx) {
                val tracker = VelocityTracker()
                var shift = 0f // px dragged since this gesture began
                var base = 0f // deck position when this gesture began
                detectHorizontalDragGestures(
                    onDragStart = { tracker.resetTracking(); shift = 0f; base = settled; animating?.cancel() },
                    onDragEnd = {
                        val vx = tracker.calculateVelocity().x
                        val delta = shift / cardPx // negative = pulled left = next card
                        val step = when {
                            abs(vx) > flick && abs(delta) > 0.04f -> if (delta < 0f) 1 else -1
                            abs(delta) >= commit -> if (delta < 0f) 1 else -1
                            else -> 0
                        }
                        val target = (current + step).coerceIn(0, last)
                        val remaining = target.toFloat() - settled
                        if (abs(remaining) > 0.001f) aimPeel(if (remaining > 0f) 1f else -1f)
                        settleTo(target.toFloat())
                        onFront(target)
                    },
                    onDragCancel = {
                        val remaining = base - settled
                        if (abs(remaining) > 0.001f) aimPeel(if (remaining > 0f) 1f else -1f)
                        settleTo(base)
                    },
                ) { change, amount ->
                    change.consume()
                    tracker.addPosition(change.uptimeMillis, change.position)
                    shift += amount
                    // 1:1 with the finger; the two ends push back so the deck can't run away.
                    val raw = base - shift / cardPx
                    val next = if (raw < 0f) raw * 0.35f else if (raw > last) last + (raw - last) * 0.35f else raw
                    if (abs(next - settled) > 0.0001f) snapPeel(if (next > settled) 1f else -1f)
                    settled = next
                }
            },
    ) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // Keep the original deck silhouette: in the middle one card shows on each side, at the
        // first card two trail to the right and at the last two lead on the left. Whether a card
        // is "kept" eases in/out with the live position, so an edge card never pops. Fade, scale
        // and tilt all come from `settled`, so they move together with the finger.
        for (i in (front - 3).coerceAtLeast(0)..minOf(last, front + 3)) {
            val out = i - settled
            val extra = if (settled < 1f && out > 0f) (1f - settled).coerceIn(0f, 1f)
                else if (settled > last - 1f && out < 0f) (settled - (last - 1f)).coerceIn(0f, 1f)
                else 0f
            val reach = 1f + extra
            val fade = ((reach + 1f) - abs(out)).coerceIn(0f, 1f)
            val shown = fade * fade * (3f - 2f * fade) // smoothstep: gentle in, gentle out
            if (shown <= 0.001f) continue
            val place = deckPlace(out, peelSide, cardPx)
            val travel = if (peelSide > 0f) 1f else if (peelSide < 0f) -1f else 0f
            val incoming = travel != 0f && (if (out > 0f) 1f else -1f) == travel
            Box(
                Modifier.zIndex(100f - abs(out) + if (incoming) 0.5f else 0f)
                    .graphicsLayer {
                        scaleX = place.scale; scaleY = place.scale
                        rotationZ = place.tilt
                        translationX = place.x
                        translationY = place.y
                        alpha = shown
                    }
                    .size(cardWidth, cardHeight)
                    .clip(RoundedCornerShape(FanCorner))
                    .combinedClickable(onClick = { onOpen(i) }, onLongClick = onLongPress),
            ) { FanPicture(pictures[i].file, i) }
        }
    }
    }
}

/**
 * The album's own deck: the chat's stack, with a larger card. Dragging sideways walks it and
 * tapping any card opens the album's viewer at that picture.
 */
@Composable
internal fun PhotoFanStack(photos: List<MessageImage>, startIndex: Int, onOpen: (Int) -> Unit) {
    if (photos.isEmpty()) return
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val cardWidth = minOf(screenWidth * 0.46f, 220.dp)
    var front by remember(photos) { mutableIntStateOf(startIndex.coerceIn(0, photos.lastIndex)) }
    FoldDeck(
        pictures = photos, front = front, onFront = { front = it },
        cardWidth = cardWidth, cardHeight = cardWidth * DeckShape,
        onOpen = onOpen, onLongPress = {}, fillWidth = true,
    )
}

/** One card's picture, with the themed skeleton that stays visible in either bubble. */
@Composable
private fun FanPicture(file: String, index: Int, whole: Boolean = false) {
    val c = appContainer()
    val palette = LocalGlassPalette.current
    var state by remember(file) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
    var retry by remember(file) { mutableIntStateOf(0) }
    Box(Modifier.fillMaxSize().background(palette.content.copy(alpha = 0.07f))) {
        key(retry) {
            AsyncImage(
                model = c.images.file(file), contentDescription = "第 ${index + 1} 张图片",
                // A made picture fills a box of its own shape, so nothing of it is cropped away.
                contentScale = if (whole) ContentScale.Fit else ContentScale.Crop, onState = { state = it },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (state is AsyncImagePainter.State.Error) {
            Box(Modifier.fillMaxSize().clickable { retry++ }, contentAlignment = Alignment.Center) {
                Text("点此重试", color = palette.contentSecondary, fontSize = 12.sp)
            }
        }
    }
}

/** The longest side of a made picture in the chat: no wider than a bubble, and never most of the screen. */
private val WholeSide = 240.dp

/**
 * Full-screen preview of every picture in the message, in order. Chrome (back, counter) fades
 * away after a moment and comes back on tap, so the photograph stands alone; swiping sideways
 * walks the set, pinching zooms, and pulling down closes it. It lives in its own dialog window,
 * which is what lets it cover the app's tab bar instead of sitting inside the page.
 */
@Composable
internal fun PhotoPreview(pictures: List<MessageImage>, startIndex: Int, onDismiss: () -> Unit) {
    if (pictures.isEmpty()) return
    val c = appContainer()
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, pictures.lastIndex)) { pictures.size }
    var chrome by remember { mutableStateOf(true) }
    var scale by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var pull by remember { mutableFloatStateOf(0f) }
    val closeAt = with(LocalDensity.current) { 110.dp.toPx() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    val backdrop = 1f - (abs(pull) / (closeAt * 3f)).coerceIn(0f, 0.6f)
    LaunchedEffect(pager.currentPage) { scale = 1f; pan = Offset.Zero }
    LaunchedEffect(chrome, pager.currentPage) {
        if (chrome) { delay(1500); chrome = false }
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = backdrop))
                .pointerInput(scale) {
                    if (scale > 1f) return@pointerInput
                    detectVerticalDragGestures(
                        onDragEnd = { if (abs(pull) > closeAt) onDismiss() else pull = 0f },
                        onDragCancel = { pull = 0f },
                    ) { _, delta -> pull += delta }
                },
        ) {
            HorizontalPager(
                state = pager,
                userScrollEnabled = scale <= 1f,
                beyondViewportPageCount = 1,
                modifier = Modifier.fillMaxSize().graphicsLayer { translationY = pull },
            ) { page ->
                val picture = pictures[page]
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AsyncImage(
                        model = c.images.file(picture.file), contentDescription = "第 ${page + 1} 张图片",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                            .pointerInput(picture.file) {
                                // A lone finger on a picture that is not zoomed is left alone, so
                                // the pager takes it and walks the set. Two fingers zoom, and
                                // once zoomed a finger pans.
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    do {
                                        val event = awaitPointerEvent()
                                        val factor = event.calculateZoom()
                                        val moved = event.calculatePan()
                                        val fingers = event.changes.count { it.pressed }
                                        if ((fingers > 1 || scale > 1f) && (factor != 1f || moved != Offset.Zero)) {
                                            scale = (scale * factor).coerceIn(1f, 4f)
                                            pan = if (scale <= 1f) Offset.Zero else pan + moved
                                            event.changes.forEach { if (it.positionChangedIgnoreConsumed()) it.consume() }
                                        }
                                    } while (event.changes.any { it.pressed })
                                }
                            }
                            .pointerInput(picture.file) {
                                detectTapGestures(
                                    onTap = { chrome = !chrome },
                                    onDoubleTap = {
                                        if (scale > 1f) { scale = 1f; pan = Offset.Zero } else scale = 2.5f
                                    },
                                )
                            }
                            .graphicsLayer { scaleX = scale; scaleY = scale; translationX = pan.x; translationY = pan.y },
                    )
                }
            }
            AnimatedVisibility(
                visible = chrome,
                enter = fadeIn(), exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Row(
                    Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)
                        .padding(start = 12.dp, end = 12.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val p = LocalGlassPalette.current
                    val wallpaper = LocalWallpaperBackdrop.current
                    GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onDismiss, wallpaper, style = p.chrome, tint = p.content, size = 38.dp)
                    Spacer(Modifier.weight(1f))
                    Text("${pager.currentPage + 1}/${pictures.size}", color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp)
                    Spacer(Modifier.width(10.dp))
                    val current = pictures[pager.currentPage.coerceIn(0, pictures.lastIndex)]
                    GlassIconButton(
                        icon = if (saving) Icons.Rounded.HourglassEmpty else Icons.Rounded.Download,
                        contentDescription = if (saving) "正在保存" else "保存图片",
                        onClick = {
                            if (!saving) {
                                saving = true
                                scope.launch {
                                    val ok = GallerySaver.save(context, c.images.file(current.file))
                                    saving = false
                                    android.widget.Toast.makeText(context, if (ok) "已保存到相册" else "保存失败", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        backdrop = wallpaper,
                        style = p.chrome,
                        tint = p.content,
                        size = 38.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    GlassIconButton(Icons.Rounded.Close, "关闭", onDismiss, wallpaper, style = p.chrome, tint = p.content, size = 38.dp)
                }
            }
        }
    }
}

