package com.example.vpn

import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import com.example.p2p.NodeCodeCodec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.SecretKey

data class MeshTunnelPeer(
    val nodeId: String,
    val displayName: String,
    val meshIp: String,
    val endpointHost: String,
    val endpointPort: Int,
    val tcpPort: Int,
    val voiceUdpPort: Int,
    val hops: Int = 1,
    val viaNodeId: String? = null,
    val pingMs: Long? = null,
    val lastSeenAt: Long = System.currentTimeMillis()
)

data class MeshVpnState(
    val isVpnTunnelActive: Boolean = false,
    val myMeshIp: String = "",
    val globalInviteCode: String = "",
    val stunStatus: String = "Определение внешнего адреса…",
    val passphrase: String = MeshCrypto.DEFAULT_PASSPHRASE,
    val activeMeshPeers: Int = 0,
    val bytesEncryptedTx: Long = 0L,
    val bytesEncryptedRx: Long = 0L
)

object MeshTunnelEngine {

    private const val TAG = "MeshTunnelEngine"
    private const val MAGIC_0 = 'M'.code.toByte()
    private const val MAGIC_1 = 'E'.code.toByte()
    private const val MAGIC_2 = 'S'.code.toByte()
    private const val MAGIC_3 = 'H'.code.toByte()

    private const val PKT_PUNCH_HELLO: Byte = 0x01
    private const val PKT_PUNCH_ACK: Byte = 0x02
    private const val PKT_TUN_IP: Byte = 0x03
    private const val PKT_APP_FRAME: Byte = 0x04
    private const val PKT_APP_FRAG: Byte = 0x05
    private const val PKT_CALL_MEDIA: Byte = 0x06
    private const val PKT_CALL_MEDIA_FRAG: Byte = 0x07
    private const val PKT_TUN_BCAST: Byte = 0x08

    private const val MAX_UDP_RECEIVE_BUFFER = 65_507
    private const val MAX_SINGLE_APP_ENCRYPTED_BYTES = 1050
    private const val APP_FRAG_CHUNK_BYTES = 900
    private const val PUNCH_TARGET_TTL_MS = 90_000L
    private const val APP_FRAG_TTL_MS = 30_000L
    private const val BCAST_SEEN_TTL_MS = 10_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stunRandom = SecureRandom()
    private val fragIdGenerator = AtomicLong(System.nanoTime())
    private val bcastSeqGenerator = AtomicLong(1L)
    private val bytesTxCounter = AtomicLong(0L)
    private val bytesRxCounter = AtomicLong(0L)

    private var udpSocket: DatagramSocket? = null
    private var receiveJob: Job? = null
    private var keepaliveJob: Job? = null
    private var stunJob: Job? = null

    private var tunPfd: ParcelFileDescriptor? = null
    private var tunReadJob: Job? = null
    private var tunOutput: FileOutputStream? = null

    @Volatile
    private var myNodeId: String = ""

    @Volatile
    private var myDisplayName: String = ""

    @Volatile
    private var myMeshIp: String = ""

    @Volatile
    private var myTcpPort: Int = 0

    @Volatile
    private var myVoiceUdpPort: Int = 0

    @Volatile
    private var aesKey: SecretKey = MeshCrypto.deriveKey(MeshCrypto.DEFAULT_PASSPHRASE)

    @Volatile
    private var isInitialized = false

    @Volatile
    private var pendingStunTxId: ByteArray? = null

    @Volatile
    private var pendingStunDeferred: CompletableDeferred<StunEndpoint?>? = null

    private var appFrameListener: ((senderNodeId: String, jsonFrame: String) -> Unit)? = null
    private var peerUpdateListener: ((MeshTunnelPeer) -> Unit)? = null
    private var callMediaListener: ((senderNodeId: String, mediaBytes: ByteArray) -> Unit)? = null

    private val peerByNodeId = ConcurrentHashMap<String, MeshTunnelPeer>()
    private val nodeIdByMeshIp = ConcurrentHashMap<String, String>()
    private val pendingPunchTargets = ConcurrentHashMap<String, PendingPunchTarget>()
    private val pendingAppFragments = ConcurrentHashMap<Long, AppFragmentBuffer>()
    private val pendingCallFragments = ConcurrentHashMap<String, AppFragmentBuffer>()
    private val seenBroadcastIds = ConcurrentHashMap<String, Long>()

    private val _vpnState = MutableStateFlow(MeshVpnState())
    val vpnState: StateFlow<MeshVpnState> = _vpnState.asStateFlow()

    private data class PendingPunchTarget(
        val address: InetSocketAddress,
        val createdAtMs: Long = System.currentTimeMillis()
    )

    private class AppFragmentBuffer(
        val totalFrags: Int,
        val createdAtMs: Long = System.currentTimeMillis()
    ) {
        private val parts = arrayOfNulls<ByteArray>(totalFrags)
        private var received = 0

        @Synchronized
        fun addPart(index: Int, bytes: ByteArray): ByteArray? {
            if (index !in parts.indices) return null
            if (parts[index] == null) {
                parts[index] = bytes
                received++
            }
            if (received < totalFrags) return null
            val out = ByteArrayOutputStream()
            for (p in parts) {
                if (p == null) return null
                out.write(p)
            }
            return out.toByteArray()
        }
    }

