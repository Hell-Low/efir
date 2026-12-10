package com.example.p2p

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

object EtherNotificationHelper {

    const val CHANNEL_SERVICE = "ether_node_service"
    const val CHANNEL_MESSAGES = "ether_messages"
    const val CHANNEL_CALLS = "ether_calls"

    const val SERVICE_NOTIFICATION_ID = 1001
    private const val CALL_NOTIFICATION_ID = 1002

    @Volatile
    var isAppVisible: Boolean = true

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        val serviceChannel = NotificationChannel(
            CHANNEL_SERVICE,
            "Фоновая работа узла",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Поддерживает P2P-сервер и Mesh-VPN активными в фоне"
        }

        val msgChannel = NotificationChannel(
            CHANNEL_MESSAGES,
            "Сообщения",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Уведомления о входящих сообщениях и файлах"
        }

        val callChannel = NotificationChannel(
            CHANNEL_CALLS,
            "Звонки",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Входящие голосовые и видеозвонки"
        }

        manager.createNotificationChannels(listOf(serviceChannel, msgChannel, callChannel))
    }

    fun buildForegroundServiceNotification(context: Context): Notification {
        ensureChannels(context)
        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            context,
            1,
            Intent(context, EtherNodeForegroundService::class.java).apply {
                action = EtherNodeForegroundService.ACTION_STOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText("Узел P2P активен в фоне · ожидание сообщений и звонков")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "Остановить", stopIntent)
            .build()
    }

    fun notifyIncomingMessage(
        context: Context,
        conversationId: String,
        senderTitle: String,
        previewText: String
    ) {
        if (isAppVisible) return
        if (!hasPostNotificationPermission(context)) return
        ensureChannels(context)

        val openIntent = PendingIntent.getActivity(
            context,
            conversationId.hashCode(),
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_CONVERSATION_ID, conversationId)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_MESSAGES)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(senderTitle)
            .setContentText(previewText)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(
                2000 + (conversationId.hashCode() and 0x0FFF),
                notification
            )
        }
    }

    fun notifyIncomingCall(
        context: Context,
        callerName: String,
        isVideo: Boolean
    ) {
        if (isAppVisible) return
        if (!hasPostNotificationPermission(context)) return
        ensureChannels(context)

        val openIntent = PendingIntent.getActivity(
            context,
            CALL_NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val label = if (isVideo) "Входящий видеозвонок P2P" else "Входящий голосовой звонок P2P"
        val notification = NotificationCompat.Builder(context, CHANNEL_CALLS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(callerName)
            .setContentText(label)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setContentIntent(openIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(CALL_NOTIFICATION_ID, notification)
        }
    }

    fun cancelCallNotification(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(CALL_NOTIFICATION_ID)
        }
    }

    fun hasPostNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    const val EXTRA_OPEN_CONVERSATION_ID = "extra_open_conversation_id"
}
