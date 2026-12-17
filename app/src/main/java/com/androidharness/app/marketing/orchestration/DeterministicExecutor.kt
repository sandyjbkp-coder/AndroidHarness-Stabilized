package com.androidharness.app.marketing.orchestration

import com.androidharness.app.marketing.integrations.MarketingDiagnostics
import com.androidharness.app.tools.Tool
import com.androidharness.app.workspace.FsNode
import com.androidharness.app.workspace.WorkspaceFs
import java.io.File
import com.androidharness.app.tools.ToolContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Phase 10.3 deterministic execution core.
 *
 * Root cause of the Phase 10.2 attach failures: chat tool calls carry
 * LLM-generated `argumentsJson` text (`AgentEngine` parses it at dispatch).
 * Dropped/mangled fields silently became missing args, so
 * `marketing_attach_lead_ad` refused before any Meta write — and the agent
 * loop retried with variations. This executor removes the LLM from the
 * path entirely: arguments are built locally as a [JsonObject], validated
 * strictly against an explicit spec, serialized deterministically (sorted
 * keys), echoed verbatim, and executed exactly once under a correlation ID
 * with a hard timeout. No retries, ever. Outcomes are persisted by the
 * caller (ViewModel/DAO) — here we expose the record via [ExecutionRecord]
 * and the diagnostics ring buffer.
 */
object DeterministicExecutor {

    /** Marketing tools never touch the workspace; a inert stub satisfies ToolContext. */
    val NOOP_WORKSPACE: WorkspaceFs = object : WorkspaceFs {
        override val displayPath: String = "marketing-native"
        override val shellRoot: File? = null
        override val isSaf: Boolean = false
        override fun resolve(path: String): FsNode = throw UnsupportedOperationException("workspace unused by marketing tools")
        override fun walk(path: String): Sequence<FsNode> = emptySequence()
    }

    /**
     * Marketing repository for durable diagnostics recording.
     * Injected by callers (e.g., ViewModel) to avoid circular dependencies.
     */
    var repo: com.androidharness.app.marketing.database.MarketingRepository? = null

    enum class Outcome { SUCCESS, FAILED, TIMEOUT, UNKNOWN }

    data class ArgSpec(val name: String, val required: Boolean = true, val pattern: Regex? = null)

    data class ExecutionRecord(
        val executionId: String,
        val toolName: String,
        val startedAtEpochMs: Long,
        val finishedAtEpochMs: Long?,
        val outcome: Outcome,
        val argsJson: String,
        val resultText: String,
    ) {
        val durationMs: Long get() = (finishedAtEpochMs ?: startedAtEpochMs) - startedAtEpochMs
    }

    /** Canonical acceptance attach spec (strict). */
    val ATTACH_SPECS: List<ArgSpec> = listOf(
        ArgSpec("ad_account_id", pattern = Regex("""^act_\d+$""")),
        ArgSpec("adset_id", pattern = Regex("""^\d+$""")),
        ArgSpec("campaign_id", pattern = Regex("""^\d+$""")),
        ArgSpec("lead_form_id", pattern = Regex("""^\d+$""")),
        ArgSpec("creative_name"),
        ArgSpec("message"),
        ArgSpec("headline"),
    )

    private val inFlight = ConcurrentHashMap<String, Boolean>()
    private val mutex = Mutex()

    /** Deterministic serialization: keys sorted, no whitespace variance. */
    fun serializeSorted(args: JsonObject): String {
        val sorted = buildJsonObject {
            args.keys.sorted().forEach { k -> put(k, args.getValue(k)) }
        }
        return sorted.toString()
    }

