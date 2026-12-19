package com.melopair.app.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.melopair.app.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class ReleaseAsset(
    @SerializedName("name") val name: String = "",
    @SerializedName("browser_download_url") val downloadUrl: String = "",
    @SerializedName("content_type") val contentType: String = "",
    @SerializedName("size") val size: Long = 0L
)

data class GitHubRelease(
    @SerializedName("tag_name") val tagName: String = "",
    @SerializedName("name") val name: String? = null,
    @SerializedName("body") val body: String? = null,
    @SerializedName("html_url") val htmlUrl: String = "",
    @SerializedName("assets") val assets: List<ReleaseAsset> = emptyList()
)

data class UpdateState(
    val hasUpdate: Boolean = false,
    val isChecking: Boolean = false,
    val latestVersion: String = "",
    val releaseTitle: String = "",
    val releaseNotes: String = "",
    val apkUrl: String = "",
    val htmlUrl: String = "",
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadedApkFile: File? = null,
    val isDismissed: Boolean = false,
    val errorMessage: String? = null
)

class AppUpdater(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        private const val TAG = "AppUpdater"
        private const val GITHUB_RELEASE_API = "https://api.github.com/repos/mohit4236b-svg/melopair-android/releases/latest"
        private const val PREFS_NAME = "melopair_updater_prefs"
        private const val KEY_LAST_CHECK_TIME = "last_check_timestamp"
        private const val CHECK_THROTTLE_MS = 12 * 60 * 60 * 1000L // 12 Hours
    }

    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val gson = Gson()

    private val _updateState = MutableStateFlow(UpdateState())
    val updateState: StateFlow<UpdateState> = _updateState.asStateFlow()

    init {
        // Automatic throttled check on init
        checkForUpdates(forceManual = false)
    }

    fun checkForUpdates(forceManual: Boolean = false) {
        val now = System.currentTimeMillis()
        val lastCheck = prefs.getLong(KEY_LAST_CHECK_TIME, 0L)
        if (!forceManual && (now - lastCheck) < CHECK_THROTTLE_MS) {
            Log.d(TAG, "Update check throttled (last checked ${(now - lastCheck) / 60000} mins ago)")
            return
        }

        _updateState.update { it.copy(isChecking = true, errorMessage = null) }

        scope.launch(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(GITHUB_RELEASE_API)
                    .header("Accept", "application/vnd.github.v3+json")
                    .header("User-Agent", "MeloPair-Android-AppUpdater")
                    .build()

                val response = okHttpClient.newCall(request).execute()
                if (!response.isSuccessful) {
                    val code = response.code
                    Log.w(TAG, "GitHub API returned error: $code")
                    withContext(Dispatchers.Main) {
                        _updateState.update { it.copy(isChecking = false, errorMessage = "GitHub API response: $code") }
                    }
                    return@launch
                }

                val bodyStr = response.body?.string().orEmpty()
                val release = gson.fromJson(bodyStr, GitHubRelease::class.java)

                prefs.edit().putLong(KEY_LAST_CHECK_TIME, now).apply()

                val remoteTag = release.tagName.trim()
                val currentVer = BuildConfig.VERSION_NAME

                val isNewer = isNewerVersion(remoteTag, currentVer)
                Log.i(TAG, "Update check: Remote=$remoteTag, Local=$currentVer, isNewer=$isNewer")

                if (isNewer) {
                    // Locate APK asset or fallback to release page
                    val apkAsset = release.assets.firstOrNull {
                        it.name.endsWith(".apk", ignoreCase = true) ||
                        it.contentType.contains("android.package-archive", ignoreCase = true)
                    }

                    val apkDownloadUrl = apkAsset?.downloadUrl ?: release.htmlUrl

                    withContext(Dispatchers.Main) {
                        _updateState.update {
                            it.copy(
                                hasUpdate = true,
                                isChecking = false,
                                latestVersion = remoteTag,
                                releaseTitle = release.name ?: "MeloPair $remoteTag",
                                releaseNotes = release.body.orEmpty(),
                                apkUrl = apkDownloadUrl,
                                htmlUrl = release.htmlUrl,
                                isDismissed = false
                            )
                        }
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        _updateState.update { it.copy(hasUpdate = false, isChecking = false) }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed checking for updates: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    _updateState.update { it.copy(isChecking = false, errorMessage = e.localizedMessage) }
                }
            }
        }
    }

    fun dismissUpdate() {
        _updateState.update { it.copy(isDismissed = true) }
    }

    fun downloadAndInstallUpdate(activity: Activity? = null) {
        val state = _updateState.value
        val apkUrl = state.apkUrl
        if (apkUrl.isBlank() || !apkUrl.endsWith(".apk", ignoreCase = true)) {
            // If direct APK link is not available, open the GitHub releases web page
            openReleasePage()
            return
        }

        // If APK already downloaded, trigger install
        val cachedFile = state.downloadedApkFile
        if (cachedFile != null && cachedFile.exists()) {
            installApk(cachedFile, activity)
            return
        }

        _updateState.update { it.copy(isDownloading = true, downloadProgress = 0f, errorMessage = null) }

        scope.launch(Dispatchers.IO) {
            try {
                val updatesDir = File(context.cacheDir, "updates")
                if (!updatesDir.exists()) updatesDir.mkdirs()
                val targetFile = File(updatesDir, "MeloPair-update.apk")
                if (targetFile.exists()) targetFile.delete()

                val request = Request.Builder().url(apkUrl).build()
                val response = okHttpClient.newCall(request).execute()

                if (!response.isSuccessful) {
                    throw RuntimeException("HTTP ${response.code} downloading update APK")
                }

                val body = response.body ?: throw RuntimeException("Empty response body downloading APK")
                val totalBytes = body.contentLength()
                val inputStream = body.byteStream()
                val outputStream = FileOutputStream(targetFile)

                val buffer = ByteArray(8192)
                var bytesRead: Int
                var downloadedBytes = 0L

                while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                    outputStream.write(buffer, 0, bytesRead)
                    downloadedBytes += bytesRead
                    if (totalBytes > 0) {
                        val progress = (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                        withContext(Dispatchers.Main) {
                            _updateState.update { it.copy(downloadProgress = progress) }
                        }
                    }
                }

                outputStream.flush()
                outputStream.close()
                inputStream.close()

                withContext(Dispatchers.Main) {
                    _updateState.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = 1f,
                            downloadedApkFile = targetFile
                        )
                    }
                    installApk(targetFile, activity)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Download APK failed: ${e.message}", e)
                withContext(Dispatchers.Main) {
                    _updateState.update {
                        it.copy(
                            isDownloading = false,
                            errorMessage = "Download failed: ${e.localizedMessage}"
                        )
                    }
                }
            }
        }
    }

    fun installApk(file: File, activity: Activity? = null) {
        try {
            if (!file.exists()) {
                Log.e(TAG, "APK file does not exist: ${file.absolutePath}")
                return
            }

            // Check Unknown Sources Permission on Android 8.0+ (Oreo, API 26+)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!context.packageManager.canRequestPackageInstalls()) {
                    Log.i(TAG, "Requesting ACTION_MANAGE_UNKNOWN_APP_SOURCES permission")
                    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                        data = Uri.parse("package:${context.packageName}")
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    context.startActivity(intent)
                    return
                }
            }

            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )

            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK
            }

            context.startActivity(installIntent)
            Log.i(TAG, "Package installer intent dispatched for ${file.name}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed launching package installer: ${e.message}", e)
            openReleasePage()
        }
    }

    fun openReleasePage() {
        val targetUrl = _updateState.value.htmlUrl.ifBlank {
            "https://github.com/mohit4236b-svg/melopair-android/releases/latest"
        }
        val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            context.startActivity(browserIntent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed launching browser for update link: ${e.message}")
        }
    }

    /**
     * Strict SemVer comparison (strips leading 'v', splits on '.', compares major.minor.patch).
     */
    private fun isNewerVersion(remoteVersion: String, localVersion: String): Boolean {
        val remoteClean = remoteVersion.trim().removePrefix("v").removePrefix("V")
        val localClean = localVersion.trim().removePrefix("v").removePrefix("V")

        val remoteParts = remoteClean.split(".").mapNotNull { it.takeWhile { ch -> ch.isDigit() }.toIntOrNull() }
        val localParts = localClean.split(".").mapNotNull { it.takeWhile { ch -> ch.isDigit() }.toIntOrNull() }

        val maxLen = maxOf(remoteParts.size, localParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val l = localParts.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }
}
