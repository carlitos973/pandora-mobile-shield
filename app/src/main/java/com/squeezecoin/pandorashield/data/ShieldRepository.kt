package com.squeezecoin.pandorashield.data

import android.content.Context
import com.squeezecoin.pandorashield.engine.CoinGeckoProClient
import com.squeezecoin.pandorashield.engine.CompositeVitalsClient
import com.squeezecoin.pandorashield.engine.LocalOnlyVitalsClient
import com.squeezecoin.pandorashield.engine.TxSimulator
import com.squeezecoin.pandorashield.engine.VitalsCache
import java.io.File
import com.squeezecoin.pandorashield.engine.NullEngineClient
import com.squeezecoin.pandorashield.engine.PandoraEngine
import com.squeezecoin.pandorashield.engine.PandoraEngineClient
import com.squeezecoin.pandorashield.engine.PandoraMcpClient
import com.squeezecoin.pandorashield.engine.GateVerdict
import com.squeezecoin.pandorashield.engine.ScanKind
import com.squeezecoin.pandorashield.engine.ScanResult
import com.squeezecoin.pandorashield.engine.TokenVitalsClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

class ShieldRepository(private val context: Context) {
    private val db = AppDatabase.get(context)
    val settings = SettingsStore(context)

    val receipts: Flow<List<ReceiptEntity>> = db.receipts().observe()
    val blocked: Flow<List<BlockedDomain>> = db.blocked().observe()
    val allowed: Flow<List<AllowDomain>> = db.allow().observe()
    val blockedNumbers: Flow<List<UserNumber>> = db.numbers().observe("block")
    val allowedNumbers: Flow<List<UserNumber>> = db.numbers().observe("allow")

    val counts: Flow<DashboardCounts> = receipts.map { rows -> HomeStats.counts(rows) }

    suspend fun seedBlocklistIfNeeded() = withContext(Dispatchers.IO) {
        if (db.blocked().count() > 0) return@withContext
        val lines = context.assets.open("blocklist.txt").bufferedReader().readLines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { BlockedDomain(domain = it.lowercase(), source = "bundled") }
        db.blocked().insertAll(lines)
    }

    suspend fun engine(): PandoraEngine {
        val s = settings.current()
        val block = db.blocked().allDomains()
        val allow = db.allow().allDomains()
        return PandoraEngine(
            blocklist = { block },
            allowlist = { allow },
            vitalsClient = vitalsClient(s),
            engineClient = engineClient(s),
            txSimulator = TxSimulator(),
        )
    }

    suspend fun localEngine(): PandoraEngine {
        val block = db.blocked().allDomains()
        val allow = db.allow().allDomains()
        return PandoraEngine(
            blocklist = { block },
            allowlist = { allow },
            vitalsClient = LocalOnlyVitalsClient(),
            engineClient = NullEngineClient(),
        )
    }

    suspend fun scanMintProgressive(
        mint: String,
        kind: ScanKind,
        inputSource: String = "paste",
        onUpdate: suspend (ScanResult) -> Unit,
    ): Pair<ScanResult, ReceiptEntity> = withContext(Dispatchers.IO) {
        val eng = engine()
        var stored: ReceiptEntity? = null
        val finalResult = eng.scanMintProgressive(mint, kind) { partial ->
            if (partial.checksComplete) {
                stored = store(partial, eng, sourceKindFor(kind), inputSource = inputSource)
                onUpdate(partial.copy(receiptId = stored!!.receiptId, receiptHash = stored!!.hash, receiptJson = stored!!.json))
            } else {
                onUpdate(partial)
            }
        }
        val row = stored ?: store(finalResult, eng, sourceKindFor(kind), inputSource = inputSource)
        bump(kind)
        val complete = finalResult.checksComplete && stored != null
        finalResult.copy(
            receiptId = if (complete) row.receiptId else null,
            receiptHash = if (complete) row.hash else null,
            receiptJson = if (complete) row.json else null,
            checksComplete = complete,
        ) to row
    }

