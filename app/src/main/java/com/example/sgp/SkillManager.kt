package com.example.sgp

import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.tasks.await

/**
 * Manages resource and skill updates, validation, safe deletion, and trade references.
 */
object SkillManager {
    private const val TAG = "SkillManager"
    private const val COLLECTION_SKILLS = "skills"
    private const val COLLECTION_TRADES = "trades"

    private val db: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }

    enum class DeleteAction {
        DELETED,
        ARCHIVED
    }

    data class DeleteResult(
        val action: DeleteAction,
        val message: String
    )

    /**
     * Checks if a resource is referenced in any active trade (PENDING, COUNTER_PROPOSED, ACCEPTED, SCHEDULE_FINALIZED).
     */
    suspend fun isResourceInActiveTrade(skillId: String, ownerEmail: String): Boolean {
        if (skillId.isBlank() || ownerEmail.isBlank()) return false
        val activeTrades = getTradesForUser(ownerEmail).filter { isTradeActive(it.status) }
        return activeTrades.any { tradeReferencesResource(it, skillId) }
    }

    /**
     * Checks if a resource is referenced in any trade whatsoever (active or completed/cancelled/historical).
     */
    suspend fun isResourceInAnyTrade(skillId: String, ownerEmail: String): Boolean {
        if (skillId.isBlank() || ownerEmail.isBlank()) return false
        val allTrades = getTradesForUser(ownerEmail)
        return allTrades.any { tradeReferencesResource(it, skillId) }
    }

    /**
     * Helper to verify if a trade references the specified resource ID in any role.
     */
    fun tradeReferencesResource(trade: Trade, skillId: String): Boolean {
        return trade.requestedResourceId == skillId ||
                trade.offeredResourceId == skillId ||
                trade.counterRequestedResourceId == skillId ||
                trade.counterOfferedResourceId == skillId
    }

    /**
     * Helper to determine if a trade status is considered active.
     */
    fun isTradeActive(statusValue: String?): Boolean {
        val status = TradeStatus.fromString(statusValue)
        return status in listOf(
            TradeStatus.PENDING,
            TradeStatus.COUNTER_PROPOSED,
            TradeStatus.ACCEPTED,
            TradeStatus.SCHEDULE_FINALIZED
        )
    }

    /**
     * Validates input fields for a skill or resource update.
     */
    fun validateSkillInput(
        title: String,
        description: String,
        category: String,
        credits: Int
    ): Result<Unit> {
        if (title.isBlank()) return Result.failure(IllegalArgumentException("Title cannot be empty"))
        if (description.isBlank()) return Result.failure(IllegalArgumentException("Description cannot be empty"))
        if (category.isBlank()) return Result.failure(IllegalArgumentException("Category cannot be empty"))
        if (credits < 0) return Result.failure(IllegalArgumentException("Credits cannot be negative"))
        return Result.success(Unit)
    }

    /**
     * Updates an existing resource in Firestore after verifying ownership.
     */
    suspend fun updateSkill(
        skillId: String,
        userEmail: String,
        title: String,
        description: String,
        category: String,
        duration: String,
        credits: Int,
        newResourceUrl: String? = null,
        newFileSize: Long? = null,
        newMimeType: String? = null,
        newTextContent: String? = null,
        newVideoUrl: String? = null
    ): Result<Unit> = runCatching {
        require(skillId.isNotBlank()) { "Skill ID is required" }
        require(userEmail.isNotBlank()) { "User email is required" }

        validateSkillInput(title, description, category, credits).getOrThrow()

        val docRef = db.collection(COLLECTION_SKILLS).document(skillId)
        val snapshot = docRef.get().await()
        if (!snapshot.exists()) {
            throw NoSuchElementException("Resource does not exist")
        }

        val existingSkill = snapshot.toObject(Skill::class.java)
            ?: throw IllegalStateException("Failed to parse resource data")

        if (!existingSkill.isOwnedBy(userEmail)) {
            throw SecurityException("Unauthorized: You do not own this resource")
        }

        val updates = mutableMapOf<String, Any?>(
            "title" to title.trim(),
            "description" to description.trim(),
            "category" to category.trim(),
            "duration" to duration.trim(),
            "totalDuration" to duration.trim(),
            "credits" to credits
        )

        if (newResourceUrl != null) {
            updates["resourceUrl"] = newResourceUrl
        }
        if (newFileSize != null) {
            updates["fileSize"] = newFileSize
        }
        if (newMimeType != null) {
            updates["mimeType"] = newMimeType
        }
        if (newTextContent != null) {
            updates["textContent"] = newTextContent
        }
        if (newVideoUrl != null) {
            updates["videoUrl"] = newVideoUrl
        }

        docRef.update(updates).await()
        Log.d(TAG, "Skill $skillId updated successfully by $userEmail")
    }

    /**
     * Safely deletes or deactivates a resource based on trade references.
     * If the resource is in any trade (active or historical), it is archived/deactivated
     * (isActive = false, isDeleted = true, deactivatedAt = now) to preserve trade integrity.
     * If never referenced in any trade, the document is deleted from Firestore.
     */
    suspend fun deleteSkill(
        skillId: String,
        userEmail: String
    ): Result<DeleteResult> = runCatching {
        require(skillId.isNotBlank()) { "Skill ID is required" }
        require(userEmail.isNotBlank()) { "User email is required" }

        val docRef = db.collection(COLLECTION_SKILLS).document(skillId)
        val snapshot = docRef.get().await()
        if (!snapshot.exists()) {
            throw NoSuchElementException("Resource does not exist")
        }

        val skill = snapshot.toObject(Skill::class.java)
            ?: throw IllegalStateException("Failed to parse resource data")

        if (!skill.isOwnedBy(userEmail)) {
            throw SecurityException("Unauthorized: You do not own this resource")
        }

        val isReferenced = isResourceInAnyTrade(skillId, userEmail)

        if (isReferenced) {
            // Archive/deactivate safely to protect active and historical trades
            val updates = mapOf<String, Any>(
                "isActive" to false,
                "isDeleted" to true,
                "deactivatedAt" to System.currentTimeMillis()
            )
            docRef.update(updates).await()
            Log.d(TAG, "Skill $skillId archived safely (referenced in trades)")
            DeleteResult(
                action = DeleteAction.ARCHIVED,
                message = "Resource archived. It has been removed from discovery while preserving trade history."
            )
        } else {
            // Unused resource - hard delete document
            docRef.delete().await()
            Log.d(TAG, "Skill $skillId permanently deleted (not referenced in any trades)")
            DeleteResult(
                action = DeleteAction.DELETED,
                message = "Resource deleted successfully."
            )
        }
    }

    /**
     * Fetches all trades involving the user (as requester or receiver).
     */
    suspend fun getTradesForUser(userEmail: String): List<Trade> {
        if (userEmail.isBlank()) return emptyList()
        val trades = mutableListOf<Trade>()

        val asRequester = db.collection(COLLECTION_TRADES)
            .whereEqualTo("requesterId", userEmail)
            .get()
            .await()

        val asReceiver = db.collection(COLLECTION_TRADES)
            .whereEqualTo("receiverId", userEmail)
            .get()
            .await()

        val seenIds = mutableSetOf<String>()
        (asRequester.documents + asReceiver.documents).forEach { doc ->
            if (seenIds.add(doc.id)) {
                doc.toObject(Trade::class.java)?.let {
                    it.id = doc.id
                    trades.add(it)
                }
            }
        }
        return trades
    }
}
