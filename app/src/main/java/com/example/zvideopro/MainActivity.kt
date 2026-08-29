package com.example.zvideopro

import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.zvideopro.gif.AppScreen
import com.example.zvideopro.gif.ExportState
import com.example.zvideopro.gif.GifEditorViewModel
import com.example.zvideopro.gif.GifOutput
import com.example.zvideopro.gif.GifSource
import com.example.zvideopro.gif.GifSpec
import com.example.zvideopro.gif.ui.GifEditorScreen
import com.example.zvideopro.gif.ui.GifResultScreen
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.ffmpeg.FFmpeg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// ── Design Tokens ──────────────────────────────────────────────────────────────

internal val Navy900     = Color(0xFF0A0D14)
internal val Navy800     = Color(0xFF0F1521)
internal val Navy700     = Color(0xFF131827)
internal val Navy600     = Color(0xFF1A2235)
internal val Navy500     = Color(0xFF1E2A40)

internal val Blue600     = Color(0xFF2B4FD0)
internal val Blue500     = Color(0xFF3B5EE8)
internal val Blue400     = Color(0xFF5B8FFF)

internal val Purple500   = Color(0xFF6D28D9)

internal val TextPrimary   = Color(0xFFD0D8F0)
internal val TextSecondary = Color(0xFF7B8BAA)
internal val TextMuted     = Color(0xFF404A65)

internal val StatusSuccess = Color(0xFF10B981)
internal val StatusError   = Color(0xFFEF4444)

// ── Theme ──────────────────────────────────────────────────────────────────────

@Composable
fun ZVideoProTheme(content: @Composable () -> Unit) {
    val colorScheme = darkColorScheme(
        background       = Navy900,
        surface          = Navy800,
        surfaceVariant   = Navy700,
        primary          = Blue500,
        onPrimary        = Color.White,
        onBackground     = TextPrimary,
        onSurface        = TextPrimary,
        onSurfaceVariant = TextSecondary,
        outline          = Navy500,
    )
    MaterialTheme(colorScheme = colorScheme, content = content)
}

