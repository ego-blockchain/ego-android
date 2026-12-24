package com.egoblockchain.wallet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.egoblockchain.egokit.ExternalAsset
import com.egoblockchain.egokit.ExternalBalance
import com.egoblockchain.egokit.ExternalBalances
import com.egoblockchain.egokit.ExternalSend
import com.egoblockchain.egokit.ExternalWallet
import com.egoblockchain.egokit.PreparedTransfer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

class ExternalStore(private val model: AppModel) {
    var assets by mutableStateOf<List<ExternalAsset>>(emptyList())
        private set
    var balances by mutableStateOf<Map<String, ExternalBalance>>(emptyMap())
        private set
    var problems by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    private var owner = ""
    private var refreshing = false

    suspend fun refresh() {
        val key = model.walletKey ?: return
        if (owner != key.address) {
            assets = emptyList()
            balances = emptyMap()
            problems = emptyMap()
            owner = key.address
        }
        if (refreshing) return
        refreshing = true
        try {
            if (assets.isEmpty()) {
                try {
                    assets = withContext(Dispatchers.Default) { ExternalWallet.assets(key.seed) }
                } catch (e: Exception) {
                    problems = problems + ("*" to model.message(e))
                    return
                }
            }
            problems = problems - "*"
            val results = coroutineScope {
                assets.map { a -> async { a.id to runCatching { ExternalBalances.balance(a) } } }.awaitAll()
            }
            val b = balances.toMutableMap()
            val p = problems.toMutableMap()
            for ((id, r) in results) {
                r.onSuccess {
                    b[id] = it
                    p.remove(id)
                }.onFailure { p[id] = model.message(it) }
            }
            balances = b
            problems = p
        } finally {
            refreshing = false
        }
    }

    suspend fun prepare(asset: ExternalAsset, to: String, amount: String, destinationTag: Long?): PreparedTransfer {
        val key = model.walletKey ?: throw IllegalStateException("Unlock your wallet first.")
        val native = assets.firstOrNull { it.asset == asset.chain && it.contract == null }
        return ExternalSend.prepare(asset, key.seed, to, amount, balances[asset.id], native?.let { balances[it.id] }, destinationTag)
    }

    fun forget() {
        assets = emptyList()
        balances = emptyMap()
        problems = emptyMap()
        owner = ""
    }
}
