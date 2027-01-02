package com.squeezecoin.pandorashield.engine

import java.util.concurrent.ConcurrentHashMap

/**
 * One pending retry per host. A second Not verified result for the same host
 * does not start another retry loop.
 */
object RetryDedupe {
    private val pending = ConcurrentHashMap.newKeySet<String>()

    fun hostKey(url: String): String = Extractor.coalesceHost(url).ifBlank { url }

    fun tryStart(url: String): Boolean = pending.add(hostKey(url))

    fun finish(url: String) {
        pending.remove(hostKey(url))
    }

    fun isPending(url: String): Boolean = pending.contains(hostKey(url))

    fun clear() = pending.clear()
}
