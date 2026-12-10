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
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.cm4ker.meshnet.app.MainActivity
import dev.cm4ker.meshnet.app.OmmeshApp
import dev.cm4ker.meshnet.app.R
import dev.cm4ker.meshnet.app.text.OmmeshI18n

/**
 * Foreground service keeping the BLE / Wi-Fi radio connection alive when the app
 * moves to the background on Android 8–16, reflecting reconnecting / BLE relay sharing
 * state, and holding location FGS status with a live chronometer notification while a
 * coverage survey is running.
 */
class MeshRelayService : Service() {
    companion object {
        const val CHANNEL_ID = "ommesh_relay"
        const val SURVEY_CHANNEL_ID = "ommesh_survey"
        const val EXTRA_OPEN_RUNNING_SURVEY = "open_running_survey"
        const val SHARING_WAITING = "waiting"
        const val SHARING_CONNECTED = "connected"

        @Volatile private var promoted = false
        private val warning = MutableStateFlow<String?>(null)
        internal val foregroundWarning = warning.asStateFlow()
        internal fun acknowledgeWarning(key: String) { warning.compareAndSet(key, null) }

        private fun requestStart(context: Context, intent: Intent) {
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (e: RuntimeException) {
                Log.w("MeshRelayService", "Foreground start refused", e)
                warning.value = if (promoted && intent.getBooleanExtra(EXTRA_SURVEY_ACTIVE, false))
                    "notices.android.noBackgroundSurvey" else "notices.android.noBackgroundRadio"
            }
        }

        private const val NOTIFICATION_ID = 1001
        private const val EXTRA_LABEL = "radio_label"
        private const val EXTRA_RECONNECTING = "reconnecting"
        private const val EXTRA_SHARING_STATE = "sharing_state"
        private const val EXTRA_SURVEY_ACTIVE = "survey_active"
        private const val EXTRA_SURVEY_TITLE = "survey_title"
        private const val EXTRA_SURVEY_LINE = "survey_line"
        private const val EXTRA_SURVEY_STARTED_AT = "survey_started_at"
        private const val ACTION_DISCONNECT = "dev.cm4ker.meshnet.app.ACTION_DISCONNECT"

        @Volatile
        private var lastRadioLabel: String = ""
        @Volatile
        private var lastReconnecting: Boolean = false
        @Volatile
        private var lastSharingState: String? = null
        @Volatile
        private var surveyActive: Boolean = false
        @Volatile
        private var surveyTitle: String = ""
        @Volatile
        private var surveyLine: String = ""
        @Volatile
        private var surveyStartedAtMs: Long = 0L

        private fun defaultRadioName(): String = OmmeshI18n.t("notices.android.relayTheRadio")

        fun start(
            context: Context,
            radioLabel: String,
            reconnecting: Boolean = false,
            sharingState: String? = null
        ) {
            lastRadioLabel = radioLabel.trim()
            lastReconnecting = reconnecting
            lastSharingState = sharingState
            val intent = Intent(context, MeshRelayService::class.java).apply {
                putExtra(EXTRA_LABEL, lastRadioLabel)
                putExtra(EXTRA_RECONNECTING, reconnecting)
                putExtra(EXTRA_SHARING_STATE, sharingState)
                putExtra(EXTRA_SURVEY_ACTIVE, surveyActive)
                putExtra(EXTRA_SURVEY_TITLE, surveyTitle)
                putExtra(EXTRA_SURVEY_LINE, surveyLine)
                putExtra(EXTRA_SURVEY_STARTED_AT, surveyStartedAtMs)
            }
            requestStart(context, intent)
        }

        /**
         * Updates the ongoing notification in-place when radio link or BLE relay sharing
         * state changes (without re-entering `startForegroundService`).
         */
        fun update(
            context: Context,
            radioLabel: String? = null,
            reconnecting: Boolean = lastReconnecting,
            sharingState: String? = lastSharingState
        ) {
            if (radioLabel != null) lastRadioLabel = radioLabel.trim()
            lastReconnecting = reconnecting
            lastSharingState = sharingState
            // Do not publish a live-service notice if promotion never succeeded.
            if (!promoted) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !nm.areNotificationsEnabled()) return
            ensureChannels(context)
            val notification = if (surveyActive && surveyTitle.isNotBlank()) {
                buildSurveyNotification(context, surveyTitle, surveyLine, surveyStartedAtMs)
            } else {
                buildRadioNotification(
                    context = context,
                    label = lastRadioLabel,
                    reconnecting = lastReconnecting,
                    sharingState = lastSharingState
                )
            }
            runCatching { nm.notify(NOTIFICATION_ID, notification) }
        }

        fun updateSurvey(
            context: Context,
            radioLabel: String?,
            title: String,
            line: String,
            startedAtMs: Long
        ) {
            if (!radioLabel.isNullOrBlank()) lastRadioLabel = radioLabel.trim()
            surveyActive = true
            surveyTitle = title
            surveyLine = line
            surveyStartedAtMs = startedAtMs
            val intent = Intent(context, MeshRelayService::class.java).apply {
                putExtra(EXTRA_LABEL, lastRadioLabel)
                putExtra(EXTRA_RECONNECTING, lastReconnecting)
                putExtra(EXTRA_SHARING_STATE, lastSharingState)
                putExtra(EXTRA_SURVEY_ACTIVE, true)
                putExtra(EXTRA_SURVEY_TITLE, title)
                putExtra(EXTRA_SURVEY_LINE, line)
                putExtra(EXTRA_SURVEY_STARTED_AT, startedAtMs)
            }
            requestStart(context, intent)
        }

