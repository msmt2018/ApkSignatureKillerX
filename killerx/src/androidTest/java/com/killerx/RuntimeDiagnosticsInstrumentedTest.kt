package com.killerx

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RuntimeDiagnosticsInstrumentedTest {

    @Test
    fun nativeRuntimeContractMatchesAndroidProcess() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val snapshot = RuntimeDiagnostics.capture(context)
        val native = snapshot.nativeRuntime

        assertNotNull("kxdiagnostics JNI result must be parsed", native)
        assertFalse(
            "Native contract must not report a parse or consistency error",
            snapshot.errors.containsKey("nativeRuntimeContract"),
        )

        val info = requireNotNull(native)
        assertEquals(1, info.schemaVersion)
        assertTrue(info.status == "ok" || info.status == "partial")
        assertEquals(snapshot.pid.toLong(), info.pid)
        assertEquals(snapshot.uid.toLong(), info.uid)
        assertEquals(snapshot.pageSizeBytes, info.pageSizeBytes)
        assertTrue(info.unameAvailable)
        assertNotNull(info.pageSizeBytes)
        assertTrue(info.compileAbi in Build.SUPPORTED_ABIS.toSet())

        val expectedPointerBits = when (info.compileAbi) {
            "arm64-v8a", "x86_64" -> 64
            "armeabi-v7a", "x86" -> 32
            else -> error("Unexpected test ABI: ${info.compileAbi}")
        }
        assertEquals(expectedPointerBits, info.pointerBits)
    }
}
