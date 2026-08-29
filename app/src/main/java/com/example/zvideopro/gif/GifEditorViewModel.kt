package com.example.zvideopro.gif

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min

/**
 * Owns everything in the GIF flow except the ExoPlayer instance, which lives in the
 * composable (a player held here would outlive its surface and leak a MediaCodec).
 *
 * State lives here rather than in rememberSaveable because the export job must survive
 * rotation — viewModelScope does, a LaunchedEffect does not — and filmstrip bitmaps cannot
 * go in a Bundle.
 */
class GifEditorViewModel(private val app: Application) : AndroidViewModel(app) {

    private val _screen = MutableStateFlow<AppScreen>(AppScreen.Downloader)
    val screen: StateFlow<AppScreen> = _screen.asStateFlow()

    private val _export = MutableStateFlow<ExportState>(ExportState.Idle)
    val exportState: StateFlow<ExportState> = _export.asStateFlow()

    var meta by mutableStateOf<VideoMetadata?>(null)
        private set
    var loadFailed by mutableStateOf(false)
        private set

    // ── Crop gesture state (survives rotation) ──
    var cropScale by mutableStateOf(1f)
        private set
    var cropOffsetX by mutableStateOf(0f)
        private set
    var cropOffsetY by mutableStateOf(0f)
        private set
    private var previewSide = 0f

    // ── Trim state ──
    var startMs by mutableStateOf(0L)
        private set
    var durationMs by mutableStateOf(GifSpec.MAX_MS)
        private set

    val thumbs = mutableStateListOf<ImageBitmap?>()

    private var exportJob: Job? = null
    private var filmstripJob: Job? = null
    private var loadedSource: GifSource? = null

    private val exporter: GifExporter by lazy { GifExporterImpl(app) }

    // ── Navigation ──────────────────────────────────────────────────────────────

    fun start(source: GifSource) {
        if (loadedSource == source && meta != null) {
            _screen.value = AppScreen.GifEditor(source)
            return
        }
        resetEditor()
        loadedSource = source
        _screen.value = AppScreen.GifEditor(source)
        loadSource(source)
    }

    fun onBack() {
        when (_screen.value) {
            is AppScreen.GifResult -> {
                // Back from the result returns home; re-editing means picking again.
                cancelExport()
                _export.value = ExportState.Idle
                goHome()
            }
            is AppScreen.GifEditor -> goHome()
            else -> Unit
        }
    }

    fun goHome() {
        cancelExport()
        filmstripJob?.cancel()
        resetEditor()
        loadedSource = null
        _export.value = ExportState.Idle
        _screen.value = AppScreen.Downloader
    }

    private fun resetEditor() {
        meta = null
        loadFailed = false
        cropScale = 1f
        cropOffsetX = 0f
        cropOffsetY = 0f
        previewSide = 0f
        startMs = 0L
        durationMs = GifSpec.MAX_MS
        thumbs.clear()
    }

    // ── Source loading ──────────────────────────────────────────────────────────

    private fun loadSource(source: GifSource) {
        filmstripJob?.cancel()
        filmstripJob = viewModelScope.launch {
            val probed = withContext(Dispatchers.IO) {
                VideoProbe.probe(app, source)
            }
            if (probed == null) {
                loadFailed = true
                return@launch
            }
            meta = probed
            durationMs = defaultDurationFor(probed)
            startMs = 0L

            if (probed.hasDuration) {
                thumbs.clear()
                repeat(FilmstripLoader.THUMB_COUNT) { thumbs.add(null) }
                FilmstripLoader.load(app, source, probed) { i, bmp ->
                    if (i < thumbs.size) thumbs[i] = bmp
                }
            }
        }
    }

    // ── Crop ────────────────────────────────────────────────────────────────────

