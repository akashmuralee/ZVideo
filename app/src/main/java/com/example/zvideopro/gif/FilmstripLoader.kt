package com.example.zvideopro.gif

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Generates the trim filmstrip thumbnails.
 *
 * Uses OPTION_CLOSEST_SYNC — keyframe-only decoding is 10-100x faster and thumbnail accuracy
 * is irrelevant here. Note this is the OPPOSITE of the export path, which must use
 * OPTION_CLOSEST or every frame collapses to the same keyframe.
 */
object FilmstripLoader {

    const val THUMB_COUNT = 10
    private const val THUMB_PX = 96

    /**
     * Emits thumbnails one at a time via [onThumb] so the strip fills in left-to-right
     * rather than appearing all at once.
     */
    suspend fun load(
        context: Context,
        source: GifSource,
        meta: VideoMetadata,
        count: Int = THUMB_COUNT,
        onThumb: suspend (index: Int, bitmap: ImageBitmap) -> Unit
    ) = withContext(Dispatchers.IO) {
        if (!meta.hasDuration) return@withContext

        val r = MediaMetadataRetriever()
        try {
            r.bind(context, source)
            for (i in 0 until count) {
                coroutineContext.ensureActive()
                // Sample at slice centres so the first thumb isn't a black leader frame.
                val timeUs = (meta.durationMs * 1000L * (2 * i + 1)) / (2L * count)
                val bmp = grabThumb(r, timeUs)
                if (bmp != null) onThumb(i, bmp.asImageBitmap())
            }
        } catch (e: Exception) {
            // Corrupt or unsupported input: the caller degrades to a plain strip rather
            // than crashing the editor.
        } finally {
            runCatching { r.release() }
        }
    }

    private fun grabThumb(r: MediaMetadataRetriever, timeUs: Long): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            r.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                THUMB_PX,
                THUMB_PX
            )
        } else {
            val full = r.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            full?.let {
                val scaled = Bitmap.createScaledBitmap(it, THUMB_PX, THUMB_PX, true)
                if (scaled !== it) it.recycle()
                scaled
            }
        }
    } catch (e: Exception) {
        null
    }
}
