package com.squeezecoin.pandorashield.call

import android.content.Context
import java.util.concurrent.atomic.AtomicLong

/** Monotonic per-call session ids. A later call never reuses an earlier id. */
object CallSessionIds {
    private val memory = AtomicLong(0)
    @Volatile private var loaded = false

    @Synchronized
    fun next(context: Context?): Long {
        load(context)
        val id = memory.incrementAndGet()
        context?.applicationContext
            ?.getSharedPreferences("pandora_call_sessions", Context.MODE_PRIVATE)
            ?.edit()
            ?.putLong("seq", id)
            ?.apply()
        return id
    }

    fun resetForTest(start: Long = 0) {
        memory.set(start)
        loaded = true
    }

    private fun load(context: Context?) {
        if (loaded) return
        val stored = context?.applicationContext
            ?.getSharedPreferences("pandora_call_sessions", Context.MODE_PRIVATE)
            ?.getLong("seq", 0L)
            ?: 0L
        memory.set(stored)
        loaded = true
    }
}
