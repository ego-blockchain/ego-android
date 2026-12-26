package com.egoblockchain.wallet

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import com.egoblockchain.egokit.EgoChain
import com.egoblockchain.egokit.EgoKey
import com.egoblockchain.egokit.EgoNetwork
import com.egoblockchain.egokit.GameChain
import com.egoblockchain.egokit.GameWins
import com.egoblockchain.egokit.GatewayClient
import com.egoblockchain.egokit.GatewayError
import com.egoblockchain.egokit.HopInputs
import com.egoblockchain.egokit.NodeLink
import com.egoblockchain.egokit.SaveStore
import com.egoblockchain.egokit.Service
import com.egoblockchain.egokit.gameView
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Volatile
private var noChainUntil = 0L

private suspend fun AppModel.testnetGameView(address: String): GameChain.View? {
    if (state.value.gatewayHost == null || SystemClock.elapsedRealtime() < noChainUntil) return null
    try {
        return GatewayClient(gateway().gateway, 4).gameView(address)
    } catch (e: CancellationException) {
        throw e
    } catch (e: GatewayError.Rpc) {
        noChainUntil = SystemClock.elapsedRealtime() + if (e.code == AppModel.NOT_HERE) 600_000 else 60_000
    } catch (e: Exception) {
        noChainUntil = SystemClock.elapsedRealtime() + 60_000
    }
    return null
}

suspend fun AppModel.gameChainView(): GameChain.View? {
    val address = state.value.address
    if (address.isEmpty()) return null
    val found = if (EgoNetwork.current == EgoChain.TESTNET) testnetGameView(address) else runCatching { perform { it.gameView(address) } }.getOrNull()
    val v = found ?: return null
    if (!v.on) return null
    val net = EgoNetwork.current.key
    val now = System.currentTimeMillis() / 1000
    gameWins.change { all ->
        val (mine, others) = all.partition { it.net == net && it.address == address }
        others + GameWins.prune(mine, v, now)
    }
    return GameWins.layOver(v, gameWins.of(net, address), state.value.balance)
}

suspend fun AppModel.sendGameWins(all: Boolean = false): Boolean {
    val key = walletKey ?: return false
    val net = EgoNetwork.current
    if (gameWins.of(net.key, key.address).isEmpty() || !gameWinsLock.tryLock()) return false
    try {
        val v = gameChainView() ?: return false
        if (EgoNetwork.current != net || state.value.address != key.address) return false
        val now = System.currentTimeMillis() / 1000
        val mine = gameWins.of(net.key, key.address)
        val me = v.dayInfo.me
        val running = me?.held == true || me?.holdUntil != null || (state.value.balance ?: 0L) < v.dayInfo.minBalanceUegoc
        if (!all && !GameWins.due(mine, running, now)) return false
        val claim = GameWins.nextClaim(mine, now)
        if (claim.isEmpty()) return false
        gameWins.change { GameWins.mark(it, claim, now) }
        try {
            gameClaim(GameWins.body(claim), key)
            return true
        } catch (e: Exception) {
            gameWins.change { GameWins.mark(it, claim, 0) }
            if (e is CancellationException) throw e
            return false
        }
    } finally {
        gameWinsLock.unlock()
    }
}

fun AppModel.sendGameWinsBeforeLeaving() {
    viewModelScope.launch { sendGameWins(all = true) }
}

private fun testnetServer(net: EgoChain) {
    if (net == EgoChain.MAINNET) throw Service.Failure("The Ego network can't be reached right now.")
}

suspend fun AppModel.gameDay(net: EgoChain): NodeLink.Day {
    gameChainView()?.let { return it.dayInfo }
    testnetServer(net)
    return NodeLink.day(net, state.value.address)
}

suspend fun AppModel.gameTop(net: EgoChain): NodeLink.Top {
    gameChainView()?.let { return it.topInfo }
    testnetServer(net)
    return NodeLink.top(net)
}

suspend fun AppModel.gameHopTop(net: EgoChain): NodeLink.HopTop {
    gameChainView()?.let { return it.hopTopInfo }
    testnetServer(net)
    return NodeLink.hopTop(net, state.value.address)
}

suspend fun AppModel.gameSolve(net: EgoChain, day: Int, level: Int, moves: List<Int>): NodeLink.Solve {
    val address = state.value.address
    val v = gameChainView()
        ?: if (net == EgoChain.MAINNET) throw Service.Offline("No connection to the Ego network.") else return NodeLink.solve(net, address, day, level, moves)
    val board = withContext(Dispatchers.Default) { NodeLink.level(net.key, day, level) }
    if (!NodeLink.replay(board, moves)) throw Service.Failure("Those moves do not connect every node")
    val saved = GameChain.solve(v, board, moves, state.value.balance, "saved")
    val win = GameWins.Win(net.key, address, day, level, moves, saved.points, saved.stars, System.currentTimeMillis() / 1000)
    gameWins.change { GameWins.add(win, it) }
    if (sendGameWins()) return GameChain.solve(v, board, moves, state.value.balance)
    viewModelScope.launch {
        delay((GameWins.IDLE_SECONDS + 1) * 1000)
        if (sendGameWins()) refresh()
    }
    return saved
}

suspend fun AppModel.gameHopStart(net: EgoChain): NodeLink.HopRun {
    val v = gameChainView()
    if (v == null) {
        testnetServer(net)
        return NodeLink.hopStart(net, state.value.address)
    }
    val block = v.seed ?: throw Service.Failure("The network has no block to start a climb from yet.")
    return GameChain.hopRun(block, net, state.value.address)
}

suspend fun AppModel.gameHopFinish(net: EgoChain, run: String, inputs: HopInputs): NodeLink.HopResult {
    val from = GameChain.heightOfRun(run)
    val seed = GameChain.seedOfRun(run)
    if (from == null || seed == null) {
        testnetServer(net)
        return NodeLink.hopFinish(net, state.value.address, run, inputs)
    }
    val v = gameChainView() ?: throw Service.Offline("No connection to the Ego network.")
    val metres = withContext(Dispatchers.Default) { HopInputs.replay(seed, inputs.runs).metres }
    if (metres <= 0) throw Service.Failure("That run climbed nothing.")
    val result = GameChain.hopResult(v, metres, state.value.balance)
    gameClaim(GameChain.hopBody(v.day, from, inputs.packed))
    return result
}

private suspend fun AppModel.gameClaim(body: String, given: EgoKey? = null) {
    val key = given ?: walletKey ?: throw Service.Failure("Unlock your wallet first.")
    val address = key.address
    val info = perform { it.nonce(address) }
    val tx = withContext(Dispatchers.Default) {
        GameChain.claim(key, body, info.next, info.feeUegoc, maxOf(3, info.txVersion))
    }
    perform { it.submit(tx) }
}

class GameStore(context: Context) : SaveStore {
    private val prefs = context.applicationContext.getSharedPreferences("game", Context.MODE_PRIVATE)

    fun bool(key: String): Boolean = prefs.getBoolean(key, false)
    fun setBool(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
    override fun keys(): Set<String> = prefs.all.keys
    override fun int(key: String): Int = prefs.getInt(key, 0)
    fun setInt(key: String, value: Int) = prefs.edit().putInt(key, value).apply()
    override fun string(key: String): String? = prefs.getString(key, null)
    override fun setString(key: String, value: String) = prefs.edit().putString(key, value).apply()
}

object Haptics {
    fun tap(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    fun firm(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }

    fun success(view: View) {
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS)
    }

    fun warning(view: View) {
        view.performHapticFeedback(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS)
    }
}
