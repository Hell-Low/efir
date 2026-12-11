package com.example.p2p

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

class EtherNodeForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            isServiceRunning = false
            _serviceRunningFlow.value = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = EtherNotificationHelper.buildForegroundServiceNotification(this)
        val startedForeground = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    EtherNotificationHelper.SERVICE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
                )
            } else {
                startForeground(EtherNotificationHelper.SERVICE_NOTIFICATION_ID, notification)
            }
            true
        }.getOrDefault(false)

        if (!startedForeground) {
            stopSelf()
            return START_NOT_STICKY
        }

        isServiceRunning = true
        _serviceRunningFlow.value = true
        P2pNodeEngine.getInstance(applicationContext).startNode()
        return START_STICKY
    }

    override fun onDestroy() {
        isServiceRunning = false
        _serviceRunningFlow.value = false
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.example.p2p.action.START_NODE_SERVICE"
        const val ACTION_STOP = "com.example.p2p.action.STOP_NODE_SERVICE"

        private val _serviceRunningFlow = kotlinx.coroutines.flow.MutableStateFlow(false)
        val serviceRunningFlow: kotlinx.coroutines.flow.StateFlow<Boolean> = _serviceRunningFlow

        @Volatile
        var isServiceRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, EtherNodeForegroundService::class.java).apply {
                action = ACTION_START
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, EtherNodeForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching {
                context.startService(intent)
            }
        }
    }
}
