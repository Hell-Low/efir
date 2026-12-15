package com.example.ui.screens

import android.media.MediaPlayer
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.example.R
import com.example.audio.VoiceNoteRecorder
import com.example.model.ChatMessage
import com.example.model.GroupRoom
import com.example.model.MessageMediaType
import com.example.model.PeerConnectionState
import com.example.model.PeerNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal enum class ChatAttachmentFilter {
    ALL,
    MEDIA,
    VOICE,
    FILES
}

internal fun filterChatMessages(
    messages: List<ChatMessage>,
    query: String,
    filter: ChatAttachmentFilter
): List<ChatMessage> {
    val needle = query.trim().lowercase()
    return messages.filter { msg ->
        val matchesFilter = when (filter) {
            ChatAttachmentFilter.ALL -> true
            ChatAttachmentFilter.MEDIA -> msg.mediaType == MessageMediaType.IMAGE ||
                msg.mediaType == MessageMediaType.GIF ||
                msg.mediaType == MessageMediaType.VIDEO
            ChatAttachmentFilter.VOICE -> msg.mediaType == MessageMediaType.AUDIO
            ChatAttachmentFilter.FILES -> msg.mediaType == MessageMediaType.FILE
        }
        val matchesQuery = if (needle.isEmpty()) {
            true
        } else {
            msg.text.lowercase().contains(needle) ||
                msg.mediaFileName?.lowercase()?.contains(needle) == true ||
                msg.senderName.lowercase().contains(needle) ||
                msg.replyToPreview?.lowercase()?.contains(needle) == true
        }
        matchesFilter && matchesQuery
    }
}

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

private val sharedTimeFormatter = ThreadLocal.withInitial {
    SimpleDateFormat("HH:mm", Locale.getDefault())
}

internal fun formatTimeHHmm(timestamp: Long): String {
    return sharedTimeFormatter.get()?.format(Date(timestamp)).orEmpty()
}

