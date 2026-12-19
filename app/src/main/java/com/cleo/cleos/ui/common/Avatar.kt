package com.cleo.cleos.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.AvatarFrameFit
import com.cleo.cleos.glass.LocalGlassPalette

/**
 * A round picture, or before one is chosen, [letter] on the accent (see [avatarLetter]).
 * On dark glass a thin light ring keeps a dark photo from dissolving into the glass. Light glass
 * gets none: there a white ring only looked like a frame around pictures with a light background.
 *
 * [shape] is the circle everywhere except where a screen passes its own (the chat's rounded square).
 * [frame] is a picture drawn over and around the avatar, the way QQ's 头像挂件 sits on one: it is
 * larger than the avatar and reaches past its edges, so it is drawn outside the clipped picture.
 * A frame's size and offset come from its saved calibration ([AvatarFrameFit]); frames never
 * calibrated use the default (1.4x, centered), so old installs look exactly as before.
 */
@Composable
fun Avatar(file: String?, letter: String, size: Dp, modifier: Modifier = Modifier, shape: Shape = CircleShape, frame: String? = null) {
    val palette = LocalGlassPalette.current
    val c = appContainer()
    // Only frames need a fit lookup; watch the settings flow so a recalibration redraws at once.
    val settings by c.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val fit: AvatarFrameFit = if (frame != null) settings.avatarFrameFits[frame] ?: AvatarFrameFit.Default else AvatarFrameFit.Default
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(size)
                .clip(shape)
                .background(palette.accent)
                .then(if (palette.dark) Modifier.border(size * 0.04f, Color.White.copy(alpha = 0.3f), shape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (file != null) {
                AsyncImage(
                    model = c.images.file(file),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // Two letters ("TA") need a smaller size to stay inside the circle.
                val scale = if (letter.codePointCount(0, letter.length) > 1) 0.3f else 0.4f
                Text(letter, color = Color.White, fontSize = (size.value * scale).sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (frame != null) {
            // requiredSize: the frame is meant to stick out, so the avatar's own size must not hold it back.
            // Scale and offset come from the saved calibration; offset is a fraction of the avatar size.
            AsyncImage(
                model = c.images.file(frame),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .requiredSize(size * fit.scale)
                    .offset(x = size * fit.offsetX, y = size * fit.offsetY),
            )
        }
    }
}

/** The name's first character, or [fallback] ("我", "TA") while there is no name. */
fun avatarLetter(name: String, fallback: String): String = initial(name).ifEmpty { fallback }

/** The first character as a person reads it: a whole code point, so an emoji isn't cut in half. */
internal fun initial(name: String): String {
    val t = name.trim()
    return if (t.isEmpty()) "" else String(Character.toChars(t.codePointAt(0)))
}
