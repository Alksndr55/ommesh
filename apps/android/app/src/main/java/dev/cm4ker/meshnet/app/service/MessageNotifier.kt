package dev.cm4ker.meshnet.app.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.cm4ker.meshnet.app.MainActivity
import dev.cm4ker.meshnet.app.R

/**
 * Posts Android system notifications for new incoming mesh messages,
 * respecting global quiet hours, timed/permanent per-chat mute, notice level (mentions/off),
 * and per-chat sound preferences in `ommesh_prefs`.
 */
object MessageNotifier {
    const val CHANNEL_ID = "ommesh_messages"

    fun notifyMessage(
        context: Context,
        conversationId: String,
        title: String,
        body: String,
        selfName: String? = null
    ) {
        val prefs = context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("set_notif", true)) return
        val now = System.currentTimeMillis()
        val quietUntil = prefs.getLong("quiet_until", 0L)
        if (quietUntil > now) return

        val muted = prefs.getStringSet("muted_chats", emptySet()).orEmpty()
        if (conversationId in muted) {
            val muteUntil = prefs.getLong("mute_until_$conversationId", 0L)
            if (muteUntil in 1L..now) {
                // Timed mute has expired — clean it up so notifications resume automatically.
                prefs.edit()
                    .putStringSet("muted_chats", muted - conversationId)
                    .remove("mute_until_$conversationId")
                    .apply()
            } else {
                return
            }
        }

        val noticeLevel = prefs.getString("notice_$conversationId", "default") ?: "default"
        if (noticeLevel == "off") return
        if (noticeLevel == "mentions") {
            val me = selfName?.trim().orEmpty()
            if (me.isEmpty() || !body.contains(me, ignoreCase = true)) return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!ok) return
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        ensureChannel(nm)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open_conversation", conversationId)
        }
        val pi = PendingIntent.getActivity(
            context,
            conversationId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val perChatSound = prefs.getString("chat_sound_$conversationId", null)
            ?: prefs.getString("sound_$conversationId", "default")
            ?: "default"
        val sound = prefs.getBoolean("set_sound", true) && perChatSound != "none"
        val vibrate = prefs.getBoolean("set_vibrate", true)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_HIGH)

        if (!sound && !vibrate) {
            builder.setSilent(true)
        }
        nm.notify(conversationId.hashCode() and 0x7FFF_FFFF, builder.build())
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Сообщения MeshCore",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Новые сообщения из чатов и каналов"
        }
        nm.createNotificationChannel(channel)
    }
}
