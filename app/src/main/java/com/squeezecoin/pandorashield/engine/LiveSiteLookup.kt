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
            val next = hop(current) ?: return@withContext RedirectAnswer(chain, current, false, chain.joinToString(" -> "))
            if (next == current) return@withContext RedirectAnswer(chain, current, false, chain.joinToString(" -> "))
            current = next
        }
        RedirectAnswer(chain, current, true, "more than 5 redirects")
    }

    override suspend fun rdap(host: String): RdapAnswer = withContext(Dispatchers.IO) {
        val body = get("https://rdap.org/domain/$host", "application/rdap+json")
            ?: return@withContext RdapAnswer(null, null, true, "RDAP failed")
        try {
            val json = JSONObject(body)
            val registrar = json.optJSONArray("entities")?.optJSONObject(0)?.optString("handle")
            val events = json.optJSONArray("events") ?: JSONArray()
            var registered: Instant? = null
            for (i in 0 until events.length()) {
                val event = events.getJSONObject(i)
                if (event.optString("eventAction") == "registration") {
                    registered = Instant.parse(event.getString("eventDate"))
                }
            }
            val age = registered?.let { ChronoUnit.DAYS.between(it, Instant.now()).toInt() }
            RdapAnswer(age, registrar, age == null, if (age == null) "RDAP age missing" else "registered $age days ago · ${registrar ?: "unknown registrar"}")
        } catch (error: Exception) {
            RdapAnswer(null, null, true, error.message ?: "RDAP parse failed")
        }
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
            else TlsAnswer(cert.issuerX500Principal.name, cert.notBefore.toInstant().toString(), false, "issuer ${cert.issuerX500Principal.name} · issued ${cert.notBefore}")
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

    override suspend fun lists(host: String): ListAnswer = withContext(Dispatchers.IO) {
        if (!listsReady) {
            val ready = awaitFeedsReady(LIST_WAIT_MS)
            if (!ready) {
                return@withContext ListAnswer(null, false, FEEDS_STILL_LOADING)
            }
        }
        feedMutex.withLock { loadCachedFeedsLocked() }
        if (!listsReady) return@withContext ListAnswer(null, false, FEEDS_STILL_LOADING)
        if (whitelist.any { host == it || host.endsWith(".$it") }) {
            return@withContext ListAnswer(null, true, "MetaMask whitelist")
        }
        val hit = blockedIndex?.listed(host) ?: listHosts.firstOrNull { listed(host, it) }
        ListAnswer(hit, true, if (hit == null) "no list hit" else "listed on $hit")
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
        if (!result.ok) return@withContext SafeBrowsingAnswer(false, "Safe Browsing lookup failed")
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
            if (!saved) return@forEachIndexed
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

    private fun hop(url: String): String? {
        return try {
            val request = Request.Builder().url(url).head().build()
            http.newCall(request).execute().use { response ->
                if (response.code in 300..399) response.header("Location")?.let { resolve(url, it) } else null
            }
        } catch (_: Exception) {
            try {
                val request = Request.Builder().url(url).get().build()
                http.newCall(request).execute().use { response ->
                    if (response.code in 300..399) response.header("Location")?.let { resolve(url, it) } else null
                }
            } catch (error: Exception) {
                com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "redirect failed url=$url ${error.message}")
                null
            }
        }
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
        return try {
            val request = Request.Builder().url(url).header("Accept", "*/*").get().build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return false
                val body = response.body ?: return false
                file.outputStream().use { output -> body.byteStream().copyTo(output) }
                true
            }
        } catch (error: Exception) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "fetch failed url=$url ${error.message}")
            false
        }
    }

    private fun get(url: String, accept: String, client: OkHttpClient = http): String? {
        return try {
            val request = Request.Builder().url(url).header("Accept", accept).get().build()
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
            "https://raw.githubusercontent.com/MetaMask/eth-phishing-detect/master/src/config.json",
            "https://raw.githubusercontent.com/scamsniffer/scam-database/main/blacklist/domains.json",
            "https://openphish.com/feed.txt",
            "https://urlhaus.abuse.ch/downloads/hostfile/",
            "https://data.phishtank.com/data/online-valid.csv",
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
                return parseMetaMask(trimmed)
            }
            if (source.contains("scamsniffer") || trimmed.startsWith("[")) {
                return FeedHosts(jsonHosts(trimmed))
            }
            return FeedHosts(hostsFrom(body))
        }

        fun parseMetaMask(body: String): FeedHosts {
            return try {
                val json = JSONObject(body)
                FeedHosts(blocked = jsonArrayHosts(json.optJSONArray("blacklist")), allowed = jsonArrayHosts(json.optJSONArray("whitelist")))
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
                "blacklist", "domains", "blocklist" -> readArrayHosts(blocked)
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
