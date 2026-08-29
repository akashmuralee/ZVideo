package com.example.zvideopro.gif

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff

/**
 * Crops, rotates, scales and rounds one frame into a reusable output buffer.
 *
 * Everything is done with a single Matrix and a single drawBitmap. Doing
 * rotate-bitmap then crop-bitmap then scale-bitmap would allocate three full-resolution
 * bitmaps per frame.
 */
class FrameRenderer(
    private val outSize: Int,
    radiusPx: Float,
    private val keyColor: Int
) {
    private val output: Bitmap =
        Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(output)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val mask = RoundedCornerMask(outSize, radiusPx)
    private val matrix = Matrix()

    /** Reused for every frame; the encoder copies it synchronously. */
    val pixels = IntArray(outSize * outSize)

    /**
     * @param src the decoded frame, in coded orientation if [pendingRotationDeg] is non-zero
     * @param pendingRotationDeg rotation the decoder did NOT apply for us
     * @return [pixels], filled with an opaque frame whose corner pixels are [keyColor]
     */
    fun render(src: Bitmap, spec: CropSpec, pendingRotationDeg: Int): IntArray {
        // The source bitmap's dimensions expressed in display (post-rotation) space.
        val swapped = pendingRotationDeg == 90 || pendingRotationDeg == 270
        val displayW = (if (swapped) src.height else src.width).toFloat()
        val displayH = (if (swapped) src.width else src.height).toFloat()

        val rect = CropMath.toSourceRect(spec, displayW, displayH)

        matrix.reset()
        when (pendingRotationDeg) {
            90 -> {
                matrix.postRotate(90f)
                matrix.postTranslate(src.height.toFloat(), 0f)
            }
            180 -> {
                matrix.postRotate(180f)
                matrix.postTranslate(src.width.toFloat(), src.height.toFloat())
            }
            270 -> {
                matrix.postRotate(270f)
                matrix.postTranslate(0f, src.width.toFloat())
            }
        }
        matrix.postTranslate(-rect.left, -rect.top)
        val scale = outSize / rect.size
        matrix.postScale(scale, scale)

        // Opaque black underneath, so any sub-pixel gap at the crop edge is a black hairline
        // rather than an accidental transparent hole.
        canvas.drawColor(Color.BLACK, PorterDuff.Mode.SRC)
        canvas.drawBitmap(src, matrix, paint)

        output.getPixels(pixels, 0, outSize, 0, 0, outSize, outSize)

        // Force opacity, and nudge any real pixel that happens to equal the key colour so it
        // cannot be mistaken for a corner. (The encoder also force-remaps collisions, but
        // keeping the key colour unique in the source is cheaper and strictly safer.)
        val key = keyColor or 0xFF000000.toInt()
        for (i in pixels.indices) {
            val p = pixels[i] or 0xFF000000.toInt()
            pixels[i] = if (p == key) p - 1 else p
        }

        mask.apply(pixels, keyColor)
        return pixels
    }

    fun recycle() {
        if (!output.isRecycled) output.recycle()
    }
}
