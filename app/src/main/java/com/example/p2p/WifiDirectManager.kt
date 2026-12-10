package com.example.p2p

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.model.WifiDirectPeer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class WifiDirectManager(
    private val context: Context,
    private val onGroupConnected: (groupOwnerHost: String, isGroupOwner: Boolean) -> Unit,
    private val onStatusMessage: (String) -> Unit
) {
    private val manager: WifiP2pManager? =
        context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val channel: WifiP2pManager.Channel? =
        manager?.initialize(context, Looper.getMainLooper(), null)

    private val _nearbyDevices = MutableStateFlow<List<WifiDirectPeer>>(emptyList())
    val nearbyDevices: StateFlow<List<WifiDirectPeer>> = _nearbyDevices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private var isReceiverRegistered = false

    private val receiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val mgr = manager ?: return
            val ch = channel ?: return

            when (action) {
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> {
                    if (hasNearbyPermission()) {
                        runCatching {
                            mgr.requestPeers(ch) { peerList ->
                                _nearbyDevices.value = peerList.deviceList.map { dev ->
                                    WifiDirectPeer(
                                        deviceAddress = dev.deviceAddress,
                                        deviceName = dev.deviceName.ifBlank { "Устройство Android" },
                                        isConnected = dev.status == WifiP2pDevice.CONNECTED,
                                        isInvited = dev.status == WifiP2pDevice.INVITED
                                    )
                                }
                            }
                        }
                    }
                }

                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    if (hasNearbyPermission()) {
                        runCatching {
                            mgr.requestConnectionInfo(ch) { info ->
                                val ownerHost = info?.groupOwnerAddress?.hostAddress
                                if (info != null && info.groupFormed && !ownerHost.isNullOrBlank()) {
                                    onGroupConnected(ownerHost, info.isGroupOwner)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    fun hasNearbyPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun startDiscovery() {
        val mgr = manager
        val ch = channel
        if (mgr == null || ch == null) {
            onStatusMessage("Wi-Fi Direct не поддерживается на этом устройстве")
            return
        }
        if (!hasNearbyPermission()) return

        registerReceiverIfNeeded()
        _isScanning.value = true

        runCatching {
            mgr.discoverPeers(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    Log.d(TAG, "Wi-Fi Direct peer discovery started")
                }

                override fun onFailure(reason: Int) {
                    _isScanning.value = false
                    Log.w(TAG, "Wi-Fi Direct discovery failed: $reason")
                }
            })
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToDevice(deviceAddress: String) {
        val mgr = manager ?: return
        val ch = channel ?: return
        if (!hasNearbyPermission()) return

        registerReceiverIfNeeded()
        val config = WifiP2pConfig().apply {
            this.deviceAddress = deviceAddress
            wps.setup = WpsInfo.PBC
        }
        runCatching {
            mgr.connect(ch, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {
                    onStatusMessage("Запрос на прямое подключение отправлен…")
                }

                override fun onFailure(reason: Int) {
                    onStatusMessage("Не удалось подключиться по Wi-Fi Direct")
                }
            })
        }
    }

    fun stop() {
        _isScanning.value = false
        if (isReceiverRegistered) {
            runCatching { context.unregisterReceiver(receiver) }
            isReceiverRegistered = false
        }
    }

    private fun registerReceiverIfNeeded() {
        if (isReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        isReceiverRegistered = true
    }

    companion object {
        private const val TAG = "WifiDirectManager"
    }
}