    /**
     * The pan offset is stored in preview pixels, so it only means anything relative to the
     * preview size it was produced at. When that size changes — rotation, or any layout
     * change — the offset has to be rescaled or the crop jumps (and clamps to an edge).
     * Zoom is dimensionless and carries over unchanged.
     */
    fun setPreviewSide(side: Float) {
        if (side <= 0f) return
        val previous = previewSide
        if (previous > 0f && previous != side) {
            val ratio = side / previous
            cropOffsetX *= ratio
            cropOffsetY *= ratio
        }
        previewSide = side
    }

    fun setCrop(scale: Float, offsetX: Float, offsetY: Float) {
        cropScale = scale
        cropOffsetX = offsetX
        cropOffsetY = offsetY
    }

    fun cropSpec(): CropSpec {
        val m = meta ?: return CropSpec.FULL_CENTER
        if (previewSide <= 0f) return CropSpec.FULL_CENTER
        return CropMath.fromGesture(
            previewSide = previewSide,
            scale = cropScale,
            offsetX = cropOffsetX,
            offsetY = cropOffsetY,
            displayW = m.displayWidth.toFloat(),
            displayH = m.displayHeight.toFloat()
        )
    }

    // ── Trim ────────────────────────────────────────────────────────────────────

    /** Whole-second options that actually fit, plus the exact full length for short clips. */
    fun durationOptionsMs(): List<Long> {
        val m = meta ?: return listOf(GifSpec.MAX_MS)
        if (!m.hasDuration) return listOf(GifSpec.MIN_MS, 2_000L, 3_000L, 4_000L, GifSpec.MAX_MS)
        if (m.durationMs <= GifSpec.MIN_MS) return listOf(m.durationMs)

        val cap = min(GifSpec.MAX_MS, m.durationMs)
        val whole = (1..(cap / 1000L).toInt()).map { it * 1000L }
        return if (m.durationMs < GifSpec.MAX_MS && whole.lastOrNull() != m.durationMs) {
            whole + m.durationMs
        } else {
            whole
        }
    }

    /** True when the clip is too short to offer any choice at all. */
    fun isTrimLocked(): Boolean {
        val m = meta ?: return false
        return !m.hasDuration || m.durationMs <= GifSpec.MIN_MS
    }

    private fun defaultDurationFor(m: VideoMetadata): Long {
        if (!m.hasDuration) return 3_000L
        if (m.durationMs <= GifSpec.MIN_MS) return m.durationMs
        return min(3_000L, min(GifSpec.MAX_MS, m.durationMs))
    }

    fun setDuration(newDurationMs: Long) {
        val m = meta ?: return
        durationMs = newDurationMs
        if (m.hasDuration) {
            startMs = startMs.coerceIn(0L, (m.durationMs - durationMs).coerceAtLeast(0L))
        }
    }

    fun setStart(newStartMs: Long) {
        val m = meta ?: return
        val maxStart = if (m.hasDuration) (m.durationMs - durationMs).coerceAtLeast(0L) else 0L
        startMs = newStartMs.coerceIn(0L, maxStart)
    }

    // ── Export ──────────────────────────────────────────────────────────────────

    fun export() {
        val source = loadedSource ?: return
        if (exportJob?.isActive == true) return

        val req = GifRequest(
            source = source,
            crop = cropSpec(),
            startMs = startMs,
            durationMs = durationMs
        )

        _export.value = ExportState.Running(0f, "Preparing…")
        exportJob = viewModelScope.launch {
            try {
                val file = exporter.export(req) { progress, stage ->
                    _export.value = ExportState.Running(progress, stage)
                }
                _export.value = ExportState.Done(file, file.length())
                _screen.value = AppScreen.GifResult
            } catch (e: CancellationException) {
                _export.value = ExportState.Cancelled
                throw e
            } catch (e: Exception) {
                _export.value = ExportState.Failed(e.localizedMessage ?: "Export failed")
            }
        }
    }

    fun cancelExport() {
        exportJob?.cancel()
        exportJob = null
        if (_export.value is ExportState.Running) _export.value = ExportState.Idle
    }

    override fun onCleared() {
        super.onCleared()
        exportJob?.cancel()
        filmstripJob?.cancel()
    }
}
