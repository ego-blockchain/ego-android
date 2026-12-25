package com.egoblockchain.wallet.ui

import android.view.View
import com.egoblockchain.egokit.EgoChain
import com.egoblockchain.egokit.NodeLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LateResultTest {
    private val answers = mutableListOf<CompletableDeferred<NodeLink.HopResult>>()
    private var starts = 0
    private var paid = 0
    private var clock = 1L
    private val engine = HopEngine(View(null), CoroutineScope(Dispatchers.Unconfined)).apply {
        starter = { _, _ ->
            starts += 1
            NodeLink.HopRun("run$starts", "$starts", true)
        }
        finisher = { _, _, _, _ -> CompletableDeferred<NodeLink.HopResult>().also { answers.add(it) }.await() }
        onPaid = { paid += 1 }
    }

    private fun play(address: String = "egot1a") = runBlocking {
        engine.play(true, address, EgoChain.TESTNET)
        assertEquals(HopEngine.Phase.PLAYING, engine.phase)
    }

    private fun fall() {
        engine.steer(0.0)
        engine.steer(-5_000.0)
        var steps = 0
        while (engine.phase == HopEngine.Phase.PLAYING && steps < 20_000) {
            clock += 250_000_000L
            engine.step(clock)
            steps += 1
        }
        assertEquals(HopEngine.Phase.OVER, engine.phase)
    }

    private fun result(metres: Int, earned: Long, rank: Int) = NodeLink.HopResult(
        metres, metres, true, NodeLink.Granted(metres * 10_000L, "sent"), null,
        NodeLink.HopRanks(NodeLink.HopPlace(rank, metres)),
        NodeLink.Me("egot1a", null, metres, 0, 0, earned, earned),
    )

    @Test
    fun aLatePayoutIsNotShownOnTheNextRun() {
        play()
        fall()
        play()
        answers[0].complete(result(50, 500_000, 7))
        assertNull(engine.coins)
        assertNull(engine.ranks)
        assertEquals(1, paid)
        assertEquals(500_000L, engine.me?.earned)
        fall()
        assertEquals(HopEngine.Coins.Sending, engine.coins)
        answers[1].complete(result(20, 700_000, 9))
        assertEquals(20, (engine.coins as HopEngine.Coins.Counted).metres)
        assertEquals(9, engine.ranks?.today?.rank)
        assertEquals(700_000L, engine.me?.earned)
        assertEquals(2, paid)
    }

    @Test
    fun aLateErrorIsNotShownOnTheNextRun() {
        play()
        fall()
        play()
        answers[0].completeExceptionally(IllegalStateException("late"))
        assertNull(engine.coins)
        fall()
        answers[1].completeExceptionally(IllegalStateException("own"))
        assertEquals(HopEngine.Coins.Failed("own"), engine.coins)
        assertEquals(0, paid)
    }

    @Test
    fun aPayoutAfterTheNextResultChangesNothingOnScreen() {
        play()
        fall()
        play()
        fall()
        answers[1].complete(result(20, 700_000, 9))
        val shown = engine.coins
        answers[0].complete(result(50, 500_000, 7))
        assertEquals(shown, engine.coins)
        assertEquals(9, engine.ranks?.today?.rank)
        assertEquals(700_000L, engine.me?.earned)
        assertEquals(2, paid)
    }

    @Test
    fun startingOverFromPauseSendsTheOldRunWithoutShowingIt() {
        play()
        engine.pause()
        play()
        assertEquals(1, answers.size)
        answers[0].complete(result(50, 500_000, 7))
        assertNull(engine.coins)
        assertEquals(1, paid)
    }

    @Test
    fun anotherWalletOrNetworkStartsWithoutTheLastTotal() {
        play("egot1a")
        fall()
        answers[0].complete(result(50, 500_000, 7))
        assertEquals(500_000L, engine.me?.earned)
        play("egot1a")
        assertEquals(500_000L, engine.me?.earned)
        engine.pause()
        play("egot1b")
        assertNull(engine.me)
        answers[1].complete(result(60, 900_000, 7))
        assertNull(engine.me)
        engine.showFor(EgoChain.MAINNET, "egot1b")
        fall()
        answers[2].complete(result(70, 950_000, 7))
        assertNull(engine.me)
    }

    @Test
    fun aLateTotalOfAnotherWalletIsNotShown() {
        play("egot1a")
        fall()
        play("egot1b")
        answers[0].complete(result(50, 500_000, 7))
        assertNull(engine.me)
        assertTrue(engine.coins == null && paid == 1)
    }
}
