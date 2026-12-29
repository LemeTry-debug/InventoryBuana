package com.thelight.inventorybuanaapp

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import com.google.firebase.firestore.FirebaseFirestore
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

object UpdateManager {

    data class UpdateInfo(
        val hasUpdate: Boolean,
        val versionName: String = "",
        val versionCode: Long = 0L,
        val apkUrl: String = "",
        val releaseNotes: String = "",
    )

    fun checkForUpdate(onResult: (UpdateInfo) -> Unit) {
        val currentVersionCode = BuildConfig.VERSION_CODE.toLong()

        FirebaseFirestore.getInstance().collection("app_config").document("version")
            .get()
            .addOnSuccessListener { doc ->
                val remoteVersionCode = doc?.getLong("versionCode") ?: 0L
                val remoteVersionName = doc?.getString("versionName") ?: ""
                val apkUrl = doc?.getString("apkUrl") ?: ""
                val releaseNotes = doc?.getString("releaseNotes") ?: "• Konversi Satuan Kemasan (Box -> Pcs) & Rincian Stok Gudang.\n• Label Harga Beli (Modal) & Harga Jual Produk.\n• Fitur Filter Riwayat & Hapus Riwayat Berbasis Role.\n• Estimasi Modal Belanja & Potensi Keuntungan di Dashboard.\n• Garansi Login Super User & Navigasi Tab Instan.\n• Perbaikan posisi teks input Email & Kata Sandi di halaman Login agar rata tengah.\n• Penyesuaian posisi panah panduan onboarding & tata letak navigasi tombol tambah barang."

                if ((doc != null) && doc.exists() && (remoteVersionCode > currentVersionCode) && apkUrl.isNotBlank()) {
                    onResult(
                        UpdateInfo(
                            hasUpdate = true,
                            versionName = remoteVersionName,
                            versionCode = remoteVersionCode,
                            apkUrl = apkUrl,
                            releaseNotes = releaseNotes,
                        ),
                    )
                } else {
                    onResult(
                        UpdateInfo(
                            hasUpdate = false,
                            versionName = remoteVersionName.ifBlank { BuildConfig.VERSION_NAME },
                            versionCode = currentVersionCode,
                            releaseNotes = releaseNotes,
                        ),
                    )
                }
            }
            .addOnFailureListener {
                onResult(
                    UpdateInfo(
                        hasUpdate = false,
                        versionName = BuildConfig.VERSION_NAME,
                        versionCode = currentVersionCode,
                        releaseNotes = "• Konversi Satuan Kemasan (Box -> Pcs) & Rincian Stok Gudang.\n• Label Harga Beli (Modal) & Harga Jual Produk.\n• Fitur Filter Riwayat & Hapus Riwayat Berbasis Role.\n• Estimasi Modal Belanja & Potensi Keuntungan di Dashboard.\n• Garansi Login Super User & Navigasi Tab Instan.\n• Perbaikan posisi teks input Email & Kata Sandi di halaman Login agar rata tengah.\n• Penyesuaian posisi panah panduan onboarding & tata letak navigasi tombol tambah barang.",
                    ),
                )
            }
    }

    fun showUpdateDialog(activity: Activity, updateInfo: UpdateInfo) {
        if (activity.isFinishing || activity.isDestroyed) return

        val msg = "Versi Terbaru (${updateInfo.versionName}) telah tersedia!\n\nCatatan Pembaruan:\n${updateInfo.releaseNotes}\n\nApakah Anda ingin memperbarui aplikasi sekarang?"

        AlertDialog.Builder(activity, R.style.CustomAlertDialog)
            .setTitle("Pembaruan Aplikasi Tersedia")
            .setMessage(msg)
            .setPositiveButton("Update Sekarang") { _, _ ->
                downloadAndInstallApk(activity, updateInfo.apkUrl)
            }
            .setNegativeButton("Nanti", null)
            .show()
    }

    fun showLatestVersionInfoDialog(activity: Activity, updateInfo: UpdateInfo) {
        if (activity.isFinishing || activity.isDestroyed) return

        val displayVersion = updateInfo.versionName.ifBlank { BuildConfig.VERSION_NAME }
        val notes = if (updateInfo.releaseNotes.isNotBlank()) updateInfo.releaseNotes else "• Konversi Satuan Kemasan (Box -> Pcs) & Rincian Stok Gudang.\n• Label Harga Beli (Modal) & Harga Jual Produk.\n• Fitur Filter Riwayat & Hapus Riwayat Berbasis Role.\n• Estimasi Modal Belanja & Potensi Keuntungan di Dashboard.\n• Garansi Login Super User & Navigasi Tab Instan.\n• Perbaikan posisi teks input Email & Kata Sandi di halaman Login agar rata tengah.\n• Penyesuaian posisi panah panduan onboarding & tata letak navigasi tombol tambah barang."

        val msg = "Aplikasi Anda Sudah Versi Terbaru v$displayVersion!\n\nPengumuman & Catatan Rilis:\n$notes"

        AlertDialog.Builder(activity, R.style.CustomAlertDialog)
            .setTitle("Informasi Versi Aplikasi")
            .setMessage(msg)
            .setPositiveButton("Oke", null)
            .show()
    }

