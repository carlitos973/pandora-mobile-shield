package com.squeezecoin.pandorashield.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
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
import com.squeezecoin.pandorashield.data.HomeStatKind
import com.squeezecoin.pandorashield.data.HomeStats
import com.squeezecoin.pandorashield.data.ReceiptEntity
import com.squeezecoin.pandorashield.engine.ScanKind
import com.squeezecoin.pandorashield.engine.ScanResult
import com.squeezecoin.pandorashield.ui.theme.BlockRed
import com.squeezecoin.pandorashield.ui.theme.HoldAmber
import com.squeezecoin.pandorashield.ui.theme.Ink
import com.squeezecoin.pandorashield.ui.theme.Lemon
import com.squeezecoin.pandorashield.ui.theme.Mute
import com.squeezecoin.pandorashield.ui.theme.Panel
import com.squeezecoin.pandorashield.ui.theme.Cream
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
    onRequestOverlay: () -> Unit,
    onToggleVpn: (Boolean) -> Unit,
    vpnRunning: Boolean,
    initialScan: String? = null,
    openReceipts: Boolean = false,
    initialReceiptId: String? = null,
) {
    val settings by vm.settings.collectAsState()
    if (!settings.onboardingDone) {
        OnboardingScreen(
            onRequestNotifications = onRequestNotifications,
            onRequestNotificationAccess = onRequestNotificationAccess,
            onRequestVpn = onRequestVpn,
            onRequestCallRole = onRequestCallRole,
            onRequestOverlay = onRequestOverlay,
            onDone = { vm.finishOnboarding() },
        )
        return
    }
    var tab by remember { mutableIntStateOf(if (openReceipts) 2 else if (initialScan != null) 1 else 0) }
    var homeList by remember { mutableStateOf<HomeStatKind?>(null) }
    var openReceiptId by remember { mutableStateOf(initialReceiptId) }
    var bugReportOpen by remember { mutableStateOf(false) }
    var bugReceipt by remember { mutableStateOf<ReceiptEntity?>(null) }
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
                NavigationBarItem(tab == 0, { tab = 0; homeList = null; openReceiptId = null }, { Icon(Icons.Default.Home, null) }, label = { Text("Home") })
                NavigationBarItem(tab == 1, { tab = 1; homeList = null; openReceiptId = null }, { Icon(Icons.Default.Search, null) }, label = { Text("Scan") })
                NavigationBarItem(tab == 2, { tab = 2; homeList = null; openReceiptId = null }, { Icon(Icons.Default.History, null) }, label = { Text("Receipts") })
                NavigationBarItem(tab == 3, { tab = 3; homeList = null; openReceiptId = null }, { Icon(Icons.AutoMirrored.Filled.List, null) }, label = { Text("Lists") })
                NavigationBarItem(tab == 4, { tab = 4; homeList = null; openReceiptId = null }, { Icon(Icons.Default.Settings, null) }, label = { Text("Settings") })
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val receiptRows by vm.receipts.collectAsState()
            val opened = receiptRows.firstOrNull { it.receiptId == openReceiptId }
            when {
                bugReportOpen -> BugReportScreen(
                    receipt = bugReceipt,
                    onBack = { bugReportOpen = false; bugReceipt = null },
                )
                opened != null -> ReceiptDetailScreen(
                    opened,
                    onBack = { openReceiptId = null },
                    onReport = {
                        bugReceipt = opened
                        bugReportOpen = true
                    },
                )
                tab == 0 && homeList == HomeStatKind.LINKS -> LinksScannedScreen(
                    rows = LinksScannedViewModel.rows(receiptRows),
                    onBack = { homeList = null },
                    onOpen = { openReceiptId = it },
                )
                tab == 0 && homeList == HomeStatKind.NOTIFICATIONS -> NotificationsScannedScreen(
                    rows = NotificationsScannedViewModel.rows(receiptRows),
                    onBack = { homeList = null },
                    onOpen = { openReceiptId = it },
                )
                tab == 0 && homeList != null -> HomeStatListScreen(
                    kind = homeList!!,
                    rows = HomeStats.rows(homeList!!, receiptRows),
                    onBack = { homeList = null },
                    onOpen = { openReceiptId = it.receiptId },
                    onTrust = { pkg, name -> vm.trustCaller(pkg, name) },
                )
                tab == 0 -> DashboardScreen(vm, vpnRunning, onToggleVpn, onOpenStat = { homeList = it })
                tab == 1 -> ScanScreen(vm, initialScan)
                tab == 2 -> ReceiptsScreen(vm, onOpen = { openReceiptId = it.receiptId })
                tab == 3 -> ListsScreen(vm)
                else -> SettingsScreen(
                    vm,
                    onRequestContacts,
                    onRequestNotificationAccess,
                    onRequestCallRole,
                    onRequestVpn,
                    onRequestOverlay,
                    onReportBug = {
                        bugReceipt = null
                        bugReportOpen = true
                    },
                )
            }
        }
    }
}

