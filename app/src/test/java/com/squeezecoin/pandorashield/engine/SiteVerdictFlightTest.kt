package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SiteVerdictFlightTest {
    @Test
    fun inflightEntryIsRemovedAfterSuccessFailureAndCancellation() = runBlocking<Unit> {
        val ok = SiteVerdictEngine(DelayedCountingLookup(5))
        ok.verify("https://youtube.com/watch")
        assertThat(ok.inflightCount()).isEqualTo(0)

        val failing = SiteVerdictEngine(ThrowingLookup())
        val failed = failing.verify("https://broken.example")
        assertThat(failed.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(failed.gate()).isEqualTo(GateVerdict.HOLD)
        assertThat(failing.inflightCount()).isEqualTo(0)

        val slow = SiteVerdictEngine(HangingLookup())
        val job = launch(Dispatchers.Default) { slow.verify("https://hang.example") }
        delay(40)
        assertThat(slow.inflightCount()).isEqualTo(1)
        slow.cancelInflight()
        job.cancel()
        runCatching { job.join() }
        delay(40)
        assertThat(slow.inflightCount()).isEqualTo(0)
    }

    @Test
    fun timeoutDoesNotPoisonALaterRetry() = runBlocking<Unit> {
        val lookup = FlakyThenOkLookup()
        val engine = SiteVerdictEngine(
            lookup,
            dnsTimeoutMs = 40,
            redirectTimeoutMs = 40,
            rdapTimeoutMs = 40,
            tlsTimeoutMs = 40,
        )
        val first = engine.verify("https://retry.example")
        assertThat(first.label).isEqualTo(SiteLabel.SUSPICIOUS)
        assertThat(first.gate()).isEqualTo(GateVerdict.HOLD)
        assertThat(engine.cached("retry.example")).isNull()
        lookup.healthy = true
        val second = engine.verify("https://retry.example")
        assertThat(second.label).isEqualTo(SiteLabel.NO_RED_FLAGS)
        assertThat(second.why).contains("No red flags found")
        assertThat(engine.inflightCount()).isEqualTo(0)
    }

    @Test
    fun cancellationExceptionIsRethrown() = runBlocking<Unit> {
        val engine = SiteVerdictEngine(CancellingLookup())
        var thrown: Throwable? = null
        try {
            engine.verify("https://cancel.example")
        } catch (error: CancellationException) {
            thrown = error
        }
        assertThat(thrown).isInstanceOf(CancellationException::class.java)
        assertThat(engine.inflightCount()).isEqualTo(0)
        assertThat(engine.cached("cancel.example")).isNull()
    }
}

private class ThrowingLookup : SiteLookup {
    override suspend fun dns(host: String): DnsAnswer = error("dns down")
    override suspend fun redirects(url: String) = RedirectAnswer(emptyList(), url, true, "down")
    override suspend fun rdap(host: String) = RdapAnswer(null, null, true, "down")
    override suspend fun tls(host: String) = TlsAnswer(null, null, true, "down")
    override suspend fun lists(host: String) = ListAnswer(null, false, "list unavailable")
    override suspend fun safeBrowsing(url: String, apiKey: String?) = SafeBrowsingAnswer(false, "down")
}

private class HangingLookup : SiteLookup {
    override suspend fun dns(host: String): DnsAnswer {
        delay(5_000)
        return DnsAnswer(true, false, "late")
    }
    override suspend fun redirects(url: String): RedirectAnswer {
        delay(5_000)
        return RedirectAnswer(listOf(url), url, false, url)
    }
    override suspend fun rdap(host: String): RdapAnswer {
        delay(5_000)
        return RdapAnswer(400, "R", false, "old")
    }
    override suspend fun tls(host: String): TlsAnswer {
        delay(5_000)
        return TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400, firstSeenDays = 400)
    }
    override suspend fun lists(host: String) = ListAnswer(null, true, "no list hit")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}

private class FlakyThenOkLookup : SiteLookup {
    var healthy = false
    override suspend fun dns(host: String): DnsAnswer {
        if (!healthy) delay(400)
        return DnsAnswer(true, false, "resolved")
    }
    override suspend fun redirects(url: String): RedirectAnswer {
        if (!healthy) delay(400)
        return RedirectAnswer(listOf(url), url, false, url)
    }
    override suspend fun rdap(host: String): RdapAnswer {
        if (!healthy) delay(400)
        return RdapAnswer(800, "R", false, "registered 800 days ago")
    }
    override suspend fun tls(host: String): TlsAnswer {
        if (!healthy) delay(400)
        return TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400, firstSeenDays = 400)
    }
    override suspend fun lists(host: String) = ListAnswer(null, true, "no list hit")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}

private class CancellingLookup : SiteLookup {
    val calls = AtomicInteger()
    override suspend fun dns(host: String): DnsAnswer {
        calls.incrementAndGet()
        throw CancellationException("caller cancelled")
    }
    override suspend fun redirects(url: String) = RedirectAnswer(listOf(url), url, false, url)
    override suspend fun rdap(host: String) = RdapAnswer(400, "R", false, "old")
    override suspend fun tls(host: String) = TlsAnswer("CA", "2020", false, "cert", certAgeDays = 400, firstSeenDays = 400)
    override suspend fun lists(host: String) = ListAnswer(null, true, "no list hit")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}
