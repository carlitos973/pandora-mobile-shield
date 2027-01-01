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
    ],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun blocked(): BlockedDomainDao
    abstract fun allow(): AllowDomainDao
    abstract fun numbers(): UserNumberDao
    abstract fun receipts(): ReceiptDao
    abstract fun counters(): CounterDao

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

        fun get(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "pandora-shield.db",
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_1_3).build().also { instance = it }
            }
        }
    }
}
