package com.egoblockchain.wallet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.egoblockchain.egokit.GatewayError
import com.egoblockchain.egokit.Shielded
import com.egoblockchain.egokit.Transactions
import com.egoblockchain.egokit.submitJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ShieldedStore(private val model: AppModel) {
    var notes by mutableStateOf<List<Shielded.Note>>(emptyList())
        private set
    var scanning by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    private var owner = ""

    val balance: Long get() = notes.filter { !it.spent }.sumOf { it.value }

    suspend fun refresh() {
        val key = model.walletKey ?: return
        if (owner != key.address) {
            notes = emptyList()
            owner = key.address
        }
        if (scanning) return
        scanning = true
        try {
            val seed = key.seed
            notes = model.perform { client ->
                val pool = Shielded.pool(client)
                Shielded.scan(seed, pool, client)
            }
            problem = null
        } catch (e: GatewayError.Rpc) {
            problem = if (e.code == AppModel.NOT_HERE) "No gateway can look up shielded notes yet. It needs a gateway running the latest Ego Desktop." else model.message(e)
        } catch (e: Exception) {
            problem = model.message(e)
        } finally {
            scanning = false
        }
    }

    suspend fun shield(amount: Long): List<String> {
        val key = model.walletKey ?: throw IllegalStateException("Unlock your wallet first.")
        val plan = withContext(Dispatchers.Default) { Shielded.planDeposit(key.seed, amount, notes) }
        val info = model.perform { it.nonce(key.address) }
        val hashes = mutableListOf<String>()
        for ((i, note) in plan.notes.withIndex()) {
            val tx = withContext(Dispatchers.Default) {
                Transactions.sign(key, Shielded.poolAddress, note.value, info.next + i, info.feeUegoc, note.memo, "shield", System.currentTimeMillis() / 1000, info.txVersion)
            }
            hashes.add(model.submit(tx))
        }
        model.launch { refresh() }
        return hashes
    }

    suspend fun unshield(spend: List<Shielded.Note>, to: String): Pair<String, Long> {
        val key = model.walletKey ?: throw IllegalStateException("Unlock your wallet first.")
        val seed = key.seed
        return model.perform { client ->
            val pool = Shielded.pool(client)
            val w = withContext(Dispatchers.Default) { Shielded.prove(seed, spend, pool, to) }
            val result = client.submitJson(Shielded.transaction(w))
            result.txHash to (w.amount - w.fee)
        }
    }

    fun forget() {
        notes = emptyList()
        problem = null
        owner = ""
    }
}
