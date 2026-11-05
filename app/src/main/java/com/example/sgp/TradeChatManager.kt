package com.example.sgp

import android.content.Context
import android.net.Uri
import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * Authoritative manager and permission enforcement engine for trade chat.
 * Governs message creation, authoritative chat expiry calculation, attachment handling,
 * and read-only enforcement.
 *
 * Message deletion ("Delete for me" / "Delete for everyone") is handled by
 * TradeChatActivity directly on the Firestore document so the security rules
 * (see firestore.rules → trades/{tradeId}/messages) can scope each operation
 * to the correct participant. This manager deliberately does not expose a
 * delete API.
 */
object TradeChatManager {

    private const val TAG = "TradeChatManager"
    const val STORAGE_BUCKET = "media"

    /** 24-hour grace period after the final session concludes before chat moves to read-only. */
    const val CHAT_GRACE_PERIOD_MS = 24 * 60 * 60 * 1000L

    const val MAX_DOC_SIZE_BYTES = 25L * 1024 * 1024       // 25 MB
    const val MAX_VIDEO_SIZE_BYTES = 100L * 1024 * 1024     // 100 MB

    private val db: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }

    sealed class ChatAccess {
        data class Active(val closingDeadlineMillis: Long) : ChatAccess()
        data class ReadOnly(val reason: String, val closingDeadlineMillis: Long) : ChatAccess()
        data class Denied(val reason: String) : ChatAccess()
    }

    data class FileAttachment(
        val fileUrl: String,
        val fileName: String,
        val fileSize: Long,
        val mimeType: String,
        val storagePath: String,
        val isVideo: Boolean
    )

    /**
     * Calculates the authoritative closing deadline for a trade chat.
     * Derived exclusively from the latest session records in the Trade document.
     * Never trusts an expiry deadline supplied by the client.
     */
    fun calculateChatClosingDeadline(trade: Trade): Long {
        val sessions = when {
            trade.finalizedSessions.isNotEmpty() -> trade.finalizedSessions
            trade.sessions.isNotEmpty() -> trade.sessions
            else -> emptyList()
        }

        val latestSessionEnd = if (sessions.isNotEmpty()) {
            sessions.maxOfOrNull { it.effectiveEndMillis } ?: 0L
        } else {
            val sched = if (trade.finalizedSchedule > 0L) trade.finalizedSchedule else trade.proposedSchedule
            if (sched > 0L) sched + (60 * 60 * 1000L) else 0L
        }

        val baseTime = if (latestSessionEnd > 0L) {
            latestSessionEnd
        } else if (trade.completedAt > 0L) {
            trade.completedAt
        } else if (trade.respondedAt > 0L) {
            trade.respondedAt
        } else {
            trade.timestamp
        }

        return baseTime + CHAT_GRACE_PERIOD_MS
    }

    /**
     * Central server-side permission check for accessing or messaging in a trade chat.
     * Enforces:
     *  1. Only the two authorized trade participants can access the chat.
     *  2. Active unexpired trades allow full communication (Active).
     *  3. Expired or Completed trades allow read-only access (ReadOnly).
     *  4. Pending, counter-proposed, rejected, or cancelled trades deny access (Denied).
     */
    fun evaluateChatAccess(
        trade: Trade,
        userEmail: String,
        nowMillis: Long = System.currentTimeMillis()
    ): ChatAccess {
        if (userEmail.isBlank()) {
            return ChatAccess.Denied("Authentication required to access trade chat")
        }

        val isRequester = trade.requesterId.equals(userEmail, ignoreCase = true)
        val isReceiver = trade.receiverId.equals(userEmail, ignoreCase = true)
        if (!isRequester && !isReceiver) {
            return ChatAccess.Denied("Unauthorized: You are not a participant in this trade")
        }

        val status = TradeStatus.fromString(trade.status)
        val deadline = calculateChatClosingDeadline(trade)

        return when (status) {
            TradeStatus.ACCEPTED, TradeStatus.SCHEDULE_FINALIZED -> {
                if (nowMillis <= deadline) {
                    ChatAccess.Active(deadline)
                } else {
                    ChatAccess.ReadOnly("Chat window closed after the final session.", deadline)
                }
            }
            TradeStatus.COMPLETED -> {
                ChatAccess.ReadOnly("Trade has been completed. Chat is in read-only mode.", deadline)
            }
            TradeStatus.PENDING, TradeStatus.COUNTER_PROPOSED -> {
                ChatAccess.Denied("Chat is only available after trade is accepted by both participants.")
            }
            TradeStatus.REJECTED, TradeStatus.CANCELLED, TradeStatus.EXPIRED -> {
                ChatAccess.Denied("Chat is not available for ${status.value} trades.")
            }
        }
    }

    /**
     * Sends a message to a trade chat after evaluating authoritative permissions.
     *
     * Message content is immutable after it is created. Deletion
     * ("Delete for me" / "Delete for everyone") is performed by TradeChatActivity
     * directly on the Firestore document, so the security rules can scope each
     * operation to the correct participant. See firestore.rules →
     * trades/{tradeId}/messages/{messageId}.
     */
    suspend fun sendMessage(
        tradeId: String,
        senderEmail: String,
        senderName: String,
        text: String,
        attachment: FileAttachment? = null
    ): Result<TradeChatMessage> = runCatching {
        require(tradeId.isNotBlank()) { "Trade ID required" }
        require(senderEmail.isNotBlank()) { "Sender email required" }

        val tradeDoc = db.collection("trades").document(tradeId).get().await()
        if (!tradeDoc.exists()) {
            throw NoSuchElementException("Trade not found")
        }

        val trade = tradeDoc.toObject(Trade::class.java)?.apply { id = tradeDoc.id }
            ?: throw IllegalStateException("Failed to parse trade")

        val access = evaluateChatAccess(trade, senderEmail)
        if (access !is ChatAccess.Active) {
            val reason = when (access) {
                is ChatAccess.ReadOnly -> access.reason
                is ChatAccess.Denied -> access.reason
                else -> "Chat is closed"
            }
            throw IllegalStateException("Cannot send message: $reason")
        }

        val trimmedText = text.trim()
        if (trimmedText.isBlank() && attachment == null) {
            throw IllegalArgumentException("Message text or attachment required")
        }

        // Determine message type and link detection
        val (detectedUrl, detectedPlatform) = TradeChatMessage.detectLinkInfo(trimmedText)
        val messageType = when {
            attachment?.isVideo == true -> TradeChatMessage.TYPE_VIDEO
            attachment != null -> TradeChatMessage.TYPE_DOCUMENT
            detectedUrl != null -> TradeChatMessage.TYPE_LINK
            else -> TradeChatMessage.TYPE_TEXT
        }

        val messagesCollection = db.collection("trades").document(tradeId).collection("messages")
        val messageDoc = messagesCollection.document()

        val chatMessage = TradeChatMessage(
            id = messageDoc.id,
            tradeId = tradeId,
            senderId = senderEmail,
            senderName = senderName.ifBlank { senderEmail },
            text = trimmedText,
            timestamp = System.currentTimeMillis(),
            messageType = messageType,
            fileUrl = attachment?.fileUrl,
            fileName = attachment?.fileName,
            fileSize = attachment?.fileSize ?: 0L,
            mimeType = attachment?.mimeType,
            storagePath = attachment?.storagePath,
            linkUrl = detectedUrl,
            linkPlatform = detectedPlatform
        )

        messageDoc.set(chatMessage).await()

        // Update trade document with chat preview and deadline
        val preview = when (messageType) {
            TradeChatMessage.TYPE_DOCUMENT -> "📄 ${attachment?.fileName ?: "Document"}"
            TradeChatMessage.TYPE_VIDEO -> "🎥 ${attachment?.fileName ?: "Video"}"
            TradeChatMessage.TYPE_LINK -> "🔗 ${detectedPlatform ?: "Link"}: $trimmedText"
            else -> trimmedText
        }

        db.collection("trades").document(tradeId).update(
            mapOf(
                "chatClosingDeadline" to access.closingDeadlineMillis,
                "lastChatMessage" to preview,
                "lastChatSenderId" to senderEmail,
                "lastChatTimestamp" to System.currentTimeMillis()
            )
        ).await()

        Log.d(TAG, "Sent trade message ${chatMessage.id} in trade $tradeId")
        chatMessage
    }

    /**
     * Uploads an attachment (document or video) for a trade chat.
     */
    suspend fun uploadTradeAttachment(
        tradeId: String,
        userEmail: String,
        uri: Uri,
        originalName: String,
        mimeType: String,
        context: Context
    ): Result<FileAttachment> = withContext(Dispatchers.IO) {
        runCatching {
            require(tradeId.isNotBlank()) { "Trade ID required" }
            require(userEmail.isNotBlank()) { "User email required" }

            val tradeDoc = db.collection("trades").document(tradeId).get().await()
            val trade = tradeDoc.toObject(Trade::class.java)?.apply { id = tradeDoc.id }
                ?: throw NoSuchElementException("Trade not found")

            val access = evaluateChatAccess(trade, userEmail)
            if (access !is ChatAccess.Active) {
                throw IllegalStateException("Upload forbidden: chat is closed or unauthorized")
            }

            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalArgumentException("Cannot read selected file")

            val isVideo = mimeType.startsWith("video/") ||
                    originalName.endsWith(".mp4", ignoreCase = true) ||
                    originalName.endsWith(".mkv", ignoreCase = true) ||
                    originalName.endsWith(".mov", ignoreCase = true)

            val maxAllowed = if (isVideo) MAX_VIDEO_SIZE_BYTES else MAX_DOC_SIZE_BYTES
            if (bytes.size > maxAllowed) {
                val limitLabel = if (isVideo) "100 MB" else "25 MB"
                throw IllegalArgumentException("File exceeds maximum allowed size ($limitLabel)")
            }

            val ext = originalName.substringAfterLast('.', "")
            val safeExt = if (ext.isNotBlank()) ".$ext" else ""
            val storagePath = "trades/$tradeId/${UUID.randomUUID()}$safeExt"

            val bucket = SupabaseClient.client.storage.from(STORAGE_BUCKET)
            bucket.upload(path = storagePath, data = bytes) { upsert = true }

            val publicUrl = "https://ghrxltlstncjcizyyqfo.supabase.co/storage/v1/object/public/$STORAGE_BUCKET/$storagePath"

            FileAttachment(
                fileUrl = publicUrl,
                fileName = originalName,
                fileSize = bytes.size.toLong(),
                mimeType = mimeType,
                storagePath = storagePath,
                isVideo = isVideo
            )
        }
    }

    /**
     * Arbitrary content edits are disallowed by security rules. The only permitted
     * update to an existing message is the "Delete for everyone" flow, which clears
     * the attachment fields and replaces the text with "This message was deleted".
     * That flow is performed by TradeChatActivity directly (see deleteForEveryone).
     */
    fun editMessageForbidden(): Nothing {
        throw UnsupportedOperationException("Editing trade chat messages is not permitted")
    }
}