package com.example.nativecore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WjustNativeBridgeTest {

    @Test
    fun nativeBridgeSelfTestAndVersionMatchWhenHostLibraryIsPresent() {
        val requireNative = System.getProperty("wjust.requireNative")?.equals("true", ignoreCase = true) == true
        if (requireNative) {
            assertTrue(
                "Expected Rust host libwjust_core to load, error=${WjustNativeBridge.loadError}",
                WjustNativeBridge.isAvailable
            )
        }
        if (WjustNativeBridge.isAvailable) {
            val ver = WjustNativeBridge.version()
            assertNotNull(ver)
            assertTrue("Unexpected version: $ver", ver!!.startsWith("wjust-core-rust/"))
            assertEquals(WjustNativeBridge.expectedSelfTestChecksum(42, -9), WjustNativeBridge.selfTest(42, -9))
            assertEquals(WjustNativeBridge.expectedSelfTestChecksum(0, 0), WjustNativeBridge.selfTest(0, 0))
            assertEquals(WjustNativeBridge.expectedSelfTestChecksum(Int.MAX_VALUE, 1), WjustNativeBridge.selfTest(Int.MAX_VALUE, 1))
        }
    }
}
