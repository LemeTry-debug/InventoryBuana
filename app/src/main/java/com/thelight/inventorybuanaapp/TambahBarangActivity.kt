package com.thelight.inventorybuanaapp

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
// View import removed as isVisible is used instead
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.work.*
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.Timestamp
import com.thelight.inventorybuanaapp.databinding.ActivityTambahBarangBinding
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import com.google.firebase.auth.FirebaseAuth

class TambahBarangActivity : BaseActivity() {

    private lateinit var binding: ActivityTambahBarangBinding
    private var selectedImageUri: Uri? = null
    private var cameraBitmap: Bitmap? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        binding = ActivityTambahBarangBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnTambahkan.isEnabled = false
        requireEffectiveRole { role ->
            if (RolePolicy.canManageInventory(role)) {
                binding.btnTambahkan.isEnabled = true
            } else {
                Toast.makeText(this, "Akses tambah barang hanya untuk Direktur dan Manager.", Toast.LENGTH_LONG).show()
                finish()
            }
        }

        binding.btnBatal.setOnClickListener { finish() }
        binding.btnUploadImage.setOnClickListener { showImagePickerDialog() }
        binding.btnTambahkan.setOnClickListener { validateAndProcess() }

        // Preview Link Otomatis
        binding.etImageLink.addTextChangedListener(
            object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    val link = s.toString().trim()
                    if (link.isNotEmpty()) {
                        if (link.startsWith("http")) {
                            loadPreviewFromLink(link)
                        }
                    } else {
                        resetPreviewToDefault()
                    }
                }

                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            },
        )
    }

    private fun loadPreviewFromLink(link: String) {
        val finalLink = convertToDirectLink(link)
        
        Glide.with(this)
            .load(finalLink)
            .listener(
                object : RequestListener<Drawable> {
                    override fun onLoadFailed(
                        e: GlideException?,
                        model: Any?,
                        target: Target<Drawable>,
                        isFirstResource: Boolean,
                    ): Boolean {
                        runOnUiThread {
                            Toast.makeText(
                                this@TambahBarangActivity,
                                "Gagal memuat gambar. Pastikan link benar.",
                                Toast.LENGTH_SHORT,
                            ).show()
                            resetPreviewToDefault()
                        }
                        return false
                    }

                    override fun onResourceReady(
                        resource: Drawable,
                        model: Any,
                        target: Target<Drawable>?,
                        dataSource: DataSource,
                        isFirstResource: Boolean,
                    ): Boolean {
                        runOnUiThread {
                            binding.ivPreview.setPadding(0, 0, 0, 0)
                            binding.ivPreview.alpha = 1.0f
                            binding.ivPreview.scaleType = ImageView.ScaleType.CENTER_CROP
                            binding.tvErrorGambar.isVisible = false
                        }
                        return false
                    }
                },
            )
            .into(binding.ivPreview)
    }

    private fun convertToDirectLink(link: String): String {
        return if (link.contains("drive.google.com")) {
            val uri = link.toUri()
            val pathSegments = uri.pathSegments
            val fileId = pathSegments.getOrNull(pathSegments.indexOf("d") + 1)
                ?.takeIf { pathSegments.contains("d") }
                ?: uri.getQueryParameter("id")
            if (uri.host.equals("drive.google.com", ignoreCase = true) && !fileId.isNullOrBlank()) {
                "https://drive.google.com/uc?export=view&id=$fileId"
            } else {
                link
            }
        } else {
            link
        }
    }

    private fun resetPreviewToDefault() {
        if ((selectedImageUri == null) && (cameraBitmap == null)) {
            binding.ivPreview.setImageResource(R.drawable.ic_camera)
            binding.ivPreview.setPadding(150, 150, 150, 150)
            binding.ivPreview.scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
    }

    private fun validateAndProcess() {
        val kode = binding.etKode.text.toString().trim()
        val nama = binding.etNama.text.toString().trim()
        val kategori = binding.etKategori.text.toString().trim()
        val minStokStr = binding.etMinStok.text.toString().trim()
        val satuan = binding.etSatuan.text.toString().trim()
        val satuanEceranInput = binding.etSatuanEceran.text.toString().trim()
        val isiPerKemasanStr = binding.etIsiPerKemasan.text.toString().trim()
        val hargaBeliStr = binding.etHargaBeli.text.toString().trim()
        val hargaJualStr = binding.etHargaJual.text.toString().trim()
        val imageLink = binding.etImageLink.text.toString().trim()

        var isValid = true

        if (nama.isEmpty()) {
            binding.tvErrorNama.isVisible = true
            isValid = false
        } else {
            binding.tvErrorNama.isVisible = false
        }

        if (kategori.isEmpty()) {
            binding.tvErrorKategori.isVisible = true
            isValid = false
        } else {
            binding.tvErrorKategori.isVisible = false
        }

        if (minStokStr.isEmpty()) {
            binding.tvErrorMinStok.isVisible = true
            isValid = false
        } else {
            binding.tvErrorMinStok.isVisible = false
        }

        if (satuan.isEmpty()) {
            binding.tvErrorSatuan.isVisible = true
            isValid = false
        } else {
            binding.tvErrorSatuan.isVisible = false
        }

        if ((selectedImageUri == null) && (cameraBitmap == null) && (imageLink.isEmpty())) {
            binding.tvErrorGambar.isVisible = true
            isValid = false
        } else {
            binding.tvErrorGambar.isVisible = false
        }

        if (!isValid) {
            Toast.makeText(this, "Mohon lengkapi data wajib", Toast.LENGTH_SHORT).show()
            return
        }
        if (imageLink.isNotEmpty()) {
            val imageUri = imageLink.toUri()
            if ((imageUri.scheme != "https") || imageUri.host.isNullOrBlank()) {
                binding.tvErrorGambar.isVisible = true
                Toast.makeText(this, "Link gambar harus menggunakan HTTPS yang valid.", Toast.LENGTH_LONG).show()
                return
            }
        }

        binding.btnTambahkan.isEnabled = false
        binding.btnTambahkan.text = getString(R.string.btn_tambahkan_loading)
        
        val minStok = minStokStr.toIntOrNull()
        val hargaBeli = hargaBeliStr.takeIf { it.isNotEmpty() }?.toDoubleOrNull() ?: if (hargaBeliStr.isEmpty()) 0.0 else null
        val hargaJual = hargaJualStr.takeIf { it.isNotEmpty() }?.toDoubleOrNull() ?: if (hargaJualStr.isEmpty()) 0.0 else null
        val isiPerKemasanParsed = isiPerKemasanStr.takeIf { it.isNotEmpty() }?.toIntOrNull()
            ?: if (isiPerKemasanStr.isEmpty()) 1 else null
        if (minStok == null || minStok < 0 ||
            hargaBeli == null || !hargaBeli.isFinite() || hargaBeli < 0 ||
            hargaJual == null || !hargaJual.isFinite() || hargaJual < 0 ||
            isiPerKemasanParsed == null || isiPerKemasanParsed <= 0
        ) {
            Toast.makeText(this, "Periksa kembali nilai stok, harga, dan isi kemasan.", Toast.LENGTH_LONG).show()
            resetButton()
            return
        }
        val satuanEceran = satuanEceranInput.ifEmpty { satuan }

        if (imageLink.isNotEmpty()) {
            saveToFirestore(kode, nama, kategori, minStok, satuan, hargaBeli, hargaJual, satuanEceran, isiPerKemasanParsed, imageLink)
        } else {
            // Langsung panggil offline process
            processOfflineUpload(kode, nama, kategori, minStok, satuan, hargaBeli, hargaJual, satuanEceran, isiPerKemasanParsed)
        }
    }

    private fun processOfflineUpload(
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
                        resetButton()
                        Toast.makeText(this, "Gagal memproses gambar: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                }
                return@thread
            }

            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                // Tampilkan pesan sukses instan dan simpan data
                val localPathMark = "local:${localFile.absolutePath}"
                val item = InventoryItem(
                    nama = nama,
                    kategori = kategori,
                    stok = 0,
                    minStok = minStok,
                    kodeBarang = kode,
                    satuan = satuan,
                    imageUrl = localPathMark,
                    hargaBeli = hargaBeli,
                    hargaJual = hargaJual,
                    satuanEceran = satuanEceran,
                    isiPerKemasan = isiPerKemasan,
                )

                val db = FirebaseFirestore.getInstance()
                val itemReference = db.collection("inventory").document()
                val historyReference = db.collection("history").document()
                val userEmail = FirebaseAuth.getInstance().currentUser?.email
                if (userEmail.isNullOrBlank()) {
                    localFile.delete()
                    resetButton()
                    Toast.makeText(this, "Sesi login tidak valid. Silakan login kembali.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                db.batch()
                    .set(itemReference, item)
                    .set(historyReference, createHistory(itemName = nama, userEmail = userEmail))
                    .commit()
                    .addOnSuccessListener {
                        enqueueUploadWork(localFile.absolutePath, itemReference.id)
                        Toast.makeText(this, "Barang berhasil disimpan!", Toast.LENGTH_SHORT).show()
                        finish() // Langsung tutup halaman
                    }
                    .addOnFailureListener {
                        localFile.delete()
                        resetButton()
                        Toast.makeText(this, "Gagal simpan: ${it.message}", Toast.LENGTH_SHORT).show()
                    }
            }
        }
    }

    private fun createHistory(itemName: String, userEmail: String) =
        HistoryItem(
            action = "ADD",
            itemName = itemName,
            timestamp = Timestamp.now(),
            userEmail = userEmail.trim().lowercase(java.util.Locale.ROOT),
            changeAmount = 0,
        )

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

    private fun resetButton() {
        binding.btnTambahkan.isEnabled = true
        binding.btnTambahkan.text = getString(R.string.btn_tambahkan)
    }

    private fun saveToFirestore(
        kode: String,
        nama: String,
        kategori: String,
        minStok: Int,
        satuan: String,
        hargaBeli: Double,
        hargaJual: Double,
        satuanEceran: String,
        isiPerKemasan: Int,
        imageUrl: String,
    ) {
        val item = InventoryItem(
            nama = nama,
            kategori = kategori,
            stok = 0,
            minStok = minStok,
            kodeBarang = kode,
            satuan = satuan,
            imageUrl = imageUrl,
            hargaBeli = hargaBeli,
            hargaJual = hargaJual,
            satuanEceran = satuanEceran,
            isiPerKemasan = isiPerKemasan,
        )
        val db = FirebaseFirestore.getInstance()
        val itemReference = db.collection("inventory").document()
        val historyReference = db.collection("history").document()
        val userEmail = FirebaseAuth.getInstance().currentUser?.email
        if (userEmail.isNullOrBlank()) {
            resetButton()
            Toast.makeText(this, "Sesi login tidak valid. Silakan login kembali.", Toast.LENGTH_LONG).show()
            return
        }
        db.batch()
            .set(itemReference, item)
            .set(historyReference, createHistory(itemName = nama, userEmail = userEmail))
            .commit()
            .addOnSuccessListener {
                Toast.makeText(this, "Barang berhasil disimpan!", Toast.LENGTH_SHORT).show()
                finish()
            }
            .addOnFailureListener {
                resetButton()
                Toast.makeText(this, "Gagal simpan: ${it.message}", Toast.LENGTH_SHORT).show()
            }
    }

    private val galleryLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let {
            selectedImageUri = it
            cameraBitmap = null
            binding.etImageLink.text?.clear()
            binding.ivPreview.setPadding(0, 0, 0, 0)
            binding.ivPreview.setImageURI(it)
            binding.ivPreview.scaleType = ImageView.ScaleType.CENTER_CROP
            binding.tvErrorGambar.isVisible = false
            binding.etImageLink.isVisible = false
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
                binding.etImageLink.text?.clear()
                binding.ivPreview.setPadding(0, 0, 0, 0)
                binding.ivPreview.setImageBitmap(it)
                binding.ivPreview.scaleType = ImageView.ScaleType.CENTER_CROP
                binding.tvErrorGambar.isVisible = false
                binding.etImageLink.isVisible = false
            }
        }
    }

    private fun showImagePickerDialog() {
        val options = arrayOf("Ambil Foto (Kamera)", "Pilih dari Galeri", "Letakkan Link Gambar")
        AlertDialog.Builder(this).setTitle("Upload Gambar Barang").setItems(options) { _, which ->
            when (which) {
                0 -> {
                    binding.etImageLink.isVisible = false
                    selectedImageUri = null
                    cameraBitmap = null
                    binding.etImageLink.text?.clear()
                    cameraLauncher.launch(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
                }
                1 -> {
                    binding.etImageLink.isVisible = false
                    selectedImageUri = null
                    cameraBitmap = null
                    binding.etImageLink.text?.clear()
                    galleryLauncher.launch("image/*")
                }
                2 -> {
                    binding.etImageLink.isVisible = true
                    binding.etImageLink.requestFocus()
                    selectedImageUri = null
                    cameraBitmap = null
                }
            }
        }.show()
    }
}
