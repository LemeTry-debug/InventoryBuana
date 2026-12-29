package com.thelight.inventorybuanaapp

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.work.*
import com.bumptech.glide.Glide
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.thelight.inventorybuanaapp.databinding.ActivityEditProfileBinding
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.IOException
import java.util.*
import java.util.concurrent.TimeUnit

class EditProfileActivity : BaseActivity() {

    private lateinit var binding: ActivityEditProfileBinding
    private val db = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()

    private var initialName: String = ""
    private var initialPhone: String = ""
    private var initialImageUrl: String = ""
    private var currentImageUrl: String = ""
    
    private var selectedImageUri: Uri? = null
    private var cameraBitmap: Bitmap? = null
    private var isDeletingPhoto: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityEditProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Hide Save button initially
        binding.btnSimpan.visibility = View.INVISIBLE
        requireEffectiveRole { role ->
            binding.tvUserRole.text = role.displayName
        }

        loadUserData()

        binding.btnCancel.setOnClickListener { finish() }
        
        binding.btnSimpan.setOnClickListener { 
            saveProfile() 
        }

        binding.layoutProfilePicture.setOnClickListener {
            showImagePickerDialog()
        }

        setupChangeDetection()
    }

    private fun loadUserData() {
        val rawEmail = auth.currentUser?.email
        if (rawEmail != null) {
            val email = rawEmail.trim().lowercase(Locale.ROOT)
            binding.etUserEmail.setText(rawEmail)
            db.collection("users").document(email).get()
                .addOnSuccessListener { document ->
                    if (document.exists()) {
                        initialName = document.getString("nama") ?: ""
                        initialPhone = document.getString("phone") ?: ""
                        initialImageUrl = document.getString("profile_url") ?: ""
                        currentImageUrl = initialImageUrl
                        
                        binding.etUserName.setText(initialName)
                        binding.etUserPhone.setText(initialPhone)
                        loadProfileImage(initialImageUrl)
                    }
                }
                .addOnFailureListener {
                    Toast.makeText(this, "Gagal memuat profil: ${it.message}", Toast.LENGTH_LONG).show()
                }
        }
    }

    private fun loadProfileImage(url: String) {
        if (url.isNotEmpty()) {
            if (url.startsWith("local:")) {
                val localFile = File(url.substring(6))
                if (localFile.exists()) {
                    Glide.with(this).load(localFile).placeholder(R.drawable.ic_camera).into(binding.ivProfilePicture)
                }
            } else {
                Glide.with(this).load(url).placeholder(R.drawable.ic_camera).into(binding.ivProfilePicture)
            }
        } else {
            binding.ivProfilePicture.setImageResource(R.drawable.ic_camera)
        }
    }

    private fun setupChangeDetection() {
        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                checkForChanges()
            }
        }
        binding.etUserName.addTextChangedListener(watcher)
        binding.etUserPhone.addTextChangedListener(watcher)
        
        binding.etImageLink.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val url = s.toString().trim()
                if (url.isNotEmpty() && (url.toUri().scheme == "https")) {
                    Glide.with(this@EditProfileActivity)
                        .load(url)
                        .placeholder(R.drawable.ic_camera)
                        .error(R.drawable.ic_camera)
                        .into(binding.ivProfilePicture)
                } else if (!isDeletingPhoto && selectedImageUri == null && cameraBitmap == null) {
                    loadProfileImage(initialImageUrl)
                }
                checkForChanges()
            }
        })
    }

    private fun checkForChanges() {
        val currentName = binding.etUserName.text.toString().trim()
        val currentPhone = binding.etUserPhone.text.toString().trim()
        val currentLink = binding.etImageLink.text.toString().trim()
        
        val hasNameChanged = currentName != initialName
        val hasPhoneChanged = currentPhone != initialPhone
        val hasImageChanged = selectedImageUri != null || cameraBitmap != null || currentLink != initialImageUrl || isDeletingPhoto
        
        // Additional check: if link is empty but it wasn't empty before
        val isLinkCleared = currentLink.isEmpty() && initialImageUrl.isNotEmpty() && !initialImageUrl.startsWith("local:") && selectedImageUri == null && cameraBitmap == null && !isDeletingPhoto

        binding.btnSimpan.isVisible = (hasNameChanged || hasPhoneChanged || hasImageChanged || isLinkCleared) && currentName.isNotEmpty()
    }

    private fun setLoading(isLoading: Boolean) {
        binding.btnSimpan.isVisible = !isLoading && binding.etUserName.text.toString().trim().isNotEmpty()
        binding.progressSave.isVisible = isLoading
        binding.etUserName.isEnabled = !isLoading
        binding.etUserPhone.isEnabled = !isLoading
        binding.layoutProfilePicture.isEnabled = !isLoading
        binding.btnCancel.isEnabled = !isLoading
    }

    private fun saveProfile() {
        val newName = binding.etUserName.text.toString().trim()
        val newPhone = binding.etUserPhone.text.toString().trim()
        val imageLink = binding.etImageLink.text.toString().trim()
        val email = auth.currentUser?.email ?: return

        if (newName.isEmpty()) {
            Toast.makeText(this, "Nama tidak boleh kosong", Toast.LENGTH_SHORT).show()
            return
        }
        if (imageLink.isNotEmpty()) {
            val imageUri = imageLink.toUri()
            if (imageUri.scheme != "https" || imageUri.host.isNullOrBlank()) {
                Toast.makeText(this, "Link gambar harus menggunakan HTTPS yang valid.", Toast.LENGTH_LONG).show()
                return
            }
        }

        setLoading(isLoading = true)

        when {
            isDeletingPhoto -> {
                updateFirestore(email, newName, newPhone, "")
            }
            imageLink.isNotEmpty() && imageLink != initialImageUrl -> {
                updateFirestore(email, newName, newPhone, imageLink)
            }
            selectedImageUri != null || cameraBitmap != null -> {
                processLocalImageAndSave(email, newName, newPhone)
            }
            else -> {
                val finalUrl = if (imageLink.isEmpty() && !initialImageUrl.startsWith("local:")) "" else currentImageUrl
                updateFirestore(email, newName, newPhone, finalUrl)
            }
        }
    }

    private fun processLocalImageAndSave(email: String, name: String, phone: String) {
        val permanentFolder = File(filesDir, "profile_uploads")
        if (!permanentFolder.exists()) permanentFolder.mkdirs()
        val localFile = File(permanentFolder, "profile_${UUID.randomUUID()}.jpg")
        
        val imageUri = selectedImageUri
        val bitmapToCompress = cameraBitmap
        kotlin.concurrent.thread {
            try {
                if (imageUri != null) {
                    val inputStream: InputStream = contentResolver.openInputStream(imageUri)
                        ?: throw IOException("File gambar tidak dapat dibuka.")
                    inputStream.use { input ->
                        FileOutputStream(localFile).use { output -> input.copyTo(output) }
                    }
                } else if (bitmapToCompress != null) {
                    FileOutputStream(localFile).use { output ->
                        if (!bitmapToCompress.compress(Bitmap.CompressFormat.JPEG, 85, output)) {
                            throw IOException("Gambar kamera gagal dikompresi.")
                        }
                    }
                }
            } catch (e: Exception) {
                localFile.delete()
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        setLoading(isLoading = false)
                        Toast.makeText(this, "Gagal memproses gambar: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
                return@thread
            }

            val localPathMark = "local:${localFile.absolutePath}"
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    updateFirestore(email, name, phone, localPathMark, localFile.absolutePath)
                }
            }
        }
    }

    private fun updateFirestore(email: String, name: String, phone: String, imageUrl: String, pendingLocalPath: String? = null) {
        val normalizedEmail = email.trim().lowercase(Locale.ROOT)
        val updates = mutableMapOf<String, Any>(
            "nama" to name,
            "phone" to phone,
            "profile_url" to imageUrl
        )

        db.collection("users").document(normalizedEmail)
            .update(updates)
            .addOnSuccessListener {
                pendingLocalPath?.let { enqueueUploadWork(it, normalizedEmail) }
                Toast.makeText(this, getString(R.string.update_profil_success), Toast.LENGTH_SHORT).show()
                finish()
            }
            .addOnFailureListener {
                pendingLocalPath?.let { localPath -> File(localPath).delete() }
                setLoading(isLoading = false)
                Toast.makeText(this, "${getString(R.string.update_profil_failed)}: ${it.message}", Toast.LENGTH_LONG).show()
            }
    }

    private fun enqueueUploadWork(imagePath: String, userEmail: String) {
        val data = Data.Builder()
            .putString("IMAGE_PATH", imagePath)
            .putString("DOCUMENT_ID", userEmail)
            .putString("COLLECTION_PATH", "users")
            .putString("FIELD_NAME", "profile_url")
            .build()

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED) 
            .build()

        val uploadWorkRequest = OneTimeWorkRequestBuilder<UploadWorker>()
            .setInputData(data)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(applicationContext).enqueue(uploadWorkRequest)
    }

    private val galleryLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            selectedImageUri = it
            cameraBitmap = null
            isDeletingPhoto = false
            binding.etImageLink.text.clear()
            binding.etImageLink.visibility = View.GONE
            binding.ivProfilePicture.setImageURI(it)
            checkForChanges()
        }
    }

    private val cameraLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra("data", Bitmap::class.java)
            } else {
                @Suppress("DEPRECATION")
                result.data?.getParcelableExtra("data")
            }
            bitmap?.let {
                cameraBitmap = it
                selectedImageUri = null
                isDeletingPhoto = false
                binding.etImageLink.text.clear()
                binding.etImageLink.visibility = View.GONE
                binding.ivProfilePicture.setImageBitmap(it)
                checkForChanges()
            }
        }
    }

    private fun showImagePickerDialog() {
        val options = mutableListOf("Ambil Foto", "Pilih dari Galeri", "Letakkan Link Gambar")
        if (currentImageUrl.isNotEmpty() || selectedImageUri != null || cameraBitmap != null || isDeletingPhoto) {
            options.add("Hapus Foto")
        }

        AlertDialog.Builder(this)
            .setTitle("Ganti Foto Profil")
            .setItems(options.toTypedArray()) { _, which ->
                when (which) {
                    0 -> {
                        binding.etImageLink.visibility = View.GONE
                        selectedImageUri = null
                        cameraBitmap = null
                        binding.etImageLink.text.clear()
                        cameraLauncher.launch(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
                    }
                    1 -> {
                        binding.etImageLink.visibility = View.GONE
                        selectedImageUri = null
                        cameraBitmap = null
                        binding.etImageLink.text.clear()
                        galleryLauncher.launch("image/*")
                    }
                    2 -> {
                        selectedImageUri = null
                        cameraBitmap = null
                        isDeletingPhoto = false
                        binding.etImageLink.visibility = View.VISIBLE
                        binding.etImageLink.requestFocus()
                    }
                    3 -> {
                        selectedImageUri = null
                        cameraBitmap = null
                        isDeletingPhoto = true
                        binding.etImageLink.text.clear()
                        binding.etImageLink.visibility = View.GONE
                        binding.ivProfilePicture.setImageResource(R.drawable.ic_camera)
                        checkForChanges()
                    }
                }
            }.show()
    }
}
