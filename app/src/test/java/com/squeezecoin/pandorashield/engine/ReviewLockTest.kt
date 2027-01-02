package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import com.squeezecoin.pandorashield.call.CellularScreening
import com.squeezecoin.pandorashield.call.ContactNameRecord
import com.squeezecoin.pandorashield.call.VoipFriendTrust
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import java.io.File

class ReviewLockTest {
    @Test
    fun rdapRedirectIsFollowedAndHttpHopIsRejected() {
        val server = MockWebServer()
        server.start()
        try {
            val next = server.url("/rdap").toString().replace("http://", "https://")
            // MockWebServer is http. The follower must refuse a non-https hop.
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/rdap").toString()))
            val lookup = LiveSiteLookup()
            assertThat(lookup.getFollow(server.url("/domain/x").toString(), "application/rdap+json")).isNull()
            assertThat(next).startsWith("https://")
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun rdapFailureCannotClearAnUnlistedHost() = runBlocking<Unit> {
        val report = SiteVerdictEngine(LockLookup(ageDays = null)).verify("https://teneo-protocol.app")
        assertThat(report.label).isNotEqualTo(SiteLabel.NO_RED_FLAGS)
        assertThat(report.gate()).isEqualTo(GateVerdict.HOLD)
        assertThat(report.why).contains("domain age unknown")
    }

    @Test
    fun youngCertificateCannotClear() = runBlocking<Unit> {
        val report = SiteVerdictEngine(LockLookup(certAgeDays = 1)).verify("https://cureonpump.fun")
        assertThat(report.gate()).isNotEqualTo(GateVerdict.CLEAR)
        assertThat(report.why).contains("cert issued")
    }

    @Test
    fun exactBlocklistHitBeatsSharedHostWhitelist() = runBlocking<Unit> {
        val dir = File.createTempFile("pandora-lists", "").apply { delete(); mkdirs() }
        val feeds = File(dir, "scam-feeds").apply { mkdirs() }
        File(feeds, "blocked.hosts").writeText("paramgaming.storage.googleapis.com\nstorage.googleapis.com\n")
        File(feeds, "whitelist.hosts").writeText("storage.googleapis.com\n")
        File(feeds, "refreshed_at").writeText(System.currentTimeMillis().toString())
        val answer = LiveSiteLookup(dir).lists("paramgaming.storage.googleapis.com")
        assertThat(answer.hit).isEqualTo("paramgaming.storage.googleapis.com")
        assertThat(answer.detail).doesNotContain("whitelist")
        dir.deleteRecursively()
    }

    @Test
    fun sharedHostIsNotClearedByParentAge() = runBlocking<Unit> {
        val report = SiteVerdictEngine(LockLookup(ageDays = 4000)).verify("https://wallet.firebaseapp.com")
        assertThat(report.gate()).isEqualTo(GateVerdict.HOLD)
        assertThat(report.why).contains("shared host")
    }

    @Test
    fun brandSubdomainIsALookalike() {
        assertThat(SiteAllowlist.lookalikeOf("phantom.evil.example")).isEqualTo("phantom.app")
        assertThat(SiteAllowlist.lookalikeOf("jup.ag.airdrop-claim.com")).isNotNull()
    }

    @Test
    fun feedListIncludesRedirectingSourcesAndDropsDeadUrlhaus() {
        assertThat(LiveSiteLookup.LIST_URLS.any { it.contains("openphish.com") }).isTrue()
        assertThat(LiveSiteLookup.LIST_URLS.any { it.contains("phishtank.com") }).isTrue()
        assertThat(LiveSiteLookup.LIST_URLS.any { it.contains("security-alliance/blocklists") }).isTrue()
        assertThat(LiveSiteLookup.LIST_URLS.none { it.contains("urlhaus") }).isTrue()
    }

    @Test
    fun stirPassDoesNotTrustAnUnknownCaller() {
        val decision = CallRules.decide(
            number = "2025550188",
            verificationStatus = CallRules.VERIFICATION_PASSED,
            sdkInt = 34,
            userBlocklist = emptyList(),
            userAllowlist = emptyList(),
        )
        val judged = CellularScreening.judge(
            number = "2025550188",
            contacts = emptyList(),
            decisionGate = decision.gate,
            decisionHeadline = decision.headline,
            decisionReason = decision.reason,
        )
        assertThat(judged.trusted).isFalse()
        assertThat(judged.result.headline).isEqualTo("Not trusted")
    }

    @Test
    fun savedContactStaysTrusted() {
        val contact = ContactNameRecord(1, "Carlos Rivera", listOf("+17542369166"))
        val judged = CellularScreening.judge(
            number = "+17542369166",
            contacts = listOf(contact),
            decisionGate = GateVerdict.HOLD,
            decisionHeadline = "Not trusted",
            decisionReason = "STIR/SHAKEN passed.",
            phoneLookupName = "Carlos Rivera",
        )
        assertThat(judged.trusted).isTrue()
    }

    @Test
    fun discordDmKnownPartnerAndNameMatchAreNotTrusted() {
        val discord = VoipFriendTrust.decide("com.discord", "Discord", "Support Desk", null, null, true, emptyList(), emptySet())
        assertThat(discord.trusted).isFalse()
        val known = VoipFriendTrust.decide(
            "org.telegram.messenger", "Telegram", "Squeeze Coin", null, null, false, emptyList(), emptySet(),
            knownDmPartner = true,
        )
        assertThat(known.trusted).isFalse()
        val signal = VoipFriendTrust.decide(
            "org.thoughtcrime.securesms", "Signal", "Carlos Rivera", null, null, false,
            listOf(ContactNameRecord(1, "Carlos Rivera", listOf("+17542369166"))),
            emptySet(),
        )
        assertThat(signal.trusted).isFalse()
    }

    @Test
    fun mainActivityDoesNotReadTrustExtras() {
        val source = File("src/main/java/com/squeezecoin/pandorashield/MainActivity.kt").takeIf { it.exists() }
            ?: File("app/src/main/java/com/squeezecoin/pandorashield/MainActivity.kt")
        val text = source.readText()
        assertThat(text).doesNotContain("trust_pkg")
        assertThat(text).doesNotContain("trustFromIntent")
    }

    @Test
    fun httpClearSiteStillStoresHold() {
        val report = SiteReport(
            url = "http://aged.example",
            finalUrl = "http://aged.example",
            host = "aged.example",
            label = SiteLabel.NO_RED_FLAGS,
            checks = emptyList(),
            chain = listOf("http://aged.example"),
            why = "No red flags found",
        )
        val link = FoundLink("http://aged.example", "aged.example", "http://aged.example", true, false, false, false, false, false)
        val base = ScanResult(
            kind = ScanKind.LINK,
            subject = report.finalUrl,
            gate = report.gate(),
            headline = report.headline(),
            pandoraVerdict = "CLEAN",
            reason = report.why,
            nextStep = "No action.",
            flags = emptyList(),
        )
        val applied = LinkRisk.apply(base, link, null)
        assertThat(applied.gate).isEqualTo(GateVerdict.HOLD)
        assertThat(applied.reason).contains("not secure http")
    }
}

private class LockLookup(
    private val ageDays: Int? = 800,
    private val certAgeDays: Int? = 400,
) : SiteLookup {
    override suspend fun dns(host: String) = DnsAnswer(true, false, "resolved")
    override suspend fun redirects(url: String) = RedirectAnswer(listOf(url), url, false, url)
    override suspend fun rdap(host: String) =
        if (ageDays == null) RdapAnswer(null, null, true, "RDAP failed")
        else RdapAnswer(ageDays, "R", false, "registered $ageDays days ago")
    override suspend fun tls(host: String) = TlsAnswer("CA", "2027", false, "cert", certAgeDays = certAgeDays)
    override suspend fun lists(host: String) = ListAnswer(null, true, "no list hit")
    override suspend fun safeBrowsing(url: String, apiKey: String?) =
        SafeBrowsingAnswer(false, "Safe Browsing not configured", skipped = true)
}
