package com.squeezecoin.pandorashield.engine

import java.util.concurrent.ConcurrentHashMap

object LargestCache {
    private val snaps = ConcurrentHashMap<String, HolderSnapshot>()

    fun get(mint: String): HolderSnapshot? = snaps[mint]

    fun put(mint: String, snap: HolderSnapshot) {
        if (snap.ok) snaps[mint] = snap
    }
}
