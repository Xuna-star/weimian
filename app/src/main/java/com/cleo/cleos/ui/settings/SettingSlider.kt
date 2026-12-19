package com.cleo.cleos.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.glass.LocalGlassPalette
import kotlin.math.roundToInt

/** The whole touch strip; the track is a thick bar inside it, the handle a thin white bar on it. */
private val SliderHeight = 40.dp
private val TrackHeight = 10.dp
private val HandleWidth = 4.dp
private val HandleHeight = 20.dp

/**
 * The settings' slider, drawn the way the newer Material ones are: a thick rounded track filled
 * in the accent colour, with a slim white handle standing in it rather than a knob sitting on
 * it. No ticks, no halo, no gradient — three shapes, and the value beside the label, moving with
 * the finger.
 *
 * The drag is handled here and not through the caller's state: while a finger is down only this
 * composable redraws, and the value is handed over once, on release. A page of fields would
 * otherwise recompose on every pixel of the drag and the handle would lag behind the finger.
 * For the same reason the strip takes the gesture the moment it is touched: a scroll container
 * above would otherwise claim a slightly diagonal drag, and the slider would feel stuck.
 *
 * [valueText] takes the value so the number moves with the handle rather than with the saved
 * setting. [onLiveChange] is for pages that preview while dragging; the value belongs in
 * [onValueChange], which is called once.
 */
@Composable
internal fun SettingSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    valueText: ((Float) -> String)? = null,
    step: Float = 0f,
    onValueChangeFinished: (() -> Unit)? = null,
    onLiveChange: ((Float) -> Unit)? = null,
) {
    val palette = LocalGlassPalette.current
    val handle = with(LocalDensity.current) { HandleWidth.toPx() }
    val start = valueRange.start
    val span = (valueRange.endInclusive - start).takeIf { it > 0f } ?: 1f

    var width by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    // What the finger is on right now: kept here so a drag redraws this row and nothing else.
    var shown by remember { mutableFloatStateOf(value) }
    LaunchedEffect(value) { if (!dragging) shown = value }

    fun snapTo(raw: Float): Float {
        val stepped = if (step > 0f) start + ((raw - start) / step).roundToInt() * step else raw
        return stepped.coerceIn(valueRange.start, valueRange.endInclusive)
    }

    fun at(x: Float): Float {
        val usable = (width - handle).coerceAtLeast(1f)
        return snapTo(start + ((x - handle / 2f) / usable).coerceIn(0f, 1f) * span)
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (label != null || valueText != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (label != null) {
                    Text(label, color = palette.content, fontSize = 14.sp, modifier = Modifier.weight(1f))
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (valueText != null) {
                    Text(
                        valueText(shown),
                        color = palette.content,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(SliderHeight)
                .onSizeChanged { width = it.width.toFloat() }
                .semantics {
                    if (label != null) contentDescription = label
                    if (valueText != null) stateDescription = valueText(shown)
                    progressBarRangeInfo = ProgressBarRangeInfo(shown, valueRange)
                    setProgress { target ->
                        val next = snapTo(target)
                        shown = next
                        onValueChange(next)
                        onValueChangeFinished?.invoke()
                        true
                    }
                }
                .pointerInput(valueRange, step) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // Claimed at once: a scroll container above would else steal a drag
                        // that starts a little sideways, and the handle would stop dead.
                        down.consume()
                        dragging = true
                        shown = at(down.position.x)
                        onLiveChange?.invoke(shown)
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            val next = at(change.position.x)
                            if (next != shown) {
                                shown = next
                                onLiveChange?.invoke(next)
                            }
                        }
                        dragging = false
                        onValueChange(shown)
                        onValueChangeFinished?.invoke()
                    }
                },
        ) {
            drawSlider(
                fraction = ((shown - start) / span).coerceIn(0f, 1f),
                handle = handle,
                accent = palette.accent,
                ink = palette.content,
            )
        }
    }
}

/** The track and the handle share one measure across, so they cannot drift apart. */
private fun DrawScope.drawSlider(fraction: Float, handle: Float, accent: Color, ink: Color) {
    val cy = size.height / 2f
    val h = TrackHeight.toPx()
    val r = h / 2f
    val hh = HandleHeight.toPx()
    val usable = (size.width - handle).coerceAtLeast(1f)
    val cx = handle / 2f + usable * fraction

    // The groove, then what is behind the handle filled with the accent.
    drawRoundRect(
        color = ink.copy(alpha = 0.10f),
        topLeft = Offset(0f, cy - r),
        size = Size(size.width, h),
        cornerRadius = CornerRadius(r),
    )
    if (cx > 0f) {
        drawRoundRect(
            color = accent,
            topLeft = Offset(0f, cy - r),
            size = Size(cx, h),
            cornerRadius = CornerRadius(minOf(r, cx / 2f)),
        )
    }

    // The handle: a thin white bar, outlined so it keeps its edge on a light wallpaper.
    val top = cy - hh / 2f
    drawRoundRect(
        color = Color.White,
        topLeft = Offset(cx - handle / 2f, top),
        size = Size(handle, hh),
        cornerRadius = CornerRadius(handle / 2f),
    )
    drawRoundRect(
        color = ink.copy(alpha = 0.14f),
        topLeft = Offset(cx - handle / 2f, top),
        size = Size(handle, hh),
        cornerRadius = CornerRadius(handle / 2f),
        style = Stroke(0.5.dp.toPx()),
    )
}
