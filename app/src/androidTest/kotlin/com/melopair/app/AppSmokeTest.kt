package com.melopair.app

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import android.Manifest
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end smoke test on a real device/emulator.
 *
 * A single test launches the activity once: relaunching MainActivity in the same
 * instrumentation run races with the media service teardown of the previous test.
 */
@RunWith(AndroidJUnit4::class)
class AppSmokeTest {

    // Must run before the activity launches, otherwise the POST_NOTIFICATIONS dialog
    // takes focus and the Compose hierarchy is never attached.
    @get:Rule(order = 0)
    val notificationPermission: GrantPermissionRule =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            GrantPermissionRule.grant()
        }

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun appOpensSearchAndKeepsEveryTypedCharacter() {
        composeRule.waitForIdle()
        composeRule.onAllNodesWithContentDescription("Home").onFirst().assertExists()
        composeRule.onAllNodesWithContentDescription("Rooms").onFirst().assertExists()

        composeRule.onAllNodesWithContentDescription("Search").onFirst().performClick()
        composeRule.waitForIdle()

        // Regression guard: the field used to round-trip through a debounced StateFlow,
        // which reordered characters when the IME typed faster than recomposition.
        composeRule.onNode(hasSetTextAction()).performTextInput("kesariya")
        composeRule.onNode(hasSetTextAction()).assertTextContains("kesariya")
    }
}
