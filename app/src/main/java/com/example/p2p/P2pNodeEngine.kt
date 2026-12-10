package com.example.p2p

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.audio.VoiceCallEngine
import com.example.model.CallState
import com.example.model.ChatMessage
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

    fun startNode() {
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
            udpPort = _localNode.value.udpPort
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

    fun markPeerRead(peerId: String) {
        _peers.update { list ->
            list.map { if (it.id == peerId) it.copy(unreadCount = 0) else it }
        }
    }

    fun sendTextMessage(peerId: String, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val me = _localNode.value
        val msgId = UUID.randomUUID().toString()
        val timestamp = System.currentTimeMillis()

        val localMsg = ChatMessage(
            id = msgId,
            peerId = peerId,
            senderId = me.nodeId,
            senderName = me.displayName,
            text = trimmed,
            timestamp = timestamp,
            isFromMe = true,
            delivered = false
        )
        appendMessage(peerId, localMsg)

        scope.launch {
            val packet = P2pPacket.TextMessage(
                messageId = msgId,
                senderId = me.nodeId,
                senderName = me.displayName,
                text = trimmed,
                timestamp = timestamp
            )
            if (!sendPacketToPeer(peerId, packet)) {
                _events.tryEmit("Нет активного маршрута к узлу")
            }
        }
    }

    fun sendMediaMessage(peerId: String, uri: Uri, caption: String = "") {
        scope.launch {
            when (val prepared = MediaTransferHelper.prepareOutgoingMedia(appContext, uri)) {
                is MediaPrepareResult.TooLarge -> {
                    _events.tryEmit("Файл слишком большой для P2P-передачи (максимум 20 МБ)")
                }
                is MediaPrepareResult.Failed -> {
                    _events.tryEmit("Не удалось прочитать выбранный файл")
                }
                is MediaPrepareResult.Ready -> {
                    val att = prepared.attachment
                    val me = _localNode.value
                    val msgId = UUID.randomUUID().toString()
                    val transferId = UUID.randomUUID().toString()
                    val timestamp = System.currentTimeMillis()

                    val localMsg = ChatMessage(
                        id = msgId,
                        peerId = peerId,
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
                        mediaSizeBytes = att.bytes.size.toLong()
                    )
                    appendMessage(peerId, localMsg)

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
                        caption = caption.trim()
                    )
                    if (!sendPacketToPeer(peerId, initPacket)) {
                        _events.tryEmit("Нет активного маршрута к узлу")
                        return@launch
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
                        if (!sendPacketToPeer(peerId, P2pPacket.MediaChunk(transferId, idx, chunkB64))) {
                            _events.tryEmit("Передача файла прервана")
                            return@launch
                        }
                        if (totalChunks > 1) delay(4L)
                    }
                }
            }
        }
    }

    fun sendTyping(peerId: String, isTyping: Boolean) {
        scope.launch {
            sendPacketToPeer(peerId, P2pPacket.Typing(senderId = nodeId, isTyping = isTyping))
        }
    }

    fun startVoiceCall(peerId: String) {
        if (_callState.value !is CallState.Idle) return
        val peer = _peers.value.firstOrNull { it.id == peerId } ?: return
        val callId = UUID.randomUUID().toString()
        val myUdpPort = voiceCallEngine.ensureSocketOpen()

        _callState.value = CallState.Outgoing(
            callId = callId,
            peerId = peer.id,
            peerName = peer.displayName,
            peerHost = peer.host
        )

        scope.launch {
            val sent = sendPacketToPeer(
                peerId,
                P2pPacket.CallInvite(
                    callId = callId,
                    callerId = nodeId,
                    callerName = _localNode.value.displayName,
                    udpPort = myUdpPort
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

        val audioHost = resolveAudioTargetHost(incoming.peerId, incoming.peerHost)
        _callState.value = CallState.Connected(
            callId = incoming.callId,
            peerId = incoming.peerId,
            peerName = incoming.peerName,
            peerHost = audioHost,
            remoteUdpPort = incoming.remoteUdpPort,
            startedAtMillis = System.currentTimeMillis()
        )
        voiceCallEngine.startAudioSession(audioHost, incoming.remoteUdpPort)

        scope.launch {
            sendPacketToPeer(
                incoming.peerId,
                P2pPacket.CallAccept(
                    callId = incoming.callId,
                    udpPort = myUdpPort
                )
            )
        }
    }

    fun rejectIncomingCall() {
        val incoming = _callState.value as? CallState.Incoming ?: return
        voiceCallEngine.stopRingtoneAlert()
        _callState.value = CallState.Idle

        scope.launch {
            sendPacketToPeer(incoming.peerId, P2pPacket.CallReject(incoming.callId))
        }
    }

    fun endActiveCall() {
        voiceCallEngine.stopRingtoneAlert()
        voiceCallEngine.stopAudioSession()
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
        val directSession = sessions[peerId]?.takeIf { it.isActive() }
        if (directSession != null) {
            directSession.send(packet)
            return true
        }

        // Try encrypted Mesh-VPN UDP tunnel (works across NAT / STUN hole punch + multi-hop UDP!)
        val wrappedForTunnel = JSONObject().apply {
            put("senderId", nodeId)
            put("payload", packet.toJsonString())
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
                        innerPayload = packet.toJsonString()
                    )
                )
                return true
            }
        }

        // Fallback: open direct TCP socket if endpoint known
        val opened = ensureOrGetSession(peerId)
        if (opened != null) {
            opened.send(packet)
            return true
        }
        return false
    }

    private suspend fun ensureOrGetSession(peerId: String): PeerSession? {
        sessions[peerId]?.takeIf { it.isActive() }?.let { return it }
        val peer = _peers.value.firstOrNull { it.id == peerId } ?: return null
        if (peer.host.isBlank() || peer.tcpPort <= 0) return null
        return runCatching {
            val socket = Socket()
            socket.connect(InetSocketAddress(peer.host, peer.tcpPort), CONNECT_TIMEOUT_MS)
            handleConnectedSocket(socket, provisionalPeerId = peerId)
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
        val remoteIp = socket.inetAddress?.hostAddress ?: "0.0.0.0"
        val session = PeerSession(socket = socket, remoteIp = remoteIp)

        val me = _localNode.value
        session.send(
            P2pPacket.Hello(
                nodeId = me.nodeId,
                displayName = me.displayName,
                tcpPort = me.tcpPort,
                udpPort = me.udpPort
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
                                lastSeenAt = System.currentTimeMillis()
                            )
                        )
                        broadcastMeshGossip()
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
                            reply = { resp -> session.send(resp) }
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
        reply: (P2pPacket) -> Unit
    ) {
        when (packet) {
            is P2pPacket.TextMessage -> {
                val msg = ChatMessage(
                    id = packet.messageId,
                    peerId = senderPeerId,
                    senderId = packet.senderId,
                    senderName = packet.senderName,
                    text = packet.text,
                    timestamp = packet.timestamp,
                    isFromMe = false,
                    delivered = true
                )
                appendMessage(senderPeerId, msg)
                incrementUnread(senderPeerId)
                clearTyping(senderPeerId)
                reply(P2pPacket.DeliveryAck(packet.messageId))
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
                        peerId = buffer.senderPeerId,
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
                        mediaSizeBytes = assembled.size.toLong()
                    )
                    appendMessage(buffer.senderPeerId, msg)
                    incrementUnread(buffer.senderPeerId)
                    clearTyping(buffer.senderPeerId)
                    reply(P2pPacket.DeliveryAck(init.messageId))
                }
            }

            is P2pPacket.DeliveryAck -> {
                markMessageDelivered(senderPeerId, packet.messageId)
            }

            is P2pPacket.Typing -> {
                setPeerTyping(senderPeerId, packet.isTyping)
            }

            is P2pPacket.CallInvite -> {
                if (_callState.value !is CallState.Idle) {
                    reply(P2pPacket.CallReject(packet.callId))
                } else {
                    _callState.value = CallState.Incoming(
                        callId = packet.callId,
                        peerId = senderPeerId,
                        peerName = packet.callerName,
                        peerHost = remoteIp,
                        remoteUdpPort = packet.udpPort
                    )
                    voiceCallEngine.startRingtoneAlert()
                }
            }

            is P2pPacket.CallAccept -> {
                val outgoing = _callState.value as? CallState.Outgoing
                if (outgoing != null && outgoing.callId == packet.callId) {
                    val audioHost = resolveAudioTargetHost(
                        outgoing.peerId,
                        outgoing.peerHost.ifBlank { remoteIp }
                    )
                    _callState.value = CallState.Connected(
                        callId = outgoing.callId,
                        peerId = outgoing.peerId,
                        peerName = outgoing.peerName,
                        peerHost = audioHost,
                        remoteUdpPort = packet.udpPort,
                        startedAtMillis = System.currentTimeMillis()
                    )
                    voiceCallEngine.startAudioSession(audioHost, packet.udpPort)
                }
            }

            is P2pPacket.CallReject -> {
                val current = _callState.value
                if (current is CallState.Outgoing && current.callId == packet.callId) {
                    _callState.value = CallState.Idle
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
                    _callState.value = CallState.Idle
                    _events.tryEmit("Звонок завершён")
                }
            }

            else -> {}
        }
    }

    private fun resolveAudioTargetHost(peerId: String, fallbackHost: String): String {
        val peer = _peers.value.firstOrNull { it.id == peerId }
        val vpnActive = meshVpnState.value.isVpnTunnelActive
        return if (vpnActive && peer != null && peer.meshIp.isNotBlank() && (peer.viaNodeId != null || fallbackHost.isBlank())) {
            peer.meshIp
        } else {
            fallbackHost
        }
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
                session.send(packet)
            }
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

    private fun upsertPeer(peer: PeerNode) {
        _peers.update { list ->
            val idx = list.indexOfFirst { it.id == peer.id }
            if (idx >= 0) {
                val old = list[idx]
                list.toMutableList().apply {
                    this[idx] = peer.copy(
                        unreadCount = old.unreadCount,
                        isTyping = old.isTyping
                    )
                }
            } else {
                list + peer
            }
        }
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

    private fun incrementUnread(peerId: String) {
        _peers.update { list ->
            list.map {
                if (it.id == peerId) it.copy(unreadCount = it.unreadCount + 1) else it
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

    private fun appendMessage(peerId: String, message: ChatMessage) {
        _messagesByPeer.update { map ->
            val current = map[peerId].orEmpty()
            if (current.any { it.id == message.id }) map
            else map + (peerId to (current + message))
        }
    }

    private fun markMessageDelivered(peerId: String, messageId: String) {
        _messagesByPeer.update { map ->
            val current = map[peerId] ?: return@update map
            map + (peerId to current.map {
                if (it.id == messageId) it.copy(delivered = true) else it
            })
        }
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

        @Synchronized
        fun addChunk(index: Int, data: ByteArray): ByteArray? {
            if (index !in chunks.indices) return null
            if (chunks[index] == null) {
                chunks[index] = data
                receivedCount++
            }
            if (receivedCount < init.totalChunks) return null
            val out = java.io.ByteArrayOutputStream()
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
    }
}
