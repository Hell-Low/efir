package com.example

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.EtherViewModel
import com.example.ui.screens.CallOverlay
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.ChatsTabScreen
import com.example.ui.screens.ConnectByCodeDialog
import com.example.ui.screens.GitHubUpdateDialog
import com.example.ui.screens.PeersScreen
import com.example.ui.theme.EtherTheme
import com.example.vpn.EtherMeshVpnService
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            EtherTheme {
                EtherApp()
            }
        }
    }
}

private const val ROUTE_HOME = "home"
private const val ROUTE_CHAT = "chat/{peerId}"

private enum class MainTab {
    CHATS,
    NETWORK
}

@Composable
fun EtherApp(viewModel: EtherViewModel = viewModel()) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()

    val localNode by viewModel.localNode.collectAsStateWithLifecycle()
    val meshVpnState by viewModel.meshVpnState.collectAsStateWithLifecycle()
    val peers by viewModel.peers.collectAsStateWithLifecycle()
    val wifiDirectPeers by viewModel.wifiDirectPeers.collectAsStateWithLifecycle()
    val isWifiDirectScanning by viewModel.isWifiDirectScanning.collectAsStateWithLifecycle()
    val messagesByPeer by viewModel.messagesByPeer.collectAsStateWithLifecycle()
    val callState by viewModel.callState.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(MainTab.CHATS) }
    var showGlobalConnectDialog by remember { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }

    var pendingVoiceAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showMicDeniedDialog by remember { mutableStateOf(false) }

    var pendingNearbyAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showNearbyDeniedDialog by remember { mutableStateOf(false) }

    val vpnPermissionDeniedText = stringResource(R.string.vpn_permission_denied)

    val vpnConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            EtherMeshVpnService.start(context, meshVpnState.myMeshIp)
        } else {
            uiScope.launch {
                snackbarHostState.showSnackbar(vpnPermissionDeniedText)
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingVoiceAction
        pendingVoiceAction = null
        if (granted) {
            action?.invoke()
        } else {
            showMicDeniedDialog = true
        }
    }

    val nearbyPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingNearbyAction
        pendingNearbyAction = null
        if (granted) {
            action?.invoke()
        } else {
            showNearbyDeniedDialog = true
        }
    }

    fun runWithMicPermission(action: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            action()
        } else {
            pendingVoiceAction = action
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    fun runWithNearbyPermission(action: () -> Unit) {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        val granted = ContextCompat.checkSelfPermission(
            context,
            permission
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            action()
        } else {
            pendingNearbyAction = action
            nearbyPermissionLauncher.launch(permission)
        }
    }

    fun handleToggleMeshVpn(enable: Boolean) {
        if (!enable) {
            EtherMeshVpnService.stop(context)
            return
        }
        val prepareIntent = VpnService.prepare(context)
        if (prepareIntent != null) {
            vpnConsentLauncher.launch(prepareIntent)
        } else {
            EtherMeshVpnService.start(context, meshVpnState.myMeshIp)
        }
    }

    fun openApkDownloadUrl(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            uiScope.launch {
                snackbarHostState.showSnackbar("Не удалось открыть ссылку: $url")
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = ROUTE_HOME
        ) {
            composable(ROUTE_HOME) {
                BackHandler(enabled = currentTab != MainTab.CHATS) {
                    currentTab = MainTab.CHATS
                }

                val unreadTotal = remember(peers) { peers.sumOf { it.unreadCount } }

                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val isWideScreen = maxWidth >= 720.dp

                    if (isWideScreen) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .windowInsetsPadding(WindowInsets.safeDrawing)
                        ) {
                            NavigationRail(modifier = Modifier.fillMaxHeight()) {
                                Spacer(modifier = Modifier.weight(1f))
                                NavigationRailItem(
                                    selected = currentTab == MainTab.CHATS,
                                    onClick = { currentTab = MainTab.CHATS },
                                    icon = {
                                        BadgedBox(
                                            badge = {
                                                if (unreadTotal > 0) {
                                                    Badge { Text(unreadTotal.toString()) }
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.Chat,
                                                contentDescription = stringResource(R.string.tab_chats)
                                            )
                                        }
                                    },
                                    label = { Text(stringResource(R.string.tab_chats)) },
                                    modifier = Modifier.testTag("nav_chats_rail")
                                )
                                NavigationRailItem(
                                    selected = currentTab == MainTab.NETWORK,
                                    onClick = { currentTab = MainTab.NETWORK },
                                    icon = {
                                        BadgedBox(
                                            badge = {
                                                if (peers.isNotEmpty()) {
                                                    Badge { Text(peers.size.toString()) }
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Hub,
                                                contentDescription = stringResource(R.string.tab_network)
                                            )
                                        }
                                    },
                                    label = { Text(stringResource(R.string.tab_network)) },
                                    modifier = Modifier.testTag("nav_network_rail")
                                )
                                Spacer(modifier = Modifier.weight(1f))
                            }

                            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                                when (currentTab) {
                                    MainTab.CHATS -> ChatsTabScreen(
                                        peers = peers,
                                        messagesByPeer = messagesByPeer,
                                        updateState = updateState,
                                        onOpenChat = { peerId ->
                                            viewModel.openChatWithPeer(peerId)
                                            navController.navigate("chat/${Uri.encode(peerId)}")
                                        },
                                        onStartCall = { peerId ->
                                            runWithMicPermission {
                                                viewModel.startVoiceCall(peerId)
                                            }
                                        },
                                        onConnectByCode = { showGlobalConnectDialog = true },
                                        onGoToNetworkTab = { currentTab = MainTab.NETWORK },
                                        onOpenUpdateDialog = { showUpdateDialog = true },
                                        onDownloadUpdate = ::openApkDownloadUrl,
                                        onDismissUpdateBanner = viewModel::dismissUpdateBanner
                                    )

                                    MainTab.NETWORK -> PeersScreen(
                                        localNode = localNode,
                                        meshVpnState = meshVpnState,
                                        peers = peers,
                                        wifiDirectPeers = wifiDirectPeers,
                                        isWifiDirectScanning = isWifiDirectScanning,
                                        updateState = updateState,
                                        onRescanPeers = viewModel::rescanPeers,
                                        onToggleMeshVpn = ::handleToggleMeshVpn,
                                        onRefreshGlobalCode = viewModel::refreshGlobalCode,
                                        onUpdateMeshPassphrase = viewModel::updateMeshPassphrase,
                                        onStartNearbyDirect = {
                                            runWithNearbyPermission {
                                                viewModel.startWifiDirectDiscovery()
                                            }
                                        },
                                        onConnectNearbyDevice = { address ->
                                            runWithNearbyPermission {
                                                viewModel.connectWifiDirectPeer(address)
                                            }
                                        },
                                        onConnectByCode = viewModel::connectByInviteCode,
                                        onUpdateName = viewModel::updateDisplayName,
                                        onOpenChat = { peerId ->
                                            viewModel.openChatWithPeer(peerId)
                                            navController.navigate("chat/${Uri.encode(peerId)}")
                                        },
                                        onStartCall = { peerId ->
                                            runWithMicPermission {
                                                viewModel.startVoiceCall(peerId)
                                            }
                                        },
                                        onOpenUpdateDialog = { showUpdateDialog = true },
                                        onDownloadUpdate = ::openApkDownloadUrl,
                                        onDismissUpdateBanner = viewModel::dismissUpdateBanner,
                                        onShowMessage = { message ->
                                            uiScope.launch {
                                                snackbarHostState.showSnackbar(message)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        Scaffold(
                            contentWindowInsets = WindowInsets.safeDrawing,
                            bottomBar = {
                                NavigationBar(
                                    windowInsets = WindowInsets.navigationBars
                                ) {
                                    NavigationBarItem(
                                        selected = currentTab == MainTab.CHATS,
                                        onClick = { currentTab = MainTab.CHATS },
                                        icon = {
                                            BadgedBox(
                                                badge = {
                                                    if (unreadTotal > 0) {
                                                        Badge { Text(unreadTotal.toString()) }
                                                    }
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.Chat,
                                                    contentDescription = stringResource(R.string.tab_chats)
                                                )
                                            }
                                        },
                                        label = { Text(stringResource(R.string.tab_chats)) },
                                        modifier = Modifier.testTag("nav_chats_tab")
                                    )
                                    NavigationBarItem(
                                        selected = currentTab == MainTab.NETWORK,
                                        onClick = { currentTab = MainTab.NETWORK },
                                        icon = {
                                            BadgedBox(
                                                badge = {
                                                    if (peers.isNotEmpty()) {
                                                        Badge { Text(peers.size.toString()) }
                                                    }
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Hub,
                                                    contentDescription = stringResource(R.string.tab_network)
                                                )
                                            }
                                        },
                                        label = { Text(stringResource(R.string.tab_network)) },
                                        modifier = Modifier.testTag("nav_network_tab")
                                    )
                                }
                            }
                        ) { homePadding ->
                            val tabContentPadding = PaddingValues(bottom = homePadding.calculateBottomPadding())
                            when (currentTab) {
                                MainTab.CHATS -> ChatsTabScreen(
                                    peers = peers,
                                    messagesByPeer = messagesByPeer,
                                    updateState = updateState,
                                    onOpenChat = { peerId ->
                                        viewModel.openChatWithPeer(peerId)
                                        navController.navigate("chat/${Uri.encode(peerId)}")
                                    },
                                    onStartCall = { peerId ->
                                        runWithMicPermission {
                                            viewModel.startVoiceCall(peerId)
                                        }
                                    },
                                    onConnectByCode = { showGlobalConnectDialog = true },
                                    onGoToNetworkTab = { currentTab = MainTab.NETWORK },
                                    onOpenUpdateDialog = { showUpdateDialog = true },
                                    onDownloadUpdate = ::openApkDownloadUrl,
                                    onDismissUpdateBanner = viewModel::dismissUpdateBanner,
                                    contentPadding = tabContentPadding
                                )

                                MainTab.NETWORK -> PeersScreen(
                                    localNode = localNode,
                                    meshVpnState = meshVpnState,
                                    peers = peers,
                                    wifiDirectPeers = wifiDirectPeers,
                                    isWifiDirectScanning = isWifiDirectScanning,
                                    updateState = updateState,
                                    onRescanPeers = viewModel::rescanPeers,
                                    onToggleMeshVpn = ::handleToggleMeshVpn,
                                    onRefreshGlobalCode = viewModel::refreshGlobalCode,
                                    onUpdateMeshPassphrase = viewModel::updateMeshPassphrase,
                                    onStartNearbyDirect = {
                                        runWithNearbyPermission {
                                            viewModel.startWifiDirectDiscovery()
                                        }
                                    },
                                    onConnectNearbyDevice = { address ->
                                        runWithNearbyPermission {
                                            viewModel.connectWifiDirectPeer(address)
                                        }
                                    },
                                    onConnectByCode = viewModel::connectByInviteCode,
                                    onUpdateName = viewModel::updateDisplayName,
                                    onOpenChat = { peerId ->
                                        viewModel.openChatWithPeer(peerId)
                                        navController.navigate("chat/${Uri.encode(peerId)}")
                                    },
                                    onStartCall = { peerId ->
                                        runWithMicPermission {
                                            viewModel.startVoiceCall(peerId)
                                        }
                                    },
                                    onOpenUpdateDialog = { showUpdateDialog = true },
                                    onDownloadUpdate = ::openApkDownloadUrl,
                                    onDismissUpdateBanner = viewModel::dismissUpdateBanner,
                                    onShowMessage = { message ->
                                        uiScope.launch {
                                            snackbarHostState.showSnackbar(message)
                                        }
                                    },
                                    contentPadding = tabContentPadding
                                )
                            }
                        }
                    }
                }
            }

            composable(
                route = ROUTE_CHAT,
                arguments = listOf(navArgument("peerId") { type = NavType.StringType })
            ) { backStackEntry ->
                val encodedId = backStackEntry.arguments?.getString("peerId").orEmpty()
                val peerId = Uri.decode(encodedId)
                val peer = peers.firstOrNull { it.id == peerId }
                val messages = messagesByPeer[peerId].orEmpty()

                LaunchedEffect(peerId, messages.size) {
                    viewModel.markPeerRead(peerId)
                }

                val mediaPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickVisualMedia()
                ) { uri ->
                    if (uri != null) {
                        viewModel.sendMediaMessage(peerId, uri)
                    }
                }

                ChatScreen(
                    peer = peer,
                    messages = messages,
                    onBack = { navController.popBackStack() },
                    onSendMessage = { text -> viewModel.sendTextMessage(peerId, text) },
                    onPickMedia = {
                        mediaPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    },
                    onTypingChanged = { typing -> viewModel.sendTyping(peerId, typing) },
                    onStartVoiceCall = {
                        runWithMicPermission {
                            viewModel.startVoiceCall(peerId)
                        }
                    }
                )
            }
        }

        CallOverlay(
            callState = callState,
            onAccept = {
                runWithMicPermission {
                    viewModel.acceptIncomingCall()
                }
            },
            onReject = viewModel::rejectIncomingCall,
            onEndCall = viewModel::endActiveCall,
            onToggleMute = viewModel::toggleMute,
            onToggleSpeaker = viewModel::toggleSpeaker
        )

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 84.dp)
        )
    }

    if (showGlobalConnectDialog) {
        ConnectByCodeDialog(
            onDismiss = { showGlobalConnectDialog = false },
            onConnect = { code ->
                showGlobalConnectDialog = false
                viewModel.connectByInviteCode(code)
            }
        )
    }

    if (showUpdateDialog) {
        GitHubUpdateDialog(
            updateState = updateState,
            onDismiss = { showUpdateDialog = false },
            onCheckUpdates = { viewModel.checkForGitHubUpdates() },
            onDownloadUpdate = { url ->
                showUpdateDialog = false
                openApkDownloadUrl(url)
            }
        )
    }

    if (showMicDeniedDialog) {
        AlertDialog(
            onDismissRequest = { showMicDeniedDialog = false },
            title = { Text(stringResource(R.string.mic_permission_needed)) },
            text = { Text(stringResource(R.string.mic_permission_denied)) },
            confirmButton = {
                TextButton(onClick = { showMicDeniedDialog = false }) {
                    Text(stringResource(R.string.save_action))
                }
            }
        )
    }

    if (showNearbyDeniedDialog) {
        AlertDialog(
            onDismissRequest = { showNearbyDeniedDialog = false },
            title = { Text(stringResource(R.string.nearby_permission_needed)) },
            text = { Text(stringResource(R.string.nearby_permission_denied)) },
            confirmButton = {
                TextButton(onClick = { showNearbyDeniedDialog = false }) {
                    Text(stringResource(R.string.save_action))
                }
            }
        )
    }
}
