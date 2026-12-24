package com.androidharness.app.marketing.core

import com.androidharness.app.marketing.agents.MarketingAgentEngine
import com.androidharness.app.marketing.ai.LlmBackedMarketingModelRouter
import com.androidharness.app.marketing.ai.MarketingModelRouter
import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.tools.ToolRegistry
import kotlinx.coroutines.flow.first

/**
 * Single wiring point for the marketing foundation (capability unlock).
 *
 * The model router is now backed by the harness [com.androidharness.app.llm.LlmProvider]
 * stack (active provider from Settings, keyless Harness pool by default):
 * agents gain AI narration when a provider answers, and fail loudly (with
 * deterministic rules still producing recommendations) when it does not.
 * Provider resolution is lazy per call so Settings changes apply live.
 *
 * Tool execution: [toolRegistry] is wired once at AppContainer init. The
 * marketing router resolves tool names against this registry and executes
 * registered [com.androidharness.app.tools.Tool] instances — including all
 * [com.androidharness.app.marketing.tools.marketingTools] tools.
 */
object MarketingModule {

    /** Wired in AppContainer.init via [bindRouter] once Settings/providers exist. */
    @Volatile
    var modelRouter: MarketingModelRouter = com.androidharness.app.marketing.ai.UnconfiguredMarketingModelRouter()
        private set

    /** Wired once at init; tool names are resolved against this registry by the router. */
    @Volatile
    var toolRegistry: ToolRegistry? = null
        private set

    /**
     * Bind the real router. Called from AppContainer with the app's
     * SettingsRepository + ProviderRepository + KeyStoreManager. Until bound,
     * the unconfigured placeholder keeps agents deterministic-only.
     */
    fun bindRouter(
        settings: com.androidharness.app.data.SettingsRepository,
        providers: com.androidharness.app.data.ProviderRepository,
        toolRegistry: com.androidharness.app.tools.ToolRegistry? = null,
        workspaceManager: com.androidharness.app.workspace.WorkspaceManager? = null,
    ) {
        modelRouter = LlmBackedMarketingModelRouter(
            providerResolver = {
                val s = settings.settings.first()
                val providerId = s.activeProviderId ?: com.androidharness.app.llm.HarnessProvider.ID
                val configs = providers.providers.first()
                val config = configs.firstOrNull { it.id == providerId }
                    ?: com.androidharness.app.llm.HarnessProvider.config.copy(
                        model = s.activeModel ?: com.androidharness.app.llm.HarnessProvider.DEFAULT_MODEL,
                    )
                val apiKey = providers.apiKey(providerId) ?: com.androidharness.app.llm.HarnessProvider.KEYLESS
                Triple(com.androidharness.app.llm.ProviderFactory.create(config), config, apiKey)
            },
            toolRegistry = toolRegistry,
            workspaceManager = workspaceManager,
        )
    }

    /** Bind the tool registry used by [executeToolCall] on the marketing router. */
    fun bindToolRegistry(registry: ToolRegistry) {
        toolRegistry = registry
    }

    /** Feature flag: dashboard entry is shown only while this is true. */
    const val FEATURE_ENABLED: Boolean = true

    fun agentEngine(repo: MarketingRepository): MarketingAgentEngine =
        MarketingAgentEngine(repo, modelRouter)
}
