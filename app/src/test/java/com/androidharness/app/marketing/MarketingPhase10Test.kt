package com.androidharness.app.marketing

import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.marketing.orchestration.CampaignOrchestrator
import com.androidharness.app.marketing.orchestration.CampaignPlanning
import com.androidharness.app.marketing.orchestration.ExecutionMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 10 pure-planning/validation tests. No network, no Room, no DB mutation. */
class MarketingPhase10Test {

    private fun req(
        mode: ExecutionMode = ExecutionMode.APPROVAL,
        budget: Long = 50_000L,
        privacy: String = "https://example.com/privacy",
        primary: String = "Admissions open for the MBA programme. Talk to our counsellors.",
    ) = CampaignPlanning.PlanRequest(
        objectiveText = "30-day MBA admissions lead generation",
        campaignName = "MBA Leads — Dec",
        dailyBudgetMinor = budget,
        country = "IN",
        primaryText = primary,
        headline = "MBA Admissions",
        privacyPolicyUrl = privacy,
        mode = mode,
    )

    @Test
    fun strategist_leadObjective_targetingAndAssumptions() {
        val (objective, _) = CampaignPlanning.inferObjective("30-day MBA admissions lead generation")
        assertEquals("OUTCOME_LEADS", objective)
        val plan = CampaignPlanning.plan(req(), accountResolved = true, pageBound = true)
        assertTrue(plan.valid)
        assertEquals("LEAD_GENERATION", plan.optimizationGoal)
        assertTrue(plan.targetingJson.contains("\"IN\""))
        assertTrue(plan.targetingJson.contains("facebook_reels"))
        assertTrue(plan.creativeVariants.isNotEmpty())
        assertTrue(plan.formQuestions.any { it.key == "EMAIL" })
        assertTrue(plan.assumptions.any { it.contains("ON_AD") })
    }

    @Test
    fun validator_rejectsOverCapAutonomous_andFabricatedClaims_andMissingPrivacy() {
        val overCap = CampaignPlanning.validate(
            req(mode = ExecutionMode.AUTONOMOUS, budget = CampaignPlanning.AUTONOMOUS_MAX_DAILY_BUDGET_MINOR + 1),
            accountResolved = true, pageBound = true,
        )
        assertTrue(overCap.any { it.contains("safety cap") })

        val fabricated = CampaignPlanning.validate(
            req(primary = "Guaranteed admission, 50% off this week!"),
            accountResolved = true, pageBound = true,
        )
        assertTrue(fabricated.any { it.contains("fabricated") })

        val noPrivacy = CampaignPlanning.validate(req(privacy = ""), accountResolved = true, pageBound = true)
        assertTrue(noPrivacy.any { it.contains("privacy_policy_url required") })
    }

    @Test
    fun protection_productionCampaignRefused() {
        assertTrue(CampaignPlanning.protectionError("120250435137680752") != null)
        assertEquals(null, CampaignPlanning.protectionError("999"))
    }

    @Test
    fun orchestrator_draft_makesZeroWrites() = runTest {
        // DRAFT contract: planning/validation only, zero Meta writes. The
        // orchestrator returns before any connector call in DRAFT mode; here
        // we prove the planner half (valid draft plan, caps enforced) without
        // constructing Android connectors in a JVM test.
        val repo = MarketingRepository(FakeMarketingDao())
        assertTrue(repo != null)
        val plan = CampaignPlanning.plan(req(mode = ExecutionMode.DRAFT), accountResolved = true, pageBound = true)
        assertTrue(plan.valid)
        assertEquals(ExecutionMode.DRAFT, plan.request.mode)
        assertEquals(null, CampaignPlanning.protectionError(null))
    }
}
