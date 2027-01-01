package com.squeezecoin.pandorashield.engine

import java.util.concurrent.ConcurrentHashMap

/** Mint launch blockTime is immutable, so it is cached for the process. */
object LaunchCache {
    private val times = ConcurrentHashMap<String, Long>()

    fun get(mint: String): Long? = times[mint]

    fun put(mint: String, blockTimeSec: Long) {
        times[mint] = blockTimeSec
    }
}
