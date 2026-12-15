package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.os.SystemClock
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.LocalNodeInfo
import com.example.model.PeerConnectionState
import com.example.model.PeerNode
import com.example.model.WifiDirectPeer
import com.example.update.GitHubReleaseInfo
import com.example.update.GitHubUpdateChecker
import com.example.update.GitHubUpdateState
import com.example.vpn.MeshVpnState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PeersScreen(
    localNode: LocalNodeInfo,
    meshVpnState: MeshVpnState,
    peers: List<PeerNode>,
    wifiDirectPeers: List<WifiDirectPeer>,
    isWifiDirectScanning: Boolean,
    isBackgroundServiceRunning: Boolean,
    updateState: GitHubUpdateState,
    onRescanPeers: () -> Unit,
    onToggleMeshVpn: (Boolean) -> Unit,
    onToggleBackgroundService: (Boolean) -> Unit,
    onRefreshGlobalCode: () -> Unit,
    onUpdateMeshPassphrase: (String) -> Unit,
    onStartNearbyDirect: () -> Unit,
    onConnectNearbyDevice: (String) -> Unit,
    onConnectByCode: (String) -> Unit,
    onScanQrCode: () -> Unit,
    onShowQrCode: (title: String, code: String) -> Unit,
    onUpdateName: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onStartCall: (String) -> Unit,
    onOpenChangelog: () -> Unit,
    onOpenUpdateDialog: () -> Unit,
    onDownloadUpdate: (GitHubReleaseInfo) -> Unit,
    onCancelUpdateDownload: () -> Unit = {},
    onDismissUpdateBanner: () -> Unit,
    onShowMessage: (String) -> Unit,
    isBatteryOptimizationIgnored: Boolean = true,
    pendingOutboundCount: Int = 0,
    onOpenPrivacySettings: () -> Unit = {},
    onOpenMeshRoutes: () -> Unit = {},
    onOpenBatterySettings: () -> Unit = {},
    onOpenDebugMenu: () -> Unit = {},
    contentPadding: PaddingValues = PaddingValues(0.dp)
) {
    var showConnectDialog by remember { mutableStateOf(false) }
    var showEditNameDialog by remember { mutableStateOf(false) }
    var showPassphraseDialog by remember { mutableStateOf(false) }
    var secretTapCount by remember { mutableIntStateOf(0) }
    var lastSecretTapMs by remember { mutableLongStateOf(0L) }
    val clipboardManager = LocalClipboardManager.current

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = {
                    val secretInteractionSource = remember { MutableInteractionSource() }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable(
                            interactionSource = secretInteractionSource,
                            indication = null
                        ) {
                            val now = SystemClock.elapsedRealtime()
                            val next = if (now - lastSecretTapMs > 1800L) 1 else secretTapCount + 1
                            lastSecretTapMs = now
                            if (next >= 7) {
                                secretTapCount = 0
                                onOpenDebugMenu()
                            } else {
                                secretTapCount = next
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Hub,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(26.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge
                            )
                            Text(
                                text = stringResource(R.string.tagline_p2p),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = onOpenPrivacySettings,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("privacy_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = stringResource(R.string.privacy_security_title)
                        )
                    }
                    IconButton(
                        onClick = onOpenChangelog,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("network_changelog_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.NewReleases,
                            contentDescription = stringResource(R.string.changelog_action_cd)
                        )
                    }
                    IconButton(
                        onClick = onOpenUpdateDialog,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("network_update_button")
                    ) {
                        BadgedBox(
                            badge = {
                                if (updateState.availableUpdate != null) {
                                    Badge(containerColor = MaterialTheme.colorScheme.primary)
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Default.SystemUpdate,
                                contentDescription = stringResource(R.string.updates_action_cd)
                            )
                        }
                    }
                    IconButton(
                        onClick = onRescanPeers,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("rescan_peers_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.rescan_peers)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(contentPadding)
        ) {
            val isWideScreen = maxWidth >= 720.dp

            if (isWideScreen) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    LazyColumn(
                        modifier = Modifier.weight(0.45f),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        item {
                            val globalTitle = stringResource(R.string.global_code_label)
                            MeshVpnControlCard(
                                meshVpnState = meshVpnState,
                                pendingOutboundCount = pendingOutboundCount,
                                onToggleMeshVpn = onToggleMeshVpn,
                                onRefreshGlobalCode = onRefreshGlobalCode,
                                onEditPassphrase = { showPassphraseDialog = true },
                                onOpenMeshRoutes = onOpenMeshRoutes,
                                onCopyGlobalCode = {
                                    if (meshVpnState.globalInviteCode.isNotBlank()) {
                                        clipboardManager.setText(AnnotatedString(meshVpnState.globalInviteCode))
                                        onShowMessage("Глобальный код ${meshVpnState.globalInviteCode} скопирован")
                                    }
                                },
                                onShowQrGlobalCode = {
                                    if (meshVpnState.globalInviteCode.isNotBlank()) {
                                        onShowQrCode(globalTitle, meshVpnState.globalInviteCode)
                                    }
                                }
                            )
                        }
                        item {
                            val localTitle = stringResource(R.string.invite_code_label)
                            LocalNodeServerCard(
                                localNode = localNode,
                                isWifiDirectScanning = isWifiDirectScanning,
                                onCopyCode = {
                                    val code = localNode.inviteCode
                                    if (code != "—") {
                                        clipboardManager.setText(AnnotatedString(code))
                                        onShowMessage("Код $code скопирован")
                                    }
                                },
                                onShowQrCode = {
                                    val code = localNode.inviteCode
                                    if (code != "—") {
                                        onShowQrCode(localTitle, code)
                                    }
                                },
                                onScanQrCode = onScanQrCode,
                                onEditName = { showEditNameDialog = true },
                                onStartNearbyDirect = onStartNearbyDirect,
                                onConnectByCode = { showConnectDialog = true }
                            )
                        }
                        item {
                            BackgroundServiceCard(
                                isRunning = isBackgroundServiceRunning,
                                isBatteryOptimizationIgnored = isBatteryOptimizationIgnored,
                                onToggle = onToggleBackgroundService,
                                onOpenBatterySettings = onOpenBatterySettings
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(0.55f),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        PeersHeaderRow(peerCount = peers.size, onRescanPeers = onRescanPeers)
                        PeersListContent(
                            peers = peers,
                            wifiDirectPeers = wifiDirectPeers,
                            onConnectNearbyDevice = onConnectNearbyDevice,
                            onOpenChat = onOpenChat,
                            onStartCall = onStartCall,
                            onStartNearbyDirect = onStartNearbyDirect,
                            onConnectByCode = { showConnectDialog = true }
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 600.dp)
                        .align(Alignment.TopCenter),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    val update = updateState.availableUpdate
                    if (update != null && !updateState.isDismissed) {
                        item(key = "update_banner_compact") {
                            GitHubUpdateBanner(
                                updateState = updateState,
                                versionLabel = update.displayVersion,
                                onDownload = { onDownloadUpdate(update) },
                                onCancelDownload = onCancelUpdateDownload,
                                onOpenDetails = onOpenUpdateDialog,
                                onDismiss = onDismissUpdateBanner
                            )
                        }
                    }

                    item {
                        val globalTitle = stringResource(R.string.global_code_label)
                        MeshVpnControlCard(
                            meshVpnState = meshVpnState,
                            pendingOutboundCount = pendingOutboundCount,
                            onToggleMeshVpn = onToggleMeshVpn,
                            onRefreshGlobalCode = onRefreshGlobalCode,
                            onEditPassphrase = { showPassphraseDialog = true },
                            onOpenMeshRoutes = onOpenMeshRoutes,
                            onCopyGlobalCode = {
                                if (meshVpnState.globalInviteCode.isNotBlank()) {
                                    clipboardManager.setText(AnnotatedString(meshVpnState.globalInviteCode))
                                    onShowMessage("Глобальный код ${meshVpnState.globalInviteCode} скопирован")
                                }
                            },
                            onShowQrGlobalCode = {
                                if (meshVpnState.globalInviteCode.isNotBlank()) {
                                    onShowQrCode(globalTitle, meshVpnState.globalInviteCode)
                                }
                            }
                        )
                    }

                    item {
                        val localTitle = stringResource(R.string.invite_code_label)
                        LocalNodeServerCard(
                            localNode = localNode,
                            isWifiDirectScanning = isWifiDirectScanning,
                            onCopyCode = {
                                val code = localNode.inviteCode
                                if (code != "—") {
                                    clipboardManager.setText(AnnotatedString(code))
                                    onShowMessage("Код $code скопирован")
                                }
                            },
                            onShowQrCode = {
                                val code = localNode.inviteCode
                                if (code != "—") {
                                    onShowQrCode(localTitle, code)
                                }
                            },
                            onScanQrCode = onScanQrCode,
                            onEditName = { showEditNameDialog = true },
                            onStartNearbyDirect = onStartNearbyDirect,
                            onConnectByCode = { showConnectDialog = true }
                        )
                    }

                    item {
                        BackgroundServiceCard(
                            isRunning = isBackgroundServiceRunning,
                            isBatteryOptimizationIgnored = isBatteryOptimizationIgnored,
                            onToggle = onToggleBackgroundService,
                            onOpenBatterySettings = onOpenBatterySettings
                        )
                    }

                    if (wifiDirectPeers.isNotEmpty()) {
                        item {
                            Text(
                                text = stringResource(R.string.nearby_direct_section),
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                        items(wifiDirectPeers, key = { "wfd_${it.deviceAddress}" }) { device ->
                            WifiDirectDeviceCard(
                                device = device,
                                onConnect = { onConnectNearbyDevice(device.deviceAddress) }
                            )
                        }
                    }

                    item {
                        PeersHeaderRow(peerCount = peers.size, onRescanPeers = onRescanPeers)
                    }

                    if (peers.isEmpty()) {
                        item {
                            EmptyPeersState(
                                onStartNearbyDirect = onStartNearbyDirect,
                                onConnectByCode = { showConnectDialog = true }
                            )
                        }
                    } else {
                        items(peers, key = { it.id }) { peer ->
                            PeerCard(
                                peer = peer,
                                onOpenChat = { onOpenChat(peer.id) },
                                onStartCall = { onStartCall(peer.id) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showConnectDialog) {
        ConnectByCodeDialog(
            onDismiss = { showConnectDialog = false },
            onConnect = { code ->
                showConnectDialog = false
                onConnectByCode(code)
            }
        )
    }

    if (showEditNameDialog) {
        EditNameDialog(
            currentName = localNode.displayName,
            onDismiss = { showEditNameDialog = false },
            onSave = { newName ->
                showEditNameDialog = false
                onUpdateName(newName)
            }
        )
    }

    if (showPassphraseDialog) {
        MeshPassphraseDialog(
            currentPassphrase = meshVpnState.passphrase,
            onDismiss = { showPassphraseDialog = false },
            onSave = { newPass ->
                showPassphraseDialog = false
                onUpdateMeshPassphrase(newPass)
            }
        )
    }
}

@Composable
private fun MeshVpnControlCard(
    meshVpnState: MeshVpnState,
    pendingOutboundCount: Int = 0,
    onToggleMeshVpn: (Boolean) -> Unit,
    onRefreshGlobalCode: () -> Unit,
    onEditPassphrase: () -> Unit,
    onOpenMeshRoutes: () -> Unit,
    onCopyGlobalCode: () -> Unit,
    onShowQrGlobalCode: () -> Unit
) {
    val active = meshVpnState.isVpnTunnelActive
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.linearGradient(
                listOf(
                    if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f),
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)
                )
            )
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mesh_vpn_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = if (active) 0.35f else 0.16f),
                            Color.Transparent
                        )
                    )
                )
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(
                                if (active) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.secondaryContainer
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.mesh_vpn_title),
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = if (active) {
                                stringResource(R.string.mesh_vpn_active)
                            } else {
                                stringResource(R.string.mesh_vpn_standby)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Switch(
                    checked = active,
                    onCheckedChange = onToggleMeshVpn,
                    modifier = Modifier.testTag("mesh_vpn_switch")
                )
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Public,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.global_code_label),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.height(3.dp))
                        Text(
                            text = meshVpnState.globalInviteCode.ifBlank { meshVpnState.stunStatus },
                            style = if (meshVpnState.globalInviteCode.isNotBlank()) {
                                MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = com.example.ui.theme.JetBrainsMonoFontFamily
                                )
                            } else {
                                MaterialTheme.typography.bodySmall
                            },
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row {
                        IconButton(
                            onClick = onRefreshGlobalCode,
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.rescan_peers),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        if (meshVpnState.globalInviteCode.isNotBlank()) {
                            IconButton(
                                onClick = onShowQrGlobalCode,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("qr_global_code_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.QrCode2,
                                    contentDescription = stringResource(R.string.show_qr_cd),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            FilledTonalIconButton(
                                onClick = onCopyGlobalCode,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("copy_global_code_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = stringResource(R.string.copy_code),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                ) {
                    Text(
                        text = if (meshVpnState.myMeshIp.isNotBlank()) {
                            stringResource(R.string.mesh_node_ip_label, meshVpnState.myMeshIp)
                        } else {
                            "10.77.x.y"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    TextButton(
                        onClick = onOpenMeshRoutes,
                        modifier = Modifier.testTag("mesh_routes_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Route,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (pendingOutboundCount > 0) {
                                "${stringResource(R.string.mesh_routes_button)} ($pendingOutboundCount)"
                            } else {
                                stringResource(R.string.mesh_routes_button)
                            },
                            maxLines = 1
                        )
                    }
                    TextButton(
                        onClick = onEditPassphrase,
                        modifier = Modifier.testTag("edit_mesh_passphrase_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = stringResource(R.string.mesh_passphrase_button), maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalNodeServerCard(
    localNode: LocalNodeInfo,
    isWifiDirectScanning: Boolean,
    onCopyCode: () -> Unit,
    onShowQrCode: () -> Unit,
    onScanQrCode: () -> Unit,
    onEditName: () -> Unit,
    onStartNearbyDirect: () -> Unit,
    onConnectByCode: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "server_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.linearGradient(
                listOf(
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)
                )
            )
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.24f),
                            Color.Transparent
                        )
                    )
                )
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .scale(if (localNode.isServerRunning) pulseScale else 1f)
                            .clip(CircleShape)
                            .background(
                                if (localNode.isServerRunning) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            localNode.isServerRunning -> stringResource(R.string.node_status_active)
                            localNode.errorMessage != null -> stringResource(R.string.node_status_error)
                            else -> stringResource(R.string.node_status_starting)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = if (localNode.isServerRunning) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onEditName)
                        .minimumInteractiveComponentSize()
                        .testTag("edit_name_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = localNode.displayName.ifBlank { "Узел" },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = stringResource(R.string.edit_name),
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.invite_code_label),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = localNode.inviteCode,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = com.example.ui.theme.JetBrainsMonoFontFamily
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Row {
                        IconButton(
                            onClick = onShowQrCode,
                            enabled = localNode.inviteCode != "—",
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("qr_local_code_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.QrCode2,
                                contentDescription = stringResource(R.string.show_qr_cd),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        FilledTonalIconButton(
                            onClick = onCopyCode,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("copy_code_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = stringResource(R.string.copy_code),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TransportChip(
                    text = stringResource(R.string.auto_discovery_chip),
                    active = localNode.isServerRunning,
                    modifier = Modifier.weight(1f)
                )
                TransportChip(
                    text = stringResource(R.string.wifi_direct_chip),
                    active = isWifiDirectScanning,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onStartNearbyDirect,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("nearby_direct_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Radar,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.find_nearby_direct),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                FilledTonalButton(
                    onClick = onConnectByCode,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("connect_by_code_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Key,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.connect_by_code),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            OutlinedButton(
                onClick = onScanQrCode,
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("scan_qr_button"),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.QrCodeScanner,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = stringResource(R.string.scan_qr_action))
            }
        }
    }
}

@Composable
private fun BackgroundServiceCard(
    isRunning: Boolean,
    isBatteryOptimizationIgnored: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpenBatterySettings: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("background_service_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(
                                if (isRunning) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.NotificationsActive,
                            contentDescription = null,
                            tint = if (isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = stringResource(R.string.background_service_title),
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = if (isRunning) {
                                stringResource(R.string.background_service_active)
                            } else {
                                stringResource(R.string.background_service_off)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = isRunning,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("background_service_switch")
                )
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenBatterySettings)
                    .testTag("battery_optimization_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.BatteryChargingFull,
                        contentDescription = null,
                        tint = if (isBatteryOptimizationIgnored) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.tertiary
                        },
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (isBatteryOptimizationIgnored) {
                            stringResource(R.string.battery_doze_exempt)
                        } else {
                            stringResource(R.string.battery_doze_tap_to_configure)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isBatteryOptimizationIgnored) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun TransportChip(text: String, active: Boolean, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (active) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        },
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = Icons.Default.WifiTethering,
                contentDescription = null,
                modifier = Modifier.size(13.dp),
                tint = if (active) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = if (active) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun WifiDirectDeviceCard(
    device: WifiDirectPeer,
    onConnect: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wfd_device_${device.deviceAddress}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Devices,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.deviceName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = when {
                        device.isConnected -> stringResource(R.string.nearby_connected_label)
                        device.isInvited -> stringResource(R.string.nearby_invited_label)
                        else -> stringResource(R.string.wifi_direct_chip)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            FilledTonalButton(
                onClick = onConnect,
                enabled = !device.isConnected,
                modifier = Modifier.minimumInteractiveComponentSize()
            ) {
                Text(
                    text = if (device.isConnected) {
                        stringResource(R.string.nearby_connected_label)
                    } else {
                        stringResource(R.string.nearby_connect_action)
                    }
                )
            }
        }
    }
}

@Composable
private fun PeersHeaderRow(peerCount: Int, onRescanPeers: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.peers_section_title),
                style = MaterialTheme.typography.titleMedium
            )
            if (peerCount > 0) {
                Spacer(modifier = Modifier.width(8.dp))
                Badge(containerColor = MaterialTheme.colorScheme.primaryContainer) {
                    Text(
                        text = peerCount.toString(),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
            }
        }
        TextButton(onClick = onRescanPeers) {
            Icon(
                imageVector = Icons.Default.WifiTethering,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(text = stringResource(R.string.discovery_active), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun PeersListContent(
    peers: List<PeerNode>,
    wifiDirectPeers: List<WifiDirectPeer>,
    onConnectNearbyDevice: (String) -> Unit,
    onOpenChat: (String) -> Unit,
    onStartCall: (String) -> Unit,
    onStartNearbyDirect: () -> Unit,
    onConnectByCode: () -> Unit
) {
    if (peers.isEmpty() && wifiDirectPeers.isEmpty()) {
        EmptyPeersState(
            onStartNearbyDirect = onStartNearbyDirect,
            onConnectByCode = onConnectByCode
        )
    } else {
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 16.dp)
        ) {
            items(wifiDirectPeers, key = { "wfd_${it.deviceAddress}" }) { device ->
                WifiDirectDeviceCard(
                    device = device,
                    onConnect = { onConnectNearbyDevice(device.deviceAddress) }
                )
            }
            items(peers, key = { it.id }) { peer ->
                PeerCard(
                    peer = peer,
                    onOpenChat = { onOpenChat(peer.id) },
                    onStartCall = { onStartCall(peer.id) }
                )
            }
        }
    }
}

@Composable
private fun PeerCard(
    peer: PeerNode,
    onOpenChat: () -> Unit,
    onStartCall: () -> Unit
) {
    val isConnected = peer.connectionState == PeerConnectionState.CONNECTED
    val statusColor = when (peer.connectionState) {
        PeerConnectionState.CONNECTED -> MaterialTheme.colorScheme.primary
        PeerConnectionState.DISCOVERED -> MaterialTheme.colorScheme.secondary
        PeerConnectionState.CONNECTING -> MaterialTheme.colorScheme.tertiary
        PeerConnectionState.OFFLINE -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusText = when {
        peer.hops > 1 -> stringResource(R.string.status_mesh_hops, peer.hops)
        peer.connectionState == PeerConnectionState.CONNECTED && peer.pingMs != null ->
            "${stringResource(R.string.status_connected)} · ${peer.pingMs} мс"
        peer.connectionState == PeerConnectionState.CONNECTED -> stringResource(R.string.status_connected)
        peer.connectionState == PeerConnectionState.DISCOVERED -> stringResource(R.string.status_discovered)
        peer.connectionState == PeerConnectionState.CONNECTING -> stringResource(R.string.status_connecting)
        else -> stringResource(R.string.status_offline)
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            if (isConnected) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
            else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onOpenChat)
            .testTag("peer_card_${peer.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(50.dp)) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(statusColor.copy(alpha = 0.16f))
                        .border(1.5.dp, statusColor, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = peer.displayName.take(2).uppercase(),
                        style = MaterialTheme.typography.titleMedium,
                        color = statusColor
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(13.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = peer.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (peer.isE2eeActive) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = stringResource(R.string.e2ee_badge_label),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    AnimatedVisibility(visible = peer.unreadCount > 0) {
                        Badge(containerColor = MaterialTheme.colorScheme.primary) {
                            Text(
                                text = peer.unreadCount.toString(),
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = if (peer.isTyping) stringResource(R.string.typing_indicator) else statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColor
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            FilledTonalIconButton(
                onClick = onOpenChat,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("chat_button_${peer.id}")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Chat,
                    contentDescription = stringResource(R.string.open_chat)
                )
            }

            Spacer(modifier = Modifier.width(4.dp))

            FilledTonalIconButton(
                onClick = onStartCall,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("call_button_${peer.id}")
            ) {
                Icon(
                    imageVector = Icons.Default.Call,
                    contentDescription = stringResource(R.string.start_call)
                )
            }
        }
    }
}

@Composable
private fun EmptyPeersState(
    onStartNearbyDirect: () -> Unit,
    onConnectByCode: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(175.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_mesh_radar_1796880728164),
                    contentDescription = stringResource(R.string.no_peers_title),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Transparent,
                                    MaterialTheme.colorScheme.surface
                                )
                            )
                        )
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.no_peers_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Text(
                    text = stringResource(R.string.no_peers_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onStartNearbyDirect,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize(),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.find_nearby_direct),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    FilledTonalButton(
                        onClick = onConnectByCode,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize(),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    ) {
                        Text(
                            text = stringResource(R.string.connect_by_code),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ConnectByCodeDialog(
    onDismiss: () -> Unit,
    onConnect: (String) -> Unit
) {
    var codeInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.connect_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.connect_dialog_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = codeInput,
                    onValueChange = { codeInput = it.uppercase().take(28) },
                    label = { Text(stringResource(R.string.code_input_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("invite_code_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConnect(codeInput.trim()) },
                enabled = codeInput.isNotBlank(),
                modifier = Modifier.testTag("confirm_code_connect_button")
            ) {
                Text(stringResource(R.string.connect_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_action))
            }
        }
    )
}

@Composable
private fun EditNameDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var nameInput by remember(currentName) { mutableStateOf(currentName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.your_name_title)) },
        text = {
            OutlinedTextField(
                value = nameInput,
                onValueChange = { nameInput = it.take(32) },
                label = { Text(stringResource(R.string.your_name_hint)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edit_name_input")
            )
        },
        confirmButton = {
            Button(
                onClick = { onSave(nameInput.trim()) },
                enabled = nameInput.isNotBlank(),
                modifier = Modifier.testTag("save_name_button")
            ) {
                Text(stringResource(R.string.save_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_action))
            }
        }
    )
}

@Composable
private fun MeshPassphraseDialog(
    currentPassphrase: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var phraseInput by remember(currentPassphrase) { mutableStateOf(currentPassphrase) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.mesh_passphrase_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.mesh_passphrase_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = phraseInput,
                    onValueChange = { phraseInput = it.take(64) },
                    label = { Text(stringResource(R.string.mesh_passphrase_hint)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mesh_passphrase_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(phraseInput.trim()) },
                enabled = phraseInput.isNotBlank(),
                modifier = Modifier.testTag("save_passphrase_button")
            ) {
                Text(stringResource(R.string.save_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_action))
            }
        }
    )
}

@Composable
fun GitHubUpdateDialog(
    updateState: GitHubUpdateState,
    onDismiss: () -> Unit,
    onCheckUpdates: () -> Unit,
    onDownloadUpdate: (GitHubReleaseInfo) -> Unit,
    onCancelDownload: () -> Unit = {},
    onOpenBrowserFallback: (String) -> Unit = {},
    onDeleteCachedApk: () -> Unit = {}
) {
    val context = LocalContext.current
    val installedVersionCode = remember(context) { GitHubUpdateChecker.getInstalledVersionCode(context) }
    val signingCertShort = remember(context) { GitHubUpdateChecker.getInstalledSigningCertShortHex(context) }
    val hasDownloadedApk = !updateState.downloadedApkPath.isNullOrBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.updates_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val buildParts = buildList {
                    add("Текущая версия: v${updateState.currentVersionName} (код $installedVersionCode)")
                    if (updateState.currentBuildNumber > 0) {
                        add("Сборка #${updateState.currentBuildNumber}")
                    }
                    if (signingCertShort.isNotBlank()) {
                        add("Подпись $signingCertShort")
                    }
                }
                Text(
                    text = buildParts.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                when {
                    updateState.isChecking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = stringResource(R.string.updates_checking),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                    updateState.availableUpdate != null -> {
                        val release = updateState.availableUpdate
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "${stringResource(R.string.updates_available_banner)}: ${release.displayVersion}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                if (release.apkAssetName.isNotBlank()) {
                                    Text(
                                        text = "Файл: ${release.apkAssetName}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                    )
                                }
                                if (updateState.isDownloading) {
                                    val progress = updateState.downloadProgress
                                    val bytesLabel = GitHubUpdateChecker.formatApkBytesLabel(
                                        updateState.downloadedBytes,
                                        updateState.totalBytes
                                    )
                                    val progressLabel = if (progress != null) {
                                        stringResource(
                                            R.string.updates_downloading_percent,
                                            (progress * 100f).toInt().coerceIn(0, 100),
                                            bytesLabel
                                        )
                                    } else {
                                        "${stringResource(R.string.updates_downloading_label)} $bytesLabel"
                                    }
                                    Text(
                                        text = progressLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.testTag("apk_download_progress_text")
                                    )
                                    if (progress != null) {
                                        LinearProgressIndicator(
                                            progress = { progress },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .testTag("apk_download_progress_bar")
                                        )
                                    } else {
                                        LinearProgressIndicator(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(RoundedCornerShape(4.dp))
                                                .testTag("apk_download_progress_bar")
                                        )
                                    }
                                } else if (hasDownloadedApk) {
                                    Text(
                                        text = stringResource(R.string.updates_installing_ready),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                if (updateState.downloadError != null) {
                                    Text(
                                        text = updateState.downloadError,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                                if (release.releaseNotes.isNotBlank()) {
                                    Text(
                                        text = release.releaseNotes,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        if (!updateState.isDownloading) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { onOpenBrowserFallback(release.apkDownloadUrl) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .minimumInteractiveComponentSize()
                                        .testTag("fallback_browser_update_button")
                                ) {
                                    Text(
                                        text = stringResource(R.string.updates_browser_fallback),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (hasDownloadedApk) {
                                    OutlinedButton(
                                        onClick = onDeleteCachedApk,
                                        modifier = Modifier
                                            .weight(1f)
                                            .minimumInteractiveComponentSize()
                                            .testTag("delete_cached_apk_button")
                                    ) {
                                        Text(
                                            text = stringResource(R.string.updates_delete_apk),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                    updateState.errorMessage != null -> {
                        Text(
                            text = updateState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    updateState.upToDateChecked -> {
                        Text(
                            text = stringResource(R.string.updates_up_to_date),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    updateState.repoSlug.isBlank() -> {
                        Text(
                            text = stringResource(R.string.updates_auto_not_configured),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            val available = updateState.availableUpdate
            when {
                available != null && updateState.isDownloading -> {
                    Button(
                        onClick = onCancelDownload,
                        modifier = Modifier.testTag("cancel_apk_download_button")
                    ) {
                        Text(stringResource(R.string.updates_cancel_download))
                    }
                }
                available != null -> {
                    Button(
                        onClick = { onDownloadUpdate(available) },
                        modifier = Modifier.testTag("download_apk_button")
                    ) {
                        Text(
                            text = if (hasDownloadedApk) {
                                stringResource(R.string.updates_install_now)
                            } else {
                                stringResource(R.string.updates_download_and_install)
                            }
                        )
                    }
                }
                updateState.repoSlug.isNotBlank() -> {
                    Button(
                        onClick = onCheckUpdates,
                        enabled = !updateState.isChecking,
                        modifier = Modifier.testTag("check_updates_button")
                    ) {
                        Text(stringResource(R.string.updates_check_now))
                    }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (updateState.availableUpdate != null && !updateState.isDownloading && updateState.repoSlug.isNotBlank()) {
                    TextButton(
                        onClick = onCheckUpdates,
                        enabled = !updateState.isChecking
                    ) {
                        Text(stringResource(R.string.updates_check_now))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.updates_later))
                }
            }
        }
    )
}
