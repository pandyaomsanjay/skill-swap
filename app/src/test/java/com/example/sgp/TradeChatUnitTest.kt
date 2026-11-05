package com.example.sgp

import org.junit.Assert.*
import org.junit.Test

class TradeChatUnitTest {

    private val oneHour = 60 * 60 * 1000L
    private val futureBaseTime = System.currentTimeMillis() + 24 * oneHour // Tomorrow

    @Test
    fun testOnlyTradeParticipantsCanAccessChat() {
        val trade = Trade(
            id = "trade_001",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            status = TradeStatus.ACCEPTED.value,
            proposedSchedule = futureBaseTime
        )

        // Participants
        val aliceAccess = TradeChatManager.evaluateChatAccess(trade, "alice@example.com")
        assertTrue("Requester Alice should have access", aliceAccess is TradeChatManager.ChatAccess.Active)

        val bobAccess = TradeChatManager.evaluateChatAccess(trade, "bob@example.com")
        assertTrue("Receiver Bob should have access", bobAccess is TradeChatManager.ChatAccess.Active)

        // Case insensitivity
        val aliceUpper = TradeChatManager.evaluateChatAccess(trade, "ALICE@EXAMPLE.COM")
        assertTrue("Case-insensitive requester should have access", aliceUpper is TradeChatManager.ChatAccess.Active)

        // Non-participants
        val strangerAccess = TradeChatManager.evaluateChatAccess(trade, "eve@example.com")
        assertTrue("Non-participant Eve must be denied", strangerAccess is TradeChatManager.ChatAccess.Denied)

        val blankAccess = TradeChatManager.evaluateChatAccess(trade, "")
        assertTrue("Blank user must be denied", blankAccess is TradeChatManager.ChatAccess.Denied)
    }

    @Test
    fun testChatAccessDeniedForNonActiveTrades() {
        // PENDING trade
        val pendingTrade = Trade(
            id = "t_pending",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            status = TradeStatus.PENDING.value
        )
        val pendingAccess = TradeChatManager.evaluateChatAccess(pendingTrade, "alice@example.com")
        assertTrue("Pending trade must deny chat", pendingAccess is TradeChatManager.ChatAccess.Denied)

        // COUNTER_PROPOSED trade
        val counterTrade = Trade(
            id = "t_counter",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            status = TradeStatus.COUNTER_PROPOSED.value
        )
        val counterAccess = TradeChatManager.evaluateChatAccess(counterTrade, "alice@example.com")
        assertTrue("Counter-proposed trade must deny chat", counterAccess is TradeChatManager.ChatAccess.Denied)

        // REJECTED trade
        val rejectedTrade = Trade(
            id = "t_rejected",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            status = TradeStatus.REJECTED.value
        )
        val rejectedAccess = TradeChatManager.evaluateChatAccess(rejectedTrade, "alice@example.com")
        assertTrue("Rejected trade must deny chat", rejectedAccess is TradeChatManager.ChatAccess.Denied)

        // CANCELLED trade
        val cancelledTrade = Trade(
            id = "t_cancelled",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            status = TradeStatus.CANCELLED.value
        )
        val cancelledAccess = TradeChatManager.evaluateChatAccess(cancelledTrade, "alice@example.com")
        assertTrue("Cancelled trade must deny chat", cancelledAccess is TradeChatManager.ChatAccess.Denied)
    }

    @Test
    fun testAuthoritativeChatExpiryCalculationFromFinalSession() {
        val session1 = TradeSession(
            id = "s1",
            startMillis = futureBaseTime,
            durationMinutes = 60,
            endMillis = futureBaseTime + 60 * 60 * 1000L
        )
        val session2 = TradeSession(
            id = "s2",
            startMillis = futureBaseTime + 5 * oneHour,
            durationMinutes = 90,
            endMillis = futureBaseTime + 5 * oneHour + 90 * 60 * 1000L
        )

        val trade = Trade(
            id = "trade_multi",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            status = TradeStatus.SCHEDULE_FINALIZED.value,
            finalizedSessions = listOf(session1, session2)
        )

        val expectedFinalSessionEnd = session2.effectiveEndMillis
        val expectedDeadline = expectedFinalSessionEnd + TradeChatManager.CHAT_GRACE_PERIOD_MS

        val calculatedDeadline = TradeChatManager.calculateChatClosingDeadline(trade)
        assertEquals("Deadline must be exactly 24h after latest session end", expectedDeadline, calculatedDeadline)
    }

