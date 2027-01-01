package com.squeezecoin.pandorashield.engine

import java.math.BigInteger
import java.security.MessageDigest

/** Finds Solana program-derived addresses without an extra crypto dependency. */
object SolanaPda {
    private val P = BigInteger("57896044618658097711785492504343953926634992332820282019728792003956564819949")
    private val D = BigInteger("-121665").multiply(BigInteger("121666").modInverse(P)).mod(P)
    private val PDA_MARK = "ProgramDerivedAddress".toByteArray()

    fun find(programId: String, vararg seeds: ByteArray): String? {
        val program = Base58.decode(programId) ?: return null
        for (bump in 255 downTo 0) {
            val digest = MessageDigest.getInstance("SHA-256")
            seeds.forEach { digest.update(it) }
            digest.update(bump.toByte())
            digest.update(program)
            digest.update(PDA_MARK)
            val hash = digest.digest()
            if (!onCurve(hash)) return Base58.encode(hash)
        }
        return null
    }

    fun metadata(mint: String): String? {
        val mintBytes = Base58.decode(mint) ?: return null
        val program = Base58.decode(METADATA_PROGRAM) ?: return null
        return find(METADATA_PROGRAM, "metadata".toByteArray(), program, mintBytes)
    }

    fun masterEdition(mint: String): String? {
        val mintBytes = Base58.decode(mint) ?: return null
        val program = Base58.decode(METADATA_PROGRAM) ?: return null
        return find(METADATA_PROGRAM, "metadata".toByteArray(), program, mintBytes, "edition".toByteArray())
    }

    fun pumpBondingCurve(mint: String): String? {
        val mintBytes = Base58.decode(mint) ?: return null
        return find(PUMP_PROGRAM, "bonding-curve".toByteArray(), mintBytes)
    }

    fun associatedToken(owner: String, mint: String, tokenProgram: String = TOKEN_PROGRAM): String? {
        val ownerBytes = Base58.decode(owner) ?: return null
        val mintBytes = Base58.decode(mint) ?: return null
        val programBytes = Base58.decode(tokenProgram) ?: return null
        return find(ATA_PROGRAM, ownerBytes, programBytes, mintBytes)
    }

    private fun onCurve(bytes: ByteArray): Boolean {
        if (bytes.size != 32) return false
        val y = BigInteger(1, bytes.reversedArray()).and(BigInteger.ONE.shiftLeft(255).subtract(BigInteger.ONE))
        if (y >= P) return false
        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        if (v == BigInteger.ZERO) return false
        val x2 = u.multiply(v.modInverse(P)).mod(P)
        if (x2 == BigInteger.ZERO) return true
        val exp = P.subtract(BigInteger.ONE).shiftRight(1)
        return x2.modPow(exp, P) == BigInteger.ONE
    }

    const val METADATA_PROGRAM = "metaqbxxUerdq28cj1RbAWkYQm3ybzjb6a8bt518x1s"
    const val PUMP_PROGRAM = "6EF8rrecthR5Dkzon8Nwu78hRvfCKubJ14M5uBEwF6P"
    const val PUMPSWAP_PROGRAM = "pAMMBay6oceH9fJKBRHGP5D4bD4sWpmSwMn52FMfXEA"
    const val TOKEN_PROGRAM = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
    const val TOKEN_2022 = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
    const val ATA_PROGRAM = "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
    const val INCINERATOR = "1nc1nerator11111111111111111111111111111111"
}
