package com.androidharness.app.marketing

import com.androidharness.app.marketing.integrations.MarketingDiagnostics
import com.androidharness.app.marketing.orchestration.DeterministicExecutor
import com.androidharness.app.tools.Tool
import com.androidharness.app.tools.ToolContext
import com.androidharness.app.tools.ToolResult
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase 10.3 deterministic executor tests. Fake tools only — zero Meta calls. */
class MarketingDeterministicExecutorTest {

    private class FakeTool(
        override val name: String = "fake_tool",
        private val behavior: suspend (JsonObject) -> ToolResult,
    ) : Tool {
        override val description = "fake"
        override val parametersSchema = buildJsonObject {}
        override val isReadOnly = false
        var calls = 0
        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            calls++
            return behavior(args)
        }
    }

    private fun validArgs() = buildJsonObject {
        put("ad_account_id", "act_1883619811828291")
        put("adset_id", "120251772505110629")
        put("campaign_id", "120251772504730629")
        put("lead_form_id", "1647038573834691")
        put("creative_name", "AH corrected lead creative")
        put("message", "Interested in learning more? Fill this short form and our admissions team will get back to you.")
        put("headline", "Get in touch")
    }

    @Test
    fun validArgsExecuteOnceExactly() = runTest {
        val tool = FakeTool { ToolResult(true, "ok") }
        val rec = DeterministicExecutor.executeOnce(tool, validArgs())
        assertEquals(1, tool.calls)
        assertEquals(DeterministicExecutor.Outcome.SUCCESS, rec.outcome)
        assertTrue(rec.resultText.contains("correlation="))
        assertTrue(rec.resultText.contains("adset_id"))
    }

    @Test
    fun missingAndMalformedArgsRejectedWithoutExecution() = runTest {
        val tool = FakeTool { ToolResult(true, "should not run") }
        val missing = buildJsonObject { put("ad_account_id", "act_1883619811828291") }
        val rec = DeterministicExecutor.executeOnce(tool, missing)
        assertEquals(0, tool.calls)
        assertEquals(DeterministicExecutor.Outcome.FAILED, rec.outcome)
        assertTrue(rec.resultText.contains("missing required"))
    }

    @Test
    fun authResolutionFailureReturnsFailedWithoutMetaCall() = runTest {
        // Simulated MCP/auth failure inside tool: executor must surface FAILED, no retry.
        val tool = FakeTool { throw IllegalStateException("MCP auth failed: access token expired") }
        val rec = DeterministicExecutor.executeOnce(tool, validArgs())
        assertEquals(1, tool.calls)
        assertEquals(DeterministicExecutor.Outcome.FAILED, rec.outcome)
        assertTrue(rec.resultText.contains("access token expired"))
    }

    @Test
    fun timeoutIsTerminalNotRetried() = runTest {
        MarketingDiagnostics.clearForTest()
        val tool = FakeTool { delay(5_000); ToolResult(true, "late") }
        val rec = DeterministicExecutor.executeOnce(tool, validArgs(), timeoutMs = 50)
        assertEquals(1, tool.calls)
        assertEquals(DeterministicExecutor.Outcome.TIMEOUT, rec.outcome)
        assertTrue(MarketingDiagnostics.recent().any { it.contains("TIMEOUT") })
    }

    @Test
    fun duplicateConcurrentCallsSuppressed() = runTest {
        val tool = FakeTool { delay(200); ToolResult(true, "ok") }
        val jobs = (1..5).map {
            async { DeterministicExecutor.executeOnce(tool, validArgs(), timeoutMs = 5_000) }
        }
        val records = jobs.awaitAll()
        assertEquals(1, tool.calls)
        assertTrue(records.count { it.outcome == DeterministicExecutor.Outcome.UNKNOWN } >= 4)
    }

    @Test
    fun lostResponseAfterExecutionIsUnknownNotSuccess() = runTest {
        val tool = FakeTool { throw kotlinx.coroutines.CancellationException("response lost") }
        val rec = DeterministicExecutor.executeOnce(tool, validArgs())
        assertEquals(DeterministicExecutor.Outcome.UNKNOWN, rec.outcome)
    }

    @Test
    fun metaRejectionPreservedAndNotRetried() = runTest {
        MarketingDiagnostics.clearForTest()
        val tool = FakeTool { ToolResult(false, "HTTP 400 code=100 subcode=1815316 Lead ad creative does not use external URL") }
        val rec = DeterministicExecutor.executeOnce(tool, validArgs())
        assertEquals(1, tool.calls)
        assertEquals(DeterministicExecutor.Outcome.FAILED, rec.outcome)
        assertTrue(rec.resultText.contains("1815316"))
        assertTrue(MarketingDiagnostics.recent().any { it.contains("1815316") })
    }

    @Test
    fun deterministicSerializationSortedKeys() {
        val a = buildJsonObject { put("b", "2"); put("a", "1") }
        val b = buildJsonObject { put("a", "1"); put("b", "2") }
        assertEquals(DeterministicExecutor.serializeSorted(a), DeterministicExecutor.serializeSorted(b))
        assertTrue(DeterministicExecutor.serializeSorted(a).indexOf("\"a\"") < DeterministicExecutor.serializeSorted(a).indexOf("\"b\""))
    }

    @Test
    fun unknownArgumentsRejected() = runTest {
        val tool = FakeTool { ToolResult(true, "no") }
        val args = validArgs().toMutableMap().apply { put("surprise_field", kotlinx.serialization.json.JsonPrimitive("x")) }
        val rec = DeterministicExecutor.executeOnce(tool, JsonObject(args))
        assertEquals(0, tool.calls)
        assertTrue(rec.resultText.contains("unknown argument"))
    }
}
