# Nexor Messenger — Android compatibility and device-safety plan

**Status: NOT VERIFIED ON ALL DEVICES.** This is a test plan and current source review, not a compatibility guarantee.
**Target launch market:** Russian Federation.
**Reviewed branch:** compliance/security-audit-readiness.
**Review date:** 2026-12-15.

## 1. Current Android configuration observed in source

- `minSdk = 26`: Android 8.0 is the current minimum. Android 7.x and older cannot install this build.
- `targetSdk = 35`, `compileSdk = 35`.
- Java/Kotlin bytecode target: Java 17.
- Rust JNI build workflow targets `arm64-v8a`, `armeabi-v7a`, and `x86_64`. Verify the produced APK actually packages all three native libraries; a workflow command alone is not proof.
- Camera and microphone are optional device features in the manifest. Text chat must remain usable without either.
- Runtime notification permission is relevant on Android 13+.
- The storage-node foreground service declares the Android 14+ `specialUse` type and a subtype property.
- Gemini Nano / Android AICore is optional in product logic; it is not available on every Android device. The app must keep a usable local-search fallback and must not require AICore to start or send messages.
- Cleartext traffic is disabled in the manifest.

These settings do not prove compatibility with every phone, manufacturer firmware, or Android release.

## 2. Compatibility promise we can responsibly make

The current intended baseline is Android 8.0 (API 26) and newer, subject to the actual CPU architecture, system components, available memory/storage, and successful device testing.

Do not claim support for Android 7.x or older unless the minSdk and every relevant API/library path are deliberately changed and retested.

Do not make the storage-node feature mandatory. Core text messaging must remain usable if:
- foreground services are restricted by the manufacturer;
- the user denies notification permission;
- the device has no camera or microphone;
- Gemini Nano / AICore is unavailable;
- battery saver or background restrictions stop the optional node.

## 3. Device and OS test matrix before public release

Run installation, first launch, account/profile creation, invite acceptance, text send/receive, reconnect, encrypted local-history read/write, file transfer (if enabled), permission denial, process recreation, update, and uninstall/data deletion tests.

| Test group | Required coverage |
|---|---|
| Android versions | API 26 minimum; representative Android 9, 10, 11, 12, 13, 14, 15, 16 and the latest stable Android version available at release |
| CPU architectures | ARM64; ARMv7 where still shipped; x86_64 emulator |
| Manufacturers / firmware | Google Pixel/AOSP, Samsung One UI, Xiaomi/Redmi/POCO HyperOS or MIUI, OPPO/Realme ColorOS, vivo Funtouch OS, OnePlus OxygenOS, Motorola; Huawei/Honor variants only where required system components and distribution are supported |
| Device capability | Low-memory phone, low-storage phone, small screen, large screen/tablet, no camera, no microphone |
| Network | Wi-Fi, mobile data, Wi-Fi to mobile handoff, airplane mode, unstable/slow network, IPv4/IPv6 and NAT variations |
| Power lifecycle | Screen off, battery saver, Doze, app swiped away, OS process reclaim, reboot, manufacturer auto-start/background restrictions |
| Permissions | Notifications allowed/denied; camera and microphone allowed/denied only when those features are invoked |
| Upgrade safety | Install over previous supported version; preserve valid user data; interrupted update/restart; uninstall and confirm app-owned data removal |

Use physical devices for at least one device per major manufacturer family. Emulators do not reproduce OEM battery managers, radio stacks, vendor firmware, or all hardware codecs.

## 4. Battery, heat, memory and system-stability rules