private val QUICK_REACTIONS = listOf("👍", "❤️", "😂", "🔥", "👀", "🎉")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    localNodeId: String = "",
    peer: PeerNode?,
    group: GroupRoom?,
    messages: List<ChatMessage>,
    pinnedMessageId: String? = null,
    disappearingTtlSeconds: Long = 0L,
    onBack: () -> Unit,
    onSendMessage: (text: String, replyTo: ChatMessage?) -> Unit,
    onEditMessage: (messageId: String, newText: String) -> Unit = { _, _ -> },
    onDeleteMessage: (messageId: String) -> Unit = {},
    onToggleReaction: (messageId: String, emoji: String) -> Unit = { _, _ -> },
    onTogglePinMessage: (messageId: String) -> Unit = {},
    onSetDisappearingTimer: (Long) -> Unit = {},
    onClearChat: () -> Unit = {},
    onPickMedia: (replyTo: ChatMessage?) -> Unit,
    onPickDocument: (replyTo: ChatMessage?) -> Unit,
    onSendVoiceNote: (file: File, durationMs: Long, replyTo: ChatMessage?) -> Unit,
    onRequestMicPermission: (() -> Unit) -> Unit,
    onOpenFile: (ChatMessage) -> Unit,
    onSaveMedia: (ChatMessage) -> Unit = {},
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
    val isPeerConnected = isGroupChat || peer?.connectionState == PeerConnectionState.CONNECTED

    var draft by remember { mutableStateOf("") }
    var replyingToMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var selectedActionMessage by remember { mutableStateOf<ChatMessage?>(null) }

    var showSearchBar by rememberSaveable { mutableStateOf(false) }
    var inChatQuery by rememberSaveable { mutableStateOf("") }
    var attachmentFilter by rememberSaveable { mutableStateOf(ChatAttachmentFilter.ALL) }

    var showOverflowMenu by remember { mutableStateOf(false) }
    var showTimerDialog by remember { mutableStateOf(false) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var previewMediaMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var showSafetyDialog by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    val visibleMessages = remember(messages, inChatQuery, attachmentFilter, showSearchBar) {
        if (!showSearchBar && inChatQuery.isEmpty() && attachmentFilter == ChatAttachmentFilter.ALL) {
            messages
        } else {
            filterChatMessages(messages, inChatQuery, attachmentFilter)
        }
    }
    val timelineItems = remember(visibleMessages) { buildChatTimelineItems(visibleMessages) }
    val pinnedMessage = remember(messages, pinnedMessageId) {
        pinnedMessageId?.let { pid -> messages.firstOrNull { it.id == pid } }
    }
    val showScrollToBottom by remember {
        derivedStateOf { listState.canScrollForward }
    }

    val voiceRecorder = remember(context) { VoiceNoteRecorder(context) }
    var isRecordingVoice by remember { mutableStateOf(false) }
    var recordingElapsedMs by remember { mutableLongStateOf(0L) }
    var recordingAmplitude by remember { mutableFloatStateOf(0f) }

    var playingAudioId by remember { mutableStateOf<String?>(null) }
    var audioProgress by remember { mutableFloatStateOf(0f) }
    var voiceSpeed by remember { mutableFloatStateOf(1f) }
    var activeMediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    fun applyPlaybackSpeed(mp: MediaPlayer, speed: Float) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val params = mp.playbackParams
                params.speed = speed
                mp.playbackParams = params
            }
        }
    }

    fun stopAudioPlayback() {
        runCatching { activeMediaPlayer?.stop() }
        runCatching { activeMediaPlayer?.release() }
        activeMediaPlayer = null
        playingAudioId = null
        audioProgress = 0f
    }

    fun togglePlayVoiceMessage(message: ChatMessage, seekFraction: Float? = null) {
        val path = message.mediaLocalPath ?: return
        if (playingAudioId == message.id && seekFraction == null) {
            stopAudioPlayback()
            return
        }
        val existingMp = activeMediaPlayer
        if (playingAudioId == message.id && existingMp != null && seekFraction != null) {
            runCatching {
                val targetMs = (existingMp.duration * seekFraction).toInt().coerceAtLeast(0)
                existingMp.seekTo(targetMs)
                audioProgress = seekFraction
            }
            return
        }
        stopAudioPlayback()
        var player: MediaPlayer? = null
        runCatching {
            val mp = MediaPlayer()
            player = mp
            mp.setDataSource(path)
            mp.prepare()
            if (seekFraction != null && mp.duration > 0) {
                mp.seekTo((mp.duration * seekFraction).toInt())
            }
            applyPlaybackSpeed(mp, voiceSpeed)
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
            audioProgress = seekFraction ?: 0f
        }.onFailure {
            runCatching { player?.release() }
        }
    }

    fun cycleVoiceSpeed() {
        voiceSpeed = when {
            voiceSpeed < 1.3f -> 1.5f
            voiceSpeed < 1.8f -> 2.0f
            else -> 1.0f
        }
        activeMediaPlayer?.let { mp ->
            if (runCatching { mp.isPlaying }.getOrDefault(false)) {
                applyPlaybackSpeed(mp, voiceSpeed)
            }
        }
    }

    fun scrollToMessage(messageId: String) {
        val idx = timelineItems.indexOfFirst {
            it is ChatTimelineItem.MessageItem && it.message.id == messageId
        }
        if (idx >= 0) {
            coroutineScope.launch {
                listState.animateScrollToItem(idx)
            }
        }
    }

    fun submitDraft() {
        val text = draft
        if (text.isBlank()) return
        val editTarget = editingMessage
        if (editTarget != null) {
            onEditMessage(editTarget.id, text)
            editingMessage = null
        } else {
            onSendMessage(text, replyingToMessage)
            replyingToMessage = null
        }
        draft = ""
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
            delay(100L)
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
        if (timelineItems.isNotEmpty() && !showSearchBar) {
            listState.animateScrollToItem(timelineItems.lastIndex)
        }
    }

    LaunchedEffect(draft) {
        if (!isGroupChat && draft.isNotEmpty() && editingMessage == null) {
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = headerTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (disappearingTtlSeconds > 0L) {
                                    Icon(
                                        imageVector = Icons.Default.Timer,
                                        contentDescription = stringResource(R.string.disappearing_timer_title),
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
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
                        Spacer(modifier = Modifier.width(2.dp))
                        FilledTonalIconButton(
                            onClick = onStartVoiceCall,
                            enabled = peer != null,
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("voice_call_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Call,
                                contentDescription = stringResource(R.string.call_cd)
                            )
                        }
                    }
                    Box {
                        IconButton(
                            onClick = { showOverflowMenu = true },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("chat_more_menu_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.chat_menu_cd)
                            )
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (showSearchBar) stringResource(R.string.chat_hide_search)
                                        else stringResource(R.string.chat_search_action)
                                    )
                                },
                                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showSearchBar = !showSearchBar
                                    if (!showSearchBar) {
                                        inChatQuery = ""
                                        attachmentFilter = ChatAttachmentFilter.ALL
                                    }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.disappearing_timer_menu)) },
                                leadingIcon = { Icon(Icons.Default.Timer, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    showTimerDialog = true
                                }
                            )
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = stringResource(R.string.clear_chat_history_action),
                                        color = MaterialTheme.colorScheme.error
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.DeleteSweep,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                },
                                onClick = {
                                    showOverflowMenu = false
                                    showClearConfirmDialog = true
                                }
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
                Column(modifier = Modifier.fillMaxWidth()) {
                    val activeEdit = editingMessage
                    val activeReply = replyingToMessage
                    if (activeEdit != null) {
                        ComposerContextStrip(
                            title = stringResource(R.string.editing_message_banner),
                            preview = activeEdit.text,
                            isEdit = true,
                            onCancel = {
                                editingMessage = null
                                draft = ""
                            }
                        )
                    } else if (activeReply != null) {
                        val targetName = if (activeReply.isFromMe) {
                            stringResource(R.string.reply_self_label)
                        } else {
                            activeReply.senderName
                        }
                        val preview = activeReply.text.ifBlank {
                            activeReply.mediaFileName ?: stringResource(R.string.voice_message_label)
                        }
                        ComposerContextStrip(
                            title = stringResource(R.string.replying_to_label, targetName),
                            preview = preview,
                            isEdit = false,
                            onCancel = { replyingToMessage = null }
                        )
                    }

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
                                        onSendVoiceNote(recorded.file, recorded.durationMs, replyingToMessage)
                                        replyingToMessage = null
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
                                onClick = { onPickMedia(replyingToMessage) },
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
                                onClick = { onPickDocument(replyingToMessage) },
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
                                keyboardActions = KeyboardActions(onSend = { submitDraft() }),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("chat_message_input")
                            )

                            if (draft.isNotBlank()) {
                                FilledIconButton(
                                    onClick = { submitDraft() },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("send_message_button")
                                ) {
                                    Icon(
                                        imageVector = if (editingMessage != null) Icons.Default.Done else Icons.AutoMirrored.Filled.Send,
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
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            AnimatedVisibility(visible = showSearchBar) {
                InChatSearchAndFilterBar(
                    query = inChatQuery,
                    onQueryChange = { inChatQuery = it },
                    activeFilter = attachmentFilter,
                    onFilterSelected = { attachmentFilter = it }
                )
            }

            if (pinnedMessage != null) {
                PinnedMessageBanner(
                    message = pinnedMessage,
                    onJumpTo = { scrollToMessage(pinnedMessage.id) },
                    onUnpin = { onTogglePinMessage(pinnedMessage.id) }
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                if (messages.isEmpty()) {
                    EmptyChatBanner(
                        isE2eeActive = peer?.isE2eeActive == true,
                        modifier = Modifier
                            .widthIn(max = 420.dp)
                            .padding(24.dp)
                    )
                } else if (visibleMessages.isEmpty()) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(24.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.chats_search_empty_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        TextButton(onClick = {
                            inChatQuery = ""
                            attachmentFilter = ChatAttachmentFilter.ALL
                        }) {
                            Text(stringResource(R.string.chats_search_reset))
                        }
                    }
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
                                        localNodeId = localNodeId,
                                        message = msg,
                                        showSenderName = isGroupChat && !msg.isFromMe,
                                        isPeerConnected = isPeerConnected,
                                        isPinned = msg.id == pinnedMessageId,
                                        isAudioPlaying = playingAudioId == msg.id,
                                        audioProgress = if (playingAudioId == msg.id) audioProgress else 0f,
                                        voiceSpeed = voiceSpeed,
                                        onOpenMedia = { previewMediaMessage = msg },
                                        onToggleAudio = { togglePlayVoiceMessage(msg) },
                                        onCycleVoiceSpeed = { cycleVoiceSpeed() },
                                        onSeekVoiceFraction = { frac -> togglePlayVoiceMessage(msg, frac) },
                                        onOpenFile = { onOpenFile(msg) },
                                        onJumpToReply = { targetId -> scrollToMessage(targetId) },
                                        onToggleReaction = { emoji -> onToggleReaction(msg.id, emoji) },
                                        onLongPress = { selectedActionMessage = msg }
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
    }

    val actionMsg = selectedActionMessage
    if (actionMsg != null) {
        MessageActionsDialog(
            message = actionMsg,
            isPinned = actionMsg.id == pinnedMessageId,
            onReact = { emoji ->
                onToggleReaction(actionMsg.id, emoji)
                selectedActionMessage = null
            },
            onReply = {
                editingMessage = null
                replyingToMessage = actionMsg
                selectedActionMessage = null
            },
            onCopy = {
                val copyContent = actionMsg.text.ifBlank { actionMsg.mediaFileName.orEmpty() }.trim()
                if (copyContent.isNotEmpty()) {
                    clipboardManager.setText(AnnotatedString(copyContent))
                    onShowMessage(copiedToastText)
                }
                selectedActionMessage = null
            },
            onTogglePin = {
                onTogglePinMessage(actionMsg.id)
                selectedActionMessage = null
            },
            onEdit = {
                replyingToMessage = null
                editingMessage = actionMsg
                draft = actionMsg.text
                selectedActionMessage = null
            },
            onDelete = {
                onDeleteMessage(actionMsg.id)
                selectedActionMessage = null
            },
            onDismiss = { selectedActionMessage = null }
        )
    }

    if (showTimerDialog) {
        DisappearingTimerDialog(
            currentTtlSeconds = disappearingTtlSeconds,
            onSelect = { ttl ->
                showTimerDialog = false
                onSetDisappearingTimer(ttl)
            },
            onDismiss = { showTimerDialog = false }
        )
    }

    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = { Text(stringResource(R.string.clear_chat_confirm_title)) },
            text = { Text(stringResource(R.string.clear_chat_confirm_desc)) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirmDialog = false
                        onClearChat()
                    }
                ) {
                    Text(stringResource(R.string.delete_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirmDialog = false }) {
                    Text(stringResource(R.string.cancel_action))
                }
            }
        )
    }

    val mediaToPreview = previewMediaMessage
    if (mediaToPreview != null && !mediaToPreview.mediaLocalPath.isNullOrBlank()) {
        MediaViewerDialog(
            message = mediaToPreview,
            onSaveMedia = onSaveMedia,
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
private fun InChatSearchAndFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    activeFilter: ChatAttachmentFilter,
    onFilterSelected: (ChatAttachmentFilter) -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                placeholder = { Text(stringResource(R.string.in_chat_search_hint)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { onQueryChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.chats_search_clear_cd))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("in_chat_search_input")
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val options = listOf(
                    ChatAttachmentFilter.ALL to stringResource(R.string.filter_all),
                    ChatAttachmentFilter.MEDIA to stringResource(R.string.filter_media),
                    ChatAttachmentFilter.VOICE to stringResource(R.string.filter_voice),
                    ChatAttachmentFilter.FILES to stringResource(R.string.filter_files)
                )
                options.forEach { (filter, label) ->
                    FilterChip(
                        selected = activeFilter == filter,
                        onClick = { onFilterSelected(filter) },
                        label = { Text(label) }
                    )
                }
            }
        }
    }
}

