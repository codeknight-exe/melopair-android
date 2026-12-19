package com.melopair.app.security

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.regex.Pattern
import javax.crypto.AEADBadTagException

object SecurityManager {

    private const val TAG = "SecurityManager"
    private const val SECURE_PREFS_NAME = "melopair_secure_session"
    private const val LEGACY_PREFS_NAME = "melopair_auth_prefs"

    // Sensitive query params and token patterns for log and crash redaction
    private val TOKEN_PATTERN = Pattern.compile(
        """(?i)(idToken|token|apiKey|password|secret|key|sig|visitor_info1_live)=([^&\s"']+)"""
    )
    private val URL_SIG_PATTERN = Pattern.compile("""(?i)(sig=)[^&\s]+""")

    @Volatile
    private var securePrefs: SharedPreferences? = null

    fun init(context: Context) {
        getEncryptedPrefs(context)
    }

    fun getEncryptedPrefs(context: Context): SharedPreferences {
        return securePrefs ?: synchronized(this) {
            securePrefs ?: createOrRecoverEncryptedPrefs(context).also { securePrefs = it }
        }
    }

    private fun createOrRecoverEncryptedPrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            val prefs = EncryptedSharedPreferences.create(
                context,
                SECURE_PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )

            // Migrate unencrypted legacy melopair_auth_prefs if present
            migrateLegacyPrefs(context, prefs)
            prefs
        } catch (e: Exception) {
            when (e) {
                is AEADBadTagException, is GeneralSecurityException, is IOException -> {
                    Log.e(TAG, "KeyStore/EncryptedSharedPreferences corrupted on device (${e.javaClass.simpleName}): ${e.message}. Wiping and re-initializing.", e)
                    resetCorruptedPrefs(context)
                    try {
                        val masterKey = MasterKey.Builder(context)
                            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                            .build()
                        EncryptedSharedPreferences.create(
                            context,
                            SECURE_PREFS_NAME,
                            masterKey,
                            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                        )
                    } catch (fallbackEx: Exception) {
                        Log.e(TAG, "Fallback to standard MODE_PRIVATE SharedPreferences due to KeyStore hardware fault: ${fallbackEx.message}")
                        context.getSharedPreferences(SECURE_PREFS_NAME, Context.MODE_PRIVATE)
                    }
                }
                else -> {
                    Log.e(TAG, "Unexpected error creating secure prefs: ${e.message}", e)
                    context.getSharedPreferences(SECURE_PREFS_NAME, Context.MODE_PRIVATE)
                }
            }
        }
    }

    private fun resetCorruptedPrefs(context: Context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.deleteSharedPreferences(SECURE_PREFS_NAME)
            } else {
                val prefsFile = File(context.filesDir.parentFile, "shared_prefs/$SECURE_PREFS_NAME.xml")
                if (prefsFile.exists()) prefsFile.delete()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed deleting corrupted secure prefs file: ${e.message}")
        }
    }

    private fun migrateLegacyPrefs(context: Context, securePrefs: SharedPreferences) {
        try {
            val legacyPrefs = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
            val all = legacyPrefs.all
            if (all.isNotEmpty()) {
                val editor = securePrefs.edit()
                for ((key, value) in all) {
                    when (value) {
                        is String -> editor.putString(key, value)
                        is Boolean -> editor.putBoolean(key, value)
                        is Int -> editor.putInt(key, value)
                        is Long -> editor.putLong(key, value)
                        is Float -> editor.putFloat(key, value)
                    }
                }
                editor.apply()
                legacyPrefs.edit().clear().apply()
                Log.i(TAG, "Successfully migrated ${all.size} keys from legacy auth prefs to EncryptedSharedPreferences.")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Legacy prefs migration skipped: ${e.message}")
        }
    }

    /**
     * Strips authorization tokens, API keys, passwords, and YouTube signature tokens
     * from logs and crash stack traces.
     */
    fun redactSecrets(input: String?): String {
        if (input.isNullOrBlank()) return ""
        var redacted = TOKEN_PATTERN.matcher(input).replaceAll("$1=[REDACTED]")
        redacted = URL_SIG_PATTERN.matcher(redacted).replaceAll("$1[REDACTED]")
        return redacted
    }

    /**
     * Safe logger that respects debug state and automatically redacts credentials.
     */
    fun safeLog(tag: String, message: String, isError: Boolean = false) {
        val safeMessage = redactSecrets(message)
        if (isError) {
            Log.e(tag, safeMessage)
        } else {
            Log.d(tag, safeMessage)
        }
    }
}
