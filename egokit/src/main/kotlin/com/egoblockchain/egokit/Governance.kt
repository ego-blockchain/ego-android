package com.egoblockchain.egokit

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

object Dao {
    private const val BODY_DOMAIN = "ego/dao/body/v1:"
    private const val ANSWERS_DOMAIN = "ego/dao/answers/v1:"
    private const val VOTE_ANSWERS_DOMAIN = "ego/dao/vote-answers/v1:"
    private const val ID_DOMAIN = "ego/dao/id/v1:"

    const val PROPOSE = "dao_propose"
    const val VOTE = "dao_vote"
    const val KNOW = "dao_know"
    const val REVEAL = "dao_reveal"
    const val WITHDRAW = "dao_withdraw"
    const val KNOW_REVEAL = "dao_know_reveal"
    const val REPORT = "dao_report"
    val opTypes = listOf(PROPOSE, VOTE, KNOW, REVEAL, WITHDRAW, KNOW_REVEAL, REPORT)

    const val REVEAL_WINDOW: Long = 7 * 86_400

    private fun b3(text: String) = Blake3.hex(text.toByteArray(Charsets.UTF_8))

    fun memo(txType: String, callArgs: String): String? {
        if (txType !in opTypes) return null
        return "dao:${txType.removePrefix("dao_")}:" + b3(BODY_DOMAIN + callArgs)
    }

    fun proposalId(txHash: String): String = "dao" + b3(ID_DOMAIN + txHash).take(16)

    fun answersCommit(salt: String, answers: List<Int>): String =
        Blake3.hex((ANSWERS_DOMAIN + salt + ":").toByteArray(Charsets.UTF_8) + answers.map { it.toByte() }.toByteArray())

    fun voteCommit(id: String, voter: String, salt: String, answers: List<Int>): String =
        Blake3.hex((VOTE_ANSWERS_DOMAIN + id + ":" + voter + ":" + salt + ":").toByteArray(Charsets.UTF_8) + answers.map { it.toByte() }.toByteArray())

    fun newSalt(): String = Hex.encode(SecureBytes.random(32))

    @Serializable
    data class Question(val question: String, val options: List<String>)

    private fun strings(list: List<String>) = JsonArray(list.map { JsonPrimitive(it) })
    private fun numbers(list: List<Int>) = JsonArray(list.map { JsonPrimitive(it) })

    fun proposeBody(
        title: String, description: String, kind: String, options: List<String>, durationDays: Int,
        questions: List<Question> = emptyList(), answersCommit: String = "",
    ): JsonElement = buildJsonObject {
        put("title", title)
        put("description", description)
        put("kind", kind)
        put("options", strings(options))
        put("duration_days", durationDays)
        if (questions.isNotEmpty()) {
            put("questions", JsonArray(questions.map { q -> buildJsonObject { put("question", q.question); put("options", strings(q.options)) } }))
        }
        if (answersCommit.isNotEmpty()) put("answers_commit", answersCommit)
    }

    fun voteBody(id: String, option: Int): JsonElement = buildJsonObject { put("id", id); put("option", option) }

    fun knowBody(id: String, option: Int, commit: String): JsonElement = buildJsonObject { put("id", id); put("option", option); put("commit", commit) }

    fun revealBody(id: String, salt: String, answers: List<Int>): JsonElement =
        buildJsonObject { put("id", id); put("salt", salt); put("answers", numbers(answers)) }

    fun withdrawBody(id: String): JsonElement = buildJsonObject { put("id", id) }

    fun reportBody(target: String): JsonElement = buildJsonObject { put("target", target) }

    fun body(e: JsonElement): String = CanonicalJson.encode(e)

    fun operation(
        key: EgoKey, txType: String, body: JsonElement, nonce: Long, fee: Long,
        timestamp: Long = System.currentTimeMillis() / 1000, version: Int = 3,
    ): SignedTransaction {
        val callArgs = body(body)
        val memo = memo(txType, callArgs) ?: throw TransactionError.badRecipient
        return Transactions.sign(key, key.address, 0, nonce, fee, memo, txType, timestamp, version).copy(callArgs = callArgs)
    }

    @Serializable
    data class Secret(val id: String, val salt: String, val answers: List<Int>, val isCreator: Boolean)

