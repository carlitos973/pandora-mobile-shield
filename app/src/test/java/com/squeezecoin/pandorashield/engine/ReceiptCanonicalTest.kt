package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.json.JSONObject
import org.junit.Test

class ReceiptCanonicalTest {
    @Test
    fun matchesOfficialNestedKeySortVector() {
        val input = JSONObject("""{"z":1,"a":[3,1,2],"m":{"b":true,"a":null}}""")
        assertThat(ReceiptCanonical.canon(input)).isEqualTo("""{"a":[3,1,2],"m":{"a":null,"b":true},"z":1}""")
        assertThat(ReceiptCanonical.hashReceipt(input))
            .isEqualTo("2a9175f6fc5a61e0f853c0039ebc4b11cc993a07ab8f2904575178f973f32dd6")
    }

    @Test
    fun unicodeIsNotNormalized() {
        val input = JSONObject()
        input.put("real", "sample")
        input.put("spoof", "s\u0430mple")
        assertThat(ReceiptCanonical.canon(input)).isEqualTo("""{"real":"sample","spoof":"sаmple"}""")
        assertThat(ReceiptCanonical.hashReceipt(input))
            .isEqualTo("ce603a6a502ae9694a791c7e48b07c9847ee5f7db2bb0b43d6e8a98390fbe9c3")
    }

    @Test
    fun sampleReceiptsAreDetected() {
        assertThat(ReceiptCanonical.isSampleReceipt(JSONObject().put("sample_data", true))).isTrue()
        assertThat(ReceiptCanonical.isSampleReceipt(JSONObject().put("receipt_id", "PB-SAMPLE-1"))).isTrue()
        assertThat(ReceiptCanonical.isSampleReceipt(JSONObject().put("receipt_id", "PBM-ABC"))).isFalse()
    }

    @Test
    fun engineReceiptUsesPandoraFields() {
        val engine = PandoraEngine(blocklist = { listOf("sowallet.app") }, allowlist = { emptyList() })
        val result = engine.scanDomain("sowallet.app", ScanKind.LINK)
        val (json, hash) = engine.receiptFor(result)
        assertThat(json.getString("verdict")).isEqualTo("HIGH RISK")
        assertThat(json.getString("gate")).isEqualTo("BLOCK")
        assertThat(json.getString("receipt_id")).startsWith("PBM-")
        assertThat(json.getBoolean("sample_data")).isFalse()
        assertThat(hash).hasLength(64)
        assertThat(ReceiptCanonical.hashReceipt(json)).isEqualTo(hash)
    }

    @Test
    fun receiptRecordsVitalStatusAndSources() {
        val vitals = TokenVitals(
            mint = "AhrmfkzcCP6McHjmoXUZHR6iMSjktVTSWMLVd4KnSd9K",
            liquidityUsd = 45282.0,
            checks = listOf(
                VitalCheck("liquidity", "single", "45282", "GeckoTerminal", "45282", note = "single"),
            ),
        )
        val engine = PandoraEngine({ emptyList() }, { emptyList() })
        val result = ScanResult(
            kind = ScanKind.SHARE,
            subject = vitals.mint,
            gate = GateVerdict.HOLD,
            headline = "CAUTION",
            pandoraVerdict = "WATCH",
            reason = "seen",
            nextStep = "pause",
            flags = emptyList(),
            vitals = vitals,
        )
        val (json, hash) = engine.receiptFor(result)
        val liq = json.getJSONObject("vitals").getJSONObject("liquidity_usd")
        assertThat(liq.getDouble("value")).isEqualTo(45282.0)
        assertThat(liq.getString("status")).isEqualTo("unconfirmed")
        assertThat(liq.getJSONArray("sources").getString(0)).isEqualTo("GeckoTerminal")
        assertThat(ReceiptCanonical.hashReceipt(json)).isEqualTo(hash)
    }
}
