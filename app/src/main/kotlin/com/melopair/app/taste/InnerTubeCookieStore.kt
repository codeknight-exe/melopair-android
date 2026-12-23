package com.melopair.app.taste

import android.content.Context
import com.melopair.app.security.SecurityManager

/**
 * Encrypted storage for the opt-in YouTube Music web session.
 * The cookie header is only readable on this device and is wiped on disconnect.
 */
class InnerTubeCookieStore(private val context: Context) {

    data class Session(
        val cookieHeader: String,
        val sapisid: String,
        val visitorData: String
    )

    companion object {
        private const val KEY_COOKIE = "innertube_cookie_header"
        private const val KEY_SAPISID = "innertube_sapisid"
        private const val KEY_VISITOR = "innertube_visitor_data"
        val REQUIRED_COOKIES = listOf("SID", "HSID", "SSID", "APISID", "SAPISID")

        fun parseCookie(header: String, name: String): String? =
            header.split(';')
                .map { it.trim() }
                .firstOrNull { it.startsWith("$name=") }
                ?.substringAfter('=')
                ?.takeIf { it.isNotBlank() }

        fun hasAuthCookies(header: String): Boolean =
            REQUIRED_COOKIES.all { parseCookie(header, it) != null }
    }

    private val prefs by lazy { SecurityManager.getEncryptedPrefs(context) }

    fun save(cookieHeader: String, visitorData: String): Boolean {
        val sapisid = parseCookie(cookieHeader, "SAPISID") ?: return false
        prefs.edit()
            .putString(KEY_COOKIE, cookieHeader)
            .putString(KEY_SAPISID, sapisid)
            .putString(KEY_VISITOR, visitorData)
            .apply()
        return true
    }

    fun session(): Session? {
        val cookie = prefs.getString(KEY_COOKIE, null) ?: return null
        val sapisid = prefs.getString(KEY_SAPISID, null) ?: return null
        return Session(cookie, sapisid, prefs.getString(KEY_VISITOR, "").orEmpty())
    }

    fun hasSession(): Boolean = session() != null

    fun clear() {
        prefs.edit()
            .remove(KEY_COOKIE)
            .remove(KEY_SAPISID)
            .remove(KEY_VISITOR)
            .apply()
    }
}
