package com.egoblockchain.egokit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class ExternalAsset(
    val asset: String,
    val name: String,
    val chain: String,
    val address: String,
    val addressType: String,
    val explorerPrefix: String,
    val contract: String?,
    val decimals: Int,
) {
    val id: String get() = asset
    val explorerUrl: String get() = explorerPrefix + address
    val networkLabel: String get() = if (contract == null) name else "$name on ${chainNames[chain] ?: chain}"

    companion object {
        private val chainNames = mapOf("ETH" to "Ethereum", "BNB" to "BNB Chain")
        private val networks = mapOf(
            "BTC" to "Bitcoin", "ETH" to "Ethereum", "BNB" to "BNB Chain (BEP-20)", "SOL" to "Solana", "ADA" to "Cardano",
            "XRP" to "the XRP Ledger", "TRX" to "Tron", "LTC" to "Litecoin", "DOGE" to "Dogecoin",
        )
        val decimalsByChain = mapOf("BTC" to 8, "LTC" to 8, "DOGE" to 8, "ETH" to 18, "BNB" to 18, "SOL" to 9, "ADA" to 6, "XRP" to 6, "TRX" to 6)

        fun networkName(chain: String): String = networks[chain] ?: chain
    }
}

class ExternalWalletError(message: String) : Exception(message)

object ExternalWallet {
    @Serializable
    data class Derived(
        val chain: String,
        val symbol: String,
        val address: String,
        @SerialName("address_type") val addressType: String = "",
        @SerialName("explorer_prefix") val explorerPrefix: String = "",
    )

    fun assets(seed: ByteArray): List<ExternalAsset> = assets(derive(seed))

    fun assets(derived: List<Derived>): List<ExternalAsset> {
        val list = derived.map {
            ExternalAsset(it.symbol, it.chain, it.symbol, it.address, it.addressType, it.explorerPrefix, null, ExternalAsset.decimalsByChain[it.symbol] ?: 8)
        }.toMutableList()
        derived.firstOrNull { it.symbol == "ETH" }?.let { eth ->
            listOf("USDT" to "0xdAC17F958D2ee523a2206206994597C13D831ec7", "USDC" to "0xA0b86991c6218b36c1d19D4a2e9Eb0cE3606eB48").forEach { (asset, contract) ->
                list.add(ExternalAsset(asset, asset, "ETH", eth.address, "ERC-20", eth.explorerPrefix, contract, 6))
            }
        }
        return list
    }

    fun derive(seed: ByteArray): List<Derived> {
        val text = WalletCore.addresses(seed)
        runCatching { return egoJson.decodeFromString(ListSerializer(Derived.serializer()), text) }
        val why = runCatching { (egoJson.parseToJsonElement(text) as? JsonObject)?.str("error") }.getOrNull()
        throw ExternalWalletError("Couldn't work out your other addresses: ${why ?: "no answer"}")
    }
}

data class ExternalBalance(val units: String, val decimals: Int) {
    val isZero: Boolean get() = units.all { it == '0' }

    fun formatted(maxDecimals: Int = 6): String = BigUnits.format(units, decimals, maxDecimals)
}

object BigUnits {
    fun decimalFromHex(hex: String): String? {
        var digits = hex.lowercase()
        if (digits.startsWith("0x")) digits = digits.drop(2)
        if (digits.isEmpty()) return "0"
        val result = mutableListOf(0)
        for (c in digits) {
            val nibble = Character.digit(c, 16)
            if (nibble < 0) return null
            var carry = nibble
            for (i in result.indices) {
                val v = result[i] * 16 + carry
                result[i] = v % 10
                carry = v / 10
            }
            while (carry > 0) {
                result.add(carry % 10)
                carry /= 10
            }
        }
        while (result.size > 1 && result.last() == 0) result.removeAt(result.size - 1)
        return result.reversed().joinToString("")
    }

