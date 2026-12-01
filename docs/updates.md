# App updates

Required update dialog in [light mode](screenshots/required-update-light.png) and [dark mode](screenshots/required-update-dark.png).

Release builds check for updates when opening the app or returning to the foreground, and when requested from Settings. Once Kinjar finds a newer compatible release, it requires installation to continue. The dialog appears after unlocking and stays required across restarts, including offline. Installing the update clears the requirement, as does a successful check that finds no newer compatible release. If Kinjar has never found a required update, an offline check leaves the budget accessible. Debug builds do not offer release updates.

Tap Download update, then Install update. Android may ask for permission to install apps from Kinjar and requires installation approval. Denying permission or cancelling installation returns to the required update dialog so the user can retry. Updates use the same application ID and signing key and preserve local data.

Release builds wait for a successful version check before starting Firestore listeners. Each manual, listener-triggered or background sync checks again before exchanging family data. Background cleanup also checks before its first batch. If release metadata is unavailable or a newer release requires a newer Android version, sync stays paused. Pending local changes remain queued. Reopen the app or check for updates in Settings to retry.

For incompatible Firebase rule changes, roll out this client behavior before switching rules. Older installations without this check and sync operations already in flight still rely on server-side compatibility.

## Release source

The public GitHub release is the update source. Manual downloads use `kinjar-<version>.apk`, for example `kinjar-0.4.1.apk`. Releases also contain an identical `kinjar-release.apk` and `update.json` for existing in-app updaters. Keep the compatibility filename in metadata: installed versions 0.3.11 and 0.4.0 reject other APK URLs. The release workflow creates metadata from the verified signed APK, including its version code, version name, minimum Android version, size and SHA-256 hash. Publish all assets together before exposing a release as latest. Increment both version code and version name for each release.

The app accepts only its configured repository's release URLs, bounds metadata and APK sizes, validates downloads, and checks the APK package, version and signing certificates before handing it to Android. Android performs final installation and signature verification. Checksums detect mismatched downloads; they are not a substitute for the signing key. Signing-key rotation needs a separately designed compatibility change.

No GitHub access token is packaged in the app. A private repository or a release without metadata cannot serve anonymous update checks. The first updater-enabled release must be installed manually on both phones; older versions cannot acquire this feature by themselves.

## Acceptance before rollout

Version 0.4.1 includes **Settings > Check app verification** for diagnosing App Check without USB. After updating, run it on each phone and report the displayed code, version and check time. `VERIFIED` means Firebase issued a fresh App Check token; it does not mean enforcement is enabled or that family permissions have been tested. Other codes contain no token or account information. Wait at least one minute before retrying. See [key restrictions and verification](firebase-key-restrictions.md).

Version 0.4.2 fixes the missing numeric Firebase project number needed by Play Integrity and adds **Verification details** to the result. Share that panel if verification still fails. Live enforcement and API-key restrictions are not changed by installing the update.

1. Build a signed release with the retained key and verify its certificate using the existing release verifier.
2. On a spare installation, install an older signed version containing the updater. Publish or provide the next complete release through the configured public release source.
3. Verify automatic and manual checks, download progress, cancellation and retry. Confirm Back and tapping outside cannot dismiss a required update. Restart offline and check that the known update still blocks access. With no known update, verify that the budget opens offline.
4. Deny installation permission, retry, grant it, return through app lock and install explicitly. Cancelling the Android installer must remain retryable. Check rotation and app restart during download and permission handling.
5. Verify refusal of truncated/corrupted downloads, mismatched package/version and wrong signing certificates. Confirm same/older versions are not offered.
6. Complete an in-place update and confirm version, settings, local data and family synchronization remain intact. Repeat on both physical phones. App Check acceptance is a separate gate before enforcement.

If a release is faulty, publish a corrected build with a higher version code. Do not uninstall or force a downgrade to recover. Existing releases are not rewritten as part of normal rollback.