        fun clearSurvey(context: Context, radioLabel: String?, radioConnected: Boolean) {
            if (!radioLabel.isNullOrBlank()) lastRadioLabel = radioLabel.trim()
            surveyActive = false
            surveyTitle = ""
            surveyLine = ""
            surveyStartedAtMs = 0L
            if (radioConnected) {
                start(context, lastRadioLabel, lastReconnecting, lastSharingState)
            } else {
                stop(context)
            }
        }

        fun stop(context: Context) {
            promoted = false
            warning.value = null
            surveyActive = false
            lastReconnecting = false
            lastSharingState = null
            runCatching {
                context.stopService(Intent(context, MeshRelayService::class.java))
            }
        }

        private fun ensureChannels(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            // Recreated with the same channel IDs so user settings stay while names follow active language.
            val channel = NotificationChannel(
                CHANNEL_ID,
                OmmeshI18n.t("notices.android.relayChannel"),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = OmmeshI18n.t("notices.android.relayChannelHint")
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)

            val surveyChannel = NotificationChannel(
                SURVEY_CHANNEL_ID,
                OmmeshI18n.t("notices.android.channelSurvey"),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = OmmeshI18n.t("notices.android.channelSurveyHint")
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(surveyChannel)
        }

        internal fun formatRadioNotificationText(
            label: String,
            reconnecting: Boolean,
            sharingState: String?
        ): Pair<String, String> {
            val name = label.ifBlank { defaultRadioName() }
            return when {
                reconnecting -> {
                    OmmeshI18n.t("notices.android.relayReconnecting", "name" to name) to
                        OmmeshI18n.t("notices.android.relayWaitingRadio")
                }
                sharingState == SHARING_CONNECTED -> {
                    OmmeshI18n.t("notices.android.relaySharing", "name" to name) to
                        OmmeshI18n.t("notices.android.relayComputer")
                }
                sharingState == SHARING_WAITING -> {
                    OmmeshI18n.t("notices.android.relaySharing", "name" to name) to
                        OmmeshI18n.t("notices.android.relayWaitingComputer")
                }
                else -> {
                    OmmeshI18n.t("notices.android.relayConnected", "name" to name) to
                        OmmeshI18n.t("notices.android.relayAppClosed")
                }
            }
        }

        private fun buildRadioNotification(
            context: Context,
            label: String,
            reconnecting: Boolean,
            sharingState: String?
        ): Notification {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openPi = PendingIntent.getActivity(
                context,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val disconnectIntent = Intent(context, MeshRelayService::class.java).apply {
                action = ACTION_DISCONNECT
            }
            val disconnectPi = PendingIntent.getService(
                context,
                1,
                disconnectIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val (title, body) = formatRadioNotificationText(label, reconnecting, sharingState)
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .setContentIntent(openPi)
                .addAction(0, OmmeshI18n.t("radio.connection.disconnect"), disconnectPi)
                .build()
        }

        private fun buildSurveyNotification(
            context: Context,
            title: String,
            line: String,
            startedAtMs: Long
        ): Notification {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_OPEN_RUNNING_SURVEY, true)
            }
            val openPi = PendingIntent.getActivity(
                context,
                2,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val resolvedTitle = title.ifBlank { OmmeshI18n.t("notices.android.relaySurvey") }
            return NotificationCompat.Builder(context, SURVEY_CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(resolvedTitle)
                .setContentText(line)
                .setOngoing(true)
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .apply {
                    if (startedAtMs > 0L) {
                        setUsesChronometer(true)
                        setShowWhen(true)
                        setWhen(startedAtMs)
                    }
                }
                .setContentIntent(openPi)
                .build()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_DISCONNECT) {
            (application as? OmmeshApp)?.controller?.disconnect(null)
            stopSelf()
            return START_NOT_STICKY
        }

        val label = intent?.getStringExtra(EXTRA_LABEL)?.trim()?.ifBlank { lastRadioLabel } ?: lastRadioLabel
        val reconnecting = intent?.getBooleanExtra(EXTRA_RECONNECTING, lastReconnecting) ?: lastReconnecting
        val sharingState = if (intent?.hasExtra(EXTRA_SHARING_STATE) == true) {
            intent.getStringExtra(EXTRA_SHARING_STATE)
        } else {
            lastSharingState
        }
        val isSurvey = intent?.getBooleanExtra(EXTRA_SURVEY_ACTIVE, surveyActive) ?: surveyActive
        val sTitle = intent?.getStringExtra(EXTRA_SURVEY_TITLE) ?: surveyTitle
        val sLine = intent?.getStringExtra(EXTRA_SURVEY_LINE) ?: surveyLine
        val sStarted = intent?.getLongExtra(EXTRA_SURVEY_STARTED_AT, surveyStartedAtMs) ?: surveyStartedAtMs

        lastRadioLabel = label
        lastReconnecting = reconnecting
        lastSharingState = sharingState

        ensureChannels(this)
        val notification = if (isSurvey && sTitle.isNotBlank()) {
            buildSurveyNotification(this, sTitle, sLine, sStarted)
        } else {
            buildRadioNotification(this, label, reconnecting, sharingState)
        }
        val mode = promoteRelay(isSurvey && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { withLocation ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or
                    (if (withLocation) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
                startForeground(NOTIFICATION_ID, notification, type)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
        promoted = mode != RelayForegroundMode.UNAVAILABLE
        warning.value = when {
            !promoted -> "notices.android.noBackgroundRadio"
            isSurvey && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mode != RelayForegroundMode.SURVEY ->
                "notices.android.noBackgroundSurvey"
            else -> null
        }
        if (!promoted) stopSelf(startId)
        // The socket/GATT session dies with its process.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        promoted = false
        super.onDestroy()
    }
}
