package com.egoblockchain.egokit

object LocalGateway {
    fun serviceType(chain: EgoChain = EgoNetwork.current): String =
        if (chain == EgoChain.MAINNET) "_ego-mainnet-gw._tcp" else "_ego-gateway._tcp"

    fun sameNetwork(node: String, chain: EgoChain = EgoNetwork.current): Boolean {
        val other = if (chain == EgoChain.MAINNET) EgoChain.TESTNET else EgoChain.MAINNET
        return node.isEmpty() || (node.startsWith(chain.prefix) && !node.startsWith(other.prefix))
    }

    private val ipv4 = Regex("""^(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}$""")

    fun gateway(host: String?, port: Int, txt: Map<String, ByteArray?>, chain: EgoChain = EgoNetwork.current): Gateway? {
        val pin = txt["cert"]?.decodeToString()?.lowercase() ?: return null
        if (pin.length != 64 || !pin.all { it in '0'..'9' || it in 'a'..'f' }) return null
        val node = txt["node"]?.decodeToString() ?: ""
        if (!sameNetwork(node, chain)) return null
        if (host == null || !ipv4.matches(host) || port !in 1..65_535) return null
        return Gateway("https://$host:$port/rpc", pin, node)
    }
}
