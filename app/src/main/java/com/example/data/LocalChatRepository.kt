package com.example.data

import android.content.Context
import com.example.model.ChatMessage
import com.example.model.GroupRoom
import com.example.model.MessageMediaType
import com.example.model.PeerConnectionState
import com.example.model.PeerNode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

class LocalChatRepository(context: Context) {

    private val db = EtherDatabase.getInstance(context)
    private val messageDao = db.chatMessageDao()
    private val peerDao = db.savedPeerDao()
    private val groupDao = db.groupRoomDao()
    private val pendingDao = db.pendingOutboundDao()

    fun observeMessagesByPeer(): Flow<Map<String, List<ChatMessage>>> {
        return messageDao.observeAllMessages().map { rows ->
            rows.map { it.toModel() }.groupBy { it.peerId }
        }
    }

    fun observePendingCount(): Flow<Int> = pendingDao.observeCount()

    suspend fun loadInitialMessagesByPeer(): Map<String, List<ChatMessage>> {
        return messageDao.getAllMessagesOnce()
            .map { it.toModel() }
            .groupBy { it.peerId }
    }

    suspend fun saveMessage(message: ChatMessage) {
        messageDao.insertMessage(message.toEntity())
    }

    suspend fun saveMessages(messages: List<ChatMessage>) {
        if (messages.isEmpty()) return
        messageDao.insertMessages(messages.map { it.toEntity() })
    }

    suspend fun markMessageDelivered(messageId: String) {
        messageDao.markDelivered(messageId)
    }

    suspend fun updateMessageText(messageId: String, newText: String) {
        messageDao.updateMessageText(messageId, newText)
    }

    suspend fun updateMessageReactions(messageId: String, reactions: Map<String, List<String>>) {
        messageDao.updateReactions(messageId, encodeReactionsJson(reactions))
    }

    suspend fun deleteMessageById(messageId: String) {
        messageDao.deleteMessageById(messageId)
        pendingDao.deleteByMessageId(messageId)
    }

    suspend fun clearConversation(conversationId: String) {
        messageDao.deleteMessagesByPeer(conversationId)
        pendingDao.deleteByConversation(conversationId)
    }

    suspend fun purgeExpiredMessages(nowMs: Long = System.currentTimeMillis()): List<ChatMessage> {
        val expired = messageDao.getExpiredMessages(nowMs).map { it.toModel() }
        if (expired.isNotEmpty()) {
            messageDao.deleteExpiredMessages(nowMs)
        }
        return expired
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

    suspend fun savePeers(peers: List<PeerNode>) {
        val valid = peers.filterNot { it.id.startsWith("direct-") }.map { peer ->
            SavedPeerEntity(
                id = peer.id,
                displayName = peer.displayName,
                host = peer.host,
                tcpPort = peer.tcpPort,
                udpPort = peer.udpPort,
                meshIp = peer.meshIp,
                lastSeenAt = peer.lastSeenAt
            )
        }
        if (valid.isNotEmpty()) peerDao.upsertPeers(valid)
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

    suspend fun saveGroups(groups: List<GroupRoom>) {
        if (groups.isEmpty()) return
        groupDao.upsertGroups(
            groups.map { group ->
                GroupRoomEntity(
                    roomId = group.roomId,
                    name = group.name,
                    memberIdsCsv = group.memberIds.joinToString(","),
                    createdAt = group.createdAt
                )
            }
        )
    }

    suspend fun enqueuePendingOutbound(entry: PendingOutboundEntity) {
        pendingDao.insert(entry)
    }

    suspend fun getAllPendingOutbound(): List<PendingOutboundEntity> = pendingDao.getAllOnce()

    suspend fun getPendingOutboundForPeer(targetPeerId: String): List<PendingOutboundEntity> =
        pendingDao.getForPeer(targetPeerId)

    suspend fun markPendingAttempt(id: String) {
        pendingDao.incrementAttempts(id)
    }

    suspend fun removePendingOutbound(id: String) {
        pendingDao.deleteById(id)
    }

    suspend fun clearAllPendingOutbound() {
        pendingDao.clearAll()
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
            mediaDurationMs = mediaDurationMs,
            replyToMessageId = replyToMessageId,
            replyToSenderName = replyToSenderName,
            replyToPreview = replyToPreview,
            reactions = decodeReactionsJson(reactionsJson),
            isEdited = isEdited,
            expiresAt = expiresAt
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
            mediaDurationMs = mediaDurationMs,
            replyToMessageId = replyToMessageId,
            replyToSenderName = replyToSenderName,
            replyToPreview = replyToPreview,
            reactionsJson = encodeReactionsJson(reactions),
            isEdited = isEdited,
            expiresAt = expiresAt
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

    companion object {
        internal fun encodeReactionsJson(reactions: Map<String, List<String>>): String {
            if (reactions.isEmpty()) return ""
            val obj = JSONObject()
            reactions.forEach { (emoji, users) ->
                if (emoji.isNotBlank() && users.isNotEmpty()) {
                    obj.put(emoji, JSONArray(users.distinct()))
                }
            }
            return if (obj.length() == 0) "" else obj.toString()
        }

        internal fun decodeReactionsJson(raw: String): Map<String, List<String>> {
            if (raw.isBlank()) return emptyMap()
            return runCatching {
                val obj = JSONObject(raw)
                val map = LinkedHashMap<String, List<String>>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val emoji = keys.next()
                    val arr = obj.optJSONArray(emoji) ?: continue
                    val list = buildList {
                        for (i in 0 until arr.length()) {
                            val id = arr.optString(i)
                            if (id.isNotBlank()) add(id)
                        }
                    }
                    if (list.isNotEmpty()) map[emoji] = list
                }
                map
            }.getOrDefault(emptyMap())
        }
    }
}
