package com.thelight.inventorybuanaapp

import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Base Activity to handle common functionality like network monitoring.
 */
abstract class BaseActivity : AppCompatActivity() {

    private lateinit var networkMonitor: NetworkMonitor
    private var offlineView: TextView? = null

    protected fun requireEffectiveRole(onAuthorized: (AppRole) -> Unit) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            finish()
            return
        }

        user.getIdToken(false)
            .addOnSuccessListener { tokenResult ->
                if (isFinishing || isDestroyed) return@addOnSuccessListener
                val roleFromClaim = AppRole.from(tokenResult.claims["effectiveRole"] as? String)
                if (roleFromClaim != null) {
                    onAuthorized(roleFromClaim)
                    return@addOnSuccessListener
                }

                // Fallback: Verifikasi role tersimpan di SharedPreferences dengan dokumen Firestore users/{email}
                val sharedPref = getSharedPreferences("LOGIN_PREF", MODE_PRIVATE)
                val savedRole = AppRole.from(sharedPref.getString("SAVED_ROLE", null))
                val email = user.email?.trim()?.lowercase(Locale.ROOT)

                if ((savedRole != null) && !email.isNullOrBlank()) {
                    FirebaseFirestore.getInstance().collection("users").document(email).get()
                        .addOnSuccessListener { doc ->
                            if (isFinishing || isDestroyed) return@addOnSuccessListener
                            if (doc.exists()) {
                                val rawGelar = doc.getString("gelar") ?: ""
                                val allowedRoles = doc.get("allowedRoles") as? List<*>
                                val isSuperUser = rawGelar.trim().equals("Super User", ignoreCase = true) ||
                                        rawGelar.trim().equals("Admin", ignoreCase = true)
                                val isRoleAllowed = isSuperUser ||
                                        rawGelar.equals(savedRole.displayName, ignoreCase = true) ||
                                        allowedRoles?.any { it.toString().equals(savedRole.displayName, ignoreCase = true) } == true

                                if (isRoleAllowed) {
                                    onAuthorized(savedRole)
                                    return@addOnSuccessListener
                                }
                            }
                            Toast.makeText(this, "Sesi role tidak valid. Silakan login kembali.", Toast.LENGTH_LONG).show()
                            finish()
                        }
                        .addOnFailureListener {
                            if (!isFinishing && !isDestroyed) {
                                Toast.makeText(this, "Gagal memvalidasi sesi akun.", Toast.LENGTH_LONG).show()
                                finish()
                            }
                        }
                } else {
                    Toast.makeText(this, "Sesi role tidak valid. Silakan login kembali.", Toast.LENGTH_LONG).show()
                    finish()
                }
            }
            .addOnFailureListener {
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, "Gagal memvalidasi sesi akun.", Toast.LENGTH_LONG).show()
                    finish()
                }
            }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        networkMonitor = NetworkMonitor(this)
        
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                networkMonitor.isOnline.collect { isOnline ->
                    updateConnectivityUI(isOnline)
                }
            }
        }
    }

    private fun updateConnectivityUI(isOnline: Boolean) {
        if (!isOnline) {
            showOfflineBanner()
        } else {
            hideOfflineBanner()
        }
    }

    private fun showOfflineBanner() {
        if (offlineView == null) {
            val rootView = findViewById<ViewGroup>(android.R.id.content)
            offlineView = TextView(this).apply {
                setText(R.string.offline_mode_msg)
                setBackgroundColor(ContextCompat.getColor(this@BaseActivity, R.color.status_red))
                setTextColor(ContextCompat.getColor(this@BaseActivity, R.color.white))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                val padding = dpToPx(8)
                setPadding(0, padding, 0, padding)
                gravity = android.view.Gravity.CENTER
                elevation = dpToPx(4).toFloat()
            }
            rootView.addView(
                offlineView,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        offlineView?.visibility = View.VISIBLE
    }

    private fun hideOfflineBanner() {
        offlineView?.visibility = View.GONE
    }

    private fun dpToPx(dp: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp.toFloat(),
            resources.displayMetrics,
        ).toInt()
    }

    override fun onResume() {
        super.onResume()
        suppressActivityTransitions()
    }

    override fun onPause() {
        super.onPause()
        suppressActivityTransitions()
    }

    private fun suppressActivityTransitions() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    protected fun startTabActivity(targetClass: Class<*>) {
        if (this::class.java == targetClass) return
        val currentRole = intent.getStringExtra("EXTRA_ROLE")
        val tabIntent = android.content.Intent(this, targetClass).apply {
            flags = android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION
            putExtra("EXTRA_ROLE", currentRole)
        }
        startActivity(tabIntent)
        suppressActivityTransitions()
    }
}
