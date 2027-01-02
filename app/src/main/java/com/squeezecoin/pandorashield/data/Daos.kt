package com.squeezecoin.pandorashield.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface BlockedDomainDao {
    @Query("SELECT * FROM blocked_domains ORDER BY domain")
    fun observe(): Flow<List<BlockedDomain>>

    @Query("SELECT domain FROM blocked_domains")
    suspend fun allDomains(): List<String>

    @Query("SELECT COUNT(*) FROM blocked_domains")
    suspend fun count(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: BlockedDomain)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(rows: List<BlockedDomain>)

    @Query("DELETE FROM blocked_domains WHERE domain = :domain AND source = 'user'")
    suspend fun deleteUser(domain: String)
}

@Dao
interface AllowDomainDao {
    @Query("SELECT * FROM allow_domains ORDER BY domain")
    fun observe(): Flow<List<AllowDomain>>

    @Query("SELECT domain FROM allow_domains")
    suspend fun allDomains(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: AllowDomain)

    @Query("DELETE FROM allow_domains WHERE domain = :domain")
    suspend fun delete(domain: String)
}

@Dao
interface UserNumberDao {
    @Query("SELECT * FROM user_numbers WHERE listType = :type ORDER BY number")
    fun observe(type: String): Flow<List<UserNumber>>

    @Query("SELECT number FROM user_numbers WHERE listType = :type")
    suspend fun numbers(type: String): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(row: UserNumber)

    @Query("DELETE FROM user_numbers WHERE number = :number AND listType = :type")
    suspend fun delete(number: String, type: String)
}

@Dao
interface ReceiptDao {
    @Query("SELECT * FROM receipts ORDER BY createdAt DESC")
    fun observe(): Flow<List<ReceiptEntity>>

    @Query("SELECT * FROM receipts ORDER BY createdAt DESC")
    suspend fun all(): List<ReceiptEntity>

    @Query("SELECT * FROM receipts WHERE receiptId = :id")
    suspend fun byId(id: String): ReceiptEntity?

    @Query("SELECT * FROM receipts WHERE dedupeKey = :key LIMIT 1")
    suspend fun byDedupe(key: String): ReceiptEntity?

    @Query("SELECT * FROM receipts WHERE flagged = 1 ORDER BY createdAt DESC")
    fun observeFlagged(): Flow<List<ReceiptEntity>>

    @Query("UPDATE receipts SET hash = :hash, json = :json, gate = :gate, pandoraVerdict = :verdict, reason = :reason, headline = :headline, flagged = :flagged WHERE receiptId = :id")
    suspend fun updateReceipt(
        id: String,
        hash: String,
        json: String,
        gate: String,
        verdict: String,
        reason: String,
        headline: String,
        flagged: Boolean,
    )

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(row: ReceiptEntity)

    @Query("DELETE FROM receipts WHERE receiptId = :id")
    suspend fun delete(id: String)

    @Query("SELECT * FROM receipts WHERE kind = 'CALL' OR sourceKind = 'PSTN_CALL' OR sourceKind = 'VOIP_CALL' ORDER BY createdAt DESC")
    suspend fun callRows(): List<ReceiptEntity>

    @Query("SELECT COUNT(*) FROM receipts WHERE kind = :kind")
    suspend fun countKind(kind: String): Int
}

@Dao
interface CounterDao {
    @Query("SELECT * FROM counters")
    fun observe(): Flow<List<CounterEntity>>

    @Query("SELECT value FROM counters WHERE key = :key")
    suspend fun get(key: String): Long?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: CounterEntity)
}

@Dao
interface GenesisDao {
    @Query("SELECT * FROM genesis_cache WHERE mint = :mint")
    suspend fun byMint(mint: String): GenesisEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(row: GenesisEntity)
}
