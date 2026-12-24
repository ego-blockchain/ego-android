package com.egoblockchain.egokit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class RewardsSummary(
    @SerialName("total_uegoc") val totalUegoc: Long = 0,
    @SerialName("last_24h_uegoc") val last24hUegoc: Long = 0,
    @SerialName("last_7d_uegoc") val last7dUegoc: Long = 0,
    val count: Long = 0,
    @SerialName("last_at") val lastAt: Long? = null,
)

@Serializable
data class RewardBreakdown(
    @SerialName("storage_rewards") val storageRewards: Long = 0,
    @SerialName("consensus_rewards") val consensusRewards: Long = 0,
    @SerialName("coverage_rewards") val coverageRewards: Long = 0,
    @SerialName("retrieval_rewards") val retrievalRewards: Long = 0,
)

@Serializable
data class EarningsData(
    @SerialName("daily_rewards") val dailyRewards: Long = 0,
    @SerialName("epoch_rewards") val epochRewards: Long = 0,
    @SerialName("total_earned") val totalEarned: Long = 0,
    @SerialName("drs_multiplier") val drsMultiplier: Double = 0.0,
    @SerialName("reward_breakdown") val rewardBreakdown: RewardBreakdown = RewardBreakdown(),
    @SerialName("pending_rewards") val pendingRewards: Long = 0,
    @SerialName("session_started") val sessionStarted: Long = 0,
    @SerialName("coverage_online") val coverageOnline: Boolean = false,
    @SerialName("reward_suspended_until") val rewardSuspendedUntil: Long? = null,
)

@Serializable
data class ComputeEarnings(
    @SerialName("total_uegoc") val totalUegoc: Long = 0,
    @SerialName("jobs_completed") val jobsCompleted: Long = 0,
    @SerialName("avg_per_job_uegoc") val avgPerJobUegoc: Long = 0,
    @SerialName("last_24h_uegoc") val last24hUegoc: Long = 0,
)

@Serializable
data class NodeEarnings(
    val address: String,
    val earnings: EarningsData,
    @SerialName("storage_allocated_bytes") val storageAllocatedBytes: Long = 0,
    @SerialName("drs_score") val drsScore: Double = 0.0,
    @SerialName("is_validator") val isValidator: Boolean = false,
    @SerialName("compute_enabled") val computeEnabled: Boolean = false,
    val compute: ComputeEarnings? = null,
    val now: Long = 0,
)

object NodeEarningsRequest {
    const val DOMAIN = "ego/node-earnings/v1"
    const val CANNOT_FORWARD = -32003
    const val DESKTOP_ABSENT = -32004

    fun signingBytes(address: String, ts: Long): ByteArray = "$DOMAIN\n$address\n$ts".toByteArray()
}

suspend fun GatewayClient.rewards(address: String): RewardsSummary =
    call("wallet.getRewards", buildJsonObject { put("address", address) })

suspend fun GatewayClient.nodeEarnings(key: EgoKey, now: Long = System.currentTimeMillis() / 1000): NodeEarnings {
    val address = key.address
    val sig = key.sign(NodeEarningsRequest.signingBytes(address, now))
    return call(
        "node.earnings",
        buildJsonObject {
            put("address", address)
            put("ts", now)
            put("pubkey", key.wireKey)
            put("sig", Hex.encode(sig))
        },
    )
}
