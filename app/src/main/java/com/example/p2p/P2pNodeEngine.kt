package com.example.p2p

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import com.example.audio.VoiceCallEngine
import com.example.data.LocalChatRepository
import com.example.model.CallState
import com.example.model.ChatMessage
import com.example.model.GroupRoom
import com.example.model.LocalNodeInfo
import com.example.model.MeshGossipEntry
import com.example.model.MessageMediaType
import com.example.model.P2pPacket
import com.example.model.PeerConnectionState
import com.example.model.PeerNode
import com.example.model.WifiDirectPeer
import com.example.vpn.MeshCrypto
import com.example.vpn.MeshTunnelEngine
import com.example.vpn.MeshTunnelPeer
import com.example.vpn.MeshVpnState
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class P2pNodeEngine(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repository = LocalChatRepository(appContext)

    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val nodeId: String = prefs.getString(KEY_NODE_ID, null)
        ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_NODE_ID, it).apply()
        }

    private val initialDisplayName: String = prefs.getString(KEY_DISPLAY_NAME, null)
        ?: "Узел-${nodeId.take(4).uppercase()}".also {
            prefs.edit().putString(KEY_DISPLAY_NAME, it).apply()
        }

    private val initialPassphrase: String = prefs.getString(KEY_MESH_PASSPHRASE, null)
        ?: MeshCrypto.DEFAULT_PASSPHRASE

    private val _localNode = MutableStateFlow(
        LocalNodeInfo(
            nodeId = nodeId,
            displayName = initialDisplayName
        )
    )
    val localNode: StateFlow<LocalNodeInfo> = _localNode.asStateFlow()

    private val _peers = MutableStateFlow<List<PeerNode>>(emptyList())
    val peers: StateFlow<List<PeerNode>> = _peers.asStateFlow()

    private val _groups = MutableStateFlow<List<GroupRoom>>(emptyList())
    val groups: StateFlow<List<GroupRoom>> = _groups.asStateFlow()

    private val _messagesByPeer = MutableStateFlow<Map<String, List<ChatMessage>>>(emptyMap())
    val messagesByPeer: StateFlow<Map<String, List<ChatMessage>>> = _messagesByPeer.asStateFlow()

    private val _callState = MutableStateFlow<CallState>(CallState.Idle)
    val callState: StateFlow<CallState> = _callState.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val events: SharedFlow<String> = _events.asSharedFlow()

    val meshVpnState: StateFlow<MeshVpnState> = MeshTunnelEngine.vpnState

    private val sessions = ConcurrentHashMap<String, PeerSession>()
    private val typingClearJobs = ConcurrentHashMap<String, Job>()
    private val pendingIncomingMedia = ConcurrentHashMap<String, IncomingMediaBuffer>()
    private val failedConnectCooldown = ConcurrentHashMap<String, Long>()
    private val lastPeerPersistState = ConcurrentHashMap<String, Pair<Long, String>>()
    private val e2eeManager = PeerE2eeManager()

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var ipRefreshJob: Job? = null
    private var gossipJob: Job? = null

    val voiceCallEngine = VoiceCallEngine(
        context = appContext,
        scope = scope,
        onLevelsUpdated = { localLevel, remoteLevel ->
            _callState.update { state ->
                if (state is CallState.Connected) {
                    state.copy(
                        localAudioLevel = localLevel,
                        remoteAudioLevel = remoteLevel
                    )
                } else {
                    state
                }
            }
        }
    )

    val remoteVideoFrame: StateFlow<Bitmap?> = voiceCallEngine.remoteVideoFrame

    private val discoveryManager = P2pDiscoveryManager(
        context = appContext,
        scope = scope,
        onPeerDiscovered = { discovered -> handleDiscoveredPeer(discovered) }
    )

    private val wifiDirectManager = WifiDirectManager(
        context = appContext,
        onGroupConnected = { ownerHost, isGroupOwner ->
            handleWifiDirectGroupConnected(ownerHost, isGroupOwner)
        },
        onStatusMessage = { msg -> _events.tryEmit(msg) }
    )

    val wifiDirectPeers: StateFlow<List<WifiDirectPeer>> = wifiDirectManager.nearbyDevices
    val isWifiDirectScanning: StateFlow<Boolean> = wifiDirectManager.isScanning

    @Volatile
    private var isStarted = false

    @Volatile
    private var historyHydrated = false

    fun startNode() {
        if (!historyHydrated) {
            historyHydrated = true
            scope.launch {
                val savedMessages = repository.loadInitialMessagesByPeer()
                if (savedMessages.isNotEmpty()) {
                    _messagesByPeer.update { current ->
                        val merged = savedMessages.toMutableMap()
                        current.forEach { (convId, liveList) ->
                            val base = merged[convId].orEmpty()
                            val combined = (base + liveList).distinctBy { it.id }.sortedBy { it.timestamp }
                            merged[convId] = combined
                        }
                        merged
                    }
                }
                val savedGroups = repository.loadSavedGroups()
                if (savedGroups.isNotEmpty()) {
                    _groups.update { current ->
                        (current + savedGroups).distinctBy { it.roomId }
                    }
                }
                val savedPeers = repository.loadSavedPeers()
                if (savedPeers.isNotEmpty()) {
                    _peers.update { current ->
                        val liveIds = current.map { it.id }.toSet()
                        current + savedPeers.filter { it.id !in liveIds }
                    }
                }
            }
        }

        if (isStarted) return
        isStarted = true

        scope.launch {
            runCatching {
                val udpPort = voiceCallEngine.ensureSocketOpen()
                val srvSocket = bindPreferredServerSocket()
                serverSocket = srvSocket
                val tcpPort = srvSocket.localPort
                val localIp = NetworkAddressHelper.getLocalIpv4Address()

                _localNode.update {
                    it.copy(
                        localIp = localIp,
                        tcpPort = tcpPort,
                        udpPort = udpPort,
                        isServerRunning = true,
                        errorMessage = null
                    )
                }

                MeshTunnelEngine.initialize(
                    nodeId = nodeId,
                    displayName = _localNode.value.displayName,
                    tcpPort = tcpPort,
                    voiceUdpPort = udpPort,
                    passphrase = initialPassphrase,
                    onAppFrame = { senderId, jsonFrame ->
                        scope.launch {
                            val pkt = P2pPacket.parse(jsonFrame) ?: return@launch
                            processIncomingPacket(
                                packet = pkt,
                                senderPeerId = senderId,
                                remoteIp = _peers.value.firstOrNull { it.id == senderId }?.host ?: "",
                                reply = { resp -> scope.launch { sendPacketToPeer(senderId, resp) } }
                            )
                        }
                    },
                    onMeshPeerSeen = { meshPeer ->
                        handleMeshTunnelPeerSeen(meshPeer)
                    }
                )
                MeshTunnelEngine.setCallMediaListener { senderId, mediaBytes ->
                    voiceCallEngine.handleTunnelMediaPacket(senderId, mediaBytes)
                }

                discoveryManager.start(
                    nodeId = nodeId,
                    displayName = _localNode.value.displayName,
                    tcpPort = tcpPort,
                    udpPort = udpPort
                )

                acceptJob = scope.launch {
                    while (isActive && isStarted) {
                        val clientSocket = runCatching { srvSocket.accept() }.getOrNull() ?: break
                        launch { handleIncomingSocket(clientSocket) }
                    }
                }

                ipRefreshJob = scope.launch {
                    while (isActive && isStarted) {
                        delay(5000L)
                        val refreshedIp = NetworkAddressHelper.getLocalIpv4Address()
                        if (refreshedIp != _localNode.value.localIp) {
                            _localNode.update { it.copy(localIp = refreshedIp) }
                        }
                    }
                }

                gossipJob = scope.launch {
                    while (isActive && isStarted) {
                        delay(6000L)
                        evictStaleIncomingMedia()
                        broadcastMeshGossip()
                    }
                }
            }.onFailure { error ->
                Log.e(TAG, "Failed to start P2P node", error)
                _localNode.update {
                    it.copy(
                        isServerRunning = false,
                        errorMessage = error.localizedMessage ?: "Socket error"
                    )
                }
            }
        }
    }

    private fun bindPreferredServerSocket(): ServerSocket {
        for (port in 50500..50510) {
            runCatching {
                return ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port))
                }
            }
        }
        return ServerSocket(0)
    }

    fun updateDisplayName(newName: String) {
        val cleaned = newName.trim().take(32)
        if (cleaned.isEmpty()) return
        prefs.edit().putString(KEY_DISPLAY_NAME, cleaned).apply()
        _localNode.update { it.copy(displayName = cleaned) }
        discoveryManager.updateIdentity(cleaned)
        MeshTunnelEngine.updateDisplayName(cleaned)

        val hello = P2pPacket.Hello(
            nodeId = nodeId,
            displayName = cleaned,
            tcpPort = _localNode.value.tcpPort,
            udpPort = _localNode.value.udpPort,
            ecdhPubKey = e2eeManager.localPublicKeyB64
        )
        sessions.values.forEach { session ->
            scope.launch { session.send(hello) }
        }
    }

    fun updateMeshPassphrase(passphrase: String) {
        val cleaned = passphrase.trim().ifEmpty { MeshCrypto.DEFAULT_PASSPHRASE }
        prefs.edit().putString(KEY_MESH_PASSPHRASE, cleaned).apply()
        MeshTunnelEngine.updatePassphrase(cleaned)
        _events.tryEmit("Ключ шифрования Mesh-VPN обновлён")
    }

    fun refreshGlobalCode() {
        MeshTunnelEngine.refreshPublicEndpoint()
    }

    fun rescanPeers() {
        val refreshedIp = NetworkAddressHelper.getLocalIpv4Address()
        _localNode.update { it.copy(localIp = refreshedIp) }
        discoveryManager.triggerRescan()
        MeshTunnelEngine.refreshPublicEndpoint()
        if (wifiDirectManager.hasNearbyPermission()) {
            wifiDirectManager.startDiscovery()
        }
    }

    fun startWifiDirectDiscovery() {
        wifiDirectManager.startDiscovery()
    }

    fun connectWifiDirectPeer(deviceAddress: String) {
        wifiDirectManager.connectToDevice(deviceAddress)
    }

    fun connectByInviteCode(codeInput: String) {
        val endpoint = NodeCodeCodec.decodeEndpoint(codeInput)
        if (endpoint == null) {
            _events.tryEmit("Неверный код узла")
            return
        }
        when (endpoint.type) {
            DecodedCodeType.GLOBAL_MESH_TUNNEL -> {
                MeshTunnelEngine.initiateHolePunch(endpoint.host, endpoint.port)
                _events.tryEmit("Устанавливаем шифрованный Mesh-VPN канал…")
            }
            DecodedCodeType.LOCAL_TCP -> {
                connectDirect(endpoint.host, endpoint.port)
            }
        }
    }

    private fun handleWifiDirectGroupConnected(ownerHost: String, isGroupOwner: Boolean) {
        scope.launch {
            val refreshedIp = NetworkAddressHelper.getLocalIpv4Address()
            _localNode.update { it.copy(localIp = refreshedIp) }
            discoveryManager.triggerRescan()
            if (!isGroupOwner) {
                for (port in 50500..50510) {
                    val connected = runCatching {
                        val socket = Socket()
                        socket.connect(InetSocketAddress(ownerHost, port), 1800)
                        handleConnectedSocket(socket, provisionalPeerId = null)
                        true
                    }.getOrDefault(false)
                    if (connected) break
                }
            }
        }
    }

    fun connectDirect(host: String, port: Int) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty() || port !in 1..65535) {
            _events.tryEmit("Некорректный адрес подключения")
            return
        }
        scope.launch {
            val existingByEndpoint = _peers.value.firstOrNull {
                it.host == cleanHost && it.tcpPort == port && it.connectionState == PeerConnectionState.CONNECTED
            }
            if (existingByEndpoint != null) return@launch

            val tempId = "direct-$cleanHost:$port"
            upsertPeer(
                PeerNode(
                    id = tempId,
                    displayName = "Собеседник",
                    host = cleanHost,
                    tcpPort = port,
                    connectionState = PeerConnectionState.CONNECTING
                )
            )

            runCatching {
                val socket = Socket()
                socket.connect(InetSocketAddress(cleanHost, port), CONNECT_TIMEOUT_MS)
                handleConnectedSocket(socket, provisionalPeerId = tempId)
            }.onFailure { error ->
                Log.w(TAG, "Direct connect failed to $cleanHost:$port: ${error.message}")
                removeProvisionalPeer(tempId)
                _events.tryEmit("Узел не отвечает — проверьте код и сеть")
            }
        }
    }

    fun ensurePeerConnected(peerId: String) {
        val existingSession = sessions[peerId]
        if (existingSession != null && existingSession.isActive()) return
        val peer = _peers.value.firstOrNull { it.id == peerId } ?: return
        if (peer.viaNodeId != null && sessions[peer.viaNodeId]?.isActive() == true) {
            return // Reachable via multi-hop mesh relay!
        }
        if (peer.host.isBlank() || peer.tcpPort <= 0) return

        updatePeerState(peerId, PeerConnectionState.CONNECTING)
        scope.launch {
            runCatching {
                val socket = Socket()
                socket.connect(InetSocketAddress(peer.host, peer.tcpPort), CONNECT_TIMEOUT_MS)
                handleConnectedSocket(socket, provisionalPeerId = peerId)
            }.onFailure {
                updatePeerState(peerId, PeerConnectionState.DISCOVERED)
            }
        }
    }

    fun markPeerRead(conversationId: String) {
        if (GroupRoom.isGroupConversation(conversationId)) {
            val roomId = GroupRoom.extractRoomId(conversationId)
            _groups.update { list ->
                list.map { if (it.roomId == roomId) it.copy(unreadCount = 0) else it }
            }
        } else {
            _peers.update { list ->
                list.map { if (it.id == conversationId) it.copy(unreadCount = 0) else it }
            }
        }
    }

    fun createGroupRoom(name: String, memberPeerIds: List<String>): GroupRoom? {
        val cleanName = name.trim().take(40)
        val distinctMembers = (memberPeerIds + nodeId).distinct()
        if (cleanName.isEmpty() || distinctMembers.size < 2) {
            _events.tryEmit("Укажите название и выберите хотя бы 1 участника")
            return null
        }

        val room = GroupRoom(
            roomId = UUID.randomUUID().toString(),
            name = cleanName,
            memberIds = distinctMembers,
            createdAt = System.currentTimeMillis()
        )
        upsertGroupRoom(room)

        val me = _localNode.value
        val invite = P2pPacket.GroupInvite(
            roomId = room.roomId,
            roomName = room.name,
            memberIds = room.memberIds,
            creatorId = me.nodeId,
            creatorName = me.displayName,
            createdAt = room.createdAt
        )
        scope.launch {
            room.memberIds.filter { it != nodeId }.forEach { targetId ->
                sendPacketToPeer(targetId, invite)
            }
        }
        return room
    }

    fun sendTextMessage(conversationId: String, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val me = _localNode.value
        val msgId = UUID.randomUUID().toString()
        val timestamp = System.currentTimeMillis()
        val roomId = if (GroupRoom.isGroupConversation(conversationId)) {
            GroupRoom.extractRoomId(conversationId)
        } else {
            ""
        }

        val localMsg = ChatMessage(
            id = msgId,
            peerId = conversationId,
            senderId = me.nodeId,
            senderName = me.displayName,
            text = trimmed,
            timestamp = timestamp,
            isFromMe = true,
            delivered = false
        )
        appendMessage(conversationId, localMsg)

        scope.launch {
            val packet = P2pPacket.TextMessage(
                messageId = msgId,
                senderId = me.nodeId,
                senderName = me.displayName,
                text = trimmed,
                timestamp = timestamp,
                roomId = roomId
            )
            if (roomId.isNotBlank()) {
                val targets = resolveGroupTargets(roomId)
                var deliveredAny = false
                targets.forEach { targetId ->
                    if (sendPacketToPeer(targetId, packet)) deliveredAny = true
                }
                if (deliveredAny) markMessageDelivered(conversationId, msgId)
                else _events.tryEmit("Участники группы сейчас не в сети")
            } else if (!sendPacketToPeer(conversationId, packet)) {
                _events.tryEmit("Нет активного маршрута к узлу")
            }
        }
    }

    fun sendMediaMessage(
        conversationId: String,
        uri: Uri,
        forceDocumentMode: Boolean = false,
        caption: String = ""
    ) {
        scope.launch {
            when (val prepared = MediaTransferHelper.prepareOutgoingMedia(appContext, uri, forceDocumentMode)) {
                is MediaPrepareResult.TooLarge -> {
                    _events.tryEmit("Файл слишком большой для P2P-передачи (максимум 25 МБ)")
                }
                is MediaPrepareResult.Failed -> {
                    _events.tryEmit("Не удалось прочитать выбранный файл")
                }
                is MediaPrepareResult.Ready -> {
                    dispatchPreparedAttachment(conversationId, prepared.attachment, caption)
                }
            }
        }
    }

    fun sendVoiceMessage(conversationId: String, file: File, durationMs: Long) {
        scope.launch {
            when (val prepared = MediaTransferHelper.prepareVoiceAttachment(file, durationMs)) {
                is MediaPrepareResult.Ready -> {
                    dispatchPreparedAttachment(conversationId, prepared.attachment, "")
                }
                is MediaPrepareResult.TooLarge -> {
                    _events.tryEmit("Голосовое сообщение слишком большое")
                }
                is MediaPrepareResult.Failed -> {
                    _events.tryEmit("Не удалось сохранить голосовое сообщение")
                }
            }
        }
    }

    private suspend fun dispatchPreparedAttachment(
        conversationId: String,
        att: PreparedMediaAttachment,
        caption: String
    ) {
        val me = _localNode.value
        val msgId = UUID.randomUUID().toString()
        val transferId = UUID.randomUUID().toString()
        val timestamp = System.currentTimeMillis()
        val roomId = if (GroupRoom.isGroupConversation(conversationId)) {
            GroupRoom.extractRoomId(conversationId)
        } else {
            ""
        }

        val localMsg = ChatMessage(
            id = msgId,
            peerId = conversationId,
            senderId = me.nodeId,
            senderName = me.displayName,
            text = caption.trim(),
            timestamp = timestamp,
            isFromMe = true,
            delivered = false,
            mediaType = att.mediaType,
            mediaLocalPath = att.localFile.absolutePath,
            mediaMimeType = att.mimeType,
            mediaFileName = att.fileName,
            mediaSizeBytes = att.bytes.size.toLong(),
            mediaDurationMs = att.durationMs
        )
        appendMessage(conversationId, localMsg)

        val targets = if (roomId.isNotBlank()) {
            resolveGroupTargets(roomId)
        } else {
            listOf(conversationId)
        }
        if (targets.isEmpty()) {
            _events.tryEmit("Нет участников в сети для доставки")
            return
        }

        val chunkSize = MediaTransferHelper.CHUNK_SIZE_BYTES
        val totalChunks = maxOf(1, (att.bytes.size + chunkSize - 1) / chunkSize)
        val initPacket = P2pPacket.MediaInit(
            messageId = msgId,
            transferId = transferId,
            senderId = me.nodeId,
            senderName = me.displayName,
            mediaType = att.mediaType,
            mimeType = att.mimeType,
            fileName = att.fileName,
            totalBytes = att.bytes.size.toLong(),
            totalChunks = totalChunks,
            timestamp = timestamp,
            caption = caption.trim(),
            durationMs = att.durationMs,
            roomId = roomId
        )

        var sentInit = false
        targets.forEach { targetId ->
            if (sendPacketToPeer(targetId, initPacket)) sentInit = true
        }
        if (!sentInit) {
            _events.tryEmit("Нет активного маршрута к узлу")
            return
        }

        var offset = 0
        for (idx in 0 until totalChunks) {
            val len = minOf(chunkSize, att.bytes.size - offset)
            val chunkB64 = if (len > 0) {
                MediaTransferHelper.encodeChunk(att.bytes, offset, len)
            } else {
                ""
            }
            offset += len
            val chunkPkt = P2pPacket.MediaChunk(transferId, idx, chunkB64)
            var sentAnyChunk = false
            targets.forEach { targetId ->
                if (sendPacketToPeer(targetId, chunkPkt)) sentAnyChunk = true
            }
            if (!sentAnyChunk) {
                _events.tryEmit("Передача файла прервана — узел отключился")
                return
            }
            if (totalChunks > 1) {
                val hasActiveTcp = targets.any { sessions[it]?.isActive() == true }
                if (hasActiveTcp) {
                    if (idx % 8 == 7) delay(2L)
                } else {
                    delay(8L)
                }
            }
        }
        if (roomId.isNotBlank()) {
            markMessageDelivered(conversationId, msgId)
        }
    }

    private fun resolveGroupTargets(roomId: String): List<String> {
        val room = _groups.value.firstOrNull { it.roomId == roomId }
        val explicit = room?.memberIds.orEmpty().filter { it != nodeId }
        return if (explicit.isNotEmpty()) explicit else _peers.value.map { it.id }
    }

    fun sendTyping(conversationId: String, isTyping: Boolean) {
        if (GroupRoom.isGroupConversation(conversationId)) return
        scope.launch {
            sendPacketToPeer(conversationId, P2pPacket.Typing(senderId = nodeId, isTyping = isTyping))
        }
    }

    fun startVoiceCall(peerId: String, isVideo: Boolean = false) {
        if (GroupRoom.isGroupConversation(peerId)) {
            _events.tryEmit("Видео и звонки доступны в личных чатах")
            return
        }
        if (_callState.value !is CallState.Idle) return
        val peer = _peers.value.firstOrNull { it.id == peerId } ?: return
        val callId = UUID.randomUUID().toString()
        val myUdpPort = voiceCallEngine.ensureSocketOpen()

        val callKey = e2eeManager.getSession(peerId)?.callKey
        _callState.value = CallState.Outgoing(
            callId = callId,
            peerId = peer.id,
            peerName = peer.displayName,
            peerHost = peer.host,
            isVideoCall = isVideo,
            isE2eeEncrypted = callKey != null
        )

        scope.launch {
            val sent = sendPacketToPeer(
                peerId,
                P2pPacket.CallInvite(
                    callId = callId,
                    callerId = nodeId,
                    callerName = _localNode.value.displayName,
                    udpPort = myUdpPort,
                    isVideo = isVideo,
                    ecdhPubKey = e2eeManager.localPublicKeyB64
                )
            )
            if (!sent) {
                _callState.value = CallState.Idle
                _events.tryEmit("Не удалось дозвониться до ${peer.displayName}")
            }
        }
    }

    fun acceptIncomingCall() {
        val incoming = _callState.value as? CallState.Incoming ?: return
        val myUdpPort = voiceCallEngine.ensureSocketOpen()
        voiceCallEngine.stopRingtoneAlert()
        EtherNotificationHelper.cancelCallNotification(appContext)

        val audioHost = resolveAudioTargetHost(incoming.peerId, incoming.peerHost)
        val callKey = e2eeManager.getSession(incoming.peerId)?.callKey
        _callState.value = CallState.Connected(
            callId = incoming.callId,
            peerId = incoming.peerId,
            peerName = incoming.peerName,
            peerHost = audioHost,
            remoteUdpPort = incoming.remoteUdpPort,
            startedAtMillis = System.currentTimeMillis(),
            isVideoCall = incoming.isVideoCall,
            isCameraOn = incoming.isVideoCall,
            isSpeakerOn = incoming.isVideoCall,
            isE2eeEncrypted = callKey != null
        )
        startCallMediaSession(
            peerId = incoming.peerId,
            audioHost = audioHost,
            remoteUdpPort = incoming.remoteUdpPort,
            isVideo = incoming.isVideoCall,
            callKey = callKey
        )

        scope.launch {
            sendPacketToPeer(
                incoming.peerId,
                P2pPacket.CallAccept(
                    callId = incoming.callId,
                    udpPort = myUdpPort,
                    isVideo = incoming.isVideoCall,
                    ecdhPubKey = e2eeManager.localPublicKeyB64
                )
            )
        }
    }

    fun rejectIncomingCall() {
        val incoming = _callState.value as? CallState.Incoming ?: return
        voiceCallEngine.stopRingtoneAlert()
        EtherNotificationHelper.cancelCallNotification(appContext)
        _callState.value = CallState.Idle

        scope.launch {
            sendPacketToPeer(incoming.peerId, P2pPacket.CallReject(incoming.callId))
        }
    }

    fun endActiveCall() {
        voiceCallEngine.stopRingtoneAlert()
        voiceCallEngine.stopAudioSession()
        EtherNotificationHelper.cancelCallNotification(appContext)
        val current = _callState.value
        _callState.value = CallState.Idle

        val (peerId, callId) = when (current) {
            is CallState.Outgoing -> current.peerId to current.callId
            is CallState.Connected -> current.peerId to current.callId
            is CallState.Incoming -> current.peerId to current.callId
            CallState.Idle -> return
        }
        scope.launch {
            sendPacketToPeer(peerId, P2pPacket.CallEnd(callId))
        }
    }

    fun toggleMute() {
        val current = _callState.value as? CallState.Connected ?: return
        val newMuted = !current.isMuted
        voiceCallEngine.setMuted(newMuted)
        _callState.value = current.copy(isMuted = newMuted)
    }

    fun toggleSpeaker() {
        val current = _callState.value as? CallState.Connected ?: return
        val newSpeaker = !current.isSpeakerOn
        voiceCallEngine.setSpeakerphoneOn(newSpeaker)
        _callState.value = current.copy(isSpeakerOn = newSpeaker)
    }

    fun toggleCallCamera() {
        val current = _callState.value as? CallState.Connected ?: return
        val enableCam = !current.isCameraOn
        _callState.value = current.copy(
            isCameraOn = enableCam,
            isVideoCall = current.isVideoCall || enableCam
        )
    }

    fun sendVideoFrameJpeg(jpegBytes: ByteArray) {
        voiceCallEngine.sendVideoFrameJpeg(jpegBytes)
    }

    fun shutdown() {
        isStarted = false
        endActiveCall()
        discoveryManager.stop()
        wifiDirectManager.stop()
        MeshTunnelEngine.shutdown()
        acceptJob?.cancel()
        ipRefreshJob?.cancel()
        gossipJob?.cancel()
        runCatching { serverSocket?.close() }
        sessions.values.forEach { it.close() }
        sessions.clear()
        voiceCallEngine.releaseAll()
    }

    private suspend fun sendPacketToPeer(peerId: String, packet: P2pPacket): Boolean {
        val outboundPacket = wrapWithE2eeIfReady(peerId, packet)
        val directSession = sessions[peerId]?.takeIf { it.isActive() }
        if (directSession != null) {
            directSession.send(outboundPacket)
            return true
        }

        // For large media packets, prefer establishing a direct TCP session before UDP mesh relay
        val isLargeMedia = packet is P2pPacket.MediaInit || packet is P2pPacket.MediaChunk
        if (isLargeMedia) {
            val openedTcp = ensureOrGetSession(peerId)
            if (openedTcp != null) {
                openedTcp.send(outboundPacket)
                return true
            }
        }

        // Try encrypted Mesh-VPN UDP tunnel (works across NAT / STUN hole punch + multi-hop UDP!)
        val wrappedForTunnel = JSONObject().apply {
            put("senderId", nodeId)
            put("payload", outboundPacket.toJsonString())
        }.toString()
        if (MeshTunnelEngine.sendAppFrame(peerId, wrappedForTunnel)) {
            return true
        }

        // Try TCP multi-hop relay via intermediate mesh peer
        val peer = _peers.value.firstOrNull { it.id == peerId }
        val viaId = peer?.viaNodeId
        if (viaId != null) {
            val relaySession = sessions[viaId]?.takeIf { it.isActive() }
            if (relaySession != null) {
                relaySession.send(
                    P2pPacket.MeshRelay(
                        targetPeerId = peerId,
                        senderId = nodeId,
                        ttl = 4,
                        innerPayload = outboundPacket.toJsonString()
                    )
                )
                return true
            }
        }

        // Fallback: open direct TCP socket if endpoint known (skipped if already tried above)
        if (!isLargeMedia) {
            val opened = ensureOrGetSession(peerId)
            if (opened != null) {
                opened.send(outboundPacket)
                return true
            }
        }
        return false
    }

    private fun wrapWithE2eeIfReady(peerId: String, packet: P2pPacket): P2pPacket {
        val shouldEncrypt = packet !is P2pPacket.Hello &&
            packet !is P2pPacket.KeyExchange &&
            packet !is P2pPacket.CallInvite &&
            packet !is P2pPacket.CallAccept &&
            packet !is P2pPacket.MeshGossip &&
            packet !is P2pPacket.MeshRelay &&
            packet !is P2pPacket.EncryptedEnvelope
        if (!shouldEncrypt) return packet

        val cipherB64 = e2eeManager.encryptStringForPeer(peerId, packet.toJsonString()) ?: return packet
        return P2pPacket.EncryptedEnvelope(
            senderId = nodeId,
            ciphertextB64 = cipherB64
        )
    }

    private suspend fun ensureOrGetSession(peerId: String): PeerSession? {
        sessions[peerId]?.takeIf { it.isActive() }?.let { return it }
        val peer = _peers.value.firstOrNull { it.id == peerId } ?: return null
        if (peer.host.isBlank() || peer.tcpPort <= 0) return null
        val now = System.currentTimeMillis()
        val lastFail = failedConnectCooldown[peerId]
        if (lastFail != null && now - lastFail < FAILED_CONNECT_COOLDOWN_MS) {
            return null
        }
        return runCatching {
            val socket = Socket()
            socket.connect(InetSocketAddress(peer.host, peer.tcpPort), CONNECT_TIMEOUT_MS)
            failedConnectCooldown.remove(peerId)
            handleConnectedSocket(socket, provisionalPeerId = peerId)
        }.onFailure {
            failedConnectCooldown[peerId] = System.currentTimeMillis()
        }.getOrNull()
    }

    private suspend fun handleIncomingSocket(socket: Socket) {
        handleConnectedSocket(socket, provisionalPeerId = null)
    }

    private suspend fun handleConnectedSocket(
        socket: Socket,
        provisionalPeerId: String?
    ): PeerSession {
        socket.tcpNoDelay = true
        runCatching { socket.keepAlive = true }
        val remoteIp = socket.inetAddress?.hostAddress ?: "0.0.0.0"
        val session = PeerSession(socket = socket, remoteIp = remoteIp)

        val me = _localNode.value
        session.send(
            P2pPacket.Hello(
                nodeId = me.nodeId,
                displayName = me.displayName,
                tcpPort = me.tcpPort,
                udpPort = me.udpPort,
                ecdhPubKey = e2eeManager.localPublicKeyB64
            )
        )

        scope.launch {
            readSessionLoop(session, provisionalPeerId)
        }
        return session
    }

    private suspend fun readSessionLoop(session: PeerSession, provisionalPeerId: String?) {
        var resolvedPeerId: String? = provisionalPeerId?.takeIf { !it.startsWith("direct-") }
        try {
            val reader = BufferedReader(InputStreamReader(session.socket.getInputStream(), Charsets.UTF_8))
            while (session.isActive()) {
                val line = reader.readLine() ?: break
                val packet = P2pPacket.parse(line) ?: continue
                when (packet) {
                    is P2pPacket.Hello -> {
                        if (provisionalPeerId != null && provisionalPeerId != packet.nodeId) {
                            removeProvisionalPeer(provisionalPeerId)
                        }
                        resolvedPeerId = packet.nodeId
                        val previous = sessions.put(packet.nodeId, session)
                        if (previous != null && previous !== session) {
                            previous.close()
                        }
                        val e2eeSession = registerPeerE2eeKey(packet.nodeId, packet.ecdhPubKey)
                        upsertPeer(
                            PeerNode(
                                id = packet.nodeId,
                                displayName = packet.displayName,
                                host = session.remoteIp,
                                tcpPort = packet.tcpPort,
                                udpPort = packet.udpPort,
                                meshIp = MeshCrypto.deriveMeshIp(packet.nodeId),
                                hops = 1,
                                viaNodeId = null,
                                connectionState = PeerConnectionState.CONNECTED,
                                lastSeenAt = System.currentTimeMillis(),
                                isE2eeActive = e2eeSession != null,
                                safetyFingerprint = e2eeSession?.safetyFingerprint.orEmpty()
                            )
                        )
                        broadcastMeshGossip()
                    }

                    is P2pPacket.KeyExchange -> {
                        if (packet.nodeId.isNotBlank() && packet.nodeId != nodeId) {
                            resolvedPeerId = resolvedPeerId ?: packet.nodeId
                            val prevKey = e2eeManager.getSession(packet.nodeId)?.peerPublicKeyB64
                            registerPeerE2eeKey(packet.nodeId, packet.ecdhPubKey)
                            if (prevKey != packet.ecdhPubKey) {
                                session.send(P2pPacket.KeyExchange(nodeId, e2eeManager.localPublicKeyB64))
                            }
                        }
                    }

                    is P2pPacket.MeshGossip -> {
                        val viaId = resolvedPeerId ?: packet.senderId
                        ingestTcpGossip(packet.entries, viaId)
                    }

                    is P2pPacket.MeshRelay -> {
                        handleMeshRelayPacket(packet)
                    }

                    else -> {
                        val peerId = resolvedPeerId ?: continue
                        processIncomingPacket(
                            packet = packet,
                            senderPeerId = peerId,
                            remoteIp = session.remoteIp,
                            reply = { resp -> scope.launch { sendPacketToPeer(peerId, resp) } }
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Peer session ended (${session.remoteIp}): ${e.message}")
        } finally {
            session.close()
            if (resolvedPeerId != null) {
                sessions.remove(resolvedPeerId, session)
                pendingIncomingMedia.entries.removeIf { it.value.senderPeerId == resolvedPeerId }
                updatePeerState(resolvedPeerId, PeerConnectionState.DISCOVERED)
                val activeCall = _callState.value
                val callPeerId = when (activeCall) {
                    is CallState.Outgoing -> activeCall.peerId
                    is CallState.Incoming -> activeCall.peerId
                    is CallState.Connected -> activeCall.peerId
                    CallState.Idle -> null
                }
                if (callPeerId == resolvedPeerId) {
                    voiceCallEngine.stopRingtoneAlert()
                    voiceCallEngine.stopAudioSession()
                    _callState.value = CallState.Idle
                }
            }
        }
    }

    private suspend fun handleMeshRelayPacket(relay: P2pPacket.MeshRelay) {
        if (relay.targetPeerId == nodeId) {
            val inner = P2pPacket.parse(relay.innerPayload) ?: return
            val remoteIp = _peers.value.firstOrNull { it.id == relay.senderId }?.host ?: ""
            processIncomingPacket(
                packet = inner,
                senderPeerId = relay.senderId,
                remoteIp = remoteIp,
                reply = { resp -> scope.launch { sendPacketToPeer(relay.senderId, resp) } }
            )
        } else if (relay.ttl > 1) {
            sendPacketToPeer(
                relay.targetPeerId,
                relay.copy(ttl = relay.ttl - 1)
            )
        }
    }

    private fun processIncomingPacket(
        packet: P2pPacket,
        senderPeerId: String,
        remoteIp: String,
        reply: (P2pPacket) -> Unit,
        allowEncryptedUnwrap: Boolean = true
    ) {
        when (packet) {
            is P2pPacket.KeyExchange -> {
                if (packet.nodeId.isNotBlank() && packet.nodeId != nodeId) {
                    val prevKey = e2eeManager.getSession(senderPeerId)?.peerPublicKeyB64
                    registerPeerE2eeKey(senderPeerId, packet.ecdhPubKey)
                    if (prevKey != packet.ecdhPubKey) {
                        reply(P2pPacket.KeyExchange(nodeId, e2eeManager.localPublicKeyB64))
                    }
                }
            }

            is P2pPacket.EncryptedEnvelope -> {
                if (!allowEncryptedUnwrap) return
                val decryptedJson = e2eeManager.decryptStringFromPeer(senderPeerId, packet.ciphertextB64) ?: return
                val inner = P2pPacket.parse(decryptedJson) ?: return
                if (inner is P2pPacket.EncryptedEnvelope) return
                processIncomingPacket(
                    packet = inner,
                    senderPeerId = senderPeerId,
                    remoteIp = remoteIp,
                    reply = reply,
                    allowEncryptedUnwrap = false
                )
            }
            is P2pPacket.TextMessage -> {
                val convId = if (packet.roomId.isNotBlank()) {
                    ensureGroupRoomExists(packet.roomId, listOf(senderPeerId, nodeId))
                    "${GroupRoom.GROUP_CONVERSATION_PREFIX}${packet.roomId}"
                } else {
                    senderPeerId
                }
                val msg = ChatMessage(
                    id = packet.messageId,
                    peerId = convId,
                    senderId = packet.senderId,
                    senderName = packet.senderName,
                    text = packet.text,
                    timestamp = packet.timestamp,
                    isFromMe = false,
                    delivered = true
                )
                appendMessage(convId, msg)
                incrementUnread(convId)
                clearTyping(senderPeerId)
                EtherNotificationHelper.notifyIncomingMessage(
                    context = appContext,
                    conversationId = convId,
                    senderTitle = packet.senderName,
                    previewText = packet.text
                )
                reply(P2pPacket.DeliveryAck(packet.messageId))
            }

            is P2pPacket.GroupInvite -> {
                val room = GroupRoom(
                    roomId = packet.roomId,
                    name = packet.roomName,
                    memberIds = (packet.memberIds + nodeId).distinct(),
                    createdAt = packet.createdAt,
                    unreadCount = 1
                )
                upsertGroupRoom(room)
                EtherNotificationHelper.notifyIncomingMessage(
                    context = appContext,
                    conversationId = room.conversationId,
                    senderTitle = packet.roomName,
                    previewText = "${packet.creatorName} пригласил(а) вас в группу"
                )
            }

            is P2pPacket.MediaInit -> {
                if (packet.totalChunks in 1..2048 && packet.totalBytes in 0L..MediaTransferHelper.MAX_MEDIA_BYTES) {
                    pendingIncomingMedia[packet.transferId] = IncomingMediaBuffer(
                        init = packet,
                        senderPeerId = senderPeerId
                    )
                }
            }

            is P2pPacket.MediaChunk -> {
                val buffer = pendingIncomingMedia[packet.transferId] ?: return
                val decoded = MediaTransferHelper.decodeChunk(packet.dataBase64) ?: return
                val assembled = buffer.addChunk(packet.chunkIndex, decoded)
                if (assembled != null) {
                    pendingIncomingMedia.remove(packet.transferId)
                    val init = buffer.init
                    val convId = if (init.roomId.isNotBlank()) {
                        ensureGroupRoomExists(init.roomId, listOf(buffer.senderPeerId, nodeId))
                        "${GroupRoom.GROUP_CONVERSATION_PREFIX}${init.roomId}"
                    } else {
                        buffer.senderPeerId
                    }
                    val savedFile = MediaTransferHelper.saveIncomingMedia(
                        context = appContext,
                        transferId = init.transferId,
                        mediaType = init.mediaType,
                        mimeType = init.mimeType,
                        fileName = init.fileName,
                        bytes = assembled
                    )
                    val msg = ChatMessage(
                        id = init.messageId,
                        peerId = convId,
                        senderId = init.senderId,
                        senderName = init.senderName,
                        text = init.caption,
                        timestamp = init.timestamp,
                        isFromMe = false,
                        delivered = true,
                        mediaType = init.mediaType,
                        mediaLocalPath = savedFile.absolutePath,
                        mediaMimeType = init.mimeType,
                        mediaFileName = init.fileName,
                        mediaSizeBytes = assembled.size.toLong(),
                        mediaDurationMs = init.durationMs
                    )
                    appendMessage(convId, msg)
                    incrementUnread(convId)
                    clearTyping(buffer.senderPeerId)
                    val label = when (init.mediaType) {
                        MessageMediaType.IMAGE -> "📷 Фото"
                        MessageMediaType.GIF -> "🎞️ GIF"
                        MessageMediaType.VIDEO -> "🎬 Видео"
                        MessageMediaType.AUDIO -> "🎤 Голосовое сообщение"
                        MessageMediaType.FILE -> "📎 ${init.fileName}"
                        MessageMediaType.TEXT -> init.caption
                    }
                    EtherNotificationHelper.notifyIncomingMessage(
                        context = appContext,
                        conversationId = convId,
                        senderTitle = init.senderName,
                        previewText = label
                    )
                    reply(P2pPacket.DeliveryAck(init.messageId))
                }
            }

            is P2pPacket.DeliveryAck -> {
                markMessageDeliveredAnywhere(senderPeerId, packet.messageId)
            }

            is P2pPacket.Typing -> {
                setPeerTyping(senderPeerId, packet.isTyping)
            }

            is P2pPacket.CallInvite -> {
                if (packet.ecdhPubKey.isNotBlank()) {
                    registerPeerE2eeKey(senderPeerId, packet.ecdhPubKey)
                }
                if (_callState.value !is CallState.Idle) {
                    reply(P2pPacket.CallReject(packet.callId))
                } else {
                    val hasE2ee = e2eeManager.hasSessionKey(senderPeerId)
                    _callState.value = CallState.Incoming(
                        callId = packet.callId,
                        peerId = senderPeerId,
                        peerName = packet.callerName,
                        peerHost = remoteIp,
                        remoteUdpPort = packet.udpPort,
                        isVideoCall = packet.isVideo,
                        isE2eeEncrypted = hasE2ee
                    )
                    voiceCallEngine.startRingtoneAlert()
                    EtherNotificationHelper.notifyIncomingCall(
                        context = appContext,
                        callerName = packet.callerName,
                        isVideo = packet.isVideo
                    )
                }
            }

            is P2pPacket.CallAccept -> {
                if (packet.ecdhPubKey.isNotBlank()) {
                    registerPeerE2eeKey(senderPeerId, packet.ecdhPubKey)
                }
                val outgoing = _callState.value as? CallState.Outgoing
                if (outgoing != null && outgoing.callId == packet.callId) {
                    val audioHost = resolveAudioTargetHost(
                        outgoing.peerId,
                        outgoing.peerHost.ifBlank { remoteIp }
                    )
                    val isVideo = outgoing.isVideoCall || packet.isVideo
                    val callKey = e2eeManager.getSession(outgoing.peerId)?.callKey
                    _callState.value = CallState.Connected(
                        callId = outgoing.callId,
                        peerId = outgoing.peerId,
                        peerName = outgoing.peerName,
                        peerHost = audioHost,
                        remoteUdpPort = packet.udpPort,
                        startedAtMillis = System.currentTimeMillis(),
                        isVideoCall = isVideo,
                        isCameraOn = isVideo,
                        isSpeakerOn = isVideo,
                        isE2eeEncrypted = callKey != null
                    )
                    startCallMediaSession(
                        peerId = outgoing.peerId,
                        audioHost = audioHost,
                        remoteUdpPort = packet.udpPort,
                        isVideo = isVideo,
                        callKey = callKey
                    )
                }
            }

            is P2pPacket.CallReject -> {
                val current = _callState.value
                if (current is CallState.Outgoing && current.callId == packet.callId) {
                    _callState.value = CallState.Idle
                    EtherNotificationHelper.cancelCallNotification(appContext)
                    _events.tryEmit("Вызов отклонён")
                }
            }

            is P2pPacket.CallEnd -> {
                val current = _callState.value
                val matches = when (current) {
                    is CallState.Incoming -> current.callId == packet.callId
                    is CallState.Outgoing -> current.callId == packet.callId
                    is CallState.Connected -> current.callId == packet.callId
                    CallState.Idle -> false
                }
                if (matches) {
                    voiceCallEngine.stopRingtoneAlert()
                    voiceCallEngine.stopAudioSession()
                    EtherNotificationHelper.cancelCallNotification(appContext)
                    _callState.value = CallState.Idle
                    _events.tryEmit("Звонок завершён")
                }
            }

            else -> {}
        }
    }

    private fun startCallMediaSession(
        peerId: String,
        audioHost: String,
        remoteUdpPort: Int,
        isVideo: Boolean,
        callKey: javax.crypto.SecretKey?
    ) {
        val peer = _peers.value.firstOrNull { it.id == peerId }
        val hasDirectLan = isPrivateLanIp(audioHost) && peer?.viaNodeId == null
        val preferTunnel = peer?.viaNodeId != null ||
            audioHost.isBlank() ||
            (MeshTunnelEngine.hasPeer(peerId) && !hasDirectLan)

        voiceCallEngine.startAudioSession(
            remotePeerId = peerId,
            remoteHost = audioHost,
            remoteUdpPort = remoteUdpPort,
            speakerDefault = isVideo,
            sessionCallKey = callKey,
            preferTunnel = preferTunnel,
            tunnelSendFn = { mediaBytes -> MeshTunnelEngine.sendCallMedia(peerId, mediaBytes) }
        )
    }

    private fun resolveAudioTargetHost(peerId: String, fallbackHost: String): String {
        val peer = _peers.value.firstOrNull { it.id == peerId }
        if (peer?.viaNodeId != null) return ""
        val candidate = peer?.host?.takeIf { it.isNotBlank() && !it.startsWith("10.77.") }
            ?: fallbackHost.takeIf { it.isNotBlank() && !it.startsWith("10.77.") }
        return candidate.orEmpty()
    }

    private fun isPrivateLanIp(host: String): Boolean {
        if (host.isBlank()) return false
        return host.startsWith("192.168.") ||
            (host.startsWith("10.") && !host.startsWith("10.77.")) ||
            PRIVATE_172_REGEX.containsMatchIn(host)
    }

    private fun broadcastMeshGossip() {
        val entries = _peers.value
            .filter { it.connectionState == PeerConnectionState.CONNECTED && it.hops <= 2 }
            .map {
                MeshGossipEntry(
                    nodeId = it.id,
                    displayName = it.displayName,
                    meshIp = it.meshIp.ifBlank { MeshCrypto.deriveMeshIp(it.id) },
                    hops = it.hops
                )
            }
        if (entries.isEmpty()) return
        val packet = P2pPacket.MeshGossip(senderId = nodeId, entries = entries)
        sessions.values.forEach { session ->
            if (session.isActive()) {
                scope.launch { session.send(packet) }
            }
        }
    }

    private fun evictStaleIncomingMedia() {
        val now = System.currentTimeMillis()
        pendingIncomingMedia.entries.removeIf {
            now - it.value.lastActivityMs > INCOMING_MEDIA_TTL_MS
        }
    }

    private fun ingestTcpGossip(entries: List<MeshGossipEntry>, viaId: String) {
        val viaPeer = _peers.value.firstOrNull { it.id == viaId } ?: return
        for (entry in entries) {
            if (entry.nodeId == nodeId || entry.nodeId == viaId) continue
            val existing = _peers.value.firstOrNull { it.id == entry.nodeId }
            val newHops = entry.hops + 1
            if (existing == null || (existing.connectionState != PeerConnectionState.CONNECTED && existing.hops > newHops)) {
                upsertPeer(
                    PeerNode(
                        id = entry.nodeId,
                        displayName = entry.displayName,
                        host = viaPeer.host,
                        tcpPort = 0,
                        udpPort = 0,
                        meshIp = entry.meshIp.ifBlank { MeshCrypto.deriveMeshIp(entry.nodeId) },
                        hops = newHops,
                        viaNodeId = viaId,
                        connectionState = PeerConnectionState.CONNECTED,
                        lastSeenAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    private fun handleMeshTunnelPeerSeen(meshPeer: MeshTunnelPeer) {
        if (meshPeer.nodeId == nodeId) return
        upsertPeer(
            PeerNode(
                id = meshPeer.nodeId,
                displayName = meshPeer.displayName,
                host = meshPeer.endpointHost,
                tcpPort = meshPeer.tcpPort,
                udpPort = meshPeer.voiceUdpPort,
                meshIp = meshPeer.meshIp,
                hops = meshPeer.hops,
                viaNodeId = meshPeer.viaNodeId,
                pingMs = meshPeer.pingMs,
                connectionState = PeerConnectionState.CONNECTED,
                lastSeenAt = meshPeer.lastSeenAt
            )
        )
        if (!e2eeManager.hasSessionKey(meshPeer.nodeId)) {
            scope.launch {
                sendPacketToPeer(
                    meshPeer.nodeId,
                    P2pPacket.KeyExchange(nodeId, e2eeManager.localPublicKeyB64)
                )
            }
        }
    }

    private fun handleDiscoveredPeer(discovered: DiscoveredPeer) {
        if (discovered.nodeId == nodeId) return
        val existing = _peers.value.firstOrNull { it.id == discovered.nodeId }
        val state = if (sessions[discovered.nodeId]?.isActive() == true) {
            PeerConnectionState.CONNECTED
        } else {
            existing?.connectionState ?: PeerConnectionState.DISCOVERED
        }
        upsertPeer(
            PeerNode(
                id = discovered.nodeId,
                displayName = discovered.displayName,
                host = discovered.host,
                tcpPort = discovered.tcpPort,
                udpPort = discovered.udpPort,
                meshIp = existing?.meshIp?.ifBlank { MeshCrypto.deriveMeshIp(discovered.nodeId) }
                    ?: MeshCrypto.deriveMeshIp(discovered.nodeId),
                hops = existing?.hops ?: 1,
                viaNodeId = existing?.viaNodeId,
                pingMs = existing?.pingMs,
                connectionState = state,
                lastSeenAt = System.currentTimeMillis(),
                isTyping = existing?.isTyping ?: false,
                unreadCount = existing?.unreadCount ?: 0
            )
        )
    }

    private fun registerPeerE2eeKey(peerId: String, remotePubKeyB64: String): PeerE2eeSession? {
        val session = e2eeManager.registerPeerPublicKey(peerId, remotePubKeyB64) ?: return null
        _peers.update { list ->
            list.map {
                if (it.id == peerId) {
                    it.copy(
                        isE2eeActive = true,
                        safetyFingerprint = session.safetyFingerprint
                    )
                } else {
                    it
                }
            }
        }
        return session
    }

    private fun upsertPeer(peer: PeerNode) {
        val existingE2ee = e2eeManager.getSession(peer.id)
        var mergedPeerForSave: PeerNode? = null
        _peers.update { list ->
            val idx = list.indexOfFirst { it.id == peer.id }
            if (idx >= 0) {
                val old = list[idx]
                val updated = peer.copy(
                    unreadCount = old.unreadCount,
                    isTyping = old.isTyping,
                    isE2eeActive = peer.isE2eeActive || existingE2ee != null || old.isE2eeActive,
                    safetyFingerprint = peer.safetyFingerprint.ifBlank {
                        existingE2ee?.safetyFingerprint ?: old.safetyFingerprint
                    }
                )
                mergedPeerForSave = updated
                list.toMutableList().apply { this[idx] = updated }
            } else {
                val initialE2ee = peer.copy(
                    isE2eeActive = peer.isE2eeActive || existingE2ee != null,
                    safetyFingerprint = peer.safetyFingerprint.ifBlank {
                        existingE2ee?.safetyFingerprint.orEmpty()
                    }
                )
                mergedPeerForSave = initialE2ee
                list + initialE2ee
            }
        }
        val toPersist = mergedPeerForSave
        if (toPersist != null && !peer.id.startsWith("direct-")) {
            val sig = "${toPersist.displayName}|${toPersist.host}|${toPersist.tcpPort}|${toPersist.meshIp}"
            val now = System.currentTimeMillis()
            val prev = lastPeerPersistState[peer.id]
            if (prev == null || prev.second != sig || now - prev.first >= PEER_PERSIST_INTERVAL_MS) {
                lastPeerPersistState[peer.id] = now to sig
                scope.launch { repository.savePeer(toPersist) }
            }
        }
    }

    private fun upsertGroupRoom(room: GroupRoom) {
        _groups.update { list ->
            val idx = list.indexOfFirst { it.roomId == room.roomId }
            if (idx >= 0) {
                val old = list[idx]
                list.toMutableList().apply {
                    this[idx] = room.copy(unreadCount = old.unreadCount + room.unreadCount)
                }
            } else {
                listOf(room) + list
            }
        }
        scope.launch { repository.saveGroup(room) }
    }

    private fun ensureGroupRoomExists(roomId: String, memberIds: List<String>) {
        if (_groups.value.any { it.roomId == roomId }) return
        upsertGroupRoom(
            GroupRoom(
                roomId = roomId,
                name = "Группа ${roomId.take(4).uppercase()}",
                memberIds = memberIds.distinct(),
                createdAt = System.currentTimeMillis()
            )
        )
    }

    private fun removeProvisionalPeer(provisionalId: String) {
        _peers.update { list -> list.filterNot { it.id == provisionalId } }
    }

    private fun updatePeerState(peerId: String, newState: PeerConnectionState) {
        _peers.update { list ->
            list.map {
                if (it.id == peerId) it.copy(connectionState = newState) else it
            }
        }
    }

    private fun incrementUnread(conversationId: String) {
        if (GroupRoom.isGroupConversation(conversationId)) {
            val roomId = GroupRoom.extractRoomId(conversationId)
            _groups.update { list ->
                list.map {
                    if (it.roomId == roomId) it.copy(unreadCount = it.unreadCount + 1) else it
                }
            }
        } else {
            _peers.update { list ->
                list.map {
                    if (it.id == conversationId) it.copy(unreadCount = it.unreadCount + 1) else it
                }
            }
        }
    }

    private fun setPeerTyping(peerId: String, isTyping: Boolean) {
        _peers.update { list ->
            list.map {
                if (it.id == peerId) it.copy(isTyping = isTyping) else it
            }
        }
        typingClearJobs[peerId]?.cancel()
        if (isTyping) {
            typingClearJobs[peerId] = scope.launch {
                delay(3500L)
                clearTyping(peerId)
            }
        }
    }

    private fun clearTyping(peerId: String) {
        _peers.update { list ->
            list.map { if (it.id == peerId) it.copy(isTyping = false) else it }
        }
    }

    private fun appendMessage(conversationId: String, message: ChatMessage) {
        _messagesByPeer.update { map ->
            val current = map[conversationId].orEmpty()
            if (current.any { it.id == message.id }) map
            else map + (conversationId to (current + message))
        }
        scope.launch { repository.saveMessage(message) }
    }

    private fun markMessageDelivered(conversationId: String, messageId: String) {
        _messagesByPeer.update { map ->
            val current = map[conversationId] ?: return@update map
            map + (conversationId to current.map {
                if (it.id == messageId) it.copy(delivered = true) else it
            })
        }
        scope.launch { repository.markMessageDelivered(messageId) }
    }

    private fun markMessageDeliveredAnywhere(preferredConversationId: String, messageId: String) {
        _messagesByPeer.update { map ->
            val directList = map[preferredConversationId]
            if (directList != null && directList.any { it.id == messageId }) {
                return@update map + (preferredConversationId to directList.map {
                    if (it.id == messageId) it.copy(delivered = true) else it
                })
            }
            val matchedEntry = map.entries.firstOrNull { entry ->
                entry.value.any { it.id == messageId }
            } ?: return@update map
            map + (matchedEntry.key to matchedEntry.value.map {
                if (it.id == messageId) it.copy(delivered = true) else it
            })
        }
        scope.launch { repository.markMessageDelivered(messageId) }
    }

    private class PeerSession(
        val socket: Socket,
        val remoteIp: String
    ) {
        private val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
        private val writeLock = Any()

        @Volatile
        private var closed = false

        fun isActive(): Boolean = !closed && !socket.isClosed && socket.isConnected

        fun send(packet: P2pPacket) {
            if (!isActive()) return
            synchronized(writeLock) {
                runCatching {
                    writer.write(packet.toJsonString())
                    writer.newLine()
                    writer.flush()
                }.onFailure {
                    close()
                }
            }
        }

        fun close() {
            if (closed) return
            closed = true
            runCatching { socket.close() }
        }
    }

    private class IncomingMediaBuffer(
        val init: P2pPacket.MediaInit,
        val senderPeerId: String
    ) {
        private val chunks = arrayOfNulls<ByteArray>(init.totalChunks)
        private var receivedCount = 0

        @Volatile
        var lastActivityMs: Long = System.currentTimeMillis()
            private set

        @Synchronized
        fun addChunk(index: Int, data: ByteArray): ByteArray? {
            lastActivityMs = System.currentTimeMillis()
            if (index !in chunks.indices) return null
            if (chunks[index] == null) {
                chunks[index] = data
                receivedCount++
            }
            if (receivedCount < init.totalChunks) return null
            val expectedBytes = init.totalBytes.coerceIn(0L, MediaTransferHelper.MAX_MEDIA_BYTES).toInt()
            val out = if (expectedBytes > 0) {
                java.io.ByteArrayOutputStream(expectedBytes)
            } else {
                java.io.ByteArrayOutputStream()
            }
            for (part in chunks) {
                if (part == null) return null
                out.write(part)
            }
            return out.toByteArray()
        }
    }

    companion object {
        private const val TAG = "P2pNodeEngine"
        private const val PREFS_NAME = "ether_p2p_identity"
        private const val KEY_NODE_ID = "node_id"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_MESH_PASSPHRASE = "mesh_passphrase"
        private const val CONNECT_TIMEOUT_MS = 4500
        private const val FAILED_CONNECT_COOLDOWN_MS = 12_000L
        private const val INCOMING_MEDIA_TTL_MS = 180_000L
        private const val PEER_PERSIST_INTERVAL_MS = 20_000L
        private val PRIVATE_172_REGEX = Regex("^172\\.(1[6-9]|2\\d|3[01])\\.")

        @Volatile
        private var INSTANCE: P2pNodeEngine? = null

        fun getInstance(context: Context): P2pNodeEngine {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: P2pNodeEngine(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
