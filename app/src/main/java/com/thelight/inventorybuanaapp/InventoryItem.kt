package com.thelight.inventorybuanaapp

import com.google.firebase.firestore.PropertyName

/**
 * Model data untuk item inventaris yang tersimpan di Firestore.
 * File ini sudah diperbaiki agar bisa langsung dibaca/ditulis oleh Firebase.
 */
data class InventoryItem(
    @get:PropertyName("nama")
    @set:PropertyName("nama")
    var nama: String = "",

    @get:PropertyName("kategori")
    @set:PropertyName("kategori")
    var kategori: String = "",

    @get:PropertyName("stok")
    @set:PropertyName("stok")
    var stok: Int = 0,

    @get:PropertyName("min_stok")
    @set:PropertyName("min_stok")
    var minStok: Int = 0,

    @get:PropertyName("kode_barang")
    @set:PropertyName("kode_barang")
    var kodeBarang: String = "",

    @get:PropertyName("satuan")
    @set:PropertyName("satuan")
    var satuan: String = "",

    @get:PropertyName("image_url")
    @set:PropertyName("image_url")
    var imageUrl: String = "",

    @get:PropertyName("harga_beli")
    @set:PropertyName("harga_beli")
    var hargaBeli: Double = 0.0,

    @get:PropertyName("harga_jual")
    @set:PropertyName("harga_jual")
    var hargaJual: Double = 0.0,

    @get:PropertyName("satuan_eceran")
    @set:PropertyName("satuan_eceran")
    var satuanEceran: String = "",

    @get:PropertyName("isi_per_kemasan")
    @set:PropertyName("isi_per_kemasan")
    var isiPerKemasan: Int = 1,
)
