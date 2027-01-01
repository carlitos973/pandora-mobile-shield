package com.squeezecoin.pandorashield.engine

import kotlin.math.abs
import kotlin.math.max

data class VitalCheck(
    val field: String,
    val status: String,
    val shown: String,
    val sourceA: String,
    val valueA: String,
    val sourceB: String? = null,
    val valueB: String? = null,
    val note: String,
)

object AccuracyGate {
    const val DISAGREE_RATIO = 0.20

    fun numeric(
        field: String,
        sourceA: String,
        valueA: Double?,
        sourceB: String,
        valueB: Double?,
        format: (Double) -> String = { trim(it) },
    ): Pair<Double?, VitalCheck> {
        if (valueA == null && valueB == null) {
            return null to VitalCheck(field, "missing", "unavailable", sourceA, "unavailable", sourceB, "unavailable", "No source returned $field.")
        }
        if (valueA == null || valueB == null) {
            val only = valueA ?: valueB!!
            val src = if (valueA != null) sourceA else sourceB
            val other = if (valueA != null) sourceB else sourceA
            return only to VitalCheck(
                field, "single", format(only), src, format(only), other, "unavailable",
                "single source ($src). Not confirmed by $other.",
            )
        }
        val denom = max(abs(valueA), abs(valueB)).coerceAtLeast(1e-12)
        val ratio = abs(valueA - valueB) / denom
        return if (ratio > DISAGREE_RATIO) {
            val conservative = minOf(valueA, valueB)
            conservative to VitalCheck(
                field, "disagree", format(conservative),
                sourceA, format(valueA), sourceB, format(valueB),
                "sources disagree by ${"%.0f".format(ratio * 100)}%. Showing the lower value.",
            )
        } else {
            valueA to VitalCheck(
                field, "confirmed", format(valueA),
                sourceA, format(valueA), sourceB, format(valueB),
                "Confirmed by $sourceA and $sourceB.",
            )
        }
    }

    fun authority(
        field: String,
        sourceA: String,
        valueA: String?,
        sourceB: String,
        valueB: String?,
    ): Pair<String?, VitalCheck> {
        fun label(v: String?) = when (v?.lowercase()) {
            "yes" -> "active"
            "no" -> "renounced"
            else -> "unavailable"
        }
        if (valueA == null && valueB == null) {
            return null to VitalCheck(field, "missing", "unavailable", sourceA, "unavailable", sourceB, "unavailable", "No source returned $field.")
        }
        if (valueA == null || valueB == null) {
            val only = valueA ?: valueB
            val src = if (valueA != null) sourceA else sourceB
            return only to VitalCheck(field, "single", label(only), src, label(only), if (valueA != null) sourceB else sourceA, "unavailable", "single source ($src).")
        }
        return if (!valueA.equals(valueB, true)) {
            // Active is the conservative reading: do not call an authority renounced if either source says it is on.
            val conservative = if (valueA.equals("yes", true) || valueB.equals("yes", true)) "yes" else valueA
            conservative to VitalCheck(
                field, "disagree", label(conservative),
                sourceA, label(valueA), sourceB, label(valueB),
                "sources disagree. Showing active if either source reports the authority on.",
            )
        } else {
            valueA to VitalCheck(field, "confirmed", label(valueA), sourceA, label(valueA), sourceB, label(valueB), "Confirmed by $sourceA and $sourceB.")
        }
    }

    private fun trim(v: Double): String =
        if (abs(v) >= 1) String.format(java.util.Locale.US, "%,.2f", v) else LiquidityMath.formatPrice(v).removePrefix("$")
}
