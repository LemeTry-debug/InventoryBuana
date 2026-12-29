package com.thelight.inventorybuanaapp

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import java.util.Locale

object RoleSession {
    fun activate(role: AppRole): Task<Void?> {
        val tcs = TaskCompletionSource<Void?>()
        val currentUser = FirebaseAuth.getInstance().currentUser
        val email = currentUser?.email?.trim()?.lowercase(Locale.ROOT)

        if ((currentUser == null) || email.isNullOrEmpty()) {
            tcs.setException(IllegalStateException("Silakan login terlebih dahulu."))
            return tcs.task
        }

        FirebaseFunctions.getInstance()
            .getHttpsCallable("activateRole")
            .call(mapOf("role" to role.displayName))
            .continueWithTask { task ->
                if (task.isSuccessful) {
                    val response = task.result?.data as? Map<*, *>
                        ?: throw IllegalStateException("Respons server role tidak valid.")
                    val customToken = response["token"] as? String
                        ?: throw IllegalStateException("Token role tidak tersedia.")
                    FirebaseAuth.getInstance().signInWithCustomToken(customToken)
                        .continueWith { null }
                } else {
                    // Fallback ke verifikasi Firestore jika Cloud Function belum/tidak di-deploy (Spark plan)
                    validateRoleInFirestore(email, role)
                }
            }
            .addOnSuccessListener { tcs.setResult(null) }
            .addOnFailureListener { e -> tcs.setException(e) }

        return tcs.task
    }

    private fun validateRoleInFirestore(email: String, role: AppRole): Task<Void?> {
        val tcs = TaskCompletionSource<Void?>()
        val superUserEmails = BuildConfig.SUPER_USER_EMAILS
            .split(",")
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toSet()
        val cleanEmail = email.lowercase(Locale.ROOT)

        if (cleanEmail in superUserEmails) {
            val userRef = FirebaseFirestore.getInstance().collection("users").document(cleanEmail)
            userRef.get().addOnSuccessListener { doc ->
                if (!doc.exists()) {
                    val defaultData = mapOf(
                        "nama" to "Super User",
                        "gelar" to "Super User",
                        "email" to cleanEmail,
                    )
                    userRef.set(defaultData)
                }
            }
            tcs.setResult(null)
            return tcs.task
        }

        FirebaseFirestore.getInstance().collection("users").document(cleanEmail).get()
            .addOnSuccessListener { doc ->
                if (!doc.exists()) {
                    tcs.setException(IllegalStateException("Profil akun belum terdaftar di database."))
                    return@addOnSuccessListener
                }
                val rawGelar = doc.getString("gelar") ?: ""
                @Suppress("UNCHECKED_CAST")
                val allowedRoles = doc.get("allowedRoles") as? List<*>
                val isSuperUser = rawGelar.trim().equals("Super User", ignoreCase = true) ||
                        rawGelar.trim().equals("Admin", ignoreCase = true)

                val isRoleAllowed = isSuperUser ||
                        rawGelar.equals(role.displayName, ignoreCase = true) ||
                        allowedRoles?.any { it.toString().equals(role.displayName, ignoreCase = true) } == true

                if (isRoleAllowed) {
                    tcs.setResult(null)
                } else {
                    tcs.setException(IllegalStateException("Akun ini tidak diizinkan menggunakan role ${role.displayName}."))
                }
            }
            .addOnFailureListener { e ->
                tcs.setException(e)
            }
        return tcs.task
    }
}
