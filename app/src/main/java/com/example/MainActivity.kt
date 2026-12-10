package com.example

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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

private const val ROUTE_PEERS = "peers"
private const val ROUTE_CHAT = "chat/{peerId}"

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

    LaunchedEffect(Unit) {
        viewModel.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = ROUTE_PEERS
        ) {
            composable(ROUTE_PEERS) {
                PeersScreen(
                    localNode = localNode,
                    meshVpnState = meshVpnState,
                    peers = peers,
                    wifiDirectPeers = wifiDirectPeers,
                    isWifiDirectScanning = isWifiDirectScanning,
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
                    onShowMessage = { message ->
                        uiScope.launch {
                            snackbarHostState.showSnackbar(message)
                        }
                    }
                )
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

                ChatScreen(
                    peer = peer,
                    messages = messages,
                    onBack = { navController.popBackStack() },
                    onSendMessage = { text -> viewModel.sendTextMessage(peerId, text) },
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
                .padding(bottom = 16.dp)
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
