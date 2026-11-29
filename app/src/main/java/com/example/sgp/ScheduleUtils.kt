package com.example.sgp

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object ScheduleUtils {

    private const val DAY_MS = 24L * 60 * 60 * 1000

    enum class TargetKind { LINK, ADDRESS, NONE }

    fun isUrl(text: String): Boolean {
        val t = text.trim().lowercase(Locale.ROOT)
        return t.startsWith("http://") || t.startsWith("https://") || t.startsWith("www.")
    }

    fun targetKind(target: String): TargetKind = when {
        target.isBlank() -> TargetKind.NONE
        isUrl(target) -> TargetKind.LINK
        else -> TargetKind.ADDRESS
    }

    private fun startOfDay(millis: Long): Long =
        Calendar.getInstance().apply {
            timeInMillis = millis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    fun daysFromToday(millis: Long, now: Long = System.currentTimeMillis()): Int =
        Math.round((startOfDay(millis) - startOfDay(now)) / DAY_MS.toDouble()).toInt()

    fun groupLabel(millis: Long): String = when (val d = daysFromToday(millis)) {
        0 -> "Today"
        1 -> "Tomorrow"
        in 2..7 -> "This Week"
        in 8..14 -> "Next Week"
        else -> "Later"
    }

    fun formatSessionTime(millis: Long): String {
        val time = SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(millis))
        return when (daysFromToday(millis)) {
            0 -> "Today at $time"
            1 -> "Tomorrow at $time"
            else -> SimpleDateFormat("EEE, MMM d 'at' h:mm a", Locale.getDefault()).format(Date(millis))
        }
    }

    fun exchangeSummary(trade: Trade): String {
        val requested = trade.requestedResourceTitle.ifBlank { trade.requesterSkill }
        val given = when {
            trade.agreedPoints > 0 -> "${trade.agreedPoints} points"
            trade.isPointsExchange && trade.offeredPoints > 0 -> "${trade.offeredPoints} points"
            else -> trade.offeredResourceTitle.ifBlank { trade.receiverSkill }
        }
        return when {
            requested.isBlank() && given.isBlank() -> "Skill swap"
            given.isBlank() -> requested
            requested.isBlank() -> given
            else -> "$requested ↔ $given"
        }
    }

    fun meetingTarget(trade: Trade): String {
        if (!trade.shouldExposeMeetingDetails) return ""
        val info = trade.liveSessionInfoTyped
        val isOffline = info.mode.equals("offline", ignoreCase = true)
        val primary = if (isOffline) info.physicalLocation else info.meetingLink
        val fallback = if (isOffline) info.meetingLink else info.physicalLocation
        return primary.trim().ifEmpty { fallback.trim() }
    }
}