    fun initialize(
        nodeId: String,
        displayName: String,
        tcpPort: Int,
        voiceUdpPort: Int,
        passphrase: String,
        onAppFrame: (senderNodeId: String, jsonFrame: String) -> Unit,
        onMeshPeerSeen: (MeshTunnelPeer) -> Unit
    ) {
        myNodeId = nodeId
        myDisplayName = displayName
        myTcpPort = tcpPort
        myVoiceUdpPort = voiceUdpPort
        myMeshIp = MeshCrypto.deriveMeshIp(nodeId)
        aesKey = MeshCrypto.deriveKey(passphrase)
        appFrameListener = onAppFrame
        peerUpdateListener = onMeshPeerSeen

        _vpnState.update {
            it.copy(
                myMeshIp = myMeshIp,
                passphrase = passphrase
            )
        }

        if (isInitialized) return
        isInitialized = true

        scope.launch {
            val socket = bindMeshSocket()
            udpSocket = socket
            startReceiveLoop(socket)
            startKeepaliveLoop()
            refreshPublicEndpoint()
        }
    }

    fun updatePassphrase(passphrase: String) {
        val normalized = passphrase.ifBlank { MeshCrypto.DEFAULT_PASSPHRASE }
        aesKey = MeshCrypto.deriveKey(normalized)
        _vpnState.update { it.copy(passphrase = normalized) }
    }

    fun updateDisplayName(name: String) {
        myDisplayName = name
    }

    fun setAppFrameListener(listener: (senderNodeId: String, jsonFrame: String) -> Unit) {
        appFrameListener = listener
    }

    fun setCallMediaListener(listener: ((senderNodeId: String, mediaBytes: ByteArray) -> Unit)?) {
        callMediaListener = listener
    }

    fun hasPeer(nodeId: String): Boolean = peerByNodeId.containsKey(nodeId)

    fun refreshPublicEndpoint() {
        val socket = udpSocket ?: return
        stunJob?.cancel()
        stunJob = scope.launch {
            _vpnState.update { it.copy(stunStatus = "STUN-поиск внешнего канала…") }
            var resolved: StunEndpoint? = null
            for ((host, port) in StunClient.STUN_SERVERS) {
                val txId = ByteArray(12)
                stunRandom.nextBytes(txId)
                val req = StunClient.buildBindingRequest(txId)
                val deferred = CompletableDeferred<StunEndpoint?>()
                pendingStunTxId = txId
                pendingStunDeferred = deferred

                val sent = runCatching {
                    val addr = InetAddress.getByName(host)
                    socket.send(DatagramPacket(req, req.size, addr, port))
                    true
                }.getOrDefault(false)

                if (sent) {
                    resolved = withTimeoutOrNull(1800L) { deferred.await() }
                }
                if (resolved != null) break
            }
            pendingStunTxId = null
            pendingStunDeferred = null

            if (resolved != null) {
                val globalCode = NodeCodeCodec.encodeGlobal(resolved.publicIp, resolved.publicPort)
                _vpnState.update {
                    it.copy(
                        globalInviteCode = globalCode,
                        stunStatus = "Глобальный канал готов (NAT открыт)"
                    )
                }
            } else {
                _vpnState.update {
                    it.copy(
                        globalInviteCode = "",
                        stunStatus = "Локальный режим (нет доступа к STUN)"
                    )
                }
            }
        }
    }

    fun initiateHolePunch(host: String, udpPort: Int) {
        scope.launch {
            runCatching {
                val addr = InetAddress.getByName(host)
                val target = InetSocketAddress(addr, udpPort)
                pendingPunchTargets["$host:$udpPort"] = PendingPunchTarget(target)
                repeat(4) {
                    sendPunchHello(target)
                    delay(250L)
                }
            }
        }
    }

