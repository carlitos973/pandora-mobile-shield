package com.squeezecoin.pandorashield.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.squeezecoin.pandorashield.data.ReceiptEntity
import com.squeezecoin.pandorashield.engine.ScanKind
import com.squeezecoin.pandorashield.engine.ScanResult
import com.squeezecoin.pandorashield.ui.theme.BlockRed
import com.squeezecoin.pandorashield.ui.theme.HoldAmber
import com.squeezecoin.pandorashield.ui.theme.Ink
import com.squeezecoin.pandorashield.ui.theme.Lemon
import com.squeezecoin.pandorashield.ui.theme.Mute
import com.squeezecoin.pandorashield.ui.theme.Panel
import com.squeezecoin.pandorashield.ui.theme.PassGreen
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PandoraRoot(
    vm: ShieldViewModel,
    onRequestNotifications: () -> Unit,
    onRequestNotificationAccess: () -> Unit,
    onRequestVpn: () -> Unit,
    onRequestCallRole: () -> Unit,
    onRequestContacts: () -> Unit,
    onToggleVpn: (Boolean) -> Unit,
    vpnRunning: Boolean,
    initialScan: String? = null,
) {
    val settings by vm.settings.collectAsState()
    if (!settings.onboardingDone) {
        OnboardingScreen(
            onRequestNotifications = onRequestNotifications,
            onRequestNotificationAccess = onRequestNotificationAccess,
            onRequestVpn = onRequestVpn,
            onRequestCallRole = onRequestCallRole,
            onDone = { vm.finishOnboarding() },
        )
        return
    }
    var tab by remember { mutableIntStateOf(if (initialScan != null) 1 else 0) }
    Scaffold(
        containerColor = Ink,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Pandora Mobile Shield", fontWeight = FontWeight.Bold)
                        Text("Gate agent on this phone", color = Mute, fontSize = 12.sp)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Ink, titleContentColor = Lemon),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = Panel) {
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Default.Home, null) }, label = { Text("Home") })
                NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Default.Search, null) }, label = { Text("Scan") })
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Default.History, null) }, label = { Text("Receipts") })
                NavigationBarItem(tab == 3, { tab = 3 }, { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("Lists") })
                NavigationBarItem(tab == 4, { tab = 4 }, { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") })
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> DashboardScreen(vm, vpnRunning, onToggleVpn)
                1 -> ScanScreen(vm, initialScan)
                2 -> ReceiptsScreen(vm)
                3 -> ListsScreen(vm)
                else -> SettingsScreen(vm, onRequestContacts, onRequestNotificationAccess, onRequestCallRole, onRequestVpn)
            }
        }
    }
}

@Composable
private fun DashboardScreen(vm: ShieldViewModel, vpnRunning: Boolean, onToggleVpn: (Boolean) -> Unit) {
    val counts by vm.counts.collectAsState()
    val settings by vm.settings.collectAsState()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
            Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Shield", color = Lemon, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text(
                        if (settings.shieldEnabled) "Gate agent is armed" else "Gate agent is idle",
                        color = Mute,
                    )
                }
                Switch(settings.shieldEnabled, {
                    vm.setShield(it)
                    if (settings.dnsShield) onToggleVpn(it)
                })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            CounterCard("Domains blocked", counts.domainsBlocked, Modifier.weight(1f))
            CounterCard("Links scanned", counts.linksScanned, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            CounterCard("Calls screened", counts.callsScreened, Modifier.weight(1f))
            CounterCard("CAs checked", counts.casChecked, Modifier.weight(1f))
        }
        LayerRow("Web & drainer blocker", settings.dnsShield && vpnRunning, "Local DNS VPN, no remote server")
        LayerRow("Link & CA scanner", settings.linkScanner, "Messages, Telegram, X, SimpleX, WhatsApp, Signal")
        LayerRow("Scam call screen", settings.callScreen, "Does not replace the dialer")
        LayerRow("Wallet / CA pre-sign", settings.caCheck, "Share, tile, clipboard, paste")
        Text(
            "No red flags does not mean safe. Pandora receipts use the same canonical SHA-256 as pandora.squeezecoinhq.com.",
            color = Mute,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun CounterCard(label: String, value: Long, modifier: Modifier = Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text(value.toString(), color = Lemon, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Text(label, color = Mute, fontSize = 12.sp)
        }
    }
}

