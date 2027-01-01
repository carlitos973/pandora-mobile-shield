package com.squeezecoin.pandorashield.engine

data class LpStatus(
    val status: String,
    val confirmed: Boolean,
    val source: String,
    val reason: String,
)

/**
 * LP burn/lock is determinable when the pool account stores an LP mint.
 * Raydium AMM v4 keeps that mint at byte 464.
 */
class LpLockChecker(
    private val rpc: SolanaRpcClient = SolanaRpcClient(),
) {
    suspend fun check(poolAddress: String?): LpStatus {
        if (poolAddress.isNullOrBlank()) {
            return LpStatus("unknown", false, "Solana RPC", "No main pool address.")
        }
        val account = rpc.accountData(poolAddress)
            ?: return LpStatus("unknown", false, "Solana RPC", "Pool account could not be read.")
        val lpMint = lpMint(account.first, account.second)
            ?: return LpStatus("unknown", false, "Solana RPC", "This pool type does not expose an LP mint in a known layout.")
        val supply = rpc.supplyDetail(lpMint)
        val ui = supply.uiAmount
            ?: return LpStatus("unknown", false, "Solana RPC", supply.error ?: "LP mint supply unavailable.")
        if (ui == 0.0) {
            return LpStatus("burned", true, "Solana RPC", "LP mint supply is 0.")
        }
        val largest = rpc.largestAccounts(lpMint, supply.rawAmount)
        val top = largest.topWalletPct
        return if (largest.ok && top != null && top >= 95.0) {
            LpStatus("locked", true, "Solana RPC", "One LP holder owns ${"%.1f".format(top)}% of LP supply.")
        } else if (largest.ok) {
            LpStatus("not burned", true, "Solana RPC", "LP supply is ${"%.4f".format(ui)}; top holder ${top?.let { "%.1f".format(it) } ?: "unknown"}%.")
        } else {
            LpStatus("supply ${"%.4f".format(ui)}", false, "Solana RPC", largest.error ?: "LP holder accounts unavailable.")
        }
    }

    private fun lpMint(owner: String, raw: ByteArray): String? {
        if (owner == PoolChainVerifier.RAYDIUM_AMM && raw.size >= 496) {
            return Base58.encode(raw.copyOfRange(464, 496))
        }
        return null
    }
}
