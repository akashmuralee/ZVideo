package com.example.zvideopro.gif

import android.net.Uri
import java.io.File

/**
 * Top-level screen state. Deliberately a plain sealed hierarchy rather than
 * navigation-compose: every composable in MainActivity is nested inside the Activity and
 * captures `this`, so a NavHost would force un-nesting the whole working download flow.
 */
sealed interface AppScreen {
    data object Downloader : AppScreen
    data class GifEditor(val source: GifSource) : AppScreen
    data object GifResult : AppScreen
}

sealed interface GifSource {
    /** The cache copy of a just-downloaded video — app-private, permissionless on every API. */
    data class LocalFile(val file: File) : GifSource

    /**
     * A Photo Picker result. The read grant is transient and NOT persistable
     * (takePersistableUriPermission throws on picker URIs), so this does not survive
     * process death — only configuration change, which the ViewModel handles.
     */
    data class Picked(val uri: Uri) : GifSource
}

sealed interface ExportState {
    data object Idle : ExportState
    data class Running(val progress: Float, val stage: String) : ExportState
    data class Done(val file: File, val sizeBytes: Long) : ExportState
    data class Failed(val message: String) : ExportState
    data object Cancelled : ExportState
}

object GifSpec {
    const val SIZE = 512
    const val CORNER_PX = 35f

    const val MIN_MS = 1_000L
    const val MAX_MS = 5_000L

    /**
     * GIF stores frame delay in centiseconds, so 15fps is not representable. 70ms is the
     * closest practical value (14.29fps, 72 frames for a 5s clip). Never go below 20ms —
     * most renderers clamp delays under 2cs to 10cs.
     */
    const val DELAY_MS = 70

    /**
     * Near-magenta. Deliberately NOT exactly 0xFF00FF (which real footage and screenshots
     * do contain) and not black/white (which always land on a palette entry).
     */
    const val KEY_COLOR = 0xFFFE00FE.toInt()
}
