package com.squeezecoin.pandorashield.engine

/**
 * Paid or keyed backends sit behind these interfaces. Defaults are local/mock.
 * Live CoinGecko Pro and Pandora MCP scans stay off unless the owner enables them
 * in settings AND supplies a key that is never committed.
 */
interface TokenVitalsClient {
    val name: String
    val paid: Boolean
    suspend fun fetch(mint: String): TokenVitals
    suspend fun fetchProgressive(mint: String, onUpdate: suspend (TokenVitals) -> Unit): TokenVitals {
        val vitals = fetch(mint)
        onUpdate(vitals)
        return vitals
    }
}

interface PandoraEngineClient {
    val name: String
    val paid: Boolean
    suspend fun trace(query: String): EngineTrace
}

class LocalOnlyVitalsClient : TokenVitalsClient {
    override val name = "local"
    override val paid = false
    override suspend fun fetch(mint: String) = TokenVitals(
        mint = mint,
        source = "local",
        gaps = listOf("Live on-chain vitals were not requested; local rules only."),
    )
}

class MockVitalsClient(
    private val table: Map<String, TokenVitals> = emptyMap(),
) : TokenVitalsClient {
    override val name = "mock"
    override val paid = false
    override suspend fun fetch(mint: String): TokenVitals =
        table[mint] ?: TokenVitals(mint = mint, source = "mock", gaps = listOf("No mock vitals for this mint."))
}

class NullEngineClient : PandoraEngineClient {
    override val name = "none"
    override val paid = false
    override suspend fun trace(query: String) = EngineTrace(
        available = false,
        source = "none",
        reason = "Pandora MCP engine not used (paid scans stay off).",
    )
}

class MockEngineClient(
    private val result: EngineTrace = EngineTrace(available = true, source = "mock"),
) : PandoraEngineClient {
    override val name = "mock"
    override val paid = false
    override suspend fun trace(query: String) = result
}

data class RemoteConfig(
    val enableFreeGeckoTerminal: Boolean = true,
    val enablePaidCoinGecko: Boolean = false,
    val enablePaidPandoraMcp: Boolean = false,
    val coinGeckoApiKey: String = "",
    val pandoraMcpUrl: String = "",
    val pandoraMcpToken: String = "",
)
