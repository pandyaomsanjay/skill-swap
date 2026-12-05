package com.example.sgp

import org.junit.Assert.*
import org.junit.Test

class CreatorEarningsUnitTest {

    private val creatorEmail = "creatorA@example.com"
    private val creatorName = "Creator A"
    private val creatorUid = "uid_creator_a"

    private val buyerEmail = "buyerB@example.com"
    private val buyerName = "Buyer B"
    private val buyerUid = "uid_buyer_b"

    private val singleSkill = Skill(
        id = "skill_html_1",
        userId = creatorEmail,
        userName = creatorName,
        creatorUid = creatorUid,
        title = "HTML Skill",
        category = "Technology",
        credits = 10,
        skillType = Skill.TYPE_SINGLE,
        videoUrl = "https://example.com/html.mp4"
    )

    private val playlistSkill = Skill(
        id = "playlist_web_1",
        userId = creatorEmail,
        userName = creatorName,
        creatorUid = creatorUid,
        title = "Full Web Playlist",
        category = "Technology",
        credits = 10,
        skillType = Skill.TYPE_PLAYLIST,
        demoVideoUrl = "https://example.com/demo.mp4",
        demoVideoCredits = 3,
        videoCount = 3,
        videos = listOf(
            PlaylistVideo(id = "v1", title = "Video 1", credits = 2),
            PlaylistVideo(id = "v2", title = "CSS Video", credits = 5),
            PlaylistVideo(id = "v3", title = "JS Video", credits = 8)
        ),
        videoPrices = mapOf("v1" to 2, "v2" to 5, "v3" to 8)
    )

    @Test
    fun testIndividualSkillPurchaseTransfersExactCreditsAndBuildsBothLedgerRows() {
        val result = PurchaseLogic.validatePurchase(
            skill = singleSkill,
            purchaseType = PurchaseType.INDIVIDUAL_SKILL,
            clientExpectedPrice = 10,
            buyerUid = buyerUid,
            buyerEmail = buyerEmail,
            buyerDocId = buyerUid,
            creatorDocId = creatorUid,
            buyerBalance = 50,
            alreadyOwned = false,
            fullPlaylistOwned = false
        )

        assertTrue(result.isSuccess)
        val price = result.getOrThrow()
        assertEquals(10, price)

        val purchaseId = PurchaseLogic.buildPurchaseId(buyerUid, PurchaseType.INDIVIDUAL_SKILL, singleSkill.id)
        val (buyerTx, creatorTx) = PurchaseLogic.buildPurchaseTransactions(
            purchaseId = purchaseId,
            purchaseType = PurchaseType.INDIVIDUAL_SKILL,
            contentId = singleSkill.id,
            contentTitle = singleSkill.title,
            playlistId = "",
            videoId = "",
            buyerEmail = buyerEmail,
            buyerUid = buyerUid,
            buyerName = buyerName,
            creatorEmail = creatorEmail,
            creatorUid = creatorUid,
            creatorName = creatorName,
            amount = price,
            timestamp = 1700000000000L
        )

        assertEquals(buyerEmail, buyerTx.userId)
        assertEquals(-10, buyerTx.amount)
        assertEquals("BUYER", buyerTx.role)
        assertEquals("Purchased HTML Skill", buyerTx.displayTitle)

        assertEquals(creatorEmail, creatorTx.userId)
        assertEquals(10, creatorTx.amount)
        assertEquals("CREATOR", creatorTx.role)
        assertTrue(creatorTx.isCreatorEarning)
        assertEquals("HTML Skill purchased by Buyer B", creatorTx.displayTitle)
    }

