package com.example.ui

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.model.CallState
import com.example.model.ChatMessage
import com.example.model.GroupRoom
import com.example.model.LocalNodeInfo
import com.example.model.PeerNode
import com.example.model.WifiDirectPeer
import com.example.p2p.EtherNodeForegroundService
import com.example.p2p.P2pNodeEngine
import com.example.update.GitHubUpdateChecker
import com.example.update.GitHubUpdateState
import com.example.update.UpdateCheckResult
import com.example.vpn.MeshVpnState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

class EtherViewModel(application: Application) : AndroidViewModel(application) {

    private val nodeEngine = P2pNodeEngine.getInstance(application)

    val localNode: StateFlow<LocalNodeInfo> = nodeEngine.localNode
    val peers: StateFlow<List<PeerNode>> = nodeEngine.peers
    val groups: StateFlow<List<GroupRoom>> = nodeEngine.groups
    val wifiDirectPeers: StateFlow<List<WifiDirectPeer>> = nodeEngine.wifiDirectPeers
    val isWifiDirectScanning: StateFlow<Boolean> = nodeEngine.isWifiDirectScanning
    val meshVpnState: StateFlow<MeshVpnState> = nodeEngine.meshVpnState
    val messagesByPeer: StateFlow<Map<String, List<ChatMessage>>> = nodeEngine.messagesByPeer
    val callState: StateFlow<CallState> = nodeEngine.callState
    val remoteVideoFrame: StateFlow<Bitmap?> = nodeEngine.remoteVideoFrame
    val events: SharedFlow<String> = nodeEngine.events
    val isBackgroundServiceRunning: StateFlow<Boolean> = EtherNodeForegroundService.serviceRunningFlow

    private val _updateState = MutableStateFlow(
        GitHubUpdateState(
            repoSlug = GitHubUpdateChecker.getConfiguredRepo(),
            currentBuildNumber = BuildConfig.GITHUB_BUILD_NUMBER,
            currentVersionName = BuildConfig.VERSION_NAME
        )
    )
    val updateState: StateFlow<GitHubUpdateState> = _updateState.asStateFlow()

    init {
        nodeEngine.startNode()
        if (_updateState.value.repoSlug.isNotBlank()) {
            checkForGitHubUpdates(isAutoCheck = true)
        }
    }

    fun checkForGitHubUpdates(isAutoCheck: Boolean = false) {
        val context = getApplication<Application>()
        val targetSlug = GitHubUpdateChecker.getConfiguredRepo()
        if (targetSlug.isBlank()) {
            if (!isAutoCheck) {
                _updateState.update {
                    it.copy(
                        isChecking = false,
                        errorMessage = null,
                        upToDateChecked = false
                    )
                }
            }
            return
        }

        _updateState.update {
            it.copy(
                repoSlug = targetSlug,
                isChecking = true,
                errorMessage = null,
                upToDateChecked = false
            )
        }

        viewModelScope.launch {
            when (val result = GitHubUpdateChecker.checkForUpdates(context)) {
                is UpdateCheckResult.UpdateAvailable -> {
                    val dismissed = isAutoCheck &&
                        GitHubUpdateChecker.isReleaseDismissed(context, result.release.assetId)
                    _updateState.update {
                        it.copy(
                            isChecking = false,
                            availableUpdate = result.release,
                            upToDateChecked = false,
                            errorMessage = null,
                            isDismissed = dismissed
                        )
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    _updateState.update {
                        it.copy(
                            isChecking = false,
                            availableUpdate = null,
                            upToDateChecked = !isAutoCheck,
                            errorMessage = null,
                            isDismissed = false
                        )
                    }
                }
                is UpdateCheckResult.Failed -> {
                    _updateState.update {
                        it.copy(
                            isChecking = false,
                            errorMessage = if (isAutoCheck) null else result.reason,
                            upToDateChecked = false
                        )
                    }
                }
            }
        }
    }

    fun dismissUpdateBanner() {
        val assetId = _updateState.value.availableUpdate?.assetId ?: 0L
        if (assetId > 0L) {
            GitHubUpdateChecker.dismissRelease(getApplication(), assetId)
        }
        _updateState.update { it.copy(isDismissed = true) }
    }

    fun updateDisplayName(name: String) = nodeEngine.updateDisplayName(name)

    fun updateMeshPassphrase(passphrase: String) = nodeEngine.updateMeshPassphrase(passphrase)

    fun refreshGlobalCode() = nodeEngine.refreshGlobalCode()

    fun rescanPeers() = nodeEngine.rescanPeers()

    fun startWifiDirectDiscovery() = nodeEngine.startWifiDirectDiscovery()

    fun connectWifiDirectPeer(deviceAddress: String) =
        nodeEngine.connectWifiDirectPeer(deviceAddress)

    fun connectByInviteCode(codeInput: String) = nodeEngine.connectByInviteCode(codeInput)

    fun openChatWithPeer(conversationId: String) {
        nodeEngine.markPeerRead(conversationId)
        if (!GroupRoom.isGroupConversation(conversationId)) {
            nodeEngine.ensurePeerConnected(conversationId)
        }
    }

    fun markPeerRead(conversationId: String) = nodeEngine.markPeerRead(conversationId)

    fun createGroupRoom(name: String, memberPeerIds: List<String>): GroupRoom? =
        nodeEngine.createGroupRoom(name, memberPeerIds)

    fun sendTextMessage(conversationId: String, text: String) =
        nodeEngine.sendTextMessage(conversationId, text)

    fun sendMediaMessage(
        conversationId: String,
        uri: Uri,
        forceDocumentMode: Boolean = false,
        caption: String = ""
    ) = nodeEngine.sendMediaMessage(conversationId, uri, forceDocumentMode, caption)

    fun sendVoiceMessage(conversationId: String, file: File, durationMs: Long) =
        nodeEngine.sendVoiceMessage(conversationId, file, durationMs)

    fun sendTyping(conversationId: String, isTyping: Boolean) =
        nodeEngine.sendTyping(conversationId, isTyping)

    fun startVoiceCall(peerId: String, isVideo: Boolean = false) =
        nodeEngine.startVoiceCall(peerId, isVideo)

    fun acceptIncomingCall() = nodeEngine.acceptIncomingCall()

    fun rejectIncomingCall() = nodeEngine.rejectIncomingCall()

    fun endActiveCall() = nodeEngine.endActiveCall()

    fun toggleMute() = nodeEngine.toggleMute()

    fun toggleSpeaker() = nodeEngine.toggleSpeaker()

    fun toggleCallCamera() = nodeEngine.toggleCallCamera()

    fun sendVideoFrameJpeg(jpegBytes: ByteArray) = nodeEngine.sendVideoFrameJpeg(jpegBytes)

    override fun onCleared() {
        super.onCleared()
        if (!EtherNodeForegroundService.isServiceRunning) {
            nodeEngine.shutdown()
        }
    }
}
