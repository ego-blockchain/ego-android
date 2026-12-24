package com.egoblockchain.wallet

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.egoblockchain.egokit.EgoAddress
import com.egoblockchain.egokit.EgoChain
import com.egoblockchain.egokit.EgoKey
import com.egoblockchain.egokit.EgoNetwork
import com.egoblockchain.egokit.FileGatewayStore
import com.egoblockchain.egokit.GatewayClient
import com.egoblockchain.egokit.GatewayDirectory
import com.egoblockchain.egokit.GatewayError
import com.egoblockchain.egokit.HistoryItem
import com.egoblockchain.egokit.RecoveryInput
import com.egoblockchain.egokit.Transactions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class AppModel(app: Application) : AndroidViewModel(app) {
    enum class Phase { LOADING, ONBOARDING, READY }

    data class State(
        val phase: Phase = Phase.LOADING,
        val network: EgoChain = EgoChain.TESTNET,
        val address: String = "",
        val balance: Long? = null,
        val height: Long? = null,
        val history: List<HistoryItem> = emptyList(),
        val refreshing: Boolean = false,
        val error: String? = null,
        val gatewayHost: String? = null,
    )

    sealed class SendOutcome {
        data class Sent(val hash: String) : SendOutcome()
        data class Failed(val message: String) : SendOutcome()
    }

    private val prefs = app.getSharedPreferences("ego", Context.MODE_PRIVATE)
    private val vault = SeedVault(app)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var key: EgoKey? = null
    private lateinit var directory: GatewayDirectory
    private var refreshJob: Job? = null

    init {
        val chain = EgoChain.of(prefs.getString("ego.network", null)) ?: EgoNetwork.defaultChain()
        useNetwork(chain)
        watchNetwork(app)
        viewModelScope.launch {
            val seed = withContext(Dispatchers.IO) { runCatching { vault.load() }.getOrNull() }
            if (seed == null) {
                _state.update { it.copy(phase = Phase.ONBOARDING) }
            } else {
                open(withContext(Dispatchers.Default) { EgoKey(seed) })
            }
        }
    }

    private fun useNetwork(chain: EgoChain) {
        EgoNetwork.current = chain
        val base = getApplication<Application>().filesDir
        val dir = if (chain == EgoChain.MAINNET) File(base, "Mainnet") else base
        directory = GatewayDirectory(FileGatewayStore(File(dir, "gateways.json")))
        _state.update { it.copy(network = chain, address = key?.address ?: "", balance = null, height = null, history = emptyList()) }
    }

    private fun watchNetwork(app: Application) {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    viewModelScope.launch { directory.networkChanged() }
                }
            })
        }
    }

    private fun open(k: EgoKey) {
        key = k
        _state.update { it.copy(phase = Phase.READY, address = k.address, error = null) }
        refresh()
    }

    fun newPhrase(): Pair<ByteArray, List<String>> {
        val k = EgoKey.generate()
        return k.seed to k.phrase
    }

    fun finishSetup(seed: ByteArray) {
        viewModelScope.launch {
            val k = withContext(Dispatchers.Default) { EgoKey(seed) }
            withContext(Dispatchers.IO) { vault.save(seed) }
            open(k)
        }
    }

    fun restore(text: String): String? = when (val r = RecoveryInput.seed(text)) {
        is RecoveryInput.Result.Seed -> {
            finishSetup(r.seed)
            null
        }
        is RecoveryInput.Result.UnknownWord -> "\"${r.word}\" isn't one of the recovery words. Check the spelling."
        RecoveryInput.Result.InvalidPhrase -> "These words don't form a valid phrase. Check the order and spelling."
        RecoveryInput.Result.InvalidSeed -> "A raw seed is 64 characters, 0 to 9 and a to f. Check it against Ego Desktop."
    }

    fun revealPhrase(): List<String> = key?.phrase ?: emptyList()

    fun setNetwork(chain: EgoChain) {
        if (chain == _state.value.network) return
        prefs.edit().putString("ego.network", chain.key).apply()
        useNetwork(chain)
        refresh()
    }

    fun deleteWallet() {
        refreshJob?.cancel()
        vault.delete()
        key = null
        _state.value = State(phase = Phase.ONBOARDING, network = EgoNetwork.current)
    }

    private suspend fun <T> perform(work: suspend (GatewayClient) -> T): T {
        val client = directory.client()
        _state.update { it.copy(gatewayHost = hostOf(client.gateway.endpoint)) }
        return try {
            work(client)
        } catch (e: GatewayError.Rpc) {
            throw e
        } catch (e: Exception) {
            directory.reportFailure()
            val next = directory.client()
            _state.update { it.copy(gatewayHost = hostOf(next.gateway.endpoint)) }
            work(next)
        }
    }

    private fun hostOf(endpoint: String) = endpoint.removePrefix("https://").substringBefore("/")

    fun refresh() {
        val k = key ?: return
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            _state.update { it.copy(refreshing = true) }
            val address = k.address
            try {
                val balance = perform { it.balance(address) }
                _state.update { it.copy(balance = balance.uegoc, height = balance.height, error = null) }
                val history = runCatching { perform { it.history(address, 50) } }.getOrNull()
                if (history != null) _state.update { it.copy(history = history.distinctBy { h -> h.hash }.sortedByDescending { h -> h.timestamp }) }
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: "Couldn't reach the Ego network.") }
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    fun isAddress(text: String) = EgoAddress.isValid(text.trim())

    suspend fun networkFee(): Long? = runCatching {
        val k = key ?: return null
        perform { it.nonce(k.address) }.feeUegoc
    }.getOrNull()

    suspend fun send(to: String, amount: Long, memo: String): SendOutcome {
        val k = key ?: return SendOutcome.Failed("Unlock your wallet first.")
        return try {
            val info = perform { it.nonce(k.address) }
            val balance = _state.value.balance
            if (balance != null && amount + info.feeUegoc > balance) {
                return SendOutcome.Failed("Not enough EGOC for this amount and the network fee.")
            }
            val tx = withContext(Dispatchers.Default) {
                Transactions.transfer(k, to.trim(), amount, info.next, info.feeUegoc, memo.trim(), version = info.txVersion)
            }
            val hash = perform { it.submit(tx) }.txHash
            refresh()
            SendOutcome.Sent(hash)
        } catch (e: Exception) {
            SendOutcome.Failed(e.message ?: "The payment wasn't sent.")
        }
    }
}
