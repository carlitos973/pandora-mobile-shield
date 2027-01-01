package com.squeezecoin.pandorashield.engine

/**
 * Gate-agent verdicts used on the phone. Mapped from Pandora's Box language:
 * HIGH RISK / BLOCK -> BLOCK, CAUTION / WATCH / INCOMPLETE -> HOLD, CLEAN / NO RED FLAGS -> PASS.
 */
enum class GateVerdict {
    PASS,
    HOLD,
    BLOCK,
}

enum class PandoraHeadline {
    HIGH_RISK,
    CAUTION,
    NO_RED_FLAGS,
    INCOMPLETE,
    CLEAN,
    WATCH,
    INSUFFICIENT_EVIDENCE,
}

enum class ScanKind {
    DNS,
    LINK,
    CALL,
    CA,
    CLIPBOARD,
    SHARE,
    MANUAL,
}

data class ExtractedItem(
    val kind: ItemKind,
    val value: String,
    val raw: String = value,
)

enum class ItemKind {
    URL,
    DOMAIN,
    SOLANA_ADDRESS,
    EVM_ADDRESS,
}

data class Flag(
    val level: String,
    val code: String,
    val text: String,
    val source: String,
)

data class TokenVitals(
    val mint: String,
    val name: String? = null,
    val symbol: String? = null,
    val priceUsd: Double? = null,
    val fdvUsd: Double? = null,
    val liquidityUsd: Double? = null,
    val volumeH24Usd: Double? = null,
    val firstPoolAgeHours: Double? = null,
    val poolCount: Int? = null,
    val holdersCount: Int? = null,
    val top10Pct: Double? = null,
    val mintAuthority: String? = null,
    val freezeAuthority: String? = null,
    val isHoneypot: String? = null,
    val developerHoldingPct: Double? = null,
    val source: String = "none",
    val gaps: List<String> = emptyList(),
)

data class EngineTrace(
    val available: Boolean,
    val source: String,
    val reason: String? = null,
    val clusters: List<String> = emptyList(),
    val findings: List<String> = emptyList(),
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
)

data class CallDecision(
    val action: CallAction,
    val gate: GateVerdict,
    val reason: String,
    val headline: String,
)

enum class CallAction {
    ALLOW,
    SILENCE,
    REJECT,
    FLAG,
}

data class DomainMatch(
    val blocked: Boolean,
    val allowed: Boolean,
    val matchedRule: String?,
    val reason: String?,
)
