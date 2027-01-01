package com.squeezecoin.pandorashield.engine

import java.io.ByteArrayOutputStream

object TxFixture {
    fun approveTx(): ByteArray = legacy(
        keys = listOf(key(1), key(2), SolanaTx.TOKEN),
        programIndex = 2,
        accountIndexes = listOf(0, 1),
        data = byteArrayOf(4) + le64(-1L),
    )

    fun setAuthorityTx(): ByteArray = legacy(
        keys = listOf(key(1), key(3), SolanaTx.TOKEN),
        programIndex = 2,
        accountIndexes = listOf(0),
        data = byteArrayOf(6, 2, 1) + ByteArray(32) { 9 },
    )

    fun unknownProgramTx(): ByteArray = legacy(
        keys = listOf(key(1), key(4)),
        programIndex = 1,
        accountIndexes = listOf(0),
        data = byteArrayOf(1, 2, 3),
    )

    fun base64(raw: ByteArray): String = SolanaTx.toBase64(raw)
    fun base58(raw: ByteArray): String = Base58.encode(raw)

    private fun key(seed: Int) = Base58.encode(ByteArray(32) { seed.toByte() })

    private fun legacy(
        keys: List<String>,
        programIndex: Int,
        accountIndexes: List<Int>,
        data: ByteArray,
    ): ByteArray {
        val msg = ByteArrayOutputStream()
        msg.write(byteArrayOf(1, 0, 0))
        writeCompact(msg, keys.size)
        keys.forEach { msg.write(Base58.decode(it)) }
        msg.write(ByteArray(32) { 7 })
        writeCompact(msg, 1)
        msg.write(programIndex)
        writeCompact(msg, accountIndexes.size)
        accountIndexes.forEach { msg.write(it) }
        writeCompact(msg, data.size)
        msg.write(data)
        val out = ByteArrayOutputStream()
        writeCompact(out, 1)
        out.write(ByteArray(64) { 3 })
        out.write(msg.toByteArray())
        return out.toByteArray()
    }

    private fun le64(v: Long): ByteArray {
        val out = ByteArray(8)
        var x = v
        for (i in 0 until 8) {
            out[i] = (x and 0xff).toByte()
            x = x ushr 8
        }
        return out
    }

    private fun writeCompact(out: ByteArrayOutputStream, value: Int) {
        var v = value
        while (true) {
            val b = v and 0x7f
            v = v ushr 7
            if (v == 0) {
                out.write(b)
                return
            }
            out.write(b or 0x80)
        }
    }
}
