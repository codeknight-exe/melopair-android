package com.melopair.app.network

import android.net.Uri
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Models the exact client identities from Echo-Music / InnerTube.
 * googlevideo compares the `c=` and `cver=` URL parameters against the headers
 * of the media request. Native mobile clients (VISIONOS, ANDROID_VR, ANDROID, IOS)
 * must NEVER send browser Origin / Referer headers (sending them causes HTTP 403!).
 */
data class PlayerClient(
    val clientName: String,
    val clientVersion: String,
    val userAgent: String,
    val origin: String? = null
) {
    val referer: String? get() = origin?.let { "$it/" }

    fun mediaHeaders(): Map<String, String> = buildMap {
        put("User-Agent", userAgent)
        origin?.let { put("Origin", it) }
        referer?.let { put("Referer", it) }
    }

    companion object {
        const val MUSIC_ORIGIN = "https://music.youtube.com"
        const val YOUTUBE_ORIGIN = "https://www.youtube.com"

        const val WEB_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/141.0.0.0 Safari/537.36"

        val VISIONOS = PlayerClient(
            clientName = "VISIONOS",
            clientVersion = "0.1",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Safari/605.1.15"
        )

        val ANDROID_VR = PlayerClient(
            clientName = "ANDROID_VR",
            clientVersion = "1.65.10",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        )

        val ANDROID_VR_LEGACY = PlayerClient(
            clientName = "ANDROID_VR",
            clientVersion = "1.43.32",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.43.32 (Linux; U; Android 12; en_US; Quest 3; Build/SQ3A.220605.009.A1; Cronet/107.0.5284.2)"
        )

        val ANDROID = PlayerClient(
            clientName = "ANDROID",
            clientVersion = "21.03.38",
            userAgent = "com.google.android.youtube/21.03.38 (Linux; U; Android 14) gzip"
        )

        val ANDROID_MUSIC = PlayerClient(
            clientName = "ANDROID_MUSIC",
            clientVersion = "8.39.42",
            userAgent = "com.google.android.apps.youtube.music/8.39.42 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002) gzip"
        )

        val IOS = PlayerClient(
            clientName = "IOS",
            clientVersion = "21.03.1",
            userAgent = "com.google.ios.youtube/21.03.1 (iPhone16,2; U; CPU iOS 18_2 like Mac OS X;)"
        )

        val WEB_REMIX = PlayerClient(
            clientName = "WEB_REMIX",
            clientVersion = "1.20260213.01.00",
            userAgent = WEB_USER_AGENT,
            origin = MUSIC_ORIGIN
        )

        val WEB = PlayerClient(
            clientName = "WEB",
            clientVersion = "2.20260213.00.00",
            userAgent = WEB_USER_AGENT,
            origin = YOUTUBE_ORIGIN
        )

        val TVHTML5 = PlayerClient(
            clientName = "TVHTML5",
            clientVersion = "7.20260213.00.00",
            userAgent = "Mozilla/5.0(SMART-TV; Linux; Tizen 4.0.0.2) AppleWebkit/605.1.15 (KHTML, like Gecko) SamsungBrowser/9.2 TV Safari/605.1.15",
            origin = YOUTUBE_ORIGIN
        )

        fun forStreamUrl(url: String): PlayerClient {
            return try {
                val uri = Uri.parse(url)
                val c = uri.getQueryParameter("c")?.uppercase(Locale.ROOT)
                val cver = uri.getQueryParameter("cver")
                when {
                    c == "VISIONOS" -> VISIONOS
                    c == "ANDROID_VR" -> if (cver == ANDROID_VR_LEGACY.clientVersion) ANDROID_VR_LEGACY else ANDROID_VR
                    c == "ANDROID_MUSIC" -> ANDROID_MUSIC
                    c?.startsWith("ANDROID") == true -> ANDROID
                    c?.startsWith("IOS") == true -> IOS
                    c == "WEB_REMIX" -> WEB_REMIX
                    c == "WEB" || c == "MWEB" -> WEB
                    c?.startsWith("TVHTML5") == true -> TVHTML5
                    else -> VISIONOS
                }
            } catch (e: Exception) {
                VISIONOS
            }
        }
    }
}

class InMemoryCookieJar : CookieJar {
    private companion object {
        // Music streaming pulls hundreds of googlevideo hosts; without a cap this map
        // grows for the whole process lifetime and leaks memory.
        const val MAX_COOKIES_PER_HOST = 64
    }

    private val cookieStore = ConcurrentHashMap<String, MutableList<Cookie>>()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        val host = url.host
        val existing = cookieStore.getOrPut(host) { Collections.synchronizedList(mutableListOf()) }
        for (cookie in cookies) {
            existing.removeAll { it.name == cookie.name }
            existing.add(cookie)
        }
        synchronized(existing) {
            if (existing.size > MAX_COOKIES_PER_HOST) {
                existing.subList(0, existing.size - MAX_COOKIES_PER_HOST).clear()
            }
        }
        if (host.contains("youtube.com")) {
            val ytList = cookieStore.getOrPut("youtube.com") { Collections.synchronizedList(mutableListOf()) }
            for (cookie in cookies) {
                ytList.removeAll { it.name == cookie.name }
                ytList.add(cookie)
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val host = url.host
        val result = mutableListOf<Cookie>()
        val now = System.currentTimeMillis()

        cookieStore[host]?.let { list ->
            synchronized(list) {
                list.removeAll { it.expiresAt < now }
                result.addAll(list)
            }
        }

        if (host.endsWith("googlevideo.com") || host.endsWith("youtube.com")) {
            cookieStore["youtube.com"]?.let { list ->
                synchronized(list) {
                    list.removeAll { it.expiresAt < now }
                    for (c in list) {
                        if (result.none { it.name == c.name }) {
                            result.add(c)
                        }
                    }
                }
            }
        }

        return result
    }

    fun clear() {
        cookieStore.clear()
    }
}

object MeloPairNetwork {
    val cookieJar = InMemoryCookieJar()

    @Volatile
    var activeUserAgent: String = PlayerClient.VISIONOS.userAgent

    @Volatile
    var visitorData: String? = null

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(cookieJar)
            .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val origReq = chain.request()
                val url = origReq.url.toString()
                val builder = origReq.newBuilder()

                if (url.contains("googlevideo.com")) {
                    // Dynamic media header dressing mirroring Echo-Music PlayerClient.forStreamUrl:
                    // NEVER send browser Origin/Referer for native mobile streams (causes instant HTTP 403!)
                    val client = PlayerClient.forStreamUrl(url)
                    val headers = client.mediaHeaders()
                    for ((k, v) in headers) {
                        builder.header(k, v)
                    }
                    if (origReq.header("Accept").isNullOrBlank()) {
                        builder.header("Accept", "*/*")
                    }
                } else if (url.contains("music.youtube.com")) {
                    if (origReq.header("User-Agent").isNullOrBlank()) {
                        builder.header("User-Agent", PlayerClient.WEB_USER_AGENT)
                    }
                    if (origReq.header("Accept").isNullOrBlank()) {
                        builder.header("Accept", "application/json, */*")
                    }
                } else if (url.contains("youtube.com")) {
                    if (origReq.header("User-Agent").isNullOrBlank()) {
                        builder.header("User-Agent", activeUserAgent)
                    }
                    if (origReq.header("Accept").isNullOrBlank()) {
                        builder.header("Accept", "*/*")
                    }
                }

                chain.proceed(builder.build())
            }
            .build()
    }
}
