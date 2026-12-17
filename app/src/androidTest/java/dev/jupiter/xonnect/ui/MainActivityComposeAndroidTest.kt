package dev.jupiter.xonnect.ui

import android.Manifest
import android.os.Build
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.rule.GrantPermissionRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityComposeAndroidTest {

    @get:Rule(order = 0)
    val permissionRule: GrantPermissionRule = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        GrantPermissionRule.grant(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.POST_NOTIFICATIONS,
        )
    } else {
        GrantPermissionRule.grant(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
        )
    }

    @get:Rule(order = 1)
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun mainActivity_navigatesAcrossAll5TabsAndNewMaintenanceSettingsControls() {
        // 1. Home tab renders top bar & navigation sections
        composeRule.onNodeWithText("JupiterXonnect").assertIsDisplayed()
        composeRule.onNodeWithText("Home").assertIsDisplayed()
        composeRule.onNodeWithText("Trips").assertIsDisplayed()
        composeRule.onNodeWithText("Analytics").assertIsDisplayed()
        composeRule.onNodeWithText("ECU").assertIsDisplayed()
        composeRule.onNodeWithText("Settings").assertIsDisplayed()

        // 2. Trips tab -> Service & Maintenance subtext card + Edit dialog fields
        composeRule.onNodeWithText("Trips").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodes(hasScrollToIndexAction()).onFirst()
            .performScrollToNode(hasText("Service & Maintenance"))
        composeRule.onNodeWithText("Service & Maintenance").assertIsDisplayed()
        composeRule.onAllNodes(hasScrollToIndexAction()).onFirst()
            .performScrollToNode(hasText("Edit"))
        composeRule.onNodeWithText("Edit").performClick()
        composeRule.onNodeWithText("Next Service Date (YYYY-MM-DD)").assertIsDisplayed()
        composeRule.onNodeWithText("Insurance Expiry (YYYY-MM-DD)").assertIsDisplayed()
        composeRule.onNodeWithText("PUC Expiry (YYYY-MM-DD)").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").performClick()

        // 3. Analytics tab renders without errors
        composeRule.onNodeWithText("Analytics").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodesWithText("Ride Analytics").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Ride Analytics").assertIsDisplayed()

        // 4. ECU tab renders snapshot controls
        composeRule.onNodeWithText("ECU").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodesWithText("ECU Snapshot (0x11[17])").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("ECU Snapshot (0x11[17])").assertIsDisplayed()
        composeRule.onNodeWithText("Load Sample ECU").assertIsDisplayed()

        // 5. Settings tab -> Phone Readiness, Opt-in Weather toggle, and BLE Logs inner subpage
        composeRule.onNodeWithText("Settings").performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            composeRule.onAllNodesWithText("Bluetooth & Scooter").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onAllNodes(hasScrollToIndexAction()).onFirst()
            .performScrollToNode(hasText("Phone Readiness (Anti-Disconnect)"))
        composeRule.onNodeWithText("Phone Readiness (Anti-Disconnect)").assertIsDisplayed()
        composeRule.onAllNodes(hasScrollToIndexAction()).onFirst()
            .performScrollToNode(hasText("Mirror Location & Weather (0x5C/0x5D)"))
        composeRule.onNodeWithText("Mirror Location & Weather (0x5C/0x5D)").assertIsDisplayed()
        composeRule.onAllNodes(hasScrollToIndexAction()).onFirst()
            .performScrollToNode(hasText("Live BLE Frame Logs"))
        composeRule.onNodeWithText("Live BLE Frame Logs").performClick()
        composeRule.onNodeWithContentDescription("Back to Settings").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("Bluetooth & Scooter").assertIsDisplayed()
    }
}
