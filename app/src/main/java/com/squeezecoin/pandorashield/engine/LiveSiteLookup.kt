package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

/** Free live lookups for SiteVerdict. Failures are returned, never guessed as clean. */
class LiveSiteLookup(private val cacheDir: java.io.File? = null) : SiteLookup {
    private val dnsHttp = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .callTimeout(2, TimeUnit.SECONDS)
        .build()
    private val http = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .callTimeout(3, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val feedHttp = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    @Volatile private var listHosts: Set<String> = emptySet()
    @Volatile private var blockedIndex: ExactHostIndex? = null
    @Volatile private var blockedCount: Int = 0
    @Volatile private var whitelist: Set<String> = emptySet()
    @Volatile private var listLoadedAt = 0L
    @Volatile private var listsReady = false

    override suspend fun dns(host: String): DnsAnswer = withContext(Dispatchers.IO) {
        val urls = listOf(
            "https://cloudflare-dns.com/dns-query?name=$host&type=A",
            "https://dns.google/resolve?name=$host&type=A",
        )
        for (url in urls) {
            val body = get(url, "application/dns-json", dnsHttp) ?: continue
            return@withContext try {
                val json = JSONObject(body)
                val status = json.optInt("Status", -1)
                when (status) {
                    0 -> DnsAnswer(true, false, "resolved")
                    3 -> DnsAnswer(false, true, "NXDOMAIN")
                    else -> DnsAnswer(false, false, "DNS status $status", failed = true)
                }
            } catch (error: Exception) {
                DnsAnswer(false, false, error.message ?: "DNS parse failed", failed = true)
            }
        }
        DnsAnswer(false, false, "DNS lookup failed", failed = true)
    }

    override suspend fun redirects(url: String): RedirectAnswer = withContext(Dispatchers.IO) {
        val chain = mutableListOf<String>()
        var current = url
        val deadline = System.currentTimeMillis() + 3_000
        repeat(5) {
            if (System.currentTimeMillis() >= deadline) {
                return@withContext RedirectAnswer(chain, current, true, "redirect timeout")
            }
            chain += current
            when (val hop = hop(current)) {
                is Hop.Fail -> return@withContext RedirectAnswer(chain, current, true, hop.detail)
                Hop.End -> return@withContext RedirectAnswer(chain, current, false, chain.joinToString(" -> "))
                is Hop.Next -> {
                    if (hop.url == current) return@withContext RedirectAnswer(chain, current, false, chain.joinToString(" -> "))
                    current = hop.url
                }
            }
        }
        RedirectAnswer(chain, current, true, "more than 5 redirects")
    }

    override suspend fun rdap(host: String): RdapAnswer = withContext(Dispatchers.IO) {
        val registrable = PublicSuffix.registrableDomain(host) ?: registrableDomain(host)
        parseRdap(getFollow("https://rdap.org/domain/$registrable", "application/rdap+json"))?.let { return@withContext it }
        val bootstrap = registryRdapBase(registrable)
        if (bootstrap != null) {
            parseRdap(getFollow("${bootstrap.trimEnd('/')}/domain/$registrable", "application/rdap+json"))?.let { return@withContext it }
        }
        parseRdap(getFollow("https://rdap.identitydigital.services/rdap/domain/$registrable", "application/rdap+json"))?.let { return@withContext it }
        whoisAge(registrable)?.let { return@withContext it }
        RdapAnswer(null, null, true, "domain age unknown")
    }

    override fun listVersion(): String = "feeds@$listLoadedAt blocked=$blockedCount"

    override suspend fun page(url: String): PageAnswer = withContext(Dispatchers.IO) {
        val html = getCapped(url, 180_000, 8_000)
            ?: return@withContext PageAnswer("", "", true, "page fetch failed")
        if (PageClaim.suspectedPhishing(html)) {
            return@withContext PageAnswer(PageClaim.title(html), html.take(180_000), false, "Cloudflare suspected phishing")
        }
        if (PageClaim.challengePage(html)) {
            return@withContext PageAnswer(PageClaim.title(html), html.take(180_000), true, "page challenge")
        }
        PageAnswer(PageClaim.title(html), html.take(180_000), false, "page read")
    }

    override suspend fun tls(host: String): TlsAnswer = withContext(Dispatchers.IO) {
        try {
            val conn = URL("https://$host").openConnection() as HttpsURLConnection
            conn.connectTimeout = 2500
            conn.readTimeout = 2500
            conn.connect()
            val cert = conn.serverCertificates.firstOrNull() as? X509Certificate
            conn.disconnect()
            if (cert == null) TlsAnswer(null, null, true, "no certificate")
            else {
                val issued = cert.notBefore.toInstant()
                val certAge = ChronoUnit.DAYS.between(issued, Instant.now()).toInt()
                val firstSeen = crtShFirstSeenDays(host) ?: crtShFirstSeenDays(host)
                TlsAnswer(
                    cert.issuerX500Principal.name,
                    issued.toString(),
                    false,
                    "issuer ${cert.issuerX500Principal.name} · issued ${cert.notBefore} · cert age $certAge days" +
                        (firstSeen?.let { " · crt.sh first seen $it days ago" } ?: ""),
                    certAgeDays = certAge,
                    firstSeenDays = firstSeen,
                )
            }
        } catch (error: Exception) {
            TlsAnswer(null, null, true, error.message ?: "TLS failed")
        }
    }

    override suspend fun refreshFeeds() = withContext(Dispatchers.IO) {
        feedMutex.withLock { refreshLists() }
    }

    override fun feedsReady(): Boolean = listsReady

    suspend fun ensureFeedsLoaded() = withContext(Dispatchers.IO) {
        feedMutex.withLock { loadCachedFeedsLocked() }
    }

    fun feedsNonEmpty(): Boolean = listsReady && (blockedCount > 0 || whitelist.isNotEmpty())

    suspend fun awaitFeedsReady(timeoutMs: Long = 60_000): Boolean = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < timeoutMs) {
            if (feedsNonEmpty()) return@withContext true
            feedMutex.withLock { loadCachedFeedsLocked() }
            if (feedsNonEmpty()) return@withContext true
            kotlinx.coroutines.delay(100)
        }
        feedsNonEmpty()
    }

    fun feedReadyLine(elapsedMs: Long): String =
        "feeds ready blocked=$blockedCount whitelist=${whitelist.size} ms=$elapsedMs"

    override suspend fun awaitFeedReady() {
        awaitFeedsReady(LIST_WAIT_MS)
    }

    @Volatile var listsEnabled: Boolean = true

    override suspend fun lists(host: String): ListAnswer = withContext(Dispatchers.IO) {
        if (!listsEnabled) return@withContext ListAnswer(null, true, "lists off")
        if (!listsReady) {
            val ready = awaitFeedsReady(LIST_WAIT_MS)
            if (!ready) {
                return@withContext ListAnswer(null, false, FEEDS_STILL_LOADING)
            }
        }
        feedMutex.withLock { loadCachedFeedsLocked() }
        if (!listsReady) return@withContext ListAnswer(null, false, FEEDS_STILL_LOADING)
        val hit = blockedIndex?.listed(host) ?: listHosts.firstOrNull { listed(host, it) }
        if (hit != null) return@withContext ListAnswer(hit, true, "listed on $hit")
        val shared = SharedHosts.matches(host)
        val white = whitelist.any { entry ->
            host == entry || (!shared && !SharedHosts.matches(entry) && host.endsWith(".$entry"))
        }
        if (white) return@withContext ListAnswer(null, true, "MetaMask whitelist")
        if (unavailableFeedNames.isNotEmpty()) {
            return@withContext ListAnswer(null, false, "feed incomplete: ${unavailableFeedNames.sorted().joinToString()}")
        }
        ListAnswer(null, true, "no list hit")
    }

    override suspend fun safeBrowsing(url: String, apiKey: String?): SafeBrowsingAnswer = withContext(Dispatchers.IO) {
        if (apiKey.isNullOrBlank()) return@withContext SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
        val endpoint = "https://safebrowsing.googleapis.com/v4/threatMatches:find?key=$apiKey"
        val payload = JSONObject()
            .put("client", JSONObject().put("clientId", "pandora-mobile-shield").put("clientVersion", "4o"))
            .put(
                "threatInfo",
                JSONObject()
                    .put("threatTypes", JSONArray(listOf("MALWARE", "SOCIAL_ENGINEERING", "UNWANTED_SOFTWARE")))
                    .put("platformTypes", JSONArray(listOf("ANY_PLATFORM")))
                    .put("threatEntryTypes", JSONArray(listOf("URL")))
                    .put("threatEntries", JSONArray().put(JSONObject().put("url", url))),
            )
        val result = HttpJson.post(endpoint, payload.toString(), http)
        if (!result.ok) return@withContext SafeBrowsingAnswer(false, "Safe Browsing lookup failed", failed = true)
        val hit = (result.json?.optJSONArray("matches")?.length() ?: 0) > 0
        SafeBrowsingAnswer(hit, if (hit) "Safe Browsing hit" else "Safe Browsing clean")
    }

    @Volatile private var feedsLoading = false
    @Volatile private var feedStatus = "feeds loading"
    private val feedMutex = Mutex()
    private val defaultFetcher: (String) -> String? = { url -> get(url, "*/*") }
    @Volatile internal var feedFetcher: (String) -> String? = defaultFetcher

    internal fun markFeedsStaleForTest() {
        listLoadedAt = 0L
        listsReady = false
        cacheDir?.let { java.io.File(java.io.File(it, "scam-feeds"), "refreshed_at").writeText("1") }
    }

    internal fun cachedBlockedHosts(): Set<String> {
        blockedIndex?.let { index ->
            val file = cacheDir?.let { java.io.File(java.io.File(it, "scam-feeds"), COMPACT_BLOCKED) }
            if (file != null && file.exists()) return readHostLines(file)
            if (index.size == 0) return emptySet()
        }
        return listHosts
    }
    internal fun cachedWhitelistHosts(): Set<String> = whitelist
    internal fun feedStatusLine(): String = feedStatus
    internal fun feedParseCount(): Int = feedParseCount.get()
    internal fun unavailableFeeds(): Set<String> = unavailableFeedNames.toSet()

    private val feedParseCount = java.util.concurrent.atomic.AtomicInteger(0)
    private val unavailableFeedNames = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun loadCachedFeedsLocked() {
        if (listsReady) return
        val dir = cacheDir?.let { java.io.File(it, "scam-feeds") } ?: return
        val stamp = java.io.File(dir, "refreshed_at")
        val fresh = stamp.takeIf { it.exists() }?.readText()?.toLongOrNull() ?: return
        if (System.currentTimeMillis() - fresh >= SiteVerdictEngine.CACHE_MS) return
        val loaded = readFeedDirectory(dir)
        val compactPresent = java.io.File(dir, COMPACT_BLOCKED).exists()
        if (loaded.blocked.isEmpty() && loaded.allowed.isEmpty() && !compactPresent && unavailableFeedNames.isNotEmpty()) {
            feedStatus = "list unavailable"
            return
        }
        adoptBlocked(dir, loaded.blocked)
        whitelist = loaded.allowed
        listsReady = blockedCount > 0 || whitelist.isNotEmpty()
        listLoadedAt = fresh
        feedStatus = if (listsReady) "feeds ready" else "list unavailable"
    }

    private fun restoreDiskFeeds(dir: java.io.File?) {
        if (dir == null) return
        val loaded = readFeedDirectory(dir)
        val compactPresent = java.io.File(dir, COMPACT_BLOCKED).exists()
        if (loaded.blocked.isEmpty() && loaded.allowed.isEmpty() && !compactPresent) return
        adoptBlocked(dir, loaded.blocked)
        whitelist = loaded.allowed
    }

    private fun refreshLists() {
        if (listsReady && System.currentTimeMillis() - listLoadedAt < SiteVerdictEngine.CACHE_MS) return
        val dir = cacheDir?.let { java.io.File(it, "scam-feeds").apply { mkdirs() } }
        val stamp = dir?.let { java.io.File(it, "refreshed_at") }
        val fresh = stamp?.takeIf { it.exists() }?.readText()?.toLongOrNull()
        if (dir != null && fresh != null && System.currentTimeMillis() - fresh < SiteVerdictEngine.CACHE_MS) {
            loadCachedFeedsLocked()
            if (listsReady) listLoadedAt = fresh
            return
        }
        feedsLoading = true
        feedStatus = "feeds loading"
        val hosts = mutableSetOf<String>()
        val allowed = mutableSetOf<String>()
        var any = false
        LIST_URLS.forEachIndexed { index, url ->
            val file = dir?.let { java.io.File(it, "feed-$index.txt") }
            val saved = try {
                if (file != null) saveFeed(url, file) else feedFetcher(url) != null
            } catch (oom: OutOfMemoryError) {
                markFeedUnavailable("feed-$index.txt", oom)
                false
            } catch (error: Throwable) {
                markFeedUnavailable("feed-$index.txt", error)
                false
            }
            if (!saved) {
                markFeedUnavailable("feed-$index.txt", IllegalStateException("download failed"))
                return@forEachIndexed
            }
            any = true
            val parsed = try {
                if (file != null) parseFeedFile(file, url) else FeedHosts(emptySet())
            } catch (oom: OutOfMemoryError) {
                markFeedUnavailable("feed-$index.txt", oom)
                FeedHosts(emptySet())
            } catch (error: Throwable) {
                markFeedUnavailable("feed-$index.txt", error)
                FeedHosts(emptySet())
            }
            hosts += parsed.blocked
            allowed += parsed.allowed
        }
        val emptyDownload = hosts.isEmpty() && allowed.isEmpty()
        val hadGoodCache = blockedCount > 0 || whitelist.isNotEmpty()
        if (any && !(emptyDownload && hadGoodCache)) {
            whitelist = allowed
            if (dir != null) writeCompactHosts(dir, hosts, allowed)
            adoptBlocked(dir, hosts)
            listsReady = blockedCount > 0 || allowed.isNotEmpty()
            listLoadedAt = System.currentTimeMillis()
            stamp?.writeText(listLoadedAt.toString())
            feedStatus = if (listsReady) "feeds ready" else "list unavailable"
        } else {
            if (!hadGoodCache) restoreDiskFeeds(dir)
            val kept = blockedCount > 0 || whitelist.isNotEmpty()
            feedStatus = if (kept) "feeds kept previous cache" else "list unavailable"
            if (kept) listsReady = true
        }
        feedsLoading = false
    }

    private fun adoptBlocked(dir: java.io.File?, hosts: Set<String>) {
        val compact = dir?.let { java.io.File(it, COMPACT_BLOCKED) }
        if (compact != null && (hosts.isNotEmpty() || compact.exists())) {
            if (!compact.exists() && hosts.isNotEmpty()) writeCompactHosts(dir, hosts, whitelist)
            var index = ExactHostIndex.open(compact)
            if (index == null && compact.exists()) {
                val source = hosts.ifEmpty { readHostLines(compact) }
                if (source.isNotEmpty()) {
                    ExactHostIndex.writeSorted(compact, source)
                    index = ExactHostIndex.open(compact)
                }
            }
            if (index != null) {
                blockedIndex = index
                blockedCount = index.size
                listHosts = emptySet()
                return
            }
        }
        blockedIndex = null
        listHosts = hosts.ifEmpty { compact?.takeIf { it.exists() }?.let { readHostLines(it) } ?: emptySet() }
        blockedCount = listHosts.size
    }

    private fun readFeedDirectory(dir: java.io.File): FeedHosts {
        val compactBlocked = java.io.File(dir, COMPACT_BLOCKED)
        val compactAllowed = java.io.File(dir, COMPACT_ALLOWED)
        if (compactBlocked.exists()) {
            return FeedHosts(emptySet(), if (compactAllowed.exists()) readHostLines(compactAllowed) else emptySet())
        }
        val blocked = mutableSetOf<String>()
        val allowed = mutableSetOf<String>()
        rawFeedFiles(dir).forEach { file ->
            val parsed = try {
                parseFeedFile(file, file.name)
            } catch (oom: OutOfMemoryError) {
                markFeedUnavailable(file.name, oom)
                FeedHosts(emptySet())
            } catch (error: Throwable) {
                markFeedUnavailable(file.name, error)
                FeedHosts(emptySet())
            }
            blocked += parsed.blocked
            allowed += parsed.allowed
        }
        if (blocked.isNotEmpty() || allowed.isNotEmpty()) writeCompactHosts(dir, blocked, allowed)
        return FeedHosts(blocked, allowed)
    }

    private fun rawFeedFiles(dir: java.io.File): List<java.io.File> =
        dir.listFiles()?.filter { file ->
            file.isFile && file.name != "refreshed_at" && file.name != COMPACT_BLOCKED && file.name != COMPACT_ALLOWED &&
                !file.name.endsWith(".unavailable")
        }.orEmpty()

    private fun parseFeedFile(file: java.io.File, source: String): FeedHosts {
        feedParseCount.incrementAndGet()
        val first = firstNonWhitespace(file)
        return when {
            source.contains("eth-phishing-detect") || first == '{' -> parseMetaMaskFile(file)
            source.contains("scamsniffer") || first == '[' -> FeedHosts(readJsonArrayHosts(file))
            else -> FeedHosts(readPlainHosts(file))
        }
    }

    private fun firstNonWhitespace(file: java.io.File): Char? {
        file.bufferedReader().use { reader ->
            while (true) {
                val token = reader.read()
                if (token < 0) return null
                val ch = token.toChar()
                if (!ch.isWhitespace()) return ch
            }
        }
    }

    private fun markFeedUnavailable(name: String, error: Throwable) {
        unavailableFeedNames += name
        com.squeezecoin.pandorashield.engine.PandoraLog.i(
            "PandoraLink",
            "feed unavailable name=$name ${error.javaClass.simpleName}: ${error.message}",
        )
        cacheDir?.let { root ->
            runCatching { java.io.File(java.io.File(root, "scam-feeds"), "$name.unavailable").writeText(error.javaClass.simpleName) }
        }
    }

    private sealed class Hop {
        data class Next(val url: String) : Hop()
        data object End : Hop()
        data class Fail(val detail: String) : Hop()
    }

    private fun hop(url: String): Hop {
        return try {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", BROWSER_UA)
                .get()
                .build()
            http.newCall(request).execute().use { response ->
                if (response.code in 300..399) {
                    val next = response.header("Location")?.let { resolve(url, it) }
                    return if (next == null) Hop.Fail("redirect missing location") else Hop.Next(next)
                }
                val body = response.body?.string().orEmpty().take(80_000)
                val html = htmlRedirect(url, body)
                if (html != null) Hop.Next(html) else Hop.End
            }
        } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "redirect failed ${error.javaClass.simpleName}")
            Hop.Fail(error.message ?: "redirect failed")
        }
    }

    private fun htmlRedirect(base: String, html: String): String? {
        val meta = Regex("""(?is)<meta[^>]+http-equiv=["']?refresh["']?[^>]+content=["'][^"']*url=([^"'>\s]+)""")
            .find(html)?.groupValues?.get(1)
        val js = Regex("""(?is)(?:window\.)?location(?:\.href)?\s*=\s*["']([^"']+)["']|location\.(?:replace|assign)\(\s*["']([^"']+)["']""")
            .find(html)?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }
        val next = meta ?: js ?: return null
        return resolve(base, next.trim())
    }

    private fun resolve(base: String, location: String): String =
        if (location.startsWith("http")) location else URL(URL(base), location).toString()

    private fun saveFeed(url: String, file: java.io.File): Boolean {
        if (feedFetcher !== defaultFetcher) {
            val body = feedFetcher(url) ?: return false
            file.outputStream().bufferedWriter().use { writer -> writer.write(body) }
            return true
        }
        return downloadTo(url, file)
    }

    private fun downloadTo(url: String, file: java.io.File): Boolean {
        val body = getFollow(url, "*/*", feedHttp) ?: return false
        file.writeText(body)
        return true
    }

    /** Follow https redirects only, at most 5 hops. A non-https hop is a failure. */
    internal fun getFollow(url: String, accept: String, client: OkHttpClient = http, maxHops: Int = 5): String? {
        var current = url
        repeat(maxHops) {
            if (!current.startsWith("https://")) return null
            val response = try {
                val request = Request.Builder()
                    .url(current)
                    .header("Accept", accept)
                    .header("User-Agent", "pandora-mobile-shield/1.0.1")
                    .get()
                    .build()
                client.newCall(request).execute()
            } catch (error: Exception) {
                com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "fetch failed url=$current ${error.message}")
                return null
            }
            response.use {
                if (it.code in 300..399) {
                    val location = it.header("Location") ?: return null
                    current = resolve(current, location)
                    return@repeat
                }
                if (!it.isSuccessful) return null
                return it.body?.string()
            }
        }
        return null
    }

    private fun parseRdap(body: String?): RdapAnswer? {
        if (body.isNullOrBlank()) return null
        return try {
            val json = JSONObject(body)
            val registrar = json.optJSONArray("entities")?.optJSONObject(0)?.optString("handle")
            val events = json.optJSONArray("events") ?: JSONArray()
            var registered: Instant? = null
            for (i in 0 until events.length()) {
                val event = events.getJSONObject(i)
                if (event.optString("eventAction") == "registration") {
                    registered = runCatching { Instant.parse(event.getString("eventDate")) }.getOrNull()
                        ?: runCatching { java.time.OffsetDateTime.parse(event.getString("eventDate")).toInstant() }.getOrNull()
                }
            }
            val age = registered?.let { ChronoUnit.DAYS.between(it, Instant.now()).toInt() } ?: return null
            RdapAnswer(age, registrar, false, "registered $age days ago · ${registrar ?: "unknown registrar"}")
        } catch (_: Exception) {
            null
        }
    }

    private fun registryRdapBase(domain: String): String? {
        val tld = domain.substringAfterLast('.')
        val body = get("https://data.iana.org/rdap/dns.json", "application/json") ?: return KNOWN_RDAP[tld]
        return try {
            val services = JSONObject(body).getJSONArray("services")
            for (i in 0 until services.length()) {
                val row = services.getJSONArray(i)
                val tlds = row.getJSONArray(0)
                val urls = row.getJSONArray(1)
                for (j in 0 until tlds.length()) {
                    if (tlds.getString(j).equals(tld, true) && urls.length() > 0) return urls.getString(0)
                }
            }
            KNOWN_RDAP[tld]
        } catch (_: Exception) {
            KNOWN_RDAP[tld]
        }
    }

    private fun whoisAge(domain: String): RdapAnswer? {
        val servers = listOfNotNull(whoisServer(domain), "whois.iana.org")
        for (server in servers) {
            val text = whoisQuery(server, domain) ?: continue
            val created = WHOIS_DATE.find(text)?.groupValues?.get(1) ?: continue
            val instant = parseWhoisDate(created) ?: continue
            val age = ChronoUnit.DAYS.between(instant, Instant.now()).toInt()
            return RdapAnswer(age, server, false, "registered $age days ago · whois $server")
        }
        return null
    }

    private fun whoisServer(domain: String): String? {
        val tld = domain.substringAfterLast('.')
        val text = whoisQuery("whois.iana.org", tld) ?: return "whois.nic.$tld"
        return Regex("(?im)^whois:\\s*(\\S+)").find(text)?.groupValues?.get(1) ?: "whois.nic.$tld"
    }

    private fun whoisQuery(server: String, query: String): String? {
        return try {
            java.net.Socket().use { socket ->
                socket.connect(java.net.InetSocketAddress(server, 43), 2500)
                socket.soTimeout = 2500
                socket.getOutputStream().write("$query\r\n".toByteArray())
                socket.getInputStream().bufferedReader().readText()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseWhoisDate(raw: String): Instant? {
        val value = raw.trim().replace('/', '-')
        val patterns = listOf("yyyy-MM-dd", "yyyy-MM-dd'T'HH:mm:ss'Z'", "dd-MMM-yyyy")
        patterns.forEach { pattern ->
            runCatching {
                val parsed = java.time.LocalDate.parse(value.take(if (pattern.startsWith("dd")) 11 else 10), java.time.format.DateTimeFormatter.ofPattern(pattern))
                return parsed.atStartOfDay().toInstant(java.time.ZoneOffset.UTC)
            }
        }
        return runCatching { Instant.parse(value) }.getOrNull()
    }

    private fun registrableDomain(host: String): String {
        val h = host.lowercase().trim('.')
        val parts = h.split('.')
        if (parts.size <= 2) return h
        val tail2 = parts.takeLast(2).joinToString(".")
        val multi = setOf("pages.dev", "vercel.app", "netlify.app", "github.io", "web.app", "firebaseapp.com")
        if (tail2 in multi && parts.size >= 3) return parts.takeLast(3).joinToString(".")
        return tail2
    }

    private fun getCapped(url: String, maxBytes: Int, timeoutMs: Int): String? {
        return try {
            val client = http.newBuilder().callTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS).followRedirects(true).build()
            val request = Request.Builder().url(url).header("User-Agent", BROWSER_UA).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != 403 && response.code != 401) return null
                val bytes = response.body?.bytes() ?: return null
                if (bytes.isEmpty()) return null
                String(bytes.copyOf(minOf(bytes.size, maxBytes)))
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun crtShFirstSeenDays(host: String): Int? {
        val body = getCapped("https://crt.sh/?q=$host&output=json", 200_000, 8_000) ?: return null
        return try {
            val arr = JSONArray(body)
            var oldest: Instant? = null
            for (i in 0 until arr.length()) {
                val stamp = arr.getJSONObject(i).optString("not_before").ifBlank { arr.getJSONObject(i).optString("entry_timestamp") }
                val instant = runCatching { Instant.parse(stamp.replace(' ', 'T') + if (stamp.endsWith("Z")) "" else "Z") }.getOrNull() ?: continue
                if (oldest == null || instant.isBefore(oldest)) oldest = instant
            }
            oldest?.let { ChronoUnit.DAYS.between(it, Instant.now()).toInt() }
        } catch (_: Exception) {
            null
        }
    }

    private fun get(url: String, accept: String, client: OkHttpClient = http): String? {
        return try {
            val request = Request.Builder().url(url).header("Accept", accept).header("User-Agent", "Mozilla/5.0 PandoraMobileShield").get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.string()
            }
        } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "fetch failed url=$url ${error.message}")
            null
        }
    }

    companion object {
        val LIST_URLS = listOf(
            "https://raw.githubusercontent.com/MetaMask/eth-phishing-detect/main/src/config.json",
            "https://raw.githubusercontent.com/scamsniffer/scam-database/main/blacklist/domains.json",
            "https://openphish.com/feed.txt",
            "https://data.phishtank.com/data/online-valid.csv",
            "https://raw.githubusercontent.com/security-alliance/blocklists/main/domain.txt",
        )

        private val WHOIS_DATE = Regex("(?im)(?:creation date|created|registered on|registration time)\\s*:\\s*([0-9]{4}[-/][0-9]{2}[-/][0-9]{2}|[0-9]{2}-[A-Za-z]{3}-[0-9]{4})")
        private val KNOWN_RDAP = mapOf(
            "io" to "https://rdap.nic.io/",
            "ag" to "https://rdap.nic.ag/",
        )

        fun listed(host: String, rule: String): Boolean {
            val h = host.lowercase().trim('.')
            val r = rule.lowercase().trim('.')
            return h == r || h.endsWith(".$r")
        }

        data class FeedHosts(val blocked: Set<String>, val allowed: Set<String> = emptySet())

        fun parseFeed(source: String, body: String): FeedHosts {
            val trimmed = body.trim()
            if (source.contains("eth-phishing-detect") || (trimmed.startsWith("{") && trimmed.contains("blacklist"))) {
                val parsed = parseMetaMask(trimmed)
                val fuzzy = runCatching {
                    jsonArrayHosts(JSONObject(trimmed).optJSONArray("fuzzylist"))
                }.getOrDefault(emptySet())
                return FeedHosts(parsed.blocked + fuzzy, parsed.allowed)
            }
            if (source.contains("scamsniffer") || trimmed.startsWith("[")) {
                return FeedHosts(jsonHosts(trimmed))
            }
            return FeedHosts(hostsFrom(body))
        }

        fun parseMetaMask(body: String): FeedHosts {
            return try {
                val json = JSONObject(body)
                FeedHosts(
                    blocked = jsonArrayHosts(json.optJSONArray("blacklist")) + jsonArrayHosts(json.optJSONArray("fuzzylist")),
                    allowed = jsonArrayHosts(json.optJSONArray("whitelist")),
                )
            } catch (_: Exception) {
                FeedHosts(emptySet())
            }
        }

        private fun jsonArrayHosts(array: org.json.JSONArray?): Set<String> {
            if (array == null) return emptySet()
            val out = mutableSetOf<String>()
            for (i in 0 until array.length()) {
                val value = array.optString(i).trim().lowercase()
                Extractor.hostOf(value)?.let { out += it }
            }
            return out
        }

        private fun jsonHosts(body: String): Set<String> {
            return try {
                if (body.startsWith("[")) jsonArrayHosts(JSONArray(body))
                else {
                    val json = JSONObject(body)
                    jsonArrayHosts(json.optJSONArray("blacklist") ?: json.optJSONArray("domains") ?: json.optJSONArray("blocklist"))
                }
            } catch (_: Exception) {
                emptySet()
            }
        }

        const val COMPACT_BLOCKED = "blocked.hosts"
        const val COMPACT_ALLOWED = "whitelist.hosts"
        const val LIST_WAIT_MS = 4_000L
        const val FEEDS_STILL_LOADING = "feeds still loading, retry scheduled"
        const val BROWSER_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        fun parseMetaMaskFile(file: java.io.File): FeedHosts {
            val blocked = mutableSetOf<String>()
            val allowed = mutableSetOf<String>()
            file.bufferedReader().use { reader ->
                val text = StreamJson(reader)
                text.readObjectHosts(blocked, allowed)
            }
            return FeedHosts(blocked, allowed)
        }

        fun readJsonArrayHosts(file: java.io.File): Set<String> {
            val out = mutableSetOf<String>()
            file.bufferedReader().use { reader -> StreamJson(reader).readArrayHosts(out) }
            return out
        }

        fun readPlainHosts(file: java.io.File): Set<String> {
            val out = mutableSetOf<String>()
            file.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val clean = line.substringBefore('#').trim()
                    if (clean.isEmpty()) return@forEach
                    Extractor.hostOf(clean.removePrefix("0.0.0.0 ").removePrefix("127.0.0.1 "))?.let { out += it }
                    Extractor.links(clean).forEach { out += it.host }
                }
            }
            return out
        }

        fun readHostLines(file: java.io.File): Set<String> {
            val out = mutableSetOf<String>()
            file.bufferedReader().useLines { lines ->
                lines.forEach { line ->
                    val host = line.trim().lowercase()
                    if (host.isNotEmpty()) out += host
                }
            }
            return out
        }

        fun writeCompactHosts(dir: java.io.File, blocked: Set<String>, allowed: Set<String>) {
            ExactHostIndex.writeSorted(java.io.File(dir, COMPACT_BLOCKED), blocked)
            java.io.File(dir, COMPACT_ALLOWED).bufferedWriter().use { writer ->
                allowed.forEach { writer.appendLine(it) }
            }
        }

        fun hostsFrom(body: String): Set<String> {
            val out = mutableSetOf<String>()
            val trimmed = body.trim()
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                return parseFeed("", body).blocked
            } else {
                trimmed.lineSequence().forEach { line ->
                    val clean = line.substringBefore('#').trim()
                    if (clean.isEmpty()) return@forEach
                    Extractor.hostOf(clean.removePrefix("0.0.0.0 ").removePrefix("127.0.0.1 "))?.let { out += it }
                    Extractor.links(clean).forEach { out += it.host }
                }
            }
            return out
        }
    }
}

