package com.example.sgp

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.card.MaterialCardView
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Full detail + action surface for one trade.
 * Works for both sides of the transaction; actions are gated by role + state.
 *
 * Theming follows the same pattern as ExploreActivity / CreateTradeActivity /
 * MyTradesActivity: a boolean flag in SharedPreferences ("dark_mode"),
 * applied by hand in applyTheme(), re-checked in onResume().
 *
 * Points / Material upgrade:
 *   • Original offer card shows points or material
 *   • Counter offer card appears once the receiver has countered
 *   • Final agreement card appears once both sides have agreed
 *   • Counter dialog supports either points or material (plus optional
 *     schedule change), all via TradeManager.counterTrade()
 *
 * FIXES:
 *   • Material picker is a class-level ActivityResultLauncher (registered
 *     during construction), not registered inside a click handler.
 *   • "Complete" button is hidden for the receiver on POINTS trades — only
 *     the requester can complete a points trade (the transaction moves
 *     credits and Firestore rules forbid the receiver from doing that).
 *
 * PHASE 3 (this version):
 *   • Session actions card: reschedule / cancel session / end session early
 *   • Pending requests card: accept / reject / counter / withdraw
 *   • Cancel on ACCEPTED / SCHEDULE_FINALIZED trades becomes a mutual-approval request
 */
class TradeDetailActivity : BaseActivity() {

    // ─────────────────────────────────────────────────────────────
    // CLASS-LEVEL LAUNCHERS
    // ─────────────────────────────────────────────────────────────
    private var pendingCounterMaterialCallback: ((id: String, type: String, title: String) -> Unit)? = null

