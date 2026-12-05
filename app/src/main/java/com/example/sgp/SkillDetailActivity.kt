package com.example.sgp

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.WindowCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestore

class SkillDetailActivity : BaseActivity() {

    companion object {
        private const val EXTRA_SKILL_ID = "skillId"

        fun start(context: Context, skillId: String) {
            val intent = Intent(context, SkillDetailActivity::class.java).apply {
                putExtra(EXTRA_SKILL_ID, skillId)
            }
            context.startActivity(intent)
        }
    }

    private lateinit var db: FirebaseFirestore
    private lateinit var sharedPreferences: SharedPreferences
    private var isDarkModeEnabled = false

    private var skillId: String = ""
    private var skill: Skill? = null
    private var uid: String? = null
    private var currentUserEmail: String? = null
    private var currentUserCredits: Int = 0
    private var isOwner = false
    private var isAdmin = false
    private var hasPurchased = false
    private var purchaseInProgress = false

    // Views
    private lateinit var rootLayout: View
    private lateinit var headerBar: View
    private lateinit var btnBack: MaterialCardView
    private lateinit var ivBackIcon: ImageView
    private lateinit var tvHeaderTitle: TextView
    private lateinit var tvBalancePill: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var cardSkillOverview: MaterialCardView
    private lateinit var tvTypeBadge: TextView
    private lateinit var tvPriceBadge: TextView
    private lateinit var tvSkillTitle: TextView
    private lateinit var tvSkillMeta: TextView
    private lateinit var tvCreator: TextView
    private lateinit var dividerOverview: View
    private lateinit var tvDescriptionLabel: TextView
    private lateinit var tvDescription: TextView
    private lateinit var cardUnlockedContent: MaterialCardView
    private lateinit var tvUnlockedHeading: TextView
    private lateinit var tvUnlockedBody: TextView
    private lateinit var btnPrimaryAction: MaterialButton
    private lateinit var btnTradeSwap: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_skill_detail)

        skillId = intent.getStringExtra(EXTRA_SKILL_ID).orEmpty()
        if (skillId.isBlank()) {
            Toast.makeText(this, "Invalid skill", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        db = Firebase.firestore
        sharedPreferences = getSharedPreferences(SettingsActivity.PREFS_NAME, Context.MODE_PRIVATE)
        isDarkModeEnabled = sharedPreferences.getBoolean(SettingsActivity.KEY_DARK_MODE, false)

        bindViews()
        applyTheme(isDarkModeEnabled)
        loadSkill()
    }

    override fun onResume() {
        super.onResume()
        val storedDark = sharedPreferences.getBoolean(SettingsActivity.KEY_DARK_MODE, false)
        if (storedDark != isDarkModeEnabled) {
            isDarkModeEnabled = storedDark
            applyTheme(isDarkModeEnabled)
        }
        if (skill != null) {
            refreshAccessAndBalance()
        }
    }

    private fun bindViews() {
        rootLayout = findViewById(R.id.rootLayout)
        headerBar = findViewById(R.id.headerBar)
        btnBack = findViewById(R.id.btnBack)
        ivBackIcon = findViewById(R.id.ivBackIcon)
        tvHeaderTitle = findViewById(R.id.tvHeaderTitle)
        tvBalancePill = findViewById(R.id.tvBalancePill)
        progressBar = findViewById(R.id.progressBar)
        cardSkillOverview = findViewById(R.id.cardSkillOverview)
        tvTypeBadge = findViewById(R.id.tvTypeBadge)
        tvPriceBadge = findViewById(R.id.tvPriceBadge)
        tvSkillTitle = findViewById(R.id.tvSkillTitle)
        tvSkillMeta = findViewById(R.id.tvSkillMeta)
        tvCreator = findViewById(R.id.tvCreator)
        dividerOverview = findViewById(R.id.dividerOverview)
        tvDescriptionLabel = findViewById(R.id.tvDescriptionLabel)
        tvDescription = findViewById(R.id.tvDescription)
        cardUnlockedContent = findViewById(R.id.cardUnlockedContent)
        tvUnlockedHeading = findViewById(R.id.tvUnlockedHeading)
        tvUnlockedBody = findViewById(R.id.tvUnlockedBody)
        btnPrimaryAction = findViewById(R.id.btnPrimaryAction)
        btnTradeSwap = findViewById(R.id.btnTradeSwap)

        btnBack.setOnClickListener { finish() }
    }

    private fun applyTheme(isDark: Boolean) {
        val screenBg = if (isDark) Color.parseColor("#0F1B24") else Color.parseColor("#EAF1F5")
        val headerBg = if (isDark) Color.parseColor("#0B1620") else Color.parseColor("#1B3C53")
        val cardBg = if (isDark) Color.parseColor("#16232E") else Color.WHITE
        val cardStroke = if (isDark) Color.parseColor("#2A3B48") else Color.parseColor("#D2C1B6")
        val textPrimary = if (isDark) Color.parseColor("#F5F7F8") else Color.parseColor("#1B3C53")
        val textSecondary = if (isDark) Color.parseColor("#8FA6B8") else Color.parseColor("#456882")

        rootLayout.setBackgroundColor(screenBg)
        headerBar.setBackgroundColor(headerBg)
        btnBack.setCardBackgroundColor(if (isDark) Color.parseColor("#22323D") else Color.parseColor("#456882"))
        ivBackIcon.imageTintList = ColorStateList.valueOf(Color.parseColor("#F9F3EF"))
        tvHeaderTitle.setTextColor(Color.parseColor("#F9F3EF"))

        cardSkillOverview.setCardBackgroundColor(cardBg)
        cardSkillOverview.strokeColor = cardStroke
        cardUnlockedContent.setCardBackgroundColor(cardBg)
        cardUnlockedContent.strokeColor = cardStroke
        dividerOverview.setBackgroundColor(cardStroke)

        tvSkillTitle.setTextColor(textPrimary)
        tvSkillMeta.setTextColor(textSecondary)
        tvDescriptionLabel.setTextColor(textPrimary)
        tvDescription.setTextColor(textSecondary)
        tvUnlockedHeading.setTextColor(textPrimary)
        tvUnlockedBody.setTextColor(textSecondary)
        tvTypeBadge.backgroundTintList = ColorStateList.valueOf(
            if (isDark) Color.parseColor("#22323D") else Color.parseColor("#EAF1F5")
        )
        tvTypeBadge.setTextColor(textPrimary)

        btnTradeSwap.setTextColor(textPrimary)
        btnTradeSwap.strokeColor = ColorStateList.valueOf(cardStroke)

        val insets = WindowCompat.getInsetsController(window, window.decorView)
        insets.isAppearanceLightStatusBars = false
        insets.isAppearanceLightNavigationBars = !isDark
        window.statusBarColor = headerBg
        window.navigationBarColor = screenBg
    }

    private fun loadSkill() {
        progressBar.visibility = View.VISIBLE
        db.collection("skills").document(skillId).get()
            .addOnSuccessListener { doc ->
                progressBar.visibility = View.GONE
                val loaded = doc.toObject(Skill::class.java)?.apply { id = doc.id }
                if (loaded == null || !loaded.isActive || loaded.isDeleted) {
                    Toast.makeText(this, "Skill not available", Toast.LENGTH_SHORT).show()
                    finish()
                    return@addOnSuccessListener
                }
                if (loaded.skillType == Skill.TYPE_PLAYLIST) {
                    PlaylistActivity.start(this, loaded.id)
                    finish()
                    return@addOnSuccessListener
                }
                skill = loaded
                bindSkillInfo(loaded)
                refreshAccessAndBalance()
            }
            .addOnFailureListener { e ->
                progressBar.visibility = View.GONE
                Toast.makeText(this, "Failed to load skill: ${e.message}", Toast.LENGTH_SHORT).show()
                finish()
            }
    }

    private fun bindSkillInfo(s: Skill) {
        tvSkillTitle.text = s.title
        tvTypeBadge.text = if (s.skillType == Skill.TYPE_RESOURCE) {
            "${s.resourceTypeEnum.emoji} ${s.resourceTypeEnum.label}"
        } else {
            "🎬 Skill Video"
        }
        tvSkillMeta.text = listOfNotNull(
            s.category.takeIf { it.isNotBlank() },
            s.displayDuration.takeIf { it != "—" }
        ).joinToString(" · ")
        tvCreator.text = "By ${s.userName.ifBlank { s.userId }} ›"
        tvCreator.setOnClickListener {
            val intent = Intent(this, UserProfileActivity::class.java).apply {
                putExtra("userId", s.userId)
                putExtra("userName", s.userName)
            }
            startActivity(intent)
        }
        tvDescription.text = s.description.ifBlank { "No description provided." }
    }

    private fun refreshAccessAndBalance() {
        val s = skill ?: return
        val firebaseUser = FirebaseAuth.getInstance().currentUser
        if (firebaseUser == null) {
            uid = null
            currentUserEmail = null
            tvBalancePill.text = "Sign in"
            renderState(s)
            return
        }

        uid = firebaseUser.uid
        currentUserEmail = firebaseUser.email
        isOwner = s.isOwnedBy(currentUserEmail.orEmpty()) ||
                (s.creatorUid.isNotBlank() && s.creatorUid == uid)

        db.collection("users").document(firebaseUser.uid).get()
            .addOnSuccessListener { doc ->
                val userType = doc.getString("userType") ?: "standard"
                isAdmin = userType == "admin"
                if (doc.exists() && doc.contains("credits")) {
                    currentUserCredits = (doc.get("credits") as? Number)?.toInt() ?: 0
                    updateBalanceUi()
                    checkSkillOwnership(s, firebaseUser.uid)
                } else if (!currentUserEmail.isNullOrBlank()) {
                    db.collection("users").whereEqualTo("email", currentUserEmail).limit(1).get()
                        .addOnSuccessListener { emailSnap ->
                            val emailDoc = emailSnap.documents.firstOrNull()
                            currentUserCredits = (emailDoc?.get("credits") as? Number)?.toInt() ?: 0
                            updateBalanceUi()
                            checkSkillOwnership(s, firebaseUser.uid)
                        }
                        .addOnFailureListener { checkSkillOwnership(s, firebaseUser.uid) }
                } else {
                    checkSkillOwnership(s, firebaseUser.uid)
                }
            }
            .addOnFailureListener {
                checkSkillOwnership(s, firebaseUser.uid)
            }
    }

    private fun updateBalanceUi() {
        tvBalancePill.text = "🪙 $currentUserCredits"
        sharedPreferences.edit().putInt(Home.KEY_USER_POINTS, currentUserCredits).apply()
    }

    private fun checkSkillOwnership(s: Skill, resolvedUid: String) {
        if (isOwner || isAdmin || s.credits <= 0) {
            hasPurchased = false
            renderState(s)
            return
        }
        PlaylistManager.hasPurchasedSkill(resolvedUid, s.id) { purchased ->
            runOnUiThread {
                hasPurchased = purchased
                renderState(s)
            }
        }
    }

    private fun renderState(s: Skill) {
        val unlocked = isOwner || isAdmin || hasPurchased || s.credits <= 0

        tvPriceBadge.text = when {
            isOwner -> "✓ Your Upload"
            hasPurchased -> "✓ Unlocked"
            s.credits <= 0 -> "Free"
            else -> "${s.credits} credits"
        }
        tvPriceBadge.setTextColor(
            when {
                isOwner || hasPurchased || s.credits <= 0 -> Color.parseColor("#2E9E63")
                else -> Color.parseColor("#E58A2A")
            }
        )

        if (uid == null) {
            cardUnlockedContent.visibility = View.GONE
            btnTradeSwap.visibility = View.GONE
            btnPrimaryAction.text = "Log in to Access"
            btnPrimaryAction.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1B3C53"))
            btnPrimaryAction.setOnClickListener {
                startActivity(Intent(this, Login::class.java))
            }
            return
        }

        btnTradeSwap.visibility = if (isOwner) View.GONE else View.VISIBLE
        btnTradeSwap.setOnClickListener {
            TradeRequestActivity.start(
                context = this,
                requestedResourceId = s.id,
                requestedResourceTitle = s.title,
                requestedResourceType = if (s.skillType == Skill.TYPE_RESOURCE) s.resourceTypeEnum else TradeResourceType.VIDEO,
                receiverId = s.userId,
                receiverName = s.userName
            )
        }

        if (unlocked) {
            showUnlockedDetails(s)
            btnPrimaryAction.isEnabled = true
            btnPrimaryAction.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#2E9E63"))
            when {
                !s.videoUrl.isNullOrBlank() -> {
                    btnPrimaryAction.text = "▶ Watch Skill Video"
                    btnPrimaryAction.setOnClickListener { openVideoPlayer(s) }
                }
                s.hasAttachedFile -> {
                    btnPrimaryAction.text = "📄 Open Attached Resource"
                    btnPrimaryAction.setOnClickListener { openExternalUrl(s.resourceUrl!!) }
                }
                s.isTextNotes -> {
                    btnPrimaryAction.text = "✓ Notes Unlocked Below"
                    btnPrimaryAction.isEnabled = false
                }
                else -> {
                    btnPrimaryAction.text = "✓ Access Granted"
                    btnPrimaryAction.isEnabled = false
                }
            }
        } else {
            cardUnlockedContent.visibility = View.GONE
            btnPrimaryAction.isEnabled = true
            if (currentUserCredits >= s.credits) {
                btnPrimaryAction.text = "🔓 Purchase for ${s.credits} Credits"
                btnPrimaryAction.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1B3C53"))
                btnPrimaryAction.setOnClickListener { showPurchaseConfirmation(s) }
            } else {
                btnPrimaryAction.text = "Not enough credits (Need ${s.credits}) — Buy Credits"
                btnPrimaryAction.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#456882"))
                btnPrimaryAction.setOnClickListener {
                    startActivity(Intent(this, CreditStoreActivity::class.java))
                }
            }
        }
    }

    private fun showUnlockedDetails(s: Skill) {
        val body = buildString {
            if (s.isTextNotes) {
                append(s.textContent)
            } else if (s.hasAttachedFile) {
                append("Attached file ready (${s.displayFileSize}). Tap below to open or download.")
            } else if (s.isLiveSession) {
                append("Platform: ${s.liveSessionPlatform ?: "TBD"} (${s.liveSessionMode ?: "online"})\n")
                if (!s.liveSessionMeetingLink.isNullOrBlank()) append("Link: ${s.liveSessionMeetingLink}\n")
                if (!s.liveSessionLocation.isNullOrBlank()) append("Location: ${s.liveSessionLocation}")
            }
        }.trim()

        if (body.isNotEmpty()) {
            cardUnlockedContent.visibility = View.VISIBLE
            tvUnlockedHeading.text = if (s.isTextNotes) "Notes Content" else "Resource Content"
            tvUnlockedBody.text = body
        } else {
            cardUnlockedContent.visibility = View.GONE
        }
    }

    private fun showPurchaseConfirmation(s: Skill) {
        if (purchaseInProgress) return
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(20))
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(if (isDarkModeEnabled) Color.parseColor("#16232E") else Color.WHITE)
            }
        }
        val textPrimary = if (isDarkModeEnabled) Color.parseColor("#F5F7F8") else Color.parseColor("#1B3C53")
        val textSecondary = if (isDarkModeEnabled) Color.parseColor("#8FA6B8") else Color.parseColor("#456882")

        root.addView(TextView(this).apply {
            text = "🔓"
            textSize = 30f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        })
        root.addView(TextView(this).apply {
            text = "Purchase \"${s.title}\"?"
            setTextColor(textPrimary)
            textSize = 17f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
        })
        root.addView(TextView(this).apply {
            text = "This will deduct ${s.credits} credits from your balance and credit ${s.credits} credits to ${s.userName.ifBlank { s.userId }}.\n\nYour balance: $currentUserCredits credits"
            setTextColor(textSecondary)
            textSize = 13f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(18)
            }
        })

        val dialog = AlertDialog.Builder(this).setView(root).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val buttonRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnCancel = TextView(this).apply {
            text = "Cancel"
            setTextColor(textPrimary)
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(if (isDarkModeEnabled) Color.parseColor("#2A3B48") else Color.parseColor("#EAF1F5"))
            }
            setOnClickListener { dialog.dismiss() }
        }
        val btnConfirm = TextView(this).apply {
            text = "Purchase (${s.credits})"
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#2E9E63"))
            }
            setOnClickListener {
                dialog.dismiss()
                performSkillPurchase(s)
            }
        }
        buttonRow.addView(btnCancel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        buttonRow.addView(btnConfirm, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(buttonRow)
        dialog.show()
    }

    private fun performSkillPurchase(s: Skill) {
        val resolvedUid = uid ?: return
        purchaseInProgress = true
        btnPrimaryAction.isEnabled = false
        btnPrimaryAction.text = "Processing..."

        PlaylistManager.purchaseSkill(
            uid = resolvedUid,
            skillId = s.id,
            price = s.credits,
            skillTitle = s.title,
            onSuccess = {
                runOnUiThread {
                    purchaseInProgress = false
                    hasPurchased = true
                    currentUserCredits = (currentUserCredits - s.credits).coerceAtLeast(0)
                    updateBalanceUi()
                    renderState(s)
                    Toast.makeText(
                        this,
                        "Skill unlocked! ${s.credits} credits transferred to ${s.userName.ifBlank { s.userId }}.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            },
            onFailure = { e ->
                runOnUiThread {
                    purchaseInProgress = false
                    renderState(s)
                    Toast.makeText(this, "Purchase failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        )
    }

    private fun openVideoPlayer(s: Skill) {
        val intent = Intent(this, VideoPlayerActivity::class.java).apply {
            putExtra("videoUrl", s.videoUrl)
            putExtra("skillId", s.id)
            putExtra("skillTitle", s.title)
            putExtra("skillCategory", s.category)
            putExtra("skillUserId", s.userId)
            putExtra("skillUserName", s.userName)
            putExtra("skillCredits", s.credits)
            putExtra("skillDescription", s.description)
        }
        startActivity(intent)
    }

    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "Cannot open file: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
