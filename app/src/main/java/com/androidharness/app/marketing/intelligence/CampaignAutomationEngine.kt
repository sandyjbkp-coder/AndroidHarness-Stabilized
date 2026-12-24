package com.androidharness.app.marketing.intelligence

import com.androidharness.app.marketing.database.MarketingApproval
import com.androidharness.app.marketing.database.MarketingCampaign
import com.androidharness.app.marketing.database.MarketingRepository
import com.androidharness.app.marketing.database.MarketingSyncQueueItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Phase 4 — Campaign Automation Engine.
 *
 * Manages reusable campaign workflows with scheduling, execution history
 * and failure recovery. All external writes go through the existing
 * approval/permission infrastructure (MarketingApproval + sync queue).
 * Nothing is published without an APPROVED row.
 */
class CampaignAutomationEngine(private val repo: MarketingRepository) {

    private val SNAPSHOT_TIMEOUT_MS = 8_000L

    /** A reusable campaign workflow definition. */
    data class CampaignWorkflow(
        val id: String,
        val name: String,
        val description: String,
        val objective: String,
        val dailyBudgetMinor: Long,
        val country: String = "IN",
        val cronExpression: String? = null,   // optional schedule
        val isEnabled: Boolean = true,
        val requiresApproval: Boolean = true,
        val createdAt: Long = System.currentTimeMillis(),
    )

    /** Workflow execution record. */
    data class WorkflowExecution(
        val id: String,
        val workflowId: String,
        val status: String,            // QUEUED | RUNNING | COMPLETED | FAILED | RECOVERING
        val startedAt: Long,
        val completedAt: Long? = null,
        val error: String? = null,
        val retryCount: Int = 0,
        val maxRetries: Int = 3,
        val approvalRowId: Long? = null,
    )

    /** Execution history entry. */
    data class ExecutionHistoryEntry(
        val workflowId: String,
        val workflowName: String,
        val status: String,
        val startedAt: Long,
        val completedAt: Long?,
        val error: String?,
    )

    private val workflows = mutableMapOf<String, CampaignWorkflow>()
    private val executions = mutableMapOf<String, WorkflowExecution>()

    /** Register a reusable workflow. */
    fun registerWorkflow(workflow: CampaignWorkflow) {
        workflows[workflow.id] = workflow
    }

    /** List all registered workflows. */
    fun listWorkflows(): List<CampaignWorkflow> = workflows.values.toList()

    /** Get a workflow by id. */
    fun getWorkflow(id: String): CampaignWorkflow? = workflows[id]

    /** Execute a workflow: creates an approval row, queues external write. */
    suspend fun executeWorkflow(
        workflowId: String,
        campaignName: String,
        accountId: String,
    ): WorkflowExecution {
        val wf = workflows[workflowId] ?: throw IllegalArgumentException("Unknown workflow: $workflowId")
        val execId = java.util.UUID.randomUUID().toString()

        val execution = WorkflowExecution(
            id = execId,
            workflowId = workflowId,
            status = "QUEUED",
            startedAt = System.currentTimeMillis(),
        )
        executions[execId] = execution

        // External writes require approval. Insert a PENDING approval row.
        val approval = MarketingApproval(
            actionType = "LAUNCH_CAMPAIGN",
            targetType = "campaign",
            targetId = campaignName,
            payloadJson = buildJsonObject {
                put("workflowId", workflowId)
                put("campaignName", campaignName)
                put("accountId", accountId)
                put("objective", wf.objective)
                put("dailyBudgetMinor", wf.dailyBudgetMinor)
                put("country", wf.country)
            }.toString(),
            status = "PENDING",
            requestedBy = "automation_engine",
            decidedAt = null,
            createdAt = System.currentTimeMillis(),
        )
        val approvalId = repo.requestApproval(
            actionType = approval.actionType,
            targetType = approval.targetType,
            targetId = approval.targetId,
            payloadJson = approval.payloadJson,
            reason = approval.reason,
            requestedBy = approval.requestedBy,
        )

        // Queue the sync item (executed only after approval)
        val sync = MarketingSyncQueueItem(
            connector = "meta",
            entityType = "campaign",
            entityId = campaignName,
            operation = "CREATE",
            payloadJson = execution.payloadJson(wf, campaignName, accountId),
            createdAt = System.currentTimeMillis(),
            updatedAt = System.currentTimeMillis(),
        )
        repo.enqueueSync(
            connector = sync.connector,
            entityType = sync.entityType,
            entityId = sync.entityId,
            operation = sync.operation,
            payloadJson = sync.payloadJson,
        )

        val updated = execution.copy(
            status = "RUNNING",
            approvalRowId = approvalId,
        )
        executions[execId] = updated
        return updated
    }

    /** Retry a failed execution (failure recovery). */
    suspend fun retryExecution(executionId: String): WorkflowExecution? {
        val exec = executions[executionId] ?: return null
        if (exec.status != "FAILED" && exec.status != "RECOVERING") return null
        if (exec.retryCount >= exec.maxRetries) return exec

        val updated = exec.copy(
            status = "RECOVERING",
            retryCount = exec.retryCount + 1,
            error = null,
        )
        executions[executionId] = updated
        return updated
    }

    /** Mark execution complete (called by ViewModel after approval decision). */
    fun completeExecution(executionId: String, success: Boolean, error: String? = null) {
        val exec = executions[executionId] ?: return
        executions[executionId] = exec.copy(
            status = if (success) "COMPLETED" else "FAILED",
            completedAt = System.currentTimeMillis(),
            error = error,
        )
    }

    /** List execution history. */
    fun listExecutions(): List<ExecutionHistoryEntry> =
        executions.values.map { e ->
            val wf = workflows[e.workflowId]
            ExecutionHistoryEntry(
                workflowId = e.workflowId,
                workflowName = wf?.name ?: "unknown",
                status = e.status,
                startedAt = e.startedAt,
                completedAt = e.completedAt,
                error = e.error,
            )
        }.sortedByDescending { it.startedAt }

    /** Default starter workflows. */
    fun defaultWorkflows(): List<CampaignWorkflow> = listOf(
        CampaignWorkflow(
            id = "wf_lead_gen",
            name = "Lead Generation Campaign",
            description = "Meta lead ads campaign for college admissions",
            objective = "LEADS",
            dailyBudgetMinor = 500000L,
            requiresApproval = true,
        ),
        CampaignWorkflow(
            id = "wf_traffic",
            name = "Traffic Campaign",
            description = "Drive traffic to landing page",
            objective = "TRAFFIC",
            dailyBudgetMinor = 300000L,
            requiresApproval = true,
        ),
        CampaignWorkflow(
            id = "wf_awareness",
            name = "Brand Awareness",
            description = "Awareness campaign for new product launch",
            objective = "AWARENESS",
            dailyBudgetMinor = 200000L,
            requiresApproval = true,
        ),
    )

    // ---- private ----

    private fun WorkflowExecution.payloadJson(
        wf: CampaignWorkflow,
        campaignName: String,
        accountId: String,
    ): String = buildJsonObject {
        put("workflowId", wf.id)
        put("campaignName", campaignName)
        put("accountId", accountId)
        put("objective", wf.objective)
        put("dailyBudgetMinor", wf.dailyBudgetMinor)
        put("country", wf.country)
    }.toString()
}
