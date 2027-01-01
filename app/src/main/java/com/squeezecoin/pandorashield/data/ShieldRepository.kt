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
import com.squeezecoin.pandorashield.engine.ScanKind
import com.squeezecoin.pandorashield.engine.ScanResult
import com.squeezecoin.pandorashield.engine.TokenVitalsClient
import kotlinx.coroutines.Dispatchers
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
        onUpdate: suspend (ScanResult) -> Unit,
    ): Pair<ScanResult, ReceiptEntity> = withContext(Dispatchers.IO) {
        val eng = engine()
        var stored: ReceiptEntity? = null
        val finalResult = eng.scanMintProgressive(mint, kind) { partial ->
            if (partial.checksComplete) {
                stored = store(partial, eng, sourceKindFor(kind))
                onUpdate(partial.copy(receiptId = stored!!.receiptId, receiptHash = stored!!.hash, receiptJson = stored!!.json))
            } else {
                onUpdate(partial)
            }
        }
        val row = stored ?: store(finalResult, eng, sourceKindFor(kind))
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
    ): Pair<ScanResult, ReceiptEntity> =
        withContext(Dispatchers.IO) {
            val eng = if (localOnly) localEngine() else engine()
            val scanned = eng.scanText(text, kind)
            val stored = store(scanned, eng, sourceKind, dedupeKey, packageName)
            bump(kind)
            scanned.copy(receiptId = stored.receiptId, receiptHash = stored.hash, receiptJson = stored.json) to stored
        }

    suspend fun receiptsSeen(dedupeKey: String): Boolean = db.receipts().byDedupe(dedupeKey) != null

    suspend fun storeNotificationLog(
        packageName: String,
        postTime: Long,
        category: String?,
        textHash: String,
        dedupeKey: String,
        title: String?,
        text: String,
    ) {
        val eng = localEngine()
        val result = com.squeezecoin.pandorashield.engine.ScanResult(
            kind = ScanKind.LINK,
            subject = packageName,
            gate = com.squeezecoin.pandorashield.engine.GateVerdict.PASS,
            headline = "Notification logged",
            pandoraVerdict = "CLEAN",
            reason = "Logged notification from $packageName. No link or contract address was present.",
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
                subject = packageName,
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
    ): ReceiptEntity? {
        if (com.squeezecoin.pandorashield.call.CallStatusFilter.isStatusCallRow(result.subject, result.reason, result.headline)) {
            return null
        }
        val now = System.currentTimeMillis()
        val duplicate = com.squeezecoin.pandorashield.call.CallDedupe.isDuplicate(
            result.subject,
            sourceKind,
            result.gate.name,
            result.reason,
            now,
            db.receipts().callRows(),
        )
        if (duplicate != null) {
            if (sourceKind == "VOIP_CALL" &&
                com.squeezecoin.pandorashield.call.VoipCallParser.weakCaller(duplicate.subject, duplicate.packageName?.let { com.squeezecoin.pandorashield.call.VoipCallParser.appName(it) }) &&
                !com.squeezecoin.pandorashield.call.VoipCallParser.weakCaller(result.subject, packageName?.let { com.squeezecoin.pandorashield.call.VoipCallParser.appName(it) })
            ) {
                return updateCall(duplicate.receiptId, result, packageName)
            }
            return duplicate
        }
        val eng = localEngine()
        val stored = store(result, eng, sourceKind, dedupeKey, packageName)
        increment("calls_screened")
        return stored
    }

    suspend fun updateCall(receiptId: String, result: ScanResult, packageName: String?): ReceiptEntity? = withContext(Dispatchers.IO) {
        val existing = db.receipts().byId(receiptId) ?: return@withContext null
        val eng = localEngine()
        val (json, _) = eng.receiptFor(result)
        json.put("source_kind", existing.sourceKind)
        json.put("flagged", result.gate.name != "PASS")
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
            flagged = result.gate.name != "PASS",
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
    ): ReceiptEntity {
        val (json, hash) = eng.receiptFor(result)
        json.put("source_kind", sourceKind)
        json.put("flagged", result.gate.name != "PASS")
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
            sourceKind = sourceKind,
            flagged = result.gate.name != "PASS",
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
}