    suspend fun scanAndStore(
        text: String,
        kind: ScanKind,
        localOnly: Boolean = false,
        sourceKind: String = sourceKindFor(kind),
        dedupeKey: String? = null,
        packageName: String? = null,
        inputSource: String = "paste",
    ): Pair<ScanResult, ReceiptEntity> =
        withContext(Dispatchers.IO) {
            val eng = if (localOnly) localEngine() else engine()
            val scanned = eng.scanText(text, kind)
            val links = com.squeezecoin.pandorashield.engine.Extractor.links(text)
            val xTarget = com.squeezecoin.pandorashield.engine.XUrl.find(text)
            val verified = if (localOnly) {
                scanned
            } else if (xTarget != null && kind != ScanKind.CA) {
                xScanResult(text, eng, kind)
            } else if (links.isNotEmpty() && kind != ScanKind.CA) {
                var worst: ScanResult? = null
                links.forEach { link ->
                    val report = verifySite(link.url)
                    val one = siteScanResult(report, link, null)
                    if (worst == null || gateRank(one.gate) > gateRank(worst!!.gate)) worst = one
                }
                val linksWorst = worst ?: scanned
                val addresses = com.squeezecoin.pandorashield.engine.Extractor.solanaAddresses(text)
                if (addresses.isEmpty()) linksWorst
                else {
                    var combined = linksWorst
                    addresses.forEach { mint ->
                        val ca = eng.scanText(mint, ScanKind.CA)
                        if (gateRank(ca.gate) > gateRank(combined.gate)) combined = ca
                    }
                    combined
                }
            } else scanned
            val stored = store(verified, eng, sourceKind, dedupeKey, packageName, inputSource)
            bump(kind)
            verified.copy(receiptId = stored.receiptId, receiptHash = stored.hash, receiptJson = stored.json) to stored
        }

    suspend fun receiptsSeen(dedupeKey: String): Boolean = db.receipts().byDedupe(dedupeKey) != null

    suspend fun latestLinkReceipt(url: String): ReceiptEntity? =
        db.receipts().all().firstOrNull { row ->
            row.kind == "LINK" && (row.subject.contains(url) || row.reason.contains(url) || row.json.contains(url))
        }

    suspend fun debugReceipts(): String =
        db.receipts().all().take(8).joinToString(" | ") { "${it.sourceKind}:${it.gate}:${it.subject}:${it.createdAt}" }

    suspend fun latestNotifyReceipt(url: String, since: Long): ReceiptEntity? =
        db.receipts().all().firstOrNull { row ->
            row.createdAt + 5_000 >= since &&
                row.sourceKind == "NOTIFY_LINK" &&
                row.gate != "INCOMPLETE" &&
                (
                    row.subject.contains(url.trimEnd('/')) ||
                        url.contains(row.subject.trimEnd('/')) ||
                        row.reason.contains(com.squeezecoin.pandorashield.engine.Extractor.coalesceHost(url)) ||
                        row.json.contains(com.squeezecoin.pandorashield.engine.Extractor.coalesceHost(url))
                    )
        }

    suspend fun storeLinkScan(
        result: ScanResult,
        dedupeKey: String,
        packageName: String,
    ): ReceiptEntity = withContext(Dispatchers.IO) {
        val eng = localEngine()
        val stored = store(result, eng, "NOTIFY_LINK", dedupeKey, packageName)
        bump(ScanKind.LINK)
        stored
    }

    private val liveLookup = com.squeezecoin.pandorashield.engine.LiveSiteLookup(context.filesDir)

    var listsEnabled: Boolean
        get() = liveLookup.listsEnabled
        set(value) { liveLookup.listsEnabled = value }
    @Volatile var settingsSnapshot: ShieldSettings = ShieldSettings()
        private set
    @Volatile private var safeBrowsingKeySnapshot: String = ""
    @Volatile var blockedNumberSnapshot: List<String> = emptyList()
        private set
    @Volatile var allowedNumberSnapshot: List<String> = emptyList()
        private set

    private val siteEngine = com.squeezecoin.pandorashield.engine.SiteVerdictEngine(
        lookup = liveLookup,
        safeBrowsingKey = { safeBrowsingKeySnapshot },
    )

