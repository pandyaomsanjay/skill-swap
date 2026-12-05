package com.example.sgp

import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.Filter
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await
import java.text.NumberFormat
import java.util.Locale

/**
 * Snapshot of a user's lifetime statistics displayed in the navigation drawer header.
 */
data class ProfileDrawerStats(
    val totalTrades: Int,
    val totalSkills: Int,
    val rating: Double? = null
)

/**
 * Repository and pure calculation helpers for dynamic profile drawer statistics.
 *
 * Uses Firestore server-side `count()` aggregations where possible so lifetime totals remain
 * accurate across paginated/unlimited collections without downloading full documents.
 */
object UserStatsRepository {

    const val COLLECTION_TRADES = "trades"
    const val COLLECTION_SKILLS = "skills"
    const val PLACEHOLDER_EMAIL = "user@example.com"
    const val LOADING_TEXT = "..."
    const val ERROR_TEXT = "--"

    /**
     * Fetches the complete lifetime unique trade count and active uploaded skill count for [email].
     */
    suspend fun fetchUserLifetimeStats(
        email: String,
        db: FirebaseFirestore = FirebaseFirestore.getInstance()
    ): Result<ProfileDrawerStats> = coroutineScope {
        val normalizedEmail = email.trim()
        if (normalizedEmail.isEmpty() || normalizedEmail == PLACEHOLDER_EMAIL) {
            return@coroutineScope Result.success(ProfileDrawerStats(totalTrades = 0, totalSkills = 0))
        }

        val tradesDeferred = async { fetchUserTotalTradesCount(normalizedEmail, db) }
        val skillsDeferred = async { fetchUserTotalSkillsCount(normalizedEmail, db) }

        val tradesResult = tradesDeferred.await()
        val skillsResult = skillsDeferred.await()

        val tradesFailure = tradesResult.exceptionOrNull()
        val skillsFailure = skillsResult.exceptionOrNull()
        if (tradesFailure != null && skillsFailure != null) {
            return@coroutineScope Result.failure(tradesFailure)
        }

        val totalTrades = tradesResult.getOrElse { return@coroutineScope Result.failure(it) }
        val totalSkills = skillsResult.getOrElse { return@coroutineScope Result.failure(it) }

        Result.success(ProfileDrawerStats(totalTrades = totalTrades, totalSkills = totalSkills))
    }

    /**
     * Counts all unique trades in Firestore where [email] is either `requesterId` or `receiverId`,
     * across every status (pending, active, completed, rejected, cancelled, expired, historical).
     */
    suspend fun fetchUserTotalTradesCount(
        email: String,
        db: FirebaseFirestore = FirebaseFirestore.getInstance()
    ): Result<Int> {
        val normalizedEmail = email.trim()
        if (normalizedEmail.isEmpty() || normalizedEmail == PLACEHOLDER_EMAIL) {
            return Result.success(0)
        }

        return try {
            // Single-field OR aggregation uses automatic Firestore indexes and deduplicates documents
            // where the user is both requesterId and receiverId on the server.
            val orQuery = db.collection(COLLECTION_TRADES).where(
                Filter.or(
                    Filter.equalTo("requesterId", normalizedEmail),
                    Filter.equalTo("receiverId", normalizedEmail)
                )
            )
            val aggregate = orQuery.count().get(AggregateSource.SERVER).await()
            Result.success(aggregate.count.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())
        } catch (primaryError: Exception) {
            // Fallback to parallel single-field queries and ID deduplication when Filter.or count fails.
            try {
                coroutineScope {
                    val reqTask = async {
                        db.collection(COLLECTION_TRADES)
                            .whereEqualTo("requesterId", normalizedEmail)
                            .get()
                            .await()
                    }
                    val recTask = async {
                        db.collection(COLLECTION_TRADES)
                            .whereEqualTo("receiverId", normalizedEmail)
                            .get()
                            .await()
                    }
                    val reqDocs = reqTask.await().documents.map { it.id }
                    val recDocs = recTask.await().documents.map { it.id }
                    Result.success(deduplicateTradeDocumentIds(reqDocs, recDocs))
                }
            } catch (_: Exception) {
                Result.failure(primaryError)
            }
        }
    }

