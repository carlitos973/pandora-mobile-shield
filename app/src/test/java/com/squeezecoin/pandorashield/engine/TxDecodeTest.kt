package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TxDecodeTest {
    @Test
    fun decodesApproveFromBase64AndBase58() {
        val raw = TxFixture.approveTx()
        val b64 = SolanaTx.decode(TxFixture.base64(raw))
        val b58 = SolanaTx.decode(TxFixture.base58(raw))
        assertThat(b64).isNotNull()
        assertThat(b58).isNotNull()
        assertThat(b64!!.instructions.single().name).isEqualTo("Token.Approve")
        assertThat(SolanaTx.approveAmount(b64.instructions.single().data)).isEqualTo(-1L)
        assertThat(b58!!.instructions.single().name).isEqualTo("Token.Approve")
    }

    @Test
    fun decodesSetAuthorityOwnerChange() {
        val decoded = SolanaTx.decodeBytes(TxFixture.setAuthorityTx(), "raw")
        assertThat(decoded!!.instructions.single().name).isEqualTo("Token.SetAuthority")
        assertThat(SolanaTx.setAuthorityType(decoded.instructions.single().data)).isEqualTo(2)
    }

    @Test
    fun unknownProgramIsNamedUnknown() {
        val decoded = SolanaTx.decodeBytes(TxFixture.unknownProgramTx(), "raw")
        assertThat(decoded!!.instructions.single().programId).isNotEqualTo(SolanaTx.TOKEN)
        assertThat(decoded.instructions.single().name).startsWith("Unknown")
    }

    @Test
    fun mintAddressIsNotTreatedAsTransaction() {
        assertThat(SolanaTx.detect("AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt")).isNull()
    }

    @Test
    fun base58RoundTrip() {
        val raw = ByteArray(32) { it.toByte() }
        assertThat(Base58.decode(Base58.encode(raw))).isEqualTo(raw)
    }
}
