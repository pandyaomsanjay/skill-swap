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
    }

    private fun setupRecyclerView() {
        adapter = TradeChatAdapter(
            messages = messages,
            currentUserEmail = currentUserEmail,
            isDarkMode = isDarkMode,
            onDownloadAttachment = { msg -> downloadAttachment(msg) },
            onPlayVideo = { msg -> playVideo(msg) }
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
                        messages.add(it)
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
        etTradeMessage.setText("")
        lifecycleScope.launch {
            val result = TradeChatManager.sendMessage(
                tradeId = tradeId,
                senderEmail = currentUserEmail,
                senderName = currentUserName,
                text = text
            )
            if (result.isFailure) {
                Toast.makeText(
                    this@TradeChatActivity,
                    "Failed to send: ${result.exceptionOrNull()?.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun showAttachmentBottomSheet() {
        val dialog = BottomSheetDialog(this)
        val sheetView = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_trade_chat_attach, null, false)
        dialog.setContentView(sheetView)

        sheetView.findViewById<View>(R.id.rowShareDocument)?.setOnClickListener {
            dialog.dismiss()
            docPickerLauncher.launch("*/*")
        }

        sheetView.findViewById<View>(R.id.rowShareVideo)?.setOnClickListener {
            dialog.dismiss()
            videoPickerLauncher.launch("video/*")
        }

        sheetView.findViewById<View>(R.id.rowShareMeetingLink)?.setOnClickListener {
            dialog.dismiss()
            showMeetingLinkPrompt()
        }

        dialog.show()
    }

    private fun showMeetingLinkPrompt() {
        val input = TextInputEditText(this).apply {
            hint = "Paste Google Meet, Zoom, or Teams link"
            textSize = 14f
        }
        AlertDialog.Builder(this)
            .setTitle("Share Meeting Link")
            .setMessage("Paste your video meeting link below to share with your trade partner.")
            .setView(input)
            .setPositiveButton("Share") { _, _ ->
                val link = input.text?.toString()?.trim().orEmpty()
                if (link.isNotBlank()) {
                    sendTextMessage(link)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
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
