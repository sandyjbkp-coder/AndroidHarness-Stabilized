package com.androidharness.app.marketing.database

import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * DDL for MIGRATION_14_15 (marketing tables).
 *
 * MUST match the Room-generated schema for the entities in
 * MarketingEntities.kt exactly (table/column names, types, PKs, FKs,
 * indices). Non-destructive: CREATE TABLE/INDEX only, no ALTER/DROP of
 * existing tables. Verified by MigrationTestHelper in tests.
 */
object MarketingMigrations {

    fun createAll(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `marketing_campaigns` (
              `id` TEXT NOT NULL,
              `adAccountId` TEXT NOT NULL,
              `externalId` TEXT,
              `name` TEXT NOT NULL,
              `objective` TEXT NOT NULL,
              `status` TEXT NOT NULL,
              `dailyBudget` REAL NOT NULL,
              `currency` TEXT NOT NULL,
              `source` TEXT NOT NULL,
              `isDemo` INTEGER NOT NULL,
              `createdAt` INTEGER NOT NULL,
              `updatedAt` INTEGER NOT NULL,
              PRIMARY KEY(`id`)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_campaigns_adAccountId` ON `marketing_campaigns` (`adAccountId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_campaigns_status` ON `marketing_campaigns` (`status`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_campaigns_isDemo` ON `marketing_campaigns` (`isDemo`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `marketing_metrics` (
              `campaignId` TEXT NOT NULL,
              `date` TEXT NOT NULL,
              `impressions` INTEGER NOT NULL,
              `clicks` INTEGER NOT NULL,
              `spend` REAL NOT NULL,
              `conversions` INTEGER NOT NULL,
              `revenue` REAL NOT NULL,
              `leads` INTEGER NOT NULL,
              `isDemo` INTEGER NOT NULL,
              PRIMARY KEY(`campaignId`, `date`),
              FOREIGN KEY(`campaignId`) REFERENCES `marketing_campaigns`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_metrics_campaignId` ON `marketing_metrics` (`campaignId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_metrics_date` ON `marketing_metrics` (`date`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_metrics_isDemo` ON `marketing_metrics` (`isDemo`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `marketing_leads` (
              `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `externalId` TEXT,
              `campaignId` TEXT,
              `name` TEXT NOT NULL,
              `phone` TEXT NOT NULL,
              `email` TEXT NOT NULL,
              `source` TEXT NOT NULL,
              `status` TEXT NOT NULL,
              `city` TEXT NOT NULL,
              `notes` TEXT NOT NULL,
              `qualityScore` INTEGER,
              `isDemo` INTEGER NOT NULL,
              `createdAt` INTEGER NOT NULL,
              `updatedAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_leads_campaignId` ON `marketing_leads` (`campaignId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_leads_status` ON `marketing_leads` (`status`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_leads_source` ON `marketing_leads` (`source`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_leads_isDemo` ON `marketing_leads` (`isDemo`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_leads_email` ON `marketing_leads` (`email`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_leads_phone` ON `marketing_leads` (`phone`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `marketing_recommendations` (
              `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `agent` TEXT NOT NULL,
              `campaignId` TEXT,
              `title` TEXT NOT NULL,
              `body` TEXT NOT NULL,
              `severity` TEXT NOT NULL,
              `confidence` REAL NOT NULL,
              `source` TEXT NOT NULL,
              `isDemo` INTEGER NOT NULL,
              `createdAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_recommendations_agent` ON `marketing_recommendations` (`agent`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_recommendations_campaignId` ON `marketing_recommendations` (`campaignId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_recommendations_createdAt` ON `marketing_recommendations` (`createdAt`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_recommendations_isDemo` ON `marketing_recommendations` (`isDemo`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `marketing_reports` (
              `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `kind` TEXT NOT NULL,
              `title` TEXT NOT NULL,
              `bodyMarkdown` TEXT NOT NULL,
              `includeDemo` INTEGER NOT NULL,
              `createdAt` INTEGER NOT NULL,
              `isDemo` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_reports_kind` ON `marketing_reports` (`kind`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_reports_createdAt` ON `marketing_reports` (`createdAt`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_reports_isDemo` ON `marketing_reports` (`isDemo`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `marketing_approvals` (
              `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `actionType` TEXT NOT NULL,
              `targetType` TEXT NOT NULL,
              `targetId` TEXT NOT NULL,
              `payloadJson` TEXT NOT NULL,
              `reason` TEXT NOT NULL,
              `status` TEXT NOT NULL,
              `requestedBy` TEXT NOT NULL,
              `decidedAt` INTEGER,
              `executedAt` INTEGER,
              `resultNote` TEXT NOT NULL,
              `createdAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_approvals_status` ON `marketing_approvals` (`status`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_approvals_actionType` ON `marketing_approvals` (`actionType`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_approvals_createdAt` ON `marketing_approvals` (`createdAt`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `marketing_sync_queue` (
              `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `connector` TEXT NOT NULL,
              `entityType` TEXT NOT NULL,
              `entityId` TEXT NOT NULL,
              `operation` TEXT NOT NULL,
              `payloadJson` TEXT NOT NULL,
              `status` TEXT NOT NULL,
              `attempts` INTEGER NOT NULL,
              `lastError` TEXT NOT NULL,
              `createdAt` INTEGER NOT NULL,
              `updatedAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_sync_queue_connector` ON `marketing_sync_queue` (`connector`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_sync_queue_status` ON `marketing_sync_queue` (`status`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_sync_queue_entityType` ON `marketing_sync_queue` (`entityType`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `marketing_kb_docs` (
              `rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `title` TEXT NOT NULL,
              `topic` TEXT NOT NULL,
              `body` TEXT NOT NULL,
              `isDemo` INTEGER NOT NULL,
              `createdAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_marketing_kb_docs_topic` ON `marketing_kb_docs` (`topic`)")
    }
}
