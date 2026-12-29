package com.thelight.inventorybuanaapp

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.Spannable
import android.text.SpannableString
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import com.bumptech.glide.Glide
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.thelight.inventorybuanaapp.databinding.ActivityBarangBinding
import com.thelight.inventorybuanaapp.databinding.ItemCategoryFilterBinding
import com.thelight.inventorybuanaapp.databinding.ItemInventoryBinding
import java.io.File
import java.util.Locale

class Barang : BaseActivity() {

    companion object {
        const val EXTRA_FILTER_LOW_STOCK = "EXTRA_FILTER_LOW_STOCK"
    }

    private lateinit var binding: ActivityBarangBinding
    private val db = FirebaseFirestore.getInstance()
    private var inventoryListener: ListenerRegistration? = null
    
    // Simpan data aslinya (Snapshot) agar punya ID dokumen
    private var allSnapshots = mutableListOf<DocumentSnapshot>()
    private var allItems = mutableListOf<InventoryItem>()
    
    // State management untuk fitur edit stok
    private var expandedItemId: String? = null
    private var expandedItemBinding: ItemInventoryBinding? = null
    private val pendingChanges = mutableMapOf<String, Int>() // DocID -> Change Amount
    private var effectiveRole: AppRole? = null
    private var isSavingChanges = false

    private var currentSearchQuery = ""
    private var selectedCategory: String? = null
    
    // Sort and Quick Filter States
    private var currentSortType = "NAME" // NAME, STOCK_LOW, STOCK_HIGH
    private var showOnlyLowStock = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        binding = ActivityBarangBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupBackPress()
        setupBottomNavigation()
        setupSearch()
        applyIntentFilter(intent)

        binding.btnFilter.setOnClickListener {
            showFilterBottomSheet()
        }
        
        binding.fabEditList.isVisible = false
        binding.fabAdd.isVisible = false
        binding.fabEditList.setOnClickListener {
            if ((effectiveRole?.let(RolePolicy::canManageInventory) == true) && (expandedItemId != null)) {
                val intent = Intent(this, EditBarangActivity::class.java)
                intent.putExtra("EXTRA_DOC_ID", expandedItemId)
                startActivity(intent)
            }
        }

        requireEffectiveRole { role ->
            effectiveRole = role
            binding.fabAdd.isVisible = RolePolicy.canManageInventory(role)
            filterAndDisplay()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntentFilter(intent)
    }

    private fun applyIntentFilter(incomingIntent: Intent?) {
        if (incomingIntent?.getBooleanExtra(EXTRA_FILTER_LOW_STOCK, false) == true) {
            selectedCategory = null
            currentSearchQuery = ""
            binding.etSearchBarang.text?.clear()
            showOnlyLowStock = true
            incomingIntent.removeExtra(EXTRA_FILTER_LOW_STOCK)
            filterAndDisplay()
        }
    }

    override fun onStart() {
        super.onStart()
        listenToInventory()
    }

