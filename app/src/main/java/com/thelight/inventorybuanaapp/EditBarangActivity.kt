package com.thelight.inventorybuanaapp

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.widget.EditText
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.work.*
import com.bumptech.glide.Glide
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

class EditBarangActivity : BaseActivity() {

    private val db = FirebaseFirestore.getInstance()
    private var docId: String? = null
    
    private var selectedImageUri: Uri? = null
    private var cameraBitmap: Bitmap? = null
    private var currentImageUrl: String = ""
    private var actualCurrentStock: Int = 0
    private var effectiveRole: AppRole? = null

    private lateinit var etKode: EditText
    private lateinit var etNama: EditText
    private lateinit var etKategori: EditText
    private lateinit var etMinStok: EditText
    private lateinit var etSatuan: EditText
    private lateinit var etSatuanEceran: EditText
    private lateinit var etIsiPerKemasan: EditText
    private lateinit var etHargaBeli: EditText
    private lateinit var etHargaJual: EditText
    private lateinit var ivPreview: ImageView
    private lateinit var btnBatal: MaterialButton
    private lateinit var btnUpdate: MaterialButton
    private lateinit var btnHapus: MaterialButton
    private lateinit var btnUploadImage: com.google.android.material.card.MaterialCardView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_edit_barang)

        docId = intent.getStringExtra("EXTRA_DOC_ID")
        if (docId == null) {
            finish()
            return
        }

        // Initialize Views
        etKode = findViewById(R.id.et_kode)
        etNama = findViewById(R.id.et_nama)
        etKategori = findViewById(R.id.et_kategori)
        etMinStok = findViewById(R.id.et_min_stok)
        etSatuan = findViewById(R.id.et_satuan)
        etSatuanEceran = findViewById(R.id.et_satuan_eceran)
        etIsiPerKemasan = findViewById(R.id.et_isi_per_kemasan)
        etHargaBeli = findViewById(R.id.et_harga_beli)
        etHargaJual = findViewById(R.id.et_harga_jual)
        ivPreview = findViewById(R.id.iv_preview)
        btnBatal = findViewById(R.id.btn_batal)
        btnUpdate = findViewById(R.id.btn_update)
        btnHapus = findViewById(R.id.btn_hapus)
        btnUploadImage = findViewById(R.id.btn_upload_image)

        btnUpdate.isEnabled = false
        btnHapus.isVisible = false
        loadItemData()
        requireEffectiveRole { role ->
            effectiveRole = role
            if (!RolePolicy.canManageInventory(role)) {
                Toast.makeText(this, "Akses edit barang hanya untuk Direktur dan Manager.", Toast.LENGTH_LONG).show()
                finish()
            } else {
                btnUpdate.isEnabled = true
                btnHapus.isVisible = RolePolicy.canDeleteInventory(role)
            }
        }

        btnBatal.setOnClickListener { finish() }
        btnUploadImage.setOnClickListener { showImagePickerDialog() }
        btnUpdate.setOnClickListener { validateAndProcessUpdate() }
        btnHapus.setOnClickListener { showDeleteConfirmation() }
    }

    private fun loadItemData() {
        val itemId = docId ?: return
        db.collection("inventory").document(itemId)
            .get()
            .addOnSuccessListener { document ->
                if (document.exists()) {
                    val item = document.toObject(InventoryItem::class.java)
                    item?.let {
                        etKode.setText(it.kodeBarang)
                        etNama.setText(it.nama)
                        etKategori.setText(it.kategori)
                        etMinStok.setText(it.minStok.toString())
                        etSatuan.setText(it.satuan)
                        etSatuanEceran.setText(it.satuanEceran)
                        etIsiPerKemasan.setText(it.isiPerKemasan.toString())
                        if (it.hargaBeli > 0) etHargaBeli.setText(if ((it.hargaBeli % 1.0) == 0.0) it.hargaBeli.toLong().toString() else it.hargaBeli.toString())
                        if (it.hargaJual > 0) etHargaJual.setText(if ((it.hargaJual % 1.0) == 0.0) it.hargaJual.toLong().toString() else it.hargaJual.toString())
                        currentImageUrl = it.imageUrl
                        actualCurrentStock = it.stok
                        
                        if (it.imageUrl.isNotEmpty()) {
                            if (it.imageUrl.startsWith("local:")) {
                                val localFile = File(it.imageUrl.substring(6))
                                if (localFile.exists()) {
                                    Glide.with(this).load(localFile).placeholder(R.drawable.bg_border_empty).into(ivPreview)
                                }
                            } else {
                                Glide.with(this).load(it.imageUrl).placeholder(R.drawable.bg_border_empty).into(ivPreview)
                            }
                        }
                    }
                }
            }
            .addOnFailureListener {
                Toast.makeText(this, "Gagal memuat barang: ${it.message}", Toast.LENGTH_LONG).show()
                finish()
            }
    }

    private fun validateAndProcessUpdate() {
        val kode = etKode.text.toString().trim()
        val nama = etNama.text.toString().trim()
        val kategori = etKategori.text.toString().trim()
        val minStokStr = etMinStok.text.toString().trim()
        val satuan = etSatuan.text.toString().trim()
        val satuanEceranInput = etSatuanEceran.text.toString().trim()
        val isiPerKemasanStr = etIsiPerKemasan.text.toString().trim()
        val hargaBeliStr = etHargaBeli.text.toString().trim()
        val hargaJualStr = etHargaJual.text.toString().trim()

        if (nama.isEmpty() || kategori.isEmpty() || minStokStr.isEmpty() || satuan.isEmpty()) {
            Toast.makeText(this, getString(R.string.error_mohon_lengkapi), Toast.LENGTH_SHORT).show()
            return
        }

        val minStok = minStokStr.toIntOrNull()
        val hargaBeli = hargaBeliStr.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
            ?: if (hargaBeliStr.isEmpty()) 0.0 else null
        val hargaJual = hargaJualStr.takeIf { it.isNotEmpty() }?.toDoubleOrNull()
            ?: if (hargaJualStr.isEmpty()) 0.0 else null
        val isiPerKemasan = isiPerKemasanStr.takeIf { it.isNotEmpty() }?.toIntOrNull()
            ?: if (isiPerKemasanStr.isEmpty()) 1 else null
        if ((minStok == null) || (minStok < 0) ||
            (hargaBeli == null) || !hargaBeli.isFinite() || (hargaBeli < 0) ||
            (hargaJual == null) || !hargaJual.isFinite() || (hargaJual < 0) ||
            (isiPerKemasan == null) || (isiPerKemasan <= 0)
        ) {
            Toast.makeText(this, "Periksa kembali nilai stok, harga, dan isi kemasan.", Toast.LENGTH_LONG).show()
            return
        }
        val satuanEceran = satuanEceranInput.ifEmpty { satuan }
        
        btnUpdate.isEnabled = false
        btnUpdate.text = getString(R.string.btn_update_loading)

        if ((selectedImageUri != null) || (cameraBitmap != null)) {
            // New image selected locally
            processImageAndUpdate(kode, nama, kategori, minStok, satuan, hargaBeli, hargaJual, satuanEceran, isiPerKemasan)
        } else {
            // Keep current image
            updateFirestore(kode, nama, kategori, minStok, currentImageUrl, satuan = satuan, hargaBeli = hargaBeli, hargaJual = hargaJual, satuanEceran = satuanEceran, isiPerKemasan = isiPerKemasan)
        }
    }

    private fun processImageAndUpdate(
        kode: String,
        nama: String,
        kategori: String,
        minStok: Int,
        satuan: String,
        hargaBeli: Double,
        hargaJual: Double,
        satuanEceran: String,
        isiPerKemasan: Int,
    ) {
        val itemId = docId ?: run {
            resetUpdateButton()
            return
        }
        val permanentFolder = File(filesDir, "pending_uploads")
        if (!permanentFolder.exists()) permanentFolder.mkdirs()
        val localFile = File(permanentFolder, "img_${UUID.randomUUID()}.jpg")
        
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
                        Toast.makeText(this, "Gagal memproses gambar: ${e.message}", Toast.LENGTH_SHORT).show()
                        resetUpdateButton()
                    }
                }
                return@thread
            }

            val localPathMark = "local:${localFile.absolutePath}"
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    updateFirestore(itemId, kode, nama, kategori, minStok, localPathMark, localFile.absolutePath, satuan, hargaBeli, hargaJual, satuanEceran, isiPerKemasan)
                }
            }
        }
    }

    private fun updateFirestore(
        kode: String,
        nama: String,
        kategori: String,
        minStok: Int,
        imageUrl: String,
        pendingLocalPath: String? = null,
        satuan: String,
        hargaBeli: Double,
        hargaJual: Double,
        satuanEceran: String,
        isiPerKemasan: Int,
    ) {
        val itemId = docId ?: run {
            resetUpdateButton()
            return
        }
        updateFirestore(itemId, kode, nama, kategori, minStok, imageUrl, pendingLocalPath, satuan, hargaBeli, hargaJual, satuanEceran, isiPerKemasan)
    }

    private fun updateFirestore(
        itemId: String,
        kode: String,
        nama: String,
        kategori: String,
        minStok: Int,
        imageUrl: String,
        pendingLocalPath: String?,
        satuan: String,
        hargaBeli: Double,
        hargaJual: Double,
        satuanEceran: String,
        isiPerKemasan: Int,
    ) {
        val updates = mapOf(
            "kode_barang" to kode,
            "nama" to nama,
            "kategori" to kategori,
            "min_stok" to minStok,
            "satuan" to satuan,
            "harga_beli" to hargaBeli,
            "harga_jual" to hargaJual,
            "satuan_eceran" to satuanEceran,
            "isi_per_kemasan" to isiPerKemasan,
            "image_url" to imageUrl,
        )

        val userEmail = FirebaseAuth.getInstance().currentUser?.email
        if (userEmail.isNullOrBlank()) {
            resetUpdateButton()
            Toast.makeText(this, "Sesi login tidak valid. Silakan login kembali.", Toast.LENGTH_LONG).show()
            return
        }
        val itemReference = db.collection("inventory").document(itemId)
        val historyReference = db.collection("history").document()
        db.batch()
            .update(itemReference, updates)
            .set(historyReference, createHistory("UPDATE", nama, userEmail))
            .commit()
            .addOnSuccessListener {
                pendingLocalPath?.let { enqueueUploadWork(it, itemId) }
                Toast.makeText(this, getString(R.string.success_update_item), Toast.LENGTH_SHORT).show()
                finish()
            }
            .addOnFailureListener {
                pendingLocalPath?.let { localPath -> File(localPath).delete() }
                resetUpdateButton()
                Toast.makeText(this, "Gagal update: ${it.message}", Toast.LENGTH_SHORT).show()
            }
    }

    private fun showDeleteConfirmation() {
        if (effectiveRole?.let(RolePolicy::canDeleteInventory) != true) {
            Toast.makeText(this, "Hanya Direktur yang dapat menghapus barang.", Toast.LENGTH_SHORT).show()
            return
        }
        val message = if (actualCurrentStock > 0) {
            getString(R.string.msg_confirm_delete_with_stock, actualCurrentStock)
        } else {
            getString(R.string.msg_confirm_delete)
        }

        MaterialAlertDialogBuilder(this, R.style.CustomAlertDialog)
            .setTitle(getString(R.string.btn_hapus_barang))
            .setMessage(message)
            .setPositiveButton(getString(R.string.btn_hapus_barang)) { _, _ -> deleteItem() }
            .setNegativeButton(getString(R.string.btn_batal), null)
            .show()
    }

    private fun deleteItem() {
        if (effectiveRole?.let(RolePolicy::canDeleteInventory) != true) {
            Toast.makeText(this, "Hanya Direktur yang dapat menghapus barang.", Toast.LENGTH_SHORT).show()
            return
        }
        val itemId = docId ?: return
        val itemName = etNama.text.toString()
        val userEmail = FirebaseAuth.getInstance().currentUser?.email
        if (userEmail.isNullOrBlank()) {
            Toast.makeText(this, "Sesi login tidak valid. Silakan login kembali.", Toast.LENGTH_LONG).show()
            return
        }
        val itemReference = db.collection("inventory").document(itemId)
        val historyReference = db.collection("history").document()
        db.batch()
            .delete(itemReference)
            .set(historyReference, createHistory("DELETE", itemName, userEmail))
            .commit()
            .addOnSuccessListener {
                Toast.makeText(this, getString(R.string.success_delete_item), Toast.LENGTH_SHORT).show()
                finish()
            }
            .addOnFailureListener {
                Toast.makeText(this, "Gagal menghapus: ${it.message}", Toast.LENGTH_SHORT).show()
            }
    }

    private fun createHistory(action: String, itemName: String, userEmail: String) =
        HistoryItem(
            action = action,
            itemName = itemName,
            timestamp = Timestamp.now(),
            userEmail = userEmail.trim().lowercase(java.util.Locale.ROOT),
            changeAmount = 0,
        )

    private fun resetUpdateButton() {
        btnUpdate.isEnabled = true
        btnUpdate.text = getString(R.string.btn_update)
    }

    private fun enqueueUploadWork(imagePath: String, documentId: String) {
        val data = Data.Builder()
            .putString("IMAGE_PATH", imagePath)
            .putString("DOCUMENT_ID", documentId)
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
            ivPreview.setImageURI(it)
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
                ivPreview.setImageBitmap(it)
            }
        }
    }

    private fun showImagePickerDialog() {
        val options = arrayOf(
            getString(R.string.option_take_photo),
            getString(R.string.option_choose_gallery),
            getString(R.string.option_delete_image),
        )
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.dialog_change_image_title))
            .setItems(options) { _, which ->
                when (which) {
                    0 -> cameraLauncher.launch(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
                    1 -> galleryLauncher.launch("image/*")
                    2 -> {
                        selectedImageUri = null
                        cameraBitmap = null
                        currentImageUrl = ""
                        ivPreview.setImageResource(R.drawable.bg_border_empty)
                    }
                }
            }.show()
    }
}
