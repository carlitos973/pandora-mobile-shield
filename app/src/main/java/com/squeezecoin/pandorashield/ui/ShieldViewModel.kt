package com.squeezecoin.pandorashield.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.data.AllowDomain
import com.squeezecoin.pandorashield.data.BlockedDomain
import com.squeezecoin.pandorashield.data.DashboardCounts
import com.squeezecoin.pandorashield.data.ReceiptEntity
import com.squeezecoin.pandorashield.data.ShieldSettings
import com.squeezecoin.pandorashield.data.UserNumber
import com.squeezecoin.pandorashield.engine.ScanKind
import com.squeezecoin.pandorashield.engine.ScanResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class ShieldViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as PandoraApp).repo

    val settings: StateFlow<ShieldSettings> = repo.settings.flow.stateIn(
        viewModelScope, SharingStarted.Eagerly, ShieldSettings(),
    )
    val counts: StateFlow<DashboardCounts> = repo.counts.stateIn(
        viewModelScope, SharingStarted.Eagerly, DashboardCounts(),
    )
    val receipts: StateFlow<List<ReceiptEntity>> = repo.receipts.stateIn(
        viewModelScope, SharingStarted.Eagerly, emptyList(),
    )
    val blocked: StateFlow<List<BlockedDomain>> = repo.blocked.stateIn(
        viewModelScope, SharingStarted.Eagerly, emptyList(),
    )
    val allowed: StateFlow<List<AllowDomain>> = repo.allowed.stateIn(
        viewModelScope, SharingStarted.Eagerly, emptyList(),
    )
    val blockedNumbers: StateFlow<List<UserNumber>> = repo.blockedNumbers.stateIn(
        viewModelScope, SharingStarted.Eagerly, emptyList(),
    )
    val allowedNumbers: StateFlow<List<UserNumber>> = repo.allowedNumbers.stateIn(
        viewModelScope, SharingStarted.Eagerly, emptyList(),
    )

    val lastScan = MutableStateFlow<ScanResult?>(null)
    val lastReceiptId = MutableStateFlow<String?>(null)
    val lastError = MutableStateFlow<String?>(null)
    val exportJson = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)

    fun finishOnboarding() = viewModelScope.launch { repo.settings.setOnboardingDone(true) }
    fun setShield(on: Boolean) = viewModelScope.launch { repo.settings.setShield(on) }
    fun setDns(on: Boolean) = viewModelScope.launch { repo.settings.setDns(on) }
    fun setLinks(on: Boolean) = viewModelScope.launch { repo.settings.setLinks(on) }
    fun setCalls(on: Boolean) = viewModelScope.launch { repo.settings.setCalls(on) }
    fun setVoip(on: Boolean) = viewModelScope.launch { repo.settings.setVoip(on) }
    fun setMatchVoipNames(on: Boolean) = viewModelScope.launch { repo.settings.setMatchVoipNames(on) }
    fun setCa(on: Boolean) = viewModelScope.launch { repo.settings.setCa(on) }
    fun setNxdomain(on: Boolean) = viewModelScope.launch { repo.settings.setNxdomain(on) }
    fun setNonContacts(on: Boolean) = viewModelScope.launch { repo.settings.setNonContacts(on) }
    fun setClipboard(on: Boolean) = viewModelScope.launch { repo.settings.setClipboard(on) }
    fun setFreeVitals(on: Boolean) = viewModelScope.launch { repo.settings.setFreeVitals(on) }
    fun setPaidCg(on: Boolean) = viewModelScope.launch { repo.settings.setPaidCg(on) }
    fun setPaidMcp(on: Boolean) = viewModelScope.launch { repo.settings.setPaidMcp(on) }
    fun setSafeBrowsingKey(value: String) = viewModelScope.launch { repo.settings.setSafeBrowsingKey(value) }

    fun clearLastScan() {
        lastScan.value = null
        lastReceiptId.value = null
        lastError.value = null
    }

    fun scan(text: String, kind: ScanKind = ScanKind.MANUAL, inputSource: String = "paste") = viewModelScope.launch {
        if (text.isBlank()) return@launch
        busy.value = true
        lastError.value = null
        try {
            val mint = text.trim()
            if (com.squeezecoin.pandorashield.engine.ScanCapture.isMint(mint) ||
                com.squeezecoin.pandorashield.engine.Extractor.isSolanaAddress(mint)
            ) {
                val (result, receipt) = repo.scanMintProgressive(mint, kind, inputSource) { partial ->
                    lastScan.value = partial
                    busy.value = false
                }
                lastScan.value = result
                lastReceiptId.value = receipt.receiptId
            } else {
                val (result, receipt) = repo.scanAndStore(text, kind, localOnly = false, inputSource = inputSource)
                lastScan.value = result
                lastReceiptId.value = receipt.receiptId
            }
        } catch (e: Exception) {
            lastError.value = "${e.javaClass.simpleName}: ${e.message}"
            com.squeezecoin.pandorashield.engine.ShieldLog.e("Scan failed", e)
        } finally {
            busy.value = false
        }
    }

    fun addAllow(domain: String) = viewModelScope.launch { repo.addAllowDomain(domain) }
    fun removeAllow(domain: String) = viewModelScope.launch { repo.removeAllowDomain(domain) }
    fun addBlock(domain: String) = viewModelScope.launch { repo.addBlockDomain(domain) }
    fun removeBlock(domain: String) = viewModelScope.launch { repo.removeUserBlockDomain(domain) }
    fun addNumber(n: String, type: String) = viewModelScope.launch { repo.addNumber(n, type) }
    fun removeNumber(n: String, type: String) = viewModelScope.launch { repo.removeNumber(n, type) }

    fun export() = viewModelScope.launch { exportJson.value = repo.exportReceiptsJson() }

    val trustedCallers: StateFlow<Set<String>> = repo.settings.trustedCallerFlow.stateIn(
        viewModelScope, SharingStarted.Eagerly, emptySet(),
    )

    fun trustCaller(packageName: String, name: String) = viewModelScope.launch {
        repo.settings.trustCaller(packageName, name)
    }

    fun addTrustedHandle(raw: String) = viewModelScope.launch {
        repo.settings.addTrustedHandle(raw)
    }

    fun removeTrustedHandle(key: String) = viewModelScope.launch {
        repo.settings.removeTrustedHandle(key)
    }

    fun repairCalls() = viewModelScope.launch {
        val contacts = com.squeezecoin.pandorashield.call.ContactNameCache.snapshot()
        repo.repairCallHistory(contacts)
    }
}
