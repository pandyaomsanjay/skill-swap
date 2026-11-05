package com.example.sgp

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.database.Cursor
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.WindowManager
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import com.google.firebase.firestore.FieldValue

class TradeChatActivity : BaseActivity() {

    companion object {
        const val EXTRA_TRADE_ID = "extra_trade_id"
        private const val TAG = "TradeChatActivity"

        fun start(context: Context, tradeId: String) {
            val intent = Intent(context, TradeChatActivity::class.java).apply {
                putExtra(EXTRA_TRADE_ID, tradeId)
            }
            context.startActivity(intent)
        }
    }

    private lateinit var db: FirebaseFirestore
    private lateinit var sharedPreferences: SharedPreferences

    private var tradeId: String = ""
    private var currentUserEmail: String = ""
    private var currentUserName: String = ""
    private var currentTrade: Trade? = null

    private var messagesListener: ListenerRegistration? = null
    private var tradeListener: ListenerRegistration? = null

    private val messages = mutableListOf<TradeChatMessage>()
    private lateinit var adapter: TradeChatAdapter

    // Views
    private lateinit var toolbar: MaterialToolbar
    private lateinit var tvChatPartnerName: TextView
    private lateinit var tvTradeSubtitle: TextView
    private lateinit var tvChatStatusPill: TextView
    private lateinit var cardReadOnlyBanner: MaterialCardView
    private lateinit var tvReadOnlyReason: TextView
    private lateinit var progressUpload: ProgressBar
    private lateinit var rvTradeMessages: RecyclerView
    private lateinit var layoutInputBar: LinearLayout
    private lateinit var btnAttachFile: ImageButton
    private lateinit var etTradeMessage: EditText
    private lateinit var btnSendCard: MaterialCardView

    private var isDarkMode = false
    private var moderationState = ModerationState()
    private var restrictionNoticeShown = false
    private var permanentNoticeShown = false
    private val tickHandler = Handler(Looper.getMainLooper())
    private val tickRunnable = Runnable { updateRestrictionUi() }
    private var defaultHint: CharSequence? = null

    private val MAX_MESSAGE_LENGTH = 2000