    fun sendAppFrame(targetNodeId: String, jsonPayload: String): Boolean {
        val peer = peerByNodeId[targetNodeId] ?: return false
        val nextHop = resolveNextHopEndpoint(peer) ?: return false
        val socket = udpSocket ?: return false

        val targetBytes = targetNodeId.toByteArray(Charsets.UTF_8)
        if (targetBytes.size > 120) return false

        val plainBytes = jsonPayload.toByteArray(Charsets.UTF_8)
        val encrypted = MeshCrypto.encrypt(plainBytes, plainBytes.size, aesKey)

        if (encrypted.size <= MAX_SINGLE_APP_ENCRYPTED_BYTES) {
            val packet = ByteArray(4 + 1 + 1 + 1 + targetBytes.size + encrypted.size)
            writeMagic(packet)
            packet[4] = PKT_APP_FRAME
            packet[5] = 4 // TTL hops
            packet[6] = targetBytes.size.toByte()
            System.arraycopy(targetBytes, 0, packet, 7, targetBytes.size)
            System.arraycopy(encrypted, 0, packet, 7 + targetBytes.size, encrypted.size)

            return runCatching {
                socket.send(DatagramPacket(packet, packet.size, nextHop))
                val txTotal = bytesTxCounter.addAndGet(encrypted.size.toLong())
                _vpnState.update { it.copy(bytesEncryptedTx = txTotal) }
                true
            }.getOrDefault(false)
        }

        // Split oversized encrypted app frames into MTU-safe UDP fragments (PKT_APP_FRAG)
        val totalFrags = (encrypted.size + APP_FRAG_CHUNK_BYTES - 1) / APP_FRAG_CHUNK_BYTES
        if (totalFrags > 256) return false
        val transferId = fragIdGenerator.incrementAndGet()

        var offset = 0
        for (fragIdx in 0 until totalFrags) {
            val chunkLen = minOf(APP_FRAG_CHUNK_BYTES, encrypted.size - offset)
            val headerLen = 7 + targetBytes.size + 12
            val packet = ByteArray(headerLen + chunkLen)
            writeMagic(packet)
            packet[4] = PKT_APP_FRAG
            packet[5] = 4 // TTL hops
            packet[6] = targetBytes.size.toByte()
            System.arraycopy(targetBytes, 0, packet, 7, targetBytes.size)
            val metaBuf = ByteBuffer.wrap(packet, 7 + targetBytes.size, 12)
            metaBuf.putLong(transferId)
            metaBuf.putShort(fragIdx.toShort())
            metaBuf.putShort(totalFrags.toShort())
            System.arraycopy(encrypted, offset, packet, headerLen, chunkLen)
            offset += chunkLen

            val sent = runCatching {
                socket.send(DatagramPacket(packet, packet.size, nextHop))
                true
            }.getOrDefault(false)
            if (!sent) return false
        }
        val txTotal = bytesTxCounter.addAndGet(encrypted.size.toLong())
        _vpnState.update { it.copy(bytesEncryptedTx = txTotal) }
        return true
    }

    fun sendCallMedia(targetNodeId: String, mediaBytes: ByteArray): Boolean {
        if (mediaBytes.isEmpty() || myNodeId.isBlank()) return false
        val peer = peerByNodeId[targetNodeId] ?: return false
        val nextHop = resolveNextHopEndpoint(peer) ?: return false
        val socket = udpSocket ?: return false

        val targetBytes = targetNodeId.toByteArray(Charsets.UTF_8)
        val senderBytes = myNodeId.toByteArray(Charsets.UTF_8)
        if (targetBytes.size > 120 || senderBytes.size > 120) return false

        val encrypted = MeshCrypto.encrypt(mediaBytes, mediaBytes.size, aesKey)
        val baseHeader = 8 + targetBytes.size + senderBytes.size

        if (encrypted.size <= MAX_SINGLE_APP_ENCRYPTED_BYTES) {
            val packet = ByteArray(baseHeader + encrypted.size)
            writeMagic(packet)
            packet[4] = PKT_CALL_MEDIA
            packet[5] = 4
            packet[6] = targetBytes.size.toByte()
            System.arraycopy(targetBytes, 0, packet, 7, targetBytes.size)
            packet[7 + targetBytes.size] = senderBytes.size.toByte()
            System.arraycopy(senderBytes, 0, packet, 8 + targetBytes.size, senderBytes.size)
            System.arraycopy(encrypted, 0, packet, baseHeader, encrypted.size)

            return runCatching {
                socket.send(DatagramPacket(packet, packet.size, nextHop))
                bytesTxCounter.addAndGet(encrypted.size.toLong())
                true
            }.getOrDefault(false)
        }

        val totalFrags = (encrypted.size + APP_FRAG_CHUNK_BYTES - 1) / APP_FRAG_CHUNK_BYTES
        if (totalFrags > 128) return false
        val transferId = fragIdGenerator.incrementAndGet()
        val fullHeader = baseHeader + 12

        var offset = 0
        for (fragIdx in 0 until totalFrags) {
            val chunkLen = minOf(APP_FRAG_CHUNK_BYTES, encrypted.size - offset)
            val packet = ByteArray(fullHeader + chunkLen)
            writeMagic(packet)
            packet[4] = PKT_CALL_MEDIA_FRAG
            packet[5] = 4
            packet[6] = targetBytes.size.toByte()
            System.arraycopy(targetBytes, 0, packet, 7, targetBytes.size)
            packet[7 + targetBytes.size] = senderBytes.size.toByte()
            System.arraycopy(senderBytes, 0, packet, 8 + targetBytes.size, senderBytes.size)
            val metaBuf = ByteBuffer.wrap(packet, baseHeader, 12)
            metaBuf.putLong(transferId)
            metaBuf.putShort(fragIdx.toShort())
            metaBuf.putShort(totalFrags.toShort())
            System.arraycopy(encrypted, offset, packet, fullHeader, chunkLen)
            offset += chunkLen

            val sent = runCatching {
                socket.send(DatagramPacket(packet, packet.size, nextHop))
                true
            }.getOrDefault(false)
            if (!sent) return false
        }
        bytesTxCounter.addAndGet(encrypted.size.toLong())
        return true
    }

