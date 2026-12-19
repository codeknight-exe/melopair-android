package com.melopair.app.stems

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

sealed interface ModelDownloadState {
    data object NotDownloaded : ModelDownloadState
    data class Downloading(val progress: Float, val bytesRead: Long, val totalBytes: Long) : ModelDownloadState
    data object Verifying : ModelDownloadState
    data class Ready(val modelFile: File) : ModelDownloadState
    data class Error(val message: String) : ModelDownloadState
}

/**
 * Manages on-demand downloading and SHA-256 verification of the quantized `htdemucs`
 * ONNX model in `context.filesDir/models/` so the APK stays lightweight.
 */
class StemModelManager(context: Context) {

    companion object {
        private const val TAG = "StemModelManager"
        private const val MODELS_DIR = "models"
        const val MODEL_FILENAME = "htdemucs_4stems.onnx"
        const val VERIFIED_MARKER_FILENAME = "htdemucs_4stems.onnx.verified"
        private const val LEGACY_MODEL_FILENAME = "htdemucs_fp16weights.onnx"

        // Verified public, unauthenticated MIT-licensed 4-stem HTDemucs ONNX model
        const val MODEL_URL =
            "https://huggingface.co/StemSplitio/htdemucs-onnx/resolve/main/htdemucs_fp16weights.onnx"
        const val DEFAULT_MODEL_URL = MODEL_URL

        // Expected SHA-256 hex digest for the published model (verified when non-blank)
        const val EXPECTED_SHA256 = ""
        const val MIN_VALID_MODEL_BYTES = 10_000_000L // 10 MB sanity floor

        fun getModelsDir(context: Context): File =
            File(context.applicationContext.filesDir, MODELS_DIR).apply { mkdirs() }

        fun getModelFile(context: Context): File =
            File(getModelsDir(context), MODEL_FILENAME)

        fun getVerifiedMarkerFile(context: Context): File =
            File(getModelsDir(context), VERIFIED_MARKER_FILENAME)

        /**
         * Validates that [file] exists, is >= 10 MB, and does not begin with HTML/JSON error content.
         * Returns `null` if valid, or a human-readable error message if invalid.
         * Deletes corrupt files (and any associated .verified / .ready marker) automatically.
         */
        fun validateAndCleanModelFile(file: File, markerFile: File? = null): String? {
            if (!file.exists()) {
                return "ONNX model not downloaded yet"
            }
            val size = file.length()
            if (size < MIN_VALID_MODEL_BYTES) {
                runCatching { file.delete() }
                runCatching { markerFile?.delete() }
                return "Corrupt ONNX model ($size bytes). Deleted — please re-download."
            }
            val headerText = runCatching {
                val buf = ByteArray(128)
                val read = file.inputStream().use { it.read(buf) }
                if (read <= 0) "" else String(buf, 0, read, Charsets.UTF_8).trimStart().lowercase()
            }.getOrDefault("")
            if (headerText.startsWith("<html") ||
                headerText.startsWith("<!doc") ||
                headerText.startsWith("<head") ||
                headerText.startsWith("<?xml") ||
                headerText.startsWith("{")
            ) {
                runCatching { file.delete() }
                runCatching { markerFile?.delete() }
                return "Downloaded model file is an HTML/JSON error page, not a valid ONNX model. Deleted — please re-download."
            }
            return null
        }

        fun deleteModelAndMarkers(context: Context) {
            val dir = getModelsDir(context)
            runCatching { File(dir, MODEL_FILENAME).delete() }
            runCatching { File(dir, VERIFIED_MARKER_FILENAME).delete() }
            runCatching { File(dir, "$MODEL_FILENAME.tmp").delete() }
            runCatching { File(dir, "$MODEL_FILENAME.ready").delete() }
            runCatching { File(dir, LEGACY_MODEL_FILENAME).delete() }
        }

        fun isModelDownloaded(context: Context): Boolean {
            val dir = getModelsDir(context)
            val model = File(dir, MODEL_FILENAME)
            val marker = File(dir, VERIFIED_MARKER_FILENAME)

            // One-time migration from legacy filename if valid
            if (!model.exists()) {
                val legacy = File(dir, LEGACY_MODEL_FILENAME)
                if (legacy.exists() && validateAndCleanModelFile(legacy) == null) {
                    if (legacy.renameTo(model)) {
                        runCatching {
                            marker.writeText("size=${model.length()}\n")
                        }
                    }
                }
            }

            if (validateAndCleanModelFile(model, marker) != null) return false
            if (!marker.exists()) return false

            val recordedSize = runCatching {
                marker.readLines()
                    .firstOrNull { it.startsWith("size=") }
                    ?.substringAfter("size=")
                    ?.trim()
                    ?.toLongOrNull()
            }.getOrNull()

            return recordedSize != null && recordedSize == model.length()
        }

        // Dedicated unauthenticated OkHttpClient (no cookieJar, no YouTube/auth interceptors)
        private val downloadClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }
    }

    private val appContext = context.applicationContext
    private val modelsDir = getModelsDir(appContext)
    private val modelFile = getModelFile(appContext)
    private val markerFile = getVerifiedMarkerFile(appContext)

    private val _downloadState = MutableStateFlow<ModelDownloadState>(
        if (isModelDownloaded()) ModelDownloadState.Ready(modelFile) else ModelDownloadState.NotDownloaded
    )
    val downloadState: StateFlow<ModelDownloadState> = _downloadState.asStateFlow()

    fun isModelDownloaded(): Boolean = isModelDownloaded(appContext)

    fun getModelFile(): File = modelFile

    fun deleteModel() {
        deleteModelAndMarkers(appContext)
        _downloadState.value = ModelDownloadState.NotDownloaded
    }

    suspend fun downloadModel(
        modelUrl: String = DEFAULT_MODEL_URL,
        expectedSha256: String = EXPECTED_SHA256
    ): Result<File> = withContext(Dispatchers.IO) {
        if (isModelDownloaded()) {
            _downloadState.value = ModelDownloadState.Ready(modelFile)
            return@withContext Result.success(modelFile)
        }

        val tempFile = File(modelsDir, "$MODEL_FILENAME.tmp")
        try {
            if (tempFile.exists()) tempFile.delete()
            _downloadState.value = ModelDownloadState.Downloading(0f, 0L, 0L)

            val request = Request.Builder()
                .url(modelUrl)
                .header("Accept", "application/octet-stream")
                .build()

            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val host = response.request.url.host
                    val err = "Model download failed (HTTP ${response.code} from $host)"
                    _downloadState.value = ModelDownloadState.Error(err)
                    return@withContext Result.failure(IllegalStateException(err))
                }

                val body = response.body ?: run {
                    val err = "Empty response body for ONNX model"
                    _downloadState.value = ModelDownloadState.Error(err)
                    return@withContext Result.failure(IllegalStateException(err))
                }

                val totalBytes = body.contentLength().coerceAtLeast(0L)
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(64 * 1024)
                var bytesReadTotal = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            bytesReadTotal += read

                            val progress = if (totalBytes > 0L) {
                                (bytesReadTotal.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            _downloadState.value = ModelDownloadState.Downloading(
                                progress = progress,
                                bytesRead = bytesReadTotal,
                                totalBytes = totalBytes
                            )
                        }
                        output.flush()
                    }
                }

                _downloadState.value = ModelDownloadState.Verifying

                if (totalBytes > 0L && bytesReadTotal != totalBytes) {
                    tempFile.delete()
                    val err = "Incomplete model download ($bytesReadTotal / $totalBytes bytes)"
                    _downloadState.value = ModelDownloadState.Error(err)
                    return@withContext Result.failure(IllegalStateException(err))
                }

                val validationError = validateAndCleanModelFile(tempFile, markerFile)
                if (validationError != null) {
                    _downloadState.value = ModelDownloadState.Error(validationError)
                    return@withContext Result.failure(IllegalStateException(validationError))
                }

                val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                if (expectedSha256.isNotBlank() && !actualSha256.equals(expectedSha256, ignoreCase = true)) {
                    tempFile.delete()
                    val err = "SHA-256 verification failed: expected $expectedSha256, got $actualSha256"
                    Log.e(TAG, err)
                    _downloadState.value = ModelDownloadState.Error(err)
                    return@withContext Result.failure(SecurityException(err))
                }

                if (modelFile.exists()) modelFile.delete()
                if (markerFile.exists()) markerFile.delete()
                if (!tempFile.renameTo(modelFile)) {
                    tempFile.copyTo(modelFile, overwrite = true)
                    tempFile.delete()
                }
                markerFile.writeText("size=${modelFile.length()}\nsha256=$actualSha256\n")

                Log.i(TAG, "ONNX model ready at ${modelFile.absolutePath} (size=${modelFile.length()}, SHA-256: $actualSha256)")
                _downloadState.value = ModelDownloadState.Ready(modelFile)
                Result.success(modelFile)
            }
        } catch (e: Exception) {
            runCatching { tempFile.delete() }
            val msg = e.message ?: "Model download error"
            Log.e(TAG, msg, e)
            _downloadState.value = ModelDownloadState.Error(msg)
            Result.failure(e)
        }
    }
}
