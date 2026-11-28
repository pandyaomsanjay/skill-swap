package com.example.sgp

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Represents an individual scheduled session within a Trade.
 *
 * Fully supports multiple sessions per trade while remaining backward compatible
 * with legacy single-session trades.
 *
 * Phase 3: `actualEndMillis` is set by the server when an "early end" request
 * is mutually accepted. When > 0, the chat deadline is computed from it instead
 * of the planned `endMillis`.
 */
data class TradeSession(
    var id: String = "",
    var startMillis: Long = 0L,
    var durationMinutes: Int = 60,
    var endMillis: Long = 0L,
    var status: String = TradeSessionStatus.PROPOSED.value,
    var isModifiedInCounter: Boolean = false,
    var actualEndMillis: Long = 0L
) {
    /** Auto-computes endMillis if not explicitly set or invalid. */
    val effectiveEndMillis: Long
        get() = if (endMillis > startMillis) endMillis else startMillis + (durationMinutes.coerceAtLeast(1) * 60 * 1000L)

    /** End of session as recorded by the server (early end), or the planned end. */
    val realEndMillis: Long
        get() = if (actualEndMillis > 0L) actualEndMillis else effectiveEndMillis

    val sessionStatus: TradeSessionStatus
        get() = TradeSessionStatus.fromString(status)

    val isLive: Boolean
        get() = sessionStatus != TradeSessionStatus.CANCELLED && sessionStatus != TradeSessionStatus.COMPLETED

    /** Formats date, e.g. "5 Nov 2026". */
    val formattedDate: String
        get() {
            if (startMillis <= 0L) return "Unscheduled"
            return SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(startMillis))
        }

    /** Formats full date, e.g. "5 November 2026". */
    val formattedFullDate: String
        get() {
            if (startMillis <= 0L) return "Unscheduled"
            return SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).format(Date(startMillis))
        }

    /** Formats time range, e.g. "2:30 PM – 3:30 PM". */
    val formattedTimeRange: String
        get() {
            if (startMillis <= 0L) return "—"
            val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault())
            return "${timeFmt.format(Date(startMillis))} – ${timeFmt.format(Date(realEndMillis))}"
        }

    /** Formats full line, e.g. "Session 1 — 5 November 2026, 2:30–3:30 PM (60 min)". */
    fun displayString(sessionNumber: Int? = null): String {
        return if (sessionNumber != null) {
            "Session $sessionNumber — $formattedFullDate, $formattedTimeRange ($durationMinutes min)"
        } else {
            "$formattedFullDate, $formattedTimeRange ($durationMinutes min)"
        }
    }
}

enum class TradeSessionStatus(val value: String) {
    PROPOSED("proposed"),
    COUNTERED("countered"),
    CONFIRMED("confirmed"),
    COMPLETED("completed"),
    CANCELLED("cancelled");

    companion object {
        fun fromString(value: String?): TradeSessionStatus {
            if (value.isNullOrBlank()) return PROPOSED
            return entries.firstOrNull { it.value.equals(value, ignoreCase = true) } ?: PROPOSED
        }
    }
}