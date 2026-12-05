package com.example.sgp

import android.util.Log
import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.FirebaseFirestore

/**
 * Purchase categories supported by the content purchase and creator earnings system.
 */
enum class PurchaseType(val value: String, val label: String) {
    INDIVIDUAL_SKILL("INDIVIDUAL_SKILL", "Skill"),
    INDIVIDUAL_VIDEO("INDIVIDUAL_VIDEO", "Video"),
    FULL_PLAYLIST("FULL_PLAYLIST", "Full Playlist"),
    DEMO_VIDEO("DEMO_VIDEO", "Paid Demo");

    companion object {
        fun fromString(raw: String?): PurchaseType? {
            if (raw.isNullOrBlank()) return null
            return entries.firstOrNull { it.value.equals(raw, ignoreCase = true) }
        }
    }
}

/**
 * One row in the points history. Stored in Firestore collection "transactions".
 * amount > 0  => points earned / credited
 * amount < 0  => points spent / debited
 *
 * All new fields default safely so legacy transaction documents continue to deserialize cleanly.
 */
data class PointTransaction(
    val id: String = "",
    val userId: String = "",      // user's email (ledger owner: buyer for SPENT, creator for EARNED)
    val amount: Int = 0,
    val title: String = "",
    val type: String = "",        // "EARNED" | "SPENT" | "BONUS" | "PURCHASE" | "REFUND"
    val tradeId: String = "",
    val timestamp: Long = 0L,

    // ─── Content purchase & creator earnings metadata ───────────────────────────
    val purchaseId: String = "",
    val purchaseType: String = "",   // INDIVIDUAL_SKILL | INDIVIDUAL_VIDEO | FULL_PLAYLIST | DEMO_VIDEO
    val contentId: String = "",
    val contentTitle: String = "",
    val playlistId: String = "",
    val videoId: String = "",
    val buyerId: String = "",
    val buyerUid: String = "",
    val buyerName: String = "",
    val creatorId: String = "",
    val creatorUid: String = "",
    val creatorName: String = "",
    val pointsPaid: Int = 0,
    val status: String = "COMPLETED", // COMPLETED | REFUNDED | FAILED
    val role: String = ""             // BUYER | CREATOR | TRADE | TOPUP
) {
    @get:Exclude
    val isCreatorEarning: Boolean
        get() = amount > 0 &&
                !status.equals("REFUNDED", ignoreCase = true) &&
                !status.equals("FAILED", ignoreCase = true) &&
                (role.equals("CREATOR", ignoreCase = true) ||
                        (purchaseType.isNotBlank() && type.equals("EARNED", ignoreCase = true)))

    @get:Exclude
    val isBuyerPurchase: Boolean
        get() = role.equals("BUYER", ignoreCase = true) ||
                (purchaseType.isNotBlank() && type.equals("SPENT", ignoreCase = true))

    @get:Exclude
    val isRefunded: Boolean
        get() = status.equals("REFUNDED", ignoreCase = true)

    @get:Exclude
    val purchaseTypeLabel: String
        get() = PurchaseType.fromString(purchaseType)?.label ?: when {
            tradeId.isNotBlank() -> "Trade"
            type.equals("PURCHASE", ignoreCase = true) -> "Credit Top-Up"
            else -> "Points"
        }

    @get:Exclude
    val displayTitle: String
        get() = when {
            isCreatorEarning && contentTitle.isNotBlank() -> {
                val buyerLabel = buyerName.ifBlank { buyerId.substringBefore('@') }.ifBlank { "a learner" }
                "$contentTitle purchased by $buyerLabel"
            }
            isBuyerPurchase && contentTitle.isNotBlank() -> "Purchased $contentTitle"
            title.isNotBlank() -> title
            amount >= 0 -> "Points earned"
            else -> "Points spent"
        }

    @get:Exclude
    val displaySubtitleMeta: String
        get() = when {
            isCreatorEarning -> {
                val typeLabel = purchaseTypeLabel
                val statLabel = status.replaceFirstChar { it.uppercase() }
                "$typeLabel · $statLabel"
            }
            isBuyerPurchase -> {
                val creatorLabel = creatorName.ifBlank { creatorId.substringBefore('@') }
                val parts = listOfNotNull(
                    creatorLabel.takeIf { it.isNotBlank() }?.let { "by $it" },
                    purchaseTypeLabel,
                    status.replaceFirstChar { it.uppercase() }
                )
                parts.joinToString(" · ")
            }
            else -> ""
        }
}

