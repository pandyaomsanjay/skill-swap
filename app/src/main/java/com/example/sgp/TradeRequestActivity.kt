package com.example.sgp

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Reached from a demo video ("Trade / Swap" button) OR from Explore/Playlist.
 *
 * Flow:
 *   1. Show requested resource summary
 *   2. Let the requester pick WHAT they offer:
 *        • POINTS   — enter a number of points (validated against balance)
 *        • MATERIAL — pick one of their own existing resources
 *   3. Let the requester pick a preferred date/time
 *   4. Optional message
 *   5. Send -> TradeManager.createTrade()
 *
 * Backward compatible: defaults to MATERIAL (the pre-existing behaviour), so
 * a user who never touches the toggle sees the same flow they always have.
 */
class TradeRequestActivity : BaseActivity() {

    // ─── Extras ───
    private var requestedResourceId = ""
    private var requestedResourceTitle = ""
    private var requestedResourceType = TradeResourceType.OTHER
    private var receiverId = ""
    private var receiverName = ""

    // ─── Selected offered resource (material path) ───
    private var selectedOfferedResourceId = ""
    private var selectedOfferedResourceTitle = ""
    private var selectedOfferedResourceType = TradeResourceType.OTHER

    // ─── NEW: exchange method state ───
    private var selectedExchangeMethod: ExchangeMethod = ExchangeMethod.MATERIAL
    private var currentBalance: Int = 0

    // ─── Selected sessions (Multiple sessions upgrade) ───
    private val proposedSessions = mutableListOf<TradeSession>()

    // ─── Views ───
    private lateinit var tvRequestedTitle: TextView
    private lateinit var tvRequestedType: TextView
    private lateinit var tvReceiverName: TextView
    private lateinit var ivRequestedThumb: android.widget.ImageView

    // Exchange-method toggle + sections (NEW)
    private lateinit var toggleExchangeMethod: MaterialButtonToggleGroup
    private lateinit var btnOfferPoints: MaterialButton
    private lateinit var btnOfferMaterial: MaterialButton
    private lateinit var pointsSection: View
    private lateinit var materialSection: View
    private lateinit var tvAvailableBalance: TextView
    private lateinit var tilOfferPoints: TextInputLayout
    private lateinit var etOfferPoints: TextInputEditText

    // Material picker (existing views, now inside materialSection)
    private lateinit var btnSelectOffered: MaterialButton
    private lateinit var tvSelectedOffered: TextView

    // Sessions (Multiple sessions upgrade)
    private lateinit var llSessionsContainer: LinearLayout
    private lateinit var tvEmptySessions: TextView
    private lateinit var btnAddSession: MaterialButton

    // Message / send
    private lateinit var etMessage: TextInputEditText
    private lateinit var btnSend: MaterialButton
    private lateinit var progressBar: ProgressBar

    private val db = FirebaseFirestore.getInstance()

