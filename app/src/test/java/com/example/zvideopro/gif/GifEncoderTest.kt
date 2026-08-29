package com.example.zvideopro.gif

import com.example.zvideopro.gif.encoder.AnimatedGifEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Decodes the encoder's own output to verify the transparency work, which is the part of the
 * pipeline with the least forgiving failure modes:
 *
 *  - transparent corners must actually be transparent, and exactly the masked ones,
 *  - real video colour must never quantize onto the reserved transparent index,
 *  - disposal must be restore-to-background or transparent corners ghost the previous frame.
 */
class GifEncoderTest {

    private val size = 64
    private val radius = 12
    private val key = GifSpec.KEY_COLOR

    /** The corner pixels a RoundedCornerMask would produce, computed without Android. */
    private fun cornerIndices(): Set<Int> {
        val out = HashSet<Int>()
        for (y in 0 until size) for (x in 0 until size) {
            val cx = when {
                x < radius -> radius
                x >= size - radius -> size - radius - 1
                else -> continue
            }
            val cy = when {
                y < radius -> radius
                y >= size - radius -> size - radius - 1
                else -> continue
            }
            val dx = (x - cx).toDouble()
            val dy = (y - cy).toDouble()
            if (dx * dx + dy * dy > radius.toDouble() * radius) out.add(y * size + x)
        }
        return out
    }

    private fun frame(fill: Int, corners: Set<Int>): IntArray {
        val px = IntArray(size * size) { fill or 0xFF000000.toInt() }
        // A patch of colour deliberately adjacent to the key colour, to exercise the
        // collision remap: it must survive as opaque, not punch a hole in the video.
        for (y in 20 until 44) for (x in 20 until 44) px[y * size + x] = 0xFFFD01FD.toInt()
        for (i in corners) px[i] = key
        return px
    }

    private val fills = listOf(0xFF3B5EE8.toInt(), 0xFF10B981.toInt(), 0xFF0A0D14.toInt())

    private fun encode(): ByteArray {
        val corners = cornerIndices()
        val out = ByteArrayOutputStream()
        val enc = AnimatedGifEncoder().apply {
            setSize(size, size)
            setRepeat(0)
            setQuality(10)
            setDelay(GifSpec.DELAY_MS)
            setTransparent(key, true)
            setDispose(2)
        }
        assertTrue(enc.start(out))
        fills.forEach { assertTrue(enc.addFrame(frame(it, corners), size, size)) }
        assertTrue(enc.finish())
        return out.toByteArray()
    }

    @Test
    fun `writes a valid looping GIF89a with one frame per addFrame`() {
        val bytes = encode()
        assertEquals(0x3b.toByte(), bytes.last()) // trailer

        val gif = GifBytes.parse(bytes)
        assertEquals(size, gif.width)
        assertEquals(size, gif.height)
        assertEquals(fills.size, gif.frames.size)
        assertEquals("should loop forever", 0, gif.loopCount)
    }

    @Test
    fun `every frame declares transparency and restore-to-background disposal`() {
        val gif = GifBytes.parse(encode())
        gif.frames.forEachIndexed { i, f ->
            assertTrue("frame $i must declare a transparent colour", f.transparentFlag)
            // Anything else and the transparent corners reveal the previous frame.
            assertEquals("frame $i disposal must be restore-to-background", 2, f.disposal)
            assertEquals("frame $i delay", 7, f.delayCs) // 70ms == 7 centiseconds
        }
    }

    @Test
    fun `the reserved palette entry really holds the key colour`() {
        val gif = GifBytes.parse(encode())
        gif.frames.forEachIndexed { i, f ->
            val ti = f.transparentIndex
            val r = f.palette[ti * 3].toInt() and 0xff
            val g = f.palette[ti * 3 + 1].toInt() and 0xff
            val b = f.palette[ti * 3 + 2].toInt() and 0xff
            assertEquals("frame $i key red", (key shr 16) and 0xff, r)
            assertEquals("frame $i key green", (key shr 8) and 0xff, g)
            assertEquals("frame $i key blue", key and 0xff, b)
        }
        // The logical screen descriptor should name it too.
        assertEquals(gif.frames.first().transparentIndex, gif.backgroundIndex)
    }

    @Test
    fun `exactly the masked corner pixels are transparent and nothing else is`() {
        val corners = cornerIndices()
        val gif = GifBytes.parse(encode())

        gif.frames.forEachIndexed { i, f ->
            var transparentCount = 0
            for (y in 0 until size) for (x in 0 until size) {
                val transparent = f.isTransparent(x, y, size)
                if (transparent) transparentCount++
                assertEquals(
                    "frame $i pixel $x,$y transparency does not match the mask",
                    corners.contains(y * size + x),
                    transparent
                )
            }
            assertEquals("frame $i transparent pixel count", corners.size, transparentCount)
        }
    }

    @Test
    fun `colour adjacent to the key colour survives as opaque magenta`() {
        val gif = GifBytes.parse(encode())
        gif.frames.forEachIndexed { i, f ->
            for (y in 22 until 42 step 4) for (x in 22 until 42 step 4) {
                assertTrue(
                    "frame $i near-key pixel $x,$y punched a hole in the video",
                    !f.isTransparent(x, y, size)
                )
                val rgb = f.rgbAt(x, y, size)
                assertNotEquals("frame $i must not be the key colour", key and 0xFFFFFF, rgb)
                assertTrue(
                    "frame $i near-key pixel $x,$y lost its colour: ${Integer.toHexString(rgb)}",
                    ((rgb shr 16) and 0xff) > 180 && (rgb and 0xff) > 180
                )
            }
        }
    }

    @Test
    fun `the flat video area decodes back to the colour it was given`() {
        val gif = GifBytes.parse(encode())
        gif.frames.forEachIndexed { i, f ->
            val expected = fills[i] and 0xFFFFFF
            // Just inside the top edge, well away from both the arc and the magenta patch.
            val rgb = f.rgbAt(size / 2, 2, size)
            val dr = Math.abs(((rgb shr 16) and 0xff) - ((expected shr 16) and 0xff))
            val dg = Math.abs(((rgb shr 8) and 0xff) - ((expected shr 8) and 0xff))
            val db = Math.abs((rgb and 0xff) - (expected and 0xff))
            assertTrue(
                "frame $i flat area drifted: ${Integer.toHexString(rgb)} vs ${Integer.toHexString(expected)}",
                dr <= 4 && dg <= 4 && db <= 4
            )
        }
    }
}