/**
 * Aggregated earnings metrics for a creator, computed exclusively from real transactions.
 */
data class CreatorEarningsStats(
    val totalEarned: Int = 0,
    val totalPurchases: Int = 0,
    val skillEarnings: Int = 0,
    val videoEarnings: Int = 0,
    val playlistEarnings: Int = 0,
    val demoEarnings: Int = 0,
    val recentEarnings: List<PointTransaction> = emptyList()
)

/**
 * Pure, JVM-testable business rules for content purchase validation, idempotent IDs,
 * server-authoritative pricing, refund eligibility, and creator earnings aggregation.
 */
object PurchaseLogic {

    fun buildPurchaseId(
        buyerUid: String,
        purchaseType: PurchaseType,
        contentId: String,
        videoId: String = ""
    ): String {
        val safeBuyer = buyerUid.trim()
        val safeContent = contentId.trim()
        val safeVideo = videoId.trim()
        return when (purchaseType) {
            PurchaseType.FULL_PLAYLIST -> "full_${safeBuyer}_${safeContent}"
            PurchaseType.INDIVIDUAL_SKILL -> "skill_${safeBuyer}_${safeContent}"
            PurchaseType.DEMO_VIDEO -> "demo_${safeBuyer}_${safeContent}"
            PurchaseType.INDIVIDUAL_VIDEO -> "video_${safeBuyer}_${safeContent}__${safeVideo}"
        }
    }

    fun buyerTxId(purchaseId: String): String = "${purchaseId}_SPENT"
    fun creatorTxId(purchaseId: String): String = "${purchaseId}_EARNED"
    fun refundBuyerTxId(purchaseId: String): String = "${purchaseId}_REFUND_BUYER"
    fun refundCreatorTxId(purchaseId: String): String = "${purchaseId}_REFUND_CREATOR"

    /**
     * Resolves the authoritative price from the database [Skill] record.
     * Never falls back to any client-supplied price.
     */
    fun resolveAuthoritativePrice(
        skill: Skill,
        purchaseType: PurchaseType,
        videoId: String = ""
    ): Int {
        return when (purchaseType) {
            PurchaseType.FULL_PLAYLIST -> skill.credits
            PurchaseType.INDIVIDUAL_SKILL -> skill.credits
            PurchaseType.DEMO_VIDEO -> skill.demoVideoCredits
            PurchaseType.INDIVIDUAL_VIDEO -> {
                if (videoId.isBlank() || videoId == "demo") 0
                else skill.creditsForVideo(videoId)
            }
        }
    }

