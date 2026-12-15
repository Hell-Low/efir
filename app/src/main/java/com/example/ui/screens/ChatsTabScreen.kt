package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.GroupAdd
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ChatMessage
import com.example.model.GroupRoom
import com.example.model.MessageMediaType
import com.example.model.PeerConnectionState
import com.example.model.PeerNode
import com.example.update.GitHubReleaseInfo
import com.example.update.GitHubUpdateChecker
import com.example.update.GitHubUpdateState

internal data class ChatThreadItem(
    val conversationId: String,
    val displayName: String,
    val isGroup: Boolean,
    val memberCount: Int,
    val connectionState: PeerConnectionState,
    val isTyping: Boolean,
    val unreadCount: Int,
    val lastMessage: ChatMessage?,
    val isE2eeActive: Boolean = false,
    val pingMs: Long? = null,
    val hops: Int = 1,
    val isPinned: Boolean = false
)

internal fun sortChatThreads(threads: List<ChatThreadItem>): List<ChatThreadItem> {
    return threads.sortedWith(
        compareByDescending<ChatThreadItem> { it.isPinned }
            .thenByDescending { it.lastMessage?.timestamp ?: 0L }
            .thenByDescending { it.isGroup }
            .thenByDescending { it.connectionState == PeerConnectionState.CONNECTED }
            .thenBy { it.displayName.lowercase() }
    )
}

