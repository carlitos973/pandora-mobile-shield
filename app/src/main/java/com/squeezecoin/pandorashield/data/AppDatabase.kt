package com.squeezecoin.pandorashield.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        BlockedDomain::class,
        AllowDomain::class,
        UserNumber::class,
        ReceiptEntity::class,
        CounterEntity::class,
    ],
    version = 1,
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

        fun get(context: Context): AppDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "pandora-shield.db",
                ).build().also { instance = it }
            }
        }
    }
}
