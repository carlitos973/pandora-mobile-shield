package com.squeezecoin.pandorashield.data

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReceiptSchemaMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
    )

    @Test
    fun exportedSchemasMatchMigrationSql() {
        val v3 = schema("3.json").getJSONObject("database")
        val v4 = schema("4.json").getJSONObject("database")
        assertThat(v3.getInt("version")).isEqualTo(3)
        assertThat(v4.getInt("version")).isEqualTo(4)

        val v3Receipts = receipts(v3)
        val v4Receipts = receipts(v4)
        val v3Sql = v3Receipts.getString("createSql")
        val v4Sql = v4Receipts.getString("createSql")
        assertThat(v3Sql).contains("`dedupeKey` TEXT")
        assertThat(v3Sql).contains("`dedupKey` TEXT")
        assertThat(v3Receipts.getJSONArray("indices").length()).isEqualTo(0)

        val migrationCreate = AppDatabase.MIGRATION_3_4_SQL.first { it.contains("CREATE TABLE") }
        for (column in listOf(
            "receiptId", "hash", "kind", "gate", "pandoraVerdict", "subject", "reason",
            "headline", "json", "createdAt", "sourceKind", "flagged", "dedupeKey",
            "capabilityBadge", "packageName",
        )) {
            assertThat(migrationCreate).contains(column)
            assertThat(v4Sql).contains("`$column`")
        }
        assertThat(migrationCreate).doesNotContain("dedupKey")
        assertThat(v4Sql).doesNotContain("dedupKey")
        assertThat(migrationCreate).contains("sourceKind TEXT NOT NULL DEFAULT 'NOTIFY_ALL'")
        assertThat(migrationCreate).contains("flagged INTEGER NOT NULL DEFAULT 0")
        assertThat(migrationCreate).contains("capabilityBadge TEXT NOT NULL DEFAULT 'WARN_ONLY'")
        assertThat(v4Sql).contains("`sourceKind` TEXT NOT NULL DEFAULT 'NOTIFY_ALL'")
        assertThat(v4Sql).contains("`flagged` INTEGER NOT NULL DEFAULT 0")
        assertThat(v4Sql).contains("`capabilityBadge` TEXT NOT NULL DEFAULT 'WARN_ONLY'")
        assertThat(v4Receipts.getJSONArray("indices").getJSONObject(0).getString("name"))
            .isEqualTo("index_receipts_dedupeKey")
        assertThat(AppDatabase.MIGRATION_3_4_SQL.joinToString("\n"))
            .contains("CREATE UNIQUE INDEX IF NOT EXISTS index_receipts_dedupeKey ON receipts(dedupeKey)")
    }

    @Test
    fun migrateV3ToV4KeepsRowsAndDefaults() {
        helper.createDatabase(TEST_DB, 3).apply {
            execSQL(
                """
                INSERT INTO receipts (
                    receiptId, hash, kind, gate, pandoraVerdict, subject, reason, headline, json,
                    createdAt, sourceKind, flagged, dedupeKey, dedupKey, capabilityBadge, packageName
                ) VALUES
                ('PBM-DNS', 'h1', 'DNS', 'PASS', 'CLEAN', 'example.com', 'r', 'h', '{}', 1, 'DNS', 0, 'dns-key', 'dns-key', 'CAN_BLOCK', NULL),
                ('PBM-CALL', 'h2', 'CALL', 'HOLD', 'WATCH', '1555', 'r', 'h', '{}', 2, 'PSTN_CALL', 1, NULL, 'call-key', 'CAN_BLOCK', NULL),
                ('PBM-NOTE', 'h3', 'LINK', 'PASS', 'CLEAN', 'pkg', 'r', 'h', '{}', 3, 'NOTIFY_ALL', 0, 'note-key', NULL, 'WARN_ONLY', 'com.whatsapp'),
                ('PBM-LEGACY', 'h4', 'LINK', 'BLOCK', 'HIGH RISK', 'legacy', 'r', 'h', '{}', 4, 'NOTIFY_ALL', 1, NULL, NULL, 'WARN_ONLY', NULL)
                """.trimIndent(),
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 4, true, AppDatabase.MIGRATION_3_4)
        db.query("SELECT COUNT(*) FROM receipts").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getInt(0)).isEqualTo(4)
        }
        assertRow(db, "PBM-DNS", "DNS", 0, "dns-key", "CAN_BLOCK", null)
        assertRow(db, "PBM-CALL", "PSTN_CALL", 1, "call-key", "CAN_BLOCK", null)
        assertRow(db, "PBM-NOTE", "NOTIFY_ALL", 0, "note-key", "WARN_ONLY", "com.whatsapp")
        assertRow(db, "PBM-LEGACY", "NOTIFY_ALL", 1, null, "WARN_ONLY", null)

        db.execSQL(
            """
            INSERT INTO receipts (receiptId, hash, kind, gate, pandoraVerdict, subject, reason, headline, json, createdAt)
            VALUES ('PBM-DEFAULT', 'h5', 'LINK', 'PASS', 'CLEAN', 'new', 'r', 'h', '{}', 5)
            """.trimIndent(),
        )
        assertRow(db, "PBM-DEFAULT", "NOTIFY_ALL", 0, null, "WARN_ONLY", null)
        db.close()
    }

    @Test
    fun migrateV3ToV5KeepsLegacyCallRows() {
        helper.createDatabase(TEST_DB_V5, 3).apply {
            execSQL(
                """
                INSERT INTO receipts (
                    receiptId, hash, kind, gate, pandoraVerdict, subject, reason, headline, json,
                    createdAt, sourceKind, flagged, dedupeKey, dedupKey, capabilityBadge, packageName
                ) VALUES
                ('PBM-LEGACY-CALL', 'h', 'CALL', 'HOLD', 'WATCH', 'Unknown', 'No contact match.', 'VoIP call warning', '{}', 1231, 'VOIP_CALL', 1, NULL, NULL, 'WARN_ONLY', NULL)
                """.trimIndent(),
            )
            close()
        }
        val db = helper.runMigrationsAndValidate(
            TEST_DB_V5,
            5,
            true,
            AppDatabase.MIGRATION_3_4,
            AppDatabase.MIGRATION_4_5,
        )
        db.query("SELECT subject, sourceKind, packageName, capabilityBadge FROM receipts WHERE receiptId = 'PBM-LEGACY-CALL'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("Unknown")
            assertThat(cursor.getString(1)).isEqualTo("VOIP_CALL")
            assertThat(cursor.isNull(2)).isTrue()
            assertThat(cursor.getString(3)).isEqualTo("WARN_ONLY")
        }
        db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'genesis_cache'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
        }
        db.close()
    }

    @Test
    fun cleanInstallCreatesV4Schema() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val sqlite = db.openHelper.writableDatabase
        sqlite.execSQL(
            """
            INSERT INTO receipts (receiptId, hash, kind, gate, pandoraVerdict, subject, reason, headline, json, createdAt)
            VALUES ('PBM-NEW', 'h', 'LINK', 'PASS', 'CLEAN', 'fresh', 'r', 'h', '{}', 1)
            """.trimIndent(),
        )
        sqlite.query("SELECT sourceKind, flagged, dedupeKey, capabilityBadge, packageName FROM receipts WHERE receiptId = 'PBM-NEW'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo("NOTIFY_ALL")
            assertThat(cursor.getInt(1)).isEqualTo(0)
            assertThat(cursor.isNull(2)).isTrue()
            assertThat(cursor.getString(3)).isEqualTo("WARN_ONLY")
            assertThat(cursor.isNull(4)).isTrue()
        }
        sqlite.query("PRAGMA table_info(receipts)").use { cursor ->
            val columns = mutableListOf<String>()
            while (cursor.moveToNext()) columns += cursor.getString(1)
            assertThat(columns).containsExactly(
                "receiptId", "hash", "kind", "gate", "pandoraVerdict", "subject", "reason",
                "headline", "json", "createdAt", "sourceKind", "flagged", "dedupeKey",
                "capabilityBadge", "packageName",
            )
        }
        sqlite.query("PRAGMA index_list(receipts)").use { cursor ->
            val indexes = mutableListOf<String>()
            while (cursor.moveToNext()) indexes += cursor.getString(1)
            assertThat(indexes).contains("index_receipts_dedupeKey")
        }
        db.close()
    }

    private fun assertRow(
        db: androidx.sqlite.db.SupportSQLiteDatabase,
        id: String,
        sourceKind: String,
        flagged: Int,
        dedupeKey: String?,
        badge: String,
        packageName: String?,
    ) {
        db.query(
            "SELECT sourceKind, flagged, dedupeKey, capabilityBadge, packageName FROM receipts WHERE receiptId = ?",
            arrayOf(id),
        ).use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getString(0)).isEqualTo(sourceKind)
            assertThat(cursor.getInt(1)).isEqualTo(flagged)
            if (dedupeKey == null) assertThat(cursor.isNull(2)).isTrue() else assertThat(cursor.getString(2)).isEqualTo(dedupeKey)
            assertThat(cursor.getString(3)).isEqualTo(badge)
            if (packageName == null) assertThat(cursor.isNull(4)).isTrue() else assertThat(cursor.getString(4)).isEqualTo(packageName)
        }
    }

    private fun schema(name: String): JSONObject {
        val file = File("schemas/com.squeezecoin.pandorashield.data.AppDatabase/$name")
        val text = if (file.exists()) file.readText() else {
            javaClass.classLoader!!.getResourceAsStream("com.squeezecoin.pandorashield.data.AppDatabase/$name")!!
                .bufferedReader().readText()
        }
        return JSONObject(text)
    }

    private fun receipts(database: JSONObject): JSONObject {
        val entities = database.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            if (entity.getString("tableName") == "receipts") return entity
        }
        error("receipts entity missing")
    }

    companion object {
        private const val TEST_DB = "migration-v3-v4"
        private const val TEST_DB_V5 = "migration-v3-v5"
    }
}