@Composable
private fun LayerRow(title: String, on: Boolean, detail: String) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(12.dp)) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(10.dp).background(if (on) PassGreen else Mute, RoundedCornerShape(5.dp)),
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, fontWeight = FontWeight.SemiBold)
                Text(detail, color = Mute, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ScanScreen(vm: ShieldViewModel, initial: String?) {
    var text by remember { mutableStateOf(initial.orEmpty()) }
    val result by vm.lastScan.collectAsState()
    val busy by vm.busy.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Paste a link, CA, or wallet address", color = Lemon, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth().height(140.dp),
            placeholder = { Text("https://… or Solana mint") },
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { vm.scan(text, ScanKind.MANUAL) },
            enabled = !busy,
            colors = ButtonDefaults.buttonColors(containerColor = Lemon, contentColor = Color(0xFF1A1600)),
        ) { Text(if (busy) "Checking…" else "Run Pandora check") }
        Spacer(Modifier.height(16.dp))
        result?.let { VerdictCard(it) }
    }
}

@Composable
fun VerdictCard(result: ScanResult) {
    val color = when (result.gate.name) {
        "BLOCK" -> BlockRed
        "HOLD" -> HoldAmber
        else -> PassGreen
    }
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${result.gate.name} · ${result.headline}", color = color, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Text(result.pandoraVerdict, color = Lemon)
            Text(result.subject, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            Text(result.reason)
            result.vitals?.let { v ->
                Text(
                    "Vitals: ${v.symbol ?: "?"} · liq ${v.liquidityUsd ?: "?"} · age h ${v.firstPoolAgeHours ?: "?"} · holders ${v.holdersCount ?: "?"} · mint ${v.mintAuthority ?: "?"} · freeze ${v.freezeAuthority ?: "?"}",
                    color = Mute,
                    fontSize = 12.sp,
                )
            }
            result.flags.forEach { Text("• ${it.text}", fontSize = 13.sp) }
            Text(result.nextStep, color = Mute, fontSize = 13.sp)
        }
    }
}

@Composable
private fun ReceiptsScreen(vm: ShieldViewModel) {
    val rows by vm.receipts.collectAsState()
    val exported by vm.exportJson.collectAsState()
    val context = LocalContext.current
    LaunchedEffect(exported) {
        val json = exported ?: return@LaunchedEffect
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_TEXT, json)
            putExtra(Intent.EXTRA_SUBJECT, "Pandora Mobile Shield receipts")
        }
        context.startActivity(Intent.createChooser(send, "Export receipts"))
        vm.exportJson.value = null
    }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Receipt history", color = Lemon, fontWeight = FontWeight.Bold)
            TextButton(onClick = { vm.export() }) { Text("Export JSON", color = Lemon) }
        }
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (rows.isEmpty()) Text("No receipts yet.", color = Mute)
            rows.forEach { ReceiptRow(it) }
        }
    }
}

@Composable
private fun ReceiptRow(row: ReceiptEntity) {
    val color = when (row.gate) {
        "BLOCK" -> BlockRed
        "HOLD" -> HoldAmber
        else -> PassGreen
    }
    val time = SimpleDateFormat("MMM d HH:mm", Locale.US).format(Date(row.createdAt))
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(12.dp)) {
            Text("${row.gate} · ${row.pandoraVerdict}", color = color, fontWeight = FontWeight.Bold)
            Text(row.subject, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            Text(row.reason, fontSize = 13.sp, maxLines = 3)
            Text("$time · ${row.receiptId} · ${row.hash.take(16)}…", color = Mute, fontSize = 11.sp)
        }
    }
}

@Composable
private fun ListsScreen(vm: ShieldViewModel) {
    val blocked by vm.blocked.collectAsState()
    val allowed by vm.allowed.collectAsState()
    val bNum by vm.blockedNumbers.collectAsState()
    val aNum by vm.allowedNumbers.collectAsState()
    var domain by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Allow / block lists", color = Lemon, fontWeight = FontWeight.Bold)
        OutlinedTextField(domain, { domain = it }, label = { Text("Domain") }, modifier = Modifier.fillMaxWidth())
        Row {
            Button(onClick = { vm.addAllow(domain); domain = "" }, colors = ButtonDefaults.buttonColors(containerColor = Lemon, contentColor = Color.Black)) { Text("Allow") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = { vm.addBlock(domain); domain = "" }) { Text("Block") }
        }
        Text("Allow-list", color = Mute)
        allowed.forEach { TextButton(onClick = { vm.removeAllow(it.domain) }) { Text("✓ ${it.domain}  (tap to remove)") } }
        Text("User block-list", color = Mute)
        blocked.filter { it.source == "user" }.forEach {
            TextButton(onClick = { vm.removeBlock(it.domain) }) { Text("✕ ${it.domain}") }
        }
        Text("Bundled block-list: ${blocked.count { it.source == "bundled" }} domains", color = Mute, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(number, { number = it }, label = { Text("Phone number") }, modifier = Modifier.fillMaxWidth())
        Row {
            Button(onClick = { vm.addNumber(number, "allow"); number = "" }) { Text("Allow number") }
            Spacer(Modifier.width(8.dp))
            Button(onClick = { vm.addNumber(number, "block"); number = "" }) { Text("Block number") }
        }
        aNum.forEach { TextButton(onClick = { vm.removeNumber(it.number, "allow") }) { Text("allow ${it.number}") } }
        bNum.forEach { TextButton(onClick = { vm.removeNumber(it.number, "block") }) { Text("block ${it.number}") } }
    }
}

