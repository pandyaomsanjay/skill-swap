package com.example.sgp

import org.junit.Assert.*
import org.junit.Test

class TradeMultipleSessionsUnitTest {

    private val oneHour = 60 * 60 * 1000L
    private val futureBaseTime = System.currentTimeMillis() + 24 * oneHour // Tomorrow

    @Test
    fun testBackwardCompatibilitySingleSessionTrade() {
        // Legacy single-session trade with only proposedSchedule populated
        val legacyTrade = Trade(
            id = "trade_legacy_1",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            proposedSchedule = futureBaseTime,
            counterSchedule = 0L,
            finalizedSchedule = 0L,
            sessions = emptyList(),
            counterSessions = emptyList(),
            finalizedSessions = emptyList()
        )

        // effectiveProposedSessions synthesizes a TradeSession
        val proposedSessions = legacyTrade.effectiveProposedSessions
        assertEquals(1, proposedSessions.size)
        assertEquals(futureBaseTime, proposedSessions[0].startMillis)
        assertEquals(60, proposedSessions[0].durationMinutes)
        assertEquals(futureBaseTime + 60 * 60 * 1000L, proposedSessions[0].effectiveEndMillis)
        assertEquals(1, legacyTrade.sessionCount)
        assertFalse(legacyTrade.hasCounterSchedule)

        // effectiveSessions returns proposed sessions when no counter or finalization
        assertEquals(1, legacyTrade.effectiveSessions.size)
        assertEquals(futureBaseTime, legacyTrade.effectiveSessions[0].startMillis)
    }

    @Test
    fun testMultiSessionTradeCreationAndOrdering() {
        val s1 = TradeSession(
            id = "sess_1",
            startMillis = futureBaseTime,
            durationMinutes = 60,
            endMillis = futureBaseTime + 60 * 60 * 1000L,
            status = TradeSessionStatus.PROPOSED.value
        )
        val s2 = TradeSession(
            id = "sess_2",
            startMillis = futureBaseTime + 3 * oneHour,
            durationMinutes = 90,
            endMillis = futureBaseTime + 3 * oneHour + 90 * 60 * 1000L,
            status = TradeSessionStatus.PROPOSED.value
        )
        val s3 = TradeSession(
            id = "sess_3",
            startMillis = futureBaseTime + 24 * oneHour,
            durationMinutes = 45,
            endMillis = futureBaseTime + 24 * oneHour + 45 * 60 * 1000L,
            status = TradeSessionStatus.PROPOSED.value
        )

        val multiTrade = Trade(
            id = "trade_multi_1",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            requestedResourceId = "res_req_456",
            exchangeMethod = ExchangeMethod.MATERIAL.value,
            offeredResourceId = "res_123",
            sessions = listOf(s1, s2, s3)
        )

        assertEquals(3, multiTrade.sessionCount)
        assertEquals(3, multiTrade.effectiveProposedSessions.size)
        assertNull(TradeValidator.validateSessions(multiTrade.sessions))
        assertNull(TradeValidator.validateNewTrade(multiTrade))
    }

    @Test
    fun testOverlappingSessionDetection() {
        val s1 = TradeSession(
            id = "sess_1",
            startMillis = futureBaseTime,
            durationMinutes = 60,
            endMillis = futureBaseTime + 60 * 60 * 1000L
        )
        // Overlaps s1 by starting 30 minutes in
        val s2Overlapping = TradeSession(
            id = "sess_2",
            startMillis = futureBaseTime + 30 * 60 * 1000L,
            durationMinutes = 60,
            endMillis = futureBaseTime + 90 * 60 * 1000L
        )

        val err = TradeValidator.validateSessions(listOf(s1, s2Overlapping))
        assertNotNull(err)
        assertTrue(err!!.contains("overlap", ignoreCase = true))

        // Non-overlapping: starts immediately after s1 ends
        val s2Adjacent = TradeSession(
            id = "sess_2_adj",
            startMillis = futureBaseTime + 60 * 60 * 1000L,
            durationMinutes = 60,
            endMillis = futureBaseTime + 120 * 60 * 1000L
        )
        assertNull(TradeValidator.validateSessions(listOf(s1, s2Adjacent)))
    }

    @Test
    fun testPastSessionRejection() {
        val pastSession = TradeSession(
            id = "sess_past",
            startMillis = System.currentTimeMillis() - 10000L,
            durationMinutes = 60,
            endMillis = System.currentTimeMillis() + 50 * 60 * 1000L
        )

        val err = TradeValidator.validateSessions(listOf(pastSession))
        assertEquals(TradeValidator.ERR_PAST_TIME, err)
    }

