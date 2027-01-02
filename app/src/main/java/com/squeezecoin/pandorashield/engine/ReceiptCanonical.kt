package com.squeezecoin.pandorashield.engine

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Canonical JSON + SHA-256 matching pandora.squeezecoinhq.com/canonical.js:
 * keys sorted recursively in UTF-16 code-unit order, array order preserved,
 * no extra whitespace, no Unicode normalization.
 */
object ReceiptCanonical {
    fun canon(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> canonObject(value)
        is JSONArray -> canonArray(value)
        is Map<*, *> -> canonMap(value)
        is Collection<*> -> "[" + value.joinToString(",") { canon(it) } + "]"
        is Boolean -> if (value) "true" else "false"
        is Int, is Long, is Short, is Byte -> value.toString()
        is Float, is Double -> jsonNumber(value.toDouble())
        is Number -> jsonNumber(value.toDouble())
        is String -> jsonString(value)
        else -> jsonString(value.toString())
    }

    fun sha256Hex(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { b -> "%02x".format(b) }
    }

    fun hashReceipt(receipt: JSONObject): String = sha256Hex(canon(receipt))

    fun hashReceiptJson(json: String): String = hashReceipt(JSONObject(json))

    fun isSampleReceipt(obj: JSONObject): Boolean {
        if (obj.optBoolean("sample_data", false)) return true
        val rid = obj.optString("receipt_id").trim()
        val rep = obj.optString("report_id").trim()
        return rid.startsWith("PB-SAMPLE-", ignoreCase = true) ||
            rep.startsWith("PB-SAMPLE-", ignoreCase = true)
    }

    fun toJsonObject(map: Map<String, Any?>): JSONObject {
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, wrap(v)) }
        return obj
    }

    private fun wrap(v: Any?): Any = when (v) {
        null -> JSONObject.NULL
        is Map<*, *> -> {
            val o = JSONObject()
            v.forEach { (k, value) -> if (k != null) o.put(k.toString(), wrap(value)) }
            o
        }
        is Collection<*> -> {
            val a = JSONArray()
            v.forEach { a.put(wrap(it)) }
            a
        }
        is Array<*> -> {
            val a = JSONArray()
            v.forEach { a.put(wrap(it)) }
            a
        }
        else -> v
    }

    private fun canonObject(obj: JSONObject): String {
        val keys = obj.keys().asSequence().toList().sorted()
        return keys.joinToString(",", "{", "}") { key ->
            jsonString(key) + ":" + canon(obj.opt(key))
        }
    }

    private fun canonArray(arr: JSONArray): String {
        val parts = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            parts += canon(arr.opt(i))
        }
        return parts.joinToString(",", "[", "]")
    }

    private fun canonMap(map: Map<*, *>): String {
        val keys = map.keys.map { it.toString() }.sorted()
        return keys.joinToString(",", "{", "}") { key ->
            jsonString(key) + ":" + canon(map[key])
        }
    }

    internal fun jsonNumber(d: Double): String {
        if (d.isNaN() || d.isInfinite()) return "null"
        if (d == 0.0) return "0"
        val exact = java.math.BigDecimal(d.toString()).stripTrailingZeros()
        if (kotlin.math.abs(d) >= 1e-6 && kotlin.math.abs(d) < 1e21) return exact.toPlainString()
        val digits = exact.unscaledValue().abs().toString()
        val exponent = digits.length - 1 - exact.scale()
        val mantissa = if (digits.length == 1) digits else digits.take(1) + "." + digits.drop(1)
        return (if (d < 0) "-" else "") + mantissa + (if (exponent < 0) "e-" else "e+") + kotlin.math.abs(exponent)
    }

    fun jsonString(s: String): String {
        val sb = StringBuilder("\"")
        for (ch in s) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append("\\u%04x".format(ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
