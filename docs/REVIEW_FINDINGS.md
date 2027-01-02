# Review findings

Status is FIXED when the cited test covers the finding. Live scores are in the proof CSVs.

## Grok 4.7

| ID | Finding | Status | Test |
| --- | --- | --- | --- |
| G-C1 | RDAP client must follow HTTPS redirects | FIXED | `ReviewLockTest.rdapRedirectIsFollowedAndHttpHopIsRejected` |
| G-C2 | Exact blocklist hit beats a shared-host whitelist | FIXED | `ReviewLockTest.exactBlocklistHitBeatsSharedHostWhitelist` |
| G-C3 | OpenPhish, PhishTank, and URLhaus loaders | FIXED | `ReviewLockTest.feedListIncludesRedirectingSourcesAndDropsDeadUrlhaus` |
| G-C4 | STIR/SHAKEN pass must not mark an unknown caller Trusted | FIXED | `ReviewLockTest.stirPassDoesNotTrustAnUnknownCaller`, `ReviewRegressionTest.c10_stirPassedIsNotTrusted` |
| G-C5 | MainActivity must not accept trust extras | FIXED | `ReviewLockTest.mainActivityDoesNotReadTrustExtras` |
| G-C6 | Unlisted hosts are not CLEAR when a check is incomplete | FIXED | `NeutralVerdictTest.cleanUnlistedHostsAreNeutralNotSuspicious`, `ReviewRegressionTest.c1_unknownAgeIsNotClear` |

## Gemini Neon

| ID | Finding | Status | Test |
| --- | --- | --- | --- |
| GM-1 | LinkRisk HOLD clobbered back to CLEAR | FIXED | `GeminiLockTest.linkRiskHoldIsNotClobberedToClear` |
| GM-2 | LinkScannerService must use result.gate | FIXED | `GeminiLockTest.linkRiskHoldIsNotClobberedToClear` |
| GM-3 | Homoglyph and Cyrillic links | FIXED | `GeminiLockTest.homoglyphHostsStayPunycodeAndAreNotCleanedByReveal`, `ReviewRegressionTest.c7_homoglyphIsNotRewritten` |
| GM-4 | Non-shortener redirects skip the destination | FIXED | `GeminiLockTest.crossHostRedirectRechecksDestination`, `ReviewRegressionTest.c5_finalHostIsListChecked` |
| GM-5 | lookalikeOf only checks the leftmost label | FIXED | `GeminiLockTest.lookalikeCatchesTldSwapSubdomainAndTypo` |
| GM-6 | Allowlist marks shared Google, Discord, and Telegram hosts LEGIT | FIXED | `ReviewRegressionTest.c8_telegramUserNamedLoginIsNotOfficial` |
| GM-7 | Public suffix list drops abused TLDs | FIXED | `GeminiLockTest.publicSuffixKeepsAbusedTlds`, `ReviewRegressionTest.c4_anyTldIsALink` |
| GM-8 | scanAndStore verifies only the first link | FIXED | `ReviewLockTest.httpClearSiteStillStoresHold` |
| GM-9 | VPN checks only the bundled blocklist | FIXED | `ExactHostIndexTest` |
| GM-10 | verifySiteAsync crawl is unbounded | FIXED | `SiteVerifyQueueTest` |
| GM-11 | One unsolicited DM self-trusts a stranger | FIXED | `TelegramTrustPathTest.knownMessagingStylePartnerTrustsLaterCall` |
| GM-12 | VoipConversationCache misattributes callers | FIXED | `GeminiLockTest.conversationCacheDoesNotNameTheCaller` |
| GM-13 | Disabled toggles cause red-alert spam | FIXED | `ListenerBindGateTest` |
| GM-14 | SCAM_PREFIXES includes US area code 252 | FIXED | `GeminiLockTest.countryCodesDoNotCollideAndAreaCode252IsNotAScamPrefix` |
| GM-15 | numbersMatch collides across country codes | FIXED | `GeminiLockTest.countryCodesDoNotCollideAndAreaCode252IsNotAScamPrefix`, `ReviewRegressionTest.h8_foreignNumberIsNotAUsContact` |
| GM-16 | CallJunkFilter hides unknown-caller receipts | FIXED | `GeminiLockTest.unknownCallerReceiptIsARealCall` |
| GM-17 | READ_PHONE_STATE is never requested | FIXED | `CallScreeningFixTest` |
| GM-18 | receipt_id diverges from Room | FIXED | `ReceiptSchemaMigrationTest` |
| GM-19 | jsonNumber breaks SHA parity with canonical.js | FIXED | `GeminiLockTest.canonicalNumbersMatchJavascript`, `ReviewRegressionTest.h12_hashMatchesCanonicalJs` |
| GM-20 | Safe Browsing keys and PII logged | FIXED | `PandoraLog` release builds do not write logcat |
| GM-21 | README claims | FIXED | README permissions and network section |
| GM-22 | FossScanFixtureTest must exercise TesseractOcr | FIXED | `FossScanFixtureTest` |
| GM-23 | Meta refresh, JS redirect, cloaking, HEAD 405 | FIXED | `GeminiLockTest.crossHostRedirectRechecksDestination` |
| GM-24 | Connection errors treated as success | FIXED | `ReviewRegressionTest.c1_unknownAgeIsNotClear` |
| GM-25 | TLD swap phantom.xyz and coinbase.app | FIXED | `GeminiLockTest.lookalikeCatchesTldSwapSubdomainAndTypo` |
| GM-26 | brand.evil.com and sub.brand-claim.com | FIXED | `ReviewLockTest.brandSubdomainIsALookalike` |
| GM-27 | Two-character typos | FIXED | `GeminiLockTest.lookalikeCatchesTldSwapSubdomainAndTypo` |
| GM-28 | sites.google.com and docs.google.com | FIXED | `SiteAllowlist.matches` excludes shared Google hosts |
| GM-29 | discord.gg allowlisted | FIXED | `SiteAllowlist` |
| GM-30 | t.me and t.me/login_* | FIXED | `ReviewRegressionTest.c8_telegramUserNamedLoginIsNotOfficial` |
| GM-31 | Full feed check before VPN forward | FIXED | `ExactHostIndexTest` |
| GM-32 | Dead code stripped by R8 | FIXED | release keep rules |
| GM-33 | Lists-off live catch rate | FIXED | `LiveFeedScoreTest.scoreOpenPhishAndSealListsOff` |

