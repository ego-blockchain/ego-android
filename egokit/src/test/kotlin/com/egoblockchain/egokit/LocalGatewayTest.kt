package com.egoblockchain.egokit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalGatewayTest {
    private val pin = "ab".repeat(32)

    @Test
    fun eachNetworkHasItsOwnServiceType() {
        assertEquals("_ego-gateway._tcp", LocalGateway.serviceType(EgoChain.TESTNET))
        assertEquals("_ego-mainnet-gw._tcp", LocalGateway.serviceType(EgoChain.MAINNET))
    }

    @Test
    fun aMainnetNodeIsNotATestnetGateway() {
        assertTrue(LocalGateway.sameNetwork("", EgoChain.TESTNET))
        assertTrue(LocalGateway.sameNetwork("egot1abc", EgoChain.TESTNET))
        assertFalse(LocalGateway.sameNetwork("ego1abc", EgoChain.TESTNET))
        assertTrue(LocalGateway.sameNetwork("ego1abc", EgoChain.MAINNET))
        assertFalse(LocalGateway.sameNetwork("egot1abc", EgoChain.MAINNET))
    }

    @Test
    fun onlyPinnedIpv4GatewaysAreUsed() {
        val txt = mapOf("cert" to pin.uppercase().toByteArray(), "node" to "egot1abc".toByteArray())
        val g = LocalGateway.gateway("192.168.1.20", 9701, txt, EgoChain.TESTNET)
        assertEquals(Gateway("https://192.168.1.20:9701/rpc", pin, "egot1abc"), g)
        assertNull(LocalGateway.gateway("fe80::1", 9701, txt, EgoChain.TESTNET))
        assertNull(LocalGateway.gateway("192.168.1.20", 9701, mapOf("cert" to "short".toByteArray()), EgoChain.TESTNET))
        assertNull(LocalGateway.gateway("192.168.1.20", 9701, txt, EgoChain.MAINNET))
        assertNull(LocalGateway.gateway(null, 9701, txt, EgoChain.TESTNET))
    }
}
