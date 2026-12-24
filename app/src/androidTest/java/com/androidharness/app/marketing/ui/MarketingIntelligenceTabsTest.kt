package com.androidharness.app.marketing.ui

import android.content.Context
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidharness.app.MainActivity
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phase 4 functional instrumentation test: verifies the CI-built APK exposes
 * the Marketing Intelligence dashboard and its 10 navigation tabs.
 *
 * Uses the Android accessibility API (AccessibilityNodeInfo) to enumerate the
 * accessibility tree - no Compose test-host needed, no blind coordinates.
 */
@RunWith(AndroidJUnit4::class)
class MarketingIntelligenceTabsTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun collectTexts(root: AccessibilityNodeInfo, out: MutableList<String>, depth: Int) {
        if (depth > 60) return
        val text = root.text?.toString()
        val desc = root.contentDescription?.toString()
        if (!text.isNullOrBlank()) out += text
        if (!desc.isNullOrBlank()) out += desc
        val childCount = root.childCount
        for (i in 0 until childCount) {
            try {
                val child = root.getChild(i)
                collectTexts(child, out, depth + 1)
            } catch (_: Exception) {
                // ignore children that cannot be traversed
            }
        }
    }

    @Test
    fun marketingIntelligenceTabsAreAllPresent() {
        assertTrue(
            "Package must be com.androidharness.app.ci.debug",
            context.packageName == "com.androidharness.app.ci.debug",
        )
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val scenario = intent?.let { ActivityScenario.launch<MainActivity>(it) } ?: return
        scenario.use {
            Thread.sleep(10_000)
            val root = scenario.onActivity { activity ->
                val window = activity.window
                val decor = window.decorView
                decor
            }
            val out = mutableListOf<String>()
            collectTexts(root, out, 0)
            val joined = out.joinToString("\n")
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
            val missing = expectedTabs.filter { tab -> !joined.contains(tab) }
            assertTrue(
                "Marketing Intelligence tabs missing from accessibility tree: $missing\nTree preview: ${joined.take(2000)}",
                missing.isEmpty(),
            )
        }
    }
}
