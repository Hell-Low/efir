package com.example.vpn

import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import com.example.p2p.NodeCodeCodec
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

    private var appFrameListener: ((senderNodeId: String, jsonFrame: String) -> Unit)? = null
    private var peerUpdateListener: ((MeshTunnelPeer) -> Unit)? = null

    private val peerByNodeId = ConcurrentHashMap<String, MeshTunnelPeer>()
    private val nodeIdByMeshIp = ConcurrentHashMap<String, String>()
    private val pendingPunchTargets = ConcurrentHashMap<String, InetSocketAddress>()

    private val _vpnState = MutableStateFlow(MeshVpnState())
    val vpnState: StateFlow<MeshVpnState> = _vpnState.asStateFlow()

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

    fun refreshPublicEndpoint() {
        val socket = udpSocket ?: return
        stunJob?.cancel()
        stunJob = scope.launch {
            _vpnState.update { it.copy(stunStatus = "STUN-поиск внешнего канала…") }
            val endpoint = StunClient.discoverPublicEndpoint(socket)
            if (endpoint != null) {
                val globalCode = NodeCodeCodec.encodeGlobal(endpoint.publicIp, endpoint.publicPort)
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
                pendingPunchTargets["$host:$udpPort"] = target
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

        val packet = ByteArray(4 + 1 + 1 + 1 + targetBytes.size + encrypted.size)
        writeMagic(packet)
        packet[4] = PKT_APP_FRAME
        packet[5] = 4 // TTL hops
        packet[6] = targetBytes.size.toByte()
        System.arraycopy(targetBytes, 0, packet, 7, targetBytes.size)
        System.arraycopy(encrypted, 0, packet, 7 + targetBytes.size, encrypted.size)

        return runCatching {
            socket.send(DatagramPacket(packet, packet.size, nextHop))
            _vpnState.update { it.copy(bytesEncryptedTx = it.bytesEncryptedTx + encrypted.size) }
            true
        }.getOrDefault(false)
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

                    val dstIp = MeshCrypto.bytesToIpString(buffer, 16)
                    routeTunPacketToMesh(dstIp, buffer, len)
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
        runCatching { udpSocket?.close() }
        udpSocket = null
        peerByNodeId.clear()
        nodeIdByMeshIp.clear()
        pendingPunchTargets.clear()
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
            val buf = ByteArray(4096)
            while (isActive && !socket.isClosed) {
                val packet = DatagramPacket(buf, buf.size)
                val received = runCatching {
                    socket.receive(packet)
                    true
                }.getOrDefault(false)
                if (!received) break

                val len = packet.length
                val senderAddr = packet.address ?: continue
                val senderPort = packet.port
                if (len < 6 || !hasMagic(buf)) continue

                when (buf[4]) {
                    PKT_PUNCH_HELLO -> handlePunchHello(buf, len, senderAddr, senderPort)
                    PKT_PUNCH_ACK -> handlePunchAck(buf, len, senderAddr, senderPort)
                    PKT_TUN_IP -> handleIncomingTunPacket(buf, len)
                    PKT_APP_FRAME -> handleIncomingAppFrame(buf, len)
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
                pendingPunchTargets.values.forEach { target ->
                    sendPunchHello(target)
                }
                peerByNodeId.values.filter { it.hops == 1 }.forEach { peer ->
                    if (now - peer.lastSeenAt < 45_000L) {
                        val target = InetSocketAddress(peer.endpointHost, peer.endpointPort)
                        sendPunchHello(target)
                    } else {
                        peerByNodeId.remove(peer.nodeId)
                    }
                }
                _vpnState.update { it.copy(activeMeshPeers = peerByNodeId.size) }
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
            _vpnState.update { it.copy(bytesEncryptedTx = it.bytesEncryptedTx + encrypted.size) }
        }
    }

    private fun handleIncomingTunPacket(buf: ByteArray, len: Int) {
        if (len <= 10) return
        val ttl = buf[5].toInt() and 0xFF
        val dstIp = MeshCrypto.bytesToIpString(buf, 6)
        val encLen = len - 10
        _vpnState.update { it.copy(bytesEncryptedRx = it.bytesEncryptedRx + encLen) }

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

    private fun handleIncomingAppFrame(buf: ByteArray, len: Int) {
        if (len < 8) return
        val ttl = buf[5].toInt() and 0xFF
        val targetLen = buf[6].toInt() and 0xFF
        if (7 + targetLen >= len) return
        val targetNodeId = String(buf, 7, targetLen, Charsets.UTF_8)
        val encOffset = 7 + targetLen
        val encLen = len - encOffset
        _vpnState.update { it.copy(bytesEncryptedRx = it.bytesEncryptedRx + encLen) }

        if (targetNodeId == myNodeId) {
            val plain = MeshCrypto.decrypt(buf, encOffset, encLen, aesKey) ?: return
            val wrapper = runCatching { JSONObject(String(plain, Charsets.UTF_8)) }.getOrNull() ?: return
            val senderId = wrapper.optString("senderId")
            val innerJson = wrapper.optString("payload")
            if (senderId.isNotBlank() && innerJson.isNotBlank()) {
                appFrameListener?.invoke(senderId, innerJson)
            }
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
