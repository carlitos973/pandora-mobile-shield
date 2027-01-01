package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.max

/**
 * Live check against the free GeckoTerminal, DexScreener, RugCheck, and
 * public Solana RPC endpoints. Prints every vital, its confirmation status,
 * sources, verdict, and whether confirmed liquidity matches DexScreener.
 */
class LiveMultiCaTest {
    @Test
    fun liveCasMatchFreeSources() = runBlocking {
        val pumps = freshPumpMints()
        assumeTrue("GeckoTerminal new_pools did not return 3 pump.fun mints", pumps.size == 3)

        val cases = NAMED + pumps.mapIndexed { i, mint -> "PUMP${i + 1}" to mint }
        val engine = PandoraEngine({ emptyList() }, { emptyList() }, vitalsClient = CompositeVitalsClient())
        val dex = DexScreenerClient()
        val rows = mutableListOf<String>()
        val failures = mutableListOf<String>()

        for ((label, mint) in cases) {
            val scan = engine.scanMint(mint, ScanKind.SHARE)
            val vitals = scan.vitals ?: fetchWithRetry(mint)
            val (receipt, hash) = engine.receiptFor(scan.copy(vitals = vitals))
            val dexSnap = dex.fetch(mint)
            val dexLiq = dexSnap.liquidityUsd
            val liqCheck = vitals.checks.firstOrNull { it.field == "liquidity" }
            val confirmedLiq = vitals.liquidityUsd.takeIf { liqCheck?.status == "confirmed" }
            val match = liquidityMatch(confirmedLiq, dexLiq)

            rows += reportRow(label, mint, vitals, scan, dexLiq, match, receipt, hash)
            File("/tmp/live-multi-ca.txt").writeText(rows.joinToString("\n\n"))
            if (label == "USDC") {
                rows += "Requested USDC address EPjFWvLd8DQ2vKkUdPsLp2Yrd2bfGCLRHeDJD98nDsrr is not a Solana account; freeze-authority check used Circle USDC $mint"
            }
            println(rows.last())

            if (vitals.priceUsd == null && vitals.liquidityUsd == null && vitals.mintAuthority == null) {
                failures += "$label $mint returned no price, liquidity, or mint authority. gaps=${vitals.gaps}"
            }
            if (match.startsWith("MISMATCH")) {
                failures += "$label confirmed liquidity ${vitals.liquidityUsd} vs DexScreener $dexLiq ($match)"
            }
            if (label in setOf("SQUEEZE", "BONK", "JUP", "WIF", "USDC")) {
                if (vitals.checks.none { it.field == "age hours" && it.status == "confirmed" } || vitals.launchDate == null) {
                    failures += "$label age/launch was not confirmed: ${vitals.checks.firstOrNull { it.field == "age hours" }?.note}"
                }
                if (vitals.checks.none { it.field == "top10" && it.status == "confirmed" }) {
                    failures += "$label top-10 was not confirmed: ${vitals.checks.firstOrNull { it.field == "top10" }?.note}"
                }
            }
            if (label == "SQUEEZE" && vitals.checks.none { it.field == "lp lock" && it.status == "confirmed" }) {
                failures += "SQUEEZE LP lock was not confirmed: ${vitals.lpStatus}"
            }
            if (label.startsWith("PUMP") && vitals.checks.none { it.field == "liquidity" && it.status == "confirmed" }) {
                failures += "$label liquidity was not confirmed: ${vitals.checks.firstOrNull { it.field == "liquidity" }?.note}"
            }
            if (label == "USDC") {
                if (vitals.freezeAuthority != "yes") {
                    failures += "USDC freeze authority is ${vitals.freezeAuthority}, expected yes"
                }
                if (scan.flags.none { it.code == "freeze_authority" }) {
                    failures += "USDC freeze authority was not flagged. flags=${scan.flags.map { it.code }}"
                }
                if (scan.gate == GateVerdict.PASS) {
                    failures += "USDC freeze authority is set, verdict must not be PASS"
                }
            }
            delay(1_500)
        }

        val report = buildString {
            appendLine("Live multi-CA validation")
            appendLine("pump.fun mints: ${pumps.joinToString()}")
            rows.forEach { appendLine(it); appendLine() }
            if (failures.isNotEmpty()) {
                appendLine("FAILURES")
                failures.forEach { appendLine(it) }
            }
        }
        val out = File("build/reports/live-multi-ca.txt")
        out.parentFile?.mkdirs()
        out.writeText(report)
        File("/tmp/live-multi-ca.txt").writeText(report)

        assertThat(failures).isEmpty()
    }

    private suspend fun fetchWithRetry(mint: String): TokenVitals {
        var last = CompositeVitalsClient().fetch(mint)
        repeat(2) {
            if (last.priceUsd != null || last.liquidityUsd != null || last.mintAuthority != null) return last
            delay(2_000)
            last = CompositeVitalsClient().fetch(mint)
        }
        return last
    }

