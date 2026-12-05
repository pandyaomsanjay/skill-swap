package com.example.sgp

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

/**
 * Unified model for every skill-like item in SkillSwap.
 *
 * Supports two broad categories:
 *
 *  1. VIDEO-CENTRIC  (skillType = "single" | "playlist")
 *     - Single videos and playlists built from [videos]
 *
 *  2. RESOURCE-CENTRIC  (skillType = "resource")
 *     - NOTES, PDF, DOCUMENT, COURSE, LIVE_SESSION, OTHER
 *     - Uses [resourceType] plus the resource-specific fields
 *
 * All new fields default to safe values so legacy documents
 * continue to deserialize without any migration.
 */
@Parcelize
data class Skill(
    var id: String = "",

    // ─────────────────────────────────────────────────────────
    // OWNER
    // ─────────────────────────────────────────────────────────
    val userId: String = "",            // email of the uploader
    val userName: String = "",          // display name at upload time
    val creatorUid: String = "",        // Firebase UID of uploader (optional; legacy docs default "")

    // ─────────────────────────────────────────────────────────
    // CORE METADATA (shared by all skill types)
    // ─────────────────────────────────────────────────────────
    val title: String = "",
    val description: String = "",
    val category: String = "",
    val duration: String = "",          // human string: "45 min", "2h 30m"
    val credits: Int = 0,               // credit cost to access / trade
    val timestamp: Long = 0,            // millis; used for sorting

    // ─────────────────────────────────────────────────────────
    // TYPE DISCRIMINATOR
    // ─────────────────────────────────────────────────────────
    val skillType: String = "single",

    // ─────────────────────────────────────────────────────────
    // VIDEO-CENTRIC FIELDS
    // ─────────────────────────────────────────────────────────
    val videoUrl: String? = null,               // only for skillType = "single"
    val videos: List<PlaylistVideo>? = null,    // only for skillType = "playlist"

    // Playlist-specific
    val thumbnailUrl: String? = null,           // cover image (or fallback for single)
    val demoVideoUrl: String? = null,           // preview video (playlist)
    val demoVideoCredits: Int = 0,              // NEW: 0 = free preview, > 0 = paid demo
    val videoCount: Int = 0,                    // number of videos in the playlist
    val totalDuration: String? = null,          // "45 min", "2h 15m"

    // ─────────────────────────────────────────────────────────
    // RESOURCE-CENTRIC FIELDS (skillType = "resource")
    // ─────────────────────────────────────────────────────────
    val resourceType: String = "VIDEO",
    val resourceUrl: String? = null,
    val textContent: String? = null,
    val fileSize: Long = 0L,
    val mimeType: String? = null,

    // ─────────────────────────────────────────────────────────
    // LIVE SESSION FIELDS (resourceType = "LIVE_SESSION")
    // ─────────────────────────────────────────────────────────
    val liveSessionPlatform: String? = null,
    val liveSessionMode: String? = null,
    val liveSessionDurationMin: Int = 0,
    val liveSessionMeetingLink: String? = null,
    val liveSessionLocation: String? = null,

    // ─────────────────────────────────────────────────────────
    // UPLOADER-FACING METRICS
    // ─────────────────────────────────────────────────────────
    val accessCount: Int = 0,
    val isActive: Boolean = true,
    val isDeleted: Boolean = false,
    val deactivatedAt: Long? = null,

    // ─────────────────────────────────────────────────────────
    // NEW: Denormalized per-video prices.
    // Map key = PlaylistVideo.id, value = credits required for that video.
    // Stored at publish time so Firestore rules can verify purchase amounts
    // without needing to index into the nested videos[] array.
    // Null on legacy documents — the rules handle that case gracefully.
    // ─────────────────────────────────────────────────────────
    val videoPrices: Map<String, Int>? = null
) : Parcelable {

    // ═════════════════════════════════════════════════════════════
    // TYPED ACCESSORS — safe with legacy or partial documents
    // ═════════════════════════════════════════════════════════════

    val resourceTypeEnum: TradeResourceType
        get() = TradeResourceType.fromString(resourceType)

    val isVideoCentric: Boolean
        get() = skillType == "single" || skillType == "playlist"

    val isResourceCentric: Boolean
        get() = skillType == "resource"

    val isTextNotes: Boolean
        get() = skillType == "resource"
                && resourceType == "NOTES"
                && !textContent.isNullOrBlank()

    val hasAttachedFile: Boolean
        get() = !resourceUrl.isNullOrBlank()

    val isLiveSession: Boolean
        get() = skillType == "resource"
                && resourceType == "LIVE_SESSION"

    val displayThumbnailUrl: String?
        get() = when {
            !thumbnailUrl.isNullOrBlank() -> thumbnailUrl
            !videoUrl.isNullOrBlank() -> videoUrl
            !demoVideoUrl.isNullOrBlank() -> demoVideoUrl
            else -> null
        }

    val displayDuration: String
        get() = when {
            duration.isNotBlank() -> duration
            !totalDuration.isNullOrBlank() -> totalDuration!!
            liveSessionDurationMin > 0 -> "$liveSessionDurationMin min"
            else -> "—"
        }

    val displayFileSize: String
        get() = when {
            fileSize <= 0L -> "—"
            fileSize < 1024 -> "$fileSize B"
            fileSize < 1024 * 1024 -> "${fileSize / 1024} KB"
            else -> String.format("%.1f MB", fileSize / (1024.0 * 1024.0))
        }

    fun isOwnedBy(email: String): Boolean =
        email.isNotBlank() && userId.equals(email, ignoreCase = true)

    /** Resolves the credits required for a specific video in this playlist. */
    fun creditsForVideo(videoId: String): Int {
        videoPrices?.get(videoId)?.let { return it }
        // Legacy fallback: look inside the videos list
        return videos?.firstOrNull { it.id == videoId }?.credits ?: 0
    }

    companion object {
        const val TYPE_SINGLE = "single"
        const val TYPE_PLAYLIST = "playlist"
        const val TYPE_RESOURCE = "resource"

        const val RESOURCE_VIDEO = "VIDEO"
        const val RESOURCE_NOTES = "NOTES"
        const val RESOURCE_PDF = "PDF"
        const val RESOURCE_DOCUMENT = "DOCUMENT"
        const val RESOURCE_COURSE = "COURSE"
        const val RESOURCE_LIVE_SESSION = "LIVE_SESSION"
        const val RESOURCE_OTHER = "OTHER"
    }
}

@Parcelize
data class PlaylistVideo(
    val id: String = "",
    val title: String = "",
    val description: String = "",
    val videoUrl: String = "",
    val credits: Int = 0,
    val order: Int = 0,
    val duration: String = "",
    val createdAt: Long = System.currentTimeMillis()
) : Parcelable