# v1.0.1 call-fix audit

Review bundle only. No release APK and no device install in this pass.
`compileDebugKotlin` finished with zero warnings. `testDebugUnitTest`: 274 tests, 0 failures, 0 errors, 0 skipped.

## 1. Cellular contact match, receipt, and Calls screened

Telecom `mIsInContacts` is not read. Screening normalizes the handle, then matches with `ContactsContract.PhoneLookup` and `PhoneNumberUtils.compare`, plus digit normalization for E.164 and national forms.

- Handle decode: `app/src/main/java/com/squeezecoin/pandorashield/call/ScamCallScreeningService.kt:15`
- Lookup candidates (raw, E.164, national, digits): `app/src/main/java/com/squeezecoin/pandorashield/call/CellularScreening.kt:31`
- PhoneLookup: `ScamCallScreeningService.kt:122`
- PhoneNumberUtils.compare: `ScamCallScreeningService.kt:147`
- Saved `+17542369166` / `Carlos Rivera` is Trusted and quiet: `CellularScreening.kt:70`
- Receipt write and counter increment are the same `storeCall` path: `ScamCallScreeningService.kt:84` and `app/src/main/java/com/squeezecoin/pandorashield/data/ShieldRepository.kt:441`

Tests:
- `CellularScreeningTest.e164CallerSavedAsNationalNumberIsTrustedAndQuiet`
- `CellularScreeningTest.screenedCellularCallMovesHomeCountFrom26To27` (`app/src/test/java/com/squeezecoin/pandorashield/call/CellularScreeningTest.kt:50`)

## 2. Overlay ringing lifecycle

The banner is not dismissed by a short fixed timer. It stays while the call is ringing, ends on answer (`CALL_STATE_OFFHOOK`), idle (`CALL_STATE_IDLE`), notification removal, tap, or the 60s cap.

- Cap and tap dismiss: `app/src/main/java/com/squeezecoin/pandorashield/call/CallAlertOverlay.kt:15` and `:72`
- STATE_IDLE / answer: `app/src/main/java/com/squeezecoin/pandorashield/call/CallStateWatcher.kt:46`
- `READ_PHONE_STATE` for TelephonyCallback: `app/src/main/AndroidManifest.xml:11`
- Dialer notification removal: `app/src/main/java/com/squeezecoin/pandorashield/notify/LinkScannerService.kt:45`

Tests:
- `CallAcceptanceTest.overlayEndsOnIdleAnswerOrCap`
- `VoipRingLifecycleTest.overlayStaysWhileRingingUntilCapOrEnd`

## 3. Telegram and WhatsApp trust, banner, missed receipt

Trusted when any of these match: PhoneLookup on a `tel:` / `mailto:` person URI, a raw contact synced by the app, a previously seen MessagingStyle DM partner, or the trusted-handle list (`Trust this caller` and Settings).

- Decision order: `app/src/main/java/com/squeezecoin/pandorashield/call/VoipFriendTrust.kt:105`
- Raw contacts: `app/src/main/java/com/squeezecoin/pandorashield/call/SyncedAppContacts.kt:18`
- Known DM partners: `app/src/main/java/com/squeezecoin/pandorashield/call/KnownDmPartners.kt:19`
- Settings trusted handles: `app/src/main/java/com/squeezecoin/pandorashield/ui/PandoraRoot.kt:1096`
- Log `match=<reason>`: `app/src/main/java/com/squeezecoin/pandorashield/call/VoipCallHandler.kt:206`
- Untrusted rings show the same overlay banner as the shade alert: `VoipCallHandler.kt:228`
- Trusted rings stay quiet: `VoipCallHandler.kt:214`
- Missed notice is held while the ring notification is active: `LinkScannerService.kt:241`
- Missed receipt policy: `app/src/main/java/com/squeezecoin/pandorashield/call/VoipMissedPolicy.kt:5`

