package com.example.sgp

/** One row of `trades/{id}/requests/{requestId}` (Phase 3). */
data class PendingRequest(
    var id: String = "",
    val tradeId: String = "",
    val type: String = "",             // "reschedule" | "session_cancel" | "trade_cancel" | "early_end"
    val status: String = "pending",
    val proposerId: String = "",
    val responderId: String = "",
    val sessionId: String = "",
    val fromStart: Long = 0L,
    val newStart: Long = 0L,
    val newDuration: Int = 0,
    val endMillis: Long = 0L,
    val reason: String = "",
    val counterOf: String = "",
    val createdAt: Long = 0L
) {
    val isReschedule: Boolean get() = type == "reschedule"
    val isSessionCancel: Boolean get() = type == "session_cancel"
    val isTradeCancel: Boolean get() = type == "trade_cancel"
    val isEarlyEnd: Boolean get() = type == "early_end"
}