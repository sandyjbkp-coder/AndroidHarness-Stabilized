package com.androidharness.app.marketing.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidharness.app.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phase 4 functional instrumentation test: verifies the CI-built APK exposes
 * the Marketing Intelligence dashboard and its 10 navigation tabs.
 *
 * Runs inside the AndroidHarness CI workflow against the built
 * com.androidharness.app.ci.debug APK. Uses Compose UI test semantics.
 */
@RunWith(AndroidJUnit4::class)
class MarketingIntelligenceTabsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun marketingIntelligenceTabsAreAllPresent() {
        assertTrue(
            "Package must be com.androidharness.app.ci.debug",
            context.packageName == "com.androidharness.app.ci.debug",
        )
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val scenario = intent?.let { ActivityScenario.launch<MainActivity>(it) } ?: return
        scenario.use {
            // Give the Compose graph time to settle
            Thread.sleep(8_000)
            // The dashboard renders a tab bar with these 10 labels. We assert
            // each one is present in the accessibility tree of the activity.
            val expectedTabs = listOf(
                "Overview",
                "Campaigns",
                "Leads",
                "SEO",
                "Creative",
                "Reports",
                "Agents",
                "Approvals",
                "Integrations",
                "Settings",
            )
            val missing = expectedTabs.filter { tab ->
                try {
                    composeRule.onNodeWithText(tab, useUnmergedTree = true).fetchSemanticsNode()
                    false
                } catch (_: Exception) {
                    true
                }
            }
            assertTrue(
                "Marketing Intelligence tabs missing from accessibility tree: $missing",
                missing.isEmpty(),
            )
        }
    }
}
