package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.example.model.CallState
import com.example.model.ChatMessage
import com.example.model.LocalNodeInfo
import com.example.model.PeerNode
import com.example.model.WifiDirectPeer
import com.example.p2p.P2pNodeEngine
import com.example.vpn.MeshVpnState
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

class EtherViewModel(application: Application) : AndroidViewModel(application) {

    private val nodeEngine = P2pNodeEngine(application)

    val localNode: StateFlow<LocalNodeInfo> = nodeEngine.localNode
    val peers: StateFlow<List<PeerNode>> = nodeEngine.peers
    val wifiDirectPeers: StateFlow<List<WifiDirectPeer>> = nodeEngine.wifiDirectPeers
    val isWifiDirectScanning: StateFlow<Boolean> = nodeEngine.isWifiDirectScanning
    val meshVpnState: StateFlow<MeshVpnState> = nodeEngine.meshVpnState
    val messagesByPeer: StateFlow<Map<String, List<ChatMessage>>> = nodeEngine.messagesByPeer
    val callState: StateFlow<CallState> = nodeEngine.callState
    val events: SharedFlow<String> = nodeEngine.events

    init {
        nodeEngine.startNode()
    }

    fun updateDisplayName(name: String) = nodeEngine.updateDisplayName(name)

    fun updateMeshPassphrase(passphrase: String) = nodeEngine.updateMeshPassphrase(passphrase)

    fun refreshGlobalCode() = nodeEngine.refreshGlobalCode()

    fun rescanPeers() = nodeEngine.rescanPeers()

    fun startWifiDirectDiscovery() = nodeEngine.startWifiDirectDiscovery()

    fun connectWifiDirectPeer(deviceAddress: String) =
        nodeEngine.connectWifiDirectPeer(deviceAddress)

    fun connectByInviteCode(codeInput: String) = nodeEngine.connectByInviteCode(codeInput)

    fun openChatWithPeer(peerId: String) {
        nodeEngine.markPeerRead(peerId)
        nodeEngine.ensurePeerConnected(peerId)
    }

    fun markPeerRead(peerId: String) = nodeEngine.markPeerRead(peerId)

    fun sendTextMessage(peerId: String, text: String) = nodeEngine.sendTextMessage(peerId, text)

    fun sendTyping(peerId: String, isTyping: Boolean) = nodeEngine.sendTyping(peerId, isTyping)

    fun startVoiceCall(peerId: String) = nodeEngine.startVoiceCall(peerId)

    fun acceptIncomingCall() = nodeEngine.acceptIncomingCall()

    fun rejectIncomingCall() = nodeEngine.rejectIncomingCall()

    fun endActiveCall() = nodeEngine.endActiveCall()

    fun toggleMute() = nodeEngine.toggleMute()

    fun toggleSpeaker() = nodeEngine.toggleSpeaker()

    override fun onCleared() {
        super.onCleared()
        nodeEngine.shutdown()
    }
}