    // ─── Material picker launcher (Result API) ───
    private val resourcePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            handleResourcePickerResult(result.data!!)
        }
    }

    // ═════════════════════════════════════════════════════════════
    // LIFECYCLE
    // ═════════════════════════════════════════════════════════════

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_trade_request)

        // ── Read extras ──
        requestedResourceId = intent.getStringExtra(EXTRA_REQUESTED_ID).orEmpty()
        requestedResourceTitle = intent.getStringExtra(EXTRA_REQUESTED_TITLE).orEmpty()
        requestedResourceType = TradeResourceType.fromString(
            intent.getStringExtra(EXTRA_REQUESTED_TYPE)
        )
        receiverId = intent.getStringExtra(EXTRA_RECEIVER_ID).orEmpty()
        receiverName = intent.getStringExtra(EXTRA_RECEIVER_NAME).orEmpty()

        // ── Auth checks ──
        val myEmail = FirebaseAuth.getInstance().currentUser?.email.orEmpty()
        if (myEmail.isBlank()) {
            Toast.makeText(this, "Please log in first", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        if (myEmail.equals(receiverId, ignoreCase = true)) {
            Toast.makeText(this, TradeValidator.ERR_SELF_TRADE, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        if (requestedResourceId.isBlank() || receiverId.isBlank()) {
            Toast.makeText(this, "Invalid trade request", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        // ── Bind views ──
        bindViews()
        setupToolbar()
        bindRequestedResource()

        // ── NEW: wire the exchange-method toggle BEFORE anything else that
        //   depends on visibility, so Points/Material sections start in a
        //   consistent state.
        setupExchangeMethodToggle()
        loadUserBalance()

        // ── Material picker, schedule, message + send ──
        setupSchedulePicker()
        setupSendButton(myEmail)

        if (savedInstanceState != null) {
            selectedOfferedResourceId = savedInstanceState.getString("selectedOfferedResourceId", "")
            selectedOfferedResourceTitle = savedInstanceState.getString("selectedOfferedResourceTitle", "")
            selectedOfferedResourceType = TradeResourceType.fromString(
                savedInstanceState.getString("selectedOfferedResourceType")
            )
            val methodVal = savedInstanceState.getString("selectedExchangeMethod", ExchangeMethod.MATERIAL.value)
            selectedExchangeMethod = ExchangeMethod.fromString(methodVal)
            updateOfferedResourceUi()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("selectedOfferedResourceId", selectedOfferedResourceId)
        outState.putString("selectedOfferedResourceTitle", selectedOfferedResourceTitle)
        outState.putString("selectedOfferedResourceType", selectedOfferedResourceType.name)
        outState.putString("selectedExchangeMethod", selectedExchangeMethod.value)
    }

    private fun bindViews() {
        // Requested resource summary
        tvRequestedTitle = findViewById(R.id.tvRequestedTitle)
        tvRequestedType = findViewById(R.id.tvRequestedType)
        tvReceiverName = findViewById(R.id.tvReceiverName)
        ivRequestedThumb = findViewById(R.id.ivRequestedThumb)

        // Exchange-method toggle + sections (NEW)
        toggleExchangeMethod = findViewById(R.id.toggleExchangeMethod)
        btnOfferPoints = findViewById(R.id.btnOfferPoints)
        btnOfferMaterial = findViewById(R.id.btnOfferMaterial)
        pointsSection = findViewById(R.id.pointsSection)
        materialSection = findViewById(R.id.materialSection)
        tvAvailableBalance = findViewById(R.id.tvAvailableBalance)
        tilOfferPoints = findViewById(R.id.tilOfferPoints)
        etOfferPoints = findViewById(R.id.etOfferPoints)

        // Material picker
        btnSelectOffered = findViewById(R.id.btnSelectOfferedResource)
        tvSelectedOffered = findViewById(R.id.tvSelectedOfferedResource)

        // Sessions
        llSessionsContainer = findViewById(R.id.llSessionsContainer)
        tvEmptySessions = findViewById(R.id.tvEmptySessions)
        btnAddSession = findViewById(R.id.btnAddSession)

        // Message / send
        etMessage = findViewById(R.id.etMessage)
        btnSend = findViewById(R.id.btnSendTradeRequest)
        progressBar = findViewById(R.id.progressBar)
    }

    private fun setupToolbar() {
        findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar)
            .setNavigationOnClickListener { finish() }
    }

    // ═════════════════════════════════════════════════════════════
    // REQUESTED RESOURCE SUMMARY  (unchanged behaviour)
    // ═════════════════════════════════════════════════════════════

    private fun bindRequestedResource() {
        tvRequestedTitle.text = requestedResourceTitle.ifBlank { "Resource" }
        tvRequestedType.text = "${requestedResourceType.emoji} ${requestedResourceType.label}"
        tvReceiverName.text = receiverName.ifBlank { receiverId }

        if (requestedResourceId.isNotBlank()) {
            db.collection("skills").document(requestedResourceId).get()
                .addOnSuccessListener { doc ->
                    val url = doc.getString("thumbnailUrl")
                        ?: doc.getString("videoUrl")
                        ?: doc.getString("demoVideoUrl")
                    if (!url.isNullOrBlank()) {
                        Glide.with(this)
                            .load(url)
                            .placeholder(R.drawable.baseline_videocam_24)
                            .error(R.drawable.baseline_videocam_24)
                            .into(ivRequestedThumb)
                    } else {
                        ivRequestedThumb.setImageResource(R.drawable.baseline_videocam_24)
                    }
                }
                .addOnFailureListener {
                    ivRequestedThumb.setImageResource(R.drawable.baseline_videocam_24)
                }
        }
    }

    // ═════════════════════════════════════════════════════════════
    // EXCHANGE METHOD TOGGLE  (NEW)
    // ═════════════════════════════════════════════════════════════

    private fun setupExchangeMethodToggle() {
        toggleExchangeMethod.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            if (checkedId == R.id.btnOfferPoints) {
                selectedExchangeMethod = ExchangeMethod.POINTS
                pointsSection.visibility = View.VISIBLE
                materialSection.visibility = View.GONE
            } else {
                selectedExchangeMethod = ExchangeMethod.MATERIAL
                pointsSection.visibility = View.GONE
                materialSection.visibility = View.VISIBLE
            }
        }

        // Default to MATERIAL, matching the pre-existing flow so nothing
        // changes for users who don't need points.
        toggleExchangeMethod.check(R.id.btnOfferMaterial)

        // Clear any stale error when the user edits the points field
        etOfferPoints.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (tilOfferPoints.error != null) tilOfferPoints.error = null
            }
        })
    }

    /**
     * Loads the requester's current points balance so the UI can show it and
     * do a client-side sanity check before the network call. The authoritative
     * balance check still happens server-side in TradeManager.createTrade().
     */
    private fun loadUserBalance() {
        val email = FirebaseAuth.getInstance().currentUser?.email ?: return
        tvAvailableBalance.text = "Available: loading…"
        db.collection("users").whereEqualTo("email", email).limit(1).get()
            .addOnSuccessListener { snap ->
                currentBalance = snap.documents.firstOrNull()
                    ?.getLong("credits")?.toInt() ?: 0
                tvAvailableBalance.text = "Available: $currentBalance points"
            }
            .addOnFailureListener {
                tvAvailableBalance.text = "Available: —"
            }
    }

    // ═════════════════════════════════════════════════════════════
    // MATERIAL PICKER + SCHEDULE  (existing behaviour, consolidated)
    // ═════════════════════════════════════════════════════════════

    private fun setupSchedulePicker() {
        btnSelectOffered.setOnClickListener {
            resourcePickerLauncher.launch(
                Intent(this, SelectResourceActivity::class.java)
            )
        }

        btnAddSession.setOnClickListener { showSessionDateTimePicker() }
        renderSessions()
    }

    private fun handleResourcePickerResult(data: Intent) {
        val resId = data.getStringExtra(SelectResourceActivity.EXTRA_RESOURCE_ID).orEmpty()
        val resTitle = data.getStringExtra(SelectResourceActivity.EXTRA_RESOURCE_TITLE).orEmpty()
        val resType = TradeResourceType.fromString(
            data.getStringExtra(SelectResourceActivity.EXTRA_RESOURCE_TYPE)
        )

        if (resId.isNotBlank()) {
            selectedOfferedResourceId = resId
            selectedOfferedResourceTitle = resTitle
            selectedOfferedResourceType = resType
            updateOfferedResourceUi()
        }
    }

    private fun updateOfferedResourceUi() {
        if (selectedOfferedResourceId.isNotBlank()) {
            tvSelectedOffered.text =
                "${selectedOfferedResourceType.emoji} $selectedOfferedResourceTitle"
            tvSelectedOffered.setTextColor(Color.parseColor("#1B3C53"))
            tvSelectedOffered.visibility = View.VISIBLE
            btnSelectOffered.text = "Change Resource"
        } else {
            tvSelectedOffered.text = "No resource selected"
            tvSelectedOffered.setTextColor(Color.parseColor("#456882"))
            btnSelectOffered.text = "Select Resource to Offer"
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == SelectResourceActivity.REQ_SELECT && resultCode == RESULT_OK && data != null) {
            handleResourcePickerResult(data)
        }
    }

    private fun renderSessions() {
        llSessionsContainer.removeAllViews()
        if (proposedSessions.isEmpty()) {
            tvEmptySessions.visibility = View.VISIBLE
            return
        }
        tvEmptySessions.visibility = View.GONE

        val dp8 = (8 * resources.displayMetrics.density).toInt()
        val dp10 = (10 * resources.displayMetrics.density).toInt()
        val dp12 = (12 * resources.displayMetrics.density).toInt()

        proposedSessions.forEachIndexed { index, session ->
            val card = com.google.android.material.card.MaterialCardView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp8 }
                radius = dp12.toFloat()
                cardElevation = 0f
                strokeWidth = (1 * resources.displayMetrics.density).toInt()
                setStrokeColor(Color.parseColor("#E2E8F0"))
                setCardBackgroundColor(Color.parseColor("#F8FAFC"))
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp12, dp10, dp12, dp10)
                gravity = android.view.Gravity.CENTER_VERTICAL
            }

            val textLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val tvTitle = TextView(this).apply {
                text = "Session ${index + 1} • ${session.formattedFullDate}"
                setTextColor(Color.parseColor("#1B3C53"))
                textSize = 13.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }

            val tvTime = TextView(this).apply {
                text = "${session.formattedTimeRange} (${session.durationMinutes} min)"
                setTextColor(Color.parseColor("#456882"))
                textSize = 12f
                setPadding(0, (2 * resources.displayMetrics.density).toInt(), 0, 0)
            }

            textLayout.addView(tvTitle)
            textLayout.addView(tvTime)
            row.addView(textLayout)

            // Edit button
            val btnEdit = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = "Edit"
                textSize = 12f
                isAllCaps = false
                setTextColor(Color.parseColor("#456882"))
                setPadding(dp8, 0, dp8, 0)
                setOnClickListener { showSessionDateTimePicker(session) }
            }
            row.addView(btnEdit)

            // Remove button
            val btnRemove = MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = "✕"
                textSize = 14f
                setTextColor(Color.parseColor("#DC2626"))
                setPadding(dp8, 0, dp8, 0)
                setOnClickListener {
                    proposedSessions.remove(session)
                    renderSessions()
                }
            }
            row.addView(btnRemove)

            card.addView(row)
            llSessionsContainer.addView(card)
        }
    }

    private fun showSessionDateTimePicker(existing: TradeSession? = null) {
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
                showTimePickerForSession(picked, existing)
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).apply {
            datePicker.minDate = System.currentTimeMillis() - 1000
        }.show()
    }

    private fun showTimePickerForSession(dateCal: Calendar, existing: TradeSession? = null) {
        val defaultHour = if (existing != null && existing.startMillis > 0L) {
            val c = Calendar.getInstance().apply { timeInMillis = existing.startMillis }
            c.get(Calendar.HOUR_OF_DAY)
        } else dateCal.get(Calendar.HOUR_OF_DAY)

        val defaultMin = if (existing != null && existing.startMillis > 0L) {
            val c = Calendar.getInstance().apply { timeInMillis = existing.startMillis }
            c.get(Calendar.MINUTE)
        } else dateCal.get(Calendar.MINUTE)

        TimePickerDialog(
            this,
            { _, h, min ->
                dateCal.set(Calendar.HOUR_OF_DAY, h)
                dateCal.set(Calendar.MINUTE, min)
                dateCal.set(Calendar.SECOND, 0)
                dateCal.set(Calendar.MILLISECOND, 0)

                if (dateCal.timeInMillis <= System.currentTimeMillis()) {
                    Toast.makeText(this, TradeValidator.ERR_PAST_TIME, Toast.LENGTH_SHORT).show()
                    return@TimePickerDialog
                }

                showDurationPicker(dateCal.timeInMillis, existing)
            },
            defaultHour,
            defaultMin,
            false
        ).show()
    }

    private fun showDurationPicker(startMillis: Long, existing: TradeSession? = null) {
        val options = arrayOf("30 minutes", "45 minutes", "60 minutes", "90 minutes", "120 minutes")
        val durations = intArrayOf(30, 45, 60, 90, 120)
        var selectedIdx = 2 // default 60 min
        if (existing != null) {
            val idx = durations.indexOf(existing.durationMinutes)
            if (idx >= 0) selectedIdx = idx
        }

        android.app.AlertDialog.Builder(this)
            .setTitle("Session Duration")
            .setSingleChoiceItems(options, selectedIdx) { dialog, which ->
                val durationMin = durations[which]
                val endMillis = startMillis + (durationMin * 60 * 1000L)
                val newSess = TradeSession(
                    id = existing?.id ?: "sess_${System.currentTimeMillis()}",
                    startMillis = startMillis,
                    durationMinutes = durationMin,
                    endMillis = endMillis,
                    status = TradeSessionStatus.PROPOSED.value
                )

                if (existing != null) {
                    val idx = proposedSessions.indexOfFirst { it.id == existing.id }
                    if (idx >= 0) proposedSessions[idx] = newSess else proposedSessions.add(newSess)
                } else {
                    proposedSessions.add(newSess)
                }

                proposedSessions.sortBy { it.startMillis }
                val overlapError = TradeValidator.validateSessions(proposedSessions)
                if (overlapError != null) {
                    if (existing != null) {
                        val idx = proposedSessions.indexOfFirst { it.id == newSess.id }
                        if (idx >= 0) proposedSessions[idx] = existing
                    } else {
                        proposedSessions.remove(newSess)
                    }
                    Toast.makeText(this, overlapError, Toast.LENGTH_LONG).show()
                } else {
                    renderSessions()
                }
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // ═════════════════════════════════════════════════════════════
    // SEND  (extended to support POINTS or MATERIAL)
    // ═════════════════════════════════════════════════════════════

    private fun setupSendButton(myEmail: String) {
        btnSend.setOnClickListener {
            // ── 1. Exchange-method specific pre-checks (UI feedback) ──
            val offeredPoints: Int = when (selectedExchangeMethod) {
                ExchangeMethod.POINTS -> {
                    val raw = etOfferPoints.text?.toString()?.trim().orEmpty()
                    val parsed = raw.toIntOrNull() ?: 0
                    if (parsed <= 0) {
                        tilOfferPoints.error = "Enter a positive amount"
                        etOfferPoints.requestFocus()
                        return@setOnClickListener
                    }
                    if (currentBalance > 0 && parsed > currentBalance) {
                        tilOfferPoints.error = "You only have $currentBalance points"
                        etOfferPoints.requestFocus()
                        return@setOnClickListener
                    }
                    parsed
                }
                ExchangeMethod.MATERIAL -> 0
            }

            if (selectedExchangeMethod == ExchangeMethod.MATERIAL &&
                selectedOfferedResourceId.isBlank()
            ) {
                Toast.makeText(this, TradeValidator.ERR_NO_RESOURCE, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            // ── 2. Build the trade payload ──
            val message = etMessage.text?.toString()?.trim().orEmpty()
            val myName = getSharedPreferences("SkillSwapPrefs", MODE_PRIVATE)
                .getString("user_name", "").orEmpty()

            val trade = Trade(
                requesterId = myEmail,
                requesterName = myName,
                receiverId = receiverId,
                receiverName = receiverName,
                requestedResourceId = requestedResourceId,
                requestedResourceType = requestedResourceType.name,
                requestedResourceTitle = requestedResourceTitle,

                // NEW: exchange side
                exchangeMethod = selectedExchangeMethod.value,
                offeredPoints = offeredPoints,
                offeredResourceId = if (selectedExchangeMethod == ExchangeMethod.MATERIAL)
                    selectedOfferedResourceId else "",
                offeredResourceType = if (selectedExchangeMethod == ExchangeMethod.MATERIAL)
                    selectedOfferedResourceType.name else TradeResourceType.OTHER.name,
                offeredResourceTitle = if (selectedExchangeMethod == ExchangeMethod.MATERIAL)
                    selectedOfferedResourceTitle else "",

                message = message,
                status = TradeStatus.PENDING.value,
                proposedSchedule = proposedSessions.firstOrNull()?.startMillis ?: 0L,
                sessions = proposedSessions.toList()
            )

            // ── 3. Client-side pre-flight validation ──
            if (proposedSessions.isEmpty()) {
                Toast.makeText(this, "Please propose at least one session date and time", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val preflightError = TradeValidator.validateNewTrade(trade)
            if (preflightError != null) {
                Toast.makeText(this, preflightError, Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }

            // ── 4. Disable UI and dispatch ──
            setLoading(true)

            lifecycleScope.launch {
                val result = TradeManager.createTrade(trade)
                setLoading(false)

                result.fold(
                    onSuccess = {
                        Toast.makeText(
                            this@TradeRequestActivity,
                            "Trade request sent!",
                            Toast.LENGTH_SHORT
                        ).show()
                        setResult(RESULT_OK)
                        finish()
                    },
                    onFailure = { e ->
                        // Never surface raw Firestore errors to the user.
                        val friendly = TradeValidator.mapException(e)
                        android.util.Log.e(
                            "TradeRequestActivity",
                            "Trade create failed: ${e.message}",
                            e
                        )
                        Toast.makeText(
                            this@TradeRequestActivity,
                            friendly,
                            Toast.LENGTH_LONG
                        ).show()
                    }
                )
            }
        }
    }

    private fun setLoading(loading: Boolean) {
        progressBar.visibility = if (loading) View.VISIBLE else View.GONE
        btnSend.isEnabled = !loading
        btnSelectOffered.isEnabled = !loading
        btnAddSession.isEnabled = !loading
        etMessage.isEnabled = !loading
        toggleExchangeMethod.isEnabled = !loading
        etOfferPoints.isEnabled = !loading
    }

    private fun formatSchedule(millis: Long): String =
        SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()).format(Date(millis))

    // ═════════════════════════════════════════════════════════════
    // COMPANION
    // ═════════════════════════════════════════════════════════════

    companion object {
        private const val EXTRA_REQUESTED_ID = "requestedResourceId"
        private const val EXTRA_REQUESTED_TITLE = "requestedResourceTitle"
        private const val EXTRA_REQUESTED_TYPE = "requestedResourceType"
        private const val EXTRA_RECEIVER_ID = "receiverId"
        private const val EXTRA_RECEIVER_NAME = "receiverName"

        /**
         * Launch helper used by VideoPlayerActivity, PlaylistActivity, etc.
         * Pre-fills the "requested" side of the trade.
         */
        fun start(
            context: Context,
            requestedResourceId: String,
            requestedResourceTitle: String,
            requestedResourceType: TradeResourceType,
            receiverId: String,
            receiverName: String
        ) {
            context.startActivity(
                Intent(context, TradeRequestActivity::class.java).apply {
                    putExtra(EXTRA_REQUESTED_ID, requestedResourceId)
                    putExtra(EXTRA_REQUESTED_TITLE, requestedResourceTitle)
                    putExtra(EXTRA_REQUESTED_TYPE, requestedResourceType.name)
                    putExtra(EXTRA_RECEIVER_ID, receiverId)
                    putExtra(EXTRA_RECEIVER_NAME, receiverName)
                }
            )
        }
    }
}