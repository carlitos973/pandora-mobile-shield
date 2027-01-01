package com.squeezecoin.pandorashield.engine

import java.util.concurrent.ConcurrentHashMap

/** Skip a feed for 60s after a rate limit, and reuse a fresh snapshot on repeat scans. */
object FeedBackoff {
    const val WINDOW_MS = 60_000L
    private val blockedUntil = ConcurrentHashMap<String, Long>()
    private val snapshots = ConcurrentHashMap<String, Pair<Long, GeckoSnapshot>>()

    fun cached(mint: String, now: Long = System.currentTimeMillis()): GeckoSnapshot? {
        val hit = snapshots[mint] ?: return null
        return if (now - hit.first <= WINDOW_MS) hit.second else null
    }

    fun rateLimited(mint: String, now: Long = System.currentTimeMillis()): Boolean {
        val until = blockedUntil[mint] ?: return false
        return now < until
    }

    fun remember(mint: String, snapshot: GeckoSnapshot, now: Long = System.currentTimeMillis()) {
        snapshots[mint] = now to snapshot
        if (snapshot.error?.contains("429") == true) blockedUntil[mint] = now + WINDOW_MS
        else blockedUntil.remove(mint)
    }

    fun clear() {
        blockedUntil.clear()
        snapshots.clear()
    }
}
