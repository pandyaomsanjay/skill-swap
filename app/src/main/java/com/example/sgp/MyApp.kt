package com.example.sgp

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.appcompat.app.AppCompatDelegate
import com.onesignal.OneSignal
import com.onesignal.debug.LogLevel
import com.onesignal.notifications.INotificationClickEvent
import com.onesignal.notifications.INotificationClickListener
import com.onesignal.notifications.INotificationLifecycleListener
import com.onesignal.notifications.INotificationWillDisplayEvent

class MyApp : Application() {

    override fun attachBaseContext(base: Context) {
        val langCode = LocaleHelper.getLanguageCode(base)
        val contextWithLocale = LocaleHelper.setLocale(base, langCode)
        super.attachBaseContext(contextWithLocale)
    }

    override fun onCreate() {
        super.onCreate()

        // Initialize the context holder so TradeManager can cancel
        // meeting reminders without needing a Context parameter threaded
        // through every call-site.
        AppContext.init(this)

        val prefs = getSharedPreferences(SettingsActivity.PREFS_NAME, MODE_PRIVATE)
        val isDarkMode = prefs.getBoolean(SettingsActivity.KEY_DARK_MODE, false)
        AppCompatDelegate.setDefaultNightMode(
            if (isDarkMode) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        )

        // OneSignal initialization
        OneSignal.Debug.logLevel = LogLevel.VERBOSE
        OneSignal.initWithContext(this, "68ee31c3-5a74-48c8-bf07-7751b4306618")

        // Tap handler: opens the right screen depending on the push type.
        OneSignal.Notifications.addClickListener(object : INotificationClickListener {
            override fun onClick(event: INotificationClickEvent) {
                val data = event.notification.additionalData ?: return
                val ctx = applicationContext

                // CHANGED: Handle both snake_case (from existing notifications)
                // and camelCase (from the new Supabase sync-all-reminders function)
                val tradeId = data.optString("trade_id").ifBlank { data.optString("tradeId") }

                val intent = when (data.optString("type")) {
                    "appeal_approved", "appeal_rejected" ->
                        Intent(ctx, UserAppealsActivity::class.java)
                            .putExtra("appealId", data.optString("appeal_id"))

                    "chat_message" ->
                        Intent(ctx, ChatActivity::class.java)
                            .putExtra("otherUserEmail", data.optString("other_email"))
                            .putExtra("otherUserName", data.optString("other_name"))
                            .putExtra("skillId", data.optString("skill_id").takeIf { it.isNotBlank() })
                            .putExtra("skillTitle", data.optString("skill_title").takeIf { it.isNotBlank() })

                    "trade_message", "trade_meeting_link", "trade_file",
                    "trade_chat_closing", "trade_chat_closed" ->
                        if (tradeId.isNotBlank()) {
                            Intent(ctx, TradeChatActivity::class.java)
                                .putExtra(TradeChatActivity.EXTRA_TRADE_ID, tradeId)
                        } else null

                    // ADDED: Handle the new scheduled session reminder from Supabase
                    "session_reminder" ->
                        if (tradeId.isNotBlank()) {
                            Intent(ctx, TradeDetailActivity::class.java)
                                .putExtra("tradeId", tradeId)
                        } else null

                    else ->
                        if (tradeId.isNotBlank()) {
                            Intent(ctx, TradeDetailActivity::class.java)
                                .putExtra("tradeId", tradeId)
                        } else null
                } ?: return

                startActivity(
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
            }
        })

        // Foreground notification display listener:
        // hide the push if the user is already looking at that chat.
        OneSignal.Notifications.addForegroundLifecycleListener(object : INotificationLifecycleListener {
            override fun onWillDisplay(event: INotificationWillDisplayEvent) {
                val key = event.notification.additionalData?.optString("chat_key").orEmpty()
                if (key.isNotEmpty() && key == ActiveChat.key) {
                    event.preventDefault()
                } else {
                    event.notification.display()
                }
            }
        })
    }
}