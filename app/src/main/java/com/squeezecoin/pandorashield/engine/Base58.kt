package com.squeezecoin.pandorashield.engine

object Base58 {
    private const val ALPHABET = "123456789ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"
    private val INDEX = IntArray(128) { -1 }.also { arr ->
        ALPHABET.forEachIndexed { i, c -> arr[c.code] = i }
    }

    fun decode(input: String): ByteArray? {
        if (input.isEmpty()) return ByteArray(0)
        val digits = ArrayList<Int>()
        digits.add(0)
        for (ch in input) {
            val code = ch.code
            if (code >= 128 || INDEX[code] < 0) return null
            var carry = INDEX[code]
            for (i in digits.indices) {
                carry += digits[i] * 58
                digits[i] = carry and 0xff
                carry = carry shr 8
            }
            while (carry > 0) {
                digits.add(carry and 0xff)
                carry = carry shr 8
            }
        }
        var zeros = 0
        while (zeros < input.length && input[zeros] == '1') zeros++
        val out = ByteArray(zeros + digits.size)
        for (i in digits.indices) out[out.size - 1 - i] = digits[i].toByte()
        return out
    }

    fun encode(input: ByteArray): String {
        if (input.isEmpty()) return ""
        var zeros = 0
        while (zeros < input.size && input[zeros] == 0.toByte()) zeros++
        val digits = ArrayList<Int>()
        digits.add(0)
        for (b in input) {
            var carry = b.toInt() and 0xff
            for (i in digits.indices) {
                carry += digits[i] shl 8
                digits[i] = carry % 58
                carry /= 58
            }
            while (carry > 0) {
                digits.add(carry % 58)
                carry /= 58
            }
        }
        val sb = StringBuilder()
        repeat(zeros) { sb.append('1') }
        for (i in digits.indices.reversed()) sb.append(ALPHABET[digits[i]])
        return sb.toString()
    }
}
