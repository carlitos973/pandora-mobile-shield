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

enum class SiteLabel { LEGIT, NO_RED_FLAGS, SUSPICIOUS, SCAM_BLOCKED, NOT_VERIFIED }

data class SiteCheck(
    val name: String,
    val passed: Boolean,
    val detail: String,
)

data class DnsAnswer(val resolved: Boolean, val nxdomain: Boolean, val detail: String, val failed: Boolean = false)
data class RedirectAnswer(val chain: List<String>, val finalUrl: String, val failed: Boolean, val detail: String)
data class RdapAnswer(val ageDays: Int?, val registrar: String?, val failed: Boolean, val detail: String)
data class TlsAnswer(
    val issuer: String?,
    val issued: String?,
    val failed: Boolean,
    val detail: String,
    val certAgeDays: Int? = null,
    val firstSeenDays: Int? = null,
)
data class ListAnswer(val hit: String?, val checked: Boolean, val detail: String)
data class SafeBrowsingAnswer(
    val hit: Boolean,
    val detail: String,
    val skipped: Boolean = false,
    val failed: Boolean = false,
)

data class SiteReport(
    val url: String,
    val finalUrl: String,
    val host: String,
    val label: SiteLabel,
    val checks: List<SiteCheck>,
    val chain: List<String>,
    val why: String = "",
    val rulesetVersion: String = SiteVerdictEngine.RULESET_VERSION,
    val listVersion: String = "none",
) {
    fun gate(): GateVerdict = when (label) {
        SiteLabel.SCAM_BLOCKED -> GateVerdict.BLOCK
        SiteLabel.SUSPICIOUS -> GateVerdict.HOLD
        SiteLabel.LEGIT -> GateVerdict.PASS
        SiteLabel.NO_RED_FLAGS -> GateVerdict.CLEAR
        SiteLabel.NOT_VERIFIED -> GateVerdict.INCOMPLETE
    }

    fun headline(): String = when (label) {
        SiteLabel.LEGIT -> "Legit"
        SiteLabel.NO_RED_FLAGS -> "No red flags found"
        SiteLabel.SUSPICIOUS -> "Suspicious"
        SiteLabel.SCAM_BLOCKED -> "Scam-Blocked"
        SiteLabel.NOT_VERIFIED -> "Not verified yet"
    }

    fun receiptText(): String = buildString {
        append(headline())
        append(" · final ")
        append(finalUrl)
        checks.sortedBy { if (it.name == "lookalike") 0 else 1 }.forEach { check ->
            append(" · ")
            append(check.name)
            append(": ")
            append(check.detail)
            append(if (check.passed) " [pass]" else " [flag]")
        }
        append(" · ruleset ")
        append(rulesetVersion)
        append(" · lists ")
        append(listVersion)
    }
}

interface SiteLookup {
    suspend fun dns(host: String): DnsAnswer
    suspend fun redirects(url: String): RedirectAnswer
    suspend fun rdap(host: String): RdapAnswer
    suspend fun tls(host: String): TlsAnswer
    suspend fun lists(host: String): ListAnswer
    suspend fun safeBrowsing(url: String, apiKey: String?): SafeBrowsingAnswer
    suspend fun page(url: String): PageAnswer = PageAnswer("", "", false, "page read")
    fun listVersion(): String = "test"
    suspend fun refreshFeeds() {}
    fun feedsReady(): Boolean = true
    suspend fun awaitFeedReady() {}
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
    private val rdapTimeoutMs: Long = 6_000,
    private val tlsTimeoutMs: Long = 3_000,
    private val verdictTimeoutMs: Long = 14_000,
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

    fun dropLoadingCache() {
        cache.entries.removeIf { entry ->
            entry.value.second.why.contains("feeds loading") ||
                entry.value.second.label == SiteLabel.NOT_VERIFIED ||
                entry.value.second.why.contains("retry queued")
        }
    }

    fun cached(host: String): SiteReport? {
        val key = if (host.contains("://") || host.contains('/')) Extractor.verdictKey(host) else Extractor.coalesceHost(host)
        if (Extractor.isRedirectorHost(Extractor.coalesceHost(host)) && !host.contains('/')) return null
        val hit = cache[key] ?: cache.entries.firstOrNull { Extractor.coalesceHost(it.value.second.url) == Extractor.coalesceHost(host) }?.value ?: return null
        val ttl = if (Extractor.isRedirectorHost(Extractor.coalesceHost(host))) SHORTENER_CACHE_MS else CACHE_MS
        if (nowMs() - hit.first >= ttl) return null
        return hit.second
    }