    @Test
    fun testReschedulingFinalSessionUpdatesClosingDeadline() {
        val originalSession = TradeSession(
            id = "s_orig",
            startMillis = futureBaseTime,
            durationMinutes = 60,
            endMillis = futureBaseTime + 60 * 60 * 1000L
        )
        val tradeOriginal = Trade(
            id = "t_resched",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            status = TradeStatus.SCHEDULE_FINALIZED.value,
            finalizedSessions = listOf(originalSession)
        )
        val origDeadline = TradeChatManager.calculateChatClosingDeadline(tradeOriginal)

        // Rescheduled session 3 days later
        val newBaseTime = futureBaseTime + 72 * oneHour
        val rescheduledSession = TradeSession(
            id = "s_resched",
            startMillis = newBaseTime,
            durationMinutes = 60,
            endMillis = newBaseTime + 60 * 60 * 1000L
        )
        val tradeRescheduled = tradeOriginal.copy(
            finalizedSessions = listOf(rescheduledSession)
        )
        val newDeadline = TradeChatManager.calculateChatClosingDeadline(tradeRescheduled)

        assertTrue("New deadline must extend when final session is pushed forward", newDeadline > origDeadline)
        assertEquals(rescheduledSession.effectiveEndMillis + TradeChatManager.CHAT_GRACE_PERIOD_MS, newDeadline)
    }

    @Test
    fun testChatTransitionsToReadOnlyAfterExpiry() {
        val pastSessionEnd = System.currentTimeMillis() - 48 * oneHour // Ended 2 days ago
        val pastSession = TradeSession(
            id = "s_past",
            startMillis = pastSessionEnd - 60 * 60 * 1000L,
            durationMinutes = 60,
            endMillis = pastSessionEnd
        )
        val expiredTrade = Trade(
            id = "t_expired",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            status = TradeStatus.SCHEDULE_FINALIZED.value,
            finalizedSessions = listOf(pastSession)
        )

        val access = TradeChatManager.evaluateChatAccess(expiredTrade, "alice@example.com")
        assertTrue("Trade past grace window must be ReadOnly", access is TradeChatManager.ChatAccess.ReadOnly)
    }

    @Test
    fun testCompletedTradeTransitionsToReadOnly() {
        val completedTrade = Trade(
            id = "t_completed",
            requesterId = "alice@example.com",
            receiverId = "bob@example.com",
            status = TradeStatus.COMPLETED.value,
            completedAt = System.currentTimeMillis() - 1000L
        )

        val access = TradeChatManager.evaluateChatAccess(completedTrade, "alice@example.com")
        assertTrue("Completed trade must be in ReadOnly mode", access is TradeChatManager.ChatAccess.ReadOnly)
    }

    @Test
    fun testMeetingLinkDetection() {
        // Google Meet
        val (meetUrl, meetPlatform) = TradeChatMessage.detectLinkInfo("Join with this link: https://meet.google.com/abc-defg-hij for our session")
        assertEquals("https://meet.google.com/abc-defg-hij", meetUrl)
        assertEquals("Google Meet", meetPlatform)

        // Microsoft Teams
        val (teamsUrl, teamsPlatform) = TradeChatMessage.detectLinkInfo("Teams link https://teams.microsoft.com/l/meetup-join/1234567")
        assertEquals("https://teams.microsoft.com/l/meetup-join/1234567", teamsUrl)
        assertEquals("Microsoft Teams", teamsPlatform)

        // Zoom
        val (zoomUrl, zoomPlatform) = TradeChatMessage.detectLinkInfo("Here is Zoom: https://zoom.us/j/987654321?pwd=abcd")
        assertEquals("https://zoom.us/j/987654321?pwd=abcd", zoomUrl)
        assertEquals("Zoom", zoomPlatform)

        // Generic Web URL
        val (webUrl, webPlatform) = TradeChatMessage.detectLinkInfo("Check this guide https://developer.android.com/kotlin")
        assertEquals("https://developer.android.com/kotlin", webUrl)
        assertEquals("Web Resource", webPlatform)

        // No URL
        val (noUrl, noPlatform) = TradeChatMessage.detectLinkInfo("Looking forward to our trade session tomorrow at 4 PM!")
        assertNull(noUrl)
        assertNull(noPlatform)
    }

