package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

class CompositeVitalsClient(
    private val gecko: GeckoTerminalClient = GeckoTerminalClient(),
    private val dex: DexScreenerClient = DexScreenerClient(),
    private val rpc: SolanaRpcClient = SolanaRpcClient(),
    private val rug: RugCheckClient = RugCheckClient(),
    private val cache: VitalsCache = VitalsCache(null),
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
        val holders = g.holdersCount ?: r.holderCount
        val gaps = sources.filter { !it.ok }.map { "${it.name} failed: ${it.detail}" }
        val live = TokenVitals(
            mint = mint,
            name = g.name ?: d.name,
            symbol = g.symbol ?: d.symbol,
            imageUrl = g.imageUrl ?: d.imageUrl,
            priceUsd = g.priceUsd ?: d.priceUsd,
            fdvUsd = g.fdvUsd ?: d.fdvUsd,
            marketCapUsd = g.marketCapUsd ?: d.marketCapUsd,
            liquidityUsd = g.liquidityUsd ?: d.liquidityUsd,
            volumeH24Usd = g.volumeH24Usd ?: d.volumeH24Usd,
            firstPoolAgeHours = g.firstPoolAgeHours ?: d.firstPoolAgeHours,
            poolCount = g.poolCount ?: d.poolCount,
            holdersCount = holders,
            top10Pct = top10,
            mintAuthority = m.mintAuthority ?: r.mintAuthority ?: g.mintAuthority,
            freezeAuthority = m.freezeAuthority ?: r.freezeAuthority ?: g.freezeAuthority,
            isHoneypot = g.isHoneypot,
            developerHoldingPct = g.developerHoldingPct,
            source = name,
            gaps = gaps,
            sources = sources,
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
}