    suspend fun verify(url: String): SiteReport {
        val host = Extractor.coalesceHost(url)
        val key = Extractor.verdictKey(url)
        val ttl = if (Extractor.isRedirectorHost(host)) SHORTENER_CACHE_MS else CACHE_MS
        val cached = cache[key]
        if (cached != null && nowMs() - cached.first < ttl) {
            val sameUrl = Extractor.coalesceUrl(cached.second.url) == Extractor.coalesceUrl(url)
            val clearTtl = cached.second.label == SiteLabel.NO_RED_FLAGS || cached.second.label == SiteLabel.LEGIT
            val clearExpired = clearTtl && nowMs() - cached.first >= CLEAR_CACHE_MS
            val stale = clearExpired || lookup.feedsReady() && (
                cached.second.label == SiteLabel.NOT_VERIFIED ||
                    cached.second.why.contains("feeds loading") ||
                    cached.second.why.contains("retry queued") ||
                    cached.second.why.contains("destination not resolved") ||
                    cached.second.why.contains("lookup failed")
                )
            if (sameUrl && !stale) return cached.second.copy(url = url)
            cache.remove(key)
        }

        val copycat = lookalikeBrand(url, host)
        if (copycat != null && !lookup.feedsReady()) {
            val report = copycatReport(url, host, copycat, listed = null)
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "verdict host=$host result=${report.headline()} reason=${report.why}")
            return report
        }

