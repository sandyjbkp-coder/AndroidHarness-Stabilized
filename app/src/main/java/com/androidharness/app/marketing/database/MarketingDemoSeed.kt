package com.androidharness.app.marketing.database

/**
 * Explicit demo seed data (Phase 1).
 *
 * EVERY seeded row has isDemo = true and source = "demo". Demo rows are
 * filtered out of all default queries (includeDemo = false) and are shown
 * in the dashboard only inside the clearly-labelled Demo section. They
 * exist so every dashboard/agent feature can be exercised offline with
 * zero credentials and zero fake "live" numbers.
 */
object MarketingDemoSeed {

    const val DEMO_CAMPAIGN_1 = "demo_cmp_college_admissions"
    const val DEMO_CAMPAIGN_2 = "demo_cmp_scholarship_push"
    const val DEMO_CAMPAIGN_3 = "demo_cmp_btech_leads"

    val campaigns = listOf(
        MarketingCampaign(
            id = DEMO_CAMPAIGN_1, name = "[DEMO] College Admissions — Lead Ads",
            objective = "LEADS", status = "ACTIVE", dailyBudget = 5000.0, currency = "INR",
            source = "demo", isDemo = true, createdAt = 1L, updatedAt = 1L,
        ),
        MarketingCampaign(
            id = DEMO_CAMPAIGN_2, name = "[DEMO] Scholarship Announcement",
            objective = "LEADS", status = "ACTIVE", dailyBudget = 2500.0, currency = "INR",
            source = "demo", isDemo = true, createdAt = 2L, updatedAt = 2L,
        ),
        MarketingCampaign(
            id = DEMO_CAMPAIGN_3, name = "[DEMO] B.Tech Placements Push",
            objective = "TRAFFIC", status = "PAUSED", dailyBudget = 3000.0, currency = "INR",
            source = "demo", isDemo = true, createdAt = 3L, updatedAt = 3L,
        ),
    )

    /** 14 days of metrics ending 2026-12-14 for campaign 1 (deterministic pattern). */
    fun metrics(): List<MarketingMetric> {
        val out = mutableListOf<MarketingMetric>()
        for (d in 1..14) {
            val date = "2026-12-%02d".format(d)
            out += MarketingMetric(
                campaignId = DEMO_CAMPAIGN_1, date = date,
                impressions = 8000L + d * 350L,
                clicks = 90L + d * 6L,
                spend = 3200.0 + d * 140.0,
                conversions = 3L + (d % 4),
                revenue = 0.0,
                leads = 5L + (d % 5),
                isDemo = true,
            )
            out += MarketingMetric(
                campaignId = DEMO_CAMPAIGN_2, date = date,
                impressions = 4000L + d * 120L,
                clicks = 40L + d * 2L,
                spend = 1500.0 + d * 60.0,
                conversions = (d % 3).toLong(),
                revenue = 0.0,
                leads = 2L + (d % 3),
                isDemo = true,
            )
        }
        return out
    }

    fun leads(): List<MarketingLead> {
        val now = System.currentTimeMillis()
        return listOf(
            MarketingLead(
                campaignId = DEMO_CAMPAIGN_1, name = "[DEMO] Aarav Sharma",
                phone = "9999999999", email = "aarav@example.com", source = "demo",
                status = "new", city = "Delhi",
                notes = "Interested in B.Tech CSE. Asked about scholarship eligibility and hostel fees.",
                isDemo = true, createdAt = now - 86_400_000L * 1, updatedAt = now - 86_400_000L,
            ),
            MarketingLead(
                campaignId = DEMO_CAMPAIGN_2, name = "[DEMO] Priya Verma",
                phone = "8888888888", email = "priya@example.com", source = "demo",
                status = "contacted", city = "Lucknow",
                notes = "Callback done. Wants course brochure and admission dates for 2027 batch.",
                isDemo = true, createdAt = now - 86_400_000L * 4, updatedAt = now - 86_400_000L * 2,
            ),
            MarketingLead(
                campaignId = DEMO_CAMPAIGN_1, name = "[DEMO] Rohan Gupta",
                phone = "", email = "rohan@example.com", source = "demo",
                status = "new", city = "", notes = "",
                isDemo = true, createdAt = now - 86_400_000L * 2, updatedAt = now - 86_400_000L * 2,
            ),
        )
    }

    val kbDocs: List<Pair<String, String>> = listOf(
        "College Admissions — USP" to
            "Colleges18 partner colleges offer B.Tech, MBA and BBA programs with placement support, industry mentors and scholarship tests. Highlight ROI, accreditation and city campuses in ad copy.",
        "Scholarship FAQ" to
            "Scholarship tests run every month. Students scoring above 80 percent get up to 50 percent tuition waiver. Results within 7 days of the test. No application fee for the test itself.",
        "Lead follow-up process" to
            "Call new leads within 15 minutes during 9am-8pm. Qualify on course, budget and timeline. Send brochure on WhatsApp first, then email. Log every outcome in CRM the same day.",
    )

    suspend fun seed(repo: MarketingRepository) {
        repo.upsertCampaigns(campaigns)
        repo.upsertMetrics(metrics())
        for (l in leads()) {
            repo.addLead(
                name = l.name, phone = l.phone, email = l.email, source = "demo",
                campaignId = l.campaignId, city = l.city, notes = l.notes,
                isDemo = true, status = l.status,
            )
        }
        for ((title, body) in kbDocs) {
            repo.addKbDoc(title, "demo", body, isDemo = true)
        }
    }
}
