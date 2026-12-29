package com.thelight.inventorybuanaapp

import android.app.Application
import com.cloudinary.android.MediaManager
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings

class InventoryApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        
        // --- KONFIGURASI GLOBAL FIRESTORE ---
        val db = FirebaseFirestore.getInstance()
        val settings = FirebaseFirestoreSettings.Builder()
            .setLocalCacheSettings(PersistentCacheSettings.newBuilder().build())
            .build()
        db.firestoreSettings = settings

        // --- KONFIGURASI CLOUDINARY ---
        val config = mapOf(
            "cloud_name" to "dkpoymjgj",
            "secure" to true,
        )
        MediaManager.init(this, config)
    }
}