Tests:
- `TelegramTrustPathTest.callStyleShapeKeepsSqueezeCoinAndCallPerson`
- `TelegramTrustPathTest.phoneLookupTelUriTrustsCarlosRivera`
- `TelegramTrustPathTest.syncedTelegramRawContactTrustsAggregateName`
- `TelegramTrustPathTest.knownMessagingStylePartnerTrustsLaterCall`
- `TelegramTrustPathTest.trustThisCallerTrustsLaterTelegramRing`
- `TelegramTrustPathTest.unmatchedTelegramDisplayNameStaysNotTrusted`
- `CallAcceptanceTest.missedReceiptWaitsUntilTheRingEnds`
- `VoipRingLifecycleTest.telegramCallStyleRingIsNotMissedAndStaysRinging`

## 4. Per-call session id, timestamp, and named-caller copy

Each screened call gets a monotonic session id. The receipt timestamp is the ring start of that session. Dedupe keys include the session id, so a later event does not reuse an earlier row.

- Session ids: `app/src/main/java/com/squeezecoin/pandorashield/call/CallSessionIds.kt:12`
- Cellular session and ring start: `ScamCallScreeningService.kt:81`
- VoIP session and ring start: `VoipCallHandler.kt:182`
- Stored timestamp and `session_id`: `ShieldRepository.kt:565` and `:581`
- Named caller copy, no withheld / OTP-bot text: `app/src/main/java/com/squeezecoin/pandorashield/call/VoipCallCopy.kt:16`

Tests:
- `CallAcceptanceTest.sessionIdsAreMonotonicAndReceiptTimeIsRingStart`
- `CallReceiptCopyTest.namedTelegramCallerIsNotDescribedAsWithheld`
- `CallReceiptCopyTest.cellularScreenWritesItsOwnTimedReceiptAndCount`

## 5. Type-safe notification extras

Extras are read with `Bundle.get` and accepted only when the value is a `String` or `CharSequence`. A Boolean such as `key_action_priority` is ignored.

- `app/src/main/java/com/squeezecoin/pandorashield/notify/NotificationExtras.kt:5`
- `LinkScannerService.kt` `extraText` uses `NotificationExtras.raw`

Test:
- `NotificationExtrasTest.keyActionPriorityBooleanDoesNotThrowDuringABurst` (`app/src/test/java/com/squeezecoin/pandorashield/notify/NotificationExtrasTest.kt:22`)

## FOSS, size, and signing gates

- versionName `1.0.1`, versionCode 26, applicationId `com.squeezecoin.pandorashield`: `app/build.gradle.kts:15`
- Release scan stack: ZXing `com.google.zxing:core:3.5.3` and Tesseract `cz.adaptech.tesseract4android:tesseract4android:4.9.0`: `app/build.gradle.kts:128`
- `releaseRuntimeClasspath` contains neither `com.google.mlkit`, `com.google.android.datatransport`, `play-services`, `firebase`, nor `clearcut`.
- Merged release manifest contains neither `JobInfoSchedulerService` nor transport receivers.
- Signed release APK: `com.squeezecoin.pandorashield`, versionName `1.0.1`, versionCode 26, `arm64-v8a`, 14,478,569 bytes.
- Release cert SHA-256: `f8436d0941768514b0fa5d57a26f5f191903a7f83870997cdb62236fb2795bc8`.
- R8 output still contains `MainActivity`, `AppDatabase`, `OkHttpClient`, `TessBaseAPI`, Leptonica, and ZXing `MultiFormatReader`.
- Debug APK for device testing: `com.squeezecoin.pandorashield.debug`, versionName `1.0.1-debug`.
- QR fixture `app/src/test/resources/fixtures/qr-squeeze-ca.png` decoded with ZXing to `AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt`. Test: `FossScanFixtureTest.qrFixtureDecodesWithZxing`.
- Printed-CA fixture `app/src/test/resources/fixtures/printed-squeeze-ca.png` read with Tesseract and the bundled `tessdata_fast` model, and `ScanCapture` extracted the same CA. Test: `FossScanFixtureTest.printedCaFixtureReadsWithTesseractAndBundledTessdata`.
- `testDebugUnitTest`: 276 tests, 0 failures, 0 errors, 0 skipped.
