package com.example.data

import android.content.Context
import com.example.model.ChatMessage
import com.example.model.GroupRoom
import com.example.model.MessageMediaType
import com.example.model.PeerConnectionState
import com.example.model.PeerNode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class LocalChatRepository(context: Context) {

    private val db = EtherDatabase.getInstance(context)
    private val messageDao = db.chatMessageDao()
    private val peerDao = db.savedPeerDao()
    private val groupDao = db.groupRoomDao()

    fun observeMessagesByPeer(): Flow<Map<String, List<ChatMessage>>> {
        return messageDao.observeAllMessages().map { rows ->
            rows.map { it.toModel() }.groupBy { it.peerId }
        }
    }

    suspend fun loadInitialMessagesByPeer(): Map<String, List<ChatMessage>> {
        return messageDao.getAllMessagesOnce()
            .map { it.toModel() }
            .groupBy { it.peerId }
    }

    suspend fun saveMessage(message: ChatMessage) {
        messageDao.insertMessage(message.toEntity())
    }

    suspend fun markMessageDelivered(messageId: String) {
        messageDao.markDelivered(messageId)
    }

    suspend fun loadSavedPeers(): List<PeerNode> {
        return peerDao.getAllPeersOnce().map { row ->
            PeerNode(
                id = row.id,
                displayName = row.displayName,
                host = row.host,
                tcpPort = row.tcpPort,
                udpPort = row.udpPort,
                meshIp = row.meshIp,
                connectionState = PeerConnectionState.OFFLINE,
                lastSeenAt = row.lastSeenAt
            )
        }
    }

    suspend fun savePeer(peer: PeerNode) {
        if (peer.id.startsWith("direct-")) return
        peerDao.upsertPeer(
            SavedPeerEntity(
                id = peer.id,
                displayName = peer.displayName,
                host = peer.host,
                tcpPort = peer.tcpPort,
                udpPort = peer.udpPort,
                meshIp = peer.meshIp,
                lastSeenAt = peer.lastSeenAt
            )
        )
    }

    suspend fun loadSavedGroups(): List<GroupRoom> {
        return groupDao.getAllGroupsOnce().map { it.toModel() }
    }

    suspend fun saveGroup(group: GroupRoom) {
        groupDao.upsertGroup(
            GroupRoomEntity(
                roomId = group.roomId,
                name = group.name,
                memberIdsCsv = group.memberIds.joinToString(","),
                createdAt = group.createdAt
            )
        )
    }

    private fun ChatMessageEntity.toModel(): ChatMessage {
        val parsedType = runCatching { MessageMediaType.valueOf(mediaType) }
            .getOrDefault(MessageMediaType.TEXT)
        return ChatMessage(
            id = id,
            peerId = peerId,
            senderId = senderId,
            senderName = senderName,
            text = text,
            timestamp = timestamp,
            isFromMe = isFromMe,
            delivered = delivered,
            mediaType = parsedType,
            mediaLocalPath = mediaLocalPath,
            mediaMimeType = mediaMimeType,
            mediaFileName = mediaFileName,
            mediaSizeBytes = mediaSizeBytes,
            mediaDurationMs = mediaDurationMs
        )
    }

    private fun ChatMessage.toEntity(): ChatMessageEntity {
        return ChatMessageEntity(
            id = id,
            peerId = peerId,
            senderId = senderId,
            senderName = senderName,
            text = text,
            timestamp = timestamp,
            isFromMe = isFromMe,
            delivered = delivered,
            mediaType = mediaType.name,
            mediaLocalPath = mediaLocalPath,
            mediaMimeType = mediaMimeType,
            mediaFileName = mediaFileName,
            mediaSizeBytes = mediaSizeBytes,
            mediaDurationMs = mediaDurationMs
        )
    }

    private fun GroupRoomEntity.toModel(): GroupRoom {
        val members = memberIdsCsv.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        return GroupRoom(
            roomId = roomId,
            name = name,
            memberIds = members,
            createdAt = createdAt
        )
    }
}
