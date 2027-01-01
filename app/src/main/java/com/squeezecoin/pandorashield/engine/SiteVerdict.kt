package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap

enum class SiteLabel { LEGIT, SUSPICIOUS, SCAM_BLOCKED, NOT_VERIFIED }

data class SiteCheck(
    val name: String,
    val passed: Boolean,
    val detail: String,
)

data class DnsAnswer(val resolved: Boolean, val nxdomain: Boolean, val detail: String, val failed: Boolean = false)
data class RedirectAnswer(val chain: List<String>, val finalUrl: String, val failed: Boolean, val detail: String)
data class RdapAnswer(val ageDays: Int?, val registrar: String?, val failed: Boolean, val detail: String)
data class TlsAnswer(val issuer: String?, val issued: String?, val failed: Boolean, val detail: String)
data class ListAnswer(val hit: String?, val checked: Boolean, val detail: String)
data class SafeBrowsingAnswer(val hit: Boolean, val detail: String, val skipped: Boolean = false)

data class SiteReport(
    val url: String,
    val finalUrl: String,
    val host: String,
    val label: SiteLabel,
    val checks: List<SiteCheck>,
    val chain: List<String>,
) {
    fun gate(): GateVerdict = when (label) {
        SiteLabel.SCAM_BLOCKED -> GateVerdict.BLOCK
        SiteLabel.SUSPICIOUS -> GateVerdict.HOLD
        SiteLabel.LEGIT -> GateVerdict.PASS
        SiteLabel.NOT_VERIFIED -> GateVerdict.INCOMPLETE
    }

    fun headline(): String = when (label) {
        SiteLabel.LEGIT -> "Legit"
        SiteLabel.SUSPICIOUS -> "Suspicious"
        SiteLabel.SCAM_BLOCKED -> "Scam-Blocked"
        SiteLabel.NOT_VERIFIED -> "Not verified yet"
    }

    fun receiptText(): String = buildString {
        append(headline())
        append(" · final ")
        append(finalUrl)
        checks.forEach { check ->
            append(" · ")
            append(check.name)
            append(": ")
            append(check.detail)
        }
    }
}

interface SiteLookup {
    suspend fun dns(host: String): DnsAnswer
    suspend fun redirects(url: String): RedirectAnswer
    suspend fun rdap(host: String): RdapAnswer
    suspend fun tls(host: String): TlsAnswer
    suspend fun lists(host: String): ListAnswer
    suspend fun safeBrowsing(url: String, apiKey: String?): SafeBrowsingAnswer
}

/**
 * Live site checks. Text patterns only extract the link; the verdict comes from these lookups.
 */
