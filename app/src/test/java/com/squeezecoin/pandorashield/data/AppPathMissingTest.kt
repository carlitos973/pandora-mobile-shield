package com.squeezecoin.pandorashield.data

import android.app.Notification
import android.os.Process
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.engine.GateVerdict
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
class AppPathMissingTest {
    @Test
    fun rescanMissingLinkScannerReceipts() = runBlocking<Unit> {
        assumeTrue(System.getenv("LIVE_SCAN") == "1")
        val missing = File("/tmp/app_path_results.csv").readLines().drop(1).mapNotNull { line ->
            val parts = line.split(",", limit = 5)
            if (parts.size >= 4 && parts[0] == "LinkScannerService" && parts[3] == "MISSING") parts[2] else null
        }
        val app = ApplicationProvider.getApplicationContext<PandoraApp>()
        app.repo.listsEnabled = false
        app.repo.settings.setShield(true)
        app.repo.settings.setLinks(true)
        val service = Robolectric.buildService(LinkScannerService::class.java).create().get()
        var seen = 0
        var clear = 0
        val csv = File("/tmp/app_path_missing_rescan.csv")
        csv.writeText("url,gate\n")
        missing.forEachIndexed { index, url ->
            val notification = Notification.Builder(app, "link-alerts")
                .setContentTitle("link")
                .setContentText(url)
                .build()
            val sbn = StatusBarNotification(
                "com.discord", "com.discord", 20_000 + index, "missing-$index",
                0, 0, 0, notification, Process.myUserHandle(), System.currentTimeMillis(),
            )
            val postedAt = System.currentTimeMillis()
            service.onNotificationPosted(sbn)
            var gate: GateVerdict? = null
            repeat(80) {
                if (gate == null) {
                    val row = app.repo.latestNotifyReceipt(url, postedAt)
                    if (row != null && row.gate != GateVerdict.INCOMPLETE.name && !row.reason.contains("Not verified yet")) {
                        gate = runCatching { GateVerdict.valueOf(row.gate) }.getOrNull()
                    } else {
                        delay(500)
                    }
                }
            }
            if (gate != null) {
                seen++
                if (gate == GateVerdict.CLEAR || gate == GateVerdict.PASS) clear++
            }
            csv.appendText("$url,${gate ?: "MISSING"}\n")
        }
        val summary = "missing_rescan n=${missing.size} receipts=$seen clear_or_pass=$clear"
        File("/tmp/app_path_missing_summary.txt").writeText(summary)
        println(summary)
        assertThat(seen).isEqualTo(missing.size)
    }
}