    fun getMeshPeersSnapshot(): List<MeshTunnelPeer> = peerByNodeId.values.toList()

    fun attachVpnInterface(vpnService: VpnService, pfd: ParcelFileDescriptor) {
        detachVpnInterface()
        tunPfd = pfd
        udpSocket?.let { vpnService.protect(it) }
        tunOutput = FileOutputStream(pfd.fileDescriptor)
        _vpnState.update { it.copy(isVpnTunnelActive = true) }

        tunReadJob = scope.launch {
            val input = FileInputStream(pfd.fileDescriptor)
            val buffer = ByteArray(2048)
            try {
                while (isActive && tunPfd != null) {
                    val len = input.read(buffer)
                    if (len <= 0) {
                        delay(10L)
                        continue
                    }
                    if (len < 20) continue
                    val version = (buffer[0].toInt() ushr 4) and 0x0F
                    if (version != 4) continue

                    if (MeshBroadcastPacketHelper.shouldForwardDiscoveryPacket(buffer, len)) {
                        broadcastTunPacketToMesh(buffer, len)
                    } else {
                        val dstIp = MeshCrypto.bytesToIpString(buffer, 16)
                        routeTunPacketToMesh(dstIp, buffer, len)
                    }
                }
            } catch (e: Exception) {
                Log.d(TAG, "TUN read loop stopped: ${e.message}")
            }
        }
    }

    fun detachVpnInterface() {
        tunReadJob?.cancel()
        tunReadJob = null
        runCatching { tunOutput?.close() }
        tunOutput = null
        runCatching { tunPfd?.close() }
        tunPfd = null
        _vpnState.update { it.copy(isVpnTunnelActive = false) }
    }

    fun shutdown() {
        isInitialized = false
        detachVpnInterface()
        receiveJob?.cancel()
        keepaliveJob?.cancel()
        stunJob?.cancel()
        pendingStunDeferred?.cancel()
        pendingStunDeferred = null
        pendingStunTxId = null
        runCatching { udpSocket?.close() }
        udpSocket = null
        peerByNodeId.clear()
        nodeIdByMeshIp.clear()
        pendingPunchTargets.clear()
        pendingAppFragments.clear()
        pendingCallFragments.clear()
        seenBroadcastIds.clear()
    }

    private fun bindMeshSocket(): DatagramSocket {
        for (port in 51500..51515) {
            runCatching {
                return DatagramSocket(port).apply {
                    reuseAddress = true
                }
            }
        }
        return DatagramSocket(0)
    }

    private fun startReceiveLoop(socket: DatagramSocket) {
        receiveJob?.cancel()
        receiveJob = scope.launch {
            val buf = ByteArray(MAX_UDP_RECEIVE_BUFFER)
            while (isActive && !socket.isClosed) {
                val packet = DatagramPacket(buf, buf.size)
                val received = runCatching {
                    socket.receive(packet)
                    true
                }.getOrDefault(false)
                if (!received) break

                val len = packet.length
                if (StunClient.isBindingResponse(buf, len)) {
                    val txId = pendingStunTxId
                    val deferred = pendingStunDeferred
                    if (txId != null && deferred != null && !deferred.isCompleted) {
                        StunClient.parseBindingResponse(buf, len, txId)?.let { endpoint ->
                            deferred.complete(endpoint)
                        }
                    }
                    continue
                }

                val senderAddr = packet.address ?: continue
                val senderPort = packet.port
                if (len < 6 || !hasMagic(buf)) continue

                when (buf[4]) {
                    PKT_PUNCH_HELLO -> handlePunchHello(buf, len, senderAddr, senderPort)
                    PKT_PUNCH_ACK -> handlePunchAck(buf, len, senderAddr, senderPort)
                    PKT_TUN_IP -> handleIncomingTunPacket(buf, len)
                    PKT_APP_FRAME -> handleIncomingAppFrame(buf, len)
                    PKT_APP_FRAG -> handleIncomingAppFragment(buf, len)
                    PKT_CALL_MEDIA -> handleIncomingCallMedia(buf, len)
                    PKT_CALL_MEDIA_FRAG -> handleIncomingCallMediaFragment(buf, len)
                    PKT_TUN_BCAST -> handleIncomingTunBroadcast(buf, len, senderAddr, senderPort)
                }
            }
        }
    }

    private fun startKeepaliveLoop() {
        keepaliveJob?.cancel()
        keepaliveJob = scope.launch {
            while (isActive) {
                delay(2500L)
                val now = System.currentTimeMillis()
                pendingPunchTargets.entries.removeIf { now - it.value.createdAtMs > PUNCH_TARGET_TTL_MS }
                pendingPunchTargets.values.forEach { target ->
                    sendPunchHello(target.address)
                }
                pendingAppFragments.entries.removeIf { now - it.value.createdAtMs > APP_FRAG_TTL_MS }
                pendingCallFragments.entries.removeIf { now - it.value.createdAtMs > 3_000L }
                seenBroadcastIds.entries.removeIf { now - it.value > BCAST_SEEN_TTL_MS }

                peerByNodeId.values.filter { it.hops == 1 }.forEach { peer ->
                    if (now - peer.lastSeenAt < 45_000L) {
                        val target = InetSocketAddress(peer.endpointHost, peer.endpointPort)
                        sendPunchHello(target)
                    } else {
                        peerByNodeId.remove(peer.nodeId)
                        nodeIdByMeshIp.remove(peer.meshIp, peer.nodeId)
                    }
                }
                _vpnState.update {
                    it.copy(
                        activeMeshPeers = peerByNodeId.size,
                        bytesEncryptedTx = bytesTxCounter.get(),
                        bytesEncryptedRx = bytesRxCounter.get()
                    )
                }
            }
        }
    }