    @Test
    fun testInvalidDurationRejection() {
        val invalidDuration = TradeSession(
            id = "sess_bad_dur",
            startMillis = futureBaseTime,
            durationMinutes = 0
        )
        val err = TradeValidator.validateSessions(listOf(invalidDuration))
        assertEquals("Session duration must be greater than zero.", err)
    }

    @Test
    fun testCounterOfferOptionsValidation() {
        // 1. Points only counter
        val pointsErr = TradeValidator.validateCounterOffer(
            counterExchangeMethod = ExchangeMethod.POINTS.value,
            counterPoints = 50,
            counterRequestedResourceId = "",
            counterOfferedResourceId = ""
        )
        assertNull(pointsErr)

        // Points <= 0 should fail
        val zeroPointsErr = TradeValidator.validateCounterOffer(
            counterExchangeMethod = ExchangeMethod.POINTS.value,
            counterPoints = 0,
            counterRequestedResourceId = "",
            counterOfferedResourceId = ""
        )
        assertEquals(TradeValidator.ERR_COUNTER_POINTS_POSITIVE, zeroPointsErr)

        // 2. Material only counter
        val materialErr = TradeValidator.validateCounterOffer(
            counterExchangeMethod = ExchangeMethod.MATERIAL.value,
            counterPoints = 0,
            counterRequestedResourceId = "req_1",
            counterOfferedResourceId = "off_1"
        )
        assertNull(materialErr)

        // 3. Schedule-only counter (exchange method is blank)
        val s1 = TradeSession(
            id = "sess_c1",
            startMillis = futureBaseTime + 5 * oneHour,
            durationMinutes = 60
        )
        val scheduleOnlyErr = TradeValidator.validateCounterOffer(
            counterExchangeMethod = "",
            counterPoints = 0,
            counterRequestedResourceId = "",
            counterOfferedResourceId = "",
            counterSessions = listOf(s1)
        )
        assertNull(scheduleOnlyErr)

        // 4. Empty counter (neither terms nor schedule) should fail
        val emptyErr = TradeValidator.validateCounterOffer(
            counterExchangeMethod = "",
            counterPoints = 0,
            counterRequestedResourceId = "",
            counterOfferedResourceId = "",
            counterSessions = emptyList(),
            newSchedule = 0L
        )
        assertEquals(TradeValidator.ERR_NO_COUNTER, emptyErr)
    }

    @Test
    fun testCounterScheduleSessionModifications() {
        val orig1 = TradeSession(
            id = "sess_1",
            startMillis = futureBaseTime,
            durationMinutes = 60,
            endMillis = futureBaseTime + 60 * 60 * 1000L,
            status = TradeSessionStatus.PROPOSED.value
        )
        val orig2 = TradeSession(
            id = "sess_2",
            startMillis = futureBaseTime + 3 * oneHour,
            durationMinutes = 60,
            endMillis = futureBaseTime + 4 * oneHour,
            status = TradeSessionStatus.PROPOSED.value
        )

        val trade = Trade(
            id = "trade_1",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            sessions = listOf(orig1, orig2)
        )

        // Counter modifies sess_1, removes sess_2, and adds sess_3
        val modified1 = orig1.copy(
            startMillis = futureBaseTime + 1 * oneHour,
            endMillis = futureBaseTime + 2 * oneHour,
            status = TradeSessionStatus.COUNTERED.value,
            isModifiedInCounter = true
        )
        val added3 = TradeSession(
            id = "sess_3",
            startMillis = futureBaseTime + 5 * oneHour,
            durationMinutes = 90,
            endMillis = futureBaseTime + 6 * oneHour + 30 * 60 * 1000L,
            status = TradeSessionStatus.COUNTERED.value,
            isModifiedInCounter = true
        )

        val counterSessions = listOf(modified1, added3)
        assertNull(TradeValidator.validateCounterSessions(counterSessions))

        val counteredTrade = trade.copy(
            status = TradeStatus.COUNTER_PROPOSED.value,
            counterSessions = counterSessions,
            counterSchedule = modified1.startMillis
        )

        assertTrue(counteredTrade.hasCounterSchedule)
        assertEquals(2, counteredTrade.effectiveCounterSessions.size)
        assertEquals(modified1.startMillis, counteredTrade.effectiveCounterSessions[0].startMillis)
        assertTrue(counteredTrade.effectiveCounterSessions[0].isModifiedInCounter)
        assertEquals(added3.startMillis, counteredTrade.effectiveCounterSessions[1].startMillis)

        // Finalizing the counter sessions
        val finalizedSessions = counterSessions.map { it.copy(status = TradeSessionStatus.CONFIRMED.value) }
        val finalizedTrade = counteredTrade.copy(
            status = TradeStatus.SCHEDULE_FINALIZED.value,
            finalizedSessions = finalizedSessions,
            finalizedSchedule = finalizedSessions.first().startMillis
        )

        assertEquals(2, finalizedTrade.effectiveSessions.size)
        assertEquals(TradeSessionStatus.CONFIRMED.value, finalizedTrade.effectiveSessions[0].status)
        assertEquals(TradeSessionStatus.CONFIRMED.value, finalizedTrade.effectiveSessions[1].status)
    }