    @Test
    fun testIndividualPlaylistVideoPurchasesAreIndependent() {
        // Purchase Video 2 (5 credits)
        val v2Result = PurchaseLogic.validatePurchase(
            skill = playlistSkill,
            purchaseType = PurchaseType.INDIVIDUAL_VIDEO,
            videoId = "v2",
            clientExpectedPrice = 5,
            buyerUid = buyerUid,
            buyerEmail = buyerEmail,
            buyerDocId = buyerUid,
            creatorDocId = creatorUid,
            buyerBalance = 20,
            alreadyOwned = false,
            fullPlaylistOwned = false
        )
        assertTrue(v2Result.isSuccess)
        assertEquals(5, v2Result.getOrThrow())

        // Purchase Video 3 separately (8 credits)
        val v3Result = PurchaseLogic.validatePurchase(
            skill = playlistSkill,
            purchaseType = PurchaseType.INDIVIDUAL_VIDEO,
            videoId = "v3",
            clientExpectedPrice = 8,
            buyerUid = buyerUid,
            buyerEmail = buyerEmail,
            buyerDocId = buyerUid,
            creatorDocId = creatorUid,
            buyerBalance = 15,
            alreadyOwned = false,
            fullPlaylistOwned = false
        )
        assertTrue(v3Result.isSuccess)
        assertEquals(8, v3Result.getOrThrow())

        val pid2 = PurchaseLogic.buildPurchaseId(buyerUid, PurchaseType.INDIVIDUAL_VIDEO, playlistSkill.id, "v2")
        val pid3 = PurchaseLogic.buildPurchaseId(buyerUid, PurchaseType.INDIVIDUAL_VIDEO, playlistSkill.id, "v3")
        assertNotEquals("Each video must have its own unique idempotent purchaseId", pid2, pid3)
    }

    @Test
    fun testFullPlaylistPurchaseBlocksSeparateIndividualVideoCharges() {
        val fullResult = PurchaseLogic.validatePurchase(
            skill = playlistSkill,
            purchaseType = PurchaseType.FULL_PLAYLIST,
            clientExpectedPrice = 10,
            buyerUid = buyerUid,
            buyerEmail = buyerEmail,
            buyerDocId = buyerUid,
            creatorDocId = creatorUid,
            buyerBalance = 30,
            alreadyOwned = false,
            fullPlaylistOwned = false
        )
        assertTrue(fullResult.isSuccess)
        assertEquals(10, fullResult.getOrThrow())

        // Subsequent individual video purchase must be rejected when full playlist is owned
        val subsequentVideoResult = PurchaseLogic.validatePurchase(
            skill = playlistSkill,
            purchaseType = PurchaseType.INDIVIDUAL_VIDEO,
            videoId = "v2",
            clientExpectedPrice = 5,
            buyerUid = buyerUid,
            buyerEmail = buyerEmail,
            buyerDocId = buyerUid,
            creatorDocId = creatorUid,
            buyerBalance = 20,
            alreadyOwned = false,
            fullPlaylistOwned = true
        )
        assertTrue(subsequentVideoResult.isFailure)
        assertEquals("You already own this playlist", subsequentVideoResult.exceptionOrNull()?.message)
    }

    @Test
    fun testPaidAndFreeDemoVideoRules() {
        // Paid demo (3 credits)
        val paidDemoResult = PurchaseLogic.validatePurchase(
            skill = playlistSkill,
            purchaseType = PurchaseType.DEMO_VIDEO,
            videoId = "demo",
            clientExpectedPrice = 3,
            buyerUid = buyerUid,
            buyerEmail = buyerEmail,
            buyerDocId = buyerUid,
            creatorDocId = creatorUid,
            buyerBalance = 10,
            alreadyOwned = false,
            fullPlaylistOwned = false
        )
        assertTrue(paidDemoResult.isSuccess)
        assertEquals(3, paidDemoResult.getOrThrow())

        // Free demo (demoVideoCredits = 0) must not deduct or generate earnings
        val freeDemoPlaylist = playlistSkill.copy(demoVideoCredits = 0)
        val freeDemoResult = PurchaseLogic.validatePurchase(
            skill = freeDemoPlaylist,
            purchaseType = PurchaseType.DEMO_VIDEO,
            videoId = "demo",
            clientExpectedPrice = 0,
            buyerUid = buyerUid,
            buyerEmail = buyerEmail,
            buyerDocId = buyerUid,
            creatorDocId = creatorUid,
            buyerBalance = 10,
            alreadyOwned = false,
            fullPlaylistOwned = false
        )
        assertTrue(freeDemoResult.isFailure)
        assertEquals("This content is free", freeDemoResult.exceptionOrNull()?.message)
    }

