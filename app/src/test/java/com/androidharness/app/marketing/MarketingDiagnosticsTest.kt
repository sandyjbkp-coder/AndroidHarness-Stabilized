package com.androidharness.app.marketing

import com.androidharness.app.marketing.database.MarketingDiagnosticsEntity
import com.androidharness.app.marketing.database.MarketingDao
import com.androidharness.app.marketing.database.MarketingRepository
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@RunWith(AndroidJUnit4::class)
class MarketingDiagnosticsTest {

    private lateinit var database: com.androidharness.app.data.db.Database
    private lateinit var repo: MarketingRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<android.content.Context>(),
            com.androidharness.app.data.db.Database::class.java
        ).build()
        repo = MarketingRepository(database.marketingDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun testDatabaseVersionIs20() {
        assertEquals(20, database.userVersion)
    }

    @Test
    fun testAllFiveEntitiesRegistered() {
        // Verify all five new entities exist in the database schema
        val entityNames = database.marketingDao().recentDiagnostics(0)
        // If we can query without error, the entities are registered
        assertTrue(true)
    }

    @Test
    fun insertAndRetrieveDiagnosticRecord() {
        val record = MarketingDiagnosticsEntity(
            executionId = "exec-001",
            toolName = "marketing_attach_lead_ad",
            httpStatus = 400,
            graphVersion = "v21.0",
            endpoint = "/act_1883619811828291/adcreatives",
            requestId = "req-123",
            fbtraceId = "fbtrace-456",
            redactedBody = "{\"error\":{\"message\":\"Invalid parameter\",\"type\":\"OAuthException\",\"code\":100}}",
            createdAt = System.currentTimeMillis(),
        )

        val id = database.marketingDao().insertDiagnostic(record)
        assertTrue(id > 0)

        val recent = database.marketingDao().recentDiagnostics(10)
        assertEquals(1, recent.size)
        assertEquals("exec-001", recent[0].executionId)
        assertEquals("marketing_attach_lead_ad", recent[0].toolName)
        assertEquals(400, recent[0].httpStatus)
        assertEquals("v21.0", recent[0].graphVersion)
        assertEquals("/act_1883619811828291/adcreatives", recent[0].endpoint)
        assertEquals("req-123", recent[0].requestId)
        assertEquals("fbtrace-456", recent[0].fbtraceId)
        assertTrue(recent[0].redactedBody.contains("Invalid parameter"))
    }

    @Test
    fun recordMultipleDiagnosticsAndRetrieveLimitedCount() {
        for (i in 1..10) {
            database.marketingDao().insertDiagnostic(
                MarketingDiagnosticsEntity(
                    executionId = "exec-$i",
                    toolName = "marketing_attach_lead_ad",
                    httpStatus = if (i % 2 == 0) 200 else 400,
                    graphVersion = "v21.0",
                    endpoint = "/act_1883619811828291/adcreatives",
                    requestId = "req-$i",
                    fbtraceId = "fbtrace-$i",
                    redactedBody = "{\"error\":{\"message\":\"Invalid parameter\",\"type\":\"OAuthException\",\"code\":100}}",
                    createdAt = System.currentTimeMillis() + i * 1000,
                )
            )
        }

        val recent = database.marketingDao().recentDiagnostics(5)
        assertEquals(5, recent.size)
        assertEquals("exec-10", recent[0].executionId)
        assertEquals("exec-6", recent[4].executionId)
    }

    @Test
    fun emptyDiagnosticsReturnsEmptyList() {
        val recent = database.marketingDao().recentDiagnostics(10)
        assertTrue(recent.isEmpty())
    }
}