    private fun commitChanges() {
        if (pendingChanges.isEmpty() || isSavingChanges) return

        val changes = pendingChanges.toMap()
        val userEmail = FirebaseAuth.getInstance().currentUser?.email
        if (userEmail.isNullOrBlank()) {
            Toast.makeText(this, "Sesi login tidak valid. Silakan login kembali.", Toast.LENGTH_LONG).show()
            return
        }

        isSavingChanges = true
        val itemReferences = changes.keys.associateWith { db.collection("inventory").document(it) }
        val historyReferences = changes.keys.associateWith { db.collection("history").document() }
        db.runTransaction { transaction ->
            val snapshots = itemReferences.mapValues { (_, reference) -> transaction[reference] }
            for ((docId, change) in changes) {
                val snapshot = snapshots.getValue(docId)
                val currentStock = snapshot.getLong("stok") ?: 0L
                if (currentStock !in 0..Int.MAX_VALUE.toLong()) {
                    throw IllegalStateException("Data stok di luar batas yang didukung.")
                }
                val newStock = StockMath.updatedStock(currentStock.toInt(), change)
                    ?: throw IllegalArgumentException("Stok tidak boleh kurang dari nol atau melebihi batas.")
                transaction.update(itemReferences.getValue(docId), "stok", newStock)
                transaction.set(
                    historyReferences.getValue(docId),
                    HistoryItem(
                        action = "UPDATE_STOCK",
                        itemName = snapshot.getString("nama") ?: "Unknown",
                        timestamp = Timestamp.now(),
                        userEmail = userEmail,
                        changeAmount = change,
                    ),
                )
            }
        }.addOnSuccessListener {
            isSavingChanges = false
            Toast.makeText(this, getString(R.string.stok_berhasil_diperbarui), Toast.LENGTH_SHORT).show()
            for ((docId, change) in changes) {
                if (pendingChanges[docId] == change) {
                    pendingChanges.remove(docId)
                }
            }
            filterAndDisplay()
        }.addOnFailureListener {
            isSavingChanges = false
            Toast.makeText(this, getString(R.string.gagal_memperbarui_stok), Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupBackPress() {
        var backPressedTime: Long = 0
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(enabled = true) {
                override fun handleOnBackPressed() {
                    if ((backPressedTime + 2000) > System.currentTimeMillis()) {
                        finishAffinity()
                    } else {
                        Toast.makeText(
                            this@Barang,
                            "Pencet sekali lagi untuk keluar",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                    backPressedTime = System.currentTimeMillis()
                }
            },
        )
    }

    override fun onResume() {
        super.onResume()
        setupBottomNavigation()
    }

    private fun setupBottomNavigation() {
        binding.bottomNav.setOnItemSelectedListener(null)
        binding.bottomNav.selectedItemId = R.id.menu_barang
        binding.bottomNav.setOnItemSelectedListener { item: MenuItem ->
            when(item.itemId) {
                R.id.menu_beranda -> {
                    startTabActivity(DashboardActivity::class.java)
                    true
                }
                R.id.menu_barang -> true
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

        binding.fabAdd.setOnClickListener {
            startActivity(Intent(this, TambahBarangActivity::class.java))
        }
    }

    private fun setupSearch() {
        binding.etSearchBarang.addTextChangedListener(
            object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    currentSearchQuery = s.toString().trim().lowercase(Locale.getDefault())

                    binding.btnClearSearch.isVisible = currentSearchQuery.isNotEmpty()

                    filterAndDisplay()
                }

                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            },
        )

        binding.btnClearSearch.setOnClickListener {
            binding.etSearchBarang.text.clear()
            currentSearchQuery = ""
            filterAndDisplay()
        }
    }

    private fun listenToInventory() {
        inventoryListener?.remove() // Tutup listener lama jika ada agar tidak duplikat
        inventoryListener = db.collection("inventory")
            .orderBy("nama", Query.Direction.ASCENDING)
            .addSnapshotListener { snapshots, e ->
                if (e != null) return@addSnapshotListener

                if (snapshots != null) {
                    allSnapshots = snapshots.documents.toMutableList()
                    allItems = snapshots.toObjects(InventoryItem::class.java).toMutableList()
                    filterAndDisplay()
                }
            }
    }

    override fun onStop() {
        super.onStop()
        inventoryListener?.remove()
    }

    private fun filterAndDisplay() {
        binding.containerSemuaBarang.removeAllViews()
        binding.fabEditList.isVisible = false
        binding.fabAdd.isVisible = (expandedItemId == null) && (effectiveRole?.let(RolePolicy::canManageInventory) == true)
        
        // 1. Create a list of pairs (Index, Item) for easier filtering and sorting
        val filteredList = mutableListOf<Pair<Int, InventoryItem>>()
        for (i in allItems.indices) {
            val item = allItems[i]
            
            val matchesCategory = (selectedCategory == null) || (item.kategori == selectedCategory)
            val matchesSearch = currentSearchQuery.isEmpty() || item.nama.lowercase(Locale.getDefault()).contains(currentSearchQuery)
            
            // Low Stock Filter: Status Habis (0) or Status Kritis (<= minStok)
            val isLowStock = item.stok <= item.minStok
            val matchesLowStock = !showOnlyLowStock || isLowStock
            
            if (matchesCategory && matchesSearch && matchesLowStock) {
                filteredList.add(i to item)
            }
        }

        // 2. Apply Sorting
        when (currentSortType) {
            "NAME" -> filteredList.sortBy { (_, item) -> item.nama.lowercase(Locale.getDefault()) }
            "STOCK_LOW" -> filteredList.sortBy { (_, item) -> item.stok }
            "STOCK_HIGH" -> filteredList.sortByDescending { (_, item) -> item.stok }
        }

        binding.tvEmptySearch.isVisible = filteredList.isEmpty()

        // 3. Render Views
        for ((originalIndex, _) in filteredList) {
            addItemToView(allSnapshots[originalIndex], allItems[originalIndex], currentSearchQuery)
        }
    }

    private fun addItemToView(snapshot: DocumentSnapshot, item: InventoryItem, query: String) {
        val docId = snapshot.id
        val itemBinding = ItemInventoryBinding.inflate(LayoutInflater.from(this), binding.containerSemuaBarang, false)
        
        // --- Setup Data Teks ---
        val originalName = item.nama
        if (query.isNotEmpty() && originalName.lowercase(Locale.getDefault()).contains(query)) {
            val spannable = SpannableString(originalName)
            val startPos = originalName.lowercase(Locale.getDefault()).indexOf(query)
            val endPos = startPos + query.length
            val yellowColor = ContextCompat.getColor(this, R.color.accent_yellow)
            spannable.setSpan(ForegroundColorSpan(yellowColor), startPos, endPos, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            itemBinding.tvItemName.text = spannable
        } else {
            itemBinding.tvItemName.text = originalName
        }

        itemBinding.tvItemCode.text = item.kodeBarang
        itemBinding.tvItemCategory.text = item.kategori
        itemBinding.tvItemUnit.text = item.satuan
        
        if (item.hargaJual > 0) {
            itemBinding.tvItemPrice.text = formatRupiah(item.hargaJual)
            itemBinding.tvItemPrice.isVisible = true
        } else if (item.hargaBeli > 0) {
            itemBinding.tvItemPrice.text = getString(R.string.modal_price_format, formatRupiah(item.hargaBeli))
            itemBinding.tvItemPrice.isVisible = true
        } else {
            itemBinding.tvItemPrice.isVisible = false
        }
        
        val change = pendingChanges[docId] ?: 0
        updateItemStockUI(itemBinding, item, change)

        // --- Setup Gambar DENGAN LIFECYCLE CHECK ---
        if (item.imageUrl.isNotEmpty() && !isFinishing && !isDestroyed) {
            if (item.imageUrl.startsWith("local:")) {
                val localFile = File(item.imageUrl.substring(6))
                if (localFile.exists()) {
                    Glide.with(this).load(localFile).placeholder(R.drawable.bg_border_empty).into(itemBinding.ivItemImage)
                }
            } else {
                Glide.with(this).load(item.imageUrl).placeholder(R.drawable.bg_border_empty).into(itemBinding.ivItemImage)
            }
        }

        // --- Logika Expand / Action Area ---
        if (expandedItemId == docId) {
            itemBinding.layoutAction.isVisible = true
            binding.fabEditList.isVisible = effectiveRole?.let(RolePolicy::canManageInventory) == true
            binding.fabAdd.isVisible = false
            expandedItemBinding = itemBinding
        } else {
            itemBinding.layoutAction.isVisible = false
        }

        itemBinding.layoutMainInfo.setOnClickListener {
            if (expandedItemId == docId) {
                // Collapse current
                expandedItemId = null
                itemBinding.layoutAction.isVisible = false
                binding.fabEditList.isVisible = false
                binding.fabAdd.isVisible = effectiveRole?.let(RolePolicy::canManageInventory) == true
                expandedItemBinding = null
                hideKeyboard(itemBinding.etChangeInput)
            } else {
                // Collapse previous if any
                expandedItemBinding?.let {
                    it.layoutAction.isVisible = false
                    hideKeyboard(it.etChangeInput)
                }
                // Expand new
                expandedItemId = docId
                itemBinding.layoutAction.isVisible = true
                binding.fabEditList.isVisible = effectiveRole?.let(RolePolicy::canManageInventory) == true
                binding.fabAdd.isVisible = false
                expandedItemBinding = itemBinding
            }
        }

        itemBinding.btnTambah.isVisible = effectiveRole?.let(RolePolicy::canAdjustStock) == true
        itemBinding.btnKurangi.isVisible = effectiveRole?.let(RolePolicy::canAdjustStock) == true
        itemBinding.btnTambah.setOnClickListener {
            startOperation(itemBinding, docId, isTambah = true)
        }

        itemBinding.btnKurangi.setOnClickListener {
            startOperation(itemBinding, docId, isTambah = false)
        }

        // --- Keyboard Mode Logic ---
        itemBinding.etChangeInput.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    val input = s.toString()
                    val value = input.toIntOrNull() ?: 0
                    val op = (itemBinding.etChangeInput.tag as? String) ?: "ADD"
                    val sign = if (op == "ADD") "+" else "-"
                    itemBinding.tvChangeCount.text = getString(R.string.stock_change_ui, sign, value)
                }

                override fun afterTextChanged(s: Editable?) {}
            },
        )

        itemBinding.etChangeInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                applyManualInput(itemBinding, docId, item)
                finishKeyboardInput(itemBinding)
                true
            } else {
                false
            }
        }

        itemBinding.etChangeInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                applyManualInput(itemBinding, docId, item)
                finishKeyboardInput(itemBinding)
            }
        }

        binding.containerSemuaBarang.addView(itemBinding.root)
    }

    private fun startOperation(itemBinding: ItemInventoryBinding, docId: String, isTambah: Boolean) {
        // Jangan sembunyikan tvChangeCount agar user lihat sign (+/-)
        itemBinding.tvChangeCount.isVisible = true 
        itemBinding.etChangeInput.isVisible = true
        
        // Buat teks EditText transparan agar yang terlihat hanya TextView di bawahnya
        itemBinding.etChangeInput.setTextColor(Color.TRANSPARENT)
        // Pastikan hint juga transparan (meskipun sudah dihapus di XML, untuk jaga-jaga)
        itemBinding.etChangeInput.setHintTextColor(Color.TRANSPARENT)
        
        val op = if (isTambah) "ADD" else "SUB"
        itemBinding.etChangeInput.tag = op
        
        val sign = if (isTambah) "+" else "-"
        val currentChange = pendingChanges[docId] ?: 0
        val absVal = kotlin.math.abs(currentChange)
        
        itemBinding.tvChangeCount.text = getString(R.string.stock_change_ui, sign, absVal)
        itemBinding.etChangeInput.setText(if (absVal != 0) absVal.toString() else "")
        itemBinding.etChangeInput.requestFocus()
        showKeyboard(itemBinding.etChangeInput)
    }

    // State to prevent duplicate dialogs
    private var isDialogShowing = false

    private fun applyManualInput(itemBinding: ItemInventoryBinding, docId: String, item: InventoryItem) {
        if (isDialogShowing) return

        val inputStr = itemBinding.etChangeInput.text.toString()
        val value = inputStr.toIntOrNull() ?: 0
        if (value <= 0) {
            updateItemStockUI(itemBinding, item, 0)
            return
        }

        val op = (itemBinding.etChangeInput.tag as? String) ?: "ADD"
        val isTambah = op == "ADD"

        showSaveConfirmationDialog(itemBinding, docId, item, value, isTambah)
    }

    private fun showSaveConfirmationDialog(
        itemBinding: ItemInventoryBinding,
        docId: String,
        item: InventoryItem,
        rawValue: Int,
        isTambah: Boolean,
    ) {
        isDialogShowing = true

        val multiplier = if (item.isiPerKemasan > 1) item.isiPerKemasan else 1
        val eceranName = item.satuanEceran.ifEmpty { item.satuan }

        if (multiplier > 1) {
            val opText = if (isTambah) "menambah" else "mengurangi"
            val options = arrayOf(
                "${item.satuan} (1 ${item.satuan} = $multiplier $eceranName)",
                "$eceranName (Eceran)",
            )

            MaterialAlertDialogBuilder(this, R.style.CustomAlertDialog)
                .setTitle("Pilih Satuan Perubahan Stok")
                .setMessage("Anda akan $opText $rawValue unit ${item.nama}. Pilih satuan yang digunakan:")
                .setItems(options) { _, which ->
                    isDialogShowing = false
                    val chosenMultiplier = if (which == 0) multiplier else 1
                    val actualQtyChange = rawValue * chosenMultiplier
                    val newChange = if (isTambah) actualQtyChange else -actualQtyChange

                    if (StockMath.updatedStock(item.stok, newChange) != null) {
                        pendingChanges[docId] = newChange
                        updateItemStockUI(itemBinding, item, newChange)
                        commitChanges()
                    } else {
                        updateItemStockUI(itemBinding, item, 0)
                        Toast.makeText(this, getString(R.string.stok_tidak_bisa_kurang_dari_0), Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton(getString(R.string.btn_batal)) { _, _ ->
                    isDialogShowing = false
                    pendingChanges.remove(docId)
                    updateItemStockUI(itemBinding, item, 0)
                }
                .setCancelable(false)
                .show()
        } else {
            val newChange = if (isTambah) rawValue else -rawValue
            MaterialAlertDialogBuilder(this, R.style.CustomAlertDialog)
                .setTitle(getString(R.string.simpan_perubahan))
                .setMessage("Apakah Anda ingin menyimpan perubahan stok ini (${if (isTambah) "+" else ""}$newChange ${item.satuan})?")
                .setCancelable(false)
                .setPositiveButton(getString(R.string.btn_tambahkan)) { _, _ ->
                    isDialogShowing = false
                    pendingChanges[docId] = newChange
                    updateItemStockUI(itemBinding, item, newChange)
                    commitChanges()
                }
                .setNegativeButton(getString(R.string.btn_batal)) { _, _ ->
                    isDialogShowing = false
                    pendingChanges.remove(docId)
                    updateItemStockUI(itemBinding, item, 0)
                }
                .show()
        }
    }

    private fun finishKeyboardInput(itemBinding: ItemInventoryBinding) {
        itemBinding.etChangeInput.isVisible = false
        itemBinding.tvChangeCount.isVisible = true
        hideKeyboard(itemBinding.etChangeInput)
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

    private fun updateItemStockUI(itemBinding: ItemInventoryBinding, item: InventoryItem, change: Int) {
        val finalStock = item.stok + change
        if (item.isiPerKemasan > 1 && item.satuanEceran.isNotEmpty()) {
            itemBinding.tvItemStock.text = getFormattedStockDisplay(finalStock, item.satuan, item.satuanEceran, item.isiPerKemasan)
            itemBinding.tvItemUnit.text = getString(R.string.total_stock_format, finalStock, item.satuanEceran)
        } else {
            itemBinding.tvItemStock.text = finalStock.toString()
            itemBinding.tvItemUnit.text = item.satuan
        }
        
        val sign = if (change > 0) "+" else ""
        itemBinding.tvChangeCount.text = getString(R.string.stock_change_ui, sign, change)
        
        updateItemStatusUI(itemBinding, finalStock, item.minStok)
    }

    private fun showKeyboard(view: View) {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        @Suppress("DEPRECATION")
        imm.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun updateItemStatusUI(itemBinding: ItemInventoryBinding, stock: Int, minStok: Int) {
        when {
            stock == 0 -> {
                itemBinding.tvItemStatus.text = getString(R.string.status_habis)
                itemBinding.tvItemStatus.setTextColor(ContextCompat.getColor(this, R.color.text_gray))
            }
            stock <= minStok -> {
                itemBinding.tvItemStatus.text = getString(R.string.status_kritis)
                itemBinding.tvItemStatus.setTextColor(ContextCompat.getColor(this, R.color.status_red))
            }
            else -> {
                itemBinding.tvItemStatus.text = getString(R.string.status_normal)
                itemBinding.tvItemStatus.setTextColor(ContextCompat.getColor(this, R.color.status_green))
            }
        }
    }

    private fun showFilterBottomSheet() {
        val dialog = BottomSheetDialog(this, R.style.BottomSheetDialogTheme)
        val dialogView = layoutInflater.inflate(R.layout.bottom_sheet_filter, findViewById(android.R.id.content), false)
        
        val containerCategories = dialogView.findViewById<android.widget.LinearLayout>(R.id.container_categories)
        val btnReset = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_reset_filter)
        
        // Sorting UI
        val chipGroupSort = dialogView.findViewById<com.google.android.material.chip.ChipGroup>(R.id.chip_group_sort)
        when (currentSortType) {
            "NAME" -> chipGroupSort.check(R.id.chip_sort_name)
            "STOCK_LOW" -> chipGroupSort.check(R.id.chip_sort_stock_low)
            "STOCK_HIGH" -> chipGroupSort.check(R.id.chip_sort_stock_high)
        }
        
        @Suppress("DEPRECATION")
        chipGroupSort.setOnCheckedChangeListener { _, checkedId ->
            currentSortType = when (checkedId) {
                R.id.chip_sort_stock_low -> "STOCK_LOW"
                R.id.chip_sort_stock_high -> "STOCK_HIGH"
                else -> "NAME"
            }
            filterAndDisplay()
        }
        
        // Low Stock Switch
        val switchLowStock = dialogView.findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.switch_low_stock)
        switchLowStock.isChecked = showOnlyLowStock
        switchLowStock.setOnCheckedChangeListener { _, isChecked ->
            showOnlyLowStock = isChecked
            filterAndDisplay()
        }

        // Categories UI
        val categories = allItems.asSequence().map { it.kategori }.distinct().sorted().toList()
        for (category in categories) {
            val itemBinding = ItemCategoryFilterBinding.inflate(layoutInflater, containerCategories, false)
            itemBinding.cbCategory.text = category
            itemBinding.cbCategory.isChecked = (category == selectedCategory)

            itemBinding.cardCategory.setOnClickListener {
                selectedCategory = if (selectedCategory == category) null else category
                filterAndDisplay()
                dialog.dismiss()
            }
            containerCategories.addView(itemBinding.root)
        }

        btnReset.setOnClickListener {
            selectedCategory = null
            currentSortType = "NAME"
            showOnlyLowStock = false
            filterAndDisplay()
            dialog.dismiss()
        }

        dialog.setContentView(dialogView)
        dialog.show()
    }

    private fun formatRupiah(amount: Double): String {
        val formatter = java.text.NumberFormat.getCurrencyInstance(Locale.forLanguageTag("id-ID"))
        return formatter.format(amount).replace(",00", "").replace("Rp", "Rp ")
    }
}
