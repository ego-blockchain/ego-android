package com.egoblockchain.egokit

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GatewayDirectoryTest {
    @Before
    fun testnet() {
        EgoNetwork.current = EgoChain.TESTNET
    }

    private fun announce(seedByte: Int, endpoint: String, ts: Long, pin: String = "ab".repeat(32)): GatewayAnnouncement {
        val key = EgoKey(ByteArray(32) { seedByte.toByte() })
        val unsigned = GatewayAnnouncement(endpoint, pin, key.address(EgoChain.TESTNET), ts, Hex.encode(key.publicKey), "")
        return unsigned.copy(sig = Hex.encode(key.sign(unsigned.signingBytes)))
    }

    @Test
    fun onlyPublicEndpointsCount() {
        assertTrue(GatewayAnnouncement.isPublicEndpoint("https://[2001:56a:7d8e:d100::1]:47398/rpc"))
        assertTrue(GatewayAnnouncement.isPublicEndpoint("https://[2607:fb90:1:2:3:4:5:6]:47398/rpc"))
        for (local in listOf("::1", "fe80::1", "fd00::1", "2001:db8::1", "2002::1")) {
            assertFalse(local, GatewayAnnouncement.isPublicEndpoint("https://[$local]:47398/rpc"))
        }
        assertFalse(GatewayAnnouncement.isPublicEndpoint("https://[2001:56a::1]:80/rpc"))
        assertFalse(GatewayAnnouncement.isPublicEndpoint("https://[2001:56A::1]:47398/rpc"))
        assertFalse(GatewayAnnouncement.isPublicEndpoint("https://[2001:56a::1::2]:47398/rpc"))
        assertFalse(GatewayAnnouncement.isPublicEndpoint("https://[2001:56a::1]47398/rpc"))
        assertFalse(GatewayAnnouncement.isPublicEndpoint("https://[2001:56a::1:47398/rpc"))
        assertFalse(GatewayAnnouncement.isPublicEndpoint("https://[2001:56a:1:2:3:4:5:6:7]:47398/rpc"))
        assertTrue(GatewayAnnouncement.isPublicEndpoint("https://8.8.8.8:47398/rpc"))
        for (ip in listOf("10.0.0.1", "127.0.0.1", "192.168.1.2", "172.16.0.1", "100.64.0.1", "169.254.1.1")) {
            assertFalse(ip, GatewayAnnouncement.isPublicEndpoint("https://$ip:47398/rpc"))
        }
        assertFalse(GatewayAnnouncement.isPublicEndpoint("http://8.8.8.8:47398/rpc"))
        assertFalse(GatewayAnnouncement.isPublicEndpoint("https://08.8.8.8:47398/rpc"))
    }

    @Test
    fun cooldownsDoubleUpToSixHours() {
        assertEquals(0L, GatewayDirectory.cooldown(0))
        assertEquals(60L, GatewayDirectory.cooldown(1))
        assertEquals(120L, GatewayDirectory.cooldown(2))
        assertEquals(6L * 3_600, GatewayDirectory.cooldown(10))
        assertEquals(6L * 3_600, GatewayDirectory.cooldown(500))
    }

    @Test
    fun onlySignedAnnouncementsAreKept() = runBlocking {
        val now = 1_800_000_000L
        val good = announce(3, "https://8.8.8.8:47398/rpc", now)
        val forged = good.copy(endpoint = "https://8.8.4.4:47398/rpc")
        val old = announce(4, "https://1.1.1.1:47398/rpc", now - GatewayAnnouncement.MAX_AGE - 1)
        assertTrue(good.isAuthentic(now))
        assertFalse(forged.isAuthentic(now))
        val dir = GatewayDirectory(MemoryGatewayStore(), clock = { now })
        assertEquals(1, dir.merge(listOf(good, forged, old)))
        assertEquals(listOf(good.endpoint), dir.known().map { it.announcement.endpoint })
    }

    @Test
    fun theFirstGatewayThatAnswersIsUsedAndAFailureCoolsItDown() = runBlocking {
        var now = 1_800_000_000L
        val a = announce(5, "https://8.8.8.8:47398/rpc", now)
        val b = announce(6, "https://9.9.9.9:47398/rpc", now - 10)
        val up = mutableSetOf(b.endpoint)
        var bootstraps = 0
        val store = MemoryGatewayStore()
        val dir = GatewayDirectory(
            store,
            probe = { it.endpoint in up },
            fetchBootstrap = { bootstraps++; listOf(a, b) },
            exchange = { emptyList() },
            localProbe = { false },
            clock = { now },
        )
        assertEquals(b.endpoint, dir.client().gateway.endpoint)
        assertEquals(1, bootstraps)
        val known = dir.known()
        assertEquals(b.endpoint, known.first().announcement.endpoint)
        assertEquals(0, known.first { it.announcement.endpoint == a.endpoint }.failures)
        dir.reportFailure()
        up.clear()
        up.add(a.endpoint)
        now += 61
        assertEquals(a.endpoint, dir.client().gateway.endpoint)
        assertEquals(store.load().first().announcement.endpoint, a.endpoint)
        assertNull(store.load().first { it.announcement.endpoint == a.endpoint }.lastFailure)
    }
}