@Composable
private fun PinnedMessageBanner(
    message: ChatMessage,
    onJumpTo: () -> Unit,
    onUnpin: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.48f),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onJumpTo)
            .testTag("pinned_message_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.PushPin,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.pinned_message_title),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = message.text.ifBlank { message.mediaFileName ?: stringResource(R.string.voice_message_label) },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onUnpin,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("unpin_message_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.unpin_message_action),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun ComposerContextStrip(
    title: String,
    preview: String,
    isEdit: Boolean,
    onCancel: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (isEdit) Icons.Default.Edit else Icons.AutoMirrored.Filled.Reply,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onCancel, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.cancel_action),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun MessageActionsDialog(
    message: ChatMessage,
    isPinned: Boolean,
    onReact: (String) -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.message_actions_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    QUICK_REACTIONS.forEach { emoji ->
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .clickable { onReact(emoji) }
                                .testTag("react_emoji_$emoji")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(text = emoji, style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                }
                HorizontalDivider()
                ActionDialogButton(
                    icon = Icons.AutoMirrored.Filled.Reply,
                    label = stringResource(R.string.reply_action),
                    onClick = onReply,
                    testTag = "msg_action_reply"
                )
                if (message.text.isNotBlank() || !message.mediaFileName.isNullOrBlank()) {
                    ActionDialogButton(
                        icon = Icons.Default.ContentCopy,
                        label = stringResource(R.string.copy_action),
                        onClick = onCopy,
                        testTag = "msg_action_copy"
                    )
                }
                ActionDialogButton(
                    icon = Icons.Default.PushPin,
                    label = if (isPinned) stringResource(R.string.unpin_message_action)
                    else stringResource(R.string.pin_message_action),
                    onClick = onTogglePin,
                    testTag = "msg_action_pin"
                )
                if (message.isFromMe && message.mediaType == MessageMediaType.TEXT) {
                    ActionDialogButton(
                        icon = Icons.Default.Edit,
                        label = stringResource(R.string.edit_message_action),
                        onClick = onEdit,
                        testTag = "msg_action_edit"
                    )
                }
                ActionDialogButton(
                    icon = Icons.Default.Delete,
                    label = stringResource(R.string.delete_action),
                    isDestructive = true,
                    onClick = onDelete,
                    testTag = "msg_action_delete"
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_action))
            }
        }
    )
}

