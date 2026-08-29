package com.example.zvideopro.gif

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import java.io.Closeable

/**
 * Owns one MediaMetadataRetriever for the whole export. Opening one per frame is
 * catastrophic, and the retriever holds a native decoder that must be released.
 */
class FrameExtractor(
    context: Context,
    source: GifSource,
    private val meta: VideoMetadata
) : Closeable {

    private val retriever = MediaMetadataRetriever()
    private var released = false

    /**
     * Whether getFrameAtTime already returns a rotation-corrected bitmap. This is device and
     * version dependent, so it is detected empirically from the first decoded frame rather
     * than assumed. Null until the first frame has been seen.
     */
    private var rotationAlreadyApplied: Boolean? = null

    init {
        retriever.bind(context, source)
    }

    /**
     * Decodes the frame nearest [timeUs].
     *
     * OPTION_CLOSEST, never OPTION_CLOSEST_SYNC: sync-only snaps to keyframes, and with a
     * multi-second GOP every frame in the range collapses to the same image, turning the GIF
     * into a slideshow.
     *
     * getScaledFrameAtTime is deliberately NOT used. It looks like a free win — decode
     * straight to a smaller bitmap — but measured on a Vivo V2503 (Android 16) a 3s/42-frame
     * export took 13.9s scaled versus 12.3s unscaled: the cost is dominated by walking the
     * GOP, not by pixel count, so scaling only adds work. It also varies by vendor, and its
     * failure mode (silently returning sync frames) is invisible until you inspect the
     * output. Both produced 42/42 distinct frames here, so this is a cost call, not a
     * correctness one.
     *
     * The trade-off is one full-resolution bitmap in flight, which the caller recycles
     * immediately after drawing.
     */
    fun frameAt(timeUs: Long): Bitmap? {
        val bmp = try {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
        } catch (e: Exception) {
            null
        } ?: return null

        if (rotationAlreadyApplied == null) {
            rotationAlreadyApplied = detectRotationApplied(bmp)
        }
        return bmp
    }

    /**
     * METADATA_KEY_VIDEO_WIDTH/HEIGHT are coded (pre-rotation) dimensions. If the decoder
     * handed back a bitmap whose aspect is already swapped, it applied the rotation for us.
     *
     * 180 degrees is undetectable this way; we assume it is already applied, which matches
     * every modern device. That is a known limitation.
     */
    private fun detectRotationApplied(bmp: Bitmap): Boolean {
        // 0 and 180 need no swap, so there is nothing to detect.
        if (!meta.isRotated) return true
        if (meta.codedWidth == meta.codedHeight) return true
        if (bmp.width <= 0 || bmp.height <= 0) return true

        // The frame may have been decoded at a reduced size, so compare aspect ratios
        // rather than absolute dimensions.
        val bmpAspect = bmp.width.toFloat() / bmp.height.toFloat()
        val codedAspect = meta.codedWidth.toFloat() / meta.codedHeight.toFloat()
        val rotatedAspect = meta.codedHeight.toFloat() / meta.codedWidth.toFloat()

        return kotlin.math.abs(bmpAspect - rotatedAspect) <
                kotlin.math.abs(bmpAspect - codedAspect)
    }

    /** Degrees the renderer still needs to apply itself. */
    fun pendingRotationDeg(): Int =
        if (rotationAlreadyApplied != false) 0 else meta.rotationDeg

    override fun close() {
        if (released) return
        released = true
        runCatching { retriever.release() }
    }
}
