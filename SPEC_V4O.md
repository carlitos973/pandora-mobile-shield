# Pandora Mobile Shield v4o spec

Each item lists the implementation and the test that locks it.

1. Telegram missed calls reuse the just-ended ring caller, and chat-count summaries are not calls.  
   Files: `VoipCallParser.kt`, `VoipRingSession.kt`, `VoipCallHandler.kt`.  
   Test: `VoipV4oTest.telegramHangupThenUnknownMissedAndChatSummaryStayOneRow`.

2. Repeated Discord missed-call updates of the same tag stay one row and one alert id. Call handling is serialized.  
   Files: `VoipRingSession.kt`, `VoipCallHandler.kt`, `VoipCallSerial.kt`.  
   Test: `VoipV4oTest.discordMissedUpdatesOnTheSameTagStayOneRow`.

3. Bare domains and paths are extracted, and trailing punctuation is stripped.  
   Files: `Extractor.kt`, `PublicSuffix.kt`.  
   Test: `LinkExtractTest.bareApexAndPathDomainsAreExtracted`, `LinkExtractTest.trailingPunctuationDoesNotDropTheDomain`.

4. A Telegram MessagingStyle bare domain produces one scanned link.  
   Files: `NotificationScanText.kt`, `Extractor.kt`.  
   Test: `LinkExtractTest.telegramBareDomainIsOneHttpsLink`.

5. `http://` is Warn with reason `not secure http`. HTTPS is not treated as trust.  
   Files: `LinkRisk.kt`, `SiteVerdict.kt`.  
   Test: `LinkExtractTest.httpIsWarnAndHttpsIsNotATrustSignal`.

6. Obfuscated links (`hxxp`, `[.]`, `(.)`, `dot`, spaces, zero-width) are normalized and warned.  
   Files: `Extractor.kt`, `LinkRisk.kt`.  
   Test: `LinkExtractTest.obfuscatedFormsNormalizeAndWarn`.

7. Punycode and mixed-script lookalikes are warned.  
   Files: `Extractor.kt`, `LinkRisk.kt`, `SiteVerdict.kt`.  
   Test: `LinkExtractTest.punycodeAndHomographsAreWarn`, `SiteVerdictTest.lookalikeIsSuspiciousAndYoungLookalikeIsBlocked`.

8. Version strings, mints, file names, emails, prices, and times are not links.  
   Files: `Extractor.kt`, `PublicSuffix.kt`.  
   Test: `LinkExtractTest.versionsFilesEmailsMintsPricesAndTimesAreNotLinks`.

9. Shorteners, including `t.me`, `bit.ly`, `tinyurl.com`, and `goo.gl`, are flagged before any network expansion.  
   Files: `Extractor.kt`, `LinkRisk.kt`.  
   Test: `LinkExtractTest.shortenersAreFlaggedBeforeAnyNetworkCall`.

10. SiteVerdict resolves DNS over HTTPS and flags NXDOMAIN.  
    Files: `LiveSiteLookup.kt`, `SiteVerdict.kt`.  
    Test: `SiteVerdictTest.offlineIsNotVerified`.

11. Redirects are followed for at most 5 hops, and the verdict uses the final domain. The chain is stored on the receipt.  
    Files: `LiveSiteLookup.kt`, `SiteVerdict.kt`.  
    Test: `SiteVerdictTest.shortenerExpansionVerdictsTheFinalDomain`.

12. RDAP domain age and registrar are checked. Under 30 days is Suspicious.  
    Files: `LiveSiteLookup.kt`, `SiteVerdict.kt`.  
    Test: `SiteVerdictTest.youngDomainIsSuspicious`.

13. TLS issuer and issue date are recorded. A certificate alone does not make a site Legit.  
    Files: `LiveSiteLookup.kt`, `SiteVerdict.kt`.  
    Test: `SiteVerdictTest.allowlistedSqueezeIsLegit`.

14. Scam feeds are downloaded at most every 24 hours, cached on device, and looked up locally. A list hit is Scam-Blocked.  
    Files: `LiveSiteLookup.kt`, `SiteVerdict.kt`.  
    Test: `SiteVerdictTest.listHitIsScamBlocked`.

15. Google Safe Browsing uses a Settings key and is skipped with `Safe Browsing not configured` when the key is empty.  
    Files: `SettingsStore.kt`, `PandoraRoot.kt`, `LiveSiteLookup.kt`.  
    Test: `SiteVerdictTest.allowlistedSqueezeIsLegit` (fake lookup records the skip path).

16. Every app's notifications are scanned. Each notification gets a receipt, and the Home scanner text is `All apps · every notification and link`.  
    Files: `LinkScannerService.kt`, `HomeStats.kt`, `PandoraRoot.kt`.  
    Test: `AllAppsScanTest.youtubeFacebookAndGmailBareDomainsAreLinks`, `AllAppsScanTest.actionUrisAreIncludedInTheScanText`.

17. Every call row keeps its capability badge and states the match source: `Contact name match`, `Contact number match`, `Trusted list`, `Discord friend (DM call rang)`, or `No contact match`.  
    Files: `HomeStats.kt`, `VoipCallHandler.kt`, `ScamCallScreeningService.kt`, `PandoraRoot.kt`.  
    Test: `CallScreeningFixTest.storedRowsAreReevaluatedAndStatusRowsDropped`.

18. Site checks run off the notification path with timeouts (DNS 2 s, redirects 3 s, RDAP 3 s, TLS 3 s, verdict 8 s), a 24 h domain cache, and at most 3 checks at once. Timeout or offline shows `Not verified yet` and retries.  
    Files: `SiteVerdict.kt`, `LiveSiteLookup.kt`, `LinkScannerService.kt`, `ShieldRepository.kt`.  
    Test: `SiteVerdictTest.timeoutIsNotVerified`, `SiteVerdictTest.cacheHitDoesNotTouchTheNetwork`.
