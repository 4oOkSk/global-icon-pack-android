# Fork maintenance

This fork adds notification icon replacement and Android 17 compatibility to Global Icon Pack.

## Functional and runtime boundaries

- **Notification icons** require a compatible System UI. Enable **Notification icons** in General and select **System UI** in the LSPosed scope. Restart System UI after changing the icon pack, switching modes, editing variants, or toggling this setting.
  - Android 9+ (API 28+): replace status-bar small icons. Android 9–10 leave standard notification header icons unchanged.
  - Android 11+ (API 30+): also replace standard notification header small icons in full color. If the source is still starting or `bindSmallIcon` runs on the main thread, the first header may show the original icon until the next notification update.
  - Android 17+ (API 37+): also replace notification row app icons.
  - Conversation avatars, system status symbols, large icons, custom layouts and notification payloads retain their original behavior. Missing mappings and load failures fall back to the original icon.
- On **Android 17**, icon resource markers apply in client processes, and the system server handles permission hooks. Notification icon loading defers lookups from the System UI main thread and Binder callbacks. Hook failures fall back to native results.

## Builds and checks

Use JDK 21, Android SDK platform 37, and the checked-in Gradle wrapper.

Both release workflows run only on manual dispatch. They use the same [signing action](../.github/actions/build-signed-release/action.yml), which checks the merger script, runs unit tests and Lint before signing, verifies the APK and removes temporary signing files. Use **Release No Publish CI** to build an artifact without publishing a release.

```sh
./gradlew :app:assembleDebugApp :app:testDebugUnitTest :app:lintDebugApp
./gradlew :app:assembleRelease
```

- `debugApp` is debug-signed and uses application ID `com.richardluo.globalIconPack.fork`, so it can coexist with upstream. Enable one module per target process during testing. Release uses the upstream application ID. For a signed release, set `storeFile`, `storePassword`, `keyAlias`, and `keyPassword` in the ignored `keystore.properties` file. Release CI requires `KEYSTORE` (base64), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`. An in-place update requires the same signing certificate. Back up settings before switching certificates.
- Fork versioning (`forkRevision`, optional `forkVersionCode`) is computed in [`app/build.gradle.kts`](../app/build.gradle.kts) from [`version.properties`](../version.properties); without fork properties, upstream versioning applies. Keep `versionCode` monotonically increasing over all published builds and preserve the signing certificate for in-place updates.
- Verify boot stability and notification behavior on a real Android 17 device with compatible LSPosed. Collect logs from System UI, the launcher, and `system_server` while checking notification posting, updates and removal, missing mappings, conversation avatars, headers, AOD, light and dark themes, and provider-mode process death. If System UI or the launcher enters a restart loop, disable the affected scope in LSPosed and collect crash or ANR logs before re-enabling it.