    @Serializable
    data class TestQuestion(val id: String, val question: String, val options: List<String> = emptyList())

    @Serializable
    data class Proposal(
        val id: String,
        val title: String = "",
        val description: String = "",
        @SerialName("proposal_type") val kind: String = "",
        val options: List<String> = emptyList(),
        val creator: String = "",
        @SerialName("created_at") val createdAt: Long = 0,
        @SerialName("voting_ends_at") val endsAt: Long = 0,
        val status: String = "",
        @SerialName("has_knowledge_test") val hasKnowledgeTest: Boolean = false,
        @SerialName("question_count") val questionCount: Int = 0,
        @SerialName("stake_vote_count") val stakeVoteCount: Int = 0,
        @SerialName("knowledge_vote_count") val knowledgeVoteCount: Int = 0,
        val questions: List<TestQuestion>? = null,
        @SerialName("my_stake_vote") val myStakeVote: Int? = null,
        @SerialName("my_knowledge_vote") val myKnowledgeVote: Int? = null,
        @SerialName("my_test_score") val myTestScore: Double? = null,
        @SerialName("answers_revealed") val answersRevealed: Boolean = false,
        val target: String? = null,
    ) {
        val isActive: Boolean get() = status == "active"
        val hasVoted: Boolean get() = myStakeVote != null || myKnowledgeVote != null
        val isArbiterVote: Boolean get() = kind == "arbiter_add" || kind == "arbiter_remove"

        val kindLabel: String
            get() = when (kind) {
                "arbiter_add" -> "Add P2P arbiter"
                "arbiter_remove" -> "Remove P2P arbiter"
                else -> kind.split(' ').joinToString(" ") { w -> w.lowercase().replaceFirstChar { it.uppercase() } }
            }
    }

    @Serializable
    data class OptionResult(
        val option: String,
        @SerialName("stake_power") val stakePower: Double = 0.0,
        @SerialName("knowledge_power") val knowledgePower: Double = 0.0,
        @SerialName("combined_power") val combinedPower: Double = 0.0,
    )

    @Serializable
    data class Results(
        val options: List<OptionResult> = emptyList(),
        @SerialName("winning_option_index") val winningOptionIndex: Int? = null,
        @SerialName("total_stake_voters") val totalStakeVoters: Int = 0,
        @SerialName("total_knowledge_voters") val totalKnowledgeVoters: Int = 0,
        @SerialName("total_staked_in_votes") val totalStakedInVotes: Long = 0,
        @SerialName("quorum_reached") val quorumReached: Boolean = false,
        val status: String = "",
    )

    @Serializable
    data class Detail(val proposal: Proposal, val results: Results)

    @Serializable
    data class BanStatus(
        val target: String,
        @SerialName("vote_count") val voteCount: Int = 0,
        val threshold: Int = 0,
        val banned: Boolean = false,
        @SerialName("my_vote") val myVote: Boolean = false,
    )

    @Serializable
    data class Limits(
        val active: Boolean = false,
        val used: Int = 0,
        val max: Int = 0,
        @SerialName("window_days") val windowDays: Int = 0,
        @SerialName("resets_at") val resetsAt: Long = 0,
        val banned: Boolean = false,
        val kinds: List<String> = emptyList(),
        @SerialName("min_days") val minDays: Int = 1,
        @SerialName("max_days") val maxDays: Int = 30,
        @SerialName("default_days") val defaultDays: Int = 7,
        @SerialName("max_title_bytes") val maxTitleBytes: Int = 0,
        @SerialName("max_description_bytes") val maxDescriptionBytes: Int = 0,
        @SerialName("max_options") val maxOptions: Int = 0,
        @SerialName("max_option_bytes") val maxOptionBytes: Int = 0,
        @SerialName("max_questions") val maxQuestions: Int = 0,
        @SerialName("max_question_bytes") val maxQuestionBytes: Int = 0,
        @SerialName("max_question_options") val maxQuestionOptions: Int = 0,
    ) {
        val left: Int get() = maxOf(0, max - used)
    }

    fun revealDue(secret: Secret, proposal: Proposal, now: Long): Boolean {
        if (proposal.status == "withdrawn" || now < proposal.endsAt) return false
        if (secret.isCreator) return !proposal.answersRevealed && now < proposal.endsAt + REVEAL_WINDOW
        return proposal.answersRevealed && proposal.myTestScore == null && now < proposal.endsAt + REVEAL_WINDOW * 2
    }

