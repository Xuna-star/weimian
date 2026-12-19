package com.cleo.cleos.data

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * How a 头像框 (avatar frame) is laid over an avatar: its size and its offset from the
 * avatar's center. Both offsets are fractions of the avatar's own size, so one calibration
 * works at every size the avatar is drawn at (chat bubble, feed header, settings preview).
 *
 * The defaults reproduce the old fixed behaviour exactly: a frame drawn at 1.4x the avatar,
 * centered. Frames that have never been calibrated fall back to this, so existing installs
 * keep looking the same.
 */
@Serializable
data class AvatarFrameFit(
    /** Frame width/height as a multiple of the avatar size. */
    val scale: Float = DEFAULT_SCALE,
    /** Horizontal shift of the frame center, in avatar sizes (positive = right). */
    val offsetX: Float = 0f,
    /** Vertical shift of the frame center, in avatar sizes (positive = down). */
    val offsetY: Float = 0f,
) {
    companion object {
        const val DEFAULT_SCALE = 1.4f
        const val MIN_SCALE = 0.8f
        const val MAX_SCALE = 3f
        val Default = AvatarFrameFit()
    }

    /** Clamp to the ranges the calibration UI allows, so hand-edited storage can't misbehave. */
    fun normalized(): AvatarFrameFit = copy(
        scale = scale.coerceIn(MIN_SCALE, MAX_SCALE),
        offsetX = offsetX.coerceIn(-2f, 2f),
        offsetY = offsetY.coerceIn(-2f, 2f),
    )

    /** Compact text shown under the calibration controls. */
    fun describe(): String =
        "缩放 ${(scale * 100).roundToInt()}%  ·  偏移 (${(offsetX * 100).roundToInt()}, ${(offsetY * 100).roundToInt()})"
}
