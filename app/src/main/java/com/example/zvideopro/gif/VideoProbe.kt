package com.example.zvideopro.gif

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlin.math.min

/**
 * Video metadata in BOTH spaces.
 *
 * [codedWidth]/[codedHeight] are what MediaMetadataRetriever reports, which is *pre-rotation*.
 * All crop math and the preview live in display (post-rotation) space — see [displayWidth].
 */
data class VideoMetadata(
    val durationMs: Long,
    val codedWidth: Int,
    val codedHeight: Int,
    val rotationDeg: Int
) {
    val isRotated: Boolean get() = rotationDeg == 90 || rotationDeg == 270
    val displayWidth: Int get() = if (isRotated) codedHeight else codedWidth
    val displayHeight: Int get() = if (isRotated) codedWidth else codedHeight

    val hasDuration: Boolean get() = durationMs > 0
    val shortSide: Int get() = min(displayWidth, displayHeight)
}

/** Binds a [GifSource] to a retriever. The String overload cannot handle content:// URIs. */
internal fun MediaMetadataRetriever.bind(context: Context, source: GifSource) {
    when (source) {
        is GifSource.LocalFile -> setDataSource(source.file.absolutePath)
        is GifSource.Picked -> setDataSource(context, source.uri)
    }
}

internal fun GifSource.toUri(): Uri = when (this) {
    is GifSource.LocalFile -> Uri.fromFile(file)
    is GifSource.Picked -> uri
}

object VideoProbe {

    /**
     * Reads metadata only — no frames. Returns null if the source cannot be opened.
     *
     * setDataSource throws RuntimeException (not IOException) on corrupt input, and
     * SecurityException on a revoked picker grant, so this catches broadly on purpose.
     */
    fun probe(context: Context, source: GifSource): VideoMetadata? {
        val r = MediaMetadataRetriever()
        return try {
            r.bind(context, source)
            val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            if (w <= 0 || h <= 0) null else VideoMetadata(duration, w, h, rot)
        } catch (e: Exception) {
            null
        } finally {
            // MediaMetadataRetriever is AutoCloseable only from API 29, so `.use {}` is
            // unsafe at minSdk 24. release() has existed since API 10.
            runCatching { r.release() }
        }
    }
}
