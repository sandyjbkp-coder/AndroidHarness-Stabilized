package com.androidharness.app.marketing.ai

import com.androidharness.app.core.ChatMessage
import com.androidharness.app.core.Role
import com.androidharness.app.llm.LlmProvider
import com.androidharness.app.llm.ProviderConfig
import com.androidharness.app.llm.RequestOptions
import com.androidharness.app.llm.StreamEvent
import com.androidharness.app.tools.ToolContext
import com.androidharness.app.tools.ToolRegistry
import com.androidharness.app.tools.ToolResult
import com.androidharness.app.workspace.WorkspaceFs
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * Real [MarketingModelRouter] over the harness [LlmProvider] stack.
 *
 * Replaces [UnconfiguredMarketingModelRouter] in [com.androidharness.app.marketing.core.MarketingModule]
 * once a provider is configured in Settings: marketing agents then gain AI
 * narration/analysis on top of their deterministic rules. Until a provider
 * answers, calls fail loudly (provider errors propagate) — nothing fakes
 * inference.
 *
 * Tool execution (Phase 2): [executeToolCall] resolves [request.toolName]
 * against the injected [toolRegistry] and executes the matching registered
 * Tool (all [com.androidharness.app.marketing.tools.marketingTools] are
 * registered there by AppContainer). Results/errors are returned as
 * structured ToolCallResponse JSON. Unknown tools and invalid arguments
 * produce structured errors, never silent failures.
 *
 * The provider/apiKey/model triple is resolved lazily per call via
 * [providerResolver] so settings changes take effect without rebuilding the
 * router (and tests can inject a fake LlmProvider).
 */
class LlmBackedMarketingModelRouter(
    private val providerResolver: suspend () -> Triple<LlmProvider, ProviderConfig, String>?,
    private val toolRegistry: ToolRegistry? = null,
    private val workspaceManager: com.androidharness.app.workspace.WorkspaceManager? = null,
) : MarketingModelRouter {

    /** Lazily resolves the current [WorkspaceFs] from [workspaceManager] on first tool call. */
    private var _workspace: WorkspaceFs? = null
    private suspend fun workspace(): WorkspaceFs {
        if (_workspace != null) return _workspace!!
        val mgr = workspaceManager ?: throw IllegalStateException("marketing router has no WorkspaceManager wired")
        _workspace = mgr.currentOnce()
        return _workspace!!
    }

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

        val registry = toolRegistry ?: return MarketingModelRouter.ToolCallResponse(
            toolName = request.toolName,
            resultJson = "{\"ok\":false,\"error\":\"marketing router has no ToolRegistry wired\"}",
            providerId = "marketing-router",
        )

        val tool = registry.get(request.toolName) ?: return MarketingModelRouter.ToolCallResponse(
            toolName = request.toolName,
            resultJson = buildJsonObject {
                    put("ok", JsonPrimitive(false))
                    put("error", JsonPrimitive("unknown tool: ${request.toolName}"))
            }.toString(),
            providerId = "marketing-router",
        )

        // Parse and validate arguments; invalid JSON is a structured error.
        val args = try {
            kotlinx.serialization.json.Json.decodeFromString<kotlinx.serialization.json.JsonObject>(request.argumentsJson)
        } catch (e: Exception) {
            return MarketingModelRouter.ToolCallResponse(
                toolName = request.toolName,
                resultJson = buildJsonObject {
                    put("ok", JsonPrimitive(false))
                    put("error", JsonPrimitive("invalid arguments JSON: ${e.message}"))
                }.toString(),
                providerId = "marketing-router",
            )
        }

        val ctx = ToolContext(
            workspace = workspace(),
            sandboxOff = false,
            sessionId = "marketing-agent",
        )

        val started = System.currentTimeMillis()
        val result = try {
            tool.execute(args, ctx)
        } catch (e: Exception) {
            ToolResult(false, "tool execution failed: ${e.message}")
        }
        val durationMs = System.currentTimeMillis() - started

        // Redact potential secrets before echoing back to the model.
        val sanitized = if (result.ok) result.output else redactSecrets(result.output)
        return MarketingModelRouter.ToolCallResponse(
            toolName = request.toolName,
            resultJson = buildJsonObject {
                put("ok", JsonPrimitive(result.ok))
                put("output", JsonPrimitive(sanitized))
                put("durationMs", JsonPrimitive(durationMs))
            }.toString(),
            providerId = "marketing-router",
        )
    }

    /** Strip any credential-looking tokens from tool output so they never reach the model/logs. */
    private fun redactSecrets(text: String): String = buildString {
        var out = text
        val secrets = setOf("api_key", "apikey", "apiKey", "access_token", "secret", "password", "Bearer")
        secrets.forEach { key ->
            out = out.replace(Regex("(?i)($key\\s*[:=]\\s*)[^\\s,}{]+"), "${key}=[REDACTED]")
        }
        append(out)
    }

    override fun supports(capability: MarketingModelRouter.Capability): Boolean =
        capability != MarketingModelRouter.Capability.IMAGE_ANALYSIS
}
