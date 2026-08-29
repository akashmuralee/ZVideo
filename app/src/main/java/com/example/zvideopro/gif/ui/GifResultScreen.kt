package com.example.zvideopro.gif.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zvideopro.Blue500
import com.example.zvideopro.Blue600
import com.example.zvideopro.TextSecondary
import java.io.File

/**
 * The finished GIF, shown at the same size and rounding as the editor viewport so the
 * transparent corners are the first thing the user sees. One filled action, one quiet one.
 */
@Composable
fun GifResultScreen(
    gif: File,
    sizeBytes: Long,
    durationMs: Long,
    outSize: Int,
    onShare: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    // BitmapFactory decodes the first frame of a GIF on every API level, which is all we
    // want here — animating it in-app would mean adding an image library for a two-second
    // glance.
    val firstFrame = remember(gif.path) {
        runCatching { BitmapFactory.decodeFile(gif.absolutePath) }.getOrNull()
    }

    Column(
        modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.weight(1f))

        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(percent = 7)),
            contentAlignment = Alignment.Center
        ) {
            if (firstFrame != null) {
                Image(
                    bitmap = firstFrame.asImageBitmap(),
                    contentDescription = "Exported GIF",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        Text(
            "$outSize × $outSize · ${formatSeconds(durationMs)} · ${formatBytes(sizeBytes)}",
            style = TextStyle(
                fontSize = 11.sp,
                color = TextSecondary,
                fontFamily = FontFamily.Monospace
            )
        )

        Spacer(Modifier.height(4.dp))

        Text(
            "Saved to Downloads/Z_Videos",
            style = TextStyle(
                fontSize = 11.sp,
                color = TextSecondary.copy(alpha = 0.6f),
                fontFamily = FontFamily.Monospace
            )
        )

        Spacer(Modifier.weight(1f))

        Box(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.horizontalGradient(listOf(Blue600, Blue500)))
                .clickable(onClick = onShare),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "Share GIF",
                style = TextStyle(
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            )
        }

        Text(
            "Done",
            modifier = Modifier
                .clickable(onClick = onDone)
                .padding(vertical = 16.dp),
            style = TextStyle(fontSize = 13.sp, color = TextSecondary)
        )
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024f * 1024f))
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}
