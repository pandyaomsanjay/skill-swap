package com.example.sgp

import android.os.Parcelable
import com.google.firebase.firestore.Exclude
import com.google.firebase.firestore.ServerTimestamp
import kotlinx.parcelize.Parcelize
import java.util.Date

/**
 * Model for messages exchanged in a dedicated trade chat space.
 * Supports text, documents, learning videos / recordings, and meeting links.
 */
@Parcelize
data class TradeChatMessage(
    var id: String = "",
    val tradeId: String = "",
    val senderId: String = "",             // email of sender
    val senderName: String = "",           // display name of sender
    val text: String = "",
    val timestamp: Long = 0L,
    @ServerTimestamp val serverTimestamp: Date? = null,
    val messageType: String = TYPE_TEXT,

    // File Attachment metadata (DOCUMENT, VIDEO)
    val fileUrl: String? = null,
    val fileName: String? = null,
    val fileSize: Long = 0L,
    val mimeType: String? = null,
    val storagePath: String? = null,
    val storageBucket: String? = null,     // "trade-files" for new files; null for legacy

    // Link metadata (LINK, or parsed meeting link)
    val linkUrl: String? = null,
    val linkPlatform: String? = null,      // "Google Meet", "Microsoft Teams", "Zoom", "Link"

    // Delete state (Part 2)
    var deleted: Boolean = false,
    var deletedFor: List<String> = emptyList()
) : Parcelable {

    @get:Exclude
    val hasFile: Boolean get() = !storagePath.isNullOrBlank() || !fileUrl.isNullOrBlank()

    companion object {
        const val TYPE_TEXT = "TEXT"
        const val TYPE_DOCUMENT = "DOCUMENT"
        const val TYPE_VIDEO = "VIDEO"
        const val TYPE_LINK = "LINK"
        const val TYPE_SYSTEM = "SYSTEM"

        /**
         * Detects if a text string contains a meeting link or general URL and determines its platform.
         */
        fun detectLinkInfo(text: String): Pair<String?, String?> {
            val trimmed = text.trim()
            val urlPattern = Regex("(?i)\\b(https?://[\\w+&@#/%?=~|!:,.;-]+)")
            val match = urlPattern.find(trimmed) ?: return Pair(null, null)
            val url = match.value
            val platform = when {
                url.contains("meet.google.com", ignoreCase = true) -> "Google Meet"
                url.contains("teams.microsoft.com", ignoreCase = true) || url.contains("teams.live.com", ignoreCase = true) -> "Microsoft Teams"
                url.contains("zoom.us", ignoreCase = true) -> "Zoom"
                url.contains("webex.com", ignoreCase = true) -> "Cisco Webex"
                else -> "Web Resource"
            }
            return Pair(url, platform)
        }

        fun formatFileSize(bytes: Long): String = when {
            bytes <= 0L -> "0 B"
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${bytes / 1024} KB"
            else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}