    fun format(units: String, decimals: Int, maxDecimals: Int): String {
        var digits = units.dropWhile { it == '0' }.ifEmpty { "0" }
        if (digits.length <= decimals) digits = "0".repeat(decimals - digits.length + 1) + digits
        val split = digits.length - decimals
        val whole = digits.substring(0, split)
        var fraction = digits.substring(split).take(maxDecimals).trimEnd('0')
        while (fraction.length < minOf(2, maxDecimals)) fraction += "0"
        return if (fraction.isEmpty()) whole else "$whole.$fraction"
    }

    fun compare(a: String, b: String): Int {
        val x = a.dropWhile { it == '0' }
        val y = b.dropWhile { it == '0' }
        if (x.length != y.length) return x.length.compareTo(y.length)
        return x.compareTo(y).coerceIn(-1, 1)
    }

    fun add(a: String, b: String): String {
        val x = a.reversed()
        val y = b.reversed()
        val out = StringBuilder()
        var carry = 0
        for (i in 0 until maxOf(x.length, y.length)) {
            val d = (if (i < x.length) x[i] - '0' else 0) + (if (i < y.length) y[i] - '0' else 0) + carry
            out.append('0' + d % 10)
            carry = d / 10
        }
        if (carry > 0) out.append('0' + carry)
        return out.reverse().toString().dropWhile { it == '0' }.ifEmpty { "0" }
    }
}

internal fun JsonElement?.num(): Long? = (this as? JsonPrimitive)?.let { p -> p.longOrNull ?: p.doubleOrNull?.toLong() }

internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

object ExternalBalances {
    val evmNodes = mapOf(
        "ETH" to listOf("https://eth.llamarpc.com", "https://ethereum-rpc.publicnode.com", "https://eth.drpc.org"),
        "BNB" to listOf("https://bsc-dataseed.binance.org", "https://bsc-rpc.publicnode.com", "https://bsc.drpc.org"),
    )

    private val client by lazy { Http.shared.newBuilder().callTimeout(15, TimeUnit.SECONDS).build() }

    suspend fun fetch(url: String, body: String? = null, contentType: String = "application/json", allowAnyStatus: Boolean = false): Pair<Int, String> {
        val b = Request.Builder().url(url)
        if (body != null) b.post(body.toRequestBody(contentType.toMediaType()))
        val response = try {
            client.newCall(b.build()).await()
        } catch (e: Exception) {
            throw GatewayError.Unreachable("The ${hostOf(url)} service didn't answer.")
        }
        response.use { r ->
            val text = r.body?.string() ?: ""
            if (!allowAnyStatus && r.code !in 200..299 && r.code != 404) throw GatewayError.Unreachable("The ${hostOf(url)} service didn't answer.")
            return r.code to text
        }
    }

    private fun hostOf(url: String) = url.substringAfter("://").substringBefore('/')

    suspend fun getJson(url: String): JsonElement = parse(fetch(url).second)

    suspend fun postJson(url: String, body: JsonElement): JsonElement = parse(fetch(url, body.toString()).second)

    private fun parse(text: String): JsonElement = runCatching { egoJson.parseToJsonElement(text) }.getOrElse { throw GatewayError.BadResponse() }

