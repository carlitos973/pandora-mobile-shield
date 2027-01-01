package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger

/**
 * Caps concurrent site checks. Overflow waits in a pending queue and runs
 * when a slot frees. Every submitted link still gets a real verify.
 */
class SiteVerifyQueue(
    private val scope: CoroutineScope,
    private val cap: Int = 48,
    private val verify: suspend (String) -> SiteReport,
) {
    private val mutex = Mutex()
    private val pending = ArrayDeque<Pending>()
    private val backlog = AtomicInteger(0)
    private val active = AtomicInteger(0)
    private val peak = AtomicInteger(0)

    fun backlogCount(): Int = backlog.get()
    fun activeCount(): Int = active.get()
    fun peakConcurrent(): Int = peak.get()

    fun submit(url: String, onDone: suspend (SiteReport) -> Unit) {
        backlog.incrementAndGet()
        scope.launch {
            val start = mutex.withLock {
                if (active.get() < cap) {
                    noteActive(active.incrementAndGet())
                    true
                } else {
                    pending.addLast(Pending(url, onDone))
                    false
                }
            }
            if (start) runOne(url, onDone)
        }
    }

    private suspend fun runOne(url: String, onDone: suspend (SiteReport) -> Unit) {
        try {
            val report = try {
                verify(url)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Exception) {
                SiteVerdictEngine.unverifiedReport(url)
            }
            onDone(report)
        } finally {
            backlog.decrementAndGet()
            val next = mutex.withLock {
                active.decrementAndGet()
                val queued = pending.pollFirst()
                if (queued != null) noteActive(active.incrementAndGet())
                queued
            }
            if (next != null) runOne(next.url, next.onDone)
        }
    }

    private fun noteActive(now: Int) {
        peak.updateAndGet { current -> maxOf(current, now) }
    }

    private data class Pending(
        val url: String,
        val onDone: suspend (SiteReport) -> Unit,
    )
}
