package com.squeezecoin.pandorashield.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "blocked_domains", indices = [Index(value = ["domain"], unique = true)])
data class BlockedDomain(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val domain: String,
    val source: String,
    val addedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "allow_domains", indices = [Index(value = ["domain"], unique = true)])
data class AllowDomain(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val domain: String,
    val addedAt: Long = System.currentTimeMillis(),
)

@Entity(tableName = "user_numbers", indices = [Index(value = ["number", "listType"], unique = true)])
data class UserNumber(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val number: String,
    val listType: String, // block | allow
    val addedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "receipts",
    indices = [Index(value = ["dedupeKey"], unique = true, name = "index_receipts_dedupeKey")],
)
data class ReceiptEntity(
    @PrimaryKey val receiptId: String,
    val hash: String,
    val kind: String,
    val gate: String,
    val pandoraVerdict: String,
    val subject: String,
    val reason: String,
    val headline: String,
    val json: String,
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(defaultValue = "NOTIFY_ALL") val sourceKind: String = "NOTIFY_ALL",
    @ColumnInfo(defaultValue = "0") val flagged: Boolean = false,
    val dedupeKey: String? = null,
    @ColumnInfo(defaultValue = "WARN_ONLY") val capabilityBadge: String = "WARN_ONLY",
    val packageName: String? = null,
)

@Entity(tableName = "counters")
data class CounterEntity(
    @PrimaryKey val key: String,
    val value: Long,
)

@Entity(tableName = "genesis_cache")
data class GenesisEntity(
    @PrimaryKey val mint: String,
    val signature: String,
    val blockTimeSec: Long,
    val launchDate: String,
    val source: String,
)
