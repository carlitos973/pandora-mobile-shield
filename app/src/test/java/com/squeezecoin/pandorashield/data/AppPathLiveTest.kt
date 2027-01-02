package com.squeezecoin.pandorashield.data

import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.engine.GateVerdict
import com.squeezecoin.pandorashield.engine.ScanKind
import com.squeezecoin.pandorashield.notify.LinkScannerService
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = PandoraApp::class)
class AppPathLiveTest {
    @Test
    fun listsOffCorpusThroughScanAndStoreAndLinkScanner() = runBlocking<Unit> {
        assumeTrue(System.getenv("LIVE_SCAN") == "1")
        val app = ApplicationProvider.getApplicationContext<PandoraApp>()
        app.repo.listsEnabled = false
        app.repo.settings.setShield(true)
        app.repo.settings.setLinks(true)
        val limit = System.getenv("LIVE_LIMIT")?.toIntOrNull()
        val urls = corpus(limit)
        val csv = File("/tmp/app_path_results.csv")
        csv.writeText("path,set,url,gate,why\n")
        var storeClear = 0
        urls.forEach { (set, url) ->
            val (result, _) = app.repo.scanAndStore(url, ScanKind.LINK, inputSource = "paste")
            if (result.gate == GateVerdict.CLEAR || result.gate == GateVerdict.PASS) storeClear++
            csv.appendText("scanAndStore,$set,$url,${result.gate},\"${result.reason.replace("\"", "'").replace("\n", " ")}\"\n")
        }
        val service = Robolectric.buildService(LinkScannerService::class.java).create().get()
        var serviceClear = 0
        var serviceSeen = 0
        urls.forEachIndexed { index, (set, url) ->
            val notification = Notification.Builder(app, "link-alerts")
                .setContentTitle("link")
                .setContentText(url)
                .build()
            val sbn = StatusBarNotification(
                "com.discord",
                "com.discord",
                10_000 + index,
                "path-$index",
                0,
                0,
                0,
                notification,
                Process.myUserHandle(),
                System.currentTimeMillis(),
            )
            val postedAt = System.currentTimeMillis()
            service.onNotificationPosted(sbn)
            val gate = waitForNotifyGate(app, url, postedAt)
            if (gate == null) {
                val settings = app.repo.settings.current()
                println("miss shield=${settings.shieldEnabled} links=${settings.linkScanner} receipts=${app.repo.debugReceipts()}")
            }
            if (gate != null) {
                serviceSeen++
                if (gate == GateVerdict.CLEAR || gate == GateVerdict.PASS) serviceClear++
                csv.appendText("LinkScannerService,$set,$url,$gate,\"\"\n")
            } else {
                csv.appendText("LinkScannerService,$set,$url,MISSING,\"no receipt\"\n")
            }
        }
        val summary = "scanAndStore n=${urls.size} clear_or_pass=$storeClear\n" +
            "LinkScannerService n=${urls.size} receipts=$serviceSeen clear_or_pass=$serviceClear\n"
        File("/tmp/app_path_summary.txt").writeText(summary)
        println(summary)
        assertThat(serviceSeen).isEqualTo(urls.size)
    }

    private suspend fun waitForNotifyGate(app: PandoraApp, url: String, postedAt: Long): GateVerdict? {
        repeat(80) {
            val row = app.repo.latestNotifyReceipt(url, postedAt)
            if (row != null && row.gate != GateVerdict.INCOMPLETE.name && !row.reason.contains("Not verified yet")) {
                return runCatching { GateVerdict.valueOf(row.gate) }.getOrNull()
            }
            delay(500)
        }
        return null
    }

    private fun corpus(limit: Int?): List<Pair<String, String>> {
        val open = File("/tmp/openphish.txt").readLines().map { it.trim() }.filter { it.startsWith("http") }
        val sealJson = org.json.JSONObject(File("/tmp/scam-lists/seal_phishfeed_crypto.json").readText()).getJSONArray("hosts")
        val seal = (0 until sealJson.length()).map { "https://" + sealJson.getJSONObject(it).getString("host") }
        val mm = File("/tmp/heldout-mm.txt").readLines().map { it.trim() }.filter { it.startsWith("http") }
        val ss = File("/tmp/heldout-ss.txt").readLines().map { it.trim() }.filter { it.startsWith("http") }
        val all = open.map { "openphish" to it } + seal.map { "seal" to it } + mm.map { "metamask-48h" to it } + ss.map { "scamsniffer-48h" to it }
        return if (limit != null) all.take(limit) else all
    }
}
