package com.example.sgp

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions

object PlaylistManager {

    private const val REWARD_POINTS = 500
    private val db = FirebaseFirestore.getInstance()

    private const val COLLECTION_SKILLS            = "skills"
    private const val COLLECTION_PURCHASED_PLAYLISTS = "purchasedPlaylists"
    private const val COLLECTION_PURCHASED_VIDEOS    = "purchasedPlaylistVideos"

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
                android.util.Log.e("PlaylistManager", "Failed to send notification", e)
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

    // ═════════════════════════════════════════════════════════════
    // PROGRESS TRACKING (existing — extended for individual videos)
    // ═════════════════════════════════════════════════════════════

    fun updateProgress(
        uid: String,
        playlistId: String,
        videoId: String,
        totalVideos: Int,
        onComplete: ((Boolean) -> Unit)? = null
    ) {
        android.util.Log.d("PlaylistManager", "=== updateProgress ===")
        android.util.Log.d("PlaylistManager", "uid: $uid, playlistId: $playlistId, videoId: $videoId, totalVideos: $totalVideos")

        if (uid.isBlank() || playlistId.isBlank() || videoId.isBlank() || totalVideos <= 0) {
            android.util.Log.d("PlaylistManager", "Invalid parameters, returning")
            onComplete?.invoke(false)
            return
        }

        val progressRef = db.collection("users").document(uid)
            .collection("playlistProgress").document(playlistId)
        val userRef = db.collection("users").document(uid)

        db.runTransaction { transaction ->
            // ─── ALL READS FIRST ────────────────────────────────────────

            // Check full playlist OR individual video ownership
            val fullPurchaseSnap = transaction.get(
                userRef.collection(COLLECTION_PURCHASED_PLAYLISTS).document(playlistId)
            )
            val videoPurchaseSnap = transaction.get(
                userRef.collection(COLLECTION_PURCHASED_VIDEOS)
                    .document(videoPurchaseDocId(playlistId, videoId))
            )

            if (!fullPurchaseSnap.exists() && !videoPurchaseSnap.exists()) {
                android.util.Log.d("PlaylistManager", "No ownership (full or video), skipping progress")
                return@runTransaction
            }

            val hasFullPlaylistAccess = fullPurchaseSnap.exists()

            // Get current progress
            val progressSnap = transaction.get(progressRef)
            val completedVideos = progressSnap.get("completedVideos") as? List<String> ?: emptyList()
            android.util.Log.d("PlaylistManager", "Current completed videos: $completedVideos")

            if (completedVideos.contains(videoId)) {
                android.util.Log.d("PlaylistManager", "Video already marked as completed")
                return@runTransaction
            }

            // Calculate new state
            val newList = completedVideos.toMutableList().apply { add(videoId) }
            val willComplete = hasFullPlaylistAccess && newList.size >= totalVideos
            android.util.Log.d("PlaylistManager", "New completed videos: $newList (willComplete=$willComplete)")

            // Read user doc BEFORE any writes
            val userSnap = transaction.get(userRef)

            // ─── ALL WRITES AFTER ALL READS ──────────────────────────

            transaction.set(progressRef, mapOf("completedVideos" to newList), SetOptions.merge())

            if (willComplete) {
                android.util.Log.d("PlaylistManager", "🎉 Playlist COMPLETED!")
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
                    android.util.Log.d("PlaylistManager", "✅ Reward granted: $REWARD_POINTS points")
                }
            }
        }.addOnSuccessListener {
            android.util.Log.d("PlaylistManager", "✅ Progress updated successfully!")

            db.collection("skills").document(playlistId).get()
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
            android.util.Log.e("PlaylistManager", "❌ Failed to update progress: ${e.message}", e)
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
        db.collection("users").document(uid)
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
    // FULL PLAYLIST PURCHASE
    // ═════════════════════════════════════════════════════════════

    fun hasPurchased(uid: String, playlistId: String, onResult: (Boolean) -> Unit) {
        if (uid.isBlank() || playlistId.isBlank()) {
            onResult(false)
            return
        }
        db.collection("users").document(uid)
            .collection(COLLECTION_PURCHASED_PLAYLISTS).document(playlistId)
            .get()
            .addOnSuccessListener { doc -> onResult(doc.exists()) }
            .addOnFailureListener { onResult(false) }
    }

    fun purchasePlaylist(
        uid: String,
        playlistId: String,
        price: Int,
        playlistTitle: String = "Playlist",
        onSuccess: () -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        if (uid.isBlank() || playlistId.isBlank() || price <= 0) {
            onFailure(IllegalArgumentException("Invalid arguments"))
            return
        }

        val userRef = db.collection("users").document(uid)
        val purchaseRef = userRef.collection(COLLECTION_PURCHASED_PLAYLISTS).document(playlistId)
        val skillRef = db.collection(COLLECTION_SKILLS).document(playlistId)

        db.runTransaction { transaction ->
            // Refuse if already owned
            val purchaseSnap = transaction.get(purchaseRef)
            if (purchaseSnap.exists()) {
                throw IllegalStateException("Already purchased")
            }

            // NEW: verify the price against the server-authoritative value
            // on the skill document — prevents underpayment via modified clients.
            val skillSnap = transaction.get(skillRef)
            if (!skillSnap.exists()) {
                throw IllegalStateException("Playlist no longer available")
            }
            val realPrice = (skillSnap.get("credits") as? Number)?.toInt() ?: price
            if (realPrice <= 0) {
                throw IllegalStateException("This playlist is free")
            }
            if (price != realPrice) {
                throw IllegalStateException("The price has changed. Please refresh and try again.")
            }

            // Balance check
            val userSnap = transaction.get(userRef)
            val credits = userSnap.getLong("credits")?.toInt() ?: 0
            if (credits < realPrice) {
                throw IllegalStateException("Insufficient credits")
            }

            // Atomic writes
            transaction.update(userRef, "credits", credits - realPrice)
            transaction.set(purchaseRef, mapOf(
                "purchasedAt" to System.currentTimeMillis(),
                "creditsPaid" to realPrice,
                "purchaseType" to "FULL_PLAYLIST",
                "status" to "active"
            ))
            transaction.update(skillRef, "accessCount", FieldValue.increment(1))
        }.addOnSuccessListener {
            notifyPlaylistPurchased(uid, playlistTitle)
            onSuccess()
        }.addOnFailureListener { e ->
            onFailure(e)
        }
    }

    // ═════════════════════════════════════════════════════════════
    // INDIVIDUAL VIDEO PURCHASE
    // ═════════════════════════════════════════════════════════════

    /**
     * Resolves the server-authoritative price for a specific video or demo.
     * Order of preference:
     *   1. 'demo'       → demoVideoCredits on the skill doc
     *   2. videoPrices  → map[vid] on the skill doc (new skills)
     *   3. videos[]     → nested credits field (legacy docs)
     * Returns null if no price can be determined (legacy doc with no price
     * at all, in which case the caller's price is trusted — this only
     * affects pre-migration docs).
     */
    private fun resolveServerPrice(skillSnap: DocumentSnapshot, videoId: String): Int? {
        if (videoId == "demo") {
            return (skillSnap.get("demoVideoCredits") as? Number)?.toInt() ?: 0
        }
        @Suppress("UNCHECKED_CAST")
        val prices = skillSnap.get("videoPrices") as? Map<*, *>
        (prices?.get(videoId) as? Number)?.toInt()?.let { return it }

        // Legacy fallback — read from the nested videos array
        @Suppress("UNCHECKED_CAST")
        val videos = skillSnap.get("videos") as? List<*>
        videos?.forEach { v ->
            if (v is Map<*, *> && v["id"] == videoId) {
                return (v["credits"] as? Number)?.toInt()
            }
        }
        return null
    }

    /** Checks whether the user has individually purchased a specific video. */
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
        db.collection("users").document(uid)
            .collection(COLLECTION_PURCHASED_VIDEOS)
            .document(videoPurchaseDocId(playlistId, videoId))
            .get()
            .addOnSuccessListener { doc -> onResult(doc.exists()) }
            .addOnFailureListener { onResult(false) }
    }

