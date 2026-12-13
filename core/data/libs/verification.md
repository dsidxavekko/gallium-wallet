# Changing the decoy PIN in Gallium

**Experimental, 13 December 2026. Use disposable wallets only.** A successful upgrade changes the file
permanently. Installing an older app will leave the upgraded wallet unreadable by that app.
The published alpha.8 library only reads v1. Gallium 0.10.0 does not include this preview.

This record covers [Gallium 286faab](https://github.com/dsidxavekko/gallium-wallet/commit/286faabac5993341e4ae66cd3415505fb91e3a48)
in [draft PR #19](https://github.com/dsidxavekko/gallium-wallet/pull/19). The [local Android archive](README.md)
was built from duress-vault 5c26c5e on top of alpha.8. It lacks release attestation.

## Expected behavior

| Starting state | Action | Expected result |
| --- | --- | --- |
| New wallet | Save the wallet | Gallium creates a v2 vault. |
| Existing v1 with a decoy | Unlock with the decoy PIN | The decoy opens. Change PIN stays hidden and the file remains 16,637 bytes. |
| Existing v1 | Unlock with the primary PIN | Gallium attempts the upgrade. On success the file is 16,925 bytes and the decoy can change its own PIN on its next unlock. |
| v2 decoy | Enter the current decoy PIN and choose a new one | The new PIN opens the same decoy after restart. The previous PIN stops working. Settings and primary wallet access survive. |

The primary PIN does not authorize a change from inside the decoy. Both wallets share the failed-attempt
counter. If the upgrade raises a vault error during primary unlock, Gallium allows the authenticated session
to continue and retries on a later primary unlock. This is the intended error path from code inspection.
The successful migration test uses a v1 fixture written by the preview library. It does not exercise a
production upgrade from every earlier app version. The separate migration from 0.8.x is described in
[SECURITY.md](../../../SECURITY.md).

## Verification on 13 December

| Check | Result |
| --- | --- |
| Debug JVM reports | 1,281 passed, 15 skipped, 0 failures or errors. Data, settings and lock tests also reran explicitly. |
| Debug lint | Data and lock clean. Settings had two existing InlinedApi warnings for POST_NOTIFICATIONS. |
| Dependency checks | Gradle signature verification passed for the configured dependencies. The local archive passed its separate SHA-256 check. |
| ProfiledSeedVaultTest | 30/30 passed on an Android 16 arm64 emulator, including migration, PIN rotation and persistence. |
| DuressCheckTest | 15/15 scenario checks passed through the lock screen. The test creates a panic PIN directly in the fixture. The app does not expose that option. |

The emulator used existing debug APKs. The arm64 library matched across the AAR, the app APK and the
data test APK. This confirms binary consistency only. The archive was not independently rebuilt in this run.

- AAR SHA-256 `fd1df299a071c0907898be893a65373b283e2610aa568d660e48a2cf9f62857a`
- arm64 library SHA-256 `5283e589a924cd5f2b7a45bb7c5701364c692f897bf295e1668805bdfb242162`

## Timing

Run `gallium-1797148207` measured from the last digit to the visible result, with 30 samples per outcome.
The screen test observes success and failure in a single Compose snapshot.

| Outcome | Median (ms) |
| --- | ---: |
| Primary | 1147.012 |
| Decoy | 1147.582 |
| Panic | 1147.931 |
| Wrong | 1145.380 |

All six pairwise comparisons stayed below the test threshold of 4.5 in absolute value.
The largest absolute t statistic was 4.156 for panic versus wrong. Primary versus decoy was −0.221.
An earlier run recorded a maximum of 3.97. Part of the repeat run overlapped the storage tests.
These emulator results cannot establish timing equivalence across devices or workloads.

## Repeat the checks

Use JDK 21 and the [project setup](../../../README.md). From the repository root run

```sh
./gradlew -p gradle/signatures verifySignatures --rerun
./gradlew :core:data:verifyLocalLibraries testDebugUnitTest \
  :core:data:lintDebug :feature:settings:lintDebug :feature:lock:lintDebug
./gradlew :core:data:testDebugUnitTest --rerun :feature:settings:testDebugUnitTest --rerun \
  :feature:lock:testDebugUnitTest --rerun :core:data:verifyLocalLibraries --rerun
```

Use a dedicated emulator with an empty, unlocked test profile, no screen lock on that profile and
testnet connectivity. Set ANDROID_SERIAL to that emulator. Install matching debug app, app test and
data test APKs for that profile. Never clear a working wallet to prepare the test.
Check that the foreground user is the intended test user and its state is RUNNING_UNLOCKED.
The first attempt ran before the profile started and failed to create the test storage directory.
Starting and unlocking the profile resolved it.

```sh
adb shell am get-current-user
adb shell dumpsys activity users
```

Once verified, set TEST_USER to that numeric ID. Run the suites sequentially to reduce timing noise.

```sh
adb shell am instrument --user "${TEST_USER:?}" -w \
  -e class app.gallium.wallet.core.data.ProfiledSeedVaultTest \
  app.gallium.wallet.core.data.test/androidx.test.runner.AndroidJUnitRunner
RUN_ID="gallium-$(date +%s)"
adb shell am instrument --user "${TEST_USER:?}" -w -e duressCheckRunId "$RUN_ID" \
  -e class app.gallium.wallet.DuressCheckTest \
  app.gallium.wallet.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s DuressCheck:I | grep 'duress-check-report:' | grep -F "$RUN_ID"
```

Expect 30 storage tests and one UI test to pass. Check both reports for the same run ID
(`pin-scenario` and `unlock-timing`). Discard the temporary profile afterwards.

## Before distribution

Keep the PR in draft pending format review and a verified v2-capable library release.
Replace the preview archive and its checksum, update the dependency reference and verification checks,
then repeat migration, persistence, PIN and timing tests with matching artifacts. Confirm the upgrade
using a disposable wallet created by the previous published app. No release or independent audit was
part of this verification.
