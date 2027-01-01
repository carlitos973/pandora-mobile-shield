package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
    val why: String = "",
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
    suspend fun refreshFeeds() {}
    fun feedsReady(): Boolean = true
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
    private val inflight = ConcurrentHashMap<String, Deferred<SiteReport>>()
    private val flightScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(3)
    @Volatile var networkCalls: Int = 0
        private set

    fun inflightCount(): Int = inflight.size

    fun cancelInflight() {
        inflight.values.forEach { it.cancel() }
    }

    fun cached(host: String): SiteReport? {
        val hit = cache[Extractor.coalesceHost(host)] ?: return null
        if (nowMs() - hit.first >= CACHE_MS) return null
        return hit.second
    }

    suspend fun verify(url: String): SiteReport {
        val host = Extractor.coalesceHost(url)
        val cached = cache[host]
        if (cached != null && nowMs() - cached.first < CACHE_MS) return cached.second.copy(url = url)

        val copycat = SiteAllowlist.lookalikeOf(host)
        if (copycat != null && !lookup.feedsReady()) {
            val report = copycatReport(url, host, copycat, listed = null)
            android.util.Log.i("PandoraLink", "verdict host=$host result=${report.headline()} reason=${report.why}")
            return report
        }

        val deferred = inflight.computeIfAbsent(host) {
            flightScope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                try {
                    val report = slots.withPermit {
                        try {
                            judge(url, host)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Exception) {
                            android.util.Log.i("PandoraLink", "verify failed host=$host ${error.javaClass.simpleName}: ${error.message}")
                            unverified(url, host, "Not verified yet")
                        }
                    }
                    if (report.label != SiteLabel.NOT_VERIFIED) cache[host] = nowMs() to report
                    report
                } finally {
                    inflight.remove(host)
                }
            }
        }
        deferred.start()
        val report = try {
            deferred.await()
        } catch (cancel: CancellationException) {
            throw cancel
        }
        android.util.Log.i("PandoraLink", "verdict host=$host result=${report.headline()} reason=${report.why}")
        return report.copy(url = url)
    }

    private suspend fun judge(startUrl: String, startHost: String): SiteReport = coroutineScope {
        networkCalls += 1
        val copycat = SiteAllowlist.lookalikeOf(startHost)
        val redirectDeferred = async { timed("redirects", startHost, redirectTimeoutMs) { lookup.redirects(startUrl) } }
        val dnsDeferred = async { timed("DNS", startHost, dnsTimeoutMs) { lookup.dns(startHost) } }
        val rdapDeferred = async { timed("RDAP", startHost, rdapTimeoutMs) { lookup.rdap(startHost) } }
        val tlsDeferred = async { timed("TLS", startHost, tlsTimeoutMs) { lookup.tls(startHost) } }
        val listDeferred = async { timed("lists", startHost, 500) { lookup.lists(startHost) } }
        val redirects = redirectDeferred.await() ?: RedirectAnswer(emptyList(), startUrl, true, "redirect timeout")
        val finalUrl = redirects.finalUrl.ifBlank { startUrl }
        val host = Extractor.coalesceHost(finalUrl).ifBlank { startHost }
        val dns = dnsDeferred.await() ?: DnsAnswer(false, false, "DNS timeout", failed = true)
        val rdap = rdapDeferred.await() ?: RdapAnswer(null, null, true, "RDAP timeout")
        val tls = tlsDeferred.await() ?: TlsAnswer(null, null, true, "TLS timeout")
        val lists = listDeferred.await() ?: ListAnswer(null, false, "feeds loading")
        val key = safeBrowsingKey()?.takeIf { it.isNotBlank() }
        val safe = timed("Safe Browsing", host, tlsTimeoutMs) { lookup.safeBrowsing(finalUrl, key) }
            ?: SafeBrowsingAnswer(false, "Safe Browsing timeout")
        val lookalikeOf = copycat ?: SiteAllowlist.lookalikeOf(host)
        val shortener = isShortenerLink(startUrl)
        val telegramLogin = isTelegramLogin(startUrl)
        val checks = mutableListOf(
            SiteCheck("redirects", !redirects.failed, redirects.detail),
            SiteCheck("DNS", dns.resolved && !dns.nxdomain, dns.detail),
            SiteCheck("domain age", !rdap.failed && rdap.ageDays != null, rdap.detail),
            SiteCheck("cert", !tls.failed, tls.detail),
            SiteCheck("lists", lists.checked && lists.hit == null, lists.detail),
            SiteCheck("Safe Browsing", safe.skipped || !safe.hit, safe.detail),
            SiteCheck("lookalike", lookalikeOf == null, lookalikeOf?.let { "Copycat of $it" } ?: "no lookalike"),
        )
        if (shortener) checks += SiteCheck("shortener", false, "shortened/redirect link")
        val networkAllFailed = dns.failed && redirects.failed && rdap.failed && tls.failed
        val allowlisted = SiteAllowlist.matches(host) && !(shortener && host == startHost && !telegramLogin)
        val young = rdap.ageDays != null && rdap.ageDays < 30
        val aged = rdap.ageDays != null && rdap.ageDays > 365
        val badRedirect = redirects.chain.size > 5
        val listHit = lists.hit != null || safe.hit
        val label = when {
            listHit -> SiteLabel.SCAM_BLOCKED
            lookalikeOf != null && young -> SiteLabel.SCAM_BLOCKED
            lookalikeOf != null || young || badRedirect || dns.nxdomain -> SiteLabel.SUSPICIOUS
            networkAllFailed && lookalikeOf == null -> SiteLabel.NOT_VERIFIED
            !lists.checked && lookalikeOf == null -> SiteLabel.NOT_VERIFIED
            telegramLogin && lists.hit == null -> SiteLabel.LEGIT
            allowlisted && lists.hit == null -> SiteLabel.LEGIT
            aged && lists.hit == null && dns.resolved && !dns.nxdomain && !redirects.failed -> SiteLabel.LEGIT
            !networkAllFailed -> SiteLabel.SUSPICIOUS
            else -> SiteLabel.NOT_VERIFIED
        }
        val why = whyLine(label, rdap, lists, dns, tls, lookalikeOf, allowlisted, shortener, telegramLogin)
        SiteReport(startUrl, finalUrl, host, label, checks, redirects.chain.ifEmpty { listOf(startUrl) }, why)
    }

    private fun copycatReport(url: String, host: String, copycat: String, listed: String?): SiteReport {
        val blocked = listed != null
        val label = if (blocked) SiteLabel.SCAM_BLOCKED else SiteLabel.SUSPICIOUS
        val why = buildString {
            append("Copycat of ").append(copycat)
            if (listed != null) append(" · scam-list hit ").append(listed)
            else append(" · offline lookalike check")
        }
        return SiteReport(
            url = url,
            finalUrl = url,
            host = host,
            label = label,
            checks = listOf(
                SiteCheck("lookalike", false, "Copycat of $copycat"),
                SiteCheck("lists", listed == null, listed?.let { "listed on $it" } ?: "offline lookalike check"),
            ),
            chain = listOf(url),
            why = why,
        )
    }

    private fun whyLine(
        label: SiteLabel,
        rdap: RdapAnswer,
        lists: ListAnswer,
        dns: DnsAnswer,
        tls: TlsAnswer,
        lookalikeOf: String?,
        allowlisted: Boolean,
        shortener: Boolean,
        telegramLogin: Boolean,
    ): String {
        val parts = mutableListOf<String>()
        if (allowlisted && label == SiteLabel.LEGIT) parts += "Allowlisted (Pandora safe list)"
        if (telegramLogin) parts += "Official Telegram login URL"
        if (shortener) parts += "shortened/redirect link"
        if (lookalikeOf != null) parts += "Copycat of $lookalikeOf"
        rdap.ageDays?.let { days ->
            parts += if (days >= 365) "Domain ${days / 365} yrs old" else "registered $days days ago"
        }
        if (lists.hit != null) parts += "scam-list hit ${lists.hit}"
        else if (lists.checked) parts += "no scam-list hits"
        else parts += lists.detail
        if (dns.resolved) parts += "DNS ok" else parts += dns.detail
        if (tls.issuer != null) parts += "cert OK"
        if (label == SiteLabel.NOT_VERIFIED) parts += "Not verified yet · retry queued"
        if (parts.isEmpty()) parts += label.name
        return parts.joinToString(" · ")
    }

    private suspend fun <T> timed(check: String, host: String, timeoutMs: Long, block: suspend () -> T): T? {
        val started = nowMs()
        return try {
            val value = withTimeout(timeoutMs) { block() }
            android.util.Log.i("PandoraLink", "check host=$host check=$check result=ok ms=${nowMs() - started}")
            value
        } catch (timeout: TimeoutCancellationException) {
            android.util.Log.i("PandoraLink", "check host=$host check=$check result=TimeoutCancellationException ms=${nowMs() - started}")
            null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            android.util.Log.i("PandoraLink", "check host=$host check=$check result=${error.javaClass.simpleName} ms=${nowMs() - started}")
            null
        }
    }

    private fun isShortenerLink(url: String): Boolean {
        val host = Extractor.coalesceHost(url)
        val path = url.substringAfter(host, "").substringBefore('?').trim('/')
        val short = host in setOf("bit.ly", "t.co", "t.me", "telegram.me", "tinyurl.com", "goo.gl", "youtu.be")
        return short && path.isNotEmpty()
    }

    private fun isTelegramLogin(url: String): Boolean {
        val host = Extractor.coalesceHost(url)
        if (host != "t.me" && host != "telegram.me") return false
        val path = url.substringAfter(host, "").substringBefore('?').trimStart('/')
        return path.startsWith("login")
    }

    private fun unverified(url: String, host: String, detail: String) = SiteReport(
        url = url,
        finalUrl = url,
        host = host,
        label = SiteLabel.NOT_VERIFIED,
        checks = listOf(SiteCheck("lookup", false, detail)),
        chain = listOf(url),
        why = "Not verified yet · retry queued",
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
        "discord.gg",
        "solana.com",
        "jup.ag",
        "meteora.ag",
        "phantom.app",
        "solflare.com",
        "coinbase.com",
        "instagram.com",
        "youtube.com",
        "youtu.be",
        "x.com",
        "twitter.com",
        "tiktok.com",
        "facebook.com",
    )

    fun matches(host: String): Boolean {
        val h = Extractor.normalizeHost(host)
        return HOSTS.any { h == it || (it != "t.me" && h.endsWith(".$it")) }
    }

    fun lookalike(host: String): Boolean = lookalikeOf(host) != null

    fun lookalikeOf(host: String): String? {
        val h = Extractor.normalizeHost(host)
        if (matches(h)) return null
        val label = h.substringBefore('.')
        return (HOSTS + DomainMatcher.BRANDS).firstOrNull { brand ->
            val target = brand.substringBefore('.')
            if (label == target || target.length < 4) return@firstOrNull false
            DomainMatcher.levenshtein(label, target) == 1 || (label.contains(target) && label != target)
        }
    }
}