    suspend fun verifySite(url: String): com.squeezecoin.pandorashield.engine.SiteReport {
        val hostGuess = com.squeezecoin.pandorashield.engine.Extractor.coalesceHost(url)
        if (allowDomains().any { hostGuess == it || hostGuess.endsWith(".$it") }) {
            return com.squeezecoin.pandorashield.engine.SiteReport(
                url, url, hostGuess,
                com.squeezecoin.pandorashield.engine.SiteLabel.LEGIT,
                listOf(com.squeezecoin.pandorashield.engine.SiteCheck("allow-list", true, "On your allow-list")),
                listOf(url),
                "On your allow-list",
            )
        }
        val report = siteEngine.verify(url)
        val host = report.host
        val localHit = if (!listsEnabled) null else blockedDomains().firstOrNull { listed ->
            host == listed || host.endsWith(".$listed")
        }
        if (localHit != null) {
            return report.copy(
                label = com.squeezecoin.pandorashield.engine.SiteLabel.SCAM_BLOCKED,
                why = report.why + " · local blocklist $localHit",
            )
        }
        val heuristic = com.squeezecoin.pandorashield.engine.DomainMatcher.heuristic(host)
        if (heuristic != null && report.label == com.squeezecoin.pandorashield.engine.SiteLabel.NO_RED_FLAGS) {
            return report.copy(
                label = com.squeezecoin.pandorashield.engine.SiteLabel.SUSPICIOUS,
                why = report.why + " · $heuristic",
            )
        }
        return report
    }

    suspend fun refreshScamFeeds() {
        (siteEngineLookup()).refreshFeeds()
        syncOfficialRegistry()
    }

