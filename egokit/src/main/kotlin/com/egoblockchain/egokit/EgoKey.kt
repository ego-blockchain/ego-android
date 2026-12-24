package com.egoblockchain.egokit

import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer

enum class EgoChain(val chainId: Int, val hrp: String, val title: String) {
    TESTNET(1, "egot", "Testnet"),
    MAINNET(0, "ego", "Mainnet");

    val prefix: String get() = hrp + "1"
    val key: String get() = name.lowercase()

    companion object {
        fun of(key: String?): EgoChain? = entries.firstOrNull { it.key == key }
    }
}

object EgoNetwork {
    const val MAINNET_LAUNCH: Long = 1_798_761_600L

    @Volatile
    var current: EgoChain = EgoChain.TESTNET

    val chainId: Int get() = current.chainId
    val hrp: String get() = current.hrp

    fun defaultChain(now: Long = System.currentTimeMillis() / 1000): EgoChain =
        if (now >= MAINNET_LAUNCH) EgoChain.MAINNET else EgoChain.TESTNET

    fun system(name: String): String = current.prefix + name

    fun key(name: String): String = if (current == EgoChain.MAINNET) "$name.mainnet" else name
}

object EgoAddress {
    private val domain = "ego/addr/v1".toByteArray()
    private val hybridDomain = "ego/addr/hybrid/v1".toByteArray()
    private const val VERSION = 0b001
    private const val EOA = 0

    fun of(wireKey: String): String? = Hex.decode(wireKey)?.let { of(it, EgoNetwork.current) }

    fun of(key: ByteArray, chain: EgoChain): String? = when {
        chain == EgoChain.TESTNET && (key.size == 32 || key.size == 64) ->
            address(key.copyOfRange(0, 32), chain.chainId, chain.hrp)
        chain == EgoChain.MAINNET && key.size == 64 ->
            hybrid(key.copyOfRange(0, 32), key.copyOfRange(32, 64), chain.chainId, chain.hrp)
        else -> null
    }

    fun address(publicKey: ByteArray, chainId: Int, hrp: String): String =
        encode(Blake2s.hash(domain + chainId.leBytes() + publicKey), hrp)

    fun hybrid(publicKey: ByteArray, pqHash: ByteArray, chainId: Int, hrp: String): String =
        encode(Blake2s.hash(hybridDomain + chainId.leBytes() + publicKey + pqHash), hrp)

    private fun encode(digest: ByteArray, hrp: String): String {
        val payload = ByteArray(21)
        payload[0] = ((VERSION shl 5) or EOA).toByte()
        System.arraycopy(digest, 0, payload, 1, 20)
        return Bech32m.encode(hrp, payload)
    }

    fun isValid(address: String, chain: EgoChain = EgoNetwork.current): Boolean {
        val decoded = Bech32m.decode(address) ?: return false
        return decoded.hrp == chain.hrp && decoded.payload.size == 21
    }
}

class EgoKey(seed: ByteArray) {
    val seed: ByteArray = seed.copyOf()
    private val signing: Ed25519PrivateKeyParameters
    val publicKey: ByteArray
    val pqHash: ByteArray?

    init {
        if (seed.size != 32) throw IllegalArgumentException("The seed must be 32 bytes.")
        signing = Ed25519PrivateKeyParameters(this.seed, 0)
        publicKey = signing.generatePublicKey().encoded
        pqHash = runCatching { Blake3.hash(Dilithium.publicKey(this.seed)) }.getOrNull()
    }

    val address: String get() = address(EgoNetwork.current)

    fun address(chain: EgoChain): String = when (chain) {
        EgoChain.TESTNET -> EgoAddress.address(publicKey, chain.chainId, chain.hrp)
        EgoChain.MAINNET -> pqHash?.let { EgoAddress.hybrid(publicKey, it, chain.chainId, chain.hrp) } ?: ""
    }

    val wireKey: String
        get() {
            val pq = pqHash
            return if (EgoNetwork.current == EgoChain.MAINNET && pq != null) Hex.encode(publicKey + pq) else Hex.encode(publicKey)
        }

    val phrase: List<String> get() = Mnemonic.words(seed)

    fun sign(message: ByteArray): ByteArray {
        val s = Ed25519Signer()
        s.init(true, signing)
        s.update(message, 0, message.size)
        return s.generateSignature()
    }

    companion object {
        fun generate(): EgoKey = EgoKey(SecureBytes.random(32))

        fun verify(signature: ByteArray, message: ByteArray, publicKey: ByteArray): Boolean = runCatching {
            if (publicKey.size != 32 || signature.size != 64) return false
            val s = Ed25519Signer()
            s.init(false, Ed25519PublicKeyParameters(publicKey, 0))
            s.update(message, 0, message.size)
            s.verifySignature(signature)
        }.getOrDefault(false)
    }
}

object SignedMessage {
    const val PREFIX = "\u0019Ego Signed Message:\n"

    fun bytes(message: ByteArray): ByteArray = "$PREFIX${message.size}\n".toByteArray() + message

    fun sign(message: ByteArray, key: EgoKey): ByteArray = key.sign(bytes(message))
}
