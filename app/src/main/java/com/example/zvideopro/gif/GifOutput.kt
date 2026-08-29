package com.example.zvideopro.gif

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import java.io.File

/**
 * Persists and shares the finished GIF.
 *
 * Deliberately does NOT reuse the download path's raw File write into public Downloads:
 * that pattern relies on MediaColumns.DATA, which Android Q+ rejects.
 */
object GifOutput {

    private const val SUBDIR = "Z_Videos"
    private const val MIME = "image/gif"

    /** Best-effort publish into Downloads/Z_Videos. Never throws — the share copy is the
     *  authoritative artefact, so a failed publish must not fail the export. */
    fun publishToDownloads(context: Context, gif: File) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                publishViaMediaStore(context, gif)
            } else {
                publishLegacy(context, gif)
            }
        } catch (e: Exception) {
            Log.w("ZVideoPro", "GIF publish to Downloads failed", e)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun publishViaMediaStore(context: Context, gif: File) {
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, gif.name)
            put(MediaStore.MediaColumns.MIME_TYPE, MIME)
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/" + SUBDIR
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = resolver.insert(collection, values) ?: return
        try {
            resolver.openOutputStream(uri)?.use { out ->
                gif.inputStream().use { it.copyTo(out) }
            } ?: throw IllegalStateException("No output stream for $uri")

            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            // An orphaned pending row is invisible but occupies space until the system
            // reaps it, so clean up rather than leaving it.
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
    }

    private fun publishLegacy(context: Context, gif: File) {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            SUBDIR
        )
        if (!dir.exists()) dir.mkdirs()
        val dest = File(dir, gif.name)
        gif.copyTo(dest, overwrite = true)
        MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf(MIME), null)
    }

    fun shareUri(context: Context, gif: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", gif)

    fun shareIntent(context: Context, gif: File): Intent {
        val uri = shareUri(context, gif)
        return Intent(Intent.ACTION_SEND).apply {
            type = MIME
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // Some OEM share targets read the URI from clipData rather than EXTRA_STREAM.
            clipData = ClipData.newUri(context.contentResolver, "gif", uri)
        }
    }

    fun viewIntent(context: Context, gif: File): Intent {
        val uri = shareUri(context, gif)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