    @Test
    fun testSecurityRulesSelfPurchaseDuplicateInsufficientAndTamperedPrice() {
        // 1. Self-purchase blocked (by email)
        val selfByEmail = PurchaseLogic.validatePurchase(
            skill = singleSkill,
            purchaseType = PurchaseType.INDIVIDUAL_SKILL,
            clientExpectedPrice = 10,
            buyerUid = "other_uid",
            buyerEmail = creatorEmail.uppercase(),
            buyerDocId = "other_uid",
            creatorDocId = creatorUid,
            buyerBalance = 100,
            alreadyOwned = false,
            fullPlaylistOwned = false
        )
        assertTrue(selfByEmail.isFailure)
        assertEquals("You cannot purchase your own content", selfByEmail.exceptionOrNull()?.message)

        // 2. Self-purchase blocked (by same doc ID)
        val selfByDoc = PurchaseLogic.validatePurchase(
            skill = singleSkill,
            purchaseType = PurchaseType.INDIVIDUAL_SKILL,
            clientExpectedPrice = 10,
            buyerUid = buyerUid,
            buyerEmail = buyerEmail,
            buyerDocId = creatorUid,
            creatorDocId = creatorUid,
            buyerBalance = 100,
            alreadyOwned = false,
            fullPlaylistOwned = false
        )
        assertTrue(selfByDoc.isFailure)
        assertEquals("You cannot purchase your own content", selfByDoc.exceptionOrNull()?.message)

        // 3. Duplicate purchase blocked
        val duplicate = PurchaseLogic.validatePurchase(
            skill = singleSkill,
            purchaseType = PurchaseType.INDIVIDUAL_SKILL,
            clientExpectedPrice = 10,
            buyerUid = buyerUid,
            buyerEmail = buyerEmail,
            buyerDocId = buyerUid,
            creatorDocId = creatorUid,
            buyerBalance = 100,
            alreadyOwned = true,
            fullPlaylistOwned = false
        )
        assertTrue(duplicate.isFailure)
        assertEquals("Already purchased", duplicate.exceptionOrNull()?.message)

        // 4. Insufficient balance / negative balance blocked
        val insufficient = PurchaseLogic.validatePurchase(
            skill = singleSkill,
            purchaseType = PurchaseType.INDIVIDUAL_SKILL,
            clientExpectedPrice = 10,
            buyerUid = buyerUid,
            buyerEmail = buyerEmail,
            buyerDocId = buyerUid,
            creatorDocId = creatorUid,
            buyerBalance = 9,
            alreadyOwned = false,
            fullPlaylistOwned = false
        )
        assertTrue(insufficient.isFailure)
        assertEquals("Insufficient credits", insufficient.exceptionOrNull()?.message)

        // 5. Tampered client price blocked (never trust client price)
        val tamperedPrice = PurchaseLogic.validatePurchase(
            skill = singleSkill,
            purchaseType = PurchaseType.INDIVIDUAL_SKILL,
            clientExpectedPrice = 1,
            buyerUid = buyerUid,
            buyerEmail = buyerEmail,
            buyerDocId = buyerUid,
            creatorDocId = creatorUid,
            buyerBalance = 100,
            alreadyOwned = false,
            fullPlaylistOwned = false
        )
        assertTrue(tamperedPrice.isFailure)
        assertEquals("The price has changed. Please refresh and try again.", tamperedPrice.exceptionOrNull()?.message)
    }