    suspend fun balance(asset: ExternalAsset): ExternalBalance {
        val units: String = when (asset.chain) {
            "ETH", "BNB" -> {
                val contract = asset.contract
                if (contract != null) {
                    val data = "0x70a08231" + "0".repeat(24) + asset.address.drop(2).lowercase()
                    evmHex(asset.chain, "eth_call", buildJsonArray { addJsonObject { put("to", contract); put("data", data) }; add("latest") })
                } else {
                    evmHex(asset.chain, "eth_getBalance", buildJsonArray { add(asset.address); add("latest") })
                }
            }
            "BTC" -> {
                val stats = (getJson("https://blockstream.info/api/address/${asset.address}") as? JsonObject)?.get("chain_stats") as? JsonObject
                val funded = stats?.get("funded_txo_sum").num() ?: 0
                val spent = stats?.get("spent_txo_sum").num() ?: 0
                (if (funded >= spent) funded - spent else 0).toString()
            }
            "LTC", "DOGE" -> {
                val json = getJson("https://api.blockcypher.com/v1/${asset.chain.lowercase()}/main/addrs/${asset.address}/balance") as? JsonObject
                (json?.get("balance").num() ?: 0).toString()
            }
            "SOL" -> {
                val json = postJson("https://api.mainnet-beta.solana.com", rpc("getBalance", buildJsonArray { add(asset.address) })) as? JsonObject
                ((json?.get("result") as? JsonObject)?.get("value").num() ?: 0).toString()
            }
            "XRP" -> {
                val json = postJson("https://xrplcluster.com", buildJsonObject {
                    put("method", "account_info")
                    putJsonArray("params") { addJsonObject { put("account", asset.address); put("ledger_index", "validated") } }
                }) as? JsonObject
                val result = json?.get("result") as? JsonObject
                if (result?.get("error").text() == "actNotFound") "0" else ((result?.get("account_data") as? JsonObject)?.get("Balance").text() ?: "0")
            }
            "TRX" -> {
                val json = getJson("https://api.trongrid.io/v1/accounts/${asset.address}") as? JsonObject
                val first = (json?.get("data") as? JsonArray)?.firstOrNull() as? JsonObject
                (first?.get("balance").num() ?: 0).toString()
            }
            "ADA" -> {
                val list = postJson("https://api.koios.rest/api/v1/address_info", buildJsonObject { putJsonArray("_addresses") { add(asset.address) } }) as? JsonArray
                ((list?.firstOrNull() as? JsonObject)?.get("balance").text()) ?: "0"
            }
            else -> throw GatewayError.BadResponse()
        }
        if (!units.all { it.isDigit() }) throw GatewayError.BadResponse()
        return ExternalBalance(units, asset.decimals)
    }

    fun rpc(method: String, params: JsonElement): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", 1)
        put("method", method)
        put("params", params)
    }

    suspend fun evmHex(chain: String, method: String, params: JsonElement): String {
        var last: Exception = GatewayError.BadResponse()
        for (node in evmNodes[chain].orEmpty()) {
            try {
                val json = postJson(node, rpc(method, params)) as? JsonObject
                val hex = json?.get("result").text()
                val units = hex?.let { BigUnits.decimalFromHex(it) }
                if (units != null) return units
            } catch (e: Exception) {
                last = e
            }
        }
        throw last
    }
}

data class PreparedTransfer(
    val asset: ExternalAsset,
    val to: String,
    val raw: String,
    val hash: String,
    val amountUnits: String,
    val feeUnits: String,
    val feeDecimals: Int,
    val feeSymbol: String,
) {
    val amountText: String get() = BigUnits.format(amountUnits, asset.decimals, asset.decimals)
    val feeText: String get() = BigUnits.format(feeUnits, feeDecimals, 8)
}

class ExternalSendError(message: String) : Exception(message) {
    companion object {
        fun notYet(asset: String) = ExternalSendError("Sending $asset from the phone isn't ready yet. For now, send it from Ego Desktop.")
        fun badAddress(network: String) = ExternalSendError("That isn't a $network address.")
        fun insufficient(what: String) = ExternalSendError(what)
        fun signing(why: String) = ExternalSendError(why)
        fun rejected(why: String) = ExternalSendError("The network refused the transaction: $why")
    }
}

object ExternalSend {
    private val sendable = setOf("ETH", "BNB", "BTC", "LTC", "DOGE", "SOL", "XRP", "TRX", "ADA")
    private val esplora = mapOf("BTC" to "https://blockstream.info/api", "LTC" to "https://litecoinspace.org/api")
    private const val SOLANA_NODE = "https://api.mainnet-beta.solana.com"
    private const val XRP_NODE = "https://xrplcluster.com"

    fun canSend(asset: ExternalAsset): Boolean = asset.chain in sendable

