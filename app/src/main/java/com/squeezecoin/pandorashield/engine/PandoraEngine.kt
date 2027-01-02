package com.squeezecoin.pandorashield.engine

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * On-device Pandora gate: local blocklist + heuristics first, optional free
 * vitals, paid engines only when explicitly enabled.
 */
class PandoraEngine(
    private val blocklist: () -> Collection<String>,
    private val allowlist: () -> Collection<String>,
    private val knownBadMints: Collection<String> = KNOWN_BAD_MINTS,
    private val vitalsClient: TokenVitalsClient = LocalOnlyVitalsClient(),
    private val engineClient: PandoraEngineClient = NullEngineClient(),
    private val txSimulator: TxSimulator? = null,
) {
    suspend fun scanText(text: String, kind: ScanKind): ScanResult {
        val tx = txSimulator?.inspect(text)
        if (tx != null) return scanTx(text, kind, tx)
        val extracted = Extractor.extract(text)
        if (extracted.isEmpty()) {
            val host = Extractor.hostOf(text)
            if (host != null) return scanDomain(host, kind)
            if (Extractor.isSolanaAddress(text.trim())) return scanMint(text.trim(), kind)
            return hold(kind, text.take(120), "Nothing scannable found (no URL, domain, or Solana address).")
        }
        val results = extracted.map { item ->
            when (item.kind) {
                ItemKind.URL, ItemKind.DOMAIN -> scanDomain(Extractor.hostOf(item.value) ?: item.value, kind)
                ItemKind.SOLANA_ADDRESS -> scanMint(item.value, kind)
                ItemKind.EVM_ADDRESS -> scanEvm(item.value, kind)
                ItemKind.SERIALIZED_TX -> hold(kind, item.value.take(24), "Serialized transaction was not decoded.")
            }
        }
        return worst(results).copy(extracted = extracted)
    }

    fun scanDomain(host: String, kind: ScanKind): ScanResult {
        val match = DomainMatcher.match(host, blocklist(), allowlist())
        val flags = mutableListOf<Flag>()
        val gate: GateVerdict
        val reason: String
        when {
            match.allowed -> {
                gate = GateVerdict.PASS
                reason = "On your allow-list."
                flags += Flag("ok", "allowlist", reason, "local")
            }
            match.blocked -> {
                gate = GateVerdict.BLOCK
                reason = match.reason ?: "Blocked domain"
                flags += Flag("red", "blocked_domain", reason, "local")
            }
            else -> {
                gate = GateVerdict.INCOMPLETE
                reason = "No local rule matched. Live checks did not run."
                flags += Flag("ok", "domain_clear", reason, "local")
            }
        }
        return ScanResult(
            kind = kind,
            subject = Extractor.normalizeHost(host),
            gate = gate,
            headline = VerdictMapper.headline(gate),
            pandoraVerdict = VerdictMapper.pandoraFromGate(gate),
            reason = reason,
            nextStep = VerdictMapper.nextStep(gate, kind),
            flags = flags,
        )
    }

    suspend fun scanMint(mint: String, kind: ScanKind): ScanResult =
        scanMintProgressive(mint, kind) {}

    suspend fun scanMintProgressive(
        mint: String,
        kind: ScanKind,
        onUpdate: suspend (ScanResult) -> Unit,
    ): ScanResult {
        if (!Extractor.isSolanaAddress(mint)) {
            return hold(kind, mint, "Not a Solana address (expected base58, 32-44 characters).")
        }
        var latest = hold(kind, mint, "Checking safety vitals.")
        try {
            vitalsClient.fetchProgressive(mint) { vitals ->
                latest = judgeMint(mint, kind, vitals)
                onUpdate(latest)
            }
        } catch (e: Exception) {
            latest = judgeMint(
                mint,
                kind,
                TokenVitals(mint, source = vitalsClient.name, gaps = listOf("Vitals fetch failed (${e.javaClass.simpleName}).")),
            )
            onUpdate(latest)
        }
        return latest
    }

    private suspend fun judgeMint(mint: String, kind: ScanKind, vitals: TokenVitals): ScanResult {
        val flags = mutableListOf<Flag>()
        val gaps = mutableListOf<String>()
        if (knownBadMints.any { it.equals(mint, ignoreCase = false) }) {
            flags += Flag("red", "known_bad_mint", "This mint is on Pandora's local known-bad list.", "local")
        }
        gaps += vitals.gaps
        flags += TokenRules.flags(confirmedOnly(vitals))
        val engine = try {
            engineClient.trace(vitals.symbol ?: mint.take(8))
        } catch (e: Exception) {
            EngineTrace(false, engineClient.name, e.javaClass.simpleName)
        }
        flags += TokenRules.engineFlags(engine)
        if (!engine.available) gaps += "Pandora engine scam-program trace not included: ${engine.reason ?: "not run"}."
        val judged = confirmedOnly(vitals)
        fun confirmed(field: String) = vitals.checks.any { it.field == field && it.status == "confirmed" }
        val gatingConfirmed = listOf("liquidity", "price", "supply", "fdv", "mint authority", "freeze authority", "top10").all { confirmed(it) }
        val safetyPending = vitals.pendingFields.any { it in SAFETY_FIELDS } || !gatingConfirmed
        val coreMissing = when {
            vitals.source == "local" || vitals.source == "none" -> 0
            safetyPending -> 2
            else -> 0
        }
        val issuer = LiquidityMath.issuerName(mint)
        val (pandora, gate) = when {
            flags.any { it.level == "red" } -> "HIGH RISK" to GateVerdict.BLOCK
            !gatingConfirmed -> "VERIFYING" to GateVerdict.INCOMPLETE
            issuer != null -> "ISSUER-CONTROLLED STABLECOIN" to GateVerdict.ISSUER
            else -> VerdictMapper.tokenLevel(flags, coreMissing)
        }
        fun unconfirmed(field: String) = vitals.checks.any { it.field == field && it.status != "confirmed" }
        if (unconfirmed("liquidity") || vitals.liquidityUsd == null && vitals.checks.isNotEmpty()) {
            flags += Flag("info", "liquidity_unconfirmed", "Liquidity check could not be confirmed.", "accuracy")
        }
        if (unconfirmed("age hours")) flags += Flag("info", "age_unconfirmed", "Token age check could not be confirmed.", "accuracy")
        if (unconfirmed("mint authority")) flags += Flag("info", "mint_unconfirmed", "Mint authority check could not be confirmed.", "accuracy")
        if (unconfirmed("freeze authority")) flags += Flag("info", "freeze_unconfirmed", "Freeze authority check could not be confirmed.", "accuracy")
        val incomplete = pandora == "INSUFFICIENT EVIDENCE" || pandora == "VERIFYING"
        val reason = when {
            pandora == "VERIFYING" -> "Safety checks are still verifying."
            gate == GateVerdict.ISSUER -> flags.filter { it.code == "mint_authority" || it.code == "freeze_authority" }
                .joinToString(" ") { it.text }
                .ifBlank { "$issuer can mint and freeze this stablecoin by design." }
            incomplete -> (gaps.ifEmpty { listOf("Confirmed liquidity, price, supply, and authorities are required before a verdict.") }).joinToString(" ")
            else -> flags.filter { it.level == "red" || it.level == "amber" }
                .joinToString(" ") { it.text }
                .ifBlank { "No red flags found on the data available. No red flags does not mean safe." }
        }
        return ScanResult(
            kind = kind,
            subject = mint,
            gate = gate,
            headline = when {
                pandora == "VERIFYING" -> "CHECKING"
                gate == GateVerdict.ISSUER -> "ISSUER-CONTROLLED STABLECOIN"
                else -> VerdictMapper.headline(gate, incomplete)
            },
            pandoraVerdict = pandora,
            reason = reason,
            nextStep = VerdictMapper.nextStep(gate, kind),
            flags = flags,
            vitals = vitals,
            engine = engine,
            gaps = gaps,
            checksComplete = vitals.pendingFields.isEmpty() && gatingConfirmed,
        )
    }

    private fun scanTx(text: String, kind: ScanKind, sim: TxSimulation): ScanResult {
        val urls = Extractor.domains(text)
        val blocked = urls.map { scanDomain(it, kind) }.filter { it.gate == GateVerdict.BLOCK }
        val (gate, pandora) = TxSimulator().gate(sim, blocked.isNotEmpty())
        val flags = sim.findings.map { Flag(it.level, it.code, it.text, "tx") } +
            blocked.map { Flag("red", "blocked_domain", it.reason, "local") }
        val reason = flags.filter { it.level == "red" || it.level == "amber" }.joinToString(" ") { it.text }
            .ifBlank { "Simulation found no drainer-style instruction. No red flags does not mean safe." }
        return ScanResult(
            kind = if (kind == ScanKind.MANUAL || kind == ScanKind.SHARE || kind == ScanKind.CLIPBOARD) ScanKind.TX else kind,
            subject = sim.feePayer ?: "serialized transaction",
            gate = gate,
            headline = VerdictMapper.headline(gate),
            pandoraVerdict = pandora,
            reason = reason,
            nextStep = VerdictMapper.nextStep(gate, ScanKind.TX),
            flags = flags,
            tx = sim,
            gaps = listOfNotNull(sim.simulationError),
        )
    }

    fun scanEvm(addr: String, kind: ScanKind): ScanResult {
        return ScanResult(
            kind = kind,
            subject = addr,
            gate = GateVerdict.HOLD,
            headline = "CAUTION",
            pandoraVerdict = "WATCH",
            reason = "EVM address found. Pandora Mobile Shield's on-chain vitals are Solana-first; treat unexpected 0x addresses in Solana chats as a look-alike trick (see the Aug 14 receipt).",
            nextStep = "Confirm the chain and the official contract before you sign.",
            flags = listOf(Flag("amber", "evm_in_solana_context", "0x address in a message. Verify the chain.", "local")),
        )
    }

    fun receiptFor(result: ScanResult, now: Instant = Instant.now(), receiptId: String? = null): Pair<JSONObject, String> {
        val id = receiptId?.takeIf { it.isNotBlank() }
            ?: ("PBM-" + UUID.randomUUID().toString().replace("-", "").take(12).uppercase())
        val checked = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC).format(now)
        val layers = JSONObject()
            .put("dns", if (result.kind == ScanKind.DNS) "ran" else "idle")
            .put("link", if (result.kind == ScanKind.LINK) "ran" else "idle")
            .put("call", if (result.kind == ScanKind.CALL) "ran" else "idle")
            .put("ca", if (result.kind == ScanKind.CA || result.vitals != null) "ran" else "idle")
            .put("local_blocklist", if (result.kind == ScanKind.LINK) "idle" else "ran")
            .put("vitals", result.vitals?.source ?: "not run")
            .put("pandora_engine", result.engine?.source ?: "not run")
        val signals = JSONArray()
        result.flags.forEach { signals.put(it.text) }
        val obj = JSONObject()
            .put("receipt_id", id)
            .put("mode", modeName(result.kind))
            .put("checked_at", checked)
            .put("verdict", result.pandoraVerdict)
            .put("gate", result.gate.name)
            .put("subject", result.subject)
            .put("headline", result.headline)
            .put("reason", result.reason)
            .put("next_step", result.nextStep)
            .put("signals", signals)
            .put("links", JSONArray(result.extracted.filter { it.kind == ItemKind.URL }.map { it.value }))
            .put("layers", layers)
            .put("source", "pandora-mobile-shield")
            .put("sample_data", false)
        result.vitals?.let { v ->
            obj.put(
                "vitals",
                JSONObject()
                    .put("mint", v.mint)
                    .put("symbol", v.symbol)
                    .put("name", v.name)
                    .put("liquidity_usd", vitalRecord(v, "liquidity", v.liquidityUsd))
                    .put("main_pool_usd", vitalRecord(v, "main pool", v.mainPoolLiquidityUsd))
                    .put("first_pool_age_hours", vitalRecord(v, "age hours", v.firstPoolAgeHours))
                    .put("launch_date", vitalRecord(v, "age hours", v.launchDate))
                    .put("launch_signature", v.launchSignature)
                    .put("main_pool_dex", v.mainPoolDex)
                    .put("main_pool_address", v.mainPoolAddress)
                    .put("lp_status", vitalRecord(v, "lp lock", v.lpStatus))
                    .put("holders_count", vitalRecord(v, "holders", v.holdersCount))
                    .put("supply", vitalRecord(v, "supply", v.supply))
                    .put("mint_authority", vitalRecord(v, "mint authority", v.mintAuthority))
                    .put("freeze_authority", vitalRecord(v, "freeze authority", v.freezeAuthority))
                    .put("price_usd", vitalRecord(v, "price", v.priceUsd))
                    .put("fdv_usd", vitalRecord(v, "fdv", v.fdvUsd))
                    .put("market_cap_usd", vitalRecord(v, "market cap", v.marketCapUsd))
                    .put("volume_h24_usd", vitalRecord(v, "volume", v.volumeH24Usd))
                    .put("top10_pct", vitalRecord(v, "top10", v.top10Pct))
                    .put("circulating_note", v.circulatingNote)
                    .put("developer_holding_pct", vitalRecord(v, "developer holding", v.developerHoldingPct))
                    .put("source", v.source)
                    .put(
                        "sources",
                        JSONArray(v.sources.map { JSONObject().put("name", it.name).put("ok", it.ok).put("detail", it.detail) }),
                    ),
            )
        }
        if (result.gaps.isNotEmpty()) obj.put("gaps", JSONArray(result.gaps))
        val hash = ReceiptCanonical.hashReceipt(obj)
        return obj to hash
    }

    private fun confirmedOnly(v: TokenVitals): TokenVitals {
        if (v.checks.isEmpty()) return v
        fun ok(field: String) = v.checks.any { it.field == field && it.status == "confirmed" }
        return v.copy(
            liquidityUsd = v.liquidityUsd.takeIf { ok("liquidity") },
            firstPoolAgeHours = v.firstPoolAgeHours.takeIf { ok("age hours") },
            holdersCount = v.holdersCount.takeIf { ok("holders") },
            mintAuthority = v.mintAuthority.takeIf { ok("mint authority") },
            freezeAuthority = v.freezeAuthority.takeIf { ok("freeze authority") },
            priceUsd = v.priceUsd.takeIf { ok("price") },
            developerHoldingPct = v.developerHoldingPct.takeIf { ok("developer holding") },
        )
    }

    private fun vitalRecord(v: TokenVitals, field: String, value: Any?): JSONObject {
        val check = v.checks.firstOrNull { it.field == field }
        val sources = JSONArray()
        if (check != null) {
            sources.put(check.sourceA)
            check.sourceB?.let { sources.put(it) }
        } else if (value != null) {
            sources.put(v.source)
        }
        val status = when {
            value == null -> "unconfirmed"
            check == null -> "unconfirmed"
            check.status == "confirmed" -> "confirmed"
            check.status == "feed" -> "market_feed"
            else -> "unconfirmed"
        }
        return JSONObject()
            .put("value", value ?: JSONObject.NULL)
            .put("status", status)
            .put("sources", sources)
    }

    private fun worst(results: List<ScanResult>): ScanResult {
        val rank = mapOf(GateVerdict.BLOCK to 5, GateVerdict.HOLD to 4, GateVerdict.INCOMPLETE to 3, GateVerdict.ISSUER to 2, GateVerdict.CLEAR to 1, GateVerdict.PASS to 1)
        return results.maxBy { rank[it.gate] ?: 0 }
    }

    private fun hold(kind: ScanKind, subject: String, reason: String) = ScanResult(
        kind = kind,
        subject = subject,
        gate = GateVerdict.INCOMPLETE,
        headline = "NOT ENOUGH DATA",
        pandoraVerdict = "INSUFFICIENT EVIDENCE",
        reason = reason,
        nextStep = VerdictMapper.nextStep(GateVerdict.INCOMPLETE, kind),
        flags = listOf(Flag("amber", "incomplete", reason, "local")),
        gaps = listOf(reason),
    )

    private fun modeName(kind: ScanKind) = when (kind) {
        ScanKind.DNS -> "Mobile DNS Shield"
        ScanKind.LINK -> "Mobile Link Scan"
        ScanKind.CALL -> "Mobile Call Screen"
        ScanKind.CA -> "Mobile CA Check"
        ScanKind.CLIPBOARD -> "Mobile Clipboard Check"
        ScanKind.SHARE -> "Mobile Share Check"
        ScanKind.MANUAL -> "Mobile Manual Check"
        ScanKind.TX -> "Mobile Transaction Simulation"
    }

    companion object {
        val KNOWN_BAD_MINTS = emptySet<String>()
        private val SAFETY_FIELDS = setOf("mint authority", "freeze authority", "liquidity", "price", "supply", "fdv", "top10")
    }
}
