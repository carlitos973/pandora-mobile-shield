package com.squeezecoin.pandorashield.engine

import java.util.Base64

data class DecodedIx(
    val programId: String,
    val accounts: List<String>,
    val data: ByteArray,
    val name: String,
)

data class DecodedTx(
    val encoding: String,
    val raw: ByteArray,
    val feePayer: String?,
    val accountKeys: List<String>,
    val instructions: List<DecodedIx>,
    val versioned: Boolean,
)

object SolanaTx {
    const val SYSTEM = "11111111111111111111111111111111"
    const val TOKEN = "TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA"
    const val TOKEN_2022 = "TokenzQdBNbLqP5VEhdkAS6EPFLC1PHnBqCXEpPxuEb"
    const val ATA = "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL"
    const val COMPUTE = "ComputeBudget111111111111111111111111111111"
    const val MEMO = "MemoSq4gqABAXKb96qnH8TysNcWxMyWCqXgDLGmfcHr"
    const val MEMO1 = "Memo1UhkJRfHyvLMcVucJwxXeuD728EqVDDwQDxFMNo"

    val KNOWN = setOf(SYSTEM, TOKEN, TOKEN_2022, ATA, COMPUTE, MEMO, MEMO1)

    fun detect(text: String): Pair<String, ByteArray>? {
        val t = text.trim().replace("\\s".toRegex(), "")
        if (t.length < 80) return null
        if (t.matches(Regex("^[A-Za-z0-9+/=]+$")) && t.length % 4 == 0) {
            val raw = try { Base64.getDecoder().decode(t) } catch (_: Exception) { null }
            if (raw != null && raw.size >= 100) return "base64" to raw
        }
        if (t.all { it.code < 128 && Base58.decode(it.toString()) != null } && t.length >= 80) {
            val raw = Base58.decode(t)
            if (raw != null && raw.size >= 100) return "base58" to raw
        }
        return null
    }

    fun decode(text: String): DecodedTx? {
        val detected = detect(text) ?: return null
        return decodeBytes(detected.second, detected.first)
    }

    fun decodeBytes(raw: ByteArray, encoding: String): DecodedTx? {
        return try {
            val cur = Cursor(raw)
            val sigCount = cur.compact()
            repeat(sigCount) { cur.take(64) }
            var versioned = false
            if (cur.remaining() > 0 && (cur.peek().toInt() and 0x80) != 0) {
                versioned = true
                cur.take(1)
            }
            cur.take(3) // header
            val keyCount = cur.compact()
            val keys = ArrayList<String>(keyCount)
            repeat(keyCount) { keys += Base58.encode(cur.take(32)) }
            cur.take(32) // blockhash
            val ixCount = cur.compact()
            val ixs = ArrayList<DecodedIx>()
            repeat(ixCount) {
                val progIdx = cur.u8()
                val accCount = cur.compact()
                val accs = ArrayList<String>()
                repeat(accCount) {
                    val idx = cur.u8()
                    accs += keys.getOrElse(idx) { "account#$idx" }
                }
                val dataLen = cur.compact()
                val data = cur.take(dataLen)
                val program = keys.getOrElse(progIdx) { "program#$progIdx" }
                ixs += DecodedIx(program, accs, data, ixName(program, data))
            }
            DecodedTx(encoding, raw, keys.firstOrNull(), keys, ixs, versioned)
        } catch (e: Exception) {
            ShieldLog.w("Transaction decode failed", e)
            null
        }
    }

    fun toBase64(raw: ByteArray): String = Base64.getEncoder().encodeToString(raw)

    fun ixName(program: String, data: ByteArray): String {
        if (data.isEmpty()) return "empty"
        val op = data[0].toInt() and 0xff
        return when (program) {
            SYSTEM -> when (op) {
                2 -> "System.Transfer"
                0 -> "System.CreateAccount"
                8 -> "System.Allocate"
                else -> "System.$op"
            }
            TOKEN, TOKEN_2022 -> when (op) {
                3 -> "Token.Transfer"
                4 -> "Token.Approve"
                5 -> "Token.Revoke"
                6 -> "Token.SetAuthority"
                7 -> "Token.MintTo"
                8 -> "Token.Burn"
                9 -> "Token.CloseAccount"
                12 -> "Token.TransferChecked"
                13 -> "Token.ApproveChecked"
                else -> "Token.$op"
            }
            ATA -> "AssociatedToken.Create"
            COMPUTE -> "ComputeBudget"
            MEMO, MEMO1 -> "Memo"
            else -> "Unknown.$op"
        }
    }

    fun approveAmount(data: ByteArray): Long? {
        if (data.size < 9) return null
        var v = 0L
        for (i in 0 until 8) v = v or ((data[1 + i].toLong() and 0xff) shl (8 * i))
        return v
    }

    fun setAuthorityType(data: ByteArray): Int? = if (data.size >= 2) data[1].toInt() and 0xff else null

    private class Cursor(val buf: ByteArray) {
        var i = 0
        fun remaining() = buf.size - i
        fun peek() = buf[i]
        fun u8(): Int {
            if (i >= buf.size) error("eof")
            return buf[i++].toInt() and 0xff
        }
        fun take(n: Int): ByteArray {
            if (i + n > buf.size) error("eof")
            val out = buf.copyOfRange(i, i + n)
            i += n
            return out
        }
        fun compact(): Int {
            var result = 0
            var shift = 0
            while (true) {
                val b = u8()
                result = result or ((b and 0x7f) shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
                if (shift > 21) error("compact overflow")
            }
        }
    }
}
