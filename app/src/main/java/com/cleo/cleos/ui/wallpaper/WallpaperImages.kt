package com.cleo.cleos.ui.wallpaper

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import kotlin.math.max

/**
 * The photo behind everything, decoded and kept.
 *
 * Two jobs. [cached] spares a screen that comes back — a rotation, a second visit — from
 * reading the file all over again. [coarse] is a small copy read on the spot, while
 * composing, because the full decode takes tens of milliseconds: long enough for the frame
 * before it, drawn with no photo yet, to show the built-in wallpaper. That flash is what a
 * wallpaper picked a moment earlier leaves behind on every entry.
 */
object WallpaperImages {

    /** The small copy is about a sixth of the screen: soft under glass, but cheap. */
    private const val COARSE_DIVISOR = 6

    private var key: String? = null
    private var kept: ImageBitmap? = null

    @Synchronized
    fun cached(file: String, longEdge: Int): ImageBitmap? =
        kept?.takeIf { key == "${file}@$longEdge" }

    @Synchronized
    fun keep(file: String, longEdge: Int, image: ImageBitmap) {
        key = "${file}@$longEdge"
        kept = image
    }

    /** Back to the built-in wallpaper: the photo is not worth holding on to. */
    @Synchronized
    fun release() {
        key = null
        kept = null
    }

    /** As large as the screen on its long side, never quite twice that. */
    fun decode(file: File, longEdge: Int): ImageBitmap? = sampled(file, longEdge)

    /** Small enough to read while composing: what the first frame shows. */
    fun coarse(file: File, longEdge: Int): ImageBitmap? =
        sampled(file, max(1, longEdge / COARSE_DIVISOR))

    private fun sampled(file: File, wanted: Int): ImageBitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= wanted) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?.asImageBitmap()
    }.getOrNull()
}