- The P2P/community storage node is opt-in and user-started; it must never start silently at boot or without a clear user action.
- Show a persistent foreground-service notification while the node is active and provide a clear Stop control.
- The user must be able to disable participation and stop the service immediately from inside the app.
- Measure CPU, wake-lock duration, network traffic, battery drain, memory use, and device temperature during a sustained node test.
- Do not hold a partial wake lock when the node is stopped, idle without a user-approved reason, or after an error.
- Add a bounded recovery/backoff policy for network failures; avoid tight retry loops.
- Do not request battery-optimization exemption or auto-start privileges as a condition for normal chat.
- If an OEM kills the optional node, report that it paused; do not fight the operating system or repeatedly relaunch it.
- A crash in the optional storage node must not crash the chat UI or corrupt message history.
- Use bounded file/message sizes, streaming for large transfers, and explicit free-space checks. Never fill the user's storage silently.

## 5. Android-version-specific checks

- API 26–27: verify foreground-service start/stop behavior and notification channel creation.
- API 28–32: verify background execution limits and service behavior after app backgrounding.
- API 33: verify notification permission denial does not break normal messaging; explain service status accurately.
- API 34+: verify foreground-service type, special-use subtype declaration, permission and current Google Play policy requirements. Confirm the declared use case is genuinely eligible; do not use special-use merely to keep an arbitrary process alive.
- API 35 and later: re-run edge-to-edge, background-start, foreground-service, notification and target-SDK behavior checks against current Android documentation and Play policy at release.
- Latest stable OS at release: perform a fresh install and upgrade regression pass.

## 6. Source-review findings requiring verification or improvement

1. **Minimum version:** API 26 excludes older Android phones. Keep this explicit in the store listing and installation requirements.
2. **Foreground service / wake lock:** `StorageNodeService` acquires a partial wake lock while the optional node is active. The code releases it on stop/destroy/error, but real-device battery and process-reclaim tests are still required. Consider a bounded lease/timeout and automatic stop on sustained idle or thermal pressure.
3. **OEM background limits:** manufacturer labels cannot reliably predict firmware behavior. The app should use platform capability checks and explain restrictions; it must not claim it can bypass them.
4. **Gemini Nano:** model availability depends on device/system support. Keep the local-search fallback fully functional and make model download user-initiated, cancellable, and non-blocking for chat.
5. **Native ABI packaging:** verify the final APK/AAB contains the expected JNI libraries for each advertised ABI. Test install and native library loading on ARM64 and ARMv7 physical devices.
6. **Optional hardware:** verify no startup code assumes a camera or microphone exists.
7. **Large files and memory:** test streaming and cancellation on low-memory devices; avoid loading an entire large attachment into memory.
8. **Manifest and permissions:** review every permission against an actually shipped feature. Request runtime permissions only at the moment the user invokes that feature.

## 7. Automated and manual release gates

- [ ] Android Gradle build succeeds for debug and release.
- [ ] Android lint has no unresolved errors; warnings are reviewed.
- [ ] Unit tests pass on the release commit.
- [ ] Instrumentation/UI tests cover Android API 26, 33, 34 and the latest stable release.
- [ ] APK Analyzer confirms native ABI contents and no unexpected permissions.
- [ ] Dependency and SDK inventory is reviewed; no unsupported or abandoned runtime component is required for launch.
- [ ] Two independent physical phones exchange messages successfully on the same Wi-Fi and across different networks.
- [ ] Tests pass with camera/microphone/notifications denied where those permissions are not needed.
- [ ] Battery, heat, memory, storage, crash and ANR measurements are recorded for a low-end phone and a current mid-range phone.
- [ ] Optional storage node can be started/stopped, survives normal screen-off use where allowed, and degrades safely when Android stops it.
- [ ] Upgrade, backup/restore expectations, deletion, and data-corruption recovery are tested.
- [ ] No critical/high crash, data-loss, battery-drain or permission issue remains open.

## 8. Release wording

Until the above evidence exists, describe the app as a prototype with an Android 8.0+ declared minimum, not as compatible with all Android phones. Never claim that Nexor cannot affect battery life or that it cannot crash. The objective is to minimize resource use, isolate optional services, handle unsupported capabilities gracefully, and validate on real devices.

**Release status: NOT CLEARED.**
