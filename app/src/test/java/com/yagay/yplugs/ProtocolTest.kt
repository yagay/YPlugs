package com.yagay.yplugs
import org.junit.Assert.*
import org.junit.Test
class ProtocolTest {
    @Test fun versionStrict() {
        assertTrue(Protocol.supportsVersion(1))
        assertFalse(Protocol.supportsVersion(0))
        assertFalse(Protocol.supportsVersion(2))
    }
    @Test fun idAndPageBounds() {
        assertTrue(Protocol.validId("new-plugin_1"))
        assertFalse(Protocol.validId("../plugin"))
        assertFalse(Protocol.validId("x".repeat(65)))
        assertTrue(Protocol.validPage("Page", "Body", null))
        assertTrue(Protocol.validPage("Page", "", Protocol.ACTION_EXPORT_DIAGNOSTICS))
        assertFalse(Protocol.validPage("Page", "", "shell"))
        assertFalse(Protocol.validPage("Page", "x".repeat(4001), null))
        assertFalse(Protocol.validPage(" ", "", null))
    }
}
