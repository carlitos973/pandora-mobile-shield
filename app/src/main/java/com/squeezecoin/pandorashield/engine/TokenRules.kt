package com.squeezecoin.pandorashield.engine

/**
 * On-chain vitals rules ported from pandoras-box `pandora_vitals/verdict.py`.
 * Holder concentration is data only and never raises a flag.
 */
object TokenRules {
    const val AGE_RED_HOURS = 2.0
    const val AGE_AMBER_HOURS = 24.0
    const val LIQUIDITY_RED_USD = 5_000.0
    const val DEV_AMBER_PCT = 20.0
    const val HOLDERS_AMBER = 100

    fun flags(v: TokenVitals): List<Flag> {
        val out = mutableListOf<Flag>()
        val age = v.firstPoolAgeHours
        if (age != null) {
            if (age < AGE_RED_HOURS) {
                out += Flag("red", "very_new", "Brand new: its first trading pool was created ${ago(age)} ago (under 2 hours).", "coingecko")
            } else if (age < AGE_AMBER_HOURS) {
                out += Flag("amber", "new", "Very young: its first trading pool was created ${ago(age)} ago (under 24 hours).", "coingecko")
            }
        }
        val liq = v.liquidityUsd
        if (liq != null && liq < LIQUIDITY_RED_USD) {
            out += Flag("red", "thin_liquidity", "Thin liquidity: only about ${usd(liq)} sits in its pools (under \$5,000).", "coingecko")
        }
        val dev = v.developerHoldingPct
        if (dev != null && dev > DEV_AMBER_PCT) {
            out += Flag("amber", "dev_holding", "The developer wallet holds ${"%.1f".format(dev)}% of the supply.", "coingecko")
        }
        val issuer = LiquidityMath.issuerName(v.mint)
        if (v.mintAuthority.equals("yes", true)) {
            val text = if (issuer != null) {
                "Mint authority is active. $issuer can mint more tokens by design."
            } else {
                "The mint authority is still active: new tokens can be created at any time."
            }
            out += Flag(if (issuer != null) "info" else "red", "mint_authority", text, "coingecko")
        }
        if (v.freezeAuthority.equals("yes", true)) {
            val text = if (issuer != null) {
                "Freeze authority is active. $issuer can freeze token accounts by design."
            } else {
                "A freeze authority is active: token accounts can be frozen."
            }
            out += Flag(if (issuer != null) "info" else "amber", "freeze_authority", text, "coingecko")
        }
        if (v.isHoneypot.equals("yes", true)) {
            out += Flag("red", "honeypot", "This token is flagged as a honeypot (buyers may not be able to sell).", "coingecko")
        }
        val extensions = v.tokenExtensions.map { it.lowercase() }
        if (extensions.any { it.contains("permanentdelegate") }) {
            out += Flag("red", "permanent_delegate", "A permanent delegate can move or burn this token from any account.", "solana")
        }
        if (extensions.any { it.contains("transferfee") }) {
            out += Flag("amber", "transfer_fee", "This Token-2022 mint charges a transfer fee.", "solana")
        }
        if (extensions.any { it.contains("transferhook") }) {
            out += Flag("amber", "transfer_hook", "This Token-2022 mint runs a transfer hook on every transfer.", "solana")
        }
        if (v.defaultFrozen || extensions.any { it.contains("defaultaccountstate") }) {
            out += Flag("amber", "default_frozen", "New token accounts start frozen until the issuer thaws them.", "solana")
        }
        val hc = v.holdersCount
        if (hc != null && hc < HOLDERS_AMBER) {
            out += Flag("amber", "few_holders", "Only $hc holders.", "coingecko")
        }
        return out
    }

    fun engineFlags(engine: EngineTrace?): List<Flag> {
        if (engine == null || !engine.available) return emptyList()
        val scam = mapOf(
            "DRAINER" to "Wallet drainer traced behind this token: connecting a wallet can empty it.",
            "WALLET_DRAINER" to "Wallet drainer traced behind this token: connecting a wallet can empty it.",
            "FAKE_CLAIM_PORTAL" to "Fake claim portal traced behind this token: a lookalike site built to steal wallet access.",
            "FAKE_REWARD_SITE" to "Fake reward site traced behind this token: a \"get paid\" page built to drain wallets.",
            "LOOKALIKE_DOMAIN" to "Lookalike domain traced behind this token: a typo copy of a real project's site.",
            "SCAM" to "Scam program traced behind this token.",
        )
        val out = mutableListOf<Flag>()
        var shown = false
        engine.clusters.forEach { code ->
            val text = scam[code.uppercase()]
            if (text != null) {
                out += Flag("red", code.lowercase(), text, "pandora")
                shown = true
            }
        }
        engine.findings.forEach { out += Flag("red", "scam_program", it, "pandora") }
        if (engine.findings.isEmpty() && !shown) {
            out += Flag("ok", "no_scam_links", "No scam-program links found on the local engine.", "pandora")
        }
        return out
    }

    fun ago(hours: Double): String {
        val m = hours * 60
        return when {
            m < 1 -> "under a minute"
            m < 90 -> "${m.toInt()} minutes"
            hours < 48 -> "%.1f hours".format(hours)
            hours / 24 < 60 -> "${(hours / 24).toInt()} days"
            else -> "${(hours / 24 / 30.44).toInt()} months"
        }
    }

    fun usd(x: Double): String = when {
        kotlin.math.abs(x) >= 1_000_000 -> "$%.2fM".format(x / 1_000_000)
        kotlin.math.abs(x) >= 10_000 -> "$%.0fK".format(x / 1_000)
        kotlin.math.abs(x) >= 100 -> "$%,.0f".format(x)
        kotlin.math.abs(x) >= 1 -> "$%,.2f".format(x)
        else -> "$%.6g".format(x)
    }
}
