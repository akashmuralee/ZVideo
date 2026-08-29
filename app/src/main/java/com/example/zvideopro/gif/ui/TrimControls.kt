package com.example.zvideopro.gif.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zvideopro.Blue400
import com.example.zvideopro.Navy700
import com.example.zvideopro.Navy900
import com.example.zvideopro.TextMuted
import com.example.zvideopro.TextSecondary
import androidx.compose.foundation.Image
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * A slim filmstrip with a single draggable selection window.
 *
 * Two free handles are unusable here: 5s of a three-minute video is under 3% of the strip
 * width, so the span is a sliver. Instead the window is fixed-length (the user picks the
 * length separately) and simply slides.
 */
@Composable
fun TrimFilmstrip(
    thumbs: SnapshotStateList<ImageBitmap?>,
    durationMs: Long,
    startMs: Long,
    spanMs: Long,
    enabled: Boolean,
    onStartChange: (Long) -> Unit,
    onDragActive: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(44.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Navy700)
    ) {
        val stripPx = constraints.maxWidth.toFloat()
        val minWindowPx = with(androidx.compose.ui.platform.LocalDensity.current) { 48.dp.toPx() }

        Row(Modifier.fillMaxSize()) {
            thumbs.forEach { thumb ->
                Box(Modifier.weight(1f).fillMaxSize()) {
                    if (thumb != null) {
                        Image(
                            bitmap = thumb,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
        }

        if (enabled && durationMs > 0L) {
            val fraction = (spanMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            val windowPx = max(stripPx * fraction, minWindowPx).coerceAtMost(stripPx)
            val travelPx = (stripPx - windowPx).coerceAtLeast(1f)
            val maxStart = (durationMs - spanMs).coerceAtLeast(1L)
            val windowLeft = (startMs.toFloat() / maxStart.toFloat()).coerceIn(0f, 1f) * travelPx

            fun commitFromLeft(leftPx: Float) {
                val clamped = leftPx.coerceIn(0f, travelPx)
                onStartChange(((clamped / travelPx) * maxStart).roundToLong())
            }

            // The gesture block is only re-created when its keys change, so the live window
            // position has to be read through an updated state rather than captured.
            val liveLeft by rememberUpdatedState(windowLeft)

            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(stripPx, windowPx, maxStart) {
                        detectTapGestures { pos -> commitFromLeft(pos.x - windowPx / 2f) }
                    }
                    .pointerInput(stripPx, windowPx, maxStart) {
                        var left = 0f
                        detectDragGestures(
                            onDragStart = {
                                left = liveLeft
                                onDragActive(true)
                            },
                            onDragEnd = { onDragActive(false) },
                            onDragCancel = { onDragActive(false) }
                        ) { change, drag ->
                            change.consume()
                            left += drag.x
                            commitFromLeft(left)
                        }
                    }
            ) {
                // Dim everything outside the selection; the selection is simply the
                // undimmed region, matching the crop viewport's visual language.
                val scrim = Navy900.copy(alpha = 0.62f)
                drawRect(scrim, size = Size(windowLeft, size.height))
                drawRect(
                    scrim,
                    topLeft = Offset(windowLeft + windowPx, 0f),
                    size = Size((size.width - windowLeft - windowPx).coerceAtLeast(0f), size.height)
                )
                drawRoundRect(
                    color = Blue400.copy(alpha = 0.55f),
                    topLeft = Offset(windowLeft, 0f),
                    size = Size(windowPx, size.height),
                    cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                    style = Stroke(width = 1.5.dp.toPx())
                )
            }
        }
    }
}

/**
 * Length selector: bare monospace numerals with a sliding underline. The minimal form of a
 * segmented control — no pills, no boxes — while still making the 1-5s limit self-evident.
 */
@Composable
fun DurationSegments(
    optionsMs: List<Long>,
    selectedMs: Long,
    enabled: Boolean,
    onSelect: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val itemWidth = 34.dp
    val selectedIndex = optionsMs.indexOfFirst { it == selectedMs }.coerceAtLeast(0)
    val underlineOffset by animateDpAsState(
        targetValue = itemWidth * selectedIndex,
        label = "trimUnderline"
    )

    Row(
        modifier.wrapContentWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(0.dp)
    ) {
        Box {
            Row {
                optionsMs.forEachIndexed { index, ms ->
                    Box(
                        Modifier
                            .width(itemWidth)
                            .height(28.dp)
                            .pointerInput(enabled, ms) {
                                detectTapGestures { if (enabled) onSelect(ms) }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = formatSegment(ms),
                            style = TextStyle(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                fontFamily = FontFamily.Monospace,
                                color = if (index == selectedIndex && enabled) Blue400 else TextMuted
                            )
                        )
                    }
                }
            }
            if (enabled) {
                Box(
                    Modifier
                        .offset(x = underlineOffset, y = 26.dp)
                        .width(itemWidth)
                        .padding(horizontal = 10.dp)
                        .height(2.dp)
                        .background(Blue400)
                )
            }
        }
        Text(
            "s",
            modifier = Modifier.padding(start = 6.dp),
            style = TextStyle(
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                color = TextMuted
            )
        )
    }
}

/** One line, not a stat panel: `0:12 · 3.0s`. */
@Composable
fun TrimReadout(startMs: Long, spanMs: Long, modifier: Modifier = Modifier) {
    Text(
        "${formatTimestamp(startMs)} · ${formatSeconds(spanMs)}",
        modifier = modifier,
        style = TextStyle(
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = TextSecondary
        )
    )
}

private fun formatSegment(ms: Long): String =
    if (ms % 1000L == 0L) (ms / 1000L).toString() else String.format(java.util.Locale.US, "%.1f", ms / 1000f)

internal fun formatSeconds(ms: Long): String = String.format(java.util.Locale.US, "%.1fs", ms / 1000f)

internal fun formatTimestamp(ms: Long): String {
    val totalSeconds = ms / 1000L
    return "${totalSeconds / 60}:${String.format(java.util.Locale.US, "%02d", totalSeconds % 60)}"
}
