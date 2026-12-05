package com.example.sgp

import android.content.Context
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

object PlaylistManager {

    private const val TAG = "PlaylistManager"
    private const val REWARD_POINTS = 500
    private val db: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }

    private const val COLLECTION_SKILLS = "skills"
    private const val COLLECTION_USERS = "users"
    private const val COLLECTION_TRANSACTIONS = "transactions"
    private const val COLLECTION_CONTENT_PURCHASES = "contentPurchases"
    private const val COLLECTION_PURCHASED_PLAYLISTS = "purchasedPlaylists"
    private const val COLLECTION_PURCHASED_VIDEOS = "purchasedPlaylistVideos"
    private const val COLLECTION_PURCHASED_SKILLS = "purchasedSkills"

    /** Composite doc id for an individual video purchase. */
    private fun videoPurchaseDocId(playlistId: String, videoId: String) =
        "${playlistId}__${videoId}"

    private fun sendNotification(userId: String, title: String, message: String, type: String = "playlist") {
        if (userId.isBlank()) return
        val data = hashMapOf(
            "userId" to userId,
            "title" to title,
            "message" to message,
            "timestamp" to System.currentTimeMillis(),
            "type" to type,
            "read" to false
        )
        db.collection("notifications").add(data)
            .addOnFailureListener { e ->
                Log.e(TAG, "Failed to send notification", e)
            }
    }

    fun notifyPlaylistCreated(userId: String, playlistTitle: String) {
        sendNotification(
            userId,
            "Playlist Created",
            "Your playlist '$playlistTitle' is now live!",
            "playlist_created"
        )
    }

    private fun notifyPlaylistPurchased(userId: String, playlistTitle: String) {
        sendNotification(
            userId,
            "Playlist Unlocked",
            "You have unlocked '$playlistTitle'! Start learning.",
            "playlist_purchased"
        )
    }

    private fun notifySkillPurchased(userId: String, skillTitle: String) {
        sendNotification(
            userId,
            "Skill Unlocked",
            "You have unlocked '$skillTitle'! Start learning.",
            "skill_purchased"
        )
    }

    private fun notifyCreatorEarning(
        creatorEmail: String,
        buyerName: String,
        contentTitle: String,
        purchaseType: PurchaseType,
        amount: Int
    ) {
        val buyerLabel = buyerName.ifBlank { "A learner" }
        sendNotification(
            creatorEmail,
            "Credits Earned! +$amount",
            "$buyerLabel purchased your ${purchaseType.label.lowercase()} '$contentTitle'. +$amount credits added to your balance!",
            "creator_earning"
        )
    }

    private fun notifyPlaylistCompleted(userId: String, playlistTitle: String) {
        sendNotification(
            userId,
            "Playlist Completed",
            "Congratulations! You completed '$playlistTitle'.",
            "playlist_completed"
        )
    }

    private fun notifyRewardReceived(userId: String, amount: Int) {
        sendNotification(
            userId,
            "Reward Earned",
            "You earned $amount points for completing 2 playlists!",
            "reward"
        )
    }

    private fun syncLocalBuyerBalance(newBalance: Int) {
        try {
            val ctx = AppContext.get() ?: return
            ctx.getSharedPreferences(Home.SHARED_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(Home.KEY_USER_POINTS, newBalance)
                .apply()
        } catch (_: Exception) {
        }
    }

    // ═════════════════════════════════════════════════════════════
    // USER DOCUMENT RESOLUTION HELPERS
    // ═════════════════════════════════════════════════════════════

    private fun resolveUserDocRef(
        uid: String?,
        email: String?,
        onResolved: (DocumentReference?) -> Unit
    ) {
        if (!uid.isNullOrBlank()) {
            val uidRef = db.collection(COLLECTION_USERS).document(uid)
            uidRef.get()
                .addOnSuccessListener { snap ->
                    if (snap.exists() && snap.contains("credits")) {
                        onResolved(uidRef)
                    } else if (!email.isNullOrBlank()) {
                        queryUserDocByEmail(email, onResolved)
                    } else if (snap.exists()) {
                        onResolved(uidRef)
                    } else {
                        onResolved(null)
                    }
                }
                .addOnFailureListener {
                    if (!email.isNullOrBlank()) queryUserDocByEmail(email, onResolved)
                    else onResolved(null)
                }
        } else if (!email.isNullOrBlank()) {
            queryUserDocByEmail(email, onResolved)
        } else {
            onResolved(null)
        }
    }

    private fun queryUserDocByEmail(
        email: String,
        onResolved: (DocumentReference?) -> Unit
    ) {
        val trimmed = email.trim()
        val lower = trimmed.lowercase()
        db.collection(COLLECTION_USERS)
            .whereEqualTo("email", trimmed)
            .limit(1)
            .get()
            .addOnSuccessListener { snap ->
                val doc = snap.documents.firstOrNull()
                if (doc != null) {
                    onResolved(doc.reference)
                } else if (lower != trimmed) {
                    db.collection(COLLECTION_USERS)
                        .whereEqualTo("email", lower)
                        .limit(1)
                        .get()
                        .addOnSuccessListener { lowerSnap ->
                            onResolved(lowerSnap.documents.firstOrNull()?.reference)
                        }
                        .addOnFailureListener { onResolved(null) }
                } else {
                    onResolved(null)
                }
            }
            .addOnFailureListener { onResolved(null) }
    }

    // ═════════════════════════════════════════════════════════════
    // PROGRESS TRACKING
    // ═════════════════════════════════════════════════════════════

    fun updateProgress(
        uid: String,
        playlistId: String,
        videoId: String,
        totalVideos: Int,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        Log.d(TAG, "=== updateProgress ===")
        Log.d(TAG, "uid: $uid, playlistId: $playlistId, videoId: $videoId, totalVideos: $totalVideos")

        if (uid.isBlank() || playlistId.isBlank() || videoId.isBlank() || totalVideos <= 0) {
            onComplete?.invoke(false)
            return
        }

        val progressRef = db.collection(COLLECTION_USERS).document(uid)
            .collection("playlistProgress").document(playlistId)
        val userRef = db.collection(COLLECTION_USERS).document(uid)

        db.runTransaction { transaction ->
            val fullPurchaseSnap = transaction.get(
                userRef.collection(COLLECTION_PURCHASED_PLAYLISTS).document(playlistId)
            )
            val videoPurchaseSnap = transaction.get(
                userRef.collection(COLLECTION_PURCHASED_VIDEOS)
                    .document(videoPurchaseDocId(playlistId, videoId))
            )

            if (!fullPurchaseSnap.exists() && !videoPurchaseSnap.exists()) {
                return@runTransaction
            }

            val hasFullPlaylistAccess = fullPurchaseSnap.exists()
            val progressSnap = transaction.get(progressRef)
            @Suppress("UNCHECKED_CAST")
            val completedVideos = progressSnap.get("completedVideos") as? List<String> ?: emptyList()

            if (completedVideos.contains(videoId)) {
                return@runTransaction
            }

            val newList = completedVideos.toMutableList().apply { add(videoId) }
            val willComplete = hasFullPlaylistAccess && newList.size >= totalVideos
            val userSnap = transaction.get(userRef)

            transaction.set(progressRef, mapOf("completedVideos" to newList), SetOptions.merge())

            if (willComplete) {
                transaction.update(progressRef, "completed", true)
                transaction.update(progressRef, "completedAt", System.currentTimeMillis())

                val currentCount = userSnap.getLong("completedPlaylistCount")?.toInt() ?: 0
                val newCount = currentCount + 1
                transaction.update(userRef, "completedPlaylistCount", newCount)

                val lastRewarded = userSnap.getLong("lastRewardedCount")?.toInt() ?: 0
                if (newCount >= 2 && newCount % 2 == 0 && newCount != lastRewarded) {
                    val currentCredits = userSnap.getLong("credits")?.toInt() ?: 0
                    transaction.update(userRef, "credits", currentCredits + REWARD_POINTS)
                    transaction.update(userRef, "lastRewardedCount", newCount)
                }
            }
        }.addOnSuccessListener {
            db.collection(COLLECTION_SKILLS).document(playlistId).get()
                .addOnSuccessListener { doc ->
                    val title = doc.getString("title") ?: "Playlist"
                    progressRef.get()
                        .addOnSuccessListener { progressDoc ->
                            val completed = progressDoc.getBoolean("completed") ?: false
                            onComplete?.invoke(completed)

                            if (completed) {
                                notifyPlaylistCompleted(uid, title)
                                userRef.get()
                                    .addOnSuccessListener { userDoc ->
                                        val lastRewarded = userDoc.getLong("lastRewardedCount")?.toInt() ?: 0
                                        val completedCount = userDoc.getLong("completedPlaylistCount")?.toInt() ?: 0
                                        if (completedCount >= 2 && completedCount % 2 == 0 && completedCount == lastRewarded) {
                                            notifyRewardReceived(uid, REWARD_POINTS)
                                        }
                                    }
                            }
                        }
                }
        }.addOnFailureListener { e ->
            Log.e(TAG, "Failed to update progress: ${e.message}", e)
            onComplete?.invoke(false)
        }
    }

    data class PlaylistProgress(
        val completedVideos: List<String> = emptyList(),
        val completed: Boolean = false,
        val completedAt: Long? = null
    )

    fun getProgress(uid: String, playlistId: String, onResult: (PlaylistProgress?) -> Unit) {
        if (uid.isBlank() || playlistId.isBlank()) {
            onResult(null)
            return
        }
        db.collection(COLLECTION_USERS).document(uid)
            .collection("playlistProgress").document(playlistId)
            .get()
            .addOnSuccessListener { doc ->
                if (!doc.exists()) {
                    onResult(null)
                    return@addOnSuccessListener
                }
                @Suppress("UNCHECKED_CAST")
                val completedVideos = doc.get("completedVideos") as? List<String> ?: emptyList()
                onResult(
                    PlaylistProgress(
                        completedVideos = completedVideos,
                        completed = doc.getBoolean("completed") ?: false,
                        completedAt = doc.getLong("completedAt")
                    )
                )
            }
            .addOnFailureListener { onResult(null) }
    }

    // ═════════════════════════════════════════════════════════════
    // OWNERSHIP CHECKS
    // ═════════════════════════════════════════════════════════════

    fun hasPurchased(uid: String, playlistId: String, onResult: (Boolean) -> Unit) {
        if (uid.isBlank() || playlistId.isBlank()) {
            onResult(false)
            return
        }
        db.collection(COLLECTION_USERS).document(uid)
            .collection(COLLECTION_PURCHASED_PLAYLISTS).document(playlistId)
            .get()
            .addOnSuccessListener { doc -> onResult(doc.exists()) }
            .addOnFailureListener { onResult(false) }
    }

    fun hasPurchasedSkill(uid: String, skillId: String, onResult: (Boolean) -> Unit) {
        if (uid.isBlank() || skillId.isBlank()) {
            onResult(false)
            return
        }
        db.collection(COLLECTION_USERS).document(uid)
            .collection(COLLECTION_PURCHASED_SKILLS).document(skillId)
            .get()
            .addOnSuccessListener { doc -> onResult(doc.exists()) }
            .addOnFailureListener { onResult(false) }
    }

    fun hasPurchasedVideo(
        uid: String,
        playlistId: String,
        videoId: String,
        onResult: (Boolean) -> Unit
    ) {
        if (uid.isBlank() || playlistId.isBlank() || videoId.isBlank()) {
            onResult(false)
            return
        }
        db.collection(COLLECTION_USERS).document(uid)
            .collection(COLLECTION_PURCHASED_VIDEOS)
            .document(videoPurchaseDocId(playlistId, videoId))
            .get()
            .addOnSuccessListener { doc -> onResult(doc.exists()) }
            .addOnFailureListener { onResult(false) }
    }

    fun getOwnedVideoIds(
        uid: String,
        playlistId: String,
        onResult: (Set<String>) -> Unit
    ) {
        if (uid.isBlank() || playlistId.isBlank()) {
            onResult(emptySet())
            return
        }
        db.collection(COLLECTION_USERS).document(uid)
            .collection(COLLECTION_PURCHASED_VIDEOS)
            .whereEqualTo("playlistId", playlistId)
            .get()
            .addOnSuccessListener { snapshot ->
                val owned = snapshot.documents
                    .mapNotNull { it.getString("videoId") }
                    .filter { it.isNotBlank() }
                    .toSet()
                onResult(owned)
            }
            .addOnFailureListener {
                Log.e(TAG, "getOwnedVideoIds failed for uid=$uid playlistId=$playlistId", it)
                onResult(emptySet())
            }
    }

    // ═════════════════════════════════════════════════════════════
    // PUBLIC PURCHASE APIS (ATOMIC BUYER DEBIT + CREATOR EARNINGS)
    // ═════════════════════════════════════════════════════════════

    fun purchasePlaylist(
        uid: String,
        playlistId: String,
        price: Int,
        playlistTitle: String = "Playlist",
        onSuccess: () -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        executeAtomicPurchase(
            uid = uid,
            contentId = playlistId,
            videoId = "",
            purchaseType = PurchaseType.FULL_PLAYLIST,
            clientExpectedPrice = price,
            fallbackTitle = playlistTitle,
            onSuccess = {
                notifyPlaylistPurchased(uid, playlistTitle)
                onSuccess()
            },
            onFailure = onFailure
        )
    }

    fun purchaseVideo(
        uid: String,
        playlistId: String,
        videoId: String,
        price: Int,
        videoTitle: String,
        onSuccess: () -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        val type = if (videoId == "demo") PurchaseType.DEMO_VIDEO else PurchaseType.INDIVIDUAL_VIDEO
        executeAtomicPurchase(
            uid = uid,
            contentId = playlistId,
            videoId = videoId,
            purchaseType = type,
            clientExpectedPrice = price,
            fallbackTitle = videoTitle,
            onSuccess = { onSuccess() },
            onFailure = onFailure
        )
    }

    fun purchaseSkill(
        uid: String,
        skillId: String,
        price: Int,
        skillTitle: String,
        onSuccess: () -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        executeAtomicPurchase(
            uid = uid,
            contentId = skillId,
            videoId = "",
            purchaseType = PurchaseType.INDIVIDUAL_SKILL,
            clientExpectedPrice = price,
            fallbackTitle = skillTitle,
            onSuccess = {
                notifySkillPurchased(uid, skillTitle)
                onSuccess()
            },
            onFailure = onFailure
        )
    }

    // ═════════════════════════════════════════════════════════════
    // CORE ATOMIC PURCHASE TRANSACTION
    // ═════════════════════════════════════════════════════════════

    private data class PurchaseNotificationInfo(
        val creatorEmail: String,
        val buyerName: String,
        val contentTitle: String,
        val amount: Int,
        val newBuyerBalance: Int
    )

    private fun executeAtomicPurchase(
        uid: String,
        contentId: String,
        videoId: String,
        purchaseType: PurchaseType,
        clientExpectedPrice: Int,
        fallbackTitle: String,
        onSuccess: () -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        val authUser = FirebaseAuth.getInstance().currentUser
        val buyerEmail = authUser?.email.orEmpty()
        if (uid.isBlank() || buyerEmail.isBlank() || contentId.isBlank() || clientExpectedPrice <= 0) {
            onFailure(IllegalArgumentException("Invalid purchase parameters"))
            return
        }
        if ((purchaseType == PurchaseType.INDIVIDUAL_VIDEO || purchaseType == PurchaseType.DEMO_VIDEO) && videoId.isBlank()) {
            onFailure(IllegalArgumentException("Video ID is required"))
            return
        }

        val skillRef = db.collection(COLLECTION_SKILLS).document(contentId)

        // Step 1: Resolve authoritative owner & buyer/creator document references
        skillRef.get()
            .addOnSuccessListener { preSkillSnap ->
                if (!preSkillSnap.exists()) {
                    onFailure(IllegalStateException("Content no longer available"))
                    return@addOnSuccessListener
                }
                val creatorEmail = preSkillSnap.getString("userId").orEmpty()
                val creatorUidHint = preSkillSnap.getString("creatorUid").orEmpty()
                if (creatorEmail.isBlank()) {
                    onFailure(IllegalStateException("Content owner record is missing"))
                    return@addOnSuccessListener
                }
                if (creatorEmail.equals(buyerEmail, ignoreCase = true) ||
                    (creatorUidHint.isNotBlank() && creatorUidHint == uid)
                ) {
                    onFailure(IllegalStateException("You cannot purchase your own content"))
                    return@addOnSuccessListener
                }

                resolveUserDocRef(uid, buyerEmail) { buyerRef ->
                    if (buyerRef == null) {
                        onFailure(IllegalStateException("Buyer account record not found"))
                        return@resolveUserDocRef
                    }
                    resolveUserDocRef(creatorUidHint.takeIf { it.isNotBlank() }, creatorEmail) { creatorRef ->
                        if (creatorRef == null) {
                            onFailure(IllegalStateException("Creator account record not found"))
                            return@resolveUserDocRef
                        }
                        if (buyerRef.id == creatorRef.id) {
                            onFailure(IllegalStateException("You cannot purchase your own content"))
                            return@resolveUserDocRef
                        }

                        runPurchaseTransaction(
                            uid = uid,
                            buyerEmail = buyerEmail,
                            buyerRef = buyerRef,
                            creatorRef = creatorRef,
                            skillRef = skillRef,
                            contentId = contentId,
                            videoId = videoId,
                            purchaseType = purchaseType,
                            clientExpectedPrice = clientExpectedPrice,
                            fallbackTitle = fallbackTitle,
                            onSuccess = onSuccess,
                            onFailure = onFailure
                        )
                    }
                }
            }
            .addOnFailureListener { e -> onFailure(e) }
    }

    private fun runPurchaseTransaction(
        uid: String,
        buyerEmail: String,
        buyerRef: DocumentReference,
        creatorRef: DocumentReference,
        skillRef: DocumentReference,
        contentId: String,
        videoId: String,
        purchaseType: PurchaseType,
        clientExpectedPrice: Int,
        fallbackTitle: String,
        onSuccess: () -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        val buyerUserRootRef = db.collection(COLLECTION_USERS).document(uid)
        val purchaseId = PurchaseLogic.buildPurchaseId(uid, purchaseType, contentId, videoId)
        val canonicalPurchaseRef = db.collection(COLLECTION_CONTENT_PURCHASES).document(purchaseId)

        val ownershipRef = when (purchaseType) {
            PurchaseType.FULL_PLAYLIST ->
                buyerUserRootRef.collection(COLLECTION_PURCHASED_PLAYLISTS).document(contentId)
            PurchaseType.INDIVIDUAL_VIDEO, PurchaseType.DEMO_VIDEO ->
                buyerUserRootRef.collection(COLLECTION_PURCHASED_VIDEOS)
                    .document(videoPurchaseDocId(contentId, videoId))
            PurchaseType.INDIVIDUAL_SKILL ->
                buyerUserRootRef.collection(COLLECTION_PURCHASED_SKILLS).document(contentId)
        }

        val fullPlaylistRef = if (purchaseType == PurchaseType.INDIVIDUAL_VIDEO || purchaseType == PurchaseType.DEMO_VIDEO) {
            buyerUserRootRef.collection(COLLECTION_PURCHASED_PLAYLISTS).document(contentId)
        } else {
            null
        }

        val buyerTxRef = db.collection(COLLECTION_TRANSACTIONS).document(PurchaseLogic.buyerTxId(purchaseId))
        val creatorTxRef = db.collection(COLLECTION_TRANSACTIONS).document(PurchaseLogic.creatorTxId(purchaseId))

        db.runTransaction { transaction ->
            // ─── ALL READS FIRST ────────────────────────────────────────────
            val skillSnap = transaction.get(skillRef)
            if (!skillSnap.exists()) {
                throw IllegalStateException("Content no longer available")
            }
            val skill = skillSnap.toObject(Skill::class.java)?.apply { id = skillSnap.id }
                ?: throw IllegalStateException("Invalid content record")

            val ownershipSnap = transaction.get(ownershipRef)
            val canonicalSnap = transaction.get(canonicalPurchaseRef)
            val fullPlaylistSnap = fullPlaylistRef?.let { transaction.get(it) }

            val buyerSnap = transaction.get(buyerRef)
            if (!buyerSnap.exists()) {
                throw IllegalStateException("Buyer profile not found")
            }
            val creatorSnap = transaction.get(creatorRef)
            if (!creatorSnap.exists()) {
                throw IllegalStateException("Creator profile not found")
            }

            // Verify creator document actually belongs to the content's DB owner
            val creatorDocEmail = creatorSnap.getString("email").orEmpty()
            if (!creatorDocEmail.equals(skill.userId, ignoreCase = true)) {
                throw IllegalStateException("Creator verification mismatch")
            }

            val resolvedBuyerEmail = buyerSnap.getString("email").orEmpty().ifBlank { buyerEmail }
            val resolvedBuyerName = buyerSnap.getString("name").orEmpty().ifBlank { resolvedBuyerEmail }
            val resolvedCreatorEmail = creatorDocEmail.ifBlank { skill.userId }
            val resolvedCreatorName = creatorSnap.getString("name").orEmpty()
                .ifBlank { skill.userName.ifBlank { resolvedCreatorEmail } }

            val buyerCredits = (buyerSnap.get("credits") as? Number)?.toInt() ?: 0
            val creatorCredits = (creatorSnap.get("credits") as? Number)?.toInt() ?: 0

            val alreadyOwned = ownershipSnap.exists() ||
                    (canonicalSnap.exists() && canonicalSnap.getString("status").equals("COMPLETED", ignoreCase = true))
            val fullPlaylistOwned = fullPlaylistSnap?.exists() == true

            // Authoritative server-side price, ownership & security validation
            val validatedPrice = PurchaseLogic.validatePurchase(
                skill = skill,
                purchaseType = purchaseType,
                videoId = videoId,
                clientExpectedPrice = clientExpectedPrice,
                buyerUid = uid,
                buyerEmail = resolvedBuyerEmail,
                buyerDocId = buyerRef.id,
                creatorDocId = creatorRef.id,
                buyerBalance = buyerCredits,
                alreadyOwned = alreadyOwned,
                fullPlaylistOwned = fullPlaylistOwned
            ).getOrThrow()

            val resolvedContentTitle = when (purchaseType) {
                PurchaseType.FULL_PLAYLIST, PurchaseType.INDIVIDUAL_SKILL -> skill.title.ifBlank { fallbackTitle }
                PurchaseType.DEMO_VIDEO -> "Demo: ${skill.title.ifBlank { fallbackTitle }}"
                PurchaseType.INDIVIDUAL_VIDEO ->
                    skill.videos?.firstOrNull { it.id == videoId }?.title?.ifBlank { fallbackTitle }
                        ?: fallbackTitle
            }

            val now = System.currentTimeMillis()
            val newBuyerBalance = buyerCredits - validatedPrice
            val newCreatorBalance = creatorCredits + validatedPrice

            val (buyerTx, creatorTx) = PurchaseLogic.buildPurchaseTransactions(
                purchaseId = purchaseId,
                purchaseType = purchaseType,
                contentId = contentId,
                contentTitle = resolvedContentTitle,
                playlistId = if (purchaseType == PurchaseType.INDIVIDUAL_SKILL) "" else contentId,
                videoId = videoId,
                buyerEmail = resolvedBuyerEmail,
                buyerUid = uid,
                buyerName = resolvedBuyerName,
                creatorEmail = resolvedCreatorEmail,
                creatorUid = creatorRef.id,
                creatorName = resolvedCreatorName,
                amount = validatedPrice,
                timestamp = now
            )

            // ─── ALL WRITES AFTER ALL READS ─────────────────────────────────
            transaction.update(
                buyerRef,
                mapOf(
                    "credits" to newBuyerBalance,
                    "lastPurchaseId" to purchaseId
                )
            )
            transaction.update(
                creatorRef,
                mapOf(
                    "credits" to newCreatorBalance,
                    "lastPurchaseId" to purchaseId
                )
            )

            val ownershipPayload = mutableMapOf<String, Any>(
                "purchaseId" to purchaseId,
                "purchaseType" to purchaseType.value,
                "contentId" to contentId,
                "creditsPaid" to validatedPrice,
                "creatorId" to resolvedCreatorEmail,
                "creatorName" to resolvedCreatorName,
                "purchasedAt" to now,
                "status" to "active"
            )
            when (purchaseType) {
                PurchaseType.FULL_PLAYLIST -> {
                    ownershipPayload["playlistId"] = contentId
                    ownershipPayload["playlistTitle"] = resolvedContentTitle
                }
                PurchaseType.INDIVIDUAL_VIDEO, PurchaseType.DEMO_VIDEO -> {
                    ownershipPayload["playlistId"] = contentId
                    ownershipPayload["videoId"] = videoId
                    ownershipPayload["videoTitle"] = resolvedContentTitle
                }
                PurchaseType.INDIVIDUAL_SKILL -> {
                    ownershipPayload["skillId"] = contentId
                    ownershipPayload["skillTitle"] = resolvedContentTitle
                }
            }
            transaction.set(ownershipRef, ownershipPayload)

            val canonicalPayload = hashMapOf<String, Any>(
                "purchaseId" to purchaseId,
                "purchaseType" to purchaseType.value,
                "contentId" to contentId,
                "contentTitle" to resolvedContentTitle,
                "playlistId" to if (purchaseType == PurchaseType.INDIVIDUAL_SKILL) "" else contentId,
                "videoId" to videoId,
                "buyerUid" to uid,
                "buyerId" to resolvedBuyerEmail,
                "buyerName" to resolvedBuyerName,
                "buyerDocId" to buyerRef.id,
                "creatorUid" to creatorRef.id,
                "creatorId" to resolvedCreatorEmail,
                "creatorName" to resolvedCreatorName,
                "creatorDocId" to creatorRef.id,
                "pointsPaid" to validatedPrice,
                "status" to "COMPLETED",
                "timestamp" to now
            )
            transaction.set(canonicalPurchaseRef, canonicalPayload)

            transaction.set(buyerTxRef, buyerTx)
            transaction.set(creatorTxRef, creatorTx)

            if (purchaseType == PurchaseType.FULL_PLAYLIST || purchaseType == PurchaseType.INDIVIDUAL_SKILL) {
                transaction.update(skillRef, "accessCount", FieldValue.increment(1))
            }

            PurchaseNotificationInfo(
                creatorEmail = resolvedCreatorEmail,
                buyerName = resolvedBuyerName,
                contentTitle = resolvedContentTitle,
                amount = validatedPrice,
                newBuyerBalance = newBuyerBalance
            )
        }.addOnSuccessListener { info ->
            syncLocalBuyerBalance(info.newBuyerBalance)
            notifyCreatorEarning(
                creatorEmail = info.creatorEmail,
                buyerName = info.buyerName,
                contentTitle = info.contentTitle,
                purchaseType = purchaseType,
                amount = info.amount
            )
            onSuccess()
        }.addOnFailureListener { e ->
            Log.e(TAG, "Atomic purchase failed ($purchaseId): ${e.message}", e)
            onFailure(e)
        }
    }

    // ═════════════════════════════════════════════════════════════
    // GUARDED REFUND REVERSAL (ADMIN / EXPLICIT CANCELLATION ONLY)
    // ═════════════════════════════════════════════════════════════

    /**
     * Reverses a completed content purchase atomically:
     * credits the buyer back, deducts the creator's earned amount,
     * removes the ownership grant, marks the purchase and original transactions REFUNDED,
     * and records deterministic refund ledger entries so duplicate refunds are impossible.
     */
    fun refundPurchase(
        purchaseId: String,
        reason: String = "Refund approved",
        onSuccess: () -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        if (purchaseId.isBlank()) {
            onFailure(IllegalArgumentException("Purchase ID is required"))
            return
        }

        val canonicalRef = db.collection(COLLECTION_CONTENT_PURCHASES).document(purchaseId)
        canonicalRef.get()
            .addOnSuccessListener { snap ->
                if (!snap.exists()) {
                    onFailure(NoSuchElementException("Purchase record not found"))
                    return@addOnSuccessListener
                }
                val buyerUid = snap.getString("buyerUid").orEmpty()
                val buyerDocId = snap.getString("buyerDocId").orEmpty().ifBlank { buyerUid }
                val creatorDocId = snap.getString("creatorDocId").orEmpty()
                val contentId = snap.getString("contentId").orEmpty()
                val videoId = snap.getString("videoId").orEmpty()
                val purchaseType = PurchaseType.fromString(snap.getString("purchaseType"))
                if (buyerUid.isBlank() || buyerDocId.isBlank() || creatorDocId.isBlank() || purchaseType == null) {
                    onFailure(IllegalStateException("Incomplete purchase record"))
                    return@addOnSuccessListener
                }

                val buyerRef = db.collection(COLLECTION_USERS).document(buyerDocId)
                val creatorRef = db.collection(COLLECTION_USERS).document(creatorDocId)
                val buyerUserRootRef = db.collection(COLLECTION_USERS).document(buyerUid)
                val ownershipRef = when (purchaseType) {
                    PurchaseType.FULL_PLAYLIST ->
                        buyerUserRootRef.collection(COLLECTION_PURCHASED_PLAYLISTS).document(contentId)
                    PurchaseType.INDIVIDUAL_VIDEO, PurchaseType.DEMO_VIDEO ->
                        buyerUserRootRef.collection(COLLECTION_PURCHASED_VIDEOS)
                            .document(videoPurchaseDocId(contentId, videoId))
                    PurchaseType.INDIVIDUAL_SKILL ->
                        buyerUserRootRef.collection(COLLECTION_PURCHASED_SKILLS).document(contentId)
                }

                val origBuyerTxRef = db.collection(COLLECTION_TRANSACTIONS).document(PurchaseLogic.buyerTxId(purchaseId))
                val origCreatorTxRef = db.collection(COLLECTION_TRANSACTIONS).document(PurchaseLogic.creatorTxId(purchaseId))
                val refundBuyerTxRef = db.collection(COLLECTION_TRANSACTIONS).document(PurchaseLogic.refundBuyerTxId(purchaseId))
                val refundCreatorTxRef = db.collection(COLLECTION_TRANSACTIONS).document(PurchaseLogic.refundCreatorTxId(purchaseId))

                db.runTransaction { tx ->
                    val cpSnap = tx.get(canonicalRef)
                    val buyerSnap = tx.get(buyerRef)
                    val creatorSnap = tx.get(creatorRef)
                    val origBuyerTxSnap = tx.get(origBuyerTxRef)
                    val origCreatorTxSnap = tx.get(origCreatorTxRef)
                    val refundBuyerTxSnap = tx.get(refundBuyerTxRef)

                    if (refundBuyerTxSnap.exists()) {
                        throw IllegalStateException("This purchase has already been refunded")
                    }

                    val pointsPaid = (cpSnap.get("pointsPaid") as? Number)?.toInt() ?: 0
                    val creatorBalance = (creatorSnap.get("credits") as? Number)?.toInt() ?: 0
                    val buyerBalance = (buyerSnap.get("credits") as? Number)?.toInt() ?: 0

                    val validatedRefund = PurchaseLogic.validateRefund(
                        purchaseStatus = cpSnap.getString("status"),
                        pointsPaid = pointsPaid,
                        creatorCurrentBalance = creatorBalance
                    ).getOrThrow()

                    val now = System.currentTimeMillis()
                    val contentTitle = cpSnap.getString("contentTitle").orEmpty()
                    val buyerEmail = cpSnap.getString("buyerId").orEmpty()
                    val creatorEmail = cpSnap.getString("creatorId").orEmpty()

                    tx.update(buyerRef, "credits", buyerBalance + validatedRefund)
                    tx.update(creatorRef, "credits", creatorBalance - validatedRefund)
                    tx.delete(ownershipRef)
                    tx.update(
                        canonicalRef,
                        mapOf(
                            "status" to "REFUNDED",
                            "refundedAt" to now,
                            "refundReason" to reason
                        )
                    )
                    if (origBuyerTxSnap.exists()) {
                        tx.update(origBuyerTxRef, "status", "REFUNDED")
                    }
                    if (origCreatorTxSnap.exists()) {
                        tx.update(origCreatorTxRef, "status", "REFUNDED")
                    }

                    tx.set(
                        refundBuyerTxRef,
                        PointTransaction(
                            id = refundBuyerTxRef.id,
                            userId = buyerEmail,
                            amount = validatedRefund,
                            title = "Refund: $contentTitle",
                            type = "REFUND",
                            timestamp = now,
                            purchaseId = purchaseId,
                            purchaseType = purchaseType.value,
                            contentId = contentId,
                            contentTitle = contentTitle,
                            buyerId = buyerEmail,
                            buyerUid = buyerUid,
                            creatorId = creatorEmail,
                            creatorUid = creatorDocId,
                            pointsPaid = validatedRefund,
                            status = "COMPLETED",
                            role = "BUYER"
                        )
                    )
                    tx.set(
                        refundCreatorTxRef,
                        PointTransaction(
                            id = refundCreatorTxRef.id,
                            userId = creatorEmail,
                            amount = -validatedRefund,
                            title = "Refund Reversal: $contentTitle",
                            type = "REFUND",
                            timestamp = now,
                            purchaseId = purchaseId,
                            purchaseType = purchaseType.value,
                            contentId = contentId,
                            contentTitle = contentTitle,
                            buyerId = buyerEmail,
                            buyerUid = buyerUid,
                            creatorId = creatorEmail,
                            creatorUid = creatorDocId,
                            pointsPaid = validatedRefund,
                            status = "COMPLETED",
                            role = "CREATOR"
                        )
                    )
                }.addOnSuccessListener { onSuccess() }
                    .addOnFailureListener { e -> onFailure(e) }
            }
            .addOnFailureListener { e -> onFailure(e) }
    }
}
