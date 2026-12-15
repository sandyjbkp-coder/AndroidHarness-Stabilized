package com.androidharness.app.marketing.ai

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role
import com.androidharness.app.llm.LlmProvider
import com.androidharness.app.llm.ProviderConfig
import com.androidharness.app.llm.RequestOptions
import com.androidharness.app.llm.StreamEvent
import kotlinx.coroutines.flow.first

/**
 * Real [MarketingModelRouter] over the harness [LlmProvider] stack.
 *
 * Replaces [UnconfiguredMarketingModelRouter] in [com.androidharness.app.marketing.core.MarketingModule]
 * once a provider is configured in Settings: marketing agents then gain AI
 * narration/analysis on top of their deterministic rules. Until a provider
 * answers, calls fail loudly (provider errors propagate) — nothing fakes
 * inference. Tool calls still never execute here; [executeToolCall] only
 * records the request routing decided by rules, matching the Phase-0 seam.
 *
 * The provider/apiKey/model triple is resolved lazily per call via
 * [providerResolver] so settings changes take effect without rebuilding the
 * router (and tests can inject a fake LlmProvider).
 */
class LlmBackedMarketingModelRouter(
    private val providerResolver: suspend () -> Triple<LlmProvider, ProviderConfig, String>?,
) : MarketingModelRouter {

    private val _attemptedToolCalls = mutableListOf<MarketingModelRouter.ToolCallRequest>()
    val attemptedToolCalls: List<MarketingModelRouter.ToolCallRequest> get() = _attemptedToolCalls.toList()

    private suspend fun requireProvider(): Triple<LlmProvider, ProviderConfig, String> =
        providerResolver() ?: throw MarketingModelNotConfiguredException(MarketingModelRouter.Capability.TEXT_GENERATION)

    private suspend fun completeText(systemPrompt: String, userText: String, maxTokens: Int): MarketingModelRouter.TextResponse {
        val (provider, config, apiKey) = requireProvider()
        val messages = listOf(ChatMessage(role = Role.USER, text = userText))
        val sb = StringBuilder()
        provider.streamChat(
            config = config.copy(model = config.model),
            apiKey = apiKey,
            systemPrompt = systemPrompt,
            messages = messages,
            tools = emptyList(),
            options = RequestOptions(maxOutputTokens = maxTokens),
        ).collect { event ->
            when (event) {
                is StreamEvent.TextDelta -> sb.append(event.text)
                is StreamEvent.Batch -> event.events.filterIsInstance<StreamEvent.TextDelta>().forEach { sb.append(it.text) }
                else -> Unit
            }
        }
        val text = sb.toString().trim()
        check(text.isNotEmpty()) { "Marketing model returned empty text" }
        return MarketingModelRouter.TextResponse(text, providerId = config.id, modelId = config.model)
    }

    override suspend fun generateText(request: MarketingModelRouter.TextRequest): MarketingModelRouter.TextResponse =
        completeText(request.systemPrompt ?: "You are a concise marketing analyst.", request.prompt, request.maxTokens)

    override suspend fun analyzeImage(image: MarketingModelRouter.ImageRef, prompt: String): MarketingModelRouter.TextResponse =
        // Text-only providers cannot see images; fail loudly instead of guessing.
        throw MarketingModelNotConfiguredException(MarketingModelRouter.Capability.IMAGE_ANALYSIS)

    override suspend fun analyzeMarketingData(request: MarketingModelRouter.MarketingAnalysisRequest): MarketingModelRouter.TextResponse {
        val context = buildString {
            append("Question: ").append(request.question).append("\n\n")
            append("Insights:\n")
            request.insights.take(50).forEach { append("- campaign=${it.campaignId} spend=${it.spend} clicks=${it.clicks} impressions=${it.impressions} conversions=${it.conversions}\n") }
            append("\nLeads: ").append(request.leads.size).append("\n")
            request.leads.take(20).forEach { append("- ${it.name} status=${it.status} source=${it.source}\n") }
            request.sheet?.let { append("\nSheet ${it.spreadsheetId} ${it.range}: ${it.rows.size} rows\n") }
        }
        return completeText("Summarize marketing performance concisely with concrete numbers.", context, 1024)
    }

    override suspend fun generateReport(request: MarketingModelRouter.ReportRequest): MarketingModelRouter.TextResponse {
        val context = buildString {
            append("Title: ").append(request.title).append("\n\n")
            request.insights.take(100).forEach { append("- ${it.campaignId}: spend=${it.spend} conv=${it.conversions} ctr=${"%.2f".format((it.ctr ?: it.computedCtr ?: 0.0) * 100)}%\n") }
        }
        return completeText("Write a short marketing report with headings and bullet findings.", context, 2048)
    }

    override suspend fun executeToolCall(request: MarketingModelRouter.ToolCallRequest): MarketingModelRouter.ToolCallResponse {
        _attemptedToolCalls += request
        // Routing seam only: real execution stays in ToolRegistry via the
        // chat agent loop. Report the decision honestly.
        return MarketingModelRouter.ToolCallResponse(
            toolName = request.toolName,
            resultJson = "{\"ok\":false,\"error\":\"tool-calling routed via harness chat loop; direct execution not available from marketing router\"}",
            providerId = "marketing-router",
        )
    }

    override fun supports(capability: MarketingModelRouter.Capability): Boolean =
        capability != MarketingModelRouter.Capability.IMAGE_ANALYSIS
}
