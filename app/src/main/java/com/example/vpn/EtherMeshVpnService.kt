package com.example.vpn

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.util.Log

class EtherMeshVpnService : VpnService() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopMeshVpn()
            return START_NOT_STICKY
        }

        val meshIp = intent?.getStringExtra(EXTRA_MESH_IP)
            ?: MeshTunnelEngine.vpnState.value.myMeshIp.ifBlank { "10.77.1.1" }

        startMeshVpn(meshIp)
        return START_STICKY
    }

    private fun startMeshVpn(meshIp: String) {
        runCatching {
            val pfd = Builder()
                .setSession("Эфир Mesh-VPN")
                .addAddress(meshIp, 16)
                .addRoute("10.77.0.0", 16)
                .setMtu(1380)
                .allowBypass()
                .establish()

            if (pfd != null) {
                MeshTunnelEngine.attachVpnInterface(this, pfd)
                Log.i(TAG, "Mesh-VPN TUN established at $meshIp/16")
            } else {
                Log.w(TAG, "Failed to establish TUN interface (null pfd)")
                stopSelf()
            }
        }.onFailure { error ->
            Log.e(TAG, "Error establishing Mesh-VPN", error)
            stopSelf()
        }
    }

    private fun stopMeshVpn() {
        MeshTunnelEngine.detachVpnInterface()
        stopSelf()
    }

    override fun onRevoke() {
        stopMeshVpn()
        super.onRevoke()
    }

    override fun onDestroy() {
        MeshTunnelEngine.detachVpnInterface()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "EtherMeshVpnService"
        const val ACTION_START = "com.example.vpn.ACTION_START_MESH_VPN"
        const val ACTION_STOP = "com.example.vpn.ACTION_STOP_MESH_VPN"
        const val EXTRA_MESH_IP = "extra_mesh_ip"

        fun start(context: Context, meshIp: String) {
            val intent = Intent(context, EtherMeshVpnService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_MESH_IP, meshIp)
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, EtherMeshVpnService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