        val deferred = inflight.computeIfAbsent(key) {
            flightScope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                try {
                    val report = slots.withPermit {
                        try {
                            judge(url, host)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (error: Exception) {
                            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "verify failed host=$host ${error.javaClass.simpleName}: ${error.message}")
                            val brand = lookalikeBrand(url, host)
                            if (brand != null) copycatReport(url, host, brand, listed = null)
                            else unverified(url, host, "HOLD · lookup failed")
                        }
                    }
                    if (report.why.contains("destination not resolved") ||
                        report.label == SiteLabel.NOT_VERIFIED ||
                        report.why.contains("retry queued") ||
                        report.why.contains("lookup failed")
                    ) {
                        cache.remove(key)
                    } else if (!report.why.contains("feeds loading")) {
                        cache[key] = nowMs() to report
                    }
                    report
                } finally {
                    inflight.remove(key)
                }
            }
        }
        deferred.start()
        val report = try {
            deferred.await()
        } catch (cancel: CancellationException) {
            throw cancel
        }
        com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "verdict host=$host result=${report.headline()} reason=${report.why}")
        return report.copy(url = url)
    }

    private suspend fun judge(startUrl: String, startHost: String): SiteReport = coroutineScope {
        networkCalls += 1
        val copycat = lookalikeBrand(startUrl, startHost)
        lookup.awaitFeedReady()
        val partial = PartialChecks()
        try {
            withTimeout(verdictTimeoutMs) {
                coroutineScope {
                    val redirectDeferred = async {
                        timed("redirects", startHost, redirectTimeoutMs) { lookup.redirects(startUrl) }.also { partial.redirects = it }
                    }
                    val dnsDeferred = async {
                        timed("DNS", startHost, dnsTimeoutMs) { lookup.dns(startHost) }.also { partial.dns = it }
                    }
                    val rdapDeferred = async {
                        timed("RDAP", startHost, rdapTimeoutMs) { lookup.rdap(startHost) }.also { partial.rdap = it }
                    }
                    val tlsDeferred = async {
                        timed("TLS", startHost, tlsTimeoutMs) { lookup.tls(startHost) }.also { partial.tls = it }
                    }
                    val listDeferred = async {
                        timed("lists", startHost, 5_000) { lookup.lists(startHost) }.also { partial.lists = it }
                    }
                    redirectDeferred.await()
                    dnsDeferred.await()
                    rdapDeferred.await()
                    tlsDeferred.await()
                    listDeferred.await()
                    val finalUrl = partial.redirects?.finalUrl?.ifBlank { startUrl } ?: startUrl
                    val host = Extractor.coalesceHost(finalUrl).ifBlank { startHost }
                    if (host != startHost) {
                        partial.dns = timed("DNS", host, dnsTimeoutMs) { lookup.dns(host) }.also { partial.dns = it }
                        partial.rdap = timed("RDAP", host, rdapTimeoutMs) { lookup.rdap(host) }.also { partial.rdap = it }
                        partial.tls = timed("TLS", host, tlsTimeoutMs) { lookup.tls(host) }.also { partial.tls = it }
                        partial.lists = timed("lists", host, 5_000) { lookup.lists(host) }.also { partial.lists = it }
                    }
                    val key = safeBrowsingKey()?.takeIf { it.isNotBlank() }
                    partial.safe = timed("Safe Browsing", host, tlsTimeoutMs) { lookup.safeBrowsing(finalUrl, key) }
                    partial.page = timed("page", host, 3_500) { lookup.page(finalUrl) }
                }
            }
        } catch (timeout: TimeoutCancellationException) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "verdict cap host=$startHost ms=$verdictTimeoutMs")
        }
        val redirects = partial.redirects ?: RedirectAnswer(emptyList(), startUrl, true, "redirect timeout")
        val expansionFailed = Extractor.isRedirectorHost(startHost) && (
            redirects.failed || Extractor.coalesceHost(redirects.finalUrl.ifBlank { startUrl }) == startHost
            )
        val finalUrl = if (expansionFailed) startUrl else redirects.finalUrl.ifBlank { startUrl }
        val host = if (expansionFailed) startHost else Extractor.coalesceHost(finalUrl).ifBlank { startHost }
        val dns = partial.dns ?: DnsAnswer(false, false, "DNS timeout", failed = true)
        val rdap = partial.rdap ?: RdapAnswer(null, null, true, "RDAP timeout")
        val tls = partial.tls ?: TlsAnswer(null, null, true, "TLS timeout")
        val lists = partial.lists ?: ListAnswer(null, false, if (lookup.feedsReady()) "list timeout" else "feeds still loading, retry scheduled")
        val safe = partial.safe ?: SafeBrowsingAnswer(false, "Safe Browsing timeout")
        val impersonation = OfficialBrands.impersonation(host) ?: OfficialBrands.impersonation(startHost)
        val lookalikeOf = impersonation ?: copycat ?: lookalikeBrand(finalUrl, host) ?: lookalikeBrand(startUrl, startHost)
        val page = partial.page
        val pageHtml = page?.text.orEmpty()
        val pageFailed = page == null || (page.failed && !page.skipped)
        val walletPage = page != null && !page.failed && !page.skipped && PageClaim.walletDrainPage(pageHtml, host, lookalikeOf)
        val emptyShell = page != null && !page.failed && !page.skipped && page.text.isNotBlank() && page.title.isBlank() && PageClaim.bodyText(pageHtml).length < 40
        val titleHost = page?.title?.let { title ->
            Regex("""(?i)\b([a-z0-9-]+\.(?:com|org|net|io|app))\b""").find(title)?.groupValues?.get(1)?.lowercase()
        }
        val titleMismatch = titleHost != null && host != titleHost && !host.endsWith(".$titleHost") && PublicSuffix.registrableDomain(host) != titleHost
        val titleBrand = page?.title.orEmpty().lowercase()
        val brandInTitle = listOf("pubg", "steam", "paypal", "roblox", "garena").firstOrNull { brand ->
            titleBrand.contains(brand) && !host.contains(brand)
        }
        val officialHost = OfficialBrands.official(host) || SiteAllowlist.matches(host)
        val claimHost = !officialHost && (
            CLAIM_HOST.containsMatchIn(host) || CLAIM_HOST.containsMatchIn(startHost) ||
                PATH_BRAND.containsMatchIn(startUrl) || PATH_BRAND.containsMatchIn(finalUrl)
            )
        val ageUnknown = rdap.failed || rdap.ageDays == null
        val certAgeUnknown = !tls.failed && tls.certAgeDays == null && tls.firstSeenDays == null
        // Certificate issue date is not a warning. Official sites rotate certificates within days.
        // A young first appearance in certificate-transparency logs is the age signal.
        val certYoung = !officialHost && tls.firstSeenDays != null && tls.firstSeenDays < 7
        val suspectedPhish = page != null && PageClaim.suspectedPhishing(pageHtml)
        val allowlisted = SiteAllowlist.matches(host) && (
            startHost == host || SiteAllowlist.matches(startHost) || Extractor.isRedirectorHost(startHost)
            )
        val sharedHost = SharedHosts.matches(host) || SharedHosts.matches(startHost)
        val startTrusted = OfficialBrands.official(startHost) || SiteAllowlist.matches(startHost) || Extractor.isRedirectorHost(startHost)
        val landedOnTrusted = host != startHost && (OfficialBrands.official(host) || SiteAllowlist.matches(host))
        val bounceToTrusted = landedOnTrusted && !startTrusted
        val redirector = isRedirector(startUrl)
        val destinationOpen = redirector && host == startHost
        val telegramLogin = isTelegramLogin(startUrl)
        val punycode = host.contains("xn--") || startHost.contains("xn--")
        val checks = mutableListOf(
            SiteCheck("lookalike", lookalikeOf == null, lookalikeOf?.let { "Copycat of $it" } ?: "no lookalike"),
            SiteCheck("redirects", !redirects.failed, redirects.detail),
            SiteCheck("DNS", dns.resolved && !dns.nxdomain, dns.detail),
            SiteCheck("domain age", !ageUnknown && (rdap.ageDays ?: 0) >= 30, if (ageUnknown) "domain age unknown" else rdap.detail),
            SiteCheck("cert", !tls.failed && !certYoung, tls.detail),
            SiteCheck("impersonation", lookalikeOf == null, lookalikeOf?.let { "impersonates $it" } ?: "no brand impersonation"),
            SiteCheck("page", !walletPage && !pageFailed, when {
                walletPage -> "wallet-connect claim page on a non-official domain"
                pageFailed -> page?.detail ?: "page fetch failed"
                else -> page?.detail ?: "page skipped"
            }),
            SiteCheck("lists", lists.checked && lists.hit == null, lists.detail),
            SiteCheck("Safe Browsing", !safe.failed && (safe.skipped || !safe.hit), safe.detail),
        )
        if (redirector) {
            checks += SiteCheck(
                "redirector",
                !destinationOpen,
                if (destinationOpen) "shortened/redirect link" else "destination $host",
            )
        }
        val networkAllFailed = dns.failed && redirects.failed && rdap.failed && tls.failed
        // allowlisted is computed above from both the start host and the final host
        val young = rdap.ageDays != null && rdap.ageDays < 90
        val veryYoung = rdap.ageDays != null && rdap.ageDays < 7
        val ctUnknown = !officialHost && !tls.failed && tls.firstSeenDays == null && (ageUnknown || young)
        val badRedirect = redirects.chain.size > 5 || redirects.detail.contains("more than 5 redirects")
        val officialEarly = OfficialBrands.official(host) || OfficialBrands.official(startHost)
        val trustedHost = officialEarly || SiteAllowlist.matches(host) || SiteAllowlist.matches(startHost)
        val listHit = (lists.hit != null && !trustedHost) || safe.hit
        val tlsAnomaly = !networkAllFailed && tls.failed && !tls.detail.contains("timeout", ignoreCase = true) && partial.tls != null
        val dnsUnknown = dns.failed && !dns.nxdomain
        val tlsUnknown = partial.tls == null || tls.detail.contains("timeout", ignoreCase = true)
        val official = officialHost
        // A failed age lookup is never treated as clean. Official domains still need a known age.
        val judged = when {
            suspectedPhish || listHit -> SiteLabel.SCAM_BLOCKED
            (walletPage && (lookalikeOf != null || veryYoung || claimHost)) || (lookalikeOf != null && veryYoung) -> SiteLabel.SCAM_BLOCKED
            walletPage && !trustedHost -> SiteLabel.SUSPICIOUS
            lookalikeOf != null && young -> SiteLabel.SCAM_BLOCKED
            lookalikeOf != null && young -> SiteLabel.SCAM_BLOCKED
            lookalikeOf != null && pageFailed -> SiteLabel.SCAM_BLOCKED
            lookalikeOf != null || young || certYoung || claimHost || badRedirect || dns.nxdomain || tlsAnomaly || punycode || sharedHost || bounceToTrusted || titleMismatch || brandInTitle != null -> SiteLabel.SUSPICIOUS
            !lists.checked || (!trustedHost && (ageUnknown || certAgeUnknown || ctUnknown || pageFailed || emptyShell || dns.failed || tls.failed || redirects.failed || dnsUnknown || tlsUnknown || networkAllFailed || safe.failed)) -> SiteLabel.SUSPICIOUS
            officialEarly && (ageUnknown || dns.failed || tls.failed) -> SiteLabel.SUSPICIOUS
            destinationOpen -> SiteLabel.SUSPICIOUS
            (allowlisted || official) && dns.resolved && !tls.failed -> SiteLabel.LEGIT
            dns.resolved && !tls.failed -> SiteLabel.NO_RED_FLAGS
            else -> SiteLabel.SUSPICIOUS
        }
        val label = judged
        val why = buildString {
            append(whyLine(label, rdap, lists, dns, tls, lookalikeOf, allowlisted, redirector, destinationOpen || expansionFailed, telegramLogin, punycode, badRedirect))
            if (certYoung) append(" · certificate transparency first seen under 7 days")
            if (ctUnknown) append(" · certificate transparency first seen unknown")
            if (bounceToTrusted) append(" · redirected to a trusted host from $startHost")
            if (titleMismatch) append(" · page title names $titleHost")
            if (brandInTitle != null) append(" · page title claims $brandInTitle")
            if (certAgeUnknown) append(" · cert age unknown")
            if (sharedHost) append(" · shared host, tenant age unknown")
            if (walletPage) append(" · wallet-connect claim page")
            if (claimHost) append(" · claim wording in hostname")
            if (lookalikeOf != null) append(" · impersonates ").append(lookalikeOf)
            if (pageFailed) append(" · ").append(page?.detail ?: "page fetch failed")
            if (!lists.checked) append(" · ").append(lists.detail)
            if (dns.failed) append(" · ").append(dns.detail)
            if (tls.failed) append(" · ").append(tls.detail.ifBlank { "cert lookup failed" })
            if (redirects.failed) append(" · ").append(redirects.detail)
            if (label == SiteLabel.SUSPICIOUS && (
                    ageUnknown || pageFailed || !lists.checked || dns.failed || tls.failed || redirects.failed
                    )
            ) {
                append(" · HOLD · retry queued")
            }
        }
        val chain = if (expansionFailed) listOf(startUrl) else redirects.chain.ifEmpty { listOf(startUrl) }
        SiteReport(startUrl, finalUrl, host, label, checks, chain, why, RULESET_VERSION, lookup.listVersion())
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
        redirector: Boolean,
        destinationOpen: Boolean,
        telegramLogin: Boolean,
        punycode: Boolean,
        badRedirect: Boolean,
    ): String {
        val parts = mutableListOf<String>()
        if (label == SiteLabel.NO_RED_FLAGS) parts += "No red flags found"
        if (label == SiteLabel.NO_RED_FLAGS && !allowlisted) parts += "not on safe list"
        if (lookalikeOf != null) parts += "Copycat of $lookalikeOf"
        if (punycode) parts += "punycode hostname"
        if (allowlisted && label == SiteLabel.LEGIT) parts += "Allowlisted (Pandora safe list)"
        if (telegramLogin) parts += "Official Telegram login URL"
        if (redirector) parts += "shortened/redirect link"
        if (destinationOpen) parts += "destination not resolved"
        else if (redirector) parts += "destination judged"
        rdap.ageDays?.let { days ->
            parts += if (days >= 365) "Domain ${days / 365} yrs old" else "registered $days days ago"
        }
        if (lists.hit != null) parts += "scam-list hit ${lists.hit}"
        else if (lists.checked && lists.detail.contains("whitelist")) parts += lists.detail
        else if (lists.checked) parts += "no scam-list hits"
        else parts += lists.detail
        if (dns.nxdomain) parts += "NXDOMAIN"
        else if (dns.resolved) parts += "DNS ok"
        else parts += dns.detail
        if (rdap.failed || rdap.ageDays == null) parts += "domain age unknown"
        if (tls.failed && label == SiteLabel.SUSPICIOUS) parts += tls.detail.ifBlank { "TLS anomaly" }
        else if (tls.certAgeDays != null && tls.certAgeDays < 7) parts += "cert issued ${tls.certAgeDays} days ago"
        else if (tls.issuer != null && tls.certAgeDays != null) parts += "cert OK · ${tls.detail}"
        else if (!tls.failed) parts += "cert age unknown"
        if (badRedirect) parts += "risky redirect chain"
        if (label == SiteLabel.NOT_VERIFIED && lookalikeOf == null) parts += "HOLD · lookup failed · retry queued"
        if (parts.isEmpty()) parts += label.name
        return parts.joinToString(" · ")
    }

    private fun lookalikeBrand(url: String, host: String): String? {
        SiteAllowlist.lookalikeOf(host)?.let { return it }
        DomainMatcher.heuristic(host)?.let { return it }
        val fromUrl = Extractor.coalesceHost(url)
        if (fromUrl.isNotBlank()) {
            SiteAllowlist.lookalikeOf(fromUrl)?.let { return it }
            DomainMatcher.heuristic(fromUrl)?.let { return it }
        }
        return SiteAllowlist.lookalikeOf(Extractor.normalizeHost(host))
    }

    private suspend fun <T> timed(check: String, host: String, timeoutMs: Long, block: suspend () -> T): T? {
        var last: T? = null
        repeat(2) { attempt ->
            last = timedOnce(check, host, timeoutMs, block)
            if (last != null) return last
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "retry host=$host check=$check attempt=${attempt + 1}")
        }
        return last
    }

    private suspend fun <T> timedOnce(check: String, host: String, timeoutMs: Long, block: suspend () -> T): T? {
        val started = nowMs()
        return try {
            val value = withTimeout(timeoutMs) { block() }
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "check host=$host check=$check result=ok ms=${nowMs() - started}")
            value
        } catch (timeout: TimeoutCancellationException) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "check host=$host check=$check result=TimeoutCancellationException ms=${nowMs() - started}")
            null
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "check host=$host check=$check result=${error.javaClass.simpleName} ms=${nowMs() - started}")
            null
        }
    }

    private fun isRedirector(url: String): Boolean {
        val host = Extractor.coalesceHost(url)
        val path = url.substringAfter(host, "").substringBefore('?').trim('/')
        return Extractor.isRedirectorHost(host) && path.isNotEmpty()
    }

    private fun isTelegramLogin(url: String): Boolean {
        val host = Extractor.coalesceHost(url)
        if (host != "t.me" && host != "telegram.me") return false
        val path = url.substringAfter(host, "").substringBefore('?').trimStart('/')
        return Regex("""^login/[0-9]{5,}$""").matches(path)
    }

    private class PartialChecks {
        @Volatile var redirects: RedirectAnswer? = null
        @Volatile var dns: DnsAnswer? = null
        @Volatile var rdap: RdapAnswer? = null
        @Volatile var tls: TlsAnswer? = null
        @Volatile var lists: ListAnswer? = null
        @Volatile var safe: SafeBrowsingAnswer? = null
        @Volatile var page: PageAnswer? = null
    }

    private fun unverified(url: String, host: String, detail: String) = SiteReport(
        url = url,
        finalUrl = url,
        host = host,
        label = SiteLabel.SUSPICIOUS,
        checks = listOf(SiteCheck("lookup", false, detail)),
        chain = listOf(url),
        why = "HOLD · lookup failed · retry queued · $detail",
        rulesetVersion = RULESET_VERSION,
    )

    companion object {
        private val CLAIM_HOST = Regex("airdrop|checker|claim|allocation|eligibility|rewards|genesis|wallet-connect|connect-wallet|login|signin|verify|remboursement|secure-login")
        private val PATH_BRAND = Regex("(?i)/(dhl|steam|paypal|roblox|garena|pubg|apple|microsoft|trustwallet|metamask|coinbase)(/|$)")
        const val RULESET_VERSION = "2027-01-02.2"
        const val CACHE_MS = 24 * 60 * 60 * 1000L
        const val CLEAR_CACHE_MS = 60 * 60 * 1000L
        const val SHORTENER_CACHE_MS = 15 * 60 * 1000L

        fun unverifiedReport(url: String): SiteReport {
            val host = Extractor.coalesceHost(url).ifBlank { url }
            return SiteReport(
                url = url,
                finalUrl = url,
                host = host,
                label = SiteLabel.SUSPICIOUS,
                checks = listOf(SiteCheck("lookup", false, "HOLD · lookup failed · retry queued")),
                chain = listOf(url),
                why = "HOLD · lookup failed · retry queued",
                rulesetVersion = RULESET_VERSION,
            )
        }
    }
}
