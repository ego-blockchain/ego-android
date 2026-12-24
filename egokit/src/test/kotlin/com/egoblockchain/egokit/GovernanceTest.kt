package com.egoblockchain.egokit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GovernanceTest {
    private val id = "dao0123456789abcdef"

    @Before
    fun testnet() {
        EgoNetwork.current = EgoChain.TESTNET
    }

    @Test
    fun bodiesAndCommitmentsMatchTheNode() {
        val vote = Dao.body(Dao.voteBody(id, 2))
        assertEquals("""{"id":"dao0123456789abcdef","option":2}""", vote)
        assertEquals("dao:vote:92ef34a3cb53bf14d7f3f90430b3077795aa48b7b50ce49bcb9e4abd1001a640", Dao.memo(Dao.VOTE, vote))
        assertEquals("daoa402c11f3ed2d394", Dao.proposalId("0xabc123"))
        assertEquals("0c9a6f058fe1d5569b31ad647926b791a725a6c4138ce45c1e1a400969be5fdb", Dao.answersCommit("a".repeat(64), listOf(1, 0, 3)))
        assertEquals("2812021084b55f67fe43e144e0ed51f01b3443498bd3859c639a2183f10a90a5", Dao.voteCommit(id, "egot1alice", "b".repeat(64), listOf(2, 1)))
        assertEquals(
            """{"answers":[0,1,2],"id":"dao0123456789abcdef","salt":"cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"}""",
            Dao.body(Dao.revealBody(id, "c".repeat(64), listOf(0, 1, 2))),
        )
        assertNull(Dao.memo("transfer", vote))
    }

    @Test
    fun aProposalWithoutQuestionsLeavesThemOut() {
        val plain = Dao.body(Dao.proposeBody("T", "D", "feature", listOf("Yes", "No"), 7))
        assertFalse(plain.contains("questions"))
        assertFalse(plain.contains("answers_commit"))
        val tested = Dao.body(Dao.proposeBody("T", "D", "feature", listOf("Yes", "No"), 7, listOf(Dao.Question("Q?", listOf("a", "b"))), "x"))
        assertTrue(tested.contains(""""duration_days":7"""))
        assertTrue(tested.contains(""""answers_commit":"x""""))
        assertTrue(tested.contains(""""questions":[{"options":["a","b"],"question":"Q?"}]"""))
    }

    @Test
    fun anOperationIsAZeroSendToYourselfCommittingToItsBody() {
        val key = EgoKey(ByteArray(32) { 7 })
        val tx = Dao.operation(key, Dao.VOTE, Dao.voteBody(id, 1), 4, 1_000, 1_800_000_000)
        assertEquals(key.address, tx.to)
        assertEquals(0L, tx.amount)
        assertEquals("dao_vote", tx.txType)
        assertEquals(3, tx.txVersion)
        assertEquals(Dao.memo(Dao.VOTE, tx.callArgs), tx.memo)
    }

    @Test
    fun stakingTransactions() {
        val key = EgoKey(ByteArray(32) { 9 })
        val stake = Staking.stake(key, 5_000_000, 90, 1, 1_000)
        assertEquals(Staking.address, stake.to)
        assertEquals("stake:90", stake.memo)
        assertEquals("stake", stake.txType)
        assertThrows(StakingError::class.java) { Staking.stake(key, 5_000_000, 0, 1, 1_000) }
        assertThrows(TransactionError::class.java) { Staking.stake(key, 0, 30, 1, 1_000) }
        val early = Staking.unstake(key, 5_000_000, true, 2, 1_000)
        assertEquals("unstake:early", early.memo)
        assertEquals(5_000_000L, early.amount)
        assertEquals("unstake", Staking.unstake(key, 5_000_000, false, 2, 1_000).memo)
    }

    private fun proposal(endsAt: Long, revealed: Boolean, score: Double? = null, status: String = "expired"): Dao.Proposal {
        val json = """
        {"id":"$id","title":"T","description":"D","proposal_type":"feature","options":["Yes","No"],"creator":"egot1c",
         "created_at":0,"voting_ends_at":$endsAt,"status":"$status","has_knowledge_test":true,"question_count":2,
         "stake_vote_count":3,"knowledge_vote_count":1,"questions":[{"id":"q0","question":"Q?","options":["a","b"]}],
         "my_stake_vote":null,"my_knowledge_vote":1,"my_test_score":${score ?: "null"},
         "on_chain":true,"answers_revealed":$revealed}
        """.trimIndent()
        return egoJson.decodeFromString(Dao.Proposal.serializer(), json)
    }

    @Test
    fun revealTiming() {
        val week = Dao.REVEAL_WINDOW
        val creator = Dao.Secret(id, "s", listOf(1), true)
        val voter = Dao.Secret(id, "s", listOf(1), false)
        assertFalse(Dao.revealDue(creator, proposal(1_000, false, status = "active"), 999))
        assertTrue(Dao.revealDue(creator, proposal(1_000, false), 1_000))
        assertFalse(Dao.revealDue(creator, proposal(1_000, false), 1_000 + week))
        assertFalse(Dao.revealDue(creator, proposal(1_000, true), 2_000))
        assertFalse(Dao.revealDue(voter, proposal(1_000, false), 2_000))
        assertTrue(Dao.revealDue(voter, proposal(1_000, true), 1_000 + week + 5))
        assertFalse(Dao.revealDue(voter, proposal(1_000, true, 0.5), 2_000))
        assertFalse(Dao.revealDue(voter, proposal(1_000, true, status = "withdrawn"), 2_000))
        assertTrue(Dao.revealFinished(voter, proposal(1_000, true, 1.0), 2_000))
        assertTrue(Dao.revealFinished(voter, proposal(1_000, true), 1_000 + 2 * week))
        assertFalse(Dao.revealFinished(voter, null, 9_999_999))
        assertEquals("Feature", proposal(1_000, true).kindLabel)
        assertEquals(1, proposal(1_000, true).myKnowledgeVote)
    }

    @Test
    fun stakingStatusDecodes() {
        val json = """
        {"address":"egot1x","staked":5000000,"started_at":100,"lock_days":90,"unlock_at":7776100,"locked":true,"apr":7.0,
         "accrued":1234,"early_fee":500000,"vote_locked_until":0,"can_unstake":true,"network_stake":20000000,
         "staking_address":"egot1staking000000000000000000000000000000000",
         "lock_options":[{"days":30,"apr":5.0},{"days":90,"apr":7.0}],"max_lock_days":1825}
        """.trimIndent()
        val s = egoJson.decodeFromString(Staking.Status.serializer(), json)
        assertEquals(0.25, s.share, 0.0)
        assertEquals(listOf(30, 90), s.lockOptions.map { it.days })
        assertEquals(1.0, s.activityBoost, 0.0)
    }

    @Test
    fun holdVoteMemoMatchesTheNode() {
        val body = CanonicalJson.encode(Holds.voteBody("hold0123456789abcdef", "confirm", true))
        assertEquals("""{"id":"hold0123456789abcdef","phase":"confirm","yes":true}""", body)
        assertEquals("hold:vote:b1345742d18521913f54d3a1bc0302c71d10471f8bbcaa67b30a03b4abfca2e0", Holds.memo(Holds.VOTE, body))
        assertNull(Holds.memo("dao_vote", body))
    }

    @Test
    fun aHoldDecodesAndKnowsWhatYouCanDo() {
        val json = """
        {"id":"hold1","requester":"egot1r","victim":"egot1v","case":"Phished","bond":100000000,"theft":["0xaa"],"hops":[],
         "created":10,"phase":"voting","amounts":[["egot1thief",5000000]],"held_at":20,"vote_ends":300,"return_opened":0,
         "return_ends":0,"appeals":[],"confirm":{"stake_yes":1,"stake_no":0,"stake_voters":1,"node_yes":0,"node_no":0,"node_voters":0},
         "ret":{"stake_yes":0,"stake_no":0,"stake_voters":0,"node_yes":0,"node_no":0,"node_voters":0},
         "my_stake_vote":null,"my_node_vote":null,"my_return_stake_vote":null,"my_return_node_vote":null,
         "stake_total":9,"node_total":0,"committee":64,"paid":false}
        """.trimIndent()
        val h = egoJson.decodeFromString(Holds.Hold.serializer(), json)
        assertEquals(listOf(Holds.Held("egot1thief", 5_000_000)), h.held)
        assertEquals("confirm", h.openVote)
        assertTrue(h.canAppeal("egot1thief"))
        assertFalse(h.canAppeal("egot1v"))
        assertFalse(h.canOpenReturn("egot1v"))
    }
}
