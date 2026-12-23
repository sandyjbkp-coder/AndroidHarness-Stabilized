package com.androidharness.app.marketing.database

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Marketing Room entities (Phase 1, DB v15).
 *
 * Design rules:
 * - Every row carries [isDemo] so seeded sample data is *never* mixed with
 *   real business data (queries filter on it explicitly).
 * - Foreign keys are real (CASCADE on campaign delete for metrics; RESTRICT
 *   elsewhere) with matching indices.
 * - Money is stored as minor units is NOT used: spend/revenue are REAL in
 *   account currency (matches CampaignInsight). Dates are ISO yyyy-MM-dd TEXT.
 */

/** A managed advertising campaign (source of truth for metrics/leads). */
@Entity(
    tableName = "marketing_campaigns",
    indices = [Index("adAccountId"), Index("status"), Index("isDemo")],
)
data class MarketingCampaign(
    @PrimaryKey val id: String,
    val adAccountId: String = "",
    val externalId: String? = null,       // Meta campaign id when synced
    val name: String,
    val objective: String = "",           // LEADS | TRAFFIC | SALES | AWARENESS
    val status: String = "ACTIVE",        // ACTIVE | PAUSED | ARCHIVED | DRAFT
    val dailyBudget: Double = 0.0,
    val currency: String = "INR",
    val source: String = "local",         // local | meta | sheets | crm
    val isDemo: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** One day of performance for one campaign. */
@Entity(
    tableName = "marketing_metrics",
    primaryKeys = ["campaignId", "date", "dateStop", "adAccountId"],
    foreignKeys = [
        ForeignKey(
            entity = MarketingCampaign::class,
            parentColumns = ["id"],
            childColumns = ["campaignId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("campaignId"), Index("date"), Index("isDemo")],
)
data class MarketingMetric(
    val campaignId: String,
    val date: String,                     // ISO yyyy-MM-dd
    val impressions: Long? = null,
    val clicks: Long? = null,
    val spend: Double? = null,
    val conversions: Long? = null,
    val revenue: Double? = null,
    val leads: Long? = null,
    val isDemo: Boolean = false,
    // Phase 2 extensions (nullable: Meta may omit a metric; never fake 0)
    val reach: Long? = null,
    val ctr: Double? = null,
    val cpc: Double? = null,
    val cpm: Double? = null,
    val costPerResult: Double? = null,
    // Phase 8.1: stable daily key parts (nullable for legacy window rows).
    val dateStop: String = date, // PK part: window rows use window stop; daily rows same-day
    val frequency: Double? = null,
    val adAccountId: String = "", // PK part; empty for legacy rows
)

/** A captured lead, optionally attributed to a campaign. */
@Entity(
    tableName = "marketing_leads",
    indices = [
        Index("campaignId"), Index("status"), Index("source"), Index("isDemo"),
        Index("email"), Index("phone"),
    ],
)
data class MarketingLead(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val externalId: String? = null,       // CRM/Sheets id when synced
    val campaignId: String? = null,
    val name: String = "",
    val phone: String = "",
    val email: String = "",
    val source: String = "manual",        // meta_ads | sheets | crm | manual | demo
    val status: String = "new",           // new|contacted|qualified|enrolled|lost
    val city: String = "",
    val notes: String = "",
    val qualityScore: Int? = null,        // 0..100, set by Lead Intelligence agent
    val isDemo: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

/** An agent-produced recommendation (deterministic or AI-narrated later). */
@Entity(
    tableName = "marketing_recommendations",
    indices = [Index("agent"), Index("campaignId"), Index("createdAt"), Index("isDemo")],
)
data class MarketingRecommendation(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val agent: String,                    // CAMPAIGN_ANALYST | SEO_STRATEGIST | ...
    val campaignId: String? = null,
    val title: String,
    val body: String,
    val severity: String = "INFO",        // INFO | WARN | ACTION
    val confidence: Double = 1.0,         // 1.0 = deterministic rule
    val source: String = "rules",         // rules | ai
    val isDemo: Boolean = false,
    val createdAt: Long,
)

/** A generated report snapshot (persisted markdown/JSON summary). */
@Entity(
    tableName = "marketing_reports",
    indices = [Index("kind"), Index("createdAt"), Index("isDemo")],
)
data class MarketingReport(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val kind: String,                     // daily | weekly | campaign | custom
    val title: String,
    val bodyMarkdown: String,
    val includeDemo: Boolean = false,
    val createdAt: Long,
    val isDemo: Boolean = false,
)

/**
 * Approval gate for EVERY external write action (publish ad, change budget,
 * pause campaign, update live CRM/Sheets record, send communication).
 * Rows are created PENDING; execution only happens after APPROVED.
 */
@Entity(
    tableName = "marketing_approvals",
    indices = [Index("status"), Index("actionType"), Index("createdAt")],
)
data class MarketingApproval(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val actionType: String,               // PUBLISH_AD|SET_BUDGET|PAUSE_CAMPAIGN|UPDATE_RECORD|SEND_MESSAGE
    val targetType: String,               // CAMPAIGN|LEAD|REPORT|CONNECTOR
    val targetId: String,
    val payloadJson: String,              // serialized intended action
    val reason: String = "",
    val status: String = "PENDING",       // PENDING|APPROVED|REJECTED|EXECUTED|FAILED
    val requestedBy: String = "agent",    // agent role or "user"
    val boundAccountId: String? = null, // Phase 7: account locked at request time (act_...)
    val decidedAt: Long? = null,
    val executedAt: Long? = null,
    val resultNote: String = "",
    val createdAt: Long,
)

/** Outbox for offline-first external writes (Sheets/CRM/Meta sync). */
@Entity(
    tableName = "marketing_sync_queue",
    indices = [Index("connector"), Index("status"), Index("entityType")],
)
data class MarketingSyncQueueItem(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val connector: String,                // sheets|crm|meta
    val entityType: String,               // LEAD|CAMPAIGN|METRIC
    val entityId: String,
    val operation: String,                // CREATE|UPDATE|APPEND
    val payloadJson: String,
    val status: String = "PENDING",       // PENDING|SENT|FAILED|SKIPPED_NO_CONNECTOR
    val attempts: Int = 0,
    val lastError: String = "",
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * Persisted diagnostic entry (complete redacted Meta API error).
 * Survives app restarts and APK reinstallations.
 */
@Entity(
    tableName = "marketing_diagnostics",
    indices = [Index("executionId"), Index("createdAt")],
)
data class MarketingDiagnosticsEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    /** Correlation ID from DeterministicExecutor / tool call. */
    val executionId: String,
    /** Tool name that produced the error. */
    val toolName: String,
    /** HTTP status code (0 if none). */
    val httpStatus: Int,
    /** Graph API version (e.g. v21.0). */
    val graphVersion: String?,
    /** Sanitized endpoint path (no tokens). */
    val endpoint: String,
    /** Request ID (x-fb-request-id / x-request-id). */
    val requestId: String?,
    /** Facebook trace ID. */
    val fbtraceId: String?,
    /** Full Graph error body with tokens/PII redacted. */
    val redactedBody: String,
    /** ISO-8601 timestamp when recorded. */
    val createdAt: Long = System.currentTimeMillis(),
)

/** Local marketing knowledge base (FTS-free v1: keyword scored in Kotlin). */
@Entity(
    tableName = "marketing_kb_docs",
    indices = [Index("topic")],
)
data class MarketingKbDoc(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val title: String,
    val topic: String = "",               // brand|faq|pricing|ad-copy|process
    val body: String,
    val isDemo: Boolean = false,
    val createdAt: Long,
)


/**
 * Persistent record of a tool call execution for diagnostics and replay.
 */
@Entity(
    tableName = "tool_call_records",
    indices = [
        Index("toolName"),
        Index("executionId"),
        Index("timestamp"),
        Index("success"),
    ],
)
data class ToolCallRecord(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val executionId: String,
    val toolName: String,
    val externalId: String? = null,
    val argumentsJson: String,
    val resultJson: String,
    val success: Boolean,
    val errorMessage: String? = null,
    val durationMs: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
)

/**
 * Deduplicated failure fingerprint for the persistent failure guard.
 */
@Entity(
    tableName = "failure_patterns",
    indices = [
        Index("toolName"),
        Index("fingerprint", unique = true),
        Index("lastErrorCode"),
        Index("resolved"),
    ],
)
data class FailurePattern(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val fingerprint: String,
    val toolName: String,
    val accountId: String,
    val pageId: String? = null,
    val firstSeen: Long = System.currentTimeMillis(),
    val lastSeen: Long = System.currentTimeMillis(),
    val count: Int = 1,
    val lastErrorCode: String? = null,
    val lastHttpStatus: Int? = null,
    val resolved: Boolean = false,
    val resolvedAt: Long? = null,
)

/**
 * Corrective action linked to a failure pattern.
 */
@Entity(
    tableName = "corrective_actions",
    indices = [
        Index("failurePatternId"),
        Index("verified"),
    ],
)
data class CorrectiveAction(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val failurePatternId: Long,
    val actionDescription: String,
    val payloadJson: String? = null,
    val verified: Boolean = false,
    val verifiedAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * Per-tool/day execution rollup statistics.
 */
@Entity(
    tableName = "tool_execution_stats",
    indices = [
        Index("toolName"),
        Index("date"),
    ],
)
data class ToolExecutionStat(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val toolName: String,
    val date: String,
    val totalCalls: Int = 0,
    val successfulCalls: Int = 0,
    val failedCalls: Int = 0,
    val totalExecutionTimeMs: Long = 0,
    val avgExecutionTimeMs: Double = 0.0,
    val lastErrorCode: String? = null,
)

/**
 * Persistent record of a Marketing Agent run (Phase 10.2).
 */
@Entity(
    tableName = "marketing_agent_runs",
    indices = [Index("startedAt"), Index("selectedAgent"), Index("status")],
)
data class MarketingAgentRun(
    @PrimaryKey(autoGenerate = true) val runId: Long = 0,
    val userQuery: String,
    val selectedAgent: String,
    val status: String = "RUNNING",        // RUNNING | COMPLETED | FAILED | PARTIAL
    val startedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val toolCallsJson: String = "[]",      // JSON array of {name,args,result,ok,durationMs}
    val finalResponse: String = "",
    val recommendationsJson: String = "[]",
    val errorDetails: String? = null,
)

/**
 * Persistent agent execution history (Phase 2).
 *
 * One row per user-driven agent run: the natural-language request, the
 * tools resolved/executed, their results/errors, timestamps, and the
 * final recommendation. Kept separate from [MarketingReport] so dashboard
 * history can list every agent execution (not just report-kind runs).
 */
@Entity(
    tableName = "agent_executions",
    indices = [
        Index("agent"),
        Index("status"),
        Index("startedAt"),
        Index("isDemo"),
    ],
)
data class AgentExecution(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val agent: String,                    // MARKETING_AGENT
    val requestText: String,              // user natural-language request
    val toolsExecutedJson: String = "[]", // [{tool, args, ok, error, durationMs}]
    val resultSummary: String = "",       // short human-readable outcome
    val error: String? = null,            // structured error if failed
    val recommendationCount: Int = 0,
    val status: String = "SUCCESS",       // SUCCESS | PARTIAL | FAILED
    val startedAt: Long = System.currentTimeMillis(),
    val completedAt: Long? = null,
    val isDemo: Boolean = false,
)

