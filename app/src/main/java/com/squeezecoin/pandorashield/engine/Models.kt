package com.squeezecoin.pandorashield.engine

enum class GateVerdict { PASS, CLEAR, HOLD, BLOCK, INCOMPLETE, ISSUER }

enum class ScanKind { DNS, LINK, CALL, CA, CLIPBOARD, SHARE, MANUAL, TX }

data class ExtractedItem(
    val kind: ItemKind,
    val value: String,
    val raw: String = value,
)

enum class ItemKind { URL, DOMAIN, SOLANA_ADDRESS, EVM_ADDRESS, SERIALIZED_TX }

data class Flag(
    val level: String,
    val code: String,
    val text: String,
    val source: String,
)

data class SourceStatus(
    val name: String,
    val ok: Boolean,
    val detail: String,
)

data class TokenVitals(
    val mint: String,
    val name: String? = null,
    val symbol: String? = null,
    val imageUrl: String? = null,
    val priceUsd: Double? = null,
    val fdvUsd: Double? = null,
    val marketCapUsd: Double? = null,
    val liquidityUsd: Double? = null,
    val mainPoolLiquidityUsd: Double? = null,
    val bondingCurveUsd: Double? = null,
    val volumeH24Usd: Double? = null,
    val volumeDexMainPairUsd: Double? = null,
    val volumeGeckoUsd: Double? = null,
    val supplyUi: Double? = null,
    val firstPoolAgeHours: Double? = null,
    val launchDate: String? = null,
    val launchSignature: String? = null,
    val mainPoolDex: String? = null,
    val mainPoolAddress: String? = null,
    val lpStatus: String? = null,
    val circulatingNote: String? = null,
    val poolCount: Int? = null,
    val totalPoolCount: Int? = null,
    val holdersCount: Int? = null,
    val top10Pct: Double? = null,
    val mintAuthority: String? = null,
    val freezeAuthority: String? = null,
    val isHoneypot: String? = null,
    val developerHoldingPct: Double? = null,
    val tokenExtensions: List<String> = emptyList(),
    val defaultFrozen: Boolean = false,
    val source: String = "none",
    val gaps: List<String> = emptyList(),
    val sources: List<SourceStatus> = emptyList(),
    val checks: List<VitalCheck> = emptyList(),
    val excludedPools: List<ExcludedPool> = emptyList(),
    val supply: String? = null,
    val fromCache: Boolean = false,
    val pendingFields: Set<String> = emptySet(),
    val genesisPending: Boolean = false,
)

data class ExcludedPool(
    val name: String,
    val reason: String,
    val feedUsd: Double?,
    val onChainUsd: Double?,
    val informational: Boolean,
)

data class EngineTrace(
    val available: Boolean,
    val source: String,
    val reason: String? = null,
    val clusters: List<String> = emptyList(),
    val findings: List<String> = emptyList(),
)

data class BalanceDiff(
    val account: String,
    val asset: String,
    val before: String,
    val after: String,
    val delta: String,
)

data class TxFinding(
    val level: String,
    val code: String,
    val text: String,
)

data class TxSimulation(
    val encoding: String,
    val feePayer: String?,
    val programs: List<String>,
    val unknownPrograms: List<String>,
    val findings: List<TxFinding>,
    val diffs: List<BalanceDiff>,
    val logs: List<String>,
    val simulationError: String?,
    val simulated: Boolean,
)

data class ScanResult(
    val kind: ScanKind,
    val subject: String,
    val gate: GateVerdict,
    val headline: String,
    val pandoraVerdict: String,
    val reason: String,
    val nextStep: String,
    val flags: List<Flag>,
    val extracted: List<ExtractedItem> = emptyList(),
    val vitals: TokenVitals? = null,
    val engine: EngineTrace? = null,
    val gaps: List<String> = emptyList(),
    val tx: TxSimulation? = null,
    val receiptId: String? = null,
    val receiptHash: String? = null,
    val receiptJson: String? = null,
    val anchorSignature: String? = null,
    val checksComplete: Boolean = true,
)

data class CallDecision(
    val action: CallAction,
    val gate: GateVerdict,
    val reason: String,
    val headline: String,
)

enum class CallAction { ALLOW, SILENCE, REJECT, FLAG }

data class DomainMatch(
    val blocked: Boolean,
    val allowed: Boolean,
    val matchedRule: String?,
    val reason: String?,
)