    fun syncReleaseNotesToFirestore() {
        val currentVersionCode = BuildConfig.VERSION_CODE.toLong()
        val currentVersionName = BuildConfig.VERSION_NAME
        val targetApkUrl = "https://drive.google.com/file/d/18v6Fj_nHTCiGPe2GE9REdpal-kQ_344E/view?usp=sharing"

        val docRef = FirebaseFirestore.getInstance().collection("app_config").document("version")
        docRef.get().addOnSuccessListener { doc ->
            val existingApkUrl = doc?.getString("apkUrl") ?: ""
            val releaseNotesText = "• Konversi Satuan Kemasan (Box -> Pcs) & Rincian Stok Gudang.\n" +
                    "• Label Harga Beli (Modal) & Harga Jual Produk.\n" +
                    "• Fitur Filter Riwayat & Hapus Riwayat Berbasis Role.\n" +
                    "• Estimasi Modal Belanja & Potensi Keuntungan di Dashboard.\n" +
                    "• Garansi Login Super User & Navigasi Tab Instan.\n" +
                    "• Perbaikan posisi teks input Email & Kata Sandi di halaman Login agar rata tengah.\n" +
                    "• Penyesuaian posisi panah panduan onboarding & tata letak navigasi tombol tambah barang."

            val updateData = mutableMapOf<String, Any>(
                "versionCode" to currentVersionCode,
                "versionName" to currentVersionName,
                "releaseNotes" to releaseNotesText,
                "apkUrl" to if (existingApkUrl.isNotBlank()) existingApkUrl else targetApkUrl,
                "updatedAt" to com.google.firebase.Timestamp.now(),
            )

            docRef.set(updateData, com.google.firebase.firestore.SetOptions.merge())
        }

        // Also sync app_config/android document for SplashActivity
        val androidDocRef = FirebaseFirestore.getInstance().collection("app_config").document("android")
        androidDocRef.get().addOnSuccessListener { doc ->
            val existingAndroidUrl = doc?.getString("apk_url") ?: ""
            val androidData = mutableMapOf<String, Any>(
                "latest_version_code" to currentVersionCode,
                "apk_url" to if (existingAndroidUrl.isNotBlank()) existingAndroidUrl else targetApkUrl,
                "updated_at" to com.google.firebase.Timestamp.now(),
            )
            androidDocRef.set(androidData, com.google.firebase.firestore.SetOptions.merge())
        }
    }

    private fun getDirectDownloadUrl(url: String): String {
        if (url.contains("drive.google.com")) {
            val fileId = when {
                url.contains("/file/d/") -> url.substringAfter("/file/d/").substringBefore("/")
                url.contains("id=") -> url.substringAfter("id=").substringBefore("&")
                else -> ""
            }
            if (fileId.isNotEmpty()) {
                return "https://drive.google.com/uc?export=download&id=$fileId"
            }
        }
        return url
    }

    private fun downloadAndInstallApk(activity: Activity, apkUrl: String) {
        Toast.makeText(activity, "Mengunduh pembaruan aplikasi...", Toast.LENGTH_SHORT).show()

        thread {
            try {
                val directUrl = getDirectDownloadUrl(apkUrl)
                val url = URL(directUrl)
                val connection = url.openConnection() as HttpURLConnection
                connection.connectTimeout = 15000
                connection.readTimeout = 15000
                connection.connect()

                if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                    activity.runOnUiThread {
                        Toast.makeText(activity, "Gagal mengunduh file update (HTTP ${connection.responseCode})", Toast.LENGTH_LONG).show()
                    }
                    return@thread
                }

                val downloadFolder = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                if (downloadFolder?.exists() != true) {
                    downloadFolder?.mkdirs()
                }

                val apkFile = File(downloadFolder, "inventorybuana_update.apk")
                if (apkFile.exists()) apkFile.delete()

                val inputStream: InputStream = connection.inputStream
                val outputStream = FileOutputStream(apkFile)
                val buffer = ByteArray(4096)
                var bytesRead: Int
                while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                    outputStream.write(buffer, 0, bytesRead)
                }
                outputStream.close()
                inputStream.close()

                activity.runOnUiThread {
                    Toast.makeText(activity, "Unduhan selesai. Membuka installer...", Toast.LENGTH_SHORT).show()
                    installApk(activity, apkFile)
                }

            } catch (e: Exception) {
                activity.runOnUiThread {
                    Toast.makeText(activity, "Gagal mengunduh update: ${e.localizedMessage ?: e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun installApk(activity: Activity, apkFile: File) {
        if (!apkFile.exists()) return

        val apkUri: Uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            apkFile,
        )

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION
        }

        try {
            activity.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(activity, "Gagal membuka installer: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