@Composable
private fun SettingsScreen(
    vm: ShieldViewModel,
    onRequestContacts: () -> Unit,
    onNotifAccess: () -> Unit,
    onCallRole: () -> Unit,
    onVpn: () -> Unit,
) {
    val s by vm.settings.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Settings", color = Lemon, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        Toggle("DNS shield layer", s.dnsShield, vm::setDns)
        Toggle("Link scanner", s.linkScanner, vm::setLinks)
        Toggle("Call screening", s.callScreen, vm::setCalls)
        Toggle("CA / wallet check", s.caCheck, vm::setCa)
        Toggle("Block with NXDOMAIN (off = 0.0.0.0)", s.nxdomain, vm::setNxdomain)
        Toggle("Clipboard check in foreground", s.clipboardCheck, vm::setClipboard)
        Toggle("Free GeckoTerminal vitals", s.freeVitals, vm::setFreeVitals)
        Toggle("Non-contacts filter (needs Contacts)", s.filterNonContacts) {
            vm.setNonContacts(it)
            if (it) onRequestContacts()
        }
        Toggle("Paid CoinGecko Pro (off by default)", s.paidCoinGecko, vm::setPaidCg)
        Toggle("Paid Pandora MCP scans (off by default)", s.paidPandoraMcp, vm::setPaidMcp)
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onNotifAccess) { Text("Open notification access", color = Lemon) }
        TextButton(onClick = onCallRole) { Text("Set call-screening role", color = Lemon) }
        TextButton(onClick = onVpn) { Text("Grant VPN permission", color = Lemon) }
        Text(
            "Paid services stay off unless you enable them. Keys stay on this device and are never committed.",
            color = Mute,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun Toggle(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(value, onChange)
    }
}

@Composable
private fun OnboardingScreen(
    onRequestNotifications: () -> Unit,
    onRequestNotificationAccess: () -> Unit,
    onRequestVpn: () -> Unit,
    onRequestCallRole: () -> Unit,
    onDone: () -> Unit,
) {
    var step by remember { mutableIntStateOf(0) }
    val pages = listOf(
        "Pandora sits on this phone as a gate agent. She screens links, domains, calls, and contract addresses before you tap or sign." to "Start",
        "Notifications let Pandora warn you with PASS, HOLD, or BLOCK before you open a message link." to "Allow notifications",
        "Notification access lets Pandora read message previews from Messages, Telegram, X, SimpleX, WhatsApp, and Signal. She does not ask for READ_SMS." to "Open notification access",
        "The web shield is a local VPN that only filters DNS. There is no remote VPN server. Normal browsing keeps working." to "Allow VPN",
        "Call screening uses Android's call-screening role. Your dialer stays in place. Pandora can silence or reject scam patterns and warn you about OTP-bot robocalls." to "Set call screening",
        "You can paste or share a CA from Phantom, Solflare, X, or Telegram for a verdict card and a SHA-256 receipt." to "Finish",
    )
    val (body, cta) = pages[step]
    Column(
        Modifier.fillMaxSize().background(Ink).padding(24.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text("Pandora Mobile Shield", color = Lemon, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Step ${step + 1} of ${pages.size}", color = Mute)
            Spacer(Modifier.height(24.dp))
            Text(body, fontSize = 18.sp, lineHeight = 26.sp)
        }
        Column {
            Button(
                onClick = {
                    when (step) {
                        1 -> onRequestNotifications()
                        2 -> onRequestNotificationAccess()
                        3 -> onRequestVpn()
                        4 -> onRequestCallRole()
                    }
                    if (step < pages.lastIndex) step++ else onDone()
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Lemon, contentColor = Color(0xFF1A1600)),
            ) { Text(cta) }
            if (step > 0) {
                TextButton(onClick = { if (step < pages.lastIndex) step++ else onDone() }, modifier = Modifier.fillMaxWidth()) {
                    Text("Skip for now", color = Mute)
                }
            }
        }
    }
}
