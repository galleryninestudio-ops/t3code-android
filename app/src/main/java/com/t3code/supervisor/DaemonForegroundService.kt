package com.t3code.supervisor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.t3code.R
import com.t3code.ui.MainActivity

/**
 * Foreground service hosting the `t3code` Node server and holding a reference-counted
 * `PARTIAL_WAKE_LOCK` strictly while `OrchestrationV2` reports an `EXECUTING` turn.
 */
class DaemonForegroundService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private val activeExecutingSessions = mutableSetOf<String>()

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("Server ready (Idle)"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                releaseAllWakeLocks()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE_STATUS -> {
                val status = intent.getStringExtra(EXTRA_STATUS_TEXT) ?: "Server ready"
                val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                mgr?.notify(NOTIFICATION_ID, buildNotification(status))
            }
        }
        return START_STICKY
    }

    @Synchronized
    fun setTurnExecuting(sessionId: String, executing: Boolean) {
        if (executing) {
            activeExecutingSessions += sessionId
            if (wakeLock?.isHeld != true) {
                val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
                wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:executing")
                    ?.apply { acquire(30 * 60 * 1000L) }
            }
            updateNotification("Running agent turn (${activeExecutingSessions.size} active)")
        } else {
            activeExecutingSessions -= sessionId
            if (activeExecutingSessions.isEmpty()) {
                releaseAllWakeLocks()
                updateNotification("Server ready (Idle)")
            }
        }
    }

    @Synchronized
    private fun releaseAllWakeLocks() {
        activeExecutingSessions.clear()
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    override fun onDestroy() {
        releaseAllWakeLocks()
        instance = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateNotification(text: String) {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        mgr.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.daemon_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getBroadcast(
            this,
            1,
            Intent(this, DaemonActionReceiver::class.java).setAction(DaemonActionReceiver.ACTION_STOP_DAEMON),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val diagIntent = PendingIntent.getBroadcast(
            this,
            2,
            Intent(this, DaemonActionReceiver::class.java).setAction(DaemonActionReceiver.ACTION_OPEN_DIAGNOSTICS),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_daemon)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.daemon_action_stop), stopIntent)
            .addAction(0, getString(R.string.daemon_action_diagnostics), diagIntent)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "t3code_daemon_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "com.t3code.internal.STOP"
        const val ACTION_UPDATE_STATUS = "com.t3code.internal.UPDATE_STATUS"
        const val EXTRA_STATUS_TEXT = "status_text"

        @Volatile
        var instance: DaemonForegroundService? = null
            private set

        fun start(context: Context) {
            val intent = Intent(context, DaemonForegroundService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
