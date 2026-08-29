package com.example.zvideopro.gif

import android.content.Context
import com.example.zvideopro.gif.encoder.AnimatedGifEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.coroutines.coroutineContext

/**
 * Runs on Dispatchers.Default: this is CPU-bound native decode plus quantization, not
 * blocking I/O, so the IO dispatcher's large pool buys nothing and its threads would just
 * compete with the decoder.
 */
class GifExporterImpl(private val context: Context) : GifExporter {

    override suspend fun export(
        req: GifRequest,
        onProgress: (Float, String) -> Unit
    ): File = withContext(Dispatchers.Default) {

        onProgress(0.01f, "Reading video…")
        val meta = VideoProbe.probe(context, req.source)
            ?: throw IllegalStateException("Could not read this video")

        val tmpDir = File(context.cacheDir, TMP_DIR).apply { mkdirs() }
        val tmpFile = File(tmpDir, "${UUID.randomUUID()}.gif")

        var extractor: FrameExtractor? = null
        var renderer: FrameRenderer? = null
        var stream: BufferedOutputStream? = null
        var finished = false

        try {
            extractor = FrameExtractor(context, req.source, meta)
            renderer = FrameRenderer(req.outSize, req.cornerRadiusPx, GifSpec.KEY_COLOR)
            stream = BufferedOutputStream(FileOutputStream(tmpFile), 64 * 1024)

            val encoder = AnimatedGifEncoder().apply {
                setSize(req.outSize, req.outSize)
                // Must precede the first addFrame: the NETSCAPE2.0 loop extension is written
                // during it.
                setRepeat(0)
                setQuality(QUALITY)
                setDelay(req.delayMs)
                setTransparent(GifSpec.KEY_COLOR, true)
                // Restore-to-background, so transparent corners never reveal the previous
                // frame.
                setDispose(2)
            }
            if (!encoder.start(stream)) throw IllegalStateException("Could not start encoder")

            val total = frameCountFor(req, meta)
            var written = 0


            for (i in 0 until total) {
                coroutineContext.ensureActive()

                val timeUs = req.timestampUsAt(i).coerceAtMost(
                    if (meta.hasDuration) meta.durationMs * 1_000L - 1L else Long.MAX_VALUE
                )
                val frame = extractor.frameAt(timeUs)
                if (frame != null) {
                    val pixels = renderer.render(frame, req.crop, extractor.pendingRotationDeg())
                    // The decoded frame can be 8MB at 1080p; holding even a few is fatal.
                    frame.recycle()
                    encoder.addFrame(pixels, req.outSize, req.outSize)
                    written++
                }
                onProgress(
                    0.02f + 0.93f * ((i + 1).toFloat() / total),
                    "Rendering frame ${i + 1} of $total"
                )
            }

            if (written == 0) throw IllegalStateException("No frames could be read from this video")

            encoder.finish()
            stream.flush()
            finished = true
        } finally {
            withContext(NonCancellable) {
                runCatching { stream?.close() }
                runCatching { extractor?.close() }
                runCatching { renderer?.recycle() }
                if (!finished) runCatching { tmpFile.delete() }
            }
        }

        coroutineContext.ensureActive()

        onProgress(0.96f, "Saving…")
        // Only now does the file move somewhere the UI can find it — a cancelled or failed
        // export never leaves a half-written GIF behind.
        val outDir = File(context.cacheDir, SHARE_DIR).apply { mkdirs() }
        val outFile = File(outDir, "zvideo_${System.currentTimeMillis()}.gif")
        if (!tmpFile.renameTo(outFile)) {
            tmpFile.copyTo(outFile, overwrite = true)
            tmpFile.delete()
        }

        GifOutput.publishToDownloads(context, outFile)

        onProgress(1f, "Done")
        outFile
    }

    private fun frameCountFor(req: GifRequest, meta: VideoMetadata): Int {
        val available = if (meta.hasDuration) {
            (meta.durationMs - req.startMs).coerceAtLeast(0L)
        } else {
            req.durationMs
        }
        val span = minOf(req.durationMs, available).coerceAtLeast(req.delayMs.toLong())
        return (span / req.delayMs).toInt().coerceIn(1, MAX_FRAMES)
    }

    private companion object {
        const val TMP_DIR = "gif_tmp"
        const val SHARE_DIR = "gifs"
        const val QUALITY = 10
        /** 5s at 70ms is 71 frames; the cap is a backstop against bad duration metadata. */
        const val MAX_FRAMES = 100
    }
}
