package com.example.sgp

import android.content.Intent
import android.os.Bundle
import android.os.CountDownTimer
import android.util.Log
import android.util.Patterns
import android.view.View
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.example.sgp.api.AuthRepository
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInClient
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputLayout
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.Firebase
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestore
import com.onesignal.OneSignal
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class Login : BaseActivity() {

    companion object {
        private const val TAG = "LoginDebug"
    }

    private lateinit var auth: FirebaseAuth
    private lateinit var db: FirebaseFirestore
    private lateinit var progressBar: ProgressBar
    private lateinit var googleSignInClient: GoogleSignInClient

    private var cardLockTimer: View? = null
    private var tvLockTimer: TextView? = null
    private var lockCountDownTimer: CountDownTimer? = null

    private val googleLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val data = result.data
                val task = GoogleSignIn.getSignedInAccountFromIntent(data)
                try {
                    val account = task.getResult(ApiException::class.java)
                    val idToken = account?.idToken

                    if (idToken == null) {
                        Log.e(
                            TAG,
                            "Google idToken is null — check default_web_client_id / SHA-1 config"
                        )
                        Toast.makeText(
                            this,
                            "Google sign-in failed: no ID token returned",
                            Toast.LENGTH_LONG
                        ).show()
                        return@registerForActivityResult
                    }

                    Log.d(TAG, "Google idToken received, length=${idToken.length}")
                    firebaseAuthWithGoogle(idToken)
                } catch (e: ApiException) {
                    Log.e(TAG, "Google sign-in ApiException code=${e.statusCode}", e)
                    Toast.makeText(
                        this,
                        "Google sign‑in failed (code ${e.statusCode}): ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                } catch (e: Exception) {
                    Log.e(TAG, "Google sign-in unexpected exception", e)
                    Toast.makeText(this, "Google sign‑in failed: ${e.message}", Toast.LENGTH_LONG)
                        .show()
                }
            } else {
                val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
                val code = (task.exception as? ApiException)?.statusCode
                Log.e(TAG, "Google sign-in not OK, resultCode=${result.resultCode}, apiCode=$code")
                if (result.resultCode != RESULT_CANCELED || code != null) {
                    Toast.makeText(this, "Google sign-in failed (code $code)", Toast.LENGTH_LONG)
                        .show()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        auth = FirebaseAuth.getInstance()
        db = Firebase.firestore
        progressBar = findViewById(R.id.progressBar)

        cardLockTimer = findViewById(R.id.cardLockTimer)
        tvLockTimer = findViewById(R.id.tvLockTimer)

        Log.d(TAG, "onCreate: Firebase project=${auth.app.options.projectId}, currentUser=${auth.currentUser?.uid}")

        val gso = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(getString(R.string.default_web_client_id))
            .requestEmail()
            .build()
        googleSignInClient = GoogleSignIn.getClient(this, gso)

        if (auth.currentUser != null) {
            Log.d(TAG, "Auto-login: currentUser already set, uid=${auth.currentUser?.uid}")
            startActivity(Intent(this, Home::class.java))
            finish()
            return
        }

        val btnLanguageSelector = findViewById<View>(R.id.btnLanguageSelector)
        val tvCurrentLanguage = findViewById<TextView>(R.id.tvCurrentLanguage)

        tvCurrentLanguage?.text = LocaleHelper.getLanguageDisplayName(this)

        btnLanguageSelector?.setOnClickListener {
            LocaleHelper.showLanguageDialog(this) {
                tvCurrentLanguage?.text = LocaleHelper.getLanguageDisplayName(this)
            }
        }

        if (!LocaleHelper.isLanguagePrompted(this)) {
            LocaleHelper.showLanguageDialog(this, cancelable = true) {
                tvCurrentLanguage?.text = LocaleHelper.getLanguageDisplayName(this)
            }
        }

        initializeViews()
        requestNotificationPermission()
    }

    /**
     * Asks for the Android 13+ push permission on first open — but ONLY if the
     * user hasn't turned push off in Settings.
     */
    private fun requestNotificationPermission() {
        val prefs = getSharedPreferences(SettingsActivity.PREFS_NAME, MODE_PRIVATE)
        val pushEnabled = prefs.getBoolean(SettingsActivity.KEY_PUSH_NOTIFICATIONS, true)
        if (!pushEnabled) return

        lifecycleScope.launch {
            OneSignal.Notifications.requestPermission(true)
        }
    }

    private fun initializeViews() {
        val btnLogin = findViewById<Button>(R.id.btnLogin)
        val tvCreateAccount = findViewById<TextView>(R.id.tvCreateAccount)
        val tvForgotPassword = findViewById<TextView>(R.id.tvForgotPassword)
        val btnGoogleSignIn = findViewById<Button>(R.id.btnGoogleLogin)

        val emailInput = findViewById<TextInputLayout>(R.id.email)
        val passwordInput = findViewById<TextInputLayout>(R.id.password)

        btnLogin.setOnClickListener {
            val email = emailInput.editText?.text.toString().trim().lowercase()
            val password = passwordInput.editText?.text.toString()

            Log.d(TAG, "Login button clicked, email='$email', passwordLength=${password.length}")

            if (validateForm(email, password)) {
                loginUser(email, password)
            } else {
                Log.d(TAG, "Form validation failed")
            }
        }

        tvCreateAccount.setOnClickListener {
            startActivity(Intent(this, Createaccount::class.java))
        }

        tvForgotPassword.setOnClickListener {
            val email = emailInput.editText?.text.toString().trim().lowercase()
            startActivity(Intent(this, ForgotPasswordEmailActivity::class.java).apply {
                if (email.isNotBlank()) putExtra("email", email)
            })
        }

        btnGoogleSignIn.setOnClickListener {
            signInWithGoogle()
        }
    }

    private fun signInWithGoogle() {
        googleSignInClient.signOut().addOnCompleteListener {
            googleLauncher.launch(googleSignInClient.signInIntent)
        }
    }

    private fun validateForm(email: String, password: String): Boolean {
        var isValid = true

        val emailLayout = findViewById<TextInputLayout>(R.id.email)
        val passwordLayout = findViewById<TextInputLayout>(R.id.password)

        emailLayout.error = null
        passwordLayout.error = null

        if (email.isEmpty() || !Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            emailLayout.error = "Enter a valid email"
            isValid = false
        }

        if (password.isEmpty()) {
            passwordLayout.error = "Password required"
            isValid = false
        }

        return isValid
    }

    private fun loginUser(email: String, password: String) {
        showLoading(true)
        Log.d(TAG, "loginUser: verifying Firestore profile first for '$email'")

        lifecycleScope.launch {
            // ═══ FIX ═══
            // 1. Verify the account actually exists in Firestore BEFORE we touch
            //    Supabase or the Firebase Auth mirror. Without this, any random
            //    email/password pair would flow into createFirebaseUserForSupabase()
            //    → loadUserAndNavigateByEmail() → createFirestoreProfileForUser()
            //    and the app would silently "sign up" the user with 100 credits.
            val existingProfile = try {
                db.collection("users")
                    .whereEqualTo("email", email)
                    .limit(1)
                    .get()
                    .await()
                    .documents
                    .firstOrNull()
            } catch (e: Exception) {
                showLoading(false)
                Log.e(TAG, "Pre-login Firestore lookup failed", e)
                showError("Error checking account: ${e.message}")
                return@launch
            }

            if (existingProfile == null) {
                showLoading(false)
                hideLockTimer()
                Log.e(TAG, "No Firestore profile for '$email' — rejecting login")
                Snackbar.make(
                    findViewById(android.R.id.content),
                    "No account found for this email. Please create an account.",
                    Snackbar.LENGTH_LONG
                ).show()
                Toast.makeText(
                    this@Login,
                    "Redirecting to sign up…",
                    Toast.LENGTH_SHORT
                ).show()
                startActivity(Intent(this@Login, Createaccount::class.java).apply {
                    putExtra("email", email)
                })
                return@launch
            }

            // 2. Profile confirmed — verify credentials with Supabase.
            val result = AuthRepository.loginWithPassword(email, password)

            if (result.success) {
                Log.d(TAG, "AuthRepository.loginWithPassword SUCCESS for '${result.email}'")
                hideLockTimer()
                createFirebaseUserForSupabase(email, password)
            } else {
                showLoading(false)
                Log.e(TAG, "AuthRepository.loginWithPassword FAILED: locked=${result.isLocked}, " +
                        "secondsRemaining=${result.secondsRemaining}, attemptsRemaining=${result.attemptsRemaining}, " +
                        "message=${result.message}")
                showError(result.message)

                if (result.isLocked && result.secondsRemaining > 0) {
                    startLockCountdown(result.secondsRemaining.toLong())
                } else {
                    hideLockTimer()
                }
            }
        }
    }

    private fun startLockCountdown(totalSeconds: Long) {
        if (totalSeconds <= 0) {
            hideLockTimer()
            return
        }

        lockCountDownTimer?.cancel()

        val btnLogin = findViewById<Button>(R.id.btnLogin)
        btnLogin.isEnabled = false
        cardLockTimer?.visibility = View.VISIBLE

        lockCountDownTimer = object : CountDownTimer(totalSeconds * 1000, 1000) {
            override fun onTick(millisUntilFinished: Long) {
                tvLockTimer?.text = "Account locked. Try again in ${formatDuration(millisUntilFinished / 1000)}"
            }

            override fun onFinish() {
                cardLockTimer?.visibility = View.GONE
                btnLogin.isEnabled = true
                Toast.makeText(this@Login, "Lock expired. You can try logging in again.", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    private fun hideLockTimer() {
        lockCountDownTimer?.cancel()
        lockCountDownTimer = null
        cardLockTimer?.visibility = View.GONE
        findViewById<Button>(R.id.btnLogin).isEnabled = true
    }

    private fun formatDuration(totalSeconds: Long): String {
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format("%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }

    private fun createFirebaseUserForSupabase(email: String, password: String) {
        Log.d(TAG, "createFirebaseUserForSupabase: creating Firebase user for $email")

        auth.signInWithEmailAndPassword(email, password)
            .addOnSuccessListener { authResult ->
                Log.d(TAG, "Firebase signIn successful for $email, uid=${authResult.user?.uid}")
                loadUserAndNavigateByEmail(email, authResult.user?.uid)
            }
            .addOnFailureListener { signInError ->
                Log.d(TAG, "Firebase signIn failed: ${signInError.message}, trying to create new user")

                auth.createUserWithEmailAndPassword(email, password)
                    .addOnSuccessListener { createResult ->
                        Log.d(TAG, "✅ Firebase user CREATED for $email, uid=${createResult.user?.uid}")
                        loadUserAndNavigateByEmail(email, createResult.user?.uid)
                    }
                    .addOnFailureListener { createError ->
                        showLoading(false)
                        Log.e(TAG, "❌ Failed to create Firebase user: ${createError.message}")

                        Toast.makeText(
                            this,
                            "Login successful, but some features may be limited",
                            Toast.LENGTH_LONG
                        ).show()
                        loadUserAndNavigateByEmail(email, null)
                    }
            }
    }

    private fun loadUserAndNavigateByEmail(email: String, firebaseUid: String? = null) {
        Log.d(TAG, "loadUserAndNavigateByEmail: querying users where email == $email")

        db.collection("users")
            .whereEqualTo("email", email)
            .limit(1)
            .get()
            .addOnSuccessListener { snapshot ->
                showLoading(false)
                val doc = snapshot.documents.firstOrNull()
                Log.d(TAG, "Firestore email lookup: found=${doc != null}, id=${doc?.id}")

                if (doc != null) {
                    val userData = doc.toObject(Users::class.java)
                    if (userData != null) {
                        if (firebaseUid != null && doc.id != firebaseUid) {
                            db.collection("users").document(doc.id)
                                .update("firebaseUid", firebaseUid)
                                .addOnSuccessListener {
                                    Log.d(TAG, "✅ Updated user document with firebaseUid: $firebaseUid")
                                }
                                .addOnFailureListener { e ->
                                    Log.e(TAG, "Failed to update firebaseUid: ${e.message}")
                                }
                        }

                        saveUserDataAndNavigate(userData)
                    } else {
                        Log.e(TAG, "Failed to parse user data")
                        auth.signOut()
                        try { googleSignInClient.signOut() } catch (_: Exception) {}
                        showError("Failed to parse user data")
                    }
                } else {
                    // ═══ FIX ═══
                    // Defense-in-depth: even though loginUser() pre-checked
                    // Firestore, this catches the Google sign-in path for
                    // unregistered emails and any race where the profile was
                    // removed between the two queries. Previously this branch
                    // auto-created a profile with 100 credits, which is what
                    // let arbitrary emails become "logged in" without going
                    // through Createaccount.
                    Log.e(TAG, "No Firestore profile for email=$email — rejecting (login requires existing account)")
                    auth.signOut()
                    try { googleSignInClient.signOut() } catch (_: Exception) {}

                    Snackbar.make(
                        findViewById(android.R.id.content),
                        "No account found for this email. Please create an account.",
                        Snackbar.LENGTH_LONG
                    ).show()

                    startActivity(Intent(this@Login, Createaccount::class.java).apply {
                        putExtra("email", email)
                    })
                    finish()
                }
            }
            .addOnFailureListener { e ->
                showLoading(false)
                Log.e(TAG, "Firestore lookup failed: ${e.message}", e)
                auth.signOut()
                showError("Error fetching user data: ${e.message}")
            }
    }

    /**
     * Kept for backwards-compat. Not called from the login flow anymore —
     * creating a `users/{uid}` document is now exclusively the job of the
     * sign-up screen (Createaccount). Auto-creating profiles during login is
     * what allowed brand-new emails to log in without registering.
     */
    @Suppress("unused")
    private fun createFirestoreProfileForUser(email: String, firebaseUid: String? = null) {
        val userDocId = firebaseUid ?: email.replace(".", "_").replace("@", "_at_")

        val userData = hashMapOf(
            "email" to email,
            "name" to email.split("@")[0],
            "userType" to "standard",
            "credits" to 100,
            "location" to "",
            "createdAt" to System.currentTimeMillis(),
            "lastLogin" to System.currentTimeMillis(),
            "authProvider" to "supabase",
            "firebaseUid" to firebaseUid
        )

        db.collection("users")
            .document(userDocId)
            .set(userData)
            .addOnSuccessListener {
                Log.d(TAG, "✅ Firestore profile created with ID: $userDocId")

                val users = Users().apply {
                    this.email = email
                    this.name = email.split("@")[0]
                    this.userType = "standard"
                    this.credits = 100
                    this.location = ""
                }
                saveUserDataAndNavigate(users)
            }
            .addOnFailureListener { e ->
                showLoading(false)
                Log.e(TAG, "❌ Failed to create Firestore profile: ${e.message}", e)
                showError("Failed to create user profile: ${e.message}")
            }
    }

    private fun saveUserDataAndNavigate(userData: Users) {
        val userLang = userData.language
        if (userLang.isNotBlank()) {
            val standardLang = LocaleHelper.normalizeLanguageKey(userLang)
            LocaleHelper.saveLanguage(this, standardLang)
        }

        val prefs = getSharedPreferences(SettingsActivity.PREFS_NAME, MODE_PRIVATE)
        prefs.edit()
            .putString("user_name", userData.name)
            .putString("user_email", userData.email)
            .putString("user_location", userData.location)
            .putString("user_type", userData.userType)
            .apply()

        // Always link email so OneSignal knows the user identity
        OneSignal.login(userData.email)

        // Respect the saved push preference
        val pushEnabled = prefs.getBoolean(SettingsActivity.KEY_PUSH_NOTIFICATIONS, true)
        if (pushEnabled) {
            OneSignal.User.pushSubscription.optIn()
            lifecycleScope.launch {
                OneSignal.Notifications.requestPermission(true)
            }
        } else {
            OneSignal.User.pushSubscription.optOut()
        }

        Toast.makeText(this@Login, "Login successful", Toast.LENGTH_SHORT).show()

        val intent = if (userData.userType == "admin") {
            Intent(this@Login, AdminDashboardActivity::class.java)
        } else {
            Intent(this@Login, Home::class.java)
        }
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }

    private fun loadUserAndNavigate(uid: String, isGoogle: Boolean = false) {
        Log.d(TAG, "loadUserAndNavigate: querying users/$uid (isGoogle=$isGoogle)")
        db.collection("users").document(uid).get()
            .addOnSuccessListener { doc ->
                showLoading(false)
                Log.d(TAG, "Firestore lookup success: exists=${doc.exists()}, id=${doc.id}")
                val userData = doc.toObject(Users::class.java)

                if (userData != null) {
                    saveUserDataAndNavigate(userData)
                } else if (isGoogle) {
                    Log.e(TAG, "No Firestore profile for Google user uid=$uid")
                    auth.signOut()
                    googleSignInClient.signOut()
                    Toast.makeText(this@Login, "No account found for this Google user. Please create an account.", Toast.LENGTH_LONG).show()
                    startActivity(Intent(this@Login, Createaccount::class.java))
                    finish()
                } else {
                    Log.e(TAG, "No usable Firestore profile for uid=$uid")
                    auth.signOut()
                    showError("Profile not found. Please contact support.")
                }
            }
            .addOnFailureListener { e ->
                showLoading(false)
                Log.e(TAG, "Firestore lookup FAILED for uid=$uid: ${e.message}", e)
                showError("Error fetching user data: ${e.message}")
            }
    }

    private fun firebaseAuthWithGoogle(idToken: String) {
        showLoading(true)
        val credential = GoogleAuthProvider.getCredential(idToken, null)
        auth.signInWithCredential(credential).addOnCompleteListener { task ->
            val user = auth.currentUser
            val email = user?.email?.lowercase()
            if (task.isSuccessful && user != null && email != null) {
                loadUserAndNavigateByEmail(email, user.uid)
            } else {
                showLoading(false)
                showError("Google sign-in failed: ${task.exception?.message}")
            }
        }
    }

    private fun showError(message: String) {
        Log.e(TAG, "showError: $message")
        Snackbar.make(findViewById(android.R.id.content), message, Snackbar.LENGTH_LONG).show()
    }

    private fun showLoading(show: Boolean) {
        progressBar.visibility = if (show) View.VISIBLE else View.GONE
        findViewById<Button>(R.id.btnLogin).isEnabled = !show
    }

    override fun onDestroy() {
        super.onDestroy()
        lockCountDownTimer?.cancel()
    }
}