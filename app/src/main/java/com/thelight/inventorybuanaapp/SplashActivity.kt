package com.thelight.inventorybuanaapp

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.net.toUri
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.Source
import com.thelight.inventorybuanaapp.databinding.ActivitySplashBinding
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.util.concurrent.Executors

@SuppressLint("CustomSplashes", "CustomSplashScreen")
class SplashActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySplashBinding
    private val updatePreferences by lazy {
        getSharedPreferences(UPDATE_PREFERENCES, MODE_PRIVATE)
    }
    private val updateHandler = Handler(Looper.getMainLooper())
    private val updateExecutor = Executors.newSingleThreadExecutor()
    private var startupFinished = false
    private var receiverRegistered = false
    private var activityResumed = false
    private var hashCheckRunning = false
    private var installerLaunchInProgress = false
    private var pendingInstallFile: File? = null
    private var pendingRelease: UpdateRelease? = null
    private var progressDialog: AlertDialog? = null
    private var progressBar: ProgressBar? = null
    private var progressLabel: TextView? = null

    private val installPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (canInstallPackages()) {
                pendingInstallFile?.let(::launchInstaller) ?: pendingRelease?.let(::enqueueDownload)
            } else {
                clearPendingDownload()
                finishStartup()
            }
        }

    private val installerLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            finishStartup()
        }

    private val downloadCompleteReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val expectedId = updatePreferences.getLong(KEY_DOWNLOAD_ID, INVALID_DOWNLOAD_ID)
            val completedId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, INVALID_DOWNLOAD_ID)
            if (expectedId == completedId) inspectPendingDownload()
        }
    }

    private val progressPoll = Runnable { inspectPendingDownload() }
    private val updateCheckTimeout = Runnable { finishStartup() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySplashBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // 1. Animasi Teks Splash Memudar Hilang (Fade Out)
        binding.tvSplashTitle.animate()
            .alpha(0f)
            .setDuration(800)
            .setStartDelay(500)
            .start()

        // 2. Animasi Ring Riak Menyebar (Menutup Putih menjadi Gradasi)
        binding.viewRipple.animate()
            .scaleX(150f) 
            .scaleY(150f)
            .setDuration(2000)
            .setStartDelay(800) // Mulai setelah teks splash memudar
            .setInterpolator(AccelerateInterpolator())
            .withStartAction {
                // Munculkan background gradasi di dalam ring saat membesar
                binding.viewRippleBg.animate().alpha(1f).setDuration(600).start()
            }
            .withEndAction {
                startUpdateCheck()
            }
            .start()

        // 3. Logo Memudar ke Alpha 0.15
        binding.ivLogo.animate()
            .alpha(0.15f)
            .setDuration(1500)
            .setStartDelay(1000)
            .start()

        // 4. Munculkan Teks Final di Posisi Atas (Sesuai MainActivity)
        binding.tvTitleFinal.animate()
            .alpha(1f)
            .setDuration(1200)
            .setStartDelay(1500)
            .setInterpolator(DecelerateInterpolator())
            .start()

        binding.tvTitleShadow.animate()
            .alpha(1f)
            .setDuration(1200)
            .setStartDelay(1500)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        androidx.core.content.ContextCompat.registerReceiver(this, downloadCompleteReceiver, filter, androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        receiverRegistered = true
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        if (updatePreferences.getLong(KEY_DOWNLOAD_ID, INVALID_DOWNLOAD_ID) != INVALID_DOWNLOAD_ID) {
            inspectPendingDownload()
        } else {
            pendingInstallFile?.let(::requestInstallPermissionOrInstall)
        }
    }

    override fun onPause() {
        activityResumed = false
        updateHandler.removeCallbacks(progressPoll)
        super.onPause()
    }

    override fun onStop() {
        if (receiverRegistered) {
            unregisterReceiver(downloadCompleteReceiver)
            receiverRegistered = false
        }
        super.onStop()
    }

    override fun onDestroy() {
        updateHandler.removeCallbacksAndMessages(null)
        updateExecutor.shutdown()
        super.onDestroy()
    }

    private fun startUpdateCheck() {
        if (startupFinished) return
        if (resumePendingDownload()) return

        updateHandler.postDelayed(updateCheckTimeout, UPDATE_CHECK_TIMEOUT_MS)
        com.google.firebase.firestore.FirebaseFirestore.getInstance()
            .collection(UPDATE_COLLECTION)
            .document(UPDATE_DOCUMENT)
            .get(Source.SERVER)
            .addOnSuccessListener { document ->
                updateHandler.removeCallbacks(updateCheckTimeout)
                if (startupFinished || isFinishing || isDestroyed) return@addOnSuccessListener

                val latestVersionCode = document.getLong(KEY_LATEST_VERSION_CODE)
                val apkUrl = document.getString(KEY_APK_URL)
                val sha256 = document.getString(KEY_APK_SHA256)
                if ((latestVersionCode == null) || (apkUrl == null) || (sha256 == null) ||
                    !AppUpdatePolicy.isValidApkUrl(apkUrl) ||
                    !AppUpdatePolicy.isValidSha256(sha256)
                ) {
                    Log.w(TAG, "Update metadata is missing or invalid.")
                    finishStartup()
                    return@addOnSuccessListener
                }

                if (!AppUpdatePolicy.isUpdateAvailable(installedVersionCode(), latestVersionCode)) {
                    finishStartup()
                    return@addOnSuccessListener
                }

                showUpdateDialog(UpdateRelease(latestVersionCode, apkUrl, sha256.lowercase()))
            }
            .addOnFailureListener { error ->
                updateHandler.removeCallbacks(updateCheckTimeout)
                Log.w(TAG, "Could not check for app updates.", error)
                finishStartup()
            }
    }

    private fun showUpdateDialog(release: UpdateRelease) {
        pendingRelease = release
        AlertDialog.Builder(this)
            .setTitle(R.string.update_available_title)
            .setMessage(getString(R.string.update_available_message, release.versionCode))
            .setPositiveButton(R.string.update_now) { _, _ ->
                requestInstallPermissionOrDownload(release)
            }
            .setNegativeButton(R.string.update_later) { _, _ -> finishStartup() }
            .setOnCancelListener { finishStartup() }
            .show()
    }

    private fun requestInstallPermissionOrDownload(release: UpdateRelease) {
        pendingRelease = release
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canInstallPackages()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                "package:$packageName".toUri(),
            )
            installPermissionLauncher.launch(settingsIntent)
            return
        }
        enqueueDownload(release)
    }

    private fun enqueueDownload(release: UpdateRelease) {
        if (isFinishing || isDestroyed) return

        val destination = updateApkFile()
        if (destination.exists() && !destination.delete()) {
            Log.e(TAG, "Could not remove the previous update APK.")
            finishStartup()
            return
        }

        val request = DownloadManager.Request(Uri.parse(release.apkUrl))
            .setTitle(getString(R.string.update_download_title))
            .setDescription(getString(R.string.update_download_message))
            .setMimeType(APK_MIME_TYPE)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, APK_FILE_NAME)

        try {
            val downloadId = (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
            updatePreferences.edit {
                putLong(KEY_DOWNLOAD_ID, downloadId)
                putLong(KEY_TARGET_VERSION_CODE, release.versionCode)
                putString(KEY_EXPECTED_SHA256, release.sha256)
            }
            showDownloadProgress()
            inspectPendingDownload()
        } catch (error: SecurityException) {
            Log.e(TAG, "App update download was not permitted.", error)
            finishStartup()
        }
    }

    private fun showDownloadProgress() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
            gravity = Gravity.CENTER_VERTICAL
        }
        progressLabel = TextView(this).apply {
            text = getString(R.string.update_download_message)
        }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
        }
        content.addView(progressLabel)
        content.addView(progressBar)

        progressDialog = AlertDialog.Builder(this)
            .setTitle(R.string.update_download_title)
            .setView(content)
            .setNegativeButton(R.string.cancel) { _, _ -> cancelDownload() }
            .setOnCancelListener { cancelDownload() }
            .create()
            .also { it.show() }
    }

    private fun cancelDownload() {
        val downloadId = updatePreferences.getLong(KEY_DOWNLOAD_ID, INVALID_DOWNLOAD_ID)
        if (downloadId != INVALID_DOWNLOAD_ID) {
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).remove(downloadId)
        }
        clearPendingDownload()
        progressDialog = null
        finishStartup()
    }

    private fun resumePendingDownload(): Boolean {
        val downloadId = updatePreferences.getLong(KEY_DOWNLOAD_ID, INVALID_DOWNLOAD_ID)
        if (downloadId == INVALID_DOWNLOAD_ID) return false

        val targetVersion = updatePreferences.getLong(KEY_TARGET_VERSION_CODE, 0L)
        if (targetVersion <= installedVersionCode()) {
            clearPendingDownload()
            return false
        }
        pendingRelease = UpdateRelease(
            targetVersion,
            "",
            updatePreferences.getString(KEY_EXPECTED_SHA256, "").orEmpty(),
        )
        if (activityResumed) {
            if (progressDialog == null) showDownloadProgress()
            inspectPendingDownload()
        }
        return true
    }

    private fun inspectPendingDownload() {
        if (!activityResumed || isFinishing || isDestroyed) return
        val downloadId = updatePreferences.getLong(KEY_DOWNLOAD_ID, INVALID_DOWNLOAD_ID)
        if (downloadId == INVALID_DOWNLOAD_ID) return

        val query = DownloadManager.Query().setFilterById(downloadId)
        val cursor = (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).query(query)
        cursor.use {
            if (!it.moveToFirst()) {
                failPendingDownload(getString(R.string.update_download_failed))
                return
            }

            when (it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))) {
                DownloadManager.STATUS_SUCCESSFUL -> verifyDownloadedApk()
                DownloadManager.STATUS_FAILED -> {
                    val reason = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                    Log.e(TAG, "Update download failed with reason $reason.")
                    failPendingDownload(getString(R.string.update_download_failed))
                }
                else -> {
                    val downloaded = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                    val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                    if (total > 0) {
                        progressBar?.isIndeterminate = false
                        progressBar?.progress = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                        progressLabel?.text = getString(
                            R.string.update_download_progress,
                            progressBar?.progress ?: 0,
                        )
                    }
                    updateHandler.removeCallbacks(progressPoll)
                    updateHandler.postDelayed(progressPoll, DOWNLOAD_POLL_INTERVAL_MS)
                }
            }
        }
    }

    private fun verifyDownloadedApk() {
        if (hashCheckRunning) return
        val expectedHash = updatePreferences.getString(KEY_EXPECTED_SHA256, null)
        if (expectedHash == null) {
            failPendingDownload(getString(R.string.update_download_failed))
            return
        }

        hashCheckRunning = true
        updateHandler.removeCallbacks(progressPoll)
        progressLabel?.text = getString(R.string.update_verifying)
        updateExecutor.execute {
            try {
                val actualHash = sha256(updateApkFile())
                runOnUiThread {
                    hashCheckRunning = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (actualHash.equals(expectedHash, ignoreCase = true)) {
                        progressDialog?.dismiss()
                        progressDialog = null
                        pendingInstallFile = updateApkFile()
                        requestInstallPermissionOrInstall(pendingInstallFile!!)
                    } else {
                        Log.e(TAG, "Downloaded APK SHA-256 does not match the release metadata.")
                        failPendingDownload(getString(R.string.update_integrity_failed))
                    }
                }
            } catch (error: IOException) {
                runOnUiThread {
                    hashCheckRunning = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Log.e(TAG, "Could not verify the downloaded update APK.", error)
                    failPendingDownload(getString(R.string.update_download_failed))
                }
            } catch (error: NoSuchAlgorithmException) {
                runOnUiThread {
                    hashCheckRunning = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Log.e(TAG, "SHA-256 is unavailable on this device.", error)
                    failPendingDownload(getString(R.string.update_download_failed))
                }
            }
        }
    }

    private fun requestInstallPermissionOrInstall(file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canInstallPackages()) {
            installPermissionLauncher.launch(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")),
            )
            return
        }
        launchInstaller(file)
    }

    private fun launchInstaller(file: File) {
        if (installerLaunchInProgress) return
        if (!file.isFile) {
            failPendingDownload(getString(R.string.update_download_failed))
            return
        }
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(
                FileProvider.getUriForFile(this@SplashActivity, "$packageName.fileprovider", file),
                APK_MIME_TYPE,
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        clearPendingDownload()
        pendingInstallFile = null
        installerLaunchInProgress = true
        try {
            installerLauncher.launch(intent)
        } catch (error: ActivityNotFoundException) {
            Log.e(TAG, "No package installer can handle the downloaded APK.", error)
            Toast.makeText(this, R.string.update_installer_unavailable, Toast.LENGTH_LONG).show()
            finishStartup()
        } catch (error: SecurityException) {
            Log.e(TAG, "Could not open the package installer.", error)
            Toast.makeText(this, R.string.update_installer_unavailable, Toast.LENGTH_LONG).show()
            finishStartup()
        }
    }

    private fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()

    private fun updateApkFile(): File =
        File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), APK_FILE_NAME)

    private fun installedVersionCode(): Long {
        val packageInfo = packageManager.getPackageInfo(packageName, 0)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packageInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            packageInfo.versionCode.toLong()
        }
    }

    @Throws(IOException::class, NoSuchAlgorithmException::class)
    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun failPendingDownload(message: String) {
        val downloadId = updatePreferences.getLong(KEY_DOWNLOAD_ID, INVALID_DOWNLOAD_ID)
        if (downloadId != INVALID_DOWNLOAD_ID) {
            (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).remove(downloadId)
        }
        updateApkFile().delete()
        clearPendingDownload()
        progressDialog?.dismiss()
        progressDialog = null
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finishStartup()
    }

    private fun clearPendingDownload() {
        updatePreferences.edit {
            remove(KEY_DOWNLOAD_ID)
            remove(KEY_TARGET_VERSION_CODE)
            remove(KEY_EXPECTED_SHA256)
        }
        updateHandler.removeCallbacks(progressPoll)
    }

    private fun finishStartup() {
        if (startupFinished || isFinishing || isDestroyed) return
        startupFinished = true
        progressDialog?.dismiss()
        progressDialog = null
        continueSession()
    }

    private fun continueSession() {
        val preferences = getSharedPreferences("LOGIN_PREF", MODE_PRIVATE)
        preferences.edit { remove("SAVED_PASSWORD") }
        val role = AppRole.from(preferences.getString("SAVED_ROLE", null))
        val user = FirebaseAuth.getInstance().currentUser

        if (!preferences.getBoolean("IS_REMEMBERED", false) || role == null || user == null) {
            FirebaseAuth.getInstance().signOut()
            openMain()
            return
        }

        user.getIdToken(false)
            .addOnSuccessListener { tokenResult ->
                if (tokenResult.claims["effectiveRole"] == role.displayName) {
                    openDashboard(role)
                } else {
                    refreshRoleAndOpenDashboard(role)
                }
            }
            .addOnFailureListener {
                refreshRoleAndOpenDashboard(role)
            }
    }

    private fun refreshRoleAndOpenDashboard(role: AppRole) {
        RoleSession.activate(role)
            .addOnSuccessListener { openDashboard(role) }
            .addOnFailureListener {
                FirebaseAuth.getInstance().signOut()
                getSharedPreferences("LOGIN_PREF", MODE_PRIVATE).edit {
                    putBoolean("IS_REMEMBERED", false)
                    remove("SAVED_ROLE")
                }
                openMain()
            }
    }

    private fun openDashboard(role: AppRole) {
        val nextIntent = Intent(this, DashboardActivity::class.java)
            .putExtra("EXTRA_ROLE", role.displayName)
        open(nextIntent)
    }

    private fun openMain() {
        open(Intent(this, MainActivity::class.java))
    }

    private fun open(intent: Intent) {
        if (isFinishing || isDestroyed) return
        val options = ActivityOptions.makeCustomAnimation(this, android.R.anim.fade_in, android.R.anim.fade_out)
        startActivity(intent, options.toBundle())
        finish()
    }

    private data class UpdateRelease(
        val versionCode: Long,
        val apkUrl: String,
        val sha256: String,
    )

    private companion object {
        const val TAG = "InAppUpdate"
        const val UPDATE_COLLECTION = "app_config"
        const val UPDATE_DOCUMENT = "android"
        const val KEY_LATEST_VERSION_CODE = "latest_version_code"
        const val KEY_APK_URL = "apk_url"
        const val KEY_APK_SHA256 = "apk_sha256"
        const val UPDATE_PREFERENCES = "APP_UPDATE_PREF"
        const val KEY_DOWNLOAD_ID = "DOWNLOAD_ID"
        const val KEY_TARGET_VERSION_CODE = "TARGET_VERSION_CODE"
        const val KEY_EXPECTED_SHA256 = "EXPECTED_SHA256"
        const val APK_FILE_NAME = "inventorybuana-update.apk"
        const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        const val INVALID_DOWNLOAD_ID = -1L
        const val DOWNLOAD_POLL_INTERVAL_MS = 750L
        const val UPDATE_CHECK_TIMEOUT_MS = 8_000L
    }
}
