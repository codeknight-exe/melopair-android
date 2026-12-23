package com.melopair.app.ui.components

import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.melopair.app.taste.InnerTubeCookieStore
import com.melopair.app.ui.theme.TextMuted
import com.melopair.app.ui.theme.TextPrimary
import com.melopair.app.ui.theme.TextSecondary

/**
 * Opt-in YouTube Music connection.
 *
 * Consent is required before any sign-in UI is shown. The WebView session is only
 * used to capture the cookies the importer needs; the user can cancel or disconnect
 * at any time and the session is stored encrypted on the device.
 */
@Composable
fun InnerTubeLoginSheet(
    onDismiss: () -> Unit,
    onConnected: (cookieHeader: String, visitorData: String) -> Unit
) {
    var consented by remember { mutableStateOf(false) }
    var cookieHeader by remember { mutableStateOf("") }
    var visitorData by remember { mutableStateOf("") }
    val accent = MaterialTheme.colorScheme.primary

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0D0D0F))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Connect YouTube Music",
                color = TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
            }
        }

        if (!consented) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "Unofficial connection",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "MeloPair signs in to music.youtube.com on this device to read " +
                        "your liked songs and listening history. This is not an official " +
                        "YouTube feature and may violate YouTube's Terms of Service - " +
                        "your account, your responsibility.\n\n" +
                        "The session is stored encrypted on this device only, is never " +
                        "uploaded, and can be deleted at any time.",
                    color = TextSecondary,
                    fontSize = 13.sp
                )
                Button(
                    onClick = { consented = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("I understand, continue")
                }
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text("Cancel", color = TextMuted, fontSize = 12.sp)
                }
            }
        } else {
            Box(modifier = Modifier.weight(1f)) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        @android.annotation.SuppressLint("SetJavaScriptEnabled")
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView, url: String) {
                                    if (!url.contains("music.youtube.com")) return
                                    val cookie =
                                        CookieManager.getInstance().getCookie("https://music.youtube.com")
                                            ?: return
                                    if (!InnerTubeCookieStore.hasAuthCookies(cookie)) return
                                    cookieHeader = cookie
                                    view.evaluateJavascript(
                                        "(window.ytcfg && window.ytcfg.get('VISITOR_DATA')) || ''"
                                    ) { result ->
                                        visitorData = result?.trim('"')
                                            ?.takeIf { it.isNotBlank() && it != "null" }
                                            ?: ""
                                    }
                                }
                            }
                            loadUrl("https://music.youtube.com")
                        }
                    }
                )
            }
            Button(
                onClick = { onConnected(cookieHeader, visitorData) },
                enabled = cookieHeader.isNotEmpty(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Text(
                    if (cookieHeader.isEmpty()) "Sign in above to continue" else "Use this account",
                    color = if (cookieHeader.isEmpty()) TextMuted else Color.White
                )
            }
        }
    }
}
