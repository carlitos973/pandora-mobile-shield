package com.squeezecoin.pandorashield.engine

data class LpStatus(
    val status: String,
    val confirmed: Boolean,
    val source: String,
    val reason: String,
)

/** Per-DEX LP lock and burn reads. */
class LpLockChecker(
    private val rpc: SolanaRpcClient = SolanaRpcClient(),
) {
    suspend fun check(poolAddress: String?): LpStatus {
        if (poolAddress.isNullOrBlank()) {
            return LpStatus("not applicable (bonding curve)", true, "Solana RPC", "No migrated pool. Bonding-curve liquidity has no LP mint.")
        }
        val account = rpc.accountData(poolAddress)
            ?: return LpStatus("unknown", false, "Solana RPC", "Pool account could not be read.")
        val owner = account.first
        val raw = account.second
        return when (owner) {
            PoolChainVerifier.METEORA_DAMM_V2 -> dammV2(raw)
            PoolChainVerifier.METEORA_DYN -> dammV1(raw)
            PoolChainVerifier.METEORA_DLMM -> LpStatus(
                "not applicable (DLMM)",
                true,
                "Solana RPC",
                "DLMM liquidity sits in bins, not a lockable LP mint.",
            )
            PoolChainVerifier.ORCA_WHIRLPOOL, PoolChainVerifier.RAYDIUM_CLMM -> LpStatus(
                "not applicable (CLMM)",
                true,
                "Solana RPC",
                "Concentrated liquidity positions are not an LP mint lock.",
            )
            PoolChainVerifier.RAYDIUM_AMM -> raydiumLp(raw, 464)
            PoolChainVerifier.RAYDIUM_CPMM -> raydiumLp(raw, 136)
            SolanaPda.PUMPSWAP_PROGRAM -> pumpswap(raw)
            else -> LpStatus("unknown", false, "Solana RPC", "No LP reader for program $owner.")
        }
    }

    private fun dammV2(raw: ByteArray): LpStatus {
        if (raw.size < 568) return LpStatus("unknown", false, "Solana RPC", "DAMM v2 pool account is too short.")
        val liquidity = u128(raw, 360)
        val locked = u128(raw, 552)
        if (liquidity == java.math.BigInteger.ZERO) {
            return LpStatus("no liquidity", true, "Solana RPC", "DAMM v2 pool liquidity is 0.")
        }
        val pct = locked.toDouble() / liquidity.toDouble() * 100.0
        val status = when {
            locked >= liquidity -> "permanently locked"
            locked > java.math.BigInteger.ZERO -> "partially locked"
            else -> "unlocked"
        }
        return LpStatus(
            status,
            true,
            "Solana RPC",
            "DAMM v2 permanent lock is ${"%.2f".format(pct)}% of pool liquidity.",
        )
    }

    private suspend fun dammV1(raw: ByteArray): LpStatus {
        if (raw.size < 266) return LpStatus("unknown", false, "Solana RPC", "DAMM v1 pool account is too short.")
        // Dynamic AMM stores the LP mint after the vault keys on the pool account.
        val lpMint = if (raw.size >= 234) Base58.encode(raw.copyOfRange(202, 234)) else null
        if (lpMint.isNullOrBlank()) return LpStatus("unknown", false, "Solana RPC", "DAMM v1 LP mint missing.")
        return lpMintStatus(lpMint, "Meteora DAMM v1")
    }

    private suspend fun raydiumLp(raw: ByteArray, offset: Int): LpStatus {
        if (raw.size < offset + 32) return LpStatus("unknown", false, "Solana RPC", "Raydium pool account is too short.")
        val lpMint = Base58.encode(raw.copyOfRange(offset, offset + 32))
        return lpMintStatus(lpMint, "Raydium")
    }

    private suspend fun pumpswap(raw: ByteArray): LpStatus {
        if (raw.size < 139) return LpStatus("unknown", false, "Solana RPC", "PumpSwap pool account is too short.")
        val lpMint = Base58.encode(raw.copyOfRange(107, 139))
        return lpMintStatus(lpMint, "PumpSwap")
    }

    private suspend fun lpMintStatus(lpMint: String, dex: String): LpStatus {
        val supply = rpc.supplyDetail(lpMint)
        val ui = supply.uiAmount
            ?: return LpStatus("unknown", false, "Solana RPC", supply.error ?: "$dex LP supply unavailable.")
        val burned = incineratorBalance(lpMint)
        if (ui == 0.0) {
            return LpStatus("burned", true, "Solana RPC", "$dex LP mint supply is 0.")
        }
        val burnedPct = incineratorPercent(ui, burned)
        if (burnedPct != null && burnedPct >= 95.0) {
            return LpStatus("burned", true, "Solana RPC", "$dex incinerator holds ${"%.2f".format(burnedPct)}% of LP.")
        }
        val largest = rpc.largestAccounts(lpMint, supply.rawAmount)
        val top = largest.topWalletPct
        return if (largest.ok && top != null && top >= 95.0) {
            val locker = topHolderIsLocker(largest.addresses.firstOrNull())
            if (locker) {
                LpStatus("locked", true, "Solana RPC", "$dex LP is held by a known locker program.")
            } else {
                LpStatus("unlocked", true, "Solana RPC", "One wallet holds ${"%.1f".format(top)}% and can withdraw it.")
            }
        } else if (largest.ok) {
            LpStatus(
                "unlocked",
                true,
                "Solana RPC",
                "$dex LP supply ${"%.4f".format(ui)}; burned ${burned ?: 0.0}; top holder ${top?.let { "%.1f".format(it) } ?: "unknown"}%.",
            )
        } else {
            LpStatus("unknown", false, "Solana RPC", largest.error ?: "$dex LP holders unavailable.")
        }
    }

    private suspend fun topHolderIsLocker(tokenAccount: String?): Boolean {
        if (tokenAccount.isNullOrBlank()) return false
        val tokenOwner = rpc.accountData(tokenAccount)?.first ?: return false
        val wallet = rpc.parsedTokenOwner(tokenAccount) ?: return false
        val program = rpc.accountData(wallet)?.first ?: return false
        return program in LOCKER_PROGRAMS || tokenOwner in LOCKER_PROGRAMS
    }

    private suspend fun incineratorBalance(lpMint: String): Double? {
        val ata = SolanaPda.associatedToken(SolanaPda.INCINERATOR, lpMint) ?: return null
        val balances = rpc.tokenBalances(listOf(ata))
        return balances.firstOrNull()?.uiAmount ?: 0.0
    }

    companion object {
        val LOCKER_PROGRAMS = setOf(
            "strmRqUCoQUgGUan5YhzUZa6KqdzwX5L6FpUxfmKg5m",
            "LocpQgucEQHbqNABEYvBvwoxCPsSbG91A1QaQhQQqjn",
            "FLLockdQKBRmX6QBMSiDUeFZN8kh6HkxH8oZ8hH6pump",
        )

        /** Line 93 branch: incinerator share of LP supply, or null when nothing was burned. */
        fun incineratorPercent(uiAmount: Double, burned: Double?): Double? {
            if (burned == null || burned <= 0.0) return null
            val original = uiAmount + burned
            return if (original > 0) burned / original * 100.0 else 0.0
        }
    }

    private fun u128(raw: ByteArray, offset: Int): java.math.BigInteger {
        var value = java.math.BigInteger.ZERO
        for (i in 15 downTo 0) {
            value = value.shiftLeft(8).or(java.math.BigInteger.valueOf(raw[offset + i].toLong() and 0xff))
        }
        return value
    }
}
