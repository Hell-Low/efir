package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.widget.ImageView
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.R
import com.example.audio.VoiceNoteRecorder
import com.example.model.ChatMessage
import com.example.model.GroupRoom
import com.example.model.MessageMediaType
import com.example.model.PeerConnectionState
import com.example.model.PeerNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal sealed interface ChatTimelineItem {
    val itemKey: String

    data class DateHeader(
        val dayKey: String,
        val timestamp: Long
    ) : ChatTimelineItem {
        override val itemKey: String = "date_$dayKey"
    }

    data class MessageItem(
        val message: ChatMessage
    ) : ChatTimelineItem {
        override val itemKey: String = message.id
    }
}

internal fun buildChatTimelineItems(
    messages: List<ChatMessage>,
    timeZone: TimeZone = TimeZone.getDefault()
): List<ChatTimelineItem> {
    if (messages.isEmpty()) return emptyList()
    val cal = Calendar.getInstance(timeZone)
    var lastDayKey: String? = null
    return buildList(messages.size + 4) {
        for (msg in messages) {
            cal.timeInMillis = msg.timestamp
            val dayKey = "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}"
            if (dayKey != lastDayKey) {
                add(ChatTimelineItem.DateHeader(dayKey = dayKey, timestamp = msg.timestamp))
                lastDayKey = dayKey
            }
            add(ChatTimelineItem.MessageItem(msg))
        }
    }
}

