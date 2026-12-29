package com.thelight.inventorybuanaapp

import android.content.Intent
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.core.content.edit
import androidx.core.view.isVisible
import com.bumptech.glide.Glide
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.thelight.inventorybuanaapp.databinding.ActivityMenuBinding
import java.io.File
import java.util.Locale

class MenuActivity : BaseActivity() {

    private lateinit var binding: ActivityMenuBinding
    private val db = FirebaseFirestore.getInstance()
    private var userListener: ListenerRegistration? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        binding = ActivityMenuBinding.inflate(layoutInflater)
        setContentView(binding.root)
        
        setupBackPress()
        setupBottomNavigation()
        setupMenuClicks()
        
        binding.fabAdd.isVisible = false
        binding.btnManajemenPegawai.isVisible = false
        binding.btnLaporanMenu.isVisible = false
        requireEffectiveRole { role ->
            binding.tvUserRole.text = role.displayName
            setupRoleBasedUI(role)
            binding.fabAdd.isVisible = false
        }
        
        fetchUserData()
    }

    private fun setupRoleBasedUI(role: AppRole) {
        binding.btnManajemenPegawai.isVisible = RolePolicy.canManageEmployees(role)
        binding.btnLaporanMenu.isVisible = RolePolicy.canViewReports(role)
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
                        Toast.makeText(this@MenuActivity, "Pencet sekali lagi untuk keluar", Toast.LENGTH_SHORT).show()
                    }
                    backPressedTime = System.currentTimeMillis()
                }
            },
        )
    }

    private fun fetchUserData() {
        val currentUser = FirebaseAuth.getInstance().currentUser
        val rawEmail = currentUser?.email
        
        if ((currentUser != null) && !rawEmail.isNullOrBlank()) {
            val email = rawEmail.trim().lowercase(Locale.ROOT)
            userListener?.remove()
            userListener = db.collection("users").document(email)
                .addSnapshotListener { document, e ->
                    if (e != null || isFinishing || isDestroyed) return@addSnapshotListener
                    
                    if (document != null && document.exists()) {
                        val nama = document.getString("nama")
                        val profileUrl = document.getString("profile_url") ?: ""
                        
                        binding.tvUserName.text = if (!nama.isNullOrEmpty()) nama else "-"

                        if (profileUrl.isNotEmpty()) {
                            if (profileUrl.startsWith("local:")) {
                                val localFile = File(profileUrl.substring(6))
                                if (localFile.exists()) {
                                    Glide.with(this@MenuActivity).load(localFile).placeholder(R.drawable.ic_camera).into(binding.ivProfilePicture)
                                }
                            } else {
                                Glide.with(this@MenuActivity).load(profileUrl).placeholder(R.drawable.ic_camera).into(binding.ivProfilePicture)
                            }
                        } else {
                            binding.ivProfilePicture.setImageResource(R.drawable.ic_camera)
                        }
                    }
                }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        userListener?.remove()
    }

    private fun setupBottomNavigation() {
        binding.bottomNav.setOnItemSelectedListener(null)
        binding.bottomNav.selectedItemId = R.id.menu_profil
        binding.bottomNav.setOnItemSelectedListener { item: MenuItem ->
            when(item.itemId) {
                R.id.menu_beranda -> {
                    startTabActivity(DashboardActivity::class.java)
                    true
                }
                R.id.menu_barang -> {
                    startTabActivity(Barang::class.java)
                    true
                }
                R.id.menu_riwayat -> {
                    startTabActivity(HistoryActivity::class.java)
                    true
                }
                R.id.menu_profil -> true
                else -> false
            }
        }
        binding.fabAdd.setOnClickListener {
            startActivity(Intent(this, TambahBarangActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        setupBottomNavigation()
    }

    private fun setupMenuClicks() {
        binding.btnChangePassword.setOnClickListener {
            val intent = Intent(this, ChangePasswordActivity::class.java)
            startActivity(intent)
        }
        
        binding.btnManajemenPegawai.setOnClickListener {
            if (binding.btnManajemenPegawai.visibility != View.VISIBLE) return@setOnClickListener
            Toast.makeText(this, "Fitur Manajemen Pegawai segera hadir", Toast.LENGTH_SHORT).show()
        }
        
        binding.btnLaporanMenu.setOnClickListener {
            if (!binding.btnLaporanMenu.isVisible) return@setOnClickListener
            Toast.makeText(this, "Fitur Laporan segera hadir", Toast.LENGTH_SHORT).show()
        }
        
        binding.btnLogout.setOnClickListener {
            // Logout dari Firebase
            FirebaseAuth.getInstance().signOut()

            // Bersihkan SharedPreferences LOGIN_PREF
            val sharedPref = getSharedPreferences("LOGIN_PREF", MODE_PRIVATE)
            sharedPref.edit {
                putBoolean("IS_REMEMBERED", false)
                remove("SAVED_EMAIL")
                remove("SAVED_PASSWORD")
                remove("SAVED_ROLE")
            }
            
            // Arahkan ke MainActivity (Pilih Posisi) untuk menghindari bug role
            val intent = Intent(this, MainActivity::class.java)
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            startActivity(intent)
            finish()
        }
        
        binding.btnEditProfile.setOnClickListener {
            val intent = Intent(this, EditProfileActivity::class.java)
            intent.putExtra("EXTRA_ROLE", this.intent.getStringExtra("EXTRA_ROLE"))
            startActivity(intent)
        }
    }
}
