# Pandora Mobile Shield

Pandora Mobile Shield runs **Pandora's Box as a gate agent on an Android phone**. She screens domains, message links, scam calls, and Solana contract addresses, then writes a SHA-256 receipt in the same canonical form used by [pandora.squeezecoinhq.com](https://pandora.squeezecoinhq.com).

This repository is the mobile companion to [carlitos973/pandoras-box](https://github.com/carlitos973/pandoras-box). Verdict language (`HIGH RISK` / `WATCH` / `CLEAN` / `INSUFFICIENT EVIDENCE`) and on-chain thresholds (pool age, liquidity, mint/freeze authority, honeypot, developer holding) follow that engine. On the phone those verdicts also map to the gate: **PASS / HOLD / BLOCK**.

Nothing here is financial advice. **No red flags does not mean safe.**

## What it does

Four shield layers, all on-device by default:

1. **Web & drainer blocker** — a local `VpnService` DNS filter. There is no remote VPN server. Only DNS queries sent to the VPN resolver enter the tunnel; other traffic stays on the normal path. Known scam, phishing, and wallet-drainer domains are answered with NXDOMAIN or `0.0.0.0` / `::`. The bundled blocklist is cached in Room. Your allow-list always wins. IPv4 and IPv6 DNS are handled; allowed queries are forwarded to public resolvers through a protected socket. Start and stop from the dashboard toggle; a persistent notification stays up while the shield is running.

2. **Link & CA scanner** — a `NotificationListenerService` watches Messages/SMS, Telegram, X, SimpleX, WhatsApp, and Signal. It extracts URLs and Solana contract addresses from the notification text, runs Pandora checks, and posts a heads-up HOLD/BLOCK warning **before** you tap. The app does **not** request `READ_SMS`.

3. **Scam call screen** — `CallScreeningService` via `RoleManager.ROLE_CALL_SCREENING`. The stock dialer stays in place. Rules: your block/allow lists, known scam prefixes and Wangiri patterns, optional non-contacts filter, and STIR/SHAKEN verification on API 30+ (skipped below API 30). After a flagged call Pandora warns that no real company asks you to type a login code or SSN into a call they made.

4. **Wallet / CA pre-sign check** — one share target (`ShareCheckActivity`), quick-settings tile, clipboard check, and a paste box. A CA is checked against GeckoTerminal, DexScreener, and public Solana RPC (`getAccountInfo`, `getTokenSupply`, `getTokenLargestAccounts`). A base64 or base58 serialized transaction is decoded and passed to `simulateTransaction`. The verdict card shows name, logo, vitals, PASS/HOLD/BLOCK, and a high-contrast receipt with Copy, Verify, and Share. The DNS VPN excludes this app's own traffic so vitals still load while the shield is on.

Receipts are stored in Room and exportable as JSON. Canonical hashing matches `canonical.js`: keys sorted recursively in UTF-16 code-unit order, array order preserved, no extra whitespace, no Unicode normalization.

## Requirements

- Android 10 (API 29) or newer. Features that need newer APIs degrade cleanly:
  - STIR/SHAKEN caller-ID verification: API 30+
  - Runtime notification permission: API 33+
  - Foreground-service type for the VPN: API 34+
- Sideload is the intended install path (tested target: Doogee Android phone via `adb`).

## Build

```bash
./gradlew assembleDebug
./gradlew test
```

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`

## Install on the phone

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Then, in the app onboarding (or later in Settings):

1. **Notifications** — allow the runtime prompt so heads-up warnings can appear.
2. **Notification access** — Settings → Notification access → enable **Pandora Mobile Shield**. This is how the link scanner reads message previews without `READ_SMS`.
3. **Call-screening role** — accept the system prompt so Pandora can screen calls without becoming the dialer. If the prompt does not appear: Settings → Apps → Default apps → Caller ID & spam / Call screening → Pandora Mobile Shield (wording varies by OEM).
4. **VPN shield** — turn the dashboard shield on and accept the Android VPN consent dialog. Confirm the persistent “Pandora DNS shield on” notification. Browsing should keep working; a blocked host such as `sowallet.app` should fail to resolve.

Optional: grant Contacts only if you enable the non-contacts call filter.

## Permissions & network

Notification bodies are scanned on the phone. The notification listener reads the posted title and text locally to find links, contract addresses, and VoIP calls. Message bodies are not uploaded. Call screening matches the incoming number against contacts stored on the phone, including E.164 and national forms, and does not send the contact list off the device. VoIP trust uses the same on-device contact, synced-account, known-DM, and trusted-handle checks.

### Permissions

| Permission | Why |
| --- | --- |
| `INTERNET` | Link checks, threat-list refresh, DNS-over-HTTPS, and token lookups. |
| `ACCESS_NETWORK_STATE` | See whether a network path exists before those lookups. |
| `FOREGROUND_SERVICE` | Keep the local DNS shield running while it is on. |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Declare that foreground service as the local DNS filter. |
| `POST_NOTIFICATIONS` | Show call, link, and shield notifications. |
| `RECEIVE_BOOT_COMPLETED` | Restart the DNS shield after reboot if it was left on. |
| `READ_CONTACTS` | Match a caller to a saved contact on the phone. |
| `READ_PHONE_STATE` | Observe call state so the call banner stays up while ringing and dismisses on answer or idle. |
| `CAMERA` | Scan a QR code or photograph a printed contract address. |
| `SYSTEM_ALERT_WINDOW` | Draw the call banner over the ringing screen. |

The manifest also uses system bind permissions on its own services: `BIND_VPN_SERVICE`, `BIND_NOTIFICATION_LISTENER_SERVICE`, `BIND_SCREENING_SERVICE`, and `BIND_QUICK_SETTINGS_TILE`. Those are not user-granted runtime permissions.

### Hosts

The app contacts these hosts only for the feature named:

- Link and redirect checks: the link's own host, plus `rdap.org`, `cloudflare-dns.com`, and `dns.google`.
- DNS shield upstream, only while the VPN shield is on: `1.1.1.1`, `8.8.8.8`, `9.9.9.9`.
- Threat lists: `raw.githubusercontent.com` (MetaMask, ScamSniffer, OpenPhish, and SEAL `domain.txt`), `openphish.com` (redirects to the GitHub feed), and `data.phishtank.com` (redirects to `cdn.phishtank.com`). URLhaus is not loaded: its public download URLs currently return HTTP 410.
- X posts: `api.fxtwitter.com`, with `api.vxtwitter.com` as fallback, plus `pbs.twimg.com` when a post image is read for OCR.
- Token checks: `api.geckoterminal.com`, `api.dexscreener.com`, `lite-api.jup.ag`, `api.jup.ag`, `api.rugcheck.xyz`, and Solana RPC hosts `api.mainnet-beta.solana.com`, `api.mainnet.solana.com`, `solana-rpc.publicnode.com`, `rpc.ankr.com`, `solana.drpc.org`, `solana-mainnet.gateway.tatum.io`, `rpc.magicblock.app`.
- Optional, only if you turn Safe Browsing on and paste a key in Settings: `safebrowsing.googleapis.com`. CoinGecko Pro and Pandora MCP have settings switches, and this build has no field to enter those keys, so those hosts are not contacted.
- A contract-address check also fetches the token metadata URI and logo URL published on chain. Those hosts are chosen by the token creator, not by Pandora.
- Bug reports open the phone's email app addressed to `gitlawbmercenary@proton.me`. The app does not upload the report by itself.

### Startup

On launch, `PandoraApp` starts background work that refreshes the scam-domain feeds and rechecks stored links that were still unverified. That refresh contacts the threat-list hosts listed above. It does not upload notification text, contacts, or call history. No token lookup runs until you check a contract address.

## Paid and keyed services

Local checks always run. Free GeckoTerminal vitals can be used for CA cards and are on by default; they need no API key. CoinGecko Pro and the Pandora MCP engine stay behind settings switches, default **off**. This build does not show a field for those keys, so the switches do not contact a paid host. A Safe Browsing key entered on the device is stored with Android Keystore wrapping and is never committed. Do not put secrets in this repository.

Development and tests do not call paid APIs or spend Pandora scan quota.

## Known limitations

- DNS filtering only sees queries that use the VPN DNS servers. Apps that pin DNS-over-HTTPS or use a private DNS provider can bypass the shield.
- Private DNS (DoT) on some OEMs may need to be set to Automatic/Off for the VPN DNS path to apply.
- Notification scanning depends on the messaging app putting the URL or CA in the notification text. Hidden or redacted previews cannot be scanned.
- Encrypted messengers still show whatever the notification preview contains; Pandora does not break encryption.
- Call screening quality depends on the OEM honoring `CallScreeningService` and, on API 30+, reporting STIR/SHAKEN.
- Token vitals need a network path to GeckoTerminal (or CoinGecko Pro if you enable it). If the network fails, the card degrades to local rules and **HOLD / NOT ENOUGH DATA** rather than a fake clean result.
- The bundled blocklist is a curated starter set from Pandora receipts plus well-known crypto phishing hosts. It is not a complete internet blocklist.
- ESP32 desk-unit and dashboard sync are out of scope; receipts are formatted so a later phase can sync them.
- This is a sideloaded debug/release APK, not a Play Store listing.

## License

MIT. See [LICENSE](LICENSE).
