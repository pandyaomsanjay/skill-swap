package com.example.sgp

sealed class ScheduleListItem {
    data class Header(val title: String) : ScheduleListItem()
    data class Session(
        val trade: Trade,
        val session: TradeSession,
        val partnerName: String,
        val skills: String,
        val timeLabel: String,
        val meetingTarget: String
    ) : ScheduleListItem()
}