@Composable
private fun DashboardScreen(
    vm: ShieldViewModel,
    vpnRunning: Boolean,
    onToggleVpn: (Boolean) -> Unit,
    onOpenStat: (HomeStatKind) -> Unit,
) {
    val counts by vm.counts.collectAsState()
    val settings by vm.settings.collectAsState()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(screenScrollPadding()),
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
            CounterCard("Domains blocked", counts.domainsBlocked, Modifier.weight(1f)) { onOpenStat(HomeStatKind.DOMAINS) }
            CounterCard("Links scanned", counts.linksScanned, Modifier.weight(1f)) { onOpenStat(HomeStatKind.LINKS) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            CounterCard("Calls screened", counts.callsScreened, Modifier.weight(1f)) { onOpenStat(HomeStatKind.CALLS) }
            CounterCard("CAs checked", counts.casChecked, Modifier.weight(1f)) { onOpenStat(HomeStatKind.CAS) }
        }
        CounterCard("Notifications scanned", counts.notificationsScanned, Modifier.fillMaxWidth()) { onOpenStat(HomeStatKind.NOTIFICATIONS) }
        Text("Live shield telemetry", color = Lemon, fontWeight = FontWeight.SemiBold)
        Text("DNS blocks ${counts.domainsBlocked} · links scanned ${counts.linksScanned} · notifications scanned ${counts.notificationsScanned} · calls screened ${counts.callsScreened} · CAs checked ${counts.casChecked}", color = Mute, fontSize = 13.sp)
        val dashContext = LocalContext.current
        val notifyOn = androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(dashContext).contains(dashContext.packageName)
        val callRole = if (android.os.Build.VERSION.SDK_INT >= 29) {
            dashContext.getSystemService(android.app.role.RoleManager::class.java)?.isRoleHeld(android.app.role.RoleManager.ROLE_CALL_SCREENING) == true
        } else false
        LayerRow("Web & drainer blocker", settings.shieldEnabled && settings.dnsShield && vpnRunning, "Local DNS VPN, no remote server")
        LayerRow("Link & CA scanner", settings.shieldEnabled && settings.linkScanner && notifyOn, if (notifyOn) "Notification access granted" else "Needs permission")
        LayerRow("Scam call screen", settings.shieldEnabled && settings.callScreen && callRole, if (callRole) "Call screening role held" else "Needs permission")
        LayerRow("Wallet / CA pre-sign", settings.caCheck, "Share, tile, clipboard, paste")
        Text(
            "No red flags does not mean safe. Pandora receipts use the same canonical SHA-256 as pandora.squeezecoinhq.com.",
            color = Mute,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun CounterCard(label: String, value: Long, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Card(
        modifier.clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(14.dp),
    ) {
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
    var pane by remember { mutableStateOf(ScanPaneState(text = initial.orEmpty())) }
    val result by vm.lastScan.collectAsState()
    val busy by vm.busy.collectAsState()
    val err by vm.lastError.collectAsState()
    val counts by vm.counts.collectAsState()
    fun beginNewScan() {
        pane = pane.beginNewScan()
        vm.clearLastScan()
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(screenScrollPadding())) {
        Text("Paste a link, CA, transaction, or wallet address", color = Lemon, fontWeight = FontWeight.Bold)
        Text(
            HomeStats.counterLine(counts),
            color = Mute,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = pane.text,
            onValueChange = { pane = pane.editPaste(it) },
            modifier = Modifier.fillMaxWidth().height(140.dp),
            placeholder = { Text("Mint, URL, or base64/base58 transaction") },
        )
        err?.let { Text(it, color = BlockRed, fontSize = 13.sp) }
        Spacer(Modifier.height(8.dp))
        ScanCaptureControls(
            busy = busy,
            onScanStart = { beginNewScan() },
            onHit = { found -> pane = pane.applyHit(found) },
            onRun = {
                val current = pane
                pane = current.markChecked()
                vm.scan(current.text, ScanKind.MANUAL, current.inputSource)
            },
        )
        pane.hit?.let { current ->
            ScanCandidateBar(
                hit = current,
                onPick = { value -> pane = pane.pickCandidate(value) },
                onCheck = {
                    pane = pane.markChecked()
                    vm.scan(current.selected, ScanKind.MANUAL, current.source)
                },
                onEdit = { pane = pane.copy(text = current.selected, inputSource = current.source) },
            )
        }
        Spacer(Modifier.height(16.dp))
        if (pane.showResult) result?.let { VerdictCard(it) }
    }
}

@Composable
fun VerdictCard(result: ScanResult) {
    val color = when (result.gate.name) {
        "BLOCK" -> BlockRed
        "HOLD", "INCOMPLETE" -> HoldAmber
        "CLEAR" -> Mute
        "ISSUER" -> Color(0xFF3D7EFF)
        else -> PassGreen
    }
    val ink = if (result.gate.name == "ISSUER" || result.gate.name == "CLEAR") Cream else Color(0xFF10140A)
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = color), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Text(if (result.gate.name == "ISSUER") "STABLECOIN" else result.gate.name, color = ink, fontWeight = FontWeight.Black, fontSize = 28.sp)
                Text(result.headline, color = ink, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(result.pandoraVerdict, color = ink)
                if (!result.checksComplete || result.receiptHash == null) {
                    Spacer(Modifier.height(8.dp))
                    Text("Receipt updates when checks finish", color = ink, fontSize = 12.sp)
                }
                result.receiptHash?.let { hash ->
                    Spacer(Modifier.height(8.dp))
                    ReceiptHashBlock(
                        hash = hash,
                        anchor = result.anchorSignature,
                        ink = ink,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("receipt-hash", hash))
                        }) { Text("Copy hash", color = ink, fontWeight = FontWeight.Bold) }
                        TextButton(onClick = {
                            val json = result.receiptJson ?: return@TextButton
                            val computed = com.squeezecoin.pandorashield.engine.ReceiptCanonical.hashReceiptJson(json)
                            val msg = if (computed == hash) "Receipt hash verified" else "Receipt hash mismatch"
                            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                        }) { Text("Verify", color = ink, fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val v = result.vitals
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TokenLogo(v?.imageUrl, v?.symbol ?: result.subject.take(2))
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(v?.name ?: result.subject, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Cream)
                        Text(v?.symbol?.let { "$$it" } ?: result.kind.name, color = Lemon)
                    }
                }
                Text(result.subject, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = Cream)
                if (v != null) {
                    VitalGrid(v)
                    v.circulatingNote?.let { Text(it, color = Mute, fontSize = 12.sp) }
                    if (v.fromCache) Text("Showing cached vitals because live sources failed.", color = HoldAmber, fontSize = 12.sp)
                    v.sources.forEach { s ->
                        val covered = v.priceUsd != null || v.liquidityUsd != null || v.mintAuthority != null
                        val muted = !s.ok && covered && (s.detail.contains("429") || s.detail.contains("rate", true))
                        Text(
                            sourceLogLine(s.name, s.ok, s.detail, covered),
                            color = when {
                                s.ok -> PassGreen
                                muted -> Mute
                                else -> HoldAmber
                            },
                            fontSize = 12.sp,
                        )
                    }
                }
                result.tx?.let { tx ->
                    Text("Transaction ${tx.encoding} · fee payer ${tx.feePayer ?: "unknown"}", color = Cream, fontSize = 12.sp)
                    tx.findings.forEach { Text("• ${it.text}", color = Cream, fontSize = 13.sp) }
                    tx.diffs.forEach { Text("${it.asset} ${it.account.take(8)}… ${it.before} → ${it.after} (${it.delta})", color = Mute, fontSize = 12.sp) }
                    if (tx.unknownPrograms.isNotEmpty()) Text("Unknown programs: ${tx.unknownPrograms.joinToString()}", color = HoldAmber, fontSize = 12.sp)
                }
                Text(result.reason, color = Cream)
                result.flags.forEach { Text("• ${it.text}", color = Cream, fontSize = 13.sp) }
                result.gaps.forEach { gap ->
                    val rateLimited = gap.contains("429")
                    Text(
                        if (rateLimited) gap.substringBefore(":") + ": rate-limited, skipped" else gap,
                        color = if (rateLimited) Mute else HoldAmber,
                        fontSize = 12.sp,
                    )
                }
                Text(result.nextStep, color = Mute, fontSize = 13.sp)
            }
        }
        ReceiptActions(result, context)
    }
}