/**
 * Streams quoted host strings out of a JSON object or array without building a
 * full JSON tree or holding the whole feed as one String.
 */
private class StreamJson(private val reader: java.io.Reader) {
    private var pushed: Int = Int.MIN_VALUE

    fun readObjectHosts(blocked: MutableSet<String>, allowed: MutableSet<String>) {
        skipWs()
        if (next() != '{'.code) return
        while (true) {
            skipWs()
            val token = next()
            if (token == '}'.code || token < 0) return
            if (token == ','.code) continue
            if (token != '"'.code) continue
            val key = readStringBody()
            skipWs()
            if (next() != ':'.code) continue
            skipWs()
            when (key) {
                "blacklist", "domains", "blocklist", "fuzzylist" -> readArrayHosts(blocked)
                "whitelist" -> readArrayHosts(allowed)
                else -> skipValue()
            }
        }
    }

    fun readArrayHosts(out: MutableSet<String>) {
        skipWs()
        if (peek() != '['.code) {
            skipValue()
            return
        }
        next()
        while (true) {
            skipWs()
            val token = next()
            if (token == ']'.code || token < 0) return
            if (token == ','.code) continue
            if (token == '"'.code) {
                val value = readStringBody().trim().lowercase()
                Extractor.hostOf(value)?.let { out += it }
            } else {
                unread(token)
                skipValue()
            }
        }
    }

