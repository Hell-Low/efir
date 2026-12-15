package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.model.CallState
import com.example.model.LocalNodeInfo
import com.example.update.GitHubUpdateChecker
import com.example.update.GitHubUpdateState
import com.example.vpn.MeshVpnState

@Composable
fun DebugMenuDialog(
    localNode: LocalNodeInfo,
    meshVpnState: MeshVpnState,
    peersCount: Int,
    groupsCount: Int,
    messagesCount: Int,
    pendingOutboundCount: Int,
    isAppLockEnabled: Boolean,
    isBiometricEnabled: Boolean,
    isBatteryOptimizationIgnored: Boolean,
    callState: CallState,
    updateState: GitHubUpdateState,
    apkCacheStats: Pair<Int, Long>,
    onSpawnTestPeer: () -> Unit,
    onCycleTestPeerState: () -> Unit,
    onSimulateTextMsg: () -> Unit,
    onSimulateReplyMsg: () -> Unit,
    onSimulateTtlMsg: () -> Unit,
    onSimulateReactionMsg: () -> Unit,
    onFlushPendingQueue: () -> Unit,
    onClearPendingQueue: () -> Unit,
    onForcePurgeExpired: () -> Unit,
    onSimulateIncomingAudioCall: () -> Unit,
    onSimulateIncomingVideoCall: () -> Unit,
    onSimulateConnectedAudioCall: () -> Unit,
    onSimulateConnectedVideoCall: () -> Unit,
    onEndCall: () -> Unit,
    onSimulateUpdate: () -> Unit,
    onResetSimulatedUpdate: () -> Unit,
    onClearApkCache: () -> Unit,
    onOpenTestChat: () -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.BugReport,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Инженерная тестовая консоль") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("Узлы/Чат", "Звонки", "Система").forEachIndexed { idx, title ->
                        FilterChip(
                            selected = selectedTab == idx,
                            onClick = { selectedTab = idx },
                            label = { Text(title, maxLines = 1) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (selectedTab) {
                        0 -> {
                            DebugButton("Создать / активировать «Лаб-Узел»", onSpawnTestPeer, "dbg_spawn_peer")
                            DebugButton("Переключить режим тестового узла (1х / 2х / Офлайн)", onCycleTestPeerState, "dbg_cycle_peer")
                            DebugButton("Открыть чат с тестовым узлом", onOpenTestChat, "dbg_open_test_chat")
                            HorizontalDivider()
                            DebugButton("Входящее сообщение", onSimulateTextMsg, "dbg_sim_msg")
                            DebugButton("Входящий ответ (Reply)", onSimulateReplyMsg, "dbg_sim_reply")
                            DebugButton("Исчезающее сообщение (30 сек)", onSimulateTtlMsg, "dbg_sim_ttl")
                            DebugButton("Входящее с реакцией 🔥", onSimulateReactionMsg, "dbg_sim_react")
                            HorizontalDivider()
                            Text(
                                text = "Очередь офлайн-доставки: $pendingOutboundCount",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            DebugButton("Протолкнуть очередь сейчас", onFlushPendingQueue, "dbg_flush_queue")
                            DebugButton("Очистить очередь офлайн-пакетов", onClearPendingQueue, "dbg_clear_queue", isSecondary = true)
                            DebugButton("Удалить истёкшие TTL-сообщения", onForcePurgeExpired, "dbg_purge_ttl", isSecondary = true)
                        }

                        1 -> {
                            Text(
                                text = "Текущий статус звонка: ${callState::class.simpleName}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            DebugButton("Входящий аудио-звонок", onSimulateIncomingAudioCall, "dbg_in_audio")
                            DebugButton("Входящий видео-звонок", onSimulateIncomingVideoCall, "dbg_in_video")
                            DebugButton("Активный аудио-звонок (тест DSP/маршрута)", onSimulateConnectedAudioCall, "dbg_live_audio")
                            DebugButton("Активный видео-звонок", onSimulateConnectedVideoCall, "dbg_live_video")
                            DebugButton("Сбросить / завершить звонок", onEndCall, "dbg_end_call", isSecondary = true)
                        }

                        else -> {
                            DebugButton("Симулировать баннер обновления APK", onSimulateUpdate, "dbg_sim_update")
                            DebugButton("Сбросить симуляцию обновления", onResetSimulatedUpdate, "dbg_reset_update", isSecondary = true)
                            val cacheBytesLabel = GitHubUpdateChecker.formatApkBytesLabel(apkCacheStats.second, -1L)
                            DebugButton(
                                "Очистить кэш APK (${apkCacheStats.first} файл., $cacheBytesLabel)",
                                onClearApkCache,
                                "dbg_clear_apk",
                                isSecondary = true
                            )
                            HorizontalDivider()
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Text("Версия: ${BuildConfig.VERSION_NAME} (#${BuildConfig.GITHUB_BUILD_NUMBER})", style = MaterialTheme.typography.bodySmall)
                                    Text("Node ID: ${localNode.nodeId.take(12)}…", style = MaterialTheme.typography.bodySmall)
                                    Text("TCP/UDP: ${localNode.localIp}:${localNode.tcpPort} / ${localNode.udpPort}", style = MaterialTheme.typography.bodySmall)
                                    Text("Mesh VPN: ${if (meshVpnState.isVpnTunnelActive) "ON" else "OFF"} (${meshVpnState.myMeshIp})", style = MaterialTheme.typography.bodySmall)
                                    Text("Узлы/Группы/Сообщ.: $peersCount / $groupsCount / $messagesCount", style = MaterialTheme.typography.bodySmall)
                                    Text("Очередь офлайн: $pendingOutboundCount", style = MaterialTheme.typography.bodySmall)
                                    Text("Doze exempt: $isBatteryOptimizationIgnored", style = MaterialTheme.typography.bodySmall)
                                    Text("AppLock: $isAppLockEnabled (Bio: $isBiometricEnabled)", style = MaterialTheme.typography.bodySmall)
                                    Text("Update repo: ${updateState.repoSlug.ifBlank { "не задан" }}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Закрыть")
            }
        }
    )
}

@Composable
private fun DebugButton(
    label: String,
    onClick: () -> Unit,
    testTag: String,
    isSecondary: Boolean = false
) {
    if (isSecondary) {
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .testTag(testTag)
        ) {
            Text(label, maxLines = 1)
        }
    } else {
        FilledTonalButton(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .testTag(testTag)
        ) {
            Text(label, maxLines = 1)
        }
    }
}