    @Test
    fun testFileSizeFormatting() {
        assertEquals("0 B", TradeChatMessage.formatFileSize(0))
        assertEquals("500 B", TradeChatMessage.formatFileSize(500))
        assertEquals("2 KB", TradeChatMessage.formatFileSize(2048))
        assertEquals("15.5 MB", TradeChatMessage.formatFileSize((15.5 * 1024 * 1024).toLong()))
    }

    // ═══════════════════════════════════════════════════════════
    // PART 2 — delete tests
    // ═══════════════════════════════════════════════════════════

    @Test
    fun testEditingMessagesIsStillForbidden() {
        // Editing message content is still not allowed. Only the
        // "Delete for everyone" rewrite (deleted=true + cleared fields) is
        // permitted by the security rules, and that happens directly in
        // TradeChatActivity, not via the manager.
        try {
            TradeChatManager.editMessageForbidden()
            fail("Editing messages must throw UnsupportedOperationException")
        } catch (e: UnsupportedOperationException) {
            assertEquals("Editing trade chat messages is not permitted", e.message)
        }
    }

    @Test
    fun testNewMessagesDefaultToNotDeleted() {
        val message = TradeChatMessage(
            id = "m1",
            tradeId = "t1",
            senderId = "alice@example.com",
            senderName = "Alice",
            text = "Hello",
            timestamp = System.currentTimeMillis()
        )
        assertFalse("New messages must not be marked as deleted", message.deleted)
        assertTrue("New messages must have an empty deletedFor list", message.deletedFor.isEmpty())
    }

    @Test
    fun testDeletedForFilterHidesOnlyForRequestingUser() {
        // Mirrors the filter in TradeChatActivity.listenToTradeAndMessages:
        //   if (!msg.deletedFor.contains(currentUserEmail)) messages.add(msg)
        val alice = "alice@example.com"
        val bob = "bob@example.com"

        val visibleToAlice = TradeChatMessage(id = "m1", tradeId = "t1", senderId = bob, text = "Hi")
        val hiddenFromAlice = TradeChatMessage(
            id = "m2", tradeId = "t1", senderId = bob, text = "Hey",
            deletedFor = listOf(alice)
        )
        val hiddenFromAliceAndBob = TradeChatMessage(
            id = "m3", tradeId = "t1", senderId = bob, text = "Yo",
            deletedFor = listOf(alice, bob)
        )
        val all = listOf(visibleToAlice, hiddenFromAlice, hiddenFromAliceAndBob)

        val aliceVisible = all.filter { !it.deletedFor.contains(alice) }
        val bobVisible = all.filter { !it.deletedFor.contains(bob) }
        val eveVisible = all.filter { !it.deletedFor.contains("eve@example.com") }

        assertEquals(listOf("m1"), aliceVisible.map { it.id })
        assertEquals(listOf("m1", "m2"), bobVisible.map { it.id })
        assertEquals(3, eveVisible.size) // unrelated user sees all
    }

    @Test
    fun testDeleteForEveryoneOneHourWindow() {
        // Mirrors the check in TradeChatActivity.showMessageOptionsDialog:
        //   withinWindow = now - message.timestamp <= 1h
        val window = 60 * 60 * 1000L
        val now = System.currentTimeMillis()

        val fresh = TradeChatMessage(timestamp = now - 30 * 60 * 1000L)
        val borderline = TradeChatMessage(timestamp = now - window)
        val stale = TradeChatMessage(timestamp = now - window - 1L)

        assertTrue("30 min old must be within window", now - fresh.timestamp <= window)
        assertTrue("Exactly 1h old must be within window", now - borderline.timestamp <= window)
        assertFalse("1h + 1ms old must be outside window", now - stale.timestamp <= window)
    }
}