internal fun formatChatDateLabel(
    timestamp: Long,
    nowMs: Long = System.currentTimeMillis(),
    todayLabel: String = "Сегодня",
    yesterdayLabel: String = "Вчера",
    timeZone: TimeZone = TimeZone.getDefault()
): String {
    val msgCal = Calendar.getInstance(timeZone).apply { timeInMillis = timestamp }
    val nowCal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMs }
    val msgYear = msgCal.get(Calendar.YEAR)
    val msgDay = msgCal.get(Calendar.DAY_OF_YEAR)
    val nowYear = nowCal.get(Calendar.YEAR)
    val nowDay = nowCal.get(Calendar.DAY_OF_YEAR)

    if (msgYear == nowYear && msgDay == nowDay) return todayLabel

    val yestCal = Calendar.getInstance(timeZone).apply {
        timeInMillis = nowMs
        add(Calendar.DAY_OF_YEAR, -1)
    }
    if (msgYear == yestCal.get(Calendar.YEAR) && msgDay == yestCal.get(Calendar.DAY_OF_YEAR)) {
        return yesterdayLabel
    }

    val pattern = if (msgYear == nowYear) "d MMMM" else "d MMM yyyy"
    return SimpleDateFormat(pattern, Locale.forLanguageTag("ru")).apply {
        this.timeZone = timeZone
    }.format(Date(timestamp))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    peer: PeerNode?,
    group: GroupRoom?,
    messages: List<ChatMessage>,
    onBack: () -> Unit,
    onSendMessage: (String) -> Unit,
    onPickMedia: () -> Unit,
    onPickDocument: () -> Unit,
    onSendVoiceNote: (file: File, durationMs: Long) -> Unit,
    onRequestMicPermission: (() -> Unit) -> Unit,
    onOpenFile: (ChatMessage) -> Unit,
    onTypingChanged: (Boolean) -> Unit,
    onStartVoiceCall: () -> Unit,
    onStartVideoCall: () -> Unit,
    onShowMessage: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val clipboardManager = LocalClipboardManager.current
    val coroutineScope = rememberCoroutineScope()
    val copiedToastText = stringResource(R.string.message_copied_toast)
    val todayLabel = stringResource(R.string.chat_date_today)
    val yesterdayLabel = stringResource(R.string.chat_date_yesterday)

    val isGroupChat = group != null
    var draft by remember { mutableStateOf("") }
    var previewMediaMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var showSafetyDialog by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val timelineItems = remember(messages) { buildChatTimelineItems(messages) }
    val showScrollToBottom by remember {
        derivedStateOf { listState.canScrollForward }
    }

    val voiceRecorder = remember(context) { VoiceNoteRecorder(context) }
    var isRecordingVoice by remember { mutableStateOf(false) }
    var recordingElapsedMs by remember { mutableLongStateOf(0L) }
    var recordingAmplitude by remember { mutableFloatStateOf(0f) }

    var playingAudioId by remember { mutableStateOf<String?>(null) }
    var audioProgress by remember { mutableFloatStateOf(0f) }
    var activeMediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    fun stopAudioPlayback() {
        runCatching { activeMediaPlayer?.stop() }
        runCatching { activeMediaPlayer?.release() }
        activeMediaPlayer = null
        playingAudioId = null
        audioProgress = 0f
    }

    fun togglePlayVoiceMessage(message: ChatMessage) {
        val path = message.mediaLocalPath ?: return
        if (playingAudioId == message.id) {
            stopAudioPlayback()
            return
        }
        stopAudioPlayback()
        var player: MediaPlayer? = null
        runCatching {
            val mp = MediaPlayer()
            player = mp
            mp.setDataSource(path)
            mp.prepare()
            mp.setOnCompletionListener {
                playingAudioId = null
                audioProgress = 0f
                runCatching { mp.release() }
                if (activeMediaPlayer === mp) {
                    activeMediaPlayer = null
                }
            }
            mp.start()
            activeMediaPlayer = mp
            playingAudioId = message.id
            audioProgress = 0f
        }.onFailure {
            runCatching { player?.release() }
        }
    }

    LaunchedEffect(playingAudioId) {
        while (playingAudioId != null) {
            val mp = activeMediaPlayer
            if (mp != null) {
                runCatching {
                    if (mp.isPlaying && mp.duration > 0) {
                        audioProgress = (mp.currentPosition.toFloat() / mp.duration.toFloat()).coerceIn(0f, 1f)
                    }
                }
            }
            delay(120L)
        }
    }

    LaunchedEffect(isRecordingVoice) {
        while (isRecordingVoice) {
            recordingElapsedMs = voiceRecorder.elapsedMs()
            recordingAmplitude = voiceRecorder.pollAmplitude()
            delay(100L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (voiceRecorder.isRecording) {
                voiceRecorder.cancel()
            }
            stopAudioPlayback()
        }
    }

    LaunchedEffect(timelineItems.size) {
        if (timelineItems.isNotEmpty()) {
            listState.animateScrollToItem(timelineItems.lastIndex)
        }
    }

    LaunchedEffect(draft) {
        if (!isGroupChat && draft.isNotEmpty()) {
            onTypingChanged(true)
            delay(2000L)
            onTypingChanged(false)
        } else if (!isGroupChat) {
            onTypingChanged(false)
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back_cd)
                        )
                    }
                },
                title = {
                    val canInspectE2ee = !isGroupChat && peer?.isE2eeActive == true && peer.safetyFingerprint.isNotBlank()
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = if (canInspectE2ee) {
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showSafetyDialog = true }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                                .testTag("chat_e2ee_header")
                        } else {
                            Modifier
                        }
                    ) {
                        val headerTitle = group?.name ?: peer?.displayName ?: "Узел"
                        val initials = headerTitle.take(2).uppercase()
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isGroupChat) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.primaryContainer
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isGroupChat) {
                                Icon(
                                    imageVector = Icons.Default.Group,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                Text(
                                    text = initials,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = headerTitle,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val pingSuffix = if (peer?.pingMs != null && peer.connectionState == PeerConnectionState.CONNECTED) {
                                " · ${peer.pingMs} мс"
                            } else {
                                ""
                            }
                            val subtitle = when {
                                group != null -> stringResource(R.string.group_members_count, group.memberIds.size)
                                peer?.isTyping == true -> stringResource(R.string.typing_indicator)
                                peer != null && peer.hops > 1 && peer.isE2eeActive ->
                                    "E2EE · ${stringResource(R.string.status_mesh_hops, peer.hops)}"
                                peer?.isE2eeActive == true && peer.connectionState == PeerConnectionState.CONNECTED ->
                                    "${stringResource(R.string.e2ee_active_status)}$pingSuffix"
                                peer?.connectionState == PeerConnectionState.CONNECTED ->
                                    "${stringResource(R.string.status_connected)}$pingSuffix"
                                peer?.connectionState == PeerConnectionState.CONNECTING ->
                                    stringResource(R.string.status_connecting)
                                peer != null -> stringResource(R.string.status_direct_p2p)
                                else -> stringResource(R.string.peer_disconnected)
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                if (!isGroupChat && peer?.isE2eeActive == true) {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = stringResource(R.string.e2ee_badge_label),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(12.dp)
                                    )
                                }
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (peer?.isTyping == true || peer?.connectionState == PeerConnectionState.CONNECTED) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                },
                actions = {
                    if (!isGroupChat) {
                        FilledTonalIconButton(
                            onClick = onStartVideoCall,
                            enabled = peer != null,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("video_call_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Videocam,
                                contentDescription = stringResource(R.string.video_call_cd)
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        FilledTonalIconButton(
                            onClick = onStartVoiceCall,
                            enabled = peer != null,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("voice_call_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Call,
                                contentDescription = stringResource(R.string.call_cd)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .navigationBarsPadding()
            ) {
                if (isRecordingVoice) {
                    val secs = (recordingElapsedMs / 1000L).toInt()
                    val timeLabel = String.format(Locale.US, "%02d:%02d", secs / 60, secs % 60)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        IconButton(
                            onClick = {
                                voiceRecorder.cancel()
                                isRecordingVoice = false
                                recordingElapsedMs = 0L
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("cancel_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = stringResource(R.string.cancel_voice_cd),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                            modifier = Modifier.weight(1f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size((10f + recordingAmplitude * 6f).dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.error)
                                )
                                Text(
                                    text = "Запись · $timeLabel",
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontFamily = com.example.ui.theme.JetBrainsMonoFontFamily
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        FilledIconButton(
                            onClick = {
                                isRecordingVoice = false
                                val recorded = voiceRecorder.stopAndFinish()
                                recordingElapsedMs = 0L
                                if (recorded != null) {
                                    onSendVoiceNote(recorded.file, recorded.durationMs)
                                }
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("send_voice_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = stringResource(R.string.send_voice_cd)
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilledTonalIconButton(
                            onClick = onPickMedia,
                            modifier = Modifier
                                .size(46.dp)
                                .testTag("attach_media_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.AddPhotoAlternate,
                                contentDescription = stringResource(R.string.attach_media_cd)
                            )
                        }

                        IconButton(
                            onClick = onPickDocument,
                            modifier = Modifier
                                .size(46.dp)
                                .testTag("attach_file_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.AttachFile,
                                contentDescription = stringResource(R.string.attach_file_cd)
                            )
                        }

                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.chat_input_placeholder),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            maxLines = 4,
                            shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
                            ),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(
                                onSend = {
                                    if (draft.isNotBlank()) {
                                        onSendMessage(draft)
                                        draft = ""
                                    }
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("chat_message_input")
                        )

                        if (draft.isNotBlank()) {
                            FilledIconButton(
                                onClick = {
                                    onSendMessage(draft)
                                    draft = ""
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("send_message_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = stringResource(R.string.send_message)
                                )
                            }
                        } else {
                            FilledTonalIconButton(
                                onClick = {
                                    onRequestMicPermission {
                                        if (voiceRecorder.startRecording()) {
                                            recordingElapsedMs = 0L
                                            isRecordingVoice = true
                                        }
                                    }
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("record_voice_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Mic,
                                    contentDescription = stringResource(R.string.record_voice_cd)
                                )
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.Center
        ) {
            if (messages.isEmpty()) {
                EmptyChatBanner(
                    isE2eeActive = peer?.isE2eeActive == true,
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .padding(24.dp)
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 720.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(timelineItems, key = { it.itemKey }) { item ->
                        when (item) {
                            is ChatTimelineItem.DateHeader -> {
                                DateSeparatorPill(
                                    label = formatChatDateLabel(
                                        timestamp = item.timestamp,
                                        todayLabel = todayLabel,
                                        yesterdayLabel = yesterdayLabel
                                    )
                                )
                            }
                            is ChatTimelineItem.MessageItem -> {
                                val msg = item.message
                                MessageBubble(
                                    message = msg,
                                    showSenderName = isGroupChat && !msg.isFromMe,
                                    isAudioPlaying = playingAudioId == msg.id,
                                    audioProgress = if (playingAudioId == msg.id) audioProgress else 0f,
                                    onOpenMedia = { previewMediaMessage = msg },
                                    onToggleAudio = { togglePlayVoiceMessage(msg) },
                                    onOpenFile = { onOpenFile(msg) },
                                    onLongPress = {
                                        val copyContent = msg.text.ifBlank { msg.mediaFileName.orEmpty() }.trim()
                                        if (copyContent.isNotEmpty()) {
                                            clipboardManager.setText(AnnotatedString(copyContent))
                                            onShowMessage(copiedToastText)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = showScrollToBottom,
                    enter = fadeIn() + scaleIn(),
                    exit = fadeOut() + scaleOut(),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 14.dp)
                ) {
                    SmallFloatingActionButton(
                        onClick = {
                            if (timelineItems.isNotEmpty()) {
                                coroutineScope.launch {
                                    listState.animateScrollToItem(timelineItems.lastIndex)
                                }
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.surface,
                        contentColor = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("chat_scroll_bottom_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.scroll_to_bottom_cd)
                        )
                    }
                }
            }
        }
    }

    val mediaToPreview = previewMediaMessage
    if (mediaToPreview != null && !mediaToPreview.mediaLocalPath.isNullOrBlank()) {
        MediaViewerDialog(
            message = mediaToPreview,
            onDismiss = { previewMediaMessage = null }
        )
    }

    if (showSafetyDialog && peer != null && peer.safetyFingerprint.isNotBlank()) {
        AlertDialog(
            onDismissRequest = { showSafetyDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Default.VerifiedUser,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            },
            title = { Text(stringResource(R.string.e2ee_safety_title)) },
            text = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.e2ee_safety_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.e2ee_safety_code_label),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                            )
                            Text(
                                text = peer.safetyFingerprint,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontFamily = com.example.ui.theme.JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSafetyDialog = false }) {
                    Text(stringResource(R.string.changelog_close))
                }
            }
        )
    }
}

@Composable
private fun EmptyChatBanner(
    isE2eeActive: Boolean,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isE2eeActive) Icons.Default.Lock else Icons.Default.LockOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
            Text(
                text = stringResource(R.string.empty_chat_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = stringResource(R.string.empty_chat_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun DateSeparatorPill(label: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }
    }
}

private val sharedTimeFormatter = ThreadLocal.withInitial {
    SimpleDateFormat("HH:mm", Locale.getDefault())
}

internal fun formatTimeHHmm(timestamp: Long): String {
    return sharedTimeFormatter.get()?.format(Date(timestamp)).orEmpty()
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: ChatMessage,
    showSenderName: Boolean,
    isAudioPlaying: Boolean,
    audioProgress: Float,
    onOpenMedia: () -> Unit,
    onToggleAudio: () -> Unit,
    onOpenFile: () -> Unit,
    onLongPress: () -> Unit
) {
    val formattedTime = remember(message.timestamp) {
        formatTimeHHmm(message.timestamp)
    }
    val bubbleShape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (message.isFromMe) 18.dp else 4.dp,
        bottomEnd = if (message.isFromMe) 4.dp else 18.dp
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (message.isFromMe) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = bubbleShape,
            color = if (message.isFromMe) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
            modifier = Modifier
                .widthIn(max = 310.dp)
                .clip(bubbleShape)
                .combinedClickable(
                    onClick = {},
                    onLongClick = onLongPress
                )
        ) {
            Column(
                modifier = Modifier.padding(
                    horizontal = if (message.mediaType == MessageMediaType.TEXT) 14.dp else 10.dp,
                    vertical = if (message.mediaType == MessageMediaType.TEXT) 9.dp else 8.dp
                )
            ) {
                if (showSenderName && message.senderName.isNotBlank()) {
                    Text(
                        text = message.senderName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }

                when (message.mediaType) {
                    MessageMediaType.AUDIO -> {
                        VoiceMessageCard(
                            message = message,
                            isPlaying = isAudioPlaying,
                            progress = audioProgress,
                            onTogglePlay = onToggleAudio
                        )
                    }
                    MessageMediaType.FILE -> {
                        FileAttachmentCard(
                            message = message,
                            onClick = onOpenFile
                        )
                    }
                    MessageMediaType.IMAGE, MessageMediaType.GIF, MessageMediaType.VIDEO -> {
                        if (!message.mediaLocalPath.isNullOrBlank()) {
                            MediaAttachmentPreview(
                                message = message,
                                onClick = onOpenMedia
                            )
                        }
                    }
                    MessageMediaType.TEXT -> {}
                }

                if (message.mediaType != MessageMediaType.TEXT && message.text.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                }

                if (message.text.isNotBlank()) {
                    Text(
                        text = message.text,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (message.isFromMe) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = if (message.mediaType != MessageMediaType.TEXT) {
                            Modifier.padding(horizontal = 4.dp)
                        } else {
                            Modifier
                        }
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(horizontal = if (message.mediaType != MessageMediaType.TEXT) 4.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = formattedTime,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (message.isFromMe) {
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    if (message.isFromMe) {
                        Icon(
                            imageVector = if (message.delivered) Icons.Default.DoneAll else Icons.Default.Done,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                            tint = if (message.delivered) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.65f)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceMessageCard(
    message: ChatMessage,
    isPlaying: Boolean,
    progress: Float,
    onTogglePlay: () -> Unit
) {
    val totalSecs = ((message.mediaDurationMs / 1000L).toInt()).coerceAtLeast(1)
    val durationLabel = String.format(Locale.US, "%02d:%02d", totalSecs / 60, totalSecs % 60)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .testTag("voice_bubble_${message.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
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
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.GraphicEq,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "${stringResource(R.string.voice_message_label)} · $durationLabel",
                    style = MaterialTheme.typography.labelMedium
                )
            }
            LinearProgressIndicator(
                progress = { if (isPlaying) progress else 0f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(4.dp))
            )
        }
    }
}

@Composable
private fun FileAttachmentCard(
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
private fun MediaAttachmentPreview(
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
private fun AnimatedGifView(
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
            Box(
                modifier = modifier.background(Color.Black.copy(alpha = 0.2f))
            )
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
private fun MediaViewerDialog(
    message: ChatMessage,
    onDismiss: () -> Unit
) {
    val file = remember(message.mediaLocalPath) { File(message.mediaLocalPath.orEmpty()) }
    val context = LocalContext.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.94f)),
            contentAlignment = Alignment.Center
        ) {
            when (message.mediaType) {
                MessageMediaType.IMAGE -> {
                    AsyncImage(
                        model = file,
                        contentDescription = stringResource(R.string.media_image_label),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                MessageMediaType.GIF -> {
                    AnimatedGifView(
                        file = file,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 240.dp, max = 560.dp)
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

            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.6f))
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
