package com.squeezecoin.pandorashield.engine

import org.json.JSONObject

class TxSimulator(
    private val rpc: SolanaRpcClient = SolanaRpcClient(),
) {
    suspend fun inspect(text: String): TxSimulation? {
        val decoded = SolanaTx.decode(text) ?: return null
        val findings = mutableListOf<TxFinding>()
        val programs = decoded.instructions.map { it.programId }.distinct()
        val unknown = programs.filter { it !in SolanaTx.KNOWN }
        decoded.instructions.forEach { ix ->
            when {
                ix.name == "Token.Approve" || ix.name == "Token.ApproveChecked" -> {
                    val amt = SolanaTx.approveAmount(ix.data)
                    val unlimited = amt != null && amt == -1L
                    findings += TxFinding(
                        if (unlimited) "red" else "amber",
                        "approve",
                        "Approve/delegate instruction" + (amt?.let { " for amount $it" } ?: "") +
                            if (unlimited) " (unlimited). A drainer can pull the token later." else ". Confirm the delegate before you sign.",
                    )
                }
                ix.name == "Token.SetAuthority" -> {
                    val kind = SolanaTx.setAuthorityType(ix.data)
                    val label = when (kind) {
                        0 -> "mint authority"
                        1 -> "freeze authority"
                        2 -> "account owner"
                        3 -> "close authority"
                        else -> "authority"
                    }
                    findings += TxFinding("red", "set_authority", "SetAuthority changes the $label. This can hand control of the account or mint to someone else.")
                }
                ix.name == "Token.CloseAccount" -> findings += TxFinding("amber", "close", "CloseAccount will close a token account.")
                ix.programId !in SolanaTx.KNOWN -> findings += TxFinding("amber", "unknown_program", "Unknown program ${ix.programId}. Pandora cannot name what it will do.")
            }
        }
        if (unknown.isNotEmpty() && findings.none { it.code == "unknown_program" }) {
            unknown.forEach { findings += TxFinding("amber", "unknown_program", "Unknown program $it.") }
        }

        val b64 = if (decoded.encoding == "base64") text.trim().replace("\\s".toRegex(), "") else SolanaTx.toBase64(decoded.raw)
        val sim = rpc.simulate(b64)
        val diffs = mutableListOf<BalanceDiff>()
        var simErr: String? = null
        var logs = emptyList<String>()
        var simulated = false
        if (sim.ok && sim.json != null) {
            val value = sim.json.optJSONObject("result")?.optJSONObject("value")
            if (value == null) {
                simErr = sim.json.optJSONObject("error")?.optString("message") ?: "simulateTransaction returned no value"
            } else {
                simulated = true
                val err = value.opt("err")
                if (err != null && err != JSONObject.NULL) simErr = err.toString()
                val logArr = value.optJSONArray("logs")
                if (logArr != null) logs = (0 until logArr.length()).map { logArr.optString(it) }
                diffs += balanceDiffs(value, decoded.accountKeys)
                if (simErr != null) findings += TxFinding("amber", "sim_err", "Simulation error: $simErr")
            }
        } else {
            simErr = sim.error ?: "simulateTransaction failed"
            findings += TxFinding("amber", "sim_unavailable", "Public RPC simulation failed: $simErr")
            ShieldLog.w("simulateTransaction failed: $simErr")
        }
        if (findings.isEmpty()) {
            findings += TxFinding("ok", "sim_clean", "No Approve, SetAuthority, or unknown-program instruction found.")
        }
        return TxSimulation(
            encoding = decoded.encoding,
            feePayer = decoded.feePayer,
            programs = programs,
            unknownPrograms = unknown,
            findings = findings,
            diffs = diffs,
            logs = logs.take(12),
            simulationError = simErr,
            simulated = simulated,
        )
    }

    fun gate(sim: TxSimulation, domainBlocked: Boolean): Pair<GateVerdict, String> {
        if (domainBlocked) return GateVerdict.BLOCK to "HIGH RISK"
        if (sim.findings.any { it.level == "red" }) return GateVerdict.BLOCK to "HIGH RISK"
        if (sim.findings.any { it.level == "amber" } || !sim.simulated) return GateVerdict.HOLD to "WATCH"
        val drained = sim.diffs.any { diff ->
            val before = diff.before.filter { it.isDigit() || it == '.' || it == '-' }.toDoubleOrNull() ?: return@any false
            val after = diff.after.filter { it.isDigit() || it == '.' || it == '-' }.toDoubleOrNull() ?: return@any false
            before > 0.0 && after <= before * 0.10
        }
        if (drained) return GateVerdict.BLOCK to "HIGH RISK"
        val outflow = sim.diffs.any { diff ->
            val delta = diff.delta.filter { it.isDigit() || it == '.' || it == '-' }.toDoubleOrNull() ?: 0.0
            delta < 0.0
        }
        if (outflow) return GateVerdict.HOLD to "WATCH"
        return GateVerdict.PASS to "CLEAN"
    }

    private fun balanceDiffs(value: JSONObject, keys: List<String>): List<BalanceDiff> {
        val out = mutableListOf<BalanceDiff>()
        val pre = value.optJSONArray("preBalances")
        val post = value.optJSONArray("postBalances")
        if (pre != null && post != null) {
            val n = minOf(pre.length(), post.length(), keys.size)
            for (i in 0 until n) {
                val a = pre.optLong(i)
                val b = post.optLong(i)
                if (a != b) {
                    out += BalanceDiff(keys[i], "SOL", lamports(a), lamports(b), lamports(b - a))
                }
            }
        }
        fun tokens(name: String) = value.optJSONArray(name)
        val preT = tokens("preTokenBalances")
        val postT = tokens("postTokenBalances")
        if (preT != null && postT != null) {
            val before = tokenMap(preT)
            val after = tokenMap(postT)
            (before.keys + after.keys).forEach { key ->
                val b = before[key] ?: "0"
                val a = after[key] ?: "0"
                if (a != b) out += BalanceDiff(key, "SPL", b, a, deltaUi(b, a))
            }
        }
        return out
    }

    private fun tokenMap(arr: org.json.JSONArray): Map<String, String> {
        val out = mutableMapOf<String, String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val owner = o.optString("owner").ifBlank { "acct ${o.optInt("accountIndex")}" }
            val mint = o.optString("mint")
            val ui = o.optJSONObject("uiTokenAmount")?.optString("uiAmountString") ?: "0"
            out["$owner / $mint"] = ui
        }
        return out
    }

    private fun lamports(v: Long) = "%.9f SOL".format(v / 1_000_000_000.0)
    private fun deltaUi(a: String, b: String): String {
        val da = a.toDoubleOrNull() ?: return "$a -> $b"
        val db = b.toDoubleOrNull() ?: return "$a -> $b"
        return (db - da).toString()
    }
}