    fun isValidAddress(text: String, asset: ExternalAsset): Boolean {
        val t = text.trim()
        return when (asset.chain) {
            "ETH", "BNB" -> t.length == 42 && t.startsWith("0x") && t.drop(2).all { Character.digit(it, 16) >= 0 }
            "BTC" -> t.length in 25..90 && (t.lowercase().startsWith("bc1") || t.startsWith("1") || t.startsWith("3"))
            "LTC" -> t.length in 25..90 && (t.lowercase().startsWith("ltc1") || t.startsWith("L") || t.startsWith("M") || t.startsWith("3"))
            "DOGE" -> t.length in 25..36 && (t.startsWith("D") || t.startsWith("A") || t.startsWith("9"))
            "SOL" -> t.length in 32..44 && t.all { it.isLetterOrDigit() }
            "XRP" -> t.length in 25..35 && t.startsWith("r")
            "TRX" -> t.length == 34 && t.startsWith("T")
            "ADA" -> t.length > 50 && t.startsWith("addr1")
            else -> t.isNotEmpty()
        }
    }

    fun explorerTxUrl(asset: ExternalAsset, hash: String): String? = mapOf(
        "ETH" to "https://etherscan.io/tx/", "BNB" to "https://bscscan.com/tx/",
        "BTC" to "https://blockstream.info/tx/", "LTC" to "https://litecoinspace.org/tx/",
        "DOGE" to "https://dogechain.info/tx/", "SOL" to "https://solscan.io/tx/", "XRP" to "https://xrpscan.com/tx/",
        "TRX" to "https://tronscan.org/#/transaction/", "ADA" to "https://cardanoscan.io/transaction/",
    )[asset.chain]?.let { it + hash }

    fun feeNote(asset: ExternalAsset): String? =
        if (asset.chain == "TRX") "Free if you have bandwidth left today, otherwise up to about 0.27 TRX." else null

    suspend fun prepare(
        asset: ExternalAsset, seed: ByteArray, to: String, amount: String,
        balance: ExternalBalance?, nativeBalance: ExternalBalance?, destinationTag: Long? = null,
    ): PreparedTransfer {
        if (!canSend(asset)) throw ExternalSendError.notYet(asset.asset)
        val recipient = to.trim()
        if (!isValidAddress(recipient, asset)) throw ExternalSendError.badAddress(ExternalAsset.networkName(asset.chain))
        esplora[asset.chain]?.let { return prepareUtxo(asset, it, seed, recipient, amount.trim(), balance) }
        if (asset.chain in setOf("DOGE", "SOL", "XRP", "TRX", "ADA")) return prepareOther(asset, seed, recipient, amount.trim(), balance, destinationTag)
        val nonce = ExternalBalances.evmHex(asset.chain, "eth_getTransactionCount", buildJsonArray { add(asset.address); add("pending") })
        val gasPrice = ExternalBalances.evmHex(asset.chain, "eth_gasPrice", JsonArray(emptyList()))
        val request = buildJsonObject {
            put("chain", asset.chain)
            put("nonce", nonce.toLongOrNull() ?: 0)
            put("gas_price", gasPrice)
            put("to", recipient)
            put("amount", amount.trim())
            put("decimals", asset.decimals)
            asset.contract?.let { put("contract", it) }
        }
        val signed = sign(WalletCore.signEvm(seed, request.toString()))
        val prepared = PreparedTransfer(asset, recipient, signed.raw, signed.hash, signed.amountUnits, signed.fee, 18, if (asset.contract == null) asset.asset else asset.chain)
        checkFunds(prepared, balance, nativeBalance)
        return prepared
    }

    fun checkFunds(p: PreparedTransfer, balance: ExternalBalance?, nativeBalance: ExternalBalance?) {
        if (p.asset.contract == null) {
            if (balance != null && BigUnits.compare(BigUnits.add(p.amountUnits, p.feeUnits), balance.units) > 0) {
                throw ExternalSendError.insufficient("That's more than your ${p.asset.asset} after the network fee of ${BigUnits.format(p.feeUnits, p.feeDecimals, 8)} ${p.feeSymbol}.")
            }
        } else {
            if (balance != null && BigUnits.compare(p.amountUnits, balance.units) > 0) {
                throw ExternalSendError.insufficient("You have ${balance.formatted()} ${p.asset.asset}.")
            }
            if (nativeBalance != null && BigUnits.compare(p.feeUnits, nativeBalance.units) > 0) {
                throw ExternalSendError.insufficient(
                    "Sending ${p.asset.asset} costs a network fee of about ${BigUnits.format(p.feeUnits, 18, 8)} ${p.feeSymbol}, and you have ${nativeBalance.formatted(8)} ${p.feeSymbol}.",
                )
            }
        }
    }