// ── Activity ───────────────────────────────────────────────────────────────────

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val initialUrl: String? = if (
            intent?.action == Intent.ACTION_SEND && intent.type == "text/plain"
        ) intent.getStringExtra(Intent.EXTRA_TEXT) else null

        setContent {
            ZVideoProTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Navy900) {
                    val vm: GifEditorViewModel = viewModel()
                    val screen by vm.screen.collectAsState()
                    val exportState by vm.exportState.collectAsState()

                    BackHandler(enabled = screen !is AppScreen.Downloader) { vm.onBack() }

                    Crossfade(targetState = screen, label = "screen") { current ->
                        when (current) {
                            is AppScreen.Downloader -> DownloaderScreen(
                                initialUrl    = initialUrl,
                                onMakeGif     = { file -> vm.start(GifSource.LocalFile(file)) },
                                onVideoPicked = { uri -> vm.start(GifSource.Picked(uri)) }
                            )

                            is AppScreen.GifEditor -> GifEditorScreen(
                                vm     = vm,
                                source = current.source,
                                onBack = { vm.onBack() }
                            )

                            is AppScreen.GifResult -> {
                                val done = exportState as? ExportState.Done
                                if (done == null) {
                                    // Defensive: this route is only entered once Done is set.
                                    LaunchedEffect(Unit) { vm.goHome() }
                                } else {
                                    GifResultScreen(
                                        gif        = done.file,
                                        sizeBytes  = done.sizeBytes,
                                        durationMs = vm.durationMs,
                                        outSize    = GifSpec.SIZE,
                                        onShare    = { shareGif(done.file) },
                                        onDone     = { vm.goHome() }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ── Screen ──────────────────────────────────────────────────────────────────

    @Composable
    fun DownloaderScreen(
        initialUrl: String?,
        onMakeGif: (File) -> Unit,
        onVideoPicked: (Uri) -> Unit
    ) {
        val context = LocalContext.current
        val clipboardManager = remember { context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager }

        // ── UI State ──
        var activeUrl        by remember { mutableStateOf(initialUrl) }
        var statusText       by remember { mutableStateOf("Initializing…") }
        var isInitializing   by remember { mutableStateOf(true) }
        var isReady          by remember { mutableStateOf(false) }
        var isDownloading    by remember { mutableStateOf(false) }
        var downloadProgress by remember { mutableStateOf(0f) }
        var isComplete       by remember { mutableStateOf(false) }
        var hasError         by remember { mutableStateOf(false) }
        var speedText        by remember { mutableStateOf("—") }
        var etaText          by remember { mutableStateOf("—") }
        var downloadedFile   by remember { mutableStateOf<File?>(null) }
        var downloadedCache  by remember { mutableStateOf<File?>(null) }
        var ytdlpVersion     by remember { mutableStateOf<String?>(null) }
        var isUpdating       by remember { mutableStateOf(false) }

        val isCompact = LocalConfiguration.current.screenWidthDp < 400

        // Photo Picker: permissionless on every API level. On 24-29 it transparently falls
        // back to ACTION_OPEN_DOCUMENT, which is also permissionless.
        val pickVideo = rememberLauncherForActivityResult(
            ActivityResultContracts.PickVisualMedia()
        ) { uri -> if (uri != null) onVideoPicked(uri) }

        // ── Init ──
        LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) {
                try {
                    YoutubeDL.getInstance().init(applicationContext)
                    FFmpeg.getInstance().init(applicationContext)

                    // Deliberately NOT updating yt-dlp here: a slow or offline network would
                    // delay first paint and, worse, fail init entirely even though the already
                    // installed binary works fine. Updates are manual — see YtdlpVersionRow.
                    val version = runCatching { YoutubeDL.getInstance().version(applicationContext) }.getOrNull()

                    withContext(Dispatchers.Main) {
                        ytdlpVersion = version
                        isInitializing = false
                        isReady = true
                        statusText = if (activeUrl != null)
                            "Ready to download"
                        else
                            "Share or paste a video link to begin"
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        isInitializing = false
                        statusText = "Init failed: ${e.localizedMessage}"
                        hasError = true
                    }
                }
            }
        }

        // ── Download trigger ──
        fun triggerDownload() {
            isDownloading = true
            isComplete    = false
            hasError      = false
            downloadProgress = 0f
            speedText     = "—"
            etaText       = "—"
            statusText    = "Extracting video info…"

            startDownload(
                url = activeUrl ?: return,
                formatArg = "bestvideo[ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best",
                onProgressUpdate = { text, percent, speed, eta ->
                    statusText = text
                    if (percent != null) downloadProgress = percent / 100f
                    if (speed   != null) speedText = speed
                    if (eta     != null) etaText   = eta
                },
                onComplete = { success, file, cacheFile ->
                    isDownloading   = false
                    isComplete      = success
                    hasError        = !success
                    downloadedFile  = file
                    downloadedCache = cacheFile
                }
            )
        }

        // ── Layout ──
        Box(modifier = Modifier.fillMaxSize()) {
            AmbientOrbs()

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        horizontal = if (isCompact) 20.dp else 28.dp,
                        vertical   = 16.dp
                    ),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AppHeader()
                Spacer(Modifier.height(10.dp))

                YtdlpVersionRow(
                    version    = ytdlpVersion,
                    isUpdating = isUpdating,
                    enabled    = isReady && !isDownloading && !isUpdating,
                    onUpdate   = {
                        isUpdating = true
                        runYtdlpUpdate { newVersion ->
                            isUpdating = false
                            if (newVersion != null) ytdlpVersion = newVersion
                        }
                    }
                )
                Spacer(Modifier.height(if (isCompact) 12.dp else 18.dp))

                HeroIcon(
                    isDownloading = isDownloading,
                    isComplete    = isComplete,
                    hasError      = hasError
                )
                Spacer(Modifier.height(20.dp))

                // URL Chip or Paste Button
                if (activeUrl != null) {
                    UrlChip(activeUrl!!)
                    Spacer(Modifier.height(20.dp))
                } else if (isReady && !isDownloading && !isComplete) {
                    // Paste Button
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Navy700)
                            .border(1.dp, Navy500, RoundedCornerShape(16.dp))
                            .clickable {
                                if (clipboardManager.hasPrimaryClip()) {
                                    val pastedText = clipboardManager.primaryClip?.getItemAt(0)?.text?.toString()
                                    if (!pastedText.isNullOrBlank() && (pastedText.contains("http://") || pastedText.contains("https://"))) {
                                        activeUrl = pastedText
                                        statusText = "Ready to download"
                                    } else {
                                        Toast.makeText(context, "No valid link found in clipboard", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ContentPaste,
                                contentDescription = "Paste",
                                tint = Blue400,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                "Paste Link from Clipboard",
                                style = TextStyle(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Blue400
                                )
                            )
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }

                // Pick a local video for the GIF editor
                if (isReady && !isDownloading && !isComplete) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Navy700)
                            .border(1.dp, Navy500, RoundedCornerShape(16.dp))
                            .clickable {
                                pickVideo.launch(
                                    PickVisualMediaRequest(
                                        ActivityResultContracts.PickVisualMedia.VideoOnly
                                    )
                                )
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VideoLibrary,
                                contentDescription = "Pick a video",
                                tint = TextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                "Pick a Video to GIF",
                                style = TextStyle(
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = TextSecondary
                                )
                            )
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                }

                // Status Message
                StatusLabel(statusText = statusText, hasError = hasError, isComplete = isComplete)
                Spacer(Modifier.height(20.dp))

                // Download Button — visible only when ready and URL exists
                AnimatedVisibility(
                    visible = isReady && !isDownloading && !isComplete && activeUrl != null,
                    enter   = fadeIn() + slideInVertically { it / 2 },
                    exit    = fadeOut() + slideOutVertically { it / 2 }
                ) {
                    DownloadButton(onClick = { triggerDownload() })
                }

                // Progress card — visible while downloading
                AnimatedVisibility(
                    visible = isDownloading,
                    enter   = fadeIn() + slideInVertically { it / 2 },
                    exit    = fadeOut()
                ) {
                    ProgressCard(
                        progress  = downloadProgress,
                        speedText = speedText,
                        etaText   = etaText
                    )
                }

                // Success banner — visible after completion
                AnimatedVisibility(
                    visible = isComplete,
                    enter   = fadeIn() + slideInVertically { it / 2 },
                    exit    = fadeOut()
                ) {
                    SuccessBanner(
                        downloadedFile = downloadedFile,
                        onMakeGif      = {
                            // Prefer the cache copy: app-private, so it is readable without
                            // any permission on every API level.
                            (downloadedCache ?: downloadedFile)?.let(onMakeGif)
                        },
                        onOpenFolder   = { openDirectory() },
                        onDownloadAnother = {
                            isComplete = false
                            activeUrl  = null
                            statusText = "Share or paste a video link to begin"
                        }
                    )
                }
            }
        }
    }

    // ── Components ──────────────────────────────────────────────────────────────

    @Composable
    private fun YtdlpVersionRow(
        version: String?,
        isUpdating: Boolean,
        enabled: Boolean,
        onUpdate: () -> Unit
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment     = Alignment.CenterVertically
        ) {
            Text(
                "yt-dlp ${version ?: "—"}",
                style = TextStyle(
                    fontSize   = 10.sp,
                    color      = TextMuted,
                    fontFamily = FontFamily.Monospace
                )
            )
            Text(
                "·",
                style = TextStyle(fontSize = 10.sp, color = TextMuted)
            )
            Text(
                if (isUpdating) "Updating…" else "Update",
                style = TextStyle(
                    fontSize   = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color      = if (enabled) Blue400 else TextMuted,
                    fontFamily = FontFamily.Monospace
                ),
                modifier = Modifier.clickable(enabled = enabled, onClick = onUpdate)
            )
        }
    }

    @Composable
    private fun AmbientOrbs() {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .offset((-60).dp, (-60).dp)
                    .size(240.dp)
                    .background(
                        Brush.radialGradient(listOf(Blue600.copy(0.14f), Color.Transparent)),
                        CircleShape
                    )
            )
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(40.dp, (-80).dp)
                    .size(180.dp)
                    .background(
                        Brush.radialGradient(listOf(Purple500.copy(0.12f), Color.Transparent)),
                        CircleShape
                    )
            )
        }
    }

    @Composable
    private fun AppHeader() {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text  = "ZVIDEO PRO",
                style = TextStyle(
                    fontSize      = 11.sp,
                    fontWeight    = FontWeight.SemiBold,
                    letterSpacing = 3.sp,
                    color         = Blue500,
                    fontFamily    = FontFamily.Monospace
                )
            )
        }
    }

    @Composable
    private fun HeroIcon(
        isDownloading: Boolean,
        isComplete: Boolean,
        hasError: Boolean
    ) {
        val infiniteTransition = rememberInfiniteTransition(label = "pulse")
        val pulseScale by infiniteTransition.animateFloat(
            initialValue  = 1f,
            targetValue   = 1.06f,
            animationSpec = infiniteRepeatable(
                animation  = tween(1800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulseScale"
        )

        val ringColor = when {
            isComplete  -> StatusSuccess
            hasError    -> StatusError
            else        -> Blue500
        }
        val iconColor = when {
            isComplete  -> StatusSuccess
            hasError    -> StatusError
            else        -> Blue400
        }

        val iconEmoji = when {
            isComplete  -> "✓"
            else        -> "↓"
        }

        Box(contentAlignment = Alignment.Center) {
            if (isDownloading) {
                Box(
                    Modifier
                        .size(96.dp)
                        .scale(pulseScale)
                        .clip(CircleShape)
                        .background(ringColor.copy(alpha = 0.07f))
                        .border(1.dp, ringColor.copy(alpha = 0.15f), CircleShape)
                )
            }
            Box(
                Modifier
                    .size(80.dp)
                    .clip(CircleShape)
                    .background(ringColor.copy(alpha = 0.09f))
                    .border(1.dp, ringColor.copy(alpha = 0.2f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .size(60.dp)
                        .clip(CircleShape)
                        .background(Brush.radialGradient(listOf(Navy600, Navy800)))
                        .border(1.dp, ringColor.copy(alpha = 0.35f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text  = iconEmoji,
                        style = TextStyle(fontSize = 22.sp, color = iconColor)
                    )
                }
            }
        }
    }

    @Composable
    private fun UrlChip(url: String) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Navy700)
                .border(0.5.dp, Navy500, RoundedCornerShape(14.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment     = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector        = Icons.Rounded.Link,
                contentDescription = null,
                tint               = Blue500,
                modifier           = Modifier.size(16.dp)
            )
            Text(
                text     = url,
                style    = TextStyle(
                    fontSize      = 11.sp,
                    color         = TextSecondary,
                    fontFamily    = FontFamily.Monospace,
                    letterSpacing = 0.sp
                ),
                maxLines  = 1,
                overflow  = TextOverflow.Ellipsis,
                modifier  = Modifier.weight(1f)
            )
        }
    }

    @Composable
    private fun StatusLabel(statusText: String, hasError: Boolean, isComplete: Boolean) {
        val color = when {
            isComplete -> StatusSuccess
            hasError   -> StatusError
            else       -> TextSecondary
        }
        Text(
            text      = statusText,
            style     = TextStyle(fontSize = 13.sp, color = color, lineHeight = 20.sp),
            textAlign = TextAlign.Center,
            modifier  = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
        )
    }

    // ── Download Button ─────────────────────────────────────────────────────────

    @Composable
    private fun DownloadButton(onClick: () -> Unit) {
        val infiniteTransition = rememberInfiniteTransition(label = "shimmer")
        val shimmerOffset by infiniteTransition.animateFloat(
            initialValue  = -1f,
            targetValue   = 2f,
            animationSpec = infiniteRepeatable(
                animation  = tween(2200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "shimmerOffset"
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.horizontalGradient(listOf(Blue600, Blue500)))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = 0.07f),
                                Color.Transparent
                            ),
                            startX = shimmerOffset * 400f,
                            endX   = (shimmerOffset + 0.5f) * 400f
                        )
                    )
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment     = Alignment.CenterVertically
            ) {
                Text("↓", style = TextStyle(fontSize = 18.sp, color = Color.White))
                Text(
                    "Download File",
                    style = TextStyle(
                        fontSize   = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color      = Color.White,
                        letterSpacing = 0.3.sp
                    )
                )
            }
        }
    }

    // ── Progress Card ───────────────────────────────────────────────────────────

    @Composable
    private fun ProgressCard(progress: Float, speedText: String, etaText: String) {
        val animatedProgress by animateFloatAsState(
            targetValue   = progress,
            animationSpec = tween(600, easing = FastOutSlowInEasing),
            label         = "progress"
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Navy800)
                .border(0.5.dp, Navy600, RoundedCornerShape(20.dp))
                .padding(20.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment     = Alignment.CenterVertically
            ) {
                Text(
                    "Downloading",
                    style = TextStyle(
                        fontSize   = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color      = TextPrimary
                    )
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Blue500.copy(alpha = 0.12f))
                        .border(0.5.dp, Blue500.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text(
                        "${(animatedProgress * 100).toInt()}%",
                        style = TextStyle(
                            fontSize      = 11.sp,
                            fontWeight    = FontWeight.Bold,
                            color         = Blue400,
                            fontFamily    = FontFamily.Monospace,
                            letterSpacing = 0.sp
                        )
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Navy600)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedProgress)
                        .fillMaxHeight()
                        .background(Brush.horizontalGradient(listOf(Blue600, Blue400)))
                )
            }

            Spacer(Modifier.height(14.dp))

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                MetaStat("Speed", speedText)
                MetaStat("ETA",   etaText)
                MetaStat("Done",  "${(animatedProgress * 100).toInt()}%")
            }
        }
    }

    @Composable
    private fun MetaStat(label: String, value: String) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = TextStyle(fontSize = 10.sp, color = TextMuted, letterSpacing = 0.5.sp))
            Spacer(Modifier.height(2.dp))
            Text(
                value,
                style = TextStyle(
                    fontSize      = 11.sp,
                    color         = TextSecondary,
                    fontFamily    = FontFamily.Monospace,
                    fontWeight    = FontWeight.Medium,
                    letterSpacing = 0.sp
                )
            )
        }
    }

    // ── Success Banner ──────────────────────────────────────────────────────────

    @Composable
    private fun SuccessBanner(
        downloadedFile: File?,
        onMakeGif: () -> Unit,
        onOpenFolder: () -> Unit,
        onDownloadAnother: () -> Unit
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(StatusSuccess.copy(alpha = 0.08f))
                .border(0.5.dp, StatusSuccess.copy(alpha = 0.3f), RoundedCornerShape(20.dp))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment     = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(StatusSuccess.copy(alpha = 0.15f))
                        .border(0.5.dp, StatusSuccess.copy(alpha = 0.35f), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text("✓", color = StatusSuccess, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                Column {
                    Text(
                        "Download Complete",
                        style = TextStyle(
                            fontSize   = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color      = StatusSuccess
                        )
                    )
                    Text(
                        "Saved to Downloads/Z_Videos",
                        style = TextStyle(fontSize = 11.sp, color = StatusSuccess.copy(0.65f))
                    )
                }
            }

            if (downloadedFile != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Navy700)
                        .border(0.5.dp, Navy500, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment     = Alignment.CenterVertically
                ) {
                    Text("▶", color = TextMuted, fontSize = 13.sp)
                    Text(
                        downloadedFile.name,
                        style    = TextStyle(
                            fontSize      = 11.sp,
                            color         = TextSecondary,
                            fontFamily    = FontFamily.Monospace,
                            letterSpacing = 0.sp
                        ),
                        maxLines  = 1,
                        overflow  = TextOverflow.Ellipsis,
                        modifier  = Modifier.weight(1f)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Blue500.copy(alpha = 0.15f))
                    .border(0.5.dp, Blue500.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                    .clickable(enabled = downloadedFile != null, onClick = onMakeGif),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "✦  Make GIF",
                    style = TextStyle(
                        fontSize   = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color      = Blue400
                    )
                )
            }

            Row(
                modifier              = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(StatusSuccess.copy(alpha = 0.15f))
                        .border(0.5.dp, StatusSuccess.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenFolder),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment     = Alignment.CenterVertically
                    ) {
                        Text("📁", color = StatusSuccess, fontSize = 14.sp)
                        Text(
                            "Open Folder",
                            style = TextStyle(
                                fontSize   = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color      = StatusSuccess
                            )
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Navy700)
                        .border(0.5.dp, Navy500, RoundedCornerShape(12.dp))
                        .clickable(onClick = onDownloadAnother),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "↺  New Download",
                        style = TextStyle(
                            fontSize   = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color      = TextSecondary
                        )
                    )
                }
            }
        }
    }

