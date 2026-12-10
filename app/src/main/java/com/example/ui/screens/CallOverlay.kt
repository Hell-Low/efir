package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.CallState
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun CallOverlay(
    callState: CallState,
    onAccept: () -> Unit,
    onReject: () -> Unit,
    onEndCall: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit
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
    val peerHost: String
    val localLevel: Float
    val remoteLevel: Float

    when (callState) {
        is CallState.Incoming -> {
            peerName = callState.peerName
            peerHost = callState.peerHost
            localLevel = 0f
            remoteLevel = 0.2f
        }
        is CallState.Outgoing -> {
            peerName = callState.peerName
            peerHost = callState.peerHost
            localLevel = 0.15f
            remoteLevel = 0f
        }
        is CallState.Connected -> {
            peerName = callState.peerName
            peerHost = callState.peerHost
            localLevel = callState.localAudioLevel
            remoteLevel = callState.remoteAudioLevel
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

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            primaryColor.copy(alpha = 0.16f),
                            MaterialTheme.colorScheme.background,
                            secondaryColor.copy(alpha = 0.12f)
                        )
                    )
                )
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = primaryColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when (callState) {
                                is CallState.Incoming -> stringResource(R.string.incoming_call_label)
                                is CallState.Outgoing -> stringResource(R.string.outgoing_call_label)
                                is CallState.Connected -> stringResource(R.string.connected_call_label)
                                CallState.Idle -> ""
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                Text(
                    text = peerName,
                    style = MaterialTheme.typography.displaySmall
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.status_direct_p2p),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (callState is CallState.Connected) {
                    Spacer(modifier = Modifier.height(10.dp))
                    val mins = elapsedSeconds / 60
                    val secs = elapsedSeconds % 60
                    Text(
                        text = String.format(Locale.US, "%02d:%02d", mins, secs),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontFamily = com.example.ui.theme.JetBrainsMonoFontFamily
                        ),
                        color = primaryColor
                    )
                }
            }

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
                        icon = Icons.Default.PhoneInTalk,
                        label = stringResource(R.string.accept_call),
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        onClick = onAccept,
                        testTag = "accept_call_button"
                    )
                }
            } else {
                val isMuted = (callState as? CallState.Connected)?.isMuted == true
                val isSpeakerOn = (callState as? CallState.Connected)?.isSpeakerOn == true

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (callState is CallState.Connected) {
                        CallToggleCircle(
                            icon = if (isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                            label = if (isMuted) stringResource(R.string.unmute_mic) else stringResource(R.string.mute_mic),
                            active = isMuted,
                            onClick = onToggleMute,
                            testTag = "mute_call_button"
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
                    if (callState is CallState.Connected) {
                        CallToggleCircle(
                            icon = Icons.AutoMirrored.Filled.VolumeUp,
                            label = if (isSpeakerOn) stringResource(R.string.speaker_on) else stringResource(R.string.speaker_off),
                            active = isSpeakerOn,
                            onClick = onToggleSpeaker,
                            testTag = "speaker_call_button"
                        )
                    }
                }
            }
        }
    }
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
                .size(68.dp)
                .testTag(testTag)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(30.dp)
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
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
                .size(60.dp)
                .testTag(testTag)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
