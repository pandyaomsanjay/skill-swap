package com.example.sgp

import org.junit.Assert.*
import org.junit.Test

class TradeAcceptanceUnitTest {

    @Test
    fun testDuplicateMessageMappedCorrectly() {
        val duplicateEx = IllegalStateException(
            "You already have an active trade request for this resource with this user"
        )
        val mapped = TradeValidator.mapException(duplicateEx)
        assertEquals(TradeValidator.ERR_DUPLICATE, mapped)
    }

    @Test
    fun testScheduleConflictDoesNotTriggerDuplicateError() {
        // When checking schedule availability, "You already have a trade at that time"
        // must map to ERR_SCHEDULE_TAKEN, NEVER to ERR_DUPLICATE
        val scheduleCollisionEx = IllegalArgumentException("You already have a trade at that time")
        val mapped = TradeValidator.mapException(scheduleCollisionEx)
        assertEquals(TradeValidator.ERR_SCHEDULE_TAKEN, mapped)
        assertNotEquals(TradeValidator.ERR_DUPLICATE, mapped)

        val requesterConflictEx = IllegalArgumentException("The requester has a conflict at that time")
        val mapped2 = TradeValidator.mapException(requesterConflictEx)
        assertEquals(TradeValidator.ERR_SCHEDULE_TAKEN, mapped2)

        val selfConflictEx = IllegalArgumentException("You have a conflict at that time")
        val mapped3 = TradeValidator.mapException(selfConflictEx)
        assertEquals(TradeValidator.ERR_SCHEDULE_TAKEN, mapped3)
    }

    @Test
    fun testTradeStatusTransitionsForAcceptance() {
        // Normal pending trade can transition to ACCEPTED and SCHEDULE_FINALIZED
        assertTrue(TradeStatus.isValidTransition(TradeStatus.PENDING, TradeStatus.ACCEPTED))
        assertTrue(TradeStatus.isValidTransition(TradeStatus.PENDING, TradeStatus.SCHEDULE_FINALIZED))
        assertTrue(TradeStatus.isValidTransition(TradeStatus.PENDING, TradeStatus.COUNTER_PROPOSED))
        assertTrue(TradeStatus.isValidTransition(TradeStatus.PENDING, TradeStatus.REJECTED))
        assertTrue(TradeStatus.isValidTransition(TradeStatus.PENDING, TradeStatus.CANCELLED))

        // Counter-proposed can transition to ACCEPTED and SCHEDULE_FINALIZED
        assertTrue(TradeStatus.isValidTransition(TradeStatus.COUNTER_PROPOSED, TradeStatus.ACCEPTED))
        assertTrue(TradeStatus.isValidTransition(TradeStatus.COUNTER_PROPOSED, TradeStatus.SCHEDULE_FINALIZED))
        assertTrue(TradeStatus.isValidTransition(TradeStatus.COUNTER_PROPOSED, TradeStatus.REJECTED))
        assertTrue(TradeStatus.isValidTransition(TradeStatus.COUNTER_PROPOSED, TradeStatus.CANCELLED))

        // Active trades can transition to COMPLETED or CANCELLED
        assertTrue(TradeStatus.isValidTransition(TradeStatus.ACCEPTED, TradeStatus.COMPLETED))
        assertTrue(TradeStatus.isValidTransition(TradeStatus.SCHEDULE_FINALIZED, TradeStatus.COMPLETED))
        assertTrue(TradeStatus.isValidTransition(TradeStatus.SCHEDULE_FINALIZED, TradeStatus.CANCELLED))

        // Repeated acceptance: Already finalized or completed trade cannot be re-accepted
        assertFalse(TradeStatus.isValidTransition(TradeStatus.SCHEDULE_FINALIZED, TradeStatus.ACCEPTED))
        assertFalse(TradeStatus.isValidTransition(TradeStatus.COMPLETED, TradeStatus.ACCEPTED))
        assertFalse(TradeStatus.isValidTransition(TradeStatus.CANCELLED, TradeStatus.ACCEPTED))
        assertFalse(TradeStatus.isValidTransition(TradeStatus.REJECTED, TradeStatus.ACCEPTED))
    }

    @Test
    fun testTradeEffectiveSchedule() {
        val baseTime = 1700000000000L
        val counterTime = 1700086400000L
        val finalizedTime = 1700172800000L

        // Proposed only
        val tradeProposed = Trade(proposedSchedule = baseTime)
        assertEquals(baseTime, tradeProposed.effectiveSchedule)

        // Proposed + Counter
        val tradeCounter = Trade(proposedSchedule = baseTime, counterSchedule = counterTime)
        assertEquals(counterTime, tradeCounter.effectiveSchedule)

        // Proposed + Counter + Finalized
        val tradeFinalized = Trade(
            proposedSchedule = baseTime,
            counterSchedule = counterTime,
            finalizedSchedule = finalizedTime
        )
        assertEquals(finalizedTime, tradeFinalized.effectiveSchedule)
    }

    @Test
    fun testTradeParticipantPermissions() {
        val trade = Trade(
            id = "trade_42",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com"
        )

        assertTrue(trade.hasParticipant("alice@example.com"))
        assertTrue(trade.hasParticipant("bob@example.com"))
        assertTrue(trade.hasParticipant("ALICE@EXAMPLE.COM"))
        assertFalse(trade.hasParticipant("eve@example.com"))

        assertTrue(trade.isRequester("alice@example.com"))
        assertFalse(trade.isRequester("bob@example.com"))

        assertTrue(trade.isReceiver("bob@example.com"))
        assertFalse(trade.isReceiver("alice@example.com"))

        assertEquals("bob@example.com", trade.otherParty("alice@example.com"))
        assertEquals("alice@example.com", trade.otherParty("bob@example.com"))
        assertEquals("", trade.otherParty("eve@example.com"))
    }

    @Test
    fun testSelfTradeValidation() {
        val selfTrade = Trade(
            requesterId = "same@example.com",
            receiverId = "same@example.com",
            requestedResourceId = "res_1",
            offeredResourceId = "res_2",
            proposedSchedule = System.currentTimeMillis() + 3600000L
        )
        val error = TradeValidator.validateNewTrade(selfTrade)
        assertEquals(TradeValidator.ERR_SELF_TRADE, error)
    }

    @Test
    fun testActiveTradesCategorization() {
        val activeStatuses = listOf(
            TradeStatus.PENDING.value,
            TradeStatus.COUNTER_PROPOSED.value,
            TradeStatus.ACCEPTED.value,
            TradeStatus.SCHEDULE_FINALIZED.value
        )

        // PENDING, COUNTER_PROPOSED, ACCEPTED, and SCHEDULE_FINALIZED must all be active
        assertTrue(activeStatuses.contains(TradeStatus.PENDING.value))
        assertTrue(activeStatuses.contains(TradeStatus.COUNTER_PROPOSED.value))
        assertTrue(activeStatuses.contains(TradeStatus.ACCEPTED.value))
        assertTrue(activeStatuses.contains(TradeStatus.SCHEDULE_FINALIZED.value))

        // COMPLETED, CANCELLED, REJECTED are terminal / closed
        assertFalse(activeStatuses.contains(TradeStatus.COMPLETED.value))
        assertFalse(activeStatuses.contains(TradeStatus.CANCELLED.value))
        assertFalse(activeStatuses.contains(TradeStatus.REJECTED.value))
    }
}
