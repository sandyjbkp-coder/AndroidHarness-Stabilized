package com.androidharness.app.marketing.ai

import com.androidharness.app.marketing.core.CampaignInsight
import com.androidharness.app.marketing.core.Lead
import com.androidharness.app.marketing.core.SheetTable

/**
 * Provider-independent routing surface for marketing AI calls (Phase 0).
 *
 * Implementations adapt one concrete provider (cloud LLM, local
 * OpenAI-compatible server, ...). No implementation ships in Phase 0:
 * [UnconfiguredMarketingModelRouter] fails loudly so nothing silently
 * pretends inference works before a provider is connected and tested.
 *
 * Tool calls go through the existing harness Tool system
 * (com.androidharness.app.tools.Tool / ToolRegistry) - this router only
 * *requests* a tool execution, it never executes tools itself.
 */
interface MarketingModelRouter {

    /** Capability the caller needs; used by routing rules to pick a provider. */
    enum class Capability {
        TEXT_GENERATION,
        IMAGE_ANALYSIS,
        MARKETING_ANALYSIS,
        REPORT_WRITING,
        TOOL_CALLING,
    }

    data class TextRequest(
        val prompt: String,
        val systemPrompt: String? = null,
        val maxTokens: Int = 1024,
    )

    data class TextResponse(
        val text: String,
        val providerId: String,
        val modelId: String,
    )

    data class ImageRef(
        val uriOrPath: String,
        val mimeType: String = "image/*",
    )

    /** A marketing-data analysis request (campaigns/leads/sheet joined). */
    data class MarketingAnalysisRequest(
        val insights: List<CampaignInsight> = emptyList(),
        val leads: List<Lead> = emptyList(),
        val sheet: SheetTable? = null,
        val question: String = "",
    )

    data class ReportRequest(
        val title: String,
        val insights: List<CampaignInsight> = emptyList(),
        val leads: List<Lead> = emptyList(),
        val notes: String = "",
    )

    data class ToolCallRequest(
        val toolName: String,
        val argumentsJson: String,
    )

    data class ToolCallResponse(
        val toolName: String,
        val resultJson: String,
        val providerId: String,
    )

    /** Plain text generation (ad copy, summaries, follow-up drafts). */
    suspend fun generateText(request: TextRequest): TextResponse

    /** Vision analysis of a creative/image asset. */
    suspend fun analyzeImage(image: ImageRef, prompt: String): TextResponse

    /** Structured analysis over campaign/lead/sheet data. */
    suspend fun analyzeMarketingData(request: MarketingAnalysisRequest): TextResponse

    /** Long-form report generation (weekly digest, CPL report, ...). */
    suspend fun generateReport(request: ReportRequest): TextResponse

    /**
     * Ask the provider to perform [request] via the harness tool registry.
     *
     * In Phase 2 the concrete router resolves [request.toolName] against the
     * registered harness [com.androidharness.app.tools.Tool] instances (see
     * [com.androidharness.app.marketing.core.MarketingModule.toolRegistry]) and
     * executes the matching MarketingTool, returning structured results.
     * Unsupported tools and invalid arguments return structured errors rather
     * than throwing silently.
     */
    suspend fun executeToolCall(request: ToolCallRequest): ToolCallResponse

    /** Which capability a provider candidate must support. */
    fun supports(capability: Capability): Boolean = true
}

/** Thrown when a router has no provider wired up (Phase 0 default). */
class MarketingModelNotConfiguredException(capability: MarketingModelRouter.Capability) :
    IllegalStateException(
        "No marketing AI provider is configured for $capability. " +
            "Connect a provider (see MARKETING_MODEL_ROUTER.md) before use."
    )

/**
 * Phase 0 placeholder router: satisfies the interface, performs no
 * inference, and fails loudly with [MarketingModelNotConfiguredException].
 * It also records attempted tool calls so wiring tests can assert on them.
 */
class UnconfiguredMarketingModelRouter : MarketingModelRouter {

    private val _attemptedToolCalls = mutableListOf<MarketingModelRouter.ToolCallRequest>()
    val attemptedToolCalls: List<MarketingModelRouter.ToolCallRequest> get() = _attemptedToolCalls.toList()

    override suspend fun generateText(request: MarketingModelRouter.TextRequest): MarketingModelRouter.TextResponse =
        throw MarketingModelNotConfiguredException(MarketingModelRouter.Capability.TEXT_GENERATION)

    override suspend fun analyzeImage(image: MarketingModelRouter.ImageRef, prompt: String): MarketingModelRouter.TextResponse =
        throw MarketingModelNotConfiguredException(MarketingModelRouter.Capability.IMAGE_ANALYSIS)

    override suspend fun analyzeMarketingData(request: MarketingModelRouter.MarketingAnalysisRequest): MarketingModelRouter.TextResponse =
        throw MarketingModelNotConfiguredException(MarketingModelRouter.Capability.MARKETING_ANALYSIS)

    override suspend fun generateReport(request: MarketingModelRouter.ReportRequest): MarketingModelRouter.TextResponse =
        throw MarketingModelNotConfiguredException(MarketingModelRouter.Capability.REPORT_WRITING)

    override suspend fun executeToolCall(request: MarketingModelRouter.ToolCallRequest): MarketingModelRouter.ToolCallResponse {
        _attemptedToolCalls += request
        throw MarketingModelNotConfiguredException(MarketingModelRouter.Capability.TOOL_CALLING)
    }

    override fun supports(capability: MarketingModelRouter.Capability): Boolean = false
}
