# Android PIN vault preview

This draft uses the experimental v2 changes from
[duress-vault 5c26c5e](https://github.com/dsidxavekko/duress-vault/commit/5c26c5eb438699a30ecfd95ff6301135934a6834)
on top of the 0.1.0-alpha.8 implementation. The published alpha.8 AAR only supports v1.
The preview was built locally, has no release attestation and has not been independently audited.
Replace it with a verified release before distribution. The v2 upgrade is one-way.
Test with disposable wallets. Earlier app versions cannot read upgraded files.

Build from the linked revision with the Android SDK, NDK 30.0.16248370, JDK 21 and cargo-ndk.

```sh
scripts/build-android.sh
cd android
./gradlew :duress:bundleReleaseAar
```

The input is `android/duress/build/outputs/aar/duress-release.aar` in the library checkout.
Check the native libraries and bindings against the reviewed source. Pin the copied archive
with `shasum -a 256` from this directory. Run `:core:data:verifyLocalLibraries` in the wallet.

See the [Gallium verification record](verification.md) for migration behavior, test results and rerun instructions.
