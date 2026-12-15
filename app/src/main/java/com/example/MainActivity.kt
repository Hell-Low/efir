package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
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
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.model.CallState
import com.example.model.ChatMessage
import com.example.p2p.EtherNodeForegroundService
import com.example.p2p.EtherNotificationHelper
import com.example.ui.EtherViewModel
import com.example.ui.screens.CallOverlay
import com.example.ui.screens.ChangelogDialog
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.ChatsTabScreen
import com.example.ui.screens.ConnectByCodeDialog
import com.example.ui.screens.GitHubUpdateDialog
import com.example.ui.screens.PeersScreen
import com.example.ui.screens.QrScannerDialog
import com.example.ui.screens.QrShareDialog
import com.example.ui.theme.EtherTheme
import com.example.vpn.EtherMeshVpnService
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : ComponentActivity() {

    private var pendingConversationId by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        EtherNotificationHelper.ensureChannels(this)
        pendingConversationId = intent?.getStringExtra(EtherNotificationHelper.EXTRA_OPEN_CONVERSATION_ID)

        setContent {
            EtherTheme {
                EtherApp(
                    pendingOpenConversationId = pendingConversationId,
                    onConsumedPendingConversation = { pendingConversationId = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val convId = intent.getStringExtra(EtherNotificationHelper.EXTRA_OPEN_CONVERSATION_ID)
        if (!convId.isNullOrBlank()) {
            pendingConversationId = convId
        }
    }

    override fun onStart() {
        super.onStart()
        EtherNotificationHelper.isAppVisible = true
    }

    override fun onStop() {
        EtherNotificationHelper.isAppVisible = false
        super.onStop()
    }
}

private const val ROUTE_HOME = "home"
private const val ROUTE_CHAT = "chat/{peerId}"

private enum class MainTab {
    CHATS,
    NETWORK
}

@Composable
fun EtherApp(
    viewModel: EtherViewModel = viewModel(),
    pendingOpenConversationId: String? = null,
    onConsumedPendingConversation: () -> Unit = {}
) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()

    val localNode by viewModel.localNode.collectAsStateWithLifecycle()
    val meshVpnState by viewModel.meshVpnState.collectAsStateWithLifecycle()
    val peers by viewModel.peers.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val wifiDirectPeers by viewModel.wifiDirectPeers.collectAsStateWithLifecycle()
    val isWifiDirectScanning by viewModel.isWifiDirectScanning.collectAsStateWithLifecycle()
    val isBackgroundServiceRunning by viewModel.isBackgroundServiceRunning.collectAsStateWithLifecycle()
    val messagesByPeer by viewModel.messagesByPeer.collectAsStateWithLifecycle()
    val callState by viewModel.callState.collectAsStateWithLifecycle()
    val remoteVideoFrame by viewModel.remoteVideoFrame.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(MainTab.CHATS) }
    var showGlobalConnectDialog by remember { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var showChangelogDialog by remember { mutableStateOf(false) }
    var qrSharePayload by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showQrScanner by remember { mutableStateOf(false) }

    var pendingVoiceAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showMicDeniedDialog by remember { mutableStateOf(false) }

    var pendingCameraAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showCameraDeniedDialog by remember { mutableStateOf(false) }

    var pendingCallPermissionsAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    var pendingNearbyAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showNearbyDeniedDialog by remember { mutableStateOf(false) }

    var pendingInstallApk by remember { mutableStateOf<File?>(null) }
    var showInstallPermissionDialog by remember { mutableStateOf(false) }
    var installLaunchTimestampMs by remember { mutableLongStateOf(0L) }

    val vpnPermissionDeniedText = stringResource(R.string.vpn_permission_denied)
    val apkCleanedToastText = stringResource(R.string.updates_apk_cleaned)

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

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val action = pendingCameraAction
        pendingCameraAction = null
        if (granted) {
            action?.invoke()
        } else {
            showCameraDeniedDialog = true
        }
    }

    val videoCallPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val action = pendingCallPermissionsAction
        pendingCallPermissionsAction = null
        val micGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val camGranted = grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        when {
            micGranted && camGranted -> action?.invoke()
            !micGranted -> showMicDeniedDialog = true
            else -> showCameraDeniedDialog = true
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        EtherNodeForegroundService.start(context)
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

    fun runWithCameraPermission(action: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            action()
        } else {
            pendingCameraAction = action
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun runWithVideoCallPermissions(action: () -> Unit) {
        val micGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val camGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (micGranted && camGranted) {
            action()
        } else {
            pendingCallPermissionsAction = action
            videoCallPermissionsLauncher.launch(
                arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
            )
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

    fun handleToggleBackgroundService(enable: Boolean) {
        if (!enable) {
            EtherNodeForegroundService.stop(context)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !EtherNotificationHelper.hasPostNotificationPermission(context)
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            EtherNodeForegroundService.start(context)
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

    val apkInstallLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val elapsed = SystemClock.elapsedRealtime() - installLaunchTimestampMs
        if (result.resultCode == Activity.RESULT_OK || elapsed >= 1200L) {
            viewModel.cleanupDownloadedApkCache()
            pendingInstallApk = null
        }
    }

    fun launchApkInstaller(apkFile: File) {
        if (!apkFile.exists()) {
            viewModel.cleanupDownloadedApkCache()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            pendingInstallApk = apkFile
            showInstallPermissionDialog = true
            return
        }
        runCatching {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                putExtra(Intent.EXTRA_RETURN_RESULT, true)
            }
            installLaunchTimestampMs = SystemClock.elapsedRealtime()
            apkInstallLauncher.launch(installIntent)
        }.onFailure {
            uiScope.launch {
                snackbarHostState.showSnackbar("Не удалось запустить установщик APK")
            }
        }
    }

    val unknownSourcesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val queuedFile = pendingInstallApk
        if (queuedFile != null &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls())
        ) {
            pendingInstallApk = null
            launchApkInstaller(queuedFile)
        }
    }

    fun openReceivedFile(ctx: Context, message: ChatMessage) {
        val path = message.mediaLocalPath ?: return
        val file = File(path)
        if (!file.exists()) {
            uiScope.launch {
                snackbarHostState.showSnackbar("Файл не найден на устройстве")
            }
            return
        }
        runCatching {
            val contentUri = FileProvider.getUriForFile(
                ctx,
                "${ctx.packageName}.fileprovider",
                file
            )
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, message.mediaMimeType ?: "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching {
                ctx.startActivity(viewIntent)
            }.onFailure {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = message.mediaMimeType ?: "*/*"
                    putExtra(Intent.EXTRA_STREAM, contentUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ctx.startActivity(Intent.createChooser(shareIntent, message.mediaFileName ?: "Файл"))
            }
        }.onFailure {
            uiScope.launch {
                snackbarHostState.showSnackbar("Не удалось открыть файл")
            }
        }
    }

    LaunchedEffect(Unit) {
        if (EtherNotificationHelper.hasPostNotificationPermission(context) &&
            !EtherNodeForegroundService.isServiceRunning
        ) {
            EtherNodeForegroundService.start(context)
        }
    }

    LaunchedEffect(pendingOpenConversationId) {
        val convId = pendingOpenConversationId
        if (!convId.isNullOrBlank()) {
            viewModel.openChatWithPeer(convId)
            navController.navigate("chat/${Uri.encode(convId)}") {
                launchSingleTop = true
            }
            onConsumedPendingConversation()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.apkReadyToInstall.collect { apkFile ->
            launchApkInstaller(apkFile)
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

                val unreadTotal = remember(peers, groups) {
                    peers.sumOf { it.unreadCount } + groups.sumOf { it.unreadCount }
                }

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
                                        groups = groups,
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
                                        onCreateGroup = { name, memberIds ->
                                            val room = viewModel.createGroupRoom(name, memberIds)
                                            if (room != null) {
                                                navController.navigate("chat/${Uri.encode(room.conversationId)}")
                                            }
                                        },
                                        onConnectByCode = { showGlobalConnectDialog = true },
                                        onGoToNetworkTab = { currentTab = MainTab.NETWORK },
                                        onOpenChangelog = { showChangelogDialog = true },
                                        onOpenUpdateDialog = { showUpdateDialog = true },
                                        onDownloadUpdate = { release -> viewModel.startApkDownload(release) },
                                        onCancelUpdateDownload = viewModel::cancelApkDownload,
                                        onDismissUpdateBanner = viewModel::dismissUpdateBanner
                                    )

                                    MainTab.NETWORK -> PeersScreen(
                                        localNode = localNode,
                                        meshVpnState = meshVpnState,
                                        peers = peers,
                                        wifiDirectPeers = wifiDirectPeers,
                                        isWifiDirectScanning = isWifiDirectScanning,
                                        isBackgroundServiceRunning = isBackgroundServiceRunning,
                                        updateState = updateState,
                                        onRescanPeers = viewModel::rescanPeers,
                                        onToggleMeshVpn = ::handleToggleMeshVpn,
                                        onToggleBackgroundService = ::handleToggleBackgroundService,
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
                                        onScanQrCode = {
                                            runWithCameraPermission { showQrScanner = true }
                                        },
                                        onShowQrCode = { title, code ->
                                            qrSharePayload = title to code
                                        },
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
                                        onOpenChangelog = { showChangelogDialog = true },
                                        onOpenUpdateDialog = { showUpdateDialog = true },
                                        onDownloadUpdate = { release -> viewModel.startApkDownload(release) },
                                        onCancelUpdateDownload = viewModel::cancelApkDownload,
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
                                    groups = groups,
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
                                    onCreateGroup = { name, memberIds ->
                                        val room = viewModel.createGroupRoom(name, memberIds)
                                        if (room != null) {
                                            navController.navigate("chat/${Uri.encode(room.conversationId)}")
                                        }
                                    },
                                    onConnectByCode = { showGlobalConnectDialog = true },
                                    onGoToNetworkTab = { currentTab = MainTab.NETWORK },
                                    onOpenChangelog = { showChangelogDialog = true },
                                    onOpenUpdateDialog = { showUpdateDialog = true },
                                    onDownloadUpdate = { release -> viewModel.startApkDownload(release) },
                                    onCancelUpdateDownload = viewModel::cancelApkDownload,
                                    onDismissUpdateBanner = viewModel::dismissUpdateBanner,
                                    contentPadding = tabContentPadding
                                )

                                MainTab.NETWORK -> PeersScreen(
                                    localNode = localNode,
                                    meshVpnState = meshVpnState,
                                    peers = peers,
                                    wifiDirectPeers = wifiDirectPeers,
                                    isWifiDirectScanning = isWifiDirectScanning,
                                    isBackgroundServiceRunning = isBackgroundServiceRunning,
                                    updateState = updateState,
                                    onRescanPeers = viewModel::rescanPeers,
                                    onToggleMeshVpn = ::handleToggleMeshVpn,
                                    onToggleBackgroundService = ::handleToggleBackgroundService,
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
                                    onScanQrCode = {
                                        runWithCameraPermission { showQrScanner = true }
                                    },
                                    onShowQrCode = { title, code ->
                                        qrSharePayload = title to code
                                    },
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
                                    onOpenChangelog = { showChangelogDialog = true },
                                    onOpenUpdateDialog = { showUpdateDialog = true },
                                    onDownloadUpdate = { release -> viewModel.startApkDownload(release) },
                                    onCancelUpdateDownload = viewModel::cancelApkDownload,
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
                val group = groups.firstOrNull { it.conversationId == peerId }
                val peer = if (group == null) peers.firstOrNull { it.id == peerId } else null
                val messages = messagesByPeer[peerId].orEmpty()

                LaunchedEffect(peerId, messages.size) {
                    viewModel.markPeerRead(peerId)
                }

                val mediaPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickVisualMedia()
                ) { uri ->
                    if (uri != null) {
                        viewModel.sendMediaMessage(peerId, uri, forceDocumentMode = false)
                    }
                }

                val documentPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        viewModel.sendMediaMessage(peerId, uri, forceDocumentMode = true)
                    }
                }

                ChatScreen(
                    peer = peer,
                    group = group,
                    messages = messages,
                    onBack = { navController.popBackStack() },
                    onSendMessage = { text -> viewModel.sendTextMessage(peerId, text) },
                    onPickMedia = {
                        mediaPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    },
                    onPickDocument = {
                        documentPickerLauncher.launch(arrayOf("*/*"))
                    },
                    onSendVoiceNote = { file, durationMs ->
                        viewModel.sendVoiceMessage(peerId, file, durationMs)
                    },
                    onRequestMicPermission = ::runWithMicPermission,
                    onOpenFile = { message -> openReceivedFile(context, message) },
                    onTypingChanged = { typing -> viewModel.sendTyping(peerId, typing) },
                    onStartVoiceCall = {
                        runWithMicPermission {
                            viewModel.startVoiceCall(peerId, isVideo = false)
                        }
                    },
                    onStartVideoCall = {
                        runWithVideoCallPermissions {
                            viewModel.startVoiceCall(peerId, isVideo = true)
                        }
                    },
                    onShowMessage = { message ->
                        uiScope.launch {
                            snackbarHostState.showSnackbar(message)
                        }
                    }
                )
            }
        }

        CallOverlay(
            callState = callState,
            remoteVideoFrame = remoteVideoFrame,
            onAccept = {
                val incomingIsVideo = (callState as? CallState.Incoming)?.isVideoCall == true
                if (incomingIsVideo) {
                    runWithVideoCallPermissions {
                        viewModel.acceptIncomingCall()
                    }
                } else {
                    runWithMicPermission {
                        viewModel.acceptIncomingCall()
                    }
                }
            },
            onReject = viewModel::rejectIncomingCall,
            onEndCall = viewModel::endActiveCall,
            onToggleMute = viewModel::toggleMute,
            onToggleSpeaker = viewModel::toggleSpeaker,
            onToggleCamera = {
                runWithCameraPermission {
                    viewModel.toggleCallCamera()
                }
            },
            onSendVideoFrame = viewModel::sendVideoFrameJpeg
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

    val qrPayload = qrSharePayload
    if (qrPayload != null) {
        QrShareDialog(
            title = qrPayload.first,
            inviteCode = qrPayload.second,
            onDismiss = { qrSharePayload = null },
            onCopied = { code ->
                qrSharePayload = null
                uiScope.launch {
                    snackbarHostState.showSnackbar("Код $code скопирован")
                }
            }
        )
    }

    if (showQrScanner) {
        QrScannerDialog(
            onCodeScanned = { code ->
                showQrScanner = false
                viewModel.connectByInviteCode(code)
            },
            onDismiss = { showQrScanner = false }
        )
    }

    if (showChangelogDialog) {
        ChangelogDialog(
            currentVersionName = BuildConfig.VERSION_NAME,
            onDismiss = { showChangelogDialog = false }
        )
    }

    if (showUpdateDialog) {
        GitHubUpdateDialog(
            updateState = updateState,
            onDismiss = { showUpdateDialog = false },
            onCheckUpdates = { viewModel.checkForGitHubUpdates() },
            onDownloadUpdate = { release ->
                viewModel.startApkDownload(release)
            },
            onCancelDownload = viewModel::cancelApkDownload,
            onOpenBrowserFallback = { url ->
                showUpdateDialog = false
                openApkDownloadUrl(url)
            },
            onDeleteCachedApk = {
                viewModel.cleanupDownloadedApkCache()
                uiScope.launch {
                    snackbarHostState.showSnackbar(apkCleanedToastText)
                }
            }
        )
    }

    if (showInstallPermissionDialog) {
        AlertDialog(
            onDismissRequest = { showInstallPermissionDialog = false },
            title = { Text(stringResource(R.string.updates_install_permission_needed)) },
            text = { Text(stringResource(R.string.updates_install_permission_desc)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showInstallPermissionDialog = false
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            val settingsIntent = Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:${context.packageName}")
                            )
                            unknownSourcesLauncher.launch(settingsIntent)
                        }
                    }
                ) {
                    Text(stringResource(R.string.updates_open_settings))
                }
            },
            dismissButton = {
                TextButton(onClick = { showInstallPermissionDialog = false }) {
                    Text(stringResource(R.string.cancel_action))
                }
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

    if (showCameraDeniedDialog) {
        AlertDialog(
            onDismissRequest = { showCameraDeniedDialog = false },
            title = { Text(stringResource(R.string.camera_permission_needed)) },
            text = { Text(stringResource(R.string.camera_permission_denied)) },
            confirmButton = {
                TextButton(onClick = { showCameraDeniedDialog = false }) {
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
