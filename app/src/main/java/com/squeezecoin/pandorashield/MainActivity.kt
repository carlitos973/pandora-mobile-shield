package com.squeezecoin.pandorashield

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.squeezecoin.pandorashield.engine.Extractor
import com.squeezecoin.pandorashield.engine.ScanKind
import com.squeezecoin.pandorashield.ui.PandoraRoot
import com.squeezecoin.pandorashield.ui.ShieldViewModel
import com.squeezecoin.pandorashield.ui.theme.PandoraTheme
import com.squeezecoin.pandorashield.vpn.DnsShieldVpnService

class MainActivity : ComponentActivity() {
    private val vm: ShieldViewModel by viewModels()
    private var vpnRunning by mutableStateOf(false)
    private var pendingScan: String? = null
    private var openReceipts by mutableStateOf(false)
    private var openReceiptId by mutableStateOf<String?>(null)

    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val phonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) com.squeezecoin.pandorashield.call.CallStateWatcher.start(this)
    }
    private val contactsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            com.squeezecoin.pandorashield.call.ContactNameCache.refresh(this)
            vm.repairCalls()
        }
    }
    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) startVpn()
    }
    private val rolePermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingScan = intent.getStringExtra("scan_text") ?: extractShare(intent)
        openReceipts = intent.getStringExtra("open") == "receipts"
        openReceiptId = intent.getStringExtra("receipt_id")
        setContent {
            PandoraTheme {
                PandoraRoot(
                    vm = vm,
                    onRequestNotifications = { requestNotifications() },
                    onRequestNotificationAccess = { openNotificationAccess() },
                    onRequestVpn = { prepareVpn() },
                    onRequestCallRole = { requestCallRole() },
                    onRequestContacts = { requestContacts() },
                    onRequestOverlay = { requestOverlay() },
                    onToggleVpn = { on -> if (on) prepareVpn() else stopVpn() },
                    vpnRunning = vpnRunning,
                    initialScan = pendingScan,
                    openReceipts = openReceipts,
                    initialReceiptId = openReceiptId,
                )
            }
        }
        pendingScan?.let { vm.scan(it, ScanKind.SHARE) }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            phonePermission.launch(Manifest.permission.READ_PHONE_STATE)
        } else {
            com.squeezecoin.pandorashield.call.CallStateWatcher.start(this)
        }
    }

    override fun onResume() {
        super.onResume()
        vpnRunning = DnsShieldVpnService.isRunning
        com.squeezecoin.pandorashield.call.ContactNameCache.ensureLoaded(this)
        maybeClipboardCheck()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val text = intent.getStringExtra("scan_text") ?: extractShare(intent)
        if (!text.isNullOrBlank()) vm.scan(text, ScanKind.SHARE)
        intent.getStringExtra("receipt_id")?.let { openReceiptId = it }
        if (intent.getStringExtra("open") == "receipts") openReceipts = true
    }

    private fun maybeClipboardCheck() {
        val settings = vm.settings.value
        if (!settings.onboardingDone || !settings.clipboardCheck || !settings.caCheck) return
        val clip = try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        } catch (_: Exception) {
            null
        } ?: return
        if (clip == lastClip) return
        val items = Extractor.extract(clip)
        if (items.isEmpty()) return
        lastClip = clip
        vm.scan(clip, ScanKind.CLIPBOARD)
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestContacts() {
        contactsPermission.launch(Manifest.permission.READ_CONTACTS)
    }

    private fun openNotificationAccess() {
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    private fun requestOverlay() {
        if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this)) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:$packageName"),
                ),
            )
        }
    }

    private fun prepareVpn() {
        val prep = VpnService.prepare(this)
        if (prep != null) vpnPermission.launch(prep) else startVpn()
    }

    private fun startVpn() {
        DnsShieldVpnService.start(this)
        vpnRunning = true
        vm.setShield(true)
    }

    private fun stopVpn() {
        DnsShieldVpnService.stop(this)
        vpnRunning = false
    }

    private fun requestCallRole() {
        if (Build.VERSION.SDK_INT >= 29) {
            val rm = getSystemService(RoleManager::class.java)
            if (rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && !rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)) {
                rolePermission.launch(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
            }
        }
    }

    private fun extractShare(intent: Intent?): String? {
        if (intent == null) return null
        return when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        }
    }

    companion object {
        private var lastClip: String? = null
    }
}