@Composable
private fun TokenLogo(url: String?, fallback: String) {
    if (!url.isNullOrBlank()) {
        var failed by remember(url) { mutableStateOf(false) }
        if (!failed) {
            coil.compose.AsyncImage(
                model = url,
                contentDescription = fallback,
                modifier = Modifier.size(48.dp),
                onError = { failed = true },
            )
        } else {
            Box(
                Modifier.size(48.dp).background(Lemon, RoundedCornerShape(24.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(fallback.take(2).uppercase(), color = Color(0xFF1A1600), fontWeight = FontWeight.Bold)
            }
        }
    } else {
        Box(
            Modifier.size(48.dp).background(Lemon, RoundedCornerShape(24.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(fallback.take(2).uppercase(), color = Color(0xFF1A1600), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun VitalGrid(v: com.squeezecoin.pandorashield.engine.TokenVitals) {
    val cells = listOf(
        checkedVital(v, "Liquidity", "liquidity", v.liquidityUsd?.let { compactUsd(it) }, v.liquidityUsd?.let { if (it < 5_000) "red" else "ok" }),
        checkedVital(
            v,
            "Main pool",
            "main pool",
            v.mainPoolLiquidityUsd?.let { usd -> compactUsd(usd) },
            if (v.mainPoolLiquidityUsd != null) "ok" else null,
        ).let { cell ->
            val dex = v.mainPoolDex ?: "pool"
            val addr = v.mainPoolAddress?.let { shortAddr(it) }.orEmpty()
            val detail = listOf(dex, addr).filter { it.isNotBlank() }.joinToString(" · ")
            if (detail.isBlank()) cell else cell.copy(detail = detail)
        },
        checkedVital(
            v,
            "Age",
            "age hours",
            v.firstPoolAgeHours?.let { age ->
                v.launchDate ?: com.squeezecoin.pandorashield.engine.TokenRules.ago(age)
            },
            v.firstPoolAgeHours?.let { if (it < 2) "red" else if (it < 24) "amber" else "ok" },
        ).let { cell ->
            val age = v.firstPoolAgeHours ?: return@let cell
            val ago = com.squeezecoin.pandorashield.engine.TokenRules.ago(age)
            if (v.launchDate == null) cell else cell.copy(detail = ago)
        },
        checkedVital(v, "Price", "price", v.priceUsd?.let { com.squeezecoin.pandorashield.engine.LiquidityMath.formatPrice(it) }, if (v.priceUsd != null) "ok" else null),
        checkedVital(v, "FDV", "fdv", v.fdvUsd?.let { compactUsd(it) }, if (v.fdvUsd != null) "ok" else null),
        checkedVital(v, "Market cap", "market cap", v.marketCapUsd?.let { compactUsd(it) }, if (v.marketCapUsd != null) "ok" else null),
        checkedVital(v, "Supply", "supply", v.supplyUi?.let { compactTokens(it) } ?: v.supply, if (v.supply != null) "ok" else null),
        volumeVital(v),
        vital(
            "Pools",
            when {
                v.poolCount != null && v.totalPoolCount != null -> "${v.poolCount} active of ${v.totalPoolCount}"
                v.poolCount != null -> "${v.poolCount} active"
                else -> null
            },
            if (v.poolCount != null) "ok" else null,
        ),
        holderVital(v),
        top10Vital(v),
        checkedVital(v, "Mint auth", "mint authority", v.mintAuthority?.let { if (it == "yes") "active" else "renounced" }, v.mintAuthority?.let { if (it == "yes") "red" else "ok" }),
        checkedVital(v, "Freeze auth", "freeze authority", v.freezeAuthority?.let { if (it == "yes") "active" else "renounced" }, v.freezeAuthority?.let { if (it == "yes") "amber" else "ok" }),
        checkedVital(v, "LP lock", "lp lock", v.lpStatus, if (v.lpStatus == "burned" || v.lpStatus == "locked") "ok" else "amber"),
    )
    cells.chunked(2).forEach { row ->
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            row.forEach { cell ->
                val caution = cell.level == "caution"
                val (primary, detail) = if (caution) cell.value to cell.detail else splitVitalValue(cell.value).let { split ->
                    split.first to (cell.detail ?: split.second)
                }
                Card(
                    Modifier.weight(1f).fillMaxHeight(),
                    colors = CardDefaults.cardColors(containerColor = if (caution) Color(0xFF3A2A10) else Color(0xFF1C2330)),
                    shape = RoundedCornerShape(10.dp),
                    border = if (caution) androidx.compose.foundation.BorderStroke(1.dp, HoldAmber) else null,
                ) {
                    Column(
                        Modifier
                            .fillMaxHeight()
                            .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 12.dp),
                    ) {
                        Text(
                            primary,
                            color = if (caution) HoldAmber else Cream,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                        )
                        detail?.let {
                            Text(it, color = Mute, fontSize = 11.sp)
                        }
                        Text(cell.label, color = Mute, fontSize = 11.sp)
                        cell.reason?.let {
                            Text(
                                it,
                                color = if (caution) HoldAmber else Mute,
                                fontSize = 10.sp,
                                modifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
                            )
                        }
                    }
                }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun ReceiptHashBlock(hash: String, anchor: String?, ink: Color) {
    val (line1, line2) = receiptHashLines(hash)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(ink.copy(alpha = 0.10f), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Text(line1, color = ink, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            if (line2.isNotEmpty()) {
                Text(line2, color = ink, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
        Text(
            anchor?.let { "Anchor $it" } ?: "Not anchored",
            color = ink.copy(alpha = 0.72f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

private data class VitalCell(
    val label: String,
    val value: String,
    val level: String?,
    val reason: String? = null,
    val detail: String? = null,
)
private fun vital(label: String, value: String?, level: String?) =
    VitalCell(label, value ?: "unavailable", level)

private fun checkedVital(
    v: com.squeezecoin.pandorashield.engine.TokenVitals,
    label: String,
    field: String?,
    value: String?,
    riskLevel: String?,
): VitalCell {
    if (field != null && field in v.pendingFields) {
        val pendingNote = if (field == "age hours") "verifying genesis…" else "verifying…"
        val shown = value ?: pendingNote
        return VitalCell(label, shown, "caution", pendingNote)
    }
    if (value == null) return VitalCell(label, "Unconfirmed", "caution")
    val check = field?.let { f -> v.checks.firstOrNull { it.field == f } }
    val confirmed = check?.status == "confirmed"
    if (confirmed) return VitalCell(label, value, riskLevel, "Verified · ${check?.sourceA ?: "Solana RPC"}")
    val source = when {
        check == null -> v.source
        check.sourceB.isNullOrBlank() || check.valueB == "unavailable" -> "${check.sourceA} only"
        else -> "${check.sourceA} and ${check.sourceB}"
    }
    val why = check?.note?.takeIf { it.isNotBlank() }
    return VitalCell(label, "$value Unconfirmed, $source", "caution", why)
}

private fun volumeVital(v: com.squeezecoin.pandorashield.engine.TokenVitals): VitalCell {
    val dex = v.volumeDexMainPairUsd
    val gecko = v.volumeGeckoUsd
    val primary = dex ?: gecko ?: v.volumeH24Usd ?: return VitalCell("24h volume", "unavailable", null)
    val scope = if (dex != null) "DexScreener (main pair)" else "GeckoTerminal (all pools)"
    val detail = if (dex != null && gecko != null) "GeckoTerminal (all pools): ${compactUsd(gecko)}" else null
    return VitalCell("24h volume · $scope", compactUsd(primary), "ok", "Market feed", detail)
}

internal fun compactUsd(value: Double): String {
    val abs = kotlin.math.abs(value)
    val scaled = when {
        abs >= 1_000_000_000_000 -> value / 1_000_000_000_000 to "T"
        abs >= 1_000_000_000 -> value / 1_000_000_000 to "B"
        abs >= 1_000_000 -> value / 1_000_000 to "M"
        abs >= 10_000 -> value / 1_000 to "K"
        else -> return "$" + "%,.0f".format(value)
    }
    return "$" + "%.2f".format(scaled.first) + scaled.second
}

internal fun compactTokens(value: Double): String {
    val abs = kotlin.math.abs(value)
    val scaled = when {
        abs >= 1_000_000_000_000 -> value / 1_000_000_000_000 to "T"
        abs >= 1_000_000_000 -> value / 1_000_000_000 to "B"
        abs >= 1_000_000 -> value / 1_000_000 to "M"
        else -> return "%,.2f".format(value) + " tokens"
    }
    return "%.2f".format(scaled.first) + scaled.second + " tokens"
}

private fun shortAddr(value: String): String =
    if (value.length <= 10) value else value.take(4) + "…" + value.takeLast(4)

private fun top10Vital(v: com.squeezecoin.pandorashield.engine.TokenVitals): VitalCell {
    if ("top10" in v.pendingFields) {
        return VitalCell("Top 10", "verifying…", "caution", "verifying…")
    }
    val check = v.checks.firstOrNull { it.field == "top10" }
    if (check?.status == "confirmed" && check.valueA == com.squeezecoin.pandorashield.engine.LiquidityMath.STABLECOIN_TOP10) {
        return VitalCell("Top 10", com.squeezecoin.pandorashield.engine.LiquidityMath.STABLECOIN_TOP10, "ok", com.squeezecoin.pandorashield.engine.LiquidityMath.STABLECOIN_TOP10)
    }
    return checkedVital(v, "Top 10", "top10", v.top10Pct?.let { "%.1f%%".format(it) }, if (v.top10Pct != null) "ok" else null)
}

private fun holderVital(v: com.squeezecoin.pandorashield.engine.TokenVitals): VitalCell {
    if ("holders" in v.pendingFields) {
        return VitalCell("Holders", "verifying…", "caution", "verifying…")
    }
    val check = v.checks.firstOrNull { it.field == "holders" }
    val count = v.holdersCount
    if (check?.status == "confirmed" && count != null) {
        return VitalCell("Holders", compactHolders(count).removePrefix("~"), if (count < 100) "amber" else "ok", "Verified · Solana RPC")
    }
    val feed = listOfNotNull(
        check?.sourceA?.takeIf { check.valueA != "unavailable" && !check.sourceA.contains("Solana RPC") },
        check?.sourceB?.takeIf { check.valueB != "unavailable" },
    ).firstOrNull()
    val badge = if (feed != null) "Feed only · $feed" else "Feed only"
    return VitalCell(
        "Holders",
        count?.let { compactHolders(it) } ?: "—",
        "caution",
        badge,
        "Exact count needs an indexer",
    )
}

@Composable
private fun ReceiptActions(result: ScanResult, context: android.content.Context) {
    val id = result.receiptId ?: return
    val hash = result.receiptHash ?: return
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF4E04D)), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Receipt", color = Color(0xFF1A1600), fontWeight = FontWeight.Bold)
            Text(id, color = Color(0xFF1A1600), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
            ReceiptHashBlock(hash = hash, anchor = result.anchorSignature, ink = Color(0xFF1A1600))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = {
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("receipt", result.receiptJson ?: hash))
                }) { Text("Copy", color = Color(0xFF1A1600), fontWeight = FontWeight.Bold) }
                TextButton(onClick = {
                    val json = result.receiptJson ?: return@TextButton
                    val computed = com.squeezecoin.pandorashield.engine.ReceiptCanonical.hashReceiptJson(json)
                    val msg = if (computed == hash) "Receipt hash verified" else "Receipt hash mismatch"
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                }) { Text("Verify", color = Color(0xFF1A1600), fontWeight = FontWeight.Bold) }
                TextButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, "Pandora receipt $id\nSHA-256 $hash\n${result.receiptJson}")
                    }
                    context.startActivity(Intent.createChooser(send, "Share receipt"))
                }) { Text("Share", color = Color(0xFF1A1600), fontWeight = FontWeight.Bold) }
            }
        }
    }
}

@Composable
private fun ReceiptsScreen(vm: ShieldViewModel, onOpen: (ReceiptEntity) -> Unit = {}) {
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
    var showAll by remember { mutableStateOf(false) }
    var sourceFilter by remember { mutableStateOf("ALL") }
    var verdictFilter by remember { mutableStateOf("ALL") }
    var flaggedOnly by remember { mutableStateOf(false) }
    val visible = com.squeezecoin.pandorashield.data.ReceiptFeed.visible(
        rows,
        showAll = showAll,
        sourceFilter = sourceFilter,
        verdictFilter = verdictFilter,
        flaggedOnly = flaggedOnly,
    )
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (showAll) "All Feed" else "Flagged feed", color = Lemon, fontWeight = FontWeight.Bold)
            TextButton(onClick = { vm.export() }) { Text("Export JSON", color = Lemon) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { showAll = false }) { Text("Flagged", color = if (!showAll) Lemon else Mute) }
            TextButton(onClick = { showAll = true }) { Text("All Feed", color = if (showAll) Lemon else Mute) }
        }
        Text("VoIP calls are warn-only. Pandora cannot block WhatsApp, Telegram, Signal, or other app calls.", color = Mute, fontSize = 12.sp)
        if (showAll) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("ALL", "DNS", "NOTIFY", "PSTN", "VOIP").forEach { item ->
                    TextButton(onClick = { sourceFilter = item }) { Text(item, color = if (sourceFilter == item) Lemon else Mute, fontSize = 12.sp) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("ALL", "PASS", "HOLD", "BLOCK", "INCOMPLETE").forEach { item ->
                    TextButton(onClick = { verdictFilter = item }) { Text(item, color = if (verdictFilter == item) Lemon else Mute, fontSize = 12.sp) }
                }
            }
            TextButton(onClick = { flaggedOnly = !flaggedOnly }) { Text(if (flaggedOnly) "Flagged only" else "Any flag state", color = Lemon) }
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (visible.isEmpty()) Text("No receipts yet.", color = Mute)
            visible.forEach { ReceiptRow(it, onOpen = { onOpen(it) }) }
        }
    }
}

@Composable
private fun ReceiptRow(row: ReceiptEntity, onOpen: () -> Unit = {}) {
    val color = when (row.gate) {
        "BLOCK" -> BlockRed
        "HOLD", "INCOMPLETE" -> HoldAmber
        "CLEAR" -> Mute
        "ISSUER" -> Color(0xFF3D7EFF)
        else -> PassGreen
    }
    val time = SimpleDateFormat("MMM d HH:mm", Locale.US).format(Date(row.createdAt))
    var open by remember { mutableStateOf(false) }
    Card(
        Modifier.clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(12.dp)) {
            val badge = when (row.sourceKind) {
                "PSTN_CALL" -> "TELECOM · CAN BLOCK"
                "VOIP_CALL" -> "VOIP-NOTIFY · WARN ONLY"
                else -> row.sourceKind
            }
            Text("${row.gate} · ${row.pandoraVerdict} · $badge", color = color, fontWeight = FontWeight.Bold)
            if (row.sourceKind == "VOIP_CALL" || row.sourceKind == "PSTN_CALL" || row.kind == "CALL") {
                HomeStats.trustScope(row)?.let { scope ->
                    Text(scope, color = PassGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text(row.subject, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            Text(row.reason, fontSize = 13.sp, maxLines = 3)
            Text("$time · ${row.receiptId} · ${row.hash.take(16)}…", color = Mute, fontSize = 11.sp)
            TextButton(onClick = { open = !open }) { Text(if (open) "Hide payload" else "Show raw / hashed payload", color = Lemon) }
            if (open) {
                Text(row.hash, color = Cream, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                Text(row.json, color = Mute, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
            }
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
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(screenScrollPadding()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
    onOverlay: () -> Unit,
    onReportBug: () -> Unit = {},
) {
    val s by vm.settings.collectAsState()
    val context = LocalContext.current
    val contactsGranted = androidx.core.content.ContextCompat.checkSelfPermission(
        context,
        android.Manifest.permission.READ_CONTACTS,
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(screenScrollPadding()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Settings", color = Lemon, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        TextButton(onClick = onReportBug) { Text("🐞 Report a bug", color = Lemon) }
        Text(
            if (contactsGranted) "Contacts permission: granted" else "Contacts permission: not granted",
            color = if (contactsGranted) PassGreen else HoldAmber,
            fontWeight = FontWeight.SemiBold,
        )
        if (!contactsGranted) {
            TextButton(onClick = onRequestContacts) { Text("Grant contacts permission", color = Lemon) }
        }
        Toggle("DNS shield layer", s.dnsShield, vm::setDns)
        Toggle("Link scanner", s.linkScanner, vm::setLinks)
        Toggle("Call screening", s.callScreen, vm::setCalls)
        Toggle("VoIP call warnings", s.voipWarnings, vm::setVoip)
        Toggle("Match VoIP names to contacts", s.matchVoipNames) {
            vm.setMatchVoipNames(it)
            if (it) onRequestContacts()
        }
        Text("WhatsApp, Telegram, Signal, Google Voice, and Messenger calls never reach Android call screening. Pandora can warn before you answer, and it cannot block those calls.", color = Mute, fontSize = 12.sp)
        TrustedHandlesEditor(vm)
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
        var safeKey by remember { mutableStateOf(s.safeBrowsingKey) }
        OutlinedTextField(
            value = safeKey,
            onValueChange = {
                safeKey = it
                vm.setSafeBrowsingKey(it)
            },
            label = { Text("Google Safe Browsing API key") },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            if (s.safeBrowsingKey.isBlank()) "Safe Browsing not configured" else "Safe Browsing key saved on this device",
            color = Mute,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onNotifAccess) { Text("Open notification access", color = Lemon) }
        TextButton(onClick = onOverlay) { Text("Allow display over other apps", color = Lemon) }
        TextButton(onClick = onCallRole) { Text("Set call-screening role", color = Lemon) }
        TextButton(onClick = onVpn) { Text("Grant VPN permission", color = Lemon) }
        Text(
            "Paid services stay off unless you enable them. Keys stay on this device and are never committed.",
            color = Mute,
            fontSize = 12.sp,
        )
    }
}

internal fun screenScrollPadding() = PaddingValues(
    start = 16.dp,
    top = 16.dp,
    end = 16.dp,
    bottom = 96.dp,
)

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
    onRequestOverlay: () -> Unit,
    onDone: () -> Unit,
) {
    var step by remember { mutableIntStateOf(0) }
    val pages = listOf(
        "Pandora sits on this phone as a gate agent. She screens links, domains, calls, and contract addresses before you tap or sign." to "Start",
        "Notifications let Pandora warn you with PASS, HOLD, or BLOCK before you open a message link." to "Allow notifications",
        "Notification access lets Pandora read message previews from Messages, Telegram, X, SimpleX, WhatsApp, and Signal. She does not ask for READ_SMS." to "Open notification access",
        "The web shield is a local VPN that only filters DNS. There is no remote VPN server. Normal browsing keeps working." to "Allow VPN",
        "Call screening uses Android's call-screening role. Your dialer stays in place. Pandora can silence or reject scam patterns and warn you about OTP-bot robocalls." to "Set call screening",
        "WhatsApp, Telegram, Signal, Google Voice, and Messenger calls do not reach call screening. Notification access lets Pandora see those incoming-call alerts and warn you. Pandora cannot block them." to "Open notification access",
        "Display over other apps lets Pandora put that warning on screen before you answer. If you skip it, the warning falls back to a high-priority notification." to "Allow display over apps",
        "You can paste or share a CA from Phantom, Solflare, X, or Telegram for a verdict card and a SHA-256 receipt." to "Finish",
    )
    val (body, cta) = pages[step]
    Column(
        Modifier
            .fillMaxSize()
            .background(Ink)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(24.dp),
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
                        5 -> onRequestNotificationAccess()
                        6 -> onRequestOverlay()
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

@Composable
private fun HomeStatListScreen(
    kind: HomeStatKind,
    rows: List<ReceiptEntity>,
    onBack: () -> Unit,
    onOpen: (ReceiptEntity) -> Unit,
    onTrust: (String, String) -> Unit = { _, _ -> },
) {
    Column(Modifier.fillMaxSize().padding(screenScrollPadding())) {
        TextButton(onClick = onBack) { Text("Back", color = Lemon) }
        Text(HomeStats.title(kind), color = Lemon, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        Text("${rows.size} counted", color = Mute, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (rows.isEmpty()) Text(HomeStats.emptyState(kind), color = Mute)
            rows.forEach { row ->
                HomeStatRow(kind, row, onOpen = { onOpen(row) }, onTrust = onTrust)
            }
        }
    }
}

@Composable
private fun HomeStatRow(
    kind: HomeStatKind,
    row: ReceiptEntity,
    onOpen: () -> Unit,
    onTrust: (String, String) -> Unit = { _, _ -> },
) {
    val time = SimpleDateFormat("MMM d HH:mm", Locale.US).format(Date(row.createdAt))
    val verdictColor = when (row.gate) {
        "BLOCK" -> BlockRed
        "HOLD", "INCOMPLETE" -> HoldAmber
        "CLEAR" -> Mute
        else -> PassGreen
    }
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = Panel),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (kind) {
                HomeStatKind.LINKS -> {
                    Text(row.subject, color = Cream, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    Text("${HomeStats.sourceApp(row)} · ${HomeStats.linkSender(row)} · $time", color = Mute, fontSize = 12.sp)
                    val linkColor = when (HomeStats.linkVerdict(row)) {
                        "Scam-Blocked" -> BlockRed
                        "Suspicious" -> HoldAmber
                        "Not verified yet", "No red flags found" -> Mute
                        else -> PassGreen
                    }
                    Text(HomeStats.linkVerdict(row), color = linkColor, fontWeight = FontWeight.Bold)
                    Text(HomeStats.linkWhy(row), color = Mute, fontSize = 12.sp)
                }
                HomeStatKind.NOTIFICATIONS -> {
                    Text(HomeStats.sourceApp(row), color = Cream, fontWeight = FontWeight.SemiBold)
                    Text(row.subject, color = Mute, fontSize = 12.sp)
                    Text(row.reason, color = Mute, fontSize = 12.sp)
                    Text("$time · ${row.reason}", color = verdictColor, fontSize = 12.sp)
                }
                HomeStatKind.CALLS -> {
                    Text(HomeStats.callBadge(row), color = Lemon, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    HomeStats.trustScope(row)?.let { scope ->
                        Text(scope, color = PassGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    if (row.sourceKind == "VOIP_CALL") {
                        Text(HomeStats.sourceApp(row), color = Mute, fontSize = 12.sp)
                    }
                    Text(HomeStats.callWho(row), color = Cream, fontWeight = FontWeight.SemiBold)
                    val label = HomeStats.callLabel(row)
                    Text(
                        label,
                        color = when (label) {
                            "Not trusted" -> BlockRed
                            "Old build row" -> Mute
                            else -> PassGreen
                        },
                        fontWeight = FontWeight.Bold,
                    )
                    Text(HomeStats.callMatchReason(row), color = Mute, fontSize = 12.sp)
                    Text(time, color = Mute, fontSize = 12.sp)
                    if (row.sourceKind == "VOIP_CALL" && !row.packageName.isNullOrBlank()) {
                        TextButton(onClick = { onTrust(row.packageName!!, row.subject) }) {
                            Text("Trust this caller", color = Lemon)
                        }
                    }
                }
                HomeStatKind.DOMAINS -> {
                    Text(row.subject, color = Cream, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    Text("$time · ${row.gate}", color = verdictColor, fontSize = 12.sp)
                }
                HomeStatKind.CAS -> {
                    Text(row.subject, color = Cream, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    Text("$time · ${row.gate}", color = verdictColor, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun TrustedHandlesEditor(vm: ShieldViewModel) {
    val handles by vm.trustedCallers.collectAsState()
    var draft by remember { mutableStateOf("") }
    Text("Trusted handles", color = Lemon, fontWeight = FontWeight.SemiBold)
    Text("Add package|name, for example org.telegram.messenger|Squeeze Coin. Trust this caller on a receipt uses the same list.", color = Mute, fontSize = 12.sp)
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it },
        label = { Text("package|handle") },
        modifier = Modifier.fillMaxWidth(),
    )
    TextButton(onClick = {
        vm.addTrustedHandle(draft)
        draft = ""
    }) { Text("Add trusted handle", color = Lemon) }
    handles.sorted().forEach { key ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(key, color = Cream, fontSize = 12.sp)
            TextButton(onClick = { vm.removeTrustedHandle(key) }) { Text("Remove", color = Lemon) }
        }
    }
}

@Composable
private fun ReceiptDetailScreen(row: ReceiptEntity, onBack: () -> Unit, onReport: () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(screenScrollPadding()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TextButton(onClick = onBack) { Text("Back", color = Lemon) }
        Text("Receipt", color = Lemon, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        ReceiptRow(row)
        if (row.kind == "CALL" || row.sourceKind == "VOIP_CALL" || row.sourceKind == "PSTN_CALL") {
            Text(HomeStats.callBadge(row), color = Lemon, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(HomeStats.callMatchReason(row), color = Cream, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Text(row.reason, color = Cream, fontSize = 13.sp)
        Text(row.hash, color = Mute, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        Text(row.json, color = Mute, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
        TextButton(onClick = onReport) { Text("Report wrong verdict", color = Lemon) }
    }
}
