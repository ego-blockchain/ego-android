package com.egoblockchain.wallet

import android.content.Context
import com.egoblockchain.egokit.Dao
import com.egoblockchain.egokit.Holds
import com.egoblockchain.egokit.SignedTransaction
import com.egoblockchain.egokit.Staking
import com.egoblockchain.egokit.daoBanStatus
import com.egoblockchain.egokit.daoLimits
import com.egoblockchain.egokit.daoProposal
import com.egoblockchain.egokit.daoProposals
import com.egoblockchain.egokit.egoJson
import com.egoblockchain.egokit.holdsStatus
import com.egoblockchain.egokit.stakingStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import java.text.DateFormat
import java.util.Date

class GovernanceError(message: String) : Exception(message) {
    companion object {
        private fun at(ts: Long, time: Boolean): String =
            (if (time) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) else DateFormat.getDateInstance(DateFormat.MEDIUM)).format(Date(ts * 1000))

        val needStake get() = GovernanceError("Only staked EGOC can do this. Stake some EGOC first; it stays locked until the vote ends.")
        fun locked(until: Long) = GovernanceError("A vote keeps your stake locked until ${at(until, true)}.")
        val banned get() = GovernanceError("Staked holders reported this wallet, so it can't create proposals for now.")
        fun rateLimited(resetsAt: Long) = GovernanceError("You've used all your proposals for this month. The next one frees up ${at(resetsAt, false)}.")
    }
}

private fun AppModel.signingKey() = walletKey ?: throw IllegalStateException("Unlock your wallet first.")

private val AppModel.myAddress: String get() = signingKey().address

suspend fun AppModel.stakingStatus(): Staking.Status {
    val address = myAddress
    return perform { it.stakingStatus(address) }
}

suspend fun AppModel.stake(amount: Long, lockDays: Int) {
    val k = signingKey()
    val info = perform { it.nonce(k.address) }
    val tx = withContext(Dispatchers.Default) { Staking.stake(k, amount, lockDays, info.next, info.feeUegoc, version = maxOf(3, info.txVersion)) }
    submit(tx)
}

suspend fun AppModel.unstake(status: Staking.Status) {
    val k = signingKey()
    if (!status.canUnstake) throw GovernanceError.locked(status.voteLockedUntil)
    val info = perform { it.nonce(k.address) }
    val tx = withContext(Dispatchers.Default) { Staking.unstake(k, status.staked, status.locked, info.next, info.feeUegoc, version = maxOf(3, info.txVersion)) }
    submit(tx)
}

suspend fun AppModel.daoProposals(filter: String = "all"): List<Dao.Proposal> {
    val address = myAddress
    return perform { it.daoProposals(address, filter) }
}

suspend fun AppModel.daoProposal(id: String): Dao.Detail {
    val address = myAddress
    return perform { it.daoProposal(id, address) }
}

suspend fun AppModel.daoLimits(): Dao.Limits {
    val address = myAddress
    return perform { it.daoLimits(address) }
}

suspend fun AppModel.daoBanStatus(target: String): Dao.BanStatus {
    val address = myAddress
    return perform { it.daoBanStatus(target, address) }
}

private suspend fun AppModel.daoOperation(txType: String, body: JsonElement): SignedTransaction {
    val k = signingKey()
    val info = perform { it.nonce(k.address) }
    val tx = withContext(Dispatchers.Default) { Dao.operation(k, txType, body, info.next, info.feeUegoc, version = maxOf(3, info.txVersion)) }
    submit(tx)
    return tx
}

private suspend fun AppModel.requireStake() {
    if (stakingStatus().staked == 0L) throw GovernanceError.needStake
}

suspend fun AppModel.stakeVote(proposal: Dao.Proposal, option: Int) {
    requireStake()
    daoOperation(Dao.VOTE, Dao.voteBody(proposal.id, option))
}

suspend fun AppModel.knowledgeVote(proposal: Dao.Proposal, option: Int, answers: List<Int>) {
    val address = myAddress
    val salt = Dao.newSalt()
    val commit = Dao.voteCommit(proposal.id, address, salt, answers)
    val secret = Dao.Secret(proposal.id, salt, answers, false)
    saveDaoSecret(secret)
    try {
        daoOperation(Dao.KNOW, Dao.knowBody(proposal.id, option, commit))
    } catch (e: Exception) {
        forgetDaoSecret(secret)
        throw e
    }
}

