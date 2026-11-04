package com.example.sgp

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestore
import io.github.jan.supabase.storage.storage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.UUID

class EditSkillActivity : BaseActivity() {

    companion object {
        const val EXTRA_SKILL_ID = "extra_skill_id"
        private const val TAG = "EditSkillActivity"
        private const val MAX_FILE_SIZE_BYTES = 25L * 1024 * 1024   // 25 MB
        private const val STORAGE_BUCKET = "media"

        fun createIntent(context: Context, skillId: String): Intent {
            return Intent(context, EditSkillActivity::class.java).apply {
                putExtra(EXTRA_SKILL_ID, skillId)
            }
        }
    }

    private lateinit var db: FirebaseFirestore
    private lateinit var sharedPreferences: SharedPreferences

    private var skillId: String = ""
    private var currentSkill: Skill? = null
    private var currentUserEmail: String = ""

    // Views
    private lateinit var toolbar: MaterialToolbar
    private lateinit var etTitle: TextInputEditText
    private lateinit var actvCategory: MaterialAutoCompleteTextView
    private lateinit var etDescription: TextInputEditText
    private lateinit var etDuration: TextInputEditText
    private lateinit var etCredits: TextInputEditText

    private lateinit var cardTextNotes: MaterialCardView
    private lateinit var etTextContent: TextInputEditText

    private lateinit var cardFilePicker: MaterialCardView
    private lateinit var tvMediaHeader: TextView
    private lateinit var tvCurrentFile: TextView
    private lateinit var tvNewFileName: TextView
    private lateinit var btnPickFile: MaterialButton
    private lateinit var btnClearFile: ImageButton

    private lateinit var progressBar: ProgressBar
    private lateinit var btnSave: MaterialButton

    // Picked replacement file
    private var replacementUri: Uri? = null
    private var replacementFileName: String = ""
    private var replacementFileSize: Long = 0L
    private var replacementFileMime: String = ""

    private val categories = listOf(
        "Technology",
        "Arts",
        "Sports",
        "Home",
        "Education",
        "Lifestyle",
        "Other"
    )

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri -> uri?.let { handleFilePicked(it) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_edit_skill)

        db = Firebase.firestore
        sharedPreferences = getSharedPreferences("SkillSwapPrefs", MODE_PRIVATE)
        currentUserEmail = FirebaseAuth.getInstance().currentUser?.email
            ?: sharedPreferences.getString("user_email", "")
            ?: ""

        skillId = intent.getStringExtra(EXTRA_SKILL_ID).orEmpty()
        if (skillId.isBlank() || currentUserEmail.isBlank()) {
            Toast.makeText(this, "Missing resource or user information", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        bindViews()
        setupCategoryDropdown()
        setupListeners()
        loadSkillData()
    }

    private fun bindViews() {
        toolbar = findViewById(R.id.toolbar)
        toolbar.setNavigationOnClickListener { finish() }

        etTitle = findViewById(R.id.etTitle)
        actvCategory = findViewById(R.id.actvCategory)
        etDescription = findViewById(R.id.etDescription)
        etDuration = findViewById(R.id.etDuration)
        etCredits = findViewById(R.id.etCredits)

        cardTextNotes = findViewById(R.id.cardTextNotes)
        etTextContent = findViewById(R.id.etTextContent)

        cardFilePicker = findViewById(R.id.cardFilePicker)
        tvMediaHeader = findViewById(R.id.tvMediaHeader)
        tvCurrentFile = findViewById(R.id.tvCurrentFile)
        tvNewFileName = findViewById(R.id.tvNewFileName)
        btnPickFile = findViewById(R.id.btnPickFile)
        btnClearFile = findViewById(R.id.btnClearFile)

        progressBar = findViewById(R.id.progressBar)
        btnSave = findViewById(R.id.btnSave)
    }

    private fun setupCategoryDropdown() {
        val adapter = ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, categories)
        actvCategory.setAdapter(adapter)
    }

    private fun setupListeners() {
        btnPickFile.setOnClickListener {
            val mimeType = if (currentSkill?.isVideoCentric == true || currentSkill?.resourceType == "VIDEO") {
                "video/*"
            } else {
                "*/*"
            }
            filePickerLauncher.launch(mimeType)
        }

        btnClearFile.setOnClickListener {
            clearReplacementFile()
        }

        btnSave.setOnClickListener {
            saveChanges()
        }
    }

