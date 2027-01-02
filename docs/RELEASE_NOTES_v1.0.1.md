# Pandora Mobile Shield 1.0.1

Draft release notes. Not published.

## Scan stack

QR and barcode scanning use ZXing. Printed contract-address OCR uses Tesseract with the bundled English `tessdata_fast` model. The release build is minified and limited to `arm64-v8a`.

## Permissions & network

Notification bodies are scanned on the phone. The notification listener reads the posted title and text locally to find links, contract addresses, and VoIP calls. Message bodies are not uploaded. Call screening matches the incoming number against contacts stored on the phone, including E.164 and national forms, and does not send the contact list off the device. VoIP trust uses on-device phone lookup and the trusted-handle list. A display name, a synced contact name, or a previous DM does not mark a caller Trusted.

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
| `READ_PHONE_STATE` | Requested at launch so the call banner can dismiss on answer or idle. |
| `CAMERA` | Scan a QR code or photograph a printed contract address. |
| `SYSTEM_ALERT_WINDOW` | Draw the call banner over the ringing screen. |

The manifest also uses system bind permissions on its own services: `BIND_VPN_SERVICE`, `BIND_NOTIFICATION_LISTENER_SERVICE`, `BIND_SCREENING_SERVICE`, and `BIND_QUICK_SETTINGS_TILE`.

### Hosts

- Link and redirect checks: the link's own host, plus `rdap.org`, `cloudflare-dns.com`, and `dns.google`.
- DNS shield upstream, only while the VPN shield is on: `1.1.1.1`, `8.8.8.8`, `9.9.9.9`.
- Threat lists: `raw.githubusercontent.com` (MetaMask, ScamSniffer, OpenPhish, and SEAL), `openphish.com`, and `data.phishtank.com`. URLhaus is not loaded because its public downloads return HTTP 410.
- X posts: `api.fxtwitter.com`, `api.vxtwitter.com`, and `pbs.twimg.com` for image OCR.
- Token checks: `api.geckoterminal.com`, `api.dexscreener.com`, `lite-api.jup.ag`, `api.jup.ag`, `api.rugcheck.xyz`, and Solana RPC hosts `api.mainnet-beta.solana.com`, `api.mainnet.solana.com`, `solana-rpc.publicnode.com`, `rpc.ankr.com`, `solana.drpc.org`, `solana-mainnet.gateway.tatum.io`, `rpc.magicblock.app`.
- Optional, only if a Safe Browsing key is saved: `safebrowsing.googleapis.com`. CoinGecko Pro and Pandora MCP keys cannot be entered in this build.
- Token metadata and logo URLs published on chain are fetched during a contract-address check. Those hosts are chosen by the token creator.
- Bug reports open the phone's email app addressed to `gitlawbmercenary@proton.me`. The app does not upload the report by itself.

### Startup

On launch, the app refreshes the scam-domain feeds and rechecks stored links that were still unverified. That refresh contacts the threat-list hosts above. It does not upload notification text, contacts, or call history. No token lookup runs until a contract address is checked.

## Call screening

Saved contacts match across E.164 and national numbers. Each screened cellular call writes its own receipt. The call banner follows the ringing lifecycle. Telegram and WhatsApp callers are trusted through phone lookup or the trusted-handle list.
