package com.squeezecoin.pandorashield.engine

data class GenesisRecord(
    val mint: String,
    val signature: String,
    val blockTimeSec: Long,
    val launchDate: String,
    val source: String,
)

interface GenesisStore {
    suspend fun get(mint: String): GenesisRecord?
    suspend fun put(record: GenesisRecord)
}

object MemoryGenesisStore : GenesisStore {
    private val rows = java.util.concurrent.ConcurrentHashMap<String, GenesisRecord>()
    override suspend fun get(mint: String): GenesisRecord? = rows[mint]
    override suspend fun put(record: GenesisRecord) {
        rows[record.mint] = record
    }
}
