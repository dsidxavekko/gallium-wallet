# Security

Gallium Wallet holds people's money, so this page says plainly what is protected, how, and what has **not** been
reviewed yet.

> **Gallium has not had an independent security audit.** An external audit is planned and waiting for funding.
> Until then, use small amounts, especially on Arc Mainnet.

## Reporting a vulnerability

Please do **not** open a public issue for a security problem. Use GitHub's private reporting instead:
**Security tab → Report a vulnerability**. Include what you found, how to reproduce it and what it could do.
Never send a real recovery phrase or private key, even to prove a point: a throwaway wallet is enough.

## What is protected and how

| Asset | Protection |
|---|---|
| Recovery phrase | Encrypted at rest with AES-256-GCM under a random wallet key. Never logged, never in crash reports. It leaves the device only if the user makes the optional Google Drive backup, and then only encrypted under their backup password. Screens that show it use `FLAG_SECURE`. Android backups are disabled. |
| Wallet key | Stored in two slots: a 6-digit PIN and optional biometrics. The PIN slot lives in one [duress-vault](https://github.com/dsidxavekko/duress-vault) file: four equal slots, Argon2id, and a device secret (an HMAC by an Android Keystore key, StrongBox when available), so a copy of the file cannot be attacked on another machine. Wallets from 0.8.x move into it on the first PIN unlock. The biometric slot is a Keystore key bound to `BIOMETRIC_STRONG`, invalidated by new fingerprints (StrongBox when the phone has it). |
| Signing | Only after PIN or biometric confirmation, and only after a plain-language preview of the transaction. |
| Amounts | `BigInteger` / `BigDecimal` only. USDC has 18 decimals natively and 6 as ERC-20; one function converts between them. |
| Addresses | EIP-55 checksum check; a bad checksum blocks sending. Look-alike (address poisoning) warning before sending. |
| Network | The node's `eth_chainId` is checked before the first request; a mismatch is an error. |
| Decoy wallet (optional) | A second, separate wallet with its own phrase, address and PIN, opened by typing its PIN on the lock screen. Its PIN, phrase and address live in a slot of the same vault file, which has the same size with or without a decoy; every unlock takes the same time for the real, decoy and a wrong PIN. The decoy's other files (contacts, history, notes, per-wallet settings) are named and encrypted with keys from its vault session, so they cannot be tied to it without its PIN. One wrong-PIN counter is shared. Either PIN clears the counter the user sees, but a second count of wrong tries since the real wallet was last unlocked keeps running and forces pauses from 20 on, so knowing one PIN does not buy unlimited guesses at the other. Opening the decoy removes the notifications the app had posted; creating a decoy hides the widget's balance until the user shows it again (for a decoy made by an older version, this happens once after the update; the mark that it was done is written on every install, with or without a decoy). The decoy cannot change its own PIN (only the real PIN can). Fingerprint unlock is off while a decoy exists. In the decoy the setting itself, the widget, alerts, Google Drive backup and scheduled sends are off (the widget always belongs to the real wallet). A payment link opens in whichever wallet the PIN unlocks, the decoy included. The decoy is never part of the Drive backup. |
| Other local data | Contacts, history cache, payment notes, split bills and scheduled transfers are encrypted (AES-256-GCM) with Android Keystore keys of their own (the decoy's with keys from its vault session). Unlike the PIN and biometric slots, these keys are not bound to the PIN or to an unlocked device (they are needed by background work), so they protect the files from being copied off the phone, not from someone who controls the unlocked phone itself. None of them holds the phrase or a key that can move money. |
| Moving to a new phone | Android backups and device-to-device transfer are both switched off (`allowBackup=false`, `data_extraction_rules.xml`), so the encrypted wallet never leaves the phone that way. A wallet moves to a new phone only with its recovery phrase or the optional Google Drive backup; contacts, notes and history stay behind. |
| Payment notes | A note is encrypted for the recipient with ECDH on secp256k1 (BouncyCastle, as Android has no such curve), HKDF-SHA256 and AES-256-GCM, with a fresh ephemeral key for every note; the text is padded to a multiple of 64 bytes, so its exact length is not visible. The recipient's key is looked up only after the user taps to add a note, and is never taken on trust: it is recovered from the signature of one of their own transactions (up to 20 recent ones are tried) and used only if its address matches the recipient's. The text a sender wrote is kept only in an encrypted file on their phone (it cannot be read back from the chain). A received note is shown only after PIN or fingerprint, and text with links or hidden characters is not shown. "Receive notes" signs one empty payment to the wallet itself after the usual PIN or fingerprint approval; nothing else is sent. A note does not prove who wrote it: it carries no signature of its author, and its encrypted bytes can be copied into another payment. |
| Optional address check | Only if the build has a server configured, and only when the user taps "Check this address". Sends the recipient's address and the chain ID, never a phrase, keys or the wallet's own address. The answer is advisory, cannot block or approve a payment, and its text is treated as untrusted. Release builds accept HTTPS only. |
| Optional explorer window | In a build with a server, everything read from the block explorer goes through it, on Testnet and Mainnet alike: history, permissions, token checks, junk tokens, look-alike warnings, background alerts and payment notes (it holds the explorer key; the app holds none). The server therefore sees the wallet's own address, the tokens checked and a note recipient's address on those requests, never a phrase or keys. Without a server the testnet uses the public explorer and mainnet has no history. See [PRIVACY.md](PRIVACY.md). |
| Optional Google Drive backup | Only when the user taps "Back up to Google Drive". The phrase is encrypted on the phone (AES-256-GCM) under a random backup key, which is wrapped by a passphrase (at least 12 characters, PBKDF2-HMAC-SHA256, 600k iterations). The file goes to the app's hidden Drive folder; a backup counts as saved only after it is read back and opened. Google sees an opaque file, never the phrase or the passphrase. The Google token is kept in memory only. |
| Other optional server requests | Also only with a server configured. "Check this app" sends the permission holder's address and the chain ID; "Explain this" a transaction hash and the chain ID; "Report this address" the address, the chain ID and one of three reasons; "Send feedback" the typed text and the app version (text that looks like a phrase or private key is refused); the version and notice check only the network. None of them can change what is signed. |

Icon shortcuts and notification taps only name a screen from a fixed list, and it opens after the PIN or fingerprint. Taps on
the widget and on notifications belong to the real wallet and are dropped when the decoy is opened; icon shortcuts, like
payment links, open in whichever wallet the PIN unlocks, so the decoy does not stand out. Shared receipts are served from
memory by a provider that is not exported, to the one app picked in the share sheet.

## Audit scope

The parts that matter most, smallest and most critical first. Paths are relative to the repository root;
the Kotlin sources are under `src/main/java/app/gallium/wallet/`. The files named below come to about 5,800 lines of
Kotlin, out of about 33,000 lines of app code (the rest is UI, networking and storage of non-secret data).

### Threat model

| Attacker | Can | Must not be able to |
|---|---|---|
| Finds or steals the locked phone | Hold the phone, try PINs, copy app files with root or forensic tools | Read the phrase or sign anything; guess the PIN faster than the attempt limits allow; open the vault file on another machine |
| Forces the user to unlock (coercion) | Watch the user, demand a PIN, look through the app | Tell from the app (screens, timing, errors, settings) that a decoy wallet exists or that the PIN typed was the decoy's |
| Another app on the same phone (no root) | Send intents and links, read the clipboard, draw over apps, take screenshots | Reach a screen other than through the launcher activity; read the phrase from the clipboard or screen; make the app sign without the user's PIN or fingerprint |
| Hostile QR code, payment link or NFC reader | Feed any bytes to the parsers | Crash the app, sign anything, or show a recipient, token or amount other than the one that will be signed |
| Hostile or broken RPC node, explorer or the helper server | Answer anything, refuse, be slow | Change what is signed, make the app send to another address, crash it, or learn the phrase or keys |
| Look-alike address or fake token sent to the wallet | Appear in history and token lists | Be mistaken for a known contact or for Circle's USDC/EURC/USYC without a warning |

### Files

| Area | Files | What to check |
|---|---|---|
| Key derivation and signing | `core/crypto/**` (about 800 lines): `TrustWalletCoreHdWalletFactory`, `TrustWalletCoreSigner`, `TransactionSigner`, `Eip55`, `Keccak256`, `SeedPhrase` | BIP-39 (12 / 24 words, no passphrase), path `m/44'/60'/0'/0/0`, EIP-1559 signing, that the phrase belongs to the expected address, phrase handling in memory |
| Payment notes | `core/crypto/**`: `NoteCipher`, `SenderKey`, `Secp256k1`, `NoteReader`; `core/chain/**`: `NoteRecipients` | The note format (`GN` 0x01, ephemeral key, nonce, AES-256-GCM, padding), the ECDH and HKDF construction, public-key recovery from a signed transaction and the check that the key matches the address, and that a malformed or hostile note or transaction never crashes or leaks anything |
| Key storage and unlock | `core/data/**`: `KeystoreSeedVault`, `ProfiledSeedVault`, `DeviceSecret`, `PinAttemptTracker`, `WalletProfile`, `PinKdf`, `PinAttemptPolicy`, `AppLock`, `SeedVault` | Slot format, Keystore key parameters, PIN brute-force limits (5 tries, then pauses from 30 s to 1 h, one counter for both wallets plus a second count, from 20 wrong tries, that only a real unlock resets), biometric invalidation, auto-lock after 1 minute in the background, that the decoy wallet cannot be told apart through timing, errors or files that the real wallet would not show, and that no data of one wallet can be read while the other is open |
| Approval and sending | `core/data/**`: `SigningApproval`, `TransactionSender` | Nothing is signed without a fresh PIN or biometric check; PIN buffers are wiped |
| Amounts and fees | `core/chain/**`: `Usdc`, `TokenAmount`, `Abi` (with `Erc20`), `Fees`, `TransactionPlanner` | 18 ↔ 6 decimal conversion and its rounding, uint256 bounds, fee estimation and the maximum sendable amount |
| What the user is shown | `core/chain/**`: `TransactionSimulator` (call decoder, dry run), `TransactionPreviewer`, `TokenCheck`, `LookAlike` | The preview matches what is signed; look-alike and fake-token detection cannot be bypassed trivially |
| Decoy wallet data | `core/data/**`: `SlotSettings`, `ProfileDataStores`, `DecoyWallet`, `WalletProfile` | The decoy's settings stay inside its vault slot; its other files cannot be tied to it without its PIN; removing a decoy leaves nothing behind |
| Google Drive backup | `core/data/**`: `BackupCipher`, `CloudBackup`, `CloudBackupStore` | The `GWB` format (header as AAD, typed slots, padding), PBKDF2 parameters and their upper bound when reading, that a backup counts as saved only after it is read back, and that a tampered file is refused |
| Untrusted input | `core/scan/**`: `PaymentQr`, `PaymentLink`; `core/nfc/**`: `Type4Tag`, `NdefUri`; `core/chain/**`: `ArcRpc`, `JsonRpcClient` | Crafted QR codes and `ethereum:` links (huge amounts, wrong chain, look-alike tokens) must never crash the app or sign anything; a link only fills in the Send screen; the NFC tag only answers reads while the Receive step is open; RPC failover never uses a node of another chain |

### Out of scope

- The UI modules (`feature:*`) except where they decide what is signed (they only call the code above).
- The helper server ([PRIVACY.md](PRIVACY.md)): it is optional, holds no keys and is a separate code base.
- Trust Wallet Core and duress-vault internals (below); their integration and the parameters Gallium passes are in scope.
- Android itself, the Keystore implementation of a given phone, and rooted or compromised phones beyond the table above.

Third party: [Trust Wallet Core](https://github.com/trustwallet/wallet-core) (native library for BIP-39, derivation and
signing). It is wrapped in `core:crypto` and is part of the trust base; its own audit status is Trust Wallet's.
[duress-vault](https://github.com/dsidxavekko/duress-vault) 0.1.0-alpha.10 (the PIN vault, a native library called
through JNA; the release AAR is pinned by SHA-256, and CI verifies its build attestation against the release tag) is part of the trust base too.
It is an alpha and has not been audited.

## How to check the tests yourself

```sh
./gradlew testDebugUnitTest          # JVM tests: EIP-55, Keccak-256, amounts, parsers, previews
./gradlew :core:crypto:connectedDebugAndroidTest :core:data:connectedDebugAndroidTest
                                     # on a device or emulator: official BIP-39 vectors, signatures
                                     # byte for byte against ethers.js v6, Keystore behaviour
```

The Wallet Core vectors need a device because the native library does not load on a plain JVM.

Two kinds of automatic checks run on every change (they are part of `testDebugUnitTest`):

- **Fuzz tests** (`**/fuzz/*FuzzTest.kt`, helper in `core/fuzz-testing`) feed random and broken data to everything that
  reads input nobody on the phone controls: QR codes and payment links, call data in the transaction preview, contract
  bytecode, answers of the RPC node and the explorer, typed amounts, addresses and the stored files. Seeds are fixed, so
  a failure reproduces; `FUZZ_ITERATIONS=200000 ./gradlew testDebugUnitTest --rerun-tasks` runs them much longer.
- **A security self-check** (`app/src/test/.../selfcheck/SecuritySelfCheckTest.kt`) reads the sources and fails the build
  if a promise made above is broken: no logging, no `Float` / `Double` in money code, the recovery phrase only handled in
  the modules that need it, `FLAG_SECURE` on the phrase and PIN screens, only the launcher activity reachable from other
  apps (besides the NFC tag service, which only the system can bind, and reviewed library components behind system
  permissions), a short list of permissions, no cleartext URLs, no credentials, no analytics or ad libraries, and every
  dependency reviewed by name. It is a safety net, not a substitute for the audit.

A GitHub workflow (`.github/workflows/osv.yml`) also asks [OSV](https://osv.dev) about every library the release ships and
fails when one has a known vulnerability. It runs every day and on pull requests that change dependencies.

The supply chain is checked too:

- every dependency is pinned by SHA-256, and key ones must also carry their publisher's PGP signature
  ([gradle/signatures](gradle/signatures/README.md)); CI and every signed release build run that check. Trust Wallet Core
  has no signature to check, only the SHA-256;
- a signed release is refused if it comes from a dirty tree, uses a non-https server, or is signed with another
  certificate than the published APKs (`checkReleaseBuild` in `app/build.gradle.kts`).

## Known limitations

- **No independent audit yet** (see above).
- **The PIN has 6 digits.** The vault uses Argon2id and a secret bound to the phone's Keystore, and wrong tries are rate
  limited, but a 6-digit PIN is weaker than a long passphrase if an attacker can copy the app's files.
- **Without a server, Arc Mainnet has no history, permission list or look-alike data from past transfers.** The
  mainnet explorer's API sits behind a bot check that apps cannot pass, so a build without a server switches those
  features off there, and look-alike address warnings on mainnet only compare against contacts and the wallet's own
  address. Builds with a server (such as the published releases) read the explorer through it.
- **A server, when configured, learns addresses and what the user sends it.** The explorer window reveals the wallet's
  own address on every history, permission, token and background-alert request, on both networks. On a tap, the server
  also gets the recipient (address check, payment note), a permission holder's address, a transaction hash, a reported
  address with its reason, or feedback text; the table above lists them. All of it is off in a build without a server.
  The server keeps checked addresses and their status, reports and feedback (day-precision dates, no IP or client
  identifier), and is outside this repository's audit scope. A "green" result is not a safety guarantee; a malicious or
  compromised server could only give wrong advice, never move funds or change what is signed.
- **The decoy wallet is a deterrent, not a vault.** It helps against someone who forces the user to unlock the app and
  does not know it exists. It is not built to survive an examination of the phone with root or forensic tools: the
  vault file does not show whether a decoy exists, but once the decoy has been used its encrypted files (with random
  names) are on the phone. Inside the decoy, "Change PIN" always fails, because only the real PIN can change PINs.
  A decoy made by 0.8.x cannot be moved into the vault (that would need both PINs): it is deleted on the first unlock
  after the update and has to be set up again; its money stays on its address. Once a decoy exists the fingerprint prompt no longer appears on the lock screen, which someone who knows the user's
  habits may notice. A decoy is only believable with a small real balance on its own address. Money on it is
  recoverable only with its recovery phrase, which is shown once when it is created.
- **The permissions screen lists ERC-20 approvals only.** NFT approvals and the sub-permissions an app holds inside
  Permit2 are not listed (an approval given to Permit2 itself is). If a token that isn't Circle's fails to say how much
  is approved, the screen warns that the list may be incomplete only when the wallet itself signed the approval; one given
  through a signed permit is then missed without a warning.
- **One recovery phrase gives one address** in v1 (not counting the optional decoy wallet, which has its own).
- **Android only.** The app is not distributed through F-Droid because Trust Wallet Core ships prebuilt native binaries.
