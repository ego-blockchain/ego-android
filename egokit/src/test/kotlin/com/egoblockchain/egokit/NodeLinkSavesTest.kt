package com.egoblockchain.egokit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NodeLinkSavesTest {
    private val held = HashMap<String, Any>()
    private val store = object : SaveStore {
        override fun string(key: String) = held[key] as String?
        override fun setString(key: String, value: String) { held[key] = value }
        override fun int(key: String) = held[key] as Int? ?: 0
        override fun keys(): Set<String> = held.keys.toSet()
    }

    private fun saves(address: String, net: String = "testnet") = NodeLinkSaves(store, net, address)

    private fun oldSaves() {
        held["nodelink2.local.testnet.100"] = """{"0":3,"3":2}"""
        held["nodelink2.testnet.100.4"] = "old"
    }

    @Test
    fun eachWalletHasItsOwnProgress() {
        saves("a").setStars(mapOf(0 to 3, 1 to 2), 100)
        saves("a").setBoard("x", 100, 2)
        saves("a").setReached(2)
        assertEquals(mapOf(0 to 3, 1 to 2), saves("a").stars(100))
        assertEquals("x", saves("a").board(100, 2))
        assertEquals(2, saves("a").reached(101))
        assertEquals(emptyMap<Int, Int>(), saves("b").stars(100))
        assertNull(saves("b").board(100, 2))
        assertEquals(0, saves("b").reached(101))
        assertEquals(0, saves("a", "mainnet").reached(101))
    }

    @Test
    fun theFirstWalletAfterTheUpdateKeepsTheOldSaves() {
        oldSaves()
        assertEquals(4, saves("a").reached(101))
        saves("a").setReached(4)
        assertEquals(mapOf(0 to 3, 3 to 2), saves("a").stars(100))
        assertEquals("old", saves("a").board(100, 4))
        assertEquals(0, saves("b").reached(101))
        assertNull(saves("b").board(100, 4))
        saves("a").setBoard("new", 100, 4)
        assertEquals("new", saves("a").board(100, 4))
    }

    @Test
    fun aNewWalletDoesNotTakeTheOldSavesOfOneThatPlayed() {
        oldSaves()
        held["nodelink2.reached.testnet.a"] = "9"
        assertEquals(0, saves("b").reached(101))
        saves("b").setReached(1)
        assertEquals(emptyMap<Int, Int>(), saves("b").stars(100))
        assertEquals(9, saves("a").reached(101))
        assertEquals(mapOf(0 to 3, 3 to 2), saves("a").stars(100))
    }

    @Test
    fun eachWalletHasItsOwnBlockHopBest() {
        held["blockhop.best"] = 300
        assertEquals(300, saves("a").hopBest())
        assertEquals(0, saves("b").hopBest())
        assertEquals(0, saves("a", "mainnet").hopBest())
        saves("b").setHopBest(40)
        saves("a").setHopBest(310)
        assertEquals(310, saves("a").hopBest())
        assertEquals(40, saves("b").hopBest())
    }
}
