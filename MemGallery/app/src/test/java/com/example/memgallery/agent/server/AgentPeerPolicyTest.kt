package com.example.memgallery.agent.server

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentPeerPolicyTest {
    private fun ok(address: String, lan: Boolean) = AgentPeerPolicy.allowed(address, lan)

    @Test fun loopbackAndTailnetAreAlwaysAllowed() {
        for (a in listOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1", "100.64.0.1", "100.127.255.254")) assertTrue(a, ok(a, false))
    }

    @Test fun localNetworkNeedsTheSwitch() {
        for (a in listOf("192.168.1.20", "10.0.0.5", "172.16.0.1", "172.31.255.254", "169.254.3.4", "fe80:0:0:0:1:2:3:4%wlan0", "fd12:0:0:0:0:0:0:1")) {
            assertFalse(a, ok(a, false))
            assertTrue(a, ok(a, true))
        }
    }

    @Test fun otherAddressesAreRefused() {
        for (a in listOf("8.8.8.8", "100.63.0.1", "100.128.0.1", "172.15.0.1", "172.32.0.1", "192.169.0.1", "")) assertFalse(a, ok(a, true))
    }

    @Test fun onlyNumericAddressesCount() {
        for (a in listOf("localhost", "host.example.ts.net", "10.example.com", "192.168.example.com", "fdexample.com", "100.64.example.com", "10.0.0.999")) assertFalse(a, ok(a, true))
    }
}
