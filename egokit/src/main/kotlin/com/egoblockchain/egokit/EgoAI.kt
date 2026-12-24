package com.egoblockchain.egokit

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

object EgoAI {
    fun answer(question: String, lastQuestion: String?): String? = runCatching {
        val o = egoJson.parseToJsonElement(WalletCore.aiAnswer(question, lastQuestion ?: "")) as? kotlinx.serialization.json.JsonObject
        (o?.get("answer") as? JsonPrimitive)?.contentOrNull
    }.getOrNull()

    data class StarterGroup(val heading: String, val questions: List<String>)

    val starters = listOf(
        StarterGroup("Start here", listOf(
            "What is a dApp?",
            "How do I create a dApp?",
            "How do I build an app with a smart contract and launch it on my website?",
        )),
        StarterGroup("Smart contracts", listOf(
            "Show me a smart contract example",
            "Why should I use Urego?",
            "How do I deploy a contract?",
        )),
        StarterGroup("Using Ego", listOf(
            "What is Ego?",
            "How do I earn EGOC?",
            "How does staking work?",
        )),
        StarterGroup("Safety & developers", listOf(
            "What happens if my coins are stolen?",
            "Where is the developer API?",
        )),
    )

    private val followUps = listOf(
        "stolen|theft|steal|hack|freeze" to listOf("What happens if my coins are stolen?", "How does DAO voting work?"),
        "\\bapi\\b|rpc|json|endpoint|window\\.ego|gateway" to listOf("Where is the developer API?", "How do I run a node?", "How do I deploy a contract?"),
        "dapp|decentrali[sz]ed app|web3 app" to listOf(
            "Show me a smart contract example",
            "How do I build an app with a smart contract and launch it on my website?",
            "What is the dApp IDE?",
        ),
        "contract|urego|deploy|compile|ide" to listOf("Why should I use Urego?", "How do I deploy a contract?", "How do I host a website?", "What is a dApp?"),
        "earn|income|reward|stake|staking|apr|mining" to listOf("How does Proof of Coverage work?", "What is DRS reward scoring?", "How do I run a node?"),
        "consensus|bft|shard|block|validator|node" to listOf("How does sharding work?", "What is in a block header?", "What is the security model?"),
        "token|supply|price|egusd|egoc|fee|gas" to listOf("Explain the tokenomics", "What is EGUSD?", "How do transaction fees work?"),
        "storage|file|egosafe|messenger|chat|privacy" to listOf("How does Proof of Storage work?", "What is PoRep?", "How does the messenger stay private?"),
    )

    private val fallbackFollowUps = listOf("What is a dApp?", "How do I create a dApp?", "Show me a smart contract example", "How do I earn EGOC?")

    fun followUps(lastQuestion: String, asked: List<String>): List<String> {
        val done = asked.map { it.trim().lowercase() }.toSet()
        val pool = followUps.firstOrNull { Regex(it.first, RegexOption.IGNORE_CASE).containsMatchIn(lastQuestion) }?.second ?: fallbackFollowUps
        val fresh = pool.filter { !done.contains(it.lowercase()) }
        val chosen = fresh.ifEmpty { fallbackFollowUps.filter { !done.contains(it.lowercase()) } }
        return chosen.take(3)
    }
}
