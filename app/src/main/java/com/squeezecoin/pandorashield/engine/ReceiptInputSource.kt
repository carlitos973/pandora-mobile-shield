package com.squeezecoin.pandorashield.engine

import org.json.JSONObject

/** Records how a Scan tab value was captured. Does not change the verdict. */
object ReceiptInputSource {
    fun stamp(json: JSONObject, source: String): JSONObject {
        val normalized = when (source) {
            "qr", "ocr", "paste" -> source
            else -> "paste"
        }
        json.put("input_source", normalized)
        return json
    }
}
