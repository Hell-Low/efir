package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.NoiseAware
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import com.example.model.AudioRouteMode
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.model.CallState
import kotlinx.coroutines.delay
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.Executors

@Composable
fun CallOverlay(
    callState: CallState,
    remoteVideoFrame: Bitmap?,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onEndCall: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onToggleCamera: () -> Unit,
    onSendVideoFrame: (ByteArray) -> Unit,
    onCycleAudioRoute: () -> Unit = onToggleSpeaker,
    onToggleNoiseSuppression: () -> Unit = {},
    onToggleEchoCanceler: () -> Unit = {}
) {
    if (callState is CallState.Idle) return

    BackHandler(enabled = true) {
        if (callState is CallState.Incoming) {
            onReject()
        } else {
            onEndCall()
        }
    }

    val peerName: String
    val localLevel: Float
    val remoteLevel: Float
    val isVideoCall: Boolean
    val isCameraOn: Boolean
    val isE2eeEncrypted: Boolean

    when (callState) {
        is CallState.Incoming -> {
            peerName = callState.peerName
            localLevel = 0f
            remoteLevel = 0.2f
            isVideoCall = callState.isVideoCall
            isCameraOn = false
            isE2eeEncrypted = callState.isE2eeEncrypted
        }
        is CallState.Outgoing -> {
            peerName = callState.peerName
            localLevel = 0.15f
            remoteLevel = 0f
            isVideoCall = callState.isVideoCall
            isCameraOn = false
            isE2eeEncrypted = callState.isE2eeEncrypted
        }
        is CallState.Connected -> {
            peerName = callState.peerName
            localLevel = callState.localAudioLevel
            remoteLevel = callState.remoteAudioLevel
            isVideoCall = callState.isVideoCall
            isCameraOn = callState.isCameraOn
            isE2eeEncrypted = callState.isE2eeEncrypted
        }
        CallState.Idle -> return
    }

    var elapsedSeconds by remember(callState) { mutableLongStateOf(0L) }
    if (callState is CallState.Connected) {
        LaunchedEffect(callState.callId, callState.startedAtMillis) {
            while (true) {
                elapsedSeconds = ((System.currentTimeMillis() - callState.startedAtMillis) / 1000L)
                    .coerceAtLeast(0L)
                delay(1000L)
            }
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "call_ring_anim")
    val ringWave by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ring_wave"
    )

    val animatedLocal by animateFloatAsState(
        targetValue = localLevel,
        animationSpec = tween(90),
        label = "local_lvl"
    )
    val animatedRemote by animateFloatAsState(
        targetValue = remoteLevel,
        animationSpec = tween(90),
        label = "remote_lvl"
    )

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val showVideoSurface = callState is CallState.Connected &&
        (isVideoCall || isCameraOn || remoteVideoFrame != null)

    Surface(
        color = if (showVideoSurface) Color.Black else MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (showVideoSurface) {
                if (remoteVideoFrame != null) {
                    Image(
                        bitmap = remoteVideoFrame.asImageBitmap(),
                        contentDescription = peerName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color(0xFF0E1621),
                                        Color(0xFF090C12)
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .size(96.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = peerName.take(2).uppercase(),
                                    style = MaterialTheme.typography.headlineLarge,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Text(
                                text = stringResource(R.string.waiting_remote_video),
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.78f)
                            )
                        }
                    }
                }

                if (isCameraOn) {
                    LocalCameraPipPreview(
                        onSendVideoFrame = onSendVideoFrame,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(top = 72.dp, end = 16.dp)
                            .size(width = 112.dp, height = 156.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .border(1.5.dp, Color.White.copy(alpha = 0.75f), RoundedCornerShape(18.dp))
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (!showVideoSurface) {
                            Modifier.background(
                                Brush.verticalGradient(
                                    listOf(
                                        primaryColor.copy(alpha = 0.16f),
                                        MaterialTheme.colorScheme.background,
                                        secondaryColor.copy(alpha = 0.12f)
                                    )
                                )
                            )
                        } else {
                            Modifier
                        }
                    )
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (showVideoSurface) {
                            Color.Black.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (isVideoCall) Icons.Default.Videocam else Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = primaryColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when (callState) {
                                    is CallState.Incoming -> stringResource(
                                        if (isVideoCall) R.string.incoming_video_call_label else R.string.incoming_call_label
                                    )
                                    is CallState.Outgoing -> stringResource(
                                        if (isVideoCall) R.string.outgoing_video_call_label else R.string.outgoing_call_label
                                    )
                                    is CallState.Connected -> stringResource(
                                        if (isVideoCall) R.string.connected_video_call_label else R.string.connected_call_label
                                    )
                                    CallState.Idle -> ""
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (showVideoSurface) Color.White else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(if (showVideoSurface) 10.dp else 22.dp))

                    Text(
                        text = peerName,
                        style = if (showVideoSurface) MaterialTheme.typography.titleLarge else MaterialTheme.typography.displaySmall,
                        color = if (showVideoSurface) Color.White else MaterialTheme.colorScheme.onBackground
                    )
                    if (!showVideoSurface) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            if (isE2eeEncrypted) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = stringResource(R.string.e2ee_badge_label),
                                    tint = primaryColor,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            Text(
                                text = stringResource(
                                    if (isE2eeEncrypted) R.string.e2ee_badge_label else R.string.status_direct_p2p
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isE2eeEncrypted) primaryColor else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else if (isE2eeEncrypted) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = Color.Black.copy(alpha = 0.5f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = stringResource(R.string.e2ee_badge_label),
                                    tint = primaryColor,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = stringResource(R.string.e2ee_badge_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White
                                )
                            }
                        }
                    }

                    if (callState is CallState.Connected) {
                        Spacer(modifier = Modifier.height(6.dp))
                        val mins = elapsedSeconds / 60
                        val secs = elapsedSeconds % 60
                        Text(
                            text = String.format(Locale.US, "%02d:%02d", mins, secs),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = com.example.ui.theme.JetBrainsMonoFontFamily
                            ),
                            color = primaryColor
                        )
                    }
                }

                if (!showVideoSurface) {
                    Box(
                        modifier = Modifier.size(240.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val baseRadius = size.minDimension * 0.27f
                            val maxRadius = size.minDimension * 0.48f

                            if (callState is CallState.Incoming || callState is CallState.Outgoing) {
                                val expand1 = baseRadius + (maxRadius - baseRadius) * ringWave
                                val alpha1 = (1f - ringWave) * 0.55f
                                drawCircle(
                                    color = primaryColor.copy(alpha = alpha1),
                                    radius = expand1,
                                    style = Stroke(width = 4.dp.toPx())
                                )
                                val wave2 = (ringWave + 0.5f) % 1f
                                val expand2 = baseRadius + (maxRadius - baseRadius) * wave2
                                val alpha2 = (1f - wave2) * 0.45f
                                drawCircle(
                                    color = secondaryColor.copy(alpha = alpha2),
                                    radius = expand2,
                                    style = Stroke(width = 3.dp.toPx())
                                )
                            } else {
                                val remoteRadius = baseRadius + (maxRadius - baseRadius) * animatedRemote
                                val localRadius = baseRadius + (maxRadius - baseRadius) * 0.72f * animatedLocal

                                drawCircle(
                                    color = secondaryColor.copy(alpha = 0.25f + animatedRemote * 0.45f),
                                    radius = remoteRadius,
                                    style = Stroke(width = 5.dp.toPx())
                                )
                                drawCircle(
                                    color = primaryColor.copy(alpha = 0.25f + animatedLocal * 0.55f),
                                    radius = localRadius,
                                    style = Stroke(width = 4.dp.toPx())
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(116.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = peerName.take(2).uppercase(),
                                style = MaterialTheme.typography.displaySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }

                if (callState is CallState.Incoming) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CallActionCircle(
                            icon = Icons.Default.CallEnd,
                            label = stringResource(R.string.decline_call),
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = Color.White,
                            onClick = onReject,
                            testTag = "decline_call_button"
                        )
                        CallActionCircle(
                            icon = if (isVideoCall) Icons.Default.Videocam else Icons.Default.PhoneInTalk,
                            label = stringResource(R.string.accept_call),
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            onClick = onAccept,
                            testTag = "accept_call_button"
                        )
                    }
                } else {
                    val connected = callState as? CallState.Connected
                    val isMuted = connected?.isMuted == true
                    val audioRoute = connected?.audioRoute ?: AudioRouteMode.AUTO
                    val isNsOn = connected?.isNoiseSuppressionEnabled ?: true
                    val isAecOn = connected?.isEchoCancelerEnabled ?: true

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (connected != null) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                CallDspChip(
                                    icon = Icons.Default.NoiseAware,
                                    label = stringResource(R.string.call_ns_label),
                                    active = isNsOn,
                                    onClick = onToggleNoiseSuppression,
                                    testTag = "ns_call_toggle"
                                )
                                CallDspChip(
                                    icon = Icons.Default.RecordVoiceOver,
                                    label = stringResource(R.string.call_aec_label),
                                    active = isAecOn,
                                    onClick = onToggleEchoCanceler,
                                    testTag = "aec_call_toggle"
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(28.dp),
                            color = if (showVideoSurface) Color.Black.copy(alpha = 0.52f) else Color.Transparent
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (connected != null) {
                                    CallToggleCircle(
                                        icon = if (isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                                        label = if (isMuted) stringResource(R.string.unmute_mic) else stringResource(R.string.mute_mic),
                                        active = isMuted,
                                        onClick = onToggleMute,
                                        testTag = "mute_call_button"
                                    )
                                    CallToggleCircle(
                                        icon = if (isCameraOn) Icons.Default.Videocam else Icons.Default.VideocamOff,
                                        label = if (isCameraOn) stringResource(R.string.camera_on_label) else stringResource(R.string.camera_off_label),
                                        active = isCameraOn,
                                        onClick = onToggleCamera,
                                        testTag = "camera_call_button"
                                    )
                                }
                                CallActionCircle(
                                    icon = Icons.Default.CallEnd,
                                    label = stringResource(R.string.end_call),
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = Color.White,
                                    onClick = onEndCall,
                                    testTag = "end_call_button"
                                )
                                if (connected != null) {
                                    val (routeIcon, routeLabel, routeActive) = when (audioRoute) {
                                        AudioRouteMode.BLUETOOTH -> Triple(
                                            Icons.Default.BluetoothAudio,
                                            stringResource(R.string.call_route_bluetooth),
                                            true
                                        )
                                        AudioRouteMode.SPEAKER -> Triple(
                                            Icons.AutoMirrored.Filled.VolumeUp,
                                            stringResource(R.string.speaker_on),
                                            true
                                        )
                                        AudioRouteMode.EARPIECE -> Triple(
                                            Icons.Default.PhoneInTalk,
                                            stringResource(R.string.speaker_off),
                                            false
                                        )
                                        AudioRouteMode.AUTO -> Triple(
                                            Icons.AutoMirrored.Filled.VolumeUp,
                                            stringResource(R.string.call_route_auto),
                                            false
                                        )
                                    }
                                    CallToggleCircle(
                                        icon = routeIcon,
                                        label = routeLabel,
                                        active = routeActive,
                                        onClick = onCycleAudioRoute,
                                        testTag = "speaker_call_button"
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CallDspChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (active) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        },
        border = BorderStroke(
            1.dp,
            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .minimumInteractiveComponentSize()
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private class CameraSessionHolder {
    var provider: ProcessCameraProvider? = null
    @Volatile
    var disposed: Boolean = false
}

@Composable
private fun LocalCameraPipPreview(
    onSendVideoFrame: (ByteArray) -> Unit,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    val sessionHolder = remember { CameraSessionHolder() }

    DisposableEffect(Unit) {
        onDispose {
            sessionHolder.disposed = true
            runCatching { sessionHolder.provider?.unbindAll() }
            sessionHolder.provider = null
            executor.shutdown()
        }
    }

    AndroidView(
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
            val providerFuture = ProcessCameraProvider.getInstance(ctx)
            providerFuture.addListener({
                if (sessionHolder.disposed) return@addListener
                runCatching {
                    val provider = providerFuture.get()
                    if (sessionHolder.disposed) return@runCatching
                    sessionHolder.provider = provider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    @Suppress("DEPRECATION")
                    val analysis = ImageAnalysis.Builder()
                        .setTargetResolution(Size(320, 240))
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    var lastSentAt = 0L
                    analysis.setAnalyzer(executor) { imageProxy ->
                        try {
                            if (sessionHolder.disposed) return@setAnalyzer
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastSentAt < 110L) return@setAnalyzer
                            lastSentAt = now

                            val rawBitmap = imageProxy.toBitmap()
                            val rotation = imageProxy.imageInfo.rotationDegrees.toFloat()
                            val rotated = if (rotation != 0f) {
                                val matrix = Matrix().apply { postRotate(rotation) }
                                Bitmap.createBitmap(
                                    rawBitmap,
                                    0,
                                    0,
                                    rawBitmap.width,
                                    rawBitmap.height,
                                    matrix,
                                    true
                                ).also { if (it !== rawBitmap) rawBitmap.recycle() }
                            } else {
                                rawBitmap
                            }

                            val scale = minOf(240f / rotated.width, 320f / rotated.height, 1f)
                            val targetW = (rotated.width * scale).toInt().coerceAtLeast(64)
                            val targetH = (rotated.height * scale).toInt().coerceAtLeast(64)
                            val scaled = Bitmap.createScaledBitmap(rotated, targetW, targetH, true)
                            if (scaled !== rotated) rotated.recycle()

                            val baos = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, 40, baos)
                            var bytes = baos.toByteArray()
                            if (bytes.size > 18_000) {
                                baos.reset()
                                scaled.compress(Bitmap.CompressFormat.JPEG, 25, baos)
                                bytes = baos.toByteArray()
                            }
                            scaled.recycle()

                            if (bytes.size in 65..40_000) {
                                onSendVideoFrame(bytes)
                            }
                        } catch (t: Throwable) {
                            android.util.Log.w("CallOverlay", "Video frame analyze error: ${t.message}")
                        } finally {
                            imageProxy.close()
                        }
                    }

                    provider.unbindAll()
                    val selector = if (provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)) {
                        CameraSelector.DEFAULT_FRONT_CAMERA
                    } else {
                        CameraSelector.DEFAULT_BACK_CAMERA
                    }
                    provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                }.onFailure { err ->
                    android.util.Log.e("CallOverlay", "CameraX bind failed: ${err.message}", err)
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        },
        modifier = modifier
    )
}

@Composable
private fun CallActionCircle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
    testTag: String
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledIconButton(
            onClick = onClick,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = containerColor,
                contentColor = contentColor
            ),
            modifier = Modifier
                .size(64.dp)
                .testTag(testTag)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(28.dp)
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun CallToggleCircle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledTonalIconButton(
            onClick = onClick,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = if (active) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
                contentColor = if (active) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            ),
            modifier = Modifier
                .size(56.dp)
                .testTag(testTag)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(24.dp)
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
