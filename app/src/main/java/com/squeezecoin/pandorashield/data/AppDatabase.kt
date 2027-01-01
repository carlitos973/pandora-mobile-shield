package com.squeezecoin.pandorashield.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        BlockedDomain::class,
        AllowDomain::class,
        UserNumber::class,
        ReceiptEntity::class,
        CounterEntity::class,
        GenesisEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun blocked(): BlockedDomainDao
    abstract fun allow(): AllowDomainDao
    abstract fun numbers(): UserNumberDao
    abstract fun receipts(): ReceiptDao
    abstract fun counters(): CounterDao
    abstract fun genesis(): GenesisDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_1_2_SQL.forEach { db.execSQL(it) }
            }
        }

        val MIGRATION_1_2_SQL = listOf(
            "ALTER TABLE receipts ADD COLUMN sourceKind TEXT NOT NULL DEFAULT 'NOTIFY_ALL'",
            "ALTER TABLE receipts ADD COLUMN flagged INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE receipts ADD COLUMN dedupeKey TEXT",
            "UPDATE receipts SET sourceKind = 'DNS' WHERE kind = 'DNS'",
            "UPDATE receipts SET sourceKind = 'PSTN_CALL' WHERE kind = 'CALL'",
            "UPDATE receipts SET flagged = 1 WHERE gate != 'PASS'",
            "CREATE UNIQUE INDEX IF NOT EXISTS index_receipts_dedupeKey ON receipts(dedupeKey)",
        )

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_2_3_SQL.forEach { db.execSQL(it) }
            }
        }

        val MIGRATION_2_3_SQL = listOf(
            "ALTER TABLE receipts ADD COLUMN dedupKey TEXT",
            "ALTER TABLE receipts ADD COLUMN capabilityBadge TEXT NOT NULL DEFAULT 'WARN_ONLY'",
            "ALTER TABLE receipts ADD COLUMN packageName TEXT",
            "UPDATE receipts SET dedupKey = dedupeKey",
            "UPDATE receipts SET capabilityBadge = 'CAN_BLOCK' WHERE sourceKind = 'PSTN_CALL' OR sourceKind = 'DNS'",
        )

        val MIGRATION_1_3 = object : Migration(1, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                (MIGRATION_1_2_SQL + MIGRATION_2_3_SQL).forEach { db.execSQL(it) }
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_3_4_SQL.forEach { db.execSQL(it) }
            }
        }

        /**
         * v3 shipped both dedupeKey and dedupKey. v4 keeps dedupeKey only.
         * The table is rebuilt because minSdk 29 devices may not support DROP COLUMN.
         */
        val MIGRATION_3_4_SQL = listOf(
            """
            CREATE TABLE IF NOT EXISTS receipts_v4 (
                receiptId TEXT NOT NULL PRIMARY KEY,
                hash TEXT NOT NULL,
                kind TEXT NOT NULL,
                gate TEXT NOT NULL,
                pandoraVerdict TEXT NOT NULL,
                subject TEXT NOT NULL,
                reason TEXT NOT NULL,
                headline TEXT NOT NULL,
                json TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                sourceKind TEXT NOT NULL DEFAULT 'NOTIFY_ALL',
                flagged INTEGER NOT NULL DEFAULT 0,
                dedupeKey TEXT,
                capabilityBadge TEXT NOT NULL DEFAULT 'WARN_ONLY',
                packageName TEXT
            )
            """.trimIndent(),
            """
            INSERT INTO receipts_v4 (
                receiptId, hash, kind, gate, pandoraVerdict, subject, reason, headline, json,
                createdAt, sourceKind, flagged, dedupeKey, capabilityBadge, packageName
            )
            SELECT receiptId, hash, kind, gate, pandoraVerdict, subject, reason, headline, json,
                createdAt,
                COALESCE(sourceKind, 'NOTIFY_ALL'),
                COALESCE(flagged, 0),
                COALESCE(dedupeKey, dedupKey),
                COALESCE(capabilityBadge, 'WARN_ONLY'),
                packageName
            FROM receipts
            """.trimIndent(),
            "DROP TABLE receipts",
            "ALTER TABLE receipts_v4 RENAME TO receipts",
            "CREATE UNIQUE INDEX IF NOT EXISTS index_receipts_dedupeKey ON receipts(dedupeKey)",
        )

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS genesis_cache (
                        mint TEXT NOT NULL PRIMARY KEY,
                        signature TEXT NOT NULL,
                        blockTimeSec INTEGER NOT NULL,
                        launchDate TEXT NOT NULL,
                        source TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
            }
        }

        fun get(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "pandora-shield.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_1_3, MIGRATION_3_4, MIGRATION_4_5)
                    .fallbackToDestructiveMigrationOnDowngrade()
                    .build().also { instance = it }
            }
        }
    }
}