internal fun filterChatThreads(threads: List<ChatThreadItem>, query: String): List<ChatThreadItem> {
    val needle = query.trim().lowercase()
    if (needle.isEmpty()) return threads
    return threads.filter { thread ->
        thread.displayName.lowercase().contains(needle) ||
            thread.lastMessage?.text?.lowercase()?.contains(needle) == true ||
            thread.lastMessage?.mediaFileName?.lowercase()?.contains(needle) == true
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatsTabScreen(
    peers: List<PeerNode>,
    groups: List<GroupRoom>,
    messagesByPeer: Map<String, List<ChatMessage>>,
    updateState: GitHubUpdateState,
    onOpenChat: (String) -> Unit,
    onStartCall: (String) -> Unit,
    onCreateGroup: (name: String, memberIds: List<String>) -> Unit,
    onConnectByCode: () -> Unit,
    onGoToNetworkTab: () -> Unit,
    onOpenChangelog: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
    onDownloadUpdate: (GitHubReleaseInfo) -> Unit,
    onCancelUpdateDownload: () -> Unit = {},
    onDismissUpdateBanner: () -> Unit,
    pinnedConversations: Set<String> = emptySet(),
    pendingOutboundCount: Int = 0,
    onTogglePinConversation: (String) -> Unit = {},
    onClearChat: (String) -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    var showCreateGroupDialog by remember { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var optionsThread by remember { mutableStateOf<ChatThreadItem?>(null) }

    val threads = remember(peers, groups, messagesByPeer, pinnedConversations) {
        val peerMap = peers.associateBy { it.id }
        val groupMap = groups.associateBy { it.conversationId }
        val allIds = (groups.map { it.conversationId } + peers.map { it.id } + messagesByPeer.keys).distinct()

        val rawThreads = allIds.map { convId ->
            val grp = groupMap[convId]
            val pinned = convId in pinnedConversations
            if (grp != null || GroupRoom.isGroupConversation(convId)) {
                val msgs = messagesByPeer[convId].orEmpty()
                ChatThreadItem(
                    conversationId = convId,
                    displayName = grp?.name ?: "Группа ${GroupRoom.extractRoomId(convId).take(4).uppercase()}",
                    isGroup = true,
                    memberCount = grp?.memberIds?.size ?: 2,
                    connectionState = PeerConnectionState.CONNECTED,
                    isTyping = false,
                    unreadCount = grp?.unreadCount ?: 0,
                    lastMessage = msgs.lastOrNull(),
                    isE2eeActive = false,
                    pingMs = null,
                    hops = 1,
                    isPinned = pinned
                )
            } else {
                val peer = peerMap[convId]
                val msgs = messagesByPeer[convId].orEmpty()
                ChatThreadItem(
                    conversationId = convId,
                    displayName = peer?.displayName ?: "Узел-${convId.take(4).uppercase()}",
                    isGroup = false,
                    memberCount = 2,
                    connectionState = peer?.connectionState ?: PeerConnectionState.OFFLINE,
                    isTyping = peer?.isTyping == true,
                    unreadCount = peer?.unreadCount ?: 0,
                    lastMessage = msgs.lastOrNull(),
                    isE2eeActive = peer?.isE2eeActive == true,
                    pingMs = peer?.pingMs,
                    hops = peer?.hops ?: 1,
                    isPinned = pinned
                )
            }
        }
        sortChatThreads(rawThreads)
    }

    val filteredThreads = remember(threads, searchQuery) {
        filterChatThreads(threads, searchQuery)
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Chat,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.chats_screen_title),
                            style = MaterialTheme.typography.titleLarge
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showCreateGroupDialog = true },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("create_group_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.GroupAdd,
                            contentDescription = stringResource(R.string.create_group_action)
                        )
                    }
                    IconButton(
                        onClick = onOpenChangelog,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("chats_changelog_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.NewReleases,
                            contentDescription = stringResource(R.string.changelog_action_cd)
                        )
                    }
                    IconButton(
                        onClick = onOpenUpdateDialog,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("chats_update_button")
                    ) {
                        BadgedBox(
                            badge = {
                                if (updateState.availableUpdate != null) {
                                    Badge(containerColor = MaterialTheme.colorScheme.primary)
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.SystemUpdate,
                                contentDescription = stringResource(R.string.updates_action_cd)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(contentPadding)
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .align(Alignment.TopCenter),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val update = updateState.availableUpdate
                if (update != null && !updateState.isDismissed) {
                    item(key = "update_banner") {
                        GitHubUpdateBanner(
                            updateState = updateState,
                            versionLabel = update.displayVersion,
                            onDownload = { onDownloadUpdate(update) },
                            onCancelDownload = onCancelUpdateDownload,
                            onOpenDetails = onOpenUpdateDialog,
                            onDismiss = onDismissUpdateBanner
                        )
                    }
                }

                if (threads.isEmpty()) {
                    item(key = "empty_chats") {
                        EmptyChatsCard(
                            onConnectByCode = onConnectByCode,
                            onGoToNetworkTab = onGoToNetworkTab
                        )
                    }
                } else {
                    item(key = "chats_summary_and_search") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            ChatsSummaryStrip(
                                onlineCount = peers.count { it.connectionState == PeerConnectionState.CONNECTED },
                                groupCount = groups.size,
                                unreadTotal = threads.sumOf { it.unreadCount },
                                pendingOutboundCount = pendingOutboundCount
                            )
                            ChatsSearchBar(
                                query = searchQuery,
                                onQueryChange = { searchQuery = it }
                            )
                        }
                    }

                    if (filteredThreads.isEmpty()) {
                        item(key = "empty_search_chats") {
                            EmptySearchCard(onReset = { searchQuery = "" })
                        }
                    } else {
                        items(filteredThreads, key = { it.conversationId }) { thread ->
                            ChatThreadCard(
                                thread = thread,
                                onOpenChat = { onOpenChat(thread.conversationId) },
                                onStartCall = { onStartCall(thread.conversationId) },
                                onLongPress = { optionsThread = thread }
                            )
                        }
                    }
                }
            }
        }
    }

    val selectedOptionsThread = optionsThread
    if (selectedOptionsThread != null) {
        AlertDialog(
            onDismissRequest = { optionsThread = null },
            title = { Text(selectedOptionsThread.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalButton(
                        onClick = {
                            onTogglePinConversation(selectedOptionsThread.conversationId)
                            optionsThread = null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("thread_pin_action")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PushPin,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            if (selectedOptionsThread.isPinned) stringResource(R.string.unpin_chat_action)
                            else stringResource(R.string.pin_chat_action)
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            onClearChat(selectedOptionsThread.conversationId)
                            optionsThread = null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .minimumInteractiveComponentSize()
                            .testTag("thread_clear_action")
                    ) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.clear_chat_history_action),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { optionsThread = null }) {
                    Text(stringResource(R.string.cancel_action))
                }
            }
        )
    }

    if (showCreateGroupDialog) {
        CreateGroupDialog(
            peers = peers,
            onDismiss = { showCreateGroupDialog = false },
            onCreate = { name, memberIds ->
                showCreateGroupDialog = false
                onCreateGroup(name, memberIds)
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatThreadCard(
    thread: ChatThreadItem,
    onOpenChat: () -> Unit,
    onStartCall: () -> Unit,
    onLongPress: () -> Unit
) {
    val isConnected = thread.connectionState == PeerConnectionState.CONNECTED
    val statusColor = when {
        thread.isGroup -> MaterialTheme.colorScheme.secondary
        thread.connectionState == PeerConnectionState.CONNECTED -> MaterialTheme.colorScheme.primary
        thread.connectionState == PeerConnectionState.DISCOVERED -> MaterialTheme.colorScheme.secondary
        thread.connectionState == PeerConnectionState.CONNECTING -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            when {
                thread.isPinned -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                isConnected || thread.isGroup -> statusColor.copy(alpha = 0.4f)
                else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .combinedClickable(
                onClick = onOpenChat,
                onLongClick = onLongPress
            )
            .testTag("chat_thread_${thread.conversationId}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(50.dp)) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(statusColor.copy(alpha = 0.16f))
                        .border(1.5.dp, statusColor, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (thread.isGroup) {
                        Icon(
                            imageVector = Icons.Default.Group,
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(24.dp)
                        )
                    } else {
                        Text(
                            text = thread.displayName.take(2).uppercase(),
                            style = MaterialTheme.typography.titleMedium,
                            color = statusColor
                        )
                    }
                }
                if (!thread.isGroup) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .size(13.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(2.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = thread.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (thread.isPinned) {
                            Icon(
                                imageVector = Icons.Default.PushPin,
                                contentDescription = stringResource(R.string.pinned_chat_cd),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        if (thread.isE2eeActive) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = stringResource(R.string.e2ee_badge_label),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (!thread.isGroup && thread.connectionState == PeerConnectionState.CONNECTED) {
                            val linkTag = when {
                                thread.hops > 1 -> "${thread.hops}х"
                                thread.pingMs != null -> "${thread.pingMs} мс"
                                else -> null
                            }
                            if (linkTag != null) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                                ) {
                                    Text(
                                        text = linkTag,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                        if (thread.lastMessage != null) {
                            Text(
                                text = formatTimeHHmm(thread.lastMessage.timestamp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val lastMsg = thread.lastMessage
                    val previewText = when {
                        thread.isTyping -> stringResource(R.string.typing_indicator)
                        lastMsg != null -> {
                            val prefix = when {
                                lastMsg.isFromMe -> "Вы: "
                                thread.isGroup -> "${lastMsg.senderName}: "
                                else -> ""
                            }
                            val contentLabel = lastMsg.text.ifBlank {
                                when (lastMsg.mediaType) {
                                    MessageMediaType.IMAGE -> "📷 Фото"
                                    MessageMediaType.GIF -> "🎞️ GIF"
                                    MessageMediaType.VIDEO -> "🎬 Видео"
                                    MessageMediaType.AUDIO -> "🎤 Голосовое сообщение"
                                    MessageMediaType.FILE -> "📎 ${lastMsg.mediaFileName ?: "Файл"}"
                                    MessageMediaType.TEXT -> ""
                                }
                            }
                            "$prefix$contentLabel"
                        }
                        thread.isGroup -> stringResource(R.string.group_members_count, thread.memberCount)
                        else -> stringResource(R.string.start_first_message)
                    }
                    Text(
                        text = previewText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (thread.isTyping) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    AnimatedVisibility(visible = thread.unreadCount > 0) {
                        Row {
                            Spacer(modifier = Modifier.width(8.dp))
                            Badge(containerColor = MaterialTheme.colorScheme.primary) {
                                Text(
                                    text = thread.unreadCount.toString(),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    }
                }
            }

            if (!thread.isGroup) {
                Spacer(modifier = Modifier.width(8.dp))
                FilledTonalIconButton(
                    onClick = onStartCall,
                    enabled = thread.connectionState != PeerConnectionState.OFFLINE,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    ),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("chat_thread_call_${thread.conversationId}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Call,
                        contentDescription = stringResource(R.string.start_call)
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateGroupDialog(
    peers: List<PeerNode>,
    onDismiss: () -> Unit,
    onCreate: (name: String, memberIds: List<String>) -> Unit
) {
    var groupName by remember { mutableStateOf("") }
    val selectedIds = remember { mutableStateListOf<String>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.create_group_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = groupName,
                    onValueChange = { groupName = it.take(40) },
                    label = { Text(stringResource(R.string.create_group_name_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_group_name_input")
                )

                if (peers.isEmpty()) {
                    Text(
                        text = stringResource(R.string.create_group_no_peers),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        text = stringResource(R.string.create_group_members_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        peers.forEach { peer ->
                            val isSelected = selectedIds.contains(peer.id)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        if (isSelected) selectedIds.remove(peer.id)
                                        else selectedIds.add(peer.id)
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = { checked ->
                                        if (checked) {
                                            if (!selectedIds.contains(peer.id)) selectedIds.add(peer.id)
                                        } else {
                                            selectedIds.remove(peer.id)
                                        }
                                    }
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = peer.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onCreate(groupName.trim(), selectedIds.toList()) },
                enabled = groupName.isNotBlank() && selectedIds.isNotEmpty(),
                modifier = Modifier.testTag("confirm_create_group_button")
            ) {
                Text(stringResource(R.string.create_group_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_action))
            }
        }
    )
}

@Composable
private fun EmptyChatsCard(
    onConnectByCode: () -> Unit,
    onGoToNetworkTab: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.38f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("empty_chats_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.22f),
                            Color.Transparent
                        )
                    )
                )
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Chat,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp)
                )
            }

            Text(
                text = stringResource(R.string.chats_empty_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )

            Text(
                text = stringResource(R.string.chats_empty_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(4.dp))

            Button(
                onClick = onConnectByCode,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("empty_chats_connect_code_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Key,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.connect_by_code))
            }

            OutlinedButton(
                onClick = onGoToNetworkTab,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("empty_chats_network_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Hub,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.go_to_network_tab))
            }
        }
    }
}

@Composable
private fun ChatsSummaryStrip(
    onlineCount: Int,
    groupCount: Int,
    unreadTotal: Int,
    pendingOutboundCount: Int = 0
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = if (onlineCount > 0) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
            }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(
                            if (onlineCount > 0) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                )
                Text(
                    text = stringResource(R.string.chats_online_summary, onlineCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (onlineCount > 0) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }

        if (groupCount > 0) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
            ) {
                Text(
                    text = stringResource(R.string.chats_groups_summary, groupCount),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        if (unreadTotal > 0) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f)
            ) {
                Text(
                    text = stringResource(R.string.chats_unread_summary, unreadTotal),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        if (pendingOutboundCount > 0) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = pendingOutboundCount.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatsSearchBar(
    query: String,
    onQueryChange: (String) -> Unit
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        placeholder = {
            Text(
                text = stringResource(R.string.chats_search_hint),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("chats_search_clear")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.chats_search_clear_cd)
                    )
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(18.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surface,
            unfocusedContainerColor = MaterialTheme.colorScheme.surface,
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chats_search_input")
    )
}

@Composable
private fun EmptySearchCard(onReset: () -> Unit) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chats_search_empty_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(30.dp)
            )
            Text(
                text = stringResource(R.string.chats_search_empty_title),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.chats_search_empty_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            FilledTonalButton(
                onClick = onReset,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("chats_search_empty_reset")
            ) {
                Text(stringResource(R.string.chats_search_reset))
            }
        }
    }
}

@Composable
fun GitHubUpdateBanner(
    updateState: GitHubUpdateState,
    versionLabel: String,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenDetails: () -> Unit,
    onDismiss: () -> Unit
) {
    val hasDownloadedApk = !updateState.downloadedApkPath.isNullOrBlank()
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onOpenDetails)
            .testTag("github_update_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.SystemUpdate,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (updateState.isDownloading) {
                            stringResource(R.string.updates_downloading_label)
                        } else {
                            stringResource(R.string.updates_available_banner)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    val subtitleText = if (updateState.isDownloading) {
                        val pct = ((updateState.downloadProgress ?: 0f) * 100f).toInt().coerceIn(0, 100)
                        val bytesLabel = GitHubUpdateChecker.formatApkBytesLabel(
                            updateState.downloadedBytes,
                            updateState.totalBytes
                        )
                        if (updateState.downloadProgress != null) {
                            stringResource(R.string.updates_downloading_percent, pct, bytesLabel)
                        } else {
                            bytesLabel
                        }
                    } else {
                        versionLabel
                    }
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (updateState.isDownloading) {
                    TextButton(
                        onClick = onCancelDownload,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(stringResource(R.string.updates_cancel_download))
                    }
                } else {
                    FilledTonalButton(
                        onClick = onDownload,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(
                            text = if (hasDownloadedApk) {
                                stringResource(R.string.updates_install_now)
                            } else {
                                stringResource(R.string.updates_download_and_install)
                            }
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("dismiss_update_banner_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.dismiss_banner_cd),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                    }
                }
            }
            if (updateState.isDownloading) {
                val progress = updateState.downloadProgress
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 8.dp)
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(end = 8.dp)
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                }
            }
        }
    }
}
