package com.example.zvideopro.gif.ui

import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.example.zvideopro.Blue400
import com.example.zvideopro.Blue500
import com.example.zvideopro.Blue600
import com.example.zvideopro.Navy700
import com.example.zvideopro.StatusError
import com.example.zvideopro.TextSecondary
import com.example.zvideopro.gif.ExportState
import com.example.zvideopro.gif.GifEditorViewModel
import com.example.zvideopro.gif.GifSource
import com.example.zvideopro.gif.toUri
import kotlinx.coroutines.delay

/**
 * Content-first editor: the video is the interface. One primary action, no cards, and the
 * chrome fades while the user is composing the frame.
 */
@OptIn(UnstableApi::class)
@Composable
fun GifEditorScreen(
    vm: GifEditorViewModel,
    source: GifSource,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val exportState by vm.exportState.collectAsState()

    var gestureActive by remember { mutableStateOf(false) }
    var playerVideoW by remember { mutableStateOf(0) }
    var playerVideoH by remember { mutableStateOf(0) }

    val meta = vm.meta
    val exporting = exportState is ExportState.Running

    // Keyed on the source so a new video always gets a fresh player; releasing is mandatory
    // because a leaked ExoPlayer holds a MediaCodec and the next open then fails.
    val player = remember(source) {
        ExoPlayer.Builder(context).build().apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ONE
            setMediaItem(MediaItem.fromUri(source.toUri()))
            prepare()
            playWhenReady = true
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                // pixelWidthHeightRatio matters: anamorphic sources would otherwise crop wrong.
                playerVideoW = (videoSize.width * videoSize.pixelWidthHeightRatio).toInt()
                playerVideoH = videoSize.height
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> player.pause()
                Lifecycle.Event.ON_START -> player.play()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player.release()
        }
    }

    // Loop the trim window by polling and seeking rather than by re-preparing a clipped
    // MediaItem: the user drags continuously, and re-preparing on every change stutters.
    val startMs by rememberUpdatedState(vm.startMs)
    val spanMs by rememberUpdatedState(vm.durationMs)
    val dragging by rememberUpdatedState(gestureActive)
    LaunchedEffect(player) {
        while (true) {
            val pos = player.currentPosition
            if (pos >= startMs + spanMs || pos < startMs - 250L) {
                player.setSeekParameters(
                    if (dragging) SeekParameters.CLOSEST_SYNC else SeekParameters.EXACT
                )
                player.seekTo(startMs)
            }
            delay(40)
        }
    }

    val chromeAlpha by animateFloatAsState(
        targetValue = if (gestureActive) 0.3f else 1f,
        label = "chrome"
    )

    BoxWithConstraints(modifier.fillMaxSize()) {
    // The viewport is square, so sizing it from width alone overflows in landscape and
    // pushes the trim controls and the primary button off-screen. Reserve room for the
    // surrounding chrome and take whichever dimension is the real constraint.
    val chromeHeight = 250.dp
    val viewportSide = min(maxWidth - 40.dp, (maxHeight - chromeHeight).coerceAtLeast(120.dp))

    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Text(
            "‹  Back",
            modifier = Modifier
                .alpha(chromeAlpha)
                .clickable(enabled = !exporting, onClick = onBack)
                .padding(vertical = 6.dp),
            style = TextStyle(fontSize = 13.sp, color = TextSecondary)
        )

        Spacer(Modifier.height(12.dp))

        when {
            vm.loadFailed -> {
                Text(
                    "Could not read this video.",
                    style = TextStyle(fontSize = 13.sp, color = StatusError)
                )
            }

            meta == null -> {
                Text(
                    "Loading…",
                    style = TextStyle(fontSize = 11.sp, color = TextSecondary,
                        fontFamily = FontFamily.Monospace)
                )
            }

            else -> {
                CropWindow(
                    player = player,
                    displayW = if (playerVideoW > 0) playerVideoW else meta.displayWidth,
                    displayH = if (playerVideoH > 0) playerVideoH else meta.displayHeight,
                    scale = vm.cropScale,
                    offsetX = vm.cropOffsetX,
                    offsetY = vm.cropOffsetY,
                    hairlineAlpha = chromeAlpha,
                    onTransform = { s, x, y -> if (!exporting) vm.setCrop(s, x, y) },
                    onPreviewSide = vm::setPreviewSide,
                    onGestureActive = { gestureActive = it },
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(viewportSide)
                )

                Spacer(Modifier.height(20.dp))

                Column(Modifier.alpha(chromeAlpha)) {
                    if (meta.hasDuration) {
                        TrimFilmstrip(
                            thumbs = vm.thumbs,
                            durationMs = meta.durationMs,
                            startMs = vm.startMs,
                            spanMs = vm.durationMs,
                            enabled = !vm.isTrimLocked() && !exporting,
                            onStartChange = vm::setStart,
                            onDragActive = { gestureActive = it }
                        )
                        Spacer(Modifier.height(12.dp))
                    }

                    Box(Modifier.fillMaxWidth()) {
                        if (!vm.isTrimLocked()) {
                            DurationSegments(
                                optionsMs = vm.durationOptionsMs(),
                                selectedMs = vm.durationMs,
                                enabled = !exporting,
                                onSelect = vm::setDuration,
                                modifier = Modifier.align(Alignment.CenterStart)
                            )
                        } else {
                            Text(
                                if (meta.hasDuration)
                                    "Clip is only ${formatSeconds(meta.durationMs)} — using all of it"
                                else
                                    "Length unknown — trimming from the start",
                                modifier = Modifier.align(Alignment.CenterStart),
                                style = TextStyle(
                                    fontSize = 11.sp,
                                    color = TextSecondary,
                                    fontFamily = FontFamily.Monospace
                                )
                            )
                        }
                        TrimReadout(
                            startMs = vm.startMs,
                            spanMs = vm.durationMs,
                            modifier = Modifier.align(Alignment.CenterEnd)
                        )
                    }
                }

                Spacer(Modifier.weight(1f))

                when (val state = exportState) {
                    is ExportState.Running -> ExportProgress(
                        progress = state.progress,
                        stage = state.stage,
                        onCancel = vm::cancelExport
                    )

                    is ExportState.Failed -> {
                        Text(
                            state.message,
                            style = TextStyle(fontSize = 12.sp, color = StatusError)
                        )
                        Spacer(Modifier.height(10.dp))
                        PrimaryButton("Try Again", vm::export)
                    }

                    else -> PrimaryButton("Create GIF", vm::export)
                }
            }
        }
    }
    }
}

@Composable
private fun PrimaryButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.horizontalGradient(listOf(Blue600, Blue500)))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            style = TextStyle(
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = androidx.compose.ui.graphics.Color.White
            )
        )
    }
}

/** Not a card: a hairline progress bar in place of the button, and nothing else moves. */
@Composable
private fun ExportProgress(progress: Float, stage: String, onCancel: () -> Unit) {
    val animated by animateFloatAsState(targetValue = progress, label = "exportProgress")
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(1.dp))
                .background(Navy700)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(animated.coerceIn(0f, 1f))
                    .height(2.dp)
                    .background(Brush.horizontalGradient(listOf(Blue600, Blue400)))
            )
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth()) {
            Text(
                stage,
                modifier = Modifier.align(Alignment.CenterStart),
                style = TextStyle(
                    fontSize = 11.sp,
                    color = TextSecondary,
                    fontFamily = FontFamily.Monospace
                )
            )
            Text(
                "Cancel",
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .clickable(onClick = onCancel),
                style = TextStyle(fontSize = 11.sp, color = TextSecondary)
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}