    // Launchers
    private val docPickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> uri?.let { handleFileSelected(it, isVideo = false) } }

    private val videoPickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> uri?.let { handleFileSelected(it, isVideo = true) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_trade_chat)

        db = FirebaseFirestore.getInstance()
        sharedPreferences = getSharedPreferences(SettingsActivity.PREFS_NAME, MODE_PRIVATE)
        isDarkMode = sharedPreferences.getBoolean(SettingsActivity.KEY_DARK_MODE, false)

        currentUserEmail = FirebaseAuth.getInstance().currentUser?.email
            ?: sharedPreferences.getString("user_email", "")
                    ?: ""

        currentUserName = sharedPreferences.getString("user_name", currentUserEmail) ?: currentUserEmail

        tradeId = intent.getStringExtra(EXTRA_TRADE_ID).orEmpty()
        if (tradeId.isBlank() || currentUserEmail.isBlank()) {
            Toast.makeText(this, "Unable to open trade chat", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        bindViews()
        setupRecyclerView()
        setupListeners()
        applyTheme()

        listenToTradeAndMessages()
    }

    override fun onStart() {
        super.onStart()
        refreshModerationStatus()
    }

    override fun onStop() {
        super.onStop()
        tickHandler.removeCallbacks(tickRunnable)
    }

    private fun bindViews() {
        toolbar = findViewById(R.id.toolbarTradeChat)
        toolbar.setNavigationOnClickListener { finish() }

        tvChatPartnerName = findViewById(R.id.tvChatPartnerName)
        tvTradeSubtitle = findViewById(R.id.tvTradeSubtitle)
        tvChatStatusPill = findViewById(R.id.tvChatStatusPill)

        cardReadOnlyBanner = findViewById(R.id.cardReadOnlyBanner)
        tvReadOnlyReason = findViewById(R.id.tvReadOnlyReason)
        progressUpload = findViewById(R.id.progressUpload)

        rvTradeMessages = findViewById(R.id.rvTradeMessages)
        layoutInputBar = findViewById(R.id.layoutInputBar)
        btnAttachFile = findViewById(R.id.btnAttachFile)
        etTradeMessage = findViewById(R.id.etTradeMessage)
        btnSendCard = findViewById(R.id.btnSendCard)

        defaultHint = etTradeMessage.hint
    }

    private fun setupRecyclerView() {
        adapter = TradeChatAdapter(
            messages = messages,
            currentUserEmail = currentUserEmail,
            isDarkMode = isDarkMode,
            onDownloadAttachment = { msg -> downloadAttachment(msg) },
            onPlayVideo = { msg -> playVideo(msg) },
            onMessageLongClick = { msg -> showMessageOptionsDialog(msg) }
        )
        val layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        rvTradeMessages.layoutManager = layoutManager
        rvTradeMessages.adapter = adapter
    }

    private fun setupListeners() {
        btnSendCard.setOnClickListener {
            val text = etTradeMessage.text?.toString()?.trim().orEmpty()
            if (text.isNotBlank()) {
                sendTextMessage(text)
            }
        }

        btnAttachFile.setOnClickListener {
            showAttachmentBottomSheet()
        }
    }

    private fun applyTheme() {
        val screenBg = if (isDarkMode) Color.parseColor("#0F1B24") else Color.parseColor("#EAF1F5")
        val headerBg = if (isDarkMode) Color.parseColor("#0B1620") else Color.parseColor("#1B3C53")
        val inputBarBg = if (isDarkMode) Color.parseColor("#0F1B24") else Color.parseColor("#EAF1F5")

        findViewById<View>(R.id.rootTradeChatLayout)?.setBackgroundColor(screenBg)
        toolbar.setBackgroundColor(headerBg)
        layoutInputBar.setBackgroundColor(inputBarBg)

        adapter.isDarkMode = isDarkMode
        adapter.notifyDataSetChanged()

        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = !isDarkMode
        insetsController.isAppearanceLightNavigationBars = !isDarkMode
        window.statusBarColor = headerBg
        window.navigationBarColor = screenBg
    }

    private fun listenToTradeAndMessages() {
        // 1. Listen to trade document
        tradeListener = db.collection("trades").document(tradeId)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    Log.e(TAG, "Trade listener failed", err)
                    return@addSnapshotListener
                }
                if (snap == null || !snap.exists()) {
                    Toast.makeText(this, "Trade no longer exists", Toast.LENGTH_SHORT).show()
                    finish()
                    return@addSnapshotListener
                }

                val trade = snap.toObject(Trade::class.java)?.apply { id = snap.id } ?: return@addSnapshotListener
                currentTrade = trade
                updateTradeChatHeader(trade)
            }

        // 2. Listen to trade messages subcollection
        messagesListener = db.collection("trades").document(tradeId).collection("messages")
            .orderBy("timestamp", Query.Direction.ASCENDING)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    Log.e(TAG, "Messages listener failed", err)
                    return@addSnapshotListener
                }
                messages.clear()
                snap?.documents?.forEach { doc ->
                    doc.toObject(TradeChatMessage::class.java)?.let {
                        it.id = doc.id
                        if (!it.deletedFor.contains(currentUserEmail)) messages.add(it)
                    }
                }
                adapter.notifyDataSetChanged()
                if (messages.isNotEmpty()) {
                    rvTradeMessages.scrollToPosition(messages.size - 1)
                }
            }
    }

    private fun updateTradeChatHeader(trade: Trade) {
        val isRequester = trade.requesterId.equals(currentUserEmail, ignoreCase = true)
        val partnerName = if (isRequester) trade.receiverName.ifBlank { trade.receiverId }
        else trade.requesterName.ifBlank { trade.requesterId }

        tvChatPartnerName.text = partnerName
        tvTradeSubtitle.text = "${trade.requestedResourceTitle.ifBlank { "Skill Swap" }} · Trade #${trade.id.takeLast(6)}"

        val access = TradeChatManager.evaluateChatAccess(trade, currentUserEmail)
        when (access) {
            is TradeChatManager.ChatAccess.Active -> {
                tvChatStatusPill.text = "🟢 Active"
                tvChatStatusPill.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#2E7D32"))
                cardReadOnlyBanner.visibility = View.GONE
                layoutInputBar.visibility = View.VISIBLE
            }
            is TradeChatManager.ChatAccess.ReadOnly -> {
                tvChatStatusPill.text = "🔒 Closed"
                tvChatStatusPill.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#5C6B73"))
                cardReadOnlyBanner.visibility = View.VISIBLE
                tvReadOnlyReason.text = access.reason
                layoutInputBar.visibility = View.GONE
            }
            is TradeChatManager.ChatAccess.Denied -> {
                Toast.makeText(this, access.reason, Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    private fun sendTextMessage(text: String) {
        if (text.length > MAX_MESSAGE_LENGTH) {
            Toast.makeText(this, "Message is too long.", Toast.LENGTH_SHORT).show()
            return
        }
        // UX shortcut only. The server re-checks on every message.
        if (moderationState.isBlockedAt(ModerationClient.now())) {
            showRestrictionDialog(moderationState)
            return
        }

        val messageId = db.collection("trades").document(tradeId)
            .collection("messages").document().id
        val clientTimestamp = System.currentTimeMillis()

        etTradeMessage.setText("")
        lifecycleScope.launch {
            val outcome = ModerationClient.sendMessage(
                tradeId, messageId, text, clientTimestamp, chatType = "trade"
            )
            handleOutcome(text, outcome)
        }
    }

    private fun handleOutcome(text: String, outcome: SendOutcome) {
        when (outcome) {
            is SendOutcome.Sent -> { /* the messages listener shows it */ }
            is SendOutcome.Rejected -> {
                moderationState = moderationState.copy(
                    warningCount = outcome.warningCount,
                    stageWarnings = outcome.stageWarnings,
                    banLevel = outcome.banLevel,
                    isPermanent = outcome.isPermanent,
                    blockedUntilMillis = outcome.blockedUntilMillis ?: moderationState.blockedUntilMillis
                )
                updateRestrictionUi()
                showViolationDialog(outcome, text)
            }
            is SendOutcome.Blocked -> {
                restoreDraft(text)
                moderationState = ModerationState(
                    warningCount = outcome.warningCount,
                    stageWarnings = outcome.stageWarnings,
                    banLevel = outcome.banLevel,
                    isPermanent = outcome.isPermanent,
                    blockedUntilMillis = outcome.blockedUntilMillis,
                    blockStartedMillis = outcome.blockStartedMillis,
                    blockReason = outcome.reason
                )
                updateRestrictionUi()
                showRestrictionDialog(moderationState)
            }
            is SendOutcome.Failed -> {
                restoreDraft(text)
                Toast.makeText(this, outcome.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun restoreDraft(text: String) {
        if (etTradeMessage.text.isNullOrEmpty()) {
            etTradeMessage.setText(text)
            etTradeMessage.setSelection(text.length)
        }
    }

    private fun setInputEnabled(enabled: Boolean, hintOverride: String? = null) {
        etTradeMessage.isEnabled = enabled
        btnSendCard.isEnabled = enabled
        btnAttachFile.isEnabled = enabled
        val a = if (enabled) 1f else 0.5f
        btnSendCard.alpha = a
        btnAttachFile.alpha = a
        etTradeMessage.hint = hintOverride ?: defaultHint
    }

    private fun refreshModerationStatus() {
        lifecycleScope.launch {
            val state = ModerationClient.fetchStatus() ?: return@launch
            moderationState = state
            updateRestrictionUi()

            if (state.isPermanent || state.banLevel >= 3) {
                if (!permanentNoticeShown) {
                    permanentNoticeShown = true
                    showRestrictionDialog(state)
                }
            } else if (!restrictionNoticeShown && state.isBlockedAt(ModerationClient.now())) {
                restrictionNoticeShown = true
                showRestrictionDialog(state)
            }
        }
    }

    private fun updateRestrictionUi() {
        tickHandler.removeCallbacks(tickRunnable)
        val now = ModerationClient.now()
        val until = moderationState.blockedUntilMillis

        if (moderationState.isPermanent || moderationState.banLevel >= 3) {
            setInputEnabled(false, "Permanently banned from chat")
            return
        }
        if (until != null && until > now) {
            setInputEnabled(false, "Restricted · ${ModerationMessages.formatRemaining(until - now)} left")
            tickHandler.postDelayed(tickRunnable, 1000)
        } else {
            setInputEnabled(true)
        }
    }

    private fun showInfoDialog(
        title: String,
        body: String,
        secondaryLabel: String? = null,
        onSecondary: (() -> Unit)? = null
    ) {
        val root = dialogCard()
        root.addView(titleText(title))
        root.addView(bodyText(body).apply { layoutParams = matchWrap(bottom = dp(18)) })

        val dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        root.addView(pillButton("OK", primaryBtnBg(), Color.WHITE).apply {
            setOnClickListener { dialog.dismiss() }
            layoutParams = matchWrap(bottom = dp(8))
        })
        if (secondaryLabel != null && onSecondary != null) {
            root.addView(pillButton(secondaryLabel, secondaryBtnBg(), secondaryBtnText()).apply {
                setOnClickListener { dialog.dismiss(); onSecondary() }
            })
        }
        dialog.show()
    }

    private fun showFormDialog(
        title: String, description: String, hint: String,
        confirmLabel: String, onConfirm: (String) -> Unit
    ) {
        val root = dialogCard()
        root.addView(titleText(title))
        root.addView(bodyText(description).apply {
            textSize = 13f
            layoutParams = matchWrap(bottom = dp(12))
        })
        val input = EditText(this).apply {
            this.hint = hint
            setTextColor(textPrimary())
            setHintTextColor(textSecondary())
            filters = arrayOf(InputFilter.LengthFilter(500))
            minLines = 2
            maxLines = 4
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(inputBoxBg())
                setStroke(dp(1), inputStroke())
            }
            layoutParams = matchWrap(bottom = dp(16))
        }
        root.addView(input)

        val dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(
            pillButton("Cancel", secondaryBtnBg(), secondaryBtnText()).apply {
                setOnClickListener { dialog.dismiss() }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        row.addView(
            pillButton(confirmLabel, primaryBtnBg(), Color.WHITE).apply {
                setOnClickListener {
                    dialog.dismiss()
                    onConfirm(input.text?.toString()?.trim().orEmpty())
                }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(row)
        dialog.show()
    }

    private fun showViolationDialog(outcome: SendOutcome.Rejected, rejectedText: String) {
        val now = ModerationClient.now()
        val stage = (outcome.banLevel + 1).coerceIn(1, 3)
        val reason = "Detected: ${ModerationMessages.categoryLabel(outcome.category)}. " +
                "This is an automatic check, so it can be wrong. You can appeal."
        showInfoDialog(
            title = ModerationMessages.warningTitle(outcome.stageWarnings, stage),
            body = ModerationMessages.warningBody(
                outcome.stageWarnings, stage, outcome.banLevel,
                outcome.isPermanent, outcome.blockedUntilMillis, now
            ) + "\n\n" + reason,
            secondaryLabel = if (outcome.eventId.isNotEmpty()) "Appeal this decision" else null,
            onSecondary = { showAppealDialog(outcome.eventId, rejectedText) }
        )
    }

    private fun showAppealDialog(eventId: String, rejectedText: String) {
        showFormDialog(
            title = "Appeal this decision",
            description = "A reviewer will see your note and the message you tried to send. " +
                    "If we got it wrong, the warning will be removed.",
            hint = "Why does this message follow the guidelines? (optional)",
            confirmLabel = "Submit appeal"
        ) { note ->
            lifecycleScope.launch {
                val ok = ModerationClient.appeal(eventId, note, rejectedText)
                Toast.makeText(
                    this@TradeChatActivity,
                    if (ok) "Appeal submitted. Thank you." else "Couldn't submit the appeal. Please try again later.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun showRestrictionDialog(state: ModerationState) {
        if (state.isPermanent || state.banLevel >= 3) {
            showInfoDialog("Permanently banned from chat", ModerationMessages.PERMANENT_BAN_BODY)
            return
        }
        val until = state.blockedUntilMillis ?: return
        val fmt = java.text.SimpleDateFormat("d MMM yyyy, h:mm a", java.util.Locale.getDefault())
        val started = state.blockStartedMillis?.let { "Started: ${fmt.format(java.util.Date(it))}\n" } ?: ""
        val reason = ModerationMessages.cleanBanReason(state.blockReason)?.let { "Reason: $it\n" } ?: ""
        val remaining = ModerationMessages.formatRemaining(until - ModerationClient.now())
        showInfoDialog(
            title = "Chat sending restricted",
            body = ModerationMessages.BLOCKED_BODY + "\n\n" + reason + started +
                    "Ends: ${fmt.format(java.util.Date(until))}\nTime left: $remaining\n\n" +
                    "You can still read your conversations."
        )
    }

    // ---------- Delete message (Part 2) ----------
    private val DELETE_FOR_EVERYONE_WINDOW_MS = 60 * 60 * 1000L

    private fun dangerBg() = if (isDarkMode) Color.parseColor("#B3261E") else Color.parseColor("#DC2626")
    private fun dangerText() = if (isDarkMode) Color.parseColor("#FF6961") else Color.parseColor("#C0392B")

    private fun showMessageOptionsDialog(message: TradeChatMessage) {
        if (message.deleted) return
        val isMine = message.senderId.equals(currentUserEmail, ignoreCase = true)
        val withinWindow = System.currentTimeMillis() - message.timestamp <= DELETE_FOR_EVERYONE_WINDOW_MS

        val root = dialogCard()
        root.addView(titleText("Message options").apply { layoutParams = matchWrap(bottom = dp(16)) })

        val dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        root.addView(pillButton("Delete for me", secondaryBtnBg(), secondaryBtnText()).apply {
            setOnClickListener { dialog.dismiss(); deleteForMe(message) }
            layoutParams = matchWrap(bottom = dp(8))
        })
        if (isMine && withinWindow) {
            root.addView(pillButton("Delete for everyone", secondaryBtnBg(), dangerText()).apply {
                setOnClickListener { dialog.dismiss(); confirmDeleteForEveryone(message) }
                layoutParams = matchWrap(bottom = dp(8))
            })
        }
        root.addView(pillButton("Cancel", Color.TRANSPARENT, textSecondary()).apply {
            setOnClickListener { dialog.dismiss() }
        })
        dialog.show()
    }

    private fun confirmDeleteForEveryone(message: TradeChatMessage) {
        showConfirmDialog(
            emoji = "⚠️",
            title = "Delete for everyone?",
            message = "This message will be deleted for everyone in this trade chat.",
            confirmLabel = "Delete"
        ) { deleteForEveryone(message) }
    }

    private fun messageRef(message: TradeChatMessage) =
        db.collection("trades").document(tradeId).collection("messages").document(message.id)

    private fun deleteForMe(message: TradeChatMessage) {
        messageRef(message)
            .update("deletedFor", FieldValue.arrayUnion(currentUserEmail))
            .addOnFailureListener { e ->
                Toast.makeText(this, "Failed to delete: ${e.message}", Toast.LENGTH_SHORT).show()
            }
    }

    private fun deleteForEveryone(message: TradeChatMessage) {
        messageRef(message)
            .update(
                mapOf(
                    "deleted" to true,
                    "text" to "This message was deleted",
                    "fileUrl" to null,
                    "fileName" to null,
                    "fileSize" to 0L,
                    "mimeType" to null,
                    "storagePath" to null,
                    "linkUrl" to null,
                    "linkPlatform" to null
                )
            )
            .addOnFailureListener { e ->
                Toast.makeText(this, "Failed to delete: ${e.message}", Toast.LENGTH_SHORT).show()
            }
    }

    // ---------- Dialog theme helpers (same palette as ChatActivity) ----------
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun dialogBg() = if (isDarkMode) Color.parseColor("#16232E") else Color.WHITE
    private fun textPrimary() = if (isDarkMode) Color.parseColor("#F5F7F8") else Color.parseColor("#1B3C53")
    private fun textSecondary() = if (isDarkMode) Color.parseColor("#8FA6B8") else Color.parseColor("#456882")
    private fun secondaryBtnBg() = if (isDarkMode) Color.parseColor("#2A3B48") else Color.parseColor("#EAF1F5")
    private fun secondaryBtnText() = if (isDarkMode) Color.parseColor("#F5F7F8") else Color.parseColor("#456882")
    private fun primaryBtnBg() = if (isDarkMode) Color.parseColor("#24405A") else Color.parseColor("#1B3C53")
    private fun inputStroke() = if (isDarkMode) Color.parseColor("#2A3B48") else Color.parseColor("#D2C1B6")
    private fun inputBoxBg() = if (isDarkMode) Color.parseColor("#0F1B24") else Color.parseColor("#EAF1F5")

    private fun matchWrap(top: Int = 0, bottom: Int = 0) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = top; bottomMargin = bottom }

    private fun dialogCard() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(22), dp(20), dp(20))
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat()
            setColor(dialogBg())
        }
    }

    private fun pillButton(label: String, bg: Int, fg: Int) = TextView(this).apply {
        text = label
        setTextColor(fg)
        textSize = 14f
        setTypeface(typeface, Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(12), dp(16), dp(12))
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(bg)
        }
        isClickable = true
        isFocusable = true
    }

    private fun titleText(t: String) = TextView(this).apply {
        text = t
        setTextColor(textPrimary())
        textSize = 17f
        setTypeface(typeface, Typeface.BOLD)
        layoutParams = matchWrap(bottom = dp(8))
    }

    private fun bodyText(t: String) = TextView(this).apply {
        text = t
        setTextColor(textSecondary())
        textSize = 14f
        layoutParams = matchWrap(bottom = dp(16))
    }

    /** Reusable themed confirm dialog: [Cancel] [Continue] */
    private fun showConfirmDialog(
        emoji: String,
        title: String,
        message: String,
        confirmLabel: String,
        onConfirm: () -> Unit
    ) {
        val root = dialogCard()
        root.addView(TextView(this).apply {
            text = emoji
            textSize = 30f
            gravity = Gravity.CENTER
            layoutParams = matchWrap(bottom = dp(8))
        })
        root.addView(titleText(title).apply { gravity = Gravity.CENTER })
        root.addView(bodyText(message).apply {
            gravity = Gravity.CENTER
            layoutParams = matchWrap(top = dp(4), bottom = dp(18))
        })

        val dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(
            pillButton("Cancel", secondaryBtnBg(), secondaryBtnText()).apply {
                setOnClickListener { dialog.dismiss() }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        row.addView(
            pillButton(confirmLabel, primaryBtnBg(), Color.WHITE).apply {
                setOnClickListener {
                    dialog.dismiss()
                    onConfirm()
                }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(row)
        dialog.show()
    }

    private fun showAttachmentBottomSheet() {
        val dialog = BottomSheetDialog(this)
        val sheetView = LayoutInflater.from(this)
            .inflate(R.layout.bottom_sheet_trade_chat_attach, null, false)
        sheetView.setBackgroundColor(dialogBg()) // dark-mode friendly sheet
        dialog.setContentView(sheetView)

        val partner = tvChatPartnerName.text

        sheetView.findViewById<View>(R.id.rowShareDocument)?.setOnClickListener {
            dialog.dismiss()
            showConfirmDialog(
                emoji = "📄",
                title = "Share a document?",
                message = "You'll choose a file from your device and it will be sent to $partner in this trade chat.",
                confirmLabel = "Choose file"
            ) { docPickerLauncher.launch("*/*") }
        }

        sheetView.findViewById<View>(R.id.rowShareVideo)?.setOnClickListener {
            dialog.dismiss()
            showConfirmDialog(
                emoji = "🎥",
                title = "Share a video?",
                message = "You'll choose a video (up to 100 MB) from your device and it will be uploaded and shared with $partner.",
                confirmLabel = "Choose video"
            ) { videoPickerLauncher.launch("video/*") }
        }

        sheetView.findViewById<View>(R.id.rowShareMeetingLink)?.setOnClickListener {
            dialog.dismiss()
            showMeetingLinkPrompt()
        }

        dialog.show()
    }

    private fun showMeetingLinkPrompt() {
        val root = dialogCard()
        root.addView(titleText("Share Meeting Link"))
        root.addView(bodyText("Paste your video meeting link below to share with your trade partner.").apply {
            textSize = 13f
            layoutParams = matchWrap(bottom = dp(12))
        })

        val input = EditText(this).apply {
            hint = "Paste Google Meet, Zoom, or Teams link"
            setTextColor(textPrimary())
            setHintTextColor(textSecondary())
            textSize = 14f
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            maxLines = 3
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(inputBoxBg())
                setStroke(dp(1), inputStroke())
            }
            layoutParams = matchWrap(bottom = dp(18))
        }
        root.addView(input)

        val dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(
            pillButton("Cancel", secondaryBtnBg(), secondaryBtnText()).apply {
                setOnClickListener { dialog.dismiss() }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
        )
        row.addView(
            pillButton("Share", primaryBtnBg(), Color.WHITE).apply {
                setOnClickListener {
                    val link = input.text?.toString()?.trim().orEmpty()
                    if (link.isBlank()) {
                        input.error = "Please paste a link"
                    } else {
                        dialog.dismiss()
                        sendTextMessage(link)
                    }
                }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        root.addView(row)
        dialog.show()
    }

    private fun handleFileSelected(uri: Uri, isVideo: Boolean) {
        val (name, size) = queryFileInfo(uri)
        val mime = contentResolver.getType(uri) ?: (if (isVideo) "video/mp4" else "application/octet-stream")

        progressUpload.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val uploadResult = TradeChatManager.uploadTradeAttachment(
                    tradeId = tradeId,
                    userEmail = currentUserEmail,
                    uri = uri,
                    originalName = name,
                    mimeType = mime,
                    context = this@TradeChatActivity
                )

                if (uploadResult.isSuccess) {
                    val attachment = uploadResult.getOrNull()
                    TradeChatManager.sendMessage(
                        tradeId = tradeId,
                        senderEmail = currentUserEmail,
                        senderName = currentUserName,
                        text = if (isVideo) "Shared a learning video / recording" else "Shared a document",
                        attachment = attachment
                    )
                } else {
                    Toast.makeText(
                        this@TradeChatActivity,
                        "Upload failed: ${uploadResult.exceptionOrNull()?.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                Log.e(TAG, "File sharing failed", e)
                Toast.makeText(this@TradeChatActivity, "Upload error: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                progressUpload.visibility = View.GONE
            }
        }
    }

    private fun downloadAttachment(message: TradeChatMessage) {
        val url = message.fileUrl ?: return
        val fileName = message.fileName ?: "Trade_Attachment"

        try {
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(fileName)
                setDescription("Downloading file from SkillSwap Trade Chat")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            dm?.enqueue(request)
            Toast.makeText(this, "Downloading $fileName...", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            // Fallback to browser download if DownloadManager is restricted
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (err: Exception) {
                Toast.makeText(this, "Cannot download: ${err.message}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun playVideo(message: TradeChatMessage) {
        val url = message.fileUrl ?: return
        val intent = Intent(this, VideoPlayerActivity::class.java).apply {
            putExtra("videoUrl", url)
            putExtra("skillTitle", message.fileName ?: "Trade Recording")
        }
        startActivity(intent)
    }

    private fun queryFileInfo(uri: Uri): Pair<String, Long> {
        var name = "trade_attachment"
        var size = 0L
        val cursor: Cursor? = contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val nameIdx = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = it.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx != -1) name = it.getString(nameIdx) ?: name
                if (sizeIdx != -1) size = it.getLong(sizeIdx)
            }
        }
        return Pair(name, size)
    }

    override fun onDestroy() {
        super.onDestroy()
        messagesListener?.remove()
        tradeListener?.remove()
    }
}