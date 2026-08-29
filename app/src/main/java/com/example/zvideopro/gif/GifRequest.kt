package com.example.zvideopro.gif

/**
 * A square crop, normalized against the video's *display* (post-rotation) dimensions.
 *
 * Centre plus a single side scalar — NOT a normalized rect. A square in pixels is not a
 * square in normalized space for non-1:1 video, so a normalized rect silently un-squares
 * itself; centre + one scalar cannot.
 *
 * @param cxNorm crop centre X as a fraction of display width, 0..1
 * @param cyNorm crop centre Y as a fraction of display height, 0..1
 * @param sizeNorm crop side divided by min(displayWidth, displayHeight), (0..1]
 */
data class CropSpec(
    val cxNorm: Float,
    val cyNorm: Float,
    val sizeNorm: Float
) {
    companion object {
        val FULL_CENTER = CropSpec(0.5f, 0.5f, 1f)
    }
}

/** A square region in source display-space pixels. */
data class SourceRect(val left: Float, val top: Float, val size: Float)

data class GifRequest(
    val source: GifSource,
    val crop: CropSpec,
    val startMs: Long,
    val durationMs: Long,
    val outSize: Int = GifSpec.SIZE,
    val cornerRadiusPx: Float = GifSpec.CORNER_PX,
    val delayMs: Int = GifSpec.DELAY_MS
) {
    val frameCount: Int get() = (durationMs / delayMs).toInt().coerceAtLeast(1)

    fun timestampUsAt(i: Int): Long = (startMs + i.toLong() * delayMs) * 1_000L
}

interface GifExporter {
    /**
     * Cooperatively cancellable. Callers cancel by cancelling the coroutine; the
     * implementation is responsible for releasing the native decoder and deleting any
     * partially written file.
     *
     * @param onProgress called on a worker thread with (0f..1f, human-readable stage)
     */
    suspend fun export(req: GifRequest, onProgress: (Float, String) -> Unit): java.io.File
}
