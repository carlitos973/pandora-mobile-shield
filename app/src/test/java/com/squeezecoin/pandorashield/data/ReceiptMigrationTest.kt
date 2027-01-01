package com.squeezecoin.pandorashield.data

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

class ReceiptMigrationTest {
    @Test
    fun migrationAddsSourceKindFlaggedAndDedupe() {
        val db = File.createTempFile("pandora-migrate", ".db")
        db.deleteOnExit()
        sqlite(db, "CREATE TABLE receipts (receiptId TEXT PRIMARY KEY, hash TEXT, kind TEXT, gate TEXT, pandoraVerdict TEXT, subject TEXT, reason TEXT, headline TEXT, json TEXT, createdAt INTEGER);")
        sqlite(db, "INSERT INTO receipts VALUES ('PBM-1','abc','CALL','HOLD','WATCH','1555','r','h','{}',1);")
        sqlite(db, "INSERT INTO receipts VALUES ('PBM-2','def','DNS','PASS','CLEAN','example.com','r','h','{}',2);")
        AppDatabase.MIGRATION_1_2_SQL.forEach { sqlite(db, it) }
        AppDatabase.MIGRATION_2_3_SQL.forEach { sqlite(db, it) }
        AppDatabase.MIGRATION_3_4_SQL.forEach { sqlite(db, it) }
        val cols = sqlite(db, "SELECT name FROM pragma_table_info('receipts');")
        assertThat(cols).contains("dedupeKey")
        assertThat(cols).doesNotContain("dedupKey")
        val badge = sqlite(db, "SELECT capabilityBadge FROM receipts WHERE receiptId='PBM-1';")
        assertThat(badge.trim()).isEqualTo("CAN_BLOCK")
        val call = sqlite(db, "SELECT sourceKind, flagged FROM receipts WHERE receiptId='PBM-1';")
        val dns = sqlite(db, "SELECT sourceKind, flagged FROM receipts WHERE receiptId='PBM-2';")
        assertThat(call.trim()).isEqualTo("PSTN_CALL|1")
        assertThat(dns.trim()).isEqualTo("DNS|0")
        sqlite(db, "INSERT INTO receipts (receiptId, hash, kind, gate, pandoraVerdict, subject, reason, headline, json, createdAt, sourceKind, flagged, dedupeKey) VALUES ('PBM-3','x','LINK','PASS','CLEAN','pkg','r','h','{}',3,'NOTIFY_ALL',0,'pkg||1|hash');")
        val dup = runCatching {
            sqlite(db, "INSERT INTO receipts (receiptId, hash, kind, gate, pandoraVerdict, subject, reason, headline, json, createdAt, sourceKind, flagged, dedupeKey) VALUES ('PBM-4','y','LINK','PASS','CLEAN','pkg','r','h','{}',4,'NOTIFY_ALL',0,'pkg||1|hash');")
        }
        assertThat(dup.isFailure).isTrue()
    }

    private fun sqlite(db: File, sql: String): String {
        val bin = listOf("sqlite3", "/home/ubuntu/android-sdk/platform-tools/sqlite3").first { path ->
            path == "sqlite3" && runCatching { ProcessBuilder("sqlite3", "-version").start().waitFor() == 0 }.getOrDefault(false) ||
                File(path).exists()
        }
        val proc = ProcessBuilder(bin, db.absolutePath, sql).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        val code = proc.waitFor()
        if (code != 0) error(out)
        return out
    }
}
