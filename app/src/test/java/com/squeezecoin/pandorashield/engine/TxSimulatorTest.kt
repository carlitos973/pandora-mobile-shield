package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test

class TxSimulatorTest {
    @Test
    fun unlimitedApproveIsBlockEvenIfSimulationSucceeds() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """{"jsonrpc":"2.0","result":{"value":{"err":null,"logs":["Program log: ok"],"preBalances":[1000],"postBalances":[900]}}}""",
            ),
        )
        server.start()
        try {
            val sim = TxSimulator(SolanaRpcClient(listOf(server.url("/").toString().trimEnd('/'))))
                .inspect(TxFixture.base64(TxFixture.approveTx()))
            assertThat(sim).isNotNull()
            assertThat(sim!!.findings.any { it.code == "approve" && it.level == "red" }).isTrue()
            assertThat(sim.simulated).isTrue()
            val (gate, _) = TxSimulator().gate(sim, domainBlocked = false)
            assertThat(gate).isEqualTo(GateVerdict.BLOCK)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun setAuthorityOwnerChangeIsBlock() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setBody("""{"jsonrpc":"2.0","result":{"value":{"err":null,"logs":[]}}}"""))
        server.start()
        try {
            val sim = TxSimulator(SolanaRpcClient(listOf(server.url("/").toString().trimEnd('/'))))
                .inspect(TxFixture.base58(TxFixture.setAuthorityTx()))
            assertThat(sim!!.findings.any { it.code == "set_authority" }).isTrue()
            assertThat(TxSimulator().gate(sim, false).first).isEqualTo(GateVerdict.BLOCK)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun unknownProgramIsHoldWhenSimulationUnavailable() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(503).setBody("down"))
        server.start()
        try {
            val sim = TxSimulator(SolanaRpcClient(listOf(server.url("/").toString().trimEnd('/'))))
                .inspect(TxFixture.base64(TxFixture.unknownProgramTx()))
            assertThat(sim!!.unknownPrograms).isNotEmpty()
            assertThat(TxSimulator().gate(sim, false).first).isEqualTo(GateVerdict.HOLD)
        } finally {
            server.shutdown()
        }
    }
}
