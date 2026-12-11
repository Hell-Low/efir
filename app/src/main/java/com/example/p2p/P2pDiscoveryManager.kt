package com.example.p2p

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.ArrayDeque

data class DiscoveredPeer(
    val nodeId: String,
    val displayName: String,
    val host: String,
    val tcpPort: Int,
    val udpPort: Int
)

class P2pDiscoveryManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onPeerDiscovered: (DiscoveredPeer) -> Unit
) {
    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private var multicastLock: WifiManager.MulticastLock? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private var beaconSocket: DatagramSocket? = null
    private var beaconBroadcastJob: Job? = null
    private var beaconListenJob: Job? = null
    private var rescanJob: Job? = null
    private var resolveTimeoutJob: Job? = null

    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private val resolveLock = Any()
    private var isResolving = false

    private var currentNodeId: String = ""
    private var currentDisplayName: String = ""
    private var currentTcpPort: Int = 0
    private var currentUdpPort: Int = 0

    @Volatile
    private var isStarted = false

    fun start(nodeId: String, displayName: String, tcpPort: Int, udpPort: Int) {
        currentNodeId = nodeId
        currentDisplayName = displayName
        currentTcpPort = tcpPort
        currentUdpPort = udpPort
        if (isStarted) {
            restartNsdRegistration()
            return
        }
        isStarted = true
        acquireMulticastLock()
        startNsdRegistration()
        startNsdDiscovery()
        startUdpBeacon()
    }

    fun updateIdentity(displayName: String) {
        currentDisplayName = displayName
        if (isStarted) {
            restartNsdRegistration()
        }
    }

    fun triggerRescan() {
        if (!isStarted) return
        rescanJob?.cancel()
        rescanJob = scope.launch(Dispatchers.IO) {
            sendSingleBeacon()
            stopNsdDiscovery()
            delay(250L)
            if (isStarted) {
                startNsdDiscovery()
            }
        }
    }

    fun stop() {
        isStarted = false
        rescanJob?.cancel()
        resolveTimeoutJob?.cancel()
        synchronized(resolveLock) {
            resolveQueue.clear()
            isResolving = false
        }
        stopNsdDiscovery()
        stopNsdRegistration()
        beaconBroadcastJob?.cancel()
        beaconListenJob?.cancel()
        runCatching { beaconSocket?.close() }
        beaconSocket = null
        releaseMulticastLock()
    }

    private fun acquireMulticastLock() {
        runCatching {
            val lock = wifiManager?.createMulticastLock("EtherP2PMulticast")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            multicastLock = lock
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
        multicastLock = null
    }

    private fun restartNsdRegistration() {
        stopNsdRegistration()
        startNsdRegistration()
    }

    private fun startNsdRegistration() {
        val manager = nsdManager ?: return
        if (currentTcpPort <= 0) return

        val serviceInfo = NsdServiceInfo().apply {
            serviceName = "Ether-${currentNodeId.take(6)}"
            serviceType = SERVICE_TYPE
            port = currentTcpPort
            setAttribute("id", currentNodeId)
            setAttribute("name", currentDisplayName.take(32))
            setAttribute("udp", currentUdpPort.toString())
        }

        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                Log.d(TAG, "NSD registered: ${info.serviceName}")
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "NSD registration failed: $errorCode")
            }

            override fun onServiceUnregistered(arg0: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching {
            manager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun stopNsdRegistration() {
        val listener = registrationListener ?: return
        registrationListener = null
        runCatching {
            nsdManager?.unregisterService(listener)
        }
    }

    private fun startNsdDiscovery() {
        val manager = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceType != SERVICE_TYPE && !service.serviceType.contains("_etherp2p")) {
                    return
                }
                if (service.serviceName == "Ether-${currentNodeId.take(6)}") return
                resolveNsdService(service)
            }

            override fun onServiceLost(service: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { manager.stopServiceDiscovery(this) }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { manager.stopServiceDiscovery(this) }
            }
        }
        discoveryListener = listener
        runCatching {
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun stopNsdDiscovery() {
        val listener = discoveryListener ?: return
        discoveryListener = null
        runCatching {
            nsdManager?.stopServiceDiscovery(listener)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNsdService(service: NsdServiceInfo) {
        synchronized(resolveLock) {
            if (resolveQueue.none { it.serviceName == service.serviceName }) {
                resolveQueue.addLast(service)
            }
            if (!isResolving) {
                resolveNextFromQueueLocked()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNextFromQueueLocked() {
        val manager = nsdManager ?: run {
            resolveQueue.clear()
            isResolving = false
            return
        }
        val next = resolveQueue.pollFirst()
        if (next == null || !isStarted) {
            isResolving = false
            return
        }
        isResolving = true
        resolveTimeoutJob?.cancel()
        resolveTimeoutJob = scope.launch {
            delay(4000L)
            onResolveStepFinished()
        }
        val started = runCatching {
            manager.resolveService(
                next,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        onResolveStepFinished()
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        try {
                            val hostAddress = serviceInfo.host?.hostAddress ?: return
                            val attrs = serviceInfo.attributes
                            val peerId = attrs["id"]?.decodeToString() ?: serviceInfo.serviceName
                            if (peerId == currentNodeId) return
                            val peerName = attrs["name"]?.decodeToString() ?: serviceInfo.serviceName
                            val udpPort = attrs["udp"]?.decodeToString()?.toIntOrNull() ?: 0
                            onPeerDiscovered(
                                DiscoveredPeer(
                                    nodeId = peerId,
                                    displayName = peerName,
                                    host = hostAddress,
                                    tcpPort = serviceInfo.port,
                                    udpPort = udpPort
                                )
                            )
                        } finally {
                            onResolveStepFinished()
                        }
                    }
                }
            )
            true
        }.getOrDefault(false)
        if (!started) {
            onResolveStepFinished()
        }
    }

    private fun onResolveStepFinished() {
        resolveTimeoutJob?.cancel()
        synchronized(resolveLock) {
            isResolving = false
            resolveNextFromQueueLocked()
        }
    }

    private fun startUdpBeacon() {
        beaconListenJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    bind(InetSocketAddress(BEACON_PORT))
                }
                beaconSocket = socket
                val buffer = ByteArray(1024)
                while (isActive && isStarted) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    socket.receive(packet)
                    val payload = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val senderIp = packet.address?.hostAddress ?: continue
                    parseBeacon(payload, senderIp)?.let { discovered ->
                        if (discovered.nodeId != currentNodeId) {
                            onPeerDiscovered(discovered)
                        }
                    }
                }
            }.onFailure {
                Log.w(TAG, "UDP beacon listener stopped: ${it.message}")
            }
        }

        beaconBroadcastJob = scope.launch(Dispatchers.IO) {
            while (isActive && isStarted) {
                sendSingleBeacon()
                delay(BEACON_INTERVAL_MS)
            }
        }
    }

    private fun sendSingleBeacon() {
        if (currentTcpPort <= 0) return
        val socket = beaconSocket ?: return
        val json = JSONObject().apply {
            put("t", "BEACON")
            put("id", currentNodeId)
            put("name", currentDisplayName)
            put("tcp", currentTcpPort)
            put("udp", currentUdpPort)
        }.toString()
        val data = json.toByteArray(Charsets.UTF_8)
        for (broadcastAddr in NetworkAddressHelper.getBroadcastAddresses()) {
            runCatching {
                val packet = DatagramPacket(data, data.size, broadcastAddr, BEACON_PORT)
                socket.send(packet)
            }
        }
    }

    private fun parseBeacon(raw: String, senderIp: String): DiscoveredPeer? {
        return runCatching {
            val json = JSONObject(raw)
            if (json.optString("t") != "BEACON") return null
            val id = json.getString("id")
            val name = json.optString("name", "Узел")
            val tcp = json.getInt("tcp")
            val udp = json.optInt("udp", 0)
            if (tcp <= 0) return null
            DiscoveredPeer(
                nodeId = id,
                displayName = name,
                host = senderIp,
                tcpPort = tcp,
                udpPort = udp
            )
        }.getOrNull()
    }

    companion object {
        private const val TAG = "P2pDiscovery"
        private const val SERVICE_TYPE = "_etherp2p._tcp."
        private const val BEACON_PORT = 45678
        private const val BEACON_INTERVAL_MS = 3000L
    }
}
