package com.example.zvideopro.gif.ui

import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.example.zvideopro.Blue400
import com.example.zvideopro.Navy900
import com.example.zvideopro.gif.CropMath

/**
 * The square crop viewport: a live video preview the user pans and pinch-zooms under a fixed
 * rounded-square window.
 *
 * The video is laid out "cover" at scale 1, so scale is clamped to a minimum of exactly 1 —
 * that IS the cover constraint.
 */
@OptIn(UnstableApi::class)
@Composable
fun CropWindow(
    player: ExoPlayer,
    displayW: Int,
    displayH: Int,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
    hairlineAlpha: Float,
    onTransform: (scale: Float, offsetX: Float, offsetY: Float) -> Unit,
    onPreviewSide: (Float) -> Unit,
    onGestureActive: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier.aspectRatio(1f)) {
        val density = LocalDensity.current
        val side = constraints.maxWidth.toFloat()

        val dW = displayW.coerceAtLeast(1).toFloat()
        val dH = displayH.coerceAtLeast(1).toFloat()
        val baseScale = CropMath.computeBaseScale(side, dW, dH)
        val baseW = dW * baseScale
        val baseH = dH * baseScale

        onPreviewSide(side)

        // detectTransformGestures reports DELTA pan, so the gesture must accumulate onto the
        // current transform. The pointerInput block is only re-created when its keys change,
        // so these have to be read through updated state — capturing them directly would
        // recompute every event from a stale zero and the video would never move.
        val liveScale by rememberUpdatedState(scale)
        val liveOffsetX by rememberUpdatedState(offsetX)
        val liveOffsetY by rememberUpdatedState(offsetY)

        Box(
            Modifier
                .fillMaxSize()
                .clipToBounds()
                // Track press/release separately from the transform so the chrome can fade
                // while the user is composing the frame.
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        onGestureActive(true)
                        do {
                            val event = awaitPointerEvent()
                        } while (event.changes.any { it.pressed })
                        onGestureActive(false)
                    }
                }
                .pointerInput(baseW, baseH, side) {
                    // panZoomLock suppresses accidental rotation; a GIF crop is axis-aligned.
                    detectTransformGestures(panZoomLock = true) { _, pan, zoom, _ ->
                        val current = liveScale
                        val newScale = (current * zoom)
                            .coerceIn(CropMath.MIN_SCALE, CropMath.MAX_SCALE)
                        // Scale the existing offset with the zoom so the pinch focal point
                        // stays put, then re-clamp — pinching out must not leave the video
                        // off-window.
                        val ratio = if (current == 0f) 1f else newScale / current
                        val (cx, cy) = CropMath.clampOffset(
                            offsetX = (liveOffsetX + pan.x) * ratio,
                            offsetY = (liveOffsetY + pan.y) * ratio,
                            scale = newScale,
                            baseW = baseW,
                            baseH = baseH,
                            previewSide = side
                        )
                        onTransform(newScale, cx, cy)
                    }
                }
        ) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    // requiredSize, NOT size: the parent Box passes its own max constraints
                    // down, so size() would clamp the cover-fitted video box back to the
                    // square and ExoPlayer would stretch the video to fill it.
                    .requiredSize(
                        with(density) { baseW.toDp() },
                        with(density) { baseH.toDp() }
                    )
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offsetX
                        translationY = offsetY
                    }
            ) {
                // TextureView, never SurfaceView: a SurfaceView is composited as a separate
                // window layer, so Compose's clipping and graphicsLayer transform would not
                // apply to the video at all.
                AndroidView(
                    factory = { ctx -> TextureView(ctx) },
                    update = { view -> player.setVideoTextureView(view) },
                    modifier = Modifier.fillMaxSize()
                )
            }

            CropMaskOverlay(side = side, hairlineAlpha = hairlineAlpha)
        }
    }
}

/**
 * Paints the rounded corners over the video so the preview shows exactly what the exported
 * GIF will be, and draws a hairline around the crop bounds.
 *
 * The video box is already clipped to the square, so this fills the square and then clears
 * the rounded rect — what survives is precisely the four corner arcs.
 *
 * CompositingStrategy.Offscreen is required: without it BlendMode.Clear is a no-op or
 * blackens the whole layer.
 */
@Composable
private fun CropMaskOverlay(side: Float, hairlineAlpha: Float) {
    Canvas(
        Modifier
            .fillMaxSize()
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    ) {
        val radius = CropMath.previewCornerPx(side)
        val corner = CornerRadius(radius, radius)

        // Opaque: these corners are content, not chrome, so they never fade.
        drawRect(Navy900)
        drawRoundRect(
            color = Color.Transparent,
            topLeft = Offset.Zero,
            size = Size(size.width, size.height),
            cornerRadius = corner,
            blendMode = BlendMode.Clear
        )
        drawRoundRect(
            color = Blue400.copy(alpha = 0.55f * hairlineAlpha),
            topLeft = Offset.Zero,
            size = Size(size.width, size.height),
            cornerRadius = corner,
            style = Stroke(width = 1.dp.toPx())
        )
    }
}
