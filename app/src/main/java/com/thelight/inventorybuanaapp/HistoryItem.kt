package com.thelight.inventorybuanaapp

import com.google.firebase.Timestamp
import com.google.firebase.firestore.PropertyName

/**
 * Model data untuk riwayat aktivitas inventaris.
 */
data class HistoryItem(
    @get:PropertyName("action")
    @set:PropertyName("action")
    var action: String = "", // ADD, DELETE, UPDATE_STOCK

    @get:PropertyName("itemName")
    @set:PropertyName("itemName")
    var itemName: String = "",

    @get:PropertyName("timestamp")
    @set:PropertyName("timestamp")
    var timestamp: Timestamp? = null,

    @get:PropertyName("userEmail")
    @set:PropertyName("userEmail")
    var userEmail: String = "",
    
    @get:PropertyName("changeAmount")
    @set:PropertyName("changeAmount")
    var changeAmount: Int = 0,
)