    @Test
    fun testCreatorEarningsSummaryAggregation() {
        val transactions = listOf(
            // Valid creator earnings across all 4 types
            PointTransaction(
                id = "t1", userId = creatorEmail, amount = 10, type = "EARNED", role = "CREATOR",
                purchaseType = PurchaseType.INDIVIDUAL_SKILL.value, contentTitle = "HTML Skill",
                buyerName = "User B", status = "COMPLETED", timestamp = 100L
            ),
            PointTransaction(
                id = "t2", userId = creatorEmail, amount = 5, type = "EARNED", role = "CREATOR",
                purchaseType = PurchaseType.INDIVIDUAL_VIDEO.value, contentTitle = "CSS Video",
                buyerName = "User B", status = "COMPLETED", timestamp = 200L
            ),
            PointTransaction(
                id = "t3", userId = creatorEmail, amount = 8, type = "EARNED", role = "CREATOR",
                purchaseType = PurchaseType.INDIVIDUAL_VIDEO.value, contentTitle = "JS Video",
                buyerName = "User C", status = "COMPLETED", timestamp = 300L
            ),
            PointTransaction(
                id = "t4", userId = creatorEmail, amount = 20, type = "EARNED", role = "CREATOR",
                purchaseType = PurchaseType.FULL_PLAYLIST.value, contentTitle = "Full Playlist",
                buyerName = "User D", status = "COMPLETED", timestamp = 400L
            ),
            PointTransaction(
                id = "t5", userId = creatorEmail, amount = 3, type = "EARNED", role = "CREATOR",
                purchaseType = PurchaseType.DEMO_VIDEO.value, contentTitle = "Demo Preview",
                buyerName = "User E", status = "COMPLETED", timestamp = 500L
            ),
            // Excluded: buyer spend row, trade earn row, and refunded earning
            PointTransaction(
                id = "t6", userId = creatorEmail, amount = -15, type = "SPENT", role = "BUYER",
                purchaseType = PurchaseType.FULL_PLAYLIST.value, status = "COMPLETED", timestamp = 600L
            ),
            PointTransaction(
                id = "t7", userId = creatorEmail, amount = 50, type = "EARNED", role = "TRADE",
                tradeId = "trade_99", status = "COMPLETED", timestamp = 700L
            ),
            PointTransaction(
                id = "t8", userId = creatorEmail, amount = 12, type = "EARNED", role = "CREATOR",
                purchaseType = PurchaseType.INDIVIDUAL_SKILL.value, status = "REFUNDED", timestamp = 800L
            )
        )

        val summary = PurchaseLogic.summarizeCreatorEarnings(transactions)
        assertEquals(46, summary.totalEarned)
        assertEquals(5, summary.totalPurchases)
        assertEquals(10, summary.skillEarnings)
        assertEquals(13, summary.videoEarnings)
        assertEquals(20, summary.playlistEarnings)
        assertEquals(3, summary.demoEarnings)
        assertEquals(listOf("t5", "t4", "t3", "t2", "t1"), summary.recentEarnings.map { it.id })
    }

    @Test
    fun testRefundValidationPreventsDuplicateRefundsAndNegativeCreatorBalance() {
        // Valid refund
        val ok = PurchaseLogic.validateRefund("COMPLETED", 10, creatorCurrentBalance = 25)
        assertTrue(ok.isSuccess)
        assertEquals(10, ok.getOrThrow())

        // Duplicate refund blocked
        val duplicate = PurchaseLogic.validateRefund("REFUNDED", 10, creatorCurrentBalance = 25)
        assertTrue(duplicate.isFailure)
        assertEquals("This purchase has already been refunded", duplicate.exceptionOrNull()?.message)

        // Insufficient creator balance blocked
        val insufficient = PurchaseLogic.validateRefund("COMPLETED", 10, creatorCurrentBalance = 5)
        assertTrue(insufficient.isFailure)
    }
}
