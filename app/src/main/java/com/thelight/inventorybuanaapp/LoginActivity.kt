package com.thelight.inventorybuanaapp

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.core.net.toUri
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.thelight.inventorybuanaapp.databinding.ActivityLoginBinding
import java.util.Locale

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private lateinit var auth: FirebaseAuth
    
    private var lastClickTime: Long = 0
    private val cooldownMillis: Long = 30000 // 30 Detik

    @SuppressLint("SetTextI18n")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        auth = FirebaseAuth.getInstance()

        val sharedPref = getSharedPreferences("LOGIN_PREF", MODE_PRIVATE)
        sharedPref.edit { remove("SAVED_PASSWORD") }
        val savedEmail = sharedPref.getString("SAVED_EMAIL", "")
        val isRemembered = sharedPref.getBoolean("IS_REMEMBERED", false)

        if (isRemembered) {
            binding.etEmail.setText(savedEmail)
            binding.cbRememberMe.isChecked = true
        }

        val selectedRole = AppRole.from(intent.getStringExtra("EXTRA_ROLE"))
        selectedRole?.let {
            binding.tvSubtitleRole.text = "Silahkan masukkan akun Anda sebagai ${it.displayName}"
        }
        binding.tvDaftarDisini.visibility =
            if (selectedRole == AppRole.EMPLOYEE) View.VISIBLE else View.GONE

        binding.tvLupaPassword.setOnClickListener {
            val currentTime = System.currentTimeMillis()
            val timeDiff = currentTime - lastClickTime

            if (timeDiff < cooldownMillis) {
                val remainingSeconds = (cooldownMillis - timeDiff) / 1000
                Toast.makeText(this, "Mohon jangan spam tombol, tunggu $remainingSeconds detik", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            val email = binding.etEmail.text.toString().trim()
            if (email.isNotEmpty()) {
                auth.sendPasswordResetEmail(email)
                    .addOnCompleteListener { task ->
                        if (task.isSuccessful) {
                            lastClickTime = currentTime
                            showEmailSentDialog()
                        } else {
                            Toast.makeText(this, "Gagal mengirim email: ${task.exception?.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
            } else {
                Toast.makeText(this, "Masukkan email Anda terlebih dahulu", Toast.LENGTH_SHORT).show()
            }
        }

        binding.tvDaftarDisini.setOnClickListener {
            val url = "https://tally.so/r/Eka1MX"
            val intent = Intent(Intent.ACTION_VIEW, url.toUri())
            startActivity(intent)
        }

        binding.btnLogin.setOnClickListener {
            val email = binding.etEmail.text.toString().trim()
            val password = binding.etPassword.text.toString()
            val rememberMe = binding.cbRememberMe.isChecked

            if (selectedRole == null) {
                Toast.makeText(this, "Pilih role yang valid terlebih dahulu", Toast.LENGTH_SHORT).show()
            } else if (email.isNotEmpty() && password.isNotEmpty()) {
                loginUser(email, password, rememberMe, selectedRole)
            } else {
                Toast.makeText(this, "Email dan Password tidak boleh kosong", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loginUser(email: String, password: String, rememberMe: Boolean, role: AppRole) {
        val normalizedEmail = email.trim().lowercase(Locale.ROOT)
        binding.btnLogin.isEnabled = false
        auth.signInWithEmailAndPassword(normalizedEmail, password)
            .addOnCompleteListener(this) { task ->
                if (task.isSuccessful) {
                    RoleSession.activate(role)
                        .addOnSuccessListener {
                            completeLogin(normalizedEmail, role, rememberMe)
                        }
                        .addOnFailureListener { error ->
                            auth.signOut()
                            binding.btnLogin.isEnabled = true
                            Toast.makeText(
                                this,
                                error.message ?: "Akun tidak memiliki akses ke role tersebut.",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                } else {
                    binding.btnLogin.isEnabled = true
                    val errorMessage = when (val exc = task.exception) {
                        is FirebaseAuthInvalidUserException ->
                            "Akun email tidak ditemukan. Pastikan email terdaftar di Firebase Auth."
                        is FirebaseAuthInvalidCredentialsException ->
                            "Password salah atau format email tidak valid. Silakan periksa kembali."
                        else ->
                            "Login gagal: ${exc?.localizedMessage ?: exc?.message}"
                    }
                    Toast.makeText(this, errorMessage, Toast.LENGTH_LONG).show()
                }
            }
    }

    private fun completeLogin(email: String, role: AppRole, rememberMe: Boolean) {
        val sharedPref = getSharedPreferences("LOGIN_PREF", MODE_PRIVATE)
        sharedPref.edit {
            if (rememberMe) {
                putString("SAVED_EMAIL", email)
                putBoolean("IS_REMEMBERED", true)
            } else {
                remove("SAVED_EMAIL")
                putBoolean("IS_REMEMBERED", false)
            }
            remove("SAVED_PASSWORD")
            putString("SAVED_ROLE", role.displayName)
        }

        val dashboardIntent = Intent(this, DashboardActivity::class.java)
        dashboardIntent.putExtra("EXTRA_ROLE", role.displayName)
        dashboardIntent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(dashboardIntent)
        finish()
    }

    private fun showEmailSentDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_email_sent, null)
        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
        Handler(Looper.getMainLooper()).postDelayed(
            {
                if (dialog.isShowing) dialog.dismiss()
            },
            5000,
        )
    }
}
