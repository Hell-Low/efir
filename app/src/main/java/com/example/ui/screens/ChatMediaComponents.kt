package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.R
import com.example.model.ChatMessage
import com.example.model.MessageMediaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.abs

private fun computeWaveformAmplitudes(filePath: String?, seedId: String, barsCount: Int = 28): List<Float> {
    val file = filePath?.let { File(it) }
    if (file != null && file.exists() && file.length() > 64L) {
        val sample = runCatching {
            val total = file.length().toInt().coerceAtMost(24 * 1024)
            file.inputStream().use { input ->
                val buf = ByteArray(total)
                val read = input.read(buf)
                if (read <= 0) null else buf.copyOf(read)
            }
        }.getOrNull()
        if (sample != null && sample.size > barsCount) {
            val step = (sample.size / barsCount).coerceAtLeast(1)
            return List(barsCount) { idx ->
                val start = idx * step
                val end = ((idx + 1) * step).coerceAtMost(sample.size)
                var energy = 0
                for (i in start until end) {
                    energy += abs(sample[i].toInt())
                }
                val avg = energy.toFloat() / (end - start).coerceAtLeast(1)
                (0.22f + (avg / 96f).coerceIn(0f, 0.78f))
            }
        }
    }
    var h = seedId.hashCode()
    return List(barsCount) { idx ->
        h = h * 1103515245 + 12345 + idx
        val norm = ((h ushr 16) and 0xFF) / 255f
        0.24f + norm * 0.72f
    }
}

@Composable
internal fun VoiceMessageCard(
    message: ChatMessage,
    isPlaying: Boolean,
    progress: Float,
    playbackSpeed: Float,
    onTogglePlay: () -> Unit,
    onCycleSpeed: () -> Unit,
    onSeekFraction: (Float) -> Unit
) {
    val totalSecs = ((message.mediaDurationMs / 1000L).toInt()).coerceAtLeast(1)
    val durationLabel = String.format(Locale.US, "%02d:%02d", totalSecs / 60, totalSecs % 60)
    val bars by produceState(
        initialValue = List(28) { 0.4f },
        key1 = message.id,
        key2 = message.mediaLocalPath
    ) {
        value = withContext(Dispatchers.IO) {
            computeWaveformAmplitudes(message.mediaLocalPath, message.id, 28)
        }
    }

    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = if (message.isFromMe) {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.28f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .testTag("voice_bubble_${message.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilledIconButton(
            onClick = onTogglePlay,
            modifier = Modifier.size(44.dp)
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                contentDescription = stringResource(R.string.voice_message_label)
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Default.GraphicEq,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                        tint = activeColor
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = durationLabel,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = com.example.ui.theme.JetBrainsMonoFontFamily
                        )
                    )
                }

                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onCycleSpeed)
                        .testTag("voice_speed_${message.id}")
                ) {
                    val speedText = when {
                        playbackSpeed >= 1.9f -> "2x"
                        playbackSpeed >= 1.4f -> "1.5x"
                        else -> "1x"
                    }
                    Text(
                        text = speedText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = activeColor,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }

            val currentProgress = if (isPlaying) progress.coerceIn(0f, 1f) else 0f
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .pointerInput(message.id, isPlaying) {
                        detectTapGestures { offset ->
                            if (size.width > 0) {
                                val fraction = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                onSeekFraction(fraction)
                            }
                        }
                    }
            ) {
                val count = bars.size.coerceAtLeast(1)
                val step = size.width / count.toFloat()
                val barWidth = (step * 0.62f).coerceAtLeast(2.dp.toPx())
                val maxH = size.height
                bars.forEachIndexed { idx, amp ->
                    val frac = (idx + 0.5f) / count.toFloat()
                    val h = (maxH * amp).coerceAtLeast(4.dp.toPx())
                    val top = (maxH - h) / 2f
                    drawRoundRect(
                        color = if (frac <= currentProgress && isPlaying) activeColor else inactiveColor,
                        topLeft = Offset(idx * step, top),
                        size = Size(barWidth, h),
                        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                    )
                }
            }
        }
    }
}