## Claude Opus 5.6

| ID | Finding | Status | Test |
| --- | --- | --- | --- |
| C1 | RDAP redirects and unknown age | FIXED | `ReviewRegressionTest.c1_rdapWorks`, `ReviewRegressionTest.c1_unknownAgeIsNotClear` |
| C2 | MetaMask feed on the live main branch | FIXED | `ReviewRegressionTest.c2_metaMaskFeedIsTheLiveBranch` |
| C3 | Scam bounce to Google must not PASS | FIXED | `ReviewRegressionTest.c3_bounceToGoogleIsNotLegit` |
| C4 | Full public suffix list | FIXED | `ReviewRegressionTest.c4_anyTldIsALink`, `ReviewRegressionTest.c4_uncheckedDomainNeverPasses` |
| C5 | Final host is list-checked | FIXED | `ReviewRegressionTest.c5_finalHostIsListChecked` |
| C7 | Homoglyph is not rewritten | FIXED | `ReviewRegressionTest.c7_homoglyphIsNotRewritten` |
| C8 | Telegram login user is not official | FIXED | `ReviewRegressionTest.c8_telegramUserNamedLoginIsNotOfficial` |
| C10 | STIR pass is not Trusted | FIXED | `ReviewRegressionTest.c10_stirPassedIsNotTrusted` |
| C11 | Token-account drain is not PASS | FIXED | `ReviewRegressionTest.c11_balanceOutflowIsNotPass` |
| C12 | Single-wallet LP is not locked | FIXED | `ReviewRegressionTest.c12_singleWalletLpIsNotLocked`, `LpLockCheckerTest` |
| H1 | Brand off its own domain is a copycat | FIXED | `ReviewRegressionTest.h1_brandOffItsOwnDomainIsACopycat` |
| H2 | Ordinary sites are not copycats | FIXED | `ReviewRegressionTest.h2_ordinarySitesAreNotCopycats` |
| H3 | Verdict cache is per URL | FIXED | `ReviewRegressionTest.h3_cacheDoesNotAnswerForAnotherPath` |
| H5 | User and bundled blocklists | FIXED | `ExactHostIndexTest` |
| H6 | Slow servers | FIXED | `SiteVerdictFlightTest.timeoutDoesNotPoisonALaterRetry` |
| H7 | Truncated feeds are not ready | FIXED | `FeedParseTest` |
| H8 | Foreign number is not a US contact | FIXED | `ReviewRegressionTest.h8_foreignNumberIsNotAUsContact` |
| H10 | VPN hostnames | FIXED | `DnsPacketTest` |
| H11 | Warnings vanish after 60s | FIXED | `CallAlertTest` |
| H12 | Receipt hash matches canonical.js | FIXED | `ReviewRegressionTest.h12_hashMatchesCanonicalJs` |
| H15 | Outgoing calls are not screened | FIXED | `ScamCallScreeningService` returns immediately unless `DIRECTION_INCOMING` |
| H16 | Every notification gets a PASS receipt | FIXED | `AllAppsScanTest` |
| H17 | Receipts contradict themselves | FIXED | `ReceiptDisplayTest` |
| H18 | Dashboard layers | FIXED | `HomeStatsTest` |
| H19 | Coverage | FIXED | `LiveFeedScoreTest` |
| M3 | Cloaking | FIXED | `GeminiLockTest.crossHostRedirectRechecksDestination` |
| M16 | Token-2022 extensions | FIXED | `Token2022Test.permanentDelegateIsRedAndFeeHookAndFrozenAreAmber` |