@Composable
private fun ActionDialogButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    isDestructive: Boolean = false,
    onClick: () -> Unit,
    testTag: String
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            color = if (isDestructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun DisappearingTimerDialog(
    currentTtlSeconds: Long,
    onSelect: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val options = listOf(
        0L to stringResource(R.string.ttl_off),
        30L to stringResource(R.string.ttl_30s),
        300L to stringResource(R.string.ttl_5m),
        3600L to stringResource(R.string.ttl_1h),
        86400L to stringResource(R.string.ttl_24h)
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text(stringResource(R.string.disappearing_timer_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.disappearing_timer_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                options.forEach { (ttl, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelect(ttl) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = currentTtlSeconds == ttl,
                            onClick = { onSelect(ttl) }
                        )
                        Text(text = label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_action))
            }
        }
    )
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

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun MessageBubble(
    localNodeId: String,
    message: ChatMessage,
    showSenderName: Boolean,
    isPeerConnected: Boolean,
    isPinned: Boolean,
    isAudioPlaying: Boolean,
    audioProgress: Float,
    voiceSpeed: Float,
    onOpenMedia: () -> Unit,
    onToggleAudio: () -> Unit,
    onCycleVoiceSpeed: () -> Unit,
    onSeekVoiceFraction: (Float) -> Unit,
    onOpenFile: () -> Unit,
    onJumpToReply: (String) -> Unit,
    onToggleReaction: (String) -> Unit,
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

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (message.isFromMe) Alignment.End else Alignment.Start
    ) {
        Surface(
            shape = bubbleShape,
            color = if (message.isFromMe) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
            border = if (isPinned) BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)) else null,
            modifier = Modifier
                .widthIn(max = 315.dp)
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

                if (!message.replyToMessageId.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onJumpToReply(message.replyToMessageId) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .height(26.dp)
                                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp))
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = message.replyToSenderName.orEmpty().ifBlank { "Ответ" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = message.replyToPreview.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                when (message.mediaType) {
                    MessageMediaType.AUDIO -> {
                        VoiceMessageCard(
                            message = message,
                            isPlaying = isAudioPlaying,
                            progress = audioProgress,
                            playbackSpeed = voiceSpeed,
                            onTogglePlay = onToggleAudio,
                            onCycleSpeed = onCycleVoiceSpeed,
                            onSeekFraction = onSeekVoiceFraction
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
                    if (isPinned) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = null,
                            modifier = Modifier.size(11.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (message.expiresAt != null) {
                        Icon(
                            imageVector = Icons.Default.Timer,
                            contentDescription = null,
                            modifier = Modifier.size(11.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (message.isEdited) {
                        Text(
                            text = stringResource(R.string.edited_badge_label),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (message.isFromMe) {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.65f)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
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
                        val icon = when {
                            message.delivered -> Icons.Default.DoneAll
                            !isPeerConnected -> Icons.Default.Schedule
                            else -> Icons.Default.Done
                        }
                        Icon(
                            imageVector = icon,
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

        if (message.reactions.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.padding(top = 3.dp, start = 4.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                message.reactions.forEach { (emoji, users) ->
                    val reactedByMe = localNodeId.isNotBlank() && localNodeId in users
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (reactedByMe) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (reactedByMe) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onToggleReaction(emoji) }
                    ) {
                        Text(
                            text = "$emoji ${users.size}",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }
        }
    }
}
