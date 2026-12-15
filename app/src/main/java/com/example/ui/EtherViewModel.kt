package com.example.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.PowerManager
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
import com.example.update.ApkDownloadResult
import com.example.update.GitHubReleaseInfo
import com.example.update.GitHubUpdateChecker
import com.example.update.GitHubUpdateState
import com.example.update.UpdateCheckResult
import com.example.vpn.MeshVpnState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    val pinnedConversations: StateFlow<Set<String>> = nodeEngine.pinnedConversations
    val pinnedMessagesByConv: StateFlow<Map<String, String>> = nodeEngine.pinnedMessagesByConv
    val disappearingTtlByConv: StateFlow<Map<String, Long>> = nodeEngine.disappearingTtlByConv
    val pendingOutboundCount: StateFlow<Int> = nodeEngine.pendingOutboundCount
    val callState: StateFlow<CallState> = nodeEngine.callState
    val remoteVideoFrame: StateFlow<Bitmap?> = nodeEngine.remoteVideoFrame
    val events: SharedFlow<String> = nodeEngine.events
    val isBackgroundServiceRunning: StateFlow<Boolean> = EtherNodeForegroundService.serviceRunningFlow

    private val _isAppLockEnabled = MutableStateFlow(nodeEngine.prefsManager.isAppLockEnabled())
    val isAppLockEnabled: StateFlow<Boolean> = _isAppLockEnabled.asStateFlow()

    private val _isBiometricLockEnabled = MutableStateFlow(nodeEngine.prefsManager.isBiometricEnabled())
    val isBiometricLockEnabled: StateFlow<Boolean> = _isBiometricLockEnabled.asStateFlow()

    private val _isAppUnlocked = MutableStateFlow(!nodeEngine.prefsManager.isAppLockEnabled())
    val isAppUnlocked: StateFlow<Boolean> = _isAppUnlocked.asStateFlow()

    private val _updateState = MutableStateFlow(
        GitHubUpdateState(
            repoSlug = GitHubUpdateChecker.getConfiguredRepo(),
            currentBuildNumber = BuildConfig.GITHUB_BUILD_NUMBER,
            currentVersionName = BuildConfig.VERSION_NAME
        )
    )
    val updateState: StateFlow<GitHubUpdateState> = _updateState.asStateFlow()

    private val _apkReadyToInstall = MutableSharedFlow<File>(extraBufferCapacity = 2)
    val apkReadyToInstall: SharedFlow<File> = _apkReadyToInstall.asSharedFlow()

    private var downloadJob: Job? = null

    init {
        nodeEngine.startNode()
        viewModelScope.launch(Dispatchers.IO) {
            GitHubUpdateChecker.cleanupDownloadedApks(getApplication())
        }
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

    fun startApkDownload(release: GitHubReleaseInfo) {
        if (_updateState.value.isDownloading) return
        val existingPath = _updateState.value.downloadedApkPath
        if (!existingPath.isNullOrBlank()) {
            val existingFile = File(existingPath)
            if (existingFile.exists() && existingFile.length() > 0L) {
                _apkReadyToInstall.tryEmit(existingFile)
                return
            }
        }

        val context = getApplication<Application>()
        downloadJob?.cancel()
        _updateState.update {
            it.copy(
                isDownloading = true,
                downloadProgress = null,
                downloadedBytes = 0L,
                totalBytes = -1L,
                downloadedApkPath = null,
                downloadError = null
            )
        }

        downloadJob = viewModelScope.launch {
            var lastUiEmitMs = 0L
            val result = GitHubUpdateChecker.downloadApk(
                context = context,
                downloadUrl = release.apkDownloadUrl,
                assetName = release.apkAssetName.ifBlank { "ether-p2p-update.apk" },
                onProgress = { downloaded, total ->
                    val now = android.os.SystemClock.elapsedRealtime()
                    val isDone = total > 0L && downloaded >= total
                    if (isDone || now - lastUiEmitMs >= 80L) {
                        lastUiEmitMs = now
                        val fraction = if (total > 0L) {
                            (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                        } else {
                            null
                        }
                        _updateState.update {
                            it.copy(
                                isDownloading = true,
                                downloadProgress = fraction,
                                downloadedBytes = downloaded,
                                totalBytes = total
                            )
                        }
                    }
                }
            )

            when (result) {
                is ApkDownloadResult.Success -> {
                    _updateState.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = 1f,
                            downloadedApkPath = result.apkFile.absolutePath,
                            downloadError = null
                        )
                    }
                    _apkReadyToInstall.tryEmit(result.apkFile)
                }
                is ApkDownloadResult.Failed -> {
                    _updateState.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = null,
                            downloadError = result.reason
                        )
                    }
                }
            }
        }
    }

    fun cancelApkDownload() {
        downloadJob?.cancel()
        downloadJob = null
        viewModelScope.launch(Dispatchers.IO) {
            GitHubUpdateChecker.cleanupDownloadedApks(getApplication())
        }
        _updateState.update {
            it.copy(
                isDownloading = false,
                downloadProgress = null,
                downloadedBytes = 0L,
                totalBytes = -1L,
                downloadError = null
            )
        }
    }

    fun cleanupDownloadedApkCache() {
        viewModelScope.launch(Dispatchers.IO) {
            GitHubUpdateChecker.cleanupDownloadedApks(getApplication())
        }
        _updateState.update {
            it.copy(
                downloadedApkPath = null,
                downloadProgress = null,
                downloadedBytes = 0L,
                totalBytes = -1L
            )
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

    fun sendTextMessage(
        conversationId: String,
        text: String,
        replyTo: ChatMessage? = null
    ) = nodeEngine.sendTextMessage(conversationId, text, replyTo)

    fun sendMediaMessage(
        conversationId: String,
        uri: Uri,
        forceDocumentMode: Boolean = false,
        caption: String = "",
        replyTo: ChatMessage? = null
    ) = nodeEngine.sendMediaMessage(conversationId, uri, forceDocumentMode, caption, replyTo)

    fun sendVoiceMessage(
        conversationId: String,
        file: File,
        durationMs: Long,
        replyTo: ChatMessage? = null
    ) = nodeEngine.sendVoiceMessage(conversationId, file, durationMs, replyTo)

    fun toggleReaction(conversationId: String, messageId: String, emoji: String) =
        nodeEngine.toggleReaction(conversationId, messageId, emoji)

    fun editTextMessage(conversationId: String, messageId: String, newText: String) =
        nodeEngine.editTextMessage(conversationId, messageId, newText)

    fun deleteMessage(conversationId: String, messageId: String) =
        nodeEngine.deleteMessage(conversationId, messageId)

    fun clearConversationHistory(conversationId: String) =
        nodeEngine.clearConversationHistory(conversationId)

    fun togglePinConversation(conversationId: String) =
        nodeEngine.togglePinConversation(conversationId)

    fun togglePinMessage(conversationId: String, messageId: String) =
        nodeEngine.togglePinMessage(conversationId, messageId)

    fun setDisappearingTimer(conversationId: String, ttlSeconds: Long) =
        nodeEngine.setDisappearingTimer(conversationId, ttlSeconds)

    fun pingPeer(peerId: String) = nodeEngine.pingPeer(peerId)

    fun sendTyping(conversationId: String, isTyping: Boolean) =
        nodeEngine.sendTyping(conversationId, isTyping)

    fun startVoiceCall(peerId: String, isVideo: Boolean = false) =
        nodeEngine.startVoiceCall(peerId, isVideo)

    fun acceptIncomingCall() = nodeEngine.acceptIncomingCall()

    fun rejectIncomingCall() = nodeEngine.rejectIncomingCall()

    fun endActiveCall() = nodeEngine.endActiveCall()

    fun toggleMute() = nodeEngine.toggleMute()

    fun toggleSpeaker() = nodeEngine.toggleSpeaker()

    fun cycleAudioRoute() = nodeEngine.cycleAudioRoute()

    fun toggleNoiseSuppression() = nodeEngine.toggleNoiseSuppression()

    fun toggleEchoCanceler() = nodeEngine.toggleEchoCanceler()

    fun toggleCallCamera() = nodeEngine.toggleCallCamera()

    fun sendVideoFrameJpeg(jpegBytes: ByteArray) = nodeEngine.sendVideoFrameJpeg(jpegBytes)

    // --- App Lock & Privacy ---

    fun verifyAppLockPin(pin: String): Boolean {
        val valid = nodeEngine.prefsManager.verifyPin(pin)
        if (valid) {
            _isAppUnlocked.value = true
        }
        return valid
    }

    fun unlockByBiometric() {
        if (_isAppLockEnabled.value) {
            _isAppUnlocked.value = true
        }
    }

    fun lockAppIfEnabled() {
        if (_isAppLockEnabled.value) {
            _isAppUnlocked.value = false
        }
    }

    fun setAppLockPin(pin: String) {
        nodeEngine.prefsManager.setPinCode(pin)
        _isAppLockEnabled.value = true
        _isAppUnlocked.value = true
    }

    fun disableAppLock() {
        nodeEngine.prefsManager.clearAppLock()
        _isAppLockEnabled.value = false
        _isBiometricLockEnabled.value = false
        _isAppUnlocked.value = true
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        val active = enabled && _isAppLockEnabled.value
        nodeEngine.prefsManager.setBiometricEnabled(active)
        _isBiometricLockEnabled.value = active
    }

    fun isBatteryOptimizationIgnored(): Boolean {
        val pm = getApplication<Application>().getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return true
        return pm.isIgnoringBatteryOptimizations(getApplication<Application>().packageName)
    }

    fun exportEncryptedBackupToUri(
        uri: Uri,
        password: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val bytes = nodeEngine.exportEncryptedBackup(password)
                val out = getApplication<Application>().contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Не удалось открыть файл для записи")
                out.use { it.write(bytes) }
            }
            withContext(Dispatchers.Main) {
                onResult(result)
            }
        }
    }

    fun importEncryptedBackupFromUri(
        uri: Uri,
        password: String,
        onResult: (Result<Int>) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val input = getApplication<Application>().contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Не удалось открыть файл копии")
                val bytes = input.use { it.readBytes() }
                nodeEngine.importEncryptedBackup(password, bytes).getOrThrow()
            }
            withContext(Dispatchers.Main) {
                onResult(result)
            }
        }
    }

    // --- Hidden Debug Lab Helpers ---

    fun debugSpawnOrGetTestPeer(online: Boolean = true, hops: Int = 1) =
        nodeEngine.debugSpawnOrGetTestPeer(online = online, hops = hops)

    fun debugCycleTestPeerState() = nodeEngine.debugCycleTestPeerState()

    fun debugSimulateIncomingMessage(
        text: String,
        withReply: Boolean = false,
        ttlSeconds: Long = 0L,
        emojiReaction: String? = null
    ) = nodeEngine.debugSimulateIncomingMessage(
        text = text,
        withReply = withReply,
        ttlSeconds = ttlSeconds,
        emojiReaction = emojiReaction
    )

    fun debugSimulateIncomingCall(isVideo: Boolean = false) =
        nodeEngine.debugSimulateIncomingCall(isVideo)

    fun debugSimulateConnectedCall(isVideo: Boolean = false) =
        nodeEngine.debugSimulateConnectedCall(isVideo)

    fun debugFlushPendingQueue() = nodeEngine.debugFlushPendingQueue()

    fun debugClearPendingQueue() = nodeEngine.debugClearPendingQueue()

    fun debugForcePurgeExpired() = nodeEngine.debugForcePurgeExpired()

    fun debugSimulateAvailableUpdate() {
        _updateState.update {
            it.copy(
                availableUpdate = GitHubReleaseInfo(
                    tagName = "v9.9.9-test",
                    releaseTitle = "Тестовый релиз v9.9.9 (Сборка #999)",
                    releaseNotes = "Симуляция доступного обновления из тестовой панели",
                    apkDownloadUrl = "https://github.com/example/ether-test/releases/latest",
                    releaseHtmlUrl = "https://github.com/example/ether-test/releases/latest",
                    buildNumber = 999,
                    updatedAtMs = System.currentTimeMillis(),
                    assetId = 999999L,
                    apkAssetName = "ether-p2p-v9.9.9-test.apk"
                ),
                isDismissed = false,
                isChecking = false,
                errorMessage = null,
                downloadError = null
            )
        }
    }

    fun debugResetSimulatedUpdate() {
        _updateState.update {
            it.copy(
                availableUpdate = null,
                isDismissed = false,
                isDownloading = false,
                downloadProgress = null,
                downloadedBytes = 0L,
                totalBytes = -1L,
                downloadError = null
            )
        }
    }

    fun getApkCacheStats(): Pair<Int, Long> {
        val dir = File(getApplication<Application>().cacheDir, "apk_updates")
        if (!dir.exists() || !dir.isDirectory) return 0 to 0L
        val files = dir.listFiles()?.filter { it.isFile }.orEmpty()
        return files.size to files.sumOf { it.length() }
    }

    override fun onCleared() {
        super.onCleared()
        if (!EtherNodeForegroundService.isServiceRunning) {
            nodeEngine.shutdown()
        }
    }
}