    private fun sendPunchHello(target: InetSocketAddress) {
        val socket = udpSocket ?: return
        val json = JSONObject().apply {
            put("nodeId", myNodeId)
            put("name", myDisplayName)
            put("meshIp", myMeshIp)
            put("tcpPort", myTcpPort)
            put("voiceUdpPort", myVoiceUdpPort)
            put("sentAt", System.currentTimeMillis())
            put("peers", buildGossipArray())
        }.toString().toByteArray(Charsets.UTF_8)

        val encrypted = MeshCrypto.encrypt(json, json.size, aesKey)
        val out = ByteArray(5 + encrypted.size)
        writeMagic(out)
        out[4] = PKT_PUNCH_HELLO
        System.arraycopy(encrypted, 0, out, 5, encrypted.size)
        runCatching {
            socket.send(DatagramPacket(out, out.size, target))
        }
    }

    private fun sendPunchAck(target: InetSocketAddress, echoSentAt: Long) {
        val socket = udpSocket ?: return
        val json = JSONObject().apply {
            put("nodeId", myNodeId)
            put("name", myDisplayName)
            put("meshIp", myMeshIp)
            put("tcpPort", myTcpPort)
            put("voiceUdpPort", myVoiceUdpPort)
            put("echoSentAt", echoSentAt)
            put("peers", buildGossipArray())
        }.toString().toByteArray(Charsets.UTF_8)

        val encrypted = MeshCrypto.encrypt(json, json.size, aesKey)
        val out = ByteArray(5 + encrypted.size)
        writeMagic(out)
        out[4] = PKT_PUNCH_ACK
        System.arraycopy(encrypted, 0, out, 5, encrypted.size)
        runCatching {
            socket.send(DatagramPacket(out, out.size, target))
        }
    }

    private fun buildGossipArray(): JSONArray {
        val arr = JSONArray()
        peerByNodeId.values.filter { it.hops <= 2 }.take(12).forEach { peer ->
            arr.put(JSONObject().apply {
                put("id", peer.nodeId)
                put("name", peer.displayName)
                put("meshIp", peer.meshIp)
                put("hops", peer.hops)
            })
        }
        return arr
    }

    private fun handlePunchHello(
        buf: ByteArray,
        len: Int,
        senderAddr: InetAddress,
        senderPort: Int
    ) {
        val plain = MeshCrypto.decrypt(buf, 5, len - 5, aesKey) ?: return
        val json = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull() ?: return
        val remoteId = json.optString("nodeId")
        if (remoteId.isBlank() || remoteId == myNodeId) return

        val remoteHost = senderAddr.hostAddress ?: return
        val peer = MeshTunnelPeer(
            nodeId = remoteId,
            displayName = json.optString("name", "Узел"),
            meshIp = json.optString("meshIp", MeshCrypto.deriveMeshIp(remoteId)),
            endpointHost = remoteHost,
            endpointPort = senderPort,
            tcpPort = json.optInt("tcpPort", 0),
            voiceUdpPort = json.optInt("voiceUdpPort", 0),
            hops = 1,
            viaNodeId = null,
            pingMs = peerByNodeId[remoteId]?.pingMs,
            lastSeenAt = System.currentTimeMillis()
        )
        registerDirectPeer(peer)
        ingestGossip(json.optJSONArray("peers"), viaNodeId = remoteId)
        sendPunchAck(InetSocketAddress(senderAddr, senderPort), json.optLong("sentAt", 0L))
    }

    private fun handlePunchAck(
        buf: ByteArray,
        len: Int,
        senderAddr: InetAddress,
        senderPort: Int
    ) {
        val plain = MeshCrypto.decrypt(buf, 5, len - 5, aesKey) ?: return
        val json = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull() ?: return
        val remoteId = json.optString("nodeId")
        if (remoteId.isBlank() || remoteId == myNodeId) return

        val echoSentAt = json.optLong("echoSentAt", 0L)
        val rtt = if (echoSentAt > 0L) {
            (System.currentTimeMillis() - echoSentAt).coerceIn(1L, 9999L)
        } else null

        val remoteHost = senderAddr.hostAddress ?: return
        val peer = MeshTunnelPeer(
            nodeId = remoteId,
            displayName = json.optString("name", "Узел"),
            meshIp = json.optString("meshIp", MeshCrypto.deriveMeshIp(remoteId)),
            endpointHost = remoteHost,
            endpointPort = senderPort,
            tcpPort = json.optInt("tcpPort", 0),
            voiceUdpPort = json.optInt("voiceUdpPort", 0),
            hops = 1,
            viaNodeId = null,
            pingMs = rtt,
            lastSeenAt = System.currentTimeMillis()
        )
        registerDirectPeer(peer)
        ingestGossip(json.optJSONArray("peers"), viaNodeId = remoteId)
    }