    private fun loadSkillData() {
        setLoading(true)
        lifecycleScope.launch {
            try {
                val doc = db.collection("skills").document(skillId).get().await()
                if (!doc.exists()) {
                    Toast.makeText(this@EditSkillActivity, "Resource not found", Toast.LENGTH_SHORT).show()
                    finish()
                    return@launch
                }

                val skill = doc.toObject(Skill::class.java)
                if (skill == null) {
                    Toast.makeText(this@EditSkillActivity, "Failed to parse resource", Toast.LENGTH_SHORT).show()
                    finish()
                    return@launch
                }
                skill.id = doc.id
                currentSkill = skill

                // Ownership check
                if (!skill.isOwnedBy(currentUserEmail)) {
                    Toast.makeText(this@EditSkillActivity, "Unauthorized: You do not own this resource", Toast.LENGTH_LONG).show()
                    finish()
                    return@launch
                }

                populateUI(skill)
            } catch (e: Exception) {
                Log.e(TAG, "Error loading skill", e)
                Toast.makeText(this@EditSkillActivity, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                finish()
            } finally {
                setLoading(false)
            }
        }
    }

    private fun populateUI(skill: Skill) {
        etTitle.setText(skill.title)
        actvCategory.setText(skill.category, false)
        etDescription.setText(skill.description)
        etDuration.setText(if (skill.duration.isNotBlank()) skill.duration else skill.totalDuration.orEmpty())
        etCredits.setText(skill.credits.toString())

        // Show/hide Notes content card
        if (skill.resourceType == "NOTES" || !skill.textContent.isNullOrBlank()) {
            cardTextNotes.visibility = View.VISIBLE
            etTextContent.setText(skill.textContent.orEmpty())
        } else {
            cardTextNotes.visibility = View.GONE
        }

        // Current media display
        val currentMediaUrl = skill.resourceUrl ?: skill.videoUrl
        if (!currentMediaUrl.isNullOrBlank()) {
            val fileName = currentMediaUrl.substringAfterLast('/').substringBefore('?')
            tvCurrentFile.text = "Current: $fileName"
        } else {
            tvCurrentFile.text = "No file currently attached"
        }
    }

    private fun handleFilePicked(uri: Uri) {
        val (name, size) = queryFileInfo(uri)
        if (size > MAX_FILE_SIZE_BYTES) {
            Toast.makeText(this, "File too large (max 25 MB)", Toast.LENGTH_LONG).show()
            return
        }

        replacementUri = uri
        replacementFileName = name
        replacementFileSize = size
        replacementFileMime = contentResolver.getType(uri).orEmpty()

        tvNewFileName.text = "Replacement: $name (${formatSize(size)})"
        tvNewFileName.visibility = View.VISIBLE
        btnClearFile.visibility = View.VISIBLE
    }

    private fun clearReplacementFile() {
        replacementUri = null
        replacementFileName = ""
        replacementFileSize = 0L
        replacementFileMime = ""
        tvNewFileName.visibility = View.GONE
        btnClearFile.visibility = View.GONE
    }

    private fun saveChanges() {
        val title = etTitle.text?.toString()?.trim().orEmpty()
        val category = actvCategory.text?.toString()?.trim().orEmpty()
        val description = etDescription.text?.toString()?.trim().orEmpty()
        val duration = etDuration.text?.toString()?.trim().orEmpty()
        val credits = etCredits.text?.toString()?.trim()?.toIntOrNull() ?: 0
        val textContent = etTextContent.text?.toString()?.trim()

        val validation = SkillManager.validateSkillInput(title, description, category, credits)
        if (validation.isFailure) {
            Toast.makeText(this, validation.exceptionOrNull()?.message, Toast.LENGTH_SHORT).show()
            return
        }

        setLoading(true)

        lifecycleScope.launch {
            try {
                var newMediaUrl: String? = null
                var newSize: Long? = null
                var newMime: String? = null

                if (replacementUri != null) {
                    newMediaUrl = uploadFileToSupabase(replacementUri!!, replacementFileName)
                    if (newMediaUrl == null) {
                        setLoading(false)
                        Toast.makeText(this@EditSkillActivity, "Failed to upload replacement file", Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    newSize = replacementFileSize
                    newMime = replacementFileMime
                }

                val skill = currentSkill
                val isVideo = skill?.isVideoCentric == true || skill?.resourceType == "VIDEO"

                val result = SkillManager.updateSkill(
                    skillId = skillId,
                    userEmail = currentUserEmail,
                    title = title,
                    description = description,
                    category = category,
                    duration = duration,
                    credits = credits,
                    newResourceUrl = if (!isVideo && newMediaUrl != null) newMediaUrl else null,
                    newFileSize = newSize,
                    newMimeType = newMime,
                    newTextContent = if (skill?.resourceType == "NOTES") textContent else null,
                    newVideoUrl = if (isVideo && newMediaUrl != null) newMediaUrl else null
                )

                if (result.isSuccess) {
                    Toast.makeText(this@EditSkillActivity, "Resource updated successfully", Toast.LENGTH_SHORT).show()
                    setResult(RESULT_OK)
                    finish()
                } else {
                    Toast.makeText(
                        this@EditSkillActivity,
                        "Failed to update: ${result.exceptionOrNull()?.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            } catch (e: Exception) {
                Log.e(TAG, "Save failed", e)
                Toast.makeText(this@EditSkillActivity, "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
            } finally {
                setLoading(false)
            }
        }
    }

    private suspend fun uploadFileToSupabase(uri: Uri, originalName: String): String? =
        withContext(Dispatchers.IO) {
            try {
                val bucket = SupabaseClient.client.storage.from(STORAGE_BUCKET)
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@withContext null

                if (bytes.size > MAX_FILE_SIZE_BYTES) return@withContext null

                val ext = originalName.substringAfterLast('.', "")
                val safeExt = if (ext.isNotBlank()) ".$ext" else ""
                val path = "resources/${UUID.randomUUID()}$safeExt"

                bucket.upload(path = path, data = bytes) { upsert = true }

                "https://ghrxltlstncjcizyyqfo.supabase.co/storage/v1/object/public/$STORAGE_BUCKET/$path"
            } catch (e: Exception) {
                Log.e(TAG, "Supabase replacement upload failed", e)
                null
            }
        }

    private fun queryFileInfo(uri: Uri): Pair<String, Long> {
        var name = "resource_file"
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

    private fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> "0 B"
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    }

    private fun setLoading(loading: Boolean) {
        progressBar.visibility = if (loading) View.VISIBLE else View.GONE
        btnSave.isEnabled = !loading
    }
}
