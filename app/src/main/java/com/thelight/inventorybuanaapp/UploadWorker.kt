package com.thelight.inventorybuanaapp

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.cloudinary.android.MediaManager
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.time.Duration.Companion.seconds

class UploadWorker(appContext: Context, workerParams: WorkerParameters) :
    CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val imagePath = inputData.getString("IMAGE_PATH") ?: return Result.failure()
        val documentId = inputData.getString("DOCUMENT_ID") ?: return Result.failure()
        
        // Dynamic collection and field (default to inventory for backward compatibility)
        val collectionPath = inputData.getString("COLLECTION_PATH") ?: "inventory"
        val fieldName = inputData.getString("FIELD_NAME") ?: "image_url"

        Log.d("UploadWorker", "MEMULAI PROSES: Coll=$collectionPath, DocId=$documentId, Path=$imagePath")

        val fileToUpload = File(imagePath)
        if (!fileToUpload.exists()) {
            Log.e("UploadWorker", "ABORT: File lokal tidak ditemukan di $imagePath")
            return Result.failure()
        }

        val deferred = CompletableDeferred<Result>()

        try {
            MediaManager.get().upload(imagePath)
                .option("folder", if (collectionPath == "users") "profile_images" else "inventory_images")
                .option("upload_preset", "inventory_preset")
                .callback(object : com.cloudinary.android.callback.UploadCallback {
                    override fun onStart(requestId: String) {
                        Log.d("UploadWorker", "Cloudinary: Mulai mengunggah…")
                    }
                    override fun onProgress(requestId: String, bytes: Long, totalBytes: Long) {}
                    override fun onSuccess(requestId: String, resultData: Map<*, *>) {
                        val secureUrl = resultData["secure_url"] as? String
                        if (secureUrl.isNullOrBlank()) {
                            Log.e("UploadWorker", "Cloudinary: Respons sukses tidak memiliki secure_url.")
                            deferred.complete(Result.retry())
                            return
                        }
                        Log.d("UploadWorker", "Cloudinary: SUKSES! URL=$secureUrl")
                        
                        // Update URL Cloudinary ke Firestore secara dinamis
                        FirebaseFirestore.getInstance().collection(collectionPath)
                            .document(documentId)
                            .update(fieldName, secureUrl)
                            .addOnSuccessListener {
                                Log.d("UploadWorker", "Firestore: UPDATE BERHASIL")
                                
                                // Hapus file lokal setelah sinkronisasi total sukses
                                if (fileToUpload.delete()) {
                                    Log.d("UploadWorker", "File lokal dihapus.")
                                } else {
                                    Log.w("UploadWorker", "File lokal tidak dapat dihapus: $imagePath")
                                }
                                deferred.complete(Result.success())
                            }
                            .addOnFailureListener {
                                Log.e("UploadWorker", "Firestore: GAGAL UPDATE - ${it.message}")
                                deferred.complete(Result.retry())
                            }
                    }

                    override fun onError(requestId: String, error: com.cloudinary.android.callback.ErrorInfo) {
                        Log.e("UploadWorker", "Cloudinary: ERROR - ${error.description}")
                        deferred.complete(Result.retry())
                    }

                    override fun onReschedule(requestId: String, error: com.cloudinary.android.callback.ErrorInfo) {
                        Log.w("UploadWorker", "Cloudinary: RESCHEDULE")
                        deferred.complete(Result.retry())
                    }
                })
                .dispatch()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            Log.e("UploadWorker", "CRASH: ${e.message}")
            return Result.retry()
        }

        return withTimeoutOrNull(180.seconds) { deferred.await() } ?: run {
            Log.e("UploadWorker", "Upload timeout setelah 180 detik.")
            Result.retry()
        }
    }
}
