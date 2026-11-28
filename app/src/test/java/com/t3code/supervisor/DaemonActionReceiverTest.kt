package com.t3code.supervisor

import android.content.Intent
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DaemonActionReceiverTest {

    @Test
    fun stopActionInvokesStopCallback() {
        var stopped = false
        DaemonActionReceiver.onStopRequested = { stopped = true }
        val ctx = RuntimeEnvironment.getApplication()
        DaemonActionReceiver().onReceive(ctx, Intent(DaemonActionReceiver.ACTION_STOP_DAEMON))
        assertTrue(stopped)
        DaemonActionReceiver.onStopRequested = null
    }
}
