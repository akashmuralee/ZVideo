package com.example.zvideopro.gif

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CropMathTest {

    private val eps = 0.01f

    @Test
    fun `at scale 1 a landscape video crops the full centred square`() {
        val spec = CropMath.fromGesture(
            previewSide = 1000f, scale = 1f, offsetX = 0f, offsetY = 0f,
            displayW = 1920f, displayH = 1080f
        )
        assertEquals(0.5f, spec.cxNorm, eps)
        assertEquals(0.5f, spec.cyNorm, eps)
        assertEquals(1f, spec.sizeNorm, eps)

        val rect = CropMath.toSourceRect(spec, 1920f, 1080f)
        assertEquals(1080f, rect.size, eps)
        assertEquals(420f, rect.left, eps)   // (1920 - 1080) / 2
        assertEquals(0f, rect.top, eps)
    }

    @Test
    fun `at scale 1 a portrait video crops the full centred square`() {
        val spec = CropMath.fromGesture(1000f, 1f, 0f, 0f, 1080f, 1920f)
        val rect = CropMath.toSourceRect(spec, 1080f, 1920f)
        assertEquals(1080f, rect.size, eps)
        assertEquals(0f, rect.left, eps)
        assertEquals(420f, rect.top, eps)
    }

    @Test
    fun `zooming in halves the crop side at scale 2`() {
        val spec = CropMath.fromGesture(1000f, 2f, 0f, 0f, 1920f, 1080f)
        val rect = CropMath.toSourceRect(spec, 1920f, 1080f)
        assertEquals(540f, rect.size, eps)
        assertEquals(690f, rect.left, eps)   // centred: (1920 - 540) / 2
        assertEquals(270f, rect.top, eps)
    }

    @Test
    fun `preview to spec to source rect round trips`() {
        val s = 1000f
        val dW = 1280f
        val dH = 720f
        val scale = 2.5f
        val (ox, oy) = CropMath.clampOffset(
            offsetX = 200f, offsetY = -60f, scale = scale,
            baseW = dW * CropMath.computeBaseScale(s, dW, dH),
            baseH = dH * CropMath.computeBaseScale(s, dW, dH),
            previewSide = s
        )

        val spec = CropMath.fromGesture(s, scale, ox, oy, dW, dH)
        val direct = CropMath.toSourceRect(spec, dW, dH)

        val e = CropMath.computeBaseScale(s, dW, dH) * scale
        assertEquals(s / e, direct.size, eps)
        assertEquals((-s / 2f - ox) / e + dW / 2f, direct.left, eps)
        assertEquals((-s / 2f - oy) / e + dH / 2f, direct.top, eps)
    }

    @Test
    fun `crop never leaves the video bounds however far the user pans`() {
        for (scale in listOf(1f, 1.7f, 3f, 6f)) {
            for (off in listOf(-99999f, -500f, 0f, 500f, 99999f)) {
                val spec = CropMath.fromGesture(1000f, scale, off, off, 1920f, 1080f)
                val r = CropMath.toSourceRect(spec, 1920f, 1080f)
                assertTrue("left $r", r.left >= -eps)
                assertTrue("top $r", r.top >= -eps)
                assertTrue("right $r", r.left + r.size <= 1920f + eps)
                assertTrue("bottom $r", r.top + r.size <= 1080f + eps)
                assertTrue("square $r", r.size > 0f)
            }
        }
    }

    @Test
    fun `clampOffset pins to the overhang and is symmetric`() {
        val (x, y) = CropMath.clampOffset(9999f, -9999f, 2f, 2000f, 1200f, 1000f)
        assertEquals((2000f * 2f - 1000f) / 2f, x, eps)
        assertEquals(-(1200f * 2f - 1000f) / 2f, y, eps)
    }

    @Test
    fun `clampOffset yields zero when there is no overhang`() {
        val (x, y) = CropMath.clampOffset(300f, 300f, 1f, 1000f, 1000f, 1000f)
        assertEquals(0f, x, eps)
        assertEquals(0f, y, eps)
    }

    @Test
    fun `degenerate dimensions fall back to a full centred crop`() {
        assertEquals(CropSpec.FULL_CENTER, CropMath.fromGesture(0f, 1f, 0f, 0f, 1920f, 1080f))
        assertEquals(CropSpec.FULL_CENTER, CropMath.fromGesture(1000f, 1f, 0f, 0f, 0f, 1080f))
    }

    @Test
    fun `preview corner radius mirrors the 35 of 512 output ratio`() {
        assertEquals(35f, CropMath.previewCornerPx(512f), eps)
        assertEquals(70f, CropMath.previewCornerPx(1024f), eps)
    }
}
