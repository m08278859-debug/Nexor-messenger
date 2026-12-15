# Compatibility with older Android phones and OEM firmware

Nexor uses capability detection rather than assuming that every phone from one manufacturer behaves identically. The device helper recognizes the requested legacy and less-common manufacturers (including HTC, BlackBerry, Sony Ericsson, Siemens/BenQ-Siemens, Alcatel/TCL, Philips, Panasonic, Sagem, Mitsubishi, NEC, Toshiba, Fujitsu, Ericsson, Palm, Sharp, Vertu, LeEco/LeTV, Essential, Smartisan, Gionee, Coolpad, Elephone, UMIDIGI, Vernee, Homtom, Leagoo and Yota).

## Actual install requirement

The current app has `minSdk = 26` (Android 8.0). Older phones running Android 7 or earlier cannot install this build, regardless of manufacturer. Lowering this requirement is a separate compatibility project because the native Rust/JNI build and Android dependencies must also support the older API level.

## Runtime compatibility rules

- Detect camera and microphone availability from Android package-manager features; do not assume every model has both.
- Treat Android 13+ notification permission as a runtime capability and make sure users can enable notifications in system settings.
- Use foreground services only after an explicit user action. Android 14+ applies the special-use foreground-service rules declared in the manifest.
- Do not depend on undocumented manufacturer-specific autostart intents or silently change battery-optimization settings.
- OEM firmware can stop or restrict background work even when a foreground service is used. Nexor must explain this limitation instead of claiming uninterrupted operation.
- Device-family detection is diagnostic only. It must not be used to block chat, alter cryptographic behavior, or infer unsupported device capabilities.

## Verification still required

The unit tests verify manufacturer aliases and Android API feature gates. They do not replace installation and runtime tests on physical HTC, BlackBerry, Sony Ericsson, Siemens, Yota and other devices. The app still needs a device/API test matrix and real notification, screen-off, reboot, call, camera, microphone and file-transfer checks.