    /** Strict validation — returns itemized errors (empty = valid). */
    fun validate(args: JsonObject, specs: List<ArgSpec>): List<String> {
        val errors = mutableListOf<String>()
        val known = specs.map { it.name }.toSet()
        for (key in args.keys) {
            if (key !in known) errors += "unknown argument: $key"
        }
        for (spec in specs) {
            val element = args[spec.name]
            val value: String? = (element as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                ?: element?.toString()?.trim('"')?.takeIf { it.isNotBlank() && it != "null" }
            if (spec.required && value.isNullOrBlank()) {
                errors += "missing required argument: ${spec.name}"
            } else if (!value.isNullOrBlank() && spec.pattern != null && !spec.pattern.matches(value)) {
                errors += "malformed argument: ${spec.name}='$value' (expected ${spec.pattern.pattern})"
            }
        }
        return errors
    }

    fun newExecutionId(): String = "exec-" + UUID.randomUUID().toString().take(8)

    /**
     * Execute [tool] exactly once with pre-validated [args].
     * - Duplicate taps / concurrent same-id calls: second returns UNKNOWN
     *   "duplicate invocation suppressed" without touching the tool.
     * - Timeout: TIMEOUT outcome, cancelled, recorded (never retried).
     * - Auth/permission failures surface as FAILED with the tool's text.
     * - Tool exceptions: FAILED with redacted diagnostics recorded.
     */
    suspend fun executeOnce(
        tool: Tool,
        args: JsonObject,
        specs: List<ArgSpec> = ATTACH_SPECS,
        timeoutMs: Long = 60_000L,
        executionId: String = newExecutionId(),
        caller: String = "native-launcher",
        repo: com.androidharness.app.marketing.database.MarketingRepository? = null,
    ): ExecutionRecord {
        val started = System.currentTimeMillis()
        val serialized = serializeSorted(args)
        val errors = validate(args, specs)
        if (errors.isNotEmpty()) {
            val text = "correlation=$executionId caller=$caller VALIDATION_FAILED errors=${errors.joinToString("; ")} args=$serialized"
            return ExecutionRecord(executionId, tool.name, started, System.currentTimeMillis(), Outcome.FAILED, serialized, text)
        }
        // Idempotency / duplicate suppression (in-flight + same serialized payload).
        val dedupeKey = tool.name + ":" + serialized.hashCode()
        if (inFlight.putIfAbsent(dedupeKey, true) != null) {
            val text = "correlation=$executionId caller=$caller DUPLICATE_SUPPRESSED tool=${tool.name} args=$serialized"
            return ExecutionRecord(executionId, tool.name, started, System.currentTimeMillis(), Outcome.UNKNOWN, serialized, text)
        }
        return try {
            mutex.withLock {
                val result = withTimeoutOrNull(timeoutMs) {
                    tool.execute(args, ToolContext(workspace = NOOP_WORKSPACE, sandboxOff = true, sessionId = executionId))
                }
                val finished = System.currentTimeMillis()
                when {
                    result == null -> {
                        val text = "correlation=$executionId caller=$caller TIMEOUT after ${timeoutMs}ms (cancelled, NOT retried) args=$serialized"
                        MarketingDiagnostics.record(0, null, "tool:${tool.name}", executionId, null, text, repo)
                        ExecutionRecord(executionId, tool.name, started, finished, Outcome.TIMEOUT, serialized, text)
                    }
                    result.ok -> {
                        val text = "correlation=$executionId caller=$caller SUCCESS args=$serialized result=${result.output}"
                        ExecutionRecord(executionId, tool.name, started, finished, Outcome.SUCCESS, serialized, text)
                    }
                    else -> {
                        val text = "correlation=$executionId caller=$caller FAILED args=$serialized result=${result.output}"
                        MarketingDiagnostics.record(0, null, "tool:${tool.name}", executionId, null, text.take(2000), repo)
                        ExecutionRecord(executionId, tool.name, started, finished, Outcome.FAILED, serialized, text)
                    }
                }
            }
        } catch (e: TimeoutCancellationException) {
            val text = "correlation=$executionId caller=$caller TIMEOUT (cancelled, NOT retried) args=$serialized"
            ExecutionRecord(executionId, tool.name, started, System.currentTimeMillis(), Outcome.TIMEOUT, serialized, text)
        } catch (e: CancellationException) {
            val text = "correlation=$executionId caller=$caller INTERRUPTED/CANCELLED args=$serialized"
            ExecutionRecord(executionId, tool.name, started, System.currentTimeMillis(), Outcome.UNKNOWN, serialized, text)
        } catch (e: Exception) {
            val text = "correlation=$executionId caller=$caller EXCEPTION ${e.javaClass.simpleName}: ${e.message} args=$serialized"
            MarketingDiagnostics.record(0, null, "tool:${tool.name}", executionId, null, text.take(2000), repo)
            ExecutionRecord(executionId, tool.name, started, System.currentTimeMillis(), Outcome.FAILED, serialized, text)
        } finally {
            inFlight.remove(dedupeKey)
        }
    }

    /** Fire-and-forget variant for UI callers that must never block composition. */
    fun launch(scope: CoroutineScope, onDone: (ExecutionRecord) -> Unit, block: suspend () -> ExecutionRecord) {
        scope.launch(Dispatchers.IO) {
            val record = try { block() } catch (e: Exception) {
                ExecutionRecord(newExecutionId(), "unknown", System.currentTimeMillis(), System.currentTimeMillis(), Outcome.FAILED, "", "launcher exception: ${e.message}")
            }
            withContext(Dispatchers.Main) { onDone(record) }
        }
    }
}
