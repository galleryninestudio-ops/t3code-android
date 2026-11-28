package com.t3code.cli

import org.junit.Assert.assertEquals
import org.junit.Test

class HeadlessPtyMediatorTest {

    @Test
    fun stripsAnsiEscapeSequencesCleanly() {
        val raw = "\u001B[32mInstalled\u001B[0m package \u001B[1;34mcodex\u001B[0m"
        assertEquals("Installed package codex", HeadlessPtyMediator.stripAnsi(raw))
    }
}