    /**
     * Loads the IDs of all videos this user has individually purchased for
     * this playlist. A single query is cheaper than N per-video lookups.
     */
    fun getOwnedVideoIds(
        uid: String,
        playlistId: String,
        onResult: (Set<String>) -> Unit
    ) {
        if (uid.isBlank() || playlistId.isBlank()) {
            onResult(emptySet())
            return
        }
        db.collection("users").document(uid)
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
                // Log so index / permission problems are visible instead of
                // silently returning "not purchased" to the UI.
                android.util.Log.e(
                    "PlaylistManager",
                    "getOwnedVideoIds failed for uid=$uid playlistId=$playlistId",
                    it
                )
                onResult(emptySet())
            }
    }

    /**
     * Atomically deducts credits and records an individual video purchase.
     *
     * NEW in this version:
     *  • Refuses if the user already owns the full playlist (spec §3).
     *  • Verifies [price] against the server-authoritative price stored on
     *    the skill doc (videoPrices map, or demoVideoCredits for the demo)
     *    — prevents underpayment via modified clients (spec §7).
     *  • Falls back to the nested videos[] array for pre-migration docs.
     *
     * Throws (rolling back the transaction) if:
     *   • the video/demo is already purchased
     *   • the user owns the full playlist
     *   • the video/demo price is zero or unavailable
     *   • the passed-in price doesn't match the server price
     *   • the user has insufficient credits
     */
    fun purchaseVideo(
        uid: String,
        playlistId: String,
        videoId: String,
        price: Int,
        videoTitle: String,
        onSuccess: () -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        if (uid.isBlank() || playlistId.isBlank() || videoId.isBlank() || price < 0) {
            onFailure(IllegalArgumentException("Invalid arguments"))
            return
        }

        val userRef = db.collection("users").document(uid)
        val purchaseRef = userRef.collection(COLLECTION_PURCHASED_VIDEOS)
            .document(videoPurchaseDocId(playlistId, videoId))
        val fullPlaylistRef = userRef.collection(COLLECTION_PURCHASED_PLAYLISTS)
            .document(playlistId)
        val skillRef = db.collection(COLLECTION_SKILLS).document(playlistId)

        db.runTransaction { transaction ->
            // ─── ALL READS FIRST ────────────────────────────────────

            // NEW: refuse if user already owns the full playlist
            val fullPlaylistSnap = transaction.get(fullPlaylistRef)
            if (fullPlaylistSnap.exists()) {
                throw IllegalStateException("You already own this playlist")
            }

            // Refuse if already purchased
            val purchaseSnap = transaction.get(purchaseRef)
            if (purchaseSnap.exists()) {
                throw IllegalStateException("Already purchased")
            }

            // NEW: verify the price against the server-authoritative value
            val skillSnap = transaction.get(skillRef)
            if (!skillSnap.exists()) {
                throw IllegalStateException("Content no longer available")
            }
            val realPrice = resolveServerPrice(skillSnap, videoId) ?: price
            if (realPrice <= 0) {
                throw IllegalStateException("This content is free")
            }
            if (price != realPrice) {
                throw IllegalStateException("The price has changed. Please refresh and try again.")
            }

            // Balance check
            val userSnap = transaction.get(userRef)
            val credits = userSnap.getLong("credits")?.toInt() ?: 0
            if (credits < realPrice) {
                throw IllegalStateException("Insufficient credits")
            }

            // ─── ALL WRITES AFTER ALL READS ────────────────────────
            transaction.update(userRef, "credits", credits - realPrice)

            transaction.set(purchaseRef, mapOf(
                "playlistId" to playlistId,
                "videoId" to videoId,
                "videoTitle" to videoTitle,
                "purchaseType" to "INDIVIDUAL_VIDEO",
                "creditsPaid" to realPrice,
                "purchasedAt" to System.currentTimeMillis(),
                "status" to "active"
            ))
        }.addOnSuccessListener {
            onSuccess()
        }.addOnFailureListener { e ->
            onFailure(e)
        }
    }
}