    private suspend fun freshPumpMints(): List<String> {
        val found = LinkedHashSet<String>()
        for (page in 1..3) {
            val res = HttpJson.get("https://api.geckoterminal.com/api/v2/networks/solana/new_pools?page=$page")
            val data = res.json?.optJSONArray("data") ?: continue
            for (i in 0 until data.length()) {
                val item = data.optJSONObject(i) ?: continue
                val dex = item.optJSONObject("relationships")?.optJSONObject("dex")
                    ?.optJSONObject("data")?.optString("id").orEmpty()
                if (dex != "pump-fun" && dex != "pumpfun") continue
                val base = item.optJSONObject("relationships")?.optJSONObject("base_token")
                    ?.optJSONObject("data")?.optString("id").orEmpty()
                    .removePrefix("solana_")
                if (base.length in 32..44 && NAMED.none { it.second == base }) found += base
                if (found.size == 3) return found.toList()
            }
            delay(800)
        }
        return found.toList()
    }

    private fun liquidityMatch(confirmed: Double?, dex: Double?): String {
        if (confirmed == null) return "liquidity unconfirmed"
        if (dex == null) return "DexScreener liquidity unavailable"
        val denom = max(abs(confirmed), abs(dex)).coerceAtLeast(1e-9)
        val ratio = abs(confirmed - dex) / denom
        val pct = "%.1f".format(ratio * 100)
        return if (ratio <= 0.20) "yes ($pct% apart)" else "MISMATCH ($pct% apart)"
    }

    private fun reportRow(
        label: String,
        mint: String,
        vitals: TokenVitals,
        scan: ScanResult,
        dexLiq: Double?,
        match: String,
        receipt: JSONObject,
        hash: String,
    ): String {
        fun vital(field: String, value: Any?): String {
            val check = vitals.checks.firstOrNull { it.field == field }
            val status = when {
                value == null -> "unconfirmed"
                check?.status == "confirmed" -> "confirmed"
                else -> "unconfirmed"
            }
            val sources = listOfNotNull(check?.sourceA, check?.sourceB).joinToString("+").ifBlank { vitals.source }
            val shown = when (value) {
                is Double -> if (field == "price") LiquidityMath.formatPrice(value) else String.format(java.util.Locale.US, "%,.4f", value)
                else -> value?.toString() ?: "unavailable"
            }
            val pair = if (check?.valueB != null) " ${check.sourceA}=${check.valueA} ${check.sourceB}=${check.valueB}" else ""
            val why = check?.status?.takeIf { it != "confirmed" }?.let { " (${check.status})" } ?: ""
            return "$field=$shown [$status$why; $sources$pair]"
        }
        val receiptLiq = receipt.optJSONObject("vitals")?.optJSONObject("liquidity_usd")
        return listOf(
            "$label $mint ${vitals.symbol ?: "?"} ${vitals.name ?: "?"}",
            vital("price", vitals.priceUsd),
            vital("liquidity", vitals.liquidityUsd),
            "mainPool=${vitals.mainPoolLiquidityUsd} bondingCurve=${vitals.bondingCurveUsd} pools=${vitals.poolCount}/${vitals.totalPoolCount}",
            vital("age hours", vitals.firstPoolAgeHours),
            vital("holders", vitals.holdersCount),
            "top10=${vitals.checks.firstOrNull { it.field == "top10" }?.valueA ?: vitals.top10Pct}",
            vital("mint authority", vitals.mintAuthority),
            vital("freeze authority", vitals.freezeAuthority),
            vital("supply", vitals.supply),
            "launch=${vitals.launchDate} sig=${vitals.launchSignature}",
            vital("fdv", vitals.fdvUsd),
            vital("market cap", vitals.marketCapUsd),
            vital("main pool", vitals.mainPoolLiquidityUsd),
            "mainPoolDex=${vitals.mainPoolDex} addr=${vitals.mainPoolAddress}",
            vital("lp lock", vitals.lpStatus),
            vital("volume", vitals.volumeH24Usd),
            "top10 check=${vitals.checks.firstOrNull { it.field == "top10" }?.status}",
            "verdict=${scan.gate} ${scan.pandoraVerdict} ${scan.headline}",
            "flags=${scan.flags.joinToString { it.code }}",
            "dexScreenerLiquidity=$dexLiq confirmedLiquidityMatch=$match",
            "receiptLiquidity=${receiptLiq?.opt("value")} status=${receiptLiq?.optString("status")} hash=$hash",
            "sources=${vitals.sources.joinToString { "${it.name}:${if (it.ok) "ok" else it.detail}" }}",
            "gaps=${vitals.gaps.joinToString()}",
        ).joinToString(" | ")
    }

    companion object {
        val NAMED = listOf(
            "SQUEEZE" to "AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt",
            "BONK" to "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263",
            "JUP" to "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN",
            "WIF" to "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm",
            // Canonical Circle USDC. The address in the request is not a Solana account.
            "USDC" to "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
        )
    }
}