    private suspend fun prepareUtxo(asset: ExternalAsset, base: String, seed: ByteArray, to: String, amount: String, balance: ExternalBalance?): PreparedTransfer {
        val list = ExternalBalances.getJson("$base/address/${asset.address}/utxo") as? JsonArray
        val coins = list.orEmpty().mapNotNull { c ->
            val o = c as? JsonObject ?: return@mapNotNull null
            val txid = o["txid"].text() ?: return@mapNotNull null
            val vout = o["vout"].num() ?: return@mapNotNull null
            val value = o["value"].num() ?: return@mapNotNull null
            buildJsonObject { put("txid", txid); put("vout", vout); put("value", value) }
        }
        if (coins.isEmpty()) throw ExternalSendError.insufficient("This address has no ${asset.asset} to send yet.")
        val rate = feeRate(base)
        val request = buildJsonObject {
            put("chain", asset.chain)
            put("to", to)
            put("amount", amount)
            put("fee_rate", rate)
            put("utxos", JsonArray(coins))
        }
        val signed = sign(WalletCore.signUtxo(seed, request.toString()))
        val prepared = PreparedTransfer(asset, to, signed.raw, signed.hash, signed.amountUnits, signed.fee, 8, asset.asset)
        checkFunds(prepared, balance, balance)
        return prepared
    }