    private fun skipValue() {
        skipWs()
        when (val token = next()) {
            '"'.code -> readStringBody()
            '{'.code -> {
                var depth = 1
                while (depth > 0) {
                    when (next()) {
                        '{'.code -> depth++
                        '}'.code -> depth--
                        '"'.code -> readStringBody()
                        -1 -> return
                    }
                }
            }
            '['.code -> {
                var depth = 1
                while (depth > 0) {
                    when (next()) {
                        '['.code -> depth++
                        ']'.code -> depth--
                        '"'.code -> readStringBody()
                        -1 -> return
                    }
                }
            }
            else -> {
                if (token < 0) return
                while (true) {
                    val next = peek()
                    if (next < 0 || next == ','.code || next == '}'.code || next == ']'.code) return
                    next()
                }
            }
        }
    }

    private fun readStringBody(): String {
        val out = StringBuilder()
        while (true) {
            val token = next()
            if (token < 0 || token == '"'.code) return out.toString()
            if (token == '\\'.code) {
                val escaped = next()
                if (escaped >= 0) out.append(escaped.toChar())
            } else {
                out.append(token.toChar())
            }
        }
    }

    private fun skipWs() {
        while (true) {
            val token = peek()
            if (token < 0 || !token.toChar().isWhitespace()) return
            next()
        }
    }

    private fun peek(): Int {
        if (pushed != Int.MIN_VALUE) return pushed
        pushed = reader.read()
        return pushed
    }

    private fun next(): Int {
        val token = peek()
        pushed = Int.MIN_VALUE
        return token
    }

    private fun unread(token: Int) {
        pushed = token
    }
}
