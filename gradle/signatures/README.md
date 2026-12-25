# Publisher signatures

Run `./gradlew -p gradle/signatures verifySignatures` from the repository root.
This standalone Gradle build runs before CI loads the Android plugins. The main
build continues to require SHA-256 pins, including for unsigned dependencies.
A signed release build runs this check too; debug and unsigned builds do not.

The standalone build requires a trusted OpenPGP signature with no checksum fallback.
It also compares the signed bytes to the main build's SHA-256 pin. It checks the
Bouncy Castle provider, JNA, OkHttp Android, Kotlin standard library and Gradle plugin,
Android Gradle Plugin, AndroidX Biometric, Compose BOM and Compose UI Android.
It uses the version catalog and reads the UI version from the signed BOM.
The Kotlin plugin classifier tracks the variant pinned in the main build.

Trust Wallet Core 4.8.7 has no AAR signature at its GitHub Packages URL.
Its SHA-256 remains pinned. The local duress-vault AAR is checked separately
by `:core:data:verifyLocalLibraries` and, in CI, against its build attestation. Neither is covered by this PGP check.

## Reviewing updates

Review checksum changes independently. A missing signature, unexpected signer,
ambiguous artifact or hash mismatch must stop the update. Check a new fingerprint
against an independent source before changing the group-specific trust entries.
Keep key servers disabled. Include only public certificates in the keyring.
Check key expiry and revocation when updating the pinned keys.

- [Bouncy Castle Maven key](https://downloads.bouncycastle.org/java/bc_maven_public_key.asc)
- [Google public keys](https://dl.google.com/linux/linux_signing_key.pub) — the Google Maven signing subkey is pinned.
- [OkHttp signing key](https://lysine.dev/okhttp/security/security/#verifying-artifacts)
- Kotlin and JNA fingerprints were cross-checked against
  [Gradle's trust entries](https://github.com/gradle/gradle/blob/5bfd22c92060ea022c0b12e64d4f42c1ae0fbb2e/gradle/verification-metadata.xml).
  Public certificates for these and OkHttp came from keyserver.ubuntu.com.

To test rejection, work on a temporary copy of the gradle directory. Change one
digit of the Bouncy Castle fingerprint in the standalone verification metadata.
The task must fail dependency verification. Restore the fingerprint, change one
digit of the provider JAR's SHA-256 in the main metadata and expect a hash mismatch.
