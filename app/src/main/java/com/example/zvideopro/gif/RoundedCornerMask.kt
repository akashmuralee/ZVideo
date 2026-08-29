package com.example.zvideopro.gif

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import kotlin.math.ceil

/**
 * Precomputed binary corner mask.
 *
 * GIF has a single fully-transparent palette index and no partial alpha, so the antialiased
 * arc has to collapse to 1 bit. Rather than drawing a rounded rect with PorterDuff.CLEAR —
 * which produces a dark fringe, because the AA pixels blend video colour toward the cleared
 * colour and the encoder ignores the alpha byte anyway — we draw the frame fully opaque and
 * then *overwrite* the corner pixels with the key colour. No blending, no fringe.
 *
 * Only the four corner boxes can contain masked pixels, so the scan is tiny and the result
 * is reused for every frame.
 */
class RoundedCornerMask(private val size: Int, radiusPx: Float) {

    /** Linear indices into a size*size ARGB array that must be made transparent. */
    val transparentIndices: IntArray

    init {
        val mask = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(mask)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        canvas.drawRoundRect(
            RectF(0f, 0f, size.toFloat(), size.toFloat()),
            radiusPx,
            radiusPx,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        )

        val box = ceil(radiusPx).toInt().coerceIn(1, size / 2)
        val row = IntArray(size)
        val found = ArrayList<Int>(box * box * 4)

        // Only the top `box` and bottom `box` rows can contain masked pixels, and within
        // those only the leading and trailing `box` columns.
        for (y in 0 until size) {
            if (y >= box && y < size - box) continue
            mask.getPixels(row, 0, size, 0, y, size, 1)
            for (x in 0 until size) {
                if (x >= box && x < size - box) continue
                // Threshold at 50% coverage so the hard edge lands where the antialiased
                // arc's visual centre was.
                if ((row[x] ushr 24) < 128) found.add(y * size + x)
            }
        }

        mask.recycle()
        transparentIndices = found.toIntArray()
    }

    /** Overwrites the masked corner pixels of an already-opaque frame with [keyColor]. */
    fun apply(pixels: IntArray, keyColor: Int) {
        for (idx in transparentIndices) pixels[idx] = keyColor
    }
}