    /**
     * Validates every security and business invariant for a content purchase attempt.
     * Returns [Result.success] with the exact authoritative credit transfer amount, or
     * [Result.failure] with a clear error message if any rule fails.
     */
    fun validatePurchase(
        skill: Skill,
        purchaseType: PurchaseType,
        videoId: String = "",
        clientExpectedPrice: Int? = null,
        buyerUid: String,
        buyerEmail: String,
        buyerDocId: String,
        creatorDocId: String,
        buyerBalance: Int,
        alreadyOwned: Boolean,
        fullPlaylistOwned: Boolean
    ): Result<Int> {
        if (buyerUid.isBlank() || buyerEmail.isBlank()) {
            return Result.failure(IllegalStateException("Buyer authentication is required"))
        }
        if (skill.id.isBlank() || skill.userId.isBlank()) {
            return Result.failure(IllegalStateException("Invalid content or owner record"))
        }
        if (!skill.isActive || skill.isDeleted) {
            return Result.failure(IllegalStateException("Content is no longer available"))
        }

        // Security rule: users cannot purchase their own content to generate earnings
        if (skill.isOwnedBy(buyerEmail) ||
            (buyerDocId.isNotBlank() && creatorDocId.isNotBlank() && buyerDocId == creatorDocId) ||
            (skill.creatorUid.isNotBlank() && skill.creatorUid == buyerUid)
        ) {
            return Result.failure(IllegalStateException("You cannot purchase your own content"))
        }

        // Duplicate / redundant purchase checks
        if (alreadyOwned) {
            return Result.failure(IllegalStateException("Already purchased"))
        }
        if ((purchaseType == PurchaseType.INDIVIDUAL_VIDEO || purchaseType == PurchaseType.DEMO_VIDEO) && fullPlaylistOwned) {
            return Result.failure(IllegalStateException("You already own this playlist"))
        }

        // Type-to-skillType consistency
        when (purchaseType) {
            PurchaseType.FULL_PLAYLIST, PurchaseType.DEMO_VIDEO, PurchaseType.INDIVIDUAL_VIDEO -> {
                if (skill.skillType != Skill.TYPE_PLAYLIST) {
                    return Result.failure(IllegalStateException("Content is not a playlist"))
                }
            }
            PurchaseType.INDIVIDUAL_SKILL -> {
                if (skill.skillType != Skill.TYPE_SINGLE && skill.skillType != Skill.TYPE_RESOURCE) {
                    return Result.failure(IllegalStateException("Content is not an individual skill"))
                }
            }
        }

        val authoritativePrice = resolveAuthoritativePrice(skill, purchaseType, videoId)
        if (authoritativePrice <= 0) {
            return Result.failure(IllegalStateException("This content is free"))
        }
        if (clientExpectedPrice != null && clientExpectedPrice != authoritativePrice) {
            return Result.failure(IllegalStateException("The price has changed. Please refresh and try again."))
        }
        if (buyerBalance < authoritativePrice) {
            return Result.failure(IllegalStateException("Insufficient credits"))
        }
        if (buyerBalance - authoritativePrice < 0) {
            return Result.failure(IllegalStateException("Insufficient credits"))
        }

        return Result.success(authoritativePrice)
    }

    /**
     * Builds the pair of atomic ledger transactions (buyer deduction + creator credit)
     * for a verified purchase.
     */
    fun buildPurchaseTransactions(
        purchaseId: String,
        purchaseType: PurchaseType,
        contentId: String,
        contentTitle: String,
        playlistId: String,
        videoId: String,
        buyerEmail: String,
        buyerUid: String,
        buyerName: String,
        creatorEmail: String,
        creatorUid: String,
        creatorName: String,
        amount: Int,
        timestamp: Long
    ): Pair<PointTransaction, PointTransaction> {
        val buyerTx = PointTransaction(
            id = buyerTxId(purchaseId),
            userId = buyerEmail,
            amount = -amount,
            title = "Purchased $contentTitle",
            type = "SPENT",
            timestamp = timestamp,
            purchaseId = purchaseId,
            purchaseType = purchaseType.value,
            contentId = contentId,
            contentTitle = contentTitle,
            playlistId = playlistId,
            videoId = videoId,
            buyerId = buyerEmail,
            buyerUid = buyerUid,
            buyerName = buyerName,
            creatorId = creatorEmail,
            creatorUid = creatorUid,
            creatorName = creatorName,
            pointsPaid = amount,
            status = "COMPLETED",
            role = "BUYER"
        )
        val creatorTx = PointTransaction(
            id = creatorTxId(purchaseId),
            userId = creatorEmail,
            amount = amount,
            title = "$contentTitle purchased by $buyerName",
            type = "EARNED",
            timestamp = timestamp,
            purchaseId = purchaseId,
            purchaseType = purchaseType.value,
            contentId = contentId,
            contentTitle = contentTitle,
            playlistId = playlistId,
            videoId = videoId,
            buyerId = buyerEmail,
            buyerUid = buyerUid,
            buyerName = buyerName,
            creatorId = creatorEmail,
            creatorUid = creatorUid,
            creatorName = creatorName,
            pointsPaid = amount,
            status = "COMPLETED",
            role = "CREATOR"
        )
        return buyerTx to creatorTx
    }