    @Test
    fun testTradeSessionFormattingHelpers() {
        val session = TradeSession(
            id = "sess_format",
            startMillis = 1795000000000L, // Fixed timestamp for deterministic formatting
            durationMinutes = 75,
            endMillis = 1795000000000L + 75 * 60 * 1000L
        )

        assertFalse(session.formattedDate.isBlank())
        assertFalse(session.formattedFullDate.isBlank())
        assertTrue(session.formattedTimeRange.contains("–") || session.formattedTimeRange.contains("-"))
        assertTrue(session.displayString().contains("75 min"))
        assertTrue(session.displayString(1).contains("Session 1"))
    }

    @Test
    fun testMaterialTradeResourceValidation() {
        val s1 = TradeSession(
            id = "sess_1",
            startMillis = futureBaseTime,
            durationMinutes = 60,
            endMillis = futureBaseTime + 60 * 60 * 1000L
        )

        // 1. Material offer with blank offeredResourceId should fail
        val tradeNoResource = Trade(
            id = "trade_no_res",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            requestedResourceId = "res_requested_1",
            exchangeMethod = ExchangeMethod.MATERIAL.value,
            offeredResourceId = "",
            sessions = listOf(s1)
        )
        assertEquals(TradeValidator.ERR_NO_RESOURCE, TradeValidator.validateNewTrade(tradeNoResource))

        // 2. Material offer with valid distinct resource should succeed
        val tradeValidResource = tradeNoResource.copy(
            offeredResourceId = "res_offered_2",
            offeredResourceTitle = "Kotlin Advanced Architecture",
            offeredResourceType = TradeResourceType.VIDEO.name
        )
        assertNull(TradeValidator.validateNewTrade(tradeValidResource))
        assertEquals("${TradeResourceType.VIDEO.emoji} Kotlin Advanced Architecture", tradeValidResource.offerDisplay())
    }

    @Test
    fun testPointsVsMaterialSwitchingValidation() {
        val s1 = TradeSession(
            id = "sess_1",
            startMillis = futureBaseTime,
            durationMinutes = 60,
            endMillis = futureBaseTime + 60 * 60 * 1000L
        )

        val baseTrade = Trade(
            id = "trade_switch",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            requestedResourceId = "res_requested_1",
            requestedResourceTitle = "Guitar Basics",
            sessions = listOf(s1)
        )

        // Material path
        val materialTrade = baseTrade.copy(
            exchangeMethod = ExchangeMethod.MATERIAL.value,
            offeredResourceId = "my_piano_course",
            offeredResourceTitle = "Piano 101",
            offeredResourceType = TradeResourceType.COURSE.name
        )
        assertNull(TradeValidator.validateNewTrade(materialTrade))
        assertEquals("${TradeResourceType.COURSE.emoji} Piano 101", materialTrade.offerDisplay())

        // Switching to Points path with 0 points fails
        val pointsZeroTrade = materialTrade.copy(
            exchangeMethod = ExchangeMethod.POINTS.value,
            offeredPoints = 0
        )
        assertEquals(TradeValidator.ERR_NO_POINTS, TradeValidator.validateNewTrade(pointsZeroTrade))

        // Points path with 150 points succeeds
        val pointsValidTrade = pointsZeroTrade.copy(
            offeredPoints = 150
        )
        assertNull(TradeValidator.validateNewTrade(pointsValidTrade))
        assertEquals("150 points", pointsValidTrade.offerDisplay())

        // Switching back to Material path succeeds and preserves sessions
        val backToMaterial = pointsValidTrade.copy(
            exchangeMethod = ExchangeMethod.MATERIAL.value
        )
        assertNull(TradeValidator.validateNewTrade(backToMaterial))
        assertEquals("${TradeResourceType.COURSE.emoji} Piano 101", backToMaterial.offerDisplay())
        assertEquals(1, backToMaterial.sessions.size)
        assertEquals(s1.startMillis, backToMaterial.sessions[0].startMillis)
    }
}
