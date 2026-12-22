package com.melopair.app

import android.appwidget.AppWidgetManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Guards the widget pack against the regression where two of the three providers
 * existed in code but were never declared in the manifest, so they could never
 * be placed on a launcher.
 */
@RunWith(AndroidJUnit4::class)
class WidgetRegistrationTest {

    @Test
    fun allWidgetProvidersAreRegistered() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val providers = AppWidgetManager.getInstance(context)
            .installedProviders
            .map { it.provider.className }
            .toSet()

        assertTrue(
            "MeloPairWidgetProvider missing from the manifest",
            providers.contains("com.melopair.app.widget.MeloPairWidgetProvider")
        )
        assertTrue(
            "MeloPairLyricsWidgetProvider missing from the manifest",
            providers.contains("com.melopair.app.widget.MeloPairLyricsWidgetProvider")
        )
        assertTrue(
            "MeloPairVinylWidgetProvider missing from the manifest",
            providers.contains("com.melopair.app.widget.MeloPairVinylWidgetProvider")
        )
    }
}
