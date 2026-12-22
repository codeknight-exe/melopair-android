package com.melopair.app.update

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.melopair.app.BuildConfig
import com.melopair.app.MainActivity
import com.melopair.app.R
import com.melopair.app.network.MeloPairNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * GitHub Releases in-app update checker, notification dispatcher, and APK downloader/installer.
 *
 * Queries `https://api.github.com/repos/mohit4236b-svg/melopair-android/releases/latest` using
 * [MeloPairNetwork.okHttpClient], throttled to once every 6 hours unless forced manually.
 */
class GitHubUpdateManager(
    private val context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        private const val TAG = "GitHubUpdateManager"
        const val GITHUB_RELEASE_API = "https://api.github.com/repos/mohit4236b-svg/melopair-android/releases/latest"
        private const val PREFS_NAME = "melopair_github_updater_prefs"
        private const val KEY_LAST_CHECK_TIME = "last_check_timestamp"
        private const val KEY_DISMISSED_VERSION = "dismissed_version_tag"
        private const val KEY_NOTIFIED_VERSION = "notified_version_tag"
        private const val CHECK_THROTTLE_MS = 6 * 60 * 60 * 1000L // 6 Hours

        const val UPDATE_CHANNEL_ID = "melopair_updates"
        private const val UPDATE_NOTIFICATION_ID = 4409
        const val EXTRA_OPEN_UPDATE_SHEET = "extra_open_update_sheet"

        /**
         * Strict SemVer comparison (strips leading 'v', splits on '.', compares major.minor.patch).
         * Properly handles multi-digit segments (e.g. "1.10.0" > "1.2.0").
         */
        fun isNewerVersion(remoteVersion: String, localVersion: String): Boolean {
            val remoteClean = remoteVersion.trim().removePrefix("v").removePrefix("V")
            val localClean = localVersion.trim().removePrefix("v").removePrefix("V")
            if (remoteClean.isBlank()) return false

            val remoteParts = remoteClean.split(".")
                .mapNotNull { it.takeWhile(Char::isDigit).toIntOrNull() }
            val localParts = localClean.split(".")
                .mapNotNull { it.takeWhile(Char::isDigit).toIntOrNull() }

            if (remoteParts.isEmpty()) return false
            val maxLen = maxOf(remoteParts.size, localParts.size)
            for (i in 0 until maxLen) {
                val r = remoteParts.getOrElse(i) { 0 }
                val l = localParts.getOrElse(i) { 0 }
                if (r > l) return true
                if (r < l) return false
            }
            return false
        }

        fun parseReleaseJson(jsonBody: String): GitHubRelease? {
            return runCatching {
                Gson().fromJson(jsonBody, GitHubRelease::class.java)
            }.getOrNull()
        }
    }

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val client = MeloPairNetwork.okHttpClient

    private val _updateState = MutableStateFlow(UpdateState())
    val updateState: StateFlow<UpdateState> = _updateState.asStateFlow()

    private val _isForceUpdate = MutableStateFlow(false)
    val isForceUpdate: StateFlow<Boolean> = _isForceUpdate.asStateFlow()

    private val _downloadSizeText = MutableStateFlow("")
    val downloadSizeText: StateFlow<String> = _downloadSizeText.asStateFlow()

    private val _upToDateNotice = MutableStateFlow<String?>(null)
    val upToDateNotice: StateFlow<String?> = _upToDateNotice.asStateFlow()

    init {
        checkForUpdate(force = false)
    }

    fun clearUpToDateNotice() {
        _upToDateNotice.value = null
    }

    fun showSheetFromNotification() {
        _updateState.update { it.copy(isDismissed = false) }
    }

    fun checkForUpdate(force: Boolean = false) {
        val now = System.currentTimeMillis()
        val lastCheck = prefs.getLong(KEY_LAST_CHECK_TIME, 0L)
        if (!force && (now - lastCheck) < CHECK_THROTTLE_MS) {
            Log.d(TAG, "Update check throttled (${(now - lastCheck) / 60000}m ago)")
            return
        }

        _updateState.update { it.copy(isChecking = true, errorMessage = null) }

        scope.launch(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(GITHUB_RELEASE_API)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "MeloPair-Android")
                    .build()

                val response = client.newCall(request).execute()
                val code = response.code
                val bodyStr = response.body?.string().orEmpty()
                response.close()

                if (code == 404) {
                    Log.i(TAG, "No published GitHub release found (HTTP 404)")
                    prefs.edit().putLong(KEY_LAST_CHECK_TIME, now).apply()
                    withContext(Dispatchers.Main) {
                        _updateState.update { it.copy(hasUpdate = false, isChecking = false, errorMessage = null) }
                        if (force) {
                            _upToDateNotice.value = "You're on the latest version (v${BuildConfig.VERSION_NAME})"
                        }
                    }
                    return@launch
                }

                if (code !in 200..299) {
                    Log.w(TAG, "GitHub API returned HTTP $code")
                    withContext(Dispatchers.Main) {
                        _updateState.update {
                            it.copy(
                                isChecking = false,
                                errorMessage = if (force) "GitHub API returned HTTP $code" else null
                            )
                        }
                    }
                    return@launch
                }

                val release = parseReleaseJson(bodyStr)
                if (release == null || release.tagName.isBlank()) {
                    withContext(Dispatchers.Main) {
                        _updateState.update { it.copy(isChecking = false) }
                    }
                    return@launch
                }

                prefs.edit().putLong(KEY_LAST_CHECK_TIME, now).apply()

                val remoteTag = release.tagName.trim()
                val cleanRemote = remoteTag.removePrefix("v").removePrefix("V")
                val isNewer = isNewerVersion(remoteTag, BuildConfig.VERSION_NAME)
                Log.i(TAG, "Update check: remote=$cleanRemote, local=${BuildConfig.VERSION_NAME}, isNewer=$isNewer")

                if (isNewer) {
                    val apkAsset = release.assets.firstOrNull {
                        it.name.endsWith(".apk", ignoreCase = true) ||
                            it.contentType.contains("android.package-archive", ignoreCase = true)
                    }
                    val apkDownloadUrl = apkAsset?.downloadUrl ?: release.htmlUrl
                    val rawNotes = release.body.orEmpty()
                    val forceUpdate = rawNotes.contains("[FORCE]", ignoreCase = true)
                    val cleanNotes = rawNotes.replace("[FORCE]", "", ignoreCase = true).trim()
                    val dismissedTag = prefs.getString(KEY_DISMISSED_VERSION, null)
                    val alreadyDismissed = !force && !forceUpdate && dismissedTag == cleanRemote

                    withContext(Dispatchers.Main) {
                        _isForceUpdate.value = forceUpdate
                        _updateState.update {
                            it.copy(
                                hasUpdate = true,
                                isChecking = false,
                                latestVersion = remoteTag,
                                releaseTitle = release.name?.takeIf { n -> n.isNotBlank() } ?: "MeloPair v$cleanRemote",
                                releaseNotes = cleanNotes,
                                apkUrl = apkDownloadUrl,
                                htmlUrl = release.htmlUrl,
                                isDismissed = alreadyDismissed,
                                errorMessage = null
                            )
                        }
                    }

                    if (!alreadyDismissed) {
                        postUpdateNotification(cleanRemote, cleanNotes)
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        _isForceUpdate.value = false
                        _updateState.update { it.copy(hasUpdate = false, isChecking = false, errorMessage = null) }
                        if (force) {
                            _upToDateNotice.value = "You're on the latest version (v${BuildConfig.VERSION_NAME})"
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Update check failed: ${e.message}")
                withContext(Dispatchers.Main) {
                    _updateState.update {
                        it.copy(
                            isChecking = false,
                            errorMessage = if (force) "Update check failed: ${e.localizedMessage}" else null
                        )
                    }
                }
            }
        }
    }

    private fun postUpdateNotification(cleanRemote: String, releaseNotes: String) {
        val previouslyNotified = prefs.getString(KEY_NOTIFIED_VERSION, null)
        if (previouslyNotified == cleanRemote) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                UPDATE_CHANNEL_ID,
                "App Updates",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifications when a new MeloPair release is available on GitHub"
            }
            manager.createNotificationChannel(channel)
        }

        val firstLine = releaseNotes.lineSequence()
            .map { it.trim().trimStart('#', '*', '-', ' ') }
            .firstOrNull { it.isNotBlank() }
            ?: "Tap to download and install the latest release."

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_UPDATE_SHEET, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            UPDATE_NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("MeloPair v$cleanRemote Available")
            .setContentText(firstLine)
            .setStyle(NotificationCompat.BigTextStyle().bigText(firstLine))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        manager.notify(UPDATE_NOTIFICATION_ID, notification)
        prefs.edit().putString(KEY_NOTIFIED_VERSION, cleanRemote).apply()
    }

    fun dismissUpdate() {
        if (_isForceUpdate.value) return
        val cleanRemote = _updateState.value.latestVersion.trim().removePrefix("v").removePrefix("V")
        if (cleanRemote.isNotBlank()) {
            prefs.edit().putString(KEY_DISMISSED_VERSION, cleanRemote).apply()
        }
        _updateState.update { it.copy(isDismissed = true) }
    }

    fun downloadAndInstall(apkUrl: String = _updateState.value.apkUrl, activity: Activity? = null) {
        if (apkUrl.isBlank() || !apkUrl.endsWith(".apk", ignoreCase = true)) {
            openReleasePage()
            return
        }
        if (!apkUrl.startsWith("https://", ignoreCase = true)) {
            _updateState.update { it.copy(errorMessage = "Update rejected: download URL is not HTTPS.") }
            return
        }

        val cleanRemote = _updateState.value.latestVersion
            .trim()
            .removePrefix("v")
            .removePrefix("V")
            .ifBlank { "latest" }
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val finalFile = File(updatesDir, "MeloPair-$cleanRemote.apk")
        val cachedFile = _updateState.value.downloadedApkFile
        if (cachedFile != null && cachedFile.exists() && cachedFile == finalFile) {
            installApk(cachedFile, activity)
            return
        }

        _updateState.update { it.copy(isDownloading = true, downloadProgress = 0f, errorMessage = null) }
        _downloadSizeText.value = "Starting download…"

        scope.launch(Dispatchers.IO) {
            val tmpFile = File(updatesDir, "MeloPair-$cleanRemote.apk.tmp")
            try {
                if (tmpFile.exists()) tmpFile.delete()
                if (finalFile.exists()) finalFile.delete()

                val request = Request.Builder()
                    .url(apkUrl)
                    .header("User-Agent", "MeloPair-Android")
                    .build()
                val response = client.newCall(request).execute()
                if (!response.isSuccessful) {
                    response.close()
                    throw RuntimeException("HTTP ${response.code} downloading update APK")
                }

                val body = response.body ?: throw RuntimeException("Empty response body")
                val totalBytes = body.contentLength()
                body.byteStream().use { input ->
                    FileOutputStream(tmpFile).use { output ->
                        val buffer = ByteArray(8192)
                        var bytesRead: Int
                        var downloadedBytes = 0L
                        var lastUiEmitMs = 0L

                        while (input.read(buffer).also { bytesRead = it } != -1) {
                            output.write(buffer, 0, bytesRead)
                            downloadedBytes += bytesRead
                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastUiEmitMs >= 80L || downloadedBytes == totalBytes) {
                                lastUiEmitMs = nowMs
                                val progress = if (totalBytes > 0L) {
                                    (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                                val dlMb = downloadedBytes / (1024f * 1024f)
                                val sizeLabel = if (totalBytes > 0L) {
                                    val totMb = totalBytes / (1024f * 1024f)
                                    String.format("%.1f MB / %.1f MB • %d%%", dlMb, totMb, (progress * 100).toInt())
                                } else {
                                    String.format("%.1f MB", dlMb)
                                }
                                withContext(Dispatchers.Main) {
                                    _downloadSizeText.value = sizeLabel
                                    _updateState.update { it.copy(downloadProgress = progress) }
                                }
                            }
                        }
                        output.flush()
                    }
                }
                response.close()

                if (!tmpFile.renameTo(finalFile)) {
                    tmpFile.copyTo(finalFile, overwrite = true)
                    tmpFile.delete()
                }

                withContext(Dispatchers.Main) {
                    _downloadSizeText.value = "Download complete"
                    _updateState.update {
                        it.copy(
                            isDownloading = false,
                            downloadProgress = 1f,
                            downloadedApkFile = finalFile
                        )
                    }
                    installApk(finalFile, activity)
                }
            } catch (e: Exception) {
                Log.e(TAG, "APK download failed: ${e.message}", e)
                runCatching { tmpFile.delete() }
                withContext(Dispatchers.Main) {
                    _downloadSizeText.value = ""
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

    /**
     * The APK must be signed by the same certificate as the installed app before it is
     * handed to the package installer. Android enforces this on update, but checking
     * here turns a silent install failure into an explicit error and blocks installing
     * a differently-signed package as a separate app.
     */
    private fun hasTrustedSigner(apk: File): Boolean {
        return try {
            val pm = context.packageManager
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                PackageManager.GET_SIGNING_CERTIFICATES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_SIGNATURES
            }
            val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: return false
            if (archive.packageName != context.packageName) return false
            val installed = pm.getPackageInfo(context.packageName, flags)
            val archiveDigests = signerDigests(archive)
            val installedDigests = signerDigests(installed)
            archiveDigests.isNotEmpty() && archiveDigests == installedDigests
        } catch (e: Exception) {
            Log.w(TAG, "APK signer verification failed: ${e.message}")
            false
        }
    }

    private fun signerDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Current signers only: comparing history would reject a valid rotated-key update.
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        return signatures.orEmpty().map { sha256(it.toByteArray()) }.toSet()
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun installApk(file: File, activity: Activity? = null) {
        try {
            if (!file.exists()) return
            if (!hasTrustedSigner(file)) {
                runCatching { file.delete() }
                _updateState.update {
                    it.copy(
                        isDownloading = false,
                        downloadedApkFile = null,
                        errorMessage = "Update rejected: the APK is not signed by the same key as this app."
                    )
                }
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !context.packageManager.canRequestPackageInstalls()
            ) {
                val permIntent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK
                }
                context.startActivity(permIntent)
                return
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
            (activity ?: context).startActivity(installIntent)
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
        runCatching { context.startActivity(browserIntent) }
    }
}
