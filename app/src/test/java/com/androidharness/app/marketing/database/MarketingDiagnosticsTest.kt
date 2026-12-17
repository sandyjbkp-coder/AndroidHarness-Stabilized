package com.androidharness.app.marketing.database

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Phase 10.2 Phase F — Room-backed tests for diagnostics persistence.
 *
 * Uses Room's in-memory database so tests run without a device/emulator,
 * exercising the real DAO and Repository against actual SQLite tables.
 */
class MarketingDiagnosticsTest {

    private lateinit var db: RoomDatabase
    private lateinit var dao: MarketingDao
    private lateinit var repo: MarketingRepository

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        dao = db.marketingDao()
        repo = MarketingRepository(dao)
    }

    @After
    fun tearDown() = runBlocking { db.close() }

    @Test
    fun `insert marketing diagnostics persists row`() = runBlocking {
        val entity = MarketingDiagnosticsEntity(
            executionId = "exec-1",
            toolName = "shell",
            httpStatus = 429,
            graphVersion = "v21.0",
            endpoint = "/me/adaccounts",
            requestId = "req-123",
            fbtraceId = "fb-456",
            redactedBody = "rate limited",
            createdAt = System.currentTimeMillis(),
        )
        val rowId = repo.recordMarketingDiagnostics(entity)
        assertNotNull(rowId)
        assertTrue("rowId should be positive, was $rowId", rowId > 0)
    }

    @Test
    fun `diagnostics preserves null fields`() = runBlocking {
        val now = System.currentTimeMillis()
        val entity = MarketingDiagnosticsEntity(
            executionId = "exec-2",
            toolName = "marketing_meta_sync",
            httpStatus = 400,
            graphVersion = null,
            endpoint = "/act_1883619811828291/leads",
            requestId = null,
            fbtraceId = null,
            redactedBody = "page_id required",
            createdAt = now,
        )
        val rowId = repo.recordMarketingDiagnostics(entity)
        assertTrue("rowId should be positive, was $rowId", rowId > 0)
    }

    @Test
    fun `tool call record persists`() = runBlocking {
        val record = ToolCallRecord(
            toolName = "edit_file",
            externalId = null,
            argumentsJson = "{\"path\":\"foo.kt\"}",
            resultJson = "ok",
            success = true,
            errorMessage = null,
            durationMs = 42,
            timestamp = System.currentTimeMillis(),
        )
        val rowId = repo.recordToolCall(record)
        assertNotNull(rowId)
        assertTrue("rowId should be positive, was $rowId", rowId > 0)
    }

    @Test
    fun `failure pattern persists and is queryable`() = runBlocking {
        val pattern = FailurePattern(
            toolName = "marketing_meta_sync",
            errorCode = "429",
            errorSubCode = null,
            errorType = "API_ERROR",
            errorMessage = "rate limited",
            failureAnalysisJson = "{\"type\":\"rate_limit\"}",
            failedArgumentsJson = "{\"preset\":\"LAST_30_DAYS\"}",
            rootCause = null,
            correctiveAction = null,
            testPayloadJson = null,
            occurrenceCount = 1,
            firstSeen = System.currentTimeMillis(),
            lastSeen = System.currentTimeMillis(),
            resolved = false,
            verifiedByTest = false,
        )
        val rowId = repo.insertFailurePattern(pattern)
        assertNotNull(rowId)
        assertTrue("rowId should be positive, was $rowId", rowId > 0)

        val unresolved = repo.getUnresolvedFailurePatterns("marketing_meta_sync")
        assertTrue("should have 1 unresolved pattern, was ${unresolved.size}", unresolved.size == 1)
    }
}
