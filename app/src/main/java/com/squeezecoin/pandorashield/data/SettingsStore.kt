package com.squeezecoin.pandorashield.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("pandora_settings")

data class ShieldSettings(
    val onboardingDone: Boolean = false,
    val shieldEnabled: Boolean = false,
    val dnsShield: Boolean = true,
    val linkScanner: Boolean = true,
    val callScreen: Boolean = true,
    val voipWarnings: Boolean = true,
    val matchVoipNames: Boolean = true,
    val caCheck: Boolean = true,
    val nxdomain: Boolean = true,
    val filterNonContacts: Boolean = false,
    val silenceUnknown: Boolean = true,
    val rejectFailedStir: Boolean = true,
    val clipboardCheck: Boolean = true,
    val freeVitals: Boolean = true,
    val paidCoinGecko: Boolean = false,
    val paidPandoraMcp: Boolean = false,
    val coinGeckoKey: String = "",
    val mcpUrl: String = "",
    val mcpToken: String = "",
    val safeBrowsingKey: String = "",
)

class SettingsStore(private val context: Context) {
    private object K {
        val onboarding = booleanPreferencesKey("onboarding")
        val shield = booleanPreferencesKey("shield")
        val dns = booleanPreferencesKey("dns")
        val links = booleanPreferencesKey("links")
        val calls = booleanPreferencesKey("calls")
        val voip = booleanPreferencesKey("voip")
        val matchVoipNames = booleanPreferencesKey("match_voip_names")
        val ca = booleanPreferencesKey("ca")
        val nxdomain = booleanPreferencesKey("nxdomain")
        val nonContacts = booleanPreferencesKey("non_contacts")
        val silenceUnknown = booleanPreferencesKey("silence_unknown")
        val rejectStir = booleanPreferencesKey("reject_stir")
        val clipboard = booleanPreferencesKey("clipboard")
        val freeVitals = booleanPreferencesKey("free_vitals")
        val paidCg = booleanPreferencesKey("paid_cg")
        val paidMcp = booleanPreferencesKey("paid_mcp")
        val cgKey = stringPreferencesKey("cg_key")
        val mcpUrl = stringPreferencesKey("mcp_url")
        val mcpToken = stringPreferencesKey("mcp_token")
        val safeBrowsing = stringPreferencesKey("safe_browsing_key")
        val trustedCallers = stringPreferencesKey("trusted_callers")
    }

    val flow: Flow<ShieldSettings> = context.dataStore.data.map { p ->
        ShieldSettings(
            onboardingDone = p[K.onboarding] ?: false,
            shieldEnabled = p[K.shield] ?: false,
            dnsShield = p[K.dns] ?: true,
            linkScanner = p[K.links] ?: true,
            callScreen = p[K.calls] ?: true,
            voipWarnings = p[K.voip] ?: true,
            matchVoipNames = p[K.matchVoipNames] ?: true,
            caCheck = p[K.ca] ?: true,
            nxdomain = p[K.nxdomain] ?: true,
            filterNonContacts = p[K.nonContacts] ?: false,
            silenceUnknown = p[K.silenceUnknown] ?: true,
            rejectFailedStir = p[K.rejectStir] ?: true,
            clipboardCheck = p[K.clipboard] ?: false,
            freeVitals = p[K.freeVitals] ?: true,
            paidCoinGecko = p[K.paidCg] ?: false,
            paidPandoraMcp = p[K.paidMcp] ?: false,
            coinGeckoKey = SecretBox.open(p[K.cgKey]),
            mcpUrl = p[K.mcpUrl] ?: "",
            mcpToken = SecretBox.open(p[K.mcpToken]),
            safeBrowsingKey = SecretBox.open(p[K.safeBrowsing]),
        )
    }

    suspend fun current(): ShieldSettings = flow.first()

    suspend fun setOnboardingDone(done: Boolean) = setBool(K.onboarding, done)
    suspend fun setShield(on: Boolean) = setBool(K.shield, on)
    suspend fun setDns(on: Boolean) = setBool(K.dns, on)
    suspend fun setLinks(on: Boolean) = setBool(K.links, on)
    suspend fun setCalls(on: Boolean) = setBool(K.calls, on)
    suspend fun setVoip(on: Boolean) = setBool(K.voip, on)
    suspend fun setMatchVoipNames(on: Boolean) = setBool(K.matchVoipNames, on)
    suspend fun setCa(on: Boolean) = setBool(K.ca, on)
    suspend fun setNxdomain(on: Boolean) = setBool(K.nxdomain, on)
    suspend fun setNonContacts(on: Boolean) = setBool(K.nonContacts, on)
    suspend fun setSilenceUnknown(on: Boolean) = setBool(K.silenceUnknown, on)
    suspend fun setRejectStir(on: Boolean) = setBool(K.rejectStir, on)
    suspend fun setClipboard(on: Boolean) = setBool(K.clipboard, on)
    suspend fun setFreeVitals(on: Boolean) = setBool(K.freeVitals, on)
    suspend fun setPaidCg(on: Boolean) = setBool(K.paidCg, on)
    suspend fun setPaidMcp(on: Boolean) = setBool(K.paidMcp, on)

    suspend fun setSafeBrowsingKey(v: String) {
        context.dataStore.edit { it[K.safeBrowsing] = SecretBox.seal(v) }
    }

    suspend fun setCoinGeckoKey(v: String) {
        context.dataStore.edit { it[K.cgKey] = SecretBox.seal(v) }
    }

    suspend fun trustedCallers(): Set<String> =
        currentTrusted(context.dataStore.data.first()[K.trustedCallers])

    val trustedCallerFlow: Flow<Set<String>> = context.dataStore.data.map { currentTrusted(it[K.trustedCallers]) }

    suspend fun trustCaller(packageName: String, name: String) {
        val next = trustedCallers() + com.squeezecoin.pandorashield.call.VoipFriendTrust.key(packageName, name)
        context.dataStore.edit { it[K.trustedCallers] = next.joinToString("\n") }
    }

    suspend fun addTrustedHandle(raw: String) {
        val key = raw.trim()
        if (key.isEmpty() || !key.contains("|")) return
        val next = trustedCallers() + key
        context.dataStore.edit { it[K.trustedCallers] = next.joinToString("\n") }
    }

    suspend fun removeTrustedHandle(key: String) {
        val next = trustedCallers() - key
        context.dataStore.edit { it[K.trustedCallers] = next.joinToString("\n") }
    }

    private fun currentTrusted(raw: String?): Set<String> =
        raw.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    suspend fun setMcp(url: String, token: String) {
        context.dataStore.edit {
            it[K.mcpUrl] = url
            it[K.mcpToken] = SecretBox.seal(token)
        }
    }

    private suspend fun setBool(key: androidx.datastore.preferences.core.Preferences.Key<Boolean>, v: Boolean) {
        context.dataStore.edit { it[key] = v }
    }
}
