package com.example.sgp

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.CalendarContract
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

class ScheduleActivity : BaseActivity() {

    private val db: FirebaseFirestore by lazy { FirebaseFirestore.getInstance() }
    private lateinit var prefs: SharedPreferences
    private lateinit var adapter: ScheduleAdapter
    private lateinit var theme: ScheduleTheme
    private lateinit var tvEmpty: TextView
    private lateinit var rv: RecyclerView

    private var requesterListener: ListenerRegistration? = null
    private var receiverListener: ListenerRegistration? = null
    private var asRequester: List<Trade> = emptyList()
    private var asReceiver: List<Trade> = emptyList()
    private var userEmail: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_schedule)

        prefs = getSharedPreferences(SettingsActivity.PREFS_NAME, Context.MODE_PRIVATE)
        theme = ScheduleTheme.of(prefs.getBoolean(SettingsActivity.KEY_DARK_MODE, false))

        userEmail = getSharedPreferences(Home.SHARED_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(Home.KEY_USER_EMAIL, null)
            ?: FirebaseAuth.getInstance().currentUser?.email
                    ?: ""

        tvEmpty = findViewById(R.id.tvEmptySchedule)
        rv = findViewById(R.id.rvSchedule)

        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        adapter = ScheduleAdapter(
            theme,
            onPrimary = { item -> onSessionAction(item) },
            onCalendar = { item -> addToCalendar(item) },
            onCardClick = { item -> TradeDetailActivity.start(this, item.trade.id) }
        )
        rv.layoutManager = LinearLayoutManager(this)
        rv.adapter = adapter

        applyTheme()
        listenForSessions()
    }

    override fun onResume() {
        super.onResume()
        val dark = prefs.getBoolean(SettingsActivity.KEY_DARK_MODE, false)
        if (dark != theme.isDark) {
            theme = ScheduleTheme.of(dark)
            applyTheme()
        } else {
            mergeAndRender()
        }
    }

    private fun applyTheme() {
        findViewById<View>(R.id.scheduleRoot).setBackgroundColor(theme.screenBg)
        findViewById<MaterialToolbar>(R.id.toolbar).apply {
            setBackgroundColor(theme.headerBg)
            setTitleTextColor(Color.parseColor("#F9F3EF"))
        }
        tvEmpty.setTextColor(theme.textSecondary)

        window.setBackgroundDrawable(ColorDrawable(theme.screenBg))
        window.statusBarColor = theme.headerBg
        window.navigationBarColor = theme.screenBg
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = !theme.isDark
        }

        mergeAndRender()
    }

    private fun listenForSessions() {
        requesterListener?.remove()
        receiverListener?.remove()

        if (userEmail.isBlank()) {
            renderItems(emptyList())
            return
        }

        val finalized = TradeStatus.SCHEDULE_FINALIZED.value

        requesterListener = db.collection("trades")
            .whereEqualTo("requesterId", userEmail)
            .whereEqualTo("status", finalized)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener
                asRequester = snapshot.documents.mapNotNull { doc ->
                    doc.toObject(Trade::class.java)?.copy(id = doc.id)
                }
                mergeAndRender()
            }

        receiverListener = db.collection("trades")
            .whereEqualTo("receiverId", userEmail)
            .whereEqualTo("status", finalized)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null) return@addSnapshotListener
                asReceiver = snapshot.documents.mapNotNull { doc ->
                    doc.toObject(Trade::class.java)?.copy(id = doc.id)
                }
                mergeAndRender()
            }
    }

    private fun mergeAndRender() {
        if (!::adapter.isInitialized) return
        val now = System.currentTimeMillis()

        val entries = (asRequester + asReceiver)
            .distinctBy { it.id }
            .flatMap { trade ->
                trade.effectiveSessions
                    .filter { s -> s.isLive && s.startMillis > 0L && s.realEndMillis >= now }
                    .map { s -> trade to s }
            }
            .sortedBy { it.second.startMillis }

        val items = mutableListOf<ScheduleListItem>()
        var lastGroup: String? = null

        for ((trade, session) in entries) {
            val group = ScheduleUtils.groupLabel(session.startMillis)
            if (group != lastGroup) {
                items.add(ScheduleListItem.Header(group))
                lastGroup = group
            }

            val partner = if (trade.isRequester(userEmail)) trade.receiverName else trade.requesterName

            items.add(
                ScheduleListItem.Session(
                    trade = trade,
                    session = session,
                    partnerName = partner.ifBlank { "Unknown user" },
                    skills = ScheduleUtils.exchangeSummary(trade),
                    timeLabel = ScheduleUtils.formatSessionTime(session.startMillis),
                    meetingTarget = ScheduleUtils.meetingTarget(trade)
                )
            )
        }
        renderItems(items)
    }

    private fun renderItems(items: List<ScheduleListItem>) {
        adapter.submit(items, theme)
        val empty = items.isEmpty()
        tvEmpty.visibility = if (empty) View.VISIBLE else View.GONE
        rv.visibility = if (empty) View.GONE else View.VISIBLE
    }

    private fun onSessionAction(item: ScheduleListItem.Session) {
        val target = item.meetingTarget.trim()
        when (ScheduleUtils.targetKind(target)) {
            ScheduleUtils.TargetKind.LINK -> {
                val url = if (target.startsWith("www.", ignoreCase = true)) "https://$target" else target
                launchSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)), "No app found to open this link")
            }
            ScheduleUtils.TargetKind.ADDRESS -> openInMaps(target)
            ScheduleUtils.TargetKind.NONE -> TradeDetailActivity.start(this, item.trade.id)
        }
    }

    private fun openInMaps(address: String) {
        val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(address)}"))
        try {
            startActivity(geo)
        } catch (e: ActivityNotFoundException) {
            val web = Uri.parse("https://www.google.com/maps/search/?api=1&query=${Uri.encode(address)}")
            launchSafely(Intent(Intent.ACTION_VIEW, web), "No app found to open maps")
        }
    }

    private fun addToCalendar(item: ScheduleListItem.Session) {
        val s = item.session
        val target = item.meetingTarget.trim()

        val notes = buildString {
            append("Skill swap: ${item.skills}")
            if (ScheduleUtils.isUrl(target)) append("\nJoin: $target")
        }

        val intent = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, s.startMillis)
            putExtra(CalendarContract.EXTRA_EVENT_END_TIME, s.realEndMillis)
            putExtra(CalendarContract.Events.TITLE, "SkillSwap with ${item.partnerName}")
            putExtra(CalendarContract.Events.DESCRIPTION, notes)
            if (target.isNotBlank()) putExtra(CalendarContract.Events.EVENT_LOCATION, target)
        }
        launchSafely(intent, "No calendar app found")
    }

    private fun launchSafely(intent: Intent, errorMessage: String) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, errorMessage, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        requesterListener?.remove()
        receiverListener?.remove()
    }
}