package com.huabi.lens.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** PlayStation .cue sheet parsing and path rewriting for folder imports. */
class Ps1CueSheetTest {

    @Test fun `references reads quoted and bare FILE paths in order`() {
        val cue = """
            REM demonstration disc
            FILE "Game (Disc 1).bin" BINARY
              TRACK 01 MODE2/2352
                INDEX 01 00:00:00
            FILE track02.bin BINARY
              TRACK 02 AUDIO
                INDEX 01 04:12:30
            FILE "sub dir\track03.bin" BINARY
        """.trimIndent()
        assertEquals(
            listOf("Game (Disc 1).bin", "track02.bin", "sub dir\\track03.bin"),
            Ps1CueSheet.references(cue).map { it.rawPath },
        )
        assertEquals(
            listOf("Game (Disc 1).bin", "track02.bin", "track03.bin"),
            Ps1CueSheet.references(cue).map { it.baseName },
        )
    }

    @Test fun `rewrite renames every FILE line and keeps everything else verbatim`() {
        val cue = "REM keep me\r\nFILE \"Game.bin\" BINARY\r\n  TRACK 01 MODE2/2352\r\n    INDEX 01 00:00:00\r\nFILE data\\Track2.BIN BINARY\r\n"
        val names = mapOf("Game.bin" to "abc__track1.bin", "Track2.BIN" to "abc__track2.bin")
        val out = Ps1CueSheet.rewrite(cue) { raw, _ -> names[Ps1CueSheet.baseNameOf(raw)] ?: error("unexpected $raw") }
        assertEquals(
            "REM keep me\r\nFILE \"abc__track1.bin\" BINARY\r\n  TRACK 01 MODE2/2352\r\n    INDEX 01 00:00:00\r\nFILE \"abc__track2.bin\" BINARY\r\n",
            out,
        )
        assertTrue(out.contains("  TRACK 01 MODE2/2352\r\n"))
    }

    @Test fun `base names and extensions accept either slash style and default safely`() {
        assertEquals("track.bin", Ps1CueSheet.baseNameOf("dir/track.bin"))
        assertEquals("track.bin", Ps1CueSheet.baseNameOf("C:\\discs\\track.bin"))
        assertEquals("track.bin", Ps1CueSheet.extensionOf("dir/TRACK.BIN").let { "track.$it" })
        assertEquals("bin", Ps1CueSheet.extensionOf("no-extension"))
        assertEquals("bin", Ps1CueSheet.extensionOf("weird.verylongext"))
        assertEquals("bin", Ps1CueSheet.extensionOf("trailing."))
    }

    @Test fun `empty or malformed sheets list no references`() {
        assertTrue(Ps1CueSheet.references("").isEmpty())
        assertTrue(Ps1CueSheet.references("REM no files\nTRACK 01 MODE1/2352\nINDEX 01 00:00:00").isEmpty())
    }

    @Test fun `a small cue sheet passes inspection while a tiny bin does not`() {
        val tmp = java.io.File.createTempFile("disc", ".cue")
        try {
            tmp.writeText("FILE \"game.bin\" BINARY\n  TRACK 01 MODE2/2352\n    INDEX 01 00:00:00\n")
            assertTrue(tmp.length() < 256)
            org.junit.Assert.assertNotNull(GbaRomInspector.inspect(tmp, ConsoleSystem.PS1))
            val empty = java.io.File.createTempFile("empty", ".cue")
            try {
                assertTrue(GbaRomInspector.inspect(empty, ConsoleSystem.PS1) == null)
            } finally {
                empty.delete()
            }
            val tinyBin = java.io.File.createTempFile("tiny", ".bin")
            try {
                tinyBin.writeBytes(ByteArray(100))
                assertTrue(GbaRomInspector.inspect(tinyBin, ConsoleSystem.PS1) == null)
            } finally {
                tinyBin.delete()
            }
        } finally {
            tmp.delete()
        }
    }

    @Test fun `cue files picked singly are directed to the folder import`() {
        assertTrue(RomImportMessages.cueNeedsFolder().contains("Add game folder"))
        assertTrue(RomImportMessages.supportedExtensionsLabel(ConsoleSystem.PS1).contains(".cue"))
    }
}