    fun revealFinished(secret: Secret, proposal: Proposal?, now: Long): Boolean {
        if (proposal == null) return false
        if (proposal.status == "withdrawn") return true
        if (if (secret.isCreator) proposal.answersRevealed else proposal.myTestScore != null) return true
        return now >= proposal.endsAt + REVEAL_WINDOW * 2
    }
}

class StakingError(message: String) : Exception(message) {
    companion object {
        val lock get() = StakingError("Choose a lock between 1 day and 5 years.")
    }
}

object Staking {
    val address: String get() = EgoNetwork.system("staking000000000000000000000000000000000")
    const val MAX_LOCK_DAYS = 1825

    fun stake(
        key: EgoKey, amount: Long, lockDays: Int, nonce: Long, fee: Long,
        timestamp: Long = System.currentTimeMillis() / 1000, version: Int = 3,
    ): SignedTransaction {
        if (amount <= 0) throw TransactionError.zeroAmount
        if (lockDays !in 1..MAX_LOCK_DAYS) throw StakingError.lock
        return Transactions.sign(key, address, amount, nonce, fee, "stake:$lockDays", "stake", timestamp, version)
    }

    fun unstake(
        key: EgoKey, staked: Long, early: Boolean, nonce: Long, fee: Long,
        timestamp: Long = System.currentTimeMillis() / 1000, version: Int = 3,
    ): SignedTransaction {
        if (staked <= 0) throw TransactionError.zeroAmount
        return Transactions.sign(key, address, staked, nonce, fee, if (early) "unstake:early" else "unstake", "unstake", timestamp, version)
    }

    @Serializable
    data class LockOption(val days: Int, val apr: Double)

    @Serializable
    data class Status(
        val staked: Long = 0,
        @SerialName("started_at") val startedAt: Long = 0,
        @SerialName("lock_days") val lockDays: Int = 0,
        @SerialName("unlock_at") val unlockAt: Long = 0,
        val locked: Boolean = false,
        val apr: Double = 0.0,
        val accrued: Long = 0,
        @SerialName("early_fee") val earlyFee: Long = 0,
        @SerialName("vote_locked_until") val voteLockedUntil: Long = 0,
        @SerialName("can_unstake") val canUnstake: Boolean = false,
        @SerialName("network_stake") val networkStake: Long = 0,
        @SerialName("lock_options") val lockOptions: List<LockOption> = emptyList(),
        @SerialName("budget_live") val budgetLive: Boolean? = null,
        @SerialName("activity_milli") val activityMilli: Long? = null,
    ) {
        val activityBoost: Double get() = (activityMilli ?: 1_000).toDouble() / 1_000
        val share: Double get() = if (networkStake > 0) staked.toDouble() / networkStake.toDouble() else 0.0
    }
}

object Holds {
    private const val BODY_DOMAIN = "ego/hold/body/v1:"

    const val VOTE = "hold_vote"
    const val APPEAL = "hold_appeal"
    const val OPEN_RETURN = "hold_return"
    val opTypes = listOf("hold_request", VOTE, "hold_node_vote", APPEAL, OPEN_RETURN)

    const val PHASE_CONFIRM = "confirm"
    const val PHASE_RETURN = "return"
    const val MAX_APPEAL_BYTES = 2_000

    fun memo(txType: String, callArgs: String): String? {
        if (txType !in opTypes) return null
        return "hold:${txType.removePrefix("hold_")}:" + Blake3.hex((BODY_DOMAIN + callArgs).toByteArray(Charsets.UTF_8))
    }

    fun voteBody(id: String, phase: String, yes: Boolean): JsonElement = buildJsonObject { put("id", id); put("phase", phase); put("yes", yes) }

    fun appealBody(id: String, text: String): JsonElement = buildJsonObject { put("id", id); put("text", text) }

    fun idBody(id: String): JsonElement = buildJsonObject { put("id", id) }

