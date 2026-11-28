package com.t3code.supervisor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.t3code.ui.MainActivity

/**
 * Handles explicit notification actions for stopping the background daemon or jumping
 * directly to the Diagnostics sheet.
 */
class DaemonActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        when (intent?.action) {
            ACTION_STOP_DAEMON -> {
                onStopRequested?.invoke()
                context.startService(
                    Intent(context, DaemonForegroundService::class.java)
                        .setAction(DaemonForegroundService.ACTION_STOP)
                )
            }
            ACTION_OPEN_DIAGNOSTICS -> {
                val activityIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    putExtra(MainActivity.EXTRA_OPEN_TAB, "diagnostics")
                }
                context.startActivity(activityIntent)
            }
        }
    }

    companion object {
        const val ACTION_STOP_DAEMON = "com.t3code.action.STOP_DAEMON"
        const val ACTION_OPEN_DIAGNOSTICS = "com.t3code.action.OPEN_DIAGNOSTICS"

        @Volatile
        var onStopRequested: (() -> Unit)? = null
    }
}
