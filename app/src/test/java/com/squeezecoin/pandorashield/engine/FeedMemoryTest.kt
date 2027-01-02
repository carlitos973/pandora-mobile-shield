package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.File

class FeedMemoryTest {
    @Test
    fun fortyEightConcurrentVerifiesParseAFifteenMegFeedOnceAndStayInBudget() = runBlocking<Unit> {
        val dir = File.createTempFile("pandora-feed-mem", "").apply { delete(); mkdirs() }
        val feeds = File(dir, "scam-feeds").apply { mkdirs() }
        val feed = File(feeds, "feed-1.txt")
        writeSyntheticFeed(feed, targetBytes = 15_000_000)
        File(feeds, "refreshed_at").writeText(System.currentTimeMillis().toString())
        assertThat(feed.length()).isAtLeast(15_000_000)

        val lookup = LiveSiteLookup(dir)
        val engine = SiteVerdictEngine(lookup)
        lookup.ensureFeedsLoaded()
        assertThat(lookup.feedParseCount()).isEqualTo(1)
        assertThat(lookup.feedsReady()).isTrue()
        assertThat(lookup.lists("evil-1.example").hit).isEqualTo("evil-1.example")

        System.gc()
        val before = usedMemory()
        val reports = (1..48).map { index ->
            async {
                lookup.feedsReady()
                engine.verify("https://host-$index.example/login")
            }
        }.awaitAll()
        System.gc()
        val growth = usedMemory() - before

        assertThat(lookup.feedParseCount()).isEqualTo(1)
        assertThat(reports).hasSize(48)
        assertThat(growth).isLessThan(MEMORY_BUDGET_BYTES)
        assertThat(File("/workspace/app/src/main/AndroidManifest.xml").takeIf { it.exists() } ?: File("src/main/AndroidManifest.xml"))
            .isNotNull()
        val manifest = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        ).first { it.exists() }.readText()
        assertThat(manifest).doesNotContain("largeHeap")
        dir.deleteRecursively()
    }

    @Test
    fun feedsReadyDoesNotParseCachedFeeds() = runBlocking<Unit> {
        val dir = File.createTempFile("pandora-feed-flag", "").apply { delete(); mkdirs() }
        val feeds = File(dir, "scam-feeds").apply { mkdirs() }
        File(feeds, "feed-0.txt").writeText("""{"blacklist":["cached-evil.example"],"whitelist":[]}""")
        File(feeds, "refreshed_at").writeText(System.currentTimeMillis().toString())
        val lookup = LiveSiteLookup(dir)
        assertThat(lookup.feedsReady()).isFalse()
        assertThat(lookup.feedParseCount()).isEqualTo(0)
        lookup.ensureFeedsLoaded()
        assertThat(lookup.feedsReady()).isTrue()
        assertThat(lookup.feedParseCount()).isEqualTo(1)
        lookup.feedsReady()
        lookup.feedsReady()
        assertThat(lookup.feedParseCount()).isEqualTo(1)
        dir.deleteRecursively()
    }

    private fun writeSyntheticFeed(file: File, targetBytes: Long) {
        file.bufferedWriter().use { writer ->
            writer.write("[")
            var written = 1L
            var index = 0
            while (written < targetBytes) {
                val item = if (index == 0) "\"evil-1.example\"" else "\"host-$index.example\""
                if (index > 0) {
                    writer.write(",")
                    written += 1
                }
                writer.write(item)
                written += item.length
                index++
            }
            writer.write("]")
        }
    }

    private fun usedMemory(): Long {
        val runtime = Runtime.getRuntime()
        return runtime.totalMemory() - runtime.freeMemory()
    }

    companion object {
        private const val MEMORY_BUDGET_BYTES = 96L * 1024L * 1024L
    }
}
