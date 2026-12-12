# Nexor Messenger

Android-first messenger project. Current version: **0.1.0 (foundation)**.

## Current implementation

- Native Android app using Kotlin and Jetpack Compose.
- Local nickname profile (2–24 characters).
- Random local Nexor ID.
- Profile is stored on the device using app-private preferences.
- No phone number, email, Google account, network permissions, analytics, or ads.
- A status screen clearly distinguishes implemented local features from planned network features.

## Important limitations

This is an early local prototype, not yet an internet messenger. Profiles are not registered with a server, contacts cannot be invited, and messages are not delivered. End-to-end encryption has not been implemented yet. Do not treat the current build as a secure messaging product.

## Security direction

Before network messaging is enabled, the project must adopt a reviewed end-to-end encryption protocol/library, authenticated key exchange, device-side key protection, secure transport, replay protection, and an independently reviewable server design. Do not implement custom cryptography or claim security before it is tested.

The planned invitation system will use owner approval. A public link must only create a join request, never grant automatic access. The administrator must not be able to read private E2EE message contents.

## Build

Requires JDK 17 and Android SDK platform 35.

```bash
gradle assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
