# Gallium Wallet

A self-custody Android wallet for [Arc](https://www.arc.network), Circle's stablecoin-native network,
built for people who have never used crypto: balances in dollars and euros, big buttons, plain words
and protection from the scams that hit beginners first.

> **Status:** beta (v0.2.0). 20 of 21 v1 features are done; the last one is an external security audit, which is
> planned and waiting for funding. The app starts on Arc Testnet. Arc Mainnet can be switched on in
> Settings → Network, but Gallium has **not been audited**: keep to small amounts. See [SECURITY.md](SECURITY.md). What data leaves the phone: [PRIVACY.md](PRIVACY.md).

| Home | Check and send | Look-alike address | Fake token check |
|---|---|---|---|
| ![Home](feature/home/src/test/screenshots/home_assets_light.png) | ![Review](feature/send/src/test/screenshots/send_review_light.png) | ![Look-alike](feature/send/src/test/screenshots/send_recipient_look_alike_light.png) | ![Token check](feature/tokens/src/test/screenshots/token_check_danger_light.png) |

## Features

### Payments
- **Send and receive** USDC, EURC and USYC: paste, scan a QR code (EIP-681, CAIP-10, common wallet links)
  or pick a contact.
- **Payment requests**: ask for an exact amount in USDC, EURC or USYC. Gallium shows a QR code and a link
  (`ethereum:` / EIP-681) that any EVM wallet can scan, and opens such links itself in Send, after unlock.
- **Instant "Done"**: Arc finality is under a second, so there is no "waiting for confirmations" screen.
- **Names instead of addresses**: a local, encrypted contact book.
- **Readable history**: "Sent to Anna", "Gave permission to XyloRouter", "Unknown token — not from Circle".
- **First-transfer tutorial**: get test dollars from the Circle faucet and send $1, step by step.

### Safety
- **Transaction preview** before every signature, in plain language: what leaves the wallet, what comes in,
  which approvals a contract gets, and a dry run that warns when the transaction would fail.
- **Look-alike address warning** (address poisoning): the recipient is compared with contacts, past
  recipients and real senders; differing characters are highlighted and the user must confirm.
- **Token check**: official Circle USDC/EURC/USYC vs. imitations (including Cyrillic/Greek look-alike names);
  owner, mint, blacklist, pause, fees, upgradeable proxy and honeypot checks read from bytecode and `eth_call`.
- **Junk token hiding**: scam and dust tokens are hidden from the asset list automatically.
- **Permission cleanup**: list every live ERC-20 approval and revoke it with one tap.
- **EIP-55 checksum** validation: a bad checksum blocks the transfer.

### Arc-native
- **USDC as gas**: no separate gas token; fees are shown in dollars ("< $0.01").
- **Correct USDC decimals**: native balance has 18 decimals, the ERC-20 interface has 6; one tested function
  converts between them.
- **EURC and USYC** next to USDC, with a total balance in USD or EUR.
- **Testnet / Mainnet switch** in Settings. On mainnet, history and permission lists are switched off for now,
  because the mainnet explorer's API cannot be used by apps yet.
- **Material You**: dynamic color, System / Light / Dark / Black themes and accent colors.
- **Multilingual**: 19 languages out of the box (English, Ukrainian, Spanish, Portuguese (BR), German, French, Polish, Russian, Czech, Slovak, Italian, Turkish, Dutch, Indonesian, Vietnamese, Romanian, Arabic with RTL support, Hindi, Japanese), selectable via Android per-app language settings (`Settings → System → Languages → App languages`).

## Security model

- The recovery phrase is encrypted (AES-256-GCM) with a random wallet key. That key is stored in two slots:
  a 6-digit PIN (PBKDF2-HMAC-SHA256, 210k iterations, then wrapped by an Android Keystore key) and optional
  biometrics (a Keystore key bound to `BIOMETRIC_STRONG`, invalidated by new fingerprints). StrongBox is used
  when available.
- Signing always requires PIN or biometric confirmation. Keys and the phrase never leave the device, are never
  logged and never reach crash reports.
- Screens that show the phrase use `FLAG_SECURE`; backups are disabled so the encrypted seed never goes to the cloud.
- Amounts use `BigInteger` / `BigDecimal` only, never floating point.
- Key derivation: BIP-39 (12 or 24 words), path `m/44'/60'/0'/0/0`, matching MetaMask for the same phrase.
- Cryptography is isolated in `core:crypto` (a thin wrapper around
  [Trust Wallet Core](https://github.com/trustwallet/wallet-core)) and tested against official BIP-39 vectors
  and byte-for-byte ethers.js signing vectors.

## Architecture

Kotlin, Jetpack Compose, Material 3, Hilt; MVVM + Clean Architecture in modules:

| Module | Purpose |
|---|---|
| `core:crypto` | BIP-39, key derivation, EIP-55, transaction signing |
| `core:chain` | Arc JSON-RPC client, Arcscan (Blockscout) API, assets and amount conversion, transaction preview, token check |
| `core:data` | Encrypted seed vault, settings, contacts, history cache, exchange rates |
| `core:ui`, `core:scan` | Theme and shared components; QR scanner |
| `feature:*` | Onboarding, lock, home, send, receive, history, contacts, permissions, tokens, tutorial, settings |

By default the wallet talks only to the Arc RPC (`rpc.testnet.arc.network`, or `rpc.mainnet.arc.io` on mainnet), the
block explorer API and the ECB exchange rate API. There is no analytics and no crash reporting.

### Optional server: "Check this address"

A build can be pointed at a Gallium server (a separate project, not part of this repository) with `gallium.server` in
`~/.gradle/gradle.properties` or the `GALLIUM_SERVER` environment variable. With a server configured, the recipient
step of Send shows a **Check this address** button. Tapping it asks the server about the typed address and shows a green,
yellow or red card with one or two plain sentences.

- **Opt-in per use.** Nothing is sent until the button is tapped. Without a configured server the button does not exist.
- **What is sent:** the recipient's address and the chain ID. No recovery phrase, no keys, no own address.
- **The explorer window is different.** In a build with a server, history, permissions and token checks also go through it,
  so the server sees the wallet's own address on those requests (no logging of them; see [PRIVACY.md](PRIVACY.md)).
- **Advisory only.** The check never blocks a payment, and "green" is not a promise of safety. The card says so.
- **The answer is untrusted text.** An unknown colour is treated as an error (never as green), and the sentence is
  cleaned like any text written by someone else; a sentence with a link is dropped and replaced by the app's own words.
- **What the server keeps:** the checked address, its status and day-precision dates, with no IP address or client
  identifier. See the server project's documentation for the full privacy notes.
- **Transport:** release builds accept HTTPS only. Debug builds also allow cleartext to `10.0.2.2` (the emulator's
  alias for the developer's machine); a self-check test makes sure this exception exists nowhere else.

The client lives in `core:chain` (`AddressRiskApi`, `ServerAddressRiskApi`, `GalliumServer`) and in `feature:send`
(`ServerCheck` state in `SendViewModel`, the card in `SendScreen`).

## Building

Requirements: JDK 21, Android SDK (compileSdk 37). Trust Wallet Core is published only on GitHub Packages,
so add a GitHub token with `read:packages` to `~/.gradle/gradle.properties`:

```properties
gpr.user=<github-username>
gpr.key=<token>
```

```sh
./gradlew :app:assembleDebug        # debug APK (arm64-v8a)
./gradlew lintDebug                 # lint
./gradlew testDebugUnitTest         # unit tests
./gradlew verifyRoborazziDebug      # screenshot tests
```

Release signing reads `gallium.keystore`, `gallium.keystore.password`, `gallium.key.alias` and
`gallium.key.password` from `~/.gradle/gradle.properties`.

## Roadmap

- **v1 (remaining):** external security audit (scope and reporting in [SECURITY.md](SECURITY.md)).
- **v2:** deposits from other chains via CCTP, USDC ↔ EURC exchange via Arc FX, passkey onboarding,
  smart-account protections (delays, limits, allowlists).

## License

[GPL-3.0](LICENSE)
