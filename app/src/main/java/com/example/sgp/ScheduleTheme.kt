package com.example.sgp

import android.graphics.Color

data class ScheduleTheme(
    val screenBg: Int,
    val cardBg: Int,
    val cardStroke: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val headerBg: Int,
    val btnBg: Int,
    val btnText: Int,
    val isDark: Boolean
) {
    companion object {
        fun of(isDark: Boolean) = if (isDark) {
            ScheduleTheme(
                screenBg = Color.parseColor("#0F1B24"),
                cardBg = Color.parseColor("#16232E"),
                cardStroke = Color.parseColor("#2A3B48"),
                textPrimary = Color.parseColor("#F5F7F8"),
                textSecondary = Color.parseColor("#8FA6B8"),
                headerBg = Color.parseColor("#0B1620"),
                btnBg = Color.parseColor("#22323D"),
                btnText = Color.parseColor("#F5F7F8"),
                isDark = true
            )
        } else {
            ScheduleTheme(
                screenBg = Color.parseColor("#EAF1F5"),
                cardBg = Color.parseColor("#FFFFFF"),
                cardStroke = Color.parseColor("#D2C1B6"),
                textPrimary = Color.parseColor("#1B3C53"),
                textSecondary = Color.parseColor("#456882"),
                headerBg = Color.parseColor("#1B3C53"),
                btnBg = Color.parseColor("#1B3C53"),
                btnText = Color.parseColor("#F9F3EF"),
                isDark = false
            )
        }
    }
}