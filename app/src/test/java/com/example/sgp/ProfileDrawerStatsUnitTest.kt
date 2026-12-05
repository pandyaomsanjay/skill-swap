package com.example.sgp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class ProfileDrawerStatsUnitTest {

    private val userA = "userA@example.com"
    private val userB = "userB@example.com"
    private val userC = "userC@example.com"

    private fun makeTrade(
        id: String,
        requesterId: String = userA,
        receiverId: String = userB,
        status: TradeStatus = TradeStatus.PENDING
    ) = Trade(
        id = id,
        requesterId = requesterId,
        receiverId = receiverId,
        status = status.value
    )

    private fun makeSkill(
        id: String,
        userId: String = userA,
        skillType: String = Skill.TYPE_SINGLE,
        category: String = "Technology",
        isActive: Boolean = true,
        isDeleted: Boolean = false
    ) = Skill(
        id = id,
        userId = userId,
        title = "Skill $id",
        category = category,
        skillType = skillType,
        isActive = isActive,
        isDeleted = isDeleted
    )

    // Scenario 1: New user with 0 trades and 0 skills displays 0 / 0 and 0.0 rating
    @Test
    fun testNewUserZeroTradesAndZeroSkills() {
        val trades = listOf(makeTrade("t1", requesterId = userB, receiverId = userC))
        val skills = listOf(makeSkill("s1", userId = userB))

        val totalTrades = UserStatsRepository.countUniqueUserTrades(trades, userA)
        val totalSkills = UserStatsRepository.countUniqueActiveUserSkills(skills, userA)

        assertEquals(0, totalTrades)
        assertEquals(0, totalSkills)
        assertEquals("0", UserStatsRepository.formatStatCount(totalTrades, locale = Locale.US))
        assertEquals("0", UserStatsRepository.formatStatCount(totalSkills, locale = Locale.US))
        assertEquals("0.0", UserStatsRepository.formatRatingValue(0.0f, locale = Locale.US))
    }

    // Scenario 2: User with 8 lifetime trades displays 8 (not limited by page size 5 or completedTrades)
    @Test
    fun testUserWithEightLifetimeTrades() {
        val trades = (1..8).map { index ->
            makeTrade(
                id = "trade_$index",
                requesterId = userA,
                receiverId = userB,
                status = TradeStatus.COMPLETED
            )
        }

        assertEquals(8, UserStatsRepository.countUniqueUserTrades(trades, userA))
        assertEquals(8, UserStatsRepository.calculateTotalTradesCount(requesterCount = 8L, receiverCount = 0L, selfTradesCount = 0L))
    }

    // Scenario 3: User with 8 uploaded skills displays 8 across all skill types and categories
    @Test
    fun testUserWithEightUploadedSkillsAcrossTypesAndCategories() {
        val skills = listOf(
            makeSkill("s1", userId = userA, skillType = Skill.TYPE_SINGLE, category = "Technology"),
            makeSkill("s2", userId = userA, skillType = Skill.TYPE_SINGLE, category = "Arts"),
            makeSkill("s3", userId = userA, skillType = Skill.TYPE_PLAYLIST, category = "Education"),
            makeSkill("s4", userId = userA, skillType = Skill.TYPE_PLAYLIST, category = "Sports"),
            makeSkill("s5", userId = userA, skillType = Skill.TYPE_RESOURCE, category = "Home"),
            makeSkill("s6", userId = userA, skillType = Skill.TYPE_RESOURCE, category = "Lifestyle"),
            makeSkill("s7", userId = userA, skillType = Skill.TYPE_SINGLE, category = "Education"),
            makeSkill("s8", userId = userA, skillType = Skill.TYPE_PLAYLIST, category = "Technology")
        )

        assertEquals(8, UserStatsRepository.countUniqueActiveUserSkills(skills, userA))
        assertEquals(8, UserStatsRepository.calculateTotalSkillsCount(totalOwnedCount = 8L, excludedDeletedOrInactiveCount = 0L))
    }

    // Scenario 4: User having both requested and received trades aggregates both roles
    @Test
    fun testRequestedAndReceivedTradesAreBothCounted() {
        val trades = listOf(
            makeTrade("t_req_1", requesterId = userA, receiverId = userB, status = TradeStatus.PENDING),
            makeTrade("t_req_2", requesterId = userA, receiverId = userC, status = TradeStatus.SCHEDULE_FINALIZED),
            makeTrade("t_rec_1", requesterId = userB, receiverId = userA, status = TradeStatus.ACCEPTED),
            makeTrade("t_rec_2", requesterId = userC, receiverId = userA, status = TradeStatus.COMPLETED),
            makeTrade("t_rec_3", requesterId = userB, receiverId = userA, status = TradeStatus.PENDING)
        )

        assertEquals(5, UserStatsRepository.countUniqueUserTrades(trades, userA))
        assertEquals(5, UserStatsRepository.calculateTotalTradesCount(requesterCount = 2L, receiverCount = 3L, selfTradesCount = 0L))
    }

    // Scenario 5: User as both requester and receiver on the same trade is counted once
    @Test
    fun testSelfTradeAndDuplicateTradeIdsCountedOnce() {
        val selfTrade = makeTrade("t_self", requesterId = userA, receiverId = userA, status = TradeStatus.ACCEPTED)
        val normalTrade = makeTrade("t_norm", requesterId = userA, receiverId = userB, status = TradeStatus.COMPLETED)
        val duplicateRecord = makeTrade("t_norm", requesterId = userA, receiverId = userB, status = TradeStatus.COMPLETED)

        assertEquals(
            2,
            UserStatsRepository.countUniqueUserTrades(listOf(selfTrade, normalTrade, duplicateRecord), userA)
        )
        assertEquals(
            2,
            UserStatsRepository.deduplicateTradeDocumentIds(
                requesterDocIds = listOf("t_self", "t_norm"),
                receiverDocIds = listOf("t_self")
            )
        )
        assertEquals(
            2,
            UserStatsRepository.calculateTotalTradesCount(requesterCount = 2L, receiverCount = 1L, selfTradesCount = 1L)
        )
    }

    // Scenario 6: Other users' skills are excluded from logged-in user's skills count
    @Test
    fun testOtherUsersSkillsExcluded() {
        val skills = listOf(
            makeSkill("a1", userId = userA),
            makeSkill("a2", userId = userA),
            makeSkill("b1", userId = userB),
            makeSkill("b2", userId = userB),
            makeSkill("c1", userId = userC)
        )

        assertEquals(2, UserStatsRepository.countUniqueActiveUserSkills(skills, userA))
        assertFalse(UserStatsRepository.isSkillCountableForUser(makeSkill("b1", userId = userB), userA))
        assertTrue(UserStatsRepository.isSkillCountableForUser(makeSkill("a1", userId = userA), userA))
    }

    // Scenario 7: Uploading a new skill/resource increments Skills count
    @Test
    fun testUploadingSkillIncrementsCount() {
        val initialSkills = listOf(
            makeSkill("s1", userId = userA, skillType = Skill.TYPE_SINGLE),
            makeSkill("s2", userId = userA, skillType = Skill.TYPE_PLAYLIST)
        )
        assertEquals(2, UserStatsRepository.countUniqueActiveUserSkills(initialSkills, userA))

        val afterUpload = initialSkills + makeSkill("s3", userId = userA, skillType = Skill.TYPE_RESOURCE)
        assertEquals(3, UserStatsRepository.countUniqueActiveUserSkills(afterUpload, userA))
    }

    // Scenario 8: Deleting or deactivating a skill decrements Skills count
    @Test
    fun testDeletingOrDeactivatingSkillDecrementsCount() {
        val activeSkills = listOf(
            makeSkill("s1", userId = userA),
            makeSkill("s2", userId = userA),
            makeSkill("s3", userId = userA)
        )
        assertEquals(3, UserStatsRepository.countUniqueActiveUserSkills(activeSkills, userA))

        val afterSoftDeleteAndDeactivate = listOf(
            makeSkill("s1", userId = userA),
            makeSkill("s2", userId = userA, isActive = false, isDeleted = true),
            makeSkill("s3", userId = userA, isActive = false, isDeleted = false)
        )
        assertEquals(1, UserStatsRepository.countUniqueActiveUserSkills(afterSoftDeleteAndDeactivate, userA))
        assertEquals(1, UserStatsRepository.calculateTotalSkillsCount(totalOwnedCount = 3L, excludedDeletedOrInactiveCount = 2L))
    }

    // Scenario 9: Creating a new trade increments Trades count
    @Test
    fun testCreatingTradeIncrementsCount() {
        val before = listOf(
            makeTrade("t1", requesterId = userA, receiverId = userB, status = TradeStatus.COMPLETED)
        )
        assertEquals(1, UserStatsRepository.countUniqueUserTrades(before, userA))

        val afterNewTrade = before + makeTrade("t2", requesterId = userA, receiverId = userC, status = TradeStatus.PENDING)
        assertEquals(2, UserStatsRepository.countUniqueUserTrades(afterNewTrade, userA))
    }

    // Scenario 10: Cancelled, rejected, expired, and historical trades remain in lifetime total
    @Test
    fun testCancelledRejectedExpiredAndCompletedTradesAllIncludedInLifetimeTotal() {
        val allStatusTrades = listOf(
            makeTrade("t_pending", status = TradeStatus.PENDING),
            makeTrade("t_accepted", status = TradeStatus.ACCEPTED),
            makeTrade("t_scheduled", status = TradeStatus.SCHEDULE_FINALIZED),
            makeTrade("t_completed", status = TradeStatus.COMPLETED),
            makeTrade("t_cancelled", status = TradeStatus.CANCELLED),
            makeTrade("t_rejected", status = TradeStatus.REJECTED),
            makeTrade("t_expired", status = TradeStatus.EXPIRED),
            makeTrade("t_countered", status = TradeStatus.COUNTER_PROPOSED),
            Trade(id = "t_legacy_historical", requesterId = userB, receiverId = userA, status = "HISTORICAL")
        )

        assertEquals(9, UserStatsRepository.countUniqueUserTrades(allStatusTrades, userA))
    }

    // Scenario 11: Persistence/reopen & rating display formatting behave consistently
    @Test
    fun testLoadingErrorAndPersistedDisplayFormatting() {
        assertEquals(UserStatsRepository.LOADING_TEXT, UserStatsRepository.formatStatCount(0, isLoading = true, locale = Locale.US))
        assertEquals(UserStatsRepository.LOADING_TEXT, UserStatsRepository.formatRatingValue(4.8f, isLoading = true, locale = Locale.US))
        assertEquals(UserStatsRepository.ERROR_TEXT, UserStatsRepository.formatStatCount(0, isLoading = false, hasError = true, locale = Locale.US))
        assertEquals("8", UserStatsRepository.formatStatCount(8, isLoading = false, hasError = false, locale = Locale.US))
        assertEquals("4.8", UserStatsRepository.formatRatingValue(4.8f, isLoading = false, locale = Locale.US))
    }

    // Scenario 12: Switching accounts keeps each user's stats isolated and resets empty/placeholder users
    @Test
    fun testAccountSwitchIsolationAndBlankEmailSafety() {
        val mixedTrades = (1..8).map { makeTrade("a_$it", requesterId = userA, receiverId = userC) } +
            (1..2).map { makeTrade("b_$it", requesterId = userB, receiverId = userC) }
        val mixedSkills = (1..5).map { makeSkill("as_$it", userId = userA) } +
            makeSkill("bs_1", userId = userB)

        assertEquals(8, UserStatsRepository.countUniqueUserTrades(mixedTrades, userA))
        assertEquals(5, UserStatsRepository.countUniqueActiveUserSkills(mixedSkills, userA))

        assertEquals(2, UserStatsRepository.countUniqueUserTrades(mixedTrades, userB))
        assertEquals(1, UserStatsRepository.countUniqueActiveUserSkills(mixedSkills, userB))

        assertEquals(0, UserStatsRepository.countUniqueUserTrades(mixedTrades, ""))
        assertEquals(0, UserStatsRepository.countUniqueActiveUserSkills(mixedSkills, UserStatsRepository.PLACEHOLDER_EMAIL))
    }

    // Scenario 13: Large counts beyond typical page sizes format cleanly without truncation
    @Test
    fun testLargeCountsFormatAndAggregateCleanly() {
        val largeTrades = (1..250).map { makeTrade("lt_$it", requesterId = userA, receiverId = userB) }
        val largeSkills = (1..120).map { makeSkill("ls_$it", userId = userA) }

        assertEquals(250, UserStatsRepository.countUniqueUserTrades(largeTrades, userA))
        assertEquals(120, UserStatsRepository.countUniqueActiveUserSkills(largeSkills, userA))

        val formattedTrades = UserStatsRepository.formatStatCount(1250, locale = Locale.US)
        val formattedSkills = UserStatsRepository.formatStatCount(10500, locale = Locale.US)
        assertEquals("1,250", formattedTrades)
        assertEquals("10,500", formattedSkills)
        assertEquals(
            1250,
            UserStatsRepository.calculateTotalTradesCount(requesterCount = 800L, receiverCount = 460L, selfTradesCount = 10L)
        )
    }
}
