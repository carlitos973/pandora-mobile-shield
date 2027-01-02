package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max

class CompositeVitalsClient(
    private val gecko: GeckoTerminalClient = GeckoTerminalClient(),
    private val dex: DexScreenerClient = DexScreenerClient(),
    private val rpc: SolanaRpcClient = SolanaRpcClient(),
    private val rug: RugCheckClient = RugCheckClient(),
    private val jupiter: JupiterPriceClient = JupiterPriceClient(),
    private val cache: VitalsCache = VitalsCache(null),
    private val chain: PoolChainVerifier = PoolChainVerifier(rpc),
    private val lp: LpLockChecker = LpLockChecker(rpc),
    private val genesisStore: GenesisStore = MemoryGenesisStore,
) : TokenVitalsClient {
    override val name = "free-composite"
    override val paid = false

    override suspend fun fetch(mint: String): TokenVitals = fetchInternal(mint, settleSlow = true)

    override suspend fun fetchProgressive(mint: String, onUpdate: suspend (TokenVitals) -> Unit): TokenVitals {
        val profile = rpc.tokenProfile(mint)
        onUpdate(
            TokenVitals(
                mint = mint,
                name = profile.name,
                symbol = profile.symbol,
                imageUrl = profile.imageUrl,
                source = name,
                pendingFields = setOf(
                    "liquidity", "main pool", "age hours", "price", "fdv", "market cap", "supply",
                    "holders", "top10", "mint authority", "freeze authority",
                ),
            ),
        )
        val first = fetchInternal(mint, settleSlow = false)
        onUpdate(first)
        if (first.pendingFields.isEmpty()) return first
        val settled = fetchInternal(mint, settleSlow = true)
        onUpdate(settled)
        return settled
    }

    private suspend fun fetchInternal(mint: String, settleSlow: Boolean): TokenVitals = coroutineScope {
        val geckoD = async { gecko.fetch(mint) }
        val dexD = async { dex.fetch(mint) }
        val mintD = async { rpc.mintAccount(mint) }
        val rugD = async { rug.fetch(mint) }
        val jupD = async { jupiter.priceUsd(mint) }
        val holdersChainD = async { if (settleSlow) rpc.holderCountOnChain(mint) else HolderCountLookup(error = "verifying holders") }
        val solPriceD = async { solPriceUsd() }
        val pumpD = async { rpc.pumpBondingCurve(mint) }

        val g = geckoD.await()
        val d = dexD.await()
        val m = mintD.await()
        val supply = if (m.ok && m.supply != null) {
            SupplyDetail(
                rawAmount = m.supply,
                uiAmount = m.decimals?.let { m.supply.toDoubleOrNull()?.div(Math.pow(10.0, it.toDouble())) },
                decimals = m.decimals,
            )
        } else {
            rpc.supplyDetail(mint)
        }
        val r = rugD.await()
        val jupPrice = jupD.await()
        val poolForLaunch = (d.pools + g.pools).mapNotNull { it.address }.firstOrNull()
        val cachedLaunch = cachedLaunch(mint)
        var launch = when {
            cachedLaunch != null -> cachedLaunch
            !settleSlow -> LaunchLookup(error = "verifying genesis")
            else -> launchTime(mint, poolForLaunch, deadlineMs = System.currentTimeMillis() + GENESIS_BUDGET_MS).let { found ->
                if (found.blockTimeSec == null && found.error == "genesis walk budget reached") {
                    launchTime(mint, poolForLaunch, deadlineMs = System.currentTimeMillis() + GENESIS_CONTINUE_MS)
                } else found
            }
        }
        val chainHolders = holdersChainD.await()
        val issuerStablecoin = mint in LiquidityMath.ISSUER_STABLECOINS
        val largestD = async {
            if (issuerStablecoin) HolderSnapshot(true, top10Pct = null)
            else rpc.largestAccounts(mint, supply.rawAmount ?: m.supply)
        }
        var largest = largestD.await()
        if (!issuerStablecoin && !largest.ok && r.holders.addresses.size >= 10) {
            val verified = rpc.top10FromAccounts(r.holders.addresses, supply.rawAmount ?: m.supply)
            if (verified.ok) largest = verified
        }

        val sources = mutableListOf<SourceStatus>()
        sources += SourceStatus("GeckoTerminal", g.ok, g.error ?: "ok")
        sources += SourceStatus("DexScreener", d.ok, d.error ?: "ok")
        sources += SourceStatus("Jupiter", jupPrice != null, if (jupPrice != null) "ok" else "Jupiter price unavailable")
        sources += SourceStatus("Solana RPC mint", m.ok, m.error ?: "ok")
        sources += SourceStatus("Solana RPC supply", supply.uiAmount != null || supply.rawAmount != null, supply.error ?: "ok")
        sources += SourceStatus("Solana RPC launch", launch.blockTimeSec != null, launch.error ?: "ok")
        sources += SourceStatus("Solana RPC holders", chainHolders.count != null, chainHolders.error ?: "ok")
        sources += SourceStatus("Solana RPC largest accounts", largest.ok, largest.error ?: "ok")
        sources += SourceStatus("RugCheck holders", r.holders.ok, r.holders.error ?: r.error ?: "ok")

        val solPrice = solPriceD.await()
        val pumpCurve = pumpD.await()
        val feedPrice = g.priceUsd ?: d.priceUsd ?: jupPrice
        val dexPools = topPools(d.pools)
        val geckoPools = topPools(g.pools).filter { pool -> dexPools.none { it.address != null && it.address == pool.address } }
        val verifiedGecko = if (g.ok) chain.verify(geckoPools, mint, feedPrice, solPrice) else emptyList()
        val verifiedDex = if (d.ok) chain.verify(dexPools, mint, feedPrice, solPrice) else emptyList()
        val verified = verifiedDex + verifiedGecko
        if (feedPrice != null) {
            sources += SourceStatus(
                "On-chain pool vaults",
                verified.any { it.onChainUsd != null },
                if (solPrice == null) "SOL price unavailable" else "ok",
            )
        }

        val dexLiq = if (d.ok) LiquidityMath.fromDex(verifiedDex.ifEmpty { d.pools }) else null
        val geckoLiq = if (g.ok) LiquidityMath.fromGecko(verifiedGecko.ifEmpty { g.pools }) else null
        val liq = LiquidityMath.choose(dexLiq, geckoLiq)
        val mainPool = verified
            .filter { it.onChainUsd != null && !it.staleFeed && !it.dead && !LiquidityMath.isBondingCurve(it.dex) }
            .maxByOrNull { it.onChainUsd ?: 0.0 }
        val onChainPrice = verified
            .filter { it.onChainUsd != null && it.address != null }
            .sortedByDescending { it.onChainUsd ?: 0.0 }
            .take(6)
            .mapNotNull { pool ->
                val spot = rpc.concentratedSpotUsd(pool.address!!, mint, pool.quoteMint, solPrice)
                    ?: poolPrice(pool, solPrice)
                spot?.let { pool to it }
            }
            .firstOrNull { (_, spot) ->
                listOfNotNull(jupPrice, d.priceUsd, g.priceUsd).any { feed ->
                    feed > 0 && kotlin.math.abs(spot - feed) / feed <= 0.08
                }
            }?.second
            ?: mainPool?.let { pool ->
                rpc.concentratedSpotUsd(pool.address ?: return@let null, mint, pool.quoteMint, solPrice)
                    ?: poolPrice(pool, solPrice)
            }
        val priceCheck = confirmPrice(g.priceUsd, d.priceUsd, jupPrice, onChainPrice)
        val price = priceCheck.first

        val supplyUi = supply.uiAmount ?: supply.rawAmount?.toDoubleOrNull()?.let { raw ->
            val decimals = supply.decimals ?: m.decimals
            if (decimals != null) raw / Math.pow(10.0, decimals.toDouble()) else null
        }
        val supplyCheck = if (supplyUi != null) {
            supplyUi to VitalCheck("supply", "confirmed", trim(supplyUi), "Solana RPC", trim(supplyUi), note = "Supply read from the mint account.")
        } else {
            null to VitalCheck("supply", "missing", "unavailable", "Solana RPC", "unavailable", note = supply.error ?: "getTokenSupply failed.")
        }

        val launchSec = launch.blockTimeSec
        val ageHours = launchSec?.let { (System.currentTimeMillis() / 1000.0 - it) / 3600.0 }
        val launchDate = launchSec?.let { LAUNCH_FMT.format(Instant.ofEpochSecond(it)) }
        val ageCheck = if (ageHours != null) {
            val feedAge = d.firstPoolAgeHours ?: g.firstPoolAgeHours
            ageHours to VitalCheck(
                "age hours", "confirmed", trim(ageHours),
                if (launch.error == "cached") "Genesis Block (cached)" else "Genesis Block",
                launchDate ?: trim(ageHours),
                if (feedAge != null) "pool feeds" else null,
                feedAge?.let { trim(it) },
                "Launch time is the oldest signature of the metadata account, or the mint if metadata is absent.",
            )
        } else {
            val feed = d.firstPoolAgeHours ?: g.firstPoolAgeHours
            feed to VitalCheck(
                "age hours",
                if (launch.error == "verifying genesis") "verifying" else "missing",
                feed?.let { trim(it) } ?: "unavailable",
                "DexScreener/GeckoTerminal",
                "unavailable",
                note = if (launch.error == "verifying genesis") "verifying genesis…" else (launch.error ?: "Mint genesis blockTime was not available from free RPC."),
            )
        }

        val fdv = if (supplyUi != null && price != null) supplyUi * price else null
        val fdvCheck = confirmedDerived("fdv", fdv, supplyCheck.second.status == "confirmed" && priceCheck.second.status == "confirmed", "RPC + Pool", "confirmed price")
        val mcapCheck = confirmedDerived("market cap", fdv, fdvCheck.status == "confirmed", "RPC + Pool", "confirmed price")
        val circulatingNote = if (fdv != null) "Circulating supply equals total on-chain supply; burned or locked amounts were not separately known." else null

        val mainLiq = mainPool?.onChainUsd
        val mainCheck = if (mainLiq != null) {
            VitalCheck("main pool", "confirmed", trim(mainLiq), "RPC + Pool Reserves", trim(mainLiq), note = "Main pool vault balances valued on-chain.")
        } else {
            VitalCheck("main pool", "missing", "unavailable", "on-chain vaults", "unavailable", note = "Main pool vaults could not be read.")
        }
        val lpStatus = lp.check(mainPool?.address)
        val lpCheck = VitalCheck(
            "lp lock",
            if (lpStatus.confirmed) "confirmed" else "missing",
            lpStatus.status,
            lpStatus.source,
            lpStatus.status,
            note = lpStatus.reason,
        )

        val liqCheck = AccuracyGate.numeric("liquidity", "DexScreener", dexLiq?.tradableUsd, "GeckoTerminal", geckoLiq?.tradableUsd) {
            "$" + String.format(java.util.Locale.US, "%,.0f", it)
        }
        val onChainLiquidity = verified.any { it.onChainUsd != null }
        val curveUsd = pumpCurveUsd(pumpCurve, supply.decimals ?: m.decimals, price, solPrice)
        val liquidityCheck = if (onChainLiquidity && liq.tradableUsd != null) {
            VitalCheck("liquidity", "confirmed", "validated", "on-chain vaults", "validated", note = "Validated on-chain.")
        } else if (curveUsd != null) {
            VitalCheck("liquidity", "confirmed", trim(curveUsd), "pump.fun bonding curve", trim(curveUsd), note = "Bonding curve real SOL and token reserves read on-chain.")
        } else {
            liqCheck.second
        }

        val holderCheck = if (chainHolders.count != null && chainHolders.count > 0) {
            chainHolders.count to VitalCheck(
                "holders", "confirmed", chainHolders.count.toString(), "Solana RPC", chainHolders.count.toString(),
                note = "Counted nonzero token accounts with getProgramAccounts.",
            )
        } else if (chainHolders.count == 0) {
            val shown = listOfNotNull(g.holdersCount?.takeIf { it > 0 }, r.holderCount?.takeIf { it > 0 }).maxOrNull()
            shown to VitalCheck(
                "holders", "missing", shown?.toString() ?: "0", "Solana RPC", "0",
                note = "On-chain scan returned 0 nonzero accounts, so the count is not treated as confirmed.",
            )
        } else {
            val geckoH = g.holdersCount?.takeIf { it > 0 }
            val rugH = r.holderCount?.takeIf { it > 0 }
            val (shown, check) = AccuracyGate.numeric("holders", "GeckoTerminal", geckoH?.toDouble(), "RugCheck", rugH?.toDouble()) {
                String.format(java.util.Locale.US, "%,.0f", it)
            }
            val why = "holder count needs an indexer; free RPC blocks getProgramAccounts for this token"
            shown?.toInt() to check.copy(
                status = if (check.status == "confirmed") "single" else check.status,
                note = "$why GeckoTerminal=${geckoH ?: "unavailable"} RugCheck=${rugH ?: "unavailable"}.",
            )
        }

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
        val volumeCheck = marketFeed("volume", d.mainPairVolumeH24Usd, g.volumeH24Usd)
        val top10Check = if (issuerStablecoin) {
            VitalCheck("top10", "confirmed", LiquidityMath.STABLECOIN_TOP10, "Pandora", LiquidityMath.STABLECOIN_TOP10, note = LiquidityMath.STABLECOIN_TOP10)
        } else if (largest.ok && largest.top10Pct != null) {
            VitalCheck("top10", "confirmed", trim(largest.top10Pct), "Solana RPC", trim(largest.top10Pct),             note = "Top 10 token accounts read on-chain and divided by supply." + if (largest.labels.isBlank()) "" else " ${largest.labels}")
        } else if (chainHolders.top10Pct != null) {
            VitalCheck("top10", "confirmed", trim(chainHolders.top10Pct), "Solana RPC", trim(chainHolders.top10Pct), note = "Top 10 summed from getProgramAccounts balances divided by on-chain supply.")
        } else {
            VitalCheck("top10", "single", largest.top10Pct?.let { trim(it) } ?: "unavailable", "RugCheck", r.holders.top10Pct?.let { trim(it) } ?: "unavailable", note = largest.error ?: "Largest accounts unavailable.")
        }

        val checks = listOf(
            liquidityCheck, mainCheck, holderCheck.second, supplyCheck.second, mintCheck.second, freezeCheck.second,
            priceCheck.second, ageCheck.second, fdvCheck, mcapCheck, top10Check, volumeCheck, lpCheck,
        )
        val gaps = sources.filter { !it.ok }.map { "${it.name} failed: ${it.detail}" }
        val live = TokenVitals(
            mint = mint,
            name = g.name ?: d.name,
            symbol = g.symbol ?: d.symbol,
            imageUrl = g.imageUrl ?: d.imageUrl,
            priceUsd = price,
            fdvUsd = fdv,
            marketCapUsd = fdv,
            liquidityUsd = liq.tradableUsd ?: curveUsd ?: liqCheck.first,
            mainPoolLiquidityUsd = mainLiq ?: liq.mainPoolUsd,
            bondingCurveUsd = liq.bondingCurveUsd ?: g.bondingCurveUsd,
            volumeH24Usd = d.mainPairVolumeH24Usd ?: g.volumeH24Usd,
            volumeDexMainPairUsd = d.mainPairVolumeH24Usd,
            volumeGeckoUsd = g.volumeH24Usd,
            supplyUi = supplyUi,
            firstPoolAgeHours = ageCheck.first,
            launchSignature = launch.signature,
            mainPoolDex = mainPool?.dex,
            mainPoolAddress = mainPool?.address,
            lpStatus = lpStatus.status,
            circulatingNote = circulatingNote,
            poolCount = liq.activePools.takeIf { liq.totalPools > 0 },
            totalPoolCount = liq.totalPools.takeIf { it > 0 },
            holdersCount = holderCheck.first ?: g.holdersCount?.takeIf { it > 0 } ?: r.holderCount?.takeIf { it > 0 },
            top10Pct = largest.top10Pct ?: chainHolders.top10Pct ?: r.holders.top10Pct ?: g.top10Pct,
            mintAuthority = mintCheck.first ?: m.mintAuthority ?: r.mintAuthority,
            freezeAuthority = freezeCheck.first ?: m.freezeAuthority ?: r.freezeAuthority,
            supply = supply.rawAmount ?: m.supply,
            isHoneypot = g.isHoneypot,
            developerHoldingPct = g.developerHoldingPct,
            tokenExtensions = m.extensions,
            defaultFrozen = m.defaultFrozen,
            source = name,
            gaps = gaps,
            sources = sources,
            checks = checks,
            pendingFields = buildSet {
                if (launch.blockTimeSec == null && launch.error == "verifying genesis") add("age hours")
                if (chainHolders.error == "verifying holders") add("holders")
                if (!largest.ok && largest.error == "verifying top-10") add("top10")
            },
            genesisPending = launch.blockTimeSec == null && launch.error == "verifying genesis",
            launchDate = launchDate ?: feedLaunchDate(d.firstPoolAgeHours ?: g.firstPoolAgeHours),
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
            return@coroutineScope cached.copy(fromCache = true, gaps = gaps + "Live sources failed; showing last cached vitals.", sources = sources)
        }
        ShieldLog.e("No vitals for $mint: ${gaps.joinToString()}")
        live
    }

    private suspend fun cachedLaunch(mint: String): LaunchLookup? {
        KnownGenesis.lookup(mint)?.let {
            return LaunchLookup(signature = it.signature, blockTimeSec = it.blockTimeSec, error = "cached")
        }
        genesisStore.get(mint)?.let {
            LaunchCache.put(mint, it.blockTimeSec)
            return LaunchLookup(signature = it.signature, blockTimeSec = it.blockTimeSec, error = "cached")
        }
        LaunchCache.get(mint)?.let { return LaunchLookup(blockTimeSec = it, error = "cached") }
        return null
    }

    private suspend fun launchTime(mint: String, poolAddress: String?, deadlineMs: Long = Long.MAX_VALUE): LaunchLookup {
        cachedLaunch(mint)?.let { return it }
        val found = rpc.launchLookup(mint, poolAddress, deadlineMs = deadlineMs)
        val time = found.blockTimeSec
        val signature = found.signature
        if (time != null && signature != null) {
            LaunchCache.put(mint, time)
            genesisStore.put(
                GenesisRecord(
                    mint = mint,
                    signature = signature,
                    blockTimeSec = time,
                    launchDate = LAUNCH_FMT.format(Instant.ofEpochSecond(time)),
                    source = "Genesis Block",
                ),
            )
        }
        return found
    }

    private fun feedLaunchDate(ageHours: Double?): String? {
        if (ageHours == null) return null
        val sec = (System.currentTimeMillis() / 1000.0 - ageHours * 3600.0).toLong()
        return LAUNCH_FMT.format(Instant.ofEpochSecond(sec))
    }

    private fun pumpCurveUsd(
        curve: SolanaRpcClient.PumpCurve?,
        decimals: Int?,
        tokenPrice: Double?,
        solPrice: Double?,
    ): Double? {
        if (curve == null || curve.complete || decimals == null || tokenPrice == null || solPrice == null) return null
        val sol = curve.realSol / 1_000_000_000.0
        val tokens = curve.realToken / Math.pow(10.0, decimals.toDouble())
        return sol * solPrice + tokens * tokenPrice
    }

    private fun constantProduct(dex: String?): Boolean {
        val d = dex.orEmpty().lowercase()
        if (d.contains("whirl") || d.contains("clmm") || d.contains("dlmm") || d == "orca") return false
        return d.contains("raydium") || d.contains("meteora") || d.contains("pump") || d.contains("orca")
    }

    private fun poolPrice(pool: PoolView, solPrice: Double?): Double? {
        val tokenAmt = pool.onChainTokenAmount ?: return null
        val quoteAmt = pool.onChainQuoteAmount ?: return null
        if (tokenAmt <= 0.0 || quoteAmt <= 0.0) return null
        val quoteUsd = when {
            pool.quoteMint == LiquidityMath.USDC || pool.quoteMint == LiquidityMath.USDT -> 1.0
            pool.quoteSymbol.equals("USDC", true) || pool.quoteSymbol.equals("USDT", true) -> 1.0
            pool.quoteMint == LiquidityMath.SOL || pool.quoteSymbol.equals("SOL", true) || pool.quoteSymbol.equals("WSOL", true) -> solPrice
            else -> null
        } ?: return null
        return (quoteAmt * quoteUsd) / tokenAmt
    }

    private fun confirmPrice(gecko: Double?, dex: Double?, jup: Double?, chain: Double?): Pair<Double?, VitalCheck> {
        val samples = listOfNotNull(
            chain?.let { "on-chain vaults" to it },
            jup?.let { "Jupiter" to it },
            dex?.let { "DexScreener" to it },
            gecko?.let { "GeckoTerminal" to it },
        )
        if (samples.isEmpty()) {
            return null to VitalCheck("price", "missing", "unavailable", "price feeds", "unavailable", note = "No price source returned a value.")
        }
        val preferred = chain ?: jup ?: dex ?: gecko
        val agreeing = samples.filter { close(it.second, preferred!!) }
        val confirmed = agreeing.size >= 2
        val sources = agreeing.joinToString(" + ") { it.first }.ifBlank { samples.first().first }
        return preferred to VitalCheck(
            "price",
            if (confirmed) "confirmed" else "single",
            LiquidityMath.formatPrice(preferred!!),
            if (chain != null && confirmed) "RPC + Pool Reserves" else sources,
            LiquidityMath.formatPrice(preferred),
            samples.filter { it.first !in agreeing.map { a -> a.first } }.joinToString { "${it.first}=${LiquidityMath.formatPrice(it.second)}" }.ifBlank { null },
            note = if (confirmed) "At least two independent price sources agree." else "Only one price source, or sources disagree.",
        )
    }

    private fun confirmedDerived(field: String, value: Double?, confirmed: Boolean, sourceA: String, sourceB: String): VitalCheck {
        if (value == null) return VitalCheck(field, "missing", "unavailable", sourceA, "unavailable", sourceB, "unavailable", "Need confirmed supply and price.")
        return VitalCheck(
            field,
            if (confirmed) "confirmed" else "single",
            trim(value),
            sourceA,
            trim(value),
            sourceB,
            note = if (confirmed) "Computed from confirmed on-chain supply and confirmed price." else "Supply or price is not confirmed.",
        )
    }

    private fun close(a: Double, b: Double): Boolean {
        val denom = max(abs(a), abs(b)).coerceAtLeast(1e-12)
        return abs(a - b) / denom <= PRICE_TOLERANCE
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

    private fun marketFeed(field: String, dexMainPair: Double?, geckoAllPools: Double?): VitalCheck {
        val primary = dexMainPair ?: geckoAllPools
        if (primary == null) {
            return VitalCheck(field, "missing", "unavailable", "market feeds", "unavailable", note = "No market feed returned $field.")
        }
        val source = if (dexMainPair != null) "DexScreener (main pair)" else "GeckoTerminal (all pools)"
        return VitalCheck(
            field,
            "feed",
            trim(primary),
            source,
            trim(primary),
            if (geckoAllPools != null && dexMainPair != null) "GeckoTerminal (all pools)" else null,
            geckoAllPools?.let { trim(it) },
            note = "Market feed. DexScreener reports the main pair; GeckoTerminal reports all pools.",
        )
    }

    private fun topPools(pools: List<PoolView>): List<PoolView> =
        pools.sortedByDescending { it.reserveUsd ?: it.dexLiquidityUsd ?: 0.0 }.take(8)

    private fun trim(v: Double) = String.format(java.util.Locale.US, "%,.4f", v)

    companion object {
        const val PRICE_TOLERANCE = 0.05
        const val GENESIS_BUDGET_MS = 30_000L
        const val GENESIS_CONTINUE_MS = 180_000L
        private val LAUNCH_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC)
    }
}
