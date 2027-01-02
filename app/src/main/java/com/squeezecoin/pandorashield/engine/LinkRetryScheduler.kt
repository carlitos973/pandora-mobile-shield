package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * One pending retry loop per verdict key. Redirectors key on the full URL.
 * The delay function is injectable so tests can drive the real backoff schedule.
 */
class LinkRetryScheduler(
    private val scope: CoroutineScope,
    private val verify: suspend (String) -> SiteReport,
    private val needsRetry: (SiteReport) -> Boolean,
    private val waitsMs: List<Long> = listOf(0L, 30_000L, 120_000L, 600_000L),
    private val jitterMs: () -> Long = { (0..1500).random().toLong() },
    private val pause: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    private val beforeAttempt: suspend () -> Unit = {},
) {
    fun schedule(url: String, onDone: suspend (SiteReport) -> Unit) {
        if (!RetryDedupe.tryStart(url)) return
        scope.launch {
            try {
                runLoop(url, onDone)
            } finally {
                RetryDedupe.finish(url)
            }
        }
    }

    suspend fun runLoop(url: String, onDone: suspend (SiteReport) -> Unit) {
        val host = Extractor.coalesceHost(url).ifBlank { url }
        val retryUrl = Extractor.verdictKey(url).ifBlank { url }
        waitsMs.forEachIndexed { index, wait ->
            if (wait > 0L) pause(wait + jitterMs())
            beforeAttempt()
            PandoraLog.i("PandoraLink", "retry host=$host url=$retryUrl attempt=${index + 1}")
            val retry = try {
                verify(url)
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                null
            } ?: run {
                PandoraLog.i("PandoraLink", "retry host=$host url=$retryUrl attempt=${index + 1} outcome=failed")
                return@forEachIndexed
            }
            onDone(retry)
            PandoraLog.i(
                "PandoraLink",
                "retry host=$host url=$retryUrl attempt=${index + 1} outcome=${retry.headline()} why=${retry.why}",
            )
            if (!needsRetry(retry)) return
        }
    }
}
