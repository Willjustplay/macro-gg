package com.wjust.wjmconverter

import com.example.data.ClickAction
import com.example.data.ImageAction
import com.example.data.Macro
import com.example.data.MacroBundleCodec
import com.example.data.MacroSecurity
import com.example.data.MacroSet
import com.example.data.RunMacroAction
import com.example.data.WjmFormatException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream

class WjmZipConverterTest {

    @Test
    fun convertSingleMacroWjmToZip_preservesMacroLinkedSubMacroImagesAndSeal() {
        val subMacro = Macro(
            id = "sub-1",
            name = "Sub Heal",
            actions = listOf(ClickAction(x = 120, y = 340))
        )
        val rawRoot = Macro(
            id = "root-1",
            name = "Farm Boss",
            sourceWidth = 720,
            sourceHeight = 1280,
            actions = listOf(
                ImageAction(imageName = "boss_btn.png"),
                RunMacroAction(targetMacroId = "sub-1", targetMacroName = "Sub Heal")
            ),
            isLocked = true
        )
        val salt = MacroSecurity.generateSalt()
        val hash = MacroSecurity.hashPassword("secret123", salt)
        val sealedRoot = rawRoot.copy(
            lockSalt = salt,
            lockPasswordHash = hash
        ).let { it.copy(securitySeal = MacroSecurity.computeSeal(it)) }

        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
        val wjmOut = ByteArrayOutputStream()
        MacroBundleCodec.writeEncryptedMacroWjm(
            root = sealedRoot,
            lookupMacro = { id -> if (id == "sub-1") subMacro else null },
            loadImage = { name -> if (name == "boss_btn.png") "boss_btn.png" to fakePng else null },
            output = wjmOut
        )

        val result = WjmZipConverter.convertWjmToZip(wjmOut.toByteArray(), "Farm_Boss.wjm")
        assertEquals("Farm_Boss.zip", result.outputFileName)
        assertTrue(WjmZipConverter.isZipHeader(result.zipBytes))
        assertEquals("Farm Boss", result.inspection.primaryName)
        assertEquals(2, result.inspection.macroCount)
        assertEquals(0, result.inspection.setCount)
        assertEquals(1, result.inspection.imageCount)
        assertFalse(result.inspection.isSingleUse)

        // Converted .zip must import cleanly into Wjust macro Studio via MacroBundleCodec.readBundle
        val decoded = MacroBundleCodec.readBundle(result.zipBytes.inputStream())
        assertEquals(2, decoded.macros.size)
        val importedRoot = decoded.macros.first { it.name == "Farm Boss" }
        assertTrue(importedRoot.isLocked)
        assertFalse(MacroSecurity.isTampered(importedRoot))
        assertArrayEquals(fakePng, decoded.images["boss_btn.png"])
    }

    @Test
    fun convertMacroSetWjmToZip_preservesSetAndMembers() {
        val m1 = Macro(id = "m1", name = "Daily Quest", setId = "set-1", actions = listOf(ClickAction(x = 50, y = 60)))
        val m2 = Macro(id = "m2", name = "Arena Run", setId = "set-1", actions = listOf(ClickAction(x = 90, y = 100)))
        val macroSet = MacroSet(id = "set-1", name = "Paket Harian")

        val wjmOut = ByteArrayOutputStream()
        MacroBundleCodec.writeEncryptedMacroSetWjm(
            set = macroSet,
            memberMacros = listOf(m1, m2),
            lookupMacro = { null },
            loadImage = { null },
            output = wjmOut,
            singleUseImport = true
        )

        val result = WjmZipConverter.convertWjmToZip(wjmOut.toByteArray(), "paket_harian.WJM")
        assertEquals("paket_harian.zip", result.outputFileName)
        assertEquals("Paket Harian", result.inspection.primaryName)
        assertEquals(1, result.inspection.setCount)
        assertEquals(2, result.inspection.macroCount)
        assertTrue(result.inspection.isSingleUse)

        val decoded = MacroBundleCodec.readBundle(result.zipBytes.inputStream())
        assertEquals(1, decoded.macroSets.size)
        assertEquals(2, decoded.macros.size)
        assertTrue(decoded.bundleMeta?.singleUseImport == true)
    }

    @Test
    fun convertWjmToZip_rejectsAlreadyZipOrTamperedOrEmpty() {
        // Empty input
        try {
            WjmZipConverter.convertWjmToZip(ByteArray(0), "empty.wjm")
            fail("Expected WjmFormatException for empty bytes")
        } catch (_: WjmFormatException) {
            // expected
        }

        // Plain ZIP input
        val zipOut = ByteArrayOutputStream()
        MacroBundleCodec.writeMacroZip(
            root = Macro(id = "a", name = "Plain", actions = listOf(ClickAction(x = 1, y = 2))),
            lookupMacro = { null },
            loadImage = { null },
            output = zipOut
        )
        try {
            WjmZipConverter.convertWjmToZip(zipOut.toByteArray(), "already.zip")
            fail("Expected WjmFormatException for plain zip")
        } catch (e: WjmFormatException) {
            assertTrue(e.message.orEmpty().contains(".zip"))
        }

        // Tampered .wjm input
        val wjmOut = ByteArrayOutputStream()
        MacroBundleCodec.writeEncryptedMacroWjm(
            root = Macro(id = "b", name = "TamperTest", actions = listOf(ClickAction(x = 10, y = 20))),
            lookupMacro = { null },
            loadImage = { null },
            output = wjmOut
        )
        val tampered = wjmOut.toByteArray()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
        try {
            WjmZipConverter.convertWjmToZip(tampered, "tampered.wjm")
            fail("Expected WjmFormatException for tampered wjm")
        } catch (_: WjmFormatException) {
            // expected
        }
    }

    @Test
    fun deriveZipFileName_handlesExtensionsAndUnsafePaths() {
        assertEquals("farm.zip", WjmZipConverter.deriveZipFileName("farm.wjm"))
        assertEquals("FARM_1.zip", WjmZipConverter.deriveZipFileName("FARM_1.WJM"))
        assertEquals("my_macro.zip", WjmZipConverter.deriveZipFileName("/storage/emulated/0/Download/my_macro.wjm"))
        assertEquals("already.zip", WjmZipConverter.deriveZipFileName("already.zip"))
        assertEquals("no_ext.zip", WjmZipConverter.deriveZipFileName("no_ext"))
        assertEquals("converted_macro.zip", WjmZipConverter.deriveZipFileName("...wjm"))
    }
}
