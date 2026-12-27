# Signed AndMX releases

The GitHub release uses Android package `com.andmx`, ABI `arm64-v8a`, and target SDK 34. Append a version and an increasing Android version code to [release/versions.properties](../release/versions.properties) for each new candidate. The last entry drives Gradle and the preceding entry selects the upgrade tag. Keep published entries unchanged. Build arguments must match the last entry. The Git tag is `v<versionName>`, with `<major>.<minor>.<patch>` for stable builds and `<major>.<minor>.<patch>-preview.<number>` for previews. The ARM64 APK includes Android Linux Runtime and the Alpine base system.

The signed APK is named `andmx.<versionName>.APK`, for example `andmx.1.0.0.APK`. Users with an older updater that expects a fixed filename install the first release with this naming scheme manually.

## Optional differential updates

Set $ANDMX_BASE_APK to the absolute path of the previous signed APK before running the build command below. The script verifies both signers and compares compressed APK entries. When the patch saves more than 10%, it includes the patch metadata in the manifest and its digest in SHA256SUMS. Attach the resulting .amx file to the same release as the full APK. Use a fresh output directory per build.

The client checks the installed APK digest and available space before downloading the patch. It rebuilds the exact signed APK, verifies both hashes and checks package identity, version and signer. Older clients continue to use the complete APK. If the base differs or reconstruction fails, the client downloads the complete APK. Cancellation stops the operation.

## Source and asset clearance

- The historical source tags v3.17.2 and v3.18.2 listed in [third-party notices](../THIRD_PARTY.md) both contain Apache-2.0 license blob `550d8df4cfc74878663a511caa97852f15fd9592`. The v3.17.2 model rule catalog is documented in AndMX commit `3993973`. Map any reused code and assets to the applicable versions and retain required attribution and modification notices.
- Confirm the source and license of the bundled Mermaid build, earlier UI assets and branding, native artifacts and plugin content. Reconcile the actual transitive dependency graph with the [third-party inventory](../THIRD_PARTY.md). Include corresponding sources and notices for the bundled QEMU and Alpine components.
- Record the maintainer’s source and asset clearance against a commit, then add the agreed Apache-2.0 project license and applicable notices. Each third-party license applies to its covered material. AndMX’s own licensing and use of other assets require their respective authorization.

## Build and verify locally

Add the same version entry to both localized changelogs under `app/src/main/assets/product` and to `CHANGELOG.md`. Build from a clean checkout of the selected commit on `main` after its CI passes. Use the chosen version name and code for both the APK and the release manifest.

Use the standard Android development prerequisites, Python 3.9 or newer, and Android SDK Build-Tools 36.0.0 for alignment verification. Prepare the runtime build dependencies listed in the README. Keep the signing keystore outside the worktree. Obtain the expected production certificate’s SHA-256 fingerprint from the maintainer by an independent channel.

```bash
python3 -B tools/verify_release.py
IFS='=' read -r VERSION_NAME VERSION_CODE < <(tail -n 1 release/versions.properties)
tools/preview-release.sh "$VERSION_NAME" "$VERSION_CODE" /absolute/path/to/keystore.p12 \
  /absolute/path/to/preview-output "$CERTIFICATE_SHA256"
```

`apksigner` prompts for the keystore password. The script aligns the APK before signing and verifies the APK’s signature, identity, version, ABI and native ELF segment alignment. It writes the APK, checksums, release manifest, certificate details, changelog and third-party notice archive to the output directory. Use a dedicated disposable key for local rehearsal and keep those artifacts out of the public release.

Verify a fresh install and an in-place update on an ARM64 Android 15 (4 KB) emulator, an ARM64 Android 16 (16 KB) emulator, and a physical ARM64 device. For the upgrade rehearsal, sign both APKs with the same test key and increment both version identifiers. Reopen the app to check that Android retains the data and AndMX shows the new version notes once. For a public release, verify the manifest records the approved commit and a clean working tree. Verify that a tampered download and a different signing certificate are rejected before installation. Preserve any existing developer installation and data by using a separate emulator or test profile for the signing exercise.

Run the [device profiles](quality.md) to verify real Room data across Debug upgrades. For the signed pair, use an empty ARM64 test device for each run. The following command checks the candidate, the previous version and the signer before installing anything. It launches both APKs, uses an in-place install and checks the first install timestamp and process.

```bash
python3 -B tools/verify_release.py --signed --apk "$APK" --certificate "$CERTIFICATE_SHA256" \
  --build-tools "$ANDROID_HOME/build-tools/36.0.0" --upgrade-from "$PREVIOUS_APK" --serial "$SERIAL"
```

## Publish after qualification

1. Confirm the production-signed APK passed device verification and the release manifest records the selected commit, version, and signing certificate. Check that the chosen tag is available on GitHub.
2. Create an annotated tag for that exact commit and push it to GitHub. Confirm the remote tag resolves to the same commit recorded in the release manifest.
3. Run `python3 -B tools/verify_release.py --signed --apk "$APK" --build-tools "$ANDROID_HOME/build-tools/36.0.0" --tag "v$VERSION_NAME"`. This checks the local tag against HEAD, the clean build and checkout, and the public signing fingerprint recorded from v1.0.0 in `release/certificate.sha256`. Keep the release output outside the checkout.
4. Prepare a GitHub Release draft using the existing tag and matching changelog. Mark it as a prerelease when publishing to the preview channel. Upload `andmx.<versionName>.APK`, `release-manifest.json`, `SHA256SUMS`, `apk-certificates.txt`, and the license and notice files in `NOTICES.zip`. Verify the draft's uploaded APK against the recorded SHA-256 and certificate before publishing.
5. After publication, download the public APK and confirm it still matches the verified digest and signing certificate. Keep the same Android release signing key for subsequent compatible upgrades.

This workflow follows WebToApp's version consistency checks and its use of an annotated tag tied to a separate GitHub Release. WebToApp attaches checksums with Actions after publication. AndMX includes its APK checksum in the draft and rechecks the public download because the app updater consumes `release-manifest.json`. [WebToApp version checklist](https://github.com/shiaho777/web-to-app/blob/main/AGENTS.md#13-bump-the-release-version) · [Example release](https://github.com/shiaho777/web-to-app/releases/tag/v2.9.0) · [Checksum workflow](https://github.com/shiaho777/web-to-app/blob/main/.github/workflows/release-checksums.yml)

On the first run, choose whether AndMX should check GitHub after onboarding. **Settings → About and updates → App updates** allows manual checking, skipping a version and downloading a signed update. AndMX verifies the APK before opening Android’s installer. GitHub Releases also provides the APK for manual verification and sideloading.

[Android app signing](https://developer.android.com/studio/publish/app-signing) · [Android 16 KB verification](https://developer.android.com/guide/practices/page-sizes) · [GitHub Releases API](https://docs.github.com/en/rest/releases/releases)
