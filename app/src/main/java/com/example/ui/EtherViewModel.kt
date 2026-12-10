package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.model.CallState
import com.example.model.ChatMessage
import com.example.model.LocalNodeInfo
import com.example.model.PeerNode
import com.example.model.WifiDirectPeer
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

    private val _updateState = MutableStateFlow(
        GitHubUpdateState(
            repoSlug = GitHubUpdateChecker.getConfiguredRepo(application),
            currentBuildNumber = BuildConfig.GITHUB_BUILD_NUMBER,
            currentVersionName = BuildConfig.VERSION_NAME
        )
    )
    val updateState: StateFlow<GitHubUpdateState> = _updateState.asStateFlow()

    init {
        nodeEngine.startNode()
        if (_updateState.value.repoSlug.isNotBlank()) {
            checkForGitHubUpdates(repoInput = null, isAutoCheck = true)
        }
    }

    fun checkForGitHubUpdates(repoInput: String? = null, isAutoCheck: Boolean = false) {
        val context = getApplication<Application>()
        val targetSlug = if (!repoInput.isNullOrBlank()) {
            val saved = GitHubUpdateChecker.saveConfiguredRepo(context, repoInput)
            if (saved == null) {
                _updateState.update {
                    it.copy(
                        isChecking = false,
                        errorMessage = "Неверный формат репозитория. Пример: user/ether-p2p"
                    )
                }
                return
            }
            saved
        } else {
            GitHubUpdateChecker.getConfiguredRepo(context)
        }

        if (targetSlug.isBlank()) {
            if (!isAutoCheck) {
                _updateState.update {
                    it.copy(
                        isChecking = false,
                        errorMessage = "Укажите репозиторий GitHub в формате owner/repo"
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
            when (val result = GitHubUpdateChecker.checkForUpdates(context, targetSlug)) {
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
