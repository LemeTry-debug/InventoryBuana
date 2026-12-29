package com.thelight.inventorybuanaapp

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.text.Editable
import android.text.Spannable
import android.text.SpannableString
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.toColorInt
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import com.bumptech.glide.Glide
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.thelight.inventorybuanaapp.databinding.ActivityDashboardBinding
import com.thelight.inventorybuanaapp.databinding.ItemInventoryBinding
import com.thelight.inventorybuanaapp.databinding.ItemSearchResultBinding
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/**
 * Dashboard utama aplikasi yang menampilkan ringkasan stok, statistik, dan riwayat terakhir.
 */
class DashboardActivity : BaseActivity() {

    private lateinit var binding: ActivityDashboardBinding
    private val db = FirebaseFirestore.getInstance()
    private var isOnboardingShown = false
    
    // 1. Snapshot Listeners: Menangani pembaruan data secara Real-time dari Firestore
    private var inventoryListener: ListenerRegistration? = null
    private var historyListener: ListenerRegistration? = null

    private var allItemsList = listOf<InventoryItem>()
    private var allInventoryItems = listOf<Pair<String, InventoryItem>>()
    private var effectiveRole: AppRole? = null
    private var cachedUpdateInfo: UpdateManager.UpdateInfo? = null

    // 2. Activity Result Launchers: Mengelola penyimpanan file laporan (PDF, Excel, CSV)
    private val createPdfLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { generatePdf(it) }
    }
    private val createHistoryPdfLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        uri?.let { fetchAndGenerateHistoryPdf(it) }
    }
    private val createExcelLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.ms-excel")) { uri ->
        uri?.let { generateExcel(it) }
    }
    private val createCsvLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let { generateCsv(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // 3. Logika Keluar: Menangani tombol back dua kali untuk keluar aplikasi
        var backPressedTime: Long = 0
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(enabled = true) {
                override fun handleOnBackPressed() {
                    if ((backPressedTime + 2000) > System.currentTimeMillis()) finishAffinity()
                    else {
                        Toast.makeText(this@DashboardActivity, "Pencet sekali lagi untuk keluar", Toast.LENGTH_SHORT).show()
                        backPressedTime = System.currentTimeMillis()
                    }
                }
            },
        )

        // 4. Role Greeting: Menampilkan salam sesuai jabatan user dari login
        updateStats(total = 0, normal = 0, critical = 0)

        // 5. Click Listeners: Aksi cepat untuk update stok dan export laporan
        binding.btnNotifikasi.setOnClickListener {
            val info = cachedUpdateInfo
            if ((info != null) && info.hasUpdate) {
                UpdateManager.showUpdateDialog(this, info)
            } else {
                UpdateManager.showLatestVersionInfoDialog(this, info ?: UpdateManager.UpdateInfo(hasUpdate = false))
            }
        }
        binding.btnTambahStok.setOnClickListener { showQuickUpdateDialog(isAdding = true) }
        binding.btnKurangiStok.setOnClickListener { showQuickUpdateDialog(isAdding = false) }
        binding.btnLaporan.setOnClickListener { showExportBottomSheet() }
        binding.fabAdd.setOnClickListener { startActivity(Intent(this, TambahBarangActivity::class.java)) }
        binding.btnLaporan.isVisible = false
        binding.fabAdd.isVisible = false

        requireEffectiveRole { role ->
            effectiveRole = role
            binding.tvWelcomeRole.text = getString(R.string.selamat_datang_role, role.displayName)
            binding.btnLaporan.isVisible = RolePolicy.canViewReports(role)
            binding.fabAdd.isVisible = RolePolicy.canManageInventory(role)
            binding.btnTambahStok.isVisible = RolePolicy.canAdjustStock(role)
            binding.btnKurangiStok.isVisible = RolePolicy.canAdjustStock(role)
        }

        // 6. Navigation: Navigasi antar modul utama (Barang, Riwayat, Profil)
        setupBottomNavigation()

        // 7. Onboarding: Muncul otomatis jika daftar stok kosong untuk memandu user baru
        binding.mainScrollView.setOnScrollChangeListener(NestedScrollView.OnScrollChangeListener { v, _, _, _, _ ->
            if (!isOnboardingShown && binding.tvEmptyStock.isVisible) {
                val viewRect = Rect()
                binding.tvEmptyStock.getGlobalVisibleRect(viewRect)
                if (viewRect.top < v.height) showNavigationOverlay()
            }
        })

        binding.btnUnderstand.setOnClickListener { hideNavigationOverlay() }
        binding.cardCriticalAlert.setOnClickListener {
            val currentRole = intent.getStringExtra("EXTRA_ROLE")
            val targetIntent = Intent(this, Barang::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION
                putExtra("EXTRA_ROLE", currentRole)
                putExtra(Barang.EXTRA_FILTER_LOW_STOCK, true)
            }
            startActivity(targetIntent)
        }

        fetchUserData()
    }

    override fun onStart() {
        super.onStart()
        listenToInventory()
        listenToHistory()
        checkAutoUpdate()
        UpdateManager.syncReleaseNotesToFirestore()
    }

    private fun checkAutoUpdate() {
        UpdateManager.checkForUpdate { updateInfo ->
            if (isFinishing || isDestroyed) return@checkForUpdate
            if (updateInfo.hasUpdate) {
                cachedUpdateInfo = updateInfo
                binding.viewNotifBadge.isVisible = true
            } else {
                cachedUpdateInfo = null
                binding.viewNotifBadge.isVisible = false
            }
        }
    }

    // 8. Firestore Listeners: Sinkronisasi data stok dan log riwayat secara real-time
    private fun listenToHistory() {
        historyListener?.remove()
        historyListener = db.collection("history").orderBy("timestamp", Query.Direction.DESCENDING).limit(50)
            .addSnapshotListener { snapshots, e ->
                if (e != null) return@addSnapshotListener
                if ((snapshots != null) && snapshots.isEmpty.not()) {
                    val allHistory = snapshots.toObjects(HistoryItem::class.java)
                    if (allHistory.isNotEmpty()) updateLatestHistoryView(allHistory[0])
                } else binding.tvLatestHistory.text = getString(R.string.no_data)
            }
    }

    @SuppressLint("SetTextI18n")
    private fun updateLatestHistoryView(item: HistoryItem) {
        val actionText = when (item.action) {
            "ADD" -> getString(R.string.history_add, item.itemName)
            "DELETE" -> getString(R.string.history_delete, item.itemName)
            "UPDATE_STOCK" -> getString(R.string.history_update, item.itemName, item.changeAmount)
            else -> item.action
        }
        val timeAgo = item.timestamp?.toDate()?.time?.let(::getTimeAgo) ?: getString(R.string.just_now)
        binding.tvLatestHistory.text = "$actionText ($timeAgo)"
    }

    private fun getTimeAgo(time: Long): String {
        val now = System.currentTimeMillis()
        val diff = now - time
        return when {
            diff < 60000 -> getString(R.string.just_now)
            diff < 3600000 -> "${diff / 60000} menit lalu"
            diff < 86400000 -> "${diff / 3600000} jam lalu"
            else -> getString(R.string.hari_yang_lalu, (diff / 86400000).toInt())
        }
    }

    private fun fetchUserData() {
        val currentUser = FirebaseAuth.getInstance().currentUser
        val rawEmail = currentUser?.email
        if ((currentUser != null) && !rawEmail.isNullOrBlank()) {
            val email = rawEmail.trim().lowercase(Locale.ROOT)
            db.collection("users").document(email).get()
                .addOnSuccessListener { doc ->
                    if (isFinishing || isDestroyed) return@addOnSuccessListener
                    if (doc.exists()) {
                        val gelar = doc.getString("gelar") ?: "User"
                        val nama = doc.getString("nama") ?: ""
                        binding.tvWelcomeRole.text = if (nama.isNotEmpty()) "Selamat Datang, $nama ($gelar)" else "Selamat Datang $gelar"
                    }
                }
        }
    }

    private fun listenToInventory() {
        inventoryListener?.remove()
        inventoryListener = db.collection("inventory").orderBy("nama", Query.Direction.ASCENDING)
            .addSnapshotListener { snapshots, e ->
                if (e != null) return@addSnapshotListener
                if (snapshots != null) {
                    allInventoryItems = snapshots.documents.mapNotNull { document ->
                        document.toObject(InventoryItem::class.java)?.let { document.id to it }
                    }
                    allItemsList = allInventoryItems.map { (_, item) -> item }
                    refreshInventoryUI()
                }
            }
    }

    @SuppressLint("SetTextI18n")
    private fun refreshInventoryUI() {
        binding.containerStokTerkini.removeAllViews()
        var (normalCount, criticalCount) = 0 to 0
        val displayList = allItemsList

        for (item in allItemsList) { if (item.stok > item.minStok) normalCount++ else criticalCount++ }

        if (criticalCount > 0) {
            binding.cardCriticalAlert.visibility = View.VISIBLE
            binding.tvCriticalAlertMsg.text = "Ada $criticalCount item kritis! Ketuk untuk cek"
        } else {
            binding.cardCriticalAlert.visibility = View.GONE
        }

        val totalModal = allItemsList.sumOf { it.stok * it.hargaBeli }
        val totalProfit = allItemsList.sumOf { it.stok * (it.hargaJual - it.hargaBeli) }
        binding.tvTotalModalValue.text = formatRupiah(totalModal)
        binding.tvTotalProfitValue.text = formatRupiah(totalProfit)

        updateStats(allItemsList.size, normalCount, criticalCount)
        if (displayList.isEmpty()) binding.tvEmptyStock.isVisible = true
        else { binding.tvEmptyStock.isVisible = false; for (item in displayList) addItemToView(item) }
    }

    private fun updateStats(total: Int, normal: Int, critical: Int) {
        binding.tvTotalItems.text = total.toString()
        binding.tvNormalCount.text = normal.toString()
        binding.tvCriticalCount.text = critical.toString()
    }

    private fun getFormattedStockDisplay(stok: Int, satuanUtama: String, satuanEceran: String, isiPerKemasan: Int): String {
        val sec = satuanEceran.ifEmpty { satuanUtama }
        val isi = if (isiPerKemasan > 0) isiPerKemasan else 1
        if (isi <= 1 || satuanUtama.equals(sec, ignoreCase = true)) {
            return "$stok $satuanUtama"
        }
        val boxCount = stok / isi
        val pcsCount = stok % isi
        return if (boxCount > 0 && pcsCount > 0) {
            "$boxCount $satuanUtama + $pcsCount $sec"
        } else if (boxCount > 0) {
            "$boxCount $satuanUtama"
        } else {
            "$pcsCount $sec"
        }
    }

    private fun addItemToView(item: InventoryItem) {
        val itemBinding = ItemInventoryBinding.inflate(LayoutInflater.from(this), binding.containerStokTerkini, false)
        itemBinding.tvItemName.text = item.nama
        itemBinding.tvItemCategory.text = item.kategori

        if (item.isiPerKemasan > 1 && item.satuanEceran.isNotEmpty()) {
            itemBinding.tvItemStock.text = getFormattedStockDisplay(item.stok, item.satuan, item.satuanEceran, item.isiPerKemasan)
            itemBinding.tvItemUnit.text = getString(R.string.total_stock_format, item.stok, item.satuanEceran)
        } else {
            itemBinding.tvItemStock.text = item.stok.toString()
            itemBinding.tvItemUnit.text = item.satuan
        }

        if (item.hargaJual > 0) {
            itemBinding.tvItemPrice.text = formatRupiah(item.hargaJual)
            itemBinding.tvItemPrice.isVisible = true
        } else if (item.hargaBeli > 0) {
            itemBinding.tvItemPrice.text = getString(R.string.modal_price_format, formatRupiah(item.hargaBeli))
            itemBinding.tvItemPrice.isVisible = true
        } else {
            itemBinding.tvItemPrice.isVisible = false
        }
        
        when {
            item.stok == 0 -> {
                itemBinding.tvItemStatus.text = getString(R.string.status_habis)
                itemBinding.tvItemStatus.setTextColor(ContextCompat.getColor(this, R.color.text_gray))
            }
            item.stok <= item.minStok -> {
                itemBinding.tvItemStatus.text = getString(R.string.status_kritis)
                itemBinding.tvItemStatus.setTextColor(ContextCompat.getColor(this, R.color.status_red))
            }
            else -> {
                itemBinding.tvItemStatus.text = getString(R.string.status_normal)
                itemBinding.tvItemStatus.setTextColor(ContextCompat.getColor(this, R.color.status_green))
            }
        }

        if (item.imageUrl.isNotEmpty() && !isFinishing && !isDestroyed) {
            val source = if (item.imageUrl.startsWith("local:")) File(item.imageUrl.substring(6)) else item.imageUrl
            Glide.with(this).load(source).placeholder(R.drawable.bg_border_empty).into(itemBinding.ivItemImage)
        }
        binding.containerStokTerkini.addView(itemBinding.root)
    }

    override fun onStop() { super.onStop(); inventoryListener?.remove(); historyListener?.remove() }

    private fun showNavigationOverlay() {
        isOnboardingShown = true; binding.overlayNavigasi.isVisible = true
        binding.cardNavMsg.translationY = -1000f; binding.cardNavMsg.animate().translationY(0f).setDuration(500).start()
    }

    private fun hideNavigationOverlay() {
        binding.overlayNavigasi.animate().alpha(0f).setDuration(300).withEndAction {
            binding.overlayNavigasi.isVisible = false; binding.overlayNavigasi.isClickable = false
        }.start()
    }

    // 9. Quick Update Dialog: Memperbarui stok tanpa perlu masuk ke detail barang (mendukung audit trail)
    private fun showQuickUpdateDialog(isAdding: Boolean) {
        val dialog = BottomSheetDialog(this, R.style.BottomSheetDialogTheme)
        val view = layoutInflater.inflate(R.layout.bottom_sheet_quick_stock, findViewById(android.R.id.content), false)
        dialog.setContentView(view)

        val etSearch = view.findViewById<EditText>(R.id.et_search)
        val containerResults = view.findViewById<LinearLayout>(R.id.container_results)
        val layoutInput = view.findViewById<LinearLayout>(R.id.layout_input)
        val tvSelectedName = view.findViewById<TextView>(R.id.tv_selected_name)
        val chipGroupUnit = view.findViewById<com.google.android.material.chip.ChipGroup>(R.id.chip_group_unit)
        val chipUnitMain = view.findViewById<com.google.android.material.chip.Chip>(R.id.chip_unit_main)
        val chipUnitEceran = view.findViewById<com.google.android.material.chip.Chip>(R.id.chip_unit_eceran)
        val etQuantity = view.findViewById<EditText>(R.id.et_quantity)
        val btnConfirm = view.findViewById<MaterialButton>(R.id.btn_confirm)
        
        view.findViewById<TextView>(R.id.tv_title).text = if (isAdding) "TAMBAH STOK" else "KURANGI STOK"

        var selectedItemId: String? = null; var selectedItemName: String? = null; var currentStock = 0
        var selectedItemMultiplier = 1; var selectedItemEceranName: String
        var allItemsCache = allInventoryItems
        if (allItemsCache.isEmpty()) {
            db.collection("inventory").get().addOnSuccessListener { snapshots ->
                allItemsCache = snapshots.mapNotNull { doc ->
                    doc.toObject(InventoryItem::class.java).let { doc.id to it }
                }
            }.addOnFailureListener {
                Toast.makeText(this, "Gagal memuat daftar barang: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            @SuppressLint("SetTextI18n")
            override fun afterTextChanged(s: Editable?) {
                val query = s.toString().trim().lowercase(); containerResults.removeAllViews()
                if (query.length >= 2) {
                    val filtered = allItemsCache.filter { (_, item) -> item.nama.lowercase().contains(query) }
                    if (filtered.isEmpty()) {
                        val emptyTv = TextView(this@DashboardActivity).apply { 
                            text = "Barang tidak ditemukan"; setTextColor(ContextCompat.getColor(this@DashboardActivity, R.color.text_gray))
                            gravity = android.view.Gravity.CENTER; setPadding(0, 32, 0, 32)
                        }
                        containerResults.addView(emptyTv)
                    } else {
                        for ((id, item) in filtered) {
                            val itemBinding = ItemSearchResultBinding.inflate(layoutInflater, containerResults, false)
                            val originalName = item.nama
                            if (query.isNotEmpty() && originalName.lowercase().contains(query)) {
                                val spannable = SpannableString(originalName)
                                val startPos = originalName.lowercase().indexOf(query)
                                spannable.setSpan(ForegroundColorSpan(ContextCompat.getColor(this@DashboardActivity, R.color.accent_yellow)), startPos, startPos + query.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                                itemBinding.tvSearchName.text = spannable
                            } else itemBinding.tvSearchName.text = originalName

                            val stockText = if (item.isiPerKemasan > 1 && item.satuanEceran.isNotEmpty()) {
                                "Stok: " + getFormattedStockDisplay(item.stok, item.satuan, item.satuanEceran, item.isiPerKemasan)
                            } else {
                                "Stok: ${item.stok} ${item.satuan}"
                            }
                            itemBinding.tvSearchStock.text = stockText
                            itemBinding.tvSearchCategory.text = item.kategori.uppercase()
                            if (item.imageUrl.isNotEmpty() && !isFinishing && !isDestroyed) {
                                val source = if (item.imageUrl.startsWith("local:")) File(item.imageUrl.substring(6)) else item.imageUrl
                                Glide.with(this@DashboardActivity).load(source).placeholder(R.drawable.bg_border_empty).into(itemBinding.ivSearchImage)
                            }
                            itemBinding.root.setOnClickListener {
                                selectedItemId = id; selectedItemName = item.nama; currentStock = item.stok
                                selectedItemMultiplier = if (item.isiPerKemasan > 0) item.isiPerKemasan else 1
                                selectedItemEceranName = item.satuanEceran.ifEmpty { item.satuan }
                                
                                tvSelectedName.text = "Update Stok: ${item.nama}"
                                if (selectedItemMultiplier > 1) {
                                    chipGroupUnit.visibility = View.VISIBLE
                                    chipUnitMain.text = "${item.satuan} (1 ${item.satuan} = $selectedItemMultiplier $selectedItemEceranName)"
                                    chipUnitEceran.text = "$selectedItemEceranName (Eceran)"
                                } else {
                                    chipGroupUnit.visibility = View.GONE
                                }
                                
                                layoutInput.visibility = View.VISIBLE; containerResults.removeAllViews(); etSearch.clearFocus()
                            }
                            containerResults.addView(itemBinding.root)
                        }
                    }
                } else layoutInput.visibility = View.GONE
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        btnConfirm.setOnClickListener {
            val qtyStr = etQuantity.text.toString().trim()
            val cId = selectedItemId; val cName = selectedItemName
            if (qtyStr.isNotEmpty() && (cId != null) && (cName != null)) {
                val rawQty = qtyStr.toIntOrNull()
                if (rawQty == null) {
                    Toast.makeText(this, "Jumlah harus berupa angka yang valid.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val isEceranSelected = chipGroupUnit.checkedChipId == R.id.chip_unit_eceran
                val multiplier = if (isEceranSelected || selectedItemMultiplier <= 1) 1 else selectedItemMultiplier
                val actualQtyChange = StockMath.scaledQuantity(rawQty, multiplier)
                if (actualQtyChange == null) {
                    Toast.makeText(this, "Jumlah harus lebih dari nol dan tidak melebihi batas.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                val change = if (isAdding) actualQtyChange else -actualQtyChange
                if (StockMath.updatedStock(currentStock, change) == null) Toast.makeText(this, "Stok tidak cukup atau melebihi batas!", Toast.LENGTH_SHORT).show()
                else { updateStockInFirestore(cId, cName, change); dialog.dismiss() }
            }
        }
        dialog.show()
    }

    private fun updateStockInFirestore(docId: String, itemName: String, change: Int) {
        val docRef = db.collection("inventory").document(docId)
        val historyRef = db.collection("history").document()
        val userEmail = FirebaseAuth.getInstance().currentUser?.email
        if (userEmail.isNullOrBlank()) {
            Toast.makeText(this, "Sesi login tidak valid. Silakan login kembali.", Toast.LENGTH_LONG).show()
            return
        }

        db.runTransaction { transaction ->
            val snapshot = transaction[docRef]
            val currentStock = snapshot.getLong("stok") ?: 0L
            if (currentStock !in 0..Int.MAX_VALUE.toLong()) {
                throw IllegalStateException("Data stok di luar batas yang didukung.")
            }
            val newStock = StockMath.updatedStock(currentStock.toInt(), change)
                ?: throw IllegalArgumentException("Stok tidak boleh kurang dari nol atau melebihi batas.")
            transaction.update(docRef, "stok", newStock)
            transaction.set(
                historyRef,
                HistoryItem(
                    action = "UPDATE_STOCK",
                    itemName = itemName,
                    timestamp = Timestamp.now(),
                    userEmail = userEmail,
                    changeAmount = change,
                ),
            )
        }.addOnSuccessListener {
            Toast.makeText(this, "Stok berhasil diperbarui", Toast.LENGTH_SHORT).show()
        }.addOnFailureListener {
            Toast.makeText(this, "Gagal memperbarui stok: ${it.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showExportBottomSheet() {
        if (effectiveRole?.let(RolePolicy::canViewReports) != true) {
            Toast.makeText(this, "Akses laporan hanya untuk Direktur dan Manager.", Toast.LENGTH_SHORT).show()
            return
        }

        val dialog = BottomSheetDialog(this, R.style.BottomSheetDialogTheme)
        val view = layoutInflater.inflate(R.layout.bottom_sheet_export, findViewById(android.R.id.content), false)
        dialog.setContentView(view)

        view.findViewById<View>(R.id.btn_export_pdf).setOnClickListener {
            createPdfLauncher.launch("Laporan_Stok_${SimpleDateFormat("ddMMyy", Locale.getDefault()).format(Date())}.pdf"); dialog.dismiss()
        }
        view.findViewById<View>(R.id.btn_export_history_pdf).setOnClickListener {
            createHistoryPdfLauncher.launch("Laporan_Aktivitas_${SimpleDateFormat("ddMMyy", Locale.getDefault()).format(Date())}.pdf"); dialog.dismiss()
        }
        view.findViewById<View>(R.id.btn_export_excel).setOnClickListener {
            createExcelLauncher.launch("Laporan_Stok_${SimpleDateFormat("ddMMyy", Locale.getDefault()).format(Date())}.xls"); dialog.dismiss()
        }
        view.findViewById<View>(R.id.btn_export_csv).setOnClickListener {
            createCsvLauncher.launch("Data_Mining_${SimpleDateFormat("ddMMyy", Locale.getDefault()).format(Date())}.csv"); dialog.dismiss()
        }
        dialog.show()
    }

    private fun formatRupiah(amount: Double): String {
        val formatter = java.text.NumberFormat.getCurrencyInstance(Locale.forLanguageTag("id-ID"))
        return formatter.format(amount).replace(",00", "").replace("Rp", "Rp ")
    }

    // 10. PDF System: Logika pembuatan laporan otomatis multi-halaman dengan Kop Surat resmi dan Tabel Grid
    private fun generatePdf(uri: android.net.Uri) {
        val pdfDocument = PdfDocument()
        val pageWidth = 595; val pageHeight = 842; val margin = 40f
        val paint = Paint(); val borderPaint = Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 1f }
        
        var pageNum = 1; var currentPage = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
        var canvas = currentPage.canvas; var currentY = 20f
        
        currentY = drawLetterhead(canvas, pageWidth, margin, currentY)
        paint.color = Color.BLACK; paint.textSize = 14f; paint.isFakeBoldText = true
        canvas.drawText("LAPORAN STOK INVENTARIS TERKINI", (pageWidth - paint.measureText("LAPORAN STOK INVENTARIS TERKINI")) / 2, currentY, paint)
        
        currentY += 20f; paint.textSize = 9f; paint.isFakeBoldText = false
        canvas.drawText("Dicetak pada: ${SimpleDateFormat("EEEE, dd MMMM yyyy HH:mm", Locale.forLanguageTag("id-ID")).format(Date())}", margin, currentY, paint)
        
        currentY += 25f; var (normalCount, criticalCount) = 0 to 0
        var totalModal = 0.0; var totalProfit = 0.0
        for (item in allItemsList) {
            if (item.stok <= item.minStok) criticalCount++ else normalCount++
            totalModal += item.stok * item.hargaBeli
            totalProfit += item.stok * (item.hargaJual - item.hargaBeli)
        }
        
        paint.isFakeBoldText = true; canvas.drawText("RINGKASAN:", margin, currentY, paint)
        currentY += 14f; paint.isFakeBoldText = false
        canvas.drawText("- Total Jenis Barang: ${allItemsList.size} | Normal: $normalCount | Kritis: $criticalCount", margin + 5f, currentY, paint)
        currentY += 12f
        canvas.drawText("- Total Modal Belanja: ${formatRupiah(totalModal)} | Potensi Keuntungan: ${formatRupiah(totalProfit)}", margin + 5f, currentY, paint)

        currentY += 25f; val colWidths = floatArrayOf(60f, 145f, 60f, 85f, 85f, 80f)
        val headers = arrayOf("KODE", "NAMA BARANG", "STOK", "H. BELI", "H. JUAL", "STATUS")
        drawTableRow(canvas, paint, borderPaint, margin, currentY, colWidths, headers, isH = true, tableTextSize = 8.5f)
        currentY += 22f
        
        for (item in allItemsList) {
            if (currentY > pageHeight - 160f) {
                pdfDocument.finishPage(currentPage); pageNum++
                currentPage = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                canvas = currentPage.canvas; currentY = 20f
                currentY = drawLetterhead(canvas, pageWidth, margin, currentY)
                currentY += 10f; drawTableRow(canvas, paint, borderPaint, margin, currentY, colWidths, headers, isH = true, tableTextSize = 8.5f); currentY += 22f
            }
            val status = when { item.stok == 0 -> "HABIS"; item.stok <= item.minStok -> "KRITIS"; else -> "NORMAL" }
            val hBeli = if (item.hargaBeli > 0) formatRupiah(item.hargaBeli) else "-"
            val hJual = if (item.hargaJual > 0) formatRupiah(item.hargaJual) else "-"
            val row = arrayOf(item.kodeBarang, if (item.nama.length > 18) item.nama.substring(0, 16) + ".." else item.nama, "${item.stok} ${item.satuan}", hBeli, hJual, status)
            drawTableRow(canvas, paint, borderPaint, margin, currentY, colWidths, row, false, item.stok <= item.minStok, 7.5f)
            currentY += 22f
        }
        drawBottomAndSignature(canvas, paint, pageWidth, pageHeight, margin)
        pdfDocument.finishPage(currentPage); savePdf(pdfDocument, uri)
    }

    private fun fetchAndGenerateHistoryPdf(uri: android.net.Uri) {
        db.collection("history").orderBy("timestamp", Query.Direction.DESCENDING).limit(500).get()
            .addOnSuccessListener { snapshots -> generateHistoryPdf(uri, snapshots.toObjects(HistoryItem::class.java)) }
            .addOnFailureListener { Toast.makeText(this, "Gagal mengambil data riwayat", Toast.LENGTH_SHORT).show() }
    }

    private fun generateHistoryPdf(uri: android.net.Uri, items: List<HistoryItem>) {
        val pdfDocument = PdfDocument()
        val pageWidth = 595; val pageHeight = 842; val margin = 40f
        val paint = Paint(); val borderPaint = Paint().apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 1f }
        
        var pageNum = 1; var currentPage = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
        var canvas = currentPage.canvas; var currentY = 20f
        
        currentY = drawLetterhead(canvas, pageWidth, margin, currentY)
        paint.color = Color.BLACK; paint.textSize = 14f; paint.isFakeBoldText = true
        canvas.drawText("LOG RIWAYAT TRANSAKSI & AKTIVITAS", (pageWidth - paint.measureText("LOG RIWAYAT TRANSAKSI & AKTIVITAS")) / 2, currentY, paint)
        
        currentY += 30f; val colWidths = floatArrayOf(105f, 125f, 85f, 140f, 60f)
        val headers = arrayOf("TANGGAL/JAM", "USER", "AKTIVITAS", "ITEM", "QTY")
        drawTableRow(canvas, paint, borderPaint, margin, currentY, colWidths, headers, isH = true, tableTextSize = 8.5f)
        currentY += 22f
        
        paint.isFakeBoldText = false; val sdf = SimpleDateFormat("dd/MM/yy HH:mm", Locale.getDefault())
        for (item in items) {
            if (currentY > pageHeight - 160f) {
                pdfDocument.finishPage(currentPage); pageNum++
                currentPage = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create())
                canvas = currentPage.canvas; currentY = 20f
                currentY = drawLetterhead(canvas, pageWidth, margin, currentY)
                currentY += 10f; drawTableRow(canvas, paint, borderPaint, margin, currentY, colWidths, headers, isH = true, tableTextSize = 8.5f); currentY += 22f
            }
            val date = item.timestamp?.toDate()?.let(sdf::format) ?: "-"
            val user = if (item.userEmail.length > 20) item.userEmail.substring(0, 18) + ".." else item.userEmail
            val itm = if (item.itemName.length > 20) item.itemName.substring(0, 18) + ".." else item.itemName
            val qty = if (item.changeAmount != 0) (if (item.changeAmount > 0) "+" else "") + item.changeAmount else "-"
            val row = arrayOf(date, user, item.action, itm, qty)
            drawTableRow(canvas, paint, borderPaint, margin, currentY, colWidths, row, false, tableTextSize = 7.5f)
            currentY += 22f
        }
        drawBottomAndSignature(canvas, paint, pageWidth, pageHeight, margin)
        pdfDocument.finishPage(currentPage); savePdf(pdfDocument, uri)
    }

    private fun drawLetterhead(canvas: android.graphics.Canvas, pageWidth: Int = 595, margin: Float = 40f, y: Float): Float {
        var cY = y; val bitmap = BitmapFactory.decodeResource(resources, R.drawable.header_res)
        if (bitmap != null) {
            val hW = pageWidth - (margin * 2); val hH = (bitmap.height.toFloat() / bitmap.width.toFloat()) * hW
            canvas.drawBitmap(bitmap, null, Rect(margin.toInt(), cY.toInt(), (margin + hW).toInt(), (cY + hH).toInt()), null)
            cY += hH + 5f; val p = Paint().apply { color = Color.BLACK; strokeWidth = 2f }
            canvas.drawLine(margin, cY, pageWidth - margin, cY, p); cY += 25f
        }
        return cY
    }

    private fun drawBottomAndSignature(canvas: android.graphics.Canvas, paint: Paint, pageWidth: Int, pageHeight: Int = 842, margin: Float) {
        val bitmap = BitmapFactory.decodeResource(resources, R.drawable.bottom_res)
        if (bitmap != null) {
            val bW = pageWidth - (margin * 2); val bH = (bitmap.height.toFloat() / bitmap.width.toFloat()) * bW
            val bY = pageHeight - bH - 15f
            canvas.drawBitmap(bitmap, null, Rect(margin.toInt(), bY.toInt(), (margin + bW).toInt(), (bY + bH).toInt()), null)
        }
        paint.color = Color.BLACK; paint.textSize = 10f; paint.isFakeBoldText = false
        val sY = pageHeight - 145f; val sX = pageWidth - 210f
        canvas.drawText("Mengetahui,", sX + 45f, sY, paint); paint.isFakeBoldText = true
        canvas.drawText("Direktur CV Buana Tirta Prakarsa", sX, sY + 15f, paint); paint.isFakeBoldText = false
        canvas.drawText("( __________________________ )", sX + 5f, sY + 70f, paint)
    }

    private fun drawTableRow(canvas: android.graphics.Canvas, paint: Paint, borderP: Paint, startX: Float, y: Float, colW: FloatArray, data: Array<String>, isH: Boolean, isC: Boolean = false, tableTextSize: Float = 8f) {
        var cX = startX; paint.textSize = tableTextSize
        if (isH) { val bgP = Paint().apply { color = "#E0E0E0".toColorInt(); style = Paint.Style.FILL }; canvas.drawRect(startX, y - 16f, startX + colW.sum(), y + 6f, bgP) }
        for (i in data.indices) {
            canvas.drawRect(cX, y - 16f, cX + colW[i], y + 6f, borderP); paint.isFakeBoldText = isH
            paint.color = if (!isH && isC && i == data.size - 1) Color.RED else Color.BLACK
            val tw = paint.measureText(data[i]); val xP = if (tw > colW[i] - 4f) cX + 2f else cX + (colW[i] - tw) / 2
            canvas.drawText(data[i], xP, y, paint); cX += colW[i]
        }
    }

    private fun savePdf(pdfDocument: PdfDocument, uri: android.net.Uri) {
        try { this.contentResolver.openOutputStream(uri)?.use { os -> pdfDocument.writeTo(os); Toast.makeText(this, "Laporan berhasil disimpan", Toast.LENGTH_SHORT).show() }
        } catch (_: Exception) { Toast.makeText(this, "Gagal menyimpan laporan", Toast.LENGTH_SHORT).show() } finally { pdfDocument.close() }
    }

    private fun generateExcel(uri: android.net.Uri) {
        val sb = StringBuilder().append("<html><body><table border='1'><tr><th>Nama Barang</th><th>Stok</th><th>Satuan</th><th>Harga Beli (Modal)</th><th>Harga Jual</th><th>Total Value Modal</th><th>Kategori</th><th>Kode</th></tr>")
        for (item in allItemsList) {
            val totalModalItem = item.stok * item.hargaBeli
            sb.append("<tr><td>${item.nama}</td><td>${item.stok}</td><td>${item.satuan}</td><td>${item.hargaBeli}</td><td>${item.hargaJual}</td><td>$totalModalItem</td><td>${item.kategori}</td><td>${item.kodeBarang}</td></tr>")
        }
        saveStringToFile(uri, sb.append("</table></body></html>").toString(), "Excel")
    }

    private fun generateCsv(uri: android.net.Uri) {
        val sb = StringBuilder().append("nama_barang,stok,satuan,harga_beli,harga_jual,total_modal,kategori,kode_barang\n")
        for (item in allItemsList) {
            val totalModalItem = item.stok * item.hargaBeli
            sb.append("${item.nama},${item.stok},${item.satuan},${item.hargaBeli},${item.hargaJual},$totalModalItem,${item.kategori},${item.kodeBarang}\n")
        }
        saveStringToFile(uri, sb.toString(), "CSV")
    }

    private fun saveStringToFile(uri: android.net.Uri, content: String, type: String) {
        try { this.contentResolver.openOutputStream(uri)?.use { os -> os.write(content.toByteArray()); Toast.makeText(this, "$type berhasil disimpan", Toast.LENGTH_SHORT).show() }
        } catch (_: Exception) { Toast.makeText(this, "$type Gagal disimpan", Toast.LENGTH_SHORT).show() }
    }

    private fun setupBottomNavigation() {
        binding.bottomNav.setOnItemSelectedListener(null)
        binding.bottomNav.selectedItemId = R.id.menu_beranda
        binding.bottomNav.setOnItemSelectedListener { item: MenuItem ->
            when (item.itemId) {
                R.id.menu_beranda -> true
                R.id.menu_barang -> {
                    startTabActivity(Barang::class.java)
                    true
                }
                R.id.menu_riwayat -> {
                    startTabActivity(HistoryActivity::class.java)
                    true
                }
                R.id.menu_profil -> {
                    startTabActivity(MenuActivity::class.java)
                    true
                }
                else -> false
            }
        }
    }

    override fun onResume() {
        super.onResume()
        setupBottomNavigation()
    }
}