class SiteVerdictEngine(
    private val lookup: SiteLookup,
    private val safeBrowsingKey: () -> String? = { null },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val dnsTimeoutMs: Long = 2_000,
    private val redirectTimeoutMs: Long = 3_000,
    private val rdapTimeoutMs: Long = 3_000,
    private val tlsTimeoutMs: Long = 3_000,
    private val verdictTimeoutMs: Long = 8_000,
) {
    private val cache = ConcurrentHashMap<String, Pair<Long, SiteReport>>()
    private val slots = Semaphore(3)
    @Volatile var networkCalls: Int = 0
        private set

    fun cached(host: String): SiteReport? {
        val hit = cache[Extractor.normalizeHost(host)] ?: return null
        if (nowMs() - hit.first >= CACHE_MS) return null
        return hit.second
    }

    suspend fun verify(url: String): SiteReport {
        val host = Extractor.hostOf(url) ?: url.lowercase()
        val cached = cache[host]
        if (cached != null && nowMs() - cached.first < CACHE_MS) return cached.second
        val report = slots.withPermit {
            try {
                withTimeout(verdictTimeoutMs) { judge(url, host) }
            } catch (error: Exception) {
                android.util.Log.i("PandoraLink", "verify failed host=$host ${error.javaClass.simpleName}: ${error.message}")
                unverified(url, host, "Not verified yet")
            }
        }
        if (report.label != SiteLabel.NOT_VERIFIED) cache[host] = nowMs() to report
        return report
    }

    private suspend fun judge(startUrl: String, startHost: String): SiteReport {
        val checks = mutableListOf<SiteCheck>()
        networkCalls += 1
        val redirects = timed(redirectTimeoutMs) { lookup.redirects(startUrl) }
            ?: RedirectAnswer(emptyList(), startUrl, true, "redirect timeout")
        checks += SiteCheck("redirects", !redirects.failed, redirects.detail)
        val finalUrl = redirects.finalUrl.ifBlank { startUrl }
        val host = Extractor.hostOf(finalUrl) ?: startHost
        val dns = timed(dnsTimeoutMs) { lookup.dns(host) }
            ?: DnsAnswer(false, false, "DNS timeout", failed = true)
        checks += SiteCheck("DNS", dns.resolved && !dns.nxdomain, dns.detail)
        val rdap = timed(rdapTimeoutMs) { lookup.rdap(host) }
            ?: RdapAnswer(null, null, true, "RDAP timeout")
        checks += SiteCheck("domain age", !rdap.failed && rdap.ageDays != null, rdap.detail)
        val tls = timed(tlsTimeoutMs) { lookup.tls(host) }
            ?: TlsAnswer(null, null, true, "TLS timeout")
        checks += SiteCheck("cert", !tls.failed, tls.detail)
        val lists = lookup.lists(host)
        checks += SiteCheck("lists", lists.checked && lists.hit == null, lists.detail)
        val key = safeBrowsingKey()?.takeIf { it.isNotBlank() }
        val safe = timed(tlsTimeoutMs) { lookup.safeBrowsing(finalUrl, key) }
            ?: SafeBrowsingAnswer(false, "Safe Browsing timeout")
        checks += SiteCheck("Safe Browsing", safe.skipped || !safe.hit, safe.detail)

        val requiredFailed = dns.failed || redirects.failed || rdap.failed || !lists.checked
        val allowlisted = SiteAllowlist.matches(host)
        val lookalike = SiteAllowlist.lookalike(host)
        val young = rdap.ageDays != null && rdap.ageDays < 30
        val veryYoung = rdap.ageDays != null && rdap.ageDays < 7
        val aged = rdap.ageDays != null && rdap.ageDays > 365
        val badRedirect = redirects.failed || redirects.chain.size > 5
        val listHit = lists.hit != null || safe.hit

        val label = when {
            requiredFailed && !allowlisted -> SiteLabel.NOT_VERIFIED
            listHit -> SiteLabel.SCAM_BLOCKED
            lookalike && young -> SiteLabel.SCAM_BLOCKED
            veryYoung -> SiteLabel.SUSPICIOUS
            young || lookalike || badRedirect || dns.nxdomain || !dns.resolved -> SiteLabel.SUSPICIOUS
            allowlisted && lists.checked && lists.hit == null -> SiteLabel.LEGIT
            aged && lists.checked && lists.hit == null && dns.resolved && !dns.nxdomain && !redirects.failed -> SiteLabel.LEGIT
            else -> SiteLabel.NOT_VERIFIED
        }
        if (label == SiteLabel.NOT_VERIFIED) {
            android.util.Log.i("PandoraLink", "not verified host=$host")
        }
        return SiteReport(startUrl, finalUrl, host, label, checks, redirects.chain.ifEmpty { listOf(startUrl) })
    }

    private suspend fun <T> timed(timeoutMs: Long, block: suspend () -> T): T? =
        try {
            withTimeout(timeoutMs) { block() }
        } catch (_: Exception) {
            null
        }

    private fun unverified(url: String, host: String, detail: String) = SiteReport(
        url = url,
        finalUrl = url,
        host = host,
        label = SiteLabel.NOT_VERIFIED,
        checks = listOf(SiteCheck("lookup", false, detail)),
        chain = listOf(url),
    )

    companion object {
        const val CACHE_MS = 24 * 60 * 60 * 1000L
    }
}

object SiteAllowlist {
    val HOSTS = setOf(
        "squeezecoinhq.com",
        "pandora.squeezecoinhq.com",
        "derby.squeezecoinhq.com",
        "google.com",
        "t.me",
        "discord.com",
        "solana.com",
        "jup.ag",
        "meteora.ag",
        "phantom.app",
        "solflare.com",
        "coinbase.com",
    )

    fun matches(host: String): Boolean {
        val h = Extractor.normalizeHost(host)
        return HOSTS.any { h == it || (it != "t.me" && h.endsWith(".$it")) }
    }

    fun lookalike(host: String): Boolean {
        val h = Extractor.normalizeHost(host)
        if (matches(h)) return false
        val label = h.substringBefore('.')
        return (HOSTS + DomainMatcher.BRANDS).any { brand ->
            val target = brand.substringBefore('.')
            label != target && DomainMatcher.levenshtein(label, target) in 1..2 && label.length >= 4
        }
    }
}
