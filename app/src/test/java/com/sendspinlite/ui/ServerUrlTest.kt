package com.sendspinlite.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerUrlTest {
    @Test fun bareHostUsesSendspinDefaults() {
        assertEquals("ws://10.77.0.1:8927/sendspin", normalizeServerUrl("10.77.0.1"))
        assertEquals("ws://10.77.0.1:9000/sendspin", normalizeServerUrl("10.77.0.1:9000"))
    }

    @Test fun explicitUrlPreservesSchemeAndPath() {
        assertEquals("wss://example.org/custom", normalizeServerUrl("wss://example.org/custom"))
        assertEquals("ws://example.org:8927/sendspin", normalizeServerUrl("ws://example.org:8927"))
    }

    @Test fun rejectsInvalidInput() {
        listOf(
            "", "http://example.org", "ws://", "host:0", "host:65536",
            "host:", "ws://user@host", "ws://host/#fragment", "bad host",
        ).forEach {
            assertNull(it, normalizeServerUrl(it))
        }
    }
}