    /**
     * Counts all non-deleted, active skills and resources uploaded by [email] across all
     * skill types (`single`, `playlist`, `resource`) and categories.
     */
    suspend fun fetchUserTotalSkillsCount(
        email: String,
        db: FirebaseFirestore = FirebaseFirestore.getInstance()
    ): Result<Int> {
        val normalizedEmail = email.trim()
        if (normalizedEmail.isEmpty() || normalizedEmail == PLACEHOLDER_EMAIL) {
            return Result.success(0)
        }

        return try {
            val totalOwned = db.collection(COLLECTION_SKILLS)
                .whereEqualTo("userId", normalizedEmail)
                .count()
                .get(AggregateSource.SERVER)
                .await()
                .count

            if (totalOwned <= 0L) {
                return Result.success(0)
            }

            // Try server-side exclusion count first; fall back if composite index is absent.
            try {
                val excludedCount = db.collection(COLLECTION_SKILLS)
                    .where(
                        Filter.and(
                            Filter.equalTo("userId", normalizedEmail),
                            Filter.or(
                                Filter.equalTo("isDeleted", true),
                                Filter.equalTo("isActive", false)
                            )
                        )
                    )
                    .count()
                    .get(AggregateSource.SERVER)
                    .await()
                    .count

                Result.success(calculateTotalSkillsCount(totalOwned, excludedCount))
            } catch (_: Exception) {
                val snapshot = db.collection(COLLECTION_SKILLS)
                    .whereEqualTo("userId", normalizedEmail)
                    .get()
                    .await()

                val uniqueActiveIds = HashSet<String>(snapshot.size())
                for (doc in snapshot.documents) {
                    val isActive = doc.getBoolean("isActive") ?: true
                    val isDeleted = doc.getBoolean("isDeleted") ?: false
                    if (isActive && !isDeleted) {
                        uniqueActiveIds.add(doc.id)
                    }
                }
                Result.success(uniqueActiveIds.size)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Computes exact deduplicated trade count via inclusion-exclusion when separate counts
     * are obtained for requester, receiver, and self-trades.
     */
    fun calculateTotalTradesCount(
        requesterCount: Long,
        receiverCount: Long,
        selfTradesCount: Long
    ): Int {
        val raw = requesterCount.coerceAtLeast(0L) +
            receiverCount.coerceAtLeast(0L) -
            selfTradesCount.coerceAtLeast(0L)
        return raw.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * Deduplicates trade document IDs returned from separate requester and receiver queries.
     */
    fun deduplicateTradeDocumentIds(
        requesterDocIds: Collection<String>,
        receiverDocIds: Collection<String>
    ): Int {
        val uniqueIds = LinkedHashSet<String>(requesterDocIds.size + receiverDocIds.size)
        for (id in requesterDocIds) {
            if (id.isNotBlank()) uniqueIds.add(id)
        }
        for (id in receiverDocIds) {
            if (id.isNotBlank()) uniqueIds.add(id)
        }
        return uniqueIds.size
    }

    /**
     * Counts all unique [Trade] records belonging to [userEmail] as either requester or receiver,
     * regardless of trade status, without double-counting self-trades or duplicate records.
     */
    fun countUniqueUserTrades(trades: Collection<Trade>, userEmail: String): Int {
        val normalizedEmail = userEmail.trim()
        if (normalizedEmail.isEmpty() || normalizedEmail == PLACEHOLDER_EMAIL) return 0

        val seenTradeIds = HashSet<String>()
        var anonymousMatches = 0
        for (trade in trades) {
            val isParticipant = trade.requesterId == normalizedEmail || trade.receiverId == normalizedEmail
            if (!isParticipant) continue

            val tradeId = trade.id.trim()
            if (tradeId.isEmpty()) {
                anonymousMatches++
            } else {
                seenTradeIds.add(tradeId)
            }
        }
        return seenTradeIds.size + anonymousMatches
    }

    /**
     * Computes active skill count from total user-owned count minus deleted/inactive count.
     */
    fun calculateTotalSkillsCount(
        totalOwnedCount: Long,
        excludedDeletedOrInactiveCount: Long
    ): Int {
        val net = totalOwnedCount.coerceAtLeast(0L) - excludedDeletedOrInactiveCount.coerceAtLeast(0L)
        return net.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    /**
     * Returns true if [skill] belongs to [userEmail] and has not been soft-deleted or deactivated.
     */
    fun isSkillCountableForUser(skill: Skill, userEmail: String): Boolean {
        val normalizedEmail = userEmail.trim()
        if (normalizedEmail.isEmpty() || normalizedEmail == PLACEHOLDER_EMAIL) return false
        return skill.userId == normalizedEmail && skill.isActive && !skill.isDeleted
    }

    /**
     * Counts all unique non-deleted active skills/resources uploaded by [userEmail].
     */
    fun countUniqueActiveUserSkills(skills: Collection<Skill>, userEmail: String): Int {
        val normalizedEmail = userEmail.trim()
        if (normalizedEmail.isEmpty() || normalizedEmail == PLACEHOLDER_EMAIL) return 0

        val seenSkillIds = HashSet<String>()
        var anonymousMatches = 0
        for (skill in skills) {
            if (!isSkillCountableForUser(skill, normalizedEmail)) continue

            val skillId = skill.id.trim()
            if (skillId.isEmpty()) {
                anonymousMatches++
            } else {
                seenSkillIds.add(skillId)
            }
        }
        return seenSkillIds.size + anonymousMatches
    }

    /**
     * Formats integer drawer statistics cleanly (including grouping separators for large numbers),
     * or returns a loading/error indicator when data is not yet available.
     */
    fun formatStatCount(
        count: Int,
        isLoading: Boolean = false,
        hasError: Boolean = false,
        locale: Locale = Locale.getDefault()
    ): String {
        if (isLoading) return LOADING_TEXT
        if (hasError) return ERROR_TEXT
        return NumberFormat.getIntegerInstance(locale).format(count.coerceAtLeast(0))
    }

    /**
     * Formats user rating while preserving the existing one-decimal rating display.
     */
    fun formatRatingValue(
        rating: Float,
        isLoading: Boolean = false,
        locale: Locale = Locale.getDefault()
    ): String {
        if (isLoading) return LOADING_TEXT
        return String.format(locale, "%.1f", rating.coerceAtLeast(0.0f))
    }
}