suspend fun AppModel.createProposal(
    title: String, description: String, kind: String, options: List<String>, days: Int,
    questions: List<Dao.Question>, rightAnswers: List<Int>,
): String {
    val limits = daoLimits()
    if (limits.banned) throw GovernanceError.banned
    if (limits.left == 0) throw GovernanceError.rateLimited(limits.resetsAt)
    val salt = Dao.newSalt()
    val body = Dao.proposeBody(
        title, description, kind, options, days, questions,
        if (questions.isEmpty()) "" else Dao.answersCommit(salt, rightAnswers),
    )
    val k = signingKey()
    val info = perform { it.nonce(k.address) }
    val tx = withContext(Dispatchers.Default) { Dao.operation(k, Dao.PROPOSE, body, info.next, info.feeUegoc, version = maxOf(3, info.txVersion)) }
    val id = Dao.proposalId(tx.hash)
    val secret = Dao.Secret(id, salt, rightAnswers, true)
    if (questions.isNotEmpty()) saveDaoSecret(secret)
    try {
        submit(tx)
    } catch (e: Exception) {
        forgetDaoSecret(secret)
        throw e
    }
    return id
}

suspend fun AppModel.withdrawProposal(proposal: Dao.Proposal) {
    daoOperation(Dao.WITHDRAW, Dao.withdrawBody(proposal.id))
}

suspend fun AppModel.reportProposer(target: String) {
    requireStake()
    daoOperation(Dao.REPORT, Dao.reportBody(target))
}

private fun AppModel.daoPrefs() = getApplication<android.app.Application>().getSharedPreferences("ego.dao", Context.MODE_PRIVATE)

private val secretList = ListSerializer(Dao.Secret.serializer())

private fun AppModel.secretsKey() = "dao.secrets.$myAddress"

var AppModel.daoSecrets: List<Dao.Secret>
    get() {
        val raw = daoPrefs().getString(secretsKey(), null) ?: return emptyList()
        return runCatching { egoJson.decodeFromString(secretList, raw) }.getOrDefault(emptyList())
    }
    set(value) {
        daoPrefs().edit().putString(secretsKey(), egoJson.encodeToString(secretList, value)).apply()
    }

private fun AppModel.saveDaoSecret(secret: Dao.Secret) {
    daoSecrets = daoSecrets.filter { !(it.id == secret.id && it.isCreator == secret.isCreator) } + secret
}

private fun AppModel.forgetDaoSecret(secret: Dao.Secret) {
    daoSecrets = daoSecrets.filter { it != secret }
}

suspend fun AppModel.sendDueDaoReveals(): Int {
    val now = System.currentTimeMillis() / 1000
    var sent = 0
    for (secret in daoSecrets) {
        val proposal = runCatching { daoProposal(secret.id).proposal }.getOrNull()
        if (Dao.revealFinished(secret, proposal, now)) {
            forgetDaoSecret(secret)
            continue
        }
        if (proposal == null || !Dao.revealDue(secret, proposal, now)) continue
        val body = Dao.revealBody(secret.id, secret.salt, secret.answers)
        if (runCatching { daoOperation(if (secret.isCreator) Dao.REVEAL else Dao.KNOW_REVEAL, body) }.isSuccess) sent += 1
    }
    return sent
}

suspend fun AppModel.holdsStatus(): Holds.Status {
    val address = myAddress
    return perform { it.holdsStatus(address) }
}

private suspend fun AppModel.holdOperation(txType: String, body: JsonElement) {
    val k = signingKey()
    val info = perform { it.nonce(k.address) }
    val tx = withContext(Dispatchers.Default) { Holds.operation(k, txType, body, info.next, info.feeUegoc, version = maxOf(3, info.txVersion)) }
    submit(tx)
}

suspend fun AppModel.voteOnHold(hold: Holds.Hold, phase: String, yes: Boolean) = holdOperation(Holds.VOTE, Holds.voteBody(hold.id, phase, yes))

suspend fun AppModel.appealHold(hold: Holds.Hold, text: String) = holdOperation(Holds.APPEAL, Holds.appealBody(hold.id, text))

suspend fun AppModel.openReturnVote(hold: Holds.Hold) = holdOperation(Holds.OPEN_RETURN, Holds.idBody(hold.id))
