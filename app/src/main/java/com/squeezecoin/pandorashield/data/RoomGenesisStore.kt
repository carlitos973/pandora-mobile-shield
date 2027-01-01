package com.squeezecoin.pandorashield.data

import com.squeezecoin.pandorashield.engine.GenesisRecord
import com.squeezecoin.pandorashield.engine.GenesisStore

class RoomGenesisStore(private val db: AppDatabase) : GenesisStore {
    override suspend fun get(mint: String): GenesisRecord? {
        val row = db.genesis().byMint(mint) ?: return null
        return GenesisRecord(row.mint, row.signature, row.blockTimeSec, row.launchDate, row.source)
    }

    override suspend fun put(record: GenesisRecord) {
        db.genesis().put(
            GenesisEntity(record.mint, record.signature, record.blockTimeSec, record.launchDate, record.source),
        )
    }
}
