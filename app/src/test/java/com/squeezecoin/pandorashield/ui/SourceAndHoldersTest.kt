package com.squeezecoin.pandorashield.ui

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.engine.FeedBackoff
import com.squeezecoin.pandorashield.engine.GeckoSnapshot
import org.junit.After
import org.junit.Test

class SourceAndHoldersTest {
    @After
    fun reset() = FeedBackoff.clear()

    @Test
    fun rateLimitedFeedCollapsesToOneMutedLine() {
        val line = sourceLogLine(
            "GeckoTerminal",
            ok = false,
            detail = "HTTP 429 from https://api.geckoterminal.com/api/v2/networks/solana/tokens/abc",
            coveredElsewhere = true,
        )
        assertThat(line).isEqualTo("GeckoTerminal: rate-limited, skipped (DexScreener + RPC used)")
        assertThat(line).doesNotContain("https://")
    }

    @Test
    fun holderCountUsesCompactFeedOnlyCopy() {
        assertThat(compactHolders(2_143_859)).isEqualTo("~2.14M")
    }

    @Test
    fun geckoBackoffSkipsRepeatRateLimitsForSixtySeconds() {
        val mint = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
        FeedBackoff.remember(mint, GeckoSnapshot(false, "HTTP 429 from GeckoTerminal"), now = 1_000L)
        assertThat(FeedBackoff.rateLimited(mint, now = 30_000L)).isTrue()
        assertThat(FeedBackoff.rateLimited(mint, now = 62_000L)).isFalse()
    }
}
