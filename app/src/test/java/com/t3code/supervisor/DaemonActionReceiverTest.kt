package com.t3code.supervisor

import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import org.junit.Assert.assertTrue
import org.junit.Test

class DaemonActionReceiverTest {

    @Test
    fun stopActionInvokesStopCallback() {
        var stopped = false
        DaemonActionReceiver.onStopRequested = { stopped = true }
        val ctx = object : ContextWrapper(null) {
            override fun startService(service: Intent?): ComponentName? = null
        }
        val intent = object : Intent() {
            override fun getAction(): String = DaemonActionReceiver.ACTION_STOP_DAEMON
        }
        DaemonActionReceiver().onReceive(ctx, intent)
        assertTrue(stopped)
        DaemonActionReceiver.onStopRequested = null
    }
}
