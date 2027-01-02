package com.yagay.yplugs

import com.yagay.common.sdk.plugin.hosted.YHostedBundle
import com.yagay.common.sdk.plugin.hosted.YHostedSdkVersion
import com.yagay.common.sdk.plugin.hosted.YHostedTargetEventLog
import com.yagay.common.sdk.plugin.hosted.YHostedTargetPayload
import com.yagay.common.sdk.plugin.hosted.YHostedTargetSpec
import com.yagay.common.services.hosted.YHostedCapabilityTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostContractTest {
    @Test
    fun sdkVersionCompatibilityMatchesPinnedContract() {
        assertTrue(YHostedSdkVersion.compatible(BuildConfig.YCOMMON_SDK_VERSION, BuildConfig.YCOMMON_SDK_VERSION))
        assertTrue(YHostedSdkVersion.compatible("1.0.0-rc.14", "1.0.0-rc.13"))
        assertFalse(YHostedSdkVersion.compatible("1.0.0-rc.13", "1.0.0-rc.14"))
        assertFalse(YHostedSdkVersion.compatible("2.0.0", "1.0.0"))
    }

    @Test
    fun bundleExtraAllowlistRejectsTraversalAndUnsafePaths() {
        assertTrue(YHostedBundle.validExtra("resources.apk"))
        assertTrue(YHostedBundle.validExtra("assets/config/rules.json"))
        assertTrue(YHostedBundle.validExtra("lib/arm64-v8a/libnative.so"))
        assertFalse(YHostedBundle.validExtra("assets/../secret.txt"))
        assertFalse(YHostedBundle.validExtra("lib/armeabi-v7a/libnative.so"))
        assertFalse(YHostedBundle.validExtra("classes2.dex"))
    }

    @Test
    fun targetPayloadAcceptsValidSpecAndGeneratesBoundedFilename() {
        val spec = YHostedTargetSpec("com.example.target", "com.example.target", "com.example.target.HookEntry")
        val dex = byteArrayOf('d'.code.toByte(), 'e'.code.toByte(), 'x'.code.toByte(), '\n'.code.toByte(), '0'.code.toByte(), '3'.code.toByte(), '5'.code.toByte(), 0)
        val payload = YHostedTargetPayload("yparam", dex, listOf(spec))
        assertTrue(payload.digest().matches(Regex("[0-9a-f]{64}")))
        assertTrue(YHostedTargetPayload.filename("yparam") == "hosted-yparam.dex")
    }

    @Test
    fun targetEventLogBoundsHistoryAndDetectsGaps() {
        val log = YHostedTargetEventLog(2)
        log.record("yparam", "com.example.target", "hook.skipped")
        val second = log.record("ydiag", "android", "activity_create")
        val third = log.record("ydiag", "com.example.target", "webview_load")
        assertEquals(2, log.snapshot().size)
        val fromStart = log.since(0)
        assertTrue(fromStart.gap())
        assertEquals(third.sequence(), fromStart.newest())
        val incremental = log.since(second.sequence())
        assertFalse(incremental.gap())
        assertEquals(1, incremental.entries().size)
    }

    @Test
    fun capabilityBridgeProtocolMatchesPublishedContract() {
        assertEquals("ycommon.capability", YHostedCapabilityTransport.TOPIC)
        assertEquals("ycommon.capability", YHostedCapabilityTransport.SCOPE)
        assertEquals(4L * 1024 * 1024, YHostedCapabilityTransport.CACHE_BYTES)
        assertEquals(64, YHostedCapabilityTransport.CACHE_ENTRIES)
        assertEquals("ydiag:diag.perfetto.done", YHostedCapabilityTransport.doneKey("ydiag", "diag.perfetto"))
    }
}