// ── yt-dlp Manual Update ────────────────────────────────────────────────────

    /**
     * Runs a yt-dlp update on demand. Deliberately isolated from the init/download error
     * state: a failed check must never leave the app unusable, it just keeps the binary
     * that is already installed.
     */
    private fun runYtdlpUpdate(onDone: (String?) -> Unit) {
        lifecycleScope.launch(Dispatchers.IO) {
            val message: String
            var newVersion: String?
            try {
                val status = YoutubeDL.getInstance()
                    .updateYoutubeDL(applicationContext, YoutubeDL.UpdateChannel.STABLE)
                newVersion = YoutubeDL.getInstance().version(applicationContext)
                message = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> "✓ Updated to ${newVersion ?: "latest"}"
                    else                        -> "Already up to date"
                }
            } catch (e: Exception) {
                Log.w("ZVideoPro", "yt-dlp update failed", e)
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        this@MainActivity,
                        "Update failed — using installed version",
                        Toast.LENGTH_SHORT
                    ).show()
                    onDone(null)
                }
                return@launch
            }

            withContext(Dispatchers.Main) {
                Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
                onDone(newVersion)
            }
        }
    }

// ── GIF Share / Open ────────────────────────────────────────────────────────

    private fun shareGif(gif: File) {
        try {
            startActivity(Intent.createChooser(GifOutput.shareIntent(this, gif), "Share GIF"))
        } catch (e: Exception) {
            Toast.makeText(this, "No app available to share GIFs", Toast.LENGTH_SHORT).show()
            Log.w("ZVideoPro", "GIF share failed", e)
        }
    }

    private fun openGif(gif: File) {
        try {
            startActivity(GifOutput.viewIntent(this, gif))
        } catch (e: Exception) {
            Toast.makeText(this, "No app available to open GIFs", Toast.LENGTH_SHORT).show()
            Log.w("ZVideoPro", "GIF open failed", e)
        }
    }

