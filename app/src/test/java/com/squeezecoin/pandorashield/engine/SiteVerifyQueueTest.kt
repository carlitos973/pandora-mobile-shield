package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class SiteVerifyQueueTest {
    @Test
    fun twoHundredLinkBurstStaysWithinCapAndEveryLinkGetsARealVerdict() = runBlocking<Unit> {
        val active = AtomicInteger(0)
        val peak = AtomicInteger(0)
        val verified = ConcurrentHashMap.newKeySet<String>()
        val queue = SiteVerifyQueue(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            cap = 48,
        ) { url ->
            val now = active.incrementAndGet()
            peak.updateAndGet { current -> maxOf(current, now) }
            try {
                delay(15)
                verified += url
                SiteReport(url, url, Extractor.coalesceHost(url), SiteLabel.LEGIT, emptyList(), listOf(url), "checked")
            } finally {
                active.decrementAndGet()
            }
        }
        val done = ConcurrentHashMap<String, SiteReport>()
        repeat(200) { index ->
            val url = "https://host${index % 10}.example/path/$index"
            queue.submit(url) { report -> done[url] = report }
        }
        val deadline = System.currentTimeMillis() + 15_000
        while (done.size < 200 && System.currentTimeMillis() < deadline) delay(20)
        val completed = done.size
        val maxActive = maxOf(peak.get(), queue.peakConcurrent())
        assertThat(maxActive).isAtMost(48)
        assertThat(completed).isEqualTo(200)
        assertThat(verified).hasSize(200)
        assertThat(done.values.all { it.label == SiteLabel.LEGIT }).isTrue()
        val idleDeadline = System.currentTimeMillis() + 2_000
        while (queue.backlogCount() != 0 && System.currentTimeMillis() < idleDeadline) delay(10)
        assertThat(queue.backlogCount()).isEqualTo(0)
        assertThat(queue.activeCount()).isEqualTo(0)
    }
}
