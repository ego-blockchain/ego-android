package com.egoblockchain.wallet

import android.content.Context
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import com.egoblockchain.egokit.EgoChain
import com.egoblockchain.egokit.GameChain
import com.egoblockchain.egokit.HopInputs
import com.egoblockchain.egokit.NodeLink
import com.egoblockchain.egokit.Service
import com.egoblockchain.egokit.gameView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

suspend fun AppModel.gameChainView(): GameChain.View? {
    val address = state.value.address
    if (address.isEmpty()) return null
    val v = runCatching { perform { it.gameView(address) } }.getOrNull() ?: return null
    return if (v.on) v else null
}

suspend fun AppModel.gameDay(net: EgoChain): NodeLink.Day {
    gameChainView()?.let { return it.dayInfo }
    return NodeLink.day(net, state.value.address)
}

suspend fun AppModel.gameTop(net: EgoChain): NodeLink.Top {
    gameChainView()?.let { return it.topInfo }
    return NodeLink.top(net)
}

suspend fun AppModel.gameHopTop(net: EgoChain): NodeLink.HopTop {
    gameChainView()?.let { return it.hopTopInfo }
    return NodeLink.hopTop(net, state.value.address)
}

suspend fun AppModel.gameSolve(net: EgoChain, day: Int, level: Int, moves: List<Int>): NodeLink.Solve {
    val v = gameChainView() ?: return NodeLink.solve(net, state.value.address, day, level, moves)
    val board = withContext(Dispatchers.Default) { NodeLink.level(net.key, day, level) }
    if (!NodeLink.replay(board, moves)) throw Service.Failure("Those moves do not connect every node")
    val result = GameChain.solve(v, board, moves, state.value.balance)
    gameClaim(GameChain.nodeLinkBody(day, level, moves))
    return result
}

suspend fun AppModel.gameHopStart(net: EgoChain): NodeLink.HopRun {
    val v = gameChainView() ?: return NodeLink.hopStart(net, state.value.address)
    val block = v.seed ?: throw Service.Failure("The network has no block to start a climb from yet.")
    return GameChain.hopRun(block, net, state.value.address)
}

suspend fun AppModel.gameHopFinish(net: EgoChain, run: String, inputs: HopInputs): NodeLink.HopResult {
    val from = GameChain.heightOfRun(run)
    val seed = GameChain.seedOfRun(run)
    if (from == null || seed == null) return NodeLink.hopFinish(net, state.value.address, run, inputs)
    val v = gameChainView() ?: throw Service.Offline("No connection to the Ego network.")
    val metres = withContext(Dispatchers.Default) { HopInputs.replay(seed, inputs.runs).metres }
    if (metres <= 0) throw Service.Failure("That run climbed nothing.")
    val result = GameChain.hopResult(v, metres, state.value.balance)
    gameClaim(GameChain.hopBody(v.day, from, inputs.packed))
    return result
}

private suspend fun AppModel.gameClaim(body: String) {
    val key = walletKey ?: throw Service.Failure("Unlock your wallet first.")
    val address = key.address
    val info = perform { it.nonce(address) }
    val tx = withContext(Dispatchers.Default) {
        GameChain.claim(key, body, info.next, info.feeUegoc, maxOf(3, info.txVersion))
    }
    perform { it.submit(tx) }
}

class GameStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("game", Context.MODE_PRIVATE)

    fun bool(key: String): Boolean = prefs.getBoolean(key, false)
    fun setBool(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
    fun int(key: String): Int = prefs.getInt(key, 0)
    fun setInt(key: String, value: Int) = prefs.edit().putInt(key, value).apply()
    fun string(key: String): String? = prefs.getString(key, null)
    fun setString(key: String, value: String) = prefs.edit().putString(key, value).apply()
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
