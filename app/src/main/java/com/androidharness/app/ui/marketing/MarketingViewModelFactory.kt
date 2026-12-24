package com.androidharness.app.ui.marketing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.androidharness.app.AppContainer
import com.androidharness.app.marketing.core.MarketingModule
import com.androidharness.app.marketing.integrations.ConnectorRegistry

/** Factory wiring the dashboard ViewModel to the app container (no DI framework). */
fun marketingViewModelFactory(container: AppContainer): ViewModelProvider.Factory =
    object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(MarketingDashboardViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            val connectors = ConnectorRegistry.default(
                container.appContext,
                container.keys,
                container.marketing,
            )
            return MarketingDashboardViewModel(
                repo = container.marketing,
                connectors = connectors,
                engine = MarketingModule.agentEngine(container.marketing),
                workspaceManager = container.workspace,
                appContext = container.appContext,
            ) as T
        }
    }