    /**
     * Computes real creator earnings metrics from a user's list of transactions.
     */
    fun summarizeCreatorEarnings(transactions: List<PointTransaction>): CreatorEarningsStats {
        val creatorTxs = transactions
            .filter { it.isCreatorEarning }
            .sortedByDescending { it.timestamp }

        var skillTotal = 0
        var videoTotal = 0
        var playlistTotal = 0
        var demoTotal = 0

        for (tx in creatorTxs) {
            when (PurchaseType.fromString(tx.purchaseType)) {
                PurchaseType.INDIVIDUAL_SKILL -> skillTotal += tx.amount
                PurchaseType.INDIVIDUAL_VIDEO -> videoTotal += tx.amount
                PurchaseType.FULL_PLAYLIST -> playlistTotal += tx.amount
                PurchaseType.DEMO_VIDEO -> demoTotal += tx.amount
                null -> Unit
            }
        }

        return CreatorEarningsStats(
            totalEarned = creatorTxs.sumOf { it.amount },
            totalPurchases = creatorTxs.size,
            skillEarnings = skillTotal,
            videoEarnings = videoTotal,
            playlistEarnings = playlistTotal,
            demoEarnings = demoTotal,
            recentEarnings = creatorTxs
        )
    }

    /**
     * Validates refund eligibility (prevents duplicate refunds and negative creator balances).
     */
    fun validateRefund(
        purchaseStatus: String?,
        pointsPaid: Int,
        creatorCurrentBalance: Int
    ): Result<Int> {
        if (purchaseStatus.equals("REFUNDED", ignoreCase = true)) {
            return Result.failure(IllegalStateException("This purchase has already been refunded"))
        }
        if (!purchaseStatus.equals("COMPLETED", ignoreCase = true)) {
            return Result.failure(IllegalStateException("Only completed purchases can be refunded"))
        }
        if (pointsPaid <= 0) {
            return Result.failure(IllegalStateException("Invalid refund amount"))
        }
        if (creatorCurrentBalance < pointsPaid) {
            return Result.failure(IllegalStateException("Creator balance insufficient to reverse $pointsPaid credits"))
        }
        return Result.success(pointsPaid)
    }
}

object PointsLedger {

    private const val TAG = "PointsLedger"

    /**
     * Call this every time a user's points change.
     *
     * If tradeId is given, the document id is deterministic, so calling this twice
     * for the same trade (e.g. the user taps "Complete" twice) will NOT create duplicates.
     * Leave tradeId blank for things that can repeat (each call creates a new row).
     *
     * Results are logged under the tag "PointsLedger" (filter Logcat by it).
     */
    fun record(
        userId: String,
        amount: Int,
        title: String,
        tradeId: String = "",
        type: String = if (amount >= 0) "EARNED" else "SPENT"
    ) {
        Log.d(TAG, "record() called: user=$userId amount=$amount title=$title tradeId=$tradeId")

        if (userId.isBlank() || amount == 0) {
            Log.w(TAG, "Skipped: userId blank or amount is 0")
            return
        }

        val data = hashMapOf(
            "userId" to userId,
            "amount" to amount,
            "title" to title,
            "type" to type,
            "tradeId" to tradeId,
            "status" to "COMPLETED",
            "role" to if (tradeId.isNotBlank()) "TRADE" else "",
            "timestamp" to System.currentTimeMillis()
        )

        val col = FirebaseFirestore.getInstance().collection("transactions")
        val task = if (tradeId.isNotBlank()) {
            col.document("${tradeId}_${userId}_$type").set(data)
        } else {
            col.add(data)
        }

        task.addOnSuccessListener { Log.d(TAG, "SAVED: $title ($amount)") }
            .addOnFailureListener { Log.e(TAG, "FAILED: ${it.message}", it) }
    }

    /** Shortcut for spending points, e.g. PointsLedger.recordSpent(email, 10, "Bought playlist: Jazz") */
    fun recordSpent(userId: String, points: Int, title: String, refId: String = "") =
        record(userId, -kotlin.math.abs(points), title, refId, "SPENT")

    /** Shortcut for earning points. */
    fun recordEarned(userId: String, points: Int, title: String, refId: String = "") =
        record(userId, kotlin.math.abs(points), title, refId, "EARNED")
}
