package com.karawin.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PeParserAndRuntimeTest {

    private fun buildMinimalPe64(subsystem: Short = 2): ByteArray {
        val buf = ByteArray(512)
        // DOS Header: MZ
        buf[0] = 'M'.code.toByte()
        buf[1] = 'Z'.code.toByte()
        // e_lfanew = 0x80 (128)
        ByteBuffer.wrap(buf, 60, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(128)

        // PE\0\0 at 128
        buf[128] = 'P'.code.toByte()
        buf[129] = 'E'.code.toByte()
        buf[130] = 0
        buf[131] = 0

        // COFF Header at 132
        val coff = ByteBuffer.wrap(buf, 132, 20).order(ByteOrder.LITTLE_ENDIAN)
        coff.putShort(0x8664.toShort()) // x86_64
        coff.putShort(1) // 1 section
        coff.putInt(0)
        coff.putInt(0)
        coff.putInt(0)
        coff.putShort(240) // SizeOfOptionalHeader for PE32+
        coff.putShort(0x0022)

        // Optional Header at 152
        val opt = ByteBuffer.wrap(buf, 152, 240).order(ByteOrder.LITTLE_ENDIAN)
        opt.putShort(0x020B) // PE32+
        ByteBuffer.wrap(buf, 152 + 16, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(0x1000)
        ByteBuffer.wrap(buf, 152 + 68, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(subsystem)

        return buf
    }

    @Test
    fun parsesValidPe64Gui() {
        val info = PeParser.parseBytes(buildMinimalPe64(2), "demo.exe")
        assertTrue(info.isValidPe)
        assertTrue(info.is64Bit)
        assertTrue(info.isGui)
        assertEquals("x86_64 (64-bit)", info.architecture)
        assertEquals(0x1000L, info.entryPointRva)
    }

    @Test
    fun rejectsNonPeFile() {
        val info = PeParser.parseBytes("not a windows binary".toByteArray(), "notes.txt")
        assertFalse(info.isValidPe)
    }

    @Test
    fun buildsBox64WineLaunchCommand() {
        val tmpDir = createTempDir("karawin_test_")
        try {
            val engine = RuntimeEngine(tmpDir)
            engine.ensureDirectories()
            val exe = File(engine.programsDir, "app.exe")
            val pe = PeParser.parseBytes(buildMinimalPe64(2), "app.exe")
            val cmd = engine.buildLaunchCommand(exe, ContainerConfig(), pe)
            assertTrue(cmd.contains("/usr/local/bin/box64"))
            assertTrue(cmd.contains("/usr/local/bin/wine64"))
            assertTrue(cmd.contains("/mnt/programs/app.exe"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