    fun operation(
        key: EgoKey, txType: String, body: JsonElement, nonce: Long, fee: Long,
        timestamp: Long = System.currentTimeMillis() / 1000, version: Int = 3,
    ): SignedTransaction {
        val callArgs = CanonicalJson.encode(body)
        val memo = memo(txType, callArgs) ?: throw TransactionError.badRecipient
        return Transactions.sign(key, key.address, 0, nonce, fee, memo, txType, timestamp, version).copy(callArgs = callArgs)
    }

    @Serializable
    data class Tally(
        @SerialName("stake_yes") val stakeYes: Long = 0,
        @SerialName("stake_no") val stakeNo: Long = 0,
        @SerialName("stake_voters") val stakeVoters: Long = 0,
        @SerialName("node_yes") val nodeYes: Long = 0,
        @SerialName("node_no") val nodeNo: Long = 0,
        @SerialName("node_voters") val nodeVoters: Long = 0,
    )

    data class Held(val address: String, val amount: Long)

    data class Appeal(val address: String, val text: String)

    @Serializable
    data class Hold(
        val id: String,
        val requester: String,
        val victim: String,
        @SerialName("case") val caseText: String = "",
        val bond: Long = 0,
        val theft: List<String> = emptyList(),
        val created: Long = 0,
        val phase: String,
        @SerialName("amounts") val amountPairs: List<JsonArray> = emptyList(),
        @SerialName("held_at") val heldAt: Long = 0,
        @SerialName("vote_ends") val voteEnds: Long = 0,
        @SerialName("return_ends") val returnEnds: Long = 0,
        @SerialName("appeals") val appealPairs: List<JsonArray> = emptyList(),
        val confirm: Tally = Tally(),
        val ret: Tally = Tally(),
        @SerialName("my_stake_vote") val myStakeVote: Boolean? = null,
        @SerialName("my_return_stake_vote") val myReturnStakeVote: Boolean? = null,
        @SerialName("stake_total") val stakeTotal: Long = 0,
    ) {
        val held: List<Held>
            get() = amountPairs.mapNotNull { p ->
                val a = (p.getOrNull(0) as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val n = (p.getOrNull(1) as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
                Held(a, n)
            }

        val appeals: List<Appeal>
            get() = appealPairs.mapNotNull { p ->
                val a = (p.getOrNull(0) as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val t = (p.getOrNull(1) as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                Appeal(a, t)
            }

        val openVote: String?
            get() = when (phase) {
                "voting" -> if (myStakeVote == null) PHASE_CONFIRM else null
                "return_voting" -> if (myReturnStakeVote == null) PHASE_RETURN else null
                else -> null
            }

        fun canAppeal(me: String): Boolean =
            phase in setOf("voting", "confirmed", "return_voting") && held.any { it.address == me } && appeals.none { it.address == me }

        fun canOpenReturn(me: String): Boolean = victim == me && phase == "confirmed" && returnEnds == 0L
    }

    @Serializable
    data class Status(
        val active: Boolean = false,
        @SerialName("my_stake") val myStake: Long = 0,
        @SerialName("my_locked") val myLocked: Long = 0,
        val holds: List<Hold> = emptyList(),
    )
}

suspend fun GatewayClient.daoProposals(voter: String, filter: String = "all"): List<Dao.Proposal> =
    call("dao.list", buildJsonObject { put("filter", filter); put("voter", voter) }, ListSerializer(Dao.Proposal.serializer()))
        .sortedByDescending { it.createdAt }

suspend fun GatewayClient.daoProposal(id: String, voter: String): Dao.Detail =
    call("dao.proposal", buildJsonObject { put("id", id); put("voter", voter) }, Dao.Detail.serializer())

suspend fun GatewayClient.daoBanStatus(target: String, viewer: String): Dao.BanStatus =
    call("dao.banStatus", buildJsonObject { put("target", target); put("viewer", viewer) }, Dao.BanStatus.serializer())

suspend fun GatewayClient.daoLimits(address: String): Dao.Limits =
    call("dao.limits", buildJsonObject { put("address", address) }, Dao.Limits.serializer())

suspend fun GatewayClient.stakingStatus(address: String): Staking.Status =
    call("staking.status", buildJsonObject { put("address", address) }, Staking.Status.serializer())

suspend fun GatewayClient.holdsStatus(address: String): Holds.Status =
    call("holds.status", buildJsonObject { put("address", address) }, Holds.Status.serializer())
