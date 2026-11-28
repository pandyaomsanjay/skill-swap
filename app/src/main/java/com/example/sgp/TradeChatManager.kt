package com.example.sgp

import android.content.Context
import android.net.Uri
import com.google.firebase.firestore.FirebaseFirestore
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Client helper for trade chat. The gateway is the only writer of messages and files.
 * evaluateChatAccess is for UI state only; the server re-checks everything.
 */
object TradeChatManager {

    const val STORAGE_BUCKET = "trade-files"
    const val CHAT_GRACE_PERIOD_MS = 60 * 60 * 1000L          // final session end + 1 hour
    const val MAX_DOC_SIZE_BYTES = 25L * 1024 * 1024
    const val MAX_VIDEO_SIZE_BYTES = 50L * 1024 * 1024
    private val VIDEO_EXT = setOf("mp4", "mov", "mkv", "webm")

    sealed class ChatAccess {
        data class Active(val closingDeadlineMillis: Long) : ChatAccess()
        data class ReadOnly(val reason: String, val closingDeadlineMillis: Long) : ChatAccess()
        data class Denied(val reason: String) : ChatAccess()
    }

    fun calculateChatClosingDeadline(trade: Trade): Long {
        val sessions = if (trade.finalizedSessions.isNotEmpty()) trade.finalizedSessions else trade.sessions
        if (sessions.isNotEmpty()) {
            val live = sessions.filter { it.sessionStatus != TradeSessionStatus.CANCELLED }
            if (live.isEmpty()) return Long.MAX_VALUE            // chat stays open
            return live.maxOf { it.effectiveEndMillis } + CHAT_GRACE_PERIOD_MS
        }
        val sched = if (trade.finalizedSchedule > 0L) trade.finalizedSchedule else trade.proposedSchedule
        if (sched > 0L) return sched + 60 * 60 * 1000L + CHAT_GRACE_PERIOD_MS
        val base = when {
            trade.completedAt > 0L -> trade.completedAt
            trade.respondedAt > 0L -> trade.respondedAt
            else -> trade.timestamp
        }
        return base + CHAT_GRACE_PERIOD_MS
    }

    fun evaluateChatAccess(
        trade: Trade,
        userEmail: String,
        nowMillis: Long = ModerationClient.now()
    ): ChatAccess {
        if (userEmail.isBlank()) return ChatAccess.Denied("Authentication required to access trade chat")
        if (!trade.hasParticipant(userEmail)) {
            return ChatAccess.Denied("Unauthorized: You are not a participant in this trade")
        }
        val status = TradeStatus.fromString(trade.status)
        val deadline = calculateChatClosingDeadline(trade)
        return when (status) {
            TradeStatus.ACCEPTED, TradeStatus.SCHEDULE_FINALIZED, TradeStatus.COMPLETED ->
                if (nowMillis <= deadline) ChatAccess.Active(deadline)
                else ChatAccess.ReadOnly(
                    "This chat closed 1 hour after the final session. You can still read messages and download files.",
                    deadline
                )
            TradeStatus.PENDING, TradeStatus.COUNTER_PROPOSED ->
                ChatAccess.Denied("Chat is only available after trade is accepted by both participants.")
            TradeStatus.REJECTED, TradeStatus.CANCELLED, TradeStatus.EXPIRED ->
                ChatAccess.Denied("Chat is not available for ${status.value} trades.")
        }
    }

    /** Upload to the private bucket via a one-time token, then ask the gateway to post the message. */
    suspend fun sendFile(
        context: Context, tradeId: String, uri: Uri, fileName: String, declaredSize: Long
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            val max = if (ext in VIDEO_EXT) MAX_VIDEO_SIZE_BYTES else MAX_DOC_SIZE_BYTES
            if (declaredSize > max) {
                throw IllegalArgumentException("File is too large (max ${max / (1024 * 1024)} MB)")
            }
            val messageId = FirebaseFirestore.getInstance()
                .collection("trades").document(tradeId).collection("messages").document().id

            val init = ChatGateway.call(
                "trade-file/upload-url",
                JSONObject().put("tradeId", tradeId).put("messageId", messageId)
                    .put("fileName", fileName).put("size", declaredSize)
            )
            if (!init.ok || init.json == null) throw IllegalStateException(init.errorText())
            val path = init.json.getString("path")
            val token = init.json.getString("token")

            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalArgumentException("Cannot read selected file")
            if (bytes.size > max) throw IllegalArgumentException("File is too large")

            SupabaseClient.client.storage.from(STORAGE_BUCKET)
                .uploadToSignedUrl(path = path, token = token, data = bytes)

            val done = ChatGateway.call(
                "trade-file/send",
                JSONObject().put("tradeId", tradeId).put("messageId", messageId)
                    .put("fileName", fileName).put("path", path)
            )
            if (!done.ok) throw IllegalStateException(done.errorText())
        }
    }

    /** Fresh signed URL for download (5 min) or video playback (1 h). */
    suspend fun getFileUrl(tradeId: String, messageId: String, stream: Boolean): Result<String> =
        runCatching {
            val r = ChatGateway.call(
                "trade-file/download-url",
                JSONObject().put("tradeId", tradeId).put("messageId", messageId).put("stream", stream)
            )
            if (!r.ok || r.json == null) throw IllegalStateException(r.errorText())
            r.json.getString("url")
        }

    /** mode = "me" or "everyone". Removes the stored file too when deleting for everyone. */
    suspend fun deleteMessage(tradeId: String, messageId: String, mode: String): Result<Unit> =
        runCatching {
            val r = ChatGateway.call(
                "trade-chat/delete",
                JSONObject().put("tradeId", tradeId).put("messageId", messageId).put("mode", mode)
            )
            if (!r.ok) throw IllegalStateException(r.errorText())
        }
}

/** Friendly message from a gateway error response. File-private. */
private fun GatewayResponse.errorText(): String =
    json?.optString("message")?.takeIf { it.isNotBlank() } ?: when (httpStatus) {
        401 -> "Please sign in again."
        403 -> "You don't have access to this trade chat."
        412 -> "This chat is closed or not ready."
        else -> "Something went wrong. Please try again."
    }