    private suspend fun prepareOther(asset: ExternalAsset, seed: ByteArray, to: String, amount: String, balance: ExternalBalance?, destinationTag: Long?): PreparedTransfer {
        val fields = mutableMapOf<String, JsonElement>("chain" to JsonPrimitive(asset.chain), "to" to JsonPrimitive(to), "amount" to JsonPrimitive(amount))
        var utxo = false
        when (asset.chain) {
            "DOGE" -> {
                val json = ExternalBalances.getJson("https://api.blockcypher.com/v1/doge/main/addrs/${asset.address}?unspentOnly=true&limit=200") as? JsonObject
                val refs = (json?.get("txrefs") as? JsonArray).orEmpty() + (json?.get("unconfirmed_txrefs") as? JsonArray).orEmpty()
                val coins = refs.mapNotNull { r ->
                    val o = r as? JsonObject ?: return@mapNotNull null
                    if ((o["spent"] as? JsonPrimitive)?.booleanOrNull == true) return@mapNotNull null
                    val txid = o["tx_hash"].text() ?: return@mapNotNull null
                    val vout = o["tx_output_n"].num() ?: return@mapNotNull null
                    val value = o["value"].num() ?: return@mapNotNull null
                    buildJsonObject { put("txid", txid); put("vout", vout); put("value", value) }
                }
                if (coins.isEmpty()) throw ExternalSendError.insufficient("This address has no DOGE to send yet.")
                fields["utxos"] = JsonArray(coins)
                fields["fee_rate"] = JsonPrimitive(1)
                utxo = true
            }
            "SOL" -> {
                val json = ExternalBalances.postJson(SOLANA_NODE, ExternalBalances.rpc("getLatestBlockhash", buildJsonArray { addJsonObject { put("commitment", "finalized") } })) as? JsonObject
                val hash = ((json?.get("result") as? JsonObject)?.get("value") as? JsonObject)?.get("blockhash").text()
                    ?: throw ExternalSendError.rejected("Solana didn't give a recent blockhash.")
                fields["recent_blockhash"] = JsonPrimitive(hash)
            }
            "XRP" -> {
                val json = ExternalBalances.postJson(XRP_NODE, buildJsonObject {
                    put("method", "account_info")
                    putJsonArray("params") { addJsonObject { put("account", asset.address); put("ledger_index", "current") } }
                }) as? JsonObject
                val result = json?.get("result") as? JsonObject
                val account = result?.get("account_data") as? JsonObject
                val sequence = account?.get("Sequence").num()
                val ledger = result?.get("ledger_current_index").num()
                if (sequence == null || ledger == null) throw ExternalSendError.insufficient("This XRP address hasn't been funded yet, so it can't send.")
                fields["sequence"] = JsonPrimitive(sequence)
                fields["last_ledger"] = JsonPrimitive(ledger + 20)
                destinationTag?.let { fields["destination_tag"] = JsonPrimitive(it) }
            }
            "TRX" -> {
                val json = ExternalBalances.postJson("https://api.trongrid.io/wallet/getnowblock", JsonObject(emptyMap())) as? JsonObject
                val header = (json?.get("block_header") as? JsonObject)?.get("raw_data") as? JsonObject
                val id = json?.get("blockID").text()
                val number = header?.get("number").num()
                val time = header?.get("timestamp").num()
                if (id == null || number == null || time == null) throw ExternalSendError.rejected("Tron didn't give a recent block.")
                fields["block_number"] = JsonPrimitive(number)
                fields["block_id"] = JsonPrimitive(id)
                fields["block_time"] = JsonPrimitive(time)
                fields["now_ms"] = JsonPrimitive(System.currentTimeMillis())
            }
            else -> {
                val tip = ExternalBalances.getJson("https://api.koios.rest/api/v1/tip") as? JsonArray
                val slot = (tip?.firstOrNull() as? JsonObject)?.get("abs_slot").num() ?: throw ExternalSendError.rejected("Cardano didn't give the current slot.")
                val list = ExternalBalances.postJson("https://api.koios.rest/api/v1/address_utxos", buildJsonObject { putJsonArray("_addresses") { add(asset.address) } }) as? JsonArray
                val coins = list.orEmpty().mapNotNull { u ->
                    val o = u as? JsonObject ?: return@mapNotNull null
                    if ((o["asset_list"] as? JsonArray)?.isNotEmpty() == true) return@mapNotNull null
                    val hash = o["tx_hash"].text() ?: return@mapNotNull null
                    val index = o["tx_index"].num() ?: return@mapNotNull null
                    val value = o["value"].text()?.toLongOrNull() ?: return@mapNotNull null
                    buildJsonObject { put("tx_hash", hash); put("tx_index", index); put("value", value) }
                }
                if (coins.isEmpty()) throw ExternalSendError.insufficient("This address has no ADA it can send yet.")
                fields["utxos"] = JsonArray(coins)
                fields["ttl"] = JsonPrimitive(slot + 7_200)
            }
        }
        val request = JsonObject(fields).toString()
        val signed = sign(if (utxo) WalletCore.signUtxo(seed, request) else WalletCore.signTransfer(seed, request))
        val prepared = PreparedTransfer(asset, to, signed.raw, signed.hash, signed.amountUnits, signed.fee, asset.decimals, asset.asset)
        checkFunds(prepared, balance, balance)
        return prepared
    }

    private suspend fun feeRate(base: String): Long {
        val rate: Double? = if (base.contains("litecoinspace")) {
            ((ExternalBalances.getJson("$base/v1/fees/recommended") as? JsonObject)?.get("halfHourFee") as? JsonPrimitive)?.doubleOrNull
        } else {
            val e = ExternalBalances.getJson("$base/fee-estimates") as? JsonObject
            ((e?.get("6") ?: e?.get("3") ?: e?.get("2")) as? JsonPrimitive)?.doubleOrNull
        }
        return maxOf(2L, Math.ceil(rate ?: 10.0).toLong())
    }

