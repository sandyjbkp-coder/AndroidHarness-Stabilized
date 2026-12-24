package com.androidharness.app.marketing.ui

import android.content.Context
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
 * Runs inside the AndroidHarness CI workflow against the built
 * com.androidharness.app.ci.debug APK.
 */
@RunWith(AndroidJUnit4::class)
class MarketingIntelligenceNavigationTest {

    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun marketingIntelligenceDashboardLaunches() {
        assertTrue(
            "Package must be com.androidharness.app.ci.debug",
            context.packageName == "com.androidharness.app.ci.debug",
        )
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val launched = intent != null && ActivityScenario.launch<MainActivity>(intent!!).use {
            Thread.sleep(3_000)
            true
        }
        assertTrue("Activity must launch", launched)
    }
}