    private fun syncOfficialRegistry() {
        val file = java.io.File(context.filesDir, com.squeezecoin.pandorashield.engine.OfficialBrands.SYNC_FILE)
        val body = runCatching {
            val client = okhttp3.OkHttpClient()
            val request = okhttp3.Request.Builder().url(REGISTRY_SYNC_URL).get().build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) null else response.body?.string()
            }
        }.getOrNull()
        if (body.isNullOrBlank()) return
        if (com.squeezecoin.pandorashield.engine.OfficialBrands.adoptSynced(body)) {
            file.writeText(body)
        }
    }

    private suspend fun xScanResult(
        text: String,
        eng: com.squeezecoin.pandorashield.engine.PandoraEngine,
        kind: ScanKind,
    ): ScanResult {
        val scanner = com.squeezecoin.pandorashield.engine.XScanner.live(
            sites = siteEngine,
            ocr = { url -> readPostImage(url) },
            caJudge = { address ->
                val judged = if (address.startsWith("0x")) eng.scanEvm(address, ScanKind.CA) else eng.scanMint(address, ScanKind.CA)
                com.squeezecoin.pandorashield.engine.XCaVerdict(address, judged.gate, judged.reason)
            },
            listVersion = { liveLookup.listVersion() },
        )
        val report = scanner.scan(text)
        return ScanResult(
            kind = kind,
            subject = report.postUrl,
            gate = report.gate,
            headline = report.headline,
            pandoraVerdict = com.squeezecoin.pandorashield.engine.VerdictMapper.pandoraFromGate(report.gate),
            reason = report.receiptText() + " · " + report.why,
            nextStep = if (report.gate == com.squeezecoin.pandorashield.engine.GateVerdict.PASS ||
                report.gate == com.squeezecoin.pandorashield.engine.GateVerdict.CLEAR
            ) {
                "No action."
            } else {
                "Do not open links or connect a wallet from this post."
            },
            flags = report.accountFlags.map {
                com.squeezecoin.pandorashield.engine.Flag("amber", "x_account", it, "x")
            },
        )
    }

    private fun readPostImage(url: String): String {
        return try {
            val client = okhttp3.OkHttpClient()
            val request = okhttp3.Request.Builder().url(url).get().build()
            val bytes = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return ""
                response.body?.bytes() ?: return ""
            }
            val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return ""
            com.squeezecoin.pandorashield.engine.TesseractOcr.recognize(context, bitmap).first
        } catch (_: Exception) {
            ""
        }
    }

    suspend fun ensureFeedsLoaded() {
        liveLookup.ensureFeedsLoaded()
    }

    fun feedsReady(): Boolean = liveLookup.feedsReady()

    private fun siteEngineLookup() = liveLookup

    fun cachedSite(host: String): com.squeezecoin.pandorashield.engine.SiteReport? = siteEngine.cached(host)

    suspend fun liveFeedHit(host: String): String? {
        val answer = liveLookup.lists(host)
        return answer.hit
    }

    private val lookupScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO,
    )
    private val verifyQueue = com.squeezecoin.pandorashield.engine.SiteVerifyQueue(
        scope = lookupScope,
        cap = BACKLOG_CAP,
        verify = { url -> verifySite(url) },
    )
    private val rejudgeQueue = com.squeezecoin.pandorashield.engine.SiteVerifyQueue(
        scope = lookupScope,
        cap = REJUDGE_CAP,
        verify = { url -> verifySite(url) },
    )
    private val retryScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO,
    )
    private val retryScheduler = com.squeezecoin.pandorashield.engine.LinkRetryScheduler(
        scope = retryScope,
        verify = { url -> verifySite(url) },
        needsRetry = { report -> needsRetry(report) },
        beforeAttempt = {
            if (!liveLookup.feedsNonEmpty()) liveLookup.awaitFeedsReady(5_000)
            siteEngine.dropLoadingCache()
        },
    )

    init {
        lookupScope.launch {
            settings.flow.collect { snapshot ->
                settingsSnapshot = snapshot
                safeBrowsingKeySnapshot = snapshot.safeBrowsingKey
            }
        }
        lookupScope.launch {
            blockedNumbers.collect { rows -> blockedNumberSnapshot = rows.map { it.number } }
        }
        lookupScope.launch {
            allowedNumbers.collect { rows -> allowedNumberSnapshot = rows.map { it.number } }
        }
    }

    fun lookupBacklogCount(): Int = verifyQueue.backlogCount()
    fun lookupPeakConcurrent(): Int = verifyQueue.peakConcurrent()

    fun verifySiteLater(url: String, onDone: suspend (com.squeezecoin.pandorashield.engine.SiteReport) -> Unit) {
        verifyQueue.submit(url) { report ->
            onDone(report)
            if (needsRetry(report)) scheduleRetry(url, onDone)
        }
    }

    private fun scheduleRetry(
        url: String,
        onDone: suspend (com.squeezecoin.pandorashield.engine.SiteReport) -> Unit,
    ) {
        retryScheduler.schedule(url, onDone)
    }

    private fun needsRetry(report: com.squeezecoin.pandorashield.engine.SiteReport): Boolean =
        report.label == com.squeezecoin.pandorashield.engine.SiteLabel.NOT_VERIFIED ||
            report.why.contains("feeds loading") ||
            report.why.contains("retry queued") ||
            report.why.contains("list timeout") ||
            report.why.contains("feeds still loading") ||
            report.why.contains("destination not resolved") ||
            report.why.contains("offline lookalike check")

    suspend fun retryUnverifiedNow() = withContext(Dispatchers.IO) {
        if (!liveLookup.feedsNonEmpty()) return@withContext
        siteEngine.dropLoadingCache()
        val rows = com.squeezecoin.pandorashield.engine.LinkReceiptRepair.pending(db.receipts().all())
        rows.forEach { row ->
            val url = row.subject
            val host = com.squeezecoin.pandorashield.engine.Extractor.coalesceHost(url).ifBlank { url }
            val link = com.squeezecoin.pandorashield.engine.LinkReceiptRepair.foundLink(url)
            val sender = HomeStats.linkSender(row)
            rejudgeQueue.submit(url) { report ->
                com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "retry host=$host attempt=0")
                val result = siteScanResult(report, link, sender)
                replaceLinkScan(row.receiptId, result, row.packageName.orEmpty())
                com.squeezecoin.pandorashield.engine.PandoraLog.i(
                    "PandoraLink",
                    "retry host=$host attempt=0 outcome=${report.headline()} why=${report.why}",
                )
            }
        }
    }

    suspend fun replaceLinkScan(receiptId: String, result: ScanResult, packageName: String) = withContext(Dispatchers.IO) {
        val existing = db.receipts().byId(receiptId) ?: return@withContext
        val eng = localEngine()
        val cleanedReason = com.squeezecoin.pandorashield.engine.LinkReceiptRepair.clearLoadingLabels(
            result.reason,
            result.headline,
            result.gate.name,
        )
        val (json, _) = eng.receiptFor(result.copy(reason = cleanedReason), receiptId = receiptId)
        json.put("source_kind", "NOTIFY_LINK")
        json.put("package_name", packageName)
        json.put("reason", cleanedReason)
        val hash = com.squeezecoin.pandorashield.engine.ReceiptCanonical.hashReceipt(json)
        db.receipts().insert(
            existing.copy(
                hash = hash,
                gate = result.gate.name,
                pandoraVerdict = result.pandoraVerdict,
                subject = result.subject,
                reason = cleanedReason,
                headline = result.headline,
                json = json.toString(),
                flagged = result.gate.name == "HOLD" || result.gate.name == "BLOCK",
            ),
        )
    }

    fun verifySiteAsync(host: String) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                val report = verifySite("https://$host")
                com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "dns verdict host=$host verdict=${report.headline()}")
            } catch (error: Exception) {
                com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "dns verify failed host=$host ${error.message}")
            }
        }
    }

    fun siteScanResult(
        report: com.squeezecoin.pandorashield.engine.SiteReport,
        link: com.squeezecoin.pandorashield.engine.FoundLink,
        sender: String?,
    ): com.squeezecoin.pandorashield.engine.ScanResult {
        val base = com.squeezecoin.pandorashield.engine.ScanResult(
            kind = ScanKind.LINK,
            subject = report.finalUrl,
            gate = report.gate(),
            headline = report.headline(),
            pandoraVerdict = com.squeezecoin.pandorashield.engine.VerdictMapper.pandoraFromGate(report.gate()),
            reason = "WHY: ${report.why.ifBlank { report.receiptText() }}",
            nextStep = when (report.label) {
                com.squeezecoin.pandorashield.engine.SiteLabel.LEGIT -> "No action."
                com.squeezecoin.pandorashield.engine.SiteLabel.NO_RED_FLAGS ->
                    "No red flags found. This host is not on the Pandora safe list."
                else -> "Do not open this link until you trust the site."
            },
            flags = emptyList(),
        )
        val applied = com.squeezecoin.pandorashield.engine.LinkRisk.apply(base, link, sender)
        val gate = when {
            report.gate() == com.squeezecoin.pandorashield.engine.GateVerdict.BLOCK ||
                applied.gate == com.squeezecoin.pandorashield.engine.GateVerdict.BLOCK ->
                com.squeezecoin.pandorashield.engine.GateVerdict.BLOCK
            report.gate() == com.squeezecoin.pandorashield.engine.GateVerdict.HOLD ||
                applied.gate == com.squeezecoin.pandorashield.engine.GateVerdict.HOLD ->
                com.squeezecoin.pandorashield.engine.GateVerdict.HOLD
            else -> report.gate()
        }
        val headline = when (gate) {
            com.squeezecoin.pandorashield.engine.GateVerdict.BLOCK -> "Scam blocked"
            com.squeezecoin.pandorashield.engine.GateVerdict.HOLD ->
                if (report.gate() == com.squeezecoin.pandorashield.engine.GateVerdict.HOLD) report.headline() else "Suspicious"
            else -> report.headline()
        }
        return applied.copy(
            gate = gate,
            headline = headline,
            pandoraVerdict = com.squeezecoin.pandorashield.engine.VerdictMapper.pandoraFromGate(gate),
            subject = link.url,
            reason = "WHY: ${report.why.ifBlank { report.receiptText() }} · " + applied.reason + " · " + report.receiptText(),
        )
    }

    suspend fun storeNotificationScan(
        packageName: String,
        postTime: Long,
        title: String?,
        text: String,
        links: List<String>,
        verdict: String,
        dedupeKey: String,
    ) {
        storeNotificationLog(packageName, postTime, null, dedupeKey, dedupeKey, title, text, links, verdict)
    }

    suspend fun storeNotificationLog(
        packageName: String,
        postTime: Long,
        category: String?,
        textHash: String,
        dedupeKey: String,
        title: String?,
        text: String,
        links: List<String> = emptyList(),
        verdict: String = "No link found",
    ) {
        val eng = localEngine()
        val result = com.squeezecoin.pandorashield.engine.ScanResult(
            kind = ScanKind.LINK,
            subject = title?.takeIf { it.isNotBlank() } ?: packageName,
            gate = com.squeezecoin.pandorashield.engine.GateVerdict.INCOMPLETE,
            headline = "Not verified yet",
            pandoraVerdict = "INSUFFICIENT EVIDENCE",
            reason = "App $packageName · sender ${title ?: "unknown"} · links ${links.ifEmpty { listOf("none") }.joinToString()} · $verdict",
            nextStep = "No action.",
            flags = emptyList(),
        )
        val (json, hash) = eng.receiptFor(result)
        json.put("package_name", packageName)
        json.put("post_time", postTime)
        json.put("category", category ?: "")
        json.put("text_hash", textHash)
        json.put("title_present", !title.isNullOrBlank())
        json.put("text_present", text.isNotBlank())
        val canonHash = com.squeezecoin.pandorashield.engine.ReceiptCanonical.hashReceipt(json)
        db.receipts().insert(
            ReceiptEntity(
                receiptId = json.getString("receipt_id"),
                hash = canonHash,
                kind = "LINK",
                gate = "PASS",
                pandoraVerdict = "CLEAN",
                subject = result.subject,
                reason = result.reason,
                headline = result.headline,
                json = json.toString(),
                sourceKind = "NOTIFY_ALL",
                flagged = false,
                dedupeKey = dedupeKey,
                capabilityBadge = "WARN_ONLY",
                packageName = packageName,
            ),
        )
        increment("links_scanned")
    }

    suspend fun scanDomainAndStore(host: String, kind: ScanKind): Pair<ScanResult, ReceiptEntity> {
        val eng = localEngine()
        val result = eng.scanDomain(host, kind)
        val stored = store(result, eng, "DNS")
        if (kind == ScanKind.DNS && result.gate.name == "BLOCK") increment("domains_blocked")
        return result to stored
    }

    suspend fun storeCall(
        result: ScanResult,
        sourceKind: String = "PSTN_CALL",
        dedupeKey: String? = null,
        packageName: String? = null,
        createdAt: Long = System.currentTimeMillis(),
        sessionId: Long? = null,
    ): ReceiptEntity? {
        if (com.squeezecoin.pandorashield.call.CallStatusFilter.isStatusCallRow(result.subject, result.reason, result.headline)) {
            return null
        }
        if (com.squeezecoin.pandorashield.call.CallJunkFilter.isDiscordChannelMessage(result.subject) ||
            com.squeezecoin.pandorashield.call.CallJunkFilter.isDiscordChannelMessage(result.reason) ||
            com.squeezecoin.pandorashield.call.VoipCallParser.isChatSummaryText(result.subject) ||
            result.subject.equals(com.squeezecoin.pandorashield.call.VoipCallParser.UNKNOWN_CALLER, ignoreCase = true) &&
            (result.reason.contains("summary", ignoreCase = true) || result.headline.contains("missed", ignoreCase = true))
        ) {
            return null
        }
        if (!dedupeKey.isNullOrBlank()) {
            val same = db.receipts().byDedupe(dedupeKey)
            // A reused alert id from an earlier process must not reuse that older call's row or timestamp.
            if (same != null && System.currentTimeMillis() - same.createdAt <= 120_000L) return same
        }
        if (sourceKind != "PSTN_CALL" && sourceKind != "VOIP_CALL") {
            val duplicate = com.squeezecoin.pandorashield.call.CallDedupe.isDuplicate(
                result.subject,
                sourceKind,
                result.gate.name,
                result.reason,
                System.currentTimeMillis(),
                db.receipts().callRows(),
            )
            if (duplicate != null) return duplicate
        }
        val eng = localEngine()
        val stored = store(
            result,
            eng,
            sourceKind,
            dedupeKey,
            packageName,
            createdAt = createdAt,
            sessionId = sessionId,
        )
        increment("calls_screened")
        return stored
    }

    suspend fun updateCall(receiptId: String, result: ScanResult, packageName: String?): ReceiptEntity? = withContext(Dispatchers.IO) {
        val existing = db.receipts().byId(receiptId) ?: return@withContext null
        val eng = localEngine()
        val (json, _) = eng.receiptFor(result, receiptId = receiptId)
        json.put("source_kind", existing.sourceKind)
        json.put("flagged", result.gate.name == "HOLD" || result.gate.name == "BLOCK")
        if (!packageName.isNullOrBlank()) json.put("package_name", packageName)
        val hash = com.squeezecoin.pandorashield.engine.ReceiptCanonical.hashReceipt(json)
        val updated = existing.copy(
            hash = hash,
            gate = result.gate.name,
            pandoraVerdict = result.pandoraVerdict,
            subject = result.subject,
            reason = result.reason,
            headline = result.headline,
            json = json.toString(),
            flagged = result.gate.name == "HOLD" || result.gate.name == "BLOCK",
            packageName = packageName ?: existing.packageName,
        )
        db.receipts().insert(updated)
        updated
    }

    suspend fun repairCallHistory(contacts: List<com.squeezecoin.pandorashield.call.ContactNameRecord>) = withContext(Dispatchers.IO) {
        val plan = com.squeezecoin.pandorashield.call.CallHistoryRepair.plan(db.receipts().all(), contacts)
        plan.deleteIds.forEach { db.receipts().delete(it) }
        plan.updates.forEach { db.receipts().insert(it) }
    }

    suspend fun rejudgeUnverifiedLinks() = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        refreshScamFeeds()
        val ready = liveLookup.awaitFeedsReady()
        if (!ready) {
            com.squeezecoin.pandorashield.engine.PandoraLog.i("PandoraLink", "feeds not ready, rejudge deferred")
            return@withContext
        }
        siteEngine.dropLoadingCache()
        com.squeezecoin.pandorashield.engine.PandoraLog.i(
            "PandoraLink",
            liveLookup.feedReadyLine(System.currentTimeMillis() - started),
        )
        val rows = com.squeezecoin.pandorashield.engine.LinkReceiptRepair.pending(db.receipts().all())
        rows.chunked(REJUDGE_CAP).forEach { chunk ->
            kotlinx.coroutines.coroutineScope {
                chunk.map { row ->
                    launch {
                        val url = row.subject
                        val link = com.squeezecoin.pandorashield.engine.LinkReceiptRepair.foundLink(url)
                        val sender = HomeStats.linkSender(row)
                        val report = verifySite(url)
                        val host = com.squeezecoin.pandorashield.engine.Extractor.coalesceHost(url).ifBlank { url }
                        com.squeezecoin.pandorashield.engine.PandoraLog.i(
                            "PandoraLink",
                            "rejudge host=$host result=${report.headline()}",
                        )
                        replaceLinkScan(row.receiptId, siteScanResult(report, link, sender), row.packageName.orEmpty())
                        if (needsRetry(report)) {
                            scheduleRetry(url) { next ->
                                replaceLinkScan(row.receiptId, siteScanResult(next, link, sender), row.packageName.orEmpty())
                            }
                        }
                    }
                }.forEach { it.join() }
            }
        }
    }

    suspend fun addAllowDomain(domain: String) {
        db.allow().insert(AllowDomain(domain = domain.trim().lowercase()))
    }

    suspend fun removeAllowDomain(domain: String) = db.allow().delete(domain)

    suspend fun addBlockDomain(domain: String) {
        db.blocked().insert(BlockedDomain(domain = domain.trim().lowercase(), source = "user"))
    }

    suspend fun removeUserBlockDomain(domain: String) = db.blocked().deleteUser(domain)

    suspend fun addNumber(number: String, type: String) {
        db.numbers().insert(UserNumber(number = number.trim(), listType = type))
    }

    suspend fun removeNumber(number: String, type: String) = db.numbers().delete(number, type)

    suspend fun blockedDomains(): List<String> = db.blocked().allDomains()
    suspend fun allowDomains(): List<String> = db.allow().allDomains()
    suspend fun blockNumbers(): List<String> = db.numbers().numbers("block")
    suspend fun allowNumbers(): List<String> = db.numbers().numbers("allow")

    suspend fun exportReceiptsJson(): String {
        val arr = JSONArray()
        db.receipts().all().forEach { row ->
            arr.put(
                JSONObject()
                    .put("receipt", JSONObject(row.json))
                    .put("sha256", row.hash),
            )
        }
        return JSONObject()
            .put("source", "pandora-mobile-shield")
            .put("exported_at", System.currentTimeMillis())
            .put("receipts", arr)
            .toString(2)
    }

    private suspend fun store(
        result: ScanResult,
        eng: PandoraEngine,
        sourceKind: String = sourceKindFor(result.kind),
        dedupeKey: String? = null,
        packageName: String? = null,
        inputSource: String? = null,
        createdAt: Long = System.currentTimeMillis(),
        sessionId: Long? = null,
    ): ReceiptEntity {
        val (json, hash) = eng.receiptFor(result)
        json.put("source_kind", sourceKind)
        if (sessionId != null) json.put("session_id", sessionId)
        if (result.kind == ScanKind.CALL) json.put("ring_started_at", createdAt)
        json.put("flagged", result.gate.name == "HOLD" || result.gate.name == "BLOCK")
        if (!inputSource.isNullOrBlank()) com.squeezecoin.pandorashield.engine.ReceiptInputSource.stamp(json, inputSource)
        if (!packageName.isNullOrBlank()) json.put("package_name", packageName)
        val canonHash = com.squeezecoin.pandorashield.engine.ReceiptCanonical.hashReceipt(json)
        val row = ReceiptEntity(
            receiptId = json.getString("receipt_id"),
            hash = canonHash,
            kind = result.kind.name,
            gate = result.gate.name,
            pandoraVerdict = result.pandoraVerdict,
            subject = result.subject,
            reason = result.reason,
            headline = result.headline,
            json = json.toString(),
            createdAt = createdAt,
            sourceKind = sourceKind,
            flagged = result.gate.name == "HOLD" || result.gate.name == "BLOCK",
            dedupeKey = dedupeKey,
            capabilityBadge = if (sourceKind == "PSTN_CALL" || sourceKind == "DNS") "CAN_BLOCK" else "WARN_ONLY",
            packageName = packageName,
        )
        db.receipts().insert(row)
        return row
    }

    private fun sourceKindFor(kind: ScanKind): String = when (kind) {
        ScanKind.DNS -> "DNS"
        ScanKind.CALL -> "PSTN_CALL"
        ScanKind.LINK -> "NOTIFY_ALL"
        else -> kind.name
    }

    private suspend fun bump(kind: ScanKind) {
        when (kind) {
            ScanKind.LINK -> increment("links_scanned")
            ScanKind.CA, ScanKind.SHARE, ScanKind.CLIPBOARD, ScanKind.MANUAL, ScanKind.TX -> increment("cas_checked")
            ScanKind.DNS -> increment("domains_blocked")
            ScanKind.CALL -> increment("calls_screened")
        }
    }

    private suspend fun increment(key: String) {
        val cur = db.counters().get(key) ?: 0
        db.counters().put(CounterEntity(key, cur + 1))
    }

    private fun vitalsClient(s: ShieldSettings): TokenVitalsClient = when {
        s.paidCoinGecko && s.coinGeckoKey.isNotBlank() -> CoinGeckoProClient(s.coinGeckoKey)
        s.freeVitals -> CompositeVitalsClient(
            cache = VitalsCache(File(context.filesDir, "vitals-cache.json")),
            genesisStore = RoomGenesisStore(db),
        )
        else -> LocalOnlyVitalsClient()
    }

    private fun engineClient(s: ShieldSettings): PandoraEngineClient =
        if (s.paidPandoraMcp && s.mcpUrl.isNotBlank() && s.mcpToken.isNotBlank()) {
            PandoraMcpClient(s.mcpUrl, s.mcpToken)
        } else {
            NullEngineClient()
        }

    companion object {
        const val REGISTRY_SYNC_URL =
            "https://raw.githubusercontent.com/carlitos973/pandora-mobile-shield/cursor/call-alert-trusted-80b5/app/src/main/assets/official-domains.json"

        fun gateRank(gate: GateVerdict): Int = when (gate) {
            GateVerdict.BLOCK -> 4
            GateVerdict.HOLD, GateVerdict.INCOMPLETE -> 3
            GateVerdict.ISSUER -> 2
            GateVerdict.CLEAR -> 1
            GateVerdict.PASS -> 0
        }

        const val BACKLOG_CAP = 48
        const val REJUDGE_CAP = 4
    }
}
