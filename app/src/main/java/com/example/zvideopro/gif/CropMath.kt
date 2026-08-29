package com.example.zvideopro.gif

import kotlin.math.max
import kotlin.math.min

/**
 * Pure crop math — no Android imports, so it is unit-testable on the JVM. This is where
 * silent off-by-one bugs live, so it is deliberately isolated and tested.
 *
 * Coordinate model: a square preview viewport of side [previewSide] px. The video is laid
 * out "cover" (fills the square, overflow clipped) at user scale 1, centred, and then
 * transformed by a graphicsLayer with `scale` about the centre and a translation `offset`.
 *
 * Forward map, source display-space point p -> preview point q, with c = (dW/2, dH/2):
 *     q = (p - c) * e + previewSide/2 + offset,   where e = baseScale * scale
 */
object CropMath {

    const val MIN_SCALE = 1f
    const val MAX_SCALE = 6f

    /** Cover fit: at scale 1 the video exactly covers the square with no slack. */
    fun computeBaseScale(previewSide: Float, displayW: Float, displayH: Float): Float =
        if (displayW <= 0f || displayH <= 0f) 1f
        else max(previewSide / displayW, previewSide / displayH)

    /**
     * The cover constraint: the scaled video must always fully cover the square window, so
     * the offset is bounded by half the overhang on each axis.
     *
     * Must be applied on every gesture emission AND whenever scale decreases — otherwise
     * pinching out leaves the video off-window.
     */
    fun clampOffset(
        offsetX: Float,
        offsetY: Float,
        scale: Float,
        baseW: Float,
        baseH: Float,
        previewSide: Float
    ): Pair<Float, Float> {
        val maxX = max(0f, (baseW * scale - previewSide) / 2f)
        val maxY = max(0f, (baseH * scale - previewSide) / 2f)
        return offsetX.coerceIn(-maxX, maxX) to offsetY.coerceIn(-maxY, maxY)
    }

    /**
     * Invert the forward map at the viewport's own corners to recover the crop square in
     * source display-space pixels, then normalize.
     */
    fun fromGesture(
        previewSide: Float,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        displayW: Float,
        displayH: Float
    ): CropSpec {
        if (previewSide <= 0f || displayW <= 0f || displayH <= 0f) return CropSpec.FULL_CENTER

        val e = computeBaseScale(previewSide, displayW, displayH) * scale
        if (e <= 0f) return CropSpec.FULL_CENTER

        val shortSide = min(displayW, displayH)

        // Size first — clamping left/top depends on it.
        val size = (previewSide / e).coerceIn(1f, shortSide)
        val left = ((-previewSide / 2f - offsetX) / e + displayW / 2f)
            .coerceIn(0f, max(0f, displayW - size))
        val top = ((-previewSide / 2f - offsetY) / e + displayH / 2f)
            .coerceIn(0f, max(0f, displayH - size))

        return CropSpec(
            cxNorm = (left + size / 2f) / displayW,
            cyNorm = (top + size / 2f) / displayH,
            sizeNorm = size / shortSide
        )
    }

    /** Reverse of [fromGesture], with the identical clamps so preview and export agree. */
    fun toSourceRect(spec: CropSpec, displayW: Float, displayH: Float): SourceRect {
        val shortSide = min(displayW, displayH)
        val size = (spec.sizeNorm * shortSide).coerceIn(1f, shortSide)
        val left = (spec.cxNorm * displayW - size / 2f).coerceIn(0f, max(0f, displayW - size))
        val top = (spec.cyNorm * displayH - size / 2f).coerceIn(0f, max(0f, displayH - size))
        return SourceRect(left, top, size)
    }

    /**
     * Corner radius for a preview of side [previewSide], mirroring the 35px-of-512 ratio the
     * exporter uses. Hardcoding 35.dp here would make the preview corners far rounder than
     * the output on a high-density screen.
     */
    fun previewCornerPx(previewSide: Float): Float =
        previewSide * (GifSpec.CORNER_PX / GifSpec.SIZE)
}
