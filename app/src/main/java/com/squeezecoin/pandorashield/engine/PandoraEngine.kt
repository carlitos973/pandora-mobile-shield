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
                gate = GateVerdict.PASS
                reason = "No scam or drainer rule matched this domain."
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

    suspend fun scanMint(mint: String, kind: ScanKind): ScanResult {
        val flags = mutableListOf<Flag>()
        val gaps = mutableListOf<String>()
        if (!Extractor.isSolanaAddress(mint)) {
            return hold(kind, mint, "Not a Solana address (expected base58, 32-44 characters).")
        }
        if (knownBadMints.any { it.equals(mint, ignoreCase = false) }) {
            flags += Flag("red", "known_bad_mint", "This mint is on Pandora's local known-bad list.", "local")
        }
        val vitals = try {
            vitalsClient.fetch(mint)
        } catch (e: Exception) {
            TokenVitals(mint, source = vitalsClient.name, gaps = listOf("Vitals fetch failed (${e.javaClass.simpleName})."))
        }
        gaps += vitals.gaps
        flags += TokenRules.flags(vitals)
        val engine = try {
            engineClient.trace(vitals.symbol ?: mint.take(8))
        } catch (e: Exception) {
            EngineTrace(false, engineClient.name, e.javaClass.simpleName)
        }
        flags += TokenRules.engineFlags(engine)
        if (!engine.available) gaps += "Pandora engine scam-program trace not included: ${engine.reason ?: "not run"}."
        val coreMissing = listOf(vitals.firstPoolAgeHours, vitals.liquidityUsd).count { it == null }
        val (pandora, gate) = if (flags.any { it.level == "red" }) {
            "HIGH RISK" to GateVerdict.BLOCK
        } else {
            VerdictMapper.tokenLevel(flags, if (vitals.source == "local" || vitals.source == "none") 0 else coreMissing)
        }
        val incomplete = pandora == "INSUFFICIENT EVIDENCE"
        val reason = when {
            incomplete -> (gaps.ifEmpty { listOf("Age and liquidity were not returned by any free source.") }).joinToString(" ")
            else -> flags.filter { it.level == "red" || it.level == "amber" }
                .joinToString(" ") { it.text }
                .ifBlank { "No red flags found on the data available. No red flags does not mean safe." }
        }
        return ScanResult(
            kind = kind,
            subject = mint,
            gate = gate,
            headline = VerdictMapper.headline(gate, incomplete),
            pandoraVerdict = pandora,
            reason = reason,
            nextStep = VerdictMapper.nextStep(gate, kind),
            flags = flags,
            vitals = vitals,
            engine = engine,
            gaps = gaps,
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

    fun receiptFor(result: ScanResult, now: Instant = Instant.now()): Pair<JSONObject, String> {
        val id = "PBM-" + UUID.randomUUID().toString().replace("-", "").take(12).uppercase()
        val checked = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(ZoneOffset.UTC).format(now)
        val layers = JSONObject()
            .put("dns", if (result.kind == ScanKind.DNS) "ran" else "idle")
            .put("link", if (result.kind == ScanKind.LINK) "ran" else "idle")
            .put("call", if (result.kind == ScanKind.CALL) "ran" else "idle")
            .put("ca", if (result.kind == ScanKind.CA || result.kind == ScanKind.SHARE || result.kind == ScanKind.CLIPBOARD) "ran" else "idle")
            .put("local_blocklist", "ran")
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
                    .put("liquidity_usd", v.liquidityUsd)
                    .put("first_pool_age_hours", v.firstPoolAgeHours)
                    .put("holders_count", v.holdersCount)
                    .put("mint_authority", v.mintAuthority)
                    .put("freeze_authority", v.freezeAuthority)
                    .put("developer_holding_pct", v.developerHoldingPct)
                    .put("source", v.source),
            )
        }
        if (result.gaps.isNotEmpty()) obj.put("gaps", JSONArray(result.gaps))
        val hash = ReceiptCanonical.hashReceipt(obj)
        return obj to hash
    }

    private fun worst(results: List<ScanResult>): ScanResult {
        val rank = mapOf(GateVerdict.BLOCK to 3, GateVerdict.HOLD to 2, GateVerdict.PASS to 1)
        return results.maxBy { rank[it.gate] ?: 0 }
    }

    private fun hold(kind: ScanKind, subject: String, reason: String) = ScanResult(
        kind = kind,
        subject = subject,
        gate = GateVerdict.HOLD,
        headline = "NOT ENOUGH DATA",
        pandoraVerdict = "INSUFFICIENT EVIDENCE",
        reason = reason,
        nextStep = VerdictMapper.nextStep(GateVerdict.HOLD, kind),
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
    }
}
