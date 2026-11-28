package com.t3code.supervisor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DaemonSupervisorTest {

    @Test
    fun classifiesOrchestrationTurnSubStates() {
        assertEquals(TurnSubState.EXECUTING, DaemonSupervisor.classifyTurnSubState("""{"type":"turn.started","threadId":"t1"}"""))
        assertEquals(TurnSubState.AWAITING_USER_INPUT, DaemonSupervisor.classifyTurnSubState("""{"type":"approval.requested","threadId":"t1"}"""))
        assertEquals(TurnSubState.AWAITING_OAUTH, DaemonSupervisor.classifyTurnSubState("""{"type":"oauth.requested","threadId":"t1"}"""))
        assertEquals(TurnSubState.IDLE, DaemonSupervisor.classifyTurnSubState("""{"type":"turn.completed","threadId":"t1"}"""))
    }

    @Test
    fun validatesExternalOAuthUrlSchemes() {
        assertTrue(DaemonSupervisor.isAllowedExternalUrl("https://claude.ai/oauth/authorize"))
        assertTrue(DaemonSupervisor.isAllowedExternalUrl("http://127.0.0.1:4321/callback"))
        assertFalse(DaemonSupervisor.isAllowedExternalUrl("intent://foo#Intent"))
        assertFalse(DaemonSupervisor.isAllowedExternalUrl("file:///etc/passwd"))
        assertFalse(DaemonSupervisor.isAllowedExternalUrl("javascript:alert(1)"))
    }
}
