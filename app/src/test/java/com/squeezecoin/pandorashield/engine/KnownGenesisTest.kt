package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class KnownGenesisTest {
    @Test
    fun bundledDatesMatchTheRecordedBlockTimes() {
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC)
        assertThat(KnownGenesis.entries).isNotEmpty()
        KnownGenesis.entries.forEach { entry ->
            assertThat(entry.signature.length).isAtLeast(64)
            assertThat(fmt.format(Instant.ofEpochSecond(entry.blockTimeSec))).isEqualTo(entry.launchDate)
            assertThat(KnownGenesis.lookup(entry.mint)?.launchDate).isEqualTo(entry.launchDate)
        }
        assertThat(KnownGenesis.lookup("AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt")?.launchDate)
            .isEqualTo("2025-07-29")
        assertThat(KnownGenesis.lookup("DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263")?.launchDate)
            .isEqualTo("2022-12-08")
        assertThat(KnownGenesis.lookup("JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN")?.launchDate)
            .isEqualTo("2024-01-25")
        assertThat(KnownGenesis.lookup("EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm")?.launchDate)
            .isEqualTo("2023-11-20")
        assertThat(KnownGenesis.lookup("EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v")?.launchDate)
            .isEqualTo("2021-09-16")
    }
}