    suspend fun broadcast(p: PreparedTransfer): String {
        when (p.asset.chain) {
            "DOGE" -> {
                val json = ExternalBalances.postJson("https://api.blockcypher.com/v1/doge/main/txs/push", buildJsonObject { put("tx", p.raw) }) as? JsonObject
                (json?.get("tx") as? JsonObject)?.get("hash").text()?.let { return it }
                throw ExternalSendError.rejected(json?.get("error").text() ?: "no answer")
            }
            "SOL" -> {
                val json = ExternalBalances.postJson(SOLANA_NODE, ExternalBalances.rpc("sendTransaction", buildJsonArray { add(p.raw); addJsonObject { put("encoding", "base64") } })) as? JsonObject
                json?.get("result").text()?.let { return it }
                throw ExternalSendError.rejected((json?.get("error") as? JsonObject)?.get("message").text() ?: "no answer")
            }
            "XRP" -> {
                val json = ExternalBalances.postJson(XRP_NODE, buildJsonObject {
                    put("method", "submit")
                    putJsonArray("params") { addJsonObject { put("tx_blob", p.raw) } }
                }) as? JsonObject
                val result = json?.get("result") as? JsonObject
                val engine = result?.get("engine_result").text() ?: ""
                if (engine == "tesSUCCESS" || engine == "terQUEUED") return p.hash
                throw ExternalSendError.rejected(result?.get("engine_result_message").text() ?: engine)
            }
            "TRX" -> {
                val json = ExternalBalances.postJson("https://api.trongrid.io/wallet/broadcasthex", buildJsonObject { put("transaction", p.raw) }) as? JsonObject
                if ((json?.get("result") as? JsonPrimitive)?.booleanOrNull == true) return json["txid"].text() ?: p.hash
                val message = json?.get("message").text() ?: json?.get("code").text() ?: "no answer"
                throw ExternalSendError.rejected(Hex.decode(message)?.let { runCatching { it.decodeToString() }.getOrNull() } ?: message)
            }
            "ADA" -> {
                val raw = Hex.decode(p.raw) ?: throw ExternalSendError.signing("Couldn't sign.")
                val b = Request.Builder().url("https://api.koios.rest/api/v1/submittx").post(raw.toRequestBody("application/cbor".toMediaType()))
                val (code, text) = try {
                    Http.shared.newCall(b.build()).await().use { it.code to (it.body?.string() ?: "") }
                } catch (e: Exception) {
                    throw GatewayError.Unreachable("Cardano didn't answer.")
                }
                val clean = text.trim('"', ' ', '\n')
                if (code !in 200..299) throw ExternalSendError.rejected(clean.ifEmpty { "no answer" })
                return if (clean.length == 64) clean else p.hash
            }
        }
        val base = esplora[p.asset.chain]
        if (base != null) {
            val (code, text) = ExternalBalances.fetch("$base/tx", p.raw, "text/plain", allowAnyStatus = true)
            val clean = text.trim()
            if (code != 200 || clean.length != 64) throw ExternalSendError.rejected(clean.ifEmpty { "no answer" })
            return clean
        }
        var last: Exception = ExternalSendError.rejected("no node answered")
        for (node in ExternalBalances.evmNodes[p.asset.chain].orEmpty()) {
            try {
                val json = ExternalBalances.postJson(node, ExternalBalances.rpc("eth_sendRawTransaction", buildJsonArray { add(p.raw) })) as? JsonObject
                json?.get("result").text()?.let { return it }
                val message = (json?.get("error") as? JsonObject)?.get("message").text()
                if (message != null) {
                    if (message.lowercase().contains("already known")) return p.hash
                    last = ExternalSendError.rejected(message)
                    if (message.lowercase().contains("insufficient funds") || message.lowercase().contains("nonce")) break
                }
            } catch (e: Exception) {
                last = e
            }
        }
        throw last
    }

    @Serializable
    data class Signed(val raw: String, val hash: String, val fee: String, @SerialName("amount_units") val amountUnits: String)

    fun sign(text: String): Signed {
        runCatching { return egoJson.decodeFromString(Signed.serializer(), text) }
        val why = runCatching { (egoJson.parseToJsonElement(text) as? JsonObject)?.str("error") }.getOrNull()
        throw ExternalSendError.signing(why ?: "Couldn't sign.")
    }
}