// ── Open Directory ──────────────────────────────────────────────────────────

    private fun openDirectory() {
        // The standard path to your folder
        val folder = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Z_Videos"
        )

        // Modern Android (API 26+) specific URI format to target a sub-folder
        // "primary" refers to internal storage. "%2F" is the URL-encoded slash.
        val safUri = Uri.parse("content://com.android.externalstorage.documents/document/primary:Download%2FZ_Videos")

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(safUri, "vnd.android.document/directory")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
        }

        try {
            // Try the modern direct-folder route first
            startActivity(intent)
        } catch (e: Exception) {
            // Fallback for older Android versions or custom manufacturer file managers (like Samsung/Xiaomi)
            try {
                val fallbackIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    setDataAndType(Uri.fromFile(folder), "*/*")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                startActivity(Intent.createChooser(fallbackIntent, "Open Folder"))
            } catch (e2: Exception) {
                Toast.makeText(this, "Could not open File Manager", Toast.LENGTH_SHORT).show()
                Log.e("ZVideoPro", "Failed to open directory", e2)
            }
        }
    }

    // ── MediaStore Indexing ─────────────────────────────────────────────────────

    private fun notifyMediaStore(file: File) {
        val ext  = file.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "video/mp4"

        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else MediaStore.Video.Media.EXTERNAL_CONTENT_URI

        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.DATA, file.absolutePath)
                put(MediaStore.MediaColumns.SIZE, file.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
            }
            contentResolver.insert(collection, values)
        } catch (e: Exception) {
            Log.w("ZVideoPro", "MediaStore insert failed", e)
        }
    }

    // ── Download Logic ──────────────────────────────────────────────────────────

    private fun startDownload(
        url: String,
        formatArg: String,
        onProgressUpdate: (String, Float?, String?, String?) -> Unit,
        onComplete: (Boolean, File?, File?) -> Unit
    ) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                // 1. Download to private cache to avoid FFmpeg crashing on Scoped Storage
                val tempDir = File(this@MainActivity.cacheDir, "yt_temp")
                if (!tempDir.exists()) tempDir.mkdirs()

                tempDir.listFiles()?.forEach { it.delete() }

                val request = YoutubeDLRequest(url).apply {
                    addOption("-f", formatArg)
                    addOption("-o", "${tempDir.absolutePath}/%(title)s.%(ext)s")
                    addOption("--merge-output-format", "mp4")
                    addOption("--extractor-args", "youtube:player_client=android")
                }

                YoutubeDL.getInstance().execute(request) { progress, etaSeconds, line ->
                    lifecycleScope.launch(Dispatchers.Main) {
                        val eta = etaSeconds?.let {
                            val m = it / 60; val s = it % 60
                            if (m > 0) "${m}m ${s}s" else "${s}s"
                        }

                        val status = when {
                            line.contains("[Merger]") || line.contains("Merging") -> "Merging High-Quality Tracks..."
                            progress == 100f -> "Finalizing File..."
                            else -> "Downloading..."
                        }
                        val displayEta = if (progress == 100f) "—" else eta
                        onProgressUpdate(status, progress, null, displayEta)
                    }
                }

                val resultFile = tempDir.listFiles()
                    ?.filter { !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") && !it.name.endsWith(".webm") }
                    ?.maxByOrNull { it.lastModified() }

                if (resultFile != null && resultFile.exists()) {

                    // 2. Safely copy to the public Z_Videos folder
                    val publicDownloadsDir = File(
                        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "Z_Videos"
                    )
                    if (!publicDownloadsDir.exists()) publicDownloadsDir.mkdirs()

                    val finalPublicFile = File(publicDownloadsDir, resultFile.name)

                    resultFile.copyTo(finalPublicFile, overwrite = true)
                    // Deliberately NOT deleting resultFile: the cache copy is app-private,
                    // so the GIF editor can read it without any storage permission on any
                    // API level, unlike the public Downloads copy. yt_temp is wiped at the
                    // start of the next download, so this costs nothing long term.

                    try {
                        notifyMediaStore(finalPublicFile)
                    } catch (e: Exception) {
                        Log.w("ZVideoPro", "MediaStore indexing skipped", e)
                    }

                    withContext(Dispatchers.Main) {
                        onProgressUpdate("Download Complete!", 100f, "—", "—")
                        onComplete(true, finalPublicFile, resultFile)
                        Toast.makeText(this@MainActivity, "✓ Saved to Downloads/Z_Videos", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        onProgressUpdate("Error: Final file not found.", null, null, null)
                        onComplete(false, null, null)
                    }
                }

            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    onProgressUpdate("Error: Download Failed", null, null, null)
                    onComplete(false, null, null)
                    Log.e("ZVideoPro", "Download failed", e)
                }
            }
        }
    }
}