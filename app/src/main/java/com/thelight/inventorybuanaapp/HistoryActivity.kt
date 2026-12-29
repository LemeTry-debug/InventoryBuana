package com.thelight.inventorybuanaapp

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.graphics.toColorInt
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.thelight.inventorybuanaapp.databinding.ActivityHistoryBinding
import com.thelight.inventorybuanaapp.databinding.ItemHistoryChatBinding
import com.thelight.inventorybuanaapp.databinding.ItemHistoryDateBinding
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryActivity : BaseActivity() {

    private lateinit var binding: ActivityHistoryBinding
    private val db = FirebaseFirestore.getInstance()
    private var historyListener: ListenerRegistration? = null
    
    private val historyList = mutableListOf<Any>() // Can be HistoryItem or String (date)
    private val userCache = mutableMapOf<String, Triple<String, String, String>>() // Email -> Triple(Nama, Gelar, ProfileUrl)
    private var rawHistoryList = mutableListOf<Pair<String, HistoryItem>>() // DocId to HistoryItem

    private var selectedActionFilter = "ALL" // ALL, ADD, UPDATE_STOCK, DELETE
    private var selectedTimeFilter = "ALL" // ALL, TODAY, 7DAYS, 30DAYS
    private var isAuthorizedForDelete = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupHeaderButtons()
        checkUserRoleAuthorization()
        setupBottomNavigation()
        setupRecyclerView()
        fetchHistoryData()
        setupJumpToBottom()

        binding.fabAdd.setOnClickListener {
            startActivity(Intent(this, TambahBarangActivity::class.java))
        }
    }

    private fun setupHeaderButtons() {
        binding.btnFilterHistory.setOnClickListener {
            showFilterBottomSheet()
        }
        binding.btnDeleteHistory.setOnClickListener {
            showDeleteHistoryOptionsDialog()
        }
    }

    private fun checkUserRoleAuthorization() {
        requireEffectiveRole { role ->
            isAuthorizedForDelete = RolePolicy.canDeleteInventory(role)
            binding.btnDeleteHistory.isVisible = isAuthorizedForDelete
            binding.fabAdd.isVisible = false
        }
    }

    private fun setupJumpToBottom() {
        binding.fabJumpBottom.setOnClickListener {
            if (historyList.isNotEmpty()) {
                binding.rvHistory.smoothScrollToPosition(historyList.size - 1)
            }
        }

        binding.rvHistory.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    val layoutManager = recyclerView.layoutManager as LinearLayoutManager
                    val lastVisiblePosition = layoutManager.findLastVisibleItemPosition()
                    if (lastVisiblePosition < (historyList.size - 2)) {
                        binding.fabJumpBottom.show()
                    } else {
                        binding.fabJumpBottom.hide()
                    }
                }
            },
        )
    }

    private fun setupRecyclerView() {
        val layoutManager = LinearLayoutManager(this)
        binding.rvHistory.layoutManager = layoutManager
        binding.rvHistory.adapter = HistoryAdapter(
            items = historyList,
            users = userCache,
        )
    }

    private fun fetchHistoryData() {
        historyListener?.remove()
        historyListener = db.collection("history")
            .orderBy("timestamp", Query.Direction.ASCENDING)
            .addSnapshotListener { snapshots, e ->
                if (e != null) return@addSnapshotListener

                if (snapshots != null) {
                    rawHistoryList.clear()
                    for (doc in snapshots.documents) {
                        val item = doc.toObject(HistoryItem::class.java) ?: continue
                        rawHistoryList.add(doc.id to item)
                    }
                    filterAndDisplayHistory()
                }
            }
    }

    override fun onStop() {
        super.onStop()
        historyListener?.remove()
    }

    private fun filterAndDisplayHistory() {
        historyList.clear()

        val nowMs = System.currentTimeMillis()
        val todayStartMs = getStartOfDayMs()
        val sevenDaysAgoMs = nowMs - (7L * 24 * 60 * 60 * 1000)
        val thirtyDaysAgoMs = nowMs - (30L * 24 * 60 * 60 * 1000)

        val filteredItems = rawHistoryList.asSequence().map { (_, item) -> item }.filter { item ->
            // 1. Action Filter
            val matchesAction = when (selectedActionFilter) {
                "ADD" -> item.action == "ADD"
                "UPDATE_STOCK" -> (item.action == "UPDATE_STOCK") || (item.action == "UPDATE")
                "DELETE" -> item.action == "DELETE"
                else -> true
            }

            // 2. Time Filter
            val itemMs = item.timestamp?.toDate()?.time ?: 0L
            val matchesTime = when (selectedTimeFilter) {
                "TODAY" -> itemMs >= todayStartMs
                "7DAYS" -> itemMs >= sevenDaysAgoMs
                "30DAYS" -> itemMs >= thirtyDaysAgoMs
                else -> true
            }

            matchesAction && matchesTime
        }.toList()

        if (filteredItems.isEmpty()) {
            binding.tvEmptyHistory.isVisible = true
        } else {
            binding.tvEmptyHistory.isVisible = false
            groupHistoryByDate(filteredItems)
        }

        @SuppressLint("NotifyDataSetChanged")
        binding.rvHistory.adapter?.notifyDataSetChanged()
    }

    private fun getStartOfDayMs(): Long {
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun groupHistoryByDate(items: List<HistoryItem>) {
        val sdf = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
        @Suppress("DEPRECATION")
        val displayFormat = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.forLanguageTag("id-ID"))
        var lastDate = ""

        for (item in items) {
            val itemDate = item.timestamp?.toDate()?.let(sdf::format) ?: ""

            if (itemDate != lastDate) {
                val dateLabel = when (itemDate) {
                    sdf.format(Date()) -> getString(R.string.hari_ini)
                    sdf.format(Date(System.currentTimeMillis() - 86400000)) -> "Kemarin"
                    else -> item.timestamp?.toDate()?.let(displayFormat::format) ?: ""
                }
                if (dateLabel.isNotEmpty()) {
                    historyList.add(dateLabel)
                }
                lastDate = itemDate
            }
            historyList.add(item)

            // Pre-fetch user data if not in cache
            val email = item.userEmail.trim().lowercase(Locale.ROOT)
            if (email.isNotEmpty() && !userCache.containsKey(email)) {
                fetchUserData(email)
            }
        }
    }

    private fun fetchUserData(email: String) {
        val normalizedEmail = email.trim().lowercase(Locale.ROOT)
        db.collection("users").document(normalizedEmail).get().addOnSuccessListener { doc ->
            if (doc != null && doc.exists()) {
                val nama = doc.getString("nama") ?: "-"
                val gelar = doc.getString("gelar") ?: "User"
                val profileUrl = doc.getString("profile_url") ?: ""
                userCache[email] = Triple(nama, gelar, profileUrl)
                userCache[normalizedEmail] = Triple(nama, gelar, profileUrl)
                @SuppressLint("NotifyDataSetChanged")
                binding.rvHistory.adapter?.notifyDataSetChanged()
            }
        }
    }

    private fun showFilterBottomSheet() {
        val dialog = BottomSheetDialog(this, R.style.BottomSheetDialogTheme)
        val dialogView = layoutInflater.inflate(R.layout.bottom_sheet_filter_history, findViewById(android.R.id.content), false)

        val chipGroupAction = dialogView.findViewById<ChipGroup>(R.id.chip_group_action)
        val chipGroupTime = dialogView.findViewById<ChipGroup>(R.id.chip_group_time)
        val btnReset = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_reset_filter_history)

        // Set Checked Chip according to current state
        when (selectedActionFilter) {
            "ADD" -> chipGroupAction.check(R.id.chip_action_add)
            "UPDATE_STOCK" -> chipGroupAction.check(R.id.chip_action_update)
            "DELETE" -> chipGroupAction.check(R.id.chip_action_delete)
            else -> chipGroupAction.check(R.id.chip_action_all)
        }

        when (selectedTimeFilter) {
            "TODAY" -> chipGroupTime.check(R.id.chip_time_today)
            "7DAYS" -> chipGroupTime.check(R.id.chip_time_7days)
            "30DAYS" -> chipGroupTime.check(R.id.chip_time_30days)
            else -> chipGroupTime.check(R.id.chip_time_all)
        }

        @Suppress("DEPRECATION")
        chipGroupAction.setOnCheckedChangeListener { _, checkedId ->
            selectedActionFilter = when (checkedId) {
                R.id.chip_action_add -> "ADD"
                R.id.chip_action_update -> "UPDATE_STOCK"
                R.id.chip_action_delete -> "DELETE"
                else -> "ALL"
            }
            filterAndDisplayHistory()
        }

        @Suppress("DEPRECATION")
        chipGroupTime.setOnCheckedChangeListener { _, checkedId ->
            selectedTimeFilter = when (checkedId) {
                R.id.chip_time_today -> "TODAY"
                R.id.chip_time_7days -> "7DAYS"
                R.id.chip_time_30days -> "30DAYS"
                else -> "ALL"
            }
            filterAndDisplayHistory()
        }

        btnReset.setOnClickListener {
            selectedActionFilter = "ALL"
            selectedTimeFilter = "ALL"
            filterAndDisplayHistory()
            dialog.dismiss()
        }

        dialog.setContentView(dialogView)
        dialog.show()
    }

    private fun showDeleteHistoryOptionsDialog() {
        if (!isAuthorizedForDelete) {
            Toast.makeText(this, "Fitur ini hanya untuk Direktur.", Toast.LENGTH_SHORT).show()
            return
        }

        val options = arrayOf("Hapus Semua Riwayat", "Hapus Riwayat Lebih dari 30 Hari")
        MaterialAlertDialogBuilder(this, R.style.CustomAlertDialog)
            .setTitle("Hapus Riwayat Database")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> confirmDeleteHistory(deleteAll = true)
                    1 -> confirmDeleteHistory(deleteAll = false)
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmDeleteHistory(deleteAll: Boolean) {
        val title = if (deleteAll) "Hapus Semua Riwayat?" else "Hapus Riwayat > 30 Hari?"
        val msg = if (deleteAll) {
            "Apakah Anda yakin ingin menghapus SELURUH catatan riwayat dari database? Tindakan ini tidak dapat dibatalkan."
        } else {
            "Apakah Anda yakin ingin menghapus catatan riwayat yang lebih dari 30 hari lalu?"
        }

        MaterialAlertDialogBuilder(this, R.style.CustomAlertDialog)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton("Hapus") { _, _ ->
                performHistoryDeletion(deleteAll)
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun performHistoryDeletion(deleteAll: Boolean) {
        val collectionRef = db.collection("history")
        val query = if (deleteAll) {
            collectionRef
        } else {
            val thirtyDaysAgo = Date(System.currentTimeMillis() - (30L * 24 * 60 * 60 * 1000))
            collectionRef.whereLessThan("timestamp", Timestamp(thirtyDaysAgo))
        }

        query.get().addOnSuccessListener { snapshots ->
            if (snapshots == null || snapshots.isEmpty) {
                Toast.makeText(this, "Tidak ada data riwayat yang memenuhi syarat untuk dihapus", Toast.LENGTH_SHORT).show()
                return@addOnSuccessListener
            }

            val docs = snapshots.documents
            val chunkedDocs = docs.chunked(400) // Chunk into batches under 500 limit
            var deletedCount = 0

            fun deleteNextChunk(index: Int) {
                if (index >= chunkedDocs.size) {
                    Toast.makeText(this, "Pembersihan riwayat ($deletedCount data) berhasil!", Toast.LENGTH_SHORT).show()
                    return
                }

                val batch = db.batch()
                val currentChunk = chunkedDocs[index]
                for (doc in currentChunk) {
                    batch.delete(doc.reference)
                }

                batch.commit().addOnSuccessListener {
                    deletedCount += currentChunk.size
                    deleteNextChunk(index + 1)
                }.addOnFailureListener { e ->
                    Toast.makeText(this, "Gagal menghapus riwayat: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }

            deleteNextChunk(0)
        }.addOnFailureListener { e ->
            Toast.makeText(this, "Gagal mengambil data riwayat: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupBottomNavigation() {
        var backPressedTime: Long = 0
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(enabled = true) {
                override fun handleOnBackPressed() {
                    if ((backPressedTime + 2000) > System.currentTimeMillis()) {
                        finishAffinity()
                    } else {
                        Toast.makeText(this@HistoryActivity, "Pencet sekali lagi untuk keluar", Toast.LENGTH_SHORT).show()
                    }
                    backPressedTime = System.currentTimeMillis()
                }
            },
        )

        binding.bottomNav.setOnItemSelectedListener(null)
        binding.bottomNav.selectedItemId = R.id.menu_riwayat
        binding.bottomNav.setOnItemSelectedListener { item: MenuItem ->
            when (item.itemId) {
                R.id.menu_beranda -> {
                    startTabActivity(DashboardActivity::class.java)
                    true
                }
                R.id.menu_barang -> {
                    startTabActivity(Barang::class.java)
                    true
                }
                R.id.menu_riwayat -> true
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

    class HistoryAdapter(
        private val items: List<Any>,
        private val users: Map<String, Triple<String, String, String>>
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        private val typeDate = 0
        private val typeChat = 1

        override fun getItemViewType(position: Int): Int {
            return if (items[position] is String) typeDate else typeChat
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            return if (viewType == typeDate) {
                val b = ItemHistoryDateBinding.inflate(LayoutInflater.from(parent.context), parent, false)
                DateViewHolder(b)
            } else {
                val b = ItemHistoryChatBinding.inflate(LayoutInflater.from(parent.context), parent, false)
                ChatViewHolder(b)
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (holder) {
                is DateViewHolder -> holder.bind(items[position] as String)
                is ChatViewHolder -> holder.bind(items[position] as HistoryItem, users)
            }
        }

        override fun getItemCount(): Int = items.size

        class DateViewHolder(private val b: ItemHistoryDateBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(date: String) {
                b.tvDateSeparator.text = date
            }
        }

        class ChatViewHolder(private val b: ItemHistoryChatBinding) : RecyclerView.ViewHolder(b.root) {
            @SuppressLint("SetTextI18n")
            fun bind(item: HistoryItem, users: Map<String, Triple<String, String, String>>) {
                val userData = users[item.userEmail]
                b.tvUserRole.text = userData?.second ?: "-"
                b.tvUserName.text = userData?.first ?: "-"

                val profileUrl = userData?.third ?: ""
                if (profileUrl.isNotEmpty()) {
                    if (profileUrl.startsWith("local:")) {
                        val localFile = File(profileUrl.substring(6))
                        if (localFile.exists()) {
                            Glide.with(itemView.context).load(localFile).placeholder(R.drawable.ic_camera).into(b.ivUserProfile)
                        }
                    } else {
                        Glide.with(itemView.context).load(profileUrl).placeholder(R.drawable.ic_camera).into(b.ivUserProfile)
                    }
                } else {
                    b.ivUserProfile.setImageResource(R.drawable.ic_camera)
                }

                val (msg, color) = when (item.action) {
                    "ADD" -> "Telah menambahkan barang : ${item.itemName}" to "#4CAF50"
                    "DELETE" -> "Telah menghapus barang : ${item.itemName}" to "#F44336"
                    "UPDATE_STOCK" -> {
                        val sign = if (item.changeAmount > 0) "+" else ""
                        "Telah memperbarui stok : ${item.itemName} ($sign${item.changeAmount})" to "#2196F3"
                    }
                    "UPDATE" -> "Telah mengedit data : ${item.itemName}" to "#FFC107"
                    else -> "Melakukan aktivitas : ${item.itemName}" to "#9E9E9E"
                }

                b.tvHistoryMessage.text = msg
                b.viewActionIndicator.setBackgroundColor(color.toColorInt())

                val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
                b.tvHistoryTime.text = item.timestamp?.toDate()?.let(timeFormat::format) ?: "--:--"
            }
        }
    }
}