@Composable
internal fun FileAttachmentCard(
    message: ChatMessage,
    onClick: () -> Unit
) {
    val sizeText = remember(message.mediaSizeBytes) {
        val bytes = message.mediaSizeBytes
        when {
            bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f МБ", bytes / (1024f * 1024f))
            bytes >= 1024 -> "${bytes / 1024} КБ"
            else -> "$bytes Б"
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("file_bubble_${message.id}")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Description,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = message.mediaFileName ?: "Документ",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$sizeText · ${stringResource(R.string.open_file_action)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
internal fun MediaAttachmentPreview(
    message: ChatMessage,
    onClick: () -> Unit
) {
    val file = remember(message.mediaLocalPath) { File(message.mediaLocalPath.orEmpty()) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 140.dp, max = 240.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.Black.copy(alpha = 0.25f))
            .clickable(onClick = onClick)
            .testTag("media_bubble_${message.id}"),
        contentAlignment = Alignment.Center
    ) {
        when (message.mediaType) {
            MessageMediaType.IMAGE -> {
                AsyncImage(
                    model = file,
                    contentDescription = stringResource(R.string.media_image_label),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                )
            }

            MessageMediaType.GIF -> {
                AnimatedGifView(
                    file = file,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.65f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.media_gif_label),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            MessageMediaType.VIDEO -> {
                val thumbnail by produceState<Bitmap?>(initialValue = null, key1 = file.absolutePath) {
                    value = withContext(Dispatchers.IO) {
                        runCatching {
                            val retriever = MediaMetadataRetriever()
                            try {
                                retriever.setDataSource(file.absolutePath)
                                retriever.getFrameAtTime(0)
                            } finally {
                                retriever.release()
                            }
                        }.getOrNull()
                    }
                }
                if (thumbnail != null) {
                    Image(
                        bitmap = thumbnail!!.asImageBitmap(),
                        contentDescription = stringResource(R.string.media_video_label),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Videocam,
                            contentDescription = null,
                            modifier = Modifier.size(42.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.62f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = stringResource(R.string.media_video_label),
                        tint = Color.White,
                        modifier = Modifier.size(32.dp)
                    )
                }
                val sizeMb = String.format(Locale.US, "%.1f МБ", message.mediaSizeBytes / (1024f * 1024f))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.65f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                ) {
                    Text(
                        text = "${stringResource(R.string.media_video_label)} · $sizeMb",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            else -> {}
        }
    }
}

@Composable
internal fun AnimatedGifView(
    file: File,
    modifier: Modifier = Modifier
) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val decodedDrawable by produceState<android.graphics.drawable.Drawable?>(
            initialValue = null,
            key1 = file.absolutePath
        ) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val source = ImageDecoder.createSource(file)
                    ImageDecoder.decodeDrawable(source)
                }.getOrNull()
            }
        }
        val drawable = decodedDrawable
        if (drawable != null) {
            AndroidView(
                factory = { ctx ->
                    ImageView(ctx).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                },
                update = { imageView ->
                    if (imageView.drawable !== drawable) {
                        imageView.setImageDrawable(drawable)
                    }
                    if (drawable is AnimatedImageDrawable && !drawable.isRunning) {
                        drawable.start()
                    }
                },
                onRelease = { imageView ->
                    val current = imageView.drawable
                    if (current is AnimatedImageDrawable) {
                        current.stop()
                    }
                    imageView.setImageDrawable(null)
                },
                modifier = modifier
            )
        } else {
            Box(modifier = modifier.background(Color.Black.copy(alpha = 0.2f)))
        }
    } else {
        AsyncImage(
            model = file,
            contentDescription = stringResource(R.string.media_gif_label),
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    }
}

@Composable
internal fun MediaViewerDialog(
    message: ChatMessage,
    onSaveMedia: (ChatMessage) -> Unit,
    onDismiss: () -> Unit
) {
    val file = remember(message.mediaLocalPath) { File(message.mediaLocalPath.orEmpty()) }
    val context = LocalContext.current
    var zoomScale by remember(message.id) { mutableFloatStateOf(1f) }
    var panOffset by remember(message.id) { mutableStateOf(Offset.Zero) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.95f)),
            contentAlignment = Alignment.Center
        ) {
            when (message.mediaType) {
                MessageMediaType.IMAGE -> {
                    AsyncImage(
                        model = file,
                        contentDescription = stringResource(R.string.media_image_label),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(message.id) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        if (zoomScale > 1.2f) {
                                            zoomScale = 1f
                                            panOffset = Offset.Zero
                                        } else {
                                            zoomScale = 2.4f
                                        }
                                    }
                                )
                            }
                            .pointerInput(message.id) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val nextScale = (zoomScale * zoom).coerceIn(1f, 4.5f)
                                    zoomScale = nextScale
                                    panOffset = if (nextScale <= 1.02f) {
                                        Offset.Zero
                                    } else {
                                        Offset(
                                            x = (panOffset.x + pan.x).coerceIn(-600f, 600f),
                                            y = (panOffset.y + pan.y).coerceIn(-900f, 900f)
                                        )
                                    }
                                }
                            }
                            .graphicsLayer {
                                scaleX = zoomScale
                                scaleY = zoomScale
                                translationX = panOffset.x
                                translationY = panOffset.y
                            }
                    )
                }
                MessageMediaType.GIF -> {
                    AnimatedGifView(
                        file = file,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 240.dp, max = 560.dp)
                            .pointerInput(message.id) {
                                detectTapGestures(
                                    onDoubleTap = {
                                        zoomScale = if (zoomScale > 1.2f) 1f else 2f
                                        if (zoomScale == 1f) panOffset = Offset.Zero
                                    }
                                )
                            }
                            .graphicsLayer {
                                scaleX = zoomScale
                                scaleY = zoomScale
                                translationX = panOffset.x
                                translationY = panOffset.y
                            }
                    )
                }
                MessageMediaType.VIDEO -> {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                val controller = MediaController(context)
                                controller.setAnchorView(this)
                                setMediaController(controller)
                                setVideoURI(Uri.fromFile(file))
                                setOnPreparedListener { mp ->
                                    mp.isLooping = true
                                    start()
                                }
                            }
                        },
                        onRelease = { videoView ->
                            runCatching { videoView.stopPlayback() }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 240.dp, max = 560.dp)
                    )
                }
                else -> {}
            }

            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                IconButton(
                    onClick = { onSaveMedia(message) },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.62f))
                        .testTag("media_save_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = stringResource(R.string.media_save_to_gallery_cd),
                        tint = Color.White
                    )
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.62f))
                        .testTag("media_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.close_preview_cd),
                        tint = Color.White
                    )
                }
            }
        }
    }
}
