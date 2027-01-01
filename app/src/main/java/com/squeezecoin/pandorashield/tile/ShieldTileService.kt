package com.squeezecoin.pandorashield.tile

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.squeezecoin.pandorashield.MainActivity
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.engine.ScanKind
import kotlinx.coroutines.launch

/**
 * Quick-settings tile: opens the CA / link check. If the clipboard holds a
 * Solana address or URL, it scans that immediately.
 */
class ShieldTileService : TileService() {
    override fun onStartListening() {
        qsTile?.state = Tile.STATE_ACTIVE
        qsTile?.label = "Pandora check"
        qsTile?.updateTile()
    }

    override fun onClick() {
        val clip = readClipboard()
        if (!clip.isNullOrBlank()) {
            PandoraApp.instance.appScope.launch {
                PandoraApp.instance.repo.scanAndStore(clip, ScanKind.CA, localOnly = false)
            }
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open", "scan")
            putExtra("scan_text", clip)
        }
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(
                android.app.PendingIntent.getActivity(
                    this,
                    9,
                    intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun readClipboard(): String? {
        return try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        } catch (_: Exception) {
            null
        }
    }
}
