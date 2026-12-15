package com.androidharness.app.marketing.ai

import com.androidharness.app.marketing.core.CampaignInsight

/**
 * Pure rules engine for model routing (Phase 0 foundation).
 *
 * Given a [MarketingModelRouter.Capability] and coarse request signals, it
 * picks a provider *tier*. Actual provider instances are injected later
 * (Phase 1+); this file contains decisions only - no inference, no I/O.
 */
object MarketingRoutingRules {

    enum class ProviderTier {
        /** On-device / LAN OpenAI-compatible server (Ollama, LM Studio, llama.cpp). */
        LOCAL,

        /** Cloud provider via the existing harness LlmProvider stack. */
        CLOUD,

        /** No provider may be used (e.g. unapproved spend action). */
        NONE,
    }

    data class RoutingContext(
        val capability: MarketingModelRouter.Capability,
        val containsPersonalData: Boolean = false,
        val estimatedInputTokens: Int = 0,
        val requiresVision: Boolean = false,
        val allowCloudWithPii: Boolean = false,
    )

    /**
     * Privacy-first rules:
     * - Vision always needs a vision-capable tier (handled by LOCAL/CLOUD
     *   provider support flags, rule here only gates PII).
     * - Personal data (leads) must not go to CLOUD unless explicitly allowed.
     * - TOOL_CALLING for mutating actions is never auto-routable in Phase 0.
     */
    fun tierFor(ctx: RoutingContext): ProviderTier = when {
        ctx.capability == MarketingModelRouter.Capability.TOOL_CALLING -> ProviderTier.NONE
        ctx.containsPersonalData && !ctx.allowCloudWithPii -> ProviderTier.LOCAL
        ctx.requiresVision -> ProviderTier.CLOUD
        else -> ProviderTier.CLOUD
    }

    /** Very cheap heuristic: treat >32k tokens of context as "large". */
    fun isLargeContext(estimatedInputTokens: Int): Boolean = estimatedInputTokens > 32_000

    /** Local-first only when the tier decision already picked LOCAL. */
    fun preferLocal(ctx: RoutingContext): Boolean =
        tierFor(ctx) == ProviderTier.LOCAL
}

object MarketingInsightsRules {

    sealed interface Alert {
        data class HighCpl(val insight: CampaignInsight, val threshold: Double) : Alert
        data class ZeroConversionsWithSpend(val insight: CampaignInsight) : Alert
        data class CreativeFatigueSuspected(val insight: CampaignInsight) : Alert
    }

    fun evaluate(insight: CampaignInsight, cplThreshold: Double = 1000.0): List<Alert> {
        val alerts = mutableListOf<Alert>()
        val cpl = insight.costPerConversion
        if (cpl != null && cpl > cplThreshold) alerts += Alert.HighCpl(insight, cplThreshold)
        if ((insight.spend ?: 0.0) > 0 && insight.conversions == 0L && (insight.clicks ?: 0) > 0) {
            alerts += Alert.ZeroConversionsWithSpend(insight)
        }
        if ((insight.impressions ?: 0) > 10_000 && (insight.computedCtr ?: 1.0) < 0.005) {
            alerts += Alert.CreativeFatigueSuspected(insight)
        }
        return alerts
    }
}
