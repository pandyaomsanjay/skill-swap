package com.example.sgp

import android.content.Context
import android.util.Log
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Schedules two push reminders per *live session* of a finalized trade:
 *   • 24h before the session starts
 *   • 1h  before the session starts
 *
 * Phase 3 fixes:
 *   • Loops over ALL live sessions (previously only scheduled the first one).
 *   • Unique work name is `trade_reminder_{tradeId}_{sessionId}_{window}` so
 *     rescheduling a specific session only replaces its own reminders.
 *   • cancelForTrade() cancels by tag, so it catches every session at once
 *     without needing to enumerate ids.
 *
 * Legacy single-session trades (only `finalizedSchedule` set) are handled by
 * synthesising one session on the fly.
 */
object MeetingReminderScheduler {

    private const val TAG = "MeetingReminder"
    private const val TWENTY_FOUR_HOURS_MS = 24L * 60 * 60 * 1000
    private const val ONE_HOUR_MS = 60L * 60 * 1000

    fun scheduleForTrade(context: Context, trade: Trade) {
        val sessions: List<TradeSession> = when {
            trade.finalizedSessions.isNotEmpty() ->
                trade.finalizedSessions.filter { it.isLive && it.startMillis > 0L }
            trade.finalizedSchedule > 0L -> listOf(
                TradeSession(
                    id = "legacy_finalized",
                    startMillis = trade.finalizedSchedule,
                    durationMinutes = 60,
                    endMillis = trade.finalizedSchedule + ONE_HOUR_MS,
                    status = TradeSessionStatus.CONFIRMED.value
                )
            )
            else -> emptyList()
        }

        if (sessions.isEmpty()) {
            Log.d(TAG, "No live sessions to schedule for ${trade.id}")
            return
        }

        val now = System.currentTimeMillis()
        for (session in sessions) {
            val start = session.startMillis
            if (start <= now) continue  // past — worker wouldn't fire anyway

            val for24h = start - TWENTY_FOUR_HOURS_MS
            val for1h = start - ONE_HOUR_MS
            if (for24h > now) enqueue(context, trade, session, delayMs = for24h - now, window = "24h")
            if (for1h > now) enqueue(context, trade, session, delayMs = for1h - now, window = "1h")
        }
    }

    fun cancelForTrade(context: Context, tradeId: String) {
        WorkManager.getInstance(context).cancelAllWorkByTag("trade_reminder_$tradeId")
    }

    /** Cancel only one session's reminders (used after a reschedule or session cancel). */
    fun cancelForSession(context: Context, tradeId: String, sessionId: String) {
        val wm = WorkManager.getInstance(context)
        wm.cancelUniqueWork("trade_reminder_${tradeId}_${sessionId}_24h")
        wm.cancelUniqueWork("trade_reminder_${tradeId}_${sessionId}_1h")
    }

    private fun enqueue(context: Context, trade: Trade, session: TradeSession, delayMs: Long, window: String) {
        val offeredDisplay =
            if (trade.isPointsExchange) "${trade.offeredPoints} points"
            else trade.offeredResourceTitle

        val input = Data.Builder()
            .putString(MeetingReminderWorker.KEY_TRADE_ID, trade.id)
            .putString(MeetingReminderWorker.KEY_REQUESTER_ID, trade.requesterId)
            .putString(MeetingReminderWorker.KEY_REQUESTER_NAME, trade.requesterName)
            .putString(MeetingReminderWorker.KEY_RECEIVER_ID, trade.receiverId)
            .putString(MeetingReminderWorker.KEY_RECEIVER_NAME, trade.receiverName)
            .putString(MeetingReminderWorker.KEY_REQUESTED_TITLE, trade.requestedResourceTitle)
            .putString(MeetingReminderWorker.KEY_OFFERED_TITLE, offeredDisplay)
            .putLong(MeetingReminderWorker.KEY_SCHEDULE, session.startMillis)
            .putString(MeetingReminderWorker.KEY_WINDOW, window)
            .build()

        val request = OneTimeWorkRequestBuilder<MeetingReminderWorker>()
            .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
            .setInputData(input)
            .addTag("trade_reminder")
            .addTag("trade_reminder_${trade.id}")
            .addTag("trade_reminder_${trade.id}_${session.id}")
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "trade_reminder_${trade.id}_${session.id}_$window",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }
}