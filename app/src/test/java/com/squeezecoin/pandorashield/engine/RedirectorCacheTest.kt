package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.data.ReceiptEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.runBlocking
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RedirectorCacheTest {
    @Test
    fun laterShortLinksDoNotReuseAnEarlierDestinationOrReceipt() = runBlocking<Unit> {
        val lookup = PerUrlRedirectLookup(
            destinations = mapOf(
                "https://t.co/AAA" to "https://un.org/en",
                "https://t.co/CCC" to "https://drainer.example/claim",
            ),
            blocked = setOf("drainer.example"),
        )
        val engine = SiteVerdictEngine(lookup)
        val clean = engine.verify("https://t.co/AAA")
        val dead = engine.verify("https://t.co/BBB")
        val drainer = engine.verify("https://t.co/CCC")

        assertThat(clean.host).isEqualTo("un.org")
        assertThat(clean.finalUrl).contains("un.org")

        assertThat(dead.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(dead.headline()).isEqualTo("Suspicious")
        assertThat(dead.gate()).isEqualTo(GateVerdict.HOLD)
        assertThat(dead.why).contains("destination not resolved")
        assertThat(dead.finalUrl).isEqualTo("https://t.co/BBB")
        assertThat(dead.host).isEqualTo("t.co")
        assertThat(dead.chain).containsExactly("https://t.co/BBB")
        assertThat(dead.why).doesNotContain("un.org")
        assertThat(dead.receiptText()).doesNotContain("un.org")

        assertThat(drainer.label).isEqualTo(SiteLabel.SCAM_BLOCKED)
        assertThat(drainer.host).isEqualTo("drainer.example")
        assertThat(drainer.finalUrl).contains("drainer.example")
        assertThat(drainer.why).contains("scam-list hit")
        assertThat(drainer.why).doesNotContain("un.org")

        val deadReceipt = storedReceipt(dead, "https://t.co/BBB")
        val scamReceipt = storedReceipt(drainer, "https://t.co/CCC")
        assertThat(deadReceipt.subject).isEqualTo("https://t.co/BBB")
        assertThat(deadReceipt.reason).contains("destination not resolved")
        assertThat(deadReceipt.reason).contains("final https://t.co/BBB")
        assertThat(deadReceipt.reason).doesNotContain("un.org")
        assertThat(deadReceipt.headline).isEqualTo("Suspicious")
        assertThat(scamReceipt.reason).contains("final https://drainer.example/claim")
        assertThat(scamReceipt.reason).contains("drainer.example")
        assertThat(scamReceipt.reason).doesNotContain("un.org")
        assertThat(scamReceipt.headline).isEqualTo("Scam-Blocked")

        val copy = PerUrlRedirectLookup(destinations = mapOf("https://t.co/DDD" to "https://oginstagram.com/login"))
        val copycat = SiteVerdictEngine(copy).verify("https://t.co/DDD")
        assertThat(copycat.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(copycat.why).contains("Copycat of instagram.com")
        assertThat(storedReceipt(copycat, "https://t.co/DDD").reason).contains("Copycat of instagram.com")
    }

    @Test
    fun borrowedDestinationReceiptsAreQueuedForRecheckOnUpgrade() {
        val poisoned = receipt(
            "dead-tco",
            "https://t.co/zzqq99xxyy0",
            "No red flags found",
            "WHY: No red flags found · final https://www.un.org/en · redirects: https://t.co/KKhPPtXGqQ -> https://www.un.org/en · redirector: destination un.org",
            "CLEAR",
        )
        val honest = receipt(
            "clean-tco",
            "https://t.co/KKhPPtXGqQ",
            "No red flags found",
            "WHY: No red flags found · destination judged · final https://www.un.org/en · redirects: https://t.co/KKhPPtXGqQ -> https://www.un.org/en",
            "CLEAR",
        )
        assertThat(LinkReceiptRepair.poisonedRedirector(poisoned)).isTrue()
        assertThat(LinkReceiptRepair.poisonedRedirector(honest)).isFalse()
        assertThat(LinkReceiptRepair.pending(listOf(poisoned, honest)).map { it.receiptId }).containsExactly("dead-tco")
    }

    @Test
    fun forcedRetryUsesRealBackoffAndSingleFlightDedupe() = runTest {
        PandoraLog.clear()
        RetryDedupe.clear()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val lookup = TimeoutThenResolveLookup()
        val engine = SiteVerdictEngine(lookup, redirectTimeoutMs = 40, verdictTimeoutMs = 200)
        val pauses = mutableListOf<Long>()
        val scheduler = LinkRetryScheduler(
            scope = kotlinx.coroutines.CoroutineScope(dispatcher),
            verify = { url -> engine.verify(url) },
            needsRetry = { report ->
                report.label == SiteLabel.NOT_VERIFIED || report.why.contains("destination not resolved")
            },
            jitterMs = { 0L },
            pause = { wait ->
                pauses += wait
                delay(wait)
            },
        )
        val done = mutableListOf<SiteReport>()
        scheduler.schedule("https://t.co/BBB") { done += it }
        scheduler.schedule("https://t.co/BBB") { done += it }
        awaitUntil { PandoraLog.snapshot().any { line -> line.contains("attempt=1") } && done.isNotEmpty() }
        assertThat(PandoraLog.snapshot().count { it.contains("retry host=t.co url=https://t.co/BBB attempt=1") && !it.contains("outcome=") }).isEqualTo(1)
        assertThat(done).isNotEmpty()
        assertThat(done.first().why).contains("destination not resolved")
        assertThat(done.first().finalUrl).isEqualTo("https://t.co/BBB")

        lookup.resolved = true
        advanceTimeBy(30_000)
        awaitUntil { done.any { it.host == "un.org" } }
        assertThat(pauses).contains(30_000L)
        assertThat(PandoraLog.snapshot().any { it.contains("retry host=t.co url=https://t.co/BBB attempt=2") }).isTrue()
        assertThat(done.last().host).isEqualTo("un.org")
        assertThat(done.last().why).doesNotContain("destination not resolved")
        val repaired = storedReceipt(done.last(), "https://t.co/BBB")
        assertThat(repaired.reason).contains("final https://un.org/en")
        assertThat(repaired.reason).doesNotContain("destination not resolved")
        RetryDedupe.clear()
    }

    private suspend fun kotlinx.coroutines.test.TestScope.awaitUntil(done: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            runCurrent()
            if (done()) return
            Thread.sleep(20)
        }
        error("retry did not finish")
    }

    private fun storedReceipt(report: SiteReport, url: String): ReceiptEntity {
        val link = LinkReceiptRepair.foundLink(url)
        val reason = "WHY: ${report.why} · ${report.receiptText()}"
        return receipt("r-$url", link.url, report.headline(), reason, report.gate().name)
    }

    private fun receipt(id: String, subject: String, headline: String, reason: String, gate: String) = ReceiptEntity(
        receiptId = id,
        hash = "h$id",
        kind = "LINK",
        gate = gate,
        pandoraVerdict = gate,
        subject = subject,
        reason = reason,
        headline = headline,
        json = "{}",
        createdAt = 1,
        sourceKind = "NOTIFY_LINK",
        packageName = "com.discord",
    )
}

private class PerUrlRedirectLookup(
    private val destinations: Map<String, String>,
    private val blocked: Set<String> = emptySet(),
) : SiteLookup {
    override suspend fun dns(host: String) = DnsAnswer(true, false, "resolved")
    override suspend fun redirects(url: String): RedirectAnswer {
        val key = Extractor.coalesceUrl(url)
        val dest = destinations[key] ?: destinations[url]
        if (dest == null) return RedirectAnswer(listOf(url), url, true, "redirect failed")
        return RedirectAnswer(listOf(url, dest), dest, false, "$url -> $dest")
    }
    override suspend fun rdap(host: String) = RdapAnswer(800, "R", false, "registered 800 days ago")
    override suspend fun tls(host: String) = TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400)
    override suspend fun lists(host: String) =
        if (host in blocked) ListAnswer(host, true, "listed on $host") else ListAnswer(null, true, "no list hit")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}

private class TimeoutThenResolveLookup : SiteLookup {
    var resolved = false
    override suspend fun dns(host: String) = DnsAnswer(true, false, "resolved")
    override suspend fun redirects(url: String): RedirectAnswer {
        if (!resolved) {
            delay(400)
            return RedirectAnswer(listOf(url), url, true, "redirect timeout")
        }
        val dest = "https://un.org/en"
        return RedirectAnswer(listOf(url, dest), dest, false, "$url -> $dest")
    }
    override suspend fun rdap(host: String) = RdapAnswer(800, "R", false, "registered 800 days ago")
    override suspend fun tls(host: String) = TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400)
    override suspend fun lists(host: String) = ListAnswer(null, true, "no list hit")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}
