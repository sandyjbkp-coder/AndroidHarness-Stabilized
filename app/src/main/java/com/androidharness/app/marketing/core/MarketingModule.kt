package com.androidharness.app.marketing.core

import com.androidharness.app.marketing.agents.MarketingAgentEngine
import com.androidharness.app.marketing.ai.MarketingModelRouter
import com.androidharness.app.marketing.ai.UnconfiguredMarketingModelRouter
import com.androidharness.app.marketing.database.MarketingRepository

/**
 * Single wiring point for the marketing foundation.
 *
 * Phase 1 wiring: the agent engine is built from the Room repository and
 * the (still unconfigured) model router. When a real provider lands, swap
 * [modelRouter] below — agents automatically gain AI narration; until then
 * every agent runs deterministically and says so in its output.
 */
object MarketingModule {

    /** No provider connected yet: all AI entry points fail loudly. */
    val modelRouter: MarketingModelRouter = UnconfiguredMarketingModelRouter()

    /** Feature flag: dashboard entry is shown only while this is true. */
    const val FEATURE_ENABLED: Boolean = true

    fun agentEngine(repo: MarketingRepository): MarketingAgentEngine =
        MarketingAgentEngine(repo, modelRouter)
}
