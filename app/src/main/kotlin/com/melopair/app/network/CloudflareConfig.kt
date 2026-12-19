package com.melopair.app.network

object CloudflareConfig {
    const val BASE_URL = "https://melopair-cloudflare.melopair.workers.dev"
    const val WS_BASE_URL = "wss://melopair-cloudflare.melopair.workers.dev"
    // Must be the real Web OAuth client of the same Google Cloud project as
    // google-services.json (client_type 3). A made-up ID makes Credential Manager
    // return no credential, which used to look like "spinner then nothing".
    const val GOOGLE_WEB_CLIENT_ID = "19402606302-39h2747d8flp1vck539om53k7dpsk65t.apps.googleusercontent.com"
}