    private fun registerDirectPeer(peer: MeshTunnelPeer) {
        peerByNodeId[peer.nodeId] = peer
        nodeIdByMeshIp[peer.meshIp] = peer.nodeId
        pendingPunchTargets.remove("${peer.endpointHost}:${peer.endpointPort}")
        _vpnState.update { it.copy(activeMeshPeers = peerByNodeId.size) }
        peerUpdateListener?.invoke(peer)
    }

    private fun ingestGossip(array: JSONArray?, viaNodeId: String) {
        if (array == null) return
        val viaPeer = peerByNodeId[viaNodeId] ?: return
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val id = obj.optString("id")
            if (id.isBlank() || id == myNodeId) continue
            val existing = peerByNodeId[id]
            val newHops = obj.optInt("hops", 1) + 1
            if (existing == null || existing.hops > newHops) {
                val meshIp = obj.optString("meshIp", MeshCrypto.deriveMeshIp(id))
                val relayed = MeshTunnelPeer(
                    nodeId = id,
                    displayName = obj.optString("name", "Меш-узел"),
                    meshIp = meshIp,
                    endpointHost = viaPeer.endpointHost,
                    endpointPort = viaPeer.endpointPort,
                    tcpPort = 0,
                    voiceUdpPort = 0,
                    hops = newHops,
                    viaNodeId = viaNodeId,
                    pingMs = viaPeer.pingMs,
                    lastSeenAt = System.currentTimeMillis()
                )
                peerByNodeId[id] = relayed
                nodeIdByMeshIp[meshIp] = id
                peerUpdateListener?.invoke(relayed)
            }
        }
    }

    private fun routeTunPacketToMesh(dstIp: String, rawIpPacket: ByteArray, length: Int) {
        val targetNodeId = nodeIdByMeshIp[dstIp] ?: return
        val peer = peerByNodeId[targetNodeId] ?: return
        val nextHop = resolveNextHopEndpoint(peer) ?: return
        val dstBytes = MeshCrypto.ipStringToBytes(dstIp) ?: return
        val socket = udpSocket ?: return

        val encrypted = MeshCrypto.encrypt(rawIpPacket, length, aesKey)
        val out = ByteArray(4 + 1 + 1 + 4 + encrypted.size)
        writeMagic(out)
        out[4] = PKT_TUN_IP
        out[5] = 4 // TTL
        System.arraycopy(dstBytes, 0, out, 6, 4)
        System.arraycopy(encrypted, 0, out, 10, encrypted.size)

        runCatching {
            socket.send(DatagramPacket(out, out.size, nextHop))
            bytesTxCounter.addAndGet(encrypted.size.toLong())
        }
    }

    private fun handleIncomingTunPacket(buf: ByteArray, len: Int) {
        if (len <= 10) return
        val ttl = buf[5].toInt() and 0xFF
        val dstIp = MeshCrypto.bytesToIpString(buf, 6)
        val encLen = len - 10
        bytesRxCounter.addAndGet(encLen.toLong())

        if (dstIp == myMeshIp) {
            val plainIpPacket = MeshCrypto.decrypt(buf, 10, encLen, aesKey) ?: return
            runCatching {
                tunOutput?.write(plainIpPacket)
            }
        } else if (ttl > 1) {
            // Multi-hop Mesh-VPN forwarding!
            val targetNodeId = nodeIdByMeshIp[dstIp] ?: return
            val peer = peerByNodeId[targetNodeId] ?: return
            val nextHop = resolveNextHopEndpoint(peer) ?: return
            buf[5] = (ttl - 1).toByte()
            runCatching {
                udpSocket?.send(DatagramPacket(buf, len, nextHop))
            }
        }
    }

    private fun broadcastTunPacketToMesh(rawIpPacket: ByteArray, length: Int) {
        if (length > 1450 || myNodeId.isBlank()) return
        val socket = udpSocket ?: return
        val directNeighbors = peerByNodeId.values
            .filter { it.hops == 1 }
            .distinctBy { "${it.endpointHost}:${it.endpointPort}" }
        if (directNeighbors.isEmpty()) return

        val originBytes = myNodeId.toByteArray(Charsets.UTF_8)
        if (originBytes.size > 120) return

        val seq = bcastSeqGenerator.incrementAndGet()
        seenBroadcastIds["$myNodeId:$seq"] = System.currentTimeMillis()

        val encrypted = MeshCrypto.encrypt(rawIpPacket, length, aesKey)
        val headerLen = 7 + originBytes.size + 8
        val out = ByteArray(headerLen + encrypted.size)
        writeMagic(out)
        out[4] = PKT_TUN_BCAST
        out[5] = 4 // TTL hops
        out[6] = originBytes.size.toByte()
        System.arraycopy(originBytes, 0, out, 7, originBytes.size)
        ByteBuffer.wrap(out, 7 + originBytes.size, 8).putLong(seq)
        System.arraycopy(encrypted, 0, out, headerLen, encrypted.size)

        directNeighbors.forEach { neighbor ->
            runCatching {
                val target = InetSocketAddress(neighbor.endpointHost, neighbor.endpointPort)
                socket.send(DatagramPacket(out, out.size, target))
                bytesTxCounter.addAndGet(encrypted.size.toLong())
            }
        }
    }

    private fun handleIncomingTunBroadcast(
        buf: ByteArray,
        len: Int,
        senderAddr: InetAddress,
        senderPort: Int
    ) {
        if (len < 18) return
        val ttl = buf[5].toInt() and 0xFF
        val originLen = buf[6].toInt() and 0xFF
        val headerLen = 7 + originLen + 8
        if (headerLen >= len) return
        val originNodeId = String(buf, 7, originLen, Charsets.UTF_8)
        if (originNodeId.isBlank() || originNodeId == myNodeId) return

        val seq = ByteBuffer.wrap(buf, 7 + originLen, 8).getLong()
        val dedupKey = "$originNodeId:$seq"
        val now = System.currentTimeMillis()
        if (seenBroadcastIds.putIfAbsent(dedupKey, now) != null) return

        val encLen = len - headerLen
        bytesRxCounter.addAndGet(encLen.toLong())
        val plainIpPacket = MeshCrypto.decrypt(buf, headerLen, encLen, aesKey) ?: return

        if (myMeshIp.isNotBlank()) {
            val senderMeshIp = MeshCrypto.deriveMeshIp(originNodeId)
            val rewritten = MeshBroadcastPacketHelper.rewriteForLocalTun(
                packet = plainIpPacket,
                length = plainIpPacket.size,
                senderMeshIp = senderMeshIp,
                localMeshIp = myMeshIp
            )
            if (rewritten != null) {
                runCatching {
                    tunOutput?.write(rewritten)
                }
            }
        }

        if (ttl > 1) {
            val senderIp = senderAddr.hostAddress
            val forwardTargets = peerByNodeId.values
                .filter {
                    it.hops == 1 &&
                        it.nodeId != originNodeId &&
                        !(it.endpointHost == senderIp && it.endpointPort == senderPort)
                }
                .distinctBy { "${it.endpointHost}:${it.endpointPort}" }
            if (forwardTargets.isNotEmpty()) {
                buf[5] = (ttl - 1).toByte()
                forwardTargets.forEach { neighbor ->
                    runCatching {
                        val target = InetSocketAddress(neighbor.endpointHost, neighbor.endpointPort)
                        udpSocket?.send(DatagramPacket(buf, len, target))
                    }
                }
            }
        }
    }

    private fun handleIncomingAppFrame(buf: ByteArray, len: Int) {
        if (len < 8) return
        val ttl = buf[5].toInt() and 0xFF
        val targetLen = buf[6].toInt() and 0xFF
        if (7 + targetLen >= len) return
        val targetNodeId = String(buf, 7, targetLen, Charsets.UTF_8)
        val encOffset = 7 + targetLen
        val encLen = len - encOffset
        val rxTotal = bytesRxCounter.addAndGet(encLen.toLong())
        _vpnState.update { it.copy(bytesEncryptedRx = rxTotal) }

        if (targetNodeId == myNodeId) {
            dispatchDecryptedAppPayload(buf, encOffset, encLen)
        } else if (ttl > 1) {
            val peer = peerByNodeId[targetNodeId] ?: return
            val nextHop = resolveNextHopEndpoint(peer) ?: return
            buf[5] = (ttl - 1).toByte()
            runCatching {
                udpSocket?.send(DatagramPacket(buf, len, nextHop))
            }
        }
    }

    private fun handleIncomingAppFragment(buf: ByteArray, len: Int) {
        if (len < 20) return
        val ttl = buf[5].toInt() and 0xFF
        val targetLen = buf[6].toInt() and 0xFF
        val headerLen = 7 + targetLen + 12
        if (headerLen >= len) return
        val targetNodeId = String(buf, 7, targetLen, Charsets.UTF_8)

        if (targetNodeId == myNodeId) {
            val meta = ByteBuffer.wrap(buf, 7 + targetLen, 12)
            val transferId = meta.getLong()
            val fragIdx = meta.getShort().toInt() and 0xFFFF
            val totalFrags = meta.getShort().toInt() and 0xFFFF
            if (totalFrags !in 1..256 || fragIdx !in 0 until totalFrags) return

            val chunkLen = len - headerLen
            bytesRxCounter.addAndGet(chunkLen.toLong())
            val chunk = buf.copyOfRange(headerLen, len)
            val fragBuffer = pendingAppFragments.getOrPut(transferId) {
                AppFragmentBuffer(totalFrags)
            }
            val assembled = fragBuffer.addPart(fragIdx, chunk) ?: return
            pendingAppFragments.remove(transferId)
            val rxTotal = bytesRxCounter.get()
            _vpnState.update { it.copy(bytesEncryptedRx = rxTotal) }
            dispatchDecryptedAppPayload(assembled, 0, assembled.size)
        } else if (ttl > 1) {
            val peer = peerByNodeId[targetNodeId] ?: return
            val nextHop = resolveNextHopEndpoint(peer) ?: return
            buf[5] = (ttl - 1).toByte()
            runCatching {
                udpSocket?.send(DatagramPacket(buf, len, nextHop))
            }
        }
    }

    private fun dispatchDecryptedAppPayload(encBuf: ByteArray, offset: Int, length: Int) {
        val plain = MeshCrypto.decrypt(encBuf, offset, length, aesKey) ?: return
        val wrapper = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull() ?: return
        val senderId = wrapper.optString("senderId")
        val innerJson = wrapper.optString("payload")
        if (senderId.isNotBlank() && innerJson.isNotBlank()) {
            appFrameListener?.invoke(senderId, innerJson)
        }
    }

    private fun handleIncomingCallMedia(buf: ByteArray, len: Int) {
        if (len < 10) return
        val ttl = buf[5].toInt() and 0xFF
        val targetLen = buf[6].toInt() and 0xFF
        if (8 + targetLen >= len) return
        val targetNodeId = String(buf, 7, targetLen, Charsets.UTF_8)
        val senderLen = buf[7 + targetLen].toInt() and 0xFF
        val encOffset = 8 + targetLen + senderLen
        if (encOffset >= len) return
        val senderNodeId = String(buf, 8 + targetLen, senderLen, Charsets.UTF_8)
        val encLen = len - encOffset
        bytesRxCounter.addAndGet(encLen.toLong())

        if (targetNodeId == myNodeId) {
            val plain = MeshCrypto.decrypt(buf, encOffset, encLen, aesKey) ?: return
            callMediaListener?.invoke(senderNodeId, plain)
        } else if (ttl > 1) {
            val peer = peerByNodeId[targetNodeId] ?: return
            val nextHop = resolveNextHopEndpoint(peer) ?: return
            buf[5] = (ttl - 1).toByte()
            runCatching {
                udpSocket?.send(DatagramPacket(buf, len, nextHop))
            }
        }
    }

    private fun handleIncomingCallMediaFragment(buf: ByteArray, len: Int) {
        if (len < 22) return
        val ttl = buf[5].toInt() and 0xFF
        val targetLen = buf[6].toInt() and 0xFF
        if (8 + targetLen >= len) return
        val targetNodeId = String(buf, 7, targetLen, Charsets.UTF_8)
        val senderLen = buf[7 + targetLen].toInt() and 0xFF
        val baseHeader = 8 + targetLen + senderLen
        val fullHeader = baseHeader + 12
        if (fullHeader >= len) return
        val senderNodeId = String(buf, 8 + targetLen, senderLen, Charsets.UTF_8)

        if (targetNodeId == myNodeId) {
            val meta = ByteBuffer.wrap(buf, baseHeader, 12)
            val transferId = meta.getLong()
            val fragIdx = meta.getShort().toInt() and 0xFFFF
            val totalFrags = meta.getShort().toInt() and 0xFFFF
            if (totalFrags !in 1..128 || fragIdx !in 0 until totalFrags) return

            val chunkLen = len - fullHeader
            bytesRxCounter.addAndGet(chunkLen.toLong())
            val chunk = buf.copyOfRange(fullHeader, len)
            val fragKey = "$senderNodeId:$transferId"
            val fragBuffer = pendingCallFragments.getOrPut(fragKey) {
                AppFragmentBuffer(totalFrags)
            }
            val assembled = fragBuffer.addPart(fragIdx, chunk) ?: return
            pendingCallFragments.remove(fragKey)
            val plain = MeshCrypto.decrypt(assembled, 0, assembled.size, aesKey) ?: return
            callMediaListener?.invoke(senderNodeId, plain)
        } else if (ttl > 1) {
            val peer = peerByNodeId[targetNodeId] ?: return
            val nextHop = resolveNextHopEndpoint(peer) ?: return
            buf[5] = (ttl - 1).toByte()
            runCatching {
                udpSocket?.send(DatagramPacket(buf, len, nextHop))
            }
        }
    }

    private fun resolveNextHopEndpoint(peer: MeshTunnelPeer): InetSocketAddress? {
        return if (peer.hops == 1 || peer.viaNodeId == null) {
            InetSocketAddress(peer.endpointHost, peer.endpointPort)
        } else {
            val relay = peerByNodeId[peer.viaNodeId] ?: return null
            InetSocketAddress(relay.endpointHost, relay.endpointPort)
        }
    }

    private fun writeMagic(dst: ByteArray) {
        dst[0] = MAGIC_0
        dst[1] = MAGIC_1
        dst[2] = MAGIC_2
        dst[3] = MAGIC_3
    }

    private fun hasMagic(buf: ByteArray): Boolean =
        buf[0] == MAGIC_0 && buf[1] == MAGIC_1 && buf[2] == MAGIC_2 && buf[3] == MAGIC_3
}
