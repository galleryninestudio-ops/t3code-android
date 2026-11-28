package com.t3code.rootfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RootfsProvisionerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun detectsElf64MinLoadAlignmentAndRejects4Kb() {
        val bin = File(tempFolder.root, "sample_elf")
        val buf = ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(0, 0x7f.toByte())
        buf.put(1, 'E'.code.toByte())
        buf.put(2, 'L'.code.toByte())
        buf.put(3, 'F'.code.toByte())
        buf.put(4, 2.toByte()) // ELFCLASS64
        buf.putLong(32, 64L) // phoff
        buf.putShort(54, 56.toShort()) // phentsize
        buf.putShort(56, 1.toShort()) // phnum
        // Program header at offset 64: PT_LOAD = 1, p_align at +48 = 4096
        buf.putInt(64, 1)
        buf.putLong(64 + 48, 4096L)
        bin.writeBytes(buf.array())

        assertEquals(4096L, RootfsProvisioner.readElf64MinLoadAlign(bin))
    }

    @Test
    fun returnsNullForNonElfScript() {
        val sh = File(tempFolder.root, "script.sh").apply { writeText("#!/bin/sh\necho hi\n") }
        assertNull(RootfsProvisioner.readElf64MinLoadAlign(sh))
    }
}
