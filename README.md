# Gallium Wallet

A self-custody Android wallet for [Arc](https://www.arc.network), Circle's stablecoin-native network,
built for people who have never used crypto: balances in dollars and euros, big buttons, plain words
and protection from the scams that hit beginners first.

> **Status:** beta (v0.11.0). All v1 features are done except the last one, an external security audit, which is
> planned and waiting for funding. Many v2 features are already built (see below). The app starts on Arc Testnet.
> Arc Mainnet can be switched on in Settings → Network, but Gallium has **not been audited**: keep to small amounts.
> See [SECURITY.md](SECURITY.md). What data leaves the phone: [PRIVACY.md](PRIVACY.md).

**Download:** the signed APK (Android 12 or newer, arm64) is on the [website](https://dsidxavekko.github.io/gallium-wallet/)
and in [GitHub Releases](https://github.com/dsidxavekko/gallium-wallet/releases). The website shows its SHA-256.

<p align="center">
  <img src="screenshots/home.png" width="240" alt="Home">
  <img src="screenshots/history.png" width="240" alt="History with the fee counter">
  <img src="screenshots/tools.png" width="240" alt="Tools">
</p>

Screenshots above are from the debug build on Arc Testnet. The ones below are rendered by the screenshot tests.

| Check and send | Look-alike address | Fake token check |
|---|---|---|
| ![Review](feature/send/src/test/screenshots/send_review_light.png) | ![Look-alike](feature/send/src/test/screenshots/send_recipient_look_alike_light.png) | ![Token check](feature/tokens/src/test/screenshots/token_check_danger_light.png) |

## Features

### Payments
- **Send and receive** USDC, EURC and USYC: paste, scan a QR code (EIP-681, CAIP-10, common wallet links)
  or pick a contact. A code or link made for another network or another coin is marked with a warning.
- **Tap phones together**: on Receive, hold two phones back to back; the other phone opens Send with your address (and
  the amount you asked for) filled in. The phone acts as an ordinary NFC tag that holds one payment link, only while that
  screen is open. It works between phones, not at shop terminals.
- **Payment requests**: ask for an exact amount in USDC, EURC or USYC. Gallium shows a QR code and a link
  (`ethereum:` / EIP-681) that any EVM wallet can scan, and opens such links itself in Send, after unlock.
- **Instant "Done"**: Arc finality is under a second, so there is no "waiting for confirmations" screen.
- **Names instead of addresses**: a local, encrypted contact book.
- **Readable history**: "Sent to Anna", "Gave permission to XyloRouter", "Taken from you to …" for money an app moved
  without the wallet sending it, "Unknown token — not from Circle". Older payments load page by page, entries can be
  searched by name, address or amount, and the whole history can be saved as a CSV table.
- **Receipts**: share a picture of a payment, with a link to check it. The contact's name is on it only if the user turns
  it on.
- **Add from another network**: Receive links to a [web page](site/add-money.html) where another wallet (MetaMask and
  others) moves its USDC to Arc through Circle's CCTP. The app itself stays on Arc only and signs nothing there.
- **First-transfer tutorial**: get test dollars from the Circle faucet and send $1, step by step.
- **Swap USDC ↔ EURC** (Uniswap v4 pool on Arc) with a quote, a price check against the ECB rate, a price-impact
  check and a short deadline, so a bot cannot sell the user a bad price.
- **Payment notes**: add a note (up to 140 characters) to a transfer. It is encrypted so that only the recipient can
  read it. No key exchange is needed: the recipient's public key is recovered from the signature of one of their earlier
  transactions, and is used only if it hashes to their address. A wallet that has only ever received money has signed
  nothing, so nobody can write to it yet. **Settings → Receive notes** (also offered by a card on Home) fixes that by
  sending one empty payment from the wallet to itself, for a fraction of a cent, after PIN or fingerprint.
- **Send later**: schedule a transfer and get a reminder at about that time, once or every week or month. Nothing is signed
  in advance: every payment is confirmed by hand.
- **Test transfer**: for a new address, Send offers $1 first and the rest afterwards.
- **Send timer**: after PIN or fingerprint the signed transaction waits 5 seconds and can be cancelled.
- **Split a bill**: split an amount between contacts, give the bill a name, send each a QR / link request and see who has
  paid. With the incoming-money alert on, a notification says when someone paid their part.
- **Shortcuts**: a long press on the app's icon offers Send, Receive and Scan (after unlock).
- **Fee counter**: History shows how much was paid in network fees this month and in total.

### Safety
- **Transaction preview** before every signature, in plain language: what leaves the wallet, what comes in,
  which approvals a contract gets, and a dry run that warns when the transaction would fail.
- **Look-alike address warning** (address poisoning): the recipient is compared with contacts, past
  recipients and real senders; differing characters are highlighted and the user must confirm.
- **Token check**: official Circle USDC/EURC/USYC vs. imitations (including Cyrillic/Greek look-alike names);
  owner, mint, blacklist, pause, fees, upgradeable proxy and honeypot checks read from bytecode and `eth_call`.
- **Junk token hiding**: scam and dust tokens are hidden from the asset list automatically.
- **Permission cleanup**: list the live ERC-20 approvals and revoke one with a tap. If something could not be read, the
  screen says the list may be incomplete instead of looking empty.
- **EIP-55 checksum** validation: a bad checksum blocks the transfer.
- **Safety check**: one screen that lists what is in order (phrase, screen lock, app permissions, backup, fingerprint,
  warnings) and what is worth doing, each with a way there.
- **Ask twice before big payments** (optional): from a sum the user picks, Send asks once more before PIN or fingerprint. It
  guards against slips, not against someone who knows the PIN.
- **Emergency lock** button on Home, plus auto-lock after 1 minute in the background.
- **Decoy wallet** (optional): a second wallet with its own recovery phrase, address and PIN. If someone forces the
  user to open the app, typing the decoy PIN on the lock screen opens it instead of the real wallet; the real wallet
  stays hidden and the two share no data. While a decoy exists fingerprint unlock is off (a fingerprint can be forced),
  wrong PINs are counted across both wallets, and the decoy has no widget, alerts or cloud backup; the
  widget's balance is hidden once a decoy exists, until the user shows it again. It is meant to buy time, not
  to defeat a forensic examination of the phone (see [SECURITY.md](SECURITY.md)).
- **Optional alerts** (off by default): incoming money, and suspicious activity (a transaction the app did not send,
  money gone without one, a new or unlimited permission). Notifications never show amounts, names or addresses; a tap opens
  the screen that does, after unlock.
- **Backup**: a reminder to check that the recovery phrase is still safely written down (a quiz, the phrase is not
  shown), **Settings → Show recovery phrase** after PIN or fingerprint, and an optional end-to-end encrypted backup to the user's own Google Drive, protected by a passphrase.
- **What this app can access**: a screen that lists every permission and why it is needed.

### Arc-native
- **USDC as gas**: no separate gas token; fees are shown in dollars ("< $0.01").
- **Correct USDC decimals**: native balance has 18 decimals, the ERC-20 interface has 6; one tested function
  converts between them.
- **EURC and USYC** next to USDC. The total is in dollars, with the same amount in euros or a local currency below it if
  the user picks one.
- **Testnet / Mainnet switch** in Settings. On mainnet, history, permission lists and token checks need a build with a
  Gallium server (see below), because the mainnet explorer's API cannot be used by apps directly.
- **Material You**: dynamic color, System / Light / Dark / Black themes and accent colors, and a balance widget.
- **Simple mode**: bigger Send / Receive buttons and a single balance number; all safety checks stay on.
- **Glossary**: plain-language explanations of every term, linked from the screens where the term appears.
- **Navigation**: bottom bar with Home, History and Tools.
- **Multilingual**: 19 languages out of the box (English, Ukrainian, Spanish, Portuguese (BR), German, French, Polish, Russian, Czech, Slovak, Italian, Turkish, Dutch, Indonesian, Vietnamese, Romanian, Arabic with RTL support, Hindi, Japanese), selectable via Android per-app language settings (`Settings → System → Languages → App languages`).

## Security model

- The recovery phrase is encrypted (AES-256-GCM) with a random wallet key. That key is stored in two slots:
  a 6-digit PIN (a [duress-vault](https://github.com/dsidxavekko/duress-vault) file: Argon2id, bound to the phone by a
  secret from an Android Keystore key) and optional biometrics (a Keystore key bound to `BIOMETRIC_STRONG`, invalidated by new fingerprints). StrongBox is used
  when available.
- Signing always requires PIN or biometric confirmation. Keys never leave the device; the phrase leaves it only in the
  optional Google Drive backup, encrypted under a passphrase. Neither is ever logged or put in crash reports.
- Screens that show the phrase use `FLAG_SECURE`; Android backups are disabled, so nothing goes to the cloud on its own.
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
| `core:chain` | Arc JSON-RPC client, Arcscan (Blockscout) API, assets and amount conversion, transaction preview, token check, swap quoting, bill splitting |
| `core:data` | Encrypted seed vault, settings, contacts, history cache, exchange rates, encrypted cloud backup, wallet watcher |
| `core:ui`, `core:scan`, `core:nfc` | Theme and shared components; QR scanner; NFC tag for "Tap phones together" |
| `core:fuzz-testing`, `core:screenshot-testing` | Test helpers: deterministic fuzzing; Roborazzi screenshot capture |
| `feature:*` | Onboarding, lock, home, send, receive, swap, split, history, contacts, permissions, tokens, tutorial, backup, access, glossary, settings |

By default the wallet talks only to the Arc RPC (`rpc.testnet.arc.io`, or `rpc.mainnet.arc.io` on mainnet; if Circle's
node can't be reached it falls back to public nodes of Blockdaemon and QuickNode), the block explorer API and the
central bank exchange rate API (Frankfurter); Google is contacted only if the user makes or restores a Drive
backup. There is no analytics and no crash reporting.

### Optional server: "Check this address"

A build can be pointed at a Gallium server (a separate private project, not part of this repository) with `gallium.server` in
`~/.gradle/gradle.properties` or the `GALLIUM_SERVER` environment variable. With a server configured, the recipient
step of Send shows a **Check this address** button. Tapping it asks the server about the typed address and shows a green,
yellow or red card with one or two plain sentences.

- **Opt-in per use.** Nothing is sent until the button is tapped. Without a configured server the button does not exist.
- **What is sent:** the recipient's address and the chain ID. No recovery phrase, no keys, no own address.
- **The explorer window is different.** In a build with a server, everything read from the block explorer goes through it,
  on Testnet and Mainnet alike, so the server sees the wallet's own address on those requests (no logging of them), and a
  note recipient's address after "Add a note".
- **Other server features**, each on a tap: "Check this app", "Explain this", "Report this address" and "Send feedback";
  plus a version and notice check when the app opens. [PRIVACY.md](PRIVACY.md) says what each one sends.
- **Advisory only.** The check never blocks a payment, and "green" is not a promise of safety. The card says so.
- **The answer is untrusted text.** An unknown colour is treated as an error (never as green), and the sentence is
  cleaned like any text written by someone else; a sentence with a link is dropped and replaced by the app's own words.
- **What the server keeps:** checked addresses with their status, reports and feedback, with day-precision dates and no IP
  address or client identifier. See the server project's documentation for the full privacy notes.
- **Transport:** release builds accept HTTPS only. Debug builds also allow cleartext to `10.0.2.2` (the emulator's
  alias for the developer's machine); a self-check test makes sure this exception exists nowhere else.

The client lives in `core:chain` (`AddressRiskApi`, `ServerAddressRiskApi`, `GalliumServer`) and in `feature:send`
(`ServerCheck` state in `SendViewModel`, the card in `SendScreen`).

## Building

Requirements: JDK 21, Android SDK (compileSdk 37.1). Trust Wallet Core is published only on GitHub Packages,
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

A signed release build runs the [publisher signature check](gradle/signatures/README.md) by itself
(`./gradlew -p gradle/signatures verifySignatures`), and CI runs it before the Android build. It also refuses a key other
than the one the published APKs are signed with: a fork has to change `releaseCertificateSha256` in `app/build.gradle.kts`.

Release signing reads `gallium.keystore`, `gallium.keystore.password`, `gallium.key.alias` and
`gallium.key.password` from `~/.gradle/gradle.properties`.

### What CI checks

Every pull request runs lint, unit and screenshot tests, compiles the instrumented tests and builds an unsigned release
with R8. It also checks the publisher signatures of key dependencies and the build attestation of the bundled
[duress-vault](https://github.com/dsidxavekko/duress-vault) AAR. A separate workflow asks [OSV](https://osv.dev) about known
vulnerabilities every day and on pull requests that change dependencies. The instrumented tests need a device and are run
by hand (see [SECURITY.md](SECURITY.md)).

## Roadmap

- **v1 (remaining):** external security audit (scope and reporting in [SECURITY.md](SECURITY.md)).
- **v2, done:** USDC ↔ EURC swap, payment notes, scheduled transfers, bill splitting, notifications, encrypted Google
  Drive backup, home-screen widget, simple mode, glossary, 19 languages, fuzz tests and a security self-check.
- **On hold:** card on-ramp, smart-account protections (delays, limits, allowlists), one-time addresses, private
  transfers (waiting for Arc's privacy features), a passkey slot for the backup (needs a domain), deposits from other
  chains via CCTP.

## License

[GPL-3.0](LICENSE)
