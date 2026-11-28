package dev.cm4ker.meshnet.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.cm4ker.meshnet.app.MainActivity
import dev.cm4ker.meshnet.app.OmmeshApp
import dev.cm4ker.meshnet.app.R

/**
 * Foreground service keeping the BLE / Wi-Fi radio connection alive when the app
 * moves to the background on Android 8–16.
 */
class MeshRelayService : Service() {
    companion object {
        const val CHANNEL_ID = "ommesh_relay"
        private const val NOTIFICATION_ID = 1001
        private const val EXTRA_LABEL = "radio_label"
        private const val ACTION_DISCONNECT = "dev.cm4ker.meshnet.app.ACTION_DISCONNECT"

        fun start(context: Context, radioLabel: String) {
            val intent = Intent(context, MeshRelayService::class.java).apply {
                putExtra(EXTRA_LABEL, radioLabel)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, MeshRelayService::class.java))
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            (application as? OmmeshApp)?.controller?.disconnect(null)
            stopSelf()
            return START_NOT_STICKY
        }

        val label = intent?.getStringExtra(EXTRA_LABEL)?.ifBlank { "Радио" } ?: "Радио"
        ensureChannel()
        val notification = buildNotification(label)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
        return START_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Подключение к радио",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Удерживает связь с LoRa-радио в фоне"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(label: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val disconnectIntent = Intent(this, MeshRelayService::class.java).apply {
            action = ACTION_DISCONNECT
        }
        val disconnectPi = PendingIntent.getService(
            this,
            1,
            disconnectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Ommesh · $label")
            .setContentText("Радио подключено")
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPi)
            .addAction(0, "Отключить", disconnectPi)
            .build()
    }
}