    private val counterMaterialPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val cb = pendingCounterMaterialCallback
        pendingCounterMaterialCallback = null
        if (cb != null && result.resultCode == RESULT_OK && result.data != null) {
            val data = result.data!!
            cb(
                data.getStringExtra(SelectResourceActivity.EXTRA_RESOURCE_ID).orEmpty(),
                data.getStringExtra(SelectResourceActivity.EXTRA_RESOURCE_TYPE).orEmpty(),
                data.getStringExtra(SelectResourceActivity.EXTRA_RESOURCE_TITLE).orEmpty()
            )
        }
    }

    // ─────────────────────────────────────────────────────────────
    // STATE
    // ─────────────────────────────────────────────────────────────
    private lateinit var listener: ListenerRegistration
    private var requestsListener: ListenerRegistration? = null
    private var pendingRequests: List<PendingRequest> = emptyList()
    private var tradeId: String = ""
    private var currentTrade: Trade? = null
    private var myEmail: String = ""
    private var isRequester: Boolean = false

    private val db = FirebaseFirestore.getInstance()

    private lateinit var sharedPreferences: SharedPreferences
    private var isDarkModeEnabled = false

    // Header
    private lateinit var rootLayout: View
    private lateinit var headerBar: View
    private lateinit var btnBack: MaterialCardView
    private lateinit var ivBackIcon: ImageView
    private lateinit var tvTradeTitle: TextView

    // Cards
    private lateinit var cardStatusPill: MaterialCardView
    private lateinit var cardParticipants: MaterialCardView
    private lateinit var cardResources: MaterialCardView
    private lateinit var cardOriginalOffer: MaterialCardView
    private lateinit var cardCounterOffer: MaterialCardView
    private lateinit var cardFinalAgreement: MaterialCardView
    private lateinit var cardScheduleCard: MaterialCardView
    private lateinit var cardMessageCard: MaterialCardView
    private lateinit var dividerResources: View
    private lateinit var tvSwapArrow: TextView

    // Phase 3 cards
    private lateinit var cardSessionActions: MaterialCardView
    private lateinit var llSessionActions: LinearLayout
    private lateinit var cardPendingRequests: MaterialCardView
    private lateinit var llPendingRequests: LinearLayout

    // Section labels
    private lateinit var tvLabelOffer: TextView
    private lateinit var tvLabelReceive: TextView
    private lateinit var tvLabelSchedule: TextView
    private lateinit var tvLabelMeeting: TextView
    private lateinit var tvLabelMessage: TextView
    private lateinit var tvOriginalOfferLabel: TextView
    private lateinit var tvOriginalOfferValue: TextView
    private lateinit var tvCounterOfferTitle: TextView
    private lateinit var tvCounterOfferValue: TextView
    private lateinit var tvCounterOfferMessage: TextView
    private lateinit var tvFinalAgreementValue: TextView

    // Action buttons
    private lateinit var tvStatus: TextView
    private lateinit var btnAccept: MaterialButton
    private lateinit var btnCounter: MaterialButton
    private lateinit var btnReject: MaterialButton
    private lateinit var btnCancel: MaterialButton
    private lateinit var btnComplete: MaterialButton
    private lateinit var btnAcceptCounter: MaterialButton
    private lateinit var btnOpenTradeChat: MaterialButton

    // Participants
    private lateinit var ivRequesterAvatar: ImageView
    private lateinit var tvRequesterName: TextView
    private lateinit var tvRequesterRating: TextView
    private lateinit var ivReceiverAvatar: ImageView
    private lateinit var tvReceiverName: TextView
    private lateinit var tvReceiverRating: TextView

    // Meeting details
    private lateinit var cardMeetingDetails: View
    private lateinit var tvMeetingPlatform: TextView
    private lateinit var tvMeetingLink: TextView

    // ─────────────────────────────────────────────────────────────
    // PALETTE
    // ─────────────────────────────────────────────────────────────
    private val lightScreenBg = Color.parseColor("#EAF1F5")
    private val lightCardBg = Color.parseColor("#FFFFFF")
    private val lightCardStroke = Color.parseColor("#D2C1B6")
    private val lightTextPrimary = Color.parseColor("#1B3C53")
    private val lightTextSecondary = Color.parseColor("#456882")
    private val lightHeaderBg = Color.parseColor("#1B3C53")
    private val lightBackButtonBg = Color.parseColor("#456882")
    private val lightStatusPillBg = Color.parseColor("#F9F3EF")
    private val lightDivider = Color.parseColor("#EAF1F5")

    private val darkScreenBg = Color.parseColor("#0F1B24")
    private val darkCardBg = Color.parseColor("#16232E")
    private val darkCardStroke = Color.parseColor("#2A3B48")
    private val darkTextPrimary = Color.parseColor("#F5F7F8")
    private val darkTextSecondary = Color.parseColor("#8FA6B8")
    private val darkHeaderBg = Color.parseColor("#0B1620")
    private val darkBackButtonBg = Color.parseColor("#22323D")
    private val darkStatusPillBg = Color.parseColor("#22323D")
    private val darkDivider = Color.parseColor("#2A3B48")

    private val headerTitleColor = Color.parseColor("#F9F3EF")

    private val destructive = Color.parseColor("#DC2626")
    private val acceptGreen = Color.parseColor("#2E7D32")
    private val primaryBlue = Color.parseColor("#456882")
    private val counterPurple = Color.parseColor("#7C3AED")

    // ═════════════════════════════════════════════════════════════
    // LIFECYCLE
    // ═════════════════════════════════════════════════════════════

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_trade_detail)

        sharedPreferences = getSharedPreferences(
            SettingsActivity.PREFS_NAME, Context.MODE_PRIVATE
        )
        isDarkModeEnabled = sharedPreferences.getBoolean(
            SettingsActivity.KEY_DARK_MODE, false
        )

        myEmail = FirebaseAuth.getInstance().currentUser?.email.orEmpty()
        if (myEmail.isBlank()) {
            Toast.makeText(this, "Please log in first", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        tradeId = intent.getStringExtra(EXTRA_TRADE_ID).orEmpty()
        if (tradeId.isBlank()) {
            Toast.makeText(this, "Invalid trade", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        bindViews()
        setupHeader()
        setupActions()
        applyTheme(isDarkModeEnabled)

        listener = TradeManager.listenToTrade(
            tradeId = tradeId,
            onUpdate = { trade ->
                if (trade == null) {
                    Toast.makeText(
                        this@TradeDetailActivity,
                        TradeValidator.ERR_UNAVAILABLE,
                        Toast.LENGTH_SHORT
                    ).show()
                    finish()
                    return@listenToTrade
                }
                currentTrade = trade
                isRequester = trade.isRequester(myEmail)
                bind(trade)
                loadParticipantProfile(trade.requesterId, isRequester = true)
                loadParticipantProfile(trade.receiverId, isRequester = false)
                bindMeetingDetails(trade)
            },
            onError = { e ->
                Toast.makeText(
                    this,
                    TradeValidator.mapException(e),
                    Toast.LENGTH_SHORT
                ).show()
            }
        )

        requestsListener = TradeManager.listenToTradeRequests(
            tradeId = tradeId,
            onUpdate = { list ->
                pendingRequests = list
                renderPendingRequests()
                renderSessionActions(currentTrade)
            },
            onError = { e ->
                android.util.Log.e("TradeDetailActivity", "Requests listener failed", e)
            }
        )
    }

    override fun onResume() {
        super.onResume()
        val savedDark = sharedPreferences.getBoolean(
            SettingsActivity.KEY_DARK_MODE, false
        )
        if (savedDark != isDarkModeEnabled) applyTheme(savedDark)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyTheme(isDarkModeEnabled)
    }

    private fun bindViews() {
        rootLayout = findViewById(R.id.rootLayout)
        headerBar = findViewById(R.id.headerBar)
        btnBack = findViewById(R.id.btnBack)
        ivBackIcon = findViewById(R.id.ivBackIcon)
        tvTradeTitle = findViewById(R.id.tvTradeTitle)

        cardStatusPill = findViewById(R.id.cardStatusPill)
        cardParticipants = findViewById(R.id.cardParticipants)
        cardResources = findViewById(R.id.cardResources)
        cardOriginalOffer = findViewById(R.id.cardOriginalOffer)
        cardCounterOffer = findViewById(R.id.cardCounterOffer)
        cardFinalAgreement = findViewById(R.id.cardFinalAgreement)
        cardScheduleCard = findViewById(R.id.cardSchedule)
        cardMessageCard = findViewById(R.id.cardMessage)
        dividerResources = findViewById(R.id.dividerResources)
        tvSwapArrow = findViewById(R.id.tvSwapArrow)

        cardSessionActions = findViewById(R.id.cardSessionActions)
        llSessionActions = findViewById(R.id.llSessionActions)
        cardPendingRequests = findViewById(R.id.cardPendingRequests)
        llPendingRequests = findViewById(R.id.llPendingRequests)

        tvLabelOffer = findViewById(R.id.tvLabelOffer)
        tvLabelReceive = findViewById(R.id.tvLabelReceive)
        tvLabelSchedule = findViewById(R.id.tvLabelSchedule)
        tvLabelMeeting = findViewById(R.id.tvLabelMeeting)
        tvLabelMessage = findViewById(R.id.tvLabelMessage)
        tvOriginalOfferLabel = findViewById(R.id.tvOriginalOfferLabel)
        tvOriginalOfferValue = findViewById(R.id.tvOriginalOfferValue)
        tvCounterOfferTitle = findViewById(R.id.tvCounterOfferTitle)
        tvCounterOfferValue = findViewById(R.id.tvCounterOfferValue)
        tvCounterOfferMessage = findViewById(R.id.tvCounterOfferMessage)
        tvFinalAgreementValue = findViewById(R.id.tvFinalAgreementValue)

        tvStatus = findViewById(R.id.tvTradeStatus)

        btnAccept = findViewById(R.id.btnAcceptTrade)
        btnCounter = findViewById(R.id.btnCounterSchedule)
        btnReject = findViewById(R.id.btnRejectTrade)
        btnCancel = findViewById(R.id.btnCancelTrade)
        btnComplete = findViewById(R.id.btnCompleteTrade)
        btnAcceptCounter = findViewById(R.id.btnAcceptCounterSchedule)
        btnOpenTradeChat = findViewById(R.id.btnOpenTradeChat)

        ivRequesterAvatar = findViewById(R.id.ivRequesterAvatar)
        tvRequesterName = findViewById(R.id.tvRequesterName)
        tvRequesterRating = findViewById(R.id.tvRequesterRating)

        ivReceiverAvatar = findViewById(R.id.ivReceiverAvatar)
        tvReceiverName = findViewById(R.id.tvReceiverName)
        tvReceiverRating = findViewById(R.id.tvReceiverRating)

        cardMeetingDetails = findViewById(R.id.cardMeetingDetails)
        tvMeetingPlatform = findViewById(R.id.tvMeetingPlatform)
        tvMeetingLink = findViewById(R.id.tvMeetingLink)
    }

    private fun setupHeader() {
        btnBack.setOnClickListener { finish() }
    }

    private fun setupActions() {
        btnAccept.setOnClickListener { confirmAccept() }
        btnCounter.setOnClickListener { openCounterTradeDialog() }
        btnReject.setOnClickListener { confirmReject() }
        btnCancel.setOnClickListener { confirmCancel() }
        btnComplete.setOnClickListener { confirmComplete() }
        btnAcceptCounter.setOnClickListener { confirmAcceptCounter() }
        btnOpenTradeChat.setOnClickListener {
            TradeChatActivity.start(this, tradeId)
        }
    }

    // ─────────────────────────────────────────────────────────────
    // THEME
    // ─────────────────────────────────────────────────────────────
    private fun applyTheme(isDark: Boolean) {
        isDarkModeEnabled = isDark

        val screenBg = if (isDark) darkScreenBg else lightScreenBg
        val cardBg = if (isDark) darkCardBg else lightCardBg
        val cardStroke = if (isDark) darkCardStroke else lightCardStroke
        val textPrimary = if (isDark) darkTextPrimary else lightTextPrimary
        val textSecondary = if (isDark) darkTextSecondary else lightTextSecondary
        val headerBg = if (isDark) darkHeaderBg else lightHeaderBg
        val backButtonBg = if (isDark) darkBackButtonBg else lightBackButtonBg
        val statusPillBg = if (isDark) darkStatusPillBg else lightStatusPillBg
        val divider = if (isDark) darkDivider else lightDivider

        rootLayout.setBackgroundColor(screenBg)
        headerBar.setBackgroundColor(headerBg)
        btnBack.setCardBackgroundColor(backButtonBg)
        ivBackIcon.imageTintList = ColorStateList.valueOf(headerTitleColor)
        tvTradeTitle.setTextColor(headerTitleColor)

        cardStatusPill.setCardBackgroundColor(statusPillBg)
        tvStatus.setTextColor(textPrimary)

        listOf(
            cardParticipants, cardResources, cardOriginalOffer,
            cardCounterOffer, cardScheduleCard, cardMessageCard,
            cardSessionActions, cardPendingRequests
        ).forEach {
            it.setCardBackgroundColor(cardBg)
            it.strokeColor = cardStroke
        }

        // Phase 3 card texts
        findViewById<TextView>(R.id.tvSessionActionsTitle).setTextColor(textPrimary)
        findViewById<TextView>(R.id.tvSessionActionsHint).setTextColor(textSecondary)
        findViewById<TextView>(R.id.tvPendingRequestsTitle).setTextColor(textPrimary)

        // Final agreement keeps its green tint in light mode, softened for dark
        if (isDark) {
            cardFinalAgreement.setCardBackgroundColor(Color.parseColor("#163B34"))
            cardFinalAgreement.strokeColor = Color.parseColor("#2D8577")
            tvFinalAgreementValue.setTextColor(textPrimary)
        } else {
            cardFinalAgreement.setCardBackgroundColor(Color.parseColor("#E4F1E9"))
            cardFinalAgreement.strokeColor = Color.parseColor("#34C77B")
            tvFinalAgreementValue.setTextColor(lightTextPrimary)
        }

        (cardMeetingDetails as? MaterialCardView)?.apply {
            setCardBackgroundColor(cardBg)
            strokeColor = cardStroke
        }

        tvSwapArrow.setTextColor(textPrimary)
        tvRequesterName.setTextColor(textPrimary)
        tvRequesterRating.setTextColor(textSecondary)
        tvReceiverName.setTextColor(textPrimary)
        tvReceiverRating.setTextColor(textSecondary)

        tvLabelOffer.setTextColor(textSecondary)
        tvLabelReceive.setTextColor(textSecondary)
        dividerResources.setBackgroundColor(divider)
        findViewById<TextView>(R.id.tvOfferedTitle).setTextColor(textPrimary)
        findViewById<TextView>(R.id.tvOfferedType).setTextColor(textSecondary)
        findViewById<TextView>(R.id.tvRequestedTitle).setTextColor(textPrimary)
        findViewById<TextView>(R.id.tvRequestedType).setTextColor(textSecondary)

        tvOriginalOfferLabel.setTextColor(textSecondary)
        tvOriginalOfferValue.setTextColor(textPrimary)

        tvCounterOfferValue.setTextColor(textPrimary)
        tvCounterOfferMessage.setTextColor(textSecondary)

        tvLabelSchedule.setTextColor(textSecondary)
        findViewById<TextView>(R.id.tvProposedSchedule).setTextColor(textPrimary)

        tvLabelMeeting.setTextColor(textSecondary)
        tvMeetingPlatform.setTextColor(textPrimary)
        tvMeetingLink.setTextColor(textSecondary)

        tvLabelMessage.setTextColor(textSecondary)
        findViewById<TextView>(R.id.tvMessage).setTextColor(textPrimary)

        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = !isDark
        insetsController.isAppearanceLightNavigationBars = !isDark
        window.statusBarColor = headerBg
        window.navigationBarColor = screenBg

        // Re-render dynamic Phase 3 cards so they pick up the new theme
        renderSessionActions(currentTrade)
        renderPendingRequests()
    }

    // ─────────────────────────────────────────────────────────────
    // PROFILE LOADING
    // ─────────────────────────────────────────────────────────────
    private fun loadParticipantProfile(email: String, isRequester: Boolean) {
        if (email.isBlank()) return

        db.collection("users").whereEqualTo("email", email).limit(1).get()
            .addOnSuccessListener { snap ->
                val user = snap.documents.firstOrNull()?.toObject(Users::class.java)
                    ?: return@addOnSuccessListener

                val iv = if (isRequester) ivRequesterAvatar else ivReceiverAvatar
                val tvName = if (isRequester) tvRequesterName else tvReceiverName
                val tvRating = if (isRequester) tvRequesterRating else tvReceiverRating

                tvName.text = user.name.ifBlank { email }
                tvRating.text = String.format(Locale.getDefault(), "⭐ %.1f", user.rating)

                if (user.profileImage.isNotBlank()) {
                    Glide.with(this)
                        .load(user.profileImage)
                        .circleCrop()
                        .placeholder(R.drawable.baseline_account_circle_24)
                        .error(R.drawable.baseline_account_circle_24)
                        .into(iv)
                } else {
                    iv.setImageResource(R.drawable.baseline_account_circle_24)
                }
            }
    }

    // ─────────────────────────────────────────────────────────────
    // BIND TRADE DATA
    // ─────────────────────────────────────────────────────────────
    private fun bind(trade: Trade) {

        // Resources card — for POINTS trades, show points in the "offered" slot
        if (trade.isPointsExchange) {
            findViewById<TextView>(R.id.tvOfferedTitle).text =
                "${trade.offeredPoints} points"
            findViewById<TextView>(R.id.tvOfferedType).text = "💰 Points"
        } else {
            findViewById<TextView>(R.id.tvOfferedTitle).text =
                trade.offeredResourceTitle.ifBlank { "—" }
            findViewById<TextView>(R.id.tvOfferedType).text =
                "${trade.offeredResourceTypeEnum.emoji} ${trade.offeredResourceTypeEnum.label}"
        }

        findViewById<TextView>(R.id.tvRequestedTitle).text =
            trade.requestedResourceTitle.ifBlank { "—" }
        findViewById<TextView>(R.id.tvRequestedType).text =
            "${trade.requestedResourceTypeEnum.emoji} ${trade.requestedResourceTypeEnum.label}"

        findViewById<TextView>(R.id.tvMessage).text =
            trade.message.ifBlank { "—" }

        // Schedules
        val llProposed = findViewById<LinearLayout>(R.id.llProposedSessions)
        val llCounter = findViewById<LinearLayout>(R.id.llCounterSessions)
        val llFinal = findViewById<LinearLayout>(R.id.llFinalSessions)
        llProposed?.removeAllViews()
        llCounter?.removeAllViews()
        llFinal?.removeAllViews()

        val proposedList = trade.effectiveProposedSessions
        if (proposedList.size > 1 && llProposed != null) {
            findViewById<TextView>(R.id.tvProposedSchedule).visibility = View.GONE
            llProposed.visibility = View.VISIBLE
            proposedList.forEachIndexed { idx, s ->
                renderSessionCard(llProposed, s, idx, "PROPOSED", Color.parseColor("#456882"))
            }
        } else {
            findViewById<TextView>(R.id.tvProposedSchedule).apply {
                visibility = View.VISIBLE
                text = if (proposedList.isNotEmpty()) {
                    val s = proposedList[0]
                    "${s.formattedFullDate} • ${s.formattedTimeRange} (${s.durationMinutes} min)"
                } else format(trade.proposedSchedule)
            }
            llProposed?.visibility = View.GONE
        }

        val hasCounter = trade.hasCounterSchedule
        findViewById<View>(R.id.cardCounter).visibility = if (hasCounter) View.VISIBLE else View.GONE
        if (hasCounter) {
            val counterList = trade.effectiveCounterSessions
            if (counterList.size > 1 && llCounter != null) {
                findViewById<TextView>(R.id.tvCounterSchedule).visibility = View.GONE
                llCounter.visibility = View.VISIBLE
                counterList.forEachIndexed { idx, s ->
                    renderSessionCard(llCounter, s, idx, "COUNTERED", Color.parseColor("#8B5CF6"))
                }
            } else {
                findViewById<TextView>(R.id.tvCounterSchedule).apply {
                    visibility = View.VISIBLE
                    text = if (counterList.isNotEmpty()) {
                        val s = counterList[0]
                        "${s.formattedFullDate} • ${s.formattedTimeRange} (${s.durationMinutes} min)"
                    } else format(trade.counterSchedule)
                }
                llCounter?.visibility = View.GONE
            }
        }

        val isFinal = trade.finalizedSchedule > 0L || trade.finalizedSessions.isNotEmpty()
        findViewById<View>(R.id.cardFinal).visibility = if (isFinal) View.VISIBLE else View.GONE
        if (isFinal) {
            val finalList = if (trade.finalizedSessions.isNotEmpty()) trade.finalizedSessions else trade.effectiveSessions
            if (finalList.size > 1 && llFinal != null) {
                findViewById<TextView>(R.id.tvFinalSchedule).visibility = View.GONE
                llFinal.visibility = View.VISIBLE
                finalList.forEachIndexed { idx, s ->
                    renderSessionCard(llFinal, s, idx, "CONFIRMED", Color.parseColor("#34C77B"))
                }
            } else {
                findViewById<TextView>(R.id.tvFinalSchedule).apply {
                    visibility = View.VISIBLE
                    text = if (finalList.isNotEmpty()) {
                        val s = finalList[0]
                        "${s.formattedFullDate} • ${s.formattedTimeRange} (${s.durationMinutes} min)"
                    } else format(trade.finalizedSchedule)
                }
                llFinal?.visibility = View.GONE
            }
        }

        // Original offer card
        tvOriginalOfferLabel.text =
            if (trade.isPointsExchange) "Points Offered" else "Resource Offered"
        tvOriginalOfferValue.text = trade.offerDisplay()

        // Counter offer card
        if (trade.hasCounterOffer) {
            cardCounterOffer.visibility = View.VISIBLE
            tvCounterOfferTitle.text = if (trade.isCounterPoints)
                "Counter: Points Requested from the other side"
            else
                "Counter: Material Requested from the other side"
            tvCounterOfferValue.text = trade.counterDisplay()
            tvCounterOfferMessage.text = trade.counterMessage.ifBlank { "—" }
        } else {
            cardCounterOffer.visibility = View.GONE
        }

        // Final agreement card
        if (trade.isFinalized) {
            cardFinalAgreement.visibility = View.VISIBLE
            tvFinalAgreementValue.text = trade.finalDisplay()
        } else {
            cardFinalAgreement.visibility = View.GONE
        }

        // Status pill
        tvStatus.text = trade.statusEnum.name.replace('_', ' ')

        // Actions
        applyActionVisibility(trade)

        // Phase 3
        renderSessionActions(trade)
        renderPendingRequests()
    }

    private fun renderSessionCard(
        parent: LinearLayout,
        session: TradeSession,
        index: Int,
        badgeText: String,
        badgeColor: Int
    ) {
        val dp8 = dp(8)
        val dp10 = dp(10)
        val dp12 = dp(12)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp8 }
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (isDarkModeEnabled) Color.parseColor("#1E2C38") else Color.parseColor("#F4F8FA"))
                setStroke(dp(1), if (isDarkModeEnabled) darkCardStroke else lightCardStroke)
            }
            setPadding(dp12, dp10, dp12, dp10)
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }

        val tvTitle = TextView(this).apply {
            text = "Session ${index + 1} • ${session.formattedFullDate}"
            setTextColor(currentTextPrimary())
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        topRow.addView(tvTitle)

        if (badgeText.isNotBlank()) {
            val tvBadge = TextView(this).apply {
                text = badgeText
                textSize = 10f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(badgeColor)
                setPadding(dp(8), dp(3), dp(8), dp(3))
                background = GradientDrawable().apply {
                    cornerRadius = dp(6).toFloat()
                    setColor(Color.argb(30, Color.red(badgeColor), Color.green(badgeColor), Color.blue(badgeColor)))
                }
            }
            topRow.addView(tvBadge)
        }

        val tvTime = TextView(this).apply {
            text = "${session.formattedTimeRange} (${session.durationMinutes} min)"
            setTextColor(currentTextSecondary())
            textSize = 12f
            setPadding(0, dp(4), 0, 0)
        }

        card.addView(topRow)
        card.addView(tvTime)
        parent.addView(card)
    }

    /**
     * FIX: on POINTS trades, only the requester (the payer) can complete.
     * The receiver's button is hidden because the underlying transaction
     * writes to both user docs and Firestore rules forbid the receiver
     * from decreasing another user's credits.
     */
    private fun applyActionVisibility(trade: Trade) {
        resetActions()
        val s = trade.statusEnum

        when {
            s == TradeStatus.PENDING && !isRequester -> {
                btnAccept.visibility = View.VISIBLE
                btnCounter.visibility = View.VISIBLE
                btnReject.visibility = View.VISIBLE
            }
            s == TradeStatus.COUNTER_PROPOSED && isRequester -> {
                btnAcceptCounter.visibility = View.VISIBLE
                btnCounter.visibility = View.VISIBLE
                btnCancel.visibility = View.VISIBLE
            }
            s == TradeStatus.COUNTER_PROPOSED && !isRequester -> {
                btnCancel.visibility = View.VISIBLE
            }
            s == TradeStatus.PENDING && isRequester -> {
                btnCancel.visibility = View.VISIBLE
            }
            s == TradeStatus.SCHEDULE_FINALIZED || s == TradeStatus.ACCEPTED -> {
                val isPointsTrade = trade.agreedPoints > 0
                if (!isPointsTrade || isRequester) {
                    btnComplete.visibility = View.VISIBLE
                }
                btnCancel.visibility = View.VISIBLE
            }
            else -> { /* terminal — standard action buttons hidden */ }
        }

        // ═══ Trade Chat Access (Entry Point 2) ═══
        val isChatAvailable = s in listOf(
            TradeStatus.ACCEPTED,
            TradeStatus.SCHEDULE_FINALIZED,
            TradeStatus.COMPLETED
        )
        btnOpenTradeChat.visibility = if (isChatAvailable) View.VISIBLE else View.GONE
    }

    private fun resetActions() {
        listOf(btnAccept, btnCounter, btnReject, btnCancel, btnComplete, btnAcceptCounter, btnOpenTradeChat)
            .forEach { it.visibility = View.GONE }
    }

    // ─────────────────────────────────────────────────────────────
    // MEETING DETAILS
    // ─────────────────────────────────────────────────────────────
    private fun bindMeetingDetails(trade: Trade) {
        val isLiveSession =
            trade.requestedResourceTypeEnum == TradeResourceType.LIVE_SESSION ||
                    trade.offeredResourceTypeEnum == TradeResourceType.LIVE_SESSION
        if (!isLiveSession || !trade.shouldExposeMeetingDetails) {
            cardMeetingDetails.visibility = View.GONE
            return
        }
        val info = trade.liveSessionInfoTyped
        cardMeetingDetails.visibility = View.VISIBLE
        tvMeetingPlatform.text = buildString {
            append(info.platform.ifBlank { "TBD" })
            append(" • ")
            append(info.mode.replaceFirstChar { it.uppercase() })
            if (info.durationMinutes > 0) {
                append(" • ")
                append("${info.durationMinutes} min")
            }
        }
        tvMeetingLink.text = when {
            info.meetingLink.isNotBlank() -> info.meetingLink
            info.physicalLocation.isNotBlank() -> info.physicalLocation
            else -> "Details will be shared soon"
        }
    }

    // ═════════════════════════════════════════════════════════════
    // DIALOG HELPERS
    // ═════════════════════════════════════════════════════════════

    private fun currentDialogBg(): Int = if (isDarkModeEnabled) darkCardBg else Color.WHITE
    private fun currentTextPrimary(): Int = if (isDarkModeEnabled) darkTextPrimary else lightTextPrimary
    private fun currentTextSecondary(): Int = if (isDarkModeEnabled) darkTextSecondary else lightTextSecondary
    private fun currentSecondaryBtnBg(): Int = if (isDarkModeEnabled) darkCardStroke else lightScreenBg
    private fun currentDividerColor(): Int = if (isDarkModeEnabled) darkDivider else lightDivider

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun dialogCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(22), dp(20), dp(20))
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(currentDialogBg())
        }
    }

    private fun dialogTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(currentTextPrimary())
        textSize = 17f
        setTypeface(typeface, Typeface.BOLD)
    }

    private fun dialogDivider(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
        ).apply {
            topMargin = dp(12)
            bottomMargin = dp(12)
        }
        setBackgroundColor(currentDividerColor())
    }

    private fun pillButton(text: String, bgColor: Int, textColor: Int): TextView = TextView(this).apply {
        this.text = text
        setTextColor(textColor)
        textSize = 14f
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(0, dp(12), 0, dp(12))
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(bgColor)
        }
        isClickable = true
        isFocusable = true
    }

    private fun dialogInputField(hint: String, initialText: String = ""): EditText {
        return EditText(this).apply {
            this.hint = hint
            if (initialText.isNotEmpty()) setText(initialText)
            setTextColor(currentTextPrimary())
            setHintTextColor(currentTextSecondary())
            textSize = 14f
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(
                    if (isDarkModeEnabled) Color.parseColor("#1E2C38")
                    else Color.parseColor("#F4F8FA")
                )
                setStroke(dp(1), if (isDarkModeEnabled) darkCardStroke else lightCardStroke)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(16)
            }
        }
    }

    private fun showCustomConfirmDialog(
        title: String,
        message: String,
        positiveText: String,
        isDestructive: Boolean = false,
        onConfirm: () -> Unit
    ) {
        val root = dialogCard()
        root.addView(dialogTitle(title))
        if (message.isNotEmpty()) {
            root.addView(TextView(this).apply {
                text = message
                setTextColor(currentTextSecondary())
                textSize = 14f
                setPadding(0, dp(10), 0, dp(10))
            })
        }
        root.addView(dialogDivider())

        val dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val buttonRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnCancel = pillButton("Cancel", currentSecondaryBtnBg(), currentTextPrimary()).apply {
            setOnClickListener { dialog.dismiss() }
        }
        val confirmBg = if (isDestructive) destructive else acceptGreen
        val btnConfirm = pillButton(positiveText, confirmBg, Color.WHITE).apply {
            setOnClickListener {
                dialog.dismiss()
                onConfirm()
            }
        }
        buttonRow.addView(
            btnCancel,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        buttonRow.addView(btnConfirm, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(buttonRow)

        dialog.show()
    }

    // ═════════════════════════════════════════════════════════════
    // ACCEPT (original offer)
    // ═════════════════════════════════════════════════════════════

    private fun confirmAccept() {
        val trade = currentTrade ?: return
        showCustomConfirmDialog(
            title = "Accept trade?",
            message = "Finalize the exchange (${trade.offerDisplay()}) at ${format(trade.proposedSchedule)}?",
            positiveText = "Accept",
            isDestructive = false,
            onConfirm = { performAccept(trade) }
        )
    }

    private fun performAccept(trade: Trade) {
        setActionsEnabled(false)
        lifecycleScope.launch {
            val result = TradeManager.acceptTrade(trade.id, myEmail)
            setActionsEnabled(true)
            result.fold(
                onSuccess = {
                    TradeManager.scheduleRemindersAfterFinalize(applicationContext, trade.id)
                    Toast.makeText(
                        this@TradeDetailActivity,
                        "Trade accepted",
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onFailure = { e ->
                    val friendly = TradeValidator.mapException(e)
                    android.util.Log.e("TradeDetailActivity", "Accept failed", e)
                    Toast.makeText(this@TradeDetailActivity, friendly, Toast.LENGTH_LONG).show()
                }
            )
        }
    }

    // ═════════════════════════════════════════════════════════════
    // ACCEPT COUNTER
    // ═════════════════════════════════════════════════════════════

    private fun confirmAcceptCounter() {
        val trade = currentTrade ?: return
        showCustomConfirmDialog(
            title = "Accept counter offer?",
            message = "Finalize the exchange at ${format(trade.effectiveSchedule)}?",
            positiveText = "Accept",
            isDestructive = false,
            onConfirm = { performAcceptCounter(trade) }
        )
    }

    private fun performAcceptCounter(trade: Trade) {
        setActionsEnabled(false)
        lifecycleScope.launch {
            val result = TradeManager.acceptCounterSchedule(trade.id, myEmail)
            setActionsEnabled(true)
            result.fold(
                onSuccess = {
                    TradeManager.scheduleRemindersAfterFinalize(applicationContext, trade.id)
                    Toast.makeText(
                        this@TradeDetailActivity,
                        "Schedule finalized",
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onFailure = { e ->
                    val friendly = TradeValidator.mapException(e)
                    android.util.Log.e("TradeDetailActivity", "Accept counter failed", e)
                    Toast.makeText(this@TradeDetailActivity, friendly, Toast.LENGTH_LONG).show()
                }
            )
        }
    }

    // ═════════════════════════════════════════════════════════════
    // REJECT
    // ═════════════════════════════════════════════════════════════

    private fun confirmReject() {
        val trade = currentTrade ?: return
        showCustomConfirmDialog(
            title = "Reject trade?",
            message = "The requester will be notified.",
            positiveText = "Reject",
            isDestructive = true,
            onConfirm = { performReject(trade) }
        )
    }

    private fun performReject(trade: Trade) {
        setActionsEnabled(false)
        lifecycleScope.launch {
            val result = TradeManager.rejectTrade(trade.id, myEmail)
            setActionsEnabled(true)
            result.fold(
                onSuccess = {
                    TradeManager.cancelReminders(applicationContext, trade.id)
                    Toast.makeText(this@TradeDetailActivity, "Trade rejected", Toast.LENGTH_SHORT).show()
                },
                onFailure = { e ->
                    Toast.makeText(
                        this@TradeDetailActivity,
                        TradeValidator.mapException(e),
                        Toast.LENGTH_LONG
                    ).show()
                }
            )
        }
    }

    // ═════════════════════════════════════════════════════════════
    // CANCEL  (immediate before acceptance, mutual-approval after)
    // ═════════════════════════════════════════════════════════════

    private fun confirmCancel() {
        val trade = currentTrade ?: return
        val isMutual = trade.statusEnum in listOf(
            TradeStatus.ACCEPTED, TradeStatus.SCHEDULE_FINALIZED
        )

        val root = dialogCard()
        root.addView(dialogTitle(if (isMutual) "Request trade cancel?" else "Cancel trade?"))
        if (isMutual) {
            root.addView(TextView(this).apply {
                text = "The other person must approve. Until they do, this trade and its chat stay active."
                setTextColor(currentTextSecondary())
                textSize = 13f
                setPadding(0, dp(6), 0, dp(8))
            })
        }

        val input = dialogInputField("Reason (optional)")
        root.addView(input)
        root.addView(dialogDivider())

        val dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val buttonRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnKeep = pillButton("Keep", currentSecondaryBtnBg(), currentTextPrimary()).apply {
            setOnClickListener { dialog.dismiss() }
        }
        val btnCancelTrade = pillButton(
            if (isMutual) "Send request" else "Cancel trade",
            destructive,
            Color.WHITE
        ).apply {
            setOnClickListener {
                dialog.dismiss()
                performCancel(trade, input.text?.toString().orEmpty())
            }
        }
        buttonRow.addView(
            btnKeep,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        buttonRow.addView(btnCancelTrade, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(buttonRow)

        dialog.show()
    }

    private fun performCancel(trade: Trade, reason: String) {
        setActionsEnabled(false)
        lifecycleScope.launch {
            val result = TradeManager.cancelTrade(trade.id, myEmail, reason)
            setActionsEnabled(true)
            result.fold(
                onSuccess = { outcome ->
                    when (outcome) {
                        is TradeManager.CancelResult.CancelledImmediately -> {
                            TradeManager.cancelReminders(applicationContext, trade.id)
                            Toast.makeText(
                                this@TradeDetailActivity,
                                "Trade cancelled",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        is TradeManager.CancelResult.RequestSent -> {
                            Toast.makeText(
                                this@TradeDetailActivity,
                                "Cancel request sent — waiting for approval",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                },
                onFailure = { e ->
                    Toast.makeText(
                        this@TradeDetailActivity,
                        TradeValidator.mapException(e),
                        Toast.LENGTH_LONG
                    ).show()
                }
            )
        }
    }

    // ═════════════════════════════════════════════════════════════
    // COMPLETE (triggers point transfer via TradeManager)
    // ═════════════════════════════════════════════════════════════

    private fun confirmComplete() {
        val trade = currentTrade ?: return
        val message = if (trade.agreedPoints > 0)
            "This will transfer ${trade.agreedPoints} points to your partner, mark the trade completed, and bump both users' completed-trade counts."
        else
            "This will finalize the trade for both users and increment your completed-trade count."
        showCustomConfirmDialog(
            title = "Mark trade as completed?",
            message = message,
            positiveText = "Complete",
            isDestructive = false,
            onConfirm = { performComplete(trade) }
        )
    }

    private fun performComplete(trade: Trade) {
        setActionsEnabled(false)
        lifecycleScope.launch {
            val result = TradeManager.completeTrade(trade.id, myEmail)
            setActionsEnabled(true)
            result.fold(
                onSuccess = {
                    Toast.makeText(
                        this@TradeDetailActivity,
                        "Trade completed 🎉",
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onFailure = { e ->
                    Toast.makeText(
                        this@TradeDetailActivity,
                        TradeValidator.mapException(e),
                        Toast.LENGTH_LONG
                    ).show()
                }
            )
        }
    }

    // ═════════════════════════════════════════════════════════════
    // COUNTER TRADE  (points OR material + optional schedule)
    // ═════════════════════════════════════════════════════════════

    private fun openCounterTradeDialog() {
        val trade = currentTrade ?: return
        val isReceiver = trade.receiverId.equals(myEmail, ignoreCase = true)
        val isRequester = trade.requesterId.equals(myEmail, ignoreCase = true)
        val canCounter = (trade.statusEnum == TradeStatus.PENDING && isReceiver) ||
                (trade.statusEnum == TradeStatus.COUNTER_PROPOSED && isRequester)

        if (!canCounter) {
            Toast.makeText(this, TradeValidator.ERR_INVALID_STATE, Toast.LENGTH_SHORT).show()
            return
        }
        if (trade.statusEnum == TradeStatus.PENDING && trade.hasCounterOffer) {
            Toast.makeText(this, TradeValidator.ERR_COUNTER_ALREADY, Toast.LENGTH_SHORT).show()
            return
        }

        val scroll = ScrollView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            isFillViewport = true
        }
        val root = dialogCard()
        scroll.addView(root)

        root.addView(dialogTitle("Counter Offer"))

        // Original offer summary
        root.addView(TextView(this).apply {
            text = "Original: ${trade.offerDisplay()}"
            setTextColor(currentTextSecondary())
            textSize = 12.5f
            setPadding(0, dp(6), 0, dp(10))
        })

        // Local dialog state
        var selectedMethod: ExchangeMethod? = null
        var counterReqId = ""
        var counterReqType = ""
        var counterReqTitle = ""
        val counterOffId = trade.requestedResourceId
        val counterOffType = trade.requestedResourceType
        val counterOffTitle = trade.requestedResourceTitle

        val originalSessions = trade.effectiveProposedSessions.map { it.copy() }
        val counterSessionList = originalSessions.map { it.copy() }.toMutableList()

        // ── Toggle (Terms OK vs Points vs Material) ──
        val toggle = MaterialButtonToggleGroup(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            isSingleSelection = true
            isSelectionRequired = true
        }
        val btnKeepTerms = MaterialButton(this, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Terms OK"; isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnPoints = MaterialButton(this, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Points"; isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnMaterial = MaterialButton(this, null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Material"; isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        toggle.addView(btnKeepTerms)
        toggle.addView(btnPoints)
        toggle.addView(btnMaterial)
        root.addView(toggle)

        // ── Points input ──
        val pointsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val tvCounterHint = TextView(this).apply {
            text = "Requested points from ${trade.requesterName.ifBlank { "the requester" }}"
            setTextColor(currentTextSecondary())
            textSize = 11.5f
            setPadding(0, 0, 0, dp(6))
        }
        val etPoints = dialogInputField("Points you want")
        etPoints.inputType = android.text.InputType.TYPE_CLASS_NUMBER
        pointsContainer.addView(tvCounterHint)
        pointsContainer.addView(etPoints)
        root.addView(pointsContainer)

        // ── Material picker ──
        val materialContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val tvMaterialSummary = TextView(this).apply {
            text = "No resource selected"
            setTextColor(currentTextSecondary())
            textSize = 12.5f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(
                    if (isDarkModeEnabled) Color.parseColor("#1E2C38")
                    else Color.parseColor("#F4F8FA")
                )
                setStroke(dp(1), if (isDarkModeEnabled) darkCardStroke else lightCardStroke)
            }
        }
        val btnPickMaterial = MaterialButton(this).apply {
            text = "Pick resource you want"
            isAllCaps = false
            setPadding(0, dp(10), 0, dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        materialContainer.addView(tvMaterialSummary)
        materialContainer.addView(btnPickMaterial)
        root.addView(materialContainer)

        // ── Schedule Negotiation Section ──
        root.addView(TextView(this).apply {
            text = "Schedule Negotiation"
            setTextColor(currentTextPrimary())
            textSize = 13.5f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(2))
        })
        root.addView(TextView(this).apply {
            text = "Propose alternative dates, start times, or add/remove sessions."
            setTextColor(currentTextSecondary())
            textSize = 11.5f
            setPadding(0, 0, 0, dp(6))
        })

        val llSessionsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        root.addView(llSessionsContainer)

        lateinit var renderCounterDialogSessions: () -> Unit

        fun showCounterSessionPicker(existing: TradeSession? = null, onUpdated: () -> Unit) {
            val cal = Calendar.getInstance()
            if (existing != null && existing.startMillis > 0L) {
                cal.timeInMillis = existing.startMillis
            }

            DatePickerDialog(
                this,
                { _, y, m, d ->
                    val picked = Calendar.getInstance().apply {
                        set(Calendar.YEAR, y)
                        set(Calendar.MONTH, m)
                        set(Calendar.DAY_OF_MONTH, d)
                    }

                    val defaultHour = if (existing != null && existing.startMillis > 0L) {
                        Calendar.getInstance().apply { timeInMillis = existing.startMillis }.get(Calendar.HOUR_OF_DAY)
                    } else picked.get(Calendar.HOUR_OF_DAY)

                    val defaultMin = if (existing != null && existing.startMillis > 0L) {
                        Calendar.getInstance().apply { timeInMillis = existing.startMillis }.get(Calendar.MINUTE)
                    } else picked.get(Calendar.MINUTE)

                    TimePickerDialog(
                        this,
                        { _, h, min ->
                            picked.set(Calendar.HOUR_OF_DAY, h)
                            picked.set(Calendar.MINUTE, min)
                            picked.set(Calendar.SECOND, 0)
                            picked.set(Calendar.MILLISECOND, 0)

                            if (picked.timeInMillis <= System.currentTimeMillis()) {
                                Toast.makeText(this, TradeValidator.ERR_PAST_TIME, Toast.LENGTH_SHORT).show()
                                return@TimePickerDialog
                            }

                            val options = arrayOf("30 minutes", "45 minutes", "60 minutes", "90 minutes", "120 minutes")
                            val durations = intArrayOf(30, 45, 60, 90, 120)
                            var selDurIdx = 2
                            if (existing != null) {
                                val idx = durations.indexOf(existing.durationMinutes)
                                if (idx >= 0) selDurIdx = idx
                            }

                            AlertDialog.Builder(this)
                                .setTitle("Session Duration")
                                .setSingleChoiceItems(options, selDurIdx) { durDialog, which ->
                                    val durMin = durations[which]
                                    val endMillis = picked.timeInMillis + (durMin * 60 * 1000L)
                                    val newSess = TradeSession(
                                        id = existing?.id ?: "sess_c_${System.currentTimeMillis()}",
                                        startMillis = picked.timeInMillis,
                                        durationMinutes = durMin,
                                        endMillis = endMillis,
                                        status = TradeSessionStatus.COUNTERED.value,
                                        isModifiedInCounter = true
                                    )

                                    if (existing != null) {
                                        val idx = counterSessionList.indexOfFirst { it.id == existing.id }
                                        if (idx >= 0) counterSessionList[idx] = newSess else counterSessionList.add(newSess)
                                    } else {
                                        counterSessionList.add(newSess)
                                    }

                                    counterSessionList.sortBy { it.startMillis }
                                    val overlapError = TradeValidator.validateSessions(counterSessionList)
                                    if (overlapError != null) {
                                        if (existing != null) {
                                            val idx = counterSessionList.indexOfFirst { it.id == newSess.id }
                                            if (idx >= 0) counterSessionList[idx] = existing
                                        } else {
                                            counterSessionList.remove(newSess)
                                        }
                                        Toast.makeText(this, overlapError, Toast.LENGTH_LONG).show()
                                    } else {
                                        onUpdated()
                                    }
                                    durDialog.dismiss()
                                }
                                .setNegativeButton("Cancel", null)
                                .show()
                        },
                        defaultHour,
                        defaultMin,
                        false
                    ).show()
                },
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)
            ).apply {
                datePicker.minDate = System.currentTimeMillis() - 1000
            }.show()
        }

        renderCounterDialogSessions = {
            llSessionsContainer.removeAllViews()

            counterSessionList.forEachIndexed { index, session ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                    background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
                        setColor(if (isDarkModeEnabled) Color.parseColor("#1E2C38") else Color.parseColor("#F4F8FA"))
                        setStroke(dp(1), if (isDarkModeEnabled) darkCardStroke else lightCardStroke)
                    }
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                }

                val rowHeader = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }

                val titleText = "Session ${index + 1} • ${session.formattedFullDate}"
                val tvTitle = TextView(this).apply {
                    text = titleText
                    setTextColor(currentTextPrimary())
                    textSize = 12.5f
                    setTypeface(typeface, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                rowHeader.addView(tvTitle)

                // Badge: Original vs Modified vs Added
                val isAdded = originalSessions.none { it.id == session.id }
                val isModified = session.isModifiedInCounter || originalSessions.any {
                    it.id == session.id && (it.startMillis != session.startMillis || it.durationMinutes != session.durationMinutes)
                }
                val (badgeLabel, badgeColor) = when {
                    isAdded -> "Added" to Color.parseColor("#2E7D32")
                    isModified -> "Modified" to Color.parseColor("#7C3AED")
                    else -> "Original" to Color.parseColor("#64748B")
                }
                val tvBadge = TextView(this).apply {
                    text = badgeLabel
                    textSize = 10f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(badgeColor)
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(4).toFloat()
                        setColor(Color.argb(25, Color.red(badgeColor), Color.green(badgeColor), Color.blue(badgeColor)))
                    }
                }
                rowHeader.addView(tvBadge)
                card.addView(rowHeader)

                val tvTime = TextView(this).apply {
                    text = "${session.formattedTimeRange} (${session.durationMinutes} min)"
                    setTextColor(currentTextSecondary())
                    textSize = 11.5f
                    setPadding(0, dp(3), 0, dp(4))
                }
                card.addView(tvTime)

                // Actions row: Edit, Reset (if modified), Remove
                val actionRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                }

                // Edit button
                val btnEdit = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                    text = "Edit"
                    textSize = 11.5f
                    isAllCaps = false
                    setTextColor(Color.parseColor("#456882"))
                    setPadding(dp(6), 0, dp(6), 0)
                    setOnClickListener {
                        showCounterSessionPicker(session) {
                            renderCounterDialogSessions()
                        }
                    }
                }
                actionRow.addView(btnEdit)

                // Reset button (if modified from original)
                if (isModified && !isAdded) {
                    val btnReset = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                        text = "Reset"
                        textSize = 11.5f
                        isAllCaps = false
                        setTextColor(Color.parseColor("#7C3AED"))
                        setPadding(dp(6), 0, dp(6), 0)
                        setOnClickListener {
                            val orig = originalSessions.firstOrNull { it.id == session.id }
                            if (orig != null) {
                                val idx = counterSessionList.indexOf(session)
                                if (idx >= 0) {
                                    counterSessionList[idx] = orig.copy(isModifiedInCounter = false)
                                    counterSessionList.sortBy { it.startMillis }
                                    renderCounterDialogSessions.invoke()
                                }
                            }
                        }
                    }
                    actionRow.addView(btnReset)
                }

                // Remove button
                val btnRemove = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                    text = "✕ Remove"
                    textSize = 11.5f
                    isAllCaps = false
                    setTextColor(Color.parseColor("#DC2626"))
                    setPadding(dp(6), 0, dp(6), 0)
                    setOnClickListener {
                        if (counterSessionList.size <= 1) {
                            Toast.makeText(this@TradeDetailActivity, "A trade must have at least one session", Toast.LENGTH_SHORT).show()
                        } else {
                            counterSessionList.remove(session)
                            renderCounterDialogSessions.invoke()
                        }
                    }
                }
                actionRow.addView(btnRemove)

                card.addView(actionRow)
                llSessionsContainer.addView(card)
            }
        }

        renderCounterDialogSessions.invoke()

        // Session buttons: Add Session + Reset All
        val sessBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6); bottomMargin = dp(8) }
        }

        val btnAddSession = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "+ Add Session"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.parseColor("#1B3C53"))
            setTypeface(typeface, Typeface.BOLD)
            setOnClickListener {
                showCounterSessionPicker(null) {
                    renderCounterDialogSessions()
                }
            }
        }
        val btnResetAllSessions = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            text = "Reset All"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.parseColor("#456882"))
            setOnClickListener {
                counterSessionList.clear()
                counterSessionList.addAll(originalSessions.map { it.copy() })
                renderCounterDialogSessions()
            }
        }
        sessBtnRow.addView(btnAddSession)
        sessBtnRow.addView(btnResetAllSessions)
        root.addView(sessBtnRow)

        // ── Message ──
        val etMessage = dialogInputField(
            "Optional counter message",
            "I'd like to propose a different schedule or exchange."
        )
        etMessage.minLines = 2
        etMessage.maxLines = 4
        root.addView(etMessage)

        root.addView(dialogDivider())

        val dialog = AlertDialog.Builder(this).setView(scroll).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        dialog.setOnDismissListener {
            pendingCounterMaterialCallback = null
        }

        // ── Toggle behaviour ──
        toggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            when (checkedId) {
                btnKeepTerms.id -> {
                    selectedMethod = null
                    pointsContainer.visibility = View.GONE
                    materialContainer.visibility = View.GONE
                }
                btnPoints.id -> {
                    selectedMethod = ExchangeMethod.POINTS
                    pointsContainer.visibility = View.VISIBLE
                    materialContainer.visibility = View.GONE
                }
                btnMaterial.id -> {
                    selectedMethod = ExchangeMethod.MATERIAL
                    pointsContainer.visibility = View.GONE
                    materialContainer.visibility = View.VISIBLE
                }
            }
        }
        toggle.check(btnKeepTerms.id)

        // ── Material picker callback ──
        btnPickMaterial.setOnClickListener {
            pendingCounterMaterialCallback = { id, type, title ->
                counterReqId = id
                counterReqType = type
                counterReqTitle = title
                tvMaterialSummary.text = "Request: $title"
            }
            counterMaterialPickerLauncher.launch(
                Intent(this, SelectResourceActivity::class.java)
            )
        }

        // ── Action row ──
        val buttonRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttonRow.addView(
            pillButton("Cancel", currentSecondaryBtnBg(), currentTextPrimary()).apply {
                setOnClickListener { dialog.dismiss() }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        buttonRow.addView(
            pillButton("Send Counter", counterPurple, Color.WHITE).apply {
                setOnClickListener {
                    val hasScheduleChanges = counterSessionList.size != originalSessions.size ||
                            counterSessionList.any { s ->
                                val orig = originalSessions.firstOrNull { it.id == s.id }
                                orig == null || orig.startMillis != s.startMillis || orig.durationMinutes != s.durationMinutes
                            }

                    if (selectedMethod == null && !hasScheduleChanges) {
                        Toast.makeText(
                            this@TradeDetailActivity,
                            "Please modify the schedule or choose exchange terms to counter.",
                            Toast.LENGTH_SHORT
                        ).show()
                        return@setOnClickListener
                    }

                    if (selectedMethod == ExchangeMethod.POINTS) {
                        val pts = etPoints.text?.toString()?.toIntOrNull() ?: 0
                        if (pts <= 0) {
                            Toast.makeText(
                                this@TradeDetailActivity,
                                TradeValidator.ERR_COUNTER_POINTS_POSITIVE,
                                Toast.LENGTH_SHORT
                            ).show()
                            return@setOnClickListener
                        }
                    }

                    if (selectedMethod == ExchangeMethod.MATERIAL) {
                        if (counterReqId.isBlank()) {
                            Toast.makeText(
                                this@TradeDetailActivity,
                                TradeValidator.ERR_COUNTER_MATERIAL_REQUIRED,
                                Toast.LENGTH_SHORT
                            ).show()
                            return@setOnClickListener
                        }
                    }

                    val sessErr = TradeValidator.validateCounterSessions(counterSessionList)
                    if (sessErr != null) {
                        Toast.makeText(this@TradeDetailActivity, sessErr, Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    }

                    dialog.dismiss()
                    performCounterTrade(
                        trade = trade,
                        method = selectedMethod,
                        points = if (selectedMethod == ExchangeMethod.POINTS) etPoints.text?.toString()?.toIntOrNull() ?: 0 else 0,
                        reqId = if (selectedMethod == ExchangeMethod.MATERIAL) counterReqId else "",
                        reqType = if (selectedMethod == ExchangeMethod.MATERIAL) counterReqType else "",
                        reqTitle = if (selectedMethod == ExchangeMethod.MATERIAL) counterReqTitle else "",
                        offId = counterOffId,
                        offType = counterOffType,
                        offTitle = counterOffTitle,
                        newSchedule = counterSessionList.firstOrNull()?.startMillis ?: 0L,
                        counterSessions = counterSessionList,
                        message = etMessage.text?.toString()?.trim().orEmpty()
                    )
                }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(buttonRow)

        dialog.show()
    }

    private fun performCounterTrade(
        trade: Trade,
        method: ExchangeMethod?,
        points: Int,
        reqId: String,
        reqType: String,
        reqTitle: String,
        offId: String,
        offType: String,
        offTitle: String,
        newSchedule: Long,
        counterSessions: List<TradeSession> = emptyList(),
        message: String
    ) {
        setActionsEnabled(false)
        lifecycleScope.launch {
            val result = TradeManager.counterTrade(
                tradeId = trade.id,
                currentUserEmail = myEmail,
                newSchedule = newSchedule,
                counterSessions = counterSessions,
                counterExchangeMethod = method?.value ?: "",
                counterPoints = points,
                counterRequestedResourceId = reqId,
                counterRequestedResourceType = reqType,
                counterRequestedResourceTitle = reqTitle,
                counterOfferedResourceId = offId,
                counterOfferedResourceType = offType,
                counterOfferedResourceTitle = offTitle,
                message = message
            )
            setActionsEnabled(true)
            result.fold(
                onSuccess = {
                    Toast.makeText(
                        this@TradeDetailActivity,
                        "Counter offer sent",
                        Toast.LENGTH_SHORT
                    ).show()
                },
                onFailure = { e ->
                    android.util.Log.e("TradeDetailActivity", "Counter failed", e)
                    Toast.makeText(
                        this@TradeDetailActivity,
                        TradeValidator.mapException(e),
                        Toast.LENGTH_LONG
                    ).show()
                }
            )
        }
    }

    // ═════════════════════════════════════════════════════════════
    // SESSION ACTIONS  (Phase 3)
    // ═════════════════════════════════════════════════════════════

    private fun renderSessionActions(trade: Trade?) {
        if (trade == null) {
            cardSessionActions.visibility = View.GONE
            return
        }
        val canAct = trade.statusEnum in listOf(
            TradeStatus.ACCEPTED, TradeStatus.SCHEDULE_FINALIZED
        )
        val live = trade.finalizedSessions.filter { it.isLive && it.startMillis > 0L }
        if (!canAct || live.isEmpty()) {
            cardSessionActions.visibility = View.GONE
            return
        }
        cardSessionActions.visibility = View.VISIBLE
        llSessionActions.removeAllViews()
        val now = System.currentTimeMillis()

        for ((index, s) in live.withIndex()) {
            val sCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(if (isDarkModeEnabled) Color.parseColor("#1E2C38") else Color.parseColor("#F4F8FA"))
                    setStroke(dp(1), if (isDarkModeEnabled) darkCardStroke else lightCardStroke)
                }
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            sCard.addView(TextView(this).apply {
                text = "Session ${index + 1} • ${s.formattedFullDate}"
                setTextColor(currentTextPrimary()); textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
            })
            sCard.addView(TextView(this).apply {
                text = "${s.formattedTimeRange} (${s.durationMinutes} min)"
                setTextColor(currentTextSecondary()); textSize = 12f
                setPadding(0, dp(3), 0, dp(6))
            })

            val hasPendingForSession = pendingRequests.any { it.sessionId == s.id }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

            row.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = "Reschedule"; isAllCaps = false; textSize = 12f
                setTextColor(primaryBlue)
                isEnabled = !hasPendingForSession
                setOnClickListener { openRescheduleDialog(s) }
            })
            row.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = "Cancel session"; isAllCaps = false; textSize = 12f
                setTextColor(destructive)
                isEnabled = !hasPendingForSession
                setOnClickListener { confirmSessionCancel(s) }
            })
            val withinSession = now in s.startMillis..s.effectiveEndMillis
            if (withinSession) {
                row.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                    text = "End session now"; isAllCaps = false; textSize = 12f
                    setTextColor(counterPurple)
                    isEnabled = !hasPendingForSession
                    setOnClickListener { confirmEarlyEnd(s) }
                })
            }
            sCard.addView(row)
            llSessionActions.addView(sCard)
        }
    }

    /** Shared Date → Time → Duration flow used by reschedule and counter. */
    private fun pickDateTimeAndDuration(
        initialMillis: Long,
        initialDurationMinutes: Int,
        onPicked: (startMillis: Long, durationMinutes: Int) -> Unit
    ) {
        val cal = Calendar.getInstance().apply { timeInMillis = initialMillis }
        DatePickerDialog(this, { _, y, m, d ->
            val picked = Calendar.getInstance().apply {
                set(Calendar.YEAR, y); set(Calendar.MONTH, m); set(Calendar.DAY_OF_MONTH, d)
                set(Calendar.HOUR_OF_DAY, cal.get(Calendar.HOUR_OF_DAY))
                set(Calendar.MINUTE, cal.get(Calendar.MINUTE))
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            TimePickerDialog(this, { _, h, min ->
                picked.set(Calendar.HOUR_OF_DAY, h); picked.set(Calendar.MINUTE, min)
                if (picked.timeInMillis <= System.currentTimeMillis()) {
                    Toast.makeText(this, TradeValidator.ERR_PAST_TIME, Toast.LENGTH_SHORT).show()
                    return@TimePickerDialog
                }
                val durations = intArrayOf(30, 45, 60, 90, 120)
                val labels = durations.map { "$it min" }.toTypedArray()
                val sel = durations.indexOf(initialDurationMinutes).let { if (it >= 0) it else 2 }
                AlertDialog.Builder(this)
                    .setTitle("Duration")
                    .setSingleChoiceItems(labels, sel) { dDlg, which ->
                        dDlg.dismiss()
                        onPicked(picked.timeInMillis, durations[which])
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), false).show()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))
            .apply { datePicker.minDate = System.currentTimeMillis() - 1000 }
            .show()
    }

    private fun openRescheduleDialog(session: TradeSession) {
        pickDateTimeAndDuration(session.startMillis, session.durationMinutes) { start, dur ->
            sendRescheduleRequest(session, start, dur)
        }
    }

    private fun sendRescheduleRequest(session: TradeSession, newStart: Long, newDur: Int) {
        lifecycleScope.launch {
            TradeManager.createTradeRequest(
                tradeId = tradeId,
                currentUserEmail = myEmail,
                type = "reschedule",
                sessionId = session.id,
                newStart = newStart,
                newDuration = newDur
            ).fold(
                onSuccess = { Toast.makeText(this@TradeDetailActivity, "Reschedule request sent", Toast.LENGTH_SHORT).show() },
                onFailure = { Toast.makeText(this@TradeDetailActivity, TradeValidator.mapException(it), Toast.LENGTH_LONG).show() }
            )
        }
    }

    private fun confirmSessionCancel(session: TradeSession) {
        showCustomConfirmDialog(
            title = "Cancel this session?",
            message = "The other person must approve. The rest of the trade is unaffected.",
            positiveText = "Send request",
            isDestructive = true,
            onConfirm = {
                lifecycleScope.launch {
                    TradeManager.createTradeRequest(
                        tradeId = tradeId,
                        currentUserEmail = myEmail,
                        type = "session_cancel",
                        sessionId = session.id
                    ).fold(
                        onSuccess = { Toast.makeText(this@TradeDetailActivity, "Session-cancel request sent", Toast.LENGTH_SHORT).show() },
                        onFailure = { Toast.makeText(this@TradeDetailActivity, TradeValidator.mapException(it), Toast.LENGTH_LONG).show() }
                    )
                }
            }
        )
    }

    private fun confirmEarlyEnd(session: TradeSession) {
        showCustomConfirmDialog(
            title = "End this session now?",
            message = "The other person must approve. The chat stays open for 1 hour after they accept.",
            positiveText = "End session",
            isDestructive = false,
            onConfirm = {
                lifecycleScope.launch {
                    TradeManager.createTradeRequest(
                        tradeId = tradeId,
                        currentUserEmail = myEmail,
                        type = "early_end",
                        sessionId = session.id
                    ).fold(
                        onSuccess = { Toast.makeText(this@TradeDetailActivity, "Early-end request sent", Toast.LENGTH_SHORT).show() },
                        onFailure = { Toast.makeText(this@TradeDetailActivity, TradeValidator.mapException(it), Toast.LENGTH_LONG).show() }
                    )
                }
            }
        )
    }

    // ═════════════════════════════════════════════════════════════
    // PENDING REQUESTS  (Phase 3)
    // ═════════════════════════════════════════════════════════════

    private fun renderPendingRequests() {
        if (pendingRequests.isEmpty()) {
            cardPendingRequests.visibility = View.GONE
            return
        }
        cardPendingRequests.visibility = View.VISIBLE
        llPendingRequests.removeAllViews()

        for (r in pendingRequests) {
            val isMine = r.proposerId.equals(myEmail, ignoreCase = true)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(if (isDarkModeEnabled) Color.parseColor("#1E2C38") else Color.parseColor("#F4F8FA"))
                    setStroke(dp(1), if (isDarkModeEnabled) darkCardStroke else lightCardStroke)
                }
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            val title = when (r.type) {
                "reschedule" -> "Reschedule session"
                "session_cancel" -> "Cancel session"
                "trade_cancel" -> "Cancel trade"
                "early_end" -> "End session early"
                else -> "Request"
            }
            card.addView(TextView(this).apply {
                text = title
                setTextColor(currentTextPrimary()); textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
            })
            val detail = when (r.type) {
                "reschedule" -> {
                    val fmt = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
                    "From ${fmt.format(Date(r.fromStart))} → ${fmt.format(Date(r.newStart))} (${r.newDuration} min)"
                }
                "session_cancel" -> "Waiting for approval"
                "trade_cancel" -> "Waiting for approval" + (if (r.reason.isNotBlank()) ": ${r.reason}" else "")
                "early_end" -> "Ending now, waiting for approval"
                else -> "Waiting for approval"
            }
            card.addView(TextView(this).apply {
                text = detail
                setTextColor(currentTextSecondary()); textSize = 12f
                setPadding(0, dp(3), 0, dp(6))
            })

            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (isMine) {
                row.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                    text = "Withdraw"; isAllCaps = false; textSize = 12f
                    setTextColor(destructive)
                    setOnClickListener { withdrawRequest(r) }
                })
            } else {
                row.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                    text = "Accept"; isAllCaps = false; textSize = 12f
                    setTextColor(acceptGreen)
                    setOnClickListener { respondRequest(r, "accept") }
                })
                row.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                    text = "Reject"; isAllCaps = false; textSize = 12f
                    setTextColor(destructive)
                    setOnClickListener { respondRequest(r, "reject") }
                })
                if (r.isReschedule) {
                    row.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                        text = "Counter"; isAllCaps = false; textSize = 12f
                        setTextColor(counterPurple)
                        setOnClickListener { openCounterForRequest(r) }
                    })
                }
            }
            card.addView(row)
            llPendingRequests.addView(card)
        }
    }

    private fun respondRequest(r: PendingRequest, action: String) {
        lifecycleScope.launch {
            TradeManager.respondTradeRequest(
                tradeId = tradeId,
                requestId = r.id,
                action = action
            ).fold(
                onSuccess = {
                    val msg = when (action) {
                        "accept" -> "Request accepted"
                        "reject" -> "Request rejected"
                        else -> "Response sent"
                    }
                    Toast.makeText(this@TradeDetailActivity, msg, Toast.LENGTH_SHORT).show()
                    if (action == "accept") {
                        if (r.type == "trade_cancel") {
                            TradeManager.cancelReminders(applicationContext, tradeId)
                        } else {
                            // A session may have moved / been cancelled — refresh reminders
                            TradeManager.scheduleRemindersAfterFinalize(applicationContext, tradeId)
                        }
                    }
                },
                onFailure = {
                    Toast.makeText(this@TradeDetailActivity, TradeValidator.mapException(it), Toast.LENGTH_LONG).show()
                }
            )
        }
    }

    private fun openCounterForRequest(r: PendingRequest) {
        val initialStart = if (r.newStart > 0) r.newStart else r.fromStart
        val initialDur = if (r.newDuration > 0) r.newDuration else 60
        pickDateTimeAndDuration(initialStart, initialDur) { start, dur ->
            val counterId = "req_" + UUID.randomUUID().toString().replace("-", "").take(20)
            lifecycleScope.launch {
                TradeManager.respondTradeRequest(
                    tradeId = tradeId,
                    requestId = r.id,
                    action = "counter",
                    counterRequestId = counterId,
                    newStart = start,
                    newDuration = dur
                ).fold(
                    onSuccess = { Toast.makeText(this@TradeDetailActivity, "Counter sent", Toast.LENGTH_SHORT).show() },
                    onFailure = { Toast.makeText(this@TradeDetailActivity, TradeValidator.mapException(it), Toast.LENGTH_LONG).show() }
                )
            }
        }
    }

    private fun withdrawRequest(r: PendingRequest) {
        lifecycleScope.launch {
            TradeManager.withdrawTradeRequest(tradeId, r.id).fold(
                onSuccess = { Toast.makeText(this@TradeDetailActivity, "Request withdrawn", Toast.LENGTH_SHORT).show() },
                onFailure = { Toast.makeText(this@TradeDetailActivity, TradeValidator.mapException(it), Toast.LENGTH_LONG).show() }
            )
        }
    }

    // ═════════════════════════════════════════════════════════════
    // HELPERS
    // ═════════════════════════════════════════════════════════════

    private fun setActionsEnabled(enabled: Boolean) {
        listOf(btnAccept, btnCounter, btnReject, btnCancel, btnComplete, btnAcceptCounter)
            .forEach { it.isEnabled = enabled }
    }

    private fun format(millis: Long): String =
        if (millis <= 0L) "—"
        else SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()).format(Date(millis))

    override fun onDestroy() {
        super.onDestroy()
        pendingCounterMaterialCallback = null
        if (::listener.isInitialized) listener.remove()
        requestsListener?.remove()
        requestsListener = null
    }

    companion object {
        private const val EXTRA_TRADE_ID = "tradeId"

        fun start(context: Context, tradeId: String) {
            context.startActivity(
                Intent(context, TradeDetailActivity::class.java).apply {
                    putExtra(EXTRA_TRADE_ID, tradeId)
                }
            )
        }
    }
}