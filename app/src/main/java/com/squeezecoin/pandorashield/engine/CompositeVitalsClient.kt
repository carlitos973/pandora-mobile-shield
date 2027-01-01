package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

class CompositeVitalsClient(
    private val gecko: GeckoTerminalClient = GeckoTerminalClient(),
    private val dex: DexScreenerClient = DexScreenerClient(),
    private val rpc: SolanaRpcClient = SolanaRpcClient(),
    private val rug: RugCheckClient = RugCheckClient(),
    private val cache: VitalsCache = VitalsCache(null),
    private val chain: PoolChainVerifier = PoolChainVerifier(rpc),
) : TokenVitalsClient {
    override val name = "free-composite"
    override val paid = false

    override suspend fun fetch(mint: String): TokenVitals = coroutineScope {
        val geckoD = async { gecko.fetch(mint) }
        val dexD = async { dex.fetch(mint) }
        val mintD = async { rpc.mintAccount(mint) }
        val supplyD = async { rpc.supply(mint) }
        val rugD = async { rug.fetch(mint) }

        val g = geckoD.await()
        val d = dexD.await()
        val m = mintD.await()
        val supply = supplyD.await()
        val r = rugD.await()
        val largest = rpc.largestAccounts(mint, supply.first ?: m.supply)

        val sources = mutableListOf<SourceStatus>()
        sources += SourceStatus("GeckoTerminal", g.ok, g.error ?: "ok")
        sources += SourceStatus("DexScreener", d.ok, d.error ?: "ok")
        sources += SourceStatus("Solana RPC mint", m.ok, m.error ?: "ok")
        sources += SourceStatus("Solana RPC supply", supply.first != null, supply.second ?: "ok")
        sources += SourceStatus("Solana RPC largest accounts", largest.ok, largest.error ?: "ok")
        sources += SourceStatus("RugCheck holders", r.holders.ok, r.holders.error ?: r.error ?: "ok")

        val top10 = largest.top10Pct ?: r.holders.top10Pct ?: g.top10Pct
        val gaps = sources.filter { !it.ok }.map { "${it.name} failed: ${it.detail}" }
        val tokenPrice = g.priceUsd ?: d.priceUsd
        val solPrice = solPriceUsd()
        val verifiedGecko = if (g.ok) chain.verify(g.pools, mint, tokenPrice, solPrice) else emptyList()
        val verifiedDex = if (d.ok) chain.verify(d.pools, mint, tokenPrice, solPrice) else emptyList()
        if (tokenPrice != null) sources += SourceStatus("On-chain pool vaults", verifiedGecko.any { it.onChainUsd != null } || verifiedDex.any { it.onChainUsd != null }, if (solPrice == null) "SOL price unavailable" else "ok")
        val dexLiq = if (d.ok) LiquidityMath.fromDex(verifiedDex.ifEmpty { d.pools }) else null
        val geckoLiq = if (g.ok) LiquidityMath.fromGecko(verifiedGecko.ifEmpty { g.pools }) else null
        val poolNotes = (verifiedGecko + verifiedDex).mapNotNull { p -> p.note?.let { "${p.name}: $it" } }.distinct()
        val excluded = verifiedGecko.mapNotNull { p ->
            when {
                LiquidityMath.isBondingCurve(p.dex) -> ExcludedPool(p.name, "Bonding curve, not tradable liquidity", p.reserveUsd, p.onChainUsd, informational = false)
                p.staleFeed -> ExcludedPool(p.name, "Stale feed value", p.reserveUsd, p.onChainUsd, informational = false)
                p.dead -> ExcludedPool(p.name, "Dead pool", p.reserveUsd, p.onChainUsd, informational = true)
                else -> null
            }
        }
        val liqCheck = AccuracyGate.numeric("liquidity", "DexScreener", dexLiq?.tradableUsd, "GeckoTerminal", geckoLiq?.tradableUsd) { "$" + String.format(java.util.Locale.US, "%,.0f", it) }
        val holderCheck = AccuracyGate.numeric(
            "holders",
            "GeckoTerminal",
            g.holdersCount?.takeIf { it > 0 }?.toDouble(),
            "RugCheck",
            r.holderCount?.takeIf { it > 0 }?.toDouble(),
        ) { String.format(java.util.Locale.US, "%,.0f", it) }
        val supplyCheck = AccuracyGate.numeric("supply", "Solana RPC", (supply.first ?: m.supply)?.toDoubleOrNull(), "RugCheck", r.supply?.toDoubleOrNull()) { String.format(java.util.Locale.US, "%,.0f", it) }
        val mintCheck = if (m.ok && m.mintAuthority != null) {
            m.mintAuthority to VitalCheck("mint authority", "confirmed", m.mintAuthority, "Solana RPC", m.mintAuthority, note = "Validated on-chain.")
        } else {
            AccuracyGate.authority("mint authority", "Solana RPC", m.mintAuthority, "RugCheck", r.mintAuthority)
        }
        val freezeCheck = if (m.ok && m.freezeAuthority != null) {
            m.freezeAuthority to VitalCheck("freeze authority", "confirmed", m.freezeAuthority, "Solana RPC", m.freezeAuthority, note = "Validated on-chain.")
        } else {
            AccuracyGate.authority("freeze authority", "Solana RPC", m.freezeAuthority, "RugCheck", r.freezeAuthority)
        }
        val onChainLiquidity = verifiedGecko.any { it.onChainUsd != null } || verifiedDex.any { it.onChainUsd != null }
        val priceCheck = AccuracyGate.numeric("price", "GeckoTerminal", g.priceUsd, "DexScreener", d.priceUsd)
        val ageCheck = AccuracyGate.numeric("age hours", "GeckoTerminal", g.firstPoolAgeHours, "DexScreener", d.firstPoolAgeHours)
        val liq = LiquidityMath.choose(dexLiq, geckoLiq)
        val liquidityCheck = if (onChainLiquidity && liq.tradableUsd != null) {
            VitalCheck("liquidity", "confirmed", "validated", "on-chain vaults", "validated", note = "Validated on-chain.")
        } else {
            liqCheck.second
        }
        val checks = listOf(liquidityCheck, holderCheck.second, supplyCheck.second, mintCheck.second, freezeCheck.second, priceCheck.second, ageCheck.second)
        val live = TokenVitals(
            mint = mint,
            name = g.name ?: d.name,
            symbol = g.symbol ?: d.symbol,
            imageUrl = g.imageUrl ?: d.imageUrl,
            priceUsd = priceCheck.first ?: g.priceUsd ?: d.priceUsd,
            fdvUsd = g.fdvUsd ?: d.fdvUsd,
            marketCapUsd = g.marketCapUsd ?: d.marketCapUsd,
            liquidityUsd = liq.tradableUsd ?: liqCheck.first,
            mainPoolLiquidityUsd = liq.mainPoolUsd,
            bondingCurveUsd = liq.bondingCurveUsd ?: g.bondingCurveUsd,
            volumeH24Usd = g.volumeH24Usd ?: d.volumeH24Usd,
            firstPoolAgeHours = ageCheck.first ?: g.firstPoolAgeHours ?: d.firstPoolAgeHours,
            poolCount = liq.activePools.takeIf { liq.totalPools > 0 },
            totalPoolCount = liq.totalPools.takeIf { it > 0 },
            holdersCount = holderCheck.first?.toInt() ?: g.holdersCount ?: r.holderCount,
            top10Pct = top10,
            mintAuthority = mintCheck.first ?: m.mintAuthority ?: r.mintAuthority ?: g.mintAuthority,
            freezeAuthority = freezeCheck.first ?: m.freezeAuthority ?: r.freezeAuthority ?: g.freezeAuthority,
            supply = supplyCheck.first?.let { String.format(java.util.Locale.US, "%.0f", it) } ?: supply.first ?: m.supply ?: r.supply,
            isHoneypot = g.isHoneypot,
            developerHoldingPct = g.developerHoldingPct,
            source = name,
            gaps = gaps + poolNotes.filter { it.contains("stale") || it.contains("dead") },
            sources = sources,
            checks = checks,
            excludedPools = excluded,
        )
        val usable = live.liquidityUsd != null || live.priceUsd != null || live.mintAuthority != null
        if (usable) {
            cache.put(live)
            ShieldLog.i("Vitals $mint liq=${live.liquidityUsd} age=${live.firstPoolAgeHours} holders=${live.holdersCount} mint=${live.mintAuthority}")
            return@coroutineScope live
        }
        val cached = cache.get(mint, maxAgeMs = Long.MAX_VALUE)
        if (cached != null) {
            ShieldLog.w("Live vitals failed for $mint; using cached result")
            return@coroutineScope cached.copy(
                fromCache = true,
                gaps = gaps + "Live sources failed; showing last cached vitals.",
                sources = sources,
            )
        }
        ShieldLog.e("No vitals for $mint: ${gaps.joinToString()}")
        live
    }

    private suspend fun solPriceUsd(): Double? {
        val res = HttpJson.get("https://api.dexscreener.com/latest/dex/tokens/${LiquidityMath.SOL}")
        val pairs = res.json?.optJSONArray("pairs") ?: return null
        for (i in 0 until pairs.length()) {
            val p = pairs.optJSONObject(i) ?: continue
            val quote = p.optJSONObject("quoteToken")?.optString("symbol")
            if (quote.equals("USDC", true) || quote.equals("USDT", true)) {
                p.optString("priceUsd").toDoubleOrNull()?.let { return it }
            }
        }
        return null
    }
}
