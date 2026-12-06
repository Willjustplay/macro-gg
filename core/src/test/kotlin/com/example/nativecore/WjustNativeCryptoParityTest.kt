package com.example.nativecore

import com.example.data.Macro
import com.example.data.MacroSecurity
import com.example.data.MacroSet
import com.example.data.WjmCrypto
import com.example.data.WjmFormatException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class WjustNativeCryptoParityTest {

    @Test
    fun wjmCryptoCrossCompatibilityBetweenKotlinAndRust() {
        val requireNative = System.getProperty("wjust.requireNative")?.equals("true", ignoreCase = true) == true
        if (requireNative) {
            assertTrue("Expected native Rust core loaded: ${WjustNativeBridge.loadError}", WjustNativeBridge.isAvailable)
        }
        if (!WjustNativeBridge.isAvailable) return

        val payloads = listOf(
            byteArrayOf(0x42),
            "PK\u0003\u0004wjust-macro-test-zip-utf8-🚀-payload".toByteArray(Charsets.UTF_8),
            Random(20261206).nextBytes(256 * 1024)
        )

        for (plain in payloads) {
            // 1. Kotlin encrypt -> Rust decrypt (backward compatibility with all existing .wjm files!)
            val ktEncrypted = WjmCrypto.encryptZipBytesKotlin(plain)
            val rsDecrypted = WjustNativeBridge.wjmDecrypt(ktEncrypted)
            assertNotNull("Rust failed to decrypt Kotlin-encrypted .wjm", rsDecrypted)
            assertArrayEquals(plain, rsDecrypted)

            // 2. Rust encrypt -> Kotlin decrypt (forward compatibility with older Kotlin/JVM tools!)
            val rsEncrypted = WjustNativeBridge.wjmEncrypt(plain)
            assertNotNull("Rust failed to encrypt payload", rsEncrypted)
            val ktDecrypted = WjmCrypto.decryptZipBytesKotlin(rsEncrypted!!)
            assertArrayEquals(plain, ktDecrypted)

            // 3. Public WjmCrypto facade round-trip (uses Rust path when native is available)
            val facadeEnc = WjmCrypto.encryptZipBytes(plain)
            assertArrayEquals(plain, WjmCrypto.decryptZipBytes(facadeEnc))
        }
    }

    @Test
    fun wjmCryptoRejectsTamperedInputsIdenticallyInRustAndKotlin() {
        if (!WjustNativeBridge.isAvailable) return

        val plain = "sensitive-macro-content-for-tamper-test".toByteArray()
        val encrypted = WjmCrypto.encryptZipBytes(plain)

        // Tamper salt inside AAD
        val badSalt = encrypted.copyOf().apply { this[7] = (this[7].toInt() xor 0xFF).toByte() }
        assertNull(WjustNativeBridge.wjmDecrypt(badSalt))
        assertThrowsWjm { WjmCrypto.decryptZipBytes(badSalt) }

        // Tamper IV
        val badIv = encrypted.copyOf().apply { this[22] = (this[22].toInt() xor 0x01).toByte() }
        assertNull(WjustNativeBridge.wjmDecrypt(badIv))
        assertThrowsWjm { WjmCrypto.decryptZipBytes(badIv) }

        // Tamper GCM tag
        val badTag = encrypted.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 0x40).toByte() }
        assertNull(WjustNativeBridge.wjmDecrypt(badTag))
        assertThrowsWjm { WjmCrypto.decryptZipBytes(badTag) }

        // Unsupported version preserves Indonesian error message
        val badVer = encrypted.copyOf().apply { this[4] = 0x09 }
        val err = runCatching { WjmCrypto.decryptZipBytes(badVer) }.exceptionOrNull()
        assertTrue(err is WjmFormatException && err.message!!.contains("v9"))

        // Empty input rejected
        assertNull(WjustNativeBridge.wjmEncrypt(ByteArray(0)))
        assertThrowsWjm { WjmCrypto.encryptZipBytes(ByteArray(0)) }
    }

    @Test
    fun macroSecurityHashesAndSealsMatchBitForBitBetweenRustAndKotlin() {
        val requireNative = System.getProperty("wjust.requireNative")?.equals("true", ignoreCase = true) == true
        if (requireNative) {
            assertTrue("Expected native Rust core loaded: ${WjustNativeBridge.loadError}", WjustNativeBridge.isAvailable)
        }
        if (!WjustNativeBridge.isAvailable) return

        val passwords = listOf("", "1234", "Sandi Rahasia! 🔐", "p@ss:with:colons|and|pipes")
        val salts = listOf("00112233445566778899aabbccddeeff", "salt_test")
        for (p in passwords) {
            for (s in salts) {
                val ktHash = MacroSecurity.hashPasswordKotlin(p, s)
                val rsHash = WjustNativeBridge.hashPassword(p, s)
                assertEquals("Password hash mismatch for '$p'", ktHash, rsHash)
                assertEquals(ktHash, MacroSecurity.hashPassword(p, s))
            }
        }

        val testMacros = listOf(
            Macro(
                id = "m1",
                name = "Locked Passive",
                isLocked = true,
                isPassive = true,
                passiveEnabled = false,
                expiresAtEpochMs = 1_800_000_000_000L,
                lockPasswordHash = MacroSecurity.hashPassword("pw1", "salt1"),
                lockSalt = "salt1",
                oneTimeImportToken = ""
            ),
            Macro(
                id = "m2",
                name = "OneTime Token",
                isLocked = true,
                isPassive = false,
                passiveEnabled = true,
                expiresAtEpochMs = 0L,
                lockPasswordHash = MacroSecurity.hashPassword("pw2", "salt2"),
                lockSalt = "salt2",
                oneTimeImportToken = "tok_abc_123"
            )
        )

        for (m in testMacros) {
            assertEquals(MacroSecurity.computeSealKotlin(m), MacroSecurity.computeSeal(m))
            assertEquals(MacroSecurity.computeLegacySealV27Kotlin(m), MacroSecurity.computeLegacySealV27(m))
        }

        val testSet = MacroSet(
            id = "set1",
            name = "Set Pro",
            isLocked = true,
            expiresAtEpochMs = 1_900_000_000_000L,
            lockPasswordHash = MacroSecurity.hashPassword("setpw", "setsalt"),
            lockSalt = "setsalt",
            oneTimeImportToken = "set_tok_9"
        )
        assertEquals(MacroSecurity.computeSetSealKotlin(testSet), MacroSecurity.computeSetSeal(testSet))

        // One-time token seals (macro, bundle, set)
        assertEquals(
            MacroSecurity.computeOneTimeTokenSealKotlin("  tok1  ", " orig1 "),
            MacroSecurity.computeOneTimeTokenSeal("  tok1  ", " orig1 ")
        )
        assertEquals(
            MacroSecurity.computeOneTimeBundleSealKotlin("tok2", 1_777_000_000L, "orig2"),
            MacroSecurity.computeOneTimeBundleSeal("tok2", 1_777_000_000L, "orig2")
        )
        assertEquals(
            MacroSecurity.computeSetOneTimeTokenSealKotlin("tok3", "orig3"),
            MacroSecurity.computeSetOneTimeTokenSeal("tok3", "orig3")
        )

        // Constant-time equals
        assertTrue(WjustNativeBridge.constantTimeEquals("abcdef", "abcdef") == true)
        assertFalse(WjustNativeBridge.constantTimeEquals("abcdef", "abcdeg") == true)
        assertFalse(WjustNativeBridge.constantTimeEquals("abc", "abcd") == true)
    }

    private fun assertThrowsWjm(block: () -> Unit) {
        val err = runCatching(block).exceptionOrNull()
        assertTrue("Expected WjmFormatException, got: $err", err is WjmFormatException)